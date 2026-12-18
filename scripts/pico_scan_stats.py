"""Numeric scan diagnostics for the opt-in headset trial. No image export."""
from pathlib import Path
from datetime import datetime
import json
import re

MODES = ("系统", "房间", "局部", "局部精扫", "行走精扫", "桌上物件")
KEYS = frozenset("""
v mode method meshes planes faces reads repeats reject motion missingPose late
views translated aligned fitMm fit75Mm fitSamples anchored shiftMm rotationMdeg
checkMm check95Mm canAdd relative linked seeds blocked conflicts gridMm pieces
flat adjusted added patchFaces stereoReads stereoFrames verifiedSites failed overBudget
buildMs applied
""".split())


def records(text):
    result = []
    for line in text.splitlines()[-8:]:
        if len(line) > 1024:
            continue
        fields = {}
        for token in line.split():
            key, sep, value = token.partition("=")
            if not sep or key not in KEYS or key in fields or not re.fullmatch(r"-?[0-9]{1,10}", value):
                break
            fields[key] = int(value)
        else:
            if (fields.keys() == KEYS and fields["v"] == 3 and fields["mode"] in range(len(MODES))
                    and fields["method"] in range(4) and fields["applied"] in (0, 1)):
                result.append(fields)
    return result


def explain(row):
    if row["mode"] == 0:
        return "系统扫描" + ("已锁定" if row["applied"] else "尚未锁定")
    if row["failed"]:
        return "计算未完成，已保留原画布"
    if row["overBudget"]:
        return "已跳过或达到处理上限，保留原画布"
    if row["mode"] == 4 and row["gridMm"] == 5 and row["pieces"] > 0:
        return "行走桌面候选" + ("已加入画布" if row["applied"] else "未确认加入画布")
    if row["method"]:
        kind = ["", "原有表面校正", "双视角补面", "多视角重建"][row["method"]]
        return kind + ("已加入画布" if row["applied"] else "未确认加入画布")
    minimum = {4: 5, 5: 4}.get(row["mode"], 2)
    if row["views"] < minimum or row["translated"] < 2:
        return "侧移视角不足，换个位置对准同一物体并停稳"
    if not row["canAdd"]:
        return "排除区不确定，未新增表面"
    if not row["anchored"] and not row["relative"]:
        return "缺少对齐参照，可将墙角和地面一起入镜并增加视角"
    if row["linked"] < 2:
        return "不同角度之间的重合或一致性不足"
    if row["seeds"] < 24:
        return "没有可补的前景，原表面已覆盖或该区域受保护"
    return "没有连续可靠的新增表面，原画布已保留"


def export(home, digest, rows):
    path = Path(home) / ("scan-" + datetime.now().strftime("%Y%m%d-%H%M%S-%f") + ".json")
    latest = rows[-1]
    applied = next((row for row in reversed(rows) if row["applied"]), None)
    report = dict(installedApk=digest, lastCalculation=latest, lastApplied=applied, history=rows)
    path.write_text(json.dumps(report, indent=2), encoding="utf8")
    print("最近", len(rows), "次处理的数字摘要已保存到", path)
    for i, row in enumerate(rows):
        mode = MODES[row["mode"]]
        print(i + 1, mode, explain(row), "耗时", row["buildMs"], "毫秒")
    print("最近一次采样", latest["views"], "侧移视角", latest["translated"],
          "通过房间对齐", latest["aligned"], "通过多视角匹配", latest["linked"])
    print("双目读取", latest["stereoReads"], "缓存帧对", latest["stereoFrames"])
    print("本次计算校正点", latest["adjusted"], "新增顶点", latest["added"],
          "补面三角数", latest["patchFaces"], "双目参与点", latest["verifiedSites"])
    if latest["fitMm"] >= 0:
        print("深度图与房间参照中位差", latest["fitMm"], "毫米")
    if latest["checkMm"] >= 0:
        print("结构对齐留出点偏差中位数", latest["checkMm"], "毫米，P95", latest["check95Mm"], "毫米")
    print("这些差值是内部比较，实物贴合精度需要独立测量。未确认的预览不计作落地。")
    return path
