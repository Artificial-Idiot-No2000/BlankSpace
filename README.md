# 零色空间 · BlankCanvas Studio

> 把房间变成可以涂色的立体画布——剥离现实的杂乱色彩，只保留纯白空间与物体轮廓，让每一笔光影与颜料都成为主角。

[快速上手](https://www.google.com/search?q=docs%2FQUICKSTART_ZH.md) · [完整使用指南](https://www.google.com/search?q=docs%2FSTUDIO_GUIDE_ZH.md) · [历史问题与回归](https://www.google.com/search?q=docs%2FQA_ACCEPTANCE_CHECKLIST.md) · [应用源码许可](https://www.google.com/search?q=LICENSE)



*以上是由同一份海滨画室模型直接渲染的构图示意，实际视角、色调与手势交互取决于运行设备。*

---

## 这是什么？

**零色空间（BlankCanvas Studio）** 是一款面向 PICO Space Pro / PICO OS 6 的原生空间创作应用（基于 Kotlin、Spatial Compose 与 PICO Spatial SDK 6.3.4）。

你可以沿着桌沿画一条会发光的藤蔓、只给椅垫换一种材质和颜色，或在空中画出一条绕过家具的星河。画错了随时撤销，保存后可以随时回到作品继续创作，也能在不同版本之间切换与导出。

---

## 两条创作路径，同一套空间工具

| 创作路径 | 适用场景 | 核心能力 |
| --- | --- | --- |
| **自己的房间** | 已授权空间数据的真机环境 | 环顾四周直接锁定已有网格，或开启**行走精扫**（按准星引导平视环顾、斜下补看、多角度复看近景）；支持头显本机融合或通过 USB 交给电脑做标准融合 / 多视角校正；桌面物件先预览确认再加入画布，局部补面与桌上物件拥有独立取景模式。 |
| **海滨画室（Atelier）** | 模拟器体验、无空间权限或开箱即画 | 点击开场拱窗直接进入；内置 **62 个可绘物件**、**307 个独立分区**与独立海景；支持原色 / 白模切换、部件换材质、双手缩放旋转只读沙盘。 |

两条路径共享完整的空间创作与玩法体系：
- **输入方式**：同时支持手柄与手部追踪。
- **涂绘与编辑**：贴面笔迹、空中笔迹、图层、画板、选区编辑、整件与部件填色、材质笔、动态笔迹（花朵、萤火、波浪等）。
- **独立多窗口**：工具箱、作品库与结果面板独立于主 3D 画布，不遮挡视野。
- **轻竞技玩法**：内置**经典占地**与**精准射击**模式，支持局域网对战。

---

## 一分钟快速试画

打开应用即可直接体验完整创作流程，无需空间权限：

1. 进入 **海滨画室 → 作品库 → 导入与示例**，点击 **「用示例新建作品」**。
2. 在 **「星河帆船」** 中打开立体预览，回放笔迹，观察花朵、萤火与波浪的动态效果。
3. 返回作品库载入画布，换用星河笔在空中添一轮月亮。
4. 保存为新版本，可分别导出两个版本的作品。

*说明：可编辑的帆船工程及上方示意图来自同一次 PICO 模拟器创作。工程文件仅保存虚拟画室中的笔迹与画布设置，不包含相机照片；示例仅在新建时生成独立副本。*

---

## 快速构建与运行

### 环境要求

- **JDK 17**（配置 `JAVA_HOME`）
- **Android SDK 35**、Platform Tools 与 Android Build Tools 35（配置 `ANDROID_HOME`）
- **Gradle 8.10.2**（仓库根目录已附带可执行 Gradle Wrapper）
- 也可直接用 Android Studio 打开项目。首次解析 Gradle、AndroidX 与 PICO Spatial SDK `6.3.4` 依赖需要联网，本地已有完整缓存时可附加 `--offline`。

### Vibe Lab 标准构建

标准 Android 构建（`debug` / `release` / `benchmark`）默认使用原生深度、头显本机融合与可选 USB 电脑重建，**不需要**私钥、相机照片、模型下载脚本或额外本地配置：

```bash
./gradlew :app:assembleDebug
# 或
./gradlew :app:assembleRelease
```

Release 产物由分发方签名。首次体验可直接进入海滨画室，仅在选择扫描自己的房间时才会请求空间权限。额外的 NVIDIA 双目深度校验独立隔离在 `contour` 构建中，不影响标准构建的任何创作、材质与保存功能。

### 构建命令速查（Windows PowerShell）

| 用途 | 命令 | 包名 |
| --- | --- | --- |
| 开发与轻量回归 | `.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug` | `com.blankcanvas.spatial` |
| 模拟器体验 | `.\gradlew.bat :app:assembleBenchmark` | `com.blankcanvas.spatial` |
| 含可选双目模型的真机试用 | `.\gradlew.bat :app:testContourUnitTest :app:assembleContour` | `com.blankcanvas.spatial.contour` |
| 独立签名发行 | `.\scripts\build_distribution.ps1` | `com.blankcanvas.spatial.studio` |

> **安装提示**：调试包（`debug`）与体验包（`benchmark`）共用同一应用数据目录，覆盖安装前请先保存作品；试用包（`contour`）与发行版（`studio`）各自拥有独立的数据目录与权限。

### 在 PICO 模拟器中运行

将环境变量 `PICO_EMULATOR_DIR` 指向包含 `start-emulator.bat` 的模拟器安装目录，然后双击仓库根目录的 `Play-BlankCanvas.cmd` 启动；也可手动安装 `app/build/outputs/apk/<构建类型>/` 下生成的 APK。

### 可选：本地双目深度模型（`contour` 构建）

普通开发包无需此步骤。构建 `contour` 或发行版前，先校验离线文件：

```bash
python scripts/prepare_stereo.py
```

若当前仅拉取了源码，可按固定版本下载并校验模型与运行库（默认目录 `verification/stereo-feasibility/`）：

```bash
python scripts/prepare_stereo.py --fetch
```

两份二进制文件已从 Git 排除，二次分发或开源时请保留 `scripts/prepare_stereo.py` 下载脚本与第三方声明。

### 独立签名发行

首次为自有渠道签名时，在 Windows 下运行：

```powershell
.\scripts\build_distribution.ps1 -NewKey
```

脚本会生成专用 PKCS12 密钥并用当前 Windows 账户保护口令，输出至 `app/build/distribution/BlankCanvas-Studio.apk`。后续打包省略 `-NewKey` 即可（请单独妥善备份密钥与口令，切勿随源码或安装包分发）。

若已有发行密钥（别名 `studio`），可通过环境变量直接构建：

```powershell
# 预先设置 STUDIO_SIGNING_FILE 与 STUDIO_SIGNING_PASSWORD
.\gradlew.bat -PstudioDistribution :app:assembleContour
```

*注：签名脚本不包含商店上传或发布流程。*

---

## 设备回归与隔离验证

仓库提供了面向 `contour` 构建的隔离探针（`studioProbe`）与自动化回归脚本：

```bash
.\gradlew.bat --max-workers=1 -PstudioProbe :app:assembleContour :app:assembleContourAndroidTest
python scripts/check_headset.py YOUR_SERIAL atelier.log --profile atelier --install
python scripts/check_headset.py YOUR_SERIAL lab.log --profile lab
python scripts/check_headset.py YOUR_SERIAL pc.log --profile pc --pc-fixture exact
```

使用说明：
- 测试前请先保存并退出试用包，确保设备由测试独占；各项 profile 分开运行，首次运行加 `--install`。
- `atelier` 会唤醒屏幕并验证画室流程；`lab` 验证大墙、整屋、桌上物件与无桌面预检；`pc` 等待电脑端回传时，在另一终端输入本次编号，加 `--pc-fixture jitter` 可检验固定扰动。
- 以上配置均基于虚拟场景或合成深度，不能替代真实房间的几何精度与佩戴手感评估。测试完成后请及时熄屏；正式发行版不包含测试入口。

---

## 工程结构

| 路径 | 核心职责 |
| --- | --- |
| `app/src/main/java/com/blankcanvas/spatial/core/scan` | 取景引导、行走精扫、房间对齐、桌面物件候选、临时预览与电脑回传校验 |
| `app/src/main/java/com/blankcanvas/spatial/core/mesh` | 双源网格抽象（真机 / 画室）、轮廓渲染、材质与语义分区、自定义房间加载 |
| `app/src/main/java/com/blankcanvas/spatial/core/paint` | 顶点涂色引擎、射线 BVH 与空间哈希、画板、动态笔迹、作品库与导出 |
| `app/src/main/java/com/blankcanvas/spatial/ui` 与 `ui/stage` | 主空间舞台、手柄与手部追踪输入、独立工具箱/结果窗口与扫描引导 UI |
| `app/src/contour` 与 `app/src/withoutStereoAI` | 可选端侧双目深度推理（ONNX Runtime）与无模型构建的源码隔离 |
| `app/src/test`、`app/src/studioProbe`、`app/src/scanFixture` | JVM 单元测试、隔离设备回归探针与扫描测试夹具 |
| `authoring/`、`scripts/` | 离线画室建模与图标生成工具、双目模型准备、签名打包与设备回归脚本 |
| `docs/` | 快速上手、完整使用指南、QA 验收清单与画室示意图 |

---

## 开源二次开发指南

### 1. 导入自定义 JSON 或 `.obj` 房间网格

使用 `CustomRoomLoader` 可快速配置自定义可涂色空间。

**声明式 JSON 房间**（参考内置示例 `app/src/main/assets/rooms/gallery_studio.json`）：

```json
{
  "roomName": "My Custom Studio",
  "subdivisionStep": 0.10,
  "boxes": [
    { "id": "my_desk", "label": "TABLE", "center": [0.0, 0.45, -1.4], "size": [1.2, 0.9, 0.7] }
  ]
}
```

调用 `CustomRoomLoader.parseRoomJson(jsonText)` 即可生成均匀细分、自带轮廓线与语义标签的 `List<SpatialMeshChunkData>`。JSON 优先读取 `label`，未提供时尝试从 `id` 推断。

**Wavefront `.obj` 模型**：在 `.obj` 中用 `o` 或 `g` 命名语义分组（如 `o table_main`、`g wall_left`），调用 `CustomRoomLoader.parseObjMesh(objText, maxEdgeLength = 0.12f)`，引擎会自动对大三角形做重心细分并识别语义标签；若子分组仅含材质名，会自动回退到所属对象名，同名材质可复用于不同对象。

### 2. 扩展自定义笔刷 / 喷头规则

实现 `BrushRule` 函数式接口并注册到 `VertexPaintEngine`：

```kotlin
val ringStampRule = BrushRule { impactPos, vertexPos, radiusMeters, _ ->
    val dist = (vertexPos - impactPos).length()
    if (dist in (radiusMeters * 0.55f)..radiusMeters) 1.0f else 0f
}
BlankCanvasCoordinator.paintEngine.registerBrushRule(BrushType.PRECISION, ringStampRule)
```

---

## 权限、隐私与已知边界

- **应用权限**：`SPATIAL_DATA` 仅用于真机房间扫描；`HAND_TRACKING`（可选）用于手部追踪绘制；`INTERNET` 仅用于主动发起的局域网对战。
- **本地优先与隐私**：电脑重建全程通过本地文件与已授权 USB 设备完成，无需云端服务。录入、保存或导出真实房间网格前，请留意环境中可能包含的个人物品信息。
- **已知边界**：真实房间扫描仍受遮挡、镜面反射、薄结构与小物件漏检等物理限制影响；动态感知目前属于试验功能。
