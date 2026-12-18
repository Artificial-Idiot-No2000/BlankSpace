#!/usr/bin/env python3
"""
BlankCanvas PICO Emulator Closed-Loop Automation Helper (Stdlib only).
Speaks PICO AEMU Test Server TCP binary-framed JSON protocol (127.0.0.1:20178)
plus ADB deploy / screenshot / logcat verification.
"""
from __future__ import annotations

import argparse
import json
import os
import socket
import struct
import subprocess
import sys
import time
import uuid
from pathlib import Path
from typing import Any

DEFAULT_HOST = "127.0.0.1"
DEFAULT_PORT = int(os.environ.get("AEMU_TEST_SERVER_PORT", "20178"))
DEFAULT_ADB = str(Path(os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or
                       Path.home() / "AppData/Local/Android/Sdk") / "platform-tools/adb.exe")
APP_PKG = "com.blankcanvas.spatial"
LAUNCH_ACTIVITY = f"{APP_PKG}/.platform.LaunchActivity"


def _recv_exact(sock: socket.socket, n: int, deadline: float) -> bytes:
    buf = bytearray()
    while len(buf) < n:
        remaining = deadline - time.monotonic()
        if remaining <= 0:
            raise TimeoutError(f"Timed out waiting for {n} bytes (got {len(buf)})")
        sock.settimeout(remaining)
        chunk = sock.recv(n - len(buf))
        if not chunk:
            raise ConnectionError(f"Connection closed after {len(buf)}/{n} bytes")
        buf.extend(chunk)
    return bytes(buf)


def send_aemu_request(
    payload: dict[str, Any],
    host: str = DEFAULT_HOST,
    port: int = DEFAULT_PORT,
    timeout: float = 5.0,
) -> dict[str, Any]:
    req_id = payload.setdefault("requestId", f"bc-{uuid.uuid4().hex[:8]}")
    payload.setdefault("version", 1)
    body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
    frame = struct.pack(">II", 2, len(body)) + body

    deadline = time.monotonic() + timeout
    with socket.create_connection((host, port), timeout=timeout) as sock:
        sock.settimeout(max(0.1, deadline - time.monotonic()))
        sock.sendall(frame)
        hdr = _recv_exact(sock, 4, deadline)
        resp_len = struct.unpack(">I", hdr)[0]
        if resp_len > 4 * 1024 * 1024:
            raise ValueError(f"Response too large: {resp_len} bytes")
        resp_raw = _recv_exact(sock, resp_len, deadline)

    resp = json.loads(resp_raw.decode("utf-8"))
    if resp.get("requestId") and resp.get("requestId") != req_id:
        raise ValueError(f"requestId mismatch: expected {req_id}, got {resp.get('requestId')}")
    return resp


def wait_input_action(
    action_id: int,
    host: str = DEFAULT_HOST,
    port: int = DEFAULT_PORT,
    wait_timeout: float = 15.0,
) -> dict[str, Any]:
    deadline = time.monotonic() + wait_timeout
    while time.monotonic() < deadline:
        resp = send_aemu_request({"op": "get_input_action", "actionId": action_id}, host, port)
        data = resp.get("data", {})
        state = data.get("state")
        if state in ("completed", "failed"):
            return resp
        time.sleep(0.08)
    raise TimeoutError(f"Timed out waiting for input action {action_id}")


def control_state(*capabilities: str, host: str = DEFAULT_HOST, port: int = DEFAULT_PORT) -> dict[str, Any]:
    response = send_aemu_request({"op": "get_state"}, host, port)
    info = response.get("data", {})
    if response.get("protocolVersion") != 1 or not response.get("ok") or info.get("uiControlEnabled") is not True:
        raise RuntimeError("Requires the PICO v1 test server with UI control")
    table = info.get("capabilities", {})
    for name in capabilities:
        desc = table.get(name, {})
        if table.get("schemaVersion") != 1 or desc.get("version") != 1 or desc.get("supported") is not True:
            raise RuntimeError(f"PICO server does not support {name}")
    return info


