"""Run -PstudioProbe's isolated checks on a selected authorized PICO. No screen capture."""
import argparse
from pathlib import Path
import hashlib
import os
import re
import secrets
import subprocess
import time
from threading import Thread
from zipfile import ZipFile

PKG = "com.blankcanvas.spatial.contour"
ROOT = Path(__file__).resolve().parents[1]
APK = ROOT / "app/build/outputs/apk"
TOOLS = Path(os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or
             Path.home() / "AppData/Local/Android/Sdk") / "build-tools/35.0.0"
ap = argparse.ArgumentParser()
ap.add_argument("serial")
ap.add_argument("out", type=Path)
ap.add_argument("--profile", choices=("full", "quick", "scan", "resume", "contour", "rounds", "standby", "depth", "precision", "density", "volume", "atelier", "pc", "lab"), default="full",
                help="lab runs only generated depth fixtures, without starting the studio or waking the display")
ap.add_argument("--atelier-stage", choices=("scene", "paint", "full"),
                help="Stop after scene + default stroke, object painting + diorama, or include all ink and save checks")
ap.add_argument("--soak-seconds", type=int, help="Observe foreground frame progress at the end of atelier (5..600)")
ap.add_argument("--pc-fixture", choices=("jitter", "exact", "standby"),
                help="Synthetic depth only. Seeded +/-3 mm perturbation (default) or a noise-free regression case")
ap.add_argument("--pc-wait", type=int, help="Seconds to wait for pc_rebuild.cmd to return the mesh (30..600)")
ap.add_argument("--install", action="store_true")
args = ap.parse_args()
if args.profile != "atelier" and (args.atelier_stage or args.soak_seconds is not None):
    ap.error("--atelier-stage and --soak-seconds require --profile atelier")
if args.profile != "pc" and (args.pc_fixture or args.pc_wait is not None):
    ap.error("--pc-fixture and --pc-wait require --profile pc")
if args.soak_seconds is not None and not 5 <= args.soak_seconds <= 600:
    ap.error("--soak-seconds must be between 5 and 600")
if args.pc_wait is not None and not 30 <= args.pc_wait <= 600:
    ap.error("--pc-wait must be between 30 and 600")
args.atelier_stage = args.atelier_stage or "full"
args.soak_seconds = args.soak_seconds or 5
args.pc_wait = args.pc_wait or 240
args.pc_fixture = args.pc_fixture or "jitter"
synthetic = args.profile in {"atelier", "pc", "lab"}
headless = args.profile in {"pc", "lab"}
device = ["adb", "-s", args.serial]
def command(*argv, timeout=25):
    return subprocess.check_output(argv, encoding="utf-8", errors="replace", timeout=timeout, stderr=subprocess.STDOUT).strip()
def sh(*argv):
    return command(*device, "shell", *argv)
def check_package(file, name):
    manifest = command(str(TOOLS / "aapt.exe"), "dump", "badging", str(file))
    if not manifest.startswith("package: name='" + name + "'"):
        raise ValueError("unexpected package")
    digest = hashlib.sha256(file.read_bytes()).hexdigest()
    def installed():
        paths = sh("pm path "+name+" || true").splitlines()
        return paths and sh("sha256sum", paths[0].removeprefix("package:")).startswith(digest)
    if not installed():
        if not args.install:
            raise ValueError("APK mismatch, build and install the pair first")
        result = command(*device, "install", "-r", str(file), timeout=150)
        if "Success" not in result or not installed():
            raise ValueError("APK could not be verified")
    return digest

def wake():
    for attempt in range(3):
        try:
            sh("input", "keyevent", "KEYCODE_WAKEUP")
            return
        except (subprocess.CalledProcessError, subprocess.TimeoutExpired) as err:
            print("wake attempt",attempt+1,"failed",str(err.output or "")[:90])
            time.sleep(.4)

def telemetry():
    return [x.strip() for x in sh("dumpsys", "battery").splitlines() if re.match(r"^\s*(level|temperature):", x)]

def check_isolated_probe(file):
    # An older test runner falls through to a real scan on an unfamiliar profile.
    # Verify the local DEX first, then check_package matches its digest on device.
    markers = [b"studio-probe-isolated-v2"]
    if args.profile == "lab":
        markers.append(b"studio-probe-lab-v1")
    with ZipFile(file) as package:
        for name in package.namelist():
            if re.fullmatch(r"classes\d*\.dex", name):
                dex = package.read(name)
                markers = [marker for marker in markers if marker not in dex]
        if markers:
            raise SystemExit("Old test APK cannot isolate this profile. Rebuild the studioProbe pair first.")

