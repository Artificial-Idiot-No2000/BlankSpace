# BlankCanvas（白界涂鸦 / 白幕争锋）

> **参赛赛道**：[PICO Space Program 2026 中国区开发者大赛](https://spaceprogram-cn.picoxr.com/) — PICO Spatial 空间应用赛道  
> **目标平台**：PICO OS 6 / PICO Space Pro（Android Studio + Kotlin Compose + PICO Spatial SDK `6.3.4`）  
> **开源协议**：Apache-2.0（内置自定义房间导入接口与自定义喷头规则扩展接口，欢迎二次开发）

---

## 项目简介

**BlankCanvas** 是一款基于 **Spatial Mesh 空间网格** 与 **多窗口协同** 的 MR 创意涂鸦与轻竞技空间应用。进入应用后，用户所处的真实房间（真机 `MeshTrackingManager`）或高精度细分标准演练白模房间（PICO Emulator）会瞬间重构为 **“纯白表面 + 深色几何轮廓线”** 的极简白界画布：

1. **自由涂鸦模式（Creative Canvas）**
   - 手柄 / 手势 / 模拟器射线瞄准任意物体表面连续喷涂，伴随 3D 飞溅粒子与 `ObjectAudioComponent` 空间音效。
   - 支持 **精准笔刷 / 散弹喷雾 / 颜料炸弹** 三种喷头形态与 **小 / 中 / 大** 三档尺寸，内置 10 色高饱和调色盘 + 漂白橡皮。
   - **语义一键填色（亮点）**：基于逐顶点 `SemanticCategory`（自动映射真机 `SemanticLabelType`），开启后点击书桌、沙发、墙面或地面即可瞬间整块染色。
   - 支持一键 **漂白重置** 与 **本地 JSON 空间涂色快照保存 / 载入**。
2. **白界争锋模式（90s Player vs AI Territory Battle）**
   - 玩家（电光青）vs 1–2 只发光 3D **AI 颜料精灵**（霓虹品红）展开 90 秒限时占地战，支持 3 档难度与 3 套阵营配色。
   - 玩家颜料枪直接命中 AI 精灵累计 **3 次** 触发 **“颜料爆裂（Paint Burst）”**——精灵眩晕 3 秒并在原地炸出大片玩家阵营颜色！
   - 基于所有可涂色三角形的 **真实几何面积（$A_i = \frac{1}{2}|(v_1-v_0)\times(v_2-v_0)|$）** 进行 $O(1)$ 增量统计，结束后弹出 S/A/B/C 结算窗并释放空间礼花粒子。

---

## 多窗口空间 UI 架构（Cloud Crystal 质感）

采用 `DefaultStage`（Full Space 3D 主空间）+ 3 个独立 `WindowContainer`（Jetpack Compose + `PicoTheme` + `backgroundMaterial` + `Vibrant`）：

| 空间容器 | ID | 职责 |
|---|---|---|
| **白界主空间** | `BlankCanvasStage` (`DefaultStage`) | 双层白模与轮廓渲染、实时动态顶点色更新、飞溅粒子、AI 颜料精灵、空间音效 |
| **工具箱窗** | `blankcanvas_toolbox` | 模式切换、10 色调色盘、喷头/尺寸、语义一键填色、漂白重置、模拟器/真机网格源切换 |
| **战况与语义仪表盘窗** | `blankcanvas_hud` | 90 秒倒计时、双方涂色面积实时拔河进度条、AI 精灵命中/眩晕状态、分语义（墙面/地面/桌面/家具）面积进度 |
| **结算与画廊窗** | `blankcanvas_result` | 胜负与 S/A/B/C 评级、再来一局、本地 JSON 空间作品快照保存/读取/删除 |

---

## 快速构建与运行

### 环境要求
- Android Studio Ladybug / Meerkat 或更高版本 + JDK 11–21
- Android SDK `compileSdk = 35`
- PICO Spatial SDK `6.3.4`（已配置 Volcengine Maven 仓库，Gradle 自动拉取）

### 命令行构建与单元测试
```bash
# 运行全部核心模块单元测试（空间哈希、精确面积统计、语义填色、JSON 快照、OBJ/JSON 导入、AI 精灵与对战状态机）
./gradlew testDebugUnitTest

# 构建 PICO OS 6 / PICO Space Pro Debug APK
./gradlew assembleDebug
```
生成的 APK 位于 `app/build/outputs/apk/debug/app-debug.apk`，可直接安装至 **PICO Emulator** 或 **PICO Space Pro** 真机运行。

### 模拟器与真机无缝切换
- **PICO Emulator**：启动后自动检测模拟器环境，立即加载 `MockRoomMeshSource` 高密度细分标准房间（书桌、沙发、座椅、落地灯、书架、墙面、地面、天花板）。
- **PICO Space Pro 真机**：启动时自动申请 `com.picovr.permission.SPATIAL_DATA` 权限，接入 `MeshTrackingManager` + `MeshAnchor`（实时读取 `vertices`、`indices` 与 `semantics`），点击工具箱「锁定空间」后冻结网格并释放感知算力。
- 工具箱底部亦支持随时手动切换：**自动检测 / 演练房间 / 真机网格 / 画廊 JSON**。

---

## 开源二次开发指南

### 1. 导入自定义 `.obj` 或 JSON 房间网格
使用 [`CustomRoomLoader`](app/src/main/java/com/blankcanvas/spatial/core/mesh/CustomRoomLoader.kt) 可将任意自定义空间导入为可涂色白界房间：

- **声明式 JSON 房间**（参考内置示例 [`app/src/main/assets/rooms/gallery_studio.json`](app/src/main/assets/rooms/gallery_studio.json)）：
  ```json
  {
    "roomName": "My Custom Studio",
    "subdivisionStep": 0.10,
    "boxes": [
      { "id": "my_desk", "label": "TABLE", "center": [0.0, 0.45, -1.4], "size": [1.2, 0.9, 0.7] }
    ]
  }
  ```
  调用 `CustomRoomLoader.parseRoomJson(jsonText)` 即可获得均匀细分、自带轮廓线与语义标签的 `List<SpatialMeshChunkData>`。
- **Wavefront `.obj` 模型**：
  在 `.obj` 中用 `o` 或 `g` 命名语义分组（如 `o table_main`、`g wall_left`），调用 `CustomRoomLoader.parseObjMesh(objText, maxEdgeLength = 0.12f)`，引擎会自动对大三角形进行重心细分并识别语义标签。

### 2. 新增自定义喷头 / 笔刷规则
实现 [`BrushRule`](app/src/main/java/com/blankcanvas/spatial/core/paint/PaintTypes.kt) 函数式接口并注册到 `VertexPaintEngine`：
```kotlin
val ringStampRule = BrushRule { impactPos, vertexPos, radiusMeters, _ ->
    val dist = (vertexPos - impactPos).length()
    if (dist in (radiusMeters * 0.55f)..radiusMeters) 1.0f else 0f
}
BlankCanvasCoordinator.paintEngine.registerBrushRule(BrushType.PRECISION, ringStampRule)
```

---

## 60 秒路演演示脚本参考

1. `0–10s`：启动进入纯白轮廓空间，展示三块 Cloud Crystal 毛玻璃空间窗口协同排布。
2. `10–25s`：自由涂鸦模式，展示射线喷涂飞溅粒子 + 切换明黄色开启 **语义一键填色** 一秒染亮整张白桌。
3. `25–50s`：切入 **白界争锋**，与霓虹品红 AI 颜料精灵激烈占地，连续命中 3 次触发 **颜料爆裂** 眩晕与大片反杀，右上角仪表盘实时跳动真实面积百分比。
4. `50–60s`：结算弹出 S 级评价窗与空间礼花，演示保存 JSON 快照与真机 `MeshTrackingManager` 无缝兼容架构。
