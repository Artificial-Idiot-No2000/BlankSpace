# 零色空间　BlankCanvas Studio

把房间变成可以涂色的立体画布。沿着桌沿画一条会发光的藤蔓，只给椅垫换一种颜色，或在空中画出一条绕过家具的星河。第一次画错了也可以撤销，保存后还能回到作品继续画。

**[快速上手](docs/QUICKSTART_ZH.md)** · [完整使用指南](docs/STUDIO_GUIDE_ZH.md) · [电脑重建](scripts/pc_rebuild.md) · [历史问题与回归](docs/QA_ACCEPTANCE_CHECKLIST.md) · [应用源码许可](LICENSE)

![海滨画室离线模型预览](docs/atelier.png)

*以上是由同一份画室模型直接渲染的构图示意。实际视角、色调与手势交互取决于运行设备。*

## 两条创作路径

- **自己的房间**　授权空间数据后环顾四周，直接锁定已有网格或开启行走精扫。跟着[准星引导](docs/STUDIO_GUIDE_ZH.md#跟着准星完成一圈取景)平视环顾、斜下补看，再从不同位置复看近景。深度和位姿可在头显融合，也可通过 USB 交给自己的电脑。在电脑向导中选标准融合，或对多角度看过的近景尝试多视角校正。走动过程中发现的桌面物件需要先预览，确认后加入画布。局部补面和桌上物件有独立的取景模式。
- **海滨画室**　点开场拱窗即可进入。场景包含 62 个可绘物件、307 个分区和独立海景。可以切换原色或白模、给部件换材质、通过双手缩放和转动只读沙盘。空间权限不可用时仍能创作。
- **相同的工具**　支持手柄、手部追踪、贴面与空中笔迹、图层、画板、选区编辑、整件和部件填色、材质笔、动态笔迹、作品库与导出。工具箱、结果与作品窗口独立于画布。另含经典占地与精准射击。

## 一分钟试画

进入「海滨画室 → 作品库 → 导入与示例」，点「用示例新建作品」。在「星河帆船」里打开立体预览，回放笔迹，观察花朵、萤火和波浪。再回到作品库载入画布，用星河笔添一轮月亮。保存新版本后可分别导出两个版本。

<a href="app/src/main/assets/examples/Seaside-Sailboat.png"><img src="app/src/main/assets/examples/Seaside-Sailboat.png" width="248" alt="星河帆船在模拟器画架上的实测画面"></a>

[可编辑的帆船工程](app/src/main/assets/examples/Seaside-Sailboat.bcp)及上图来自同一次 PICO 模拟器创作。文件只含虚拟画室中的笔迹和画布设置，无相机照片。示例仅在选择新建时生成独立副本。

## Vibe Lab 构建

仓库根目录包含可执行的 Gradle Wrapper。标准 Android 构建使用原生深度、本机融合与可选 USB 电脑重建，不需要私钥、相机照片、模型下载脚本或本地配置文件。使用 `./gradlew :app:assembleDebug` 或 `./gradlew :app:assembleRelease`。Release 产物由分发方签名。首次体验可以直接进入海滨画室。选择扫描自己的房间时才会请求空间权限。

额外的 NVIDIA 双目深度校验走独立的 contour 构建，模型与许可获取方式见下文。它不影响标准构建的创作、材料和保存功能。

## 快速构建

准备 JDK 17、Android SDK 35、Platform Tools 和 Android Build Tools 35。使用项目内 Gradle 8.10.2 Wrapper。设置 `JAVA_HOME` 与 `ANDROID_HOME`，也可用 Android Studio 打开项目。首次解析 Gradle、AndroidX 和 PICO Spatial SDK 6.3.4 依赖需要访问配置的仓库，已有完整缓存时可加 `--offline`。以下命令在仓库根目录用 PowerShell 执行。

| 用途 | 命令 | 包名 |
| --- | --- | --- |
| 开发、轻量回归 | `.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug` | `com.blankcanvas.spatial` |
| 模拟器体验 | `.\gradlew.bat :app:assembleBenchmark` | `com.blankcanvas.spatial` |
| 含可选双目模型的真机试用 | `.\gradlew.bat :app:testContourUnitTest :app:assembleContour` | `com.blankcanvas.spatial.contour` |
| 独立签名发行 | `.\scripts\build_distribution.ps1` | `com.blankcanvas.spatial.studio` |

调试包与体验包使用同一应用目录，安装时先保存作品。试用和发行版各有独立的数据目录和授权。模拟器请把 `PICO_EMULATOR_DIR` 设为含 `start-emulator.bat` 的安装目录，再双击 [Play-BlankCanvas.cmd](Play-BlankCanvas.cmd)。也可手动安装 `app/build/outputs/apk/<构建类型>/` 对应的 APK。

### 本地双目模型

普通开发包无需双目模型。构建 contour 或发行版前先运行 `python scripts/prepare_stereo.py` 校验离线文件。若仅取得代码，可运行 `python scripts/prepare_stereo.py --fetch`，按固定版本下载并核对模型与运行库。目录为 `verification/stereo-feasibility/`。这两份二进制文件从 Git 排除，开源前请保留下载脚本和 [第三方声明](app/src/contour/assets/legal/Notice.txt)。

### 独立签名

第一次为自己的分发渠道签名时，在 Windows 下执行 `.\scripts\build_distribution.ps1 -NewKey`。会创建专用 PKCS12 密钥，并用当前 Windows 账户保护口令。输出为 `app/build/distribution/BlankCanvas-Studio.apk`。再次打包时省略 `-NewKey`。保留原签名和可解密口令，单独妥善备份，避免随源码或安装包分发。已有发行密钥可用别名 `studio` 和环境变量 `STUDIO_SIGNING_FILE`、`STUDIO_SIGNING_PASSWORD`，直接运行 `.\gradlew.bat -PstudioDistribution :app:assembleContour`。签名不包含商店上传或发布。

### 设备回归

```powershell
.\gradlew.bat --max-workers=1 -PstudioProbe :app:assembleContour :app:assembleContourAndroidTest
python scripts/check_headset.py YOUR_SERIAL atelier.log --profile atelier --install
python scripts/check_headset.py YOUR_SERIAL lab.log --profile lab
python scripts/check_headset.py YOUR_SERIAL pc.log --profile pc --pc-fixture exact
```

测试前先保存并退出试用包，确保设备由测试独占。各项分开运行，首次加 `--install`。画室会唤醒屏幕。lab 验证大墙、整屋、桌上物件与无桌面预检。电脑测试等待时，在另一终端按 [本地工具](scripts/pc_rebuild.md) 说明输入本次编号。用 `--pc-fixture jitter` 可检验固定扰动。这三个配置仅使用虚拟场景或合成深度，无法证明真实房间的精度和佩戴手感。测试后按 [设备用电约定](AGENTS.md) 熄屏。发行版不包含测试入口。

## 工程结构

| 目录 | 主要职责 |
| --- | --- |
| `app/src/main/java/com/blankcanvas/spatial/core/scan` | 取景、房间对齐、桌面候选、临时预览和电脑回传校验 |
| `core/mesh`、`core/paint` | 画布、命中、连通分区、表面材质、精细笔触和作品格式 |
| `ui/stage`、`ui` | 手部与手柄输入、空间面板、作品和交互控件 |
| `app/src/contour` | 可选本地推理与随包声明 |
| `app/src/test`、`app/src/studioProbe` | JVM 单元测试与隔离设备验证 |
| [画室生成器](authoring/atelier/BUILD.md)、[图标生成器](authoring/icon/README.md) | 原创离线建模、光照、场景预览和图标导出 |

真实房间有遮挡、镜面、薄结构和小物件漏检风险。动态感知属于试验功能。录入、保存和导出前请留意环境中可能包含的个人信息。电脑重建使用本地文件和授权的 USB 设备，无需云端服务。应用网络权限供主动发起的局域网对战使用。

## 开源二次开发指南

### 1. 导入自定义 `.obj` 或 JSON 房间网格
使用 [`CustomRoomLoader`](app/src/main/java/com/blankcanvas/spatial/core/mesh/CustomRoomLoader.kt) 可在代码中配置可涂色房间。

- **声明式 JSON 房间**（参考内置示例 [`app/src/main/assets/rooms/gallery_studio.json`](app/src/main/assets/rooms/gallery_studio.json)）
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
- **Wavefront `.obj` 模型**
  在 `.obj` 中用 `o` 或 `g` 命名语义分组（如 `o table_main`、`g wall_left`），调用 `CustomRoomLoader.parseObjMesh(objText, maxEdgeLength = 0.12f)`，引擎会自动对大三角形进行重心细分并识别语义标签。子分组只有材质名时会回退到所属对象名，同名材质可以分别用于不同对象。JSON 优先读取 `label`，未提供时尝试从 `id` 识别。

### 2. 新增自定义喷头 / 笔刷规则
实现 [`BrushRule`](app/src/main/java/com/blankcanvas/spatial/core/paint/PaintTypes.kt) 函数式接口并注册到 `VertexPaintEngine`。
```kotlin
val ringStampRule = BrushRule { impactPos, vertexPos, radiusMeters, _ ->
    val dist = (vertexPos - impactPos).length()
    if (dist in (radiusMeters * 0.55f)..radiusMeters) 1.0f else 0f
}
BlankCanvasCoordinator.paintEngine.registerBrushRule(BrushType.PRECISION, ringStampRule)
```
