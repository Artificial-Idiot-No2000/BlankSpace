"""Offline checks for the metric wire format, CPU fusion and USB routing.
No device access, ADB command or downloaded measurement is used here.
"""
import hashlib
from pathlib import Path
import struct
import tempfile
import unittest
from unittest.mock import patch

import numpy as np
import pc_rebuild as pc


def packet(count=7, offset=True):
    # Tilted plane in front of a translated camera. Changing Y's sign,
    # forgetting eye translation or fitting the room to a unit cube fails.
    x, y = np.meshgrid(np.arange(160), np.arange(128))
    ray_y = (63.5 - y) / 64.
    header = pc.SCAN_HEADER.pack(b"BSCAN001", bytes.fromhex("0123abcd" * 4),
                                 count, 90_000, 57.05, 64.)
    rows = []
    for i in range(count):
        px = 3.0 + (i - 3) * .09 * offset
        py = 1.4
        pz = 1.0 + i * .01
        pose = struct.pack(">9f", px, py, pz, 0., 0., -1., 0., 1., 0.)
        z = (pz + .5) / (1. + .22 * ray_y)
        z[(x < 44) | (x >= 116) | (y < 31) | (y >= 97)] = 0
        rows.append(pose + np.rint(z * 1e4).astype(">u2").tobytes())
    data = header + b"".join(rows)
    return data + hashlib.sha256(data).digest()


