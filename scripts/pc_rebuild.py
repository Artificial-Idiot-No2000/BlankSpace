"""零色空间 Windows 离线重建。双击 pc_rebuild.cmd 选择 USB，或拖入一份 .bscan。"""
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
VIBE_PACKAGE = "com.blankcanvas.spatial"
STANDBY_PACKAGES = ("com.blankcanvas.spatial.studio", "com.blankcanvas.spatial.contour", VIBE_PACKAGE)
STANDBY_SECONDS = 600
WIDTH, HEIGHT = 160, 128
GRID_MM = 25
MAX_VERTICES = 60_000
MAX_FACES = 90_000
COVERAGE_HINT = "有两个视角支持的表面太少，已停止回传。请从侧面补扫同一片区域，或在头显改用本机融合。"
CPU_HINT = "缺少匹配的 NumPy 或 Open3D CPU 库。请按 pc_rebuild.md 配置 64 位 Python 3.10–3.12。"
EXTENT_HINT = "深度分布过于分散，请改用本机融合或缩小扫描范围。"
SURFACE_HINT = "连续表面太少，请增加重叠视角。"
FRAGMENTS_HINT = "网格过于分散，请在头显改用本机融合。"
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
        raise ValueError(CPU_HINT) from exc


def load_scan(path, expected=None, *, with_poses=False):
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
    result = code, digest, budget, fx, fy, np.linalg.inv(matrices), pixels
    return result + (poses,) if with_poses else result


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
        require(len(occupied) <= 10_000, EXTENT_HINT)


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


def _depth_geometry(fx, fy, transforms, pixels):
    height, width = pixels.shape[1:]
    y, x = np.indices((height, width), dtype=np.float32)
    cx, cy = (width - 1)*.5, (height - 1)*.5
    rays = np.stack([(x-cx)/fx, (y-cy)/fy, np.ones_like(x)]).reshape(3, -1)
    world = np.linalg.inv(transforms)
    z = pixels.astype(np.float32) * .0001
    return world, world[:, :3, 3], world[:, :3, 2], z, rays, (fx, fy, cx, cy)


def _depth_peers(k, eye, forward, limit):
    """Discard duplicate camera positions and views with insufficient parallax."""
    delta = eye - eye[k]
    side = np.linalg.norm(np.cross(delta, forward[k]), axis=1)
    dist = np.linalg.norm(delta, axis=1)
    facing = forward @ forward[k]
    rank = dist + .55*(1-facing)
    near = np.flatnonzero((side > .045) & (dist < 1.1) & (facing > .68))
    indices = []
    for j in near[np.argsort(rank[near])]:
        if len(indices) >= limit:
            break
        if not indices or np.all(np.sum((eye[indices]-eye[j])**2, axis=1) > .045**2):
            indices.append(j)
    return indices


def _project_depth(rays, points, target, extrinsic, intrinsics, *, planes=False):
    """Bilinear depth residual and first derivative along each source ray."""
    fx, fy, cx, cy = intrinsics
    h, w = target.shape
    direction = extrinsic[:3, :3] @ rays
    a, b, c = direction*points + extrinsic[:3, 3:]
    safe = np.maximum(.25, c)
    u = a*(fx/safe) + cx
    v = b*(fy/safe) + cy
    subset = np.flatnonzero((u >= 0) & (v >= 0) & (u < w-1) & (v < h-1) & (c > .35))
    x = u[subset].astype(np.int32)
    y = v[subset].astype(np.int32)
    dx = u[subset] - x.astype(np.float32)
    dy = v[subset] - y.astype(np.float32)
    p, q = target[y, x], target[y, x+1]
    r, s = target[y+1, x], target[y+1, x+1]
    lo = np.minimum(np.minimum(p, q), np.minimum(r, s))
    hi = np.maximum(np.maximum(p, q), np.maximum(r, s))
    gradient = q-p
    mixed = p-q-r+s
    measured = p + dx*gradient + dy*(r-p + dx*mixed)
    gx = gradient + dy*mixed
    gy = r-p + dx*mixed
    tx, ty, tz = direction[:, subset]
    z = c[subset]
    slope = tz - ((tx-(a[subset]/z)*tz)*(fx/z)*gx + (ty-(b[subset]/z)*tz)*(fy/z)*gy)
    ok = (lo > 0) & (hi-lo < .018 + .028*z) & (slope > .65) & (slope < 1.5)
    if planes:
        nx = -gx * (fx/z)
        ny = -gy * (fy/z)
        normal = np.stack((nx, ny, 1. - (a[subset]*nx + b[subset]*ny)/z), axis=1)[ok]
        norm = np.linalg.norm(normal, axis=1)
        return subset[ok], (measured-z)[ok]/norm, normal/norm[:, None]
    return subset[ok], (measured-z)[ok], slope[ok], measured[ok]


def _depth_interior(z):
    """Keep the four neighbors valid and close in depth, leaving the mask boundary alone."""
    center = z[1:-1, 1:-1]
    limit = .018 + .028*center
    good = np.zeros_like(z, dtype=bool)
    good[1:-1, 1:-1] = (
        (center > 0) & (abs(center-z[:-2, 1:-1]) < limit) & (abs(center-z[2:, 1:-1]) < limit)
        & (abs(center-z[1:-1, :-2]) < limit) & (abs(center-z[1:-1, 2:]) < limit))
    return good.reshape(-1)


