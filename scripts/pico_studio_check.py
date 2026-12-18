"""PICO regression runner for BlankCanvas.

Takes an ordered JSON array of gestures against an already-running, foreground
application. It never launches, clears or installs anything. It refuses to replay
if the simulator or application changes. Screenshots are untouched guest PNGs.
"""
import argparse
from datetime import datetime, timezone
import json
from pathlib import Path
import re
import subprocess
import time

from pico_autotest import APP_PKG, control_state, input_receipt, resolve_adb, send_aemu_request, wait_input_action


def adb(*args):
    return subprocess.check_output([resolve_adb(), "-s", "emulator-5554", *args], timeout=55)


def active(pid=None):
    try:
        current = adb("shell", "pidof", APP_PKG).decode().strip()
    except subprocess.CalledProcessError as error:
        if error.returncode != 1:
            raise
        raise RuntimeError("BlankCanvas process unavailable. Check guest connection and activity exit-info.") from error
    if not current or (pid and pid != current):
        raise RuntimeError("The guest app stopped or restarted")
    return current


def xy(pair):
    x, y = map(float, pair)
    if not 0 < x < 1 or not 0 < y < 1:
        raise ValueError("Expected normalized input coordinates")
    return dict(x=x, y=y)


def dispatch(action, folder=None):
    payload = dict(hand="right", source="controller", coordinateSpace="normalized")
    if "tap" in action:
        payload.update(op="inject_guest_tap", holdMs=action.get("hold", 190), **xy(action["tap"]))
    elif "drag" in action:
        points = action["drag"]
        if len(points) < 2:
            raise ValueError("A drag needs a start and end point")
        duration = action.get("duration", 1050)
        path = [dict(atMs=round(i*duration/(len(points)-1)), **xy(p)) for i, p in enumerate(points)]
        payload.update(op="inject_guest_drag", path=path, holdBeforeMoveMs=85, holdAfterMoveMs=85)
    else:
        return
    response = send_aemu_request(payload)
    if not response.get("ok"):
        raise RuntimeError(response)
    status = (input_receipt(folder, payload, response) if folder is not None else
              wait_input_action(int(response["data"]["actionId"]), wait_timeout=36))
    if status["data"]["state"] != "completed":
        raise RuntimeError(status)


def run(folder, actions, scale):
    state = control_state("guest_pointer_tap_v1", "guest_pointer_drag_v1")
    if state["scene"]["currentName"] != "bedroom_day" or state["interaction"]["mode"] not in ("controller", "controller_right"):
        raise RuntimeError("Use the default bedroom_day view with the right controller")
    pid = active()
    folder.mkdir(exist_ok=True, parents=True)
    with (folder / "events.jsonl").open("a", encoding="utf-8") as events:
        for action in actions:
            active(pid)
            label = action.get("frame")
            if label and not re.fullmatch("[0-9A-Za-z_-]{1,64}", label):
                raise ValueError("Invalid screenshot label")
            if "tap" in action or "drag" in action:
                current = adb("shell", "dumpsys", "activity", "activities").decode(errors="ignore")
                if not any(APP_PKG in line and ("ResumedActivity" in line or "topResumedActivity" in line
                           or "mResumedActivity" in line) for line in current.splitlines()):
                    raise RuntimeError("BlankCanvas is not the foreground activity")
            dispatch(action, folder)
            time.sleep(scale*action.get("wait", 1.55))
            record = dict(action, pid=pid, utc=datetime.now(timezone.utc).isoformat())
            if label:
                active(pid)
                frame = adb("exec-out", "screencap", "-p")
                if not frame.startswith(b"\x89PNG") or b"IEND" not in frame[-32:]:
                    raise RuntimeError("Incomplete guest screenshot")
                (folder / f"{label}.png").write_bytes(frame)
                print(f"{label} {len(frame)} bytes", flush=True)
            events.write(json.dumps(record)+"\n")
            events.flush()
    active(pid)
    source = adb("logcat", "-d", "--pid="+pid, "-s", "BlankCanvasPerf:I", "WhiteOutlineRenderer:I",
                 "AndroidRuntime:E").decode(errors="replace")
    (folder / f"run-{pid}.log").write_text(source, encoding="utf-8")
    if "FATAL EXCEPTION" in source:
        raise RuntimeError("Check AndroidRuntime logs")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("folder", type=Path)
    parser.add_argument("flow", help="Path to a JSON flow or a literal JSON array")
    parser.add_argument("--scale", type=float, default=1.0)
    args = parser.parse_args()
    text = args.flow if args.flow.lstrip().startswith("[") else Path(args.flow).read_text(encoding="utf-8-sig")
    run(args.folder, json.loads(text), args.scale)
