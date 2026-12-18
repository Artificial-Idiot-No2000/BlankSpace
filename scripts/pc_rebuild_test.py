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
        self.other = next(s for s in pc.STANDBY_PACKAGES if s != package)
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
        cmd = args[4]
        assert len(args) == 5 and self.d in cmd
        assert all(x not in cmd for x in ("ls ", "find ", "rm -r", "*", "DCIM", "spatial/files"))
        if "rm -f " in cmd:
            assert "BWAIT001 " + self.nonce in cmd and "rmdir " + self.d in cmd
            assert ".bscan" not in cmd and ".bmesh" not in cmd
            self.events.append("cleanup")
            return ""
        assert self.other in cmd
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

    def test_both_versions_do_one_atomic_handoff_and_clear_temp(self):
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
            for argv in ([], ["--package", "com.blankcanvas.spatial"],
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


if __name__ == "__main__":
    unittest.main()