def lab_complete(lines, run_key):
    required = ("studio-probe-lab-v1", "labPanel=ok", "labWalk=ok", "labItem=ok",
                "labNoDesk=ok", "labComplete=ok", "noRoomCapture=ok")
    return all(any(row.endswith("run=" + run_key + " " + marker) for row in lines)
               for marker in required)

def main():
    if not synthetic and "com.picovr.permission.SPATIAL_DATA: granted=true" not in sh("dumpsys", "package", PKG):
        raise SystemExit("Wearer must grant spatial permission in the trial first")
    test_apk = APK/"androidTest/contour/app-contour-androidTest.apk"
    if synthetic:
        check_isolated_probe(test_apk)
    sha = check_package(APK/"contour/app-contour.apk", PKG)
    probe_sha = check_package(test_apk, PKG+".test") if args.profile != "resume" else None
    print(sha, telemetry(), flush=True)
    args.out.parent.mkdir(parents=True, exist_ok=True)
    with args.out.open("w",encoding="utf-8") as log:
        log.write("sha256="+sha+" profile="+args.profile+"\n")
        if probe_sha:
            log.write("probeSha256="+probe_sha+"\n")
        run_key = secrets.token_hex(6) if synthetic else ""
        options = ["-e","runKey",run_key] if synthetic else []
        if args.profile == "atelier":
            options += ["-e","stage",args.atelier_stage,"-e","soak",str(args.soak_seconds)]
        elif args.profile == "pc":
            options += ["-e","pcWait",str(args.pc_wait),"-e","pcFixture",args.pc_fixture]
        if synthetic:
            log.write("synthetic=true options="+" ".join(options)+"\n")
            log.flush()
        stamp = sh("date","+%m-%d_%H:%M:%S.000").replace("_"," ")
        tags = ["StudioProbe:I","BlankCanvasPerf:I"]
        if not synthetic:
            tags += ["StudioHealth:I","RealMeshSource:I","RoomContour:I","AndroidRuntime:E"]
        logcat = subprocess.Popen([*device,"logcat","-v","time","-T",stamp,*tags,"*:S"],
            stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
        lines = []
        def collect():
            pid = None
            for line in logcat.stdout:
                row = line.decode("utf-8","replace").rstrip()
                if synthetic:
                    # No broad app logs in a synthetic run. Reject old sessions,
                    # including a previous "done" in the same wall-clock second.
                    match = re.search(r"\b(StudioProbe|BlankCanvasPerf)\s*\(\s*(\d+)\):\s*(.*)$", row)
                    if not match:
                        continue
                    tag, source, text = match.groups()
                    if tag == "StudioProbe" and text.startswith("run="+run_key+" "):
                        pid = source
                        print(text,flush=True)
                        ready = re.match(r"run=[0-9a-f]{12} pcReady=([0-9A-F]{8})\b",text)
                        if ready and args.profile == "pc":
                            print("Run in a second PowerShell window from the project root",flush=True)
                            serial = args.serial if re.fullmatch(r"[A-Za-z0-9._:-]+",args.serial) else "YOUR_USB_SERIAL"
                            print(r".\scripts\pc_rebuild.cmd --serial " + serial + " --code " + ready[1],flush=True)
                    elif tag=="BlankCanvasPerf" and pid==source and args.profile=="atelier":
                        if not text.startswith(("wallFps=","batch stagedZonesUs=","lock stopUs=","inkTransferUs=")):
                            continue
                        # Numeric counters only. Never retain identifiers or freeform metadata.
                        counters = re.findall(r"\b([A-Za-z][A-Za-z0-9]*)=(-?\d+(?:[.,]\d+)?)(?=\s|$)",text)
                        row = "perf "+" ".join(k+"="+v for k,v in counters)
                    else:
                        continue
                    log.write(row+"\n")
                    log.flush()
                lines.append(row)
        reader = Thread(target=collect, daemon=True)
        reader.start()
        start = time.monotonic()
        timed_out = False
        sleep_flags = []
        try:
            if not headless:
                wake()
            if args.profile=="resume":
                sh("am","start","-a","android.intent.action.MAIN","-c","android.intent.category.LAUNCHER",
                    "-n",PKG+"/com.blankcanvas.spatial.platform.LaunchActivity")
                proc = None
            else:
                proc = subprocess.Popen([*device,"shell","am","instrument","-w","-e","profile",
                    args.profile,*options,PKG+".test/com.blankcanvas.spatial.probe.StudioProbe"],
                    stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
            park_start = None
            timeout = {"resume":39,"standby":515,"full":350,"rounds":325,"quick":350,
                       "atelier":330+args.soak_seconds,"pc":100+args.pc_wait}.get(args.profile,220)
            while (proc is None or proc.poll() is None) and time.monotonic()-start < timeout:
                t = time.monotonic()-start
                if headless or args.serial.startswith("emulator-"):
                    time.sleep(1.2)
                    continue
                state = sh("dumpsys power | grep mWakefulness=").strip()
                if not sleep_flags or sleep_flags[-1][1]!=state:
                    sleep_flags.append((round(t),state))
                if args.profile=="standby" and park_start is None and any("standbyBegin" in s for s in lines):
                    park_start = t
                parked=park_start is not None and t-park_start<319
                if "Awake" not in state and not parked and (proc is not None or t<6 or t>=24):
                    wake()
                time.sleep(min(16,320-(t-park_start)) if parked else 1.25)
            if proc is not None:
                if proc.poll() is None:
                    timed_out = True
                    print("instrumentation timeout",flush=True)
                    proc.terminate()
                response = proc.communicate(timeout=8)[0].decode("utf-8","replace")
                if not synthetic:
                    print(response[-420:])
            time.sleep(1)
        finally:
            logcat.terminate()
            logcat.wait(timeout=10)
            reader.join(timeout=5)
            for line in ([] if synthetic else lines):
                if re.search(r"(StudioProbe|StudioHealth|BlankCanvasPerf|RealMeshSource|RoomContour|AndroidRuntime)\s*\(",line) and not re.search(r"(?i)([0-9a-f]{8}-[0-9a-f]{4}|position=|origin=|direction=)",line):
                    if "AndroidRuntime" in line and not any(k in line for k in (PKG,"FATAL EXCEPTION","com.blankcanvas","Caused by:")):
                        continue
                    log.write(line+"\n")
                    if "StudioProbe" in line or "StudioHealth" in line or "FATAL" in line:
                        print(line.split("): ",1)[-1][:390])
            print(sleep_flags, telemetry())
            log.write("power="+str(sleep_flags)+"\n")
        # A package update also reports "Process crashed" to am instrument. Keep
        # interrupted trials separate from app defects and from completed results.
        for name, digest in ((PKG, sha),(PKG+".test",probe_sha)):
            if digest is None:
                continue
            path = sh("pm path "+name+" || true").splitlines()
            if not path or not sh("sha256sum",path[0].removeprefix("package:")).startswith(digest):
                log.write("interrupted=packageChanged name="+name+"\n")
                raise SystemExit("Package changed during this check, discard the run")
        if synthetic:
            lab_ok = args.profile != "lab" or (proc.returncode == 0 and lab_complete(lines, run_key))
            completed = (not timed_out and
                         lab_ok and
                         any("studio-probe-isolated-v2 profile="+args.profile+" isolated=true synthetic=true" in row for row in lines) and
                         re.search(r"(?m)^INSTRUMENTATION_RESULT: failures=[ \t]*\r?$",response) and
                         re.search(r"(?m)^INSTRUMENTATION_CODE: -1\r?$",response) and
                         any(row.endswith("run="+run_key+" done failures=none") for row in lines))
            if not completed:
                reason = ("timeout" if timed_out else
                          "process_crashed" if "Process crashed" in response else
                          "instrumentation_failed" if "INSTRUMENTATION_FAILED" in response else
                          "lab_incomplete_or_failed" if not lab_ok else
                          "check_failed" if any("done failures=" in row for row in lines) else
                          "no_completion")
                log.write("result=incomplete_or_failed reason="+reason+"\n")
                raise SystemExit(f"No verified completion ({reason}). Check the last step, package and foreground state.")
            log.write("result=passed\n")
            return
        if proc is not None and ("INSTRUMENTATION_RESULT: failures=" not in response or
            "INSTRUMENTATION_CODE: -1" not in response or not any("done failures=none" in row for row in lines)):
            raise SystemExit(1)
if __name__ == "__main__":
    main()
