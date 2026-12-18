"""白描 Windows 离线重建。双击 pc_rebuild.cmd 选择 USB，或拖入一份 .bscan。"""
import argparse
import hashlib
import importlib.util
import multiprocessing
import os
from pathlib import Path
import re
import secrets
import shutil
import struct
import subprocess
import sys
import tempfile
from time import perf_counter, sleep

HERE = Path(__file__).resolve().parent
PACKAGES = ("com.blankcanvas.spatial.contour", "com.blankcanvas.spatial", "com.blankcanvas.spatial.studio")
STANDBY_PACKAGES = ("com.blankcanvas.spatial.studio", "com.blankcanvas.spatial.contour")
STANDBY_SECONDS = 600
WIDTH, HEIGHT = 160, 128
GRID_MM = 25
MAX_VERTICES = 60_000
MAX_FACES = 90_000
# The stream stores right-handed Y-up metres. Depth is top-down axial Z
# in units of 0.1 mm. The 128-bit nonce distinguishes identical rescans.
SCAN_HEADER = struct.Struct(">8s16sIIff")
MESH_HEADER = struct.Struct(">8s32sIII")
MAX_SCAN = SCAN_HEADER.size + 180 * (9 * 4 + WIDTH * HEIGHT * 2) + 32


def require(condition, message):
    if not condition:
        raise ValueError(message)


def runtime():
    """Use the CPU extension from an installed Open3D wheel without the web GUI."""
    global np, o3d, dll_path
    os.environ.setdefault("OMP_NUM_THREADS", "2")
    os.environ.setdefault("OPENBLAS_NUM_THREADS", "1")
    try:
        import numpy as np
        if sys.platform != "win32":
            import open3d as o3d
            return
        spec = importlib.util.find_spec("open3d")
        folder = os.getenv("BAIMIAO_OPEN3D")
        if not folder and spec and spec.origin:
            folder = str(Path(spec.origin).parent)
        if not folder:
            config = HERE.parent / "app/build/pc-rebuild/open3d.txt"
            if config.is_file():
                folder = config.read_text(encoding="utf-8-sig").strip()
        if not folder:
            raise ImportError("open3d")
        package = Path(folder)
        if not package.is_absolute() or not (package / "cpu").is_dir():
            raise ImportError("Open3D CPU")
        dll_path = os.add_dll_directory(str(package))
        sys.path.insert(0, str(package / "cpu"))
        try:
            import pybind as o3d
        finally:
            sys.path.pop(0)
        o3d.pipelines.integration.ScalableTSDFVolume
    except (OSError, ImportError, AttributeError) as exc:
        raise ValueError("缺少匹配的 NumPy 或 Open3D CPU 库。请按 pc_rebuild.md 配置 64 位 Python 3.10–3.12。") from exc


