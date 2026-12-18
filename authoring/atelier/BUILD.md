# 海滨画室资源构建

本目录保存白描海滨画室的原创参数化建模、光照烘焙和离线投影代码。拱廊、石座、陈设、画具、瓷雕、植物、灯塔、海鸟、帆船、云和海都由脚本构造。生成器不下载模型、贴图或图片。应用运行时只读取已烘焙的 `app/src/main/assets/atelier/coast.bin`。复现资源与构建 Android 应用可分开进行。

## 源文件清单

| 用途 | 文件 |
| --- | --- |
| 生成必需 · 几何及标签 | `geometry.py`、`names.py` |
| 生成必需 · 建筑、画具、绿植、陈设、外立面、海天 | `arch.py`、`atelier.py`、`garden.py`、`gallery.py`、`facade.py`、`horizon.py` |
| 生成必需 · 采样、光照、编码、投影及入口 | `bake.cpp`、`pipeline.py`、`assemble.py` |
| 推荐附带 · 二进制复核、动画分组、首页拱窗 | `verify.py`、`motion_tags.py`、`portal.py` |
| 可选 · 独立运行 Kotlin 运动模型及逐秒投影 | `MotionCheck.kt`、`motion_views.py` |

`MotionCheck.kt` 只用于离线检查，包含简化版的远景数据类，应放在 Android 源集以外。无需随源码发布 `bake.dll`、`vis.dat`、`*.jar`、临时帧、Python 缓存和评审图。

## 复现环境和命令

参考环境为 Windows x64、CPython 3.10.11、NumPy 2.0.0、Pillow 12.2.0、MinGW-w64 GCC 12.2.0，CPU 支持 AVX2。离线烘焙使用 OpenMP，最多八个工作线程。下列命令在生成器目录运行。先把发布版二进制保存在另一个目录，生成命令会覆盖当前目录中的同名 `coast.bin`。

```powershell
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install numpy==2.0.0 pillow==12.2.0
g++ -O3 -fopenmp -ffast-math -mavx2 -shared -static -static-libgcc -static-libstdc++ bake.cpp -o bake.dll
.\.venv\Scripts\python.exe assemble.py 120 out stats
.\.venv\Scripts\python.exe verify.py coast.bin
.\.venv\Scripts\python.exe motion_tags.py coast.bin
.\.venv\Scripts\python.exe portal.py
Get-FileHash -Algorithm SHA256 -LiteralPath .\coast.bin
```

`120` 是本次发布的每顶点采样数。`out` 启用二进制输出，`stats` 打印各物件网格规模。快速调构图可用 `python assemble.py 12 stats`。在无 AVX2 的机器上请去掉 `-mavx2` 并重新构建离线库。生成器以当前目录加载 `bake.dll` 和本地预览缓存 `vis.dat`。后者是 Python pickle 临时文件，只使用本机从受信代码产生的副本。

只想检查已有资源时，可跳过 C++ 编译和图像输出，直接用 NumPy 运行 `python verify.py path/to/coast.bin --no-render` 和 `python motion_tags.py path/to/coast.bin`。保留 Python 断言，避免使用 `-O`。需要从发布资源直接出首屏图时，先编译投影库，执行 `python verify.py path/to/coast.bin` 再执行 `python portal.py`。得到的 `portal.png` 为 672 × 672 像素，取景留出了圆拱窗的上角和侧边。

## 建模与烘焙

