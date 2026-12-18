"""Compare complete matches using BlankCanvasPerf and PICO compositor logcat exports.

python scripts/pico_battle_metrics.py verification/perf/before verification/perf/after
Each prefix needs a .log (single app process) and a -pxr.log (PxrMetric).
"""
import argparse
from datetime import datetime
import json
from pathlib import Path
import re
from statistics import median


def records(file):
    for line in Path(file).read_text(encoding="utf-8-sig").splitlines():
        if re.match(r"^\d\d-\d\d \d\d:", line):
            stamp = datetime.strptime("2000-" + line[:18].strip(), "%Y-%m-%d %H:%M:%S.%f")
            yield stamp, line


def distribution(values):
    if not values:
        raise ValueError("No measurements inside the match")
    return dict(n=len(values), low=min(values), median=median(values), high=max(values))


def read_matches(prefix):
    runtime = list(records(prefix + "-pxr.log"))
    start = None
    matches = []
    last_setup = {}
    for t, line in records(prefix + ".log"):
        if "BlankCanvasPerf:" not in line:
            continue
        if "targetSetupUs=" in line and "ready=true" in line:
            mode = re.search(r"mode=(\w+)", line)[1]
            last_setup[(line.split()[2], mode)] = int(re.search(r"targetSetupUs=(\d+)", line)[1])
        if "battle=start" in line:
            start = t
            pid = line.split()[2]
            kind = re.search(r"mode=(\w+)", line)
            mode = kind[1] if kind else "UNKNOWN"
            app, work, worst = [], [], []
            peaks = {}
        elif start and "battle=finished" in line:
            if pid != line.split()[2]:
                raise ValueError("App restarted")
            frames = [int(m[1]) for ts, rec in runtime
                      if (ts - start).total_seconds() >= 1 and ts < t
                      and "Pkg=com.pico.spatial.runtime," in rec
                      and (m := re.search(r"FPS=(\d+)/", rec))]
            matches.append(dict(start=str(start.time()), duration=(t - start).total_seconds(),
                                triangles=int(line.split("triangles=")[1].split()[0]),
                                app_fps=distribution(app), runtime_fps=distribution(frames)))
            matches[-1].update(mode=mode, stage_peaks_us=peaks)
            if (pid, mode) in last_setup:
                matches[-1]["last_target_setup_us"] = last_setup.pop((pid, mode))
            if work:
                matches[-1].update(mean_work_us=distribution(work), worst_work_us=max(worst))
            start = None
        elif start and (t - start).total_seconds() >= 4 and "wallFps=" in line:
            if pid != line.split()[2]:
                raise ValueError("App restarted inside a match")
            app.append(float(re.search(r"wallFps=([0-9.,]+)", line)[1].replace(",", ".")))
            # These are nested costs. The match stage includes spirit, patch and target work.
            for field, value in re.findall(r"(\w+)MaxUs=(\d+)", line):
                if int(value) > peaks.get(field, {}).get("us", -1):
                    peaks[field] = dict(us=int(value), window_end=str(t.time()))
            if m := re.search(r"workUs=(\d+) worstUs=(\d+)", line):
                work.append(int(m[1]))
                worst.append(int(m[2]))
    if start or not matches:
        raise ValueError(f"{prefix} is missing a complete match")
    return matches


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("prefix", nargs="+")
    print(json.dumps({p: read_matches(p) for p in parser.parse_args().prefix}, indent=2))