def load_scan(path, expected=None):
    require(path.suffix.lower() == ".bscan", "请拖入头显导出的 .bscan 文件。")
    with path.open("rb") as stream:
        raw = stream.read(MAX_SCAN + 1)
    require(SCAN_HEADER.size + 32 < len(raw) <= MAX_SCAN, "文件太短或过大，请重新复制。")
    digest = hashlib.sha256(raw[:-32]).digest()
    require(digest == raw[-32:], "文件校验失败，请等待复制完成后重试。")
    magic, nonce, count, budget, fx, fy = SCAN_HEADER.unpack_from(raw)
    code = nonce[:4].hex().upper()
    require(magic == b"BSCAN001" and (expected is None or code == expected), "版本或本次编号不匹配。")
    require(5 <= count <= 180 and 4_000 <= budget <= MAX_FACES and 50 <= fx <= 82 and 50 <= fy <= 82,
            "采集参数不正确，请重扫。")
    dtype = np.dtype([("pose", ">f4", (3, 3)), ("depth", ">u2", (HEIGHT, WIDTH))])
    require(len(raw) == SCAN_HEADER.size + count * dtype.itemsize + 32, "视角数据不完整。")
    frames = np.frombuffer(raw, dtype, count, offset=SCAN_HEADER.size)
    pixels = frames["depth"]
    valid = (pixels >= 3500) & (pixels <= 55000)
    require(np.all(valid | (pixels == 0)) and np.min(valid.sum(axis=(1, 2))) >= 360, "有效深度不足。")
    poses = frames["pose"].astype(np.float64)
    require(np.isfinite(poses).all() and np.max(np.abs(poses[:, 0])) <= 1000, "位姿超出范围。")
    eye, forward, up = poses.transpose(1, 0, 2)
    # Open3D looks down +Z with +Y down. Invert camera-to-world exactly
    # once. No centering, scale fitting, normalization of room size or yaw.
    matrices = np.repeat(np.eye(4)[None, :, :], count, axis=0)
    matrices[:, :3, :3] = np.stack([np.cross(forward, up), -up, forward], axis=2)
    matrices[:, :3, 3] = eye
    axes = matrices[:, :3, :3]
    require(np.max(np.abs(axes.transpose(0, 2, 1) @ axes - np.eye(3))) < .022, "视角坐标轴无效。")
    require(len({hashlib.sha256(z).digest() for z in pixels}) == count, "检测到重复深度，请重新采集。")
    delta = eye[:, None] - eye[None, :]
    sideways = np.linalg.norm(np.cross(delta, forward[:, None]), axis=-1)
    linked = (forward @ forward.T >= .499) & (np.linalg.norm(delta, axis=-1) <= 1.101)
    require(np.any(linked & (np.minimum(sideways, sideways.T) >= .069)),
            "缺少横移，请从不同位置观察同一处。")
    return code, digest, budget, fx, fy, np.linalg.inv(matrices), pixels


def check_extent(transforms, pixels, fx, fy):
    """Reject dispersed or corrupted inputs before native TSDF allocation.
    Each 16³ block of the 25 mm volume spans 40 cm along a world axis.
    """
    y, x = np.indices((HEIGHT, WIDTH))
    rays = np.stack(((x - (WIDTH - 1) * .5) / fx, (y - (HEIGHT - 1) * .5) / fy, np.ones_like(y)), axis=-1)
    occupied = set()
    for transform, z in zip(np.linalg.inv(transforms), pixels):
        use = z > 0
        camera = rays[use] * (z[use, None] / 10_000.)
        world = camera @ transform[:3, :3].T + transform[:3, 3]
        a, b, c = np.floor(world.T / .4).astype(np.int64)
        occupied.update(np.unique((a * 8192 + b) * 8192 + c))
        require(len(occupied) <= 10_000, "深度分布过于分散，请改用本机融合或缩小扫描范围。")


