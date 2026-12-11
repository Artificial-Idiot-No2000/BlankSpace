package com.blankcanvas.spatial.core

import android.content.Context
import android.os.Build
import android.util.Log
import com.blankcanvas.spatial.core.audio.SpatialSoundManager
import com.blankcanvas.spatial.core.battle.AISpiritSystem
import com.blankcanvas.spatial.core.battle.AppMode
import com.blankcanvas.spatial.core.battle.BattleDifficulty
import com.blankcanvas.spatial.core.battle.BattlePhase
import com.blankcanvas.spatial.core.battle.BattleStateMachine
import com.blankcanvas.spatial.core.battle.BattleUiState
import com.blankcanvas.spatial.core.fx.PaintSplashSystem
import com.blankcanvas.spatial.core.fx.SpatialScanWaveEffect
import com.blankcanvas.spatial.core.fx.WorldAtmosphereFx
import com.blankcanvas.spatial.core.gun.GunHoldSource
import com.blankcanvas.spatial.core.gun.PaintGunController
import com.blankcanvas.spatial.core.mesh.CanvasOpacityMode
import com.blankcanvas.spatial.core.mesh.GazeScanSimulator
import com.blankcanvas.spatial.core.mesh.MeshSourceMode
import com.blankcanvas.spatial.core.mesh.MockRoomMeshSource
import com.blankcanvas.spatial.core.mesh.PaintColor
import com.blankcanvas.spatial.core.mesh.RealMeshSource
import com.blankcanvas.spatial.core.mesh.ScanGuideState
import com.blankcanvas.spatial.core.mesh.ScanGuideTracker
import com.blankcanvas.spatial.core.mesh.SemanticCategory
import com.blankcanvas.spatial.core.mesh.SpatialMeshEvent
import com.blankcanvas.spatial.core.mesh.SpatialMeshSource
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.mesh.WhiteOutlineRenderer
import com.blankcanvas.spatial.core.mesh.WorldVisualStyle
import com.blankcanvas.spatial.core.paint.BlankCanvasPalette
import com.blankcanvas.spatial.core.paint.BrushSize
import com.blankcanvas.spatial.core.paint.BrushSizeRange
import com.blankcanvas.spatial.core.paint.BrushType
import com.blankcanvas.spatial.core.paint.CreativeTimelineGraph
import com.blankcanvas.spatial.core.paint.MeshRaycastHit
import com.blankcanvas.spatial.core.paint.PaintAreaStats
import com.blankcanvas.spatial.core.paint.PaintOwner
import com.blankcanvas.spatial.core.paint.PaintSnapshot
import com.blankcanvas.spatial.core.paint.PaintSnapshotStorage
import com.blankcanvas.spatial.core.paint.PaletteColor
import com.blankcanvas.spatial.core.paint.SurfacePaintBuffer
import com.blankcanvas.spatial.core.paint.SurfacePaintCanvas
import com.blankcanvas.spatial.core.paint.SurfaceProbeFn
import com.blankcanvas.spatial.core.paint.SurfaceProbeHit
import com.blankcanvas.spatial.core.paint.TeamColorPreset
import com.blankcanvas.spatial.core.paint.TimelineUiState
import com.blankcanvas.spatial.core.paint.VertexPaintEngine
import com.blankcanvas.spatial.core.palette.Palette3DSelection
import com.blankcanvas.spatial.core.palette.SpatialPalette3D
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.SceneUpdateContext
import com.pico.spatial.core.ecs.System
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.platform.SpatialBuild
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

enum class ResultWindowTab {
    BATTLE_SUMMARY,
    SNAPSHOT_GALLERY,
}

sealed class SpatialWindowCommand {
    data class OpenResultWindow(val tab: ResultWindowTab) : SpatialWindowCommand()
    data object CloseResultWindow : SpatialWindowCommand()
    data object OpenToolboxWindow : SpatialWindowCommand()
    data object CloseToolboxWindow : SpatialWindowCommand()
    data object ToggleToolboxWindow : SpatialWindowCommand()
}

/** Pure-Kotlin input arbitration & toolbox FOV recall logic (100% JVM unit-testable without Android Main looper). */
object InputGuardLogic {
    const val TRIGGER_UI_GUARD_MS = 160L
    const val SPATIAL_POINTER_DEDUP_MS = 260L

    fun evaluateTriggerSprayAllowed(
        isEmulator: Boolean,
        isSpaceLocked: Boolean,
        isTriggerHeld: Boolean,
        wasTriggerHeld: Boolean,
        isUiActive: Boolean,
        alreadySuppressed: Boolean,
        triggerHeldDurationMs: Long,
        msSinceSpatialPointer: Long,
    ): Pair<Boolean, Boolean> {
        if (!isTriggerHeld) return Pair(false, false)
        // On PICO Emulator, mouse clicks/drags are routed directly to SpatialView at the cursor ray
        // while ControllerAction.triggerPressed mirrors at a separate offset controller pose —
        // suppress raw trigger spraying on emulator so 1 mouse click ALWAYS draws exactly 1 dot.
        if (isEmulator) return Pair(false, true)
        val claimedBySpatialPointer = msSinceSpatialPointer < SPATIAL_POINTER_DEDUP_MS
        val suppressed = alreadySuppressed || isUiActive || !isSpaceLocked || claimedBySpatialPointer
        if (suppressed) return Pair(false, true)
        if (!wasTriggerHeld || triggerHeldDurationMs < TRIGGER_UI_GUARD_MS) return Pair(false, false)
        return Pair(true, false)
    }

    fun shouldResummonToolboxToCenter(
        isToolboxMounted: Boolean,
        toolboxAnchorPos: Vec3f?,
        eyeOrigin: Vec3f,
        eyeForward: Vec3f,
    ): Boolean {
        if (!isToolboxMounted) return false
        val anchor = toolboxAnchorPos ?: return true
        val delta = anchor - eyeOrigin
        val dist = delta.length()
        if (dist < 0.45f || dist > 2.25f) return true
        val alignment = (delta * (1f / dist)).dot(eyeForward.normalized())
        // cos(28 degrees) ~= 0.883
        return alignment < 0.883f
    }
}

/**
 * Central application coordinator bridging BlankCanvas's Full Space 3D [Stage]
 * and its 3 independent Cloud Crystal Compose [WindowContainer]s.
 */
object BlankCanvasCoordinator {
    private const val TAG = "BlankCanvasCoord"
    private const val TRIGGER_UI_GUARD_MS = 65L
    private const val SPATIAL_POINTER_DEDUP_MS = 220L

    val isSpatialEmulator: Boolean by lazy {
        if (!SpatialBuild.isSpatialPlatform()) {
            true
        } else {
            Build.FINGERPRINT.contains("emulator", ignoreCase = true) ||
                Build.PRODUCT.contains("emulator", ignoreCase = true) ||
                Build.MODEL.contains("emulator", ignoreCase = true)
        }
    }

    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val bgScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private data class PreparedChunkJob(
        val chunk: com.blankcanvas.spatial.core.paint.PaintableChunk,
        val enableCollision: Boolean,
        val animateReveal: Boolean,
        val generation: Int,
    )

    private val gazeScanSimulator = GazeScanSimulator()
    private val pendingRenderQueue = java.util.concurrent.ConcurrentLinkedQueue<PreparedChunkJob>()
    private val removedSourceChunkIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val scanGeneration = java.util.concurrent.atomic.AtomicInteger(0)
    @Volatile
    private var pendingCollisionAttach: Boolean = false

    val paintEngine = VertexPaintEngine()
    val battleStateMachine = BattleStateMachine()
    val renderer: WhiteOutlineRenderer by lazy { WhiteOutlineRenderer() }
    val surfaceCanvas: SurfacePaintCanvas by lazy { SurfacePaintCanvas() }
    val aiSpiritSystem: AISpiritSystem by lazy { AISpiritSystem(paintEngine) }
    val splashFx: PaintSplashSystem by lazy { PaintSplashSystem() }
    val scanWaveFx: SpatialScanWaveEffect by lazy { SpatialScanWaveEffect() }
    val worldAtmosphereFx: WorldAtmosphereFx by lazy { WorldAtmosphereFx() }
    val paintGun: PaintGunController by lazy { PaintGunController() }
    val spatialPalette3D: SpatialPalette3D by lazy { SpatialPalette3D() }
    val soundManager: SpatialSoundManager by lazy { SpatialSoundManager() }
    private val timelineGraph = CreativeTimelineGraph()

    private var appContext: Context? = null
    private var snapshotStorage: PaintSnapshotStorage? = null
    private var activeMeshSource: SpatialMeshSource? = null
    private var meshCollectJob: Job? = null
    private var statusCollectJob: Job? = null
    private var scanCollectJob: Job? = null

    private val _appMode = MutableStateFlow(AppMode.CREATIVE)
    val appMode: StateFlow<AppMode> = _appMode.asStateFlow()

    private val _selectedColor = MutableStateFlow(BlankCanvasPalette.swatches.first())
    val selectedColor: StateFlow<PaletteColor> = _selectedColor.asStateFlow()

    private val _recentColors = MutableStateFlow(
        BlankCanvasPalette.swatches.filter { !it.isEraser }.take(6),
    )
    val recentColors: StateFlow<List<PaletteColor>> = _recentColors.asStateFlow()

    private val _canUndo = MutableStateFlow(false)
    val canUndo: StateFlow<Boolean> = _canUndo.asStateFlow()

    private val _canRedo = MutableStateFlow(false)
    val canRedo: StateFlow<Boolean> = _canRedo.asStateFlow()

    private val _canvasUsagePercent = MutableStateFlow(0f)
    val canvasUsagePercent: StateFlow<Float> = _canvasUsagePercent.asStateFlow()

    private val _worldVisualStyle = MutableStateFlow(WorldVisualStyle.PURE_WHITE_INK)
    val worldVisualStyle: StateFlow<WorldVisualStyle> = _worldVisualStyle.asStateFlow()

    private val _showStyleOutlines = MutableStateFlow(false)
    val showStyleOutlines: StateFlow<Boolean> = _showStyleOutlines.asStateFlow()

    private val _isPalette3DVisible = MutableStateFlow(false)
    val isPalette3DVisible: StateFlow<Boolean> = _isPalette3DVisible.asStateFlow()

    private val _timelineState = MutableStateFlow(timelineGraph.snapshotUiState())
    val timelineState: StateFlow<TimelineUiState> = _timelineState.asStateFlow()

