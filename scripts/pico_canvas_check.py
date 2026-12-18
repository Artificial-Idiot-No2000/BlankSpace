"""Verify Guest pixels for a cyan zigzag, undo and redo in PICO bedroom_day.

python scripts/pico_canvas_check.py verification/pico-loop
Add --replay only with a freshly locked white room, default view and cyan brush.
Replay leaves the stroke on the canvas. Requires Pillow.
"""
import argparse
import json
import statistics
import subprocess
import time
from pathlib import Path

from PIL import Image, ImageChops

from pico_autotest import APP_PKG, control_state, input_receipt, resolve_adb, send_aemu_request


LINE = (795, 900, 1280, 1090)
# Includes the gap between the dismissed tutorial and the stroke, and excludes the HUD.
CANVAS = (542, 855, 1512, 1415)


def cyan_image(file: Path, bounds=LINE) -> Image.Image:
    with Image.open(file) as frame:
        if frame.size != (2160, 2158):
            raise ValueError(f"Unexpected Guest resolution {frame.size}")
        r, g, b = frame.crop(bounds).convert("RGB").split()
    return ImageChops.darker(r.point(lambda v: 255 if v < 100 else 0),
                             ImageChops.darker(g.point(lambda v: 255 if v > 165 else 0),
                                               b.point(lambda v: 255 if v > 210 else 0)))


def cyan_mask(file: Path) -> set[tuple[int, int]]:
    region = cyan_image(file)
    return {(x, y) for x in range(region.width) for y in range(region.height)
            if region.getpixel((x, y))}


def outside_line(folder: Path) -> dict:
    """Find new cyan outside the intended line in the larger visible canvas.
    A displaced first contact can undo perfectly and still be wrong.
    """
    if not (folder / "before-final.png").is_file():
        return dict(checked=False)  # Old recordings predate the clean frame.
    def additions(phase):
        mask = ImageChops.subtract(cyan_image(folder / f"{phase}-final.png", CANVAS), before)
        mask.paste(0, tuple(value - CANVAS[i % 2] for i, value in enumerate(LINE)))
        return mask
    before = cyan_image(folder / "before-final.png", CANVAS)
    stroke, undo, redo = (additions(n) for n in ("stroke", "undo", "redo"))
    restored = ImageChops.subtract(ImageChops.darker(stroke, redo), undo)
    all_marks = ImageChops.lighter(undo, ImageChops.lighter(stroke, redo))
    box = all_marks.getbbox()
    return dict(checked=True, pixels=all_marks.histogram()[255], undone_and_restored=restored.histogram()[255],
                bounds=[v + CANVAS[i % 2] for i, v in enumerate(box)] if box else None)


def clear_test_region(file: Path) -> bool:
    """Stop before injecting any input if the expected white drawing area is occupied."""
    if cyan_mask(file):
        return False
    with Image.open(file) as frame:
        region = frame.crop(LINE).convert("RGB")
    colored = sum(n for n, rgb in region.getcolors(region.width * region.height)
                  if max(rgb) - min(rgb) > 24)
    dark = sum(region.convert("L").histogram()[:218])
    return colored < 36 and dark < region.width * region.height // 50


def measure(mask: set[tuple[int, int]]) -> dict:
    columns = sorted({x for x, _ in mask})
    gap = max((b - a - 1 for a, b in zip(columns, columns[1:])), default=0)
    return dict(pixels=len(mask), columns=len(columns), gap=gap)


ZIGZAG = [(0.38, 0.48), (0.43, 0.43), (0.48, 0.48), (0.53, 0.43), (0.58, 0.48)]
MIN_SHAPE_PERCENT = 90.0


def path_quality(folder: Path, mask: set[tuple[int, int]]) -> dict:
    """Compare the line centre with each requested column, including misses in the denominator."""
    source = folder / "input.json"
    if source.is_file():
        points = json.loads(source.read_text(encoding="utf-8-sig"))["path"]
        path = [(p["x"] * 2160, p["y"] * 2158) for p in points]
    else:
        # Archives created before input logging used this same five-point gesture.
        path = [(x * 2160, y * 2158) for x, y in ZIGZAG]
    inky = {}
    for x, y in mask:
        inky.setdefault(x + 795, []).append(y + 900)
    diffs = []
    total = 0
    for (x0, y0), (x1, y1) in zip(path, path[1:]):
        if x0 >= x1:
            raise ValueError("The zigzag must progress from left to right")
        for x in range(round(x0), round(x1)):
            total += 1
            if x in inky:
                expected = y0 + (y1 - y0) * (x - x0) / (x1 - x0)
                diffs.append(abs(statistics.median(inky[x]) - expected))
    if not total:
        raise ValueError("No path to compare")
    return dict(anchor_count=len(path), columns_measured=len(diffs), columns_expected=total,
                visible_pct=round(100 * len(diffs) / total, 1),
                within20px_pct=round(100 * sum(d <= 20 for d in diffs) / total, 1),
                median_error_px=round(statistics.median(diffs), 1) if diffs else None,
                p90_error_px=round(sorted(diffs)[int(len(diffs) * .9)], 1) if diffs else None)