def bounded_triangles(raw, compact, budget):
    """QEM can collapse a measured plane into a few metre-wide triangles.
    Retessellate those faces instead of dropping an entire drawing surface.
    Every new midpoint must have a nearby original TSDF sample. The device
    independently checks edge lengths, observations and exclusion regions.
    """
    points = np.asarray(compact.vertices, dtype=np.float32)
    faces = np.asarray(compact.triangles, dtype=np.int32)
    tri = points[faces]
    edges = tri - np.roll(tri, 1, axis=1)
    cross = np.cross(edges[:, 0], edges[:, 1])
    valid = np.sum(cross ** 2, axis=1) > 1.1e-14
    limit_sq = .0899
    short = np.max(np.sum(edges ** 2, axis=2), axis=1) <= limit_sq
    accepted = faces[short & valid]
    long_faces = faces[~short & valid]
    if len(long_faces):
        # Split the longest edge first. Adjacent faces share the same midpoint
        # index even if they reach the edge by different bisection sequences.
        tree = o3d.geometry.KDTreeFlann(raw)
        additions, splits, extra = [], {}, []
        def point(i):
            return points[i] if i < len(points) else additions[i-len(points)]
        def supported(p):
            n, _, ds = tree.search_knn_vector_3d(p.astype(float), 1)
            return n == 1 and ds[0] <= (GRID_MM * .0016)**2
        queue = long_faces.tolist()
        while queue:
            if len(extra) + len(queue) + len(accepted) > budget * 2:
                # Force a coarser pass without retaining an unbounded queue.
                return None
            a, b, c = queue.pop()
            x, y, z = point(a), point(b), point(c)
            e, f, g = y-x, z-y, x-z
            ab, bc, ca = e @ e, f @ f, g @ g
            if max(ab, bc, ca) <= limit_sq:
                if supported((x+y+z) / 3):
                    extra.append((a,b,c))
                continue
            if bc >= ab and bc >= ca:
                a, b, c = b, c, a
            elif ca >= ab:
                a, b, c = c, a, b
            key = min(a,b), max(a,b)
            if key not in splits:
                mid = (point(a) + point(b)) * .5
                if supported(mid):
                    splits[key] = len(points) + len(additions)
                    additions.append(mid)
                else:
                    splits[key] = -1
            idx = splits[key]
            if idx >= 0:
                queue.extend(((a,idx,c), (idx,b,c)))
        if extra:
            pts = np.concatenate((points, np.asarray(additions, dtype=np.float32)))
            sub = np.asarray(extra, dtype=np.int32)
            a, b, c = pts[sub].transpose(1,0,2)
            sub = sub[np.sum(np.cross(b-a, c-a)**2, axis=1) > 1.1e-14]
            points, accepted = pts, np.concatenate((accepted, sub))
    used = np.zeros(len(points), dtype=bool)
    used[accepted] = True
    remap = np.cumsum(used, dtype=np.int32) - 1
    return points[used], remap[accepted]


def reconstruct(budget, fx, fy, transforms, pixels):
    check_extent(transforms, pixels, fx, fy)
    api = o3d.pipelines.integration
    volume = api.ScalableTSDFVolume(GRID_MM * .001, GRID_MM * .003,
                                    api.TSDFVolumeColorType.NoColor, depth_sampling_stride=1)
    lens = o3d.camera.PinholeCameraIntrinsic(WIDTH, HEIGHT, fx, fy, (WIDTH-1)*.5, (HEIGHT-1)*.5)
    # Open3D's RGBD API takes a color plane even in NoColor mode.
    blank = o3d.geometry.Image(np.zeros((HEIGHT, WIDTH, 3), dtype=np.uint8))
    for i, (z, transform) in enumerate(zip(pixels, transforms), 1):
        depth = o3d.geometry.Image(z.astype(np.uint16))
        frame = o3d.geometry.RGBDImage.create_from_color_and_depth(
            blank, depth, depth_scale=10_000., depth_trunc=5.5001, convert_rgb_to_intensity=False)
        volume.integrate(frame, lens, transform)
        if i % 40 == 0 or i == len(pixels):
            print(f"融合深度  {i} / {len(pixels)}", flush=True)
    original = volume.extract_triangle_mesh()
    del volume
    print(f"整理表面  {len(original.triangles):,} 个原始三角形", flush=True)
    # Remove tiny disconnected islands. Never fill holes or invent the
    # back of an object. Preserve a single indexed mesh for vertex paint.
    if len(original.triangles):
        labels, counts, _ = original.cluster_connected_triangles()
        original.remove_triangles_by_mask(np.asarray(counts)[np.asarray(labels)] < 12)
        original.remove_unreferenced_vertices()
    limit = budget
    for _ in range(5):
        mesh = original if len(original.triangles) <= limit else original.simplify_quadric_decimation(limit)
        mesh.remove_degenerate_triangles().remove_duplicated_triangles().remove_unreferenced_vertices()
        bounded = bounded_triangles(original, mesh, budget)
        if bounded is None:
            limit //= 2
            continue
        points, faces = bounded
        if len(points) <= MAX_VERTICES and len(faces) <= budget:
            require(len(faces) >= 48, "连续表面太少，请增加重叠视角。")
            return points, faces
        # Leave room for measured long-edge subdivisions as well as for the
        # independent vertex ceiling. Do not cut a hole to fit the transfer.
        fraction = min(.98, budget / len(faces), MAX_VERTICES / len(points))
        limit = int(limit * fraction * .96)
    raise ValueError("网格过于分散，请在头显改用本机融合。")


