# BlankCanvas 空间涂鸦 — 整体验收与历史缺陷回归清单

> **使用规范**：
> 1. 每次在开发或体验过程中发现新 Bug 或交互痛点，必须立即追加为新的 `BUG-XXX` 条目，记录**现象、根因、修复位置、自动化/实机验证方法**。
> 2. 当用户要求进行**「整体验收」**时，必须逐条检查本清单中的**全部条目**（单元测试 + PICO Emulator 截图/遥测实测 + 代码静态确认），给出逐项 PASS / FAIL 报告，绝不遗漏任何历史问题。
> 3. **工程 Git 铁律**：在开启任何大版本功能开发或大改前，必须先将当前稳定版本提交并推送到 `main`（含版本 Tag），再新建独立特性分支开发，无需用户提醒。

---

## 一、历史缺陷回归清单（全量排查项）

这里是唯一问题台账。问题复发时更新原条目，注明复发版本、处理过程及证据，保留原始记录。根因未明时写明待定位。下表结果只代表记录当时的验证范围。[房间精修定向复测](../verification/room-craft/REPORT.md) 不替代阶段性全面评审。

| 编号 | 模块 | 历史问题描述 | 根因与修复位置 | 验收检查方法 | 历史结果或进度 | 记录版本 |
| :--- | :--- | :--- | :--- | :--- | :---: | :---: |
| **BUG-001** | 空间扫描 | 扫描环境只看到预设白模房间，看不到真实扫描环境 | [RealMeshSource.kt](../app/src/main/java/com/blankcanvas/spatial/core/mesh/RealMeshSource.kt) 接入 PICO `MeshTrackingManager` / `PlaneTrackingManager`，授权后默认优先走真实网格源 | 启动应用在 `bedroom_day` 中确认识别到真实房间床/台灯/窗帘/书架白模 | PASS | v1.3.2 |
| **BUG-002** | 白模安全 | 立式台灯支撑柱、弧面家具等细柱/曲面缺少轮廓线，存在碰撞安全隐患 | [WhiteOutlineRenderer.kt](../app/src/main/java/com/blankcanvas/spatial/core/mesh/WhiteOutlineRenderer.kt) 提取特征折角边 + 360° 曲面反面轮廓壳（`silhouetteEntity`） | 锁定后检查立式台灯细柱、底座、花瓶、枕头在纯白模式下均有清晰黑色轮廓 | PASS 2026-12-18 在[单帧合成试验](../verification/precision-scan/user-scan/edges.txt)中，2 米处 4 厘米宽的竖条在 100 个采样位置均有前景读数，仅 14 个位置能形成三角面。细结构还会在生成轮廓前丢失。未做头显薄杆测量。 2026-12-18 窄条补面在[头显运算测试](../verification/scan-v3/v1-device-volume.log)中由七个合成视角生成 577 面，宽 46 毫米、距离 1.65 米。实物宽度、轮廓和遮挡仍待核验。 2026-12-18 新增半径 225 毫米的曲面测量基准，7 个合成角度、约 1.8% 缺测和 ±4 毫米噪声。初版重建只命中 169/187 条射线，已命中部分 P95 约 1.48 毫米，边缘漏面原因待定位。见[失败证据](../verification/scan-v3/curve-baseline.log)。 在轮廓处，斜向视角离散像素把后墙当作空闲证据。DepthVolume 的前景邻点仅使该背景采样弃权，禁止单个边缘像素沿斜面外推。另有[重噪声基线](../verification/scan-v3/noise-baseline.log)，21% 随机缺测、±26 毫米噪声时 296/987 射线命中。[全局滤波实验](../verification/scan-v3/denoise-rejected.log)提高嘈杂输入覆盖，但干净的圆柱回落至 177/187，已弃用无条件滤波。 2026-12-18 候选试验包 c1df0301 只在高噪声图使用同层对称采样，并在仍有独立支持时最多剔除一个离散测量。圆柱恢复至 187/187，槽板命中 142/142，14 条开口射线均到达后墙。[模拟器](../verification/scan-v3/candidate-emu-volume.log)另测 40 个合成视角耗时 4392 毫秒，堆采样最高 90 MiB。高噪声组仍有 179/987 漏点，[30 组合成测试](../verification/scan-v3/geometry.csv)不代替真机曲面验收。 最终 4d601672 [模拟器重测](../verification/scan-v3/final-emu-volume.log)同一基准仍为 187/187 与 142/142，40 个合成视角重建和检查用时 4169 毫秒，Java 堆采样最高 80 MiB。 | v1.3.2 |
| **BUG-003** | UI 视觉 | 浅色半透明 UI 与纯白房间背景对比度过低，看不清字 | [CloudCrystalComponents.kt](../app/src/main/java/com/blankcanvas/spatial/ui/theme/CloudCrystalComponents.kt) 升级 Obsidian Studio Glass 深色高对比玻璃规范 | 截取纯白背景下的顶部 HUD、底部 Dock、工具箱、调色盘，确认文字与边界清晰锐利 | PASS | v1.3.2 |
| **BUG-004** | UI 交互 | 仪表盘弹窗可拖动且未开局遮挡视野；菜单内容过长溢出露边；关闭菜单后无处呼出；标题栏 `-`/`×` 混淆且中圆点不能隐藏 | [BlankCanvasApp.kt](../app/src/main/java/com/blankcanvas/spatial/BlankCanvasApp.kt)、[BlankCanvasStage.kt](../app/src/main/java/com/blankcanvas/spatial/ui/stage/BlankCanvasStage.kt)、[ToolboxWindowActivity.kt](../app/src/main/java/com/blankcanvas/spatial/ui/ToolboxWindowActivity.kt)：常驻头锁底部 Dock（含 `打开菜单`）、仅对战开局显示战况条、子页面分离零溢出、保留系统默认中间拖动圆点 | 确认开局前无战况条、主面板/调色盘/空间扫描三页均无底部截断露边、关闭菜单后点 `打开菜单` 可随时呼出、窗口底部拖动圆点存在 | PASS | v1.3.2 |
| **BUG-005** | 空间对齐 | 打开透视后白模与真实场景整体存在约 25.6cm 严重偏移 | [BlankCanvasStage.kt](../app/src/main/java/com/blankcanvas/spatial/ui/stage/BlankCanvasStage.kt) 通过 `stageOrigin.convertPositionFrom / RotationFrom / ScaleFrom` 对齐 OpenXR `worldRootEntity` | 切换 `安全55%` 检查 `Initial OpenXR worldRoot` 已补偿 `-0.256m`；垂直方向误差 0px（注：模拟器单眼预览自带固定 ~3.2cm 半瞳距水平视差，属模拟器预览特性） | PASS 2026-12-18 用户佩戴精扫后仍见错位，未量得实际偏差，尚不能归因于旧版原点问题。[Open3D 合成对照](../verification/precision-scan/user-scan/README.md)仅将第二帧偏航增加 1°，深度绝对误差中位数由 1.34 增至 9.12 毫米。需分别核对时间同步、传感器投影和世界坐标。 2026-12-18 [共同偏移对照](../verification/precision-scan/user-scan/order.txt)中双视角同时沿 Z 轴偏移正负 50 毫米，内部校验仍通过，而顶点相对合成曲面的中位误差约 50 毫米。无独立世界支撑时需要额外验证。这不代表真机有固定的 50 毫米偏移。 2026-12-18 [实屋抽样](../verification/scan-v3/v1-device-depth.log)中系统网格与一帧深度图之间的中位差 48 毫米。两者都不能代替物理真值。校正平移及小转角仅在独立采样改善时采用。 2026-12-18 早期包 d95e108c 在静置头显两次诊断中求得 46、40 毫米平移和 1.315°、1.171° 转角，[第一次](../verification/scan-v3/v6-device-series.log)与[第二次](../verification/scan-v3/v6-device-series-b.log)的结构留出点中位差 6、7 毫米。全图和边缘差异更大。交付包引入有条件的视角间点到面校正，[模拟器合成视角](../verification/scan-v3/candidate-emu-volume.log)结构 P95 从 21 降到 9 毫米。未做该包真机横移验证。 最终 4d601672 的[模拟器对照](../verification/scan-v3/final-emu-volume.log)中，已知 40 毫米偏移板的中心剩余偏差 1.97 毫米。该数据来自合成深度。 | v1.3.2 |
| **BUG-006** | 涂鸦命中 | 天花板和床帘部分竖条区域怎么点都上不了色 | [WhiteOutlineRenderer.kt](../app/src/main/java/com/blankcanvas/spatial/core/mesh/WhiteOutlineRenderer.kt) 双面碰撞网格 + [ChunkRayBvh.kt](../app/src/main/java/com/blankcanvas/spatial/core/paint/ChunkRayBvh.kt) 双面射线求交 + [SurfacePaintCanvas.kt](../app/src/main/java/com/blankcanvas/spatial/core/paint/SurfacePaintCanvas.kt) `orientNormalTowardView` | 单元测试 + 实测对天花板与窗帘褶皱正反面喷涂均可正常上色 | PASS | v1.3.2 |
| **BUG-007** | 精细涂鸦 | 按顶点上色时遇到大三角形会一整片变色，无法像画家一样精细绘画 | [SurfacePaintCanvas.kt](../app/src/main/java/com/blankcanvas/spatial/core/paint/SurfacePaintCanvas.kt) 独立单 Draw Call 精细表面笔迹层 + `4mm–12cm` 连续感知笔刷滑条 | 最小 `4mm` 极细笔在大面墙体上画细线，确认不会扩散染整面墙 | PASS | v1.3.2 |
| **BUG-008** | 边缘防悬空 | 笔迹圆点是平面，在桌边/边缘绘制时颜料超出边缘悬空或穿透凹角墙体 | [SurfacePaintCanvas.kt](../app/src/main/java/com/blankcanvas/spatial/core/paint/SurfacePaintCanvas.kt) 2-Ring 贴面投影 + 二分边缘裁剪（`EDGE_BINARY_SEARCH_STEPS`） | 单测 `surfaceConformingEdgeClampingPreventsOverhangAndWallPenetration` + 边缘实测零悬空 | PASS | v1.3.2 |
| **BUG-009** | 扫描流畅度 | 扫描等待很久后白模一次性刷出，缺乏渐进引导动画，移动时卡顿 | [SpatialTileSplitter.kt](../app/src/main/java/com/blankcanvas/spatial/core/mesh/SpatialTileSplitter.kt) + [ScanGuideTracker.kt](../app/src/main/java/com/blankcanvas/spatial/core/mesh/ScanGuideTracker.kt) + [SpatialScanWaveEffect.kt](../app/src/main/java/com/blankcanvas/spatial/core/fx/SpatialScanWaveEffect.kt) 视线锥渐进扫描 + 8 扇区罗盘 + 青光晕染波 + 3D 未扫信标 + 后台线程构建 BVH | 模拟器开启渐进扫描模拟，转头时逐块青光扫出白模，未扫方位有 3D 信标指引，锁定后平滑溶解至 100% 纯白 | PASS。第 37 轮 [扫描 33%](../verification/studio-launch/studio37/origin.png) 即锁定，[白模](../verification/studio-launch/studio37/blank.png) 两侧墙脚仍能看见原地面。卧室第 20 组地面分片中心分别偏离正前方 50.8° 和 42.4°，超出 42° 揭示范围。保留按视线扫描和房间标识，补足提前锁定提示 | v1.3.2 |
| **BUG-010** | 稳定性 | `RealMeshSource` 后台线程并发修改 `trackedMeshIds`/`trackedPlaneIds` 引发 `NullPointerException` 崩溃 | [RealMeshSource.kt](../app/src/main/java/com/blankcanvas/spatial/core/mesh/RealMeshSource.kt) 增加 `stateLock` 线程安全锁 | 全流程扫描/重扫/锁定期间 `adb logcat -s AndroidRuntime:E` 为空 | PASS | v1.3.2 |
| **BUG-011** | 线框伪影 | 平直墙面切片出现斜向条纹网格线 | [WhiteOutlineRenderer.kt](../app/src/main/java/com/blankcanvas/spatial/core/mesh/WhiteOutlineRenderer.kt) 与 [SpatialMeshData.kt](../app/src/main/java/com/blankcanvas/spatial/core/mesh/SpatialMeshData.kt) 增加 `hasExtractedContours` 标志，空轮廓平直切片不再回退全三角线框 | 实机截图检查大面积白墙与天花板干净纯白，无斜向对角线框。删去 10% 标签时对照完整输入的原始及分片边表，另测开边、锐角、同位分界和不同已知类别 | 初验通过。第 34 轮[混合输入](../verification/semantic-quality/mixed-27-34.txt)卧室原始边 17,992 条，旧版同样输入 17,144 条，完整标签只有 12,901 条。未知顶点和已知顶点的连线被当作语义边，新增类别使此问题更明显。[双三角平面](../verification/semantic-quality/units-35pre.txt)同样多出一条斜线。FeatureContours 保留开边、折边、不同已知标签与重复坐标上的异类接缝。用完整标签作为轮廓基准，两版删标签数据各自对照 | v1.3.2 |
| **BUG-012** | 平面残留 | 拱门/左柜/花瓶上方残留旧 `PlaneAnchor` 细分网格 | [SpatialTileSplitter.kt](../app/src/main/java/com/blankcanvas/spatial/core/mesh/SpatialTileSplitter.kt) `removeSourceChunk` + [VertexPaintEngine.kt](../app/src/main/java/com/blankcanvas/spatial/core/paint/VertexPaintEngine.kt) `removeChunksBySourceGroup` + [BlankCanvasCoordinator.kt](../app/src/main/java/com/blankcanvas/spatial/core/BlankCanvasCoordinator.kt) `removedSourceChunkIds` 竞态过滤 | 单测 + 实机截图检查拱门、左柜与花瓶上方无残留网格 | PASS | v1.3.2 |
| **BUG-013** | 透视阴影 | 墙面和床体在半透明透视或溶解动画期出现大片灰矩形阴影 | [WhiteOutlineRenderer.kt](../app/src/main/java/com/blankcanvas/spatial/core/mesh/WhiteOutlineRenderer.kt) 跳过平直墙面/平面轮廓壳，且半透明期间从场景树卸载背面轮廓壳 | 切换 `安全55%` / `轻透视80%` 及锁定溶解过渡时检查墙面/床体无灰色矩形块 | PASS | v1.3.2 |
| **BUG-014** | 调色盘排版 | 调色盘加入「最近使用 6 色」后底部 4 个语义填色按钮被挤压裁切 | [ToolboxWindowActivity.kt](../app/src/main/java/com/blankcanvas/spatial/ui/ToolboxWindowActivity.kt) 重构为 VR 空间色轮 + 3D 颜料球 + 6 色系单行大圆珠，底部语义按钮留白充足 | 截图验证 VR 调色盘所有模块及底部 4 个语义填色按钮完整显示无裁切 | PASS | v1.3.2 |
| **BUG-015** | 对战性能 | 白界争锋模式帧率从 60 FPS 暴跌至 ~10 FPS | [BattleStateMachine.kt](../app/src/main/java/com/blankcanvas/spatial/core/battle/BattleStateMachine.kt) 1Hz 倒计时刷新 + 精灵状态按需刷新 + [AISpiritSystem.kt](../app/src/main/java/com/blankcanvas/spatial/core/battle/AISpiritSystem.kt) 改用 `UnlitMaterial` 与纯解析射线命中 + HUD 移除冗余全屏毛玻璃模糊 | 开启 90 秒对战观察战况条、AI 精灵 Splatoon 泼墨与结算流程无卡死无报错 | PASS。第 42 轮模拟器两局 90 秒经典占地都完成结算，应用每 4 秒一组的帧率中位数约为 55.7、54.1，最低 38.0、49.7 帧。第一局音效调用最大 221 微秒，第二局 132 微秒。仍有慢帧，未重现原先持续约 10 帧的严重退化。[同一进程日志](../verification/studio-launch/q42-hour.log) 2026-12-18 试验包在同一模拟器进程完成两局 90 秒与两局 30 秒。见[首局](../verification/precision-scan/ui/r2classicEnd.png)和[重赛](../verification/precision-scan/ui/r2againEnd.png)。性能见 BUG-063。 | v1.3.2 |
| **BUG-016** | 合成器合批 | 锁定后 247 个切片产生 ~650 个 Draw Call 与 247 个静态碰撞体，导致 `com.picoxr.worldspace` 耗时 130–255ms、移动时白模滞后回弹 | [WhiteOutlineRenderer.kt](../app/src/main/java/com/blankcanvas/spatial/core/mesh/WhiteOutlineRenderer.kt) `bakeLockedRoomBatch` 锁定后 3-Draw-Call 静态合批 + [SurfacePaintCanvas.kt](../app/src/main/java/com/blankcanvas/spatial/core/paint/SurfacePaintCanvas.kt) 懒挂载 + [PaintGunController.kt](../app/src/main/java/com/blankcanvas/spatial/core/gun/PaintGunController.kt) 纯 `UnlitMaterial` | 检查日志 `Baked N chunks into 3-Draw-Call room batch` 且 `BlankCanvasPerf` 稳定 58–60 FPS | PASS 2026-12-18 同包锁定后静止阶段回调约 60 帧，无法据此判定实际合成帧率。对战中两者都降低，见 BUG-063。未确认静态合批退化。 | v1.3.2 |
| **BUG-017** | 撤销穿透 | 点击底部 Dock 或工具箱「撤销」按钮时，喷枪会先喷出一笔再把刚才那一笔撤销，导致撤销形同虚设 | [BlankCanvasCoordinator.kt](../app/src/main/java/com/blankcanvas/spatial/core/BlankCanvasCoordinator.kt) + [CloudCrystalComponents.kt](../app/src/main/java/com/blankcanvas/spatial/ui/theme/CloudCrystalComponents.kt) `registerSpatialUiSurface`（`PointerEventPass.Initial` 悬停/按压隔离）+ `65ms` 扳机防穿透保护 + `undoLastStroke` 保护窗 | 单测 + 模拟器画 1 笔 -> 点 1 次「撤销」-> 确认原笔迹彻底消失且屏幕无任何新喷涂杂点 | PASS 第 28 轮低帧率状态下，715 毫秒撤销期间出现 5 次画布输入与 [意外的第 4 条笔迹](../verification/studio-launch/studio28/check-press.png)。点回第 3 步，再单击撤销和重做可正常回退整块填色。需验证面板射线与悬停事件的到达顺序。。第 30 轮连续单步撤销至画布空白，未出现额外笔画。另查 BUG-054。。第 38 轮连续撤销[第 4 次](../verification/studio-launch/studio38/fill-back-4.png)与[第 5 次](../verification/studio-launch/studio38/fill-back-5-settled.png)相比，挂画上方和圆边出现橙线，原填色保留，未能确认来源。另见[短按未清除结果](../verification/studio-launch/canvas-Q38.json)。第 39 轮跨进程恢复后看到[旧草稿的额外笔迹](../verification/studio-launch/studio39/draft-parked.png)，说明当时写入了画布。[八次撤销](../verification/studio-launch/undone-39.json)和[重启后单笔检查](../verification/studio-launch/canvas-Q40.json)均通过，暂未定位上一包第五次按下未到达历史按钮的原因 | v1.3.2 |
| **BUG-018** | 双重绘制 | 点一下鼠标（尤其是正常人按住 120–300ms 的点击）会在鼠标点击位置和喷枪指向位置分别各画一次（一次点击产生两个点） | [BlankCanvasCoordinator.kt](../app/src/main/java/com/blankcanvas/spatial/core/BlankCanvasCoordinator.kt) `InputGuardLogic` 在模拟器下彻底禁用偏移手柄的原始 `triggerPressed` 补射，真机下 `SpatialView` 命中即锁死至松手 + [BlankCanvasStage.kt](../app/src/main/java/com/blankcanvas/spatial/ui/stage/BlankCanvasStage.kt) 去重 `detectSpatialPointerEvent` 与 `detectSpatialTapGesture` | 单测 + 模拟器执行 **300ms 慢点击** 1 次，确认只出现 1 个落点，枪口激光处绝对零杂点 | PASS 2026-12-18 卧室模拟器 300 毫秒单点 189 像素，第二点后 484 毫秒撤销恢复第一个点，逐像素差异为 0。[颜色统计](../verification/precision-scan/ui/cyan.json)。 | v1.3.3 |
| **BUG-019** | 菜单召回 | 菜单已处于打开状态但用户转身/走动使其不在当前视野内时，点「打开菜单」不会将菜单移回视野中央 | [BlankCanvasCoordinator.kt](../app/src/main/java/com/blankcanvas/spatial/core/BlankCanvasCoordinator.kt) `shouldResummonToolboxToCenter()` + [BlankCanvasStage.kt](../app/src/main/java/com/blankcanvas/spatial/ui/stage/BlankCanvasStage.kt) 超出 28° 视锥或距离异常时自动关闭并重新在视野正中打开，同时保留当前子页 | 单测 + 打开菜单 -> 转身使菜单移出视野 -> 点击底部 Dock「打开菜单」-> 菜单立刻回到眼前正中央 | PASS | v1.3.2 |
| **BUG-020** | 长按连喷 | 修复双点问题禁用模拟器偏移手柄补射后，长按鼠标不移动时不再连续喷涂 | [BlankCanvasCoordinator.kt](../app/src/main/java/com/blankcanvas/spatial/core/BlankCanvasCoordinator.kt) `updateActiveSpatialPointerHold` + `onFrameUpdate` 42ms 连续在精确光标位置补喷（松手自动停止并封笔），彻底兼顾「单点单落点」与「长按/拖拽丝滑连喷」 | 模拟器长按拖动与定点长按（散弹/炸弹/笔刷），确认连续喷涂流畅、松手即停、枪口零杂点 | PASS | v1.3.4 |
| **BUG-021** | 撤销体验 | 第一次点击底部 Dock「撤销」后，因状态文本变短导致撤销按钮水平位移，不便连续点击；缺少长按连续撤销 | [BlankCanvasStage.kt](../app/src/main/java/com/blankcanvas/spatial/ui/stage/BlankCanvasStage.kt) 底部 Dock 状态文字定宽 `228.dp`（单行省略）+「撤销」常驻定宽 `54.dp` 槽位 + [CloudCrystalComponents.kt](../app/src/main/java/com/blankcanvas/spatial/ui/theme/CloudCrystalComponents.kt) `pressAndHoldRepeat` 支持单点撤销与长按 `115ms` 连续回退 | 模拟器点击「撤销」前后对比按钮坐标完全零偏移；长按连续撤销顺滑回退多步 | PASS | v2.0.0 |
| **BUG-022** | 风格切换贴图 | 切换空间视觉风格后，PICO SDK 自动释放了未全局化的旧 `TextureResource`，导致切回「纯白墨线」或其他风格时抛出 `You can't setBaseColorTextureParameter with a closed TextureResource`，全场景锁死在午后暖阳木地板上 | [ProceduralStyleTextures.kt](../app/src/main/java/com/blankcanvas/spatial/core/mesh/ProceduralStyleTextures.kt) 对每个缓存的 `TextureResource` 与中性纯白贴图均调用 `.toGlobal()` | 依次循环切换 4 套世界观并切回「纯白墨线」，确认纯白模式 100% 恢复洁白零木纹残留，且 `adb logcat -s WhiteOutlineRenderer:W` 零报错 | PASS | v2.0.1 |
| **BUG-023** | 菜单召回失效 | 当菜单已处于挂载状态（被拖动移位、被墙/3D色盘遮挡、或被系统最小化）时，点击底部 Dock「打开菜单」无反应（WorldSpace 对已打开容器重复 `openWindowContainer` 仅在旧位置播放动画或忽略，且 90ms 销毁等待过短） | [BlankCanvasStage.kt](../app/src/main/java/com/blankcanvas/spatial/ui/stage/BlankCanvasStage.kt) 点击「打开菜单」时自动收起 3D 色盘，且若 `isToolboxMounted == true` 则无条件 `closeWindowContainer` 并等待实际卸载完成（最多 480ms + 90ms 缓冲）后再在当前视野正中央重新 `openWindowContainer` | 打开 3D 色盘或将菜单留在别处/遮挡后点击「打开菜单」，确认 3D 色盘自动收起且菜单稳定立刻重新居中出现在眼前 | PASS | v2.0.2 |
| **BUG-024** | 扫描雷达波朝向 | 空间扫描时的雷达光波圆环竖直立在房间中（`XY` 平面），未水平贴地向外扩散 | [SpatialScanWaveEffect.kt](../app/src/main/java/com/blankcanvas/spatial/core/fx/SpatialScanWaveEffect.kt)：PICO SDK `MeshResource.createTorus` 默认已平躺在 `XZ` 水平面，移除主/副/锁定雷达波环多余的 `90° X` 轴旋转改为 `Quat.identity()`，并将缩放由 `(r, r, 1)` 改为 `(r, 1, r)`（仅 8 个未扫信标保留竖直面向玩家） | 启动扫描观察两道青绿扫描波环与锁定完成波环均水平向四周 360° 扩散并平缓抬升 | PENDING | v2.0.3 |
| **BUG-025** | 语义填色撤销 | 填墙后时间线缺少填色节点，回到「空白画布」仍残留墙面底色 | `BlankCanvasCoordinator.fillSemantic` 将实际改色写入时间线，`CreativeTimelineGraph` 同时保存底色和精细笔迹，`PaintableChunk` 复用未变的底色快照，`VertexPaintEngine.restoreTimelineCommit` 恢复两层及面积 | 单测 `undoingSemanticFillPreservesFineStrokeAndBranchColors`。PICO 模拟器在 bedroom_day 锁定后画青色点，色轮选粉色填墙，撤销一次应白墙留点，退到 #0 应白墙无点，逐步前进应先恢复点再恢复粉墙 | PASS（单测及模拟器） | 2026-12-13 Debug |
| **BUG-026** | 时间线分支数据保护 | 第七条分支会静默淘汰旧分支并剪除独有作品节点 | `CreativeTimelineGraph.createBranchLocked` 达到既有六条上限时拒绝创建，显式创建显示提示，历史节点继续绘画失败时 Coordinator 恢复原节点的底色与笔迹 | `branchLimitPreservesExplicitAndAutomaticForks` 检查显式和自动分支失败后状态相等、原主线及分支节点可取回、主动删除分支后可再创建。用户授权后在 PICO 模拟器创建至六条分支，继续创建被拒绝并出现上限提示，切回主线确认 #1 笔迹与 #0 空白节点仍可访问。自动分支上限及独有历史保护由单测覆盖 | PASS（单测及模拟器显式分支上限）。第 37 轮模拟器连续回退再填色后已有六条分支。新增画板触发自动回退时，画板页未清楚提示操作受限。见 BUG-105 | 2026-12-13 Debug |
| **BUG-027** | 扫描事件竞态 | 并发网格转换可乱序发布，锁定后旧转换与后台构建仍可能修改房间 | `RealMeshSource` 串行处理 SDK 回调，`ScanSessionGate` 在锁定和停止时作废旧会话，Coordinator 串行构建并在锁定时更新 generation 丢弃晚到构建结果 | `scanSessionRejectsLateResultsAfterLockAndResume` 验证旧会话不能发布。PICO bedroom_day 扫描后锁定并观察白模与日志。尚未完成真机高频回调压力测试 | PASS（单测及模拟器锁定冒烟），真机压力测试待验 2026-12-17 真机复核发现另一处时序缺陷，旧限频和取消队列会丢掉锁定前收到的最后数据。按锚点保留末次观测，在锁定时离线补收并一次提交，仅用于真机全新扫描。[同一视角曾补收 17 块](../verification/hmd-input/scan2-hmd.log)，保留原先的补扫和旧会话保护。 | 2026-12-13 Debug |
| **BUG-028** | 连续绘画 | 模拟器单击有效，拖动后没有笔迹 | BlankCanvasStage 统一处理按下、拖动和松开，避免单击识别器先消费按下事件。SurfacePaintBuffer 在低帧率时探测相邻采样之间的表面，AI 喷涂不再中断玩家笔迹 | bedroom_day 默认视角锁定后用 scripts/pico_canvas_check.py 重放。检查折线、撤销清零、重做恢复。单测覆盖墙面断口和 AI 插入喷涂 | 已验证 本轮点击、拖动和撤销单独核对。褶皱上有落笔但仍会断开，另列 BUG-119。 | 2026-12-14 Debug |
| **BUG-029** | 创作历史 | 清空、载入或开局会重置时间线 | BlankCanvasCoordinator 将清空和载入作为步骤，开局不重置创作分支，回到创作时恢复原节点 | 画一笔后开局，结算返回比较同一区域，检查撤销和重做。清空、载入后也应可回退 | 已验证对局往返、清空撤销、载入撤销与重做 | 2026-12-14 Debug |
| **BUG-030** | 涂色面积 | 还原精细笔迹后在原位涂色会重复累计，分类面积丢失 | SurfacePaintCanvas 和 PaintSnapshotCodec v3 保存覆盖格坐标、归属和分类。旧格式保留已有总量 | restoredCellsRetainOwnershipAndDoNotDoubleCountRepainting 检查同色重涂、对方覆盖、分类面积及无格数据的兼容路径 | 单测通过 | 2026-12-14 Debug |
| **BUG-031** | 对局反馈 | 倒计时提前显示零、精灵眩晕秒数不更新、开局后仍能改规则 | BattleStateMachine 按显示秒数发布更新，对战中固定配置，结算条显示全房间占比 | battleLocksRulesAndCountsDownUntilActualFinish 检查最后一秒、眩晕与重开状态 | 单测通过 2026-12-18 倒计时期间 打开菜单时 playing 仍为 false，旧逻辑不会暂停。改用 BattleUiState.canPause 覆盖倒计时与正式对局并排除结算等待。MatchPlayTest 在两种玩法分别暂停 45 秒并恢复，倒计时和游戏时长不流失。未做双头显联机复测。 765a783c 模拟器进程 3904，经典占地暂停约 11 秒后仍剩 13 秒，两次截图散列相同。精准射击[准备阶段暂停](../verification/ux-1218/765a783c/precision-countdown.png)后等待约 20 秒仍剩 30 秒。另复现[凝时重复显示](../verification/ux-1218/765a783c/classic-resumed.png)，首次反馈使用固定 6 秒，可能和更新中的倒计时冲突。 3494db55 模拟器在准备阶段[暂停](../verification/ux-1218/3494db55/c-pause.png)，[间隔至少 6 秒](../verification/ux-1218/3494db55/c-still.png)的整张截图哈希一致，仍为 30 秒。增益改为效果提示和单个计时，[扩彩 6 秒](../verification/ux-1218/3494db55/c-bonus.png)后[剩 2 秒](../verification/ux-1218/3494db55/c-continue.png)。 | 2026-12-14 Debug |
| **BUG-032** | 扫描引导 | 圆环和标题进度短暂不一致，没有网格时可以直接锁定 | 两处文字读取同一状态，仅进度条做动画。ScanGuideTracker 从零开始，Coordinator 等待有效网格 | 无网格时检查等待提示，有网格后查看圆环和标题，再锁定 | 单测及模拟器抽查 2026-12-18 [真机首次启动](../verification/precision-scan/iris1-hmd.log)有 4 个平面，物体网格为 0，界面仍允许不加区分地锁定。旧进度只记每块第一次观测，移除后仍显示覆盖，高处墙面还会计成天花板。调整为替换本块和删除被撤回的观测，区分仅有平面和三角网格。 2026-12-18 [模拟器引导](../verification/precision-scan/ui/r2ready.png)和[首次短按后](../verification/precision-scan/ui/r2first.png)。未佩戴真机回调仍可能只提供几个平面，见 BUG-116。 12 月 19 日 00:41 体验版 395ebbf2，真人行走时表示不知道该扫哪。已有系统网格方向环与精扫采集条件并列，达到 180 个视角后仍会替换部分采样，需解释下一步。 12 月 19 日行走精扫增加方向与视差提示。真实保留帧产生单一金环，迟到或丢帧时隐藏。第 181 帧替换、只转头和补视角已做合成轨迹回放。实际佩戴舒适度待测。 从首页主动选择扫描房间，获得空间权限且出现真实取景栏后默认进入一次引导精扫，可切回快速扫描。自动续接、恢复前台、切房间和撤权不能发起此请求。 使用指南对齐当前金环、补看和快速扫描操作。继续排查旧教程提示中的右侧按钮。 | 2026-12-14 Debug |
| **BUG-033** | 二次开局 | 第二局菜单不关闭，倒计时空转，结算零笔迹，出现输入超时 | 开局原先在生成精灵前进入 ACTIVE，并跨局保存局部模型资源。AISpiritSystem 改为每局创建模型，Coordinator 将准备工作移出按钮事件，创建成功后再开始计时 | 在同一进程完成两局。核对两次开始、结束、非零三角形数、结算图和系统 ANR 事件 | 通过（三局，含静音复开） | 2026-12-14 Debug |
| **BUG-034** | 满画布保护 | 长时间绘制会循环覆盖首批笔迹 | SurfacePaintBuffer 只复用已擦除的槽位，容量不足时终止本次写入。HUD 显示容量提醒 | ArtworkSafetyTest 校验 14,000 次采样与旧点保留 | 单测通过 | 四阶段 |
| **BUG-035** | 草稿安全 | 退出、快速重锁或写入中断可能导致作品丢失或错载 | WorkLibrary 合并待写修订，PaintSnapshotStorage 原子写入，按房间标识与几何检查兼容性 | WorkLibraryTest 模拟重锁、慢写和损坏。模拟器重进后尝试恢复与撤销 | 单测和模拟器抽查。第 38 轮另发现同房间换会话时识别旧作失败，见 BUG-106 2026-12-18 定向复查发现换房、重扫和载入可能在异步保存失败前清掉状态，清空后继续绘画也会复用旧草稿。WorkLibrary.afterSaved 等待当前修订写入，新编辑和退后台取消原请求，失败重试只写入。清空后轮换草稿编号。新增 WorkLibraryTest 失败、重入与连续编辑检查，未在头显制造磁盘写满。 独立 Debug 构建下 WorkLibraryTest 11 项和 GallerySafetyTest 4 项通过，包括模拟目录写失败、重复点击、操作被新编辑或后台打断、重试及清空分稿。 后续定向复测在手动保存、作品读取中途模拟退后台，旧实现仍跳转并载入。修复后只完成磁盘操作，取消过期的切房、载入与插入请求，保留另存副本。WorkLibraryTest 17 项通过，含移入回收站前写入最新一笔及清空后分稿。实际系统切换待复测。 3494db55 模拟器在画廊[写入草稿](../verification/ux-1218/3494db55/g-history.png)，切换练习房间后回到画廊，[恢复提示](../verification/ux-1218/3494db55/gallery-reopen.png)只在关闭菜单后出现。[恢复](../verification/ux-1218/3494db55/g-loaded-check.png)后 454 列保持连续，原 13647 个青色像素都在，边缘另有 31 个像素因底色变化达到阈值。返回自动检测后[卧室提示仍在](../verification/ux-1218/3494db55/recovered-bedroom.png)，未载入已有卧室草稿。 975335f4 模拟器保留数据升级后，卧室选稍后，切到画廊后恢复 3494db55 的[测试草稿](../verification/ux-1218/975335f4/before.png)，[原图 13647 个青色像素无丢失](../verification/ux-1218/975335f4/restored.json)，跨 454 列无间隙，边缘增加 6 像素。切回[卧室](../verification/ux-1218/975335f4/back-bedroom.png)仍有恢复提示。 5ca775c9 模拟器再次原地升级后[恢复画廊草稿](../verification/ux-1218/5ca775c9/restored.json)，对照 3494db55 初始折线的 13647 个青色像素，缺失与新增均为 0。切回[卧室](../verification/ux-1218/5ca775c9/room-back.png)仍提示恢复。 | 四阶段 |
| **BUG-036** | 长画作与大图库 | 全量读取多份作品、同步上传整张画布产生额外停顿 | 按需解码、分块提交、共享撤销页，分批准备色盘与装饰 | 读取多个作品头，核对预算回收以及图层撤销 | 单测通过，真机压力待测 | 四阶段 |
| **BUG-037** | 模拟器输入停顿 | 音效播放卡住输入回调，拖动只收到少量点 | EmulatorAudio 在专用工作线程播放短音，头显继续使用原生空间音效 | 以相同 1050 ms 路径重放，检查日志 nINPUT、soundMaxUs 与撤销画面 | 见本轮复测。第 42 轮 1050 ms 画线，包含绘画的窗口收到 55 次输入，10 次短音调用的最大提交时间 62 微秒。[笔迹连续，撤销清空，重做恢复 7230 像素](../verification/studio-launch/canvas-Q42.json)。仅为模拟器输入与音效调用开销，不含实际出声延迟 | 四阶段 |
| **BUG-038** | 房间主题 | 墙面切片重复图案，透明混色和纹理坐标使墙面变暗、倒置 | RoomPartition 使用世界位置的第二套纹理坐标，RoomTextiles 使用不透明画布 | 同一视角轮换三套主题与白模，检查天际线和地面 | 见本轮复测 | 四阶段 |
| **BUG-039** | 对战结算 | 原先按粗略阈值判平，显示的占比高低与结果可能矛盾。长帧也会影响计时 | RoundRules 统一百分比精度，MatchClock 使用单调时钟并扣除暂停 | MatchPlayTest 对比相差 0.01 个百分点、长帧、暂停与双端最终比分 | 单测通过 | 四阶段 |
| **BUG-040** | 空间坐标 | 直接获取 SDK 内部原点被 Android Lint 拒绝 | 在 Stage 加入与场景原点对齐的参照实体，手柄使用 SDK 公共转换接口直接进入绘画坐标 | lintDebug 和模拟器落点测试 | Lint 通过，落点见本轮复测 | 四阶段 |
| **BUG-041** | 精灵选点 | 精灵只查房间底色，可能忽略当前对局的精细笔迹 | TerritoryTactics 对近期落点抽样，选择、落地时均检查本局占有者，限制争夺频率 | MatchPlayTest 覆盖延迟争夺、所有权变化、暂停、击晕、重新开始 | 见本轮复测 | 四阶段 |
| **BUG-042** | 贴面落点 | SDK 转换直接传入有变换的目标实体时，指针落点仍在场景坐标，笔迹可能落到墙后 | BlankCanvasStage 经场景坐标再显式转换到 OpenXR。模拟器首次创建网格的耗时移至空闲帧 | 固定视角折线、撤销与重做、GLB 深度比对、墨迹网格预备测试 | 见本轮复测 | 四阶段 |
| **BUG-043** | 主题连续性 | 未标注的大幅平面挂画被刷成陶瓷釉色，遮挡背景 | RoomPartition 按平面方位和面积合并挂画表面，保持墙面世界纹理坐标 | ArtworkSafetyTest 检查墙面 UV 和小件装饰分类，模拟器切换三种风格 | 四阶段通过，第 16 轮[复发](../verification/room-craft/studio16/bay.png)。第 17 轮三主题的墙绘恢复连续，保留实体画框细边。第 28a 轮识别挂画后侧边投影错用 Z 轴，muralWrapsThinReturnsButLeavesSmallObjectsAlone 首次失败。恢复主面投影轴后定向复测通过。 | 四阶段及房间精修 |
| **BUG-044** | 快速落笔 | 稀疏事件下最后一个坐标只出现在松手事件，可能导致折线末段过短 | 单个指针独占一次绘制，松手时只补有效的最后一段，跳过重复点、异常深度、界面和对战事件 | InkEditorTest 与 PICO 折线、撤销、重做 | 见本轮复测 | 四阶段 |
| **BUG-045** | 空中落点 | 模拟器眼睛投射出的屏幕指针与手柄射线不同源，近距离星章偏右下 | 在模拟器以眼睛为屏幕指针射线原点，实体手柄继续使用自身位置 | InkEditorTest 校验两种原点，复测近距离星章 | 见本轮复测 | 四阶段 |
| **BUG-046** | 冷启动与帧率 | 主机内存紧张时 PICO 服务和应用冷启动均曾无响应，运动场景出现长帧 | 空间服务启动前不提前初始化作品库，减少移动靶的重复更新，流畅档限制飞溅实例与精灵形变 | 对照启动事件、PICO 合成器、应用回调工作时间和主机内存 | 仍需在独立头显复测 第 28 轮 4 GB 冷启动多次出现虚拟空间进程重启，3 GB 时同一进程超过一分钟仍未输出首帧。更新 scripts/start-studio.ps1，核对连续的新合成帧，并在启动应用后核对首个回调采样。。第 42 轮主机在对战期间可用内存仅 [1171 MiB](../verification/studio-launch/v42-host-play.txt)。21 时 31 分 27 秒 PICO 运行时单点记录 6 帧，应用相邻两段为 54.8 和 56 帧，两个指标应分开评估。无法据此归因主机或应用 2026-12-17 轮廓试验版初次启用网格和人形时，含关菜单的统计窗最长帧间隔分别为 152.9 和 88.4 毫秒，后续中位 60 FPS。[定向采样](../verification/contour-trial/results.json)，真机和首开归因待测。 2026-12-17 头显长时间待机可混入第一段帧率及自适应画质。前后台切换或超过两秒的中断重新计时，单列中断，继续记录活动期长帧。 2026-12-18 [正常启动](../verification/precision-scan/r2-ui.log)后应用回调达到约 60 帧，实际对战中应用与合成器帧率共同降低，见 BUG-063。未证实单一原因。 | 四阶段 |
| **BUG-047** | 预览与图片 | 前后两层相距较远时，缩略图与 PNG 沿侧面取景，作品几乎不可见 | 预览、缩略图及 PNG 按三角形投影面积选朝向，换用新版缓存 | 同一份作品导出前后 GLB 哈希一致，PNG 有效像素从 2,008 增加到 196,322 | 模拟器通过 | 四阶段 |
| **BUG-048** | 扫描预览 | 逐块创建多个 3D 实例时出现大幅卡顿 | 流畅档共享临时网格，按页替换表面和轮廓，保留源数据 | ScanPreviewTest 随机替换、移除、跨页及饥饿检查，PICO 35 块房间复测 | 单测通过，时序见报告 | 四阶段 |
| **BUG-049** | 低内存退出 | 3072 MB 模拟器内存紧张，锁定房间时 Android 回收应用 | 笔迹几何按页分配，回收空页，小内存设备先释放临时预览和延后色盘创建 | 重测冷启动、锁定、分类数据、跨页绘画和回收后撤销 | 3 GB 冷启动仍有风险，见复测记录 第 28 轮 3 GB 进程 8078 在注册场景时被系统 LOW_MEMORY 回收，退出记录 RSS 183 MB，未到扫描阶段。第二次进程 8603 持续超过 40 分钟，会话记录见 stats28.json。保留 4 GB 启动默认值。 12 月 19 日 00:02，模拟器 3072 MiB 首启在首帧前被系统 LOW_MEMORY 回收。再次启动成功。启动脚本增加一次延迟重试，实际退出记录同进程匹配，另两个 PID 不触发，尚未自动复现重试流程。 | 四阶段 |
| **BUG-050** | 草稿重复 | 每次载入都会新增同内容的副本，挤占恢复位置 | 读取时关闭自动写入，在下一次编辑才新建草稿。换主题后包含画作的草稿同步更新 | WorkLibraryTest 反复打开后确认原作未改动，继续编辑单独保存 | 单测通过 | 四阶段 |
| **BUG-051** | 首个增益出现时的卡顿 | 经典占地进行中创建第一块靶面，曾记录 509 毫秒对战阶段峰值 | 选择玩法时提前准备首个外观，连续射击和暂停后复用网格，分开统计落漆、精灵和靶面耗时 | 测试两种玩法的默认外观，确认每种增益边缘和中心完整，比较首次出现时的帧间隔 | 模拟器已复测，靶面峰值 5.9 毫秒 | 四阶段 |
| **BUG-052** | 快速画线 | 端点可见但中间拐点丢失，模拟器首次加载触感服务时多个输入被合并 | 仅头显调用震动，读取同一手势的历史点并做网格校验，快画检查加入路径偏差 | 对照 1,050 毫秒折线、撤销重做、历史时间和异常坐标 | 第十四轮默认速度连续三次、快速和较慢各一次通过 第 28 轮 3 GB、合成器中位 5 FPS，1,050 毫秒路径只收到 6 次输入，20 像素内占比 57.6%，漏一个转折，5,525 个像素撤销重做一致。保留 [原结果](../verification/studio-launch/canvas-Q28.json)。 第 30 轮 4 GB，在合成器中位 7 FPS 时路径可见 82.2%，符合 20 像素阈值的占 59.5%。见 [canvas-Q30](../verification/studio-launch/canvas-Q30.json)。 c6568180 模拟器快画出现额外线段，重做可见。与本条历史缺点表现不同，另记 BUG-153。 | 四阶段 |
| **BUG-053** | 笔迹提交 | 主线程同步笔迹等待达 206 毫秒 | 模拟器单页后台提交，合并后续改动，拒写降级，旧画布上传完成后不再重新挂载 | 模拟 SDK 慢写、失败、撤销和替换，对战后比较原画 | 单测和模拟器通过，仍有偶发慢帧。第 42 轮 21 时 36 分至 38 分连续输入期间，4 秒窗口最低 32.2 帧，该窗口 inkMaxUs 为 38882、soundMaxUs 为 102。该时段笔迹阶段最高 53.25 毫秒，包含提交与页准备。该段在自动脚本之外，具体触发条件仍待定位，不能据此认定旧同步写回退。[原始窗口](../verification/studio-launch/q42-hour.log) | 四阶段 |
| **BUG-054** | 长按误退 | 一次 484 毫秒按压退回两步 | 撤销和重做都在按下时走一步，0.8 秒后再重复，显示按住进度 | 对比短按、持续按住、释放停止和恢复慢帧 | 见第十五轮复测。第 30 轮 715 毫秒按住撤销从第 3 步直接到第 1 步，[底色和圆均消失](../verification/studio-launch/studio30/undo-released.png)。填色后一次 310 毫秒按压也退两步，需排查按钮重新进入及松手事件滞后。 | 四阶段 |
| **BUG-055** | 空间选中态 | 底栏撤销与重做悬停时出现直角框，和外层圆角冲突 | StudioKit.studioTarget 先按控件形状裁剪再启用空间悬停，禁用态跳过悬停。底栏用胶囊，工具箱用圆形 | 逐一悬停、短按、长按、移出，检查底栏、工具箱、色块、选项卡、图层、队伍及作品卡的轮廓和禁用态 | 代码检查完成，底栏按压和禁用态模拟器通过，其他场景待逐项实测 | 房间精修 |
| **BUG-056** | 家具材质 | 椅子和花盆通体发绿，三角形换个顶点顺序时分区可能变化 | RoomPartition 与 RoomObjectProfile 综合三角形标签、连通区域的截面和座面高度，叶冠与盆体分区。去掉网格密度触发的整件绿植回退 | RoomDecorationTest 比对密集座椅、花器和盆栽，换房间检查椅背、座面、花盆和叶片 | 单测通过，卧室花器已复测，其他房间和真机椅子待验证 | 房间精修 |
| **BUG-057** | 近看主题 | 壁画与星盘近看模糊，布料花纹干扰画作 | ProceduralStyleTextures 将主壁画与星图、罗盘各轴采样翻倍，调整釉面和织物细纹 | 三套主题贴近观察远山、帆船、星轨及接缝，往返切换检查内存和原画 | 三套主题默认距离复测，头显近看待验证 | 房间精修 |
| **BUG-058** | 场景层次 | 房间主要依靠贴图，缺少视差和前后层次 | MobileGeometry 生成三套立体吊饰，RoomMobile 只展示当前主题，检查挂点与视线 | 检查吊饰开关、低顶和近处遮挡，进入透视、对战、作品预览时隐藏，重扫后无残留，确认不截获绘画 | 三套模型、开关及返回基础风格通过，其他模式仅核对代码 | 房间精修 |
| **BUG-059** | 工具箱可读性 | 旧主面板文字密集，常用画笔与低频设置挤在同一列，选笔后必须试画 | ToolboxWindowActivity 按用途分页，保留笔触、线宽和选中预览 | 小视窗及左右手操作各页，核对选中状态、字号、对齐和遮挡 | [历史复测](../verification/studio/REPORT.md) 2026-12-18 二次确认改为居中短卡，按钮标明具体操作，图层使用实际名称，清除时区分可撤销内容与重扫会失去的历史。操作前重新核对画布版本。待复核佩戴时的字号、对齐及点击。 3494db55 模拟器[创作时间线](../verification/ux-1218/3494db55/g-history.png)显示主线和草稿时间。[清空确认](../verification/ux-1218/3494db55/g-ask-clear.png)居中，[取消](../verification/ux-1218/3494db55/g-kept.png)保留画面。说明末尾两个字单独换行，另见 BUG-133。 975335f4 模拟器[清空确认](../verification/ux-1218/975335f4/ask-clear.png)说明可在一行完整显示，点[取消](../verification/ux-1218/975335f4/kept.png)后笔迹与原图青色掩码一致。 | 空间工作室 |
| **BUG-060** | 空间色盘 | 旧圆环难以区分当前颜色、工具和可操作范围 | 独立的立体托盘、色块和选中标志，空隙也拦截穿透 | 分别点选色块、工具、空隙和关闭区，比较后方画布 | [历史复测](../verification/palette/REPORT.md)。第 27 轮教学中首次 427 ms 点按未切紫色，重新瞄准并延长后成功，待复测快速点按。 2026-12-18 23:07 体验时系统捏合及指枪均不能选色。系统事件曾在真机提前返回，实体按键缺少碰撞体。试用包 f444291a 为 18 个实体键接入独立命中、指尖进出保护与 12 色底栏，见 atelier4.log 的 keyCollisions、targetKeyOnly、gunSelectsOnly。真机自动输入，待真人复查。 体验版 395ebbf2 在 B3110 验证色盘碰撞和单键命中。atelier6.log 的 paletteGun 为步骤名，不能单据此判定真人指枪选色。 12 月 19 日反馈色盘字样发糊。候选放大烘焙字号、增强字色对比、缩短展开距离，保留命中范围。尚需真机复测。 | 色盘改版 |
| **BUG-061** | 色盘掉帧 | 每次切换重建贴图导致掉帧 | 预绘色样，仅更新有变化的按键 | 往返切换六组色样，记录帧间隔和纹理上传 | [历史复测](../verification/palette/REPORT.md) 12 月 18 日模拟器 06dee265 低内存场景首开等待约 3 秒，纹理上传 1.614 秒。再次打开更快。 模拟器 2fd42fff 预热在首次点色盘前完成，此次点击后约 0.42 秒截图已展开。 | 色盘改版 |
| **BUG-062** | 锁定停顿 | 锁定房间时主线程组装网格曾耗时 621 毫秒，帧回调内计时遗漏 | 扫描时准备数据，分批提交，分段记录锁定耗时 | 分别记录停止扫描、队列、组装、碰撞准备和第一帧可用时间 | [早期记录](../verification/latency/REPORT.md)，房间精修第 16 / 17 轮冷锁定组装约 1,320 / 782 毫秒，仍需优化。工作室[第 21 轮](../verification/studio-launch/q21-lock.log)分批组装共 1257 ms，最长批次 560 ms，锁定附近最大帧间隔 1566 ms。开始分开记录碰撞、纹理与界面成本。第 42 轮 21 时 02 分 29 秒锁定的 stopUs=8802、drainUs=1424、stagedUs=669395。分段组装是跨帧历时，不能当成单帧阻塞。附近 4 秒窗口的 maxGapUs 为 82618，仍需关注。 2026-12-17 [真机](../verification/hmd-input/scan2-hmd.log) stopUs=5359、drainUs=163018、stagedUs=612839。另一次 [无人佩戴时](../verification/hmd-input/scan3-hmd.log) 组装跨休眠约 6.42 秒，不能代替持续佩戴采样。 2026-12-18 集成包 ecf811b8 海滨画室补测（PICO 模拟器，单次，非头显）。从空间页点击抬起到完成锁定约 14.11 秒，含载入。其间连续三次 wallFps 为 6.2、6.2、6.1，roomMaxUs 最高 262171。末段分批提交 stagedUs=1367508、maxStageUs=153501、yields=18。主要等待出现在末段组装之前，原因待定位。见 `work/emulator/qa-ecf811b8/` 的 panel-3697.log、guest-225846.log、coast-selected.png。 2026-12-18 海滨画室首次模拟器测得 14.111 秒。已去掉分块重复提交。头显独立试验 atelier3 与 atelier4 自启动观察到锁定 2.670 秒和 4.938 秒，范围含启动调度，不是两版对比。加载时仍有长帧，稳定观察时段 PxrMetric 属于系统合成器。 模拟器 2fd42fff 松开至锁定 3.185 秒，上一版为 1.612 秒。增加的五种材质传输耗时共 1.61 秒，接下来复测并行准备。 12 月 19 日体验版 395ebbf2，B3110 的 atelier6.log 记录海滨画室加载 4977 毫秒。45 秒稳定观察接近 90 帧，入场和切换工具仍有长帧。full6.log 真实固定机位从锁定请求到锁定标记约 1.11 秒。 | 延迟排查及房间精修 |
| **BUG-063** | 连续对战 | 重赛可以结算，但第二局连续绘画中仍有短暂停顿 | 现有统计不足以归因，保留分段时序，关联 BUG-033、046、051 | 同一进程连续两局长按绘画，对照输入、合成器、内存及应用帧间隔，记录最长停顿 | [待复查](../verification/studio/REPORT.md)。第 37 轮 [两局对照](../verification/studio-launch/evidence37.json) 在主机内存紧张时应用回调与合成器中位数均降到约 11 帧，需区分系统等待与回调计算量。第 38 轮[两次实际对局](../verification/studio-launch/battles-38.json)期间出现约 228 毫秒的间隔。仍需头显核对。第 39 轮[两场占地](../verification/studio-launch/battles-39.json)合成器中位数 54 和 55，首场仍有约 180 毫秒回调间隔。见[分段记录](../verification/studio-launch/evidence39.json) 2026-12-18 [首局](../verification/precision-scan/r2perf1.json)、[重赛](../verification/precision-scan/r2perf2.json)同进程各 30 秒，含开局最长间隔 330.6、320.1 毫秒，去除首个跨界统计窗口后最大 132.6、120.1 毫秒。可用内存最低 1203、998 MiB，应用中位帧率 21.5、20.3，合成器 21、20。试验版已锁定且未使用深度。卡顿复现，原因待查。 2026-12-18 复核旧两局日志，应用帧内工作耗时窗口中位数为 1.68 和 1.91 毫秒，不能用此排除回调外开销。自动画质下持续出现 25 至 99 毫秒帧间隔时，原先可能等两个 4 秒统计窗口。RenderBudget 现在对连续慢帧提前降低装饰成本，流畅档和自动降档时末秒保留边框提醒，跳过逐帧闪光。MatchPlayTest 模拟每帧 44 毫秒时 6 帧触发，恢复有迟滞。没有据此推断真机帧率或认定原卡顿已消失。 模拟器包 765a783c 在同一进程完成占地、精准和精准重赛，前两局含暂停。未暂停的 30 秒重赛（加 3 秒准备）应用回调中位数 16.2 Hz，合成器中位数 15 Hz，存在超过 100 毫秒的间隔。[分局数据](../verification/ux-1218/765a783c/battles.json)及[宿主机采样](../verification/ux-1218/765a783c/host.jsonl)。仍可复现掉帧，不能据此推断头显表现。 3494db55 同一模拟器进程连续完成[精准](../verification/ux-1218/3494db55/p-end.png)、[精准重赛](../verification/ux-1218/3494db55/rematch-result.png)、[占地含暂停](../verification/ux-1218/3494db55/c-finish.png)和[占地重赛](../verification/ux-1218/3494db55/c2-finish.png)，未见进程重启。按[相同解析方式](../verification/ux-1218/3494db55/battles.json)统计，三局未暂停的合成器帧率中位数分别为 22、21.5、19。启动前[桌面](../verification/ux-1218/3494db55/desktop.log)42 个正帧率样本中位数 18，菜单 21。去除准备期后占地重赛应用最大回调间隔约 151 毫秒，主机 GPU 占用中位数 33.5%，可用内存最低 1907 MiB。见[时钟校正后统计](../verification/ux-1218/3494db55/match-diagnostics.json)，其中首局占地含暂停，不用于流畅度对比。模拟器整体偏慢，仍待头显复核。 5ca775c9 同一模拟器进程[经典占地](../verification/ux-1218/5ca775c9/c-end.png)恢复后 1.40%，击晕 1 次。返回创作切到[精准射击](../verification/ux-1218/5ca775c9/p-result.png)，6 发中 2，靶心 1，140 分，连击 2。含倒计时共 33.008 秒。去掉开局 3 秒后 PICO 合成帧率 19 至 30，中位 25，应用最大回调间隔约 176 毫秒。[统计](../verification/ux-1218/5ca775c9/match-diagnostics.json)中的占地局含切后台、菜单及暂停，不能用于帧率比较。流畅度仍待头显实测。 | 空间工作室 |
| **BUG-064** | 竹灯几何预算 | 初版纸灯笼的金属细环让单组吊饰超出 9,000 个三角面预算 | MobileGeometry 对小环使用四边截面，较大圆轨保留六边截面 | RoomDecorationTest 检查三套模型面数、坐标、色值长度与纵深 | 第 16、17 轮单测通过，模拟器竹灯 8,052 面 | 房间精修 |
| **BUG-065** | 吊饰挂点 | 卧室有天花板，但切换主题后没有模型，提示空间不足 | 初版只探测两档纵深和两侧固定角度，MobileMount 增加浅景与侧向探测，根据净空缩放 | 遮挡、空房、低顶和近墙单测，模拟器实测三套主题开启与关闭 | 第 17 轮单测和卧室三套主题通过 | 房间精修 |
| **BUG-066** | 摆件同色 | 修正整件绿色后，书架花器和小摆件全被刷成同一种铜色 | RoomTextiles 在同一张贴图内绘制四种釉色，RoomPartition 按相连部件给出独立纹理坐标 | 在三种主题中对照各层书架、台灯与瓶身，查看是否有跨列串色 | 第 17 轮模拟器书架已显示不同釉色 | 房间精修 |
| **BUG-067** | 撤销回归脚本 | 光标在松手点漂移，笔迹已恢复但截图对比仍报 2 或 27 个像素差异 | pico_canvas_check.py 在采集撤销前截图时将光标移到底栏状态文字上，新记录不再屏蔽终点周围像素 | 快画折线、移开光标、撤销及重做，检查整段青色像素集合完全相同 | [第 17 轮重测通过](../verification/room-craft/canvas-Q17c.json)，7,353 个像素全部恢复。第 30 轮旧范围漏查杂点，现补查固定画面中心 970 × 560 像素内的线外区域，结合绘制前、撤销及重做帧判定。见 BUG-101。。同类遮挡也影响墙面像素核验。[左点原图](../verification/studio-launch/studio37/panel-left.png)橙色手柄挡住右枕，脚本误报右枕变色。[移开手柄](../verification/studio-launch/studio37/panel-left-parked.png)后白枕可见。保留原图和原有阈值，取样报告标出所用画面 2026-12-18 移开指针再检查，1,050 毫秒两次笔迹撤销均清零，重做与原画的青色像素集合一致。未移开光标的 80% 试验只做可见宽度比较。 | 房间精修 |
| **BUG-068** | 首次切换主题 | 模拟器第 17 轮切换竹林附近测到约 1.33 秒的应用帧间隔 | 待定位。RoomTextiles 首次绘制、纹理上传、SDK 提交与主机换页需分开测，不能仅凭时间相关性归因 | 分别测同主题冷切、热切、关闭吊饰和低内存场景，并在头显对照合成器帧率 | [待优化](../verification/room-craft/REPORT.md)。工作室[第 21 轮](../verification/studio-launch/q21-draw.log)在菜单预热蓝湾时单次上传耗时 1877 ms。StudioTexture 将位图转纹理串行放入后台队列，保留主线程材质绑定，待分段复测 2026-12-18 编译与模拟器并行时，[候选包](../verification/precision-scan/r1-emu.log)的首个潮汐蓝湾在 4.1 秒时仍在传输，测试切到下一主题。调整检查为等待实际切换并单独记录时长，冷启动延迟仍以实测为准。 | 房间精修 |
| **BUG-069** | 整块填色范围 | 点击一件家具时，同一扫描组内另一件不相连的同类物件也会被染色 | VertexPaintEngine.paintSemanticAtHit 按来源组和类别填色，未判断连通性。与调色面板的全房间快捷填色区分 | 同组放两个间隔约两米的桌面。点左侧时应只改左侧 16 个顶点，跨切片的同一桌面仍连续，整类填色仍覆盖两件 | JVM 复现，同组改了 32 个顶点，分组对照为 16 个。第 27 轮分离桌面通过。接触点共用顶点另见 BUG-091，曲面转角见 BUG-092。 真机分块接缝使用整件模式时要求同类且实测共边。仅共点和隔空不合并，见 [HeadsetRegressionTest](../app/src/test/java/com/blankcanvas/spatial/HeadsetRegressionTest.kt)。 | 体验审计 17 |
| **BUG-070** | 落笔识别 | 同一混合标签三角面仅循环调整顶点次序，填色目标类别就可能变化 | RoomPartition 采用多数票，ChunkRayBvh 与 VertexPaintEngine.raycast 只传首顶点类别，直接命中实体还可能使用主类别 | 对椅、桌、桌的三种循环次序重复命中同一点，比对材质、射线、实体和填色预览 | JVM 复现，材质票为桌，射线依次为椅、桌、桌。实体路径待实测。第 27 轮三次顶点循环均为桌。命中一致后同面的实际颜色见 BUG-091。 | 体验审计 17 |
| **BUG-071** | 每日挑战串入普通局 | 中止挑战后只改难度再按普通开始，简单难度也可能完成当日挑战 | BattleStateMachine.stopBattle 保留 options，普通开始没有清掉 challenge，DailyGoal.met 未复核难度和时长 | 挑战中止、返回创作、重进对战，只改难度再玩普通局。仅明确发起的合规挑战可以计入，另验同日再来一局和跨天 | JVM 状态机复现，简单局 challenges 从 0 变 1 | 体验审计 17 |
| **BUG-072** | 笔刷预设 | 橡皮状态下可以存入预设，再调用成为白色画笔 | BrushPreset 仅存颜色和笔效，loadPreset 新建 PaletteColor 时未带橡皮标识，ToolPanels 未禁用橡皮存入 | 分别保存橡皮和同色普通笔，重开后在深色笔迹上检查是擦除还是覆盖。若不支持保存橡皮，应明确禁用并提示 | JVM 验证编码完全相同，加载路径静态确认 | 体验审计 17 |
| **BUG-073** | 补扫及底色 | 仅有平面时的补扫，或平面升级为完整网格时，原填色可能消失或在回退时套到变化后的顶点 | RealMeshSource 对已有三维网格有保护，PlaneAnchor 更新与移除仍会发布。restoreTimelineCommit 按块 ID 和顶点索引还原 | 用平面底色及精细线条，依次模拟同 ID 平面改序、平面移除和三维网格替代，检查补扫、撤销、重开、保存，以已有三维网格作对照 | 静态风险，尚无真机丢画证据 2026-12-18 局部精扫先单独预览，取消不更新画布，确认时重算房间指纹与保存地址。[首轮隔离测试](../verification/scan-v3/v1-device-volume.log)在头显完成落笔、撤销、重做、进入局部取景及取消，原三角数和对象保持不变。尚未验证真实补面后重载。 2026-12-18 [d95e108c 头显沙盒](../verification/scan-v3/v6-device-volume.log)确认合成局部补面后原笔迹、撤销和重做可用。候选包 c1df0301 在[模拟器](../verification/scan-v3/candidate-emu-full.log)增量补扫保留画布，ScanQualityTest 覆盖旧预览拒绝更新及已有画作只补面。头显未连接，交付包真实补面、保存重开和补拍仍待验证。 最终 4d601672 [模拟器交互重测](../verification/scan-v3/final-emu-full.log)通过两种填色的撤销、补面提交与撤销重做、画板操作以及重新锁定后保留画布。 | 体验审计 17 |
| **BUG-074** | 图层保护 | 作品重新载入后锁定状态丢失，原本保护的图层可直接编辑 | 文件存 visibleLayers，无锁定掩码。loadWork 调用 InkEditor.restored(resetLocks = true) | 锁第一层、隐藏第二层、选第三层后保存、重开。核对显示与锁定，并验证旧格式默认行为 | 静态确认，待实测 | 体验审计 17 |
| **BUG-075** | 载入撤销 | 跨主题载入另一件作品，再撤销时可能只恢复画面，房间主题停在后一件 | CanvasCommit 包含底色和笔迹，不含主题。loadWork 在记录历史后另行套用主题 | 蓝湾画 A，载入星夜 B，撤销、重做、快速连续切换，对照原画、主题和自动草稿 | 静态确认历史字段缺失，待实测 | 体验审计 17 |
| **BUG-076** | 选区跨面移动 | 贴面图案移动或复制到转角、另一面墙时可能悬空、穿入墙面或朝向错误 | InkEditor.finish 按起终点之差平移，SurfacePaintCanvas.editLayer 直接变换顶点，未对目标表面重投影 | 同面、垂直墙、桌沿和空中各移动并复制一次，侧看贴合度，核对取消、撤销和面积归属 | 静态风险，待空间验证 | 体验审计 17 |
| **BUG-077** | 自动保存可见性 | 恢复或退出前无法分辨正在排队、已写入和最后一次成功时间 | WorkLibrary.queue 延时调度，flush 发起异步写入，自动写成功没有对应持久状态提示 | 连画、慢盘、失败重试、切后台与重开。状态只在写入完成后标为已保存，并标明可恢复的版本 | 交互缺口，未确认文件丢失 2026-12-18 历史页、空间页及作品库补充写入状态和就地重试，房间来源及视线模拟只在写入成功后改变。待检查慢写、失败和再次确认。 本轮单测用不可写入的存储路径模拟失败，验证保存提示状态、重试不回放旧操作和后续编辑。未实点三个重试入口。 模拟器 3494db55 在[底栏](../verification/ux-1218/3494db55/canvas/redo-final.png)及[历史页](../verification/ux-1218/3494db55/g-history.png)均显示同一草稿写入时间 21:24:51，切换房间后能恢复。模拟器未制造存储故障。 | 体验审计 17 |
| **BUG-078** | 战绩可比性 | 30、90、180 秒对局及不同难度共用精准最高分，用户难判断本局是否进步 | MatchBook.add 更新单个 points 和 coverage，MatchPanel 直接显示全局最佳 | 对同一玩法分别完成不同时长和难度的对局，切换规则后显示对应最佳并保留全局记录 | 静态确认 | 体验审计 17 |
| **BUG-079** | 关闭对战设置 | 仅浏览对战设置后直接点关闭，仍留在未开局的对战状态，用户回到房间却画不了 | ToolboxWindowActivity.go 进入对战即切模式，关闭仅收起窗口。handleContact 在未开局时直接返回 | 进入对战页，未开局直接关闭或用快捷键收起，验证能返回创作。另测正在等待队友、暂停和结算状态 | 静态路径，待模拟器复现 | 体验审计 17 |
| **BUG-080** | 锁面与对称轴 | 换作品时原来的锁面与对称轴可能继续影响新画，含相同房间的不同作品 | InkEditor.restored 清选区与当前笔画，但未清 focus 和 plane，载入前后的工具选项继续沿用 | 锁定一张桌子、设轴，在同室载入另一件作品，检查墙上落笔和镜像位置。对照同作品内普通撤销 | 静态风险，待实测 | 体验审计 17 |
| **BUG-081** | 交互教学 | 打开工具箱时宽度和图形步骤的提示被面板挡住 | 顶部引导与空间工具箱在同一视线。BlankCanvasStage 在工具箱打开时将步骤提示移到下方，关闭后恢复原位 | 首次教学、从菜单重学各一次，开关工具箱，检查步骤、跳过和完成按钮可见可点 | [宽度](../verification/studio-launch/studio18/q18-width.png)、[图形](../verification/studio-launch/studio18/shapetools.png)已复现，待新版复测 765a783c 另复现[草稿提示被空间菜单截住](../verification/ux-1218/765a783c/practice-stage.png)，暂停时同样露出上方的比分栏。 3494db55 模拟器[空间菜单](../verification/ux-1218/3494db55/gallery-back.png)关闭后才出现[恢复按钮](../verification/ux-1218/3494db55/gallery-reopen.png)，[暂停页](../verification/ux-1218/3494db55/c-pause.png)上下均无露出的计分栏或底栏。菜单前景另见 BUG-133。 | 工作室 18 |
| **BUG-082** | 独立画板显示 | 模拟器白纸能透出床和墙面，右侧有灰带，导出 PNG 正常 | BoardRenderer 四角网格缺少显式白色顶点颜色，纸张使用透明混合且 V 轴与 SDK 相反。补齐 RGBA、修正 UV、区分白纸和透明底的深度写入 | 新建横版白纸、透明与彩纸，拍带方向标识的照片，比较上下方向、笔迹遮挡及导出 PNG，撤销和重做 | [原画面](../verification/studio-launch/studio21/b-view.png)、[导出原图](../verification/studio-launch/board21.png)，待新版复测 | 工作室 21 |
| **BUG-083** | 画板预览与导出 | 空白画板、彩纸或图片底图保存后，在作品库与作品导出里可能消失 | Exhibit 只读取房间底色与笔迹。BoardBackdrop 为本地预览和分享副本补上画板，单幅缩略图与 PNG 用 BoardImages.render。只读参考图不参与普通作品导出，工程保留图片 | 存纯彩色纸、转向背面的画板及多板作品，检查预览无缺角、PNG 朝向、布展、回放、跨屋迁移。另查只读参考图与工程 | 第 24 轮 BoardExhibitTest 覆盖背面取景、抽稀和笔迹隔离，设备联测另记。第 39 轮发现另一种不完整输出。倾斜双板作品在[画室](../verification/studio-launch/studio40/restored-sheet.png)有两条完整折线，[导出的 PNG](../verification/studio-launch/exports40/Work.png)右板缺笔。按三角面中心单独排序时白纸盖住自己的笔迹。[旧包取样](../verification/studio-launch/exports40/ink-visibility.json)右板缺失 609/1246。以同一测试作品再导出，核对两边笔迹、纸张、缩略图与三维模型。第 41 轮给同板底纸与笔迹统一投影排序键，更新缩略图缓存版本。[同一件作品](../verification/studio-launch/studio41/work.png)的[导出图](../verification/studio-launch/exports41/Work.png)左右两板共 [2,600 个中心](../verification/studio-launch/exports41/ink-visibility.json)都能看到笔迹，GLB 与旧包字节相同 | 工作室 24 |
| **BUG-084** | 教程续学 | 选择稍后练习后，下次先自由进入画室会清空暂停的课程 | StudioTour.enter 以是否进入引导判断清除 resume，首次自由进入继续保留课程，中途恢复完成后再清除。重新练习独立计算十步进度 | 暂停在换色，重启后直接进入画室，再从设置继续练习，应回到换色。另查从头练习和跳过 | StudioLaunchTest 已增加恢复后暂停与重学进度用例 | 工作室 24 |
| **BUG-085** | 房间分类 | 点床铺填色时底栏提示沙发，批量填沙发会改变床铺 | PICO 的 BED 和 SOFA 被映射到同个枚举。分开标签，保留家具统计组与旧枚举顺序，底栏简化为物件与结果 | 单测对比两种标签与床头柜。卧室点床单后查提示，切到调色页分别填充沙发与床 | [第 24 轮截图](../verification/studio-launch/studio24/fill.png)，待新版复测。第 27 轮床铺提示及分类通过，门窗等标签另见 BUG-093。 | 工作室 24 |
| **BUG-086** | 画板遮挡 | 用整块填色或物件菜单指向画板，可能误改后方看不见的家具 | 填色分支绕过了画板拾取。统一射线的最近命中深度，拦截并提示移开画板，遮挡时取消后方高亮 | 在同一件家具前摆放纸张及只读参考图，分别点内部与边缘外，对照房间涂色、历史与高亮 | 静态检查发现，待设备复测 橡皮经过只读参考图时也要阻断在后方墙面的连续擦除。见 BUG-140 的前景遮挡用例。 | 工作室 24 |
| **BUG-087** | 多幅画板 | 同时挂参考图与白纸时，参考图在视野边缘，反复移回面前会重叠 | 单独重置的目标相同。保留单独摆放，在位置与方向添加并排摆放，按视线、比例和数量计算间距 | 两幅和三幅不同宽高比并排，检查射线能分别选中，笔迹跟随，整组可撤销 | [第 24 轮画面](../verification/studio-launch/studio24/photo-see.png)，待新版复测 | 工作室 24 |
| **BUG-088** | 命中反馈 | 白色房间里加分数字太淡，长时间练习的毫秒数难读 | 空间数字缺少底色，复盘只用毫秒。MatchEffects 加深色圆角底，长于一秒的平均用时用秒显示 | 在浅色和深色房间命中中心，检查加分、连击环和复盘时间 | [第 24 轮命中](../verification/studio-launch/studio24/hit1.png)与[练习报告](../verification/studio-launch/studio24/p-results.png) | 工作室 24 |
| **BUG-089** | 教学填色多落一笔 | 第八步点床铺不立刻松开，历史会紧跟同色笔迹，需撤销两次才能还原 | 教程在物体填色成功时切回画笔。同一按压余下的指针及手柄采样没有被消费。InkEditor 占用本次手势至释放，两套射线共用 | 完成折线、圆、床铺填色，按住再移到另一个物体。应只有三次编辑，一次撤销白床保留圆，松开再落笔有效 | [第 26 轮时间线](../verification/studio-launch/studio26/history-late.png)、[第一次撤销仍有底色](../verification/studio-launch/studio26/only-u1.png)、[第二次撤销](../verification/studio-launch/studio26/only-u2.png)。第 27 轮 [时间线](../verification/studio-launch/studio27/history-clean.png) 与单次撤销通过。 | 工作室 26 |
| **BUG-090** | 切换画质 | 流畅档预热后切精细，壁画和布料可能继续使用小图 | 原纹理键与预备计划未区分分辨率。RoomTextureKey 按实际尺寸共用材质，WhiteOutlineRenderer 在贴图就绪后再重绑，调整画质时保留笔迹和历史 | 各主题分别从流畅切精细，检查壁画和布料纹理尺寸变化及几何不变。预热途中切档再验证 | 初次静态确认。第 27 轮 q27-quality.log 有流畅和精细两组纹理，切换通过。 | 工作室 26 |
| **BUG-091** | 混合面及共用顶点 | 高亮覆盖整面，落色却只有一部分。桌椅共边或两块同类表面仅共一点时，相邻面出现渐变 | 选择按面，着色仍按原顶点。SurfaceAnalysis 在边界分离颜色，旧记录分发到所有原始侧，新记录按面角索引恢复 | 检查混合标签、三块共点、整类、橡皮、两种存档、历史和 GLB。目标面三角全着色，另一侧为零 | [27 轮难例](../verification/semantic-quality/BoundaryAudit-27.txt) 复现。整合卷边地垫时复现跨版本存档问题。第 35 轮每个着色点写入独立测试色，在 36d 试版读取，[客厅 582、博物馆 570 条旧角点记录无效](../verification/semantic-quality/slots-35-36d.txt)，涉及 18 个分片，会导致整份作品匹配失败。须保留原分界两侧颜色，另核对重新填色和撤销。试修时曾混用着色分区和选择分区导致[构建分片](../verification/semantic-quality/units-36f.txt)和[点击](../verification/semantic-quality/units-36g.txt)越界。修正后在[36h](../verification/semantic-quality/slots-35-36h.txt)逐角一致。进一步核对第 31 轮到第 35 轮，旧分界的 40 条记录无效，[12 个分片颜色有差异](../verification/semantic-quality/slots-31-35.txt)。仅对旧分区不一致的点另存角点地址，按旧记录中的独有地址区分两种写法。36i 仅识别旧分裂点时[仍有 3 个分片变色](../verification/semantic-quality/slots-31-36i.txt)，36j 兼顾未拆分的原始点后[逐角一致](../verification/semantic-quality/slots-31-36j.txt)。早期两种实验存档如果仅含同一批歧义地址，没有标志可区分，优先采用较新解释。[37b 短边试版](../verification/semantic-quality/slots-35-37b.txt)有 192 个原有地址无效。保留焊接前对应关系后，[第 31 轮](../verification/semantic-quality/slots-31-37c.txt)和[第 35 轮](../verification/semantic-quality/slots-35-37c.txt)的全量合成颜色回放均逐角一致 | 语义复核 27 |
| **BUG-092** | 墙角和扫描接缝 | 点床后墙时涂到侧墙。按毫米取整还会断开 UV 接缝或连上相邻薄片 | 旧逻辑只看局部共边。用距离焊接端点，并以主要平面限制连续小转角，只在建筑面分割。切片前求区域 | 比较相隔 0.02 mm 接缝、0.4 mm 两张平板、柜体折角、卧室床后墙 21 个面与地板的全部切片 | [27 轮卧室](../verification/semantic-quality/BedroomReplay-27.txt) 多染 772 面。首轮只查局部法线仍多染 441 面。加入每轴不超过 0.5 毫米的模拟误差后，种子 46 床后墙多涂 6 面，画框漏 26 面、门漏 6 面、地板漏 1 面。详见[扰动对照](../verification/semantic-quality/sensitivity-31.txt)。[32 轮](../verification/semantic-quality/comparison-32.txt)种子 2077 多涂 3 面，8851 漏 15 面。用两块大面拟合固定参考面，单独检查很窄的侧边。另测整面微倾、转动后换一批随机误差及从两端点选。第 33 轮[去掉全部标签](../verification/semantic-quality/sensitivity-empty33.txt)又多涂 772 面。初次修复把博物馆的褶帘拆成小块。现要求大幅竖直平面、足够进深和另一方向的支撑面积，复测连续折叠、柜身和同来源小物件。第 34 轮[单墙 1,536 次位置扰动](../verification/semantic-quality/drift-34.txt)仍有 43 次未通过，漏 187 面、多涂 29 面，主要是远端拱边和邻接折角。初次按另一面确认曾误把拱边当作短折边。PlanePatches 现核对两个端点的偏移方向，区分离群点和窄倒角，按朝向修正深度误差。[开发复测](../verification/semantic-quality/plane-35d.txt)四个方向共 6,144 次完整。[第 36 轮](../verification/semantic-quality/drift-36.txt)更换 3,072 组观测后，67° 方向有一次多选第 835 面。另有 0.5 毫米扰动将灯罩短边压缩至约 0.09 毫米，焊接把同一三角形的两端合为一点，使客厅阅读灯漏第 780、782 面。新增保留实际短边和墙面外沿的回归。[三个新增单测](../verification/semantic-quality/units-36control.txt)在原实现复现短边、窄墙以及 BUG-102 的叶尖问题。扩大到[另一批 45° 扰动](../verification/semantic-quality/plane-37b-105001.txt)又见 3 次越界 2 面、1 次少选 7 面。检查斜墙上沿、窄条两侧转折及短边两端是否在同一个三角面。[37d 原序列](../verification/semantic-quality/plane-37d-84001.txt)及[扩展序列](../verification/semantic-quality/plane-37d-105001.txt)共 15,360 次未再出现。[本包三种方位](../verification/semantic-quality/drift-37.txt)及[扩展的 12,288 次](../verification/semantic-quality/plane-37-105001.txt)均完整，射线、越界、缺面错误为零。短边用例保留旧面色地址 | 语义复核 27 |
| **BUG-093** | 类别填色及导入物件 | 全部墙面误含窗帘、门、窗和挂画，屏幕归为柜子。导入 floor lamp 和中文标签时也常归错类 | 区分 SDK 语义和 HUD 统计分组，保持旧枚举序号。模型名按词和中英组合判断。OBJ 同名材质分组按所属物件拆开，组名缺少线索时回退到物件名 | 枚举映射、模型名称及同扫描组墙窗、窗帘分色对照。整类仍能填同类的多个物体 | 第 27 轮指定粒度下 SDK 映射符合 12/25，模型名符合 13/39。仅代表约定样例 | 语义复核 27 |
| **BUG-094** | 组合物体 | 点灯罩只改变灯罩，想给完整落地灯、盆栽或床组改色时需逐个找细小部件 | 原来只有一个连通范围。保留部件模式，增加整件模式。同一来源内沿支撑关系判断，跨来源只合并双向唯一的套合床品、灯泡与灯罩或沙发软垫与底架，歧义时保留独立。按家具的主要立面估算朝向，跨扫描仍用房间坐标。第 44 轮复发于内建椅子。椅背、坐垫、四条腿分别由独立盒体构成，仅在这件已知模型上标注共同整件编号，保留部件选择。 | 床组、两处盆栽、灯罩与灯杆各点一次再撤销。同块扫描里相邻的床、灯、椅子、挂画不能跨选。把相隔 2.5 cm 的双柜、家具支撑件和沙发一起转到 15°、45° 再测。预览范围必须与结果一致。另查演示椅完整高度、深度、总面数和椅腿。 | [扩大样本](../verification/semantic-quality/BedroomReplay-28g-expanded.txt) 将整件目标扩到十个，第一版漏掉高处枝叶、分开扫描的灯泡及被面。另两场景加入后，原策略只完整覆盖 6/30 个整件。[第 29 轮转向](../verification/semantic-quality/poses-29.txt)时两柜漏正面，长沙发漏底架。追加对照[位置扰动](../verification/semantic-quality/sensitivity-31a-trials.txt)。种子 118 的阅读灯弯杆面积越过门槛，被当作第二只灯罩，漏涂 1,164 面。第 33 轮模拟无标签时只填对 2/42 个整件。增加单个花盆与多根枝叶、唯一灯罩与支撑、画框与背板的保守判断。额外查错位屏幕、双花盆、孤立的小面、缺失吊线或顶盖。无证据时仍可只填到局部。第 44 轮[仅椅背](../verification/moving-ink/chair-before.png)和[修正后整椅](../verification/moving-ink/chair-44.png)均为离线回放截图。[自动检查](../app/src/test/java/com/blankcanvas/spatial/RoomWatchTest.kt)核对 488 个家具面与原始模型一致，另有 394 个笔迹面。头显显示待测。 本轮[固定机位](../verification/hmd-input/release7-hmd.log)点中 BED 标签，部件改变 80 个顶点，整件为 355。两次撤销恢复。标签与床的实际范围未标定。 | 语义复核 27 |
| **BUG-095** | 同一标签下的不同物体 | 卧室里床头挂画和落地灯共用灯具标签，约 40 平方米顶面标成墙，花盆和枝叶无区别 | 分析相连区域的朝向、厚度、面积和轮廓。对充分平整的挂画和顶面校正类别，低置信小摆件只提供描述。博物馆高处灯板和客厅箱体面板曾被误认成挂画，增加高度、法线集中度和背衬检查。按立面自身宽厚和水平法线各向异性判断小摆件 | 固定射线比较挂画和灯、顶面和墙、枕垫、架上相邻摆件与床侧盆栽，复测旋转和小面板。实屋另验 | 第 27 轮卧室 23 个目标命中网格全对，同时符合类别的 15 个。[第 29 轮](../verification/semantic-quality/angular-test-29.txt)斜置扁摆件会被误判成器皿，转向 45° 时实际相框也丢失提示。第 33 轮去掉标签后把四只灯罩与矮凳误叫器皿。逐组隐藏标签时柜门与沙发靠背容易误认挂画，45° 时灯板还被当成顶面。加测器底、支撑、正反面及邻近家具。屏幕依据横向与高度中心、前后间距及实体背板判断，错误比较深度中心会漏判正贴在外面的屏幕。现场无标签识别率仍待独立验证 | 语义复核 27 |
| **BUG-096** | 对战结算被覆盖 | 两轮 90 秒后启动动态 30 秒，画面出现对战设置页。后续脚本按错位置 | q27-classic.log 先收到战绩窗口事件，425 ms 后收到打开工具箱事件。来源尚未确认，协调器已拒绝旧阶段按钮回调，结算挂载时隐藏底栏 | 三局连续完成，结束后不动手柄至少 10 秒。检查结算留在前台、回放、再来一局与主动开菜单 | [27 轮现场](../verification/studio-launch/studio27/t-result.png)，尚未确认触发源 | 工作室 27 |
| **BUG-097** | 稀密网格交界 | 物体或平台平面由长短不同的三角面生成时，整块上色会漏掉半边 | 原始边分别细分为两段和四段，不再一一共边。SubdividedMeshBuilder 保留原始连接，SurfaceAnalysis 将边界映射回细分后的三角面 | 用相同的导入文件比较桌面、平墙和直角墙。桌面全部上色，墙角分开，顶点顺序及房间指纹不变 | [修前](../verification/semantic-quality/ImportAudit-27.txt) 6/21 顶点，[修后](../verification/semantic-quality/ImportAudit-28j.txt) 21/21 | 语义复核 27 |
| **BUG-098** | 填色指向 | 在几米外缓慢越过细小部件交界时，可能仍高亮前一个部件，点下却改到另一个 | 画笔缓存容差在 4 米处可达约 17 毫米。协调器仅在整块填色和物件选择时按实时位姿重新拾取，移走扫描块同步作废命中。底栏显示指向对象 | 从相距 10 毫米的两个物件间缓慢平移，逐帧核对位置、提示、预览及单次上色。一般画笔不应跟随微小手抖跳动 | 代码复核确认容差。实际手抖和头显指向仍需复核 第 28 轮模拟器手柄模型为避开视线而被平移。未按下时高亮用模型前端，按下时实际拾取从眼睛发出。点灯罩后出现后墙预览，参见 fill-lamp-ok 与 fill-lamp-full。。第 30 轮复核 SDK 6.3.4 的空间手势等待首次按下，不能依赖这条回调更新按下前预览。需要在普通指针事件初始阶段检查悬停。 | 语义复核 27 |
| **BUG-099** | 异常扫描面 | 未完成的索引尾部、负索引或越界三角可能导致法线计算或空间查询异常。孤立点可被整类填色记入历史 | RealMeshSource 在入库前过滤不完整或越界三角和非有限坐标，PaintableChunk 整类上色跳过零面积点 | 追加损坏索引，比较有效面的法线及轮廓。给独立未引用的顶点同类标签，确认不会生成存档记录 | SurfaceAnalysisTest 的 incompleteTriangles、unusedVertices 用例。SDK 产生错误数据的频率未知 | 语义复核 27 |
| **BUG-100** | 物件填色不响应 | 模拟器里从底栏打开调色，启用填色，关菜单后连续点灯罩、花盆、枕头都没有反应，点一次底栏后同一处又能填色 | 首次失败时没有画布输入采样。界面悬停记录依赖离开事件，释放仅延长保护时间，面板移动或关闭时旧悬停可能残留。需同时防止丢失离开事件和点击穿透 | 不经过其他按钮从调色页回到场景，重复两轮。每次首击都应按目标范围改变颜色。正常悬停、拖动与按下按钮时不能绘画 | [首次无响应](../verification/studio-launch/studio28/fill-shade.png)及[同位置成功](../verification/studio-launch/studio28/fill-lamp-ok.png)。对照 q28-parts 与 q28-part-retry，事件缺失的确切顺序未捕获 | 语义复核 28 |
| **BUG-101** | 首笔出现远处杂点 | 模拟器开场点「新手教程」，随后从另一处拖动。原按钮背后的床上留下一个青点，与本次折线一起撤销和重做 | 第 30 轮旧光标位置与杂点中心吻合，手柄模型的独立补射已禁用。低帧率下首个按下是否沿用旧瞄准待事件证实。面板关闭后比较首点方向和下一次实测位置 | 在普通和低帧率下，从面板转向墙面快速或慢速拖动。放大检查范围核对上一步光标位置、预期线段、附近短划、点按和跨深度移动，验证撤销重做 | [原图](../verification/studio-launch/canvas-Q30/stroke-final.png) 与[扩大检查区域后的结果](../verification/studio-launch/expanded-Q30.json)，新增 97 个像素，中心约为 (997, 1208)。同一检查在第 27、28 轮均为 0 | 语义复核 30 |
| **BUG-102** | 零散未知标签 | 同一个表面的已知标签随机缺失时，连续部件碎成小片。枕头只涂 4/724 面，一组床品或植物也容易漏涂，局部矩形空缺还可能被猜成挂画 | 「未知」多数票会把表面切断。只采信原始相邻面的明确票，冲突、一角连接以及远离证据的区域保持未知。未确认的缺口不推测挂画和花器 | 用原始房间的目标清单，固定位置随机丢失 10% 已知顶点标签，重测拾取、命名和逐面覆盖。另查完全未知、孤立、缺口两侧不同标签和不可逐级扩散 | 第 31 轮[压力样例](../verification/semantic-quality/sensitivity-31.txt)种子 46 只丢标签时完整目标 30/110，左枕头与挂画误归未知。[32 轮](../verification/semantic-quality/comparison-32.json)只丢标签仍漏 28 个面，涉及叶尖和展板侧面。修订中两个无标签小面曾互认成叶片。要求共边邻面有独立原始证据，贴图接缝的同一位置最多一票。回归同时查近邻扇形面、同位异类及未知角。第 34 轮[另换五个种子](../verification/semantic-quality/comparison-34.json)，单独丢标签、丢标签并扰动位置两组均为 544/550 次完整。4 个角连续丢失，叶片有两组漏了相邻 2 面，沙发同一面在 4 次点选中遗漏。[最小复现](../verification/semantic-quality/units-35gaps.txt)验证两侧证据与接触点。LabelGaps 限制修复区域为 1 到 2 个小面，叶尖额外检查唯一连接及折返。修订过程中曾漏掉[带有原始顶点的末端](../verification/semantic-quality/units-35f.txt)和[两面夹缝](../verification/semantic-quality/gaps-35h-10-0.txt)，补测标签在共享边、扫描顺序翻转和无对应证据。第 35 轮[五组独立样本](../verification/semantic-quality/comparison-35.json)中仅丢标签仍有 8/550 次漏面，丢标签叠加位置扰动有 9/550 次漏面，集中在叶片。属合成输入，未在头显复现。[36b](../verification/semantic-quality/gaps-36b-10-0.txt)中盆身有三面共边时误跳过整株，修订时只排除存在歧义的组件。36c [两片叶各缺一面](../verification/semantic-quality/gaps-36c-10-0.txt)。36d 引入离原始样本最多两次跨边的局部检查，在多片结构、独立标签及足够面积证据同时成立时补全。复测[仅标签](../verification/semantic-quality/gaps-36d-10-0.txt)及[叠加扰动](../verification/semantic-quality/gaps-36d-10-500.txt)均未发现遗漏。[第 36 轮独立样本](../verification/semantic-quality/comparison-36.json)中单独丢失标签通过 550/550 次，混合干扰中种子 1373 有一片末梢三角形因角度抖动被排除，也有 BUG-092 的灯罩短边问题。允许极薄叶尖在对面有直接观测和独立证据时容忍角度波动，排除折返、过大和无原始标注的情形。[37b 复测](../verification/semantic-quality/gaps-37b-confirm.txt)及[另换五组采样](../verification/semantic-quality/gaps-37b-10-500.txt)均符合目标清单。[第 37 轮](../verification/semantic-quality/comparison-37.json)单独缺标签、单独扰动、两者同时各通过 550 次。[重新取五组随机样本](../verification/semantic-quality/gaps-37-10-500.txt)另 550 次混合干扰符合目标 | 语义复核 31 |
| **BUG-103** | 卷边地垫断裂 | 在客厅和博物馆，从地垫不同位置使用部件或整件填色，只能覆盖点击处的一块，地垫的其他部分和卷边被割开 | 扫描把地垫标为地面。微小起伏和下卷的外沿会触发建筑平面的分界。原有 110 组目标没有点到这两块面 | 逐个核对两处全部 616 和 504 个三角面，变换方位、轻微扰动、反向点下面的地板，确认单件不串色。带内阶、普通地面、不同类别及缺少外缘的面不能放宽条件 | 第 35 轮[全量扫描比较](../verification/semantic-quality/parts-34-35.txt)后追加选点。客厅上表面分为至少 6 块，博物馆至少 5 块，原数据各自共边连通。仅针对模拟房间。[第 37 轮](../verification/semantic-quality/cover-35-37.txt)八个朝向含原网格和扰动，正反向 512 次通过。保留旧颜色分界，[第 35 轮颜色](../verification/semantic-quality/slots-35-37.txt)在新布局逐角一致 | 语义复核 35 |
| **BUG-104** | 模拟器首次点锁定 | 本轮冷启动后，模拟右手柄第一次点「直接锁定」只见按钮变亮，五秒后仍在扫描。第二次按下才进入白模 | 未定位。首次指针移动、模拟器输入转发及应用接收均需区分，不能由光标或注入回执推定应用收到了按下 | 模拟器冷启动后在固定卧室、默认视角和右手柄下点「直接锁定」。对照首次短按与同位置再按、控制器预先移动及系统回执。另查头显。 | [首次 617 毫秒](../verification/studio-launch/studio37/lock-start.png)、[仍在扫描](../verification/studio-launch/studio37/lock-view.png)、[再次 872 毫秒](../verification/studio-launch/studio37/lock2.png)，见[本轮事件](../verification/studio-launch/studio37/events.jsonl)。同一进程还出现 [点 100% 仍停在 80%](../verification/studio-launch/studio37/opaque.png) 及 [点对战仍在画笔页](../verification/studio-launch/studio37/battle.png)。再次操作成功，从此在回放脚本进入后续步骤前核对页签颜色，失败不继续点其他功能。第 38 轮[锁定按钮首次变亮](../verification/studio-launch/studio38/lock-start.png)，[二次点击已进入](../verification/studio-launch/studio38/lock2.png)。第 39 轮[首个进程](../verification/studio-launch/studio39/lock-start.png)首次成功，重启后[首按不进入](../verification/studio-launch/studio40/lock-settled.png)，[第二次成功](../verification/studio-launch/studio40/lock2.png)。同一 APK 间歇出现。第 41 轮[首次按住 617 毫秒](../verification/studio-launch/studio41/lock-start.png)仍停留在扫描页，[第二次](../verification/studio-launch/studio41/lock2.png)进入。未定位。第 42 轮再次观察到模拟器右手柄[首击 617 ms 后仍在扫描](../verification/studio-launch/studio42/lock-start.png)，仅有悬停音的首次播放记录。[同位置再点 565 ms 后锁定](../verification/studio-launch/studio42/locked.png)，有锁定音。[输入记录](../verification/studio-launch/studio42/events.jsonl)与[进程日志](../verification/studio-launch/q42-hour.log)可交叉核对。无法仅凭声音确定底层按下与抬起是否送达，不据此把悬停当作点击 2026-12-17 中间构建在模拟卧室[首次短按](../verification/contour-trial/index-lock.png)后[仍未锁定](../verification/contour-trial/index-ready.png)，第二次改用较长按压后成功。最终试验包采用 270 毫秒按压[进入白模](../verification/contour-trial/locked.png)，未证明短按已修复。 2026-12-17 另见[底栏菜单短按](../verification/hmd-input/ui/moremenu7.png)及[等待后](../verification/hmd-input/ui/moremenu7settled.png)仍未展开，是否同一原因尚未定位。 2026-12-18 右手柄默认视角首次 235 毫秒直接锁定成功，见 BUG-032。未核对真实手柄。 765a783c 模拟器冷启动后从眼手模式切为右手柄，430 毫秒第一次点击后[仍在扫描](../verification/ux-1218/765a783c/lock-checked.png)，再按 410 毫秒后[锁定成功](../verification/ux-1218/765a783c/lock2.png)。模式切换时 guestAcknowledged 为 false，原因仍待分辨。 3494db55 模拟器改为启动应用前切换右手柄。[第一次](../verification/ux-1218/3494db55/lock.png)只收到 HOVER_ENTER 和 HOVER_MOVE，第二次[同位置](../verification/ux-1218/3494db55/lock-events.log)有 DOWN 和 UP 后[成功](../verification/ux-1218/3494db55/lock2.png)。切回自动检测后[一次成功](../verification/ux-1218/3494db55/lock-warm-events.log)。另一次[撤销操作](../verification/ux-1218/3494db55/undo-events.log)按下 x=175、松开 x=498，按下位置仍在原状态标签上。不能把主机注入成功当作应用点击成功，也不能把悬停当点击。 975335f4 模拟器冷启动先点无动作的进度文字，日志只收到悬停，下一次点「直接锁定」收到[同位置按下与松开](../verification/ux-1218/975335f4/lock-events.log)并[进入画室](../verification/ux-1218/975335f4/lock.png)。未把首个悬停改为应用点击，首次注入仍需注意。 5ca775c9 仍能观察到首次注入只有悬停，先落在进度文字上，随后点击锁定收到同坐标按下和松开，[日志](../verification/ux-1218/5ca775c9/lock-events.log)与[画室入口](../verification/ux-1218/5ca775c9/lock.png)吻合。 12 月 19 日 c6568180 模拟器首次点海滨画室未响应，15.2 秒仍在首页，客机面板无 DOWN 或 UP，移动后重试成功。与首次点锁定类似，仅记录现象。 | 语义复核 37 |
| **BUG-105** | 画板再次挂载 | 新画板撤回后，再次新建可能报「画板暂时无法显示」，在满分支的旧步骤上连续添加也能触发 | 最后一张画板移除时，SDK 自动释放了仍由 BoardRenderer 缓存的网格。分支上限触发回退也会移除临时挂载。让渲染器持有共享网格到销毁，先确认历史提交再挂载，满分支时给出重做提示 | 创建一块白纸，撤到没有画板，再重做。切换白纸和透明、隐藏后恢复，两板分别上色与撤销。另测六分支旧步骤上尝试新增，历史不能改变，回到末步可再添加。 | 第 37 轮 [六条分支](../verification/studio-launch/studio37/history-end.png)、[再次添加](../verification/studio-launch/studio37/paper-retry.png) 和 [SDK 拒绝使用已关闭网格](../verification/studio-launch/q37-board-warnings.log)，关联 BUG-026 和 BUG-082。待新包复测。第 39 轮[回退后分支上限](../verification/studio-launch/studio39/branch-paper.png)、[重挂](../verification/studio-launch/studio39/sheet-rebuilt.png)、[双板分开撤销和还原](../verification/studio-launch/boards-39.json)以及四次对局返回均符合预期 | 语义复核 37 |
| **BUG-106** | 同一房间跨进程载入 | 在同一模拟卧室重新锁定后，载入上次保存的床铺配色和线稿却提示房间不匹配，创作进度无法继续 | 两份早期存档中，同一块床的扫描编号前缀随会话变化。保存时增加房内唯一几何标识，旧模拟器格式另外校验编号、房间键及顶点范围。不能确认对应关系就不覆盖当前画布 | 同一模拟房间前后两次启动，分别载入旧作品、恢复新草稿，核对线稿、床单和周围颜色，撤销后恢复当前画布。另测错房、重复几何和非法索引 | 第 38 轮[作品缩略图及拒绝提示](../verification/studio-launch/studio38/opened-work.png)。对照[较早的作品](../verification/studio-launch/exports27/Work.bcp)与[前一轮作品](../verification/studio-launch/exports37/Work.bcp)。第 39 轮同房间旧作品与草稿分别[载入并重做](../verification/studio-launch/old-work-parked-39.json)、[恢复](../verification/studio-launch/old-draft-39.json)。重启模拟器后[新版双板笔迹还原](../verification/studio-launch/resume-40.json)和[房间底色核对](../verification/studio-launch/resume-coats-40.json)通过 | 语义复核 38 |
| **BUG-107** | 开场页按钮不可见 | 模拟器重开欢迎页，标题和插图可见，按钮区域留白。按原位置仍可进入教程 | 开场按钮与文案使用了多层纵深偏移。本轮先让模拟器在同一面上排版，头显保留空间层次。实际渲染原因需要单独排查 | 分别在首次进入和重开欢迎页时检查副标题与主要、次要按钮，对照可见位置进入教程及自由创作。另查头显双目 | 第 38 轮[开场界面](../verification/studio-launch/studio38/opening-current.png)、[点空白后进入教学](../verification/studio-launch/studio38/lesson-try.png)。第 39 轮[欢迎页](../verification/studio-launch/studio40/opening.png)主次按钮恢复显示，[进入教学](../verification/studio-launch/studio40/lesson.png)并完成保存。保留原数据，未重置首次引导 | 语义复核 38 |
| **BUG-108** | 家具移动后旧轮廓仍在原位 | 真实房间锁定后移动椅子，旧白模和笔迹留在原位，原来的继续补扫不会提醒用户更新摆放 | 锁定会停止订阅，补扫会跳过已知三维块。第 42 轮保留旧作品，在补扫时对同一网格反复出现的稳定偏移给出提示，真实扫描页增加保存后重新扫描。只在实际使用真实网格时显示入口。第 44 轮新增只读随物预览，复用整件选区。首次回放发现 7 处跨两个来源，现要求双向唯一匹配、两侧都更新且合并后通过刚体拟合。未确认的物件继续隐藏。 | 锁定后挪椅子，分别测稳定移位、临时遮挡、顶点重排和新编号。确认补扫不擅自改画，更新摆放取消、保存失败及另有编辑时不重扫，成功后从空白扫描开始。在相邻同款椅、分块沙发和细小灯座上画线并转动，复核断流、重编号、两半不同步、退出后原画及撤销记录。 | [位移与噪声测试](../app/src/test/java/com/blankcanvas/spatial/SoundAndLayoutTest.kt)。锁定行为来自代码核查，真实家具移动、新编号和存档保护待头显实测。第 43 轮新增模拟椅子平移后采样重排、部分点变化、旧编号丢失、小幅噪声等测试均通过。第 42 轮[自动检测房间入口](../verification/studio-launch/studio42/room.png)可见。未移动真实家具，未操作运行中作品的重扫确认。第 44 轮[首轮卧室](../verification/moving-ink/bedroom_day-initial.txt)、[首轮展馆](../verification/moving-ink/museum_day-initial.txt)和[回放程序](../verification/moving-ink/MotionReplay.java)。[运动测试](../app/src/test/java/com/blankcanvas/spatial/MovingRoomTest.kt)、[相邻物件与原画](../app/src/test/java/com/blankcanvas/spatial/MovingInkTest.kt)。轨迹为合成输入，未确认真机上移动后仍有稳定锚点。第 44 轮[卧室](../verification/moving-ink/bedroom_day-44.txt)、[客厅](../verification/moving-ink/livingroom_day-44.txt)、[展馆](../verification/moving-ink/museum_day-44.txt)共 40 个有效探针各 61 帧通过，均保留圆点 10 片。[带噪声与复测范围](../verification/moving-ink/README.md)。 2026-12-18 [离线随物回放](../verification/precision-scan/motion.log)三室共 40 个目标各 61 姿态，两组输入均通过。实屋没有人挪动物件，未验证追踪刷新。 | 摆放与声音 42 |
| **BUG-109** | 退出橡皮后丢失原笔色 | 选珊瑚橙，在调色页启用橡皮，收起菜单擦除一次，重开后点切回画笔，笔色变成白色 | 调色页重建时拿橡皮显示色初始化 HSV，再把它当作笔色。调色页和空间色盘改用最近的非橡皮颜色，载入作品也记录笔色 | 用珊瑚橙、自选色和真正的白色各试开关菜单、切回画笔和作画，保留原色并检查最近色。与预设载入 BUG-072 分开验证 | 第 42 轮[橙色](../verification/studio-launch/studio42/eraser-menu.png)、[橡皮](../verification/studio-launch/studio42/erase-active.png)、[切回白色](../verification/studio-launch/studio42/erase-off.png)。[新增回归测试](../app/src/test/java/com/blankcanvas/spatial/EraserReturnTest.kt)。修复后模拟器待复核。第 43 轮两项颜色恢复单测已通过，覆盖珊瑚橙、用户自选色、同色白笔及无历史颜色的回退。保持原模拟器会话，尚未重新安装做交互验证 3494db55 模拟器调色页打开橡皮，实际擦除、跨房间恢复后[切回电光青](../verification/ux-1218/3494db55/g-brush.png)。本次未重新选择珊瑚橙。 975335f4 模拟器升级后仍为橡皮，点[切回画笔](../verification/ux-1218/975335f4/color.png)后恢复[电光青](../verification/ux-1218/975335f4/paint-back.png)。本次未覆盖珊瑚橙。 新增独立橡皮半径、当前层作用范围说明与切回时恢复笔色和笔宽的测试。12 月 19 日交互理解问题另记 BUG-151。 | 声音回放 42 |
| **BUG-110** | 锁定后新增遮挡物 | 人或新物品进入已锁定房间，沉浸白模可能挡住真实前景，画笔仍可命中后面的旧表面 | 锁定时取消网格和平面订阅，透视档位仅改变画面透明度。应用未以实时前景深度拦截拾取。与 BUG-108 已有家具移动分开验证。第 44 轮在真实扫描锁定后可手动开启网格提醒。检测到人体标签或至少四处前景深度变化时暂停输入，隐藏房间和笔迹，需手动确认。此功能依赖设备回调，不能保证实时或逐像素遮挡。 | 在安全静止条件下用软质挡板依次遮挡墙面，核对三个透明度档位、预览、画笔、填色和对战是否穿过遮挡。另测系统透视介入，移开挡板后原画保持。模拟遮挡后检查画布、扳机、撤销和对战暂停。头显另测权限缺失、漏报、误报及切后台后重新订阅。 另测局部前景轮廓移动时远处笔迹消失、近物保留、离开后恢复，分别核对渲染与感知。 | [锁定逻辑](../app/src/main/java/com/blankcanvas/spatial/core/mesh/RealMeshSource.kt#L127)、[透明度](../app/src/main/java/com/blankcanvas/spatial/core/mesh/WhiteOutlineRenderer.kt#L312)。代码审查风险，系统最终可见性未做头显实测。第 44 轮[前景逻辑](../app/src/test/java/com/blankcanvas/spatial/RoomWatchTest.kt)覆盖人体标记、新表面、孤立噪点、身后物体和没有旧深度的区域。[监测器](../app/src/main/java/com/blankcanvas/spatial/core/mesh/LiveMeshMonitor.kt)和[暂停处理](../app/src/main/java/com/blankcanvas/spatial/core/MotionStudio.kt)待头显验证。 2026-12-17 [局部透传独立验证](../verification/local-occlusion/README.md)在 PICO 模拟器中通过[材质对照](../verification/local-occlusion/matrix.png)、[合成人形移动](../verification/local-occlusion/motion.mp4)与[椅子网格](../verification/local-occlusion/chair.png)。冷启动测试页残留的对照矩阵已通过等待挂载解决，重测两种方案各三帧一致。约 363 秒内 252 次回调未提供人体或几何变化，尚未证明能自动发现真人。未接入普通创作，真机动态轮廓、延迟及局部拾取仍待测。 2026-12-17 [独立试验版](../verification/contour-trial/README.md)接入创作画布，普通版入口不变。复测发现静态顶点散列碰撞、分区扫描隐藏区误报、近处平面仅量顶点距离而漏判、首批回调超时。改用邻格查重、待显示区排除和沿视线测距，首次等待 10 秒。模拟器静止订阅 92 次无误开，合成人形遮挡与输入拦截通过。无标签挡板有 10/110 仅部分显示，潮汐主题恢复后取样差 8 个像素。真机轮廓、延迟、漏检、复杂材质仍待测。 [本轮设备试验](../verification/hmd-input/release7-hmd.log)出现 4 个近处人体标记和 3 个相连面，不能形成可靠轮廓，触发 PERSON 保护暂停。无法推断当时有人或无人。对照[模拟器](../verification/hmd-input/release7-emu.log)可启动和停止。 2026-12-18 空间面板显示前景提醒或局部透传的开关状态，55% 档标明画布透明效果。暂时使用局部透传后只恢复此前主动选择的全屏提醒，退到后台时停止试验，发生感知故障不自动恢复。HeadsetRegressionTest 核对开关切换，真实移动遮挡仍需佩戴验证。 | 动态场景复核 |
| **BUG-111** | 扫描期间人体语义未单独处理 | 初扫或补扫时若设备返回人体网格，可能出现临时白模或可涂表面 | 本地 PICO Spatial SDK 6.3.4 包含 HUMAN，应用语义转换将其归入 OTHER，未专门排除人体。设备实际返回的标签和持续时间尚未验证。第 44 轮在构造房间前剔除带人体顶点的三角形，压紧剩余顶点及标签，排除人体平面。未标注的人仍可能进入网格。 | 回放带人体标签的独立网格、墙面与人体混合网格和未标记物体，检查临时遮挡能否退出，锁定、保存、重新载入后不保留人体，邻近墙面和正常家具仍可画。混合输入应只保留非人体面，检查不使用的顶点不再影响范围。 | [语义映射](../app/src/main/java/com/blankcanvas/spatial/core/mesh/SemanticCategory.kt#L41)、[空间网格语义](https://developer.picoxr.com/zh/document/spatial-sdk/spatial-mesh/)。代码审查风险，未做头显实测。第 44 轮[过滤单测](../app/src/test/java/com/blankcanvas/spatial/MovingRoomTest.kt)覆盖纯人体、混合标签、孤立顶点、越界索引和无标签过滤的对照输入。[接入位置](../app/src/main/java/com/blankcanvas/spatial/core/mesh/RealMeshSource.kt)已接入扫描流程。设备是否提供标签及端到端保存恢复待验证。 [真机订阅](../verification/hmd-input/release7-hmd.log)确实收到人体标签。未验证真人移动、被遗漏的标签或保存后完整排除。 2026-12-18 初扫继续剔除人体顶点。局部排除区用于限制额外深度表面，详见 BUG-123。 | 动态场景复核 |
| **BUG-112** | 细边笔迹预览不完整 | 第 44 轮在卧室细枝上落一个圆点，随物预览仅带走 10 个扇形三角中的 4 个。另一侧紧贴家具时还可能将圆点拆给两个物件 | 每片按重心找支撑面，边缘超出叶片。MovingArtwork 对连续共心的扇形按实际落笔中心判定，其他笔面保留最近支撑和邻面排除 | 在细枝和间距 1 毫米的两块相邻表面分别落点，要求每点 10 片且不串色，原画不变 | [修复前](../verification/moving-ink/bedroom_day-compact.txt)、[修复后](../verification/moving-ink/bedroom_day-edge.txt)、[边缘单测](../app/src/test/java/com/blankcanvas/spatial/MovingInkTest.kt)。本机网格与合成输入通过，真机和复杂多环喷溅待测 2026-12-18 [细枝原始](../verification/precision-scan/motion/bedroom_day-r2.txt)与[加噪](../verification/precision-scan/motion/bedroom_day-noise-r2.txt)均为 10/10，间距 1 毫米邻面单测每侧 10 片且颜色独立。 | 动态感知 44 |
| **BUG-113** | 后台资源占用 | 模拟器切换到独立应用后，原版白界进程在后台被系统回收 | Android 记录为后台 CPU 超限，具体线程及原因未定位。区别于 BUG-049 低内存回收 | 保存作品后切换应用，检查后台帧回调、音频和网格订阅是否停止。至少观察五分钟后返回，核对进程、草稿和空间恢复 | [原版 42 系统退出原因](../verification/contour-trial/original-exit.txt)及[重新启动核验](../verification/contour-trial/restored-app.txt)。试验包及真机待测 2026-12-18 [未佩戴待机](../verification/precision-scan/r2c-standby.log)同进程连续 322.9 秒后恢复，锁定及笔迹均保留，撤销、重做通过。未实听或测量订阅。 2026-12-18 在 Activity 暂停时主动暂停对局，忽略随后仍到达的后台 ECS 帧，恢复时重置计时基准和短期帧统计。可通过 MatchPlayTest 核对暂停时间与负载窗口隔离，应用切换及系统回收待在设备上重测。 975335f4 PICO 模拟器实测，按 Home 出现[离开确认](../verification/ux-1218/975335f4/confirm-home.png)，单独弹出该框或系统设置浮窗未触发暂停。点确认后[系统进入后台](../verification/ux-1218/975335f4/home-leave.log)，同一进程报告 foreground=false、battle=ACTIVE。主机内存紧张，已结束本次模拟器，未验证返回后计时。 5ca775c9 PICO 模拟器同一进程 3703，在经典占地开局 24.897 秒后确认[返回主界面](../verification/ux-1218/5ca775c9/leaving.png)。[后台 33.222 秒](../verification/ux-1218/5ca775c9/session.log)后回到[暂停状态](../verification/ux-1218/5ca775c9/return-hud.png)，剩余 9 秒。[间隔 11.381 秒](../verification/ux-1218/5ca775c9/verified.json)的[首次](../verification/ux-1218/5ca775c9/paused.png)与[再次截图](../verification/ux-1218/5ca775c9/still.png)计时和比分区域相同，仅小地图 5 像素通道值差 1。点继续后[恢复操作](../verification/ux-1218/5ca775c9/resumed.png)并正常结算。未覆盖系统杀进程、联网或头显。 12 月 19 日 B3110 体验版 395ebbf2，standby6.log 固定机位的真实房间、隔离画布及自动落笔。熄屏进入后台 319.228 秒后原进程恢复，空间仍锁定，10 个笔迹三角面保持，撤销和重做通过。尚未覆盖后台超限、系统杀进程或另启应用。 | 生命周期 |
| **BUG-114** | 真机面板圆角透视 | 用户在状态栏和多个窗口看到圆角外完全透传的矩形。与 BUG-055 的按钮悬停直角不同 | Compose 只绘制圆角，空间面板原先使用默认 0 dp 圆角。同步物理面板半径，去掉控件组间的透明缝，独立窗口使用系统材质并裁剪内容。实际合成器原因待佩戴确认 | 切换 55%、80%、沉浸，移动视点检查状态条、扫描提示、工具、结果、腕菜单和对战四角，复查撤销与重做悬停 | 真机用户报告。自动化能查开关和布局，不能验收双眼透视边缘 2026-12-18 模拟器[55% 色盘](../verification/precision-scan/ui/r2palette.png)、[菜单](../verification/precision-scan/ui/r2menuready.png)、[80% 底栏](../verification/precision-scan/ui/r280.png)抽查，需佩戴逐眼看透视边缘。 | 真机 2026-12-17 |
| **BUG-115** | 徒手持枪与指向 | 双手捏合只向视线位置开火，缺少八字持枪与独立扳机 | 原来只选一只手，系统选择事件可接管空间落点。使用手指关节、两套枪口及笔尖状态，实机不接受注视指针落笔 | 两手指向相反，视线看别处。收后三指、伸食指、竖拇指持枪。单压、同压、交替抬起、扫过 UI、丢追踪，检查命中、停笔和记分 | 用户报告。[合成输入](../verification/hmd-input/scan2-hmd.log)在真机检验方向，不能替代本人双手测试 [本包的两路输入](../verification/hmd-input/release7-hmd.log)各命中 20 次，其他落点 0，UI 抑制通过。 2026-12-18 检查到另一个原因，旧包没有声明或申请 [手部追踪权限](https://developer.picoxr.com/document/spatial-sdk/hand-tracking/)。[试验日志](../verification/precision-scan/iris2b-hmd.log)显示空间数据已授权，手部追踪未授权。按需申请，成功后再启用关节提供器，拒绝后保留手柄。待用户允许并用双手体验。 2026-12-18 [试验包](../verification/precision-scan/r2d-full.log)双手合成射线各 20 片、杂点 0，窗口阻挡生效。真机手部权限尚未授权，未验证真人比八和独立开火。 2026-12-18 旧逻辑把取得权限当作已开启，未处理追踪服务长期处于 PENDING 或启动抛错。HandSession 根据实际状态更新提示，待启动超时或失败时可在底栏和空间页重试，失焦时释放服务。HandSessionTest 模拟等待、迟到启动、失败重试、停止及不支持的设备。未实测用户双手。 2026-12-18 23:07 真人可持枪，眼前指向跳动比低处明显。HandAim 用食指近节与腕部相对转动区分快转和指尖抖动。HandAimTest 含 6 项，试用包 f444291a 构建通过。此处待核真人高低位置、转枪及遮挡恢复。 体验版 395ebbf2 的 full6.log 在同一真实房间验证两束合成射线独立落笔且无杂点，不能确认眼前实手抖动是否消除。 | 真机 2026-12-17 |
| **BUG-116** | 玻璃与真实房间缺面 | 真机扫描粗糙，部分玻璃像墙、部分缺失，模拟器细节更多 | 实测输入密度不同。有效窗面与三角网格可能仅局部重合。按共面支撑修补小洞，不用包围盒封口，增加手动补窗面 | 固定机位比较锁定数据。实测玻璃、镜子、门洞和穿过的人，测试窗框两角、取消、确认、遮挡、落笔和撤销 | [真机基线](../verification/hmd-input/pre-hmd.log)与[模拟器基线](../verification/hmd-input/pre-emu.log)场景不同。此处只使用扫描数据，早期对战模式见 BUG-118。玻璃实物边界待核对 本轮[锁定快照](../verification/hmd-input/release7-hmd.log)在 35 块里纳入 14 条尾部更新。此批未返回可用多边形，未盲补。双端检查两角补面和编辑操作，固定设备无法核实实际玻璃。 2026-12-18 [真机读取](../verification/precision-scan/iris2b-hmd.log)的 24 帧均有深度值，13 次与上一帧不同。该轮原生锁定仅有 227 面。传感器读取成功与空间对齐需分别验收。 2026-12-18 [真机](../verification/precision-scan/r2d-full.log)锁定 6 个平面、0 网格，补窗面预览、确认、撤销、重做与补扫保留通过。[模拟器取消](../verification/precision-scan/ui/r2windowcancel.png)正常。实际玻璃位置与厚度仍需实看。 2026-12-18 用户反馈精扫只比原扫描略好。[墙前目标对照](../verification/precision-scan/user-scan/foreground.txt)中两视角 1075 个样点全部通过，只增加位于目标后方的系统墙，独立补面由 10502 降至 0。确认 CrossViewDepth.empty 对已知背景也会拒绝新增前景。仅在受控输入复现，未确认用户房间中的实际占比。仍需保留门窗和前方遮挡保护。 2026-12-18 [独立候选实验](../verification/precision-scan/user-scan/scan-options.md)只改变前后判定，两组焦距下墙前曲面由 0 恢复到 10496、10502 面。近处遮挡、门窗和重复视角仍未补面。未修改已安装版本，实屋标签错误与错层尚需校验。 2026-12-18 DepthReference 对横跨头后方的地板三角形先裁切再投影，窗、门和开口独立保留，支持在足够远的背景墙前重建。首轮头显运算测试通过合成遮窗和移动物体反例，实物玻璃保留待测。 2026-12-18 模拟器候选包 c1df0301 的[合成场景](../verification/scan-v3/candidate-emu-volume.log)通过窗户掩码、移走物体与开口检查。真实无标签玻璃和镜面仍待验证，未将缺失深度自动补成墙。 最终 4d601672 的[两组测试](../verification/scan-v3/geometry-check.txt)中 210 条预定穿槽射线都到达后墙。覆盖标注的窗和合成开口，真实玻璃仍待验证。 2026-12-18 [三处 ARKitScenes 实测深度离线回放](../verification/real-depth/README.md)以简化网格代替 PICO 底图。60 个留出视角中，整屋修正前后命中深度误差中位数 26.19 / 26.17 mm，边缘修正后 65.26 mm。另测 180 帧 Open3D 直建并减面后为 15.47 mm，边缘 P95 仍 512.35 mm。对照算法未集成，未测真机和玻璃，保留待验。 2026-12-18 行走精扫 77c1fe07 加入沿途去重、跨视角 TSDF、开口遮挡保护和原面边界检查。ARKitScenes 60 个留出视角中，原版和本次的 20 mm 达标率为 36.53% 和 56.55%，覆盖率为 98.27% 和 97.29%。首次合并只有 95.30% 覆盖，改为三角顶点与长边都支撑才替换。边缘达标率仍仅 22.29%，6 个视角下降。见 [按视角评分](../verification/hybrid-scan/held-views.csv)。未测 Space Pro、玻璃或动态行人。 | 真机 2026-12-17 |
| **BUG-117** | 手柄轻扣漏笔 | 真机关闭系统射线写入后，短于旧保护期的扳机轻点无法落笔 | 原逻辑需持续按住 160 毫秒。缩短等待并为尚未发射的有效轻点在松开时补发，过滤 UI、失焦、换手与重复事件 | 分别轻扣、长按、按住划过窗口、连续扣动及模拟器鼠标，检查点数和撤销 | 代码复核发现，等待实际手柄复测 | 真机 2026-12-17 |
| **BUG-118** | 真机回归脚本误报 | 早期 probe 请求无效的 60 秒，精准射击用例实际仍为经典占地。休眠暂停也可能被误判成开局失败 | 只接受 30、90、180 秒。改用 30 秒，断言实际模式和得分，等待前台后显式继续倒计时，保留系统暂停 | 逐一核对配置日志、两种开局、占地涂色、命中得分、结束和恢复 | [初期真机](../verification/hmd-input/pre-hmd.log)、pre-emu、scan2 的模式名不可作为精准射击证据。[修正后真机](../verification/hmd-input/scan3-follow.log)及[模拟器](../verification/hmd-input/scan3-emu.log)已验两模式。 本轮独立 30 秒[真机对局](../verification/hmd-input/release7-rounds.log)，核对两局倒计时归零和返回创作。 2026-12-18 首个深度用例在休眠期没有采样，改按实际前台读数计数。[另一次中断](../verification/precision-scan/iris2-hmd.out)的仪器提示进程崩溃，但[设备退出原因](../verification/precision-scan/iris2-exit.txt)为另一个安装任务更新了应用。增加主包与测试包前后校验和结束码核对，中断数据不计通过。 2026-12-18 [未佩戴时](../verification/precision-scan/depth5-tools.log)多次前台间隔短于 120 毫秒检查周期。改为等待真实前台再执行动作，倒计时仍走正常帧驱动。未满足开局条件需标为阻塞。 2026-12-18 记录前台检查次数及实际按下次数。[快速轮](../verification/precision-scan/r2d-quick.log)占地 1 次 14 面，精准射击处于前台的三次检查均未取得靶面，实际发射 0 次。[完整轮](../verification/precision-scan/r2d-full.log)精准 1 发 1 中，占地倒计时在断续前台超时。两轮都保留失败结果。 | 真机 2026-12-17 |
| **BUG-119** | 褶皱处快速绘制断线 | 模拟卧室同一路径横扫窗帘，笔迹可撤销、重做，但可见色带有多处间断，区别于 BUG-028 的完全无笔迹 | 快速移动时采样有限，布褶遮挡、空隙及帧间位移的影响仍需区分。在每帧预算内沿视线重采样，禁止为连线穿过空处或画到后墙 | 固定卧室视角，80% 档，重放 1520 毫秒折线。比较撤销前后及重做后的颜色、覆盖列和最长空白。同速复测真窗帘，检查背面和墙 | [最初](../verification/hmd-input/ui/stroke.png)、[中间版](../verification/hmd-input/ui/stroke6.png)。二维相机可见颜色不能判定被布褶挡住的背面是否有墨。真机尚未沿实际布褶画线 2026-12-18 [快速首轮](../verification/precision-scan/ui/canvas1050b/result.json)最长空列 15、路径合格列 59.3%，[复测](../verification/precision-scan/ui/canvas1050c/result.json)为 4、97.7%。80% 档 1,520 毫秒可见色带最长空列 2。快速测试不稳定，未定位。 2026-12-18 新增 [ClothStrokeTest](../app/src/test/java/com/blankcanvas/spatial/ClothStrokeTest.kt) 合成对照。原版沿法线抬升会拉开布褶两边，近距离平行面也可能误接。改为沿落笔视线微抬，保留两侧实测点，平面合并短带并限制每帧采样。480 毫米路径分两段时投影中心线累计缺失由 48 降至 6 毫米，分 3、5、8 段分别为 9、3、1 毫米。50 毫米深度断层未再桥接。平布边缘查询 584 降至 244 次，中心查询 16 增至 48 次。合成检查不等同屏幕测量，原模拟器快速路径及佩戴实画待复测。 | 真机差异复核 2026-12-17 |
| **BUG-120** | 深度精扫无有效视角 | 头显未佩戴时短暂唤醒，有可读深度，但前台和定位中断导致采样数为零。早期日志完成也不代表融合成功 | 前台限定、连续帧验证和暂停后的严格静止复核。拒绝重帧和姿态突变，锁定时区分缺样、对不齐、无新增和实际融合，保留原画布 | 依次测无权限、空值、重帧、移位、停稳三帧、休眠再醒、锁定或取消。核对实际新增、投影误差、边界和笔迹撤销。未佩戴结果不代替佩戴验证 | [初次](../verification/precision-scan/depth3-flow.log)与[回退](../verification/precision-scan/depth4-flow.log)没有有效视角，后者在保留平面上验证了绘制和撤销。 [单帧诊断](../verification/precision-scan/depth4-hmd.log)直接建 34,392 面，不计入实际合并。 2026-12-18 [固定机位](../verification/precision-scan/r1-flow.log)仍无合格视角，保留了 3 个平面。同机可控双视角为合成输入，重建 10,496 面，不计作真房间融合。[另一轮](../verification/precision-scan/r1-depth.log)有 24 帧读数但没有同步姿态。单独标注传感器坐标测试，缺少定位不能更新画布。 2026-12-18 [真机精扫](../verification/precision-scan/r2-flow.log)9 次读数、6 次变化，可用视角 0，保留 4 块平面。另一次[单帧建模](../verification/precision-scan/r2-depth.log)35,096 面、88/99 射线命中，不计入世界坐标融合。[尺寸对照](../verification/precision-scan/r2c-scale.log)的 557,408 个内点全部符合双线性放大。 2026-12-18 佩戴后重新连接时进程仍在，主日志已滚动，Scan-Report 未找到完整锁定统计。此次是否实际融合未知。需区分采样不足、对齐失败和已有背景阻挡，最后一种见 BUG-116。 2026-12-18 [本次头显首测](../verification/scan-v3/v1-device-precision.log)已取得一个稳定视角并对齐，新增 0 面，不能据锁定完成认定精扫有效。新界面按侧移视角提示，ScanReport 在应用私有目录滚动保留最近八次数字摘要，含取景、校准、补面与回退状态。 2026-12-18 发现原侧移提示未限制最大间距，局部开头可能选到空处。DepthBursts 限制配对距离、拒绝无效目标，局部可保留原目标补拍。ScanQualityTest 覆盖只转头、间隔过远、空准星、补拍和过期，见[定向构建](../verification/scan-v3/build-v7.log)。 2026-12-18 候选包 c1df0301 的 [ScanQualityTest 与几何结果](../verification/scan-v3/README.md)覆盖补拍续接和分离预览、确认。头显未连接，按要求先交付安装包，待真实多位置验证。 最终 4d601672 [交付报告](../verification/scan-v3/README.md)区分合成 40 视角与真机单位置观测，实际横移采集率仍待测。 2026-12-18 [外部实拍回放](../verification/real-depth/capture.csv)三处连续运动轨迹在保留和剔除评分时间窗两种条件下均仅接收 4 / 2 / 0 个视角，均无横移配对。投影范围只能覆盖 6 个匹配分区，不能评价 PICO 全视场通过率。未以此代替佩戴真机移步、停稳和多视角复测。 2026-12-18 77c1fe07 新入口支持移动采样，停稳可刷新最近一帧并重试双目。WalkingScanTest 已核对暂停补采不重复计票、原地转头不解锁、行程超出 180 帧仍接收新区域及相机缓存擦除。三段离线行走轨迹保留 180、180、128 帧。静置唤醒和真机服务耗时待验。 2026-12-18 在 6.3.1 显示设置改为永不自动灭屏后[静止采到 1 个视角](../verification/hybrid-scan/device-wake.log)，移动融合另验。 | 深度精扫试验 2026-12-18 |
| **BUG-121** | 深度精扫系统版本检查 | 试验版在最低支持系统 API 26 上仍会走需要 API 27 的 SpatialML 接口，真机 API 36 未触发 | 精扫入口和服务加载前分别判断版本，将服务类同入口分开，低版本继续走标准扫描。扫描回调同步清理缩进 | 检查试验包 Lint 的 NewApi 和 SuspiciousIndentation，分别核实 API 26 和 27 以上的入口与回退 | [候选包检查](../verification/precision-scan/lint-release1.txt)有 14 条 NewApi 和 1 条缩进报错。未在 API 26 设备实际运行 2026-12-18 [试验版](../verification/precision-scan/lint-contour.txt)与[普通调试版](../verification/precision-scan/lint-debug.txt)均 0 错误，仍有 33、28 条警告。API 26 缺实机。 | 深度精扫试验 2026-12-18 |
| **BUG-122** | 随物笔迹离线回放无法编译 | 拾取拓扑增加跨锚点参数以后，Java 调用仍传两个参数，无法运行三房间回归 | [MotionReplay](../verification/moving-ink/MotionReplay.java) 对模拟数据显式传 false，与随物绑定的 Kotlin 默认值相同。沿用全部断言 | 用当前试验模块编译，重放卧室、客厅、博物馆，分别测原几何与每轴 ±3 毫米扰动，核对分配、点数与轨迹 | [原编译错误](../verification/precision-scan/motion-before.log)和[复测](../verification/precision-scan/motion.log)。40 个目标各 61 个姿态，两组共 4,880 次。真机跟随仍见 BUG-108 原编译输出有编码损坏，另附[旧调用的独立复现](../verification/precision-scan/motion-before-en.log)，缺少第三个布尔参数。 | 深度精扫试验 2026-12-18 |
| **BUG-123** | 人体标签阻断全屋精扫 | 任一处出现人体标签，其他位置即使有足够的深度观测也无法补面 | 旧版在整次扫描中只保留全局布尔量。改由 RealMeshSource 和 TransientExclusion 临时保留扩大后的粗略排除区，深度校准、补面和校正均跳过该区。位置未知或容量超限时继续停用补面。与 BUG-111 的人体变成可涂表面分开核验 | 两个分离目标只遮一个，验证该处不成面、另一个仍可重建。重复标签不能无限增长。加入无效位置再检查全局回退。实屋还要测试人员移动及起初的误识别 | [首轮真机](../verification/scan-v3/v1-device-precision.log)中精扫请求有效、canAdd=0，另有仅一个视角的限制。双目标合成和无效输入在 DepthVolumeTest 通过，尚未验证真人走动 2026-12-18 早期包[真机取景](../verification/scan-v3/v2-device-precision.log)有人体排除区时仍允许其他区域加入，但只有一个有效视角。交付包的 DepthVolumeTest 覆盖双物体和无效排除区，不作真人穿行验收。 | 扫描试验 2026-12-18 |
| **BUG-124** | 精扫操作栏静态检查 | 新增局部精扫控制栏后，Android Lint 报 SuspiciousIndentation，阻断构建验证 | BlankCanvasStage 的 ATTACHMENT_RETICLE 内精扫和组装分支与外层对齐，后续 motion 声明疑似受前一条提前返回语句控制。仅恢复内部缩进，不改显示条件 | 重跑 lintContour、lintDebug 和试验包构建，核对输出与模拟器测试版本 | [首次失败报告](../verification/scan-v3/lint-before-contour.txt)第 1035 行报错，已改正源文件，待完整复查 2026-12-18 已复查，交付包 4d601672 的[完整构建](../verification/scan-v3/build-release-final.log)通过。[试验版](../verification/scan-v3/lint-results-contour.txt)和[普通版](../verification/scan-v3/lint-results-debug.txt)均为 0 错误，分别保留 33 和 28 条警告。已核对两个变体各 306 项单元测试，无失败或跳过。 | 扫描试验 2026-12-18 |
| **BUG-125** | 双目测点输入类型 | StereoService 用 FLOAT32 传像素坐标，与 PICO 6.2.8 的 uvTo3DInCameraSpace 文档要求 INT32 不一致。尚未证实当前系统会拒绝 | 待核实 SDK 6.3.4 与设备端的数据约定，核对 Point2ArrayInitInfo 和共享缓冲区的写入类型 | 经用户授权后在头显检查中心点、边缘点的有效率及重投影误差，另测拒绝权限仍可深度扫描 | 2026-12-18 仅对照接口及代码，未改实现，待真机验证 2026-12-18 77c1fe07 已将 StereoService 的 Point2ArrayInitInfo 和坐标缓冲改为 INT32。新增 AI 模式走独立 rectifiedVSTAccess 路径，两种处理均需相机授权。已通过 Kotlin 构建、APK 权限和模型哈希检查，未验证头显上能否读到图像、矩阵及旧通道测点。 | 4d601672 |
| **BUG-126** | 快速擦除 | 同一面墙或画板上快速擦过一串笔迹，两个采样点之间的笔迹仍然留下 | 普通橡皮和画板橡皮只在离散落点擦除，未处理同一次拖动的连续轨迹 | EraserDragTest 的墙面、画板、跨开口和抬笔用例。真机快速拖动并撤销 | 2026-12-18 修改前墙面及画板用例均复现，尚未头显实测 SurfacePaintCanvas 以单趟线段距离检查替代重复逐点扫描，InkEditor 限定同画板或同一连续表面，通过多点射线排除开口。墙上快擦、画板、抬笔、离面、锁定及恢复测试通过。 3494db55 模拟器艺术画廊[五点折线](../verification/ux-1218/3494db55/canvas.json)预期的 432 列全部在路径 20 像素内，撤销清零，重做无像素差异。330 毫秒横擦[四个交点](../verification/ux-1218/3494db55/g-erased.png)都被擦过，13647 个青色像素剩 6745。按下位置错位时未触发，见 BUG-104。[再次重做](../verification/ux-1218/3494db55/g-redo-check.png)及[再撤销](../verification/ux-1218/3494db55/g-undo-check.png)分别与擦后、擦前掩码一致。切口仍有细碎残留，见 BUG-134。 975335f4 在 PICO 模拟器同一幅[画廊草稿](../verification/ux-1218/975335f4/before.png)复发。相同 330 毫秒横擦[首次](../verification/ux-1218/975335f4/g-erased.png)擦过四处，[第二次](../verification/ux-1218/975335f4/pass2.png)和[第三次](../verification/ux-1218/975335f4/pass3.png)均漏掉中段，改为 [930 毫秒](../verification/ux-1218/975335f4/pass4.png)恢复。每轮重新撤销到原图。[输入记录](../verification/ux-1218/975335f4/events.jsonl)仅为模拟器请求，未直接测到手柄逐帧三维位置。正在复核稀疏采样下的 45 厘米连线限制。 补充[逐次检查](../verification/ux-1218/975335f4/sweeps.json)点按前后四次横擦在四交点中心带分别剩 0、708、581、0 像素，撤销后青色掩码均复原。旧逻辑在 64 厘米连续墙面同样[漏擦](../verification/ux-1218/975335f4/sparseOld.log)。InkEditor 现对长间隔核实夹角、同一平面与可见路径，限长 1.25 米，空中仍保留 45 厘米限制。BlankCanvasCoordinator 仅在同一动作持续时回放系统合并的移动，释放临时橡皮后不补画。94 厘米、双向、1 至 18 段的 14 种采样组合和开口保护均纳入[352 项 JVM 检查](../verification/ux-1218/sparse/sparseFinal.log)。 5ca775c9 体验版 [38 组共 352 项测试](../verification/ux-1218/5ca775c9/checks.json)无跳过或失败，其中 17 项为 EraserDragTest。[离线回放](../verification/ux-1218/5ca775c9/GallerySweepCheck.kt)将 975335f4 截图的原始青色形状投至 gallery_studio.json 正面墙，尝试 3 种每像素距离、正反方向、均匀采样和 100 至 260 毫秒的模拟缺帧。[改前 Debug](../verification/ux-1218/5ca775c9/galleryPrev.log)在 138 组中 70 组有残留，[新版体验包对应类](../verification/ux-1218/5ca775c9/galleryNew.log)为 0，离中心线超过 5 厘米的抽检面积无变动。缺帧位置和相机参数为假设，未用头显传感器。 5ca775c9 PICO 模拟器在同一[原图](../verification/ux-1218/5ca775c9/before.png)连续擦除、撤销五次。[三次 330 毫秒、一次 930 毫秒、一次 175 毫秒](../verification/ux-1218/5ca775c9/sweeps.json)均未漏擦四个交点，各轮撤销与原图青色掩码零差异。[前四次掩码完全相同](../verification/ux-1218/5ca775c9/verified.json)，175 毫秒那次边缘相差 88 像素，未多出孤立碎片。[输入与对战日志](../verification/ux-1218/5ca775c9/session.log)可见合并移动已采纳。未测头显。 | 日常体验定向检查 |
| **BUG-127** | 擦除范围 | 空间笔迹贴近墙面时，擦除空间笔迹会同时擦掉墙上的画，反向也可能误擦 | eraseAt 仅过滤图层和画板编号，未区分同层的悬空与贴面笔迹 | EraserDragTest 在完全重叠的位置各画一笔，分别用空间和贴面橡皮擦除，核对剩余属性 | 2026-12-18 修改前单测应剩一笔，实为零。未做真机操作 InkEditor 统一普通与镜像橡皮路径，SurfacePaintCanvas 分开筛选空间笔迹、贴面、画板以及目标图层。完全重叠双向擦除用例通过。 | 日常体验定向检查 |
| **BUG-128** | 桌上物件轮廓与粘连 | 首版物件算法在两次白色鼠标取景中均没有输出。错时双目还会缩小部分物件边缘，准星中值有时落到鼠标后方的桌面。 | ItemScan 在多角度桌面参考上分离凸起，按低连接处分开键盘，保留原始深度支撑，初始失败时复核同帧附近的前景。 | 对比同批 TUM 白鼠标、银黑鼠标和手柄的投影，检查三段保留原朝向的录像。另测空桌、人形排除区和视角不足。 | 2026-12-18 离线开发样本中四段鼠标的平均轮廓交并比由 32.98% 到 70.04%。另三段原朝向从全未提取到 72.60%、67.94% 及 3 帧不足拒绝。仍存在轮廓短缺和初始对准偏差，未测头显。见 [交互回放](../verification/hybrid-scan/scan-review.html)。 2026-12-18 0e6b408f [真机局部模式](../verification/hybrid-scan/space-pro/README.md)在当前摆放下 0 个有效取景，中央近深度与俯角哪一项不足尚未定位。已核对取消后房间仍锁定，鼠标真机轮廓、描边与填色未测。 2026-12-18 真机 22:22 记录为局部补面 mode 3，7 视角，4 相连，1138 补面三角形，双目 0 帧，未采用。与用户反馈鼠标和算力盒漏建一致。f444291a 增设明确的 AI 扫桌上物件入口、取景计数和预览参与提示。桌面物件真实轮廓待本人复核。 12 月 18 日离线定向修复。桌面窄缝误连、扫过的邻件漏选和双目点遍历顺序会改变网格。新逻辑用原生顶面证据约束，并只计实际采用的独立顶点。113 组正反顺序一致，36 个公开片段的 14 个标注物件从 7 个匹配到 8 个。公开样例 P95 有轻微回退，斜放相邻物件仍仅 2/6 分开。未验用户的鼠标和算力盒。 12 月 19 日 00:45 体验版 395ebbf2，真人走动 USB 回传进入画布后独立桌面候选为 0。不能据此推断整屋网格的鼠标轮廓。两个公开完整 TUM 录像的桌面独立候选发现 7/7，用不同时间深度拟成的粗参考网格走完整追加路径 3/7。现有表面挡住候选和配准选择差异都会造成损失，不能据此归因这次真人体验。 | 77c1fe07 |
| **BUG-129** | 桌上物件四面共边 | 手柄两段离线回放出现两条和一条边分别连接四个三角面。初次平滑又使少数顶面翻向。 | ItemScan 为仅对角接触的格子分配独立顶点，限制轮廓每轴偏移不超过格长的 20%，上下接触边一起移动。 | TableReplay 对三角形有向边去重，要求每条无向边恰有两面相接、面积非零，且顶面朝上、底面朝下。 | 2026-12-18 两种输入方式共 14 份桌面网格均通过。额外原朝向片段的两份有效网格也通过，未做真机渲染和上色验收。 | 77c1fe07 |
| **BUG-130** | 虚拟房间未切换 | 从已锁定卧室切到练习或画廊，选项变了，画面、面积和恢复提示仍属于卧室。 | 新来源的 isScanning 初值为 false，先于清场和新几何被误判为完成。与 BUG-027 的物理来源回调不同。 | 卧室锁定后依次选择练习和画廊，核对批次、面积和恢复提示，再快速换房。 | 2026-12-18 模拟器 765a783c79fa 的 3904 进程，20:54:56、20:55:25 两次均锁回 35 块、22,885 顶点、124.2 平方米的卧室。 见[练习房间](../verification/ux-1218/765a783c/practice-stage.png)、[画廊](../verification/ux-1218/765a783c/gallery-space.png)及[房间日志](../verification/ux-1218/765a783c/guest-205627.log)。 改为收到 RoomReady 且完成全部房间数据处理后再锁定。3494db55 模拟器从[原卧室](../verification/ux-1218/3494db55/space-pre.png)切到[练习房间](../verification/ux-1218/3494db55/practice-stage.png)和[艺术画廊](../verification/ux-1218/3494db55/gallery-space.png)，分别显示 124.2、139.8 和 143.6 平方米。来回切换后[合批记录](../verification/ux-1218/3494db55/room.log)依次为 11、7、35 块，画廊草稿按房间恢复。无头显实测。 975335f4 模拟器从自动检测切到练习，在准备画布阶段再次切入[画廊](../verification/ux-1218/975335f4/gallery.png)，再回自动检测。[渲染顺序](../verification/ux-1218/975335f4/room.log)为 35、11、7、35，画廊可恢复对应草稿。 | 765a783c |
| **BUG-131** | 虚拟房间补扫 | 练习和画廊显示继续补扫，点击后可能清掉当前创作。 | 虚拟来源使用接口默认 resumeScan，重新调用 start 会发布 Cleared。 | 检查虚拟房间不提供补扫且误调不重载，真实来源保留正常补扫。 | 2026-12-18 模拟器复现入口，代码确认会清场，未用已有作品测试清场结果。 3494db55 模拟器[练习房间](../verification/ux-1218/3494db55/practice-stage.png)和[艺术画廊](../verification/ux-1218/3494db55/gallery-space.png)隐藏补扫及视线扫描模拟，保留重置房间和返回创作。VirtualRoomTest 覆盖补扫请求无清场事件，带笔迹切换显示[确认提示](../verification/ux-1218/3494db55/ask-practice.png)。 975335f4 模拟器[画廊](../verification/ux-1218/975335f4/gallery.png)未显示继续补扫，带笔迹切回自动检测先出现[确认卡](../verification/ux-1218/975335f4/confirm-auto.png)。 | 765a783c |
| **BUG-132** | 精扫数字记录漏读 | 电脑端读取 v3 摘要时忽略行走精扫和桌上物件，混合记录可能把旧扫描当作最近一次。 | [读取器](../scripts/pico_scan_stats.py)原只接受 0–3，改为按六种模式校验与输出，继续拒绝未知字段和非法编号。 | 回放 0–5、无效编号、预览与已确认混排，检查安装包不匹配时拒绝读取。 | 2026-12-18 用数字夹具复现 4、5 返回空，修复后[三项测试](../verification/hybrid-scan/test_headset_report.py)通过。真机启动时尚无扫描摘要，未用实拍验证。 | 77c1fe07 |
| **BUG-133** | 菜单前景遮挡 | 精准射击结算返回创作，重新打开对战并切到经典占地，右下方喷枪和准星盖住开始按钮。 | 工具箱和结算阻止了开火，持枪显示仍逐帧提交，具体遮挡随持枪位置变化。 | 在右手柄和双手输入下打开工具箱或成绩单并瞄准右下角，确认按钮可见，收起后画笔或瞄准恢复。 | 2026-12-18 PICO 模拟器 3494db55 复现[按钮文字被遮](../verification/ux-1218/3494db55/classic.png)。 3494db55 另在[调色面板](../verification/ux-1218/3494db55/g-color.png)复现。975335f4 在工具箱及结算页打开时同步隐藏两把枪和独立准星，跳过被菜单挡住的画布拾取，保留输入追踪及收起前的扫描状态。 975335f4 模拟器[调色](../verification/ux-1218/975335f4/color.png)、精准射击切回[经典占地](../verification/ux-1218/975335f4/classic.png)和[结算](../verification/ux-1218/975335f4/c-result.png)未见枪模或准星遮挡。未测头显。 5ca775c9 在[调色](../verification/ux-1218/5ca775c9/color.png)、[经典占地](../verification/ux-1218/5ca775c9/classic.png)、[精准射击](../verification/ux-1218/5ca775c9/precision.png)及两个结算页都没有再看到枪模盖住操作按钮。 | 空间工作室 |
| **BUG-134** | 擦除切口 | 快速横擦折线后，部分断口呈尖角，左边会残留一小块不相连的颜色。 | 按三角片中心和估算半径整片删去，笔尖圆片与相邻笔带的边界不重合。 | 在艺术画廊画 2.2 cm 电光青折线后横擦，核实四个交点的断口、孤立片和撤销重做。 | 2026-12-18 模拟器 3494db55 的[擦除前](../verification/ux-1218/3494db55/canvas/stroke-final.png)与[擦除后](../verification/ux-1218/3494db55/g-erased.png)。四处均贯通，断口有锯齿，区别于 BUG-126 的中途漏擦。 [原图分析](../verification/ux-1218/3494db55/erase.json)中，折线横擦后多出一个 92 像素的孤立色块。[旧版 JVM 用例](../verification/ux-1218/975335f4/cutTinyBefore.log)复现整条被删。975335f4 编辑器改为按移动路径裁切，保留原图层、笔迹标识、材质及透明度。空间不足时不丢弃无法保存的余段。[600 组倾斜平面](../verification/ux-1218/975335f4/CutShapeCheck.kt)的[电脑端结果](../verification/ux-1218/975335f4/finalSynthetic.log)无漏擦、翻面或重复裁切，面积相对理论值误差中位数 0.63%，最大 1.49%。这是几何算法检查。 975335f4 模拟器首次横擦后的[严格检查](../verification/ux-1218/975335f4/erase.json)保留五段，额外残片从 92 像素降至 0，撤销、重做青色掩码均零差异。严格检查仍未通过，删除区另有[边缘 2 像素](../verification/ux-1218/975335f4/boundary.json)被阈值分开。重复横擦漏中段另见 BUG-126。 [第二种测量](../verification/ux-1218/measure_sweeps.py)直接比较原始红通道的变化。首遍在 8、32、64、96 四档差值均为四个连续区域，128 档另有一像素。原始严格判据和失败记录未修改。 5ca775c9 [相同严格检查](../verification/ux-1218/5ca775c9/erase.json)通过。首次 330 毫秒横擦由 13647 个青色像素剩 8262 个，[四处断口、五段笔迹](../verification/ux-1218/5ca775c9/g-erased.png)，无额外残片。[撤销](../verification/ux-1218/5ca775c9/cut-undo.png)和[重做](../verification/ux-1218/5ca775c9/cut-redo.png)都与对应青色掩码完全一致。 | 空间工作室 |
| **BUG-135** | 系统渲染负载告警 | Space Pro 多次唤醒并打开设置时反复提示系统负载过高。 | 尚未定位。退出白界后仍有提示，暂无证据能单独归因于应用。 | 对比单开白界、并开设置与短时反复唤醒。 | 2026-12-18 系统 6.3.1 真机出现，重新打开设置并持续唤醒后已回到白界扫描页。 | 77c1fe07 |
| **BUG-136** | 高图层细擦 | 第三层用 4 mm 极细笔点画，再在同一位置用最细橡皮擦除，笔迹可能仍在。 | 画笔为防止重叠闪烁而沿法线向前偏移，原橡皮从真实接触点量距离，忽略层高。 | 逐层检查极细笔的原位擦除和跨层隔离，确认背面或更远平面不受影响。 | 2026-12-18 EraserDragTest 的第三层原位擦除用例在 3494db55 对应版本的 JVM 代码返回零。未在头显复现。 975335f4 区分当前画层与空中笔迹，仅给贴面和画板补偿向前的渲染偏移。极细笔原位擦除及不改动背后 3 厘米平面用例已通过。 | 空间工作室 |
| **BUG-137** | 双目首次取景与迟授权 | 双目已开启但计数停在零，授权弹窗耗时可能超过原有补拍时限。 | 头显两次冷启动都出现首对左右图完全相同。PicoStereoInput 清零后等 32 毫秒再读一次。DepthCapture 以启用时刻重开 8 秒补拍窗口，仍校验新深度、时延和位姿。 | 在近物前静置超过 8 秒后开启，检查单一视角只能贡献一票。移动、过期、失配及权限拒绝应回退。 | 2026-12-18 Space Pro 6.3.1 [试一](../verification/hybrid-scan/sensor-214513.log)与[试二](../verification/hybrid-scan/sensor-214653.log)首对相同、随后可读。旧包授权弹窗约 13 秒。当时近景也不足，不能单归因于超时。 修复包 0e6b408f [真机冷启动](../verification/hybrid-scan/sensor-215858.log)首次调用 131 ms 返回有效双目，迟授权用单测覆盖，未撤销已有权限。 | 77c1fe07 |
| **BUG-138** | 远景双目采集提示 | 瞄准远处时双目计数为 0，界面只提示侧移，用户无法判断是否读到图像。 | DepthBursts 在中央采样范围内要求至少 55 个近景点。DepthCapture 沿用相同判据提示靠近，保留原有对齐筛选。 | 远景应提示靠近，移向桌面应能采集。分别核对帧对、通过点与实际生成的网格。 | 2026-12-18 两次静置仅 31、30 个近景点，单独验证未通过对齐。移动后[实拍记录](../verification/hybrid-scan/hmd-17538.log)显示有双目点通过。 修复包 0e6b408f 在中央仅 11 个近景点时真机界面显示「双目需要近景 · 靠近到约一米再侧移」。 | 77c1fe07 |
| **BUG-139** | 双目标定与房间不一致 | 真机双目初检通过 3 对，已锁定房间中参与点却为 0。 | 原来先按默认 57.05/64 对齐，房间选用 57/57 时整层作废。ScanSession、WalkScan 先标定，StereoSolve 使用同一投影。保留错误投影拒绝，并记录最终体素采样时双目读取次数。 | 构造非默认 57/57 房间检查标定只用一次、读取次数大于零、错误投影拒绝。真机检查 walkLens、最后一次 walkVolume 及 applied=1 的 verifiedSites。 | 2026-12-18 [原版实拍](../verification/hybrid-scan/hmd-17538.log) 90 视角，6 对缓存，3 对通过单帧校验，锁定后 0 点。0e6b408f 两种构建的定向用例通过。 2026-12-18 [新包实拍](../verification/hybrid-scan/space-pro/README.md)保留 9 层，融合最终读取 2,057 次，锁定后 144,677 个有效候选点。此次实拍选用默认投影，非默认投影待同条件实拍。 2026-12-18 一次 180 视角中有 12 对双目，记录了 144677 个校验点，最终间距 55 毫米。不能用点数替代成网质量。电脑路径原先没有消费这些图像，现由头显先计算，再输出经过筛选的深度。未对实际房间做强制上传或电脑实测。 12 月 18 日深夜，头显上 7 对真实近景全部未校准。固定视角连续两次测得中心约 3.1 米，近处 11 个采样点不足 55，亦无可融合点。这两轮只用于诊断远景和冷启动，未测近景精度。 真机默认裁剪 384×288 固定机位仅覆盖原生深度域约 11%，三次 CFast 单独建面在共同视线重测差中位数 18/25 毫米。移动伪双目公开样例中，同视域深度和标定后纯 AI 在三者共同面上 20 毫米命中率 62.306% 和 41.363%。仍作为可选补测。 同帧全幅缩放 640×480 至 384×288，与中央裁剪相比，原生采样方向投影覆盖约 11.19%→30.33%。中央共同方向的原生复测分歧中位数 70→106 毫米，全幅平移达搜索边界。此远景单帧结果不作绝对精度。 12 月 19 日 00:45，B3110 体验版 395ebbf2 佩戴行走：180 个视角、12 对双目，推理 10 对，8 对有校准结果，4 对修正电脑输入 4704 个深度位置。有效深度 3235879 点，检查中位偏差 33 毫米、P95 为 77 毫米。电脑返回 84721 面，应用采用其中 63210 面，applied=1，独立真值未测。 | 77c1fe07 |
| **BUG-140** | 跨画板误擦 | 按住橡皮离开第一幅画板，到第二幅后再回到第一幅，两个落点之间原本没有经过的笔迹可能被擦掉。 | 切换到其他画板或失去画板命中时，编辑器仍保留上次落点。 | 在两幅画板中央各留一笔，按住橡皮从第一幅左侧经过第二幅再回第一幅右侧，核对两笔都在。然后只在第一幅连续横擦一次。 | 2026-12-18 对照 975335f4 的 JVM 代码，EraserDragTest 中两笔[实际只剩一笔](../verification/ux-1218/975335f4/sparseOld.log)。尚未在设备复现。 参考图挡在两落点之间但未收到中间事件时，42 厘米短擦在 JVM 上[也会误擦](../verification/ux-1218/sparse/shortGuardOld.log)。现于离板、切换画板和命中只读参考图时断开橡皮轨迹，插值段沿视线检测前景和其他画板。校验跨板再返回、长擦同板、短擦及长擦被前景遮挡、同层空中隔离均通过，见[单元测试](../verification/ux-1218/sparse/sparseFinal.log)。 | 日常体验定向检查 |
| **BUG-141** | 电脑重建后前景穿孔 | 无噪声平面简化后，15 条前景射线中 11 条穿过画板命中后墙 | 同一 9 视角合成输入，Open3D 原始提取和二次误差简化后分别命中 15/15，电脑脚本直接删除长边面后仅 4/15。1、3、8 毫米扰动样本均命中 15/15。 | MeasuredRoom 前景位于 1.65 米，检查中心 15 条射线、背墙、禁区、空洞、顶点和面数预算及头显回传；保留头显 0.30 米边长上限 | 2026-12-18 初次离线复现，原始 131789 面，简化至 89999，过滤后 89638。待修复及回归。 2026-12-18 在保留边长和面数上限的前提下，使用原始 TSDF 支持的中点拆分长三角形。试用包 f347f235 的 B3110 合成 9 视角经 USB 传输，电脑修复后两组前景均 15/15 命中，撤销、重做和清理检查通过。证据见 pc2repaired-exact.log、pc2repaired-jitter.log，待最终包复测。 1205e834 在 B3110 上复跑两组隔离合成采集，经 USB 导出、电脑重建、回传各 15/15 命中，试画、撤销、重做和文件清理通过。 12 月 19 日体验版 395ebbf2，B3110 经 USB 等待一次，3 毫米扰动的九视角合成样本回传，导入 85295 面，前景 15/15，试画、撤销、重做及清理通过。见 pc6-standby.log。 12 月 19 日 00:45，395ebbf2 经一次授权接受真实扫描，电脑用时 24.4 秒，最终 64960 面，回传成功，未独立判定桌边是否有孔。 | pc_rebuild.py 3264f278 |
| **BUG-142** | 海滨画室沙盘按钮失效 | 进入只读沙盘后，模拟右手柄可瞄准底栏，但缩放、左转、右转、复位及回到创作均未见响应，无法从可见按钮返回画室。 | 待定位。进入沙盘前同一手柄在空间菜单收到正常坐标，沙盘内底栏中央的按下和抬起均报 y=-2739。需检查沙盘碰撞体、面板命中和事件路由。 | 免扫描进入海滨画室，画一笔，开空间沙盘。逐个点按缩放、旋转、复位并核对画面，再点回到创作，检查原笔迹可继续编辑。另测备用退出及再次进入。 | 2026-12-18 PICO 模拟器 ecf811b8 复现。底栏五次命中中心区域均无可见变化，其中两次点击回到创作。上下边缘重试亦失败。复位在初始视角，效果无法独立判断。证据 `work/emulator/qa-ecf811b8/` 中的 diorama.png、mini.png、left.png、diorama-exit.png、exit-retry.png、edge-exit.png 和 panel-3697.log。待新包复测，头显未测。 补充核对 `comparison.json` 的 model_excluding_pointer 区域，去掉指针后从进入到各次点击的十张截图内容逐像素相同。Android 的 KEYCODE_BUTTON_B 使应用转到后台，未验证头显手柄 B 键。 2026-12-18 进入沙盘时移除房间碰撞体并增设上方退出。头显自动测试 atelier4 验证沙盘只读、退出后挂回碰撞体和笔迹完整。尚需系统指针点按测试。 12 月 18 日 23:38，模拟器 06dee265 定向通过缩放、旋转、复位、两个出口及退出后绘制和撤销。三笔存档在增画两笔后成功恢复。 | 海滨画室 ecf811b8 |
| **BUG-143** | 窗口展开后徒手无法继续创作 | 体验者反馈打开菜单和调色盘后无法用指枪朝画面喷涂。 | 原有门控在工具箱挂载时停掉整套徒手输入，色盘外的射线也被吞掉。已按当前任务、UI 命中、按下及释放重新分流。 | 创作时开菜单，移动至面板外向画布开火。分别用捏合、指枪点击色盘并移出。命中 UI 后不穿透，不在松开前自动续画，移到画布重新按可画。另测左右手和战斗暂停。 | 2026-12-18 用户实测 f347f235。f444291a 头显合成输入 atelier4.log 的 drawWithTray、drawWithWindow、noInkOnWindow、noInkOnKeyGrace 通过，待真人。 12 月 19 日 B3110 体验版 395ebbf2，atelier6.log 记录了色盘和窗口展开时朝画布落笔、指向窗口阻止落笔。自动输入，待真人验证。 | 试用 f347f235 |
| **BUG-144** | 行走重建后白模丢失轮廓 | 真实房间切回一体机后，表面仍在，轮廓却消失。 | 走动融合生成的三角网格缺乏独立边线，替换部分原网格时也会丢旧线。 | 同时检查行走、本机局部、桌面预览、PC 回传与旧面删减，留意平面内部是否出现三角线。 | 12 月 18 日 23 时 B3110 体验反馈，单次融合 52080 个新增面。待修复复测。 12 月 18 日定向 JVM 128 项和 1 项独立电脑导入通过。三份公开离线网格的轮廓边覆盖率为 4.06%～9.02%，未见非法索引或重复。 12 月 19 日 B3110 体验版 395ebbf2，lab6.log 中合成大平面、七视角房间、桌面一对物体的轮廓输出分别为 1380、3654、256 条。桌面 2/2 命中且间隙保持。真人走动重建后的线条完整性待复查。 有真实折线的行走精扫层不再叠加背面外扩壳，保留轮廓和折痕。局部独立物件和没有有效折线的整屋层仍走原路径。依据为离线几何投影，非佩戴观感验证。 | 体验版 f444291a |
| **BUG-145** | 桌面无支撑时仍长时间等待双目 | 已采集 60 视角和 7 对双目，计算 88.7 秒后没有新物体。 | 模型加载在桌面支撑检验之前，各对均未通过几何校验。具体失败点仍需实测。 | 观察无有效桌面时是否避免模型启动，有支撑时仍能用双目，允许用户中途跳过。 | 12 月 18 日 B3110 的 mode 5 记录，linked=0、verifiedSites=0。 体验包 1205e834 增加相同位姿、相同排除区域的深度预检。合成无桌面不再进入 AI，可用时若双目失效则沿用深度初稿，面和点与参考逐元素一致。 12 月 19 日 B3110 体验版 395ebbf2，lab6.log 的合成无桌面场景 43 毫秒，无模型调用。头显原位主视线约 3.1 米，未满足近景支撑，鼠标和算力盒未完成实物复验。 | 体验版 f444291a |
| **BUG-146** | 普通画笔偏浅 | 模拟器连续测试三种笔色，原色画室和白模上均偏浅。 | 颜料的 sRGB 分量直接交给线性顶点色，显示时再次编码。 | 对照相同画面里工具色、笔迹和保存后恢复的颜色，核对半透明混色。 | 12 月 18 日 06dee265 模拟器取色记录，待修复。 修正顶点上传边界，保留未绘制底色和存档色值。三色离线预测通道最大差 1 级，尚待新模拟器实测。 模拟器 2fd42fff 读取上版五笔作品，原色与白模取色均符合预测，三种不透明实色九通道平均偏差 32.67→0.22，最大 1 级。 | 06dee265 |
| **BUG-147** | 大片墙面合并后位置轻微偏移 | 大片同高顶点压缩后，平面整体偏移约 3.8 毫米。 | DepthIslands 合计 77280 个坐标时单精度误差累积。 | 常量深度大墙降面前后核对顶点坐标、轮廓与面数约束。 | 合成 -3.57 米平面测得 -3.5661995 米。 候选改为双精度累计后 5 项单测通过。 12 月 18 日试验，公开三房间同一批 218813 条留出射线，平坦区优先简化后，20 毫米内比例 56.549%→57.311%，P95 145.35→139.70 毫米。跳变边缘 22.293%→21.655%，低于总体，仍须检查。 | 12 月 18 日几何回放 |
| **BUG-148** | 首次进入两层文字重叠 | PICO 空间数据系统弹窗叠在白界欢迎卡上，说明文字、画室入口和按钮互相干扰。模拟器第一次点拒绝后弹窗仍在。 | 启动 Activity 时就在申请空间数据，独立空间欢迎窗也在渲染。改为扫描时按需请求，系统弹窗出现时收起欢迎卡与操作条。 | 全新安装无授权时直接开画室。另从首页发起扫描，确认只有一层授权说明。拒绝后仍能选画室，允许后使用真实空间。旧画作与已开画室不能被迟到的回调替换。 | 12 月 19 日签名版 cf0b9785 的隔离 PICO 模拟器，permission-stable.detail.png 和 after-deny.detail.png。第二次点拒绝后仍可进画室、选色、绘画。下一版待测。 | 参赛版 cf0b9785 |
| **BUG-149** | 冷启动后仅见房间 | 在头显未佩戴时远程开体验版，佩戴后只见房间，找不到菜单或采集栏。 | 尚未定位。与开场卡局部空白及展开后的独立工具窗口消失不同。此时系统网格持续更新，约 90 帧，未见深度采集开始。 | 比较佩戴前后启动、熄屏后恢复以及重新进入前台。确认上方采集引导和下方交互条均可见可点，手势和手柄都能重新找到扫描入口。 | 12 月 19 日 00:38，B3110 体验版 395ebbf2 用户反馈。确认未开始深度采集后按用户要求冷启动同包，进入行走精扫并完成 USB 回传。未确认重启之外的恢复机制。 | 体验版 395ebbf2 |
| **BUG-150** | 电脑重建散落小片 | 回传后已扫区域仍可见大量孤立或尖角相连的小三角，模型缺乏连贯表面。 | 按共边重算连通组，限小于等于 4 面、包围盒对角线 12 cm、面积 30 cm² 的开口组或两张完全重合的面，整组面积移除上限 1%。闭合小物、长条和原网格匹配均保护。 | 回放遮挡、重复面、小物与连片，检查画笔拾取和保留面积。 | 12 月 19 日离线回放一次经许可的最终画布，仅电脑层 63,210 面中的 552 面被筛除，单面组 228 → 5，面积变化 0.53%。非重扫，未证明几何精度达标。 | 1.0.2 候选 |
| **BUG-151** | 橡皮擦缺乏使用提示 | 体验者找不到橡皮擦的作用范围及退出方式。 | 原按钮未说明笔迹和底色区别。候选增加当前层与擦除笔迹的说明、半径和恢复上支笔。 | 画底色和两层笔迹，擦除一层后撤销，退出检查颜色和宽度。 | 已有离线状态测试，待实际操作。 | 1.0.2 候选 |
| **BUG-152** | 切换透明度后指尖无响应 | 体验者切换半透明后，指尖绘画无法继续。 | 窗口悬停和实际按下可能混淆。仅在真机分离两者，按下时保留防穿透。与用户原序列是否同因仍待核实。 | 依次调到 80%、55%、100%，复测指尖、指枪、手柄和按下拖出。 | 已做合成状态验证，未获佩戴复现。 | 1.0.2 候选 |
| **BUG-153** | 快速画线出现多余线段 | 模拟器按住拖动画帆船并重做后，可见请求轨迹之外的颜色。 | 首次松手后还有一次由底栏发出的拖动，尚未定位到产品或输入注入。 | 重放 UI 按下拖出、快速落笔、松开与撤销重做，区分单笔与第二次按下。 | 12 月 19 日 00:49 临时模拟器 c6568180。 已隔离复现从底栏持续按住拖出仍向画布传点的分支。增加整次按压归属和无空间坐标拦截，离线 19 个有效点保留，底栏动作接触从 2 次降到 0。仍需整包复测。 | 1.0.1 |
| **BUG-154** | Vibe Lab 自动打包失败 | 平台 Linux 读取 gradlew 的首行时把回车纳入解释器名称。 | 仓库内原为 CRLF，已修为 LF，并用 .gitattributes 固化和保留可执行位。 | 校验远端提交与 gradlew 索引，执行脚本再看平台实际构建。 | 12 月 19 日任务 29309 在执行 Gradle 前退出。本机 sh 已启动 Gradle 8.10.2，修复提交 df1bd23 已重提。 | 1.0.1 |
| **BUG-155** | 平台版无法单次等待 | Vibe Lab 标准发行包使用基础包名，原电脑工具仅允许本地签名包和体验包免抄编号。 | 增加明确的标准发行版选项，保留设备与时间限制，拒绝同包名调试程序或标记未知，跨三个包检查锁冲突。 | 无设备时使用模拟 USB 校验三包、真实 Windows 子进程、授权和撤销。实机还要检查发行包 package flags。 | 12 月 19 日 25 项电脑离线测试通过，未额外发起 USB 扫描。 | 1.0.2 工具 |
| **BUG-156** | 平台版缺少深度与电脑入口 | 首次提交 V1.0.1 的标准 Release 版本可用系统网格，但精扫入口依赖 contour 构建标记，无法打开行走、局部与电脑重建。 | 精扫改查 API、真实设备、空间权限与房间源。AI 双目仍限包含后端的构建，标准包不显示相机操作。 | 同时测标准、体验两种变体。检查无权限、模拟器、真机与不含模型的标准版。 | 12 月 19 日跨构建代码审查发现。首版在审，后续构建需独立核实。 核查指引页发现，标准版仍推荐未提供的双目相机选项。须按实际构建能力提示。 | 1.0.2 候选 |
| **BUG-157** | 精扫抽检口径与重建来源 | 电脑任务中断后不易理解最终是电脑还是本机结果。180 视角实际抽检 12 帧，但原报告只显示对齐视角 9。 | 新增抽检分母、融合视角、电脑实际采用与回退提示；未锚定的整屋在报告提示检查重影，电脑双目改变量用输入深度占比表达。 | 复核电脑成功、回退、未参与、弱对齐、采样少于 12 的情况。 | 真机日志与离线报告初查。数值为内部一致性，不表示模型精度。 电脑新增按当前进度分流的交互式向导。首次使用、待机、已出编号、版本、取消和校正选择与现有授权路径共用，含向导的 36 项离线测试通过。未再次读取真实房间。 | 1.0.2 候选 |
| **BUG-158** | 启动页名称不统一 | 应用图标已经显示零色空间，启动欢迎卡和部分系统权限提示仍显示旧工作名。 | 统一主标题、权限、工具箱、导入及使用指南。独立玩法仍沿用白界争锋。 | 检查中英文资源及模拟器无权限开场卡文字与截断。 | 标准包及本地包字符串检查，待新构建复测。 | 1.0.2 候选 |
| **BUG-159** | 长时间行走精扫复用深度或挤掉有效视角 | 180 帧窗口大于近期去重记录，旧深度数据可能和新位置绑定。满帧时原地歪头可能替换受保护的近景视角。 | 为保留帧维护独立摘要，二次核对内容，保护唯一平移对与孤立近景对，限满帧时过滤几乎原地的轻微侧歪。 | 超过 96 次读取后重投旧深度，测试刷新、清理、孤立近景、转头和真实平移。 | 独立 36 项测试原版 8 项失败，修订后通过。三间公开房间共 15 组回放投影逐字节一致。尚无证据表明用户真机有此异常。 | 1.0.2 候选 |
| **BUG-160** | 单件立体回放丢失动态笔迹 | 画布中能看到魔法笔刷动效，打开单件立体展览回放后只剩静态笔迹。 | 预览时画布动效隐藏，展品生成未带入对应锚点。正在验证稀疏锚点重放。 | 分别检查五类笔迹、半程回放、回放后、减弱动效、关闭展览和重开存档。 | 代码路径定位，待验证。 | 1.0.2 候选 |
| **BUG-161** | 扫描服务启动失败时仍提示环顾 | 房间和网格服务同时启动失败时扫描面板被隐藏，用户仍可能看到环顾提示，难以返回。 | 未启动与扫描中没有分开处理。 | 同时模拟两路失败，检查重试、画室和补扫返回原画。 | 代码审阅确认，独立修订中。未确认用户此前冷启动反馈是否同因。 | 1.0.2 候选 |
| **BUG-162** | 设置授权返回时重置会话 | 从系统设置完成授权后，处于补扫、预览或重建的未锁定会话可能被再次启动房间源而清空历史。 | 新增授权即启动的条件比首页显式请求更宽。 | 检查欢迎页与所有进行中状态。授权变化只允许启动用户刚请求的空闲会话。 | 代码路径定位，待测试。 | 1.0.2 候选 |
| **BUG-163** | 电脑重建工作目录异常 | 系统拒绝打开外部文件目录时，电脑重建可能在准备阶段抛出异常而无法退回本机。 | 取目录的操作早于保护范围。 | 拒绝目录访问时可改用本机，原画与权限保持不变。 | 代码路径定位，待测试。 | 1.0.2 候选 |
| **BUG-164** | 原地转头使局部精扫满额但不可重建 | 纯旋转可能占满局部精扫视角，未满足平移条件却提示继续侧移，采集已经停止。 | 保留数量达到上限和具备多视角条件混淆。 | 原地转头填满窗口，应提示重新取景，保留原画和相机选择权。 | 静态追踪到采集与提示条件不一致。 | 1.0.2 候选 |

---

2026-12-15 第 17 轮后体验审计使用既有构建的 Debug 类做[本地逻辑复现](../verification/experience-audit/ExperienceCheck.java)，覆盖 BUG-069 至 072 的状态机、填色、命中和预设编码。BUG-073 至 080 来自代码路径检查。未重新运行 PICO，也未对全部历史问题验收。关联 BUG-050 另需检查载入后没有编辑、仅对战再返回创作的场景，恢复画面时调用 applyTimelineCommit 会触发 queueDraft，需核对是否增加重复草稿。

[白界空间画室使用指南](STUDIO_GUIDE_ZH.md) · [四阶段本地复测](../verification/four-stages/REPORT.md)

[前次模拟器记录](../verification/pico-loop/REPORT.md) 的三局活动对战中位数为 15.8–17.5 FPS。[空间工作室复测](../verification/studio/REPORT.md) 采用 4096 MB 模拟器配置，最终 Debug 包一局中位数为 59.0 FPS，最低 4 秒窗口为 52.3 FPS。此前同进程第二局有一次短卡顿，仍需关注连续运行、冷启动与真机表现。

## 二、整体回归验收项

记录设备、运行场景、惯用手、画质档和包哈希。以下是验收目标，本版范围见[画室验证](../verification/studio-launch/REPORT.md)和[语义实测](../verification/semantic-quality/REPORT.md)。[早期四阶段报告](../verification/four-stages/REPORT.md)保留当时结果。需要真机的项应单独记录。

1. **构建与单元测试**　使用 JDK 17 运行 `.\gradlew.bat testDebugUnitTest assembleDebug assembleBenchmark lintDebug --no-daemon --max-workers=1`。检查失败数、跳过数、Lint 错误和警告。
2. **房间扫描**　环视卧室或自定义房间，核对扫描进度与轮廓。锁定后检查墙、地面、天花板、平顶、硬木、软织物、陶瓷金属和绿植的分区。补扫、清空重扫和切换房间都要核对之前的草稿。透视切换时留意底色、笔迹透明度与边缘。
3. **视觉与操作**　逐个切换潮汐蓝湾、雾隐竹林、星夜图鉴，再切回基础风格。确认墙面衔接、原有画作和明暗对比。色盘从底栏、腕边和菜单打开，移动和调节后复位。点按颜色、色轮、橡皮擦或其他界面时，后方墙面不应产生墨迹。核对菜单移出视野后召回、左右手切换、摇杆拨选和取消。
4. **创作**　贴面画线、空中画立体笔迹，混合模式靠近家具再移开。检验笔宽、吸管、防抖、不透明度、硬度、辅助线、锁面、直线、矩形、圆形、对称和三种印章。依次保存并重开三份笔刷预设。在三层分别绘制霓虹管、虹彩、星尘，检查隐藏层、锁层、局部擦除、复制、移动、旋转、缩放和删除。几何预览应与松手结果相符。
5. **撤销和保存**　快画、撤销、重做，核对折线与起止点。长按撤销并从历史中间节点继续编辑，切换版本后对照原画。检查满容量前的提醒、满容量后拒绝覆盖、擦除后复用和内存回收。确认自动保存已完成后结束测试进程，重启、锁定原房间并恢复。只查看同一草稿不应新增重复项。
6. **作品库**　检查搜索、缩略图、收藏、重命名、复制、删除确认。旋转、缩放、回放后退出预览，确认原画未变。检查 PNG 背景和 GLB 顶点色、透明度与尺度。用旧版文件、损坏文件和另一房间复测加载提示，检查未上色房间数据没有被导出。
7. **对战**　分别测试经典占地和精准射击，切换 30、90、180 秒，确认倒计时、精灵受击与击晕、首次增益、连续射击和长按防重复计分。暂停时计时与道具冻结，恢复后剩余时间一致。检查结算、提前结束、再来一局、每日挑战、成就和个人纪录。回到创作后对照原画。双设备分别验证错误房间码、准备、合作与对决、共同暂停、掉线和重连。
8. **性能和稳定性**　区分冷启动、再次启动和持续运行，记录扫描、锁定、连续绘画、色盘和对战期间的主机内存、帧间隔、回调耗时及 PICO 合成器帧率。检查 `AndroidRuntime`、应用无响应事件及 `dumpsys activity exit-info`。额外用头显核对双眼舒适度、抬腕、触感、追踪丢失后的恢复、长时间绘画和双设备联网。

## 三、按安装包记录阶段性全面评审

在项目根目录执行下列命令。第一行只检查问题编号与字段。开始阶段评审时用第二行为当前 APK 的 SHA-256 在本文件末尾添加空表。若已有同包记录，直接更新原表。部分复测只更新对应问题的历史进度。

```powershell
python scripts/check_regressions.py
$apk = "app/build/outputs/apk/benchmark/app-benchmark.apk"
python scripts/check_regressions.py --start $apk
python scripts/check_regressions.py --check $apk
```

逐行按上面的验收方法复核，结果填写「通过」「复发」「阻塞」或「未测」，写明本次测试环境、日期、证据路径或原因。历史结果不能复制为本次结论。新增编号也要补入当前评审。漏项、重复、缺证据、复发、阻塞或未测均不能宣告全量通过。脚本核对记录完整性，评审者仍需检查证据并执行第二节的整体回归。


### 评审包 63586dbce146cf934cddce96cb06229c3bc8eaac0b551ff05f1bcc8a309fcd80

第 26 轮为中间候选包，2026-12-15 在 PICO 模拟器 bedroom_day 右手、自动画质、4096 MB 复核。PID 4626。截图名对应 [studio26](../verification/studio-launch/studio26) 目录下同名 PNG，测试与日志位于 [studio-launch](../verification/studio-launch)，单测索引见 [test-cases-26.json](../verification/studio-launch/test-cases-26.json)。复发栏含本次首次确认的 BUG-089、090。两处在下一包修正。尚未完成的项目按此包实际覆盖记录。

| 编号 | 结果 | 本次证据或原因 |
|---|---|---|
| BUG-001 | 通过 | v26-before、v26-state 和 q26-start.log 记录 bedroom_day 的床、立灯与书架，共 35 块、22,666 顶点。 |
| BUG-002 | 通过 | v26-state 和 studio26/blank 显示细线轮廓、花瓶、枕头和灯具。 |
| BUG-003 | 通过 | welcome-menu、purple、lesson、saved 的界面和底栏在白模上有清晰边界。 |
| BUG-004 | 阻塞 | 菜单、房间、色盘及主动关闭后召回已实测。模拟器使用内嵌工具箱，独立窗口拖动须头显。 |
| BUG-005 | 阻塞 | q26-origin.log 的 OpenXR z 为 -0.25599998，safe55 可见叠加，尚未对垂直误差做标定。 |
| BUG-006 | 阻塞 | BlankCanvasCoreTest 的 ceilingFlip 及 RoomDecorationTest 的双绕序通过。窗帘背面需改变视点实测。 |
| BUG-007 | 通过 | width-set 选 4 mm，circle 的墙上轮廓保持细线，区域无扩散。 |
| BUG-008 | 阻塞 | surfaceConformingEdgeClampingPreventsOverhangAndWallPenetration 通过，侧面边缘仍需移步复核。 |
| BUG-009 | 阻塞 | gazeScanSimulator 与 360 度引导单测、卧室锁定及溶解已查。未覆盖完整转头追踪。 |
| BUG-010 | 阻塞 | q26-anr.log、stats26.json 的单次锁定无应用崩溃，未覆盖完整补扫及清空重扫。 |
| BUG-011 | 阻塞 | blank、white、ink 的墙面无多余三角线，头显视角待验。 |
| BUG-012 | 阻塞 | ScanPreviewTest 验证更新和移除无残留，真实拱门和花瓶后方须现场核对。 |
| BUG-013 | 阻塞 | safe55、fade80、opaque 稳态检查无矩形灰斑，锁定溶解过程未逐帧取证。 |
| BUG-014 | 通过 | color 展示语义分类快捷键，purple 展示独立空间色盘及全部按键。 |
| BUG-015 | 通过 | long90、zone90-1 至 14、after90 显示精灵、涂色、完整 90 秒与结算，无 ANR。 |
| BUG-016 | 阻塞 | 旧标准为 3 次绘制。现为 8 材质区合批，q26-start.log 可核对。对战帧率未稳定在 58–60。 |
| BUG-017 | 通过 | canvas-Q26.json 的首次笔迹撤销为零，原画区域无杂点。uiPointerIsolation 测试通过。 |
| BUG-018 | 阻塞 | 单测覆盖指针去重。此包的 295 ms 点击用于撤销，未单独截取 300 ms 落点。 |
| BUG-019 | 阻塞 | 单测和正面召回通过。转身后重新定位需真实追踪。 |
| BUG-020 | 阻塞 | 连续画线、两局涂色和松开见 canvas-Q26、zone90 和 rematch90。散弹、炸弹定点长按未逐项完成。 |
| BUG-021 | 阻塞 | undo-held、redo-held 检查圆角与短按布局。未做连续回退的实际长按。 |
| BUG-022 | 通过 | toy、gold、deck、ink 显示四基础风格及白模恢复，白墙保留原有作品。 |
| BUG-023 | 阻塞 | 多轮关开菜单无偏移。需补色盘展开时直接召回及异地召回。 |
| BUG-024 | 阻塞 | 扫描波水平面的几何逻辑已查，未拍到完整 360 度动画。 |
| BUG-025 | 阻塞 | undoingSemanticFillPreservesFineStrokeAndBranchColors 通过，但教学步骤还有多余动作，见 BUG-089。 |
| BUG-026 | 阻塞 | branchLimitPreservesExplicitAndAutomaticForks 单测验证两类分支超限后不丢节点和删后可再建。未在模拟器填满六条分支。 |
| BUG-027 | 通过 | scanSessionRejectsLateResultsAfterLockAndResume 及 ScanPreviewTest 覆盖旧会话、移除与乱序。卧室锁定后维持 35 块。真机密集回调另验。 |
| BUG-028 | 通过 | canvas-Q26.json 检查 432 列连续，6,959 → 0 → 6,959，断墙和 AI 插笔单测通过。 |
| BUG-029 | 阻塞 | after-two、only-u1 至 only-u4、only-r1 至 only-r4 的图形与底色可往返，尚缺清空和载入分支。 |
| BUG-030 | 通过 | restoredCellsRetainOwnershipAndDoNotDoubleCountRepainting 重涂、覆盖、旧存档面积均通过。 |
| BUG-031 | 通过 | battleLocksRulesAndCountsDownUntilActualFinish 和 MatchPlayTest 检查倒计时、眩晕、暂停及重开。 |
| BUG-032 | 阻塞 | v26-before 和 v26-state 覆盖有网格、锁定，未拍到空网格等待态。 |
| BUG-033 | 通过 | 4626 进程连续两次 90 秒，after90、rematch-review 为 6.01% 和 6.66%，对照 q26-anr.log。 |
| BUG-034 | 通过 | ArtworkSafetyTest 的 14,000 次采样、拒绝截断、擦除复用全部通过。 |
| BUG-035 | 阻塞 | WorkLibraryTest 六项及 v26-state 恢复入口已验证。本轮未实测恢复后再撤销。 |
| BUG-036 | 通过 | ArtworkSafetyTest 验证索引头、旧版、跨页、层覆盖恢复、分支内存回收与端点保留。 |
| BUG-037 | 通过 | canvas-Q26 1,050 ms 重放，stats26 首个输入窗口记录 20 次采样、16 批历史，音效峰值 545 微秒。 |
| BUG-038 | 通过 | bay、bamboo、stars、white 以同视角切换，原画保留。 |
| BUG-039 | 通过 | MatchPlayTest 的占比边界、长帧、暂停、双端最终分通过。DuoRoomTest 增测本机 TCP 尾包。 |
| BUG-040 | 通过 | lintDebug 无错误，q26-origin.log 与 canvas-Q26.json 记录坐标和落点。 |
| BUG-041 | 通过 | MatchPlayTest 检查旧涂层争夺、击晕后节奏、重开清除与暂停。 |
| BUG-042 | 阻塞 | 折线、撤销、重做及下一页预备单测通过，尚缺 GLB 深度对照。 |
| BUG-043 | 阻塞 | ArtworkSafetyTest 的壁画连接通过，bay 与 bamboo 的挂画主体延续背景，顶部仍可见一条细边。 |
| BUG-044 | 通过 | InkEditorTest 与 canvas-Q26.json ，中位误差 1.7 px，P90 为 7.6 px。 |
| BUG-045 | 阻塞 | InkEditorTest 校验远近两种原点，未在移动视角复测近距离星章。 |
| BUG-046 | 阻塞 | v26-host-before、stats26、merged26-pxr.log 记录空间初始化 20.62 秒，应用窗口中位 59.5，输入窗口中位 31.05，仍有长帧。 |
| BUG-047 | 未测 | 本包未操作图库导出。 |
| BUG-048 | 通过 | ScanPreviewTest 随机变更、跨页、顺序公平及 35 块卧室锁定通过。 |
| BUG-049 | 阻塞 | 4096 MB 模拟器无应用低内存退出，ArtworkSafetyTest 覆盖跨页回收。原 3072 MB 配置待测。 |
| BUG-050 | 阻塞 | WorkLibraryTest 确认只读载入不轮换草稿，未实测载入后仅对战的草稿目录。 |
| BUG-051 | 阻塞 | zone90-14 与 rematch-play 的加号完整。MatchPlayTest 验证缓冲，未捕获全部外观与首次时间。 |
| BUG-052 | 通过 | canvas-Q26 在固定路径无断列。InkEditorTest 验证历史采样及异常坐标。 |
| BUG-053 | 通过 | ArtworkSafetyTest 慢写、拒绝、重试、撤销替换均通过。after-two 的折线、圆与底色均保留。 |
| BUG-054 | 阻塞 | PaletteLayoutTest 覆盖宽限、慢帧。715 ms 实测单步，持续长按及移出还需复测。 |
| BUG-055 | 阻塞 | undo-held、redo-held、palette-tab、layer2、setup90 无方框。需补头显悬停、移出和作品卡全组合。 |
| BUG-056 | 阻塞 | RoomDecorationTest 检查座椅和花器。bedroom_day 的架上花器分色正常，需另一房间的实物椅子。 |
| BUG-057 | 阻塞 | 三套主题已拍，近距双眼及切换画质的清晰度待验，另见 BUG-090。 |
| BUG-058 | 阻塞 | mobile26.log 记录三组上下摆放，实测切白模。低顶和遮挡有单测，重扫、展厅及开关需补。 |
| BUG-059 | 阻塞 | inputs、comfort、g-welcome、shape-tools、history 的右手布局已查，左手和小视窗待验。 |
| BUG-060 | 阻塞 | wheel、purple 选色成功，空隙和工具有 PaletteLayoutTest 覆盖，待实际连续点选。 |
| BUG-061 | 未测 | 未轮换完六组色样。 |
| BUG-062 | 通过 | q26-start.log 记录停止 18.06 ms，队列 47.81 ms，分帧共 907.54 ms，20 次让出，最长一段 111.53 ms。 |
| BUG-063 | 阻塞 | 连续两局 90 秒各 14 条路径。输入窗口最长 168.80 ms，仍有短停顿，见 stats26、q26-round2-mem.txt。 |
| BUG-064 | 通过 | RoomDecorationTest 验证三套立体几何数据、净高和坐标，精简竹灯三角量小于精细版的 2/3。 |
| BUG-065 | 阻塞 | RoomDecorationTest 及 mobile26.log 验证挂点，三主题均有摆件。本包未实测开关。 |
| BUG-066 | 通过 | bay、bamboo、stars 中书架、花器、书和瓶身有独立色彩。近处椅子另见 BUG-056。 |
| BUG-067 | 通过 | canvas-Q26.json 移开光标后撤销 0，重做 6,959，准星外差异 0。 |
| BUG-068 | 阻塞 | 三主题开始应用后 8 秒内最大间隔分别为 211.72、115.48、80.62 ms。低内存及真机待验。 |
| BUG-069 | 通过 | probe.txt 两块间隔约 2 米的桌面同组和分组均只修改近端 16 点。isolatedObjectsWithOneSourceStaySeparate 及组填色单测通过。 |
| BUG-070 | 通过 | probe.txt 三种顶点次序的材质与射线均为 TABLE。faceSemanticsAndPickingUseSameVote 和 majorityLabelDoesNotDependOnFirstCorner 通过。 |
| BUG-071 | 通过 | probe.txt 从挑战退出再开简单普通局，challenge=null、challenges=0。StudioLaunchTest 与 MatchPlayTest 验证规则和单日奖励。 |
| BUG-072 | 阻塞 | probe.txt 记录橡皮与同色笔的编码不同。StudioLaunchTest 和 InkEditorTest 覆盖持久化、旧版兼容与工具恢复。尚未模拟器重启后用橡皮画过深色笔迹。 |
| BUG-073 | 阻塞 | SupplementalScanTest 验证保留已着色平面及新增网格，仍需实物房间的动态移除、重扫、重开对照。 |
| BUG-074 | 阻塞 | presetsAndWorksKeepLocksAndToolsAcrossBothFormats 新旧格式通过。设备重开三层组合待验。 |
| BUG-075 | 未测 | 付诸实现后，本包尚未执行跨主题载入往返。 |
| BUG-076 | 阻塞 | FineToolsTest 覆盖整组选区转面、法线与失败不落笔。TwoHandTest 验证旋转及重新握持。真实桌沿、双手和侧视贴合仍需头显。 |
| BUG-077 | 阻塞 | WorkLibraryTest 在异步延迟、过时回调、写失败、重试、后台突发修改全部通过。saved 显示作品已保存和时间。设备切后台另测。 |
| BUG-078 | 通过 | dailyDoesNotLeakIntoNormalStartAndBestIsPerRules 与 adaptivePaceStaysBoundedAndIsRankedSeparately 验证按时长、难度和动态规则计分。after90、rematch-review、t-result、p-result 显示分开记录。 |
| BUG-079 | 通过 | no-daily、back-pen 关闭对战菜单返回创作。练习暂停和结算可返回，待机双端由 DuoRoomTest 覆盖。 |
| BUG-080 | 阻塞 | 已检查跨作品载入时清理锁定面和对称轴。尚需真机用相同手位对比载入与同画撤销。 |
| BUG-081 | 阻塞 | 从设置重学，shape-tools、layers、saved、finish 验证步骤看得见，实操 10/10。首次进入及续学另验。 |
| BUG-082 | 未测 | 此包未重新放置画板。 |
| BUG-083 | 阻塞 | BoardExhibitTest、BoardTest、GallerySafetyTest 和 TimelapseTest 通过，未跑模拟器导出。 |
| BUG-084 | 阻塞 | StudioLaunchTest 已过。此包未在换色步骤暂停重启。 |
| BUG-085 | 阻塞 | CanvasComfortTest 床与沙发独立。fill 显示床铺已上色，color 两类分开，未逐个点击全类填色。 |
| BUG-086 | 未测 | 未测试画板前后的填色。 |
| BUG-087 | 阻塞 | CanvasComfortTest 验证三种比例的画板不相交、排列不修改笔迹。BoardTest 检查射线选板及坐标。本包未交互排列。 |
| BUG-088 | 阻塞 | p-result、p-report 显示 4 发命中、2 次靶心及秒数，深色房间和高速连击另验。 |
| BUG-089 | 复发 | history-late 可见 #3 床铺填色和 #4 同色笔迹，only-u1、only-u2 显示需撤销两步。 |
| BUG-090 | 复发 | 本包 prepareStyle 只检查主题与房间，纹理键缺少画质信息。静态确认，下一包定向复测。 |
| BUG-091 | 未测 | 此问题在第 27 轮后续复核时登记，第 26 轮未做该专项。 |
| BUG-092 | 未测 | 此问题在第 27 轮后续复核时登记，第 26 轮未做该专项。 |
| BUG-093 | 未测 | 此问题在第 27 轮后续复核时登记，第 26 轮未做该专项。 |
| BUG-094 | 未测 | 此问题在第 27 轮后续复核时登记，第 26 轮未做该专项。 |
| BUG-095 | 未测 | 此问题在第 27 轮后续复核时登记，第 26 轮未做该专项。 |
| BUG-096 | 未测 | 此问题在第 27 轮后续复核时登记，第 26 轮未做该专项。 |
| BUG-097 | 未测 | 后续审计确认，未在本包复测非均匀细分。 |
| BUG-098 | 未测 | 未在本包模拟微小位姿变化。 |
| BUG-099 | 未测 | 未在本包注入损坏网格。 |


### 评审包 9f1cd67c7a0e73edef410e9ade4f8c953cc7e9ab6f346a9c55183d36f4f29706

第 27 轮为语义专项前的候选包。2026-12-15 在 PICO 模拟器 bedroom_day 右手、4096 MB 复核，PID 4075。截图名对应 [studio27](../verification/studio-launch/studio27)，其余文件位于 [studio-launch](../verification/studio-launch)，见 [单测索引](../verification/studio-launch/test-cases-27.json) 和 [场景证据](../verification/studio-launch/evidence27.json)。个别脚本操作顺序偏离目标页，未将这些截图当成通过证据。 后续补查 091 至 095 时，用本包对应冻结的 Kotlin 实现和独立采集的模拟卧室回放。[语义证据](../verification/semantic-quality) 仅为离线重放，不代表头显准确率。复发栏含本轮新确认的行为。

| 编号 | 结果 | 本次证据或原因 |
|---|---|---|
| BUG-001 | 通过 | v27-before、v27-state 和 q27-intro.log 记录卧室、床、灯与书架，共 35 块、22,666 顶点。 |
| BUG-002 | 通过 | v27-state 和 studio27/blank 显示细线轮廓、花瓶、枕头和灯具。 |
| BUG-003 | 通过 | welcome-menu、purple-second、lesson、saved 的界面和底栏在白模上有清晰边界。 |
| BUG-004 | 阻塞 | 菜单、房间、色盘及主动关闭后召回已实测。模拟器使用内嵌工具箱，独立窗口拖动须头显。 |
| BUG-005 | 阻塞 | q27-origin.log 的 OpenXR z 为 -0.25599998，safe55 可见叠加，尚未对垂直误差做标定。 |
| BUG-006 | 阻塞 | BlankCanvasCoreTest 的 ceilingFlip 及 RoomDecorationTest 的双绕序通过。窗帘背面需改变视点实测。 |
| BUG-007 | 通过 | width-set 选 4 mm，circle 的墙上轮廓保持细线，区域无扩散。 |
| BUG-008 | 阻塞 | surfaceConformingEdgeClampingPreventsOverhangAndWallPenetration 通过，侧面边缘仍需移步复核。 |
| BUG-009 | 阻塞 | gazeScanSimulator 与 360 度引导单测、卧室锁定及溶解已查。未覆盖完整转头追踪。 |
| BUG-010 | 阻塞 | q27-anr.log、stats27.json 的单次锁定无应用崩溃，未覆盖完整补扫及清空重扫。 |
| BUG-011 | 阻塞 | blank、white、ink 的墙面无多余三角线，头显视角待验。 |
| BUG-012 | 阻塞 | ScanPreviewTest 验证更新和移除无残留，真实拱门和花瓶后方须现场核对。 |
| BUG-013 | 阻塞 | safe55、fade80、opaque 稳态检查无矩形灰斑，锁定溶解过程未逐帧取证。 |
| BUG-014 | 通过 | color、purple-second、wheel、tones1 至 tones6 检查填色键和独立色盘布局。 |
| BUG-015 | 通过 | long90、zone90-1 至 13、after90 与 rematch-review 显示两局完整倒计时及结算。q27-anr.log 没有应用 ANR。 |
| BUG-016 | 阻塞 | 现有 8 材质区合批，q27-intro.log 与 stats27 记录帧率。对战未稳定在 58–60。 |
| BUG-017 | 通过 | canvas-Q27.json 的首次笔迹撤销为零，原画区域无杂点。uiPointerIsolation 测试通过。 |
| BUG-018 | 阻塞 | 快速释放及重复输入的单测通过。未单独记录精确 300 ms 落点。 |
| BUG-019 | 阻塞 | 单测和正面召回通过。转身后重新定位需真实追踪。 |
| BUG-020 | 阻塞 | 连续画线、两局涂色和松开见 canvas-Q27、zone90 和 rematch90。散弹、炸弹定点长按未逐项完成。 |
| BUG-021 | 通过 | undo-held、redo-held、undo-released、longpress、back-empty 有短按及长按撤回至空白的取证。 |
| BUG-022 | 通过 | toy、gold、deck、ink 显示四基础风格及白模恢复，白墙保留原有作品。 |
| BUG-023 | 阻塞 | recall 和 wheel-main 覆盖同位置召回，异地跟随待实机。 |
| BUG-024 | 阻塞 | 扫描波水平面的几何逻辑已查，未拍到完整 360 度动画。 |
| BUG-025 | 通过 | history-clean 仅多一个床铺填色节点。evidence27 的床区紫色占比随撤销、重做为 100% → 0 → 100%。 |
| BUG-026 | 阻塞 | branchLimitPreservesExplicitAndAutomaticForks 单测验证两类分支超限后不丢节点和删后可再建。未在模拟器填满六条分支。 |
| BUG-027 | 通过 | scanSessionRejectsLateResultsAfterLockAndResume 及 ScanPreviewTest 覆盖旧会话、移除与乱序。卧室锁定后维持 35 块。真机密集回调另验。 |
| BUG-028 | 通过 | canvas-Q27 检查 432 列连续，7,011 → 0 → 7,011。断墙和 AI 插笔单测通过。 |
| BUG-029 | 阻塞 | only-u1 至 only-u3 与 only-r1 至 only-r3 顺次还原画面。未完整验证清空、载入与多分支。 |
| BUG-030 | 通过 | restoredCellsRetainOwnershipAndDoNotDoubleCountRepainting 重涂、覆盖、旧存档面积均通过。 |
| BUG-031 | 通过 | battleLocksRulesAndCountsDownUntilActualFinish 和 MatchPlayTest 检查倒计时、眩晕、暂停及重开。 |
| BUG-032 | 阻塞 | v27-before 和 v27-state 覆盖有网格、锁定，未拍到空网格等待态。 |
| BUG-033 | 阻塞 | PID 4075 的两局 90 秒可结算，见 after90、rematch-review。附加 30 秒动态局 q27-classic 出现 finished，但 t-result 拍到设置页，需确认窗口状态和输入时序。 |
| BUG-034 | 通过 | ArtworkSafetyTest 的 14,000 次采样、拒绝截断、擦除复用全部通过。 |
| BUG-035 | 阻塞 | WorkLibraryTest 六项及 v27-state 恢复入口已验证。本轮未实测恢复后再撤销。 |
| BUG-036 | 通过 | ArtworkSafetyTest 验证索引头、旧版、跨页、层覆盖恢复、分支内存回收与端点保留。 |
| BUG-037 | 阻塞 | canvas-Q27 连续通过，stats27 首个输入窗口 32 次采样、34 批历史、声音回调峰值 314 微秒，仍有 409 ms 帧间隔。 |
| BUG-038 | 通过 | bay、bamboo、stars、white 以同视角切换，原画保留。 |
| BUG-039 | 通过 | MatchPlayTest 的占比边界、长帧、暂停、双端最终分通过。DuoRoomTest 增测本机 TCP 尾包。 |
| BUG-040 | 通过 | lintDebug 无错误，q27-origin.log 与 canvas-Q27.json 记录坐标和落点。 |
| BUG-041 | 通过 | MatchPlayTest 检查旧涂层争夺、击晕后节奏、重开清除与暂停。 |
| BUG-042 | 阻塞 | 两次 GLB 一致。连续线及撤销跨页通过单测。缺少侧面几何与实际相机深度比对。 |
| BUG-043 | 阻塞 | ArtworkSafetyTest 的壁画连接通过，bay 与 bamboo 的挂画主体延续背景，顶部仍可见一条细边。 |
| BUG-044 | 通过 | InkEditorTest 与 canvas-Q27，432 列全可见，中位误差 1.1 px，P90 为 3.1 px。 |
| BUG-045 | 阻塞 | InkEditorTest 校验远近两种原点，未在移动视角复测近距离星章。 |
| BUG-046 | 阻塞 | startup spatialMs=4144，stats27 应用回调窗口中位 59.8，运行时中位 54。加载和主题切换存在长帧。 |
| BUG-047 | 阻塞 | exports27/validated.json 可见 PNG 有效像素和 GLB 3,771 面，文件复核通过。未在系统相册检查自动索引。 |
| BUG-048 | 通过 | ScanPreviewTest 随机变更、跨页、顺序公平及 35 块卧室锁定通过。 |
| BUG-049 | 阻塞 | 4096 MB 模拟器无应用低内存退出，ArtworkSafetyTest 覆盖跨页回收。原 3072 MB 配置待测。 |
| BUG-050 | 阻塞 | WorkLibraryTest 确认只读载入不轮换草稿，未实测载入后仅对战的草稿目录。 |
| BUG-051 | 阻塞 | zone90-13 与 rematch-play 覆盖后段，MatchPlayTest 验证等待时间。未捕获全部外观与首次时间。 |
| BUG-052 | 通过 | canvas-Q27 在固定路径无断列。InkEditorTest 验证历史采样及异常坐标。 |
| BUG-053 | 通过 | ArtworkSafetyTest 慢写、拒绝、重试、撤销替换均通过。after-two 的折线、圆与底色均保留。 |
| BUG-054 | 阻塞 | PaletteLayoutTest、press 和 longpress 覆盖慢帧、短按、长按。未完成全部移出再入情形。 |
| BUG-055 | 阻塞 | undo-held、redo-held、palette-tab、layer2、setup90 无方框。需补头显悬停、移出和作品卡全组合。 |
| BUG-056 | 阻塞 | RoomDecorationTest 检查座椅和花器。bedroom_day 的架上花器分色正常，需另一房间的实物椅子。 |
| BUG-057 | 阻塞 | quality、bamboo-light、bamboo-rich、bay、bamboo、stars 复核清晰度切换。头显近看待测。 |
| BUG-058 | 阻塞 | evidence27 的 mobile 有上下摆件和精简、精细、关闭，hanging-off、hanging-on、exhibit 可见。待补扫验证。 |
| BUG-059 | 阻塞 | inputs、comfort、g-welcome、shape-tools、history 的右手布局已查，左手和小视窗待验。 |
| BUG-060 | 阻塞 | run-one 的 427 ms 选色未进下一步，purple-second 延长后成功。后续 wheel 和轮换可用。需进一步区分模拟器与应用漏点。 |
| BUG-061 | 通过 | tones1 至 tones6、wheel-again 和 wheel-main 依次检查六套色样与主盘返回。 |
| BUG-062 | 通过 | evidence27/lock 记录停止 5.75 ms，排空 9.49 ms，分帧组装 450.54 ms，18 次让出，最长一段 42.75 ms。 |
| BUG-063 | 阻塞 | 两次连续 90 秒及 30 秒附加测试，stats27 及 q27-round2-mem 可查，仍有短停顿。 |
| BUG-064 | 通过 | RoomDecorationTest 验证三套立体几何数据、净高和坐标，精简竹灯三角量小于精细版的 2/3。 |
| BUG-065 | 阻塞 | RoomDecorationTest 与 evidence27/mobile 验证挂点。模拟器拍到挂饰开关和三套摆件，低顶遮挡需头显。 |
| BUG-066 | 通过 | bay、bamboo、stars 中书架、花器、书和瓶身有独立色彩。近处椅子另见 BUG-056。 |
| BUG-067 | 通过 | canvas-Q27 撤销 0 像素，重做 7,011 像素，准星外差异 0。 |
| BUG-068 | 阻塞 | evidence27/themes 阶段整体最大间隔 1,187.77 ms。该范围包括切页，不能归因为单个纹理。首套竹灯轻量安装 174.3 ms。 |
| BUG-069 | 通过 | probe-27.txt 两块间隔约 2 米的桌面同组和分组均只修改近端 16 点。isolatedObjectsWithOneSourceStaySeparate 及组填色单测通过。 |
| BUG-070 | 通过 | probe-27.txt 三种顶点次序的材质与射线均为 TABLE。faceSemanticsAndPickingUseSameVote 和 majorityLabelDoesNotDependOnFirstCorner 通过。 |
| BUG-071 | 通过 | probe-27.txt 从挑战退出再开简单普通局，challenge=null、challenges=0。StudioLaunchTest 与 MatchPlayTest 验证规则和单日奖励。 |
| BUG-072 | 阻塞 | probe-27.txt 记录橡皮与同色笔的编码不同。StudioLaunchTest 和 InkEditorTest 覆盖持久化、旧版兼容与工具恢复。尚未模拟器重启后用橡皮画过深色笔迹。 |
| BUG-073 | 阻塞 | SupplementalScanTest 验证保留已着色平面及新增网格，仍需实物房间的动态移除、重扫、重开对照。 |
| BUG-074 | 阻塞 | presetsAndWorksKeepLocksAndToolsAcrossBothFormats 新旧格式通过。设备重开三层组合待验。 |
| BUG-075 | 未测 | 付诸实现后，本包尚未执行跨主题载入往返。 |
| BUG-076 | 阻塞 | FineToolsTest 覆盖整组选区转面、法线与失败不落笔。TwoHandTest 验证旋转及重新握持。真实桌沿、双手和侧视贴合仍需头显。 |
| BUG-077 | 阻塞 | WorkLibraryTest 在异步延迟、过时回调、写失败、重试、后台突发修改全部通过。saved 显示作品已保存和时间。设备切后台另测。 |
| BUG-078 | 阻塞 | 按时长、难度、动态规则计分的单测通过，两次 90 秒结束显示记录。30 秒精确比赛页面受先前操作影响，未验证本包的结算对比。 |
| BUG-079 | 阻塞 | no-daily、back-pen 关闭对战菜单返回创作，practice-return 从练习返回。普通局暂停需补证。 |
| BUG-080 | 阻塞 | 已检查跨作品载入时清理锁定面和对称轴。尚需真机用相同手位对比载入与同画撤销。 |
| BUG-081 | 阻塞 | 从设置重学，shape-tools、layers、saved、finish 验证步骤看得见，实操 10/10。首次进入及续学另验。 |
| BUG-082 | 未测 | 此包未重新放置画板。 |
| BUG-083 | 阻塞 | BoardExhibitTest、BoardTest、GallerySafetyTest 和 TimelapseTest 通过。exports27 校验 PNG、GLB、GIF 与 BCP，read-import 有重导入，独立画板图像需补测。 |
| BUG-084 | 阻塞 | StudioLaunchTest 已过。此包未在换色步骤暂停重启。 |
| BUG-085 | 阻塞 | CanvasComfortTest 床与沙发独立。fill 显示床铺已上色，color 两类分开，未逐个点击全类填色。 |
| BUG-086 | 未测 | 未测试画板前后的填色。 |
| BUG-087 | 阻塞 | CanvasComfortTest 验证三种比例的画板不相交、排列不修改笔迹。BoardTest 检查射线选板及坐标。本包未交互排列。 |
| BUG-088 | 阻塞 | p-report 检查练习统计。p-result 非预期页面，无法作为正式赛反馈证据。 |
| BUG-089 | 通过 | 884 ms 长按后 history-clean 共 4 个节点含起点，undo-released 单次去除紫色，redo-released 恢复。见 evidence27/bedVioletPct。 |
| BUG-090 | 通过 | bamboo-light 至 bamboo-rich 及 q27-quality.log 的 8.39 MB 墙面与 4.19 MB 软包上传，画质切换创建对应纹理。 |
| BUG-091 | 复发 | BoundaryAudit-27 的混合面、共点及整类案例有 5 个半涂目标面，外侧也有着色。 |
| BUG-092 | 复发 | BedroomReplay-27 的 back-wall 多染 772 面，BoundaryAudit 的正交墙角、接缝与平行薄板异常。 |
| BUG-093 | 复发 | BoundaryAudit-27 复现门窗、壁灯、落地灯和中文名称丢失。实际卧室窗帘提示墙。 |
| BUG-094 | 复发 | 第 27 轮只有连通部件。按照 6 个整件目标复核，同一床组、落地灯和盆栽部件未合并。 |
| BUG-095 | 复发 | BedroomReplay-27 命中挂画返回 LAMP，天花板返回 WALL，两处盆栽为 OTHER。 |
| BUG-096 | 复发 | 23:23:40.343 打开结算，23:23:40.768 打开工具箱，t-last 至 t-result 之间没有自动操作指令。 |
| BUG-097 | 复发 | ImportAudit-27.txt 同一桌面仅涂到 6/21 个顶点。 |
| BUG-098 | 未测 | 以本版默认射线缓存容差计算了最大误差，未以实际手柄逐帧重现。 |
| BUG-099 | 未测 | 由法线和索引路径审查发现，未给本包注入损坏网格。 |


### 评审包 5494273e6ea009c7da597c146788b7a2587b82293be257385d75b5dec55171d3

本表按 `app-benchmark.apk` 的 SHA-256 识别版本。安装签名、测试日志和截图来自 [本轮验证](../verification/studio-launch/REPORT.md)。未注明路径的图片在 `verification/studio-launch/studio28/`，回放记录见[语义验证](../verification/semantic-quality/REPORT.md)。主流程为 PICO 模拟器 `bedroom_day`，进程 8603。本轮先按 4 GB 冷启动，空间运行时反复退出。改用 3 GB 后第一进程 8078 被系统回收，第二次进入画室。此轮发现输入问题，保留失败数据并停止后续场景测试，未测项见下表。

| 编号 | 结果 | 本次证据或原因 |
|---|---|---|
| BUG-001 | 通过 | v28-before、v28-state、q28-start.log 确认卧室 35 块、22,871 着色点，床、灯、窗帘和书架可见。 |
| BUG-002 | 通过 | v28-state、blank 视野内的灯柱、底座、花器和枕头有独立外轮廓。 |
| BUG-003 | 通过 | welcome-menu、wheel、lesson、saved、fill-color 和 fill-active3 检查了白模背景上的面板和底栏。 |
| BUG-004 | 阻塞 | 重开菜单、空间设置、调色和无战况条均已取证。使用内嵌式工具箱，外部窗口拖动需实机。 |
| BUG-005 | 阻塞 | q28-origin.log 位置 Z = -0.25599998。未重新标定垂直偏差。 |
| BUG-006 | 阻塞 | BlankCanvasCoreTest、RoomDecorationTest 的天花板与反绕序通过。未从背面喷窗帘。 |
| BUG-007 | 阻塞 | width-set 为 4 毫米，圆形动作有历史节点，低帧率下形状缺少清晰轮廓。 |
| BUG-008 | 阻塞 | 本版 surfaceConformingEdgeClampingPreventsOverhangAndWallPenetration 通过，需侧移查看贴面边缘。 |
| BUG-009 | 阻塞 | 锁定前可见 33% 进度和追踪提示，锁定后白模正常，未完整转头。 |
| BUG-010 | 阻塞 | 进程 8603 一次扫描锁定无应用异常日志，未覆盖补扫和重扫。首次冷启动被系统回收另见 BUG-049。 |
| BUG-011 | 阻塞 | 模拟器 blank 墙面无多余线框，未实机取证。 |
| BUG-012 | 阻塞 | ScanPreviewTest 通过，覆盖网格替换及移除。真机拱门、柜子和花瓶背后未取证。 |
| BUG-013 | 未测 | 未切换两档透视。 |
| BUG-014 | 通过 | fill-color、fill-ready 显示五类按钮和两种范围。wheel、purple 有色盘。 |
| BUG-015 | 未测 | 本轮发现输入问题后停止，未进入对战。 |
| BUG-016 | 复发 | 8 材质分区完成 35 块合批。应用中位 57.6 FPS，合成器中位只有 5 FPS，见 stats28。 |
| BUG-017 | 复发 | 最初 295 毫秒点击可撤销。教学后首次 715 毫秒按撤销时出现 nINPUT=5，check-press 时间线第 4 条笔迹在填色之后。 |
| BUG-018 | 阻塞 | 首次控件 295 毫秒点击成功，未单独测试 300 毫秒单点。 |
| BUG-019 | 阻塞 | 原位置重开菜单通过。转身后复现仍需追踪。 |
| BUG-020 | 阻塞 | 脚本完整长拖连续，但急转弯失真。未覆盖各笔刷长按。 |
| BUG-021 | 复发 | undo-held、redo-held 期间出现多余编辑，检查长按失效。短按的 after-step2 与 return-step3 能回退和恢复床面。 |
| BUG-022 | 未测 | 未循环四种基础风格。 |
| BUG-023 | 未测 | 未转身召回。 |
| BUG-024 | 阻塞 | 已查正面扫描，未覆盖 360 度。 |
| BUG-025 | 阻塞 | undoingSemanticFillPreservesFineStrokeAndBranchColors 通过。fill-assembled-undo 和 redo 保留挂画笔迹与前次底色，未完整退回起点。 |
| BUG-026 | 阻塞 | branchLimitPreservesExplicitAndAutomaticForks 通过。未在模拟器对作品执行创建六条分支后删除的流程。 |
| BUG-027 | 通过 | scanSessionRejectsLateResultsAfterLockAndResume、ScanPreviewTest 通过。锁定后 35 块保持不变。 |
| BUG-028 | 复发 | canvas-Q28.json 记录 5,525 → 0 → 5,525，主笔迹无断列，但 1,050 毫秒路径形状未通过。 |
| BUG-029 | 阻塞 | 时间线 step3 和 after-step2 可回退并恢复。未实际对战或清空载入。 |
| BUG-030 | 通过 | restoredCellsRetainOwnershipAndDoNotDoubleCountRepainting、exactTriangleAreaAndIncrementalOwnershipTransfer 均通过。三间房总面积与对照一致。 |
| BUG-031 | 通过 | battleLocksRulesAndCountsDownUntilActualFinish、MatchPlayTest 的计时、暂停、眩晕和重开均通过。 |
| BUG-032 | 阻塞 | v28-before、v28-state 覆盖有网格和锁定。启动最初等待态无截图。 |
| BUG-033 | 未测 | 未连续开局。 |
| BUG-034 | 通过 | ArtworkSafetyTest 的长会话及跨页、擦除、截断拒绝与历史内存上限测试通过。 |
| BUG-035 | 阻塞 | WorkLibraryTest 六项通过。v28-state 有恢复入口，未载入旧草稿。 |
| BUG-036 | 通过 | ArtworkSafetyTest 的二进制文件头、旧版载入、上下层、分支回收及保留两端均通过。 |
| BUG-037 | 复发 | 系统负载高，nINPUT=6 的采样窗最长帧间隔 684.505 毫秒，音效峰值 2,058 微秒。 |
| BUG-038 | 未测 | 本包未逐一验证三套主题。 |
| BUG-039 | 通过 | MatchPlayTest 的小面积胜负、卡顿计时、暂停和双方最终分数均通过。DuoRoomTest 为本机双端。 |
| BUG-040 | 阻塞 | Lint 无错误，实际落笔在挂画内，弯折轨迹有误差。 |
| BUG-041 | 通过 | MatchPlayTest 的占领变化、重复争夺、过度补发、重开与停顿测试通过。 |
| BUG-042 | 阻塞 | 取证了折线和撤销，未在本轮对比 GLB 深度。 |
| BUG-043 | 阻塞 | ArtworkSafetyTest 检查连续墙面和小物件，未逐个切主题。 |
| BUG-044 | 复发 | 同一折线没有断列，但转弯丢失，见 canvas-Q28.json。 |
| BUG-045 | 阻塞 | InkEditorTest 通过，空中星章未复测。 |
| BUG-046 | 复发 | PICO 4 GB 多次重启，3 GB 第一次启动被回收。第二次 spatialMs 22043，PICO 中位 5 FPS。 |
| BUG-047 | 未测 | 未执行预览及导出比对。 |
| BUG-048 | 通过 | ScanPreviewTest 四项通过，v28.log 和 q28-start.log 记录 35 块实际网格。 |
| BUG-049 | 复发 | 进程 8078 在 3 GB 模拟器完成首帧前退出，Android exit-info 报 LOW_MEMORY，第二次进程 8603 锁定成功。 |
| BUG-050 | 阻塞 | WorkLibraryTest 检查查看旧作、恢复记录与重试，未反复进入旧作。 |
| BUG-051 | 阻塞 | MatchPlayTest 验证增益环容量。本轮未运行对战。 |
| BUG-052 | 复发 | 只有 57.6% 的列误差在 20 像素内，5,525 个青色像素可完整撤销和恢复。 |
| BUG-053 | 阻塞 | ArtworkSafetyTest 的慢写、替换、错误恢复通过，未对战后比较。 |
| BUG-054 | 复发 | 首次 715 毫秒按撤销未成功移除床色且多出一条笔迹。 |
| BUG-055 | 阻塞 | undo-held、redo-held 外圈未见尖角，其他选中态未穷举。 |
| BUG-056 | 阻塞 | RoomDecorationTest 的花盆和座椅通过，三场景拾取单独核对，未做全套材质近景。 |
| BUG-057 | 未测 | 未近看切换三套主题。 |
| BUG-058 | 阻塞 | RoomDecorationTest 检查低顶、净空、遮挡，开关及重扫仍待验。 |
| BUG-059 | 阻塞 | 指南、空间设置与调色页已核查。未覆盖左手及窗口缩放。 |
| BUG-060 | 阻塞 | wheel 到 purple 成功，未逐一点击间隙。 |
| BUG-061 | 未测 | 未轮换六组色板。 |
| BUG-062 | 复发 | 锁定前后主机仅余约 112 MB。stopUs 189775、drainUs 623166、stagedUs 9788730，存在停顿。 |
| BUG-063 | 未测 | 本轮未进入对战。 |
| BUG-064 | 通过 | RoomDecorationTest 的三主题面数、实质纵深与低面数灯笼轮廓测试通过。 |
| BUG-065 | 阻塞 | RoomDecorationTest 验证挂点净空。开关未测。 |
| BUG-066 | 未测 | 未逐列比较三种主题。 |
| BUG-067 | 通过 | canvas-Q28.json 的 changed_outside_reticle=0，5,525 个像素恢复。形状另见 BUG-052。 |
| BUG-068 | 未测 | 未覆盖三主题冷、热切换。 |
| BUG-069 | 通过 | probe-28.txt 两桌同组及分组均只改变左桌 16 点。StudioLaunchTest 与 BlankCanvasCoreTest 验证独立、跨片和整类。 |
| BUG-070 | 阻塞 | probe-28.txt 三次轮换均返回 TABLE，StudioLaunchTest 和 SurfaceAnalysisTest 验证多数标签、预览与落色。真机实体通道未复测。 |
| BUG-071 | 阻塞 | probe-28.txt 挑战退出后普通局 challenge=null，EASY 未记挑战。StudioLaunchTest 和 MatchPlayTest 覆盖每日奖励。未跨日实玩。 |
| BUG-072 | 阻塞 | probe-28.txt 同色笔与橡皮序列化结果不同。StudioLaunchTest 通过，未从模拟器重启后调用橡皮预设。 |
| BUG-073 | 阻塞 | SupplementalScanTest 保留已知平面和新增表面，RoomIntegrity 验证旧色恢复。真实补扫替换与撤销未测。 |
| BUG-074 | 阻塞 | StudioLaunchTest 检查两种格式保留图层锁定与工具，ArtworkSafetyTest 检查旧格式。隐藏、锁定、切第三层的完整重开待测。 |
| BUG-075 | 未测 | 未跨主题载入再撤销。 |
| BUG-076 | 阻塞 | FineToolsTest 验证跨平面整体移动和法线，BoardTest 验证画板与墙面独立。未侧视复测桌沿和空中复制。 |
| BUG-077 | 阻塞 | saved 有保存标志，WorkLibraryTest 覆盖标志时序和重试。未实际注入慢盘。 |
| BUG-078 | 阻塞 | StudioLaunchTest 和 MatchReviewTest 验证分规则个人记录。本轮未打完两种局。 |
| BUG-079 | 未测 | 未测试从对战设置返回。 |
| BUG-080 | 阻塞 | InkEditorTest 有锁面、对称和工具切换验证。未在同室载入时同时设锁与轴。 |
| BUG-081 | 阻塞 | 从设置重学并完成 10/10，见 g-welcome、g-pens、g-ink、g-board、g-book、g-play、opening、lesson、saved 和 finish。首次安装及跳过待验。 |
| BUG-082 | 未测 | 未新增独立画板。 |
| BUG-083 | 阻塞 | BoardTest、BoardExhibitTest、TimelapseTest 通过。未运行手动多板导出。 |
| BUG-084 | 阻塞 | StudioLaunchTest 的暂停、恢复及跳过检查通过，未在第 5 步重启。 |
| BUG-085 | 阻塞 | CanvasComfortTest 区分床与沙发，fill-color 显示两类，fill 实际填床。未实际分别全涂。 |
| BUG-086 | 未测 | 未在家具前放画板复测。 |
| BUG-087 | 阻塞 | CanvasComfortTest 与 BoardTest 验证跨比例排列和前后选择，未现场实排。 |
| BUG-088 | 未测 | 未进入精准和练习。 |
| BUG-089 | 通过 | 教学后第 3 条为床铺填色，after-step2 与 return-step3 一次去色并重做。后续底栏发生的第 4 条笔迹发生于 03:21，见 BUG-017。 |
| BUG-090 | 未测 | 未单独切换精细档。 |
| BUG-091 | 通过 | BoundaryAudit-28 的 21 个分界样例均完整，无半面及越界。SurfaceAnalysisTest 和 BlankCanvasCoreTest 验证分色、两种存档、GLB、擦除与历史。 |
| BUG-092 | 通过 | BoundaryAudit-28 的接缝、平行薄面及拐角均通过。bedroom_day-28 的床后墙 21 面及地板各分片无漏面、越界。 |
| BUG-093 | 通过 | BoundaryAudit-28 中 25/25 SDK 和 39/39 名称通过，三间房整类上色检查 2,908,076 次无越界。 |
| BUG-094 | 阻塞 | 三景回放整件 42/42。fill-lamp-full、fill-pot-full、fill-bed-full、fill-assembled-undo 显示整件覆盖和分步撤回。未完整对照每个预览。 |
| BUG-095 | 通过 | 卧室命中 27/27、提示 15/15，客厅 23/23、博物馆 18/18。实际挂画、灯、枕头和架上独立摆件取证。旋转和小面板单测通过。 |
| BUG-096 | 阻塞 | StudioLaunchTest 验证结算界面排他。本轮未再开三局。 |
| BUG-097 | 通过 | ImportAudit-28 有效顶点 21/21，房间标识 0eed234ed7a3c0673abb02e0 保持一致。SurfaceAnalysisTest 检查细分后接缝与转角。 |
| BUG-098 | 复发 | 模拟器点灯罩后浅橙高亮位于其后墙面，模型偏移未反映真实光标射线。真机毫米级跨边界未测。 |
| BUG-099 | 通过 | SurfaceAnalysisTest 的 incompleteTriangles 和 unusedVertices 通过，museum_day-integrity-28 显示 1,183 个未引用点均无误涂。 |
| BUG-100 | 复发 | 两次从调色返回时连续点击都无 nINPUT。点底栏撤销后同一目标可立即落色。参见 q28-parts、q28-third-lamp、q28-bed-front、q28-part-retry。 |


### 评审包 37c4aba28f9003aa4a9ac7ef38224a2b3a7a96d4c0d2519210aeed372db06832

本表按 `app-benchmark.apk` 的 SHA-256 识别版本。安装签名、测试日志和截图来自 [本轮验证](../verification/studio-launch/REPORT.md)。未注明路径的图片在 `verification/studio-launch/studio30/`，回放记录见[语义验证](../verification/semantic-quality/REPORT.md)。主流程为 PICO 模拟器 `bedroom_day`，进程 5138。第 30 轮为语义和教程定向复测。176 项单元测试通过。PICO 开始时已经严重掉帧，语义边界可通过静止画面判定，不能据此验收实时帧率。

| 编号 | 结果 | 本次证据或原因 |
|---|---|---|
| BUG-001 | 通过 | room、lesson、fill-before 可见床、窗帘、书架、落地灯等。merged30 记录锁定 35 块、22,871 顶点。 |
| BUG-002 | 通过 | fill-before 和 only-u3 中可辨灯柱、底座、花盆与两个枕头，旁边画布干净。 |
| BUG-003 | 阻塞 | opening、wheel、inputs、layer2 及 allbed-colors 画面清晰，未逐项检查空间色盘。 |
| BUG-004 | 阻塞 | 关闭面板后底栏正常重开，教程设置和填色菜单可用。未复查所有窗口边界与拖动。 |
| BUG-005 | 阻塞 | 启动日志含 OpenXR 原点修正。未在安全透视下测量垂直误差。 |
| BUG-006 | 未测 | 未对天花板和窗帘褶皱逐面喷涂。 |
| BUG-007 | 未测 | 本次绘制教程折线，未把半径调到 4 毫米。 |
| BUG-008 | 阻塞 | 本版 surfaceConformingEdgeClampingPreventsOverhangAndWallPenetration 通过，需侧移查看贴面边缘。 |
| BUG-009 | 阻塞 | 加载和锁定成功，未转头遍历全部信标。 |
| BUG-010 | 阻塞 | stats30 与 q30-anr 无白界进程崩溃或 ANR。系统组件有超时。未重扫。 |
| BUG-011 | 阻塞 | 模拟器空白墙面全景见 only-u3，未用头显。 |
| BUG-012 | 阻塞 | ScanPreviewTest 通过，覆盖网格替换及移除。真机拱门、柜子和花瓶背后未取证。 |
| BUG-013 | 未测 | 未切换两种透视比例。 |
| BUG-014 | 阻塞 | wheel、allbed-colors 有当前调色页证据，未对照所有语义按钮。 |
| BUG-015 | 未测 | 本轮为语义专项，未实玩 90 秒对局。 |
| BUG-016 | 阻塞 | merged30 记录 35 块、8 区合批，锁定后回调中位 57.8，合成器中位 7 FPS。未实测绘制调用数。 |
| BUG-017 | 通过 | canvas-Q30 的 undo-final 中包括异位的 97 个青色像素在内全部清零，only-u3 回到空白。按钮误退另记 BUG-054。 |
| BUG-018 | 阻塞 | 灯罩、枕头和花盆的单击未见偏移的第二处填色。拖动出现异位点，未单测 300 毫秒的单点实画。 |
| BUG-019 | 未测 | 未转身召回菜单。 |
| BUG-020 | 未测 | 未对散弹和炸弹进行定点长按。 |
| BUG-021 | 阻塞 | undo-held 至 after-press 底栏未见移动，按住次数异常，见 BUG-054。 |
| BUG-022 | 未测 | 未完整切换所有主题。 |
| BUG-023 | 未测 | 未做色盘遮挡下的菜单召回。 |
| BUG-024 | 未测 | 未侧看扫描波环。 |
| BUG-025 | 通过 | BlankCanvasCoreTest 通过。allwall-room 填墙后 wall-back 恢复白墙、挂画、青色笔迹与紫色床品。only-u3 可回到空白。 |
| BUG-026 | 阻塞 | branchLimitPreservesExplicitAndAutomaticForks 通过。未在模拟器对作品执行创建六条分支后删除的流程。 |
| BUG-027 | 阻塞 | scanSessionRejectsLateResultsAfterLockAndResume 通过，首次锁定后分块数稳定。未覆盖补扫并取消。 |
| BUG-028 | 阻塞 | 有折线，4,944 个线区青色像素可撤销并重做。BlankCanvasCoreTest 覆盖断口。整条拖动精度未达标，见 BUG-052、101。 |
| BUG-029 | 未测 | 本轮未切换对局。 |
| BUG-030 | 通过 | BlankCanvasCoreTest 复测重复上色、存档恢复、三角面积和占领转换，三景 RoomIntegrity 的 2,908,076 次分类核对均符合。 |
| BUG-031 | 通过 | BlankCanvasCoreTest 验证开始后规则锁定、真实结束时刻。MatchPlayTest 验证计时、停顿、暂停、加速衰减与连击。 |
| BUG-032 | 阻塞 | 有房间后可开始教学，未覆盖无网格状态。 |
| BUG-033 | 未测 | 未做连续对局。 |
| BUG-034 | 通过 | ArtworkSafetyTest 的长会话及跨页、擦除、截断拒绝与历史内存上限测试通过。 |
| BUG-035 | 阻塞 | WorkLibraryTest 的重锁、写入失败、恢复和损坏检查通过。进房时选择稍后恢复，无重启恢复证据。 |
| BUG-036 | 通过 | ArtworkSafetyTest 的二进制文件头、旧版载入、上下层、分支回收及保留两端均通过。 |
| BUG-037 | 阻塞 | 同路径只记录 5 次输入和 1 次历史采样，声音最大 4.914 毫秒，最大帧间隔 874.813 毫秒。仍有输入停顿，未发现音效长时间阻塞。 |
| BUG-038 | 未测 | 未轮换三套主题。 |
| BUG-039 | 通过 | MatchPlayTest 的小面积胜负、卡顿计时、暂停和双方最终分数均通过。DuoRoomTest 为本机双端。 |
| BUG-040 | 通过 | lintDebug 无错误，模拟器左右部件填色与光标命中位置一致。首次拖线问题见 BUG-101。 |
| BUG-041 | 通过 | MatchPlayTest 的占领变化、重复争夺、过度补发、重开与停顿测试通过。 |
| BUG-042 | 阻塞 | 线区撤销重做零差异。未导出本次折线对照深度。 |
| BUG-043 | 阻塞 | ArtworkSafetyTest 的连续墙画与小件区分通过，未复查三种主题切换。 |
| BUG-044 | 阻塞 | InkEditorTest 的历史点检查和松手末段可见。起点和转折未完整复现。 |
| BUG-045 | 阻塞 | InkEditorTest 通过，未实测星章。 |
| BUG-046 | 复发 | 冷启动空间初始化 16,907 毫秒，应用最长回调间隔 4,910 毫秒，锁定后最长 2,396 毫秒。启动白界前 PICO 主界面已低帧，见 v30-home、host30-activity。 |
| BUG-047 | 未测 | 未生成本次 PNG 与 GLB 导出物。 |
| BUG-048 | 阻塞 | ScanPreviewTest 通过，房间 35 块锁定成功。合成器本身掉帧，无法单独确认扫描流畅度。 |
| BUG-049 | 阻塞 | 模拟器 4 GB 下进程 5138 保持 23 分 30 秒，已验证撤销重做。未强制内存回收和大规模跨页实画。 |
| BUG-050 | 阻塞 | WorkLibraryTest 的查看不覆盖与连写保留通过，未重复载入后另存。 |
| BUG-051 | 未测 | 未在模拟器拾取增益。 |
| BUG-052 | 复发 | PICO 1,050 毫秒折线可见 355/432 列，20 像素内仅 59.5%，未满足 90% 标准。InkEditorTest 通过。 |
| BUG-053 | 阻塞 | stats30 记录的 10 次笔迹提交中 0 次拒绝，最长 213,442 微秒。未对照战后原画和阻塞所属线程。 |
| BUG-054 | 复发 | 715 毫秒按住，撤销从 3 跳至 1。另一次约 310 毫秒从 6 到 4。见 undo-released、fill-back-6-settled 与 fwd-pot。 |
| BUG-055 | 阻塞 | 撤销和重做底栏可见进度及禁用态。未遍历队伍、作品卡和全部控件。 |
| BUG-056 | 阻塞 | RoomDecorationTest 和三景零件角色检查通过，未换房间目视材料。 |
| BUG-057 | 未测 | 未近看三套主题。 |
| BUG-058 | 未测 | 未走查吊饰、遮挡和重扫。 |
| BUG-059 | 阻塞 | 教程与填色面板可操作，未复测小视窗和左手。 |
| BUG-060 | 未测 | 未逐个点选空间色盘。 |
| BUG-061 | 未测 | 未轮换六组色样。 |
| BUG-062 | 阻塞 | stats30 锁定停止 58.810 毫秒，排空 318.840 毫秒，分段 3,397.635 毫秒。合成器停顿，未独立确认首个可操作帧。 |
| BUG-063 | 未测 | 未连打两局。 |
| BUG-064 | 通过 | RoomDecorationTest 的三主题面数、实质纵深与低面数灯笼轮廓测试通过。 |
| BUG-065 | 阻塞 | RoomDecorationTest 已执行。未逐一打开与收起场景吊饰。 |
| BUG-066 | 阻塞 | 三景 51 个无提示目标与 17 个角色提示正确，未逐类切换主题实拍。 |
| BUG-067 | 通过 | [扩区回放](../verification/studio-launch/expanded-Q30.json) 线区重做差异 0，同时正确检出区域外 97 像素，整次验收明确拒绝。旧第 27 轮复核仍通过。 |
| BUG-068 | 阻塞 | 有 tidal_bay 预热记录，未切换主题并对照头显。 |
| BUG-069 | 通过 | probe-30.txt 中两桌在同组和异组时都只改变左桌 16 点。StudioLaunchTest 复测同来源独立物体，BlankCanvasCoreTest 覆盖跨片及整类填色。 |
| BUG-070 | 阻塞 | probe-30.txt 三次轮换均返回 TABLE，StudioLaunchTest 和 SurfaceAnalysisTest 验证多数标签、预览与落色。真机实体通道未复测。 |
| BUG-071 | 阻塞 | probe-30.txt 挑战退出后普通局 challenge=null，EASY 未记挑战。StudioLaunchTest 和 MatchPlayTest 覆盖每日奖励。未跨日实玩。 |
| BUG-072 | 阻塞 | probe-30.txt 同色笔与橡皮序列化结果不同。StudioLaunchTest 通过，未从模拟器重启后调用橡皮预设。 |
| BUG-073 | 阻塞 | SupplementalScanTest 保留已知平面和新增表面，RoomIntegrity 验证旧色恢复。真实补扫替换与撤销未测。 |
| BUG-074 | 阻塞 | StudioLaunchTest 检查两种格式保留图层锁定与工具，ArtworkSafetyTest 检查旧格式。隐藏、锁定、切第三层的完整重开待测。 |
| BUG-075 | 未测 | 未在不同主题作品间载入和回退。 |
| BUG-076 | 阻塞 | FineToolsTest 验证跨平面整体移动和法线，BoardTest 验证画板与墙面独立。未侧视复测桌沿和空中复制。 |
| BUG-077 | 阻塞 | WorkLibraryTest 的重试和慢写通过，saved 与 finish 反映作品保存成功。未模拟后台中断。 |
| BUG-078 | 阻塞 | dailyDoesNotLeakIntoNormalStartAndBestIsPerRules 通过，未按多档时长实玩比较。 |
| BUG-079 | 未测 | 未打开对战设置。 |
| BUG-080 | 阻塞 | InkEditorTest 有锁面、对称和工具切换验证。未在同室载入时同时设锁与轴。 |
| BUG-081 | 阻塞 | 从设置进教学，检查 g-welcome、g-ink、g-pens、g-board、g-play、g-book、lesson 至 finish。未清除数据重测全新安装。 |
| BUG-082 | 阻塞 | BoardExhibitTest 和 BoardTest 通过，未在模拟器摆放照片与导出。 |
| BUG-083 | 阻塞 | BoardExhibitTest 正反面与缩放覆盖通过，未实测跨屋迁移。 |
| BUG-084 | 阻塞 | StudioLaunchTest 的暂停、续学、跳过和直接进入不丢进度通过。未重启复查换色步骤。 |
| BUG-085 | 通过 | allsofa-room 床铺未改，allbed-room 床铺和枕头一起改变，bed-back 恢复。三景语义回放同步验证 BED 与 SOFA。 |
| BUG-086 | 阻塞 | BoardTest 的最近可见纸面与独立墨迹通过，未在画板边缘实测选择及只读场景。 |
| BUG-087 | 阻塞 | BoardTest 已通过，未实测三板组。 |
| BUG-088 | 未测 | 未进入精准模式。 |
| BUG-089 | 通过 | 教程填床后历史仅 3 步，无第 4 步。only-u1 只余线，only-u2 空白，重做到 only-r2 时有线和圆，only-r3 恢复紫色床品。更早的多退另计 BUG-054。 |
| BUG-090 | 未测 | 未做三主题的冷热切档。 |
| BUG-091 | 通过 | BoundaryAudit-30 共 21 项，26 面完整，无半面及越界。SurfaceAnalysisTest 与 BlankCanvasCoreTest 验证擦除、历史、两种存档及 GLB 分色。 |
| BUG-092 | 通过 | BoundaryAudit-30 验证近邻接缝、平行薄面与转角。bedroom_day-30 的床后墙 21 面和全部地板分片无漏涂或越界。 |
| BUG-093 | 通过 | SurfaceAnalysisTest 和 ImportAudit 验证导入。allwall-room 对照 wall-back，灯、挂画、植物、床与帘均不随墙面变化，整类床铺可恢复。 |
| BUG-094 | 通过 | fill-pixels 的 20 组画面断言、床组整件撤销重做、两处花盆及灯罩灯杆对照通过。三景各角度 880 组范围无差异。SurfaceAnalysisTest 通过。 |
| BUG-095 | 阻塞 | 三景 68 个目标类别与来源、17 条提示和 51 条无额外提示符合预期。poses-30 的八组转向及平移一致。需在未经调试的真实房间复测。 |
| BUG-096 | 阻塞 | StudioLaunchTest 验证结算期间底栏归属，未打三局和静置。 |
| BUG-097 | 通过 | ImportAudit-30 有效顶点 21/21，房间标识 0eed234ed7a3c0673abb02e0 保持一致。SurfaceAnalysisTest 检查细分后接缝与转角。 |
| BUG-098 | 阻塞 | AimAudit-30 在 10 mm 间隔上逐 0.5 mm 做 1,920 次检测，480 次落空、1,440 次坐标类别和高亮落色正确。StudioLaunchTest 验证静止及丢失跟踪。未做实体手柄逐帧标定。 |
| BUG-099 | 通过 | SurfaceAnalysisTest 的损坏索引及未引用顶点用例通过。museum_day-integrity-30 中 1,183 个未引用点均无误涂。 |
| BUG-100 | 通过 | 关闭调色后第一次立即选中灯罩，切换整件并关闭后首击选中整灯，随后多次填色成功。fill-lamp-ok、fill-lamp-full、fill-bed-full。 |
| BUG-101 | 复发 | [折线复查](../verification/studio-launch/expanded-Q30.json) 发现 97 个意外青色像素，随线一起撤销重做。旧版第 27 和 28 轮相同区域均无杂点。 |


### 评审包 96be3e72946858397c9236d28631b7c52d846013ee9ef1d0a67537f29cc1ac3f

2026-12-16 本包以 [验签记录](../verification/studio-launch/verified-apks-37.json) 和 [219 项单元测试](../verification/studio-launch/test-cases-37.json) 为准。三间房的固定数据取自 PICO 模拟器。下文未写目录的几何回放文件在 [语义验证目录](../verification/semantic-quality/)，图片在 [本包画室截图目录](../verification/studio-launch/studio37/)。本机使用 JDK 17。没有佩戴头显。标为「未测」的项包含已执行部分，证据列注明剩余范围。 原包归档在 `app/build/check36/app37-benchmark.apk`。85 分钟模拟器记录见[交互校验](../verification/studio-launch/interaction-checks-37.txt)、[分段性能](../verification/studio-launch/evidence37.json)和[事件](../verification/studio-launch/q37-end-events.txt)。未把输入脚本发出的指令等同于功能成功。BUG-105 为本次新增，表中「复发」表示本包实际复现。

| 编号 | 结果 | 本次证据或原因 |
|---|---|---|
| BUG-001 | 通过 | 本包 origin 的卧室扫描、lock2 与 blank 的床架、立灯、窗帘、右侧书架一致。q37-intro.log 记录锁定 35 块。仅限模拟器。 |
| BUG-002 | 通过 | blank 和 white 同视角核对弧形灯杆、底座、两枕和花瓶轮廓，细杆可辨。未作真机安全判断。 |
| BUG-003 | 通过 | blank、color、tools、wheel-main、third-t-art 覆盖底栏、调色与工具、独立色盘及战况。边界、文字清楚。 |
| BUG-004 | 未测 | 开局前没有战况条。room、color、tools、recall 可见底部内容和菜单恢复。未操作旧版窗口拖动圆点。 |
| BUG-005 | 未测 | safe55 和 fade80 采集成功。未在本轮日志中确认原点数值和零像素垂直误差。 |
| BUG-006 | 未测 | BlankCanvasCoreTest 覆盖顶面法线翻转，SurfaceAnalysisTest 覆盖帘面、反绕和折角。未在头显或模拟器从正反面喷绘窗帘和天花板。 |
| BUG-007 | 通过 | tap-clear-view、thin-view 和 thin-ink.json 记录 4 毫米单点与拖线，空白墙小块内只见 3 和 725 个橙色像素，没有扩散涂满。 |
| BUG-008 | 未测 | surfaceConformingEdgeClampingPreventsOverhangAndWallPenetration 通过。未在实物边缘多视角量测悬空。 |
| BUG-009 | 未测 | 分片和注视渐进显示、扫描 360° 分区由 BlankCanvasCoreTest 覆盖。模拟器本次使用卧室默认视角，未转头完成整圈揭示。 |
| BUG-010 | 未测 | 锁定前后到退出，q37-end-events.txt 中本次 4267 进程没有 ANR 或崩溃。没有在这次进程中完整重扫。Board 警告见 BUG-105。 |
| BUG-011 | 阻塞 | SurfaceAnalysisTest 验证锐角、开边和标签冲突，三景原始及分片共 82,890 条边均与基线一致。缺少头显画面。 |
| BUG-012 | 阻塞 | ScanPreviewTest 覆盖跨页去除和随机替换。缺少实体设备的拱门、柜顶和花瓶上方复查。 |
| BUG-013 | 未测 | safe55 和 fade80 的床和墙没有异常灰色矩形。未逐帧检查锁定溶解过程。回到 100% 需要重试一次，见 BUG-104。 |
| BUG-014 | 通过 | color、panel-colors、allwall-label 逐项检查色轮、收藏、部件与整件以及四个类别的按钮，边界完整，手柄可能遮挡。 |
| BUG-015 | 通过 | 两次 90 秒均显示实时比分、玩家和精灵覆盖及结算，见 zone90-4、rematch90-3、after90-settled、rematch-review-settled。 |
| BUG-016 | 未测 | q37-intro.log 新版为 8 区 35 块，22,885 个顶点。锁定后回调中位 59.5，合成器不能稳定 58–60。原 3 次绘制不再是当前布局。 |
| BUG-017 | 通过 | canvas-Q37.json 核验一笔后撤回，目标区清空，光标外无新增点，重做逐像素还原。另有 only-u3、only-r1。 |
| BUG-018 | 通过 | tap-one 300 毫秒。tap-clear-view 只剩一个小点（3 个橙色像素），三次回退都能单独移除，InkEditorTest 覆盖首点过滤。 |
| BUG-019 | 未测 | 调出空间色盘后可以用菜单键召回到中央，见 wheel-again 和 recall，未转头把窗口完全移出视野再试。 |
| BUG-020 | 未测 | 画笔拖动、对局两轮各 11 次持续拖动及松手停笔已测。未逐一覆盖其他喷涂工具的拖动与定点长按。 |
| BUG-021 | 未测 | 715 毫秒只退一步，长按可退多步，松开后稳定。见 undo-held、repeat-undo-released。未量化所有按钮按压前后的坐标。 |
| BUG-022 | 未测 | bay、bamboo、stars、toy、gold、deck、ink 轮换，回白与初次白模的墙脚、帘、墙四块 RGB 一致。手动恢复 100% 成功。冷切停顿另见 BUG-068。 |
| BUG-023 | 通过 | wheel-again 后点底栏，recall 显示居中菜单并关闭色盘。no-spill 回画室后没有新落笔。 |
| BUG-024 | 未测 | 扫描分区和准备度单元测试通过。未完整录制两次扫描波及锁定波的高度、朝向。 |
| BUG-025 | 通过 | undoingSemanticFillPreservesFineStrokeAndBranchColors 通过。取教程外空墙，用橙点和 4 毫米细线代替青点，粉墙、线和点依次撤回重做。thin-ink.json 的 9 对区域 RGB 相同。另以青线做 3 步清零及恢复。 |
| BUG-026 | 未测 | 单测保护上限。history-end 已有六条，旧步骤新增会回退，但在画板页面没看到分支提示，后续触发 BUG-105。未删除任何旧分支。 |
| BUG-027 | 阻塞 | scanSessionRejectsLateResultsAfterLockAndResume 通过。无实体设备，未验证真机高频回调。 |
| BUG-028 | 通过 | canvas-Q37.json 的 1,050 毫秒折线 432 列可见，95.6% 在 20 像素内，撤销清空、重做恢复。InkEditorTest 覆盖中断。 |
| BUG-029 | 未测 | 两局和动态难度后 after-two、creative 保持三处教程编辑。未实际清空、载入后再退回。 |
| BUG-030 | 通过 | BlankCanvasCoreTest 校验精确面积、覆盖归属与恢复后重复涂色，未重复计算。 |
| BUG-031 | 通过 | battleLocksRulesAndCountsDownUntilActualFinish 与 MatchPlayTest 的倒计时、中断、连击测试通过。 |
| BUG-032 | 未测 | origin 扫描已到 33%，可见圆环、标题和锁定入口。没有单独留存首个网格到来前的画面。 |
| BUG-033 | 通过 | 两局连续开始、结束，结算分别为 6,300 和 6,076 个三角面，after90、rematch-review 和 q37-end-events.txt，系统事件 0。 |
| BUG-034 | 通过 | ArtworkSafetyTest 的长时采样、满页复用和回退测试通过，覆盖原始落点及删除点复用。 |
| BUG-035 | 未测 | WorkLibraryTest 通过重锁、慢写和损坏。模拟器可见恢复选择 lock2，保留旧作，本进程未重启恢复。 |
| BUG-036 | 通过 | ArtworkSafetyTest 校验历史共享页和预算释放。WorkLibraryTest、GallerySafetyTest、TimelapseTest 分别检查文件、图库迁移和回放。 |
| BUG-037 | 通过 | canvas-Q37.json 的 1,050 毫秒回放、撤销重做通过。canvas-Q37.log 记录 nINPUT 和音效耗时，仍存在宿主调度间隔，另见 BUG-046。 |
| BUG-038 | 通过 | bay、bamboo、stars、white 以相同位置拍摄天际、地面和吊饰。切换后保留折线、圆和被面颜色。缺面或透底另查。 |
| BUG-039 | 通过 | MatchPlayTest、MatchReviewTest 和 DuoRoomTest 验证显示精度、长帧结算和双方结果同步。双端为本机进程测试。 |
| BUG-040 | 通过 | lintDebug 无错误。床、器皿、灯罩和挂画落点与取色一致。canvas-Q37.json 另测轨迹。 |
| BUG-041 | 通过 | MatchPlayTest 校验争夺、暂停、命中后停留与重新开始，MatchReviewTest 校验所有权变化。 |
| BUG-042 | 未测 | 目标 432 列折线、撤销、重做与墨迹网格预备测试通过。两次 GLB 一致，未把导出笔迹深度逐一拟合回房间。 |
| BUG-043 | 通过 | ArtworkSafetyTest、RoomDecorationTest 检查表面方向和小件。bay、bamboo、stars 中同一墙面画面连续、器皿与枝叶有分色。 |
| BUG-044 | 通过 | InkEditorTest 通过。canvas-Q37.json 的折线未断，撤销后无残留，恢复后路径一致。 |
| BUG-045 | 未测 | InkEditorTest 核对近距离笔迹保持在模拟器光线并保持实际手柄原点。未在两种原点下手动盖章。 |
| BUG-046 | 未测 | stats37.json 启动 6,446 毫秒，合成器中位 16，锁定后应用回调中位 59.5。v37-host-play.txt 可用仅 271 MiB，卡顿归因仍待复核。 |
| BUG-047 | 通过 | exports37/validated.json 同一画作经预览和回放两次 GLB 完全相同，3,455 个三角面、166,596 字节，PNG 绘制 879,652 像素。另验 45 帧 GIF 和工程。 |
| BUG-048 | 通过 | ScanPreviewTest 通过随机替换、跨页、移除等检查。q37-intro.log 预览 5 页、26 次上传，锁定白模 35 块。 |
| BUG-049 | 未测 | 低可用内存下进程 4267 存活 85 分钟。包含绘画与撤销，无 ANR、崩溃事件。未刻意触发系统回收后再测。 |
| BUG-050 | 通过 | WorkLibraryTest 的草稿多次预览与恢复、错误写入、删除和复制隔离均通过。 |
| BUG-051 | 未测 | MatchPlayTest 检查所有增益外圈和首次出现对象。未将各增益首次出现的时间逐个和帧日志匹配。 |
| BUG-052 | 未测 | 1,050 毫秒折线 432/432，P90 偏差 9.9 像素。撤销和重做通过。未逐次比对异常坐标与历史时间。 |
| BUG-053 | 未测 | InkEditorTest 和 ArtworkSafetyTest 覆盖失败后恢复和写入排队。after-two、practice-return 保持画室三步结果。未在运行中强制 SDK 写入超时。 |
| BUG-054 | 未测 | 短按 715 毫秒撤销和重做各一步，按 1,390 毫秒退至只留青线，1,730 毫秒恢复圆和床品。interaction-checks-37.txt。未注入慢帧。 |
| BUG-055 | 未测 | PaletteLayoutTest 检查独立命中区、间距和遮挡。未逐项在两手复核全部悬停、按住和移出组合。 |
| BUG-056 | 未测 | RoomDecorationTest 覆盖密集座椅、花盆、瓶身及枝叶分色，三间房回放覆盖取名与范围。未在第二个房间近看实体彩色材质。 |
| BUG-057 | 未测 | 未在三套场景近距离逐个检查远景、船体、星轨与所有接缝。 |
| BUG-058 | 未测 | bamboo-light、hanging-off、bare、hanging-on 验证开关。低顶和遮挡有单测，未在挂件开启时逐个切换透视、布展和重扫。 |
| BUG-059 | 未测 | 未实测不同视窗大小和双手下的全页文字可读性。 |
| BUG-060 | 未测 | 色盘换色、空隙、关闭与召回后返回，full-opacity 青线、圆和床均恢复一致。未逐个试色盘内不同工具。 |
| BUG-061 | 未测 | 轮转 6 组，evidence37.json 的 palette 回调中位 58.2、最大间隔 126.244 毫秒，未逐次分离纹理上传。 |
| BUG-062 | 未测 | q37-intro.log 的停止、排队和组装记录为 38,825、298,904、2,603,020 微秒。没有分离碰撞和首个可操作帧。 |
| BUG-063 | 复发 | 两局各 11 段拖动，合成器与回调中位均约 11，最大间隔 304.295 和 199.990 毫秒。主机可用内存 271 MiB。见 evidence37.json 和 v37-host-play.txt。 |
| BUG-064 | 通过 | RoomDecorationTest 通过模型纵深、顶点及颜色缓冲、低档灯笼几何量断言。 |
| BUG-065 | 未测 | RoomDecorationTest 通过遮挡、空房、低顶和近墙测试。三景吊饰均可见，竹灯单独关开，其余两套未独立关开。 |
| BUG-066 | 通过 | 三套主题 bay、bamboo、stars 可辨书架各层与灯罩、灯杆和容器。fill-left-shelf 只改左侧器皿，邻件仍白。 |
| BUG-067 | 通过 | canvas-Q37.json 折线撤销、恢复一致。panel-left-parked 与 panel-right-parked 移开手柄后复核，消除了右枕头遮挡造成的误判。 |
| BUG-068 | 阻塞 | 本机可记录模拟器冷、热切换。无头显侧合成器对照，不能据此验收低内存时的实机帧率。 |
| BUG-069 | 通过 | selection-37.txt 的两张桌面间隔约 2 米。左右分别点部件和整件，每次各改变 16 个位置。切成 18 片后再检查 108 个角点，整类操作覆盖两张桌面。 |
| BUG-070 | 通过 | selection-37.txt 对椅、桌、桌的三种顺序逐次核验。射线和绘制面都归桌，材质为 FLAT_ROOF_TOP，预览可见且三个顶点全着色。 |
| BUG-071 | 未测 | StudioLaunchTest 验证挑战状态不串入普通开局、最佳成绩按规则分开。未跨自然日重玩。 |
| BUG-072 | 未测 | StudioLaunchTest 校验预设和存档的锁定与工具属性。未在模拟器保存两份同色预设后重新启动做对照。 |
| BUG-073 | 未测 | SupplementalScanTest 验证保留原平面地址并追加新面。未完整模拟平面移除和三维替代后连做撤销、重开。 |
| BUG-074 | 通过 | StudioLaunchTest 以两种格式保存图层和工具，InkEditorTest 和 FineToolsTest 验证层移动、显隐及锁定。旧版兼容由解码断言覆盖。 |
| BUG-075 | 未测 | 未完成蓝湾与星夜两件作品之间的交替载入和快速往返撤销。 |
| BUG-076 | 未测 | FineToolsTest 验证转面操作的原子性和贴合，InkEditorTest 验证选区复制旋转。未从侧面实测全部四种落点。 |
| BUG-077 | 未测 | WorkLibraryTest 覆盖失败重试、切后台连写、重新锁定以及只发布最新成功版本。未在模拟器注入磁盘故障。 |
| BUG-078 | 未测 | StudioLaunchTest 检查不同规则分开记录。未覆盖所有时长和难度下的个人最佳及全局展示。 |
| BUG-079 | 未测 | MatchReviewTest 和 DuoRoomTest 验证等待、暂停和结束状态。未在模拟器逐状态关闭面板。 |
| BUG-080 | 未测 | InkEditorTest 验证对称和锁面行为，缺少设轴后载入另一作品的交叉对照。 |
| BUG-081 | 未测 | 菜单重学从 guide 到 finish，包含色盘、笔迹、圆、填色和保存。未重置已有安装的首次引导标志。 |
| BUG-082 | 未测 | BoardExhibitTest 检查纸张正背面与方向，BoardTest 检查嵌图和墨迹编解码。未核对带方向照片的遮挡与导出。 |
| BUG-083 | 未测 | BoardExhibitTest、ExhibitTest、GallerySafetyTest 分别验证缩放、输出和迁移。未在模拟器进行空白彩纸、多板跨屋布展和回放的组合复测。 |
| BUG-084 | 未测 | tourRequiresActionsAndCanResumeAfterLockingAgain、enteringFreelyNeverDiscardsPausedLesson 通过。未在换色步骤跨进程复测。 |
| BUG-085 | 通过 | SurfaceAnalysisTest 覆盖床品和沙发，卧室分类与命中一致。allsofa-room 未给床新增颜色，allbed-room 进一步覆盖双枕和床品，bed-back 撤回。 |
| BUG-086 | 未测 | BoardTest 检查重叠笔刷裁剪、最近板命中和板移动后保留墙面笔迹。实体与只读参考图叠放的操作未测全。 |
| BUG-087 | 阻塞 | CanvasComfortTest、BoardTest 覆盖多幅画板，当前历史在六条分支中的旧步骤。添加画板受 BUG-105 阻断，不能用无画板的 pair-room 图判为通过。 |
| BUG-088 | 未测 | 精准对局与练习均命中 3 次，靶心各 1 次，190 分。p-result、p-report 及复盘通过。未换深色背景再验。 |
| BUG-089 | 通过 | only-u1 至 only-u3、only-r1 至 only-r3 核验折线、圆、被面三步。多次填色后 fill-back-8 回到三步原画，未多记喷涂。 |
| BUG-090 | 未测 | RoomMeshDataTest 验证切换时复用公共区和替换低分辨率预览。未逐套核对预热中切档及布料纹理。 |
| BUG-091 | 通过 | SurfaceAnalysisTest 覆盖混合面、点接触、两种编码、GLB、退役分界与极短边。BoundaryAudit-37.txt 的 21 组全通过，三景 745,425 个角点重放没有偏差。 |
| BUG-092 | 通过 | BoundaryAudit-37.txt、selection-37.txt 覆盖微缝、薄片、柜体。床后墙共 15,360 次位置扰动全部完整，地面跨片核对，wall-scope.json 左右分区准确。 |
| BUG-093 | 通过 | BoundaryAudit-37.txt 命名 39/39，SDK 映射 25/25。墙窗、墙帘、整类桌面掩码准确。RoomObjectProfile、OBJ 和 JSON 分组由 SurfaceAnalysisTest 覆盖。 |
| BUG-094 | 通过 | 卧室 10 次整件含床、两盆植物和灯具。880 次变换、220 次高亮和双柜等单测均通过。fill-assembled-undo、fill-back-1 至 8 验证按步回退。 |
| BUG-095 | 阻塞 | 三景 68 处指定目标的类别与来源一致，含灯和挂画、墙顶、左右枕及小摆件。poses-37.txt 覆盖八个姿态。尚无真实房间对照。 |
| BUG-096 | 通过 | 三局结算分别见 after90-settled、rematch-review-settled 和 third-settled，均留屏超过 10 秒。rematch、t-replay、no-daily 验证重开、回放和主动菜单。第三局首次点页未切换，补测前无对局事件，见 BUG-104。 |
| BUG-097 | 通过 | ImportAudit-37.txt 桌面覆盖 21/21。subdividedTriangleConnectionsComeFromOriginalEdgesAndRespectCorners 检查桌面、平墙和转角墙，房间键与顶点顺序保持。 |
| BUG-098 | 通过 | AimAudit-37.txt 共 1,920 个样点，间隙 480 次未命中，1,440 次命中均与预览和落色一致。selection-37.txt 另测前后遮挡 80 次。InkEditorTest 核对画笔滤波。设备追踪噪声未测。 |
| BUG-099 | 通过 | incompleteTrianglesCannotCrashNormalsOrBecomeVisibleOutlines 与 unusedVerticesAreNotRecordedAsSemanticCoverage 通过。三景 1,183 个未引用顶点均没有被涂色。 |
| BUG-100 | 通过 | 两轮从调色页直接返回后首击生效，见 fill-in-room → fill-lamp-ok 和 whole-start → fill-lamp-full。点控件不会增加画室笔迹。 |
| BUG-101 | 未测 | canvas-Q37.json 轨迹外 0 像素。另有 4 毫米点与细线，移开手柄后撤销和重做。未强制慢帧下逐条核对跨深度转向。 |
| BUG-102 | 通过 | comparison-37.json 单独缺标签、仅扰动坐标及两者同时发生各 550/550。SurfaceAnalysisTest 校验一角接触、独立支持、冲突与不能连续扩散。 |
| BUG-103 | 通过 | cover-35-37.txt 两件各 616 和 504 面，正反向共 512 次范围通过。SurfaceAnalysisTest 检查内阶、厚板、缺边、上翘和混合标签。 |
| BUG-104 | 阻塞 | 首次点锁定只见高亮，第二次成功。另有 opaque 仍是 80%，battle 仍是画笔页。换较长按压后 visibility100、third-battle 生效。输入归因及头显复核未完成。 |
| BUG-105 | 复发 | history-end 六分支停在旧节点，连续新建后纸张消失，paper2 和 paper-retry 可见失败，q37-board-warnings.log 两次 MeshResource 已释放。 |


### 评审包 07d2473103585ce2daf377f8af13750e05ca1824de657f0bab04af524adbac9c

2026-12-16 本包以 [验签记录](../verification/studio-launch/verified-apks-38.json) 和 [220 项单元测试](../verification/studio-launch/test-cases-38.json) 为准。三间房的固定数据取自 PICO 模拟器。下文未写目录的几何回放文件在 [语义验证目录](../verification/semantic-quality/)，图片在 [本包画室截图目录](../verification/studio-launch/studio38/)。本机使用 JDK 17。没有佩戴头显。标为「未测」的项包含已执行部分，证据列注明剩余范围。 本次重点检查语义范围、画板重挂、扫描引导与对局。没有沿用前包截图作为本包通过依据。

| 编号 | 结果 | 本次证据或原因 |
|---|---|---|
| BUG-001 | 未测 | 默认朝向已锁定。未走完整房间、四墙和地面逐点比对。 |
| BUG-002 | 阻塞 | 没有真实头显，透视安全边界与实物碰撞未测。 |
| BUG-003 | 未测 | 白色房间底栏及换色层可见。开场异常见 BUG-107，未完整复查文字边缘。 |
| BUG-004 | 未测 | 开启过教学、图库、工具箱和色盘。未逐页检查底部拖动点。 |
| BUG-005 | 阻塞 | 没有使用真实环境锚点测试空间漂移。 |
| BUG-006 | 未测 | BlankCanvasCoreTest 覆盖顶面法线翻转，SurfaceAnalysisTest 覆盖帘面、反绕和折角。未在头显或模拟器从正反面喷绘窗帘和天花板。 |
| BUG-007 | 未测 | canvas-Q38.json 覆盖 432 列折线。未在头显近距检查多角度的表面。 |
| BUG-008 | 未测 | surfaceConformingEdgeClampingPreventsOverhangAndWallPenetration 通过。未在实物边缘多视角量测悬空。 |
| BUG-009 | 未测 | sweep-38.txt 用真实筛选代码验证默认朝向、左右各 30° 再转回正前。前方地面首次 12 个顶点，转头补齐原始面 18、19、21。未在模拟器转满一圈和检查信标。 |
| BUG-010 | 未测 | stats38.json 从 12:32 到 13:04，未检出进程崩溃。未重扫。 |
| BUG-011 | 阻塞 | SurfaceAnalysisTest 验证锐角、开边和标签冲突，三景原始及分片共 82,890 条边均与基线一致。缺少头显画面。 |
| BUG-012 | 阻塞 | ScanPreviewTest 覆盖跨页去除和随机替换。缺少实体设备的拱门、柜顶和花瓶上方复查。 |
| BUG-013 | 阻塞 | 未佩戴头显观察真实环境与明暗交界。 |
| BUG-014 | 未测 | wheel 中可用右手柄选紫色。未遍历所有亮度边界。 |
| BUG-015 | 通过 | 两局 90 秒占地有连续移动和计分，after90-settled、rematch-review-settled 结算可见。帧间隔另见 BUG-063。 |
| BUG-016 | 未测 | 已采集 PxrMetric 时序。未在同一设备条件下专门比较合批前后。 |
| BUG-017 | 复发 | canvas-Q38.json 第一次撤销后仍有 6,975 像素。连续回退第 5 步新增橙线且原色未撤回。没有足够的输入记录判定原因。 |
| BUG-018 | 未测 | 教程和连续点击部件后的颜色正确。未单独验证 300 毫秒定点的额外落点。 |
| BUG-019 | 未测 | 普通视角时工具栏可打开。未把工具箱移出视野再召回。 |
| BUG-020 | 未测 | 对战测试连续拖动。未覆盖所有喷涂类型及定点长按。 |
| BUG-021 | 未测 | fill-back-1 至 4 连续单次回退，未测长按回退，下一次异常见 BUG-017。 |
| BUG-022 | 未测 | 本次专注于白模，未逐套更换主题后对比贴图。 |
| BUG-023 | 未测 | 工具箱常规开关正常，未在视野外反复召回。 |
| BUG-024 | 未测 | 扫描分区和准备度单元测试通过。未完整录制两次扫描波及锁定波的高度、朝向。 |
| BUG-025 | 未测 | undoingSemanticFillPreservesFineStrokeAndBranchColors 通过。fill-assembled-undo 与 redo 核对整件回退，逐步到白墙再恢复未走完。 |
| BUG-026 | 未测 | branchLimitPreservesExplicitAndAutomaticForks 等通过。未在模拟器主动创建到第六条分支。 |
| BUG-027 | 阻塞 | scanSessionRejectsLateResultsAfterLockAndResume 通过。未在头显上测试高频回调。 |
| BUG-028 | 未测 | 两局占地内连续拖动。未在画室逐笔复查持续多分钟的采样。 |
| BUG-029 | 未测 | history-end 和 saved 覆盖当前时间线与保存，未在多条分支间回放。 |
| BUG-030 | 通过 | BlankCanvasCoreTest 校验精确面积、覆盖归属与恢复后重复涂色，未重复计算。 |
| BUG-031 | 通过 | battleLocksRulesAndCountsDownUntilActualFinish 与 MatchPlayTest 的倒计时、中断、连击测试通过。 |
| BUG-032 | 未测 | origin 可见初始扫描指引，lock2 后已锁定。未取到完全无网格时的画面。 |
| BUG-033 | 未测 | battles-38.json 中两次开局到结算，三角面数与系统事件未逐一核对。 |
| BUG-034 | 通过 | ArtworkSafetyTest 的长时采样、满页复用和回退测试通过，覆盖原始落点及删除点复用。 |
| BUG-035 | 未测 | WorkLibraryTest 覆盖慢写和损坏。跨会话手动载入失败见 BUG-106，未核实恢复后的画面。 |
| BUG-036 | 通过 | ArtworkSafetyTest 校验历史共享页和预算释放。WorkLibraryTest、GallerySafetyTest、TimelapseTest 分别检查文件、图库迁移和回放。 |
| BUG-037 | 未测 | canvas-Q38.json 和 stroke-removed 有首轮和重试差异。未把音频与每一次手柄事件逐帧关联。 |
| BUG-038 | 未测 | RoomDecorationTest 通过。未复查三个实际主题在切换时的效果。 |
| BUG-039 | 通过 | MatchPlayTest、MatchReviewTest 和 DuoRoomTest 验证显示精度、长帧结算和双方结果同步。双端为本机进程测试。 |
| BUG-040 | 通过 | lintDebug 无错误。床品、灯罩、花盆与挂画落色符合指向，canvas-Q38.json 的 432 列轨迹可见。 |
| BUG-041 | 通过 | MatchPlayTest 校验争夺、暂停、命中后停留与重新开始，MatchReviewTest 校验所有权变化。 |
| BUG-042 | 未测 | 未逐面测试凹凸转角上的贴面、离面及手柄改向。 |
| BUG-043 | 未测 | 没有逐个切换并复查三个主题的边缘连续性。 |
| BUG-044 | 未测 | 折线可见，短按后没有一次撤回，未覆盖不同频率的连续快速落笔。 |
| BUG-045 | 未测 | InkEditorTest 核对近距离笔迹保持在模拟器光线并保持实际手柄原点。未在两种原点下手动盖章。 |
| BUG-046 | 未测 | stats38.json 合成器中位 16，回调中位 60。两场对战分开列在 battles-38.json，系统负载未固定。 |
| BUG-047 | 未测 | gallery 与 work 显示旧作缩略图，未核对照片及重新导出。 |
| BUG-048 | 未测 | ScanPreviewTest 通过，origin 有预览。未在不同光照条件下比较慢扫。 |
| BUG-049 | 未测 | 未主动向模拟器或系统施加内存压力。 |
| BUG-050 | 通过 | WorkLibraryTest 的草稿多次预览与恢复、错误写入、删除和复制隔离均通过。 |
| BUG-051 | 未测 | MatchPlayTest 检查所有增益外圈和首次出现对象。未将各增益首次出现的时间逐个和帧日志匹配。 |
| BUG-052 | 未测 | canvas-Q38.json 的 432 列可见，P90 偏差 6.4 像素。首次撤销未清除。未比对全部采样时间。 |
| BUG-053 | 未测 | 测试慢写和失败，实际对局从空白画布开始，没有画前画后的非空原画对照。 |
| BUG-054 | 未测 | 未完整验证长按退出与短按取消。 |
| BUG-055 | 未测 | PaletteLayoutTest 检查独立命中区、间距和遮挡。未逐项在两手复核全部悬停、按住和移出组合。 |
| BUG-056 | 未测 | RoomDecorationTest 覆盖密集座椅、花盆、瓶身及枝叶分色，三间房回放覆盖取名与范围。未在第二个房间近看实体彩色材质。 |
| BUG-057 | 未测 | 未在三套场景近距离逐个检查远景、船体、星轨与所有接缝。 |
| BUG-058 | 未测 | 未分别观察三种主题的近景、远景关系。 |
| BUG-059 | 未测 | 未实测不同视窗大小和双手下的全页文字可读性。 |
| BUG-060 | 未测 | 打开 wheel 选紫色并完成床铺填色。未逐个使用周围所有工具。 |
| BUG-061 | 未测 | 色盘换色可用，未独立对照开合色盘时的合成帧率。 |
| BUG-062 | 未测 | stats38.json 单次锁定，停止 18.5 毫秒、收尾 71.8 毫秒、分阶段约 912 毫秒。未做多次重扫。 |
| BUG-063 | 复发 | 两局合成器中位约 32 和 31，最大回调间隔约 79 和 228 毫秒。第二局仍见停顿，详见 evidence38.json 和 battles-38.json。 |
| BUG-064 | 通过 | RoomDecorationTest 通过模型纵深、顶点及颜色缓冲、低档灯笼几何量断言。 |
| BUG-065 | 未测 | 未检查全部挂件与天花板的距离。 |
| BUG-066 | 未测 | RoomDecorationTest 检查摆件分色。未对三套主题分别作实景验证。 |
| BUG-067 | 未测 | canvas-Q38.json 在首轮撤销未清除时停止。待分离移动手柄与实际点按。 |
| BUG-068 | 阻塞 | 未在头显上进行冷、热切换和低内存条件下的合成器对照。 |
| BUG-069 | 通过 | selection-38.txt 的两张桌面间隔约 2 米。左右分别点部件和整件，每次各改变 16 个位置。切成 18 片后再检查 108 个角点，整类操作覆盖两张桌面。 |
| BUG-070 | 通过 | selection-38.txt 的三种次序都得到 TABLE、一致材质和 3 个预览与涂色顶点。 |
| BUG-071 | 未测 | StudioLaunchTest 验证挑战状态不串入普通开局、最佳成绩按规则分开。未跨自然日重玩。 |
| BUG-072 | 未测 | StudioLaunchTest 校验预设和存档的锁定与工具属性。未在模拟器保存两份同色预设后重新启动做对照。 |
| BUG-073 | 未测 | SupplementalScanTest 验证保留原平面地址并追加新面。未完整模拟平面移除和三维替代后连做撤销、重开。 |
| BUG-074 | 通过 | StudioLaunchTest 以两种格式保存图层和工具，InkEditorTest 和 FineToolsTest 验证层移动、显隐及锁定。旧版兼容由解码断言覆盖。 |
| BUG-075 | 未测 | 未完成蓝湾与星夜两件作品之间的交替载入和快速往返撤销。 |
| BUG-076 | 未测 | FineToolsTest 验证转面操作的原子性和贴合，InkEditorTest 验证选区复制旋转。未从侧面实测全部四种落点。 |
| BUG-077 | 未测 | WorkLibraryTest 覆盖失败重试、切后台连写、重新锁定以及只发布最新成功版本。未在模拟器注入磁盘故障。 |
| BUG-078 | 未测 | StudioLaunchTest 检查不同规则分开记录。未覆盖所有时长和难度下的个人最佳及全局展示。 |
| BUG-079 | 未测 | MatchReviewTest 和 DuoRoomTest 验证等待、暂停和结束状态。未在模拟器逐状态关闭面板。 |
| BUG-080 | 未测 | InkEditorTest 验证对称和锁面行为，缺少设轴后载入另一作品的交叉对照。 |
| BUG-081 | 未测 | 进入教程后完成了折线、圆和床品。开场页可见性见 BUG-107，未从安装首次进入复验。 |
| BUG-082 | 未测 | BoardExhibitTest 检查纸张正背面与方向，BoardTest 检查嵌图和墨迹编解码。未核对带方向照片的遮挡与导出。 |
| BUG-083 | 未测 | BoardExhibitTest、ExhibitTest、GallerySafetyTest 分别验证缩放、输出和迁移。未在模拟器进行空白彩纸、多板跨屋布展和回放的组合复测。 |
| BUG-084 | 未测 | tourRequiresActionsAndCanResumeAfterLockingAgain、enteringFreelyNeverDiscardsPausedLesson 通过。未在换色步骤跨进程复测。 |
| BUG-085 | 未测 | SurfaceAnalysisTest 通过，卧室床铺整件匹配。未用整类沙发与整类床分别做交互对照。 |
| BUG-086 | 未测 | BoardTest 检查重叠笔刷裁剪、最近板命中和板移动后保留墙面笔迹。实体与只读参考图叠放的操作未测全。 |
| BUG-087 | 未测 | CanvasComfortTest 和 BoardTest 核对画幅与整组移动，三块板逐个点击需另验证。 |
| BUG-088 | 未测 | MatchReviewTest 和 MatchPlayTest 通过，实际只复核两局占地，未进入精准射击。 |
| BUG-089 | 未测 | finish 见折线、圆和床品。未对床品按住再移开后复核历史节点。 |
| BUG-090 | 未测 | RoomMeshDataTest 验证切换时复用公共区和替换低分辨率预览。未逐套核对预热中切档及布料纹理。 |
| BUG-091 | 通过 | SurfaceAnalysisTest 覆盖混合面、点接触、两种编码、GLB、退役分界与极短边。BoundaryAudit-38.txt 的 21 组全通过，三景 745,425 个角点重放没有偏差。 |
| BUG-092 | 未测 | BoundaryAudit-38.txt、selection-38.txt 覆盖缝隙、薄片与柜体，床后墙扰动检查通过。未模拟器复验左右墙。 |
| BUG-093 | 通过 | BoundaryAudit-38.txt 命名 39/39，SDK 映射 25/25。墙窗、墙帘、整类桌面掩码准确。RoomObjectProfile、OBJ 和 JSON 分组由 SurfaceAnalysisTest 覆盖。 |
| BUG-094 | 未测 | 卧室完成 8 次点击和一次整件撤销、重做，第 5 次逐步撤回未完成。见 BUG-017。 |
| BUG-095 | 阻塞 | 三景 68 处目标、八个姿态由 poses-38.txt 检查，包括同组灯和挂画、左右枕及小摆件。无真实房间对照。 |
| BUG-096 | 未测 | after90-settled、rematch-review-settled 两次可见，未连做第 3 局及全部菜单动作。 |
| BUG-097 | 通过 | ImportAudit-38.txt 桌面覆盖 21/21。subdividedTriangleConnectionsComeFromOriginalEdgesAndRespectCorners 检查桌面、平墙和转角墙，房间键与顶点顺序保持。 |
| BUG-098 | 通过 | AimAudit-38.txt 共 1,920 个样点，间隙 480 次未命中，1,440 次命中均与预览和落色一致。selection-38.txt 另测前后遮挡 80 次。InkEditorTest 核对画笔滤波。设备追踪噪声未测。 |
| BUG-099 | 通过 | incompleteTrianglesCannotCrashNormalsOrBecomeVisibleOutlines 与 unusedVerticesAreNotRecordedAsSemanticCoverage 通过。三景 1,183 个未引用顶点均没有被涂色。 |
| BUG-100 | 未测 | fill-lamp-ok、fill-pot-ok、fill-left-ok 可见按钮关闭后首击变色，未再走第二轮。 |
| BUG-101 | 未测 | InkEditorTest 校验远点跳变、普通拖线。未在模拟器逐条核对低帧率与跨深度移动。 |
| BUG-102 | 通过 | comparison-38.json 单独缺标签、仅扰动坐标及两者同时发生各 550/550。SurfaceAnalysisTest 校验一角接触、独立支持、冲突与不能连续扩散。 |
| BUG-103 | 通过 | cover-35-38.txt 两件各 616 和 504 面，正反向共 512 次范围通过。SurfaceAnalysisTest 检查内阶、厚板、缺边、上翘和混合标签。 |
| BUG-104 | 复发 | lock-start 首次按住后仍显示按钮，lock-view 等待后仍未进入。lock2 同位置再按进入。 |
| BUG-105 | 未测 | BoardTest 覆盖数据和历史，模拟器未重挂验证。 |
| BUG-106 | 复发 | 同一间 bedroom_day 从 gallery 选第 37 轮保存的 10:31 作品，opened-work 中提示不匹配，画布仍为空。 |
| BUG-107 | 复发 | opening-current 可见插画和标题，按钮区空白。lesson-try 记录原坐标可点击。 |


### 评审包 023f2cd33989b21db3bbe6280c1d4dfb29e0fd9ef07dd954fea3a8f2129fe510

2026-12-16 本包以 [验签记录](../verification/studio-launch/verified-apks-39.json) 和 [223 项单元测试](../verification/studio-launch/test-cases-39.json) 为准。三间房的固定数据取自 PICO 模拟器。下文未写目录的几何回放文件在 [语义验证目录](../verification/semantic-quality/)，图片在 [本包画室截图目录](../verification/studio-launch/studio39/)。同一个体验包重启后另用 [studio40](../verification/studio-launch/studio40/) 存放截图，两个进程的 [首次安装](../verification/studio-launch/v39-installed.txt) 和 [重启核对](../verification/studio-launch/v40-installed.txt) 哈希一致。编号 40 仅区分会话。本机使用 JDK 17。没有佩戴头显。标为「未测」也包含只执行了一部分的项目，证据列注明剩余范围。本次重点检查语义范围、画板重挂、扫描引导与对局。没有沿用前包截图作为本包通过依据。

| 编号 | 结果 | 本次证据或原因 |
|---|---|---|
| BUG-001 | 未测 | origin 默认视角扫描至约 33%，锁定后实际填色。未逐一比对四周边界。 |
| BUG-002 | 阻塞 | 没有真实头显，透视安全边界与实物碰撞未测。 |
| BUG-003 | 未测 | 基础白模、工具箱、底栏与开场截屏可见。未逐像素检查所有控件边缘和双眼深度。 |
| BUG-004 | 未测 | studio40 的设置、引导、工具箱及欢迎页可操作。未逐项检查所有面板的底部拖动点和视角。 |
| BUG-005 | 阻塞 | 没有使用真实环境锚点测试空间漂移。 |
| BUG-006 | 未测 | BlankCanvasCoreTest 覆盖顶面法线翻转，SurfaceAnalysisTest 覆盖帘面、反绕和折角。未在头显或模拟器从正反面喷绘窗帘和天花板。 |
| BUG-007 | 未测 | old-work-parked.json 复核已存折线的 6,850 个青色像素。实体表面近距未测。 |
| BUG-008 | 未测 | surfaceConformingEdgeClampingPreventsOverhangAndWallPenetration 通过。未在实物边缘多视角量测悬空。 |
| BUG-009 | 未测 | sweep-39.txt 用真实筛选代码验证默认朝向、左右各 30° 再转回正前。前方地面首次 12 个顶点，转头补齐原始面 18、19、21。未在模拟器转满一圈和检查信标。 |
| BUG-010 | 未测 | q39-end-events.txt 未见进程异常，stats39.json 覆盖冷启动、锁定、创作和四次对局。未在线重扫。 |
| BUG-011 | 阻塞 | SurfaceAnalysisTest 验证锐角、开边和标签冲突，三景原始及分片共 82,890 条边均与基线一致。缺少头显画面。 |
| BUG-012 | 阻塞 | ScanPreviewTest 覆盖跨页去除和随机替换。缺少实体设备的拱门、柜顶和花瓶上方复查。 |
| BUG-013 | 阻塞 | 未佩戴头显观察真实环境与明暗交界。 |
| BUG-014 | 未测 | studio40/wheel、purple 能切换到紫色并进入宽度步骤。未检查每个页签及极端亮度。 |
| BUG-015 | 通过 | 两次 90 秒占地完成并显示胜负和地图。q39-round2.log 写入 8,470 与 10,304 个三角形。间隔峰值见 BUG-063。 |
| BUG-016 | 未测 | battles-39.json 记录合成帧率、CPU 与 GPU 工作时间。没有同负载合批开关对照。 |
| BUG-017 | 通过 | canvas-Q40.json 单笔 7,116 像素，撤销 0，重做 7,116，轨迹外无点。q39-undo-fill.log 和 undone-39.json 另验八次撤销。第 38 轮意外橙线这两次未复现，来源仍未定位。 |
| BUG-018 | 未测 | 两板分别作画、撤销和重做。未在每个角度都测 300 毫秒单点的枪口位置。 |
| BUG-019 | 未测 | 常规菜单开关在对战和画板可用。未把工具箱移出视野复测召回。 |
| BUG-020 | 未测 | 两次 90 秒占地各注入 14 段拖动。未逐个核对长按各类笔效及松开的最后一帧。 |
| BUG-021 | 未测 | 八次撤销均用同一坐标、按住 310 毫秒成功。未测长按连续回退。 |
| BUG-022 | 未测 | 此次使用基础白模，未反复切换三主题比较纹理。 |
| BUG-023 | 未测 | 普通打开与关闭操作可用，未测试转身后的手柄召回。 |
| BUG-024 | 未测 | 扫描分区和准备度单元测试通过。未完整录制两次扫描波及锁定波的高度、朝向。 |
| BUG-025 | 未测 | undoingSemanticFillPreservesFineStrokeAndBranchColors 通过。实测左墙和右墙分别填色并撤回，旧线稿保留。没有连退到最初空白再逐个前进。 |
| BUG-026 | 未测 | branchLimitPreservesExplicitAndAutomaticForks 通过。模拟器六分支旧步骤下 branch-paper 新建入口禁用，重做后能加第二板。未在全部分支尝试删除。 |
| BUG-027 | 阻塞 | scanSessionRejectsLateResultsAfterLockAndResume 通过。未在头显上测试高频回调。 |
| BUG-028 | 未测 | 多次对战有持续输入。未在画室完全不停笔地连续绘制多分钟。 |
| BUG-029 | 未测 | 时间线记录恢复草稿、旧作载入、多次分支和重做，未逐个回放所有分支。 |
| BUG-030 | 通过 | BlankCanvasCoreTest 校验精确面积、覆盖归属与恢复后重复涂色，未重复计算。 |
| BUG-031 | 通过 | battleLocksRulesAndCountsDownUntilActualFinish 与 MatchPlayTest 的倒计时、中断、连击测试通过。 |
| BUG-032 | 未测 | origin 在未扫完的房间显示提示，lock-start 首次进入。未捕获等待首块数据时的画面。 |
| BUG-033 | 通过 | 同进程 3586 连续两局 90 秒，q39-round2.log 分别记录 triangles=8470 和 10304。after90-settled 和 rematch-review-settled 两次结算，系统无 ANR 事件。 |
| BUG-034 | 通过 | ArtworkSafetyTest 的长时采样、满页复用和回退测试通过，覆盖原始落点及删除点复用。 |
| BUG-035 | 通过 | WorkLibraryTest 覆盖慢写和损坏。跨进程恢复上一包 13:04 测试草稿，old-draft-39.json 颜色相符。载入另一件后 recover-undo 恢复原草稿。 |
| BUG-036 | 通过 | ArtworkSafetyTest 校验历史共享页和预算释放。WorkLibraryTest、GallerySafetyTest、TimelapseTest 分别检查文件、图库迁移和回放。 |
| BUG-037 | 未测 | canvas-Q40.log 有 nINPUT、声音和历史动作记录，1,050 毫秒路径完整。取样有停顿，未对模拟器输入和逐帧音频做单独归因。 |
| BUG-038 | 未测 | RoomDecorationTest 通过。没有三套主题实机对照。 |
| BUG-039 | 通过 | MatchPlayTest、MatchReviewTest 和 DuoRoomTest 验证显示精度、长帧结算和双方结果同步。双端为本机进程测试。 |
| BUG-040 | 通过 | lintDebug 无错误。模拟卧室的灯罩、盆、左枕、挂画和相近的两个小件落色区核对。 |
| BUG-041 | 通过 | MatchPlayTest 校验争夺、暂停、命中后停留与重新开始，MatchReviewTest 校验所有权变化。 |
| BUG-042 | 未测 | 核对了墙面和双板贴面笔迹。未在所有凹凸边界对照三维落点。 |
| BUG-043 | 未测 | 未在各主题中途改变光照和反复切换。 |
| BUG-044 | 未测 | studio40 完成快速折线和圆，未逐种测试短促点按和跨深度的高速动作。 |
| BUG-045 | 未测 | InkEditorTest 核对近距离笔迹保持在模拟器光线并保持实际手柄原点。未在两种原点下手动盖章。 |
| BUG-046 | 未测 | stats39.json 和 battles-39.json 记录帧率、回调耗时。v39-host-play.txt 显示可用内存约 1,751 MiB。与上一轮系统负载不一致。 |
| BUG-047 | 未测 | studio40/work 与 exports40/Work.png 主视角可见底色及画板。画板遮线见 BUG-083。前后层次与不同墙面转角未测全。 |
| BUG-048 | 未测 | ScanPreviewTest 通过。未分别采集各方向扫描过程中所有覆盖层。 |
| BUG-049 | 未测 | 未主动向模拟器或系统施加内存压力。 |
| BUG-050 | 通过 | WorkLibraryTest 的草稿多次预览与恢复、错误写入、删除和复制隔离均通过。 |
| BUG-051 | 未测 | MatchPlayTest 检查所有增益外圈和首次出现对象。未将各增益首次出现的时间逐个和帧日志匹配。 |
| BUG-052 | 未测 | canvas-Q40.json 的 432 列全部可见，P90 偏差 3.3 像素。撤销重做没有残点，未逐个检查历史事件的坐标和时间。 |
| BUG-053 | 未测 | 两局占地、精准和自由练习结束后 boards-39.json 双板橙线与背景青色像素无变化。未在设备上注入 SDK 写入故障。 |
| BUG-054 | 未测 | 未完整验证长按退出与短按取消。 |
| BUG-055 | 未测 | PaletteLayoutTest 检查独立命中区、间距和遮挡。未逐项在两手复核全部悬停、按住和移出组合。 |
| BUG-056 | 未测 | RoomDecorationTest 覆盖密集座椅、花盆、瓶身及枝叶分色，三间房回放覆盖取名与范围。未在第二个房间近看实体彩色材质。 |
| BUG-057 | 未测 | 未在三套场景近距离逐个检查远景、船体、星轨与所有接缝。 |
| BUG-058 | 未测 | 未分别观察三种主题的近景、远景关系。 |
| BUG-059 | 未测 | 未实测不同视窗大小和双手下的全页文字可读性。 |
| BUG-060 | 未测 | 从 studio40/wheel 点选紫色，完成画圆和改床色。未在两手下逐一操作笔刷宽度及全部工具。 |
| BUG-061 | 未测 | 未分别隔离色盘开关、拖动和调色期间的帧率。 |
| BUG-062 | 未测 | stats39、stats40 的锁定分阶段用时约 619 和 1,290 毫秒，停止扫描分别 7.1 和 22.7 毫秒。未在同一进程重扫。 |
| BUG-063 | 复发 | 两局分别 14 段拖动。battles-39.json 合成器中位 54 和 55，evidence39.json 第一局最大回调间隔约 180 毫秒，重赛约 65 毫秒。首局仍有明显间隔，不能归因于单个模块。 |
| BUG-064 | 通过 | RoomDecorationTest 通过模型纵深、顶点及颜色缓冲、低档灯笼几何量断言。 |
| BUG-065 | 未测 | 未检查全部挂件与天花板的距离。 |
| BUG-066 | 未测 | RoomDecorationTest 检查摆件分色。未对三套主题分别作实景验证。 |
| BUG-067 | 通过 | canvas-Q40.json 检查单笔撤销和还原。panel-left-parked、panel-right-parked 避开手柄遮挡，undone-39.json 中三色区域前后一致。 |
| BUG-068 | 阻塞 | 未在头显上进行冷、热切换和低内存条件下的合成器对照。 |
| BUG-069 | 通过 | selection-39.txt 的两张桌面间隔约 2 米。左右分别点部件和整件，每次各改变 16 个位置。切成 18 片后再检查 108 个角点，整类操作覆盖两张桌面。 |
| BUG-070 | 通过 | selection-39.txt 的三种次序都得到 TABLE、一致材质和 3 个预览与涂色顶点。 |
| BUG-071 | 未测 | StudioLaunchTest 验证挑战状态不串入普通开局、最佳成绩按规则分开。未跨自然日重玩。 |
| BUG-072 | 未测 | StudioLaunchTest 校验预设和存档的锁定与工具属性。未在模拟器保存两份同色预设后重新启动做对照。 |
| BUG-073 | 未测 | SupplementalScanTest 验证保留原平面地址并追加新面。未完整模拟平面移除和三维替代后连做撤销、重开。 |
| BUG-074 | 通过 | StudioLaunchTest 以两种格式保存图层和工具，InkEditorTest 和 FineToolsTest 验证层移动、显隐及锁定。旧版兼容由解码断言覆盖。 |
| BUG-075 | 未测 | 未完成蓝湾与星夜两件作品之间的交替载入和快速往返撤销。 |
| BUG-076 | 未测 | FineToolsTest 验证转面操作的原子性和贴合，InkEditorTest 验证选区复制旋转。未从侧面实测全部四种落点。 |
| BUG-077 | 未测 | WorkLibraryTest 覆盖失败重试、切后台连写、重新锁定以及只发布最新成功版本。未在模拟器注入磁盘故障。 |
| BUG-078 | 未测 | StudioLaunchTest 检查不同规则分开记录。未覆盖所有时长和难度下的个人最佳及全局展示。 |
| BUG-079 | 未测 | MatchReviewTest 和 DuoRoomTest 验证等待、暂停和结束状态。未在模拟器逐状态关闭面板。 |
| BUG-080 | 未测 | InkEditorTest 验证对称和锁面行为，缺少设轴后载入另一作品的交叉对照。 |
| BUG-081 | 未测 | studio40 在工具箱中依次检查六页引导，重开欢迎、宽度、圆、图层、保存和完成均通过。未重置应用数据测首次安装。 |
| BUG-082 | 未测 | 第一板撤销重挂后和第二板并排，透明与纯色状态可见。未查有方向标记的照片和导出。 |
| BUG-083 | 复发 | 进程 3567 从上一次保存的双板作品导出，右板折线被纸张遮掉一段。exports40/ink-visibility.json 中右侧 1,246 个笔迹三角面中心有 609 个不见橙色。左板 1,354 个完整，GLB 两次字节相同。 |
| BUG-084 | 未测 | tourRequiresActionsAndCanResumeAfterLockingAgain、enteringFreelyNeverDiscardsPausedLesson 通过。未在换色步骤跨进程复测。 |
| BUG-085 | 通过 | SurfaceAnalysisTest 和 wall-scope.json 核对类别边界。allsofa-room 未给床新增底色，allbed-room 双枕床品一起上色，bed-back 撤回。 |
| BUG-086 | 未测 | board-undo、right-undo 和 right-redo 校验双板笔迹相互独立。未在同一位置叠加透明板与只读照片。 |
| BUG-087 | 未测 | pair-room 显示两张并排画板，分别命中。未试三幅同时摆放。 |
| BUG-088 | 未测 | p-result-settled 与 p-report-settled 的命中均 4/4，靶心各 1 和 2，分别 190 和 270 分。练习暂停后继续，未测试深色场景。 |
| BUG-089 | 未测 | studio40 的 only-u1 到 only-u3 和 only-r1 到 only-r3 确认折线、圆和底色的独立回退。未专门按住扳机移到另一件物品。 |
| BUG-090 | 未测 | RoomMeshDataTest 验证切换时复用公共区和替换低分辨率预览。未逐套核对预热中切档及布料纹理。 |
| BUG-091 | 通过 | SurfaceAnalysisTest 覆盖混合面、点接触、两种编码、GLB、退役分界与极短边。BoundaryAudit-39.txt 的 21 组全通过，三景 745,425 个角点重放没有偏差。 |
| BUG-092 | 通过 | BoundaryAudit-39.txt、selection-39.txt 覆盖微缝、薄片、柜体。床后墙共 15,360 次位置扰动全部完整，地面跨片核对，wall-scope.json 左右分区准确。 |
| BUG-093 | 通过 | BoundaryAudit-39.txt 命名 39/39，SDK 映射 25/25。墙窗、墙帘、整类桌面掩码准确。RoomObjectProfile、OBJ 和 JSON 分组由 SurfaceAnalysisTest 覆盖。 |
| BUG-094 | 通过 | 卧室 10 次整件含床、两盆植物和灯具。880 次变换、220 次高亮和双柜等单测均通过。fill-assembled-undo、fill-back-1 至 8 验证按步回退。 |
| BUG-095 | 阻塞 | 三景 68 处目标、八个姿态由 poses-39.txt 检查，包括同组灯和挂画、左右枕及小摆件。无真实房间对照。 |
| BUG-096 | 未测 | 连续完成两次占地、一次精准及一次练习。四个 settled 画面保留战报且能返回画室。未逐局停留满 10 秒及操作全部回放菜单。 |
| BUG-097 | 通过 | ImportAudit-39.txt 桌面覆盖 21/21。subdividedTriangleConnectionsComeFromOriginalEdgesAndRespectCorners 检查桌面、平墙和转角墙，房间键与顶点顺序保持。 |
| BUG-098 | 通过 | AimAudit-39.txt 共 1,920 个样点，间隙 480 次未命中，1,440 次命中均与预览和落色一致。selection-39.txt 另测前后遮挡 80 次。InkEditorTest 核对画笔滤波。设备追踪噪声未测。 |
| BUG-099 | 通过 | incompleteTrianglesCannotCrashNormalsOrBecomeVisibleOutlines 与 unusedVerticesAreNotRecordedAsSemanticCoverage 通过。三景 1,183 个未引用顶点均没有被涂色。 |
| BUG-100 | 通过 | 两轮从调色页直接返回后首击生效，见 fill-in-room → fill-lamp-ok 和 whole-start → fill-lamp-full。点控件不会增加画室笔迹。 |
| BUG-101 | 未测 | canvas-Q40.json 轨迹外 0 个新增点，未覆盖所有慢帧和不同深度移动。 |
| BUG-102 | 通过 | comparison-39.json 单独缺标签、仅扰动坐标及两者同时发生各 550/550。SurfaceAnalysisTest 校验一角接触、独立支持、冲突与不能连续扩散。 |
| BUG-103 | 通过 | cover-35-39.txt 两件各 616 和 504 面，正反向共 512 次范围通过。SurfaceAnalysisTest 检查内阶、厚板、缺边、上翘和混合标签。 |
| BUG-104 | 复发 | 相同包在 studio39/lock-start 首按即进入，在 studio40/lock-start 和 lock-settled 仍留在扫描，第二次同位置 617 毫秒后 lock2 进入。未确认首次按下到达应用。 |
| BUG-105 | 通过 | first-sheet、sheet-undone 和 sheet-rebuilt 覆盖删去最后一板后重做。branch-paper 在旧节点禁止新建，重做后加第二板。左右板分别绘制、撤销、重做，paintpair 到 transparent，四次对战隐藏后还原。q39-end.log 未检出网格已关闭警告。 |
| BUG-106 | 通过 | 旧版 13:04 草稿和 10:31 手动作品可载入、撤销、重做。新包在进程 3586 保存，重启到 3567 后在 resume-40.json 和 resume-coats-40.json 核对两板笔迹、折线和床品。ExhibitTest 校验房间变化、歧义和非法索引。 |
| BUG-107 | 未测 | studio40/opening 两个按钮与副标题可见，从次按钮进入 lesson，完成教学。修复目标在模拟器复现步骤中通过，首次安装、主按钮和头显未全测。 |


### 评审包 4e4743d75d18655891928b9d3f7c3ceb7b2bd9b458cdf8adbb9ac803a6935a0f

2026-12-16 本包以 [验签记录](../verification/studio-launch/verified-apks-41.json) 和 [225 项单元测试](../verification/studio-launch/test-cases-41.json) 为准。三间房的固定数据取自 PICO 模拟器。下文未写目录的几何回放文件在 [语义验证目录](../verification/semantic-quality/)，图片在 [本包画室截图目录](../verification/studio-launch/studio41/)。本机使用 JDK 17。没有佩戴头显。「未测」也包括只完成部分检查的项目，证据列注明剩余范围。本次定向检查语义、跨进程旧作、双板预览与导出。没有沿用前包截图作为本包通过依据。

| 编号 | 结果 | 本次证据或原因 |
|---|---|---|
| BUG-001 | 未测 | 首帧约 31%，锁定前到 33%。只在前视方向核对，未周游全屋。 |
| BUG-002 | 阻塞 | 没有真实头显，透视安全边界与实物碰撞未测。 |
| BUG-003 | 未测 | 常规视角检查底栏与工具箱。未逐像素检查全部白模背景和双眼。 |
| BUG-004 | 未测 | 本次只检查测试路径上的交互。没有复查各页的底部边缘和拖动点。 |
| BUG-005 | 阻塞 | 没有使用真实环境锚点测试空间漂移。 |
| BUG-006 | 未测 | BlankCanvasCoreTest 覆盖顶面法线翻转，SurfaceAnalysisTest 覆盖帘面、反绕和折角。未在头显或模拟器从正反面喷绘窗帘和天花板。 |
| BUG-007 | 未测 | 未在真实表面从多个角度近看喷绘。 |
| BUG-008 | 未测 | surfaceConformingEdgeClampingPreventsOverhangAndWallPenetration 通过。未在实物边缘多视角量测悬空。 |
| BUG-009 | 未测 | sweep-41.txt 用真实筛选代码验证默认朝向、左右各 30° 再转回正前。前方地面首次 12 个顶点，转头补齐原始面 18、19、21。未在模拟器转满一圈和检查信标。 |
| BUG-010 | 未测 | q41-end-events.txt 未检出崩溃或 ANR，stats41.json 覆盖启动、锁定、恢复、导出和填色。未在本包重复重扫。 |
| BUG-011 | 阻塞 | SurfaceAnalysisTest 验证锐角、开边和标签冲突，三景原始及分片共 82,890 条边均与基线一致。缺少头显画面。 |
| BUG-012 | 阻塞 | ScanPreviewTest 覆盖跨页去除和随机替换。缺少实体设备的拱门、柜顶和花瓶上方复查。 |
| BUG-013 | 阻塞 | 未佩戴头显观察真实环境与明暗交界。 |
| BUG-014 | 未测 | 本包没有从两个方向分别观察空间色盘和全部亮度边界。 |
| BUG-015 | 未测 | MatchPlayTest 已通过，本包未另做 90 秒完整对局。 |
| BUG-016 | 未测 | 有本包 PxrMetric 数据，未隔离合批开关作对照。 |
| BUG-017 | 未测 | fill-back-1 至 8 连续撤销后，undone-41.json 青紫橙三色均与填前一致。未在本包单独复测画一笔再撤销的操作。 |
| BUG-018 | 未测 | 未单独检查模拟器 300 毫秒慢点击时的额外落点。 |
| BUG-019 | 未测 | 未专门将窗口移出视野后召回。 |
| BUG-020 | 未测 | 本包集中在点击、恢复及导出，未测持续喷绘。 |
| BUG-021 | 未测 | 本轮只查连续点按，未覆盖长按回退。 |
| BUG-022 | 未测 | 未做三套主题切换前后的纹理对照。 |
| BUG-023 | 未测 | 未在左右手指针切换后逐步召回菜单。 |
| BUG-024 | 未测 | 扫描分区单测通过。没有完整录制两次波的方向与高度。 |
| BUG-025 | 未测 | undoingSemanticFillPreservesFineStrokeAndBranchColors 通过。未在本包从青点开始，逐项检查粉墙到完全空白的转换。 |
| BUG-026 | 未测 | branchLimitPreservesExplicitAndAutomaticForks 通过，未在本包逐个选回所有分支。 |
| BUG-027 | 阻塞 | scanSessionRejectsLateResultsAfterLockAndResume 通过。未在头显上测试高频回调。 |
| BUG-028 | 未测 | 没有完成连续数分钟在创作页不停笔的测试。 |
| BUG-029 | 未测 | 从教学作品恢复、载入双板并撤回，本包未做开局返回与清空组合。 |
| BUG-030 | 通过 | BlankCanvasCoreTest 校验精确面积、覆盖归属与恢复后重复涂色，未重复计算。 |
| BUG-031 | 通过 | battleLocksRulesAndCountsDownUntilActualFinish 与 MatchPlayTest 的倒计时、中断、连击测试通过。 |
| BUG-032 | 未测 | ScanGuideTracker 准备度测试通过。冷启动没有捕获无网格时的等待。 |
| BUG-033 | 未测 | 本包未重复连续两局对战。 |
| BUG-034 | 通过 | ArtworkSafetyTest 的长时采样、满页复用和回退测试通过，覆盖原始落点及删除点复用。 |
| BUG-035 | 通过 | WorkLibraryTest 验证慢写、损坏和重锁。resumed 恢复上次草稿，older-41.json 与原构图相符。undo-load-41.json 验证另载作品后可回到旧草稿。 |
| BUG-036 | 通过 | ArtworkSafetyTest 校验历史共享页和预算释放。WorkLibraryTest、GallerySafetyTest、TimelapseTest 分别检查文件、图库迁移和回放。 |
| BUG-037 | 未测 | 未在本包重新注入固定 1,050 毫秒路径并逐样检查音频和采样。 |
| BUG-038 | 未测 | RoomDecorationTest 通过。本包未重测全部主题。 |
| BUG-039 | 通过 | MatchPlayTest、MatchReviewTest 和 DuoRoomTest 验证显示精度、长帧结算和双方结果同步。双端为本机进程测试。 |
| BUG-040 | 通过 | lintDebug 无错误。灯罩、盆、左枕、挂画、相邻器皿、床和墙面坐标与模拟器点击相符。 |
| BUG-041 | 通过 | MatchPlayTest 校验争夺、暂停、命中后停留与重新开始，MatchReviewTest 校验所有权变化。 |
| BUG-042 | 未测 | 未在每一种深度断层前后实测贴面落点。 |
| BUG-043 | 未测 | 没有反复切换三个主题模拟所有光照条件。 |
| BUG-044 | 未测 | 未覆盖快速点按、慢帧及跨深度的全部组合。 |
| BUG-045 | 未测 | InkEditorTest 核对近距离笔迹保持在模拟器光线并保持实际手柄原点。未在两种原点下手动盖章。 |
| BUG-046 | 未测 | evidence41.json 填色回调和合成器中位为 60 与 62，整类阶段为 60 和 30。v41-host-pre.txt 为启动前状态，负载未固定。 |
| BUG-047 | 未测 | work、gallery 和 exports41/Work.png 保留前后层次，双板折线均完整。未覆盖全部侧墙和地面拍摄。 |
| BUG-048 | 未测 | ScanPreviewTest 通过。未核对全部扇区和高亮覆盖层。 |
| BUG-049 | 未测 | 未主动向模拟器或系统施加内存压力。 |
| BUG-050 | 通过 | WorkLibraryTest 的草稿多次预览与恢复、错误写入、删除和复制隔离均通过。 |
| BUG-051 | 未测 | MatchPlayTest 检查所有增益外圈和首次出现对象。未将各增益首次出现的时间逐个和帧日志匹配。 |
| BUG-052 | 未测 | InkEditorTest 通过，未复测快速折线的完整轨迹与历史坐标。 |
| BUG-053 | 未测 | 相关单测已跑。未在本包作对战前后原画对照。 |
| BUG-054 | 未测 | 未完整验证长按退出与短按取消。 |
| BUG-055 | 未测 | PaletteLayoutTest 检查独立命中区、间距和遮挡。未逐项在两手复核全部悬停、按住和移出组合。 |
| BUG-056 | 未测 | RoomDecorationTest 覆盖密集座椅、花盆、瓶身及枝叶分色，三间房回放覆盖取名与范围。未在第二个房间近看实体彩色材质。 |
| BUG-057 | 未测 | 未在三套场景近距离逐个检查远景、船体、星轨与所有接缝。 |
| BUG-058 | 未测 | 未分别观察三种主题的近景、远景关系。 |
| BUG-059 | 未测 | 未实测不同视窗大小和双手下的全页文字可读性。 |
| BUG-060 | 未测 | 没有逐个检查色盘外围的所有工具与两手操作。 |
| BUG-061 | 未测 | 没有单独隔离打开空间调色盘时的帧率。 |
| BUG-062 | 未测 | stats41.json 记录一轮成功锁定。未连续重扫复测。 |
| BUG-063 | 未测 | 本包没有再次跑连续对局，前包间隔问题保留，未判通过。 |
| BUG-064 | 通过 | RoomDecorationTest 通过模型纵深、顶点及颜色缓冲、低档灯笼几何量断言。 |
| BUG-065 | 未测 | 未检查全部挂件与天花板的距离。 |
| BUG-066 | 未测 | RoomDecorationTest 检查摆件分色。未对三套主题分别作实景验证。 |
| BUG-067 | 未测 | 恢复后通过三色像素比较，未单独复跑自动折线路径。 |
| BUG-068 | 阻塞 | 未在头显上进行冷、热切换和低内存条件下的合成器对照。 |
| BUG-069 | 通过 | selection-41.txt 的两张桌面间隔约 2 米。左右分别点部件和整件，每次各改变 16 个位置。切成 18 片后再检查 108 个角点，整类操作覆盖两张桌面。 |
| BUG-070 | 通过 | selection-41.txt 的三种次序都得到 TABLE、一致材质和 3 个预览与涂色顶点。 |
| BUG-071 | 未测 | StudioLaunchTest 验证挑战状态不串入普通开局、最佳成绩按规则分开。未跨自然日重玩。 |
| BUG-072 | 未测 | StudioLaunchTest 校验预设和存档的锁定与工具属性。未在模拟器保存两份同色预设后重新启动做对照。 |
| BUG-073 | 未测 | SupplementalScanTest 验证保留原平面地址并追加新面。未完整模拟平面移除和三维替代后连做撤销、重开。 |
| BUG-074 | 通过 | StudioLaunchTest 以两种格式保存图层和工具，InkEditorTest 和 FineToolsTest 验证层移动、显隐及锁定。旧版兼容由解码断言覆盖。 |
| BUG-075 | 未测 | 未完成蓝湾与星夜两件作品之间的交替载入和快速往返撤销。 |
| BUG-076 | 未测 | FineToolsTest 验证转面操作的原子性和贴合，InkEditorTest 验证选区复制旋转。未从侧面实测全部四种落点。 |
| BUG-077 | 未测 | WorkLibraryTest 覆盖失败重试、切后台连写、重新锁定以及只发布最新成功版本。未在模拟器注入磁盘故障。 |
| BUG-078 | 未测 | StudioLaunchTest 检查不同规则分开记录。未覆盖所有时长和难度下的个人最佳及全局展示。 |
| BUG-079 | 未测 | MatchReviewTest 和 DuoRoomTest 验证等待、暂停和结束状态。未在模拟器逐状态关闭面板。 |
| BUG-080 | 未测 | InkEditorTest 验证对称和锁面行为，缺少设轴后载入另一作品的交叉对照。 |
| BUG-081 | 未测 | StudioLaunchTest 通过。未在本包重置首次安装并走完整个教学。 |
| BUG-082 | 未测 | BoardExhibitTest 通过双板笔迹和底纸顺序。本包未导入带方向标记的照片。 |
| BUG-083 | 未测 | 双板导出缺笔在同一幅作品上复验成功。exports41/ink-visibility.json 左右各 1,354 与 1,246 个采样点完整。GLB 二次导出一致。彩纸、独立照片、跨屋和布展未全部复验。 |
| BUG-084 | 未测 | tourRequiresActionsAndCanResumeAfterLockingAgain、enteringFreelyNeverDiscardsPausedLesson 通过。未在换色步骤跨进程复测。 |
| BUG-085 | 通过 | SurfaceAnalysisTest 与 wall-scope.json 核对类别边界。allsofa-room 未给床新增底色，allbed-room 双枕床品一起上色，bed-back 撤回。 |
| BUG-086 | 未测 | BoardTest 通过最近画板和移动验证。未手工比对完全重叠的两幅作品和只读参考图。 |
| BUG-087 | 未测 | BoardTest 和 CanvasComfortTest 通过，未验证同时并排三张不同大小的画板。 |
| BUG-088 | 未测 | MatchPlayTest 与 MatchReviewTest 通过。没有在本包复测精准和练习的深色场景。 |
| BUG-089 | 未测 | 未在本包重新执行整个教程并按住后移至另一物件。 |
| BUG-090 | 未测 | RoomMeshDataTest 验证切换时复用公共区和替换低分辨率预览。未逐套核对预热中切档及布料纹理。 |
| BUG-091 | 通过 | SurfaceAnalysisTest 覆盖混合面、点接触、两种编码、GLB、退役分界与极短边。BoundaryAudit-41.txt 的 21 组全通过，三景 745,425 个角点重放没有偏差。 |
| BUG-092 | 通过 | BoundaryAudit-41.txt、selection-41.txt 覆盖微缝、薄片、柜体。床后墙共 15,360 次位置扰动全部完整，地面跨片核对，wall-scope.json 左右分区准确。 |
| BUG-093 | 通过 | BoundaryAudit-41.txt 命名 39/39，SDK 映射 25/25。墙窗、墙帘、整类桌面掩码准确。RoomObjectProfile、OBJ 和 JSON 分组由 SurfaceAnalysisTest 覆盖。 |
| BUG-094 | 通过 | 卧室 10 次整件含床、两盆植物和灯具。880 次变换、220 次高亮和双柜等单测均通过。fill-assembled-undo、fill-back-1 至 8 验证按步回退。 |
| BUG-095 | 阻塞 | 三景 68 处目标、八个姿态由 poses-41.txt 检查，包括同组灯和挂画、左右枕及小摆件。无真实房间对照。 |
| BUG-096 | 未测 | 未完整验证三场对战后静止十秒和所有回放菜单。 |
| BUG-097 | 通过 | ImportAudit-41.txt 桌面覆盖 21/21。subdividedTriangleConnectionsComeFromOriginalEdgesAndRespectCorners 检查桌面、平墙和转角墙，房间键与顶点顺序保持。 |
| BUG-098 | 通过 | AimAudit-41.txt 共 1,920 个样点，间隙 480 次未命中，1,440 次命中均与预览和落色一致。selection-41.txt 另测前后遮挡 80 次。InkEditorTest 核对画笔滤波。设备追踪噪声未测。 |
| BUG-099 | 通过 | incompleteTrianglesCannotCrashNormalsOrBecomeVisibleOutlines 与 unusedVerticesAreNotRecordedAsSemanticCoverage 通过。三景 1,183 个未引用顶点均没有被涂色。 |
| BUG-100 | 通过 | 两轮从调色页直接返回后首击生效，见 fill-in-room → fill-lamp-ok 和 whole-start → fill-lamp-full。点控件不会增加画室笔迹。 |
| BUG-101 | 未测 | InkEditorTest 核对跳变与普通拖线。未手动验证低帧率和不同深度的所有路径。 |
| BUG-102 | 通过 | comparison-41.json 单独缺标签、仅扰动坐标及两者同时发生各 550/550。SurfaceAnalysisTest 校验一角接触、独立支持、冲突与不能连续扩散。 |
| BUG-103 | 通过 | cover-35-41.txt 两件各 616 和 504 面，正反向共 512 次范围通过。SurfaceAnalysisTest 检查内阶、厚板、缺边、上翘和混合标签。 |
| BUG-104 | 复发 | 首次按住 617 毫秒仍停留扫描，lock-wait 等待后仍未进入。第二次同位置 lock2 出现恢复。 |
| BUG-105 | 未测 | 本包从已保存的透明与白纸双板恢复并撤销。未在本包走满六条分支和重做挂载。 |
| BUG-106 | 通过 | 旧房间两幅作品跨进程恢复。older-41.json、original-41.json 和 undo-load-41.json 的青紫橙区域与参考相同。ExhibitTest 核对歧义、不同房间与非法索引。 |
| BUG-107 | 未测 | 最终安装包未重置用户数据验证首次开场及两个按钮，双目头显未测。 |


### 评审包 4af27dfff9fb5ff567e3ff64c460aa1cb574f6885c0bf84de434b76c88609ab4

2026-12-18　独立试验版，见[证据索引](../verification/precision-scan/README.md)和[操作说明](../verification/precision-scan/headset/真机测试.md)。实际设备为 PICO Space Pro B3110，系统 6.3.1，未佩戴，空间权限开启，尚无手部授权。模拟器为卧室白天场景，默认视角、右手柄、自动画质。说明中日志、截图和测试输出相对于证据索引所在目录。JVM 测试、模拟器、头显上的合成数据及真实传感器分别取证。

本轮通过 29，复发 2，阻塞 23，未测 68。未测包括仅检查部分路径的条目。通过只对应原验收要求所列环境。未通过全量验收。

| 编号 | 结果 | 本次证据或原因 |
|---|---|---|
| BUG-001 | 未测 | 模拟卧室的墙、窗帘、灯与柜体有记录，还需正对床和书架查看轮廓 |
| BUG-002 | 未测 | 未专门对照立灯细柱、花瓶与枕头 |
| BUG-003 | 未测 | 模拟器白模、底栏、工具箱和色盘可读。未逐项检查纯白背景的所有顶栏 |
| BUG-004 | 未测 | 未穷举重开、移动圆点及所有页边界 |
| BUG-005 | 阻塞 | 模拟器单眼画面已查。双眼枪口偏差需要实际佩戴 |
| BUG-006 | 未测 | 已有双面命中单测。还需天花板和布褶背面双向操作 |
| BUG-007 | 未测 | 未单独用 4 mm 实笔在墙上划线 |
| BUG-008 | 阻塞 | 边缘夹取有单测。真机固定无手柄，缺少实际轮廓处笔迹 |
| BUG-009 | 未测 | 本轮使用正常房间，未切到渐进模拟 |
| BUG-010 | 通过 | 试验包启动、锁定、补扫与再锁定，检查应用崩溃日志 |
| BUG-011 | 阻塞 | SurfaceAnalysisTest 覆盖标签缺失与开边。未取得双眼白模轮廓观察 |
| BUG-012 | 阻塞 | SupplementalScanTest 与精扫遮挡测试通过。还需实物玻璃上方残面观察 |
| BUG-013 | 未测 | 还需观察整个溶解过渡 |
| BUG-014 | 未测 | r2palette.png 可见两排 12 色及下方四项。菜单截图是图层页，未遍查四类语义按钮 |
| BUG-015 | 通过 | 右手柄实走两局 90 秒，r2classicInk.png 的战况条和双方泼墨、r2classicEnd.png、r2againEnd.png 正常，events.txt 没有进程异常 |
| BUG-016 | 阻塞 | r2-ui.log 锁定后空闲接近 60 帧，但未抓到专门合批日志，对战帧率见 063 |
| BUG-017 | 通过 | 单测及 canvas1050b、c，移开光标后撤销，970 × 560 可见区青像素 0，区外无可归因于撤销的新增落点 |
| BUG-018 | 通过 | 输入单测和 ui/cyan.json，300 毫秒落点 189 像素、连续 16 列，上方画布其余区域无青点 |
| BUG-019 | 阻塞 | 设备未佩戴，无法转身复测越界召回 |
| BUG-020 | 未测 | 未轮测三种长按连喷及停笔 |
| BUG-021 | 未测 | 484 毫秒退回一步并停住，未做超过重复阈值的多步长按 |
| BUG-022 | 未测 | 状态测试需补纹理和白模残留目检 |
| BUG-023 | 未测 | r2palette → r2menu → r2menuready，底栏打开菜单，色盘收起后工具箱位于视野中央。2 秒处还在切换，完整显示有延迟 |
| BUG-024 | 未测 | 需观察两次扫描波与锁定波姿态 |
| BUG-025 | 未测 | 单测覆盖底色撤销留细线，设备测两种填色撤销。未做选粉墙与逐步历史 |
| BUG-026 | 通过 | BlankCanvasCoreTest.branchLimitPreservesExplicitAndAutomaticForks |
| BUG-027 | 通过 | scanSessionRejectsLateResultsAfterLockAndResume 与 lockingUsesNewestObservationIncludingRemovedIdsAndLateWorkers，加模拟器补扫锁定 |
| BUG-028 | 通过 | canvas1050b、c 都有折线，撤销为 0，重做恢复。首轮断线另记 119。单测覆盖断口与 AI 插入 |
| BUG-029 | 未测 | 设备核对结束保留原画。还缺清空和载入后的连续撤销 |
| BUG-030 | 通过 | BlankCanvasCoreTest.restoredCellsRetainOwnershipAndDoNotDoubleCountRepainting |
| BUG-031 | 通过 | BlankCanvasCoreTest.battleLocksRulesAndCountsDownUntilActualFinish |
| BUG-032 | 未测 | PrecisionScanTest 验证空态、平面与撤回。r2scan → r2ready → r2first 有进度及锁定图，缺首个无网格提示截图 |
| BUG-033 | 通过 | ui/r2perf1Result.png、r2perf2Result.png 和对应日志。进程 24886 两次开始、自然结束，1,862 和 1,694 面，events.txt 无 ANR |
| BUG-034 | 通过 | ArtworkSafetyTest.longSessionNoWrapAndBoundedHistory 及槽位满载测试 |
| BUG-035 | 未测 | WorkLibraryTest 验证重锁与损坏，设备同进程载入。未验证跨进程恢复 |
| BUG-036 | 通过 | ArtworkSafetyTest 历史内存预算与跨页撤销，作品头部与截断读取 |
| BUG-037 | 未测 | 两次 1,050 毫秒重放均能撤销。未保存该时段的输入计数，r2perf1、2 的输入及音频峰值来自对战 |
| BUG-038 | 未测 | 模拟器逐套切换，仍需地平线和地面观察 |
| BUG-039 | 通过 | MatchPlayTest 涵盖小面积比分、暂停、长帧与双端终局 |
| BUG-040 | 通过 | lintDebug 0 错误，r2dot.png 单落点。canvas1050c 路径中位误差 2.8 px，仅模拟器 |
| BUG-041 | 通过 | MatchPlayTest.spiritsContestOlderLivePatchesOnlyOnceAndForgetThemOnRestart 和 spiritHoldsItsChosenStationAndDoesNotBurstAfterLagOrStun |
| BUG-042 | 未测 | 未进行 GLB 落笔深度比对 |
| BUG-043 | 未测 | 单测和主题切换已核实，未完成指定物件的三次实点观察 |
| BUG-044 | 未测 | InkEditorTest 已过。固定 1,050 毫秒路径首轮形状未达标，次轮通过，详见 119，未确认输入历史为原因 |
| BUG-045 | 未测 | 近处空间笔迹原点有单测，未实点星章 |
| BUG-046 | 阻塞 | r2-ui.log 启动 spatialMs 8095。r2perf1、2 最低可用内存 1203、998 MiB，对战合成器中位 21、20 FPS，未发生冷启动崩溃 |
| BUG-047 | 未测 | 未重新导出同一份 PNG 与 GLB 进行数据比较 |
| BUG-048 | 未测 | ScanPreviewTest 四个更新用例通过，本次卧室为 30 块 |
| BUG-049 | 未测 | 未在受限内存下做跨页撤销并检查回收 |
| BUG-050 | 通过 | WorkLibraryTest 反复查看草稿不轮换，坏写和副本隔离 |
| BUG-051 | 未测 | MatchPlayTest 验证首靶及增益容量。未测逐个增益首帧 |
| BUG-052 | 未测 | 固定折线两次均可撤销重做，一次形状不合格。缺同一输入的异常坐标与时间戳日志 |
| BUG-053 | 通过 | ArtworkSafetyTest 慢写、失败及替换。设备检查退出后笔迹数 |
| BUG-054 | 未测 | PaletteLayoutTest 和 r2two → r2oneundo，484 毫秒只回一步，第一点差异 0 像素。未覆盖全部慢帧和长按 |
| BUG-055 | 阻塞 | 底栏、色盘、图层、对战页、结算已抽看，没有明显方框。缺头显悬停、移出、侧看及禁用态全检 |
| BUG-056 | 未测 | RoomDecorationTest 盆栽与密集座椅已测。未换房间实看 |
| BUG-057 | 阻塞 | 头显固定，不能贴近观察三种主题 |
| BUG-058 | 阻塞 | 未能实测移动遮挡与各模式的交叉流程 |
| BUG-059 | 未测 | 未轮遍小窗口左右手页面 |
| BUG-060 | 未测 | PaletteLayoutTest、模拟器打开和关闭色盘及内部选色通过。未逐个按色块进行界面回放 |
| BUG-061 | 未测 | 未往返切换六组六色并记录帧间隔 |
| BUG-062 | 未测 | 已记录 stopUs、drainUs、stagedUs。未分出碰撞与首帧可交互时间 |
| BUG-063 | 复发 | r2perf1、2 同一进程各三次拖动，应用中位 21.5、20.3 FPS，合成器 21、20。含开局最长间隔 331、320 毫秒 |
| BUG-064 | 通过 | RoomDecorationTest.themedModelsHaveRealDepthAndBoundedGeometry 与 lowDetailLanternsKeepTheirSilhouetteAtLessThanTwoThirdsOfTheCost |
| BUG-065 | 未测 | 低顶及视线有单测。未轮测各主题独立开关 |
| BUG-066 | 未测 | 未逐层观察书架和灯具纹理 |
| BUG-067 | 通过 | canvas1050b、c 移开光标后重做完全相同，固定检查区分别 5171、6566 像素，区外新增 0 |
| BUG-068 | 未测 | r2-emu 顺序切换蓝湾、竹林、星图分别 1676、2526、2740 毫秒。缺重复热切、关闭吊饰与稳定头显合成对照 |
| BUG-069 | 通过 | ISLANDS 单片及 18 切片，单桌 16 点，单件与整类各 4 次。StudioLaunchTest 验证隔开同源目标 |
| BUG-070 | 通过 | MAJORITY 三种顶点顺序一致，配合 StudioLaunchTest 与 RoomDecorationTest 的射线、材质和投票 |
| BUG-071 | 未测 | StudioLaunchTest 每日与普通分离，未跨实际日期重开 |
| BUG-072 | 未测 | 预设双格式有单测，未重启后逐一复画 |
| BUG-073 | 未测 | SupplementalScanTest 与补扫留画测试通过，未全程重开保存核对 |
| BUG-074 | 通过 | StudioLaunchTest.presetsAndWorksKeepLocksAndToolsAcrossBothFormats |
| BUG-075 | 未测 | 未完整切换跨主题作品和草稿 |
| BUG-076 | 未测 | FineToolsTest 覆盖贴面变换，缺四类目标实机复制 |
| BUG-077 | 未测 | WorkLibraryTest 慢写和失败重试已测，未实看保存状态变化 |
| BUG-078 | 未测 | 规则分组及最佳成绩有单测，未完成所有时长和难度 |
| BUG-079 | 未测 | r2battle → r2battleclose 未开局关闭回到创作。缺等人和所有快捷键路径 |
| BUG-080 | 未测 | 未同屋载入后复测镜像约束 |
| BUG-081 | 未测 | 课程步骤有单测，未在首次与重学两条路径点完引导 |
| BUG-082 | 未测 | 已测画板和撤销，缺方向照片与 PNG |
| BUG-083 | 未测 | BoardExhibitTest 纸面正反及遮挡已测，未做跨屋工程导出 |
| BUG-084 | 未测 | StudioLaunchTest 续学与跳过已测，缺完整重启续学 |
| BUG-085 | 未测 | 床和床头柜分类有单测，未分别从调色页点选 |
| BUG-086 | 未测 | 未实摆纸及参考图做内外边界 |
| BUG-087 | 未测 | 多板几何已测，未三板逐一绘制后撤销 |
| BUG-088 | 未测 | 精准命中和得分有运行记录，未比较深浅背景的复盘图 |
| BUG-089 | 未测 | InkEditorTest 退出填色后的长按已测，未串联整段教学 |
| BUG-090 | 未测 | 未在主题预热途中切档 |
| BUG-091 | 未测 | MASK、LEGACY 和 SurfaceAnalysisTest 覆盖共点、单面、导出和双格式。未串联全部历史操作 |
| BUG-092 | 未测 | MASK 直角墙、折角柜、接缝及 DEPTH 80 例通过。未单列床后 21 面所有切片的逐面证据 |
| BUG-093 | 通过 | LABELS 名称 39/39、SDK 25/25。MASK 墙窗、窗帘与门分离，ISLANDS 整类，CHECK import 21/21 |
| BUG-094 | 未测 | 110 个目标与旋转、预览、离线跟随已测。缺演示椅尺寸及逐件 UI 撤销联测 |
| BUG-095 | 阻塞 | 离线卧室、客厅、博物馆 110 个目标经姿态等扰动核对。静置头显未返回实屋相邻摆件 |
| BUG-096 | 通过 | 进程 24886 连续 90、90、30 秒，结算均静置超 10 秒，r2replay、r2againEnd、r2return、r2shortmenu 和 r2perf1Result，未自动跳出 |
| BUG-097 | 未测 | CHECK import 21/21、非等密度单测通过。未重放指定桌面、平墙和直角墙三份原始导入样例 |
| BUG-098 | 阻塞 | AIM SWEEP 固定间隙 10 毫米，1,920 次含 480 落空和 1,440 对准均符合预期。实际提示与微抖待佩戴 |
| BUG-099 | 通过 | SurfaceAnalysisTest.incompleteTrianglesCannotCrashNormalsOrBecomeVisibleOutlines 与 unusedVerticesAreNotRecordedAsSemanticCoverage |
| BUG-100 | 未测 | 未重复两轮从调色页直接返回首击 |
| BUG-101 | 未测 | StudioLaunchTest 检查旧指针和换深度，未在高低帧率逐图比对 |
| BUG-102 | 通过 | semantic-replay.txt 的丢标组移除 10% 标签，固定种子 629，配合 SurfaceAnalysisTest 的未知点、缺口及禁止级联补标 |
| BUG-103 | 通过 | FloorCoverAudit 两处 616、504 面，32 组 COVER 逐组 16/16，无漏染或外溢，含地板反查。边界负例见 SurfaceAnalysisTest |
| BUG-104 | 未测 | r2ready → r2first 模拟器首击 235 毫秒锁定，无需重按。未对照预移动与头显手柄 |
| BUG-105 | 未测 | 画板创建、撤销及重做已测，未覆盖两纸色切换与六分支边界 |
| BUG-106 | 未测 | 已测单进程保存载入，未清空或替换已有用户草稿 |
| BUG-107 | 阻塞 | 模拟器锁定后草稿询问选择稍后，未在佩戴状态观察首次欢迎页 |
| BUG-108 | 阻塞 | MovingRoomTest 与 motion.log 的 40 个模拟目标共 4,880 次姿态通过。固定头显无真实搬动 |
| BUG-109 | 未测 | EraserReturnTest 预设和真白色已测，未遍历菜单最近色 |
| BUG-110 | 阻塞 | RoomWatchTest 和 ForegroundSurfaceTest 有遮挡测试，缺真人与挡板移动 |
| BUG-111 | 阻塞 | MovingRoomTest 人体角点剔除已测。真机未实际走入人员并重载 |
| BUG-112 | 通过 | motion/bedroom_day-r2.txt 与加噪复测的细枝均 10/10。MovingInkTest 的 1 毫米邻面各取 10 片、颜色独立，原笔迹计数 20 |
| BUG-113 | 未测 | r2c-standby 同进程连续待机 322891 毫秒，恢复 locked=true 且 10/10，撤销重做成功。缺跨应用、后台声音与订阅独立测量 |
| BUG-114 | 阻塞 | r2palette、r2space、r2classicEnd 的 55% 画面和 80% 底栏未见明显外方框。缺头显逐眼实物透视观察 |
| BUG-115 | 阻塞 | 试验版已加手部授权入口，头显授权仍为 false。r2d-full 左右合成各 20，杂点 0，UI 拦截通过，未测真人 |
| BUG-116 | 阻塞 | r2-flow 为 4 个平面 0 网格。r2d-full 的补窗预览、确认、撤销和重做通过，模拟器取消正常，实物玻璃和门洞待佩戴 |
| BUG-117 | 阻塞 | HeadsetRegressionTest.controllerTapFiresOnlyOnValidUnsuppressedRelease 通过，仍缺实际手柄轻扣 |
| BUG-118 | 阻塞 | r2-emu 两模式完整通过。r2d-quick 真机占地 14 面，r2d-full 精准 1 次命中。两轮各有因失焦未完成的项目，不合并为一次通过 |
| BUG-119 | 复发 | 快划 1,050 毫秒两轮最长空列 15 和 4，首轮低于验收值。80% 档 1,520 毫秒为 2 空列。未判定背面或真窗帘 |
| BUG-120 | 阻塞 | r2-depth 读到 21 帧其中 11 次变化。r2-flow 连续性不足，views、added、pairFaces 均为 0。合成样本未计入真机融合 |
| BUG-121 | 阻塞 | lintDebug、lintContour 均 0 错误，API 36 读深度通过。缺 API 26 实机入口回退验证 |
| BUG-122 | 通过 | 修复 Java 参数后按相同断言运行 3 个模拟房间与两组噪声条件，motion.log 共 4,880 姿态合格 |


### 评审包 cf0b9785bdc80f39d38afe811884fe9aaf86c638e7dedd58ef5ac80d044e9077

2026 年 12 月 19 日签名参赛版 · PICO Space Pro 与隔离模拟器定向验证。此表只记录同一签名文件上的结果。体验版 395ebbf2 的自动输入、旧模拟器和桌面回放分别附在上方缺陷条目，不能作为本表通过依据。未逐一复现的病例保留待测，部分路径记录实测边界。复核命令为 `python scripts/check_regressions.py --check app/build/distribution/BlankCanvas-Studio.apk`。

B3110 独立安装后回读文件 SHA-256 完全匹配，启动返回成功并打开 PICO 的授权页。17 秒内进程号相同。空间、手部和相机权限均未预先授予。保留授权页交由佩戴者决定。安装包不含测试探针，签名前后开发阶段的自动流程见 BUG-060、062、113、115、128、139、141–147。

| 编号 | 结果 | 本次证据或原因 |
|---|---|---|
| BUG-001 | 未测 | — |
| BUG-002 | 未测 | — |
| BUG-003 | 未测 | — |
| BUG-004 | 未测 | — |
| BUG-005 | 未测 | — |
| BUG-006 | 未测 | — |
| BUG-007 | 未测 | — |
| BUG-008 | 未测 | — |
| BUG-009 | 未测 | — |
| BUG-010 | 未测 | — |
| BUG-011 | 未测 | — |
| BUG-012 | 未测 | — |
| BUG-013 | 未测 | — |
| BUG-014 | 未测 | — |
| BUG-015 | 未测 | — |
| BUG-016 | 未测 | — |
| BUG-017 | 未测 | — |
| BUG-018 | 未测 | — |
| BUG-019 | 未测 | — |
| BUG-020 | 未测 | — |
| BUG-021 | 未测 | — |
| BUG-022 | 未测 | — |
| BUG-023 | 未测 | — |
| BUG-024 | 未测 | — |
| BUG-025 | 未测 | — |
| BUG-026 | 未测 | — |
| BUG-027 | 未测 | — |
| BUG-028 | 未测 | — |
| BUG-029 | 未测 | — |
| BUG-030 | 未测 | — |
| BUG-031 | 未测 | — |
| BUG-032 | 未测 | — |
| BUG-033 | 未测 | — |
| BUG-034 | 未测 | — |
| BUG-035 | 未测 | — |
| BUG-036 | 未测 | — |
| BUG-037 | 未测 | — |
| BUG-038 | 未测 | — |
| BUG-039 | 未测 | — |
| BUG-040 | 未测 | — |
| BUG-041 | 未测 | — |
| BUG-042 | 未测 | — |
| BUG-043 | 未测 | — |
| BUG-044 | 未测 | — |
| BUG-045 | 未测 | — |
| BUG-046 | 未测 | — |
| BUG-047 | 未测 | — |
| BUG-048 | 未测 | — |
| BUG-049 | 未测 | — |
| BUG-050 | 未测 | — |
| BUG-051 | 未测 | — |
| BUG-052 | 未测 | — |
| BUG-053 | 未测 | — |
| BUG-054 | 未测 | — |
| BUG-055 | 未测 | — |
| BUG-056 | 未测 | — |
| BUG-057 | 未测 | — |
| BUG-058 | 未测 | — |
| BUG-059 | 未测 | — |
| BUG-060 | 未测 | — |
| BUG-061 | 未测 | — |
| BUG-062 | 未测 | 隔离模拟器首进画室抬键到锁定 14.309 秒，未做完整分段测量。 |
| BUG-063 | 未测 | — |
| BUG-064 | 未测 | — |
| BUG-065 | 未测 | — |
| BUG-066 | 未测 | — |
| BUG-067 | 未测 | — |
| BUG-068 | 未测 | — |
| BUG-069 | 未测 | — |
| BUG-070 | 未测 | — |
| BUG-071 | 未测 | — |
| BUG-072 | 未测 | — |
| BUG-073 | 未测 | — |
| BUG-074 | 未测 | — |
| BUG-075 | 未测 | — |
| BUG-076 | 未测 | — |
| BUG-077 | 未测 | — |
| BUG-078 | 未测 | — |
| BUG-079 | 未测 | — |
| BUG-080 | 未测 | — |
| BUG-081 | 未测 | — |
| BUG-082 | 未测 | — |
| BUG-083 | 未测 | — |
| BUG-084 | 未测 | — |
| BUG-085 | 未测 | — |
| BUG-086 | 未测 | — |
| BUG-087 | 未测 | — |
| BUG-088 | 未测 | — |
| BUG-089 | 未测 | — |
| BUG-090 | 未测 | — |
| BUG-091 | 未测 | — |
| BUG-092 | 未测 | — |
| BUG-093 | 未测 | — |
| BUG-094 | 未测 | — |
| BUG-095 | 未测 | — |
| BUG-096 | 未测 | — |
| BUG-097 | 未测 | — |
| BUG-098 | 未测 | — |
| BUG-099 | 未测 | — |
| BUG-100 | 未测 | — |
| BUG-101 | 未测 | — |
| BUG-102 | 未测 | — |
| BUG-103 | 未测 | — |
| BUG-104 | 未测 | — |
| BUG-105 | 未测 | — |
| BUG-106 | 未测 | — |
| BUG-107 | 阻塞 | 欢迎页与授权说明叠在一起。拒绝后能选择画室。另见 BUG-148。 |
| BUG-108 | 未测 | — |
| BUG-109 | 未测 | — |
| BUG-110 | 未测 | — |
| BUG-111 | 未测 | — |
| BUG-112 | 未测 | — |
| BUG-113 | 未测 | — |
| BUG-114 | 未测 | — |
| BUG-115 | 阻塞 | 未佩戴。眼前与低处指向稳定性、双手及追踪丢失需本人验证。 |
| BUG-116 | 未测 | — |
| BUG-117 | 未测 | — |
| BUG-118 | 未测 | — |
| BUG-119 | 未测 | — |
| BUG-120 | 阻塞 | 头显按要求保持原位，本签名版空间权限尚待佩戴者选择。 |
| BUG-121 | 未测 | — |
| BUG-122 | 未测 | — |
| BUG-123 | 未测 | — |
| BUG-124 | 未测 | — |
| BUG-125 | 阻塞 | 本签名版未授权相机，暂无中心和边缘同步双目的真机数据。 |
| BUG-126 | 未测 | — |
| BUG-127 | 未测 | — |
| BUG-128 | 阻塞 | 未对准鼠标或算力盒，缺少实体参照和多角度近景。 |
| BUG-129 | 未测 | — |
| BUG-130 | 未测 | 拒绝权限后开场拱窗、载入 62 个物件和在画架上落笔均成功。练习房和画廊切换未复测。 |
| BUG-131 | 未测 | — |
| BUG-132 | 未测 | — |
| BUG-133 | 未测 | — |
| BUG-134 | 未测 | — |
| BUG-135 | 未测 | — |
| BUG-136 | 未测 | — |
| BUG-137 | 阻塞 | 保留真机首次授权状态，未修改相机授权。 |
| BUG-138 | 阻塞 | 相机未启用，独立算法试验的远景数据不能代替本包复测。 |
| BUG-139 | 阻塞 | 本签名版没有带相机的连续房间采集。 |
| BUG-140 | 未测 | — |
| BUG-141 | 未测 | — |
| BUG-142 | 未测 | — |
| BUG-143 | 阻塞 | 需真人指枪与捏合，另需分别验证左右手。 |
| BUG-144 | 阻塞 | 需可走动的真机对照各路径轮廓。 |
| BUG-145 | 阻塞 | 需在本签名版比较无桌面、有效桌面和中途跳过的真机路径。 |
| BUG-146 | 未测 | 模拟器珊瑚色笔迹与 #FF5F3B 一致。尚未验证本包半透明混色与存档后色值。 |
| BUG-147 | 未测 | — |
| BUG-148 | 复发 | 首次发现。无授权冷启动时系统弹窗和欢迎卡文字重叠。见 qa-cf0b9785 的 permission-stable.detail.png。 |
| BUG-149 | 未测 | 在体验版中发现，cf0b9785 未复现该路径。 |


### 评审包 c65681803bcbccd3545579c0266e0cdb76ca3948d3008596171b5e1fc152f622

| 编号 | 结果 | 本次证据或原因 |
|---|---|---|
| BUG-001 | 未测 | — |
| BUG-002 | 未测 | — |
| BUG-003 | 未测 | — |
| BUG-004 | 未测 | — |
| BUG-005 | 未测 | — |
| BUG-006 | 未测 | — |
| BUG-007 | 未测 | — |
| BUG-008 | 未测 | — |
| BUG-009 | 未测 | — |
| BUG-010 | 未测 | — |
| BUG-011 | 未测 | — |
| BUG-012 | 未测 | — |
| BUG-013 | 未测 | — |
| BUG-014 | 未测 | — |
| BUG-015 | 未测 | — |
| BUG-016 | 未测 | — |
| BUG-017 | 未测 | — |
| BUG-018 | 未测 | — |
| BUG-019 | 未测 | — |
| BUG-020 | 未测 | — |
| BUG-021 | 未测 | — |
| BUG-022 | 未测 | — |
| BUG-023 | 未测 | — |
| BUG-024 | 未测 | — |
| BUG-025 | 未测 | — |
| BUG-026 | 未测 | — |
| BUG-027 | 未测 | — |
| BUG-028 | 未测 | — |
| BUG-029 | 未测 | — |
| BUG-030 | 未测 | — |
| BUG-031 | 未测 | — |
| BUG-032 | 未测 | — |
| BUG-033 | 未测 | — |
| BUG-034 | 未测 | — |
| BUG-035 | 通过 | 模拟器普通退出后跨进程恢复原画室的蓝笔筒及四色帆船。未测异常中断。 |
| BUG-036 | 未测 | — |
| BUG-037 | 未测 | — |
| BUG-038 | 未测 | — |
| BUG-039 | 未测 | — |
| BUG-040 | 未测 | — |
| BUG-041 | 未测 | — |
| BUG-042 | 未测 | — |
| BUG-043 | 未测 | — |
| BUG-044 | 未测 | — |
| BUG-045 | 未测 | — |
| BUG-046 | 未测 | — |
| BUG-047 | 未测 | — |
| BUG-048 | 未测 | — |
| BUG-049 | 未测 | — |
| BUG-050 | 未测 | — |
| BUG-051 | 未测 | — |
| BUG-052 | 阻塞 | 模拟器快画拖动有额外线段，另一段拖动来自底栏。历史点是否为成因待核。 |
| BUG-053 | 未测 | — |
| BUG-054 | 未测 | — |
| BUG-055 | 未测 | — |
| BUG-056 | 未测 | — |
| BUG-057 | 未测 | — |
| BUG-058 | 未测 | — |
| BUG-059 | 未测 | — |
| BUG-060 | 未测 | — |
| BUG-061 | 未测 | — |
| BUG-062 | 未测 | — |
| BUG-063 | 未测 | — |
| BUG-064 | 未测 | — |
| BUG-065 | 未测 | — |
| BUG-066 | 未测 | — |
| BUG-067 | 未测 | — |
| BUG-068 | 未测 | — |
| BUG-069 | 未测 | — |
| BUG-070 | 未测 | — |
| BUG-071 | 未测 | — |
| BUG-072 | 未测 | — |
| BUG-073 | 未测 | — |
| BUG-074 | 未测 | — |
| BUG-075 | 未测 | — |
| BUG-076 | 未测 | — |
| BUG-077 | 通过 | 模拟器保留自动草稿并成功恢复，作品库有对应时间。未测写失败和慢盘。 |
| BUG-078 | 未测 | — |
| BUG-079 | 未测 | — |
| BUG-080 | 未测 | — |
| BUG-081 | 未测 | — |
| BUG-082 | 未测 | — |
| BUG-083 | 未测 | — |
| BUG-084 | 未测 | — |
| BUG-085 | 未测 | — |
| BUG-086 | 未测 | — |
| BUG-087 | 未测 | — |
| BUG-088 | 未测 | — |
| BUG-089 | 未测 | — |
| BUG-090 | 未测 | — |
| BUG-091 | 未测 | — |
| BUG-092 | 未测 | — |
| BUG-093 | 未测 | — |
| BUG-094 | 未测 | — |
| BUG-095 | 未测 | — |
| BUG-096 | 未测 | — |
| BUG-097 | 未测 | — |
| BUG-098 | 未测 | — |
| BUG-099 | 未测 | — |
| BUG-100 | 未测 | — |
| BUG-101 | 未测 | — |
| BUG-102 | 未测 | — |
| BUG-103 | 未测 | — |
| BUG-104 | 阻塞 | 首点画室未进入，日志无首对按下抬起事件，移动后重试成功。非旧锁定序列。 |
| BUG-105 | 未测 | — |
| BUG-106 | 通过 | 手动作品跨进程恢复青色笔筒。遮挡区外画架像素差为零，未覆盖跨主题。 |
| BUG-107 | 通过 | 临时模拟器无权限首屏欢迎卡及两个入口可见。 |
| BUG-108 | 未测 | — |
| BUG-109 | 未测 | — |
| BUG-110 | 未测 | — |
| BUG-111 | 未测 | — |
| BUG-112 | 未测 | — |
| BUG-113 | 未测 | — |
| BUG-114 | 未测 | — |
| BUG-115 | 未测 | — |
| BUG-116 | 未测 | — |
| BUG-117 | 未测 | — |
| BUG-118 | 未测 | — |
| BUG-119 | 未测 | — |
| BUG-120 | 未测 | — |
| BUG-121 | 未测 | — |
| BUG-122 | 未测 | — |
| BUG-123 | 未测 | — |
| BUG-124 | 未测 | — |
| BUG-125 | 未测 | — |
| BUG-126 | 未测 | — |
| BUG-127 | 未测 | — |
| BUG-128 | 未测 | — |
| BUG-129 | 未测 | — |
| BUG-130 | 阻塞 | 初次进海滨画室可用，未覆盖已锁定卧室后切换。 |
| BUG-131 | 未测 | — |
| BUG-132 | 未测 | — |
| BUG-133 | 未测 | — |
| BUG-134 | 未测 | — |
| BUG-135 | 未测 | — |
| BUG-136 | 未测 | — |
| BUG-137 | 未测 | — |
| BUG-138 | 未测 | — |
| BUG-139 | 未测 | — |
| BUG-140 | 未测 | — |
| BUG-141 | 未测 | — |
| BUG-142 | 通过 | 沙盘底栏缩小、旋转、放大、复位、回到创作并撤销通过。双手未测。 |
| BUG-143 | 未测 | — |
| BUG-144 | 未测 | — |
| BUG-145 | 未测 | — |
| BUG-146 | 未测 | — |
| BUG-147 | 未测 | — |
| BUG-148 | 通过 | 全新安装后无弹窗。点击扫描房间才出现单一授权框，拒绝回到可用首页，再进画室可恢复草稿。仅模拟器。 |
| BUG-149 | 未测 | — |


### 评审包 8dc61b0dc59c768f4d14afdc6960f5c2f53c84e76d50bbb88a685f5816f8ea2e

| 编号 | 结果 | 本次证据或原因 |
|---|---|---|
| BUG-001 | 未测 | — |
| BUG-002 | 未测 | — |
| BUG-003 | 未测 | — |
| BUG-004 | 未测 | — |
| BUG-005 | 未测 | — |
| BUG-006 | 未测 | — |
| BUG-007 | 未测 | — |
| BUG-008 | 未测 | — |
| BUG-009 | 未测 | — |
| BUG-010 | 未测 | — |
| BUG-011 | 未测 | — |
| BUG-012 | 未测 | — |
| BUG-013 | 未测 | — |
| BUG-014 | 未测 | — |
| BUG-015 | 未测 | — |
| BUG-016 | 未测 | — |
| BUG-017 | 未测 | — |
| BUG-018 | 未测 | — |
| BUG-019 | 未测 | — |
| BUG-020 | 未测 | — |
| BUG-021 | 未测 | — |
| BUG-022 | 未测 | — |
| BUG-023 | 未测 | — |
| BUG-024 | 未测 | — |
| BUG-025 | 未测 | — |
| BUG-026 | 未测 | — |
| BUG-027 | 未测 | — |
| BUG-028 | 未测 | — |
| BUG-029 | 未测 | — |
| BUG-030 | 未测 | — |
| BUG-031 | 未测 | — |
| BUG-032 | 未测 | — |
| BUG-033 | 未测 | — |
| BUG-034 | 未测 | — |
| BUG-035 | 未测 | — |
| BUG-036 | 未测 | — |
| BUG-037 | 未测 | — |
| BUG-038 | 未测 | — |
| BUG-039 | 未测 | — |
| BUG-040 | 未测 | — |
| BUG-041 | 未测 | — |
| BUG-042 | 未测 | — |
| BUG-043 | 未测 | — |
| BUG-044 | 未测 | — |
| BUG-045 | 未测 | — |
| BUG-046 | 未测 | — |
| BUG-047 | 未测 | — |
| BUG-048 | 未测 | — |
| BUG-049 | 未测 | — |
| BUG-050 | 未测 | — |
| BUG-051 | 未测 | — |
| BUG-052 | 未测 | — |
| BUG-053 | 未测 | — |
| BUG-054 | 未测 | — |
| BUG-055 | 未测 | — |
| BUG-056 | 未测 | — |
| BUG-057 | 未测 | — |
| BUG-058 | 未测 | — |
| BUG-059 | 未测 | — |
| BUG-060 | 未测 | — |
| BUG-061 | 未测 | — |
| BUG-062 | 未测 | — |
| BUG-063 | 未测 | — |
| BUG-064 | 未测 | — |
| BUG-065 | 未测 | — |
| BUG-066 | 未测 | — |
| BUG-067 | 未测 | — |
| BUG-068 | 未测 | — |
| BUG-069 | 未测 | — |
| BUG-070 | 未测 | — |
| BUG-071 | 未测 | — |
| BUG-072 | 未测 | — |
| BUG-073 | 未测 | — |
| BUG-074 | 未测 | — |
| BUG-075 | 未测 | — |
| BUG-076 | 未测 | — |
| BUG-077 | 未测 | — |
| BUG-078 | 未测 | — |
| BUG-079 | 未测 | — |
| BUG-080 | 未测 | — |
| BUG-081 | 未测 | — |
| BUG-082 | 未测 | — |
| BUG-083 | 未测 | — |
| BUG-084 | 未测 | — |
| BUG-085 | 未测 | — |
| BUG-086 | 未测 | — |
| BUG-087 | 未测 | — |
| BUG-088 | 未测 | — |
| BUG-089 | 未测 | — |
| BUG-090 | 未测 | — |
| BUG-091 | 未测 | — |
| BUG-092 | 未测 | — |
| BUG-093 | 未测 | — |
| BUG-094 | 未测 | — |
| BUG-095 | 未测 | — |
| BUG-096 | 未测 | — |
| BUG-097 | 未测 | — |
| BUG-098 | 未测 | — |
| BUG-099 | 未测 | — |
| BUG-100 | 未测 | — |
| BUG-101 | 未测 | — |
| BUG-102 | 未测 | — |
| BUG-103 | 未测 | — |
| BUG-104 | 阻塞 | 本轮只读模拟器两次启动时主机余量不足，安装前退出。待后续签名包复验。 |
| BUG-105 | 未测 | — |
| BUG-106 | 未测 | — |
| BUG-107 | 阻塞 | 本轮只读模拟器两次启动时主机余量不足，安装前退出。待后续签名包复验。 |
| BUG-108 | 未测 | — |
| BUG-109 | 未测 | — |
| BUG-110 | 未测 | — |
| BUG-111 | 未测 | — |
| BUG-112 | 未测 | — |
| BUG-113 | 未测 | — |
| BUG-114 | 未测 | — |
| BUG-115 | 未测 | — |
| BUG-116 | 未测 | — |
| BUG-117 | 未测 | — |
| BUG-118 | 未测 | — |
| BUG-119 | 未测 | — |
| BUG-120 | 未测 | — |
| BUG-121 | 未测 | — |
| BUG-122 | 未测 | — |
| BUG-123 | 未测 | — |
| BUG-124 | 未测 | — |
| BUG-125 | 未测 | — |
| BUG-126 | 未测 | — |
| BUG-127 | 未测 | — |
| BUG-128 | 未测 | — |
| BUG-129 | 未测 | — |
| BUG-130 | 未测 | — |
| BUG-131 | 未测 | — |
| BUG-132 | 未测 | — |
| BUG-133 | 未测 | — |
| BUG-134 | 未测 | — |
| BUG-135 | 未测 | — |
| BUG-136 | 未测 | — |
| BUG-137 | 未测 | — |
| BUG-138 | 未测 | — |
| BUG-139 | 未测 | — |
| BUG-140 | 未测 | — |
| BUG-141 | 未测 | — |
| BUG-142 | 未测 | — |
| BUG-143 | 未测 | — |
| BUG-144 | 未测 | — |
| BUG-145 | 未测 | — |
| BUG-146 | 未测 | — |
| BUG-147 | 未测 | — |
| BUG-148 | 阻塞 | 本轮只读模拟器两次启动时主机余量不足，安装前退出。待后续签名包复验。 |
| BUG-149 | 未测 | — |
| BUG-150 | 未测 | — |
| BUG-151 | 阻塞 | 本轮只读模拟器两次启动时主机余量不足，安装前退出。待后续签名包复验。 |
| BUG-152 | 阻塞 | 模拟器未成功启动，且无法验证真人接触与透视切换。 |
| BUG-153 | 阻塞 | 本轮只读模拟器两次启动时主机余量不足，安装前退出。待后续签名包复验。 |
| BUG-154 | 未测 | 本包为独立本地签名测试包，与平台从 Git 提交构建的标准版分开验收。 |
| BUG-155 | 未测 | — |
| BUG-156 | 未测 | — |
| BUG-157 | 未测 | — |
| BUG-158 | 未测 | — |
| BUG-159 | 未测 | — |
| BUG-160 | 未测 | — |
| BUG-161 | 未测 | — |
| BUG-162 | 未测 | — |
| BUG-163 | 未测 | — |
| BUG-164 | 未测 | — |
