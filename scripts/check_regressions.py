"""Keep stage review results next to the only issue list. No dependency on the emulator."""
import argparse
import hashlib
import re
from pathlib import Path

REGISTER = Path(__file__).resolve().parents[1] / "docs/QA_ACCEPTANCE_CHECKLIST.md"
ROW = re.compile(r"^\| \*\*(BUG-\d{3,})\*\* \|")
HEADER = "### 评审包 "


def issues(document):
    ids = []
    for line in document.splitlines():
        if not line.startswith("| **BUG"):
            continue
        cells = line.strip("|").split("|")
        match = ROW.match(line)
        expected = f"BUG-{len(ids) + 1:03d}"
        if not match or match[1] != expected or len(cells) != 7 or not all(v.strip() for v in cells):
            raise ValueError(f"{expected} 缺失、顺序错误、重复或字段不全")
        ids.append(expected)
    if len(ids) < 80:
        raise ValueError("历史清单不完整，请核对版本")
    return ids


def review(document, ids, sha, start=False):
    marker = HEADER + sha
    parts = document.splitlines()
    if start:
        if marker in parts:
            raise ValueError("已有该包的评审，请更新原表")
        return ("\n\n" + marker + "\n\n| 编号 | 结果 | 本次证据或原因 |\n|---|---|---|\n"
                + "".join(f"| {key} | 未测 | — |\n" for key in ids))
    if parts.count(marker) != 1:
        raise ValueError("找不到唯一匹配的评审包，请先为该 APK 开始评审")
    rows = {}
    for line in parts[parts.index(marker) + 1:]:
        if line.startswith("#"):
            break
        if not line.startswith("| BUG"):
            continue
        cells = [v.strip() for v in line.strip("|").split("|")]
        if len(cells) != 3 or cells[0] in rows or cells[0] not in ids:
            raise ValueError("评审编号或格式错误 " + line)
        rows[cells[0]] = cells[1:]
    pending = []
    for key in ids:
        result, evidence = rows.get(key, ("漏项", ""))
        if result != "通过" or evidence in ("", "—", "-", "待补"):
            pending.append(key + " " + (result if result != "通过" else "缺证据"))
    if pending:
        raise ValueError(f"{len(pending)} 项尚未通过\n" + "\n".join(pending))
    return None


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--start", type=Path, metavar="APK")
    mode.add_argument("--check", type=Path, metavar="APK")
    args = parser.parse_args()
    doc = REGISTER.read_text(encoding="utf-8")
    ids = issues(doc)
    print(f"历史清单共 {len(ids)} 项，编号连续，字段完整")
    apk = args.start or args.check
    if apk:
        sha = hashlib.sha256(apk.read_bytes()).hexdigest()
        result = review(doc, ids, sha, bool(args.start))
        if result:
            with REGISTER.open("a", encoding="utf-8") as handle:
                handle.write(result)
            print("已追加本包评审表，初始结果全部未测")
        else:
            print(f"{sha} 所有条目均已记录通过和证据，请人工核验证据内容")


if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError) as exc:
        raise SystemExit(str(exc))