def process(source, expected=None, expected_digest=None):
    start = perf_counter()
    code, digest, budget, fx, fy, transforms, pixels = load_scan(source, expected)
    if expected_digest is not None:
        require(digest == expected_digest, "头显任务与本次握手的摘要不符，已停止。")
    target = source.with_name(code + ".bmesh")
    require(not target.exists(), f"{target.name} 已存在，为避免覆盖，请先移走旧文件。")
    print(f"本次编号  {code}    {len(pixels)} 个视角    仅在本机计算", flush=True)
    points, faces = reconstruct(budget, fx, fy, transforms, pixels)
    payload = (MESH_HEADER.pack(b"BMESH001", digest, GRID_MM, len(points), len(faces)) +
               points.astype(">f4").tobytes() + faces.astype(">i4").tobytes())
    with target.open("xb") as stream:
        stream.write(payload)
        stream.write(hashlib.sha256(payload).digest())
    print(f"重建用时  {perf_counter()-start:.1f} 秒    {len(faces):,} 个三角形", flush=True)
    return target


def find_adb():
    roots = [os.getenv("ANDROID_HOME"), os.getenv("ANDROID_SDK_ROOT")]
    if os.getenv("LOCALAPPDATA"):
        roots.append(str(Path(os.environ["LOCALAPPDATA"]) / "Android/Sdk"))
    for root in roots:
        if root:
            exe = Path(root) / "platform-tools/adb.exe"
            if exe.is_file():
                return str(exe)
    exe = shutil.which("adb")
    require(exe, "未找到 Android SDK Platform Tools。可改为手动复制 .bscan 文件。")
    return exe


def select_serial(listing, wanted):
    devices = []
    for line in listing.splitlines():
        fields = line.split()
        if len(fields) < 2 or fields[1] != "device":
            continue
        serial = fields[0]
        if not re.fullmatch(r"[A-Za-z0-9_-]+", serial) or re.search(r"emulator|x86|ranchu|goldfish", line, re.I):
            continue
        if not wanted or wanted == serial:
            devices.append(serial)
    require(devices, "未找到已授权的 USB 真机，请检查数据线、调试授权或改用文件模式。")
    require(len(devices) == 1, "检测到多台设备。请拔下其他设备，或用 --serial 指定头显序列号。")
    return devices[0]


def call(*args, timeout=45):
    result = subprocess.run(args, capture_output=True, timeout=timeout, encoding="utf-8", errors="replace")
    require(result.returncode == 0, "USB 传输失败，请核对设备、编号和应用版本，确认头显仍在等待。")
    return result.stdout.strip()


def verify_pico(target):
    def prop(name):
        return call(*target, "shell", "getprop", name)

    model = prop("ro.product.model")
    identity = " ".join([model, prop("ro.product.manufacturer"), prop("ro.product.brand")])
    require(prop("ro.kernel.qemu") != "1" and prop("ro.boot.qemu") != "1" and
            "arm64-v8a" in prop("ro.product.cpu.abilist").split(",") and
            ("pico" in identity.lower() or
             "com.picovr.permission.SPATIAL_DATA" in call(*target, "shell", "pm", "list", "permissions")),
            "目标未识别为 PICO 真机，未传输文件。")
    return model


