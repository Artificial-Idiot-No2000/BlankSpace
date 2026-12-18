"""Summarize BlankCanvasPerf logcat. Optionally read the matching PxrMetric stream.

Examples:
    python scripts/pico_studio_metrics.py verification/four-stages/final.log
    python scripts/pico_studio_metrics.py runs/one.log runs/two.log

A <prefix>-pxr.log next to <prefix>.log enables paired runtime data. Timestamps
in both logs must come from the same guest. Samples are log windows, not frames.
Only the first three and slow (>=16ms) async ink transfers are logged. Never use
"reportedInkTransfers" to infer a median or a throughput for all transfers.
"""
import argparse
import json
import re
from pathlib import Path
from statistics import median

from pico_battle_metrics import records


def stats(values):
    return dict(n=len(values), minimum=min(values), median=median(values), peak=max(values)) if values else None


def metrics(filename):
    pxr = filename.with_name(filename.stem + "-pxr.log")
    samples = []
    transfers = []
    locks = []
    pid = None
    for instant, line in records(str(filename)):
        if "BlankCanvasPerf:" not in line:
            continue
        transfer = re.search(r"inkTransferUs=(\d+) page=(\d+) ok=(true|false)", line)
        if transfer:
            transfers.append((instant, line.split()[2], int(transfer[1]), transfer[3] == "true"))
        if "lock stopUs=" in line:
            locks.append(dict(at=str(instant.time()), **{
                key: int(value) for key, value in re.findall(r"(\w+Us)=(\d+)", line)
            }))
        if "wallFps=" not in line:
            continue
        current = line.split()[2]
        if pid is not None and pid != current:
            raise ValueError(f"{filename} spans multiple application processes")
        pid = current
        data = {name: float(s.replace(",", ".")) for name, s in
                re.findall(r"(\w+)=([0-9]+(?:[.,][0-9]+)?)", line)}
        samples.append((instant, data))
    if not samples:
        raise ValueError(f"No BlankCanvasPerf samples found in {filename}")
    first = samples[0][0]
    last = samples[-1][0]
    windows = [data for _, data in samples]
    runtime = []
    if pxr.exists():
        for stamp, msg in records(str(pxr)):
            if first <= stamp <= last and "Pkg=com.pico.spatial.runtime," in msg:
                match = re.search(r"FPS=(\d+)/", msg)
                if match:
                    runtime.append((stamp, int(match.group(1))))

    def describe(rows):
        keys = ("wallFps", "workUs", "worstUs", "maxGapUs", "inputMaxUs", "soundMaxUs",
                "inkMaxUs", "roomMaxUs", "poseMaxUs", "fxMaxUs", "aimMaxUs", "matchMaxUs", "fillMaxUs",
                "spiritMaxUs", "patchMaxUs", "targetMaxUs", "historyMaxUs")
        result = {k: stats([data[k] for data in rows if k in data]) for k in keys}
        for key in ("nINPUT", "nHISTORY", "nSOUND", "gaps33"):
            result[key] = int(sum(row.get(key, 0) for row in rows))
        return {k: v for k, v in result.items() if v is not None}

    def reported(items):
        if not items:
            return None
        return dict(logged=len(items), slow=sum(t >= 16000 for t, _ in items),
                    rejected=sum(not ok for _, ok in items), peakUs=max(t for t, _ in items))

    # The runtime can be much slower than the app's own callbacks. Keep both per input
    # window. Do not silently assign earlier records to a truncated first log window.
    transfers = [(stamp, us, ok) for stamp, owner, us, ok in transfers if owner == pid]
    inputs = []
    for j, (end, data) in enumerate(samples):
        if not data.get("nINPUT"):
            continue
        row = dict(end=str(end.time()), **{key: data[key] for key in (
            "wallFps", "workUs", "worstUs", "maxGapUs", "inputMaxUs", "inkMaxUs", "poseMaxUs",
            "nINPUT", "nHISTORY", "historyMaxUs", "soundMaxUs", "gaps33") if key in data})
        if j:
            start = samples[j - 1][0]
            row["runtimeFps"] = [fps for stamp, fps in runtime if start < stamp <= end]
            row["reportedInkTransfers"] = reported([(us, ok) for stamp, us, ok in transfers
                                                     if start < stamp <= end])
        inputs.append(row)

    return dict(pid=pid, start=first.strftime("%m-%d %H:%M:%S.%f")[:-3],
                end=last.strftime("%m-%d %H:%M:%S.%f")[:-3], locks=locks,
                runtimeFps=stats([fps for _, fps in runtime]), allWindows=describe(windows),
                reportedInkTransfers=reported([(us, ok) for _, us, ok in transfers]),
                inputWindows=inputs,
                drawingWindows=describe([v for v in windows if v.get("nINPUT", 0) > 0]))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("files", nargs="+", type=Path)
    print(json.dumps({p.name: metrics(p) for p in parser.parse_args().files}, indent=2))