def _pair_table(transforms, geometry):
    """Samples on measured surfaces, never in a depth hole or at a discontinuity."""
    world, eye, forward, z, rays, intrinsics = geometry
    records = []
    for k in range(len(z)):
        peers = _depth_peers(k, eye, forward, 12)
        ids = np.flatnonzero(_depth_interior(z[k]))
        if len(ids) < 160:
            continue
        ids = ids[::max(1, (len(ids)+799)//800)]
        points = z[k].reshape(-1)[ids]
        origins = np.ascontiguousarray(rays[:, ids])
        for j in peers:
            mat = (transforms[j] @ world[k]).astype(np.float32)
            ii, res, slope, obs = _project_depth(origins, points, z[j], mat, intrinsics)
            # For z -> z + b + m*z, the linearized residual in the second
            # camera is r - (slope-1)*b - (slope*z - obs)*m. A change in
            # translation scale is confounded with m. Never apply m.
            a = slope - 1
            b = slope*points[ii] - obs
            keep = np.flatnonzero((np.abs(res) < .060) & (np.abs(a) > .11))
            if len(keep) < 16:
                continue
            if len(keep) > 192:
                keep = keep[np.arange(192) * len(keep) // 192]
            block = np.empty((len(keep), 5), dtype=np.float32)
            block[:, 0] = a[keep]
            block[:, 1] = b[keep]
            block[:, 2] = res[keep] * 1000
            block[:, 3] = k
            block[:, 4] = j
            records.append(block)
    return np.concatenate(records) if records else np.empty((0, 5), dtype=np.float32)


def _estimate_bias(a, b, e):
    """Robust fit for a shared offset plus nuisance slope, with degeneracy tests."""
    if len(a) < 1600:
        return 0., 0.
    x, y = 0., 0.
    for _ in range(8):
        weight = 1 / np.maximum(np.abs(e - a*x - b*y), 4.)
        wa, wb = weight*a, weight*b
        aa, ab, bb = wa@a, wa@b, wb@b
        det = aa*bb - ab*ab
        if min(aa, bb) <= 0 or det < .12*aa*bb:
            return 0., 0.
        ax, bx = wa@e, wb@e
        x, y = (ax*bb - bx*ab) / det, (bx*aa - ax*ab) / det
    return float(x), float(y)


def _profile_error(b, e):
    """Compare offsets after separately estimating a nuisance slope."""
    y = 0.
    for _ in range(6):
        wb = b / np.maximum(np.abs(e - b*y), 4.)
        y = (wb@e) / max(1e-8, wb@b)
    return float(np.mean(np.abs(e - b*y)))


def _depth_offset(samples):
    if len(samples) < 8000:
        return 0
    a, b, e, i, j = samples.T.astype(np.float64)
    if len(np.unique(i)) < 24 or len(np.unique(j)) < 24:
        return 0
    x, nuisance = _estimate_bias(a, b, e)
    if not (6 <= abs(x) <= 30 and abs(nuisance) <= 35):
        return 0
    # Reject scans in which typical post-fit deviations exceed the
    # requested physical adjustment. This may reflect drift or motion.
    if np.median(np.abs(e - a*x - b*nuisance)) >= min(abs(x)*.5, 8.):
        return 0
    # Require agreement across the two slope signs. A held camera pair
    # must share neither camera with the fitting set for its group.
    for sel in (a > 0, a < 0):
        sub, _ = _estimate_bias(a[sel], b[sel], e[sel])
        if not .35 <= sub/x <= 2.:
            return 0
    gi, gj = (i//8) % 4, (j//8) % 4
    gains = []
    for group in range(4):
        fit = (gi != group) & (gj != group)
        test = (gi == group) & (gj == group)
        if np.count_nonzero(test) < 400 or len(np.unique(i[test])) < 4:
            return 0
        sub, _ = _estimate_bias(a[fit], b[fit], e[fit])
        if not .5 <= sub/x <= 1.65:
            return 0
        candidate = np.clip(.5*sub, -8., 8.)
        base = _profile_error(b[test], e[test])
        projected = _profile_error(b[test], e[test] - a[test]*candidate)
        gains.append(base - projected)
    if min(gains) < -.10 or np.mean(gains) < .07 or sum(g > .05 for g in gains) < 2:
        return 0
    # Half the estimated intercept expressed in 0.1 mm ticks.
    return int(round(float(np.clip(x * 5, -80, 80))))


def corrected_depth(fx, fy, transforms, pixels):
    """Constrain a shared axial correction to well-supported samples. Never alter camera poses."""
    if len(pixels) < 32:
        return pixels
    geometry = _depth_geometry(fx, fy, transforms, pixels)
    step = _depth_offset(_pair_table(transforms, geometry))
    if not step:
        return pixels
    result = pixels.copy()
    world, eye, forward, z, rays, intrinsics = geometry
    for k in range(len(z)):
        peers = _depth_peers(k, eye, forward, 12)
        if len(peers) < 3:
            continue
        ids = np.flatnonzero(_depth_interior(z[k]))
        if not len(ids):
            continue
        points = z[k].reshape(-1)[ids]
        origins = np.ascontiguousarray(rays[:, ids])
        support = np.zeros(len(ids), dtype=np.int16)
        tested = np.zeros_like(support)
        offsets = np.full((len(peers), len(ids)), np.nan, dtype=np.float32)
        for pos, j in enumerate(peers):
            mat = (transforms[j] @ world[k]).astype(np.float32)
            ii, res, slope, _ = _project_depth(origins, points, z[j], mat, intrinsics)
            tested[ii] += 1
            good = np.abs(res) <= .016
            support[ii] += good
            offsets[pos, ii[good]] = (res[good]*1e4 + step) / slope[good]
        keep = (support >= 3) & (2*support > tested)
        # Fade the change near uncertainty, with no expansion into rejected pixels.
        if not np.any(keep):
            continue
        ideal = np.nanmedian(offsets[:, keep], axis=0)
        bounded = np.clip(ideal, min(step, 0), max(step, 0))
        change = np.rint(bounded * np.minimum(1., (support[keep] - 1)*.25)).astype(np.int32)
        selected = ids[keep]
        depth = pixels[k].reshape(-1)[selected].astype(np.int32)
        result[k].reshape(-1)[selected] = np.clip(depth + change, 3500, 55000)
    edited = np.count_nonzero(result != pixels)
    if not edited:
        return pixels
    try:
        check_extent(transforms, result, fx, fy)
    except ValueError:
        return pixels
    print(f"多视角校正  {edited:,} 个深度值，单点最多 {abs(step)*.1:.1f} 毫米", flush=True)
    return result


def _pose_probes(z, rays, eye, forward):
    """Disjoint camera pairs and source samples for fitting and validation."""
    probes = []
    for i, view in enumerate(z):
        fit, test = [], []
        for j in _depth_peers(i, eye, forward, 12):
            # Reserve every pair in the same index class, in both directions.
            (test if i % 3 == j % 3 else fit).append(j)
        ids = np.flatnonzero(_depth_interior(view))
        samples = []
        for group in range(2):
            chosen = ids[group::2]
            if len(chosen) > 360:
                chosen = chosen[np.arange(360)*len(chosen)//360]
            samples.append((np.ascontiguousarray(rays[:, chosen]), view.reshape(-1)[chosen]))
        probes.append((fit, test, *samples))
    return probes


def _pose_pairs(world, state, held=False):
    """Point-to-plane equations using only observed interiors in both views."""
    z, lens, probes = state
    inv = np.linalg.inv(world)
    for i, (fit, test, first, second) in enumerate(probes):
        local, depth = second if held else first
        if len(depth) < 64:
            continue
        origin = world[i, :3, 3]
        vector = (world[i, :3, :3] @ (local*depth)).T
        for j in (test if held else fit):
            relative = (inv[j] @ world[i]).astype(np.float32)
            selected, error, normals = _project_depth(local, depth, z[j], relative, lens, planes=True)
            good = np.abs(error) < .11
            if np.count_nonzero(good) < 18:
                continue
            ii = selected[good]
            n = normals[good] @ world[j, :3, :3].T
            p = vector[ii]
            q = p + (origin-world[j, :3, 3])
            design = n if held else np.column_stack((n, np.cross(p, n), -n, -np.cross(q, n)))
            yield i, j, ii, error[good].astype(float), design


def _limited(v, bound):
    return v * np.minimum(1., bound/np.maximum(np.linalg.norm(v, axis=1), 1e-9))[:, None]


def _pose_world(initial, changes):
    """Apply an incremental rotation about the camera center in the original world frame."""
    omega = changes[:, 3:]
    theta = np.linalg.norm(omega, axis=1)
    x, y, z = (omega / np.maximum(theta[:, None], 1e-10)).T
    o = np.zeros_like(x)
    axis = np.stack((o, -z, y, z, o, -x, -y, x, o), axis=1).reshape(-1, 3, 3)
    delta = np.eye(3) + np.sin(theta)[:, None, None]*axis + (1-np.cos(theta))[:, None, None]*(axis@axis)
    world = initial.copy()
    world[:, :3, 3] += changes[:, :3]
    world[:, :3, :3] = delta @ initial[:, :3, :3]
    return world


def _fit_pose(initial, state, path=None, seed=None):
    """Fit small SE(3) corrections jointly with priors on the unmodified trajectory."""
    n = len(initial)
    changes = np.zeros((n, 6))
    if path is None:
        regularizer = np.tile([28.]*3 + [22.]*3, n)
        prior = np.diag(regularizer)
    else:
        h, limit = path
        projected = np.sum(seed*h, axis=1)
        typical = np.median(np.maximum(0., projected))
        changes = np.clip(projected, 0., limit)[:, None]*h
        prior = np.zeros((6*n, 6*n))
        # Permit small residual motion perpendicular to the camera path,
        # but penalize it more strongly than motion along that path.
        for i in range(n):
            block = slice(6*i, 6*i+6)
            prior[block, block] = np.eye(6)*450 - 430*np.outer(h[i], h[i])
    for step in range(3):
        current = _pose_world(initial, changes) if step or path is not None else initial
        matrix = prior.copy()
        if path is None:
            rhs = -regularizer * changes.reshape(-1)
        else:
            rhs = prior @ (typical*h-changes).reshape(-1)
        support = np.zeros(n, np.int32)
        scale = max(.018, (.045 if path is None else .032)/(1+step*.6))
        for i, j, _, error, design in _pose_pairs(current, state):
            left, right = slice(i*6, (i+1)*6), slice(j*6, (j+1)*6)
            weighted = design.T * (1/(1+(error/scale)**2))
            block = weighted @ design
            target = weighted @ error
            matrix[left, left] += block[:6, :6]
            matrix[right, right] += block[6:, 6:]
            matrix[left, right] += block[:6, 6:]
            matrix[right, left] += block[6:, :6]
            rhs[left] += target[:6]
            rhs[right] += target[6:]
            support[i] += 1
            support[j] += 1
        changes += np.linalg.solve(matrix, rhs).reshape(-1, 6)
        changes[:, :3] = _limited(changes[:, :3], .030 if path is None else .043)
        changes[:, 3:] = _limited(changes[:, 3:], .035 if path is None else .048)
        changes[support < 4] = 0.
    return changes


def _camera_path(world, seed):
    """Detect a shared direction of lag. No timestamps or constant frame rate are assumed."""
    n = len(world)
    rot = world[:, :3, :3]
    r = rot[1:] @ rot[:-1].transpose(0, 2, 1)
    turn = np.column_stack((r[:, 2, 1]-r[:, 1, 2], r[:, 0, 2]-r[:, 2, 0], r[:, 1, 0]-r[:, 0, 1]))
    travel = np.diff(world[:, :3, 3], axis=0)
    steps = np.column_stack((travel, turn*.5))
    length = np.linalg.norm(steps, axis=1)
    steps[(length < .025) | (length > 1.)] = 0.
    steps /= np.maximum(length, .01)[:, None]
    tangent = np.zeros_like(seed)
    tangent[:-1] += steps
    tangent[1:] += steps
    norm = np.linalg.norm(tangent, axis=1)
    extent = np.linalg.norm(seed, axis=1)
    valid = (extent > .008) & (norm > .6)
    if np.count_nonzero(valid) < n*.35:
        return None
    cosine = np.sum(seed[valid]*tangent[valid], axis=1)/(norm[valid]*extent[valid])
    sign = np.median(cosine)
    if abs(sign) <= .35 or np.mean(np.sign(sign)*cosine > .15) < .65:
        return None
    size = np.linalg.norm(turn, axis=1)
    turn *= (np.arctan2(size, r.trace(axis1=1, axis2=2)-1) / np.maximum(size, 1e-8))[:, None]
    delta = np.column_stack((travel, turn))
    length = np.linalg.norm(delta, axis=1)
    delta[(length < .025) | (length > 1.)] = 0
    h = np.zeros_like(seed)
    if sign < 0:
        h[1:] = -delta
    else:
        h[:-1] = delta
    distance = np.linalg.norm(h, axis=1)
    h /= np.maximum(distance, 1e-8)[:, None]
    limit = np.minimum.reduce((distance*.78, .043/np.maximum(np.linalg.norm(h[:, :3], axis=1), 1e-8),
                               .048/np.maximum(np.linalg.norm(h[:, 3:], axis=1), 1e-8)))
    return h, limit


def _pose_votes(initial, state, reference, changes):
    """Keep the same validation rays. Count lost correspondences as 60 mm errors."""
    z, lens, probes = state
    world = _pose_world(initial, changes)
    inv = np.linalg.inv(world)
    records = []
    for i, j, ii, old in reference:
        local, depth = probes[i][3]
        relative = (inv[j] @ world[i]).astype(np.float32)
        selected, after, _ = _project_depth(local[:, ii], depth[ii], z[j], relative, lens, planes=True)
        updated = np.full_like(old, .060)
        updated[selected] = np.abs(after)
        records.append(np.column_stack((np.full(len(ii), i), np.full(len(ii), j), old, updated)))
    i, j, old, updated = np.vstack(records).T
    gain = np.minimum(old, .06) - np.minimum(updated, .06)
    votes = np.zeros(len(initial))
    counted = np.zeros(len(initial), dtype=bool)
    for k in range(len(initial)):
        used = (i == k) | (j == k)
        if np.count_nonzero(used) < 50 or len(np.unique(i[used] + j[used] - k)) < 2:
            continue
        votes[k] = np.mean(gain[used])
        counted[k] = True
    return votes, counted, np.median(updated), np.mean(gain)


def _clear_path(valid, indices, u, v):
    """Discard a shifted depth ray if the box between both projections touches a missing pixel."""
    height, width = valid.shape
    iy, ix = np.divmod(indices, width)
    interior = (u >= 0) & (v >= 0) & (u <= width-1) & (v <= height-1)
    u = np.clip(u, 0, width-1)
    v = np.clip(v, 0, height-1)
    x0 = np.minimum(np.floor(u).astype(np.int32), ix)
    x1 = np.maximum(np.ceil(u).astype(np.int32), ix)+1
    y0 = np.minimum(np.floor(v).astype(np.int32), iy)
    y1 = np.maximum(np.ceil(v).astype(np.int32), iy)+1
    blocked = np.zeros((height+1, width+1), np.int32)
    blocked[1:, 1:] = np.cumsum(np.cumsum(~valid, axis=0, dtype=np.int32), axis=1, dtype=np.int32)
    count = blocked[y1, x1] - blocked[y1, x0] - blocked[y0, x1] + blocked[y0, x0]
    return interior & (count == 0)


def _pose_support(transforms, pixels, revised, z, rays, lens):
    """The mask travels with the camera and must also hold in the original view."""
    fx, fy, cx, cy = lens
    copy = pixels.copy()
    for k, view in enumerate(z):
        if np.array_equal(revised[k], transforms[k]):
            continue
        idx = np.flatnonzero(view.reshape(-1) > 0)
        mat = (transforms[k] @ np.linalg.inv(revised[k])).astype(np.float32)
        p = rays[:, idx]*view.reshape(-1)[idx]
        x, y, d = mat[:3, :3] @ p + mat[:3, 3:]
        u = fx*x/np.maximum(d, .25) + cx
        v = fy*y/np.maximum(d, .25) + cy
        clear = _clear_path(view > 0, idx, u, v) & (d >= .35) & (d <= 5.5)
        copy[k].reshape(-1)[idx[~clear]] = 0
    count = np.count_nonzero(copy, axis=(1, 2))
    if count.min() < 360 or count.sum() < np.count_nonzero(pixels)*.87:
        return transforms, pixels
    try:
        check_extent(revised, copy, fx, fy)
    except ValueError:
        return transforms, pixels
    return revised, copy


def compensated_poses(fx, fy, transforms, pixels):
    """Private integration poses only. The original input and headset checks stay unchanged."""
    if len(transforms) < 40:
        return transforms, pixels
    world, eye, forward, z, rays, lens = _depth_geometry(fx, fy, transforms, pixels)
    axes = world[:, :3, :3]
    if np.max(np.abs(axes.transpose(0, 2, 1) @ axes - np.eye(3))) > .002:
        return transforms, pixels
    state = z, lens, _pose_probes(z, rays, eye, forward)
    reference = []
    normal_covariance = np.zeros((3, 3))
    for i, j, ii, error, normal in _pose_pairs(world, state, held=True):
        reference.append((i, j, ii, np.abs(error)))
        normal_covariance += normal.T @ normal
    if len(reference) < 64:
        return transforms, pixels
    errors = np.concatenate([item[3] for item in reference])
    if len(errors) < 6000:
        return transforms, pixels
    median, upper = np.percentile(errors, [50, 75])
    # Small errors do not justify moving a camera. Gross failures lack reliable correspondences.
    if not (.014 <= median <= .038 and .026 <= upper <= .070):
        return transforms, pixels
    try:
        if np.linalg.eigvalsh(normal_covariance)[0]/len(errors) <= .015:
            return transforms, pixels
        seed = _fit_pose(world, state)
        path = _camera_path(world, seed)
        if path is None:
            return transforms, pixels
        changes = _fit_pose(world, state, path, seed)
    except np.linalg.LinAlgError:
        return transforms, pixels
    if not np.isfinite(changes).all():
        return transforms, pixels
    votes, valid, _, _ = _pose_votes(world, state, reference, changes)
    eligible = valid & (votes > .001)
    count = int(np.count_nonzero(eligible))
    if 100*count <= 55*len(world):
        return transforms, pixels
    changes[~eligible] = 0.
    votes, valid, after, gain = _pose_votes(world, state, reference, changes)
    good = np.mean(votes[valid] > .002)
    bad = np.mean(votes[valid] < -.002)
    shift = np.linalg.norm(changes[:, :3].mean(0))
    turn = np.linalg.norm(changes[:, 3:].mean(0))
    if not (after < median*.65 and gain >= .006 and good >= .65 and bad <= .12
            and shift <= .008 and turn <= .015):
        return transforms, pixels
    revised = np.linalg.inv(_pose_world(world, changes))
    revised[~eligible] = transforms[~eligible]
    result, depths = _pose_support(transforms, pixels, revised, z, rays, lens)
    if result is not transforms:
        print(f"行走位姿补偿  {count} / {len(world)} 个视角，"
              f"留出视角对的深度偏差中位数 {median*1000:.1f} → {after*1000:.1f} 毫米", flush=True)
    return result, depths


def _near_weight_pass(fx, fy, transforms, pixels):
    """One extra TSDF weight for measured interiors supported from two other positions.

    This is a weight, never an additional observation in the scan, pose fit,
    support check or headset report. Ignore any conflicting valid projection.
    """
    world, eye, forward, depth, rays, lens = _depth_geometry(fx, fy, transforms, pixels)
    ray_scale2 = np.sum(rays * rays, axis=0)
    for k, z in enumerate(depth):
        valid = _depth_interior(z)
        valid &= ray_scale2 * z.ravel()**2 <= 1.6**2
        idx = np.flatnonzero(valid)
        peers = _depth_peers(k, eye, forward, 6) if len(idx) >= 64 else ()
        if len(peers) < 2:
            yield None
            continue
        agrees = np.zeros(len(idx), np.int8)
        conflict = np.zeros(len(idx), bool)
        directions, values = rays[:, idx], z.ravel()[idx]
        for j in peers:
            relative = (transforms[j] @ world[k]).astype(np.float32)
            ids, delta, _, measured = _project_depth(directions, values, depth[j], relative, lens)
            good = np.abs(delta) <= .009 + .010 * measured
            agrees[ids[good]] += 1
            conflict[ids[~good]] = True
        keep = idx[(agrees >= 2) & ~conflict]
        if len(keep) < 64:
            yield None
            continue
        extra = np.zeros(z.shape, np.uint16)
        extra.ravel()[keep] = pixels[k].ravel()[keep]
        yield extra


def reconstruct(budget, fx, fy, transforms, pixels, *, multi_view_refine=False):
    check_extent(transforms, pixels, fx, fy)
    if multi_view_refine:
        adjusted = corrected_depth(fx, fy, transforms, pixels)
        if adjusted is pixels:
            revised, adjusted = compensated_poses(fx, fy, transforms, pixels)
            if revised is transforms:
                print("深度与位姿保持原样，继续检查可复核的近景测点。", flush=True)
            transforms = revised
        pixels = adjusted
    api = o3d.pipelines.integration
    volume = api.ScalableTSDFVolume(GRID_MM * .001, GRID_MM * .003,
                                    api.TSDFVolumeColorType.NoColor, depth_sampling_stride=1)
    lens = o3d.camera.PinholeCameraIntrinsic(WIDTH, HEIGHT, fx, fy, (WIDTH-1)*.5, (HEIGHT-1)*.5)
    # Open3D's RGBD API takes a color plane even in NoColor mode.
    blank = o3d.geometry.Image(np.zeros((HEIGHT, WIDTH, 3), dtype=np.uint8))
    # Keep the same weak-scan fallback as corrected_depth, including byte-identical output.
    weights = (_near_weight_pass(fx, fy, transforms, pixels)
               if multi_view_refine and len(pixels) >= 32 else None)
    preferred = 0
    for i, (z, transform) in enumerate(zip(pixels, transforms), 1):
        depth = o3d.geometry.Image(z.astype(np.uint16))
        frame = o3d.geometry.RGBDImage.create_from_color_and_depth(
            blank, depth, depth_scale=10_000., depth_trunc=5.5001, convert_rgb_to_intensity=False)
        volume.integrate(frame, lens, transform)
        extra = next(weights) if weights is not None else None
        if extra is not None:
            preferred += int(np.count_nonzero(extra))
            weighted = o3d.geometry.RGBDImage.create_from_color_and_depth(
                blank, o3d.geometry.Image(extra), depth_scale=10_000., depth_trunc=5.5001,
                convert_rgb_to_intensity=False)
            volume.integrate(weighted, lens, transform)
        if i % 40 == 0 or i == len(pixels):
            print(f"融合深度  {i} / {len(pixels)}", flush=True)
    if preferred:
        print(f"近景加权  {preferred:,} 个已有测点通过其他视角复核，采集数量不变。", flush=True)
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
            require(len(faces) >= 48, SURFACE_HINT)
            return points, faces
        # Leave room for measured long-edge subdivisions as well as for the
        # independent vertex ceiling. Do not cut a hole to fit the transfer.
        fraction = min(.98, budget / len(faces), MAX_VERTICES / len(points))
        limit = int(limit * fraction * .96)
    raise ValueError(FRAGMENTS_HINT)


def _view_support(points, fx, fy, poses, pixels):
    """Reproduce the depth votes in PcRebuild.Job.supported on exported rays.

    BSCAN001 contains top-down axial depths. The headset alone knows the
    exclusion volumes, per-view protected masks and pre-stereo native depths.
    A zero is never a vote; it cannot tell us which mask caused the hole.
    """
    # Match the wire floats and Kotlin evaluation order, including the
    # normalized right vector. Do not invert an adjusted Open3D transform.
    xyz = np.ascontiguousarray(points.T, dtype=np.float32)
    eye, forward, up = np.asarray(poses, dtype=np.float32).transpose(1, 0, 2)
    right = np.cross(forward, up)
    rx, ry, rz = right.T
    norm = np.sqrt(rx*rx + ry*ry + rz*rz)
    require(np.isfinite(norm).all() and np.all(norm > 1e-6), "采集视角坐标轴无效，请重新扫描。")
    right /= norm[:, None]
    fx, fy = np.float32(fx), np.float32(fy)
    cx, cy = np.float32((WIDTH-1)*.5), np.float32((HEIGHT-1)*.5)
    votes = np.zeros(len(points), dtype=np.uint8)
    for origin, f, r, u, depth in zip(eye, forward, right, up, pixels):
        dx, dy, dz = xyz - origin[:, None]
        z = f[0]*dx + f[1]*dy + f[2]*dz
        visible = (votes < 2) & (z >= .28) & (z <= 5.65)
        if not visible.any():
            continue
        safe = np.maximum(z, np.float32(.28))
        x = cx + fx * (r[0]*dx + r[1]*dy + r[2]*dz) / safe
        y = cy - fy * (u[0]*dx + u[1]*dy + u[2]*dz) / safe
        ids = np.flatnonzero(visible & (x >= -.5) & (x <= WIDTH-.51) &
                             (y >= -.5) & (y <= HEIGHT-.51))
        if not len(ids):
            continue
        # Kotlin roundToInt ties go to +infinity. All shifted coordinates
        # are nonnegative. Add in double to avoid rounding up the float
        # immediately below a half-integer before the cast to integer.
        col = (x[ids].astype(np.float64) + .5).astype(np.intp)
        row = (y[ids].astype(np.float64) + .5).astype(np.intp)
        measured = depth[row, col].astype(np.float32) / np.float32(10_000)
        axial = z[ids]
        good = np.abs(measured - axial) <= np.float32(.05) + np.float32(.009)*axial
        votes[ids[good]] += 1
        if np.all(votes >= 2):
            break
    return votes >= 2


def _preflight(points, faces, fx, fy, poses, pixels):
    """Keep whole measured faces only. Never move points, bridge holes or add observations."""
    start = perf_counter()
    points = np.asarray(points, dtype=np.float32)
    faces = np.asarray(faces)
    require(points.ndim == 2 and points.shape[1] == 3 and 3 <= len(points) <= MAX_VERTICES and
            np.isfinite(points).all() and faces.ndim == 2 and faces.shape[1] == 3 and
            1 <= len(faces) <= MAX_FACES and faces.dtype.kind in "iu" and
            faces.min() >= 0 and faces.max() < len(points), "网格数据异常，已停止回传。")
    supported = _view_support(points, fx, fy, poses, pixels)
    keep = supported[faces].all(axis=1)
    count = int(keep.sum())
    print(f"回传前深度复核  双视角支持 {int(supported.sum()):,} / {len(points):,} 个顶点，"
          f"保留 {count:,} / {len(faces):,} 个三角形，耗时 {perf_counter()-start:.2f} 秒。"
          "遮挡和房间贴合仍由头显检查。", flush=True)
    # Do not ship a token sliver of a failed scan. Require both face count
    # and physical area to be tiny before rejecting a nonuniform mesh.
    sliver = count * 20 < len(faces)
    if sliver and count >= 48:
        a, b, c = points[faces].transpose(1, 0, 2)
        areas = np.linalg.norm(np.cross(b-a, c-a), axis=1)
        sliver = areas[keep].sum(dtype=np.float64)*20 < areas.sum(dtype=np.float64)
    require(count >= 48 and not sliver, COVERAGE_HINT)
    if count == len(faces):
        return points, faces
    kept = faces[keep]
    used = np.zeros(len(points), dtype=bool)
    used[kept] = True
    remap = np.cumsum(used, dtype=np.int32) - 1
    return points[used], remap[kept]


def process(source, expected=None, expected_digest=None, *, multi_view_refine=False):
    start = perf_counter()
    code, digest, budget, fx, fy, transforms, pixels, poses = load_scan(source, expected, with_poses=True)
    if expected_digest is not None:
        require(digest == expected_digest, "头显任务与本次握手的摘要不符，已停止。")
    target = source.with_name(code + ".bmesh")
    require(not target.exists(), f"{target.name} 已存在，为避免覆盖，请先移走旧文件。")
    label = f"本次编号  {code}    " if expected_digest is None else ""
    print(f"{label}{len(pixels)} 个视角    仅在本机计算", flush=True)
    if multi_view_refine:
        points, faces = reconstruct(budget, fx, fy, transforms, pixels, multi_view_refine=True)
    else:
        points, faces = reconstruct(budget, fx, fy, transforms, pixels)
    points, faces = _preflight(points, faces, fx, fy, poses, pixels)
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


def transfer(serial, code, package, *, multi_view_refine=False):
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
        mesh = process(source, code, multi_view_refine=multi_view_refine)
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


def _compute_once(source, code, digest, multi_view_refine=False):
    # A single cancellable child operates only on the private temporary file.
    # Never interpret a command line, module or local path from the headset.
    try:
        runtime()
        process(source, code, digest, multi_view_refine=multi_view_refine)
    except Exception as exc:
        # The worker may see a native-library traceback, file path or job ID.
        # Only relay fixed local instructions, never an unknown exception's text.
        safe = (COVERAGE_HINT, CPU_HINT, EXTENT_HINT, SURFACE_HINT, FRAGMENTS_HINT)
        hint = "请检查电脑端运行环境，或在头显改用本机融合。"
        if (type(exc) is ValueError and len(exc.args) == 1 and
                type(exc.args[0]) is str and exc.args[0] in safe):
            hint = exc.args[0]
        print(f"电脑重建未完成。{hint}", file=sys.stderr, flush=True)
        raise SystemExit(1) from None


class Standby:
    """One explicit, expiring invitation. No directory listings or job queue."""

    def __init__(self, serial, package, *, multi_view_refine=False):
        require(package in STANDBY_PACKAGES, "单次等待须用 --package 明确选择本地参赛版、Vibe Lab 版或体验版。")
        self.adb = find_adb()
        self.device = standby_device(call(self.adb, "devices", "-l"), serial)
        self.target = (self.adb, "-s", self.device[0])
        require(call(self.adb, "-d", "get-serialno") == self.device[0], "只支持唯一的 USB 直连头显。")
        self.model = verify_pico(self.target)
        self.package = package
        self.multi_view_refine = multi_view_refine
        require(call(*self.target, "shell", "pm", "path", package).startswith("package:"),
                "未检测到所选版本，请先安装并打开对应应用。")
        # Vibe Lab and the debug build share an id. Do not invite the
        # debug build. If the package flags cannot be read, fail closed.
        if package == VIBE_PACKAGE:
            info = call(*self.target, "shell", "dumpsys", "package", package)
            flags = re.findall(r"(?m)^\s*(?:pkgFlags|flags)\s*=\s*\[([^\]]*)\]", info)
            require(any("HAS_CODE" in line.split() for line in flags)
                    and not any("DEBUGGABLE" in line.split() for line in flags),
                    "无法确认标准发行版。请检查是否安装 Vibe Lab 版，或改用手输编号。")
        self.files = f"/sdcard/Android/data/{package}/files"
        self.base = self.files + "/PcRebuild"
        self.path = self.base + "/standby-v1"
        self.others = tuple(f"/sdcard/Android/data/{p}/files/PcRebuild/standby-v1"
                            for p in STANDBY_PACKAGES if p != package)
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
        return " && ".join(f"test ! -e {other} && test ! -L {other}" for other in self.others)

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
            target=_compute_once, args=(source, self.code, self.digest, self.multi_view_refine))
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
            print("正在检查三角网格，准备回传…", flush=True)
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
        # mkdir serializes invitations in one package. Check both other fixed
        # packages again AFTER acquiring our own directory, before publication.
        self.send("shell", f"{self.exclusive()} && test -d {self.files} && test ! -L {self.files} && "
                  f"test ! -L {self.base} && mkdir -p {self.base} && mkdir {d} && "
                  f"printf '%s' '{self.request}' > {d}/request.tmp")
        try:
            self.send("shell", f"{self.exclusive()} && {self.own(temporary=True)} && "
                      f"mv -n {d}/request.tmp {d}/request && test ! -e {d}/request.tmp")
            print("已就绪。请戴好头显，在行走精扫中选择一次「电脑重建」。", flush=True)
            self.wait()
            print("已接到本次任务，正在核对深度和位姿…", flush=True)
            self.exchange()
        finally:
            self.cleanup()
        print("单次回传完成。请在头显检查贴合与试画。")


def guide():
    """Local interactive route picker. Only existing transfer/Standby can authorise a job."""
    require(sys.stdin is not None and sys.stdin.isatty(), "请双击电脑重建向导，在交互式终端内操作。")

    def choose(prompt, allowed, default=""):
        while True:
            answer = input(prompt).strip()
            if answer == "0":
                return None
            if not answer and default:
                return default
            if answer in allowed:
                return answer
            print("请输入选项前面的数字，或输入 0 退出。")

    print("\n  零色空间   /   电脑重建\n")
    print("  1   还没开始扫描，想让电脑等我一次")
    print("  2   头显已经显示 8 位编号")
    print("  3   只检查电脑环境")
    print("  0   退出\n")
    route = choose("现在到哪一步了？  ", ("1", "2", "3"))
    if not route:
        return
    print("\n正在检查本机计算环境…", flush=True)
    runtime()
    print("计算环境就绪。")
    if route == "3":
        print("没有连接头显。开始时请重新打开向导。")
        return
    package = None
    if route == "1":
        print("\n  1   本地参赛版   从交付包安装的 APK")
        print("  2   Vibe Lab   从平台安装的 1.0.2 或更新版本")
        print("  3   体验版   用于测试的 contour 包")
        print("\n不确定版本时，可输入 0 退出。先在头显生成编号，再回到第 2 个入口。")
        build = choose("打开的是哪个版本？  ", ("1", "2", "3"))
        if not build:
            return
        package = {"1": "com.blankcanvas.spatial.studio", "2": VIBE_PACKAGE,
                   "3": "com.blankcanvas.spatial.contour"}[build]
        print("\n请先打开所选应用，关闭模拟器，只接一台已授权的头显。")
        print("看到「已就绪」再开始行走精扫。保持连接，注意脚下的数据线。")
    else:
        print("\n请保持头显的编号页面打开，连接 USB 并允许这台可信电脑调试。")
    print("仅在你确认后传输一次深度和位姿。房间形状可从中还原。照片不传到电脑。")
    print("\n  1   标准重建   推荐，直接融合观测")
    print("  2   尝试多视角校正   较慢，适合近处细节或走动时有重影的房间")
    print("      会校验重合程度并提高可靠近景的权重，个别轮廓可能变差。")
    kind = choose("重建方式（回车选标准，0 退出）  ", ("1", "2"), default="1")
    if not kind:
        return
    print("\n正在检查 USB 头显。请核对设备后再确认。", flush=True)
    if package is None:
        transfer(None, None, None, multi_view_refine=kind == "2")
    else:
        Standby(None, package, multi_view_refine=kind == "2").run()
    print("最后看头显里的结果报告，确认采用了「电脑重建」。若改用本机，请以头显提示为准。")


def main():
    parser = argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
    parser.add_argument("scan", nargs="?", type=Path, help="本机 .bscan 文件")
    parser.add_argument("--serial", help="USB 真机序列号")
    parser.add_argument("--code", help="头显当前显示的 8 位编号")
    parser.add_argument("--package", choices=PACKAGES, help="默认只检查当前编号，自动匹配应用版本")
    parser.add_argument("--check", action="store_true", help="只检查本机计算环境，不访问头显")
    parser.add_argument("--standby-once", action="store_true", help="等待下一笔新任务，需明确指定本地参赛版、Vibe Lab 版或体验版")
    parser.add_argument("--multi-view-refine", action="store_true",
                        help="尝试多视角校正，默认关闭。优先校正深度，只有明显行走错位时才尝试位姿补偿，并对多角度吻合的近景加权。")
    parser.add_argument("--guide", action="store_true", help="按头显当前进度选择，只在交互式终端中使用。")
    args = parser.parse_args()
    if args.guide:
        require(len(sys.argv) == 2, "向导不与其他参数混用。")
        return guide()
    if args.standby_once:
        require(args.package in STANDBY_PACKAGES and args.code is None and args.scan is None and not args.check,
                "单次等待需指定 --package 本地参赛版、Vibe Lab 版或体验版，不能和文件、--code 或 --check 混用。")
    runtime()
    if args.multi_view_refine and not args.check:
        print("已开启多视角校正。依据不足时保留原始深度和位姿。", flush=True)
    if args.standby_once:
        Standby(args.serial, args.package, multi_view_refine=args.multi_view_refine).run()
    elif args.check:
        print(f"计算环境就绪    Python {sys.version.split()[0]}    NumPy {np.__version__}    Open3D CPU")
    elif args.scan:
        require(not args.code and not args.serial, "文件模式请只传入一个 .bscan 文件路径。")
        output = process(args.scan, multi_view_refine=args.multi_view_refine)
        print("请将下方文件复制回头显的 PcRebuild 文件夹，保留原文件名。")
        print(output)
    else:
        transfer(args.serial, args.code, args.package, multi_view_refine=args.multi_view_refine)


if __name__ == "__main__":
    try:
        main()
    except (KeyboardInterrupt, EOFError):
        raise SystemExit("已停止。可在头显改用本机融合。")
    except (ValueError, OSError, RuntimeError, subprocess.TimeoutExpired, MemoryError) as error:
        raise SystemExit(f"未完成重建。{error}\n可在头显改用本机融合。")