def transfer(serial, code, package):
    adb = find_adb()
    serial = select_serial(call(adb, "devices", "-l"), serial)
    target = (adb, "-s", serial)
    model = verify_pico(target)
    print(f"USB 头显  {model}    {serial}")
    if code is None:
        code = input("请输入头显上的 8 位编号，同意本次深度与位姿传输，回车确认  ")
    code = code.strip().upper()
    require(re.fullmatch(r"[0-9A-F]{8}", code), "编号应为 8 个数字或 A–F 字母。")
    def stem(name):
        return f"/sdcard/Android/data/{name}/files/PcRebuild/{code}"
    if package is None:
        # Probe only this exact validated job in the three known application
        # directories. Never list a folder or open another user's latest task.
        matches = []
        for name in PACKAGES:
            candidate = stem(name) + ".bscan"
            if call(*target, "shell", "if test -f " + candidate + "; then echo ready; fi") == "ready":
                matches.append(name)
        require(matches, "未找到对应编号，请保持头显在等待中并核对编号。")
        require(len(matches) == 1, "多个版本正在使用这个编号，请通过 --package 指定版本。")
        package = matches[0]
    require(package in PACKAGES, "不支持的应用版本。")
    base = stem(package)
    with tempfile.TemporaryDirectory(prefix="baimiao-") as tmp:
        source = Path(tmp) / (code + ".bscan")
        call(*target, "pull", base + ".bscan", str(source))
        mesh = process(source, code)
        # A canceled job deletes its input. Check this before returning a
        # mesh to the device, even if ADB reconnected while the CPU was busy.
        call(*target, "shell", "test", "-f", base + ".bscan")
        call(*target, "push", str(mesh), base + ".bmesh")
    print("回传完成。请在头显检查贴合与试画。")


def standby_device(listing, wanted):
    """--serial may only narrow the sole device. Never follow a reconnect."""
    rows = [s.strip() for s in listing.splitlines()
            if s.strip() and s.strip() != "List of devices attached"]
    require(len(rows) == 1, "单次等待只允许连接一台设备。请断开其他设备及模拟器。")
    serial = select_serial(listing, wanted)
    ids = re.findall(r"(?:^|\s)transport_id:([1-9][0-9]*)(?=\s|$)", rows[0])
    require(len(ids) == 1, "无法固定本次 USB 连接，请更新 Platform Tools 或手输编号。")
    return serial, ids[0]


def _compute_once(source, code, digest):
    # A single cancellable child operates only on the private temporary file.
    # Never interpret a command line, module or local path from the headset.
    runtime()
    process(source, code, digest)