    @Volatile
    private var strokeModifiedThisChain: Boolean = false
    @Volatile
    private var lastStrokeLabelZh: String = "喷涂笔迹"
    @Volatile
    private var lastStrokeColorArgb: Int = BlankCanvasPalette.swatches.first().argb

    @Volatile
    private var temporaryEraserHeld: Boolean = false

    private val _brushSize = MutableStateFlow(BrushSize.MEDIUM)
    val brushSize: StateFlow<BrushSize> = _brushSize.asStateFlow()

    private val _brushRadiusMeters = MutableStateFlow(BrushSizeRange.DEFAULT_RADIUS_METERS)
    val brushRadiusMeters: StateFlow<Float> = _brushRadiusMeters.asStateFlow()

    private val _brushType = MutableStateFlow(BrushType.PRECISION)
    val brushType: StateFlow<BrushType> = _brushType.asStateFlow()

    private val _semanticFillEnabled = MutableStateFlow(false)
    val semanticFillEnabled: StateFlow<Boolean> = _semanticFillEnabled.asStateFlow()

    private val _meshSourceMode = MutableStateFlow(MeshSourceMode.AUTO)
    val meshSourceMode: StateFlow<MeshSourceMode> = _meshSourceMode.asStateFlow()

    private val _isSpaceLocked = MutableStateFlow(false)
    val isSpaceLocked: StateFlow<Boolean> = _isSpaceLocked.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    /**
     * When enabled on the PICO Emulator, splits pre-baked room meshes into ~1.45m spatial tiles
     * and reveals ONLY tiles inside the user's live HMD forward viewing cone as they look around,
     * faithfully simulating real physical PICO Space Pro SLAM scanning!
     */
    private val _gazeScanSimEnabled = MutableStateFlow(isSpatialEmulator)
    val gazeScanSimEnabled: StateFlow<Boolean> = _gazeScanSimEnabled.asStateFlow()

    private val scanGuideTracker = ScanGuideTracker()
    private val _scanGuideState = MutableStateFlow(ScanGuideState())
    val scanGuideState: StateFlow<ScanGuideState> = _scanGuideState.asStateFlow()

    private val _welcomeToastText = MutableStateFlow<String?>(null)
    val welcomeToastText: StateFlow<String?> = _welcomeToastText.asStateFlow()
    private var welcomeToastJob: Job? = null
    private var lastScanGuideRefreshMs: Long = 0L

    private val _statusBanner = MutableStateFlow("正在初始化白界空间...")
    val statusBanner: StateFlow<String> = _statusBanner.asStateFlow()

    private val _gunHoldSource = MutableStateFlow(GunHoldSource.HMD_ASSIST)
    val gunHoldSource: StateFlow<GunHoldSource> = _gunHoldSource.asStateFlow()

    private val _canvasOpacityMode = MutableStateFlow(CanvasOpacityMode.IMMERSIVE)
    val canvasOpacityMode: StateFlow<CanvasOpacityMode> = _canvasOpacityMode.asStateFlow()

    private var lastTriggerSprayMs: Long = 0L
    private var wasTriggerHeld: Boolean = false
    @Volatile
    private var triggerHeldStartMs: Long = 0L
    @Volatile
    private var suppressTriggerUntilRelease: Boolean = false
    @Volatile
    private var uiSuppressSprayUntilMs: Long = 0L
    @Volatile
    private var lastSpatialPointerMs: Long = 0L
    @Volatile
    private var isSpatialPointerHeld: Boolean = false
    @Volatile
    private var activeSpatialPointerHitPos: Vec3f? = null
    @Volatile
    private var activeSpatialPointerTarget: Entity? = null
    private var lastSpatialHoldSprayMs: Long = 0L
    private val hoveredUiSurfaces = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val sprayRandom = Random.Default

    @Volatile
    var isToolboxMounted: Boolean = false
        private set

    @Volatile
    private var toolboxAnchorPos: Vec3f? = null

    private val _toolboxPageIndex = MutableStateFlow(0)
    val toolboxPageIndex: StateFlow<Int> = _toolboxPageIndex.asStateFlow()

    // VSync-locked pose sync callback registered by BlankCanvasStage (eliminates 16ms coroutine judder)
    @Volatile
    var framePoseSync: (() -> Unit)? = null

    // Cached passive reticle raycast (avoids redundant raycasts when aim is steady)
    private var lastAimRayOrigin: Vec3f = Vec3f(Float.NaN, 0f, 0f)
    private var lastAimRayDir: Vec3f = Vec3f(0f, 0f, -1f)
    private var cachedAimSurfaceHit: MeshRaycastHit? = null

    // Lightweight frame-time telemetry for emulator/device smoothness verification
    private var perfFrameCount: Int = 0
    private var perfFrameDtAccumSec: Float = 0f
    private var perfRaycastNsAccum: Long = 0L
    private var perfRaycastCount: Int = 0
    private var perfLastLogMs: Long = 0L

    private val surfaceProbe = SurfaceProbeFn { origin, dir, maxDist ->
        paintEngine.raycast(origin, dir, maxDistance = maxDist, minDistance = 0.001f)?.let {
            SurfaceProbeHit(it.position, it.normal)
        }
    }

    private val _isAudioMuted = MutableStateFlow(false)
    val isAudioMuted: StateFlow<Boolean> = _isAudioMuted.asStateFlow()

    private val _snapshots = MutableStateFlow<List<PaintSnapshot>>(emptyList())
    val snapshots: StateFlow<List<PaintSnapshot>> = _snapshots.asStateFlow()

    private val _resultTab = MutableStateFlow(ResultWindowTab.BATTLE_SUMMARY)
    val resultTab: StateFlow<ResultWindowTab> = _resultTab.asStateFlow()

    private val _windowCommands = MutableSharedFlow<SpatialWindowCommand>(extraBufferCapacity = 16)
    val windowCommands: SharedFlow<SpatialWindowCommand> = _windowCommands.asSharedFlow()

    val areaStats: StateFlow<PaintAreaStats> = paintEngine.areaStats
    val battleState: StateFlow<BattleUiState> = battleStateMachine.state

    /** Updated continuously by the Stage HMD tracker for emulator / gaze-assisted spraying. */
    @Volatile
    var latestAimOrigin: Vec3f = Vec3f(0f, 1.48f, 0f)

    @Volatile
    var latestAimDirection: Vec3f = Vec3f(0f, -0.18f, -1f).normalized()

    @Volatile
    var latestEyeOrigin: Vec3f = Vec3f(0f, 1.55f, 0f)

    @Volatile
    var latestEyeForward: Vec3f = Vec3f(0f, 0f, -1f)

    @Volatile
    var hasSpatialDataPermission: Boolean = false

    fun attachContext(context: Context) {
        if (appContext == null) {
            appContext = context.applicationContext
            snapshotStorage = PaintSnapshotStorage(File(context.applicationContext.filesDir, "snapshots"))
            refreshSnapshots()
        }
    }

    /** Called once when the Full Space 3D Stage mounts its entities. */
    fun initializeStageScene() {
        surfaceCanvas.initialize()
        surfaceCanvas.setCanvasOpacityMode(_canvasOpacityMode.value)
        splashFx.initialize()
        scanWaveFx.initialize()
        worldAtmosphereFx.initialize()
        paintGun.initialize()
        spatialPalette3D.initialize()
        spatialPalette3D.setActiveColor(_selectedColor.value)
        renderer.setCanvasOpacityMode(_canvasOpacityMode.value)
        renderer.setWorldVisualStyle(_worldVisualStyle.value, emptyList())
        syncGunColor()
        mainScope.launch {
            soundManager.loadAndPrepare()
        }
        startMeshSource(_meshSourceMode.value)
    }

    fun selectMeshSourceMode(mode: MeshSourceMode) {
        _meshSourceMode.value = mode
        startMeshSource(mode)
    }

