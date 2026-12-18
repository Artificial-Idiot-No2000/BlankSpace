# 白界涂鸦的缺陷跟踪

- [历史缺陷回归清单](docs/QA_ACCEPTANCE_CHECKLIST.md) 是唯一问题台账。开发和体验中发现的问题都在这里登记。先查重，复发沿用原编号并保留旧证据，新问题按序追加。尚未定位的如实标注。
- 阶段性全面评审时，按清单逐个复现和检查，结合整体回归验收项，使用 `scripts/check_regressions.py` 在同一文件内生成并核对本包评审表。报告复发、阻塞和未测项，旧版通过不能代替本次证据。
- 日常定向验证说明实际覆盖范围，不把静态检查或模拟器结果写成头显实测。

## Space Pro 真机用电

- 按用户要求，B3110 保留「显示 → 自动灭屏 → 永不」。仅在需要亮屏操作时用 `adb -s <序列号> shell input keyevent KEYCODE_WAKEUP` 唤醒。
- 测试完成、失败或取消时，确认无人使用且没有其他测试正在接手，用 `adb -s <序列号> shell input keyevent KEYCODE_SLEEP` 熄屏，再用 `adb -s <序列号> shell dumpsys power` 核实 `mWakefulness=Asleep`。若用户要求立即体验，按当次要求交接。