class Standby:
    """One explicit, expiring invitation. No directory listings or job queue."""

    def __init__(self, serial, package):
        require(package in STANDBY_PACKAGES, "单次等待须用 --package 明确选择参赛版或体验版。")
        self.adb = find_adb()
        self.device = standby_device(call(self.adb, "devices", "-l"), serial)
        self.target = (self.adb, "-s", self.device[0])
        require(call(self.adb, "-d", "get-serialno") == self.device[0], "只支持唯一的 USB 直连头显。")
        self.model = verify_pico(self.target)
        self.package = package
        require(call(*self.target, "shell", "pm", "path", package).startswith("package:"),
                "未检测到所选版本，请先安装并打开对应应用。")
        other = next(p for p in STANDBY_PACKAGES if p != package)
        self.files = f"/sdcard/Android/data/{package}/files"
        self.base = self.files + "/PcRebuild"
        self.path = self.base + "/standby-v1"
        self.other = f"/sdcard/Android/data/{other}/files/PcRebuild/standby-v1"
        self.claimed = False

    def remaining(self):
        left = self.deadline - perf_counter()
        require(left > 0, "10 分钟单次授权已过期，请重新发起。")
        return left

    def link(self, cleanup=False):
        timeout = 5 if cleanup else min(10, self.remaining())
        listing = call(self.adb, "devices", "-l", timeout=timeout)
        require(standby_device(listing, None) == self.device, "USB 连接已改变，已停止。")

    def send(self, *args):
        self.link()
        return call(*self.target, *args, timeout=min(45, self.remaining()))

    @staticmethod
    def exact(path, text):
        # wc catches extra newlines even though adb console output is stripped.
        return (f"test -f {path} && test ! -L {path} && "
                f'test "$(wc -c < {path})" -eq {len(text)} && '
                f"""test "$(head -c {len(text)} {path})" = '{text}'""")

    def own(self, temporary=False):
        d = self.path
        name = "request.tmp" if temporary else "request"
        return (f"test -d {d} && test ! -L {d} && " +
                self.exact(d + "/" + name, self.request))

    def exclusive(self):
        return f"test ! -e {self.other} && test ! -L {self.other}"

    def live(self):
        d = self.path
        return (f"{self.own()} && {self.exclusive()} && test ! -e {d}/cancel && "
                f"test ! -L {d}/cancel && test ! -L {d}/claimed && test ! -L {d}/ready")

    def wait(self):
        d = self.path
        while True:
            note = self.send("shell",
                f"{self.live()} && if test -e {d}/ready; then "
                f"test -f {d}/claimed && test -f {d}/ready && "
                f'test "$(wc -c < {d}/ready)" -eq 115 && head -c 115 {d}/ready; '
                f"elif test -e {d}/claimed; then test -f {d}/claimed && echo claimed; "
                "else echo waiting; fi")
            if note in ("waiting", "claimed"):
                require(not self.claimed or note == "claimed", "头显已撤回任务。")
                if note == "claimed" and not self.claimed:
                    print("头显已领取本次请求，正在准备深度。", flush=True)
                    self.claimed = True
                sleep(min(1.5, self.remaining()))
                continue
            match = re.fullmatch(r"BREADY01 ([0-9A-F]{32}) ([0-9A-F]{8}) ([0-9A-F]{64})", note)
            require(match and match[1] == self.nonce, "收到不匹配或不完整的单次握手，已停止。")
            # Only strict uppercase hexadecimal fields make it into a path or shell test.
            self.note = note
            self.code = match[2]
            self.digest = bytes.fromhex(match[3])
            self.scan = self.base + "/" + self.code + ".bscan"
            self.mesh = self.base + "/" + self.code + ".bmesh"
            return

    def active(self):
        return (f"{self.live()} && test -f {self.path}/claimed && " +
                self.exact(self.path + "/ready", self.note) +
                f" && test -f {self.scan} && test ! -L {self.scan} && "
                f"test ! -e {self.mesh} && test ! -L {self.mesh}")

    def compute(self, source):
        worker = multiprocessing.get_context("spawn").Process(
            target=_compute_once, args=(source, self.code, self.digest))
        worker.start()
        try:
            while worker.is_alive():
                worker.join(min(1.5, self.remaining()))
                if worker.is_alive():
                    self.send("shell", self.active())
            require(worker.exitcode == 0, "电脑重建未完成，请检查上方提示。")
        finally:
            if worker.is_alive():
                worker.terminate()
            worker.join()
            worker.close()

    def exchange(self):
        stage = self.path + "/mesh.tmp"
        with tempfile.TemporaryDirectory(prefix="baimiao-") as tmp:
            source = Path(tmp) / (self.code + ".bscan")
            self.send("shell", self.active() + f' && test "$(wc -c < {self.scan})" -le {MAX_SCAN}')
            self.send("pull", self.scan, str(source))
            # Verify before launching the worker and again when it loads the scan.
            _, digest, budget, *_ = load_scan(source, self.code)
            require(digest == self.digest, "扫描数据已改变，已停止。")
            self.send("shell", self.active())
            self.compute(source)
            mesh = source.with_suffix(".bmesh")
            size = mesh.stat().st_size
            require(MESH_HEADER.size + 32 < size <= MESH_HEADER.size + 12*(MAX_VERTICES + budget) + 32,
                    "电脑生成的结果大小异常。")
            data = mesh.read_bytes()
            magic, digest, grid, n, t = MESH_HEADER.unpack_from(data)
            require(magic == b"BMESH001" and digest == self.digest and grid == GRID_MM and
                    3 <= n <= MAX_VERTICES and 48 <= t <= budget and
                    size == MESH_HEADER.size + 12*(n+t) + 32 and
                    hashlib.sha256(data[:-32]).digest() == data[-32:], "回传前网格校验失败。")
            self.send("shell", self.active() + f" && test ! -e {stage} && test ! -L {stage}")
            self.send("push", str(mesh), stage)
            # The app sees a complete mesh only after this last ownership check.
            self.send("shell", self.active() + f" && test -f {stage} && test ! -L {stage} && "
                      f'test "$(wc -c < {stage})" -eq {size} && '
                      f"mv -n {stage} {self.mesh} && test ! -e {stage}")

    def cleanup(self):
        # Remove only our own fixed markers, including a reservation which
        # lost a race to the other package before the request was published.
        d = self.path
        try:
            self.link(cleanup=True)
            call(*self.target, "shell",
                 f"if test -e {d}/request; then {self.own()} && "
                 f"rm -f {d}/request {d}/ready {d}/ready.tmp {d}/claimed {d}/cancel {d}/mesh.tmp; "
                 f"else {self.own(temporary=True)} && rm -f {d}/request.tmp; fi && rmdir {d}", timeout=5)
        except (ValueError, OSError, subprocess.TimeoutExpired):
            print(f"未能确认清理。确认等待已结束后，请检查 {d}。", file=sys.stderr)

    def run(self):
        print(f"USB 头显  {self.model}    {self.device[0]}\n应用  {self.package}")
        print("仅同意本机在接下来 10 分钟内接收下一次新重建的深度和位姿，回传一次网格。"
              "不传照片。请保持 USB 连接，随时按 Ctrl+C 停止。")
        require(sys.stdin is not None and sys.stdin.isatty(), "请在交互式终端中亲自确认。")
        require(input("同意请键入 YES 并回车，其他输入取消  ").strip() == "YES", "未授权，已停止。")
        self.deadline = perf_counter() + STANDBY_SECONDS
        self.nonce = secrets.token_hex(16).upper()
        self.request = "BWAIT001 " + self.nonce
        d = self.path
        # mkdir serializes invitations in one package. Check the *other* fixed
        # package again AFTER acquiring our own directory, before publication.
        self.send("shell", f"{self.exclusive()} && test -d {self.files} && test ! -L {self.files} && "
                  f"test ! -L {self.base} && mkdir -p {self.base} && mkdir {d} && "
                  f"printf '%s' '{self.request}' > {d}/request.tmp")
        try:
            self.send("shell", f"{self.exclusive()} && {self.own(temporary=True)} && "
                      f"mv -n {d}/request.tmp {d}/request && test ! -e {d}/request.tmp")
            print("已就绪。请戴好头显，在行走精扫中选择一次「电脑重建」。", flush=True)
            self.wait()
            self.exchange()
        finally:
            self.cleanup()
        print("单次回传完成。请在头显检查贴合与试画。")