class Rebuild(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        pc.runtime()

    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.source = Path(folder.name) / "0123ABCD.bscan"

    @staticmethod
    def square(side, samples):
        # Two opposite windings along a shared 1.1 m diagonal. The raw grid
        # contains evidence at every inserted midpoint for the dense case.
        x, y = np.meshgrid(np.linspace(0., side, samples), np.linspace(0., side, samples))
        vertices = np.stack((x, y, np.zeros_like(x)),axis=-1).reshape(-1,3)
        mesh = pc.o3d.geometry.TriangleMesh()
        mesh.vertices = pc.o3d.utility.Vector3dVector(vertices)
        mesh.triangles = pc.o3d.utility.Vector3iVector([[0, 1, 3], [0, 3, 2]])
        return mesh

    def test_dense_plane_keeps_coverage_after_simplification(self):
        pts, faces = pc.bounded_triangles(self.square(.8, 41), self.square(.8, 2), 500)
        self.assertGreater(len(faces), 2)
        triangles = pts[faces]
        lengths = np.linalg.norm(triangles-np.roll(triangles,1,axis=1), axis=2)
        self.assertLess(float(np.max(lengths)), .3)
        a,b,c = triangles.transpose(1,0,2)
        cross = np.cross(b-a,c-a)
        self.assertTrue(np.all(cross[:,2] > 0))
        self.assertAlmostEqual(float(cross[:,2].sum())*.5, .64, places=5)
        self.assertEqual(len(np.unique(pts, axis=0)), len(pts))
        self.assertIsNone(pc.bounded_triangles(self.square(.8, 41), self.square(.8, 2), 4))

    def test_unsupported_long_faces_do_not_bridge_gaps(self):
        pts, faces = pc.bounded_triangles(self.square(.8, 2), self.square(.8, 2), 500)
        self.assertEqual(0, len(pts))
        self.assertEqual(0, len(faces))

    def test_cpu_metric_plane_and_bounded_indices(self):
        self.source.write_bytes(packet())
        path = pc.process(self.source)
        raw = path.read_bytes()
        magic, digest, mm, count, faces = pc.MESH_HEADER.unpack_from(raw)
        self.assertEqual(magic, b"BMESH001")
        self.assertEqual(digest, self.source.read_bytes()[-32:])
        self.assertEqual(mm, 25)
        self.assertEqual(hashlib.sha256(raw[:-32]).digest(), raw[-32:])
        self.assertTrue(3 <= count <= pc.MAX_VERTICES)
        self.assertTrue(48 <= faces <= pc.MAX_FACES)
        head = pc.MESH_HEADER.size
        self.assertEqual(len(raw), head + 12 * (count + faces) + 32)
        p = np.frombuffer(raw, ">f4", 3 * count, offset=head).reshape(-1, 3)
        t = np.frombuffer(raw, ">i4", 3 * faces, offset=head + 12 * count)
        self.assertTrue(np.all((t >= 0) & (t < count)))
        self.assertLess(float(np.percentile(abs(p[:, 2] + .5 - .22 * (p[:, 1] - 1.4)), 95)), .006)
        self.assertLess(abs(float(np.median(p[:, 0])) - 3.), .15)
        self.assertGreater(float(np.ptp(p[:, 1])), 1.3)
        with self.assertRaises(ValueError):
            pc.process(self.source)
        self.assertEqual(path.read_bytes(), raw)

    def test_incomplete_stale_corrupted_and_stationary(self):
        data = packet()
        for raw in (b"", data[:-1], data + b"0", data[:99] + b"X" + data[100:],
                    packet(count=4), packet(offset=False)):
            self.source.write_bytes(raw)
            with self.assertRaises(ValueError):
                pc.load_scan(self.source)
        self.source.write_bytes(data)
        with self.assertRaises(ValueError):
            pc.load_scan(self.source, "89ABCDEF")
        self.assertFalse(self.source.with_suffix(".bmesh").exists())

    def test_device_choice_is_unambiguous(self):
        bad = ("emulator-5554 device model:Emulator\nUSB1 unauthorized\nUSB2 offline\n"
               "10.1.0.2:5555 device\nadb-1234._adb-tls-connect._tcp device\n")
        with self.assertRaises(ValueError):
            pc.select_serial(bad, None)
        multiple = bad + "FIRST device\nSECOND device"
        with self.assertRaises(ValueError):
            pc.select_serial(multiple, None)
        self.assertEqual(pc.select_serial(multiple, "SECOND"), "SECOND")

    def test_usb_picks_only_active_distribution_job(self):
        self._transfer("com.blankcanvas.spatial.studio", None)

    def test_usb_is_pinned_to_device_and_code(self):
        self._transfer(pc.PACKAGES[0], pc.PACKAGES[0])

    def _transfer(self, name, choice):
        base = f"/sdcard/Android/data/{name}/files/PcRebuild/0123ABCD"
        calls = []

        def pretend(*args):
            calls.append(args)
            if args[1] == "devices":
                return "emulator-5554 device\nP1 device\nP2 device"
            self.assertEqual(args[:3], ("fake", "-s", "P2"))
            if args[3:5] == ("shell", "getprop"):
                return {"ro.product.model": "PICO", "ro.product.cpu.abilist": "arm64-v8a"}.get(args[5], "")
            if args[3] == "shell" and args[4].startswith("if test -f "):
                self.assertIn("/files/PcRebuild/0123ABCD.bscan",args[4])
                return "ready" if base in args[4] else ""
            if args[3] == "pull":
                self.assertEqual(args[4], base + ".bscan")
                Path(args[5]).write_bytes(packet())
            if args[3] == "push":
                self.assertEqual(args[5], base + ".bmesh")
                self.assertTrue(Path(args[4]).is_file())
            return ""

        with patch.object(pc, "find_adb", return_value="fake"), patch.object(pc, "call", side_effect=pretend):
            with self.assertRaises(ValueError):
                pc.transfer("P2", "../other", pc.PACKAGES[0])
            self.assertFalse(any("pull" in v for v in calls))
            pc.transfer("P2", "0123abcd", choice)
        self.assertEqual(sum("push" in v for v in calls), 1)
        self.assertEqual(calls[-2][3:], ("shell", "test", "-f", base + ".bscan"))
        self.assertFalse(Path(calls[-1][4]).exists())


class DepthPreflight(unittest.TestCase):
    """Synthetic wire rays only. No physical device, saved user scan or USB commands."""
    @classmethod
    def setUpClass(cls):
        pc.runtime()

    @staticmethod
    def views():
        poses = np.array([[[0, 0, 0], [0, 0, -1], [0, 1, 0]],
                          [[.125, 0, 0], [0, 0, -1], [0, 1, 0]]], dtype=np.float32)
        return poses, np.zeros((2, 128, 160), dtype=">u2")

    @staticmethod
    def grid(n=9):
        y, x = np.indices((n, n))
        points = np.column_stack(((x.ravel()-n//2)/32, (y.ravel()-n//2)/32,
                                  -np.ones(n*n))).astype(np.float32)
        i = (y*n+x)[:-1, :-1].ravel()
        faces = np.concatenate((np.column_stack((i, i+1, i+n)),
                                np.column_stack((i+1, i+n+1, i+n)))).astype(np.int32)
        return points, faces

    def test_ties_round_up_and_zero_or_one_vote_is_insufficient(self):
        poses, depth = self.views()
        # The first view projects to (78.5, 62.5), the second to (70.5, 62.5).
        p = np.array([[-1/64, 1/64, -1]], dtype=np.float32)
        def test():
            return pc._view_support(p, 64., 64., poses, depth)[0]
        self.assertFalse(test())
        depth[0, 63, 79] = 10000
        self.assertFalse(test())
        depth[1, 63, 71] = 10589
        self.assertTrue(test())
        depth[1, 63, 71] = 10591
        self.assertFalse(test())
        depth[1, 63, 71] = 9409
        self.assertFalse(test())
        depth[1, 63, 71] = 9411
        self.assertTrue(test())

    def test_frustum_limits_and_mirrored_depth_are_not_votes(self):
        poses, depth = self.views()
        poses[1, 0, 0] = -.125
        p = np.array([[-1.25, 0, -1], [-1.2501, 0, -1], [0, 0, 1],
                      [0, 0, 0], [0, 0, -6], [0, 0, -.24]], dtype=np.float32)
        depth[:] = 10000
        np.testing.assert_array_equal(pc._view_support(p, 64., 64., poses, depth),
                                      [True, False, False, False, False, False])
        poses[1, 0, 0] = .125
        upper = np.array([[(159.48-79.5)/64, 0, -1], [(159.495-79.5)/64, 0, -1]])
        np.testing.assert_array_equal(pc._view_support(upper, 64., 64., poses, depth), [True, False])

    def test_rotated_translated_axes_normalized_right_and_top_down_rows(self):
        poses, depth = self.views()
        eye = np.array([3., 1.4, -.75])
        forward, up, right = np.array([[.48, -.36, -.8], [.6, .8, 0.], [.64, -.48, .6]])
        poses[:, 0] = [eye, eye + .16*right]
        poses[:, 1] = forward
        poses[:, 2] = up * 1.004
        # Right must be normalized even when the exported up axis is just
        # inside tolerance. An unnormalized cross product hits the next pixel.
        x = 19.98*1.75/57.05
        p = eye + forward*1.75 + right*x + up*.24
        for i in range(2):
            col = int(80 + 57.05*(x - i*.16)/1.75)
            row = int(64 - 70*1.004*.24/1.75)
            depth[i, row, col] = 17500
        pts = np.stack((p, p - up*.48, p - forward*.25, p - right*.1))
        np.testing.assert_array_equal(pc._view_support(pts, 57.05, 70., poses, depth),
                                      [True, False, False, False])

    def test_missing_column_removes_whole_faces_without_filling_or_moving(self):
        poses, depth = self.views()
        depth[:] = 10000
        depth[1, :, 72] = 0
        p, t = self.grid()
        original = p.copy(), t.copy(), poses.copy(), depth.copy()
        points, faces = pc._preflight(p, t, 64., 64., poses, depth)
        expected = p[t[(p[t, 0] != 0).all(axis=1)]]
        np.testing.assert_array_equal(points[faces], expected)
        np.testing.assert_array_equal(np.unique(faces), np.arange(len(points)))
        for before, after in zip(original, (p, t, poses, depth)):
            np.testing.assert_array_equal(before, after)

    def test_keep_all_supported_faces_even_when_most_of_the_room_lacks_overlap(self):
        poses, depth = self.views()
        depth[0] = 10000
        depth[1, :, 72:100] = 10000
        p, t = self.grid(33)
        points, faces = pc._preflight(p, t, 64., 64., poses, depth)
        self.assertEqual(len(faces), 13*32*2)
        self.assertLess(len(faces)*2, len(t))
        self.assertTrue(pc._view_support(points, 64., 64., poses, depth).all())
        depth[1, :, 75:] = 0
        # 64 faces survive but represent only 1/32 of the measured area.
        with self.assertRaisesRegex(ValueError, "补扫"):
            pc._preflight(p, t, 64., 64., poses, depth)

    def test_sliver_rule_requires_both_low_count_and_low_area(self):
        poses, depth = self.views()
        depth[0] = 10000
        p, t = self.grid(33)
        # Just 64/2048 faces, but the supporting strip spans over 8% of the area.
        p[p[:, 0] > 0, 0] += 2/32
        depth[1, :, [72, 78]] = 10000
        self.assertEqual(len(pc._preflight(p, t, 64., 64., poses, depth)[1]), 64)
        # Conversely a fine, narrow strip can represent many measured faces.
        p, t = self.grid(33)
        p[(p[:, 0] > 0) & (p[:, 0] <= 2/32), 0] *= .25
        depth[1] = 0
        depth[1, :, 72:74] = 10000
        self.assertEqual(len(pc._preflight(p, t, 64., 64., poses, depth)[1]), 128)
        # The headset's absolute minimum applies even with full coverage.
        p, t = self.grid(5)
        depth[1] = 10000
        with self.assertRaisesRegex(ValueError, "补扫"):
            pc._preflight(p, t, 64., 64., poses, depth)

    def test_worker_rejects_unusable_result_with_actionable_private_failure(self):
        from io import StringIO
        data = packet()
        with tempfile.TemporaryDirectory() as tmp, patch.object(pc, "reconstruct", return_value=self.grid()), \
                patch.object(pc.sys, "stdout", StringIO()) as out, patch.object(pc.sys, "stderr", StringIO()) as err:
            source = Path(tmp) / "0123ABCD.bscan"
            source.write_bytes(data)
            with self.assertRaises(SystemExit) as result:
                pc._compute_once(source, "0123ABCD", data[-32:])
            self.assertEqual(result.exception.code, 1)
            self.assertIn("补扫", err.getvalue())
            self.assertNotIn("0123ABCD", out.getvalue() + err.getvalue())
            self.assertNotIn(tmp, out.getvalue() + err.getvalue())
            self.assertFalse(source.with_suffix(".bmesh").exists())

    def test_worker_never_echoes_unknown_exceptions_and_preserves_failure_exit(self):
        from io import StringIO
        private = "C:/synthetic/private/0123ABCD.bscan"
        for failure in [ValueError(private), RuntimeError(private), OSError(private),
                        ValueError(pc.COVERAGE_HINT + private), ValueError(pc.CPU_HINT)]:
            with patch.object(pc, "runtime"), patch.object(pc, "process", side_effect=failure), \
                    patch.object(pc.sys, "stderr", StringIO()) as err:
                with self.assertRaises(SystemExit) as result:
                    pc._compute_once(Path(private), "0123ABCD", bytes(32))
                self.assertEqual(result.exception.code, 1)
                text = err.getvalue()
                self.assertIn("电脑重建未完成", text)
                self.assertNotIn("0123ABCD", text)
                self.assertNotIn("private", text)
                self.assertNotIn("Traceback", text)
                if failure.args[0] == pc.CPU_HINT:
                    self.assertIn(pc.CPU_HINT, text)

    def test_corrupt_data_and_unusable_mesh_do_not_write_an_output(self):
        poses, depth = self.views()
        p, t = self.grid()
        for bad in (p*np.nan, p[:-1]):
            with self.assertRaisesRegex(ValueError, "网格数据异常"):
                pc._preflight(bad, t, 64., 64., poses, depth)
        with tempfile.TemporaryDirectory() as tmp, patch.object(pc, "reconstruct", return_value=(p, t)):
            source = Path(tmp) / "0123ABCD.bscan"
            source.write_bytes(packet())
            with self.assertRaisesRegex(ValueError, "补扫"):
                pc.process(source)
            self.assertFalse(source.with_suffix(".bmesh").exists())

    def test_opt_in_checks_exported_poses_before_writing_not_integration_transforms(self):
        p, t = self.grid()
        p += np.array([3., 1.4, .5], dtype=np.float32)
        p[:, 2] += .22*(p[:, 1]-1.4)
        def adjusted(budget, fx, fy, transforms, pixels, *, multi_view_refine):
            self.assertTrue(multi_view_refine)
            transforms[:, :3, 3] += 10.
            self.assertFalse(pixels.flags.writeable)
            return p, t
        with tempfile.TemporaryDirectory() as tmp, patch.object(pc, "reconstruct", side_effect=adjusted):
            source = Path(tmp) / "0123ABCD.bscan"
            source.write_bytes(packet())
            raw = pc.process(source, multi_view_refine=True).read_bytes()
            self.assertEqual(raw[pc.MESH_HEADER.size:-32],
                             p.astype(">f4").tobytes() + t.astype(">i4").tobytes())


class FakeStandby:
    """Scripted adb replies. Only the CPU solver may run as a real child."""
    nonce = "AB" * 16
    listing = "List of devices attached\nP1 device product:pico transport_id:17"
    current = 0.
    consent = "YES"
    model = "PICO"
    usb = "P1"
    tty = True

    def __init__(self, package=pc.STANDBY_PACKAGES[0], fault=None):
        self.package = package
        self.fault = fault
        self.base = f"/sdcard/Android/data/{package}/files/PcRebuild"
        self.d = self.base + "/standby-v1"
        self.others = [s for s in pc.STANDBY_PACKAGES if s != package]
        self.payload = packet()
        self.note = f"BREADY01 {self.nonce} 0123ABCD {self.payload[-32:].hex().upper()}"
        self.calls = []
        self.events = []
        self.polls = ["waiting", "claimed"]
        self.source = None
        self.upload = None

    def call(self, *args, timeout=45):
        self.calls.append(args)
        assert 0 < timeout <= 45
        assert args[0] == "fake"
        if args[1:] == ("devices", "-l"):
            return self.listing
        if args[1:] == ("-d", "get-serialno"):
            return self.usb
        assert args[:3] == ("fake", "-s", "P1")
        op = args[3]
        if op == "pull":
            assert args[4] == self.base + "/0123ABCD.bscan"
            self.events.append("pull")
            self.source = Path(args[5])
            self.source.write_bytes(self.payload)
            if self.fault == "disconnect":
                self.listing = ""
            return ""
        if op == "push":
            assert args[5] == self.d + "/mesh.tmp"
            self.events.append("push")
            self.upload = Path(args[4]).read_bytes()
            if self.fault == "reconnect":
                self.listing = self.listing.replace("transport_id:17", "transport_id:18")
            return ""
        assert op == "shell"
        if args[4] == "getprop":
            return {"ro.product.model": self.model, "ro.product.cpu.abilist": "arm64-v8a"}.get(args[5], "")
        if args[4] == "pm":
            if args[5:] == ("list", "permissions"):
                return ""
            assert args[5:] == ("path", self.package)
            return "package:base.apk"
        if args[4] == "dumpsys":
            assert args[5:] == ("package", pc.VIBE_PACKAGE)
            if self.fault == "unknown_flags":
                return "pkgFlags=[]"
            if self.fault == "debug":
                return "  pkgFlags=[ DEBUGGABLE HAS_CODE ]"
            return "  pkgFlags=[ HAS_CODE ALLOW_CLEAR_USER_DATA ]"
        cmd = args[4]
        assert len(args) == 5 and self.d in cmd
        assert all(x not in cmd for x in ("ls ", "find ", "rm -r", "*", "DCIM"))
        if "rm -f " in cmd:
            assert "BWAIT001 " + self.nonce in cmd and "rmdir " + self.d in cmd
            assert ".bscan" not in cmd and ".bmesh" not in cmd
            self.events.append("cleanup")
            return ""
        for other in self.others:
            path = f"/sdcard/Android/data/{other}/files/PcRebuild/standby-v1"
            assert f"test ! -e {path} && test ! -L {path}" in cmd
            assert cmd.count(f"/sdcard/Android/data/{other}/files/") == 2
        if "mkdir " in cmd:
            assert "mkdir " + self.d in cmd and "printf '%s' 'BWAIT001 " + self.nonce + "'" in cmd
            self.events.append("reserve")
            pc.require(self.fault != "existing", "existing lock")
        elif "mv -n " + self.d + "/request.tmp" in cmd:
            assert "BWAIT001 " + self.nonce in cmd
            self.events.append("publish")
            pc.require(self.fault != "race", "another package")
        else:
            assert "BWAIT001 " + self.nonce in cmd and self.d + "/cancel" in cmd
            if "echo waiting" in cmd:
                assert self.d + "/claimed" in cmd and "-eq 115" in cmd
                if self.fault == "timeout":
                    self.current = 601.
                    return "waiting"
                return self.polls.pop(0) if self.polls else self.note
            assert self.note in cmd and self.base + "/0123ABCD.bscan" in cmd
            if self.source and self.fault == "canceled":
                raise ValueError("canceled")
            if "mv -n " in cmd:
                assert "mv -n " + self.d + "/mesh.tmp " + self.base + "/0123ABCD.bmesh" in cmd
                pc.require(self.fault != "conflict", "conflict during upload")
                self.events.append("commit")
            else:
                self.events.append("check")
        return ""

    def run(self, wanted=None):
        with patch.object(pc, "find_adb", return_value="fake"), \
                patch.object(pc, "call", side_effect=self.call), \
                patch.object(pc.sys.stdin, "isatty", return_value=self.tty), \
                patch("builtins.input", return_value=self.consent), \
                patch.object(pc.secrets, "token_hex", return_value=self.nonce.lower()), \
                patch.object(pc, "perf_counter", side_effect=lambda: self.current), \
                patch.object(pc, "sleep"):
            pc.Standby(wanted, self.package).run()


class StandbyTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        pc.runtime()

    def test_vibe_release_only_no_invitation_to_debug_or_unknown(self):
        for fault in ("debug", "unknown_flags"):
            fake = FakeStandby(pc.VIBE_PACKAGE, fault)
            with self.assertRaises(ValueError):
                fake.run()
            self.assertFalse(fake.events)

    def test_three_versions_do_one_atomic_handoff_and_clear_temp(self):
        for package in pc.STANDBY_PACKAGES:
            fake = FakeStandby(package)
            fake.run()
            self.assertEqual(["reserve", "publish", "pull", "push", "commit", "cleanup"],
                             [e for e in fake.events if e != "check"])
            self.assertFalse(fake.source.parent.exists())
            self.assertEqual(fake.payload[-32:], fake.upload[8:40])

    def test_requires_explicit_interactive_consent_and_one_supported_package(self):
        for answer in ("", "Y", "No", "yes"):
            fake = FakeStandby()
            fake.consent = answer
            with self.assertRaises(ValueError):
                fake.run()
            self.assertFalse(fake.events)
        fake = FakeStandby()
        fake.tty = False
        with self.assertRaises(ValueError):
            fake.run()
        self.assertFalse(fake.events)
        with patch.object(pc, "find_adb") as adb, patch.object(pc, "runtime") as runtime:
            for argv in ([], ["--package", pc.VIBE_PACKAGE, "--check"],
                         ["--package", fake.package, "--code", "0123ABCD"],
                         ["--package", fake.package, "--check"],
                         ["--package", fake.package, "local.bscan"]):
                with patch.object(pc.sys, "argv", ["pc_rebuild.py", "--standby-once", *argv]):
                    with self.assertRaises(ValueError):
                        pc.main()
            adb.assert_not_called()
            runtime.assert_not_called()

    def test_rejects_ambiguous_devices_emulators_wrong_transport_and_non_pico(self):
        for row in ("P1 device", "P1 device transport_id:1\nP2 device transport_id:2",
                    "P1 device transport_id:1\nP2 offline", "emulator-5554 device transport_id:1",
                    "10.0.0.1:5555 device transport_id:1", "P1 unauthorized transport_id:1"):
            with self.assertRaises(ValueError):
                pc.standby_device(row, "P1")
        for attr in ("usb", "model"):
            fake = FakeStandby()
            setattr(fake, attr, "other")
            with self.assertRaises(ValueError):
                fake.run()
            self.assertFalse(fake.events)

    def test_no_history_races_expiration_or_replay(self):
        for fault in ("existing", "race", "timeout", "withdrawn"):
            fake = FakeStandby(fault=fault)
            if fault == "withdrawn":
                fake.polls = ["claimed", "waiting"]
            with self.assertRaises(ValueError):
                fake.run()
            self.assertNotIn("pull", fake.events)
            self.assertEqual(fault != "existing", "cleanup" in fake.events)
        fake = FakeStandby()
        for data in (fake.note.replace(fake.nonce, "00"*16), fake.note + "\n", "ready",
                     fake.note.replace("0123ABCD", "../other"), fake.note + "; echo error"):
            fake = FakeStandby()
            fake.note = data
            with self.assertRaises(ValueError):
                fake.run()
            self.assertNotIn("pull", fake.events)

    def test_wrong_digest_disconnect_or_cancellation_cannot_reach_solver(self):
        with patch.object(pc.Standby, "compute") as worker:
            for fault in ("digest", "canceled", "disconnect"):
                fake = FakeStandby(fault=fault)
                if fault == "digest":
                    fake.note = fake.note[:-64] + "00"*32
                with self.assertRaises(ValueError):
                    fake.run()
                self.assertFalse(fake.source.parent.exists())
                self.assertNotIn("push", fake.events)
            worker.assert_not_called()

    def test_guard_is_rechecked_between_upload_and_publish(self):
        def local(job, source):
            pc.process(source, job.code, job.digest)
        with patch.object(pc.Standby, "compute", local):
            for fault in ("conflict", "reconnect"):
                fake = FakeStandby(fault=fault)
                with self.assertRaises(ValueError):
                    fake.run()
                self.assertIn("push", fake.events)
                self.assertNotIn("commit", fake.events)
                self.assertFalse(fake.source.parent.exists())

    def test_cancel_during_cpu_work_stops_our_one_worker(self):
        fake = FakeStandby()
        with patch.object(pc.multiprocessing, "get_context") as pool:
            worker = pool.return_value.Process.return_value
            worker.is_alive.return_value = True
            def interrupt(*_):
                fake.listing = ""
            worker.join.side_effect = interrupt
            with self.assertRaises(ValueError):
                fake.run()
            worker.terminate.assert_called_once()
            worker.close.assert_called_once()
        self.assertNotIn("push", fake.events)
        self.assertFalse(fake.source.parent.exists())


class Registration(unittest.TestCase):
    """Analytic depth only. Known camera path, protected patch and thin panel."""
    @classmethod
    def setUpClass(cls):
        pc.np = np

    @staticmethod
    def _scene(bias_mm, pose_scale=1.):
        fx, fy = 57.05, 64.
        y, x = np.indices((128, 160))
        rays = np.array([(x-79.5)/fx, (y-63.5)/fy, np.ones_like(x)]).reshape(3, -1)
        world = np.tile(np.eye(4), (64, 1, 1))
        truth = np.zeros((64, 128, 160))
        rng = np.random.default_rng(213)
        planes = np.array([[0, 0, 1], [1, 0, .15], [-1, 0, -.15], [0, 1, 0], [0, -1, 0]])
        heights = np.array([1.9, 1.4, 1.25, .83, 1.1])
        for k, a in enumerate(np.arange(64)*(2*np.pi/64)):
            yaw, pitch = .32*np.sin(a+1.1), .14*np.cos(2*a+.2)
            s, u = np.sin(yaw), np.cos(yaw)
            r, v = np.sin(pitch), np.cos(pitch)
            rot = np.array([[u, 0, s], [0, 1, 0], [-s, 0, u]]) @ np.array([[1, 0, 0], [0, v, -r], [0, r, v]])
            eye = np.array([.53*np.cos(a), .21*np.sin(2*a), .25*np.sin(a)])
            directions = rot @ rays
            dist = (heights-planes@eye)[:, None] / np.maximum(planes@directions, 1e-5)
            d = np.min(dist, axis=0)
            panel = (1.1-eye[2]) / np.maximum(directions[2], 1e-6)
            hit = eye[:, None] + panel*directions
            q = (np.abs(hit[0]-.1) < .32) & (np.abs(hit[1]+.1) < .4) & (panel < d)
            d[q] = panel[q]
            valid = (x >= 40) & (x < 120) & (y >= 34) & (y < 94)
            valid[45:62, 72:82] = False
            valid &= rng.random(valid.shape) > .015
            truth[k][valid] = d.reshape(y.shape)[valid]
            world[k, :3, :3] = rot
            world[k, :3, 3] = eye*pose_scale
        noisy = np.rint((truth + (bias_mm + rng.normal(size=truth.shape)*2)*.001)*10000)
        pixels = np.where(truth > 0, np.clip(noisy, 3500, 55000), 0).astype('>u2')
        return fx, fy, np.linalg.inv(world), pixels, truth

    def test_bounded_correction_leaves_inputs_masks_and_contours_alone(self):
        fx, fy, transforms, pixels, truth = self._scene(-16)
        saved = transforms.copy(), pixels.copy()
        pixels.flags.writeable = False
        transforms.flags.writeable = False
        fixed = pc.corrected_depth(fx, fy, transforms, pixels)
        self.assertTrue(np.array_equal(saved[0], transforms))
        self.assertTrue(np.array_equal(saved[1], pixels))
        self.assertTrue(np.array_equal(fixed == 0, pixels == 0))
        self.assertEqual(fixed.dtype, pixels.dtype)
        delta = fixed.astype(np.int32) - pixels.astype(np.int32)
        self.assertTrue(np.all((delta >= 0) & (delta <= 80)))
        self.assertGreater(np.count_nonzero(delta), 10000)
        for raw, change in zip(pixels, delta):
            safe = pc._depth_interior(raw.astype(np.float32)*.0001)
            self.assertFalse(np.any(change.reshape(-1)[~safe]))
        seen = truth > 0
        old = np.mean(abs(pixels[seen]*.1 - truth[seen]*1000))
        new = np.mean(abs(fixed[seen]*.1 - truth[seen]*1000))
        self.assertLess(new, old-1.)

    def test_no_registration_for_scale_confusion_or_repeated_poses(self):
        fx, fy, transforms, pixels, _ = self._scene(0, pose_scale=.98)
        self.assertIs(pc.corrected_depth(fx, fy, transforms, pixels), pixels)
        self.assertIs(pc.corrected_depth(fx, fy, np.tile(transforms[:1], (64, 1, 1)), pixels), pixels)
        small = pixels[:25]
        self.assertIs(pc.corrected_depth(fx, fy, transforms[:25], small), small)

    def test_singular_fit_and_unsupported_direction_rejected(self):
        rng = np.random.default_rng(72)
        a = rng.uniform(-.45, .45, 32000)
        b = rng.uniform(-.5, .5, len(a))
        i = np.arange(len(a)) % 64
        j = i//8*8 + (i+2) % 8
        self.assertEqual(pc._estimate_bias(a, a*.5, a*16), (0., 0.))
        for x, expected in [(-16, -80), (16, 80), (2, 0), (42, 0)]:
            obs = np.column_stack([a, b, a*x + b*12, i, j])
            self.assertEqual(pc._depth_offset(obs), expected)
        obs = np.column_stack([abs(a), b, abs(a)*16 + b*12, i, j])
        self.assertEqual(pc._depth_offset(obs), 0)
        self.assertEqual(pc._depth_offset(obs[:100]), 0)

    def test_projection_requires_four_valid_consistent_target_depths(self):
        ray = np.array([[0], [0], [1]], np.float32)
        target = np.full((2, 2), 1.6, np.float32)
        pose = np.eye(4, dtype=np.float32)
        intrinsics = (57.05, 64., .5, .5)
        _, error, slope, _ = pc._project_depth(ray, 1.61, target, pose, intrinsics)
        self.assertAlmostEqual(float(error[0]), -.01, places=5)
        self.assertAlmostEqual(float(slope[0]), 1., places=5)
        for invalid in (0, 2.25):
            target[1, 1] = invalid
            self.assertFalse(len(pc._project_depth(ray, 1.61, target, pose, intrinsics)[0]))

    def test_adjusted_extent_failure_preserves_original(self):
        fx, fy, transforms, pixels, _ = self._scene(-16)
        with patch.object(pc, 'check_extent', side_effect=ValueError('extent')) as validate:
            self.assertIs(pc.corrected_depth(fx, fy, transforms, pixels), pixels)
            validate.assert_called_once()


class OptionalRefinement(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        pc.runtime()

    def test_file_mode_defaults_off_and_weak_input_round_trips(self):
        with tempfile.TemporaryDirectory() as tmp, patch.object(pc, "runtime"), \
                patch.object(pc, "find_adb") as adb, \
                patch.object(pc, "corrected_depth", wraps=pc.corrected_depth) as correction:
            outputs = []
            for enabled in (False, True):
                folder = Path(tmp) / str(enabled)
                folder.mkdir()
                source = folder / "0123ABCD.bscan"
                source.write_bytes(packet())
                flags = ["--multi-view-refine"] if enabled else []
                with patch.object(pc.sys, "argv", ["pc_rebuild.py", str(source), *flags]):
                    pc.main()
                self.assertEqual(correction.call_count, int(enabled))
                outputs.append(source.with_suffix(".bmesh").read_bytes())
                self.assertEqual(outputs[-1][8:40], packet()[-32:])
            self.assertEqual(outputs[0], outputs[1])
            adb.assert_not_called()

    def test_cli_routes_only_explicit_flag_to_usb_and_standby(self):
        package = pc.STANDBY_PACKAGES[0]
        with patch.object(pc, "runtime"), patch.object(pc, "Standby") as standby, \
                patch.object(pc, "transfer") as transfer, patch.object(pc, "find_adb") as adb:
            for enabled in (False, True):
                flags = ["--multi-view-refine"] if enabled else []
                argv = ["pc_rebuild.py", *flags, "--package", package, "--serial", "P1"]
                with patch.object(pc.sys, "argv", [*argv, "--code", "0123ABCD"]):
                    pc.main()
                transfer.assert_called_with("P1", "0123ABCD", package, multi_view_refine=enabled)
                with patch.object(pc.sys, "argv", [*argv, "--standby-once"]):
                    pc.main()
                standby.assert_called_with("P1", package, multi_view_refine=enabled)
                with patch.object(pc.sys, "argv", [*argv, "--standby-once", "--code", "0123ABCD"]):
                    with self.assertRaises(ValueError):
                        pc.main()
            with patch.object(pc.sys, "argv", ["pc_rebuild.py", "--check", "--multi-view-refine"]):
                pc.main()
            self.assertEqual(transfer.call_count, 2)
            self.assertEqual(standby.return_value.run.call_count, 2)
            adb.assert_not_called()

    def test_manual_transfer_propagates_opt_in_after_selecting_device(self):
        def reply(*cmd):
            if cmd[1] == "devices":
                return "P1 device"
            self.assertEqual(cmd[:3], ("fake", "-s", "P1"))
            return ""
        with patch.object(pc, "find_adb", return_value="fake"), patch.object(pc, "call", side_effect=reply), \
                patch.object(pc, "verify_pico", return_value="PICO"), patch.object(pc, "process") as process:
            process.return_value = Path("result.bmesh")
            pc.transfer("P1", "0123ABCD", pc.PACKAGES[0], multi_view_refine=True)
            self.assertEqual(process.call_args.args[1], "0123ABCD")
            self.assertEqual(process.call_args.kwargs, {"multi_view_refine": True})

    def test_spawn_receives_only_local_flag_and_preserves_job_digest(self):
        fake = FakeStandby()
        source = Path("0123ABCD.bscan")
        with patch.object(pc, "find_adb", return_value="fake"), patch.object(pc, "call", side_effect=fake.call), \
                patch.object(pc.multiprocessing, "get_context") as pool:
            worker = pool.return_value.Process.return_value
            worker.is_alive.return_value = False
            worker.exitcode = 0
            for enabled in (False, True):
                job = pc.Standby(None, fake.package, multi_view_refine=enabled)
                job.code, job.digest = "0123ABCD", fake.payload[-32:]
                job.compute(source)
                pool.assert_called_with("spawn")
                args = (source, job.code, job.digest, enabled)
                pool.return_value.Process.assert_called_with(target=pc._compute_once, args=args)
                with patch.object(pc, "runtime"), patch.object(pc, "process") as process:
                    pc._compute_once(*args)
                    process.assert_called_once_with(source, job.code, job.digest, multi_view_refine=enabled)

    def test_enabled_standby_real_worker_and_fake_usb(self):
        from functools import partial
        fake = FakeStandby()
        with patch.object(pc, "Standby", partial(pc.Standby, multi_view_refine=True)):
            fake.run()
        self.assertEqual(fake.payload[-32:], fake.upload[8:40])
        self.assertEqual(fake.events.count("commit"), 1)
        self.assertFalse(fake.source.parent.exists())


class PoseCompensation(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        pc.np = np

    def test_bounding_box_blocks_hidden_pixel_even_when_both_ends_visible(self):
        valid = np.ones((10, 16), bool)
        valid[5, 7] = False
        indices = np.array([5*16+4, 2*16+4, 6*16+9, 2*16+4])
        allowed = pc._clear_path(valid, indices, np.array([10., 10., 7.5, 19.]), np.array([5., 2., 5., 2.]))
        self.assertEqual(allowed.tolist(), [False, True, False, False])

    def test_shifted_rays_must_remain_inside_original_moving_mask(self):
        t = np.tile(np.eye(4), (5, 1, 1))
        raw = np.full((5, 128, 160), 10000, dtype='>u2')
        for i in range(len(raw)):
            raw[i, :, 54+i:58+i] = 0
        raw.flags.writeable = False
        t.flags.writeable = False
        _, _, _, z, rays, lens = pc._depth_geometry(60., 60., t, raw)
        shifted = t.copy()
        shifted[:, 0, 3] = -.035
        out, limited = pc._pose_support(t, raw, shifted, z, rays, lens)
        self.assertIs(out, shifted)
        self.assertFalse(np.any(limited[raw == 0]))
        for i in range(len(raw)):
            self.assertTrue(np.all(limited[i, :, 52+i:58+i] == 0))
        self.assertTrue(np.all((limited == raw) | (limited == 0)))
        self.assertTrue(np.all(t[:, 0, 3] == 0))

    def test_excessive_mask_losses_revert_both_pose_and_pixels(self):
        t = np.tile(np.eye(4), (5, 1, 1))
        raw = np.full((5, 128, 160), 12000, dtype='>u2')
        raw[:, :, 1::3] = 0
        _, _, _, z, rays, lens = pc._depth_geometry(60., 60., t, raw)
        shifted = t.copy()
        shifted[:, 0, 3] = -.035
        out, depth = pc._pose_support(t, raw, shifted, z, rays, lens)
        self.assertIs(out, t)
        self.assertIs(depth, raw)

    def test_motion_evidence_requires_temporal_consistency(self):
        world = np.tile(np.eye(4), (70, 1, 1))
        world[:, 0, 3] = np.arange(70)*.08
        update = np.zeros((70, 6))
        update[:, 0] = -.022
        path, limit = pc._camera_path(world, update)
        self.assertTrue(np.all(path[1:, 0] < 0))
        self.assertTrue(np.all(limit <= .043000001))
        update[1::2, 0] *= -1
        self.assertIsNone(pc._camera_path(world, update))
        self.assertIsNone(pc._camera_path(world, np.zeros_like(update)))

    def test_weak_scan_unchanged_and_no_synthetic_views(self):
        fx, fy, transforms, pixels, _ = Registration._scene(0)
        for count in (8, 64):
            t, raw = transforms[:count], pixels[:count]
            t.flags.writeable = raw.flags.writeable = False
            a, b = pc.compensated_poses(fx, fy, t, raw)
            self.assertIs(a, t)
            self.assertIs(b, raw)
        fixed = np.tile(transforms[:1], (len(pixels), 1, 1))
        a, b = pc.compensated_poses(fx, fy, fixed, pixels)
        self.assertIs(a, fixed)
        self.assertIs(b, pixels)

    def test_pose_seed_never_displaces_the_room_as_a_whole(self):
        world = np.tile(np.eye(4), (2, 1, 1))
        world[:, :3, 3] = [120., 1.4, -350.]
        changes = np.array([[0., 0., 0., 0., .04, 0.], [.01, 0., 0., 0., 0., 0.]])
        updated = pc._pose_world(world, changes)
        self.assertTrue(np.array_equal(world[0, :3, 3], updated[0, :3, 3]))
        self.assertTrue(np.allclose(updated[1, :3, 3] - world[1, :3, 3], [.01, 0., 0.]))
        self.assertTrue(np.allclose(np.linalg.det(updated[:, :3, :3]), 1.))

    def test_axial_success_keeps_original_branch_and_skips_pose_solver(self):
        pc.runtime()
        with tempfile.TemporaryDirectory() as tmp, patch.object(pc, "compensated_poses") as solve, \
                patch.object(pc, "corrected_depth", side_effect=lambda fx, fy, t, p: p.copy()):
            source = Path(tmp) / "0123ABCD.bscan"
            source.write_bytes(packet())
            pc.process(source, multi_view_refine=True)
            solve.assert_not_called()


class NearWeightTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        pc.runtime()

    @staticmethod
    def cameras(n=4):
        t = np.tile(np.eye(4), (n, 1, 1))
        t[:, 0, 3] = np.arange(n) * .08
        z = np.full((n, 128, 160), 10_000, np.uint16)
        return t, z

    def test_same_center_or_only_one_other_position_is_not_support(self):
        t, z = self.cameras()
        for keep in (1, 2):
            t[keep:] = t[0]
            self.assertTrue(all(v is None for v in pc._near_weight_pass(60., 60., t, z)))
            t, z = self.cameras()

    def test_only_measured_interiors_in_range_gain_weight(self):
        t, z = self.cameras()
        z[0, 40, 66] = 0
        z[0, 60, 66] = 7000
        old, pose = z.copy(), t.copy()
        extra = list(pc._near_weight_pass(60., 60., t, z))
        self.assertEqual(len(extra), len(t))
        for i, layer in enumerate(extra):
            self.assertIsNotNone(layer)
            self.assertEqual(layer.dtype, np.uint16)
            self.assertEqual(layer[55, 72], 10_000)
            self.assertEqual(layer[20, 150], 0)  # Beyond 1.6 m along the ray.
            self.assertFalse(layer[0].any())
            self.assertTrue(np.array_equal(layer[layer != 0], z[i][layer != 0]))
        for y in (40, 60):
            self.assertFalse(extra[0][y, 65:68].any())
            self.assertFalse(extra[0][y-1:y+2, 66].any())
        self.assertTrue(np.array_equal(z, old))
        self.assertTrue(np.array_equal(t, pose))

    def test_any_valid_disagreement_blocks_boost_even_with_two_matching_peers(self):
        t, z = self.cameras()
        self.assertEqual(next(pc._near_weight_pass(60., 60., t, z))[64, 80], 10_000)
        z[-1, :, :] = 11_000
        a = next(pc._near_weight_pass(60., 60., t, z))
        self.assertTrue(a is None or a[64, 80] == 0)

    def test_no_far_or_tiny_patch_and_no_invented_pixels(self):
        t, z = self.cameras()
        z[:] = 16_501
        self.assertTrue(all(a is None for a in pc._near_weight_pass(60., 60., t, z)))
        z[:] = 0
        z[:, 62:67, 35:62] = 10_000
        z[:, :, 50:] = 0
        self.assertTrue(all(a is None for a in pc._near_weight_pass(60., 60., t, z)))

    def test_standard_mode_never_calls_extra_weighting(self):
        with tempfile.TemporaryDirectory() as tmp, patch.object(pc, "_near_weight_pass") as weight:
            source = Path(tmp) / "0123ABCD.bscan"
            source.write_bytes(packet())
            pc.process(source)
            weight.assert_not_called()


class GuidedRouteTests(unittest.TestCase):
    def run_route(self, entries, interactive=True):
        with patch.object(pc.sys.stdin, "isatty", return_value=interactive), \
                patch.object(pc, "runtime") as run, patch.object(pc, "transfer") as transfer, \
                patch.object(pc, "Standby") as wait, patch("builtins.input", side_effect=entries), \
                patch("builtins.print"), patch.object(pc.sys, "argv", ["tool", "--guide"]):
            pc.main()
            return run, transfer, wait

    def test_guide_manual_cannot_inject_code_or_package(self):
        for method in ("", "1", "2"):
            run, transfer, wait = self.run_route(["2", method])
            run.assert_called_once()
            wait.assert_not_called()
            transfer.assert_called_once_with(None, None, None, multi_view_refine=method == "2")

    def test_single_wait_does_not_reuse_consent(self):
        for i, package in enumerate(("com.blankcanvas.spatial.studio", pc.VIBE_PACKAGE,
                                     "com.blankcanvas.spatial.contour"), 1):
            for method in ("", "2"):
                run, transfer, wait = self.run_route(["1", str(i), method])
                transfer.assert_not_called()
                wait.assert_called_once_with(None, package, multi_view_refine=method == "2")
                wait.return_value.run.assert_called_once_with()

    def test_cancel_invalid_empty_and_offline_do_not_touch_usb(self):
        for answers in (["0"], ["", "yeS", "0"], ["1", "0"], ["1", "127", "2", "0"],
                        ["3"], ["2", "not-a-method", "0"]):
            run, transfer, wait = self.run_route(answers)
            transfer.assert_not_called()
            wait.assert_not_called()

    def test_no_redirected_consent_or_extra_options(self):
        with self.assertRaises(ValueError):
            self.run_route(["1", "1", "1"], False)
        with patch.object(pc.sys, "argv", ["tool", "--guide", "--code", "A1234567"]), \
                patch.object(pc, "guide") as show:
            with self.assertRaises(ValueError):
                pc.main()
            show.assert_not_called()


if __name__ == "__main__":
    unittest.main()