    fun startMeshSource(mode: MeshSourceMode = _meshSourceMode.value) {
        meshCollectJob?.cancel()
        statusCollectJob?.cancel()
        scanCollectJob?.cancel()
        activeMeshSource?.stop()

        _isSpaceLocked.value = false
        setSpatialPalette3DVisible(false)
        resetCreativeTimeline()
        battleStateMachine.stopBattle()
        aiSpiritSystem.clearSpirits()

        val effectiveMode = when (mode) {
            MeshSourceMode.AUTO -> {
                if (hasSpatialDataPermission) {
                    MeshSourceMode.REAL_DEVICE
                } else {
                    MeshSourceMode.MOCK_ROOM
                }
            }
            else -> mode
        }

        val isRealScan = effectiveMode == MeshSourceMode.REAL_DEVICE
        val generation = scanGeneration.incrementAndGet()
        pendingRenderQueue.clear()
        removedSourceChunkIds.clear()
        gazeScanSimulator.clear()
        pendingCollisionAttach = false
        scanGuideTracker.reset()
        _scanGuideState.value = scanGuideTracker.buildState(paintEngine.areaStats.value, isScanning = true)
        renderer.setScanningPreviewActive(isRealScan)
        paintGun.setVisible(!isRealScan)
        if (isRealScan) {
            // Keep center FOV completely unobstructed while user looks around to scan the room
            _windowCommands.tryEmit(SpatialWindowCommand.CloseToolboxWindow)
        }

        val source: SpatialMeshSource = when (effectiveMode) {
            MeshSourceMode.REAL_DEVICE -> RealMeshSource()
            MeshSourceMode.CUSTOM_GALLERY -> MockRoomMeshSource(
                customJsonProvider = { readAssetText("rooms/gallery_studio.json") },
            )
            else -> MockRoomMeshSource()
        }

        activeMeshSource = source

        meshCollectJob = mainScope.launch {
            source.events.collect { event ->
                when (event) {
                    SpatialMeshEvent.Cleared -> {
                        pendingRenderQueue.clear()
                        removedSourceChunkIds.clear()
                        gazeScanSimulator.clear()
                        pendingCollisionAttach = false
                        paintEngine.clearAll()
                        renderer.clearAll()
                        surfaceCanvas.clearAll()
                    }
                    is SpatialMeshEvent.ChunkAdded,
                    is SpatialMeshEvent.ChunkUpdated -> {
                        val meshData = when (event) {
                            is SpatialMeshEvent.ChunkAdded -> event.chunk
                            is SpatialMeshEvent.ChunkUpdated -> event.chunk
                            else -> return@collect
                        }
                        removedSourceChunkIds.remove(meshData.sourceGroupId)
                        gazeScanSimulator.markSourceActive(meshData.sourceGroupId)
                        val isNewScanChunk = event is SpatialMeshEvent.ChunkAdded && !_isSpaceLocked.value
                        val buildCollisionNow = effectiveMode != MeshSourceMode.REAL_DEVICE || _isSpaceLocked.value
                        val useGazeSim = effectiveMode == MeshSourceMode.REAL_DEVICE &&
                            _gazeScanSimEnabled.value &&
                            !_isSpaceLocked.value

                        // Build BVH / SpatialHash / spatial tiles OFF the main thread so VR rendering stays 60-90 FPS
                        bgScope.launch {
                            if (scanGeneration.get() != generation) return@launch
                            if (removedSourceChunkIds.contains(meshData.sourceGroupId)) return@launch
                            if (useGazeSim) {
                                gazeScanSimulator.stageChunk(meshData)
                            } else {
                                val prepared = com.blankcanvas.spatial.core.paint.PaintableChunk(meshData)
                                if (scanGeneration.get() == generation &&
                                    !removedSourceChunkIds.contains(meshData.sourceGroupId)
                                ) {
                                    pendingRenderQueue.offer(
                                        PreparedChunkJob(
                                            chunk = prepared,
                                            enableCollision = buildCollisionNow,
                                            animateReveal = isNewScanChunk,
                                            generation = generation,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                    is SpatialMeshEvent.ChunkRemoved -> {
                        removedSourceChunkIds.add(event.chunkId)
                        gazeScanSimulator.removeSourceChunk(event.chunkId)
                        val removedIds = paintEngine.removeChunksBySourceGroup(event.chunkId)
                        removedIds.forEach { renderer.removeChunk(it) }
                        renderer.removeChunk(event.chunkId)
                    }
                }
            }
        }
        statusCollectJob = mainScope.launch {
            source.statusMessage.collect { _statusBanner.value = it }
        }
        scanCollectJob = mainScope.launch {
            source.isScanning.collect { scanning ->
                _isScanning.value = scanning
                if (!scanning && effectiveMode != MeshSourceMode.REAL_DEVICE && paintEngine.areaStats.value.chunkCount > 0) {
                    _isSpaceLocked.value = true
                    scanGuideTracker.markLocked()
                    renderer.setScanningPreviewActive(false)
                    renderer.bakeLockedRoomBatch(paintEngine.snapshotChunks())
                    paintGun.setVisible(true)
                    scanWaveFx.triggerLockCompleteWave(latestEyeOrigin)
                    _scanGuideState.value = scanGuideTracker.buildState(paintEngine.areaStats.value, isScanning = false)
                }
            }
        }

        scanWaveFx.triggerPulse(latestEyeOrigin)
        source.start()
    }

    /** Toggles realistic gaze-cone progressive scanning simulation on the emulator. */
    fun setGazeScanSimEnabled(enabled: Boolean) {
        if (_gazeScanSimEnabled.value == enabled) return
        _gazeScanSimEnabled.value = enabled
        if (!enabled) {
            // Drain any remaining staged tiles smoothly onto the canvas
            val gen = scanGeneration.get()
            val remaining = gazeScanSimulator.drainAll()
            if (remaining.isNotEmpty()) {
                bgScope.launch {
                    for (tile in remaining) {
                        if (scanGeneration.get() != gen) break
                        val prepared = com.blankcanvas.spatial.core.paint.PaintableChunk(tile)
                        pendingRenderQueue.offer(
                            PreparedChunkJob(
                                chunk = prepared,
                                enableCollision = _isSpaceLocked.value,
                                animateReveal = !_isSpaceLocked.value,
                                generation = gen,
                            ),
                        )
                    }
                }
            }
        } else {
            // Restart scan cleanly so user immediately experiences progressive gaze-cone scanning
            fullRescanSpace()
        }
    }

    /** Freezes scanned room meshes, bakes into a 3-Draw-Call room batch, dissolves to full white world, and reveals Paint Gun. */
    fun lockCurrentSpace() {
        val source = activeMeshSource ?: return
        source.lockSpace()
        _isSpaceLocked.value = true
        scanGuideTracker.markLocked()
        pendingCollisionAttach = false
        val currentGen = scanGeneration.get()
        while (true) {
            val job = pendingRenderQueue.poll() ?: break
            if (job.generation == currentGen && !removedSourceChunkIds.contains(job.chunk.data.sourceGroupId)) {
                paintEngine.upsertPreparedChunk(job.chunk)
            }
        }
        renderer.setScanningPreviewActive(false)
        renderer.bakeLockedRoomBatch(paintEngine.snapshotChunks())
        worldAtmosphereFx.setStyle(_worldVisualStyle.value, enabled = true)
        paintGun.setVisible(true)
        scanWaveFx.triggerLockCompleteWave(latestEyeOrigin)
        soundManager.playAt(SpatialSoundManager.SoundEffect.SEMANTIC_FILL, latestEyeOrigin + latestEyeForward * 1.2f, 0.85f)
        _scanGuideState.value = scanGuideTracker.buildState(paintEngine.areaStats.value, isScanning = false)
        showWelcomeToast("${_worldVisualStyle.value.nameZh}已锁定 · 直接扣扳机 / 拖曳即可自由创作，随时点「3D色盘」或「打开菜单」")
    }

    /** Resumes scanning to fill in missed corners while preserving existing white models & paint. */
    fun resumeIncrementalScan() {
        val source = activeMeshSource
        if (source == null) {
            startMeshSource(_meshSourceMode.value)
            return
        }
        _isSpaceLocked.value = false
        setSpatialPalette3DVisible(false)
        worldAtmosphereFx.setStyle(_worldVisualStyle.value, enabled = false)
        scanGuideTracker.markResumed()
        renderer.setScanningPreviewActive(true)
        paintGun.setVisible(false)
        _windowCommands.tryEmit(SpatialWindowCommand.CloseToolboxWindow)
        scanWaveFx.triggerPulse(latestEyeOrigin)
        source.resumeScan()
        _scanGuideState.value = scanGuideTracker.buildState(paintEngine.areaStats.value, isScanning = true)
    }

    private fun showWelcomeToast(message: String, durationMs: Long = 4500L) {
        welcomeToastJob?.cancel()
        _welcomeToastText.value = message
        welcomeToastJob = mainScope.launch {
            delay(durationMs)
            _welcomeToastText.value = null
        }
    }

    /** Clears everything and starts a brand-new full room scan. */
    fun fullRescanSpace() {
        startMeshSource(_meshSourceMode.value)
    }

    fun toggleLockSpace() {
        if (_isSpaceLocked.value) {
            resumeIncrementalScan()
        } else {
            lockCurrentSpace()
        }
    }

    fun setAppMode(mode: AppMode) {
        if (_appMode.value == mode) return
        _appMode.value = mode
        if (mode == AppMode.CREATIVE) {
            battleStateMachine.stopBattle()
            aiSpiritSystem.clearSpirits()
            _statusBanner.value = "自由涂鸦模式 · 任意喷涂或开启语义一键填色"
        } else {
            _semanticFillEnabled.value = false
            _statusBanner.value = "白界争锋备战中 · 点击开始 90 秒占地对决！"
        }
        syncGunColor()
    }

    fun selectColor(swatch: PaletteColor) {
        _selectedColor.value = swatch
        if (!swatch.isEraser) {
            recordRecentColor(swatch)
        }
        spatialPalette3D.setActiveColor(swatch)
        syncGunColor()
    }

    /** Switches the unified spatial scene renderer between the 4 built-in visual styles with zero paint loss. */
    fun selectWorldVisualStyle(style: WorldVisualStyle) {
        notifyUiInteraction(260L)
        if (_worldVisualStyle.value == style) return
        _worldVisualStyle.value = style
        renderer.setWorldVisualStyle(style, paintEngine.snapshotChunks())
        worldAtmosphereFx.setStyle(style, enabled = _isSpaceLocked.value)
        soundManager.playAt(SpatialSoundManager.SoundEffect.POP, latestEyeOrigin + latestEyeForward * 0.9f, 0.55f)
        _statusBanner.value = "空间世界已切换：${style.nameZh}（保留全部笔迹）"
    }

    /** Toggles architectural outlines on stylized worlds (`PURE_WHITE_INK` always retains crisp ink lines). */
    fun setShowStyleOutlines(show: Boolean) {
        notifyUiInteraction(220L)
        if (_showStyleOutlines.value == show) return
        _showStyleOutlines.value = show
        renderer.setShowStyleOutlines(show)
        _statusBanner.value = if (show) "风格描边：已开启" else "风格描边：已关闭（纯净质感）"
    }

    fun toggleSpatialPalette3D() {
        setSpatialPalette3DVisible(!_isPalette3DVisible.value)
    }

    fun setSpatialPalette3DVisible(show: Boolean) {
        notifyUiInteraction(260L)
        val allowShow = show && _isSpaceLocked.value
        _isPalette3DVisible.value = allowShow
        spatialPalette3D.setVisible(allowShow, latestEyeOrigin, latestEyeForward)
        if (allowShow) {
            spatialPalette3D.setActiveColor(_selectedColor.value)
            soundManager.playAt(SpatialSoundManager.SoundEffect.POP, latestEyeOrigin + latestEyeForward * 0.6f, 0.55f)
            _statusBanner.value = "3D 悬浮星环色盘已呼出 · 直接瞄准色球点击取色"
        }
    }

    private fun applyPalette3DSelection(selection: Palette3DSelection) {
        notifyUiInteraction(280L)
        clearActiveSpatialPointerHold()
        when (selection) {
            is Palette3DSelection.PickColor -> {
                selectColor(selection.swatch)
                splashFx.emitSplash(selection.worldPos, latestEyeForward * -1f, PaintColor.fromArgb(selection.swatch.argb), count = 8)
                soundManager.playAt(SpatialSoundManager.SoundEffect.POP, selection.worldPos, 0.65f)
                _statusBanner.value = "3D色盘取色：${selection.swatch.nameZh}"
            }
            is Palette3DSelection.ToggleEraser -> {
                if (_selectedColor.value.isEraser) {
                    val fallback = _recentColors.value.firstOrNull() ?: BlankCanvasPalette.swatches.first()
                    selectColor(fallback)
                    _statusBanner.value = "已切回画笔：${fallback.nameZh}"
                } else {
                    selectColor(BlankCanvasPalette.eraserSwatch)
                    _statusBanner.value = "已切换为漂白橡皮擦"
                }
                soundManager.playAt(SpatialSoundManager.SoundEffect.POP, selection.worldPos, 0.6f)
            }
            is Palette3DSelection.CycleTheme -> {
                splashFx.emitSplash(selection.worldPos, latestEyeForward * -1f, currentActivePaintColor(), count = 6)
                soundManager.playAt(SpatialSoundManager.SoundEffect.POP, selection.worldPos, 0.6f)
                _statusBanner.value = "3D色盘色系切换：${selection.themeNameZh}"
            }
            is Palette3DSelection.SetToneLevel -> {
                soundManager.playAt(SpatialSoundManager.SoundEffect.POP, selection.worldPos, 0.55f)
                _statusBanner.value = "3D色盘明度倾向：${selection.toneLabelZh}"
            }
            is Palette3DSelection.DismissPalette -> {
                _isPalette3DVisible.value = false
                soundManager.playAt(SpatialSoundManager.SoundEffect.POP, selection.worldPos, 0.45f)
                _statusBanner.value = "已收起 3D 悬浮色盘"
            }
        }
    }

    private fun recordRecentColor(swatch: PaletteColor) {
        if (swatch.isEraser) return
        val current = _recentColors.value
        if (current.firstOrNull()?.argb == swatch.argb) return
        val updated = buildList(6) {
            add(swatch)
            for (item in current) {
                if (item.argb != swatch.argb && size < 6) add(item)
            }
        }
        _recentColors.value = updated
    }

    /** Temporary Grip-held eraser shortcut on PICO controllers (releases cleanly back to active color). */
    fun setTemporaryEraserHeld(held: Boolean) {
        if (temporaryEraserHeld == held) return
        temporaryEraserHeld = held
        syncGunColor()
        if (held) {
            _statusBanner.value = "临时橡皮擦模式（松开握持键恢复画笔）"
        }
    }

    /** Smoothly adjusts brush radius from controller thumbstick Y-axis without opening the menu. */
    fun adjustBrushRadiusByThumbstick(axisY: Float, dtSec: Float) {
        if (kotlin.math.abs(axisY) < 0.25f) return
        val curT = BrushSizeRange.radiusToSlider(_brushRadiusMeters.value)
        val nextT = (curT + axisY * dtSec * 0.65f).coerceIn(0f, 1f)
        setBrushRadiusMeters(BrushSizeRange.sliderToRadius(nextT))
    }

    fun setToolboxPageIndex(index: Int) {
        _toolboxPageIndex.value = index.coerceIn(0, 3)
    }

    fun setToolboxMounted(mounted: Boolean) {
        isToolboxMounted = mounted
        if (!mounted) {
            setUiSurfaceHovered("toolbox_window", false)
        } else {
            recordToolboxSpawnPose()
        }
    }

    fun recordToolboxSpawnPose(
        eyeOrigin: Vec3f = latestEyeOrigin,
        eyeForward: Vec3f = latestEyeForward,
    ) {
        val fwd = eyeForward.normalized()
        toolboxAnchorPos = eyeOrigin + fwd * 1.15f
    }

    /**
     * Returns true when the Toolbox window is already mounted in 3D space, but has fallen
     * outside the user's comfortable center FOV (turned > ~28° away or walked too close/far).
     */
    fun shouldResummonToolboxToCenter(
        eyeOrigin: Vec3f = latestEyeOrigin,
        eyeForward: Vec3f = latestEyeForward,
    ): Boolean = InputGuardLogic.shouldResummonToolboxToCenter(
        isToolboxMounted = isToolboxMounted,
        toolboxAnchorPos = toolboxAnchorPos,
        eyeOrigin = eyeOrigin,
        eyeForward = eyeForward,
    )

    /** Tracks whether the controller/hand/mouse pointer is currently hovering over any Compose UI surface. */
    fun setUiSurfaceHovered(surfaceId: String, hovered: Boolean) {
        if (hovered) {
            hoveredUiSurfaces.add(surfaceId)
        } else {
            hoveredUiSurfaces.remove(surfaceId)
        }
    }

    /**
     * Suppresses paint-gun trigger firing briefly whenever the user interacts with ANY UI button
     * (e.g. Undo pill, Menu button, Palette wheel) so clicking UI never sprays a stray dot behind it.
     */
    fun notifyUiInteraction(graceMs: Long = 260L) {
        val until = java.lang.System.currentTimeMillis() + graceMs
        if (until > uiSuppressSprayUntilMs) {
            uiSuppressSprayUntilMs = until
        }
        if (wasTriggerHeld) {
            suppressTriggerUntilRelease = true
        }
    }

    /** Marks that SpatialView's own pointer/tap handler already painted this press (prevents duplicate muzzle fire). */
    fun markSpatialPointerConsumed(nowMs: Long = java.lang.System.currentTimeMillis()) {
        lastSpatialPointerMs = nowMs
    }

    /** Tracks an active press-and-hold on SpatialView so continuous spraying fires smoothly at the cursor point. */
    fun updateActiveSpatialPointerHold(
        hitPos: Vec3f,
        targetEntity: Entity?,
        nowMs: Long = java.lang.System.currentTimeMillis(),
    ) {
        isSpatialPointerHeld = true
        activeSpatialPointerHitPos = hitPos
        activeSpatialPointerTarget = targetEntity
        lastSpatialPointerMs = nowMs
        lastSpatialHoldSprayMs = nowMs
    }

    fun clearActiveSpatialPointerHold() {
        isSpatialPointerHeld = false
        activeSpatialPointerHitPos = null
        activeSpatialPointerTarget = null
    }

    fun isUiPointerActive(nowMs: Long = java.lang.System.currentTimeMillis()): Boolean =
        hoveredUiSurfaces.isNotEmpty() || nowMs < uiSuppressSprayUntilMs

    /** Pure-logic decision gate for controller trigger spraying (unit-tested for BUG-017 & BUG-018). */
    internal fun evaluateTriggerSprayAllowed(
        isEmulator: Boolean,
        isSpaceLocked: Boolean,
        isTriggerHeld: Boolean,
        wasTriggerHeld: Boolean,
        isUiActive: Boolean,
        alreadySuppressed: Boolean,
        triggerHeldDurationMs: Long,
        msSinceSpatialPointer: Long,
    ): Pair<Boolean, Boolean> = InputGuardLogic.evaluateTriggerSprayAllowed(
        isEmulator = isEmulator,
        isSpaceLocked = isSpaceLocked,
        isTriggerHeld = isTriggerHeld,
        wasTriggerHeld = wasTriggerHeld,
        isUiActive = isUiActive,
        alreadySuppressed = alreadySuppressed,
        triggerHeldDurationMs = triggerHeldDurationMs,
        msSinceSpatialPointer = msSinceSpatialPointer,
    )

    /** Steps 1 commit backward along the active creative timeline branch (supports tap & long-press rapid Undo). */
    fun undoLastStroke(): Boolean {
        notifyUiInteraction(280L)
        if (strokeModifiedThisChain) {
            breakFineStrokeChain()
        }
        val (targetCommit, nextTimeline) = timelineGraph.stepBack()
        if (targetCommit != null) {
            applyTimelineCommit(targetCommit, nextTimeline)
            soundManager.playAt(SpatialSoundManager.SoundEffect.POP, latestEyeOrigin + latestEyeForward * 0.8f, 0.45f)
            _statusBanner.value = "已回退至 #${targetCommit.id} ${targetCommit.labelZh}"
            return true
        }
        val ok = surfaceCanvas.buffer.undo()
        if (ok) {
            paintEngine.syncFineSurfaceCoverage(surfaceCanvas.buffer)
            syncUndoAndUsageState()
            soundManager.playAt(SpatialSoundManager.SoundEffect.POP, latestEyeOrigin + latestEyeForward * 0.8f, 0.45f)
            _statusBanner.value = "已撤销上一笔"
        }
        return ok
    }

    /** Steps 1 commit forward along the active creative timeline branch (Redo). */
    fun redoLastStroke(): Boolean {
        notifyUiInteraction(280L)
        val (targetCommit, nextTimeline) = timelineGraph.stepForward()
        if (targetCommit != null) {
            applyTimelineCommit(targetCommit, nextTimeline)
            soundManager.playAt(SpatialSoundManager.SoundEffect.POP, latestEyeOrigin + latestEyeForward * 0.8f, 0.45f)
            _statusBanner.value = "已前进至 #${targetCommit.id} ${targetCommit.labelZh}"
            return true
        }
        val ok = surfaceCanvas.buffer.redo()
        if (ok) {
            paintEngine.syncFineSurfaceCoverage(surfaceCanvas.buffer)
            syncUndoAndUsageState()
            soundManager.playAt(SpatialSoundManager.SoundEffect.POP, latestEyeOrigin + latestEyeForward * 0.8f, 0.45f)
            _statusBanner.value = "已重做笔迹"
        }
        return ok
    }

    /** Jumps instantaneously to any historical commit on the timeline scrubber. */
    fun checkoutTimelineCommit(commitId: Int) {
        notifyUiInteraction(260L)
        if (strokeModifiedThisChain) breakFineStrokeChain()
        val (commit, nextTimeline) = timelineGraph.checkoutCommit(commitId)
        if (commit != null) {
            applyTimelineCommit(commit, nextTimeline)
            soundManager.playAt(SpatialSoundManager.SoundEffect.POP, latestEyeOrigin + latestEyeForward * 0.8f, 0.45f)
            _statusBanner.value = "时间线定位：#${commit.id} ${commit.labelZh}"
        }
    }

    /** Explicitly forks a new Git-style creative branch from the current canvas commit. */
    fun createTimelineBranch(customNameZh: String? = null) {
        notifyUiInteraction(260L)
        if (strokeModifiedThisChain) breakFineStrokeChain()
        val accent = _selectedColor.value.takeIf { !it.isEraser }?.argb
        val (branch, nextTimeline) = timelineGraph.createBranchFromCurrent(customNameZh, accent)
        _timelineState.value = nextTimeline
        syncUndoAndUsageState()
        soundManager.playAt(SpatialSoundManager.SoundEffect.POP, latestEyeOrigin + latestEyeForward * 0.8f, 0.6f)
        _statusBanner.value = "已创建新分支「${branch.nameZh}」，可大胆尝试不同涂装方案"
    }

    /** Switches live between creative branches, restoring that branch's latest 3D strokes in < 2ms. */
    fun checkoutTimelineBranch(branchId: String) {
        notifyUiInteraction(260L)
        if (strokeModifiedThisChain) breakFineStrokeChain()
        val (commit, nextTimeline) = timelineGraph.checkoutBranch(branchId)
        if (commit != null) {
            applyTimelineCommit(commit, nextTimeline)
            soundManager.playAt(SpatialSoundManager.SoundEffect.POP, latestEyeOrigin + latestEyeForward * 0.8f, 0.55f)
            _statusBanner.value = "已切换至「${nextTimeline.activeBranch?.nameZh ?: branchId}」"
        }
    }

    /** Removes a non-main branch and returns cleanly to `main` if it was active. */
    fun deleteTimelineBranch(branchId: String) {
        notifyUiInteraction(260L)
        val (commit, nextTimeline) = timelineGraph.deleteBranch(branchId)
        if (commit != null) {
            applyTimelineCommit(commit, nextTimeline)
        } else {
            _timelineState.value = nextTimeline
            syncUndoAndUsageState()
        }
        _statusBanner.value = "已删除分支"
    }

    private fun applyTimelineCommit(
        commit: com.blankcanvas.spatial.core.paint.CanvasCommit,
        nextTimeline: TimelineUiState,
    ) {
        surfaceCanvas.buffer.restoreActiveSnapshot(commit.surfaceSnapshot)
        surfaceCanvas.syncIfDirty()
        paintEngine.syncFineSurfaceCoverage(surfaceCanvas.buffer)
        _timelineState.value = nextTimeline
        syncUndoAndUsageState()
    }

    private fun resetCreativeTimeline() {
        strokeModifiedThisChain = false
        _timelineState.value = timelineGraph.reset()
        syncUndoAndUsageState()
    }

    private fun syncUndoAndUsageState() {
        val timeline = _timelineState.value
        _canUndo.value = timeline.canUndo || strokeModifiedThisChain || surfaceCanvas.buffer.canUndo
        _canRedo.value = timeline.canRedo || surfaceCanvas.buffer.canRedo
        _canvasUsagePercent.value = surfaceCanvas.buffer.usagePercent
    }

    fun selectBrushSize(size: BrushSize) {
        _brushSize.value = size
        _brushRadiusMeters.value = BrushSizeRange.clamp(size.fineStrokeRadiusMeters)
    }

    /** Continuously adjusts the fine surface brush radius (`0.4cm..12.0cm`). */
    fun setBrushRadiusMeters(radiusMeters: Float) {
        val clamped = BrushSizeRange.clamp(radiusMeters)
        _brushRadiusMeters.value = clamped
        _brushSize.value = BrushSizeRange.nearestLegacySize(clamped)
    }

    fun selectBrushType(type: BrushType) {
        _brushType.value = type
    }

    fun setSemanticFillEnabled(enabled: Boolean) {
        _semanticFillEnabled.value = enabled
        if (enabled) {
            _statusBanner.value = "语义一键填色已开启 · 点击书桌/沙发/墙面瞬间整块上色"
        }
    }

    fun setAudioMuted(muted: Boolean) {
        _isAudioMuted.value = muted
        soundManager.isMuted = muted
    }

    fun setCanvasOpacityMode(mode: CanvasOpacityMode) {
        _canvasOpacityMode.value = mode
        renderer.setCanvasOpacityMode(mode)
        surfaceCanvas.setCanvasOpacityMode(mode)
        _statusBanner.value = "视觉模式已切换：${mode.labelZh}"
    }

    fun cycleCanvasOpacityMode() {
        val entries = CanvasOpacityMode.entries
        val next = entries[(_canvasOpacityMode.value.ordinal + 1) % entries.size]
        setCanvasOpacityMode(next)
    }

    fun setBattleDifficulty(difficulty: BattleDifficulty) {
        battleStateMachine.setDifficulty(difficulty)
    }

    fun setSpiritCount(count: Int) {
        battleStateMachine.setSpiritCount(count)
    }

    fun setTeamPreset(preset: TeamColorPreset) {
        battleStateMachine.setTeamPreset(preset)
        syncGunColor()
    }

    /** Starts a fresh 90-second Player vs AI Spirit territory battle. */
    fun startTerritoryBattle() {
        _appMode.value = AppMode.BATTLE
        _semanticFillEnabled.value = false
        if (!_isSpaceLocked.value) {
            lockCurrentSpace()
        }
        paintEngine.resetAllToWhite()
        surfaceCanvas.clearAll()
        resetCreativeTimeline()
        setSpatialPalette3DVisible(false)
        renderer.syncDirtyChunks(paintEngine.snapshotChunks())

        val cfg = battleStateMachine.state.value
        battleStateMachine.startBattle()
        syncGunColor()
        aiSpiritSystem.spawnSpirits(
            count = cfg.spiritCount,
            aiColor = cfg.teamPreset.aiColor,
            playerColor = cfg.teamPreset.playerColor,
            userOrigin = latestAimOrigin,
            userForward = latestAimDirection,
        )
        _windowCommands.tryEmit(SpatialWindowCommand.CloseResultWindow)
        _windowCommands.tryEmit(SpatialWindowCommand.CloseToolboxWindow)
        soundManager.playAt(SpatialSoundManager.SoundEffect.SEMANTIC_FILL, Vec3f(0f, 1.4f, -1.2f))
        _statusBanner.value = "白界争锋开始！抢占面积，连续命中精灵 3 次触发颜料爆裂！"
    }

    fun stopTerritoryBattle() {
        battleStateMachine.stopBattle()
        aiSpiritSystem.clearSpirits()
        _statusBanner.value = "对战已中止"
    }

    fun finishBattleEarly() {
        if (battleStateMachine.state.value.phase != BattlePhase.ACTIVE) return
        val result = battleStateMachine.finishNow(paintEngine.areaStats.value)
        onBattleFinished(result.winner.titleZh)
    }

    /** Bleaches the whole room back to crisp pure white. */
    fun bleachResetRoom() {
        paintEngine.resetAllToWhite()
        surfaceCanvas.clearAll()
        resetCreativeTimeline()
        renderer.syncDirtyChunks(paintEngine.snapshotChunks())
        soundManager.playAt(SpatialSoundManager.SoundEffect.SEMANTIC_FILL, Vec3f(0f, 1.4f, -1.0f), 0.75f)
        _statusBanner.value = "房间已一键漂白重置"
    }

    /** Ends the active continuous precision brush ribbon and records a Git-style timeline commit. */
    fun breakFineStrokeChain() {
        surfaceCanvas.buffer.breakStrokeChain()
        if (strokeModifiedThisChain && _appMode.value == AppMode.CREATIVE) {
            strokeModifiedThisChain = false
            val wasDetached = _timelineState.value.isDetachedFromTip
            val prevBranchId = _timelineState.value.activeBranchId
            val (_, nextTimeline) = timelineGraph.recordCommit(
                labelZh = lastStrokeLabelZh,
                colorArgb = lastStrokeColorArgb,
                surfaceSnapshot = surfaceCanvas.buffer.exportActiveSnapshot(),
            )
            _timelineState.value = nextTimeline
            if (wasDetached && nextTimeline.activeBranchId != prevBranchId) {
                _statusBanner.value = "已从历史节点自动创建「${nextTimeline.activeBranch?.nameZh ?: "新分支"}」"
            }
        }
        syncUndoAndUsageState()
    }

    /**
     * Handles a direct 3D spatial tap or continuous drag spray on either an AI Spirit
     * or a room surface mesh entity.
     */
    fun handleSurfaceInteraction(
        hitPosition: Vec3f,
        hitNormal: Vec3f = Vec3f.UP,
        targetEntity: Entity? = null,
        rayOrigin: Vec3f = if (_gunHoldSource.value == GunHoldSource.HMD_ASSIST) latestEyeOrigin else latestAimOrigin,
    ) {
        // 0. Check pure-3D Volumetric Orbital Spatial Palette FIRST so clicking a 3D orb NEVER paints behind it!
        val toHitInit = hitPosition - rayOrigin
        val distInit = toHitInit.length()
        val aimDirInit = if (distInit > 1e-4f) toHitInit * (1f / distInit) else latestAimDirection
        if (_isPalette3DVisible.value) {
            val eyeToHit = hitPosition - latestEyeOrigin
            val eyeDir = if (eyeToHit.lengthSquared() > 1e-6f) eyeToHit.normalized() else latestEyeForward
            val paletteSel = spatialPalette3D.trySelectAlongRay(latestEyeOrigin, eyeDir)
                ?: spatialPalette3D.trySelectAlongRay(rayOrigin, aimDirInit)
                ?: spatialPalette3D.trySelectNearPoint(hitPosition)
            if (paletteSel != null) {
                applyPalette3DSelection(paletteSel)
                return
            }
        }

        paintGun.triggerRecoil()
        // 1. Check if player hit an AI Spirit directly in Battle Mode (both entity ID and fast ray-sphere test)
        if (battleStateMachine.state.value.phase == BattlePhase.ACTIVE) {
            val spiritId = aiSpiritSystem.resolveSpiritId(targetEntity)
                ?: aiSpiritSystem.raycastSpirit(rayOrigin, aimDirInit, maxDistance = distInit + 0.5f)?.first
            if (spiritId != null) {
                triggerSpiritHit(spiritId)
                return
            }
        }

        val activePaintColor = currentActivePaintColor()
        val activeOwner = currentActivePaintOwner()

        // 2. Semantic One-Click Fill (Creative Mode) — resolves chunk from either per-chunk entity or baked BVH raycast
        if (_appMode.value == AppMode.CREATIVE && _semanticFillEnabled.value) {
            val rayHit = if (renderer.resolveChunkId(targetEntity) == null) {
                paintEngine.raycast(rayOrigin, aimDirInit, maxDistance = distInit + 0.50f)
            } else {
                null
            }
            val chunkId = renderer.resolveChunkId(targetEntity) ?: rayHit?.chunkId
            if (chunkId != null) {
                val chunk = paintEngine.getChunk(chunkId)
                val cat = rayHit?.semanticCategory ?: chunk?.primaryCategory ?: SemanticCategory.OTHER
                val modified = paintEngine.paintSemanticAtHit(chunkId, cat, activePaintColor, activeOwner)
                if (modified > 0) {
                    splashFx.emitBombBurst(hitPosition, activePaintColor, count = 20)
                    soundManager.playAt(SpatialSoundManager.SoundEffect.SEMANTIC_FILL, hitPosition)
                    _statusBanner.value = "语义一键填色：${chunk?.displayName ?: cat.displayNameZh} 已上色！"
                }
                return
            }
        }

        // 3. Fine Surface Paint Canvas (Precision ribbon / Splatoon Scatter / Multi-Ray Paint Bomb / Eraser)
        val toHit = hitPosition - rayOrigin
        val dist = toHit.length()
        val aimDir = if (dist > 1e-4f) toHit * (1f / dist) else latestAimDirection
        val exactHit = paintEngine.raycast(rayOrigin, aimDir, maxDistance = dist + 0.40f)
        val useExact = exactHit != null && (exactHit.position - hitPosition).length() <= 0.18f

        val resolvedPos = if (useExact) exactHit!!.position else hitPosition
        val resolvedNormal = when {
            useExact -> exactHit!!.normal
            hitNormal != Vec3f.UP -> hitNormal
            else -> (rayOrigin - hitPosition).normalized()
        }
        val resolvedCat = when {
            useExact -> exactHit!!.semanticCategory
            else -> renderer.resolveChunkId(targetEntity)
                ?.let { paintEngine.getChunk(it)?.primaryCategory }
                ?: SemanticCategory.OTHER
        }

        applyFinePaintStroke(
            hitPos = resolvedPos,
            hitNormal = resolvedNormal,
            semanticCategory = resolvedCat,
            rayOrigin = rayOrigin,
            rayDir = aimDir,
            color = activePaintColor,
            owner = activeOwner,
        )
    }

    /**
     * Fires a paint ray from [origin] along [direction] (used by HMD/controller ray aim
     * AND by the Emulator quick-spray button).
     */
    fun sprayAlongRay(
        origin: Vec3f = latestAimOrigin,
        direction: Vec3f = latestAimDirection,
    ) {
        if (_isPalette3DVisible.value) {
            val paletteSel = spatialPalette3D.trySelectAlongRay(origin, direction)
            if (paletteSel != null) {
                applyPalette3DSelection(paletteSel)
                return
            }
        }
        paintGun.triggerRecoil()
        if (battleStateMachine.state.value.phase == BattlePhase.ACTIVE) {
            val spiritHit = aiSpiritSystem.raycastSpirit(origin, direction)
            if (spiritHit != null) {
                triggerSpiritHit(spiritHit.first)
                return
            }
        }

        val hit = paintEngine.raycast(origin, direction) ?: return
        val activeColor = currentActivePaintColor()
        val activeOwner = currentActivePaintOwner()

        if (_appMode.value == AppMode.CREATIVE && _semanticFillEnabled.value) {
            val modified = paintEngine.paintSemanticAtHit(
                chunkId = hit.chunkId,
                targetCategory = hit.semanticCategory,
                color = activeColor,
                owner = activeOwner,
            )
            if (modified > 0) {
                splashFx.emitBombBurst(hit.position, activeColor, count = 20)
                soundManager.playAt(SpatialSoundManager.SoundEffect.SEMANTIC_FILL, hit.position)
                _statusBanner.value = "语义一键填色：${hit.semanticCategory.displayNameZh} 已瞬间染色！"
            }
            return
        }

        applyFinePaintStroke(
            hitPos = hit.position,
            hitNormal = hit.normal,
            semanticCategory = hit.semanticCategory,
            rayOrigin = origin,
            rayDir = direction.normalized(),
            color = activeColor,
            owner = activeOwner,
        )
    }

    /**
     * Paints fine artist strokes, Splatoon-inspired organic splats with multi-ray corner wrapping,
     * or precision eraser directly onto [surfaceCanvas], completely decoupled from room triangle size.
     */
    private fun applyFinePaintStroke(
        hitPos: Vec3f,
        hitNormal: Vec3f,
        semanticCategory: SemanticCategory,
        rayOrigin: Vec3f,
        rayDir: Vec3f,
        color: PaintColor,
        owner: Byte,
    ) {
        val size = _brushSize.value
        // In 90s Territory Battle, enforce at least 4.5cm turf-war radius so battles feel punchy
        val fineRadius = if (_appMode.value == AppMode.BATTLE) {
            maxOf(_brushRadiusMeters.value, 0.045f)
        } else {
            _brushRadiusMeters.value
        }
        val orientedNormal = SurfacePaintBuffer.orientNormalTowardView(hitPos, hitNormal, rayOrigin)

        if (owner == PaintOwner.UNPAINTED) {
            surfaceCanvas.buffer.eraseAt(hitPos, fineRadius * 1.65f)
            paintEngine.paintAtPoint(
                impactPos = hitPos,
                brushSize = size,
                brushType = BrushType.PRECISION,
                color = color,
                owner = PaintOwner.UNPAINTED,
            )
            strokeModifiedThisChain = true
            lastStrokeLabelZh = "橡皮擦除"
            lastStrokeColorArgb = 0xFFF8FAFC.toInt()
            paintEngine.syncFineSurfaceCoverage(surfaceCanvas.buffer)
            syncUndoAndUsageState()
            soundManager.playAt(SpatialSoundManager.SoundEffect.SPRAY, hitPos, 0.55f)
            return
        }

        strokeModifiedThisChain = true
        lastStrokeColorArgb = color.toArgbInt()
        lastStrokeLabelZh = when (_brushType.value) {
            BrushType.BOMB -> "颜料炸弹"
            BrushType.SCATTER -> "飞溅涂鸦"
            BrushType.PRECISION -> "${_selectedColor.value.nameZh} 笔迹"
        }

        when (_brushType.value) {
            BrushType.PRECISION -> {
                surfaceCanvas.buffer.addPrecisionStroke(
                    hitPos = hitPos,
                    rawNormal = hitNormal,
                    radiusMeters = fineRadius,
                    color = color,
                    owner = owner,
                    semanticCategory = semanticCategory,
                    viewOrigin = rayOrigin,
                    probe = surfaceProbe,
                )
                splashFx.emitSplash(hitPos, orientedNormal, color, count = 4)
                soundManager.playAt(SpatialSoundManager.SoundEffect.SPRAY, hitPos, 0.72f)
            }
            BrushType.SCATTER -> {
                surfaceCanvas.buffer.addOrganicSplat(
                    hitPos = hitPos,
                    rawNormal = hitNormal,
                    radiusMeters = fineRadius * 1.35f,
                    color = color,
                    owner = owner,
                    semanticCategory = semanticCategory,
                    viewOrigin = rayOrigin,
                    includeSatelliteDrops = true,
                    probe = surfaceProbe,
                )
                stampMultiRayCornerWrap(
                    rayOrigin = rayOrigin,
                    baseDir = rayDir,
                    rayCount = 5,
                    spreadTan = 0.085f,
                    subRadius = fineRadius * 0.55f,
                    color = color,
                    owner = owner,
                )
                splashFx.emitSplash(hitPos, orientedNormal, color, count = 10)
                soundManager.playAt(SpatialSoundManager.SoundEffect.POP, hitPos)
            }
            BrushType.BOMB -> {
                surfaceCanvas.buffer.addOrganicSplat(
                    hitPos = hitPos,
                    rawNormal = hitNormal,
                    radiusMeters = fineRadius * 2.25f,
                    color = color,
                    owner = owner,
                    semanticCategory = semanticCategory,
                    viewOrigin = rayOrigin,
                    includeSatelliteDrops = true,
                    probe = surfaceProbe,
                )
                stampMultiRayCornerWrap(
                    rayOrigin = rayOrigin,
                    baseDir = rayDir,
                    rayCount = 12,
                    spreadTan = 0.19f,
                    subRadius = fineRadius * 0.85f,
                    color = color,
                    owner = owner,
                )
                splashFx.emitBombBurst(hitPos, color, count = 24)
                soundManager.playAt(SpatialSoundManager.SoundEffect.PAINT_BOMB, hitPos)
            }
        }
        paintEngine.syncFineSurfaceCoverage(surfaceCanvas.buffer)
        syncUndoAndUsageState()
    }

    /**
     * Splatoon-inspired Multi-Ray Corner Wrapping: fires jittered sub-rays around [baseDir]
     * so scatter drops and paint bombs wrap naturally across 90° wall corners, curtains, and edges.
     */
    private fun stampMultiRayCornerWrap(
        rayOrigin: Vec3f,
        baseDir: Vec3f,
        rayCount: Int,
        spreadTan: Float,
        subRadius: Float,
        color: PaintColor,
        owner: Byte,
    ) {
        val dir = baseDir.normalized()
        val (uAxis, vAxis) = SurfacePaintBuffer.buildTangentBasis(dir)
        val twoPi = (PI * 2.0).toFloat()
        for (i in 0 until rayCount) {
            val angle = twoPi * i / rayCount + (sprayRandom.nextFloat() - 0.5f) * 0.45f
            val radial = spreadTan * (0.45f + sprayRandom.nextFloat() * 0.55f)
            val subDir = (dir + uAxis * (cos(angle) * radial) + vAxis * (sin(angle) * radial)).normalized()
            val subHit = paintEngine.raycast(rayOrigin, subDir) ?: continue
            val dropRadius = subRadius * (0.72f + sprayRandom.nextFloat() * 0.48f)
            surfaceCanvas.buffer.addOrganicSplat(
                hitPos = subHit.position,
                rawNormal = subHit.normal,
                radiusMeters = dropRadius,
                color = color,
                owner = owner,
                semanticCategory = subHit.semanticCategory,
                viewOrigin = rayOrigin,
                includeSatelliteDrops = false,
                probe = surfaceProbe,
            )
        }
    }

    /** Quick semantic fill triggered from Toolbox (e.g. "整张桌面一键上色"). */
    fun quickSemanticFill(category: SemanticCategory) {
        val color = currentActivePaintColor()
        val owner = currentActivePaintOwner()
        val modified = paintEngine.paintAllBySemantic(category, color, owner)
        if (modified > 0) {
            val matchingChunk = paintEngine.snapshotChunks().firstOrNull { it.primaryCategory == category }
            val fxPos = if (matchingChunk != null) {
                Vec3f(
                    (matchingChunk.boundsMin.x + matchingChunk.boundsMax.x) * 0.5f,
                    (matchingChunk.boundsMin.y + matchingChunk.boundsMax.y) * 0.5f,
                    (matchingChunk.boundsMin.z + matchingChunk.boundsMax.z) * 0.5f,
                )
            } else {
                latestAimOrigin + latestAimDirection * 1.4f
            }
            splashFx.emitBombBurst(fxPos, color, count = 22)
            soundManager.playAt(SpatialSoundManager.SoundEffect.SEMANTIC_FILL, fxPos)
            _statusBanner.value = "语义一键填色：所有「${category.displayNameZh}」已染为选中色！"
        }
    }

    /** Saves current room paint state to local JSON snapshot storage. */
    fun saveCurrentSnapshot(customTitle: String? = null): PaintSnapshot? {
        val storage = snapshotStorage ?: return null
        val now = java.lang.System.currentTimeMillis()
        val stamp = SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()).format(Date(now))
        val title = customTitle?.takeIf { it.isNotBlank() } ?: "白界作品 $stamp"
        val snap = paintEngine.exportSnapshot(
            id = "snap_$now",
            title = title,
            timestampMs = now,
            surfaceBuffer = surfaceCanvas.buffer,
        )
        storage.save(snap)
        refreshSnapshots()
        _statusBanner.value = "已保存空间涂色快照：「$title」（含 ${snap.surfacePaint.triangleCount} 片精细笔迹）"
        return snap
    }

    fun loadSnapshot(snapshot: PaintSnapshot) {
        val count = paintEngine.restoreSnapshot(snapshot, surfaceBuffer = surfaceCanvas.buffer)
        surfaceCanvas.syncIfDirty()
        renderer.syncDirtyChunks(paintEngine.snapshotChunks())
        timelineGraph.reset()
        val (_, nextTimeline) = timelineGraph.recordCommit(
            labelZh = "载入「${snapshot.title.take(10)}」",
            colorArgb = 0xFF38BDF8.toInt(),
            surfaceSnapshot = surfaceCanvas.buffer.exportActiveSnapshot(),
        )
        _timelineState.value = nextTimeline
        strokeModifiedThisChain = false
        syncUndoAndUsageState()
        soundManager.playAt(SpatialSoundManager.SoundEffect.SEMANTIC_FILL, Vec3f(0f, 1.4f, -1.2f))
        _statusBanner.value = "已载入作品「${snapshot.title}」（恢复 $count 块底色 + ${snapshot.surfacePaint.triangleCount} 片精细笔迹）"
    }

    fun deleteSnapshot(snapshotId: String) {
        snapshotStorage?.delete(snapshotId)
        refreshSnapshots()
    }

    fun openGalleryWindow() {
        _resultTab.value = ResultWindowTab.SNAPSHOT_GALLERY
        _windowCommands.tryEmit(SpatialWindowCommand.OpenResultWindow(ResultWindowTab.SNAPSHOT_GALLERY))
    }

    fun openResultWindow(tab: ResultWindowTab = ResultWindowTab.BATTLE_SUMMARY) {
        _resultTab.value = tab
        _windowCommands.tryEmit(SpatialWindowCommand.OpenResultWindow(tab))
    }

    fun closeResultWindow() {
        _windowCommands.tryEmit(SpatialWindowCommand.CloseResultWindow)
    }

    fun openToolboxWindow() {
        _windowCommands.tryEmit(SpatialWindowCommand.OpenToolboxWindow)
    }

    fun closeToolboxWindow() {
        _windowCommands.tryEmit(SpatialWindowCommand.CloseToolboxWindow)
    }

    fun toggleToolboxWindow() {
        _windowCommands.tryEmit(SpatialWindowCommand.ToggleToolboxWindow)
    }

    /**
     * Updates the handheld 3D Paint Gun pose from controller tracking, hand tracking,
     * or HMD first-person fallback, and triggers continuous paint spraying when the
     * controller trigger or hand pinch gesture is held.
     */
    fun updateGunTrackingPose(
        position: Vec3f,
        rotation: Quat,
        source: GunHoldSource,
        isTriggerHeld: Boolean,
    ) {
        paintGun.updatePose(position, rotation, source, eyeOrigin = latestEyeOrigin)
        latestAimOrigin = paintGun.muzzleOrigin
        latestAimDirection = paintGun.aimDirection
        if (_gunHoldSource.value != source) {
            _gunHoldSource.value = source
        }
        val nowMs = java.lang.System.currentTimeMillis()
        if (isTriggerHeld && !wasTriggerHeld) {
            triggerHeldStartMs = nowMs
        }
        val (allowSpray, nextSuppressed) = evaluateTriggerSprayAllowed(
            isEmulator = isSpatialEmulator,
            isSpaceLocked = _isSpaceLocked.value,
            isTriggerHeld = isTriggerHeld,
            wasTriggerHeld = wasTriggerHeld,
            isUiActive = isUiPointerActive(nowMs),
            alreadySuppressed = suppressTriggerUntilRelease,
            triggerHeldDurationMs = nowMs - triggerHeldStartMs,
            msSinceSpatialPointer = nowMs - lastSpatialPointerMs,
        )
        val wasSuppressedBeforeRelease = suppressTriggerUntilRelease
        suppressTriggerUntilRelease = nextSuppressed

        if (allowSpray) {
            val intervalMs = if (_brushType.value == BrushType.BOMB) 220L else 38L
            if (nowMs - lastTriggerSprayMs >= intervalMs) {
                lastTriggerSprayMs = nowMs
                sprayAlongRay(paintGun.muzzleOrigin, paintGun.aimDirection)
            }
        } else if (!isTriggerHeld && wasTriggerHeld) {
            if (isSpatialPointerHeld) {
                clearActiveSpatialPointerHold()
                breakFineStrokeChain()
            } else if (!wasSuppressedBeforeRelease) {
                breakFineStrokeChain()
            }
            suppressTriggerUntilRelease = false
        }
        wasTriggerHeld = isTriggerHeld
    }

    /** Per-frame update invoked by [BlankCanvasFrameSystem] at native 60–90 FPS VSync. */
    internal fun onFrameUpdate(deltaTime: Float) {
        // Guard against SDK builds that pass deltaTime in milliseconds (> 1.0f) vs seconds
        val rawSec = if (deltaTime > 1.5f) deltaTime * 0.001f else deltaTime
        val dt = rawSec.coerceIn(0.001f, 0.08f)

        // 1. Frame-locked HMD / Controller / Hand / worldRoot pose sync (zero coroutine-vs-VSync judder)
        framePoseSync?.invoke()

        // 1a. Continuous press-and-hold cursor spraying (BUG-020: keeps spraying smoothly at the exact
        //     cursor hit while mouse/pointer button is held down, without ever firing the offset gun ray)
        if (isSpatialPointerHeld && _isSpaceLocked.value && !isUiPointerActive()) {
            val holdHit = activeSpatialPointerHitPos
            if (holdHit != null) {
                val nowHoldMs = java.lang.System.currentTimeMillis()
                val intervalMs = if (_brushType.value == BrushType.BOMB) 220L else 42L
                if (nowHoldMs - lastSpatialHoldSprayMs >= intervalMs) {
                    lastSpatialHoldSprayMs = nowHoldMs
                    handleSurfaceInteraction(
                        hitPosition = holdHit,
                        targetEntity = activeSpatialPointerTarget,
                    )
                }
            }
        }

        splashFx.update(dt)
        val scanningActive = _isScanning.value && !_isSpaceLocked.value

        // 1b. Gaze-cone progressive scan simulator (reveals staged real-room tiles only where you look!)
        if (scanningActive && _gazeScanSimEnabled.value) {
            val nowMs = java.lang.System.currentTimeMillis()
            val revealed = gazeScanSimulator.pollVisibleTiles(
                eyeOrigin = latestEyeOrigin,
                eyeForward = latestEyeForward,
                nowMs = nowMs,
                maxPerCall = 2,
            )
            if (revealed.isNotEmpty()) {
                val gen = scanGeneration.get()
                bgScope.launch {
                    for (tile in revealed) {
                        if (scanGeneration.get() != gen) break
                        if (removedSourceChunkIds.contains(tile.sourceGroupId)) continue
                        val prepared = com.blankcanvas.spatial.core.paint.PaintableChunk(tile)
                        if (!removedSourceChunkIds.contains(tile.sourceGroupId)) {
                            pendingRenderQueue.offer(
                                PreparedChunkJob(
                                    chunk = prepared,
                                    enableCollision = false,
                                    animateReveal = true,
                                    generation = gen,
                                ),
                            )
                        }
                    }
                }
            }
        }

        // 1c. Frame-paced GPU chunk upload (max 2 chunks/frame -> eliminates multi-second freeze!)
        val currentGen = scanGeneration.get()
        var uploadedThisFrame = 0
        while (uploadedThisFrame < 2) {
            val job = pendingRenderQueue.poll() ?: break
            if (job.generation != currentGen) continue
            if (removedSourceChunkIds.contains(job.chunk.data.sourceGroupId)) continue
            paintEngine.upsertPreparedChunk(job.chunk)
            scanGuideTracker.recordScannedChunk(job.chunk.data, latestEyeOrigin)
            renderer.upsertChunk(
                chunk = job.chunk,
                enableCollision = job.enableCollision || _isSpaceLocked.value,
                animateReveal = job.animateReveal && !_isSpaceLocked.value,
            )
            cachedAimSurfaceHit = null
            lastAimRayOrigin = Vec3f(Float.NaN, 0f, 0f)
            uploadedThisFrame++
        }
        if (uploadedThisFrame > 0 && scanningActive) {
            _scanGuideState.value = scanGuideTracker.buildState(
                paintEngine.areaStats.value,
                isScanning = true,
            )
        }

        // 1d. Time-sliced static collider attachment after locking (5 chunks/frame -> zero lock hitch)
        if (pendingCollisionAttach) {
            val attached = renderer.attachMissingCollisionsBatch(5)
            if (attached == 0 && pendingRenderQueue.isEmpty()) {
                pendingCollisionAttach = false
            }
        }

        scanWaveFx.update(
            deltaTimeSec = dt,
            isScanning = scanningActive,
            userOrigin = latestEyeOrigin,
            sectorCoverage = _scanGuideState.value.sectorCoverage,
        )
        worldAtmosphereFx.update(
            dt = dt,
            userOrigin = latestEyeOrigin,
            enabled = _isSpaceLocked.value && !scanningActive,
        )
        renderer.updateVisualTransitions(dt)

        if (scanningActive) {
            val nowMs = java.lang.System.currentTimeMillis()
            if (nowMs - lastScanGuideRefreshMs >= 140L) {
                lastScanGuideRefreshMs = nowMs
                val stats = paintEngine.areaStats.value
                scanGuideTracker.updateUserGaze(latestEyeForward, hasChunks = stats.chunkCount > 0)
                _scanGuideState.value = scanGuideTracker.buildState(stats, isScanning = true, nowMs = nowMs)
            }
        }

        // 2. Update 3D Orbital Palette floating animation & hover feedback, plus Paint Gun visuals.
        // Skip passive raycast completely while scanning (gun is tucked away), and cache when aim is steady.
        val muzzle = paintGun.muzzleOrigin
        val dir = paintGun.aimDirection
        val paletteHoverPos = if (!scanningActive && _isPalette3DVisible.value) {
            val prevHover = spatialPalette3D.hoveredLabelZh
            val pos = spatialPalette3D.update(dt, muzzle, dir)
            val nextHover = spatialPalette3D.hoveredLabelZh
            if (nextHover != null && nextHover != prevHover) {
                _statusBanner.value = "3D星环 · $nextHover"
            }
            pos
        } else {
            null
        }
        val spiritHit = if (!scanningActive && paletteHoverPos == null && battleStateMachine.state.value.phase == BattlePhase.ACTIVE) {
            aiSpiritSystem.raycastSpirit(muzzle, dir)
        } else {
            null
        }
        val surfaceHit = if (!scanningActive && paletteHoverPos == null && spiritHit == null) {
            val originMovedSq = (muzzle - lastAimRayOrigin).lengthSquared()
            val dirChanged = (dir.dot(lastAimRayDir) < 0.99999f)
            if (!lastAimRayOrigin.x.isFinite() || originMovedSq > 2.5e-6f || dirChanged) {
                val t0 = java.lang.System.nanoTime()
                val hit = paintEngine.raycast(muzzle, dir)
                perfRaycastNsAccum += (java.lang.System.nanoTime() - t0)
                perfRaycastCount++
                lastAimRayOrigin = muzzle
                lastAimRayDir = dir
                cachedAimSurfaceHit = hit
            }
            cachedAimSurfaceHit
        } else {
            null
        }
        val aimPoint = paletteHoverPos ?: spiritHit?.second ?: surfaceHit?.position
        val aimNormal = when {
            paletteHoverPos != null -> (dir * -1f)
            spiritHit != null -> (dir * -1f)
            else -> surfaceHit?.normal
        }
        paintGun.updateVisuals(
            deltaTimeSec = dt,
            hitPoint = aimPoint,
            hitNormal = aimNormal,
            brushRadiusMeters = _brushRadiusMeters.value,
        )

        // Lightweight wall-clock performance telemetry every 4 seconds
        perfFrameCount++
        perfFrameDtAccumSec += dt
        val nowPerfMs = java.lang.System.currentTimeMillis()
        if (perfLastLogMs == 0L) perfLastLogMs = nowPerfMs
        val elapsedMs = nowPerfMs - perfLastLogMs
        if (elapsedMs >= 4000L && perfFrameCount > 0) {
            val wallFps = perfFrameCount * 1000f / elapsedMs
            val wallAvgMs = elapsedMs.toFloat() / perfFrameCount
            val avgRayUs = if (perfRaycastCount > 0) (perfRaycastNsAccum / perfRaycastCount) / 1000L else 0L
            val stats = paintEngine.areaStats.value
            Log.i(
                "BlankCanvasPerf",
                "wallFps=${"%.1f".format(wallFps)} wallMs=${"%.1f".format(wallAvgMs)} rawDt=${"%.4f".format(deltaTime)} raycastUs=$avgRayUs chunks=${stats.chunkCount} verts=${stats.totalVertices}",
            )
            perfFrameCount = 0
            perfFrameDtAccumSec = 0f
            perfRaycastNsAccum = 0L
            perfRaycastCount = 0
            perfLastLogMs = nowPerfMs
        }

        val currentBattle = battleStateMachine.state.value
        if (currentBattle.phase == BattlePhase.ACTIVE) {
            val hudSpirits = aiSpiritSystem.update(
                dt = dt,
                difficulty = currentBattle.difficulty,
                useFineSurfaceCanvas = true,
                onEnemyPaintSplash = { splashPos, aiColor ->
                    stampOmnidirectionalSplatoonBurst(
                        origin = splashPos + Vec3f(0f, 0.25f, 0f),
                        rayCount = 5,
                        splatRadius = (currentBattle.difficulty.paintRadiusMeters * 0.40f).coerceIn(0.11f, 0.22f),
                        color = aiColor,
                        owner = PaintOwner.AI,
                    )
                    splashFx.emitSplash(splashPos, Vec3f.UP, aiColor, count = 6)
                    soundManager.playAt(SpatialSoundManager.SoundEffect.POP, splashPos, 0.55f)
                },
            )
            battleStateMachine.updateSpiritStates(hudSpirits)

            val finished = battleStateMachine.tick(dt, paintEngine.areaStats.value)
            if (finished != null) {
                onBattleFinished(finished.winner.titleZh)
            }
        }

        // Flush any modified vertex color streams & fine paint strokes in-place to GPU (< 0.2ms)
        renderer.syncDirtyChunks(paintEngine.snapshotChunks())
        surfaceCanvas.syncIfDirty()
    }

    fun cleanupStage() {
        meshCollectJob?.cancel()
        statusCollectJob?.cancel()
        scanCollectJob?.cancel()
        activeMeshSource?.stop()
        aiSpiritSystem.clearSpirits()
        spatialPalette3D.destroy()
        worldAtmosphereFx.destroy()
        renderer.clearAll()
        surfaceCanvas.clearAll()
        soundManager.release()
    }

    private fun triggerSpiritHit(spiritId: String) {
        val (pos, burst) = aiSpiritSystem.hitSpirit(spiritId, paintLegacyVertexBurst = false) ?: return
        val playerColor = battleStateMachine.state.value.teamPreset.playerColor
        if (burst) {
            battleStateMachine.recordSpiritBurst()
            stampOmnidirectionalSplatoonBurst(
                origin = pos,
                rayCount = 14,
                splatRadius = 0.22f,
                color = playerColor,
                owner = PaintOwner.PLAYER,
            )
            splashFx.emitBombBurst(pos, playerColor, count = 30)
            soundManager.playAt(SpatialSoundManager.SoundEffect.SPIRIT_BURST, pos)
            _statusBanner.value = "颜料爆裂！AI 精灵眩晕 3 秒并炸出大片己方领地！"
        } else {
            splashFx.emitSplash(pos, Vec3f.UP, playerColor, count = 10)
            soundManager.playAt(SpatialSoundManager.SoundEffect.SPIRIT_HIT, pos)
        }
    }

    /**
     * Stamps crisp Splatoon-style organic ink splats radially onto nearby floors, walls, and furniture
     * around [origin] (used for unified AI Spirit ink attacks and 3-hit Player Paint Bursts).
     */
    private fun stampOmnidirectionalSplatoonBurst(
        origin: Vec3f,
        rayCount: Int,
        splatRadius: Float,
        color: PaintColor,
        owner: Byte,
    ) {
        val twoPi = (PI * 2.0).toFloat()
        var stamped = 0
        // Always probe straight downward first so floor beneath the spirit is reliably painted
        val downHit = paintEngine.raycast(origin, Vec3f(0f, -1f, 0f), maxDistance = 2.6f)
        if (downHit != null) {
            surfaceCanvas.buffer.addOrganicSplat(
                hitPos = downHit.position,
                rawNormal = downHit.normal,
                radiusMeters = splatRadius * 1.15f,
                color = color,
                owner = owner,
                semanticCategory = downHit.semanticCategory,
                viewOrigin = latestEyeOrigin,
                includeSatelliteDrops = true,
                recordCoverage = true,
                probe = surfaceProbe,
                recordUndo = false,
            )
            stamped++
        }
        for (i in 0 until rayCount) {
            val az = twoPi * i / rayCount + sprayRandom.nextFloat() * 0.4f
            val pitch = -0.65f + sprayRandom.nextFloat() * 0.95f
            val dir = Vec3f(cos(az), pitch, sin(az)).normalized()
            val hit = paintEngine.raycast(origin, dir, maxDistance = 2.4f) ?: continue
            surfaceCanvas.buffer.addOrganicSplat(
                hitPos = hit.position,
                rawNormal = hit.normal,
                radiusMeters = splatRadius * (0.70f + sprayRandom.nextFloat() * 0.45f),
                color = color,
                owner = owner,
                semanticCategory = hit.semanticCategory,
                viewOrigin = latestEyeOrigin,
                includeSatelliteDrops = false,
                recordCoverage = true,
                probe = surfaceProbe,
                recordUndo = false,
            )
            stamped++
        }
        if (stamped > 0) {
            paintEngine.syncFineSurfaceCoverage(surfaceCanvas.buffer)
            syncUndoAndUsageState()
        }
    }

    private fun onBattleFinished(title: String) {
        aiSpiritSystem.clearSpirits()
        splashFx.emitVictoryConfetti()
        soundManager.playAt(SpatialSoundManager.SoundEffect.VICTORY, Vec3f(0f, 1.5f, -1.2f))
        _statusBanner.value = "对战结束 · $title"
        _resultTab.value = ResultWindowTab.BATTLE_SUMMARY
        _windowCommands.tryEmit(SpatialWindowCommand.OpenResultWindow(ResultWindowTab.BATTLE_SUMMARY))
    }

    private fun syncGunColor() {
        val color = currentActivePaintColor()
        val isEraser = _appMode.value == AppMode.CREATIVE && (temporaryEraserHeld || _selectedColor.value.isEraser)
        paintGun.setActiveColor(color, isEraser)
    }

    private fun currentActivePaintColor(): PaintColor {
        if (_appMode.value == AppMode.BATTLE) {
            return battleStateMachine.state.value.teamPreset.playerColor
        }
        if (temporaryEraserHeld) return PaintColor.WHITE
        return _selectedColor.value.paintColor
    }

    private fun currentActivePaintOwner(): Byte {
        if (_appMode.value == AppMode.CREATIVE && (temporaryEraserHeld || _selectedColor.value.isEraser)) {
            return PaintOwner.UNPAINTED
        }
        return PaintOwner.PLAYER
    }

    private fun refreshSnapshots() {
        _snapshots.value = snapshotStorage?.listAll().orEmpty()
    }

    private fun readAssetText(assetPath: String): String? {
        val ctx = appContext ?: return null
        return runCatching {
            ctx.assets.open(assetPath).bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.onFailure {
            Log.w(TAG, "Could not read asset $assetPath: ${it.message}")
        }.getOrNull()
    }
}

/**
 * Custom PICO Spatial SDK ECS [System] ticking BlankCanvas's 3D FX, AI Paint Spirits,
 * Battle countdown, and dirty GPU vertex-color buffer flushes every rendered frame.
 */
class BlankCanvasFrameSystem : System() {
    override fun update(context: SceneUpdateContext) {
        BlankCanvasCoordinator.onFrameUpdate(context.deltaTime)
    }
}