- 右手坐标，Y 轴朝上，单位米。初始视点在原点上方，朝向负 Z。露台接海景，背面另有一幅横画布。屋檐和向下收窄的石座供沙盘观察。
- 以局部坐标变换、旋转体、放样面、沿曲线挤出的扫掠面及网格细分构成模型。每个可选物件是一个命名块，同一物件的部件各占连续面区间。不同部件不共享可写顶点，整件填色由同一个物件组处理。
- C++ 使用包围体层次结构采样天空可见度、有限半径遮蔽和软阴影。Python 叠加日照、窗户补光及灯具、木纹、金属、陶釉和石面响应。每个顶点同时保存原色 RGB 与独立的石膏明度。白模切换不覆盖笔迹和填色记录。
- 海、云、岛屿和船鸟是具有实际深度的三维网格。生成时按房间可视范围裁掉部分封闭背面，将远景三角形按距观察区的距离排序。它们不参加画布射线、计分和作品顶点编号。
- `SEA2` 采用小端序和局部 16 位索引。近景坐标步长 0.2 毫米，远景 2 毫米。近景附带法线、语义、部件累计面数、中文标签、边界位掩码与精选轮廓线。格式读取和校验见 `AtelierRoom.kt`。
- 文件颜色是供离线投影的 sRGB 值。PICO 的 Unlit 顶点输入使用线性字节。加载时 `AtelierLight` 查表解码原色、白模明度和海天色，量化前给阴影不到一个线性码值的补偿。应用中的画笔、已填色顶点和其他主题保留自己的颜色路径。请勿在生成器中把同一批颜色再转一次。

## 发布版复核

| 指标 | 参考值 |
| --- | --- |
| `coast.bin` | 2,410,777 字节 |
| SHA-256 | `36416dd0a80f26c3b26bf7a6b2e5355f74cfd27f99d8829a9b6ff056541478f3` |
| 含外立面的可选物件 | 62 件，共 307 个部件 |
| 可绘网格 | 91,037 顶点，112,721 三角形 |
| 远景合计 | 24,920 顶点，27,373 三角形 |
| 远景中可动部分 | 1,078 顶点，637 三角形，17,248 字节顶点流 |
| 远景位置与索引指纹 | `-679421497` 和 `1780809478` |

不同编译器、浮点指令、NumPy 版本及采样数可能改变末位舍入和文件散列。复核时同时看网格数量、顶点顺序、姿态和光照。修改已发布物件的顶点顺序、部件或编号前，先规划旧作品兼容和回放验证。

`verify.py` 从磁盘重新读取二进制，检查命名、索引范围、近景三角形面积、法线、孤点及部件之间的可写顶点隔离。常规模式输出 `Atelier.png`、`AtelierWhite.png`、`Standing.png`、`Seated.png`、`Terrace.png`、`Back.png`、`Diorama.png`。这些是离线投影，设备亮度、驱动开销、指针与交互需要另行验证。项目内的 `AtelierRoomTest` 检查读入、射线、颜色和椅子部件的填色行为。

## 海风运动与可选的独立验证

`AtelierBreeze.kt` 在场景挂载时按远景几何指纹识别 147 处反光、7 艘帆船、7 只海鸟。运行时只更新这一小段坐标与颜色交错流，使用原有三角形。节能、透视、沙盘或上层要求暂停时保持上次姿态，恢复后不补发积压帧。若布局不同或动态流初始化失败，应用仍可显示完整静态远景。

`motion_tags.py` 校验区间、位置与索引指纹，并核对每个三角形只落在一个通道内。重新建模后若结果发生变化，先检查新顶点顺序、船身水线与翼尖的局部编号，再同步 `AtelierBreeze`、指纹及 `AtelierBreezeTest`。不能只替换指纹。

可选的 JVM 验证需要 JDK 17 与 Kotlin 命令行编译器。把下方第二个 Kotlin 路径替换为项目实际路径。工程内的正式单测直接使用应用数据类。

```powershell
kotlinc MotionCheck.kt path/to/core/mesh/AtelierBreeze.kt -include-runtime -d motion-check.jar
java -jar motion-check.jar coast.bin
python motion_views.py
```

`MotionCheck.kt` 对当前版本的远景顶点计算 241 秒、90 Hz 的模拟输入，检查无效时间、暂停、位置有限性、水面距离和更新次数。它会输出逐秒的 `breeze*.bin` 文件。`motion_views.py` 使用同一份资源的 `verify.py` 预览缓存进行投影。该独立检查只计 CPU 运动计算和写入内存的时间，不含头显 GPU、PICO SDK 上传、触控或合成器性能。