def input_receipt(folder: Path, payload: dict, response: dict, timeout: float = 36) -> dict:
    """Save one host receipt per action. Only the Guest can prove the observable outcome."""
    if not response.get("ok") or "actionId" not in response.get("data", {}):
        raise RuntimeError(response)
    action = int(response["data"]["actionId"])
    record = dict(request=payload, actionId=action, host="unknown")
    try:
        result = wait_input_action(action, wait_timeout=timeout)
        record.update(host=result["data"]["state"], queryId=result["requestId"])
        return result
    finally:
        record["checkedAt"] = time.time()
        with (folder / "input-receipts.jsonl").open("a", encoding="utf-8") as output:
            output.write(json.dumps(record)+"\n")


def resolve_adb() -> str:
    if os.path.exists(DEFAULT_ADB):
        return DEFAULT_ADB
    return "adb"


def run_adb(args: list[str], binary: bool = False) -> subprocess.CompletedProcess:
    cmd = [resolve_adb(), "-s", "emulator-5554", *args]
    return subprocess.run(cmd, capture_output=True, text=not binary, check=False)


def cmd_status(args: argparse.Namespace) -> int:
    adb_out = subprocess.run([resolve_adb(), "devices"], capture_output=True, text=True)
    result: dict[str, Any] = {
        "adbDevices": [line.strip() for line in adb_out.stdout.splitlines()[1:] if line.strip()],
    }
    try:
        resp = send_aemu_request({"op": "get_state"}, args.host, args.port)
        data = resp.get("data", {})
        result["aemuConnected"] = True
        result["uiControlEnabled"] = data.get("uiControlEnabled")
        result["window"] = data.get("state", {}).get("window")
        result["scene"] = data.get("scene")
        result["interaction"] = data.get("interaction")
        result["hmd"] = data.get("hmd")
    except Exception as exc:
        result["aemuConnected"] = False
        result["aemuError"] = str(exc)
    print(json.dumps(result, ensure_ascii=False, indent=2))
    return 0


def cmd_mode(args: argparse.Namespace) -> int:
    control_state('interaction_mode_control_v1', host=args.host, port=args.port)
    resp = send_aemu_request({"op": "set_interaction_mode", "mode": args.mode}, args.host, args.port)
    print(json.dumps(resp, ensure_ascii=False, indent=2))
    return 0 if resp.get("ok") else 1


def cmd_scene(args: argparse.Namespace) -> int:
    resp = send_aemu_request({"op": "set_scene", "scene": args.scene}, args.host, args.port)
    print(json.dumps(resp, ensure_ascii=False, indent=2))
    return 0 if resp.get("ok") else 1


def cmd_tap(args: argparse.Namespace) -> int:
    payload = {
        "op": "inject_guest_tap",
        "source": args.source,
        "hand": args.hand,
        "coordinateSpace": "normalized",
        "x": args.x,
        "y": args.y,
        "holdMs": args.hold_ms,
    }
    resp = send_aemu_request(payload, args.host, args.port)
    if resp.get("ok") and args.wait:
        action_id = resp.get("data", {}).get("actionId")
        if action_id:
            resp = wait_input_action(int(action_id), args.host, args.port)
    print(json.dumps(resp, ensure_ascii=False, indent=2))
    return 0 if resp.get("ok") else 1


def cmd_drag(args: argparse.Namespace) -> int:
    raw_pts = [p.split(",") for p in args.points]
    if len(raw_pts) < 2:
        raise ValueError("drag requires at least 2 x,y points")
    total_ms = max(120, args.duration_ms)
    path = []
    for idx, pair in enumerate(raw_pts):
        at_ms = int(round(total_ms * idx / (len(raw_pts) - 1)))
        path.append({"x": float(pair[0]), "y": float(pair[1]), "atMs": at_ms})
    payload = {
        "op": "inject_guest_drag",
        "source": args.source,
        "hand": args.hand,
        "coordinateSpace": "normalized",
        "holdBeforeMoveMs": 80,
        "holdAfterMoveMs": 80,
        "path": path,
    }
    resp = send_aemu_request(payload, args.host, args.port)
    if resp.get("ok") and args.wait:
        action_id = resp.get("data", {}).get("actionId")
        if action_id:
            resp = wait_input_action(int(action_id), args.host, args.port)
    print(json.dumps(resp, ensure_ascii=False, indent=2))
    return 0 if resp.get("ok") else 1


