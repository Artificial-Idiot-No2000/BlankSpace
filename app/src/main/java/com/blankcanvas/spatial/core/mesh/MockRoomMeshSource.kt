package com.blankcanvas.spatial.core.mesh

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Built-in high-density subdivided studio room mesh source designed for PICO Emulator
 * (and instant offline demos without a physical room scan).
 *
 * Room layout (meters, user standing at origin (0, 0, 0), looking toward -Z):
 * - Floor (5.2m x 5.2m, y = 0.0m, 0.12m grid)
 * - 4 Walls (North -Z, South +Z, West -X, East +X, height 2.8m, 0.12m grid)
 * - Ceiling (5.2m x 5.2m, y = 2.8m, 0.18m grid)
 * - Studio Desk (`TABLE`, front center z = -1.65m, 0.08m grid)
 * - Studio Chair (`CHAIR`, front center z = -1.02m, 0.08m grid)
 * - Designer Sofa (`SOFA`, left side x = -1.78m, 0.09m grid)
 * - Floor Lamp (`LAMP`, front-right corner (1.58, 0, -1.78), 0.08m grid)
 * - Bookshelf (`CABINET`, right wall x = 1.98m, 0.10m grid)
 */
class MockRoomMeshSource(
    private val customJsonProvider: (() -> String?)? = null,
    private val progressiveScanDelayMs: Long = 220L,
    private val atelierProvider: (() -> List<SpatialMeshChunkData>)? = null,
) : SpatialMeshSource {

    override val sourceName: String = "Simulator Studio Room"

    private val _events = MutableSharedFlow<SpatialMeshEvent>(replay = 32, extraBufferCapacity = 64)
    override val events: Flow<SpatialMeshEvent> = _events.asSharedFlow()

    private val _isScanning = MutableStateFlow(false)
    override val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _statusMessage = MutableStateFlow("准备扫描周围空间并重构白模...")
    override val statusMessage: StateFlow<String> = _statusMessage.asStateFlow()

    private val scanScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var scanJob: Job? = null

    override fun start() {
        scanJob?.cancel()
        _isScanning.value = true
        _events.tryEmit(SpatialMeshEvent.Cleared)

        fun loadChunks() = customJsonProvider?.invoke()?.let { json ->
            runCatching { CustomRoomLoader.parseRoomJson(json) }.getOrNull()
        }?.takeIf { it.isNotEmpty() } ?: buildDefaultStudioRoom()

        if (atelierProvider != null) {
            _statusMessage.value = "正在打开海滨画室…"
            scanJob = scanScope.launch {
                // Suspend on a slow consumer. Dropping one chunk changes the saved room identity.
                val chunks = try {
                    atelierProvider.invoke().also { check(it.isNotEmpty()) }
                } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
                catch (error: Exception) {
                    _statusMessage.value = "海滨画室无法载入，已切换到练习房间"
                    buildDefaultStudioRoom()
                }
                for (chunk in chunks) _events.emit(SpatialMeshEvent.ChunkAdded(chunk))
                _isScanning.value = false
                _events.emit(SpatialMeshEvent.RoomReady)
            }
            return
        }

        if (progressiveScanDelayMs <= 0L) {
            val chunks = loadChunks()
            chunks.forEach { chunk -> _events.tryEmit(SpatialMeshEvent.ChunkAdded(chunk)) }
            _isScanning.value = false
            _statusMessage.value = "白界重构完成（已识别 ${chunks.size} 块环境白模）"
            _events.tryEmit(SpatialMeshEvent.RoomReady)
            return
        }

        // Progressive spatial-radar reconstruction: scan objects near-to-far so the user
        // clearly sees the room being scanned and converted into white-outline meshes.
        _statusMessage.value = "正在载入房间…"

        scanJob = scanScope.launch {
            val orderedChunks = loadChunks().sortedBy { scanOrderPriority(it.primaryCategory) }
            orderedChunks.forEachIndexed { idx, chunk ->
                delay(progressiveScanDelayMs)
                _events.emit(SpatialMeshEvent.ChunkAdded(chunk))
                _statusMessage.value = "载入房间 ${idx + 1} / ${orderedChunks.size}"
            }
            _isScanning.value = false
            _statusMessage.value = "正在准备画布…"
            _events.emit(SpatialMeshEvent.RoomReady)
        }
    }

    private fun scanOrderPriority(category: SemanticCategory): Int = when (category) {
        SemanticCategory.FLOOR -> 0
        SemanticCategory.TABLE -> 1
        SemanticCategory.CHAIR -> 2
        SemanticCategory.LAMP -> 3
        SemanticCategory.SOFA -> 4
        SemanticCategory.CABINET -> 5
        SemanticCategory.WALL -> 6
        SemanticCategory.CEILING -> 7
        else -> 8
    }

    override fun lockSpace() {
        scanJob?.cancel()
        _isScanning.value = false
        _statusMessage.value = "房间已就绪"
    }

    // Built-in rooms already contain every surface. Restarting would clear the user's drawing.
    override fun resumeScan() = Unit

    override fun stop() {
        scanJob?.cancel()
        _isScanning.value = false
        _events.tryEmit(SpatialMeshEvent.Cleared)
    }

    companion object {
        /** This authored prop is one object with independent, selectable box parts.
         * No such assumption is made about the contents of a scanned mesh anchor. */
        internal fun studioChair(): SpatialMeshChunkData {
            val model = SubdividedMeshBuilder(SemanticCategory.CHAIR).apply {
                val chairZ = -1.04f
                val step = 0.08f
                // Seat cushion
                addBox(Vec3f(0.18f, 0.45f, chairZ), Vec3f(0.48f, 0.06f, 0.46f), step)
                // Backrest
                addBox(Vec3f(0.18f, 0.72f, chairZ + 0.20f), Vec3f(0.48f, 0.48f, 0.06f), step)
                // Legs
                val legSize = Vec3f(0.045f, 0.42f, 0.045f)
                addBox(Vec3f(-0.02f, 0.21f, chairZ - 0.18f), legSize, 0.14f, skipBottom = true)
                addBox(Vec3f(0.38f, 0.21f, chairZ - 0.18f), legSize, 0.14f, skipBottom = true)
                addBox(Vec3f(-0.02f, 0.21f, chairZ + 0.18f), legSize, 0.14f, skipBottom = true)
                addBox(Vec3f(0.38f, 0.21f, chairZ + 0.18f), legSize, 0.14f, skipBottom = true)
            }.build("mock_chair", "设计师座椅")
            return SurfaceAnalysis.prepare(model).also { checkNotNull(it.regions).source.objects.fill(0) }
        }

        /**
         * Builds the full studio room with 0.08m–0.12m mesh subdivision so vertex painting
         * produces crisp circular brush strokes and accurate geometric area stats.
         */
        fun buildDefaultStudioRoom(): List<SpatialMeshChunkData> {
            val chunks = mutableListOf<SpatialMeshChunkData>()
            val halfW = 2.6f
            val height = 2.8f
            val wallStep = 0.12f
            val floorStep = 0.12f

            // 1. Floor (facing +Y)
            chunks += SubdividedMeshBuilder(SemanticCategory.FLOOR).apply {
                addSubdividedQuad(
                    origin = Vec3f(-halfW, 0f, halfW),
                    uAxis = Vec3f(halfW * 2f, 0f, 0f),
                    vAxis = Vec3f(0f, 0f, -halfW * 2f),
                    stepMeters = floorStep,
                )
            }.build("mock_floor", "房间地面")

            // 2. Front Wall (-Z, facing +Z toward user)
            chunks += SubdividedMeshBuilder(SemanticCategory.WALL).apply {
                addSubdividedQuad(
                    origin = Vec3f(-halfW, 0f, -halfW),
                    uAxis = Vec3f(halfW * 2f, 0f, 0f),
                    vAxis = Vec3f(0f, height, 0f),
                    stepMeters = wallStep,
                )
            }.build("mock_wall_front", "正面墙")

            // 3. Left Wall (-X, facing +X)
            chunks += SubdividedMeshBuilder(SemanticCategory.WALL).apply {
                addSubdividedQuad(
                    origin = Vec3f(-halfW, 0f, halfW),
                    uAxis = Vec3f(0f, 0f, -halfW * 2f),
                    vAxis = Vec3f(0f, height, 0f),
                    stepMeters = wallStep,
                )
            }.build("mock_wall_left", "左侧墙")

            // 4. Right Wall (+X, facing -X)
            chunks += SubdividedMeshBuilder(SemanticCategory.WALL).apply {
                addSubdividedQuad(
                    origin = Vec3f(halfW, 0f, -halfW),
                    uAxis = Vec3f(0f, 0f, halfW * 2f),
                    vAxis = Vec3f(0f, height, 0f),
                    stepMeters = wallStep,
                )
            }.build("mock_wall_right", "右侧墙")

            // 5. Back Wall (+Z, facing -Z)
            chunks += SubdividedMeshBuilder(SemanticCategory.WALL).apply {
                addSubdividedQuad(
                    origin = Vec3f(halfW, 0f, halfW),
                    uAxis = Vec3f(-halfW * 2f, 0f, 0f),
                    vAxis = Vec3f(0f, height, 0f),
                    stepMeters = wallStep,
                )
            }.build("mock_wall_back", "背面墙")

            // 6. Ceiling (facing -Y)
            chunks += SubdividedMeshBuilder(SemanticCategory.CEILING).apply {
                addSubdividedQuad(
                    origin = Vec3f(-halfW, height, -halfW),
                    uAxis = Vec3f(halfW * 2f, 0f, 0f),
                    vAxis = Vec3f(0f, 0f, halfW * 2f),
                    stepMeters = 0.20f,
                )
            }.build("mock_ceiling", "天花板")

            // 7. Studio Desk (TABLE) — prime showcase target for one-click Semantic Fill!
            chunks += SubdividedMeshBuilder(SemanticCategory.TABLE).apply {
                val deskZ = -1.68f
                val step = 0.08f
                // Tabletop
                addBox(Vec3f(0f, 0.76f, deskZ), Vec3f(1.56f, 0.06f, 0.78f), step)
                // 4 Desk legs
                val legX = 0.70f
                val legZOffset = 0.32f
                val legSize = Vec3f(0.06f, 0.73f, 0.06f)
                addBox(Vec3f(-legX, 0.365f, deskZ - legZOffset), legSize, 0.12f, skipBottom = true)
                addBox(Vec3f(legX, 0.365f, deskZ - legZOffset), legSize, 0.12f, skipBottom = true)
                addBox(Vec3f(-legX, 0.365f, deskZ + legZOffset), legSize, 0.12f, skipBottom = true)
                addBox(Vec3f(legX, 0.365f, deskZ + legZOffset), legSize, 0.12f, skipBottom = true)
            }.build("mock_desk", "白界书桌")

            // 8. Studio Chair (CHAIR)
            chunks += studioChair()

            // 9. Modern Sofa (SOFA) along Left Wall
            chunks += SubdividedMeshBuilder(SemanticCategory.SOFA).apply {
                val sofaX = -1.88f
                val sofaZ = -0.25f
                val step = 0.09f
                // Seat base
                addBox(Vec3f(sofaX, 0.22f, sofaZ), Vec3f(0.84f, 0.44f, 1.72f), step, skipBottom = true)
                // Backrest (against -X wall)
                addBox(Vec3f(sofaX - 0.32f, 0.64f, sofaZ), Vec3f(0.20f, 0.46f, 1.72f), step)
                // Left & Right Armrests
                addBox(Vec3f(sofaX, 0.54f, sofaZ - 0.78f), Vec3f(0.84f, 0.24f, 0.16f), step)
                addBox(Vec3f(sofaX, 0.54f, sofaZ + 0.78f), Vec3f(0.84f, 0.24f, 0.16f), step)
            }.build("mock_sofa", "极简沙发")

            // 10. Floor Lamp (LAMP) in Front-Right Corner
            chunks += SubdividedMeshBuilder(SemanticCategory.LAMP).apply {
                val lx = 1.62f
                val lz = -1.82f
                // Circular base
                addCylinderFrustum(Vec3f(lx, 0f, lz), 0.22f, 0.20f, 0.05f, 16, 1)
                // Slender stem
                addCylinderFrustum(Vec3f(lx, 0.05f, lz), 0.025f, 0.025f, 1.30f, 10, 8)
                // Tapered lampshade
                addCylinderFrustum(Vec3f(lx, 1.30f, lz), 0.26f, 0.16f, 0.34f, 20, 4)
            }.build("mock_lamp", "落地台灯")

            // 11. Bookshelf / Cabinet (CABINET) along Right Wall
            chunks += SubdividedMeshBuilder(SemanticCategory.CABINET).apply {
                val bx = 2.15f
                val bz = -0.15f
                val step = 0.10f
                // Outer frame (left, right, back, top, bottom)
                addBox(Vec3f(bx + 0.18f, 0.94f, bz), Vec3f(0.06f, 1.88f, 1.24f), step, skipBottom = true)
                addBox(Vec3f(bx, 0.94f, bz - 0.59f), Vec3f(0.42f, 1.88f, 0.06f), step, skipBottom = true)
                addBox(Vec3f(bx, 0.94f, bz + 0.59f), Vec3f(0.42f, 1.88f, 0.06f), step, skipBottom = true)
                // Horizontal shelves
                for (shelfY in listOf(0.06f, 0.50f, 0.94f, 1.38f, 1.85f)) {
                    addBox(Vec3f(bx, shelfY, bz), Vec3f(0.42f, 0.05f, 1.14f), step)
                }
            }.build("mock_bookshelf", "立式书架")

            return chunks
        }
    }
}