def main():
    parser = argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
    parser.add_argument("scan", nargs="?", type=Path, help="本机 .bscan 文件")
    parser.add_argument("--serial", help="USB 真机序列号")
    parser.add_argument("--code", help="头显当前显示的 8 位编号")
    parser.add_argument("--package", choices=PACKAGES, help="默认只检查当前编号，自动匹配应用版本")
    parser.add_argument("--check", action="store_true", help="只检查本机计算环境，不访问头显")
    parser.add_argument("--standby-once", action="store_true", help="等待下一笔新任务，需明确指定参赛版或体验版")
    args = parser.parse_args()
    if args.standby_once:
        require(args.package in STANDBY_PACKAGES and args.code is None and args.scan is None and not args.check,
                "单次等待需指定 --package 参赛版或体验版，不能和文件、--code 或 --check 混用。")
    runtime()
    if args.standby_once:
        Standby(args.serial, args.package).run()
    elif args.check:
        print(f"计算环境就绪    Python {sys.version.split()[0]}    NumPy {np.__version__}    Open3D CPU")
    elif args.scan:
        require(not args.code and not args.serial, "文件模式请只传入一个 .bscan 文件路径。")
        output = process(args.scan)
        print("请将下方文件复制回头显的 PcRebuild 文件夹，保留原文件名。")
        print(output)
    else:
        transfer(args.serial, args.code, args.package)


if __name__ == "__main__":
    try:
        main()
    except (KeyboardInterrupt, EOFError):
        raise SystemExit("已停止。可在头显改用本机融合。")
    except (ValueError, OSError, RuntimeError, subprocess.TimeoutExpired, MemoryError) as error:
        raise SystemExit(f"未完成重建。{error}\n可在头显改用本机融合。")