def cmd_screenshot(args: argparse.Namespace) -> int:
    out_path = Path(args.output)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    proc = run_adb(["exec-out", "screencap", "-p"], binary=True)
    if proc.returncode == 0 and proc.stdout.startswith(b"\x89PNG"):
        out_path.write_bytes(proc.stdout)
        print(json.dumps({"ok": True, "method": "adb_screencap", "path": str(out_path), "bytes": len(proc.stdout)}))
        return 0
    # Fallback: trigger emulator host screenshot tool
    resp = send_aemu_request({"op": "invoke_cmd", "cmd": "TOOL_SCREENSHOT"}, args.host, args.port)
    print(json.dumps({"ok": bool(resp.get("ok")), "method": "aemu_tool_screenshot", "response": resp}))
    return 0 if resp.get("ok") else 1


def cmd_deploy(args: argparse.Namespace) -> int:
    apk = args.apk
    inst = run_adb(["install", "-r", apk])
    if inst.returncode != 0:
        print(json.dumps({"ok": False, "step": "install", "stderr": inst.stderr, "stdout": inst.stdout}))
        return 1
    run_adb(["shell", "pm", "grant", APP_PKG, "com.picovr.permission.SPATIAL_DATA"])
    run_adb(["logcat", "-c"])
    run_adb(["shell", "am", "force-stop", APP_PKG])
    run_adb(["shell", "am", "start", "-n", LAUNCH_ACTIVITY])
    time.sleep(3.0)
    pid = run_adb(["shell", "pidof", APP_PKG]).stdout.strip()
    print(json.dumps({"ok": bool(pid), "pid": pid}))
    return 0 if pid else 1


def main() -> int:
    parser = argparse.ArgumentParser(description="BlankCanvas PICO Emulator Auto-Test CLI")
    parser.add_argument("--host", default=DEFAULT_HOST)
    parser.add_argument("--port", type=int, default=DEFAULT_PORT)
    sub = parser.add_subparsers(dest="cmd", required=True)

    sub.add_parser("status").set_defaults(func=cmd_status)

    p_mode = sub.add_parser("mode")
    p_mode.add_argument("mode", choices=["controller_left", "controller_right", "eye_hand"])
    p_mode.set_defaults(func=cmd_mode)

    p_scene = sub.add_parser("scene")
    p_scene.add_argument("scene")
    p_scene.set_defaults(func=cmd_scene)

    p_tap = sub.add_parser("tap")
    p_tap.add_argument("x", type=float)
    p_tap.add_argument("y", type=float)
    p_tap.add_argument("--source", default="controller", choices=["controller", "eye_hand"])
    p_tap.add_argument("--hand", default="right", choices=["left", "right"])
    p_tap.add_argument("--hold-ms", type=int, default=80)
    p_tap.add_argument("--no-wait", dest="wait", action="store_false")
    p_tap.set_defaults(func=cmd_tap, wait=True)

    p_drag = sub.add_parser("drag")
    p_drag.add_argument("points", nargs="+", help="Normalized x,y pairs, e.g. 0.4,0.5 0.6,0.5")
    p_drag.add_argument("--source", default="controller", choices=["controller", "eye_hand"])
    p_drag.add_argument("--hand", default="right", choices=["left", "right"])
    p_drag.add_argument("--duration-ms", type=int, default=500)
    p_drag.add_argument("--no-wait", dest="wait", action="store_false")
    p_drag.set_defaults(func=cmd_drag, wait=True)

    p_shot = sub.add_parser("screenshot")
    p_shot.add_argument("output")
    p_shot.set_defaults(func=cmd_screenshot)

    p_dep = sub.add_parser("deploy")
    p_dep.add_argument("--apk", default="app/build/outputs/apk/debug/app-debug.apk")
    p_dep.set_defaults(func=cmd_deploy)

    args = parser.parse_args()
    return args.func(args)


if __name__ == "__main__":
    sys.exit(main())