def replay(folder: Path, anchor_ms: int = 80, tap_ms: int = 160, duration_ms: int = 1050):
    state = control_state("guest_pointer_tap_v1", "guest_pointer_drag_v1")
    interaction = state["interaction"]
    if (state["scene"]["currentName"] != "bedroom_day"
            or interaction["mode"] not in ("controller", "controller_right")
            or interaction["onlineHand"] != 1):
        raise RuntimeError("Select bedroom_day and the right controller first")
    adb = [resolve_adb(), "-s", "emulator-5554"]
    pid = subprocess.check_output([*adb, "shell", "pidof", APP_PKG], timeout=30).strip()
    if not pid:
        raise RuntimeError("Launch BlankCanvas first")
    if not (60 <= anchor_ms <= 2000 and 60 <= tap_ms <= 2000):
        raise ValueError("Button intervals must be between 60 and 2000 ms")

    if not 250 <= duration_ms <= 7500:
        raise ValueError("Stroke duration must be between 250 and 7500 ms")

    def foreground():
        if subprocess.check_output([*adb, "shell", "pidof", APP_PKG], timeout=30).strip() != pid:
            raise RuntimeError("BlankCanvas restarted during replay")
        current = subprocess.check_output([*adb, "shell", "dumpsys", "activity", "activities"], timeout=30)
        if not any(APP_PKG in line and "ResumedActivity" in line
                   for line in current.decode(errors="ignore").splitlines()):
            raise RuntimeError("BlankCanvas is not the foreground activity")
    def capture(name):
        png = subprocess.check_output([*adb, "exec-out", "screencap", "-p"], timeout=30)
        if not png.startswith(b"\x89PNG") or b"IEND" not in png[-32:]:
            raise RuntimeError("Incomplete guest screenshot")
        target = folder / f"{name}-final.png"
        target.write_bytes(png)
        return target

    def action(name, op, **kwargs):
        foreground()
        request = dict(op=op, hand="right", source="controller", coordinateSpace="normalized", **kwargs)
        result = send_aemu_request(request)
        if input_receipt(folder, request, result, timeout=30)["data"]["state"] != "completed":
            raise RuntimeError(f"{name} input failed")
        time.sleep(1.5)
        foreground()
        capture(name)

    foreground()
    if not clear_test_region(capture("before")):
        raise RuntimeError("Expected a clear white test area, no input sent")
    path = [dict(x=x, y=y, atMs=round(i * duration_ms / (len(ZIGZAG) - 1)))
            for i, (x, y) in enumerate(ZIGZAG)]
    (folder / "input.json").write_text(json.dumps(dict(
        duration_ms=duration_ms, anchor_ms=anchor_ms, tap_ms=tap_ms, path=path, pid=pid.decode()), indent=2))
    action("contact", "inject_guest_drag", path=path, holdBeforeMoveMs=anchor_ms, holdAfterMoveMs=anchor_ms)
    # The HMD reticle shifts a few pixels relative to the requested endpoint. Park it
    # over the fixed, non-interactive status label before comparing the two canvases.
    action("stroke", "inject_guest_tap", x=0.416, y=0.721, holdMs=tap_ms)
    if measure(cyan_mask(folder / "stroke-final.png"))["columns"] < 100:
        raise RuntimeError("Stroke not visible, stopping before undo")
    action("undo", "inject_guest_tap", x=0.505, y=0.721, holdMs=tap_ms)
    if cyan_mask(folder / "undo-final.png"):
        raise RuntimeError("Undo did not clear the stroke, stopping before redo")
    action("redo", "inject_guest_tap", x=0.536, y=0.721, holdMs=tap_ms)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("folder", type=Path)
    parser.add_argument("--replay", action="store_true")
    parser.add_argument("--duration-ms", type=int, default=1050, help="Travel time along the four segments")
    parser.add_argument("--anchor-ms", type=int, default=80, help="Pause at each end of the path")
    parser.add_argument("--tap-ms", type=int, default=160, help="Duration of the undo/redo button press")
    args = parser.parse_args()
    if args.replay:
        args.folder.mkdir(parents=True, exist_ok=False)
        try:
            replay(args.folder, args.anchor_ms, args.tap_ms, args.duration_ms)
        except (RuntimeError, OSError, subprocess.SubprocessError, ValueError) as error:
            completed = {}
            for phase in ("stroke", "undo", "redo"):
                frame = args.folder / f"{phase}-final.png"
                if frame.is_file():
                    mask = cyan_mask(frame)
                    completed[phase] = measure(mask)
                    if phase == "stroke":
                        completed["shape"] = path_quality(args.folder, mask)
            print(json.dumps(dict(passed=False, reason=str(error), **completed), indent=2))
            raise SystemExit(1) from error
    masks = {n: cyan_mask(args.folder / f"{n}-final.png") for n in ("stroke", "undo", "redo")}
    stats = {name: measure(mask) for name, mask in masks.items()}
    difference = masks["stroke"] ^ masks["redo"]
    if (args.folder / "contact-final.png").is_file():
        changed = len(difference)  # No excluded pixels for captures with a parked reticle.
    else:
        # Preserve the original rule for archived runs with the pointer over the endpoint.
        tip_x, tip_y = round(2160 * 0.58) - 795, round(2158 * 0.48) - 900
        changed = sum((x - tip_x)**2 + (y - tip_y)**2 > 14**2 for x, y in difference)
    quality = path_quality(args.folder, masks["stroke"])
    continuous = not masks["undo"] and changed == 0 and all(
        stats[n]["columns"] >= 400 and stats[n]["gap"] <= 12 for n in ("stroke", "redo")
    )
    outside = outside_line(args.folder)
    passed = continuous and quality["within20px_pct"] >= MIN_SHAPE_PERCENT and outside.get("pixels", 0) == 0
    print(json.dumps(dict(passed=passed, continuity_and_undo=continuous, shape=quality,
                          changed_outside_reticle=changed, outside_line=outside, **stats), indent=2))
    raise SystemExit(0 if passed else 1)
