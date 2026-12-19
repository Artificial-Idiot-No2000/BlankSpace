package com.blankcanvas.spatial.core

import android.content.Context
import android.os.Build
import android.util.Log
import com.blankcanvas.spatial.core.audio.SpatialSoundManager
import com.blankcanvas.spatial.core.battle.*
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
import com.blankcanvas.spatial.core.gun.PenFeedback
import com.blankcanvas.spatial.core.gun.BarrelTrigger
import com.blankcanvas.spatial.core.gun.HandBarrel
import com.blankcanvas.spatial.core.gun.NibSurface
import com.blankcanvas.spatial.core.mesh.CanvasOpacityMode
import com.blankcanvas.spatial.core.mesh.GazeScanSimulator
import com.blankcanvas.spatial.core.mesh.MeshSourceMode
import com.blankcanvas.spatial.core.mesh.MockRoomMeshSource
import com.blankcanvas.spatial.core.mesh.PaintColor
import com.blankcanvas.spatial.core.mesh.RealMeshSource
import com.blankcanvas.spatial.core.scan.DepthCapture
import com.blankcanvas.spatial.core.scan.ScanCapabilities
import com.blankcanvas.spatial.core.scan.StereoService
import com.blankcanvas.spatial.core.scan.DetailMode
import com.blankcanvas.spatial.core.scan.WalkStep
import com.blankcanvas.spatial.core.scan.ScanCue
import com.blankcanvas.spatial.core.scan.PcRebuild
import com.blankcanvas.spatial.core.scan.CuePhase
import com.blankcanvas.spatial.core.scan.WalkSignal
import com.blankcanvas.spatial.core.scan.FocusPatch
import com.blankcanvas.spatial.core.scan.WalkObjects
import com.blankcanvas.spatial.core.scan.WalkReview
import com.blankcanvas.spatial.core.scan.FocusStage
import com.blankcanvas.spatial.core.scan.FocusState
import com.blankcanvas.spatial.core.scan.FocusInput
import com.blankcanvas.spatial.core.scan.FocusSeed
import com.blankcanvas.spatial.core.scan.itemHint
import com.blankcanvas.spatial.core.scan.ScanSession
import com.blankcanvas.spatial.core.scan.StereoSolve
import com.blankcanvas.spatial.core.scan.PcStandby
import com.blankcanvas.spatial.core.scan.PcNotice
import com.blankcanvas.spatial.core.scan.ScanReport
import com.blankcanvas.spatial.core.scan.ScanReceipt
import com.blankcanvas.spatial.core.scan.CrossViewDepth
import com.blankcanvas.spatial.core.mesh.ScanGuideState
import com.blankcanvas.spatial.core.mesh.ScanGuideTracker
import com.blankcanvas.spatial.core.mesh.SemanticCategory
import com.blankcanvas.spatial.core.mesh.SpatialMeshEvent
import com.blankcanvas.spatial.core.mesh.SpatialMeshSource
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.mesh.WhiteOutlineRenderer
import com.blankcanvas.spatial.core.mesh.WorldVisualStyle
import com.blankcanvas.spatial.core.mesh.RoomMobile
import com.blankcanvas.spatial.core.mesh.MobileGeometry
import com.blankcanvas.spatial.core.mesh.MobileMount
import kotlinx.coroutines.withContext
import com.blankcanvas.spatial.core.paint.SurfaceFinish
import com.blankcanvas.spatial.core.paint.BlankCanvasPalette
import com.blankcanvas.spatial.core.paint.BrushSize
import com.blankcanvas.spatial.core.paint.BrushSizeRange
import com.blankcanvas.spatial.core.paint.EraserTool
import com.blankcanvas.spatial.core.paint.BrushType
import com.blankcanvas.spatial.core.paint.CreativeTimelineGraph
import com.blankcanvas.spatial.core.paint.MeshRaycastHit
import com.blankcanvas.spatial.core.paint.PaintAreaStats
import com.blankcanvas.spatial.core.paint.PaintOwner
import com.blankcanvas.spatial.core.paint.PaintSnapshot
import com.blankcanvas.spatial.core.paint.PaintSnapshotStorage
import com.blankcanvas.spatial.core.paint.WorkLibrary
import com.blankcanvas.spatial.core.paint.ProjectImports
import com.blankcanvas.spatial.core.paint.ArtBoard
import com.blankcanvas.spatial.core.paint.BoardDesk
import com.blankcanvas.spatial.core.paint.BoardImages
import com.blankcanvas.spatial.core.paint.StudioFiles
import com.blankcanvas.spatial.core.paint.ExhibitViewer
import com.blankcanvas.spatial.core.paint.RoomSource
import com.blankcanvas.spatial.core.paint.Contact
import com.blankcanvas.spatial.core.paint.ToolOptions
import com.blankcanvas.spatial.core.paint.InkEditor
import com.blankcanvas.spatial.core.paint.BrushPreset
import com.blankcanvas.spatial.core.paint.CanvasTool
import com.blankcanvas.spatial.core.paint.WorkSetup
import com.blankcanvas.spatial.core.paint.PaintSpace
import com.blankcanvas.spatial.core.paint.InkFinish
import com.blankcanvas.spatial.core.paint.StrokeGuide
import com.blankcanvas.spatial.core.paint.WorkCard
import com.blankcanvas.spatial.core.paint.PendingWork
import com.blankcanvas.spatial.core.paint.RoomIdentity
import com.blankcanvas.spatial.core.paint.ScanAddresses
import com.blankcanvas.spatial.core.paint.PaletteColor
import com.blankcanvas.spatial.core.paint.SurfacePaintBuffer
import com.blankcanvas.spatial.core.paint.SurfacePaintCanvas
import com.blankcanvas.spatial.core.paint.SurfaceProbeFn
import com.blankcanvas.spatial.core.paint.SurfaceProbeHit
import com.blankcanvas.spatial.core.paint.TeamColorPreset
import com.blankcanvas.spatial.core.paint.TimelineUiState
import com.blankcanvas.spatial.core.paint.VertexPaintEngine
import com.blankcanvas.spatial.core.palette.Palette3DSelection
import com.blankcanvas.spatial.core.palette.PaletteFinish
import com.blankcanvas.spatial.core.palette.PaletteWarmup
import com.blankcanvas.spatial.core.palette.PaletteWarmupTimer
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
    // Late releases from a previous HUD must not replace a newly opened scorecard.
    fun canOpenDockMenu(dockPhase: BattlePhase, livePhase: BattlePhase, resultShown: Boolean) =
        !resultShown && dockPhase == livePhase

    const val TRIGGER_UI_GUARD_MS = 48L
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

    // Real controllers used to rely on the scene pinch callback for short taps.
    // That callback is gaze-selected, so commit at the barrel on release instead.
    internal fun shortTap(onDevice:Boolean, blocked:Boolean, suppressed:Boolean,
                          alreadyFired:Boolean, ageMs:Long, sincePointerMs:Long):Boolean =
        onDevice && !blocked && !suppressed && !alreadyFired && ageMs in 1..220L &&
            sincePointerMs>=SPATIAL_POINTER_DEDUP_MS

    internal fun pointerOrigin(screenCursor: Boolean, headAssist: Boolean, eye: Vec3f, hand: Vec3f): Vec3f =
        if (screenCursor || headAssist) eye else hand

    // Reject duplicate taps, jumps to unrelated surfaces and invalid tracking coordinates.
    internal fun acceptsReleaseSample(previous: Vec3f?, hit: Vec3f, eye: Vec3f): Boolean {
        if (previous == null) return false
        val travelSq = (hit - previous).lengthSquared()
        if (travelSq !in .000004f..4.84f) return false
        val depth = (hit - eye).length()
        val lastDepth = (previous - eye).length()
        return depth in .08f..12f && kotlin.math.abs(depth - lastDepth) < .75f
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
    private var controllerFired = false

    val isSpatialEmulator: Boolean by lazy {
        !SpatialBuild.isSpatialPlatform() ||
            com.blankcanvas.spatial.platform.SpatialApplication.isEmulatorBuild
    }

    // PICO's x86 runtime can expose the same UI as a headset without its motor service.
    internal val contourTrial = com.blankcanvas.spatial.BuildConfig.BUILD_TYPE == "contour"
    internal val simulatedHardware by lazy {
        isSpatialEmulator || Build.SUPPORTED_ABIS.any { it.startsWith("x86") }
    }

    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal val motion: MotionStudio by lazy {
        MotionStudio(mainScope, ::setMotionView) { showWelcomeToast(it, 3300) }
    }

    private fun setMotionView(hide: Boolean) {
        val show = !hide && _isSpaceLocked.value
        renderer.hideLockedRoom(hide)
        surfaceCanvas.preview(hide)
        boards.show(show && _appMode.value == AppMode.CREATIVE)
        paintGun.setVisible(show)
        worldAtmosphereFx.setStyle(_worldVisualStyle.value, enabled = show)
        if (hide) guide.draw(null)
        cachedAimSurfaceHit = null
        lastAimRayOrigin = Vec3f(Float.NaN, 0f, 0f)
    }
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val bgScope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))

    private data class PreparedChunkJob(
        val chunk: com.blankcanvas.spatial.core.paint.PaintableChunk,
        val enableCollision: Boolean,
        val animateReveal: Boolean,
        val generation: Int,
    )

    private val gazeScanSimulator = GazeScanSimulator()
    internal fun unrevealedScanPositions() = gazeScanSimulator.stagedPositions()
    private val pendingRenderQueue = java.util.concurrent.ConcurrentLinkedQueue<PreparedChunkJob>()
    private val removedSourceChunkIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val scanGeneration = java.util.concurrent.atomic.AtomicInteger(0)
    @Volatile
    private var pendingCollisionAttach: Boolean = false

    val paintEngine = VertexPaintEngine()
    val battleStateMachine = BattleStateMachine()
    val renderer: WhiteOutlineRenderer by lazy { WhiteOutlineRenderer() }
    val surfaceCanvas: SurfacePaintCanvas by lazy { SurfacePaintCanvas(backgroundUploads = simulatedHardware) }
    val aiSpiritSystem: AISpiritSystem by lazy { AISpiritSystem(paintEngine) }
    val splashFx: PaintSplashSystem by lazy { PaintSplashSystem() }
    val scanWaveFx: SpatialScanWaveEffect by lazy { SpatialScanWaveEffect() }
    val worldAtmosphereFx: WorldAtmosphereFx by lazy { WorldAtmosphereFx() }
    val paintGun: PaintGunController by lazy { PaintGunController() }
    val spatialPalette3D: SpatialPalette3D by lazy { SpatialPalette3D() }
    // The physical hand path is independent of the system selection pointer. Both the
    // reticle and the paint operation read the exact same gun pose for the current frame.
    private val mainTrigger = BarrelTrigger()
    private val otherTrigger = BarrelTrigger()
    private var otherGun: PaintGunController? = null
    private var otherEditor: InkEditor? = null
    private var drawingOther = false
    private val strokeEditor get() = if (drawingOther) checkNotNull(otherEditor) else editor
    private val firingGun get() = if (drawingOther) checkNotNull(otherGun) else paintGun
    private var handLeft: Boolean? = null
    private var lastOtherPaintTime = -1f

    private fun drawingBrush(): Boolean =
        tools.value.tool == CanvasTool.BRUSH && !_semanticFillEnabled.value &&
        !contextArmed.value && contextHit.value == null && boards.task.value == null && !viewer.open

    private fun dualAllowed(): Boolean = _appMode.value == AppMode.BATTLE ||
        drawingBrush() && !_isPalette3DVisible.value

    private val PaintGunController.surfacePen get() = usingPen && tools.value.space == PaintSpace.SURFACE &&
        currentActivePaintOwner() != PaintOwner.UNPAINTED

    private fun PaintGunController.sprayHand(pose: HandBarrel) {
        if (!surfacePen && (!usingSurfaceFinger || currentActivePaintOwner() == PaintOwner.UNPAINTED))
            return sprayAlongRay(muzzleOrigin,aimDirection)
        val buffer = surfaceCanvas.buffer
        val before = buffer.activeTriangleCount
        val refusals = buffer.capacityRefusals
        sprayAlongRay(muzzleOrigin,aimDirection)
        inkSample(pose,before,buffer.activeTriangleCount,buffer.capacityRefusals != refusals)
    }

    private fun place(gun: PaintGunController, pose: HandBarrel, left: Boolean, surfaceFinger: Boolean) {
        val rotation = SpatialPalette3D.lookRotationZ(pose.direction * -1f, pose.up)
        gun.tracked = true
        gun.updateHandPose(pose, rotation, left, surfaceFinger)
    }

    // Do not change the user's saved distance for remote drawing when switching to a near nib.
    private val PaintGunController.inkReach get() = if (tracked && contactReach > 0f) contactReach else tools.value.reach

    internal fun handSurfaceDistance(o: Vec3f, d: Vec3f, limit: Float): Float? =
        handSurface(o,d,limit)?.distance

    // Use the actual foreground hit for distance, face orientation and identity.
    // A board occludes the room, including a reference board that cannot take ink.
    internal fun handSurface(o: Vec3f, d: Vec3f, limit: Float): NibSurface? {
        val room = paintEngine.raycast(o, d, limit)
        val board = boardHit(o, d, room?.distance ?: limit)
        if (board != null) {
            return NibSurface((board.pos - o).length(), board.normal,
                board.group ?: "board_${board.board}", board.board)
        }
        val hit = room ?: return null
        val normal = if (hit.normal.dot(d) > 0f) hit.normal * -1f else hit.normal
        val source = paintEngine.getChunk(hit.chunkId)?.data?.sourceGroupId ?: hit.chunkId
        return NibSurface(hit.distance, normal, source)
    }

    // A floating toolbox may stay open alongside a canvas. Keep its modal
    // states (matches, lessons and results) separate from creative drawing.
    internal fun blocksStudioTools() = isToolboxMounted &&
        (_appMode.value != AppMode.CREATIVE || tour.state.value.lesson != null)

    internal fun handControlCapturesInput() = isUiPointerActive()

    /** A physical UI hit still owns the hand. During the release guard only,
     * a fresh unpressed pose may prepare for the next deliberate stroke. */
    internal fun handReleaseGuard(): Long {
        val now = java.lang.System.currentTimeMillis()
        if (uiHover.blocks(isSpatialEmulator, now)) return -1L
        return uiSuppressSprayUntilMs.takeIf { it > now } ?: 0L
    }

    internal fun trackHandGuns(left: HandBarrel?, right: HandBarrel?, preferLeft: Boolean, surfaceFinger: Boolean = false) {
        if (left == null && right == null) {
            endHandGuns()
            return
        }
        val useLeft = when {
            left == null -> false
            right == null -> true
            else -> handLeft ?: preferLeft
        }
        if (handLeft != null && handLeft != useLeft) endHandGuns()
        if (handLeft == null) {
            if (wasTriggerHeld || isSpatialPointerHeld) {
                clearActiveSpatialPointerHold()
                breakFineStrokeChain()
            }
            wasTriggerHeld = false
            suppressTriggerUntilRelease = false
            handLeft = useLeft
        }
        val primary = checkNotNull(if (useLeft) left else right)
        val secondary = (if (useLeft) right else left)?.takeIf { dualAllowed() }
        place(paintGun, primary, useLeft, surfaceFinger)
        latestAimOrigin = paintGun.muzzleOrigin
        latestAimDirection = paintGun.aimDirection
        _gunHoldSource.value = paintGun.holdSource
        if (secondary != null) {
            val gun = otherGun ?: PaintGunController().also {
                it.initialize()
                otherGun = it
                paintGun.rootEntity.addChild(it.rootEntity)
                syncGunColor()
            }
            gun.setVisible(_isSpaceLocked.value && !motion.blocked && !viewer.open)
            place(gun, secondary, !useLeft, surfaceFinger)
        } else otherGun?.tracked = false

        val now = android.os.SystemClock.uptimeMillis()
        val blocked = !soundActive || !_isSpaceLocked.value || motion.blocked || tour.overlay ||
            viewer.open || _focus.value.active || _assembly.value != 0 ||
            handControlCapturesInput() || blocksStudioTools() || isResultMounted || console.value ||
            (_appMode.value == AppMode.BATTLE && !battleState.value.playing)
        val bomb = bombDelay()
        val state = tools.value
        val precision = _appMode.value == AppMode.CREATIVE && state.tool == CanvasTool.BRUSH &&
            state.space == PaintSpace.SURFACE && _brushType.value == BrushType.PRECISION &&
            state.finish == InkFinish.INK && !state.materialBrush && state.gradient == null &&
            _brushRadiusMeters.value < .028f &&
            !_semanticFillEnabled.value && currentActivePaintOwner() != PaintOwner.UNPAINTED
        val wasMain = mainTrigger.down
        val wasOther = otherTrigger.down
        val shoot = mainTrigger.sampleInk(primary, blocked, now, precision, bomb)
        val shootOther = otherTrigger.sampleInk(secondary, blocked, now, precision, bomb)
        if (wasMain && !mainTrigger.down) {
            course.lift(false)
            surfaceCanvas.buffer.liftNib(false)
            if (otherTrigger.down) editor.finish()
        }
        if (wasOther && !otherTrigger.down) {
            course.lift(true)
            surfaceCanvas.buffer.liftNib(true)
            otherEditor?.cancel()
        }
        if ((wasMain || wasOther) && !mainTrigger.down && !otherTrigger.down) breakFineStrokeChain()
        if (shoot) paintGun.sprayHand(primary)
        if (shootOther && dualAllowed()) {
            val gun = checkNotNull(otherGun)
            val brush = otherEditor ?: editor.parallelBrush().also { otherEditor = it }
            brush.copyBrush(editor)
            drawingOther = true
            surfaceCanvas.buffer.useOtherNib(true)
            try {
                gun.sprayHand(checkNotNull(secondary))
            } finally {
                surfaceCanvas.buffer.useOtherNib(false)
                drawingOther = false
            }
        }
    }

    internal fun noTrackedGun() {
        endHandGuns()
        if (wasTriggerHeld) breakFineStrokeChain()
        wasTriggerHeld = false
        suppressTriggerUntilRelease = false
        paintGun.tracked = false
        _gunHoldSource.value = GunHoldSource.HMD_ASSIST
    }

    internal fun endHandGuns() {
        if (handLeft == null) return
        handLeft = null
        otherGun?.tracked = false
        paintGun.tracked = false
        if (mainTrigger.down || otherTrigger.down) breakFineStrokeChain()
        mainTrigger.reset()
        otherTrigger.reset()
    }

    // Both hands use the actual room/board hit. Air cursors also sit at exactly pen reach.
    private fun PaintGunController.penSurface(
        board: Contact?, hit: MeshRaycastHit?, air: Boolean, brush: InkEditor?, trigger: BarrelTrigger,
    ): Boolean {
        if (!usingPen && !usingSurfaceFinger) return false
        if (usingSurfaceFinger || surfacePen) {
            if (!PenFeedback.canShowInk(trigger, handsAllowed.value, handSession.ready,
                    permissionPanelOpen.value, tools.value.writable) ||
                !drawingBrush() || _appMode.value != AppMode.CREATIVE || _focus.value.active ||
                _assembly.value != 0 || console.value || tour.overlay || viewer.open || blocksStudioTools() ||
                isResultMounted || tools.value.space != PaintSpace.SURFACE ||
                currentActivePaintOwner() == PaintOwner.UNPAINTED || brush?.erasingStroke == true) return false
        }
        if (!soundActive || !_isSpaceLocked.value || motion.blocked || paletteRequested ||
            !tools.value.writable || handReleaseGuard() != 0L) return false
        if (brush?.dragging == true && brush.boardInProgress != (board?.board ?: 0)) return false
        if (board != null) return boards.find(board.board)?.reference == false
        return !air && hit != null && brush?.accepts(hit.chunkId, hit.position, hit.normal) != false
    }

    private fun drawOtherGun(dt: Float, panelOpen: Boolean) {
        val gun = otherGun ?: return
        if (panelOpen || !gun.tracked || motion.blocked || !_isSpaceLocked.value || viewer.open) {
            gun.updateVisuals(dt, null, null, _brushRadiusMeters.value, panelOpen)
            return
        }
        val o = gun.muzzleOrigin
        val d = gun.aimDirection
        val target = course.target?.takeIf { battleState.value.playing && it.ring(o,d)>0 }
        val spirit = if (target == null && battleState.value.playing && !battleState.value.precision)
            aiSpiritSystem.raycastSpirit(o,d) else null
        val hit = if (target == null && spirit == null && !(battleState.value.playing && battleState.value.precision))
            paintEngine.raycast(o,d,gun.castLimit) else null
        val board = boardHit(o,d,hit?.distance ?: gun.castLimit)
        val air = _appMode.value == AppMode.CREATIVE && tools.value.inAir(hit?.distance)
        val tip = target?.let { o+d*((it.center-o).dot(it.normal)/d.dot(it.normal)) }
            ?: spirit?.second ?: board?.pos ?: if (air) o+d*gun.inkReach else hit?.position
        val visible = tip?.takeUnless { motion.contours.blocks(o,d,(it-o).length()) }
        val normal = target?.normal ?: board?.normal ?: if (air) d * -1f else hit?.normal
        gun.updateVisuals(dt, visible, normal, _brushRadiusMeters.value,
            penSurface = visible != null && target == null && spirit == null &&
                gun.penSurface(board, hit, air, otherEditor, otherTrigger),
            penHeld = otherTrigger.down && otherEditor?.dragging == true, surfacePen = gun.surfacePen)
    }

    private val costs = FrameCosts()
    val soundManager: SpatialSoundManager by lazy {
        SpatialSoundManager(simulatedHardware) { ns -> costs.note(FrameCosts.Stage.SOUND, ns) }
    }
    private val timelineGraph = CreativeTimelineGraph()
    internal val guide by lazy { StrokeGuide() }
    internal val editor by lazy {
        InkEditor(surfaceCanvas.buffer, paintEngine, { showWelcomeToast(it, 2100L) },
            { name, argb ->
                val point = audioContact
                if (point != null && !replayingSample) {
                    when (tools.value.tool) {
                        CanvasTool.BUCKET -> soundManager.playAt(SpatialSoundManager.SoundEffect.SEMANTIC_FILL, point)
                        CanvasTool.BRUSH -> soundManager.ink(point, tools.value.finish, currentActivePaintOwner() == PaintOwner.UNPAINTED)
                        else -> if (tools.value.tool.shape) soundManager.playAt(SpatialSoundManager.SoundEffect.POP, point, .76f)
                    }
                }
                lastStrokeLabelZh = name
                lastStrokeColorArgb = argb
                strokeModifiedThisChain = true
                paintEngine.syncFineSurfaceCoverage(surfaceCanvas.buffer)
                syncUndoAndUsageState()
            }, ::selectColor).also { it.boardLookup={ id -> boards.find(id) } }
    }
    private var audioContact: Vec3f? = null
    private var replayingSample = false
    private var openingPlayed = false
    private val _fxLevel = MutableStateFlow(.80f)
    val fxLevel = _fxLevel.asStateFlow()
    private val _roomLevel = MutableStateFlow(.70f)
    val roomLevel = _roomLevel.asStateFlow()

    fun mixAudio(effects: Float, environment: Float) {
        if (!effects.isFinite() || !environment.isFinite()) return
        _fxLevel.value = effects.coerceIn(0f,1f)
        _roomLevel.value = environment.coerceIn(0f,1f)
        soundManager.effectsLevel = _fxLevel.value
        ambience.level.value = _roomLevel.value
        preferences()?.edit()?.putFloat("fxLevel",_fxLevel.value)?.putFloat("roomLevel",_roomLevel.value)?.apply()
    }

    fun buttonCue(hover: Boolean = false) {
        if (soundActive && !_isAudioMuted.value && _fxLevel.value > 0f)
            soundManager.accent(if (hover) SpatialSoundManager.SoundEffect.HOVER else SpatialSoundManager.SoundEffect.CLICK)
    }
    internal val boards:BoardDesk by lazy {
        BoardDesk({appContext},surfaceCanvas.buffer,mainScope,galleryScope,{ name ->
            paintEngine.syncFineSurfaceCoverage(surfaceCanvas.buffer)
            recordCreativeAction(name,_selectedColor.value.argb)
        },{ showWelcomeToast(it,2450) })
    }

    private fun boardHit(origin:Vec3f,direction:Vec3f,limit:Float):Contact? {
        if(boards.items.value.isEmpty() || _appMode.value!=AppMode.CREATIVE || !_isSpaceLocked.value) return null
        if(tools.value.space==PaintSpace.AIR && !_semanticFillEnabled.value && !contextArmed.value) return null
        return ArtBoard.hit(boards.items.value,origin,direction,limit)
    }
    // Test the actual surface/board/air target. A foreground object behind it cannot block it.
    private fun blockedByContour(origin: Vec3f, direction: Vec3f): Boolean {
        if (!motion.contours.present) return false
        val dir = direction.normalized()
        val hit = paintEngine.raycast(origin, dir, firingGun.castLimit)
        val board = boardHit(origin, dir, hit?.distance ?: firingGun.castLimit)
        val limit = when {
            board != null -> (board.pos - origin).length()
            !_semanticFillEnabled.value && !contextArmed.value && tools.value.inAir(hit?.distance) -> firingGun.inkReach
            else -> hit?.distance ?: 12f
        }
        if (!motion.contours.blocks(origin, dir, limit)) return false
        motion.contours.rejectInput()
        if (drawingOther) otherTrigger.suppress() else mainTrigger.suppress()
        clearActiveSpatialPointerHold()
        suppressTriggerUntilRelease = true
        if (drawingOther || handLeft != null && dualAllowed()) {
            strokeEditor.cancel()
            surfaceCanvas.buffer.liftNib(drawingOther)
        } else if (editor.active || strokeModifiedThisChain) breakFineStrokeChain()
        return true
    }

    private var lastBoardHint=0L
    private fun obscured():Boolean {
        val now=android.os.SystemClock.uptimeMillis()
        if(now-lastBoardHint>2200L) {
            lastBoardHint=now
            showWelcomeToast("画板遮住了物件，请指向画板外或移开画板",1850L)
        }
        return true
    }
    private fun drawBoard(o:Vec3f,d:Vec3f,hit:MeshRaycastHit?):Boolean {
        if(_appMode.value!=AppMode.CREATIVE) return false
        fun interruptBoardContact(): Boolean {
            if (tools.value.tool == CanvasTool.BRUSH || strokeEditor.erasingStroke) {
                strokeEditor.missSurface()
                surfaceCanvas.buffer.liftNib(drawingOther)
            }
            return true
        }
        if(boards.capture(o,d,hit)) return interruptBoardContact()
        if(boards.items.value.isEmpty()) return false
        val tip=boardHit(o,d,hit?.distance ?: firingGun.castLimit)
        if(tip==null) {
            if (strokeEditor.boardInProgress > 0 && !tools.value.tool.transform) return interruptBoardContact()
            return false
        }
        if (_semanticFillEnabled.value) {
            strokeEditor.claimObjectFill()
            return obscured()
        }
        if(boards.find(tip.board)?.reference!=false) return interruptBoardContact()
        if(strokeEditor.boardInProgress!=tip.board && strokeEditor.dragging && !tools.value.tool.transform)
            return interruptBoardContact()
        if(!strokeEditor.active) pulse()
        audioContact = tip.pos
        replayingSample = false
        strokeEditor.sample(tip,null,o,d,_brushRadiusMeters.value,currentActivePaintColor(),
            currentActivePaintOwner()==PaintOwner.UNPAINTED,_brushType.value)
        return true
    }
    private var lastGuideNs = 0L
    val tools: StateFlow<ToolOptions> get() = editor.options
    val selectionCount: StateFlow<Int> get() = editor.selectionSize
    private val _presets = MutableStateFlow<List<BrushPreset?>>(List(3) { null })
    val presets = _presets.asStateFlow()

    private val _layerNames = MutableStateFlow(WorkSetup.defaults)
    val layerNames = _layerNames.asStateFlow()
    private var workFamily=WorkLibrary.freshId()
    private var workSession=0L
    private var sessionCounter=0L
    private fun workSetup(): WorkSetup {
        val state = tools.value
        val color = _selectedColor.value
        val preset = BrushPreset(_brushType.value,_brushRadiusMeters.value,color.argb,
            state.opacity,state.hardness,state.smoothing,state.finish,color.isEraser,state.gradient,state.transition,state.coat)
        return WorkSetup(state.locked,state.layer,_layerNames.value,preset.encoded(),boards=boards.encoded(),session=workSession,family=workFamily)
    }

    private val _mySwatches=MutableStateFlow<List<Int?>>(List(12){null})
    val mySwatches=_mySwatches.asStateFlow()
    private val _paletteName=MutableStateFlow("随身色板")
    val paletteName=_paletteName.asStateFlow()

    fun renamePalette(name:String) {
        val next=name.trim().take(12)
        if(next.isBlank()) return
        _paletteName.value=next
        preferences()?.edit()?.putString("swatchName",next)?.apply()
    }

    fun useSwatch(slot:Int, write:Boolean=false, erase:Boolean=false) {
        val swatches=_mySwatches.value
        if(slot !in swatches.indices) return
        val old=swatches[slot]
        if(old!=null && !erase && !write) {
            selectColor(PaletteColor("custom_$slot","${_paletteName.value} · ${slot+1}",old))
            return
        }
        val c=if(erase) null else _selectedColor.value.takeUnless { it.isEraser }?.argb ?: return
        _mySwatches.value=swatches.toMutableList().also { it[slot]=c }
        val edit=preferences()?.edit() ?: return
        if(c==null) edit.remove("swatch$slot") else edit.putInt("swatch$slot",c)
        edit.apply()
    }

    fun recolorSelection() {
        if (!tools.value.writable || _selectedColor.value.isEraser || _appMode.value!=AppMode.CREATIVE) return
        editor.recolor(_selectedColor.value.paintColor)
        breakFineStrokeChain()
    }

    fun moveLayer(to:Int,merge:Boolean=false) {
        val s=tools.value
        val from=s.layer
        if(from==to || to !in 0..2 || !_isSpaceLocked.value || _appMode.value!=AppMode.CREATIVE) return
        if (!s.writable || (s.visible and s.locked.inv()) and (1 shl to)==0) {
            showWelcomeToast("先显示并解锁目标图层",2100)
            return
        }
        checkpoint()
        editor.clearSelection()
        val ink=surfaceCanvas.buffer
        if(merge && ink.layerSize(from)==0) return
        ink.reassignLayers(from,to,merge)
        _layerNames.value=_layerNames.value.toMutableList().also { names ->
            val old=names[from]
            names[from]=if(merge) WorkSetup.defaults[from] else names[to]
            if(!merge) names[to]=old
        }
        editor.set(s.copy(layer=to,tool=CanvasTool.BRUSH))
        paintEngine.syncFineSurfaceCoverage(ink)
        recordCreativeAction(if(merge) "合并图层" else "图层排序",_selectedColor.value.argb)
    }

    fun renameLayer(text: String) {
        val clean = text.trim().take(12)
        val layer = tools.value.layer
        if (clean.isEmpty() || clean == _layerNames.value[layer] || !_isSpaceLocked.value ||
            _appMode.value != AppMode.CREATIVE) return
        _layerNames.value = _layerNames.value.toMutableList().also { it[layer] = clean }
        recordCreativeAction("图层更名",_selectedColor.value.argb)
    }

    internal val tour = StudioTour { state ->
        val where = if (state.lesson == Lesson.LOCK && state.resume != null) state.resume else state.lesson ?: state.resume
        preferences()?.edit()?.putBoolean("seenOpening",true)
            ?.putBoolean("learned",state.completed)?.putString("lesson",where?.name)
            ?.putInt("practised",state.passed)?.apply()
    }
    private val _introMotion = MutableStateFlow(true)
    val introMotion = _introMotion.asStateFlow()
    fun changeIntroMotion(motion: Boolean) {
        _introMotion.value = motion
        preferences()?.edit()?.putBoolean("introMotion",motion)?.apply()
    }

    fun beginWelcome() {
        roomAccess.cancelGuide()
        val p = preferences() ?: return
        _introMotion.value = p.getBoolean("introMotion",true)
        tour.launch(p.getBoolean("seenOpening",false),p.getBoolean("learned",false),
            p.getString("lesson",null),p.getInt("practised",0),_introMotion.value,
            chooseRoom = !simulatedHardware)
    }

    fun showOpening() {
        roomAccess.cancelGuide()
        if (battleState.value.phase == BattlePhase.ACTIVE) return
        checkpoint()
        resetControllerState()
        setSpatialPalette3DVisible(false)
        closeToolboxWindow()
        closeResultWindow()
        tour.replay()
        soundManager.accent(SpatialSoundManager.SoundEffect.OPEN)
    }

    fun enterStudio(start: Boolean, restart: Boolean = false) {
        notifyUiInteraction(350)
        if (isToolboxMounted) closeToolboxWindow()
        tour.enter(start,_isSpaceLocked.value,restart)
        if (start && _isSpaceLocked.value) dismissRecovery()
    }

    internal var guideLocation=0
    internal val requestedShelf = MutableStateFlow<Int?>(null)
    fun openLessonShelf(index: Int) {
        setSpatialPalette3DVisible(false)
        setToolboxPageIndex(0)
        requestedShelf.value = index.coerceIn(0,4)
        openToolboxWindow()
    }

    private fun preferences() = appContext?.getSharedPreferences("studio", Context.MODE_PRIVATE)

    fun changeTools(next: ToolOptions) {
        if (_appMode.value != AppMode.CREATIVE) return
        if (editor.active || strokeModifiedThisChain) breakFineStrokeChain()
        val previous = tools.value
        val state = next.copy(layer = next.layer.coerceIn(0,2), visible = next.visible and 7, locked = next.locked and 7,
            reach = next.reach.coerceIn(.25f,3f), opacity = next.opacity.coerceIn(.1f,1f),
            smoothing = next.smoothing.coerceIn(0f,1f), hardness = next.hardness.coerceIn(.05f,1f))
        editor.set(state)
        if (state.layer != previous.layer && state.writable) tour.event(Lesson.LAYER)
        if (state.tool != CanvasTool.BRUSH || state.space != PaintSpace.SURFACE) _semanticFillEnabled.value = false
        if (_isSpaceLocked.value && (previous.visible != state.visible || previous.locked != state.locked)) {
            recordCreativeAction(if (previous.locked != state.locked) "图层锁定" else "图层可见性", _selectedColor.value.argb)
        }
    }

    fun chooseTool(tool: CanvasTool) {
        if (_selectedColor.value.isEraser) selectColor(BlankCanvasPalette.drawingInk(_selectedColor.value, _recentColors.value))
        _semanticFillEnabled.value = false
        changeTools(tools.value.copy(tool = tool))
        val hint = when (tool) {
            CanvasTool.PICK -> "点取颜色 · 自动回到画笔"
            CanvasTool.AXIS -> "点一下，设置对称轴"
            CanvasTool.SELECT -> "拖出矩形选择当前层笔迹"
            CanvasTool.LASSO -> "绕着要选择的笔迹画一圈"
            CanvasTool.BUCKET -> "点一下闭合的线条内部"
            CanvasTool.COPY -> "按住拖动，松开复制"
            CanvasTool.MOVE -> "拖动移动选区"
            CanvasTool.BRUSH -> "自由绘制"
            else -> if (tool.stamp) "点按盖章 · 拖动调整大小" else "按住拖动 · 松开落笔"
        }
        showWelcomeToast(hint, 2100L)
    }

    fun changeSelection(delete: Boolean = false, angle: Float = 0f, scale: Float = 1f) {
        if (_appMode.value == AppMode.CREATIVE && editor.transform(delete=delete, angle=angle, scale=scale)) breakFineStrokeChain()
    }

    fun clearLayer() {
        val state = tools.value
        if (!state.writable || _appMode.value != AppMode.CREATIVE || !_isSpaceLocked.value) return
        if (surfaceCanvas.buffer.editLayer(state.layer,delete=true) > 0) {
            editor.clearSelection()
            paintEngine.syncFineSurfaceCoverage(surfaceCanvas.buffer)
            recordCreativeAction("清空图层 ${state.layer+1}",_selectedColor.value.argb)
        }
    }

    fun savePreset(slot: Int) {
        if (slot !in 0..2) return
        val s = tools.value
        val brush = BrushPreset(_brushType.value, _brushRadiusMeters.value, _selectedColor.value.argb,
            s.opacity, s.hardness, s.smoothing, s.finish, _selectedColor.value.isEraser,s.gradient,s.transition,s.coat)
        preferences()?.edit()?.putString("brush$slot",brush.encoded())?.apply()
        _presets.value = _presets.value.toMutableList().also { it[slot] = brush }
        showWelcomeToast("已保存自定义笔刷 ${slot + 1}",1500)
    }

    fun loadPreset(slot: Int) {
        val p = _presets.value.getOrNull(slot) ?: return
        selectBrushType(p.type)
        _semanticFillEnabled.value = false
        selectColor(if (p.eraser) BlankCanvasPalette.eraserSwatch else PaletteColor("preset$slot","自定义 ${slot + 1}", p.color))
        setBrushRadiusMeters(p.radius)
        changeTools(tools.value.copy(tool=CanvasTool.BRUSH, opacity=p.opacity, hardness=p.hardness, smoothing=p.smoothing, finish=p.finish,gradient=p.gradient,transition=p.transition,coat=p.coat))
    }



    private var appContext: Context? = null
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val galleryScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    internal val library = WorkLibrary(galleryScope, mainScope) { message -> _statusBanner.value = message; showWelcomeToast(message, 2300) }
    private var activeMeshSource: SpatialMeshSource? = null
    val tracksRealRoom: Boolean get() = activeMeshSource is RealMeshSource
    private var meshCollectJob: Job? = null
    private var statusCollectJob: Job? = null
    private var scanCollectJob: Job? = null

    private val _controls = MutableStateFlow(StudioControls())
    val controls = _controls.asStateFlow()
    private val budget = RenderBudget()
    private var constrainedMemory = false
    val economy: Boolean get() = when (controls.value.quality) {
        RenderLevel.LIGHT -> true
        RenderLevel.AUTO -> constrainedMemory || budget.light
        RenderLevel.RICH -> false
    }
    var feedback: (() -> Unit)? = null
    private var lastFeedback = 0L
    private fun pulse() {
        // Loading the controller library on the emulator can block the entire first stroke.
        if (!controls.value.canVibrate(simulatedHardware)) return
        val now = android.os.SystemClock.uptimeMillis()
        if (now-lastFeedback < 95L) return
        lastFeedback = now
        feedback?.invoke()
    }

    fun setControls(next: StudioControls) {
        val redraw = next.quality!=_controls.value.quality
        val changed = next.left != _controls.value.left
        _controls.value = next
        next.save(preferences())
        if (redraw) {
            val activeStyle = _worldVisualStyle.value
            if (activeStyle.hasMobile && pendingStyle == null && _isSpaceLocked.value) {
                applyRoomStyle(activeStyle, saveChange = false, refreshQuality = true)
            } else refreshMobile()
        }
        spatialPalette3D.leftHanded = next.left
        spatialPalette3D.pin = next.pinned
        if (changed) {
            cancelShortcutWheel()
            clearActiveSpatialPointerHold()
            breakFineStrokeChain()
            setTemporaryEraserHeld(false)
            spatialPalette3D.forgetPosition()
            if (_isPalette3DVisible.value) spatialPalette3D.recenter(latestEyeOrigin,latestEyeForward)
        }
    }

    fun showPaletteCentered() {
        spatialPalette3D.forgetPosition()
        setSpatialPalette3DVisible(true)
    }

    val wheelOpen = MutableStateFlow(false)
    val wheelChoice = MutableStateFlow<QuickAction?>(null)
    private val shortcutStick = ShortcutStick()
    private var handHeld = false

    fun quickAction(action: QuickAction) {
        if (_diorama.value || motion.blocked) return
        if (tour.overlay) return
        if (_appMode.value != AppMode.CREATIVE || !_isSpaceLocked.value) return
        notifyUiInteraction()
        pulse()
        when (action) {
            QuickAction.PALETTE -> toggleSpatialPalette3D()
            QuickAction.BRUSH -> chooseTool(CanvasTool.BRUSH)
            QuickAction.PICK -> chooseTool(CanvasTool.PICK)
            QuickAction.ERASER -> toggleEraser()
            QuickAction.UNDO -> undoLastStroke()
            QuickAction.REDO -> redoLastStroke()
            QuickAction.SAVE -> saveCurrentSnapshot()
            QuickAction.TOOLS -> openToolboxWindow()
        }
    }

    fun resetControllerState() {
        closeContext()
        hands.clear()
        handHeld = false
        cancelShortcutWheel()
    }

    internal fun cancelShortcutWheel() {
        shortcutStick.clear()
        wheelOpen.value = false
        wheelChoice.value = null
    }

    internal val console=MutableStateFlow(false)
    internal val contextArmed=MutableStateFlow(false)
    internal val contextHit=MutableStateFlow<MeshRaycastHit?>(null)
    internal val focusing=MutableStateFlow(false)
    private var lastInkAt=0L
    private val hands=Bimanual()

    fun closeContext() {
        motion.selecting.value = false
        console.value=false
        contextArmed.value=false
        contextHit.value=null
        setUiSurfaceHovered("tip_console",false)
        setUiSurfaceHovered("object_menu",false)
        notifyUiInteraction(250L)
    }
    fun toggleConsole() {
        if (motion.blocked) return
        if(!_isSpaceLocked.value || _appMode.value!=AppMode.CREATIVE || tour.overlay || viewer.open) return
        if(console.value || contextArmed.value || contextHit.value!=null) {
            closeContext()
            return
        }
        checkpoint()
        if(isToolboxMounted) closeToolboxWindow()
        setSpatialPalette3DVisible(false)
        console.value=true
        notifyUiInteraction(300L)
    }
    fun armContext() {
        if(!_isSpaceLocked.value || _appMode.value!=AppMode.CREATIVE) return
        closeContext()
        setSpatialPalette3DVisible(false)
        contextArmed.value=true
        showWelcomeToast("点一下物件查看操作 · 点左侧状态球取消",2400)
    }
    private fun interceptContext(origin:Vec3f,dir:Vec3f):Boolean {
        if(console.value || contextHit.value!=null) return true
        if(!contextArmed.value) return false
        val hit=paintEngine.raycast(origin,dir)
        if(boardHit(origin,dir,hit?.distance ?: 12f)!=null) return obscured()
        if(hit!=null) {
            if (motion.selecting.value) { motion.choose(hit); return true }
            contextHit.value=hit
            contextArmed.value=false
            pulse()
        }
        return true
    }
    private fun heldContact(hit:MeshRaycastHit)=Contact(hit.position,
        SurfacePaintBuffer.orientNormalTowardView(hit.position,hit.normal,latestEyeOrigin),
        hit.semanticCategory,paintEngine.getChunk(hit.chunkId)?.data?.sourceGroupId)

    fun contextFill() {
        val hit=contextHit.value ?: return
        closeContext()
        val owner = currentActivePaintOwner()
        if (fillSemantic(hit.semanticCategory,currentActivePaintColor(),owner,hit.chunkId,hit.faceIndex,hit.partName)>0)
            _statusBanner.value=fillLabel(hit.semanticCategory,owner,detail=hit.partName)
    }
    fun contextPick() {
        val hit=contextHit.value ?: return
        closeContext()
        setSemanticFillEnabled(false)
        editor.sampleColor(latestEyeOrigin,(hit.position-latestEyeOrigin).normalized(),heldContact(hit),hit.chunkId)
    }
    fun contextPin() {
        val hit=contextHit.value ?: return
        closeContext()
        chooseTool(CanvasTool.BRUSH)
        changeTools(tools.value.copy(constrain=true,space=PaintSpace.SURFACE,mirror=false))
        editor.pin(heldContact(hit))
        showWelcomeToast("已锁定 ${hit.semanticCategory.displayNameZh} · 底栏可解锁",2100)
    }

    internal fun secondHand(pressed:Boolean,main:Vec3f?,off:Vec3f?):Boolean {
        if(boards.secondHand(pressed,main,off)) return true
        if(!tools.value.tool.transform || !editor.dragging) { hands.clear();return false }
        if(hands.update(off.takeIf { pressed },main,editor.selectionNormal ?: latestEyeForward * -1f))
            editor.gesture(hands.angle,hands.scale)
        return pressed
    }

    private fun focusWhileDrawing() {
        val active=_controls.value.focus && _appMode.value==AppMode.CREATIVE && !tour.overlay &&
            tour.state.value.lesson==null && !isToolboxMounted && !isResultMounted && !viewer.open &&
            !console.value && contextHit.value==null && !wheelOpen.value
        val now=android.os.SystemClock.uptimeMillis()
        if(active && (editor.dragging || strokeModifiedThisChain)) lastInkAt=now
        val next=active && now-lastInkAt in 0..620L && lastInkAt>0L
        if(next!=focusing.value) focusing.value=next
    }

    fun handleSticks(pressed: Boolean, x: Float, y: Float, handGrip: Boolean, hand: Vec3f?, controllerLeft: Boolean?) {
        if (motion.blocked || motion.selecting.value || viewer.open || tour.overlay || console.value || contextHit.value!=null) {
            cancelShortcutWheel()
            return
        }
        if (!_isSpaceLocked.value || _appMode.value != AppMode.CREATIVE) {
            if (shortcutStick.pressed || handHeld) resetControllerState()
            return
        }
        if (handGrip && hand != null && controls.value.wrist) {
            if (!handHeld) setSpatialPalette3DVisible(true)
            spatialPalette3D.followHand(latestEyeOrigin,hand)
        }
        handHeld = handGrip && hand != null
        val action = shortcutStick.update(controllerLeft,pressed,x,y,android.os.SystemClock.uptimeMillis())
        if (shortcutStick.open && !wheelOpen.value) { pulse(); breakFineStrokeChain() }
        if (wheelOpen.value != shortcutStick.open) wheelOpen.value = shortcutStick.open
        if (wheelChoice.value != shortcutStick.choice) wheelChoice.value = shortcutStick.choice
        if (shortcutStick.open) notifyUiInteraction(120L)
        else if (action != null) quickAction(action)
        else if (shortcutStick.adjusting) {
            if (_isPalette3DVisible.value) spatialPalette3D.adjustPose(latestEyeOrigin,x,y)
            else adjustBrushRadiusByThumbstick(y,.016f)
        }
    }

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
    private var lastPrecisionSplashNs = 0L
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
    internal val wholeObjectFill = MutableStateFlow(false)
    internal val surfaceFinish = MutableStateFlow(SurfaceFinish.FLAT)
    internal fun chooseSurfaceFinish(value: SurfaceFinish) {
        notifyUiInteraction(300L)
        if (_selectedColor.value.isEraser) selectColor(BlankCanvasPalette.drawingInk(_selectedColor.value, _recentColors.value))
        surfaceFinish.value = value
        if (tools.value.materialBrush && !_semanticFillEnabled.value) {
            setMaterialPen(value)
            return
        }
        setSemanticFillEnabled(true)
        showWelcomeToast(value.title + " · 确认高亮范围后点选物件", 2100)
    }
    internal fun selectInkFinish(finish: InkFinish) {
        if (_appMode.value != AppMode.CREATIVE) return
        val before = _brushType.value
        if (_selectedColor.value.isEraser) {
            selectColor(BlankCanvasPalette.drawingInk(_selectedColor.value, _recentColors.value))
        }
        setSemanticFillEnabled(false)
        changeTools(tools.value.copy(coat = SurfaceFinish.FLAT, finish = finish,
            gradient = null, tool = CanvasTool.BRUSH))
        selectBrushType(finish.brushOnPick(before))
        if (before != _brushType.value) showWelcomeToast(finish.title + " · 按住拖动连画", 1750)
        buttonCue()
    }

    internal fun setMaterialPen(value: SurfaceFinish) {
        notifyUiInteraction(300L)
        if (_selectedColor.value.isEraser) selectColor(BlankCanvasPalette.drawingInk(_selectedColor.value, _recentColors.value))
        setSemanticFillEnabled(false)
        chooseTool(CanvasTool.BRUSH)
        changeTools(tools.value.copy(finish = com.blankcanvas.spatial.core.paint.InkFinish.INK,
            coat = value, gradient = null))
        if (value != SurfaceFinish.FLAT) {
            surfaceFinish.value = value
            selectBrushType(BrushType.PRECISION)
        }
        showWelcomeToast(if (value == SurfaceFinish.FLAT) "已恢复普通画笔" else value.title + "笔 · 拖动绘制纹理", 2000)
    }
    // Publish a stable word, not per-frame coordinates, to avoid invalidating the HUD while aiming.
    internal val pointedPart = MutableStateFlow<String?>(null)
    internal fun changeFillScope(whole: Boolean) {
        wholeObjectFill.value = whole
        _statusBanner.value = if (whole) "整件 · 合并匹配部件" else "部件 · 只填相连区域"
    }

    private val _meshSourceMode = MutableStateFlow(MeshSourceMode.AUTO)
    val meshSourceMode: StateFlow<MeshSourceMode> = _meshSourceMode.asStateFlow()

    private var roomBuild: Job? = null
    private val _assembly = MutableStateFlow(0)
    val assembly = _assembly.asStateFlow()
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

    private val _statusBanner = MutableStateFlow("正在准备零色空间…")
    val statusBanner: StateFlow<String> = _statusBanner.asStateFlow()

    private val _gunHoldSource = MutableStateFlow(GunHoldSource.HMD_ASSIST)
    val gunHoldSource: StateFlow<GunHoldSource> = _gunHoldSource.asStateFlow()

    private val _canvasOpacityMode = MutableStateFlow(CanvasOpacityMode.IMMERSIVE)
    val canvasOpacityMode: StateFlow<CanvasOpacityMode> = _canvasOpacityMode.asStateFlow()

    private var lastTriggerSprayMs: Long = 0L
    @Volatile internal var wasTriggerHeld: Boolean = false
        private set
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
    private val uiHover = UiHoverState()
    private val objectCursor = ObjectCursor()
    private val panelContact = java.util.concurrent.atomic.AtomicReference<PanelContact?>()

    internal fun recordPanelContact(point: Vec3f?) {
        panelContact.set(PanelContact(point, latestAimDirection))
        objectCursor.clear()
    }

    internal fun takePanelContact(): PanelContact? {
        val contact = panelContact.getAndSet(null) ?: return null
        if (_appMode.value != AppMode.CREATIVE || viewer.open || isResultMounted ||
            _isPalette3DVisible.value || isToolboxMounted || contextArmed.value || console.value ||
            tools.value.tool != CanvasTool.BRUSH || tools.value.space != PaintSpace.SURFACE ||
            !(_semanticFillEnabled.value || _brushType.value == BrushType.PRECISION)) return null
        return contact
    }
    private val sprayRandom = Random.Default

    internal val resultShown = MutableStateFlow(false)
    internal var isResultMounted: Boolean
        get() = resultShown.value
        set(value) { resultShown.value = value }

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
    private var lastFrameStart = 0L
    private var maxGapNs = 0L
    private var longFrames = 0
    private var perfFrameCount: Int = 0
    private var perfWorkNs = 0L
    private var perfWorstNs = 0L
    private var perfRaycastNsAccum: Long = 0L
    private var perfRaycastCount: Int = 0
    private var perfLastLogMs: Long = 0L

    private val surfaceProbe = makeSurfaceProbe(clothOnly = false)
    private val clothProbe = makeSurfaceProbe(clothOnly = true)
    private fun makeSurfaceProbe(clothOnly: Boolean) = SurfaceProbeFn { origin, dir, maxDist ->
        paintEngine.raycast(origin, dir, maxDistance = maxDist, minDistance = 0.001f)?.let {
            if (clothOnly && it.semanticCategory != SemanticCategory.CURTAIN) null
            else if (_appMode.value == AppMode.CREATIVE && !strokeEditor.accepts(it.chunkId,it.position,it.normal)) null
            else SurfaceProbeHit(it.position, it.normal)
        }
    }

    private val _isAudioMuted = MutableStateFlow(false)
    val isAudioMuted: StateFlow<Boolean> = _isAudioMuted.asStateFlow()

    val snapshots = library.cards.asStateFlow()
    val libraryBusy = library.busy.asStateFlow()
    val recovery = library.lastDraft.asStateFlow()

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

    @Volatile internal var depthPose: com.blankcanvas.spatial.core.scan.DepthPose? = null
        set(value) {
            depthCapture.history.record(value)
            field=value
        }
    @Volatile internal var samplingDepth=false
    private val depthCapture:DepthCapture=DepthCapture({ appContext }, { studioActive }, { depthPose }) { track ->
        samplingDepth=track
        if (!track) depthPose=null
    }
    internal val depthHint get()=depthCapture.state
    internal val walkStep = MutableStateFlow(WalkStep.NONE)
    internal val walkCue = MutableStateFlow<ScanCue?>(null)
    internal val hasStereoOption get() = ScanCapabilities.stereo
    private val depthDevice get() = ScanCapabilities.depth(android.os.Build.VERSION.SDK_INT,
        hasSpatialDataPermission, simulatedHardware, _gazeScanSimEnabled.value)
    internal val canUseDepth get() = depthDevice &&
        (activeMeshSource as? RealMeshSource)?.canUseDepth == true
    internal val lastScan=MutableStateFlow<ScanReceipt?>(null)
    internal var lastDepthResult=""
        private set

    internal fun toggleDepth(walk:Boolean=false) {
        roomAccess.cancelGuide()
        if (depthHint.value.enabled) depthCapture.finish()
        else if (canUseDepth && _assembly.value==0 && hasSpatialDataPermission) {
            val source = activeMeshSource as? RealMeshSource
            depthCapture.start(mainScope, if (walk) DetailMode.WALK else DetailMode.ROOM,
                guidanceRoom = if (walk && source != null) source::guidanceRoom else null)
        }
    }

    internal fun retakeDepth(serial: Long) {
        val h = depthHint.value
        if (h.serial != serial || !h.needsRetake || !studioActive || !depthDevice ||
            _assembly.value != 0 || _isSpaceLocked.value || permissionPanelOpen.value) return
        // Discard only this burst. A new serial also invalidates old camera replies.
        if (h.mode.local) {
            if (_focus.value.stage == FocusStage.CAPTURE && supportsFocus)
                startFocusCapture(item = h.mode == DetailMode.ITEM)
        } else if (h.mode == DetailMode.ROOM && !_focus.value.active && canUseDepth) {
            depthCapture.finish()
            toggleDepth()
        }
    }

    internal fun toggleStereo() {
        val h=depthHint.value
        if (!h.enabled || !hasStereoOption || simulatedHardware || _assembly.value!=0 ||
            (h.atCapacity && !h.stereo)) return
        if(h.stereo) depthCapture.stereo(h.serial,false)
        else com.blankcanvas.spatial.platform.LaunchActivity.enableStereo(h.serial)
    }

    internal fun stereoPermission(serial:Long,granted:Boolean) {
        if(depthHint.value.serial!=serial || !depthHint.value.enabled) return
        val enabled=hasStereoOption && granted && appContext?.let { StereoService.permitted(it) }==true
        depthCapture.stereo(serial,enabled)
        if(!enabled) showWelcomeToast("相机未授权 · 继续深度精扫")
    }

    private val _focus=MutableStateFlow(FocusState())
    internal val focus=_focus.asStateFlow()
    private var detailPreview:FocusPatch?=null
    private var walkPreviewRecord: Job? = null
    private val _pendingObjects = MutableStateFlow(0)
    internal val pendingObjects = _pendingObjects.asStateFlow()
    private val _offerReview = MutableStateFlow(false)
    internal val offerReview = _offerReview.asStateFlow()
    internal fun deferReview() {
        notifyUiInteraction(350)
        _offerReview.value = false
    }
    private var pendingBatch: WalkObjects.Batch? = null
        set(value) {
            field = value
            _pendingObjects.value = value?.count ?: 0
            _offerReview.value = _pendingObjects.value > 0
        }

    /** A walk only proposes independent surfaces. Reuse the same confirm/cancel
     * transaction as a manual scan so a false positive can never erase artwork. */
    internal fun previewWalkObjects() {
        val proposal = pendingBatch ?: return
        if (_focus.value.active) return
        beginFocus()
        if (_focus.value.stage != FocusStage.AIM) return
        if (!renderer.previewDetail(proposal.patch.chunk)) {
            finishFocus()
            showWelcomeToast("预览未完成 · 已保留原画，可重试")
            return
        }
        _offerReview.value = false
        detailPreview = proposal.patch
        walkPreviewRecord = bgScope.launch(Dispatchers.IO) {
            ScanReport.record(appContext, proposal.patch.summary)
        }
        _focus.value = FocusState(FocusStage.PREVIEW,
            "行走发现 ${proposal.count} 处 · 底部按桌面估算，请侧看核对", item = true)
    }

    private var focusSeed:FocusSeed?=null
    private var focusExpiry:Job?=null
    private fun clearFocusSeed() {
        focusSeed=null
        focusExpiry?.cancel()
        focusExpiry=null
        if(_focus.value.canExtend) _focus.value=_focus.value.copy(canExtend=false)
    }
    private fun offerMoreViews(seed:FocusSeed) {
        clearFocusSeed()
        val time=seed.lifetime(android.os.SystemClock.elapsedRealtime())
        if(time<1000L || !studioActive) return
        focusSeed=seed
        focusExpiry=mainScope.launch {
            kotlinx.coroutines.delay(time)
            if(focusSeed===seed) clearFocusSeed()
        }
    }
    @Volatile private var skipFusion=false
    internal val fusing=MutableStateFlow(false)
    internal val inspectingObjects = MutableStateFlow(false)
    private val stereoStatus=MutableStateFlow<String?>(null)
    internal val stereoProgress=stereoStatus.asStateFlow()
    private class StereoRun {
        @Volatile var skip=false
    }
    @Volatile private var stereoRun:StereoRun?=null
    // Only this run observes the skip flag. Cancellation of an older camera
    // job must not overwrite the status or release a newer run's controls.
    private fun beginStereoRun()=StereoRun().also { stereoRun=it; stereoStatus.value=null }
    private fun clearStereoRun() {
        stereoRun?.skip=true
        stereoRun=null
        stereoStatus.value=null
    }
    private fun reportStereo(run:StereoRun, local:Boolean, note:String?) {
        // Serialize UI writes, including the final callback from an old model.
        mainScope.launch(Dispatchers.Main.immediate) {
            if(stereoRun!==run) return@launch
            val visible=note?.takeUnless { run.skip }
            if(local) {
                val state=_focus.value
                if(state.stage==FocusStage.SOLVE)
                    _focus.value=state.copy(message=visible ?: "正在融合深度",canSkipStereo=visible!=null)
            } else stereoStatus.value=visible
        }
    }
    internal fun skipFocusStereo() {
        val run=stereoRun ?: return
        if(!(_focus.value.canSkipStereo || stereoStatus.value!=null)) return
        run.skip=true
        stereoStatus.value=null
        if(_focus.value.stage==FocusStage.SOLVE)
            _focus.value=_focus.value.copy(message="本次计算结束后继续深度融合",canSkipStereo=false)
        else if(pcStatus.value!=null) pcStatus.value=PcNotice.preparing("本次计算结束后准备电脑重建")
    }
    internal fun useNativeNow() {
        if(fusing.value && !_focus.value.active) { preferLocal=true; skipFusion=true }
    }
    internal val supportsFocus get() = depthDevice && activeMeshSource is RealMeshSource

    private fun canReviseSurface()=_appMode.value==AppMode.CREATIVE &&
        !strokeModifiedThisChain && !editor.active && _timelineState.value.totalCommitCount==1 &&
        !_canUndo.value && !_canRedo.value && surfaceCanvas.buffer.activeTriangleCount==0 &&
        boards.items.value.isEmpty() && paintEngine.snapshotChunks().all { it.pristine }

    internal fun beginFocus() {
        if(!supportsFocus || _focus.value.active || !_isSpaceLocked.value || _assembly.value!=0 ||
            _appMode.value!=AppMode.CREATIVE || viewer.open || motion.blocked || library.busy.value) return
        val count=paintEngine.snapshotChunks().count { it.id.startsWith(CrossViewDepth.LOCAL_PREFIX) }
        if(count>=ScanSession.MAX_PATCHES) {
            showWelcomeToast("局部补面已满 · 已保留当前画布")
            return
        }
        checkpoint()
        closeContext()
        editor.cancel()
        boards.cancel()
        cancelStyleJobs()
        motion.reset()
        setSpatialPalette3DVisible(false)
        clearActiveSpatialPointerHold()
        _windowCommands.tryEmit(SpatialWindowCommand.CloseToolboxWindow)
        _focus.value=FocusState(FocusStage.AIM,if(canReviseSurface())
            "对准静止物体 · 可校正原有表面" else "对准静止物体 · 只补缺口，保留原画")
        _isSpaceLocked.value=false
        resetMobile()
        setMotionView(true)
        renderer.setCanvasOpacityMode(CanvasOpacityMode.SAFETY_PASSTHROUGH)
    }

    internal fun startFocusCapture(extend:Boolean=false,item:Boolean=_focus.value.item,ai:Boolean=false) {
        if(_focus.value.stage !in setOf(FocusStage.AIM,FocusStage.EMPTY,FocusStage.PREVIEW) &&
            !(_focus.value.stage==FocusStage.CAPTURE &&
                (depthHint.value.unavailable || depthHint.value.needsRetake))) return
        val seed=if(extend) {
            val prior=focusSeed
            if(!studioActive || prior==null || prior.lifetime(android.os.SystemClock.elapsedRealtime())<=0L) {
                clearFocusSeed()
                showWelcomeToast("取景已过期 · 请重新取景")
                return
            }
            prior
        } else null
        clearFocusSeed()
        detailPreview?.let { renderer.removeChunk(it.chunk.id) }
        detailPreview=null
        depthCapture.finish()
        val small=item && !extend
        depthCapture.start(mainScope,if(small) DetailMode.ITEM else DetailMode.TARGET,seed?.frames.orEmpty(),seed?.hint?.copy(stereo=false,stereoEnabledAt=-1L))
        _focus.value=if(depthHint.value.enabled) FocusState(FocusStage.CAPTURE,item=small)
            else FocusState(FocusStage.EMPTY,"传感器暂不可用",item=small)
        if (small && ai && depthHint.value.enabled && !depthHint.value.stereo) toggleStereo()
    }

    internal fun previewFocus() {
        if(_focus.value.stage!=FocusStage.CAPTURE || _assembly.value!=0 || !depthHint.value.ready) return
        val source=activeMeshSource as? RealMeshSource ?: return
        val seed=FocusSeed(depthHint.value,depthCapture.snapshot())
        if(seed.hint.mode==DetailMode.TARGET) offerMoreViews(seed)
        buildFocus(FocusInput(seed.hint,seed.frames,paintEngine.snapshotChunks().map { it.data },
            source.lockedVeto,source.lockedExclusions,canReviseSurface()))
    }

    internal fun buildFocus(input:FocusInput) {
        if(_focus.value.stage!=FocusStage.CAPTURE || _assembly.value!=0 ||
            !input.hint.mode.local || !input.hint.ready || input.hint.serial!=depthHint.value.serial) return
        val source=activeMeshSource as? RealMeshSource ?: return
        depthCapture.finish(forSolve=true)
        solveFocus(source, input)
    }

    internal val canRetryItems: Boolean get() =
        focusSeed?.itemHint(android.os.SystemClock.elapsedRealtime()) != null

    internal fun retryItems() {
        val current = _focus.value
        if (!studioActive || !current.canExtend || current.item || _assembly.value != 0 ||
            current.stage !in setOf(FocusStage.PREVIEW, FocusStage.EMPTY)) return
        val source = activeMeshSource as? RealMeshSource ?: return
        val seed = focusSeed ?: return
        val hint = seed.itemHint(android.os.SystemClock.elapsedRealtime()) ?: run {
            clearFocusSeed()
            showWelcomeToast("这次取景已过期 · 可重新扫描")
            return
        }
        // Keep the first preview visible until an improved result is available.
        val input = FocusInput(hint, seed.frames.map { com.blankcanvas.spatial.core.scan.DepthFrame(it.pose, it.pixels, it.referenceOnly) },
            paintEngine.snapshotChunks().map { it.data }, source.lockedVeto,
            source.lockedExclusions, canReviseSurface())
        solveFocus(source, input, current)
    }

    private fun solveFocus(source: RealMeshSource, input: FocusInput, previous: FocusState? = null) {
        val old = detailPreview
        val item=input.hint.mode==DetailMode.ITEM
        val occupied=paintEngine.snapshotChunks().map { it.id }.toSet()
        val revise=input.revise && canReviseSurface()
        val run=beginStereoRun()
        _focus.value=FocusState(FocusStage.SOLVE,if(item) "检查桌面与有效视角" else "正在融合深度",item=item)
        _assembly.value=1
        roomBuild=mainScope.launch {
            try {
                val (state,candidate)=withContext(Dispatchers.Default) {
                    val result=ScanSession.solve(appContext,input.room,input.veto,input.hint,
                        input.frames,allow=input.excluded.reliable,additive=true,
                        excluded=input.excluded,skip={ false },revise=revise,skipStereo={run.skip},
                        feedback={ reportStereo(run,true,it) }) { _assembly.value=maxOf(1,it) }
                    val patch=ScanSession.prepare(result,occupied,if(revise) input.room else emptyList())
                    val next=if(patch==null) FocusState(FocusStage.EMPTY,ScanSession.advice(result))
                        else if(item) FocusState(FocusStage.PREVIEW, patch.inspection)
                        else if(result.volume.relative) FocusState(FocusStage.PREVIEW,"缺少房间参照 · 请从侧面核对位置")
                        else if(patch.revises) FocusState(FocusStage.PREVIEW,"请从侧面检查 · 确认后更新原有表面")
                        else FocusState(FocusStage.PREVIEW,"青色为补扫区域 · 请从侧面核对位置")
                    next.copy(captureReport = ScanReceipt.detail(result)) to patch
                }
                if(activeMeshSource!==source || _focus.value.stage!=FocusStage.SOLVE) return@launch
                if (candidate == null && previous != null && old != null) {
                    _focus.value = previous.copy(canExtend = focusSeed != null,
                        message = "未分离出桌面物件 · 已保留原预览")
                } else if (candidate != null && !renderer.previewDetail(candidate.chunk)) {
                    if (old != null && previous != null && renderer.previewDetail(old.chunk)) {
                        _focus.value = previous.copy(canExtend = focusSeed != null, message = "仍显示原预览")
                    } else {
                        detailPreview = null
                        _focus.value = FocusState(FocusStage.EMPTY, "暂时无法显示预览", item = item)
                    }
                } else {
                    if (old != null && old.chunk.id != candidate?.chunk?.id) renderer.removeChunk(old.chunk.id)
                    detailPreview = candidate
                    if (item) clearFocusSeed()
                    _focus.value = state.copy(canExtend = focusSeed != null, item = item)
                }
            } catch(cancel:kotlinx.coroutines.CancellationException) { throw cancel }
            catch(ex:Exception) {
                Log.w("StudioHealth","focusPreview=${ex.javaClass.simpleName}")
                _focus.value = if (old != null && previous != null)
                    previous.copy(canExtend = focusSeed != null, message = "重建未完成 · 已保留原预览")
                else FocusState(FocusStage.EMPTY,"重建未完成 · 已保留原画布",item=item)
            } finally {
                StereoSolve.erase(input.frames)
                if(stereoRun===run) {
                    clearStereoRun()
                    if(activeMeshSource===source && _focus.value.active) _assembly.value=0
                }
            }
        }
    }

    internal fun applyFocus() {
        if(_focus.value.stage!=FocusStage.PREVIEW || _assembly.value!=0) return
        val source=activeMeshSource as? RealMeshSource ?: return
        val patch=detailPreview ?: return
        val before=paintEngine.snapshotChunks()
        val next=patch.assemble(before,canReviseSurface()) ?: run {
            showWelcomeToast("画布已变化 · 请返回后重新取景")
            return
        }
        clearFocusSeed()
        _focus.value=_focus.value.copy(stage=FocusStage.COMMIT)
        _assembly.value=1
        roomBuild=mainScope.launch {
            try {
                val (addresses,fill,key)=withContext(Dispatchers.Default) {
                    Triple(ScanAddresses.build(next,simulatedHardware),
                        com.blankcanvas.spatial.core.paint.FillTopology.measuredRoom(next),RoomIdentity.key(next))
                }
                if(activeMeshSource!==source) return@launch
                val ready=renderer.bakeLockedRoomBatch(next,isSpatialEmulator) { _assembly.value=maxOf(1,it) }
                if(!ready) {
                    _focus.value=_focus.value.copy(stage=FocusStage.PREVIEW,message="组装未完成 · 可重试或返回")
                    return@launch
                }
                // No painted chunk is replaced. Swap geometry and fill topology
                // only after the matching render and collision meshes are ready.
                paintEngine.commitScan(next)
                paintEngine.useMeasuredConnections(fill)
                patch.pins.forEach { (id,pin) -> source.pinDetail(id,pin) }
                cachedAimSurfaceHit=null
                lastAimRayOrigin=Vec3f(Float.NaN,0f,0f)
                scanAddresses=addresses
                library.enterRoom(key)
                detailPreview=null
                pendingBatch = null
                lastDepthResult=patch.description
                lastScan.value=patch.receipt
                val record=patch.summary
                val pending = walkPreviewRecord
                bgScope.launch(Dispatchers.IO) {
                    pending?.join()
                    ScanReport.record(appContext,record,true)
                }
                finishFocus()
                showWelcomeToast(if(patch.revises) "表面已更新 · 可以开始作画" else "补面已加入 · 原来的笔迹已保留")
            } catch(cancel:kotlinx.coroutines.CancellationException) { throw cancel }
            catch(ex:Exception) {
                Log.w("StudioHealth","focusApply=${ex.javaClass.simpleName}")
                _focus.value=_focus.value.copy(stage=FocusStage.PREVIEW,message="暂时无法加入 · 可返回原画布")
            } finally {
                if (activeMeshSource===source) _assembly.value=0
            }
        }
    }

    internal fun cancelFocus() {
        if(!_focus.value.active || _focus.value.stage==FocusStage.COMMIT) return
        roomBuild?.cancel()
        depthCapture.finish()
        detailPreview?.let { renderer.removeChunk(it.chunk.id) }
        detailPreview=null
        finishFocus()
    }

    private fun finishFocus() {
        clearStereoRun()
        walkPreviewRecord = null
        clearFocusSeed()
        _assembly.value=0
        _focus.value=FocusState()
        _isSpaceLocked.value=true
        renderer.setCanvasOpacityMode(_canvasOpacityMode.value)
        setMotionView(false)
        refreshMobile()
        suppressTriggerUntilRelease=true
    }

    private fun resetDepth() {
        roomAccess.resetSource()
        clearStereoRun()
        walkPreviewRecord = null
        pendingBatch = null
        pcStatus.value = null
        preferLocal = true
        clearFocusSeed()
        depthCapture.finish()
        if (_focus.value.active) renderer.setCanvasOpacityMode(_canvasOpacityMode.value)
        _focus.value=FocusState()
        fusing.value=false
        inspectingObjects.value = false
        detailPreview?.let { renderer.removeChunk(it.chunk.id) }
        detailPreview=null
    }

    internal val roomAccess = RoomAccess()
    val hasSpatialDataPermission get() = roomAccess.granted
    internal val permissionPanelOpen = MutableStateFlow(false)

    internal fun enterAuthorizedScan() {
        if (!hasSpatialDataPermission || !RoomAccess.canStartFromWelcome(
                tour.overlay, _meshSourceMode.value,
                !canUndo.value && !canRedo.value && timelineState.value.totalCommitCount <= 1)) return
        enterStudio(false)
        if (tracksRealRoom) requestWalkAtEntry()
        else afterCanvasSaved {
            if (hasSpatialDataPermission) {
                _meshSourceMode.value = MeshSourceMode.REAL_DEVICE
                rebuildRoom(MeshSourceMode.REAL_DEVICE)
                requestWalkAtEntry()
            }
        }
    }

    internal fun requestWalkAtEntry() {
        if (tracksRealRoom && depthDevice && !_isSpaceLocked.value &&
            !depthHint.value.enabled && !_focus.value.active) roomAccess.requestGuide()
    }

    internal fun beginRequestedWalk() {
        val ready = canUseDepth && !_isSpaceLocked.value && _isScanning.value &&
            !depthHint.value.enabled && !_focus.value.active && _assembly.value == 0 &&
            !tour.overlay && !permissionPanelOpen.value
        if (roomAccess.takeGuide(ready)) toggleDepth(walk = true)
    }

    internal val handsAllowed = MutableStateFlow(false)
    internal val handSession = HandSession()
    internal fun handAccessNotice() {
        showWelcomeToast(if (handsAllowed.value) "已允许手部追踪 · 等待手势就绪"
            else "仍可点按菜单 · 徒手绘画请在应用权限中允许手部追踪")
    }

    private val paletteWarmup = PaletteWarmupTimer(mainScope, tour.state)
    private var paletteBuild: Job? = null
    private val _paletteOpening = MutableStateFlow(false)
    val paletteOpening: StateFlow<Boolean> = _paletteOpening.asStateFlow()
    private var paletteRequested: Boolean
        get() = _paletteOpening.value
        set(value) { _paletteOpening.value = value }
    private var audioLoad: Job? = null

    private fun preparePalette() {
        if (spatialPalette3D.ready || paletteBuild?.isActive == true) return
        paletteBuild = mainScope.launch(Dispatchers.Main) {
            try {
                val started = android.os.SystemClock.elapsedRealtime()
                val warm = !paletteRequested
                val atlas = kotlinx.coroutines.withContext(Dispatchers.Default) { PaletteFinish().render() }
                spatialPalette3D.prepare(atlas) { constrainedMemory && !paletteRequested }
                spatialPalette3D.setActiveColor(_selectedColor.value)
                Log.i("BlankCanvasPerf", "paletteReady warm=$warm waiting=$paletteRequested buildMs="+
                    (android.os.SystemClock.elapsedRealtime()-started))
                if (paletteRequested) {
                    // A view change can veto opening. Never leave a pending dock in that case.
                    paletteRequested = false
                    setSpatialPalette3DVisible(true)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Unable to prepare palette", error)
                spatialPalette3D.destroy()
                if (paletteRequested) showWelcomeToast("色盘准备失败 · 可在调色页选色", 2300)
                paletteRequested = false
            }
        }
    }

    fun attachContext(context: Context) {
        if (appContext == null) {
            appContext = context.applicationContext
            // Create this app's normal USB-visible folder on first launch so a
            // one-shot receiver can be armed before the next WALK. No scan data
            // is created until the user explicitly chooses computer rebuild.
            if (android.os.Build.VERSION.SDK_INT >= 27 && !simulatedHardware) mainScope.launch(Dispatchers.IO) {
                PcStandby.folder { appContext?.getExternalFilesDir(null) }
            }
            val system = context.getSystemService(android.app.ActivityManager::class.java)
            if (system != null) {
                val ram = android.app.ActivityManager.MemoryInfo()
                system.getMemoryInfo(ram)
                constrainedMemory = system.isLowRamDevice || ram.totalMem < 3584L * 1024 * 1024
                Log.i("BlankCanvasPerf", "device ramMiB=${ram.totalMem / 1048576} constrained=$constrainedMemory")
            }
            preferences()?.let {
                val prefs=it
            _fxLevel.value = it.getFloat("fxLevel",.8f).coerceIn(0f,1f)
            _roomLevel.value = it.getFloat("roomLevel",.70f).coerceIn(0f,1f)
            _isAudioMuted.value = it.getBoolean("audioMuted",false)
            ambience.level.value = _roomLevel.value
                _mySwatches.value=List(12){ i -> if(prefs.contains("swatch$i")) prefs.getInt("swatch$i",0) else null }
                _paletteName.value=prefs.getString("swatchName",null) ?: "随身色板"
                _controls.value = StudioControls.read(it)
                _showMobile.value = it.getBoolean("showMobile",true)
                _book.value = MatchBook.read(it.getString("matchBook",null))
            }
            _presets.value = List(3) { BrushPreset.parse(preferences()?.getString("brush$it", null)) }
            library.open(PaintSnapshotStorage(File(context.applicationContext.filesDir, "snapshots")),context.applicationContext)
        }
    }

    /** Called once when the Full Space 3D Stage mounts its entities. */
    fun initializeStageScene() {
        surfaceCanvas.initialize()
        surfaceCanvas.setCanvasOpacityMode(_canvasOpacityMode.value)
        boards.opacity(_canvasOpacityMode.value.alpha)
        scanWaveFx.initialize()
        paintGun.initialize()
        spatialPalette3D.leftHanded = controls.value.left
        spatialPalette3D.pin = controls.value.pinned
        spatialPalette3D.setActiveColor(_selectedColor.value)
        renderer.setCanvasOpacityMode(_canvasOpacityMode.value)
        renderer.setWorldVisualStyle(_worldVisualStyle.value, emptyList())
        syncGunColor()
        soundManager.effectsLevel = _fxLevel.value
        soundManager.isMuted = _isAudioMuted.value
        audioLoad?.cancel()
        audioLoad = mainScope.launch(Dispatchers.Main) {
            soundManager.loadAndPrepare(appContext)
            if (tour.overlay && !openingPlayed) {
                openingPlayed = true
                soundManager.accent(SpatialSoundManager.SoundEffect.OPEN)
            }
        }
        startMeshSource(_meshSourceMode.value)
    }

    private val _atelierWhite = MutableStateFlow(false)
    val atelierWhite = _atelierWhite.asStateFlow()

    private val _diorama = MutableStateFlow(false)
    internal val diorama = _diorama.asStateFlow()

    /** The miniature is a presentation transform only. Never move a measured room. */
    fun enterDiorama() {
        if (_diorama.value) return
        if (_meshSourceMode.value != MeshSourceMode.ATELIER || !_isSpaceLocked.value ||
            _appMode.value != AppMode.CREATIVE || _assembly.value != 0 || motion.blocked ||
            _focus.value.active || viewer.open || room.state.value.open || pendingBattleStart?.isActive == true ||
            battleState.value.phase != BattlePhase.IDLE || isResultMounted || tour.overlay) {
            showWelcomeToast("进入海滨画室并回到创作后，可查看沙盘")
            return
        }
        checkpoint()
        closeContext()
        boards.cancel()
        resetControllerState()
        setTemporaryEraserHeld(false)
        setSpatialPalette3DVisible(false)
        clearActiveSpatialPointerHold()
        noTrackedGun()
        guide.draw(null)
        uiHover.clear()
        _diorama.value = true
        closeToolboxWindow()
    }

    internal fun exitDiorama() {
        if (!_diorama.value) return
        notifyUiInteraction(420L)
        uiHover.clear()
        _diorama.value = false
    }

    fun changeAtelierFinish(white: Boolean) {
        if (_meshSourceMode.value != MeshSourceMode.ATELIER || !_isSpaceLocked.value) return
        _atelierWhite.value = white
        com.blankcanvas.spatial.core.mesh.AtelierRoom.white = white
        if (_worldVisualStyle.value == WorldVisualStyle.PURE_WHITE_INK) {
            notifyUiInteraction(260L)
            cancelStyleJobs()
            renderer.refreshAtelierColors()
            showWelcomeToast(if (white) "已切到白模 · 保留你的笔迹" else "已恢复海滨画室原色")
        } else selectWorldVisualStyle(WorldVisualStyle.PURE_WHITE_INK)
    }

    fun exitAfterSaving() {
        notifyUiInteraction(400L)
        afterCanvasSaved {
            closeToolboxWindow()
            closeResultWindow()
            com.blankcanvas.spatial.platform.LaunchActivity.exitStudio()
        }
    }

    private fun canReplaceRoom(mode: MeshSourceMode): Boolean {
        if (roomAccess.permitsChange(mode, tracksRealRoom)) return true
        showWelcomeToast("请先在空间页允许真机扫描，当前画布已保留")
        return false
    }

    fun selectMeshSourceMode(mode: MeshSourceMode) {
        if (mode == _meshSourceMode.value) return
        afterCanvasSaved {
            if (!canReplaceRoom(mode)) return@afterCanvasSaved
            _meshSourceMode.value = mode
            rebuildRoom(mode)
        }
    }

    fun startMeshSource(mode: MeshSourceMode = _meshSourceMode.value) {
        if (_isSpaceLocked.value) afterCanvasSaved { rebuildRoom(mode) }
        else rebuildRoom(mode)
    }

    private fun rebuildRoom(mode: MeshSourceMode) {
        if (_isSpaceLocked.value && !canReplaceRoom(mode)) return
        paletteWarmup.cancel()
        exitDiorama()
        cancelStyleJobs()
        motion.reset()
        closeExhibition()
        leaveRoom()
        checkpoint()
        library.enterRoom("")
        roomBuild?.cancel()
        roomBuild = null
        _assembly.value = 0
        pendingBattleStart?.cancel()
        meshCollectJob?.cancel()
        statusCollectJob?.cancel()
        scanCollectJob?.cancel()
        resetDepth()
        lastDepthResult=""
        lastScan.value=null
        activeMeshSource?.stop()

        _isSpaceLocked.value = false
        boards.show(false)
        resetMobile()
        setSpatialPalette3DVisible(false)
        clearActiveSpatialPointerHold()
        _appMode.value = AppMode.CREATIVE
        resetCreativeTimeline()
        resetControllerState()
        spatialPalette3D.forgetPosition()
        editor.reset()
        boards.restore("")
        workSession=0L
        workFamily=WorkLibrary.freshId()
        _layerNames.value = WorkSetup.defaults
        battleStateMachine.stopBattle()
        clearArena()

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
        if (effectiveMode == MeshSourceMode.ATELIER) {
            _atelierWhite.value = false
            com.blankcanvas.spatial.core.mesh.AtelierRoom.white = false
            _worldVisualStyle.value = WorldVisualStyle.PURE_WHITE_INK
            renderer.setWorldVisualStyle(_worldVisualStyle.value, emptyList())
        }
        scanGeneration.incrementAndGet()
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
            MeshSourceMode.REAL_DEVICE -> RealMeshSource(refineOnLock = !simulatedHardware)
            MeshSourceMode.ATELIER -> MockRoomMeshSource(atelierProvider = {
                val room = com.blankcanvas.spatial.core.mesh.AtelierRoom
                checkNotNull(appContext).assets.open(room.ASSET).use { room.load(it) }
            })
            MeshSourceMode.CUSTOM_GALLERY -> MockRoomMeshSource(
                customJsonProvider = { readAssetText("rooms/gallery_studio.json") },
            )
            else -> MockRoomMeshSource()
        }

        activeMeshSource = source
        // A complete authored room is already known in advance. Accumulate its
        // ordered parts without constructing 62 temporary SDK models, outlines
        // and colliders that the locked batch would immediately discard.
        val atelierParts = if (effectiveMode == MeshSourceMode.ATELIER)
            ArrayList<com.blankcanvas.spatial.core.mesh.SpatialMeshChunkData>() else null
        meshCollectJob = mainScope.launch(start=kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            // Texture transfer uses its own serialized IO queue. Overlap
            // with model decoding and raycast preparation, then commit once.
            // Keeping both jobs under this collector propagates room changes.
            val textures=if(atelierParts==null) null else launch(Dispatchers.Main) {
                if(activeMeshSource===source) appContext?.let { renderer.prepareAtelier(it.assets) }
            }
            source.events.collect { event ->
                if (source !== activeMeshSource || _assembly.value > 0) return@collect
                when (event) {
                    SpatialMeshEvent.RoomReady -> {
                        if (source !is MockRoomMeshSource) return@collect
                        if (atelierParts != null) {
                            // Stage the BVH, pigment slots and zones on a single
                            // worker. Never publish a half-prepared room on cancel.
                            if (atelierParts.isEmpty() || atelierParts.any { it.atelier == null }) {
                                _meshSourceMode.value = MeshSourceMode.MOCK_ROOM
                                rebuildRoom(MeshSourceMode.MOCK_ROOM)
                                showWelcomeToast("海滨画室载入失败 · 已切换到练习房间")
                                return@collect
                            }
                            val started = java.lang.System.nanoTime()
                            _assembly.value = 1
                            try {
                                val prepared = withContext(Dispatchers.Default) {
                                    val job = kotlinx.coroutines.currentCoroutineContext()[Job]
                                    atelierParts.mapIndexed { i, part ->
                                        if (job?.isActive == false) throw kotlinx.coroutines.CancellationException()
                                        val ready = com.blankcanvas.spatial.core.paint.PaintableChunk(part).also {
                                            it.roomZones
                                            it.geometryFingerprint
                                        }
                                        if (i % 6 == 0 && activeMeshSource === source)
                                            _assembly.value = 1 + i * 19 / atelierParts.size
                                        ready
                                    }
                                }
                                if (activeMeshSource !== source) return@collect
                                textures?.join()
                                if (activeMeshSource !== source) return@collect
                                paintEngine.commitScan(prepared)
                                Log.i("BlankCanvasPerf", "atelierPrepared=${prepared.size} cpuUs=${(java.lang.System.nanoTime()-started)/1000}")
                            } catch (cancel: kotlinx.coroutines.CancellationException) {
                                throw cancel
                            } catch (failure: Exception) {
                                if (activeMeshSource === source) {
                                    Log.w("StudioHealth", "Atelier preparation failed", failure)
                                    _meshSourceMode.value = MeshSourceMode.MOCK_ROOM
                                    rebuildRoom(MeshSourceMode.MOCK_ROOM)
                                    showWelcomeToast("画室组装未完成 · 已切换到练习房间")
                                }
                                return@collect
                            } finally {
                                atelierParts.clear()
                                if (activeMeshSource === source) _assembly.value = 0
                            }
                        }
                        lockPreparedRoom()
                    }
                    SpatialMeshEvent.Cleared -> {
                        atelierParts?.clear()
                        pendingRenderQueue.clear()
                        removedSourceChunkIds.clear()
                        gazeScanSimulator.clear()
                        scanGuideTracker.reset()
                        pendingCollisionAttach = false
                        paintEngine.clearAll()
                        renderer.clearAll()
                        surfaceCanvas.clearAll()
                    }
                    is SpatialMeshEvent.ChunkAdded,
                    is SpatialMeshEvent.ChunkUpdated -> {
                        if (_isSpaceLocked.value) return@collect
                        val meshData = when (event) {
                            is SpatialMeshEvent.ChunkAdded -> event.chunk
                            is SpatialMeshEvent.ChunkUpdated -> event.chunk
                            else -> return@collect
                        }
                        if (atelierParts != null) {
                            atelierParts.add(meshData)
                            return@collect
                        }
                        removedSourceChunkIds.remove(meshData.sourceGroupId)
                        gazeScanSimulator.markSourceActive(meshData.sourceGroupId)
                        val isNewScanChunk = event is SpatialMeshEvent.ChunkAdded && !_isSpaceLocked.value
                        val buildCollisionNow = effectiveMode != MeshSourceMode.REAL_DEVICE || _isSpaceLocked.value
                        val useGazeSim = effectiveMode == MeshSourceMode.REAL_DEVICE &&
                            _gazeScanSimEnabled.value &&
                            !_isSpaceLocked.value

                        val generation = scanGeneration.get()
                        // Build BVH / SpatialHash / spatial tiles OFF the main thread so VR rendering stays 60-90 FPS
                        val prepare = bgScope.launch {
                            if (scanGeneration.get() != generation) return@launch
                            if (removedSourceChunkIds.contains(meshData.sourceGroupId)) return@launch
                            if (useGazeSim) {
                                gazeScanSimulator.stageChunk(meshData)
                            } else {
                                val prepared = com.blankcanvas.spatial.core.paint.PaintableChunk(meshData).also { it.roomZones; it.geometryFingerprint }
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
                        // RoomReady must not overtake the last virtual mesh on a slow device.
                        // Live scanning keeps its asynchronous queue and independent finalizer.
                        if (!isRealScan) prepare.join()
                    }
                    is SpatialMeshEvent.ChunkRemoved -> {
                        if (_isSpaceLocked.value) return@collect
                        removedSourceChunkIds.add(event.chunkId)
                        gazeScanSimulator.removeSourceChunk(event.chunkId)
                        cachedAimSurfaceHit = null
                        lastAimRayOrigin = Vec3f(Float.NaN, 0f, 0f)
                        scanGuideTracker.removeSource(event.chunkId)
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
                // StateFlow starts at false even when the old room is still visible.
                if (source === activeMeshSource) _isScanning.value = scanning
            }
        }

        scanWaveFx.triggerPulse(latestEyeOrigin)
        if (source is RealMeshSource) startTracking(source, RoomAccess.Start.NEW)
        else source.start()
    }

    private fun startTracking(source: RealMeshSource, kind: RoomAccess.Start) =
        roomAccess.tryStart(kind, _isSpaceLocked.value) {
            if (kind == RoomAccess.Start.RESUME) source.resumeScan() else source.start()
            source.isScanning.value
        }

    internal fun retryRoomScan() {
        val source = activeMeshSource as? RealMeshSource ?: return
        val kind = roomAccess.retryKind(_isSpaceLocked.value, _assembly.value != 0 ||
            _focus.value.active || permissionPanelOpen.value || _isScanning.value) ?: return
        // Never run the new-room path to recover a supplementary scan.
        if (kind == RoomAccess.Start.RESUME) resumeIncrementalScan()
        else {
            scanGuideTracker.reset()
            _scanGuideState.value = scanGuideTracker.buildState(paintEngine.areaStats.value, isScanning = true)
            startTracking(source, kind)
        }
    }

    /** Toggles realistic gaze-cone progressive scanning simulation on the emulator. */
    fun setGazeScanSimEnabled(enabled: Boolean) {
        if (_gazeScanSimEnabled.value == enabled) return
        if (enabled) {
            afterCanvasSaved {
                if (!canReplaceRoom(_meshSourceMode.value)) return@afterCanvasSaved
                _gazeScanSimEnabled.value = true
                rebuildRoom(_meshSourceMode.value)
            }
        } else {
            _gazeScanSimEnabled.value = false
            // Drain any remaining staged tiles smoothly onto the canvas
            val gen = scanGeneration.get()
            val remaining = gazeScanSimulator.drainAll()
            if (remaining.isNotEmpty()) {
                bgScope.launch {
                    for (tile in remaining) {
                        if (scanGeneration.get() != gen) break
                        val prepared = com.blankcanvas.spatial.core.paint.PaintableChunk(tile).also { it.roomZones; it.geometryFingerprint }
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
        }
    }

    /** Keep the scan visible while building the locked room. Do not accept input until the swap. */
    fun lockCurrentSpace() {
        // Virtual rooms lock only at the end of their ordered event stream.
        if (activeMeshSource is MockRoomMeshSource) return
        val depth=depthHint.value
        if (roomAccess.failedStart.value == RoomAccess.Start.NEW) return
        if (depth.needsRetake) {
            showWelcomeToast("取景已满 · 点「重新取景」，再向一侧移动")
            return
        }
        if(depth.enabled && !depth.ready) {
            showWelcomeToast(if(depth.unavailable) "深度暂不可用 · 请点「切换快速扫描」" else "房间还需更多视角 · 缓慢侧移")
            return
        }
        lockPreparedRoom()
    }

    private val pcStatus = MutableStateFlow<PcNotice?>(null)
    internal val pcPending = pcStatus.asStateFlow()
    @Volatile private var preferLocal = false

    fun lockSpaceOnPc() {
        val hint = depthHint.value
        if (!canUseDepth || !hint.enabled || hint.mode != DetailMode.WALK || !hint.ready || _focus.value.active) {
            showWelcomeToast("请先开启行走精扫，向两侧移动并采集更多视角")
            return
        }
        lockPreparedRoom(usePc = true)
    }

    fun cancelPcWait() {
        if (pcStatus.value != null) preferLocal = true
    }

    private fun lockPreparedRoom(usePc: Boolean = false) {
        if (_focus.value.active || _isSpaceLocked.value || _assembly.value != 0) return
        val source = activeMeshSource ?: return
        if (paintEngine.areaStats.value.chunkCount == 0 &&
            !(source is MockRoomMeshSource && pendingRenderQueue.any { it.generation == scanGeneration.get() })) {
            _statusBanner.value = "等待扫描到可绘制表面"
            return
        }
        val lockStart = java.lang.System.nanoTime()
        cancelStyleJobs()
        val authored = source is MockRoomMeshSource && _meshSourceMode.value == MeshSourceMode.ATELIER
        _assembly.value = if (authored) 20 else 1
        val hint=depthHint.value
        val requestedDepth=hint.enabled
        val clickedAt=java.lang.System.currentTimeMillis()
        val stereoJob=beginStereoRun()
        skipFusion=false
        inspectingObjects.value = false
        preferLocal=false
        pcStatus.value = if (usePc) PcNotice.preparing("准备深度与位姿 · 不传彩色照片") else null
        var pcApplied = false
        var pcIssue = PcRebuild.Issue.PREPARE
        var proposal: WalkObjects.Batch? = null
        var objectReport: WalkReview.Report? = null
        val depthFrames=depthCapture.finish(forSolve=true)
        roomAccess.resetSource()
        source.lockSpace()
        val refine = (source as? RealMeshSource)?.finalizer(requestedDepth)?.takeUnless { _gazeScanSimEnabled.value }
        var record=""
        var receipt:ScanReceipt?=null
        val sourceStopped = java.lang.System.nanoTime()
        scanGuideTracker.markLocked()
        pendingCollisionAttach = false
        val currentGen = scanGeneration.get()
        while (true) {
            val job = pendingRenderQueue.poll() ?: break
            if (job.generation == currentGen && !removedSourceChunkIds.contains(job.chunk.data.sourceGroupId)) {
                paintEngine.upsertPreparedChunk(job.chunk)
            }
        }
        scanGeneration.incrementAndGet()
        pendingRenderQueue.clear()
        roomBuild = mainScope.launch(Dispatchers.Main) {
            var standby:PcStandby?=null
            try {
                if (refine != null) {
                    val preview = paintEngine.snapshotChunks().associateBy { it.id }
                    val (geometry, outcome, prepared) = withContext(Dispatchers.Default) {
                        val pcFolder = if (usePc) PcStandby.folder { appContext?.getExternalFilesDir(null) } else null
                        if (usePc && pcFolder == null && activeMeshSource === source) pcStatus.value = null
                        if(pcFolder!=null && !preferLocal && !skipFusion)
                            standby=PcStandby.claim(pcFolder,clickedAt)
                        val frozen = refine()
                        val native = frozen.room
                        var fusionFrames = depthFrames
                        fusing.value=requestedDepth
                        val pcOutcome = if (pcFolder != null && !preferLocal && !skipFusion) run pc@{
                            val begin = android.os.SystemClock.elapsedRealtime()
                            try {
                                val folder = pcFolder
                                val plan = com.blankcanvas.spatial.core.scan.PcRebuild.plan(
                                    native, frozen.veto, depthFrames, frozen.excluded)
                                val ai = hint.stereo && frozen.allowPair && hint.mode == DetailMode.WALK
                                if (ai && !preferLocal && !skipFusion && plan.frames.any { it.rgb?.released == false }) {
                                    if (activeMeshSource === source) pcStatus.value = PcNotice.preparing("先在头显计算 AI 深度 · 照片不传出")
                                    fusionFrames = StereoSolve.prepare(appContext, plan.frames, plan.lens, false,
                                        begin, { stereoJob.skip || preferLocal || skipFusion || activeMeshSource !== source },
                                        { reportStereo(stereoJob,false,it) }) { percent ->
                                        if (stereoJob===stereoRun && !stereoJob.skip && activeMeshSource === source)
                                            pcStatus.value = PcNotice.preparing("头显 AI 双目 · $percent%")
                                    }
                                }
                                // Returning to device fusion while the model was open
                                // must not create a short-lived file for USB transfer.
                                if (preferLocal || skipFusion || activeMeshSource !== source) return@pc null
                                val task = plan.export(folder, if (fusionFrames === depthFrames) plan.frames else fusionFrames,
                                    stereoRequested = ai)
                                pcIssue = PcRebuild.Issue.TRANSFER
                                val waitStart = android.os.SystemClock.elapsedRealtime()
                                try {
                                    val armed = !preferLocal && !skipFusion && activeMeshSource===source && task.announce(standby)
                                    if (activeMeshSource === source) pcStatus.value = PcNotice.waiting(task.code, armed)
                                    while (!preferLocal && !skipFusion && !task.ready() &&
                                        android.os.SystemClock.elapsedRealtime() - waitStart < 240_000L) delay(400)
                                    if (preferLocal || skipFusion || !task.ready()) {
                                        pcIssue = if (preferLocal || skipFusion) PcRebuild.Issue.CANCELLED
                                            else PcRebuild.Issue.TIMED_OUT
                                        null
                                    } else {
                                        if (activeMeshSource === source) pcStatus.value = PcNotice.checking()
                                        pcIssue = PcRebuild.Issue.OTHER
                                        val result = task.apply()
                                        val ms = android.os.SystemClock.elapsedRealtime() - begin
                                        val summary = ScanReport.encode(result, hint, ms, frozen.allowPair) +
                                            " pcStereoViews=${task.stereoViews}"
                                        if (preferLocal || skipFusion) null else {
                                            ScanReport.record(appContext, summary)
                                            result.copy(durationMs = ms, summary = summary)
                                        }
                                    }
                                } finally { standby?.end(); task.clear() }
                            } catch (cancel: kotlinx.coroutines.CancellationException) {
                                throw cancel
                            } catch (refusal: PcRebuild.Refused) {
                                pcIssue = refusal.issue
                                Log.w("StudioHealth","pcCheck retained=${refusal.retained} incoming=${refusal.incoming}")
                                null
                            } catch (_: java.io.IOException) {
                                pcIssue = PcRebuild.Issue.TRANSFER
                                null
                            } catch (_: IllegalArgumentException) {
                                if (pcIssue != PcRebuild.Issue.PREPARE) pcIssue = PcRebuild.Issue.FILE
                                null
                            } catch (_: Exception) {
                                // Keep exception text, paths and transfer identifiers private.
                                null
                            }
                        } else null
                        pcApplied = pcOutcome != null
                        if (usePc && !pcApplied) {
                            if (preferLocal || skipFusion) pcIssue = PcRebuild.Issue.CANCELLED
                            Log.w("StudioHealth", "pcFallback reason=${pcIssue.name}")
                        }
                        standby?.end()
                        standby=null
                        if (activeMeshSource === source) pcStatus.value = null
                        val outcome=pcOutcome ?: ScanSession.solve(if(hint.enabled || contourTrial) appContext else null,native,frozen.veto,
                            hint,fusionFrames,frozen.allowPair,false,frozen.excluded,{ skipFusion },
                            skipStereo={stereoJob.skip || usePc && preferLocal},
                            feedback={ reportStereo(stereoJob,false,it) }) {
                            _assembly.value=1+it*53/100
                        }
                        if (hint.enabled && hint.mode == DetailMode.WALK && frozen.allowPair &&
                            !skipFusion && !outcome.failed && !outcome.overBudget) {
                            val job = kotlinx.coroutines.currentCoroutineContext()[Job]
                            val review = WalkReview()
                            if (activeMeshSource === source) inspectingObjects.value = true
                            proposal = try {
                                WalkObjects.prepare(native, outcome.room, frozen.veto, fusionFrames, frozen.excluded, review) {
                                    skipFusion || job?.isActive == false
                                }
                            } catch (cancel: kotlinx.coroutines.CancellationException) {
                                throw cancel
                            } catch (ex: Exception) {
                                Log.w("StudioHealth", "walkObjectsSkipped=${ex.javaClass.simpleName}")
                                null
                            }
                            objectReport = review.snapshot()
                            Log.i("StudioHealth", "walkObjectProposals=${proposal?.count ?: 0} ${objectReport?.counts}")
                        }
                        if (activeMeshSource === source) {
                            fusing.value=false
                            inspectingObjects.value = false
                        }
                        Triple(frozen to source.preparePins(outcome.room), outcome, outcome.room.map { mesh ->
                            preview[mesh.id]?.takeIf { it.sourceObservation.get() === mesh }
                                ?: com.blankcanvas.spatial.core.paint.PaintableChunk(mesh).also {
                                    it.roomZones
                                    it.geometryFingerprint
                                }
                        })
                    }
                    if (activeMeshSource !== source) return@launch
                    if (prepared.isEmpty()) {
                        // All previously visible surfaces were retracted, for example a person.
                        showWelcomeToast("有效表面不足 · 请缓慢环顾后重新锁定")
                        startMeshSource(_meshSourceMode.value)
                        return@launch
                    }
                    // LayoutWatch must compare the SDK's original vertex order on later scans.
                    // Newly reconstructed vertices exist only on the drawing mesh.
                    source.acceptLock(geometry.first.room,geometry.second,geometry.first.veto,geometry.first.excluded)
                    val summary = ScanReceipt.from(outcome,outcome.durationMs,
                        computer=pcApplied, fallback=usePc && !pcApplied)
                    val scan = summary.copy(
                        tip = if (usePc && !pcApplied) pcIssue.hint else summary.tip,
                        replacements = hint.stats.replaced, refusedAtCapacity = hint.stats.capacityRejected,
                    )
                    lastDepthResult = when {
                        usePc && !pcApplied -> scan.title + " · " + pcIssue.hint
                        scan.verifyAlignment -> scan.title + " · 请侧看桌边检查重影"
                        pcApplied -> "电脑重建 · " + outcome.description()
                        usePc && !skipFusion -> scan.title + " · " + outcome.description()
                        else -> outcome.description()
                    }
                    record=outcome.summary
                    receipt = scan.copy(objectHint = objectReport?.reason?.hint.orEmpty())
                    if (requestedDepth) Log.i("StudioHealth","depthLock views=${outcome.views} " +
                        "aligned=${outcome.aligned} faces=${outcome.rawFaces} added=${outcome.added} pairFaces=${outcome.patch?.triangleCount ?: 0}")
                    paintEngine.commitScan(prepared)
                    cachedAimSurfaceHit = null
                    lastAimRayOrigin = Vec3f(Float.NaN, 0f, 0f)
                    removedSourceChunkIds.clear()
                }
                if (source is RealMeshSource && !simulatedHardware && !_gazeScanSimEnabled.value) {
                    val frozen=paintEngine.snapshotChunks().toList()
                    val connections=withContext(Dispatchers.Default) {
                        com.blankcanvas.spatial.core.paint.FillTopology.measuredRoom(frozen)
                    }
                    if (activeMeshSource !== source) return@launch
                    paintEngine.useMeasuredConnections(connections)
                }
                renderer.setScanningPreviewActive(false)
                // Avoid overlapping GPU buffers on small devices. During this handoff the
                // user sees passthrough and progress until the complete room is ready.
                if (constrainedMemory) renderer.retirePreviewBeforeBake()
                val bakeStart = java.lang.System.nanoTime()
                val ready = renderer.bakeLockedRoomBatch(paintEngine.snapshotChunks(),isSpatialEmulator) {
                    _assembly.value = when {
                        requestedDepth -> 54 + it * 46 / 100
                        authored -> 20 + it * 80 / 100
                        else -> maxOf(1,it)
                    }
                }
                if (!ready) {
                    if (source is MockRoomMeshSource) {
                        showWelcomeToast("房间载入失败，请在空间页重新载入")
                    } else {
                        showWelcomeToast("空间组装失败 · 请重新扫描")
                        resumeIncrementalScan()
                    }
                    return@launch
                }
                identifyRoom()
                lastScan.value=receipt
                pendingBatch = if (skipFusion) null else proposal
                if ((hint.enabled || contourTrial) && record.isNotBlank()) {
                    val review = objectReport
                    bgScope.launch { ScanReport.record(appContext, record, true, review) }
                }
                _isSpaceLocked.value = true
                boards.show(true)
                tour.event(Lesson.LOCK)
                refreshMobile()
                val baked = java.lang.System.nanoTime()
                Log.i("BlankCanvasPerf", "lock stopUs=${(sourceStopped-lockStart)/1000} drainUs=${(bakeStart-sourceStopped)/1000} stagedUs=${(baked-bakeStart)/1000}")
                worldAtmosphereFx.setStyle(_worldVisualStyle.value, enabled = true)
                paintGun.setVisible(true)
                scanWaveFx.triggerLockCompleteWave(latestEyeOrigin)
                soundManager.accent(SpatialSoundManager.SoundEffect.LOCK)
                _scanGuideState.value = scanGuideTracker.buildState(paintEngine.areaStats.value, isScanning = false)
                if ((source as? RealMeshSource)?.layoutChangeSeen == true)
                    showWelcomeToast("摆放可能变化 · 已保留原画，可在空间页更新摆放", 5200)
                else showWelcomeToast(when {
                    _pendingObjects.value > 0 -> "发现 ${_pendingObjects.value} 处桌面物件 · 可先看青色预览"
                    requestedDepth && lastDepthResult.isNotBlank() -> lastDepthResult
                    simulatedHardware -> "房间已就绪 · 扣动扳机开始绘画"
                    handSession.ready -> "比八持枪 · 压下拇指开火，抬起停火"
                    handsAllowed.value -> "可用手柄绘画 · 手势状态见空间页"
                    else -> "扣动扳机绘画 · 徒手请点「开启手势」"
                }, 3600)
                if (!spatialPalette3D.ready) paletteWarmup.schedule(constrainedMemory) warm@{
                    if (activeMeshSource !== source || !_isSpaceLocked.value ||
                        _appMode.value != AppMode.CREATIVE || spatialPalette3D.ready ||
                        paletteRequested || _isPalette3DVisible.value || paletteBuild?.isActive == true) return@warm
                    if (constrainedMemory && (!studioActive || tour.overlay || permissionPanelOpen.value ||
                        _focus.value.active || _assembly.value != 0 || editor.active || strokeModifiedThisChain ||
                        !PaletteWarmup.allowed(appContext))) return@warm
                    preparePalette()
                }
            } finally {
                StereoSolve.erase(depthFrames)
                standby?.end()
                if (stereoRun===stereoJob) clearStereoRun()
                if (source === activeMeshSource) {
                    pcStatus.value = null
                    fusing.value=false
                    inspectingObjects.value = false
                    _assembly.value=0
                }
            }
        }
    }

    /** Resumes scanning to fill in missed corners while preserving existing white models & paint. */
    fun resumeIncrementalScan() {
        if(_focus.value.active) return
        if (activeMeshSource is MockRoomMeshSource) {
            showWelcomeToast("虚拟房间无需补扫")
            return
        }
        afterCanvasSaved { resumeSavedRoom() }
    }

    private fun resumeSavedRoom() {
        val source = activeMeshSource ?: return
        // Do not dismantle a usable canvas unless a tracker actually started.
        if (source is RealMeshSource && !startTracking(source, RoomAccess.Start.RESUME)) {
            if (_isSpaceLocked.value) {
                closeToolboxWindow()
                showWelcomeToast(if (hasSpatialDataPermission) "补扫未启动 · 已保留原画，可在空间页重试"
                    else "请先在空间页允许真机扫描，当前画布已保留")
            }
            return
        }
        pendingBatch = null
        motion.reset()
        cancelStyleJobs()
        closeExhibition()
        checkpoint()
        _isSpaceLocked.value = false
        boards.show(false)
        resetMobile()
        editor.cancel()
        changeTools(tools.value.copy(constrain=false,mirror=false))
        setSpatialPalette3DVisible(false)
        worldAtmosphereFx.setStyle(_worldVisualStyle.value, enabled = false)
        scanGuideTracker.markResumed()
        renderer.setScanningPreviewActive(true)
        paintGun.setVisible(false)
        _windowCommands.tryEmit(SpatialWindowCommand.CloseToolboxWindow)
        scanWaveFx.triggerPulse(latestEyeOrigin)
        if (source !is RealMeshSource) source.resumeScan()
        _scanGuideState.value = scanGuideTracker.buildState(paintEngine.areaStats.value, isScanning = true)
    }

    internal fun showWelcomeToast(message: String, durationMs: Long = 4500L) {
        welcomeToastJob?.cancel()
        _welcomeToastText.value = message
        welcomeToastJob = mainScope.launch {
            delay(durationMs)
            _welcomeToastText.value = null
        }
    }

    /** Rebuild changed geometry only after the current edit has been safely saved. */
    fun refreshMovedFurniture() {
        if (!_isSpaceLocked.value || _appMode.value != AppMode.CREATIVE || _assembly.value != 0 ||
            activeMeshSource !is RealMeshSource || library.busy.value) return
        checkpoint()
        val before = _timelineState.value
        val original = activeMeshSource
        val generation = scanGeneration.get()
        fun rebuild() {
            if (original !== activeMeshSource || generation != scanGeneration.get() ||
                before !== _timelineState.value || !_isSpaceLocked.value || _appMode.value != AppMode.CREATIVE ||
                strokeModifiedThisChain || editor.active || _assembly.value != 0 || viewer.open) {
                showWelcomeToast("画布已变化，保留当前画面，请再次确认")
                return
            }
            fullRescanSpace()
        }
        if (surfaceCanvas.buffer.activeTriangleCount == 0 && boards.items.value.isEmpty() &&
            paintEngine.exportBaseCoat().isEmpty()) rebuild()
        else if (!saveCurrentSnapshot(onSaved = ::rebuild)) showWelcomeToast("未能保存，已保留原房间")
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
        if(_focus.value.active || _diorama.value) return
        if(mode!=AppMode.CREATIVE) {
            motion.setContours(false)
            closeContext()
        }
        if (mode==AppMode.BATTLE) {
            if (tour.state.value.lesson != null) tour.leave()
            closeExhibition()
        }
        if (_appMode.value == mode) return
        boards.show(mode==AppMode.CREATIVE && _isSpaceLocked.value)
        resetControllerState()
        if (_appMode.value == AppMode.CREATIVE) checkpoint()
        editor.cancel()
        clearActiveSpatialPointerHold()
        setSpatialPalette3DVisible(false)
        _appMode.value = mode
        if (mode == AppMode.CREATIVE) {
            // Matches borrow the live canvas. Never alter the creative branch or its redo path.
            if (battleState.value.phase != BattlePhase.IDLE) {
                val state = _timelineState.value
                state.activeBranchHistory.getOrNull(state.currentIndexInBranch)?.let {
                    applyTimelineCommit(it, state, saveDraft = false)
                }
            }
            strokeModifiedThisChain = false
            battleStateMachine.stopBattle()
            leaveRoom()
            clearArena()
            _semanticFillEnabled.value = wasFilling
            _statusBanner.value = "自由涂鸦模式 · 任意喷涂或开启语义一键填色"
        } else {
            wasFilling = _semanticFillEnabled.value
            _semanticFillEnabled.value = false
            _statusBanner.value = "选择玩法和时长"
        }
        syncGunColor()
    }

    private val eraserTool = EraserTool()
    private var firstRub = false

    private fun bombDelay() = _brushType.value == BrushType.BOMB &&
        currentActivePaintOwner() != PaintOwner.UNPAINTED

    internal fun toggleEraser() {
        val current = _selectedColor.value
        selectColor(if (current.isEraser) BlankCanvasPalette.drawingInk(current, _recentColors.value)
            else BlankCanvasPalette.eraserSwatch)
    }

    fun selectColor(swatch: PaletteColor) {
        if (swatch.isEraser != _selectedColor.value.isEraser) {
            // Seal the previous gesture before changing owner. In particular, a tap on
            // the eraser must never inherit the previous whole-object fill operation.
            notifyUiInteraction()
            if (editor.active || strokeModifiedThisChain) breakFineStrokeChain()
            setSemanticFillEnabled(false)
            if (swatch.isEraser && tools.value.tool != CanvasTool.BRUSH)
                changeTools(tools.value.copy(tool = CanvasTool.BRUSH))
            val size = _brushRadiusMeters.value
            val next = if (swatch.isEraser) eraserTool.enter(size) else eraserTool.leave(size)
            _brushRadiusMeters.value = next
            _brushSize.value = BrushSizeRange.nearestLegacySize(next)
            firstRub = swatch.isEraser
            _statusBanner.value = if (firstRub) "橡皮 · 第${tools.value.layer + 1}层" else "已切回画笔"
            if (!firstRub) showWelcomeToast("已回到画笔 · ${swatch.nameZh}", 1600L)
        }
        if (!swatch.isEraser && swatch.argb != _selectedColor.value.argb) tour.event(Lesson.COLOR)
        _selectedColor.value = swatch
        if (!swatch.isEraser) {
            recordRecentColor(swatch)
        }
        spatialPalette3D.setActiveColor(swatch)
        syncGunColor()
    }

    private val mobile = RoomMobile()
    private val ornament = RoomMobile()
    private var ornamentMount: MobileMount?=null
    private val ambience=com.blankcanvas.spatial.core.audio.RoomSoundscape()
    @Volatile private var soundActive=false
    internal val studioActive get() = soundActive
    fun onStudioActive(active:Boolean) {
        if (soundActive != active) {
            resetFrameWindow()
            matchClock.reset(java.lang.System.nanoTime())
            Log.i("StudioHealth","foreground=$active battle=${battleState.value.phase}")
        }
        soundActive=active
        if (!active) {
            library.cancelPendingAction()
            // A permission dialog or loss of focus can consume the matching hover exit.
            uiHover.clear()
            if (battleState.value.canPause) pauseMatch(true)
            depthPose=null
            clearFocusSeed()
            endHandGuns()
            if (wasTriggerHeld) {
                breakFineStrokeChain()
                suppressTriggerUntilRelease=true
            }
        }
        motion.foreground(active)
        soundManager.active = active
        if(!active) ambience.select(mainScope,null)
    }
    private var mobileBuild: Job? = null
    private var mobileMount: MobileMount? = null
    private val _showMobile = MutableStateFlow(true)
    val showMobile = _showMobile.asStateFlow()

    fun setShowMobile(value: Boolean) {
        _showMobile.value = value
        preferences()?.edit()?.putBoolean("showMobile",value)?.apply()
        if (value) refreshMobile() else {
            mobileBuild?.cancel()
            mobile.clear()
            ornament.clear()
        }
    }

    private fun resetMobile() {
        mobileBuild?.cancel()
        mobileMount = null
        ornamentMount = null
        mobile.clear()
        ornament.clear()
    }

    private fun refreshMobile() {
        mobileBuild?.cancel()
        mobile.clear()
        ornament.clear()
        val style = _worldVisualStyle.value
        if (!style.hasMobile || !_showMobile.value || !_isSpaceLocked.value) return
        val eye=latestEyeOrigin
        val forward=latestEyeForward
        val ceiling=mobileMount
        val shelf=ornamentMount
        val light=economy
        mobileBuild = mainScope.launch {
            for (hanging in listOf(true,false)) {
                if(!hanging) delay(90)
                val (placement,geometry)=withContext(Dispatchers.Default) {
                    val p=if(hanging) ceiling ?: MobileMount.locate(eye,forward) { o,dir,dist ->
                        paintEngine.raycast(o,dir,dist)?.distance
                    } else shelf ?: MobileMount.locateStand(eye,forward) {o,dir,dist ->
                        paintEngine.raycast(o,dir,dist)
                    }
                    p to p?.let {
                        val low=light || eye.distanceSquaredTo(it.center)>4.65f
                        if(hanging) MobileGeometry.build(style,it,low) else MobileGeometry.ornament(style,it,low)
                    }
                }
                if (!_isSpaceLocked.value || _worldVisualStyle.value != style || !_showMobile.value) return@launch
                if(placement==null || geometry==null) {
                    Log.i("RoomMobile","No clear support for hanging=$hanging")
                    continue
                }
                if(hanging) mobileMount=placement else ornamentMount=placement
                val art=if(hanging) mobile else ornament
                val start = java.lang.System.nanoTime()
                try {
                    art.install(renderer.rootEntity,placement,geometry)
                    Log.i("RoomMobile","style=$style triangles=${geometry.triangles} installUs=${(java.lang.System.nanoTime()-start)/1000} hanging=$hanging light=$light")
                } catch (e: Exception) {
                    art.clear()
                    Log.w("RoomMobile","Skipped optional scene mesh",e)
                }
            }
            if(mobileMount==null && ornamentMount==null) showWelcomeToast("未找到稳固的摆放位置，已保留主题材质",2000L)
        }
    }

    private var styleJob: Job? = null
    private var warmJob: Job? = null
    private var warmStyle: WorldVisualStyle? = null
    private var pendingStyle: WorldVisualStyle? = null
    private val _preparingTheme=MutableStateFlow<WorldVisualStyle?>(null)
    val preparingTheme=_preparingTheme.asStateFlow()

    fun primeStyle(style:WorldVisualStyle) {
        if(!_isSpaceLocked.value || style==_worldVisualStyle.value || pendingStyle!=null ||
            warmStyle==style || constrainedMemory || _appMode.value!=AppMode.CREATIVE) return
        warmJob?.cancel()
        warmStyle=style
        warmJob=mainScope.launch {
            delay(430)
            if(isToolboxMounted && pendingStyle==null && _isSpaceLocked.value) try {
                renderer.prepareStyle(style,economy,true)
            } catch(cancel:kotlinx.coroutines.CancellationException) { throw cancel }
            catch(e:Exception) { Log.w("BlankCanvasPerf","Optional style preparation skipped",e) }
        }
    }

    private fun cancelStyleJobs() {
        warmJob?.cancel()
        warmStyle=null
        styleJob?.cancel()
        pendingStyle=null
        _preparingTheme.value=null
    }
    fun selectWorldVisualStyle(style: WorldVisualStyle) = applyRoomStyle(style, saveChange = true)

    private fun applyRoomStyle(style: WorldVisualStyle, saveChange: Boolean, refreshQuality: Boolean = false) {
        notifyUiInteraction(260L)
        cancelStyleJobs()
        if (_worldVisualStyle.value == style && !refreshQuality) {
            _statusBanner.value = style.nameZh
            return
        }
        pendingStyle=style
        _preparingTheme.value=style
        styleJob = mainScope.launch {
            try {
            _statusBanner.value = "正在准备${style.nameZh}…"
            var requestedQuality: RenderLevel
            do {
                requestedQuality = controls.value.quality
                renderer.prepareStyle(style,economy)
                if(pendingStyle!=style) return@launch
            } while (requestedQuality != controls.value.quality)
            renderer.setWorldVisualStyle(style, paintEngine.snapshotChunks())
            _worldVisualStyle.value = style
            refreshMobile()
            if (saveChange) {
                _timelineState.value = timelineGraph.updateWorkspace(workSetup(),style.id)
                queueDraft()
            }
            worldAtmosphereFx.setStyle(style, enabled = _isSpaceLocked.value)
            soundManager.playAt(SpatialSoundManager.SoundEffect.POP, latestEyeOrigin + latestEyeForward * 0.9f, 0.55f)
            _statusBanner.value = "${style.nameZh} · 已保留笔迹"
            } catch(cancel:kotlinx.coroutines.CancellationException) { throw cancel }
            catch(e:Exception) {
                Log.w("BlankCanvasPerf","Cannot activate style $style",e)
                showWelcomeToast("主题准备失败，画面已保留",2500)
            } finally {
                if(pendingStyle==style) {
                    pendingStyle=null
                    _preparingTheme.value=null
                }
            }
        }
    }

    /** Toggles architectural outlines on stylized worlds (`PURE_WHITE_INK` always retains crisp ink lines). */
    fun setShowStyleOutlines(show: Boolean) {
        notifyUiInteraction(220L)
        if (_showStyleOutlines.value == show) return
        _showStyleOutlines.value = show
        renderer.setShowStyleOutlines(show)
        _statusBanner.value = if (show) "风格描边：已开启" else "风格描边：已关闭（纯净质感）"
    }

    /** A newer panel request must also disarm an unfinished palette upload.
     * The atlas may complete for the next use, but it no longer owns focus. */
    internal fun dismissPaletteForPanel() {
        if (paletteRequested || _isPalette3DVisible.value) setSpatialPalette3DVisible(false)
    }

    fun toggleSpatialPalette3D() {
        setSpatialPalette3DVisible(!(_isPalette3DVisible.value || paletteRequested))
    }

    fun setSpatialPalette3DVisible(show: Boolean) {
        if (show && (_diorama.value || motion.blocked)) return
        if(show) closeContext()
        if (show && viewer.open) return
        notifyUiInteraction(260L)
        val allowShow = show && _isSpaceLocked.value && _appMode.value == AppMode.CREATIVE
        paletteRequested = allowShow && !spatialPalette3D.ready
        if (paletteRequested) {
            paletteWarmup.cancel()
            preparePalette()
            return
        }
        _isPalette3DVisible.value = allowShow
        spatialPalette3D.setVisible(allowShow, latestEyeOrigin, latestEyeForward)
        if (allowShow) {
            closeToolboxWindow()
            spatialPalette3D.setActiveColor(_selectedColor.value)
            soundManager.playAt(SpatialSoundManager.SoundEffect.POP, latestEyeOrigin + latestEyeForward * 0.6f, 0.55f)
            _statusBanner.value = paletteInstructions()
        }
    }

    private fun paletteInstructions() = when {
        simulatedHardware -> "点按选色，盘外作画"
        _gunHoldSource.value == GunHoldSource.CONTROLLER_LEFT || _gunHoldSource.value == GunHoldSource.CONTROLLER_RIGHT ->
            "扳机选色 · 摇杆调盘"
        handsAllowed.value && handSession.ready -> "指枪或捏合选色"
        else -> "捏合选色 · 手势未开"
    }

    // System pointer events on a key can select pigment only. Never route
    // those pointers to the room on a headset, even when the tray closes.
    internal fun selectPaletteKey(index: Int) {
        if (isResultMounted || viewer.open || _diorama.value || motion.blocked ||
            !_isSpaceLocked.value || !_isPalette3DVisible.value || !soundActive ||
            java.lang.System.currentTimeMillis() < uiSuppressSprayUntilMs) return
        spatialPalette3D.pressKey(index)?.let(::applyPalette3DSelection)
    }

    private fun applyPalette3DSelection(selection: Palette3DSelection) {
        if (selection !is Palette3DSelection.Backing) pulse()
        notifyUiInteraction(280L)
        clearActiveSpatialPointerHold()
        when (selection) {
            Palette3DSelection.Backing -> return
            is Palette3DSelection.PickColor -> {
                selectColor(selection.swatch)
                splashFx.emitSplash(selection.worldPos, latestEyeForward * -1f, PaintColor.fromArgb(selection.swatch.argb), count = 8)
                soundManager.playAt(SpatialSoundManager.SoundEffect.POP, selection.worldPos, 0.65f)
                _statusBanner.value = "已选 ${selection.swatch.nameZh}"
            }
            is Palette3DSelection.ToggleEraser -> {
                toggleEraser()
                soundManager.playAt(SpatialSoundManager.SoundEffect.POP, selection.worldPos, 0.6f)
            }
            is Palette3DSelection.CycleTheme -> {
                splashFx.emitSplash(selection.worldPos, latestEyeForward * -1f, currentActivePaintColor(), count = 6)
                soundManager.playAt(SpatialSoundManager.SoundEffect.POP, selection.worldPos, 0.6f)
                _statusBanner.value = "色系  ${selection.themeNameZh}"
            }
            is Palette3DSelection.SetToneLevel -> {
                soundManager.playAt(SpatialSoundManager.SoundEffect.POP, selection.worldPos, 0.55f)
                _statusBanner.value = "色调  ${selection.toneLabelZh}"
            }
            is Palette3DSelection.DismissPalette -> {
                _isPalette3DVisible.value = false
                soundManager.playAt(SpatialSoundManager.SoundEffect.POP, selection.worldPos, 0.45f)
                _statusBanner.value = "已收起色盘"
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
        if (!_selectedColor.value.isEraser) {
            _statusBanner.value = when {
                !held -> "已松开临时橡皮"
                _semanticFillEnabled.value -> "请先退出填色"
                else -> "握住侧键，扣扳机擦"
            }
            if (held) showWelcomeToast(if (_semanticFillEnabled.value) "临时橡皮只擦笔迹 · 请先退出填色"
                else "按住扳机拖过笔迹 · 松开握持键恢复画笔", 3000L)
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

    internal val toolboxShown=MutableStateFlow(false)
    fun setToolboxMounted(mounted: Boolean) {
        if (mounted != isToolboxMounted) {
            // The dock moves when the window mounts. Its old hit area no longer exists.
            setUiSurfaceHovered("hud_bottom_dock", false)
            setUiSurfaceHovered("studio_rail", false)
            objectCursor.clear()
        }
        toolboxShown.value=mounted
        isToolboxMounted = mounted
        if (mounted && battleState.value.canPause) pauseMatch(true)
        if (!mounted) {
            setUiSurfaceHovered("toolbox_window", false)
            returnFromMatchSetup()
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
    fun setUiSurfaceHovered(
        surfaceId: String, hovered: Boolean, pointer: Long? = null, passiveMoveAt: Long? = null,
    ) {
        uiHover.update(surfaceId, hovered, java.lang.System.currentTimeMillis(), pointer, passiveMoveAt)
    }

    internal fun pressUiSurface(surfaceId: String, pointer: Long? = null, initial: Boolean = false) {
        uiHover.press(surfaceId, java.lang.System.currentTimeMillis(), pointer, initial)
    }

    internal fun releaseUiSurface(
        surfaceId: String, stillPressed: Boolean = false, pointer: Long? = null, uptime: Long = 0L,
    ) {
        // Publish the guard before another frame can see the press end.
        notifyUiInteraction(260L)
        uiHover.release(surfaceId, isSpatialEmulator, stillPressed, pointer, uptime)
    }

    internal val releasedDockPointer get() = uiHover.releasedDockPointer

    internal fun observeDockDeparture(pointer: Long?, uptime: Long, above: Boolean) {
        val eligible = studioActive && !simulatedHardware && _isSpaceLocked.value &&
            _appMode.value == AppMode.CREATIVE && !_controls.value.hideDock && !_diorama.value &&
            !isToolboxMounted && !isResultMounted && !_isPalette3DVisible.value && !motion.blocked &&
            !_focus.value.active && _assembly.value == 0 && !permissionPanelOpen.value &&
            !contextArmed.value && contextHit.value == null && !_semanticFillEnabled.value &&
            tools.value.tool == CanvasTool.BRUSH && boards.task.value == null &&
            !viewer.open && !tour.overlay && !console.value && !wheelOpen.value
        uiHover.observeDeparture(pointer.takeIf { eligible }, uptime, above) { notifyUiInteraction(260L) }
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
        mainTrigger.suppress()
        otherTrigger.suppress()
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
        if (wantsObjectCursor()) rememberObjectCursor(hitPos)
        activeSpatialPointerTarget = targetEntity
        lastSpatialPointerMs = nowMs
        lastSpatialHoldSprayMs = nowMs
    }

    /** Mouse positions are on the enclosing picking mesh. Only the original room or an actual
     * sheet can receive paint; the picking proxy itself never becomes a drawing surface. */
    internal fun projectPointer(p:Vec3f):Vec3f? {
        if(!isSpatialEmulator) return p
        val o=latestEyeOrigin
        val v=p-o
        if(v.lengthSquared()<.0001f) return null
        val d=v.normalized()
        val room=paintEngine.raycast(o,d,12f)
        if(room!=null) return room.position
        return boardHit(o,d,12f)?.pos ?: p.takeIf { viewer.open || _isPalette3DVisible.value ||
            _appMode.value==AppMode.BATTLE || tools.value.space==PaintSpace.AIR }
    }

    internal fun wantsObjectCursor(): Boolean =
        isSpatialEmulator && (_semanticFillEnabled.value || contextArmed.value) &&
            _appMode.value == AppMode.CREATIVE && !viewer.open && !isToolboxMounted &&
            !isResultMounted && !_isPalette3DVisible.value && !console.value

    internal fun rememberObjectCursor(point: Vec3f) {
        objectCursor.remember(point, latestEyeOrigin, latestAimOrigin, latestAimDirection)
    }

    internal fun canReplayMotion(target: Entity?): Boolean =
        !motion.blocked && _appMode.value == AppMode.CREATIVE && _isSpaceLocked.value &&
            isSpatialPointerHeld && activeSpatialPointerTarget == target && !_semanticFillEnabled.value &&
            !viewer.open && !_isPalette3DVisible.value && !isUiPointerActive() && !isToolboxMounted &&
            !isResultMounted && tools.value.tool == CanvasTool.BRUSH && tools.value.space == PaintSpace.SURFACE &&
            editor.canReplayDrag(currentActivePaintOwner() == PaintOwner.UNPAINTED,_brushType.value)

    /** A coalesced move can bend between endpoints. Only paint measured points confirmed on the mesh. */
    internal fun replayMotion(point: Vec3f): Boolean {
        val owner = currentActivePaintOwner()
        val erase = owner == PaintOwner.UNPAINTED
        if (!editor.canReplayDrag(erase,_brushType.value)) return false
        val started = java.lang.System.nanoTime()
        val eye = latestEyeOrigin
        if (!InputGuardLogic.acceptsReleaseSample(activeSpatialPointerHitPos, point, eye)) return false
        val origin = InputGuardLogic.pointerOrigin(isSpatialEmulator,
            _gunHoldSource.value == GunHoldSource.HMD_ASSIST, eye, latestAimOrigin)
        val delta = point - origin
        val distance = delta.length()
        if (distance !in .04f..12f) return false
        val direction = delta * (1f/distance)
        val hit = paintEngine.raycast(origin, direction, maxDistance = distance + .12f)
        if (hit == null || hit.position.distanceSquaredTo(point) > .12f*.12f ||
            (erase && blockedByContour(origin,direction))) {
            if (erase) editor.missSurface()
            return false
        }
        if(drawBoard(origin,direction,hit)) return true
        applyFinePaintStroke(hit.chunkId, hit.position, hit.normal, hit.semanticCategory,
            origin, direction, currentActivePaintColor(), owner, historical = true)
        activeSpatialPointerHitPos = hit.position
        costs.note(FrameCosts.Stage.HISTORY, java.lang.System.nanoTime() - started)
        return true
    }

    internal fun finishMotionBatch() {
        // A stationary UP can be discarded by the endpoint filter.
        paintEngine.syncFineSurfaceCoverage(surfaceCanvas.buffer)
        syncUndoAndUsageState()
    }

    /** Complete a real drag at the release coordinate without firing a second tap or match event. */
    internal fun samplePointerRelease(hit: Vec3f, target: Entity?) {
        if (_appMode.value != AppMode.CREATIVE || !_isSpaceLocked.value || !isSpatialPointerHeld ||
            _semanticFillEnabled.value || viewer.open || _isPalette3DVisible.value || isUiPointerActive()) return
        if (!editor.dragging) return
        if (tools.value.tool == CanvasTool.BRUSH &&
            !editor.canReplayDrag(currentActivePaintOwner() == PaintOwner.UNPAINTED,_brushType.value)) return
        if (!InputGuardLogic.acceptsReleaseSample(activeSpatialPointerHitPos, hit, latestEyeOrigin)) return
        markSpatialPointerConsumed()
        handleSurfaceInteraction(hitPosition = hit, targetEntity = target)
    }

    fun clearActiveSpatialPointerHold() {
        isSpatialPointerHeld = false
        activeSpatialPointerHitPos = null
        activeSpatialPointerTarget = null
    }

    fun isUiPointerActive(nowMs: Long = java.lang.System.currentTimeMillis()): Boolean =
        nowMs < uiSuppressSprayUntilMs || uiHover.blocks(isSpatialEmulator, nowMs)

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
        if (_diorama.value || motion.blocked) return false
        if (tour.overlay) return false
        if (_appMode.value != AppMode.CREATIVE || !_isSpaceLocked.value) return false
        notifyUiInteraction(280L)
        if (strokeModifiedThisChain) {
            breakFineStrokeChain()
        }
        val (targetCommit, nextTimeline) = timelineGraph.stepBack()
        if (targetCommit != null) {
            applyTimelineCommit(targetCommit, nextTimeline)
            soundManager.accent(SpatialSoundManager.SoundEffect.UNDO)
            tour.event(Lesson.UNDO)
            _statusBanner.value = if (targetCommit.id == 0) "已撤销至空白画布" else "撤销至 #${targetCommit.id}"
            return true
        }
        return false
    }

    /** Steps 1 commit forward along the active creative timeline branch (Redo). */
    fun redoLastStroke(): Boolean {
        if (_diorama.value || motion.blocked) return false
        if (tour.overlay) return false
        if (_appMode.value != AppMode.CREATIVE || !_isSpaceLocked.value) return false
        notifyUiInteraction(280L)
        val (targetCommit, nextTimeline) = timelineGraph.stepForward()
        if (targetCommit != null) {
            applyTimelineCommit(targetCommit, nextTimeline)
            soundManager.accent(SpatialSoundManager.SoundEffect.REDO)
            tour.event(Lesson.REDO)
            _statusBanner.value = "重做至 #${targetCommit.id}"
            return true
        }
        return false
    }

    /** Jumps instantaneously to any historical commit on the timeline scrubber. */
    fun checkoutTimelineCommit(commitId: Int) {
        notifyUiInteraction(260L)
        if (strokeModifiedThisChain) breakFineStrokeChain()
        val (commit, nextTimeline) = timelineGraph.checkoutCommit(commitId)
        if (commit != null) {
            applyTimelineCommit(commit, nextTimeline)
            soundManager.playAt(SpatialSoundManager.SoundEffect.POP, latestEyeOrigin + latestEyeForward * 0.8f, 0.45f)
            _statusBanner.value = "已定位到 #${commit.id}"
        }
    }

    /** Explicitly forks a new Git-style creative branch from the current canvas commit. */
    fun createTimelineBranch(customNameZh: String? = null) {
        notifyUiInteraction(260L)
        if (strokeModifiedThisChain) breakFineStrokeChain()
        val accent = _selectedColor.value.takeIf { !it.isEraser }?.argb
        val (branch, nextTimeline) = try {
            timelineGraph.createBranchFromCurrent(customNameZh, accent)
        } catch (error: com.blankcanvas.spatial.core.paint.BranchLimitReachedException) {
            _statusBanner.value = error.message ?: "分支数量已达上限"
            return
        }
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
        saveDraft: Boolean = true,
    ) {
        paintEngine.restoreTimelineCommit(commit, surfaceCanvas.buffer)
        val swapped=workSession!=commit.setup.session
        workSession=commit.setup.session
        workFamily=commit.setup.family.ifBlank { WorkLibrary.freshId() }
        editor.restored(setup=commit.setup,resetTools=swapped)
        if(swapped) {
            _semanticFillEnabled.value=false
            restoreBrush(commit.setup)
        }
        boards.restore(commit.setup.boards)
        _layerNames.value = commit.setup.names
        if (saveDraft) {
            val target = WorldVisualStyle.entries.firstOrNull { it.id == commit.style }
            if (target != null) applyRoomStyle(target,saveChange=false)
        }
        surfaceCanvas.syncIfDirty()
        renderer.syncDirtyChunks(paintEngine.snapshotChunks())
        _timelineState.value = nextTimeline
        syncUndoAndUsageState()
        if (saveDraft) queueDraft()
    }

    private fun resetCreativeTimeline() {
        strokeModifiedThisChain = false
        _timelineState.value = timelineGraph.reset()
        syncUndoAndUsageState()
    }

    private var warnedCapacity = false
    private fun syncUndoAndUsageState() {
        val timeline = _timelineState.value
        _canUndo.value = timeline.canUndo || strokeModifiedThisChain
        _canRedo.value = timeline.canRedo
        val usage = surfaceCanvas.buffer.usagePercent
        _canvasUsagePercent.value = usage
        if (_appMode.value == AppMode.CREATIVE) {
            if (usage < 80) warnedCapacity = false
            if (!warnedCapacity && usage >= 85) {
                warnedCapacity = true
                showWelcomeToast("画布已用 85% · 请先保存，写满会停止落笔")
            }
        }
    }

    fun selectBrushSize(size: BrushSize) {
        _brushSize.value = size
        if (_brushRadiusMeters.value != BrushSizeRange.clamp(size.fineStrokeRadiusMeters)) tour.event(Lesson.WIDTH)
        _brushRadiusMeters.value = BrushSizeRange.clamp(size.fineStrokeRadiusMeters)
    }

    /** Continuously adjusts the fine surface brush radius (`0.4cm..12.0cm`). */
    fun setBrushRadiusMeters(radiusMeters: Float) {
        val clamped = BrushSizeRange.clamp(radiusMeters)
        if (_brushRadiusMeters.value != clamped) tour.event(Lesson.WIDTH)
        _brushRadiusMeters.value = clamped
        _brushSize.value = BrushSizeRange.nearestLegacySize(clamped)
    }

    fun selectBrushType(type: BrushType) {
        if (tools.value.tool != CanvasTool.BRUSH) chooseTool(CanvasTool.BRUSH)
        _brushType.value = type
    }

    fun setSemanticFillEnabled(enabled: Boolean) {
        if (enabled) changeTools(tools.value.copy(tool=CanvasTool.BRUSH,space=PaintSpace.SURFACE,mirror=false,constrain=false,coat=SurfaceFinish.FLAT))
        objectCursor.clear()
        _semanticFillEnabled.value = enabled
        if (!enabled) pointedPart.value = null
        if (enabled) {
            val scope = if (wholeObjectFill.value) "整件" else "部件"
            val action = if (_selectedColor.value.isEraser) "擦底色" else "填色"
            _statusBanner.value = "$scope$action，点高亮处"
        }
    }

    fun setAudioMuted(muted: Boolean) {
        _isAudioMuted.value = muted
        soundManager.isMuted = muted
        preferences()?.edit()?.putBoolean("audioMuted", muted)?.apply()
        if(muted) ambience.select(mainScope,null)
    }

    fun setCanvasOpacityMode(mode: CanvasOpacityMode) {
        _canvasOpacityMode.value = mode
        renderer.setCanvasOpacityMode(mode)
        surfaceCanvas.setCanvasOpacityMode(mode)
        boards.opacity(mode.alpha)
        _statusBanner.value = "已切换 · ${mode.shortLabelZh}"
    }

    fun cycleCanvasOpacityMode() {
        val entries = CanvasOpacityMode.entries
        val next = entries[(_canvasOpacityMode.value.ordinal + 1) % entries.size]
        setCanvasOpacityMode(next)
    }

    internal val room by lazy {
        DuoRoom(mainScope,::beginPaired,::applyPause,battleStateMachine::peer,::peerLost,align=battleStateMachine::align)
    }

    fun hostDuo(partnership: Partnership) {
        val state=battleState.value
        if (_diorama.value || !_isSpaceLocked.value || state.phase==BattlePhase.ACTIVE) return
        val palette=BlankCanvasPalette.teamPresets.indexOfFirst {it.id==state.teamPreset.id}.coerceAtLeast(0)
        room.host(DuoSetup(state.options.kind,partnership,state.totalDurationSeconds.toInt(),
            state.difficulty,state.spiritCount,palette))
    }

    fun leaveRoom() {
        room.close()
        val s=battleState.value
        if (s.phase!=BattlePhase.ACTIVE && s.paired) chooseRules(s.options.kind,s.totalDurationSeconds.toInt())
    }

    private fun beginPaired(setup: DuoSetup) {
        if (!_isSpaceLocked.value || _appMode.value!=AppMode.BATTLE ||
            setup.palette !in BlankCanvasPalette.teamPresets.indices) {
            leaveRoom()
            return
        }
        chooseRules(setup.kind,setup.duration,setup.style)
        setBattleDifficulty(setup.difficulty)
        setSpiritCount(setup.count)
        setTeamPreset(BlankCanvasPalette.teamPresets[setup.palette])
        startTerritoryBattle()
    }

    private fun peerLost() {
        pendingBattleStart?.cancel()
        if (_appMode.value==AppMode.BATTLE) {
            setAppMode(AppMode.CREATIVE)
            showWelcomeToast("双人连接中断 · 本局未计入战绩，已恢复画布",3200)
        }
    }

    fun rematch() {
        if (room.state.value.connected) {
            closeResultWindow()
            openToolboxWindow()
            return
        }
        val prior=battleState.value.lastResult
        if (prior!=null) {
            val options=prior.options.copy(partnership=Partnership.SOLO,
                challenge=prior.options.challenge?.takeIf {it==DailyGoal.current().day})
            battleStateMachine.configure(options,if(options.practice) 90 else prior.duration)
            setBattleDifficulty(prior.difficulty)
            setSpiritCount(prior.spiritCount)
            BlankCanvasPalette.teamPresets.firstOrNull {it.id==prior.teamId}?.let(::setTeamPreset)
        }
        startTerritoryBattle()
    }

    private val territory=TerritoryMap()
    private val pace=SpiritPace()
    internal val matchEffects by lazy { MatchEffects() }
    internal val heat=MutableStateFlow<MapFrame?>(null)
    internal val review=MutableStateFlow(MatchReview.EMPTY)
    private val notes=ArrayDeque<AimSample>()
    private var matchBest:Int?=null

    fun setAdaptive(value:Boolean) {
        val s=battleState.value
        if(s.paired || s.precision || s.phase==BattlePhase.ACTIVE) return
        battleStateMachine.configure(s.options.copy(adaptive=value,challenge=null),s.totalDurationSeconds.toInt())
    }
    fun practice() {
        if(battleState.value.phase==BattlePhase.ACTIVE || room.state.value.open) return
        battleStateMachine.configure(RoundOptions(MatchKind.PRECISION,practice=true),90)
        startTerritoryBattle()
    }

    private val matchClock = com.blankcanvas.spatial.core.battle.MatchClock()

    private fun applyPause(value: Boolean) {
        if (value != battleState.value.paused) matchClock.reset(java.lang.System.nanoTime())
        battleStateMachine.pause(value)
        clearActiveSpatialPointerHold()
        course.release()
        notifyUiInteraction(250)
    }

    internal val targetArt by lazy { TargetArt() }
    private val course = TargetCourse()
    private val tactics = TerritoryTactics()
    private var lastPaintTime = -1f
    private val _book = MutableStateFlow(MatchBook())
    val book = _book.asStateFlow()
    private var wasFilling = false

    fun chooseRules(kind: MatchKind, seconds: Int, partnership: Partnership=Partnership.SOLO) {
        val adapt=kind==MatchKind.TERRITORY && partnership==Partnership.SOLO && battleState.value.options.adaptive
        battleStateMachine.configure(RoundOptions(kind,partnership,adaptive=adapt),seconds)
    }

    fun dailyMatch() {
        if (battleState.value.phase==BattlePhase.ACTIVE) return
        val goal = DailyGoal.current()
        battleStateMachine.configure(RoundOptions(goal.kind,challenge=goal.day),90)
        setBattleDifficulty(BattleDifficulty.STANDARD)
        setSpiritCount(1)
        startTerritoryBattle()
    }

    fun pauseMatch(pause: Boolean) {
        if (!pause && motion.interrupted.value != null) return
        if (battleState.value.phase!=BattlePhase.ACTIVE) return
        if (battleState.value.paired) room.setPaused(pause)
        else if (pause!=battleState.value.paused) applyPause(pause)
        if (!pause && !battleState.value.paused) closeToolboxWindow()
    }

    fun backgrounded() {
        library.cancelPendingAction()
        checkpoint()
        if (battleState.value.phase==BattlePhase.ACTIVE) pauseMatch(true)
        else if (room.state.value.open) leaveRoom()
    }

    private fun clearArena() {
        surfaceCanvas.buffer.battleCells=null
        heat.value=null
        matchEffects.reset()
        tactics.reset()
        course.clear()
        targetArt.draw(null,false,0)
        aiSpiritSystem.clearSpirits()
    }

    private fun interceptMatchRay(origin: Vec3f, direction: Vec3f): Boolean {
        if (_appMode.value!=AppMode.BATTLE) return false
        val current = battleState.value
        if (!current.playing) return true
        val t = battleStateMachine.elapsed
        val event = course.press(t,current.precision,origin,direction,drawingOther)
        if (event==null) {
            if (t - (if (drawingOther) lastOtherPaintTime else lastPaintTime) < .092f) return true
            if (drawingOther) lastOtherPaintTime=t else lastPaintTime=t
            return false
        }
        if (event.ring<0) return true
        firingGun.triggerRecoil()
        if (current.precision) {
            battleStateMachine.hit(event.ring)
            event.aim?.let {
                if(notes.size>=2048) notes.removeFirst()
                notes.addLast(it)
            }
            matchEffects.flash(event,t,battleState.value.score.points-current.score.points)
        }
        val pos = if(event.ring>0) event.impact ?: event.center else null
        if (pos!=null) {
            pulse()
            splashFx.emitSplash(pos,direction * -1f,current.teamPreset.playerColor,if(economy) 4 else 11)
            val effect = if(event.ring==3) SpatialSoundManager.SoundEffect.SPIRIT_HIT else SpatialSoundManager.SoundEffect.POP
            soundManager.playAt(effect,pos)
            event.bonus?.let {
                battleStateMachine.bonus(it)
                showWelcomeToast(when(it) {
                    PaintBonus.WIDE -> if(current.precision) "扩彩 · 靶面放大" else "扩彩 · 涂色范围增大"
                    PaintBonus.DRIFT -> if(current.precision) "凝时 · 靶面减速" else "凝时 · 精灵减速"
                    PaintBonus.ECHO -> if(current.precision) "回响 · 双倍得分" else "回响 · 额外飞溅"
                },1300)
            }
        } else soundManager.playAt(SpatialSoundManager.SoundEffect.SPRAY,origin+direction*.8f,.40f)
        return true
    }

    private fun paintTerritory(point: Vec3f, normal: Vec3f, category: SemanticCategory,
                               origin: Vec3f, direction: Vec3f, color: PaintColor) {
        val state = battleState.value
        if (!state.playing || state.precision) return
        val radius = if(state.score.bonus==PaintBonus.WIDE) .22f else .145f
        val buffer = surfaceCanvas.buffer
        if (buffer.addMatchPatch(point,normal,radius,color,PaintOwner.PLAYER,category,origin,surfaceProbe)>0) {
            tactics.observe(point,normal,category,battleStateMachine.elapsed)
            if (state.score.bonus==PaintBonus.ECHO) {
                val side = SurfacePaintBuffer.buildTangentBasis(direction).first
                for (k in listOf(-1,1)) {
                    val hit = paintEngine.raycast(origin,(direction+side*(k*.125f)).normalized()) ?: continue
                    buffer.addMatchPatch(hit.position,hit.normal,.106f,color,PaintOwner.PLAYER,
                        hit.semanticCategory,origin,surfaceProbe)
                }
            }
            paintEngine.syncFineSurfaceCoverage(buffer)
            splashFx.emitSplash(point,normal,color,if(economy) 2 else 5)
            soundManager.playAt(SpatialSoundManager.SoundEffect.SPRAY,point,.68f)
        }
    }

    private fun advanceMatch(dt: Float, rawSec: Float) {
        val current = battleState.value
        if (current.phase!=BattlePhase.ACTIVE) return
        if (current.playing && !current.precision) {
            val speed = if(current.score.bonus==PaintBonus.DRIFT) .48f else 1f
            val multiplier=if (current.options.adaptive) {
                val stats=paintEngine.areaStats.value
                pace.scale(battleStateMachine.elapsed,stats.playerPercent,stats.aiPercent)
            } else 1f
            val elapsed = battleStateMachine.elapsed
            val spiritStart = java.lang.System.nanoTime()
            val spirits = aiSpiritSystem.update(dt*speed,current.difficulty,eye=latestEyeOrigin,forward=latestEyeForward,
                elapsedSec=rawSec.coerceIn(0f, .5f)*speed, economy=economy,pace=multiplier,
                challenge={
                    val stats = paintEngine.areaStats.value
                    tactics.plan(elapsed, current.difficulty, stats.playerPercent > stats.aiPercent,
                        current.secondsLeft, surfaceCanvas.buffer)
                },
                useFineSurfaceCanvas=true,onEnemyPaintSplash={pos,aiColor ->
                    val patchStart = java.lang.System.nanoTime()
                    stampOmnidirectionalSplatoonBurst(
                        origin=pos+Vec3f(0f,.25f,0f),rayCount=4,
                        splatRadius=(current.difficulty.paintRadiusMeters*.40f).coerceIn(.11f,.22f),
                        color=aiColor,owner=PaintOwner.AI,
                        direct=tactics.land(pos, elapsed, surfaceCanvas.buffer))
                    costs.note(FrameCosts.Stage.PATCH, java.lang.System.nanoTime() - patchStart)
                    splashFx.emitSplash(pos,Vec3f.UP,aiColor,if(economy) 3 else 6)
                    soundManager.playAt(SpatialSoundManager.SoundEffect.POP,pos,.55f)
                })
            battleStateMachine.updateSpiritStates(spirits)
            costs.note(FrameCosts.Stage.SPIRIT, java.lang.System.nanoTime() - spiritStart)
        }
        val finished = battleStateMachine.tick(rawSec.coerceAtLeast(0f),paintEngine.areaStats.value)
        if (current.paired) {
            val stats=paintEngine.areaStats.value
            val updated=battleState.value
            room.update(battleStateMachine.elapsed,stats.playerPercent,stats.aiPercent,updated.score.points,
                final=updated.waiting || finished!=null)
        }
        if (finished!=null) {
            onBattleFinished(finished.headline)
            return
        }
        val cfg = battleState.value
        if (cfg.playing && !cfg.options.practice && cfg.secondsLeft < current.secondsLeft && cfg.secondsLeft in 1..10) {
            val critical=cfg.secondsLeft<=3
            soundManager.playAt(if(critical) SpatialSoundManager.SoundEffect.SPIRIT_HIT else SpatialSoundManager.SoundEffect.POP,
                latestEyeOrigin+latestEyeForward,if(critical) .59f else .29f+(10-cfg.secondsLeft)*.025f)
            if(critical) pulse()
        }
        if (cfg.countdown!=current.countdown && !cfg.paused) {
            val sound = if(cfg.countdown==0) SpatialSoundManager.SoundEffect.GO else SpatialSoundManager.SoundEffect.TICK
            soundManager.playAt(sound,latestEyeOrigin+latestEyeForward)
            if (cfg.countdown==0) pulse()
        }
        val targetStart = java.lang.System.nanoTime()
        course.frame(battleStateMachine.elapsed,cfg) {origin,direction ->
            paintEngine.raycast(origin,direction,maxDistance=2f)?.distance
        }
        targetArt.draw(course.target,cfg.precision,cfg.teamPreset.playerArgb)
        if(cfg.playing && !cfg.precision) {
            val area=paintEngine.areaStats.value
            territory.frame(battleStateMachine.elapsed,cfg.own(area.playerPercent),cfg.opponent(area.aiPercent))?.let {
                heat.value=it
            }
        }
        matchEffects.frame(battleStateMachine.elapsed,cfg,course.target,battleStateMachine.opponent,
            battleStateMachine.comboLeft,territory,economy)
        costs.note(FrameCosts.Stage.TARGET, java.lang.System.nanoTime() - targetStart)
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

    /** Run on the scene's main thread while the player is choosing match settings. */
    internal fun prepareFirstTarget() {
        if (_appMode.value != AppMode.BATTLE || !_isSpaceLocked.value ||
            battleState.value.phase == BattlePhase.ACTIVE) return
        try {
            prepareTarget(battleState.value)
        } catch (error: Exception) {
            // A scene transition may invalidate the mesh. Try again before starting the clock.
            Log.w(TAG, "Target preparation deferred", error)
        }
    }

    private fun prepareTarget(config: BattleUiState) {
        val face = TargetFace.first(config)
        if (targetArt.ready(face)) return
        val start = java.lang.System.nanoTime()
        val ready = targetArt.prepare(face)
        Log.i("BlankCanvasPerf", "targetSetupUs=${(java.lang.System.nanoTime() - start) / 1000} ready=$ready mode=${config.options.kind}")
    }

    private var pendingBattleStart: Job? = null

    /** Return the button event to PICO before allocating the scene or closing its window. */
    fun startTerritoryBattle() {
        if (_diorama.value || motion.blocked) return
        if (pendingBattleStart?.isActive == true || battleState.value.phase == BattlePhase.ACTIVE) return
        pendingBattleStart = mainScope.launch(Dispatchers.Main) { prepareBattle() }
    }

    private suspend fun prepareBattle() {
        if (battleState.value.phase == BattlePhase.ACTIVE) return
        if (!_isSpaceLocked.value) lockCurrentSpace()
        roomBuild?.join()
        if (motion.blocked) return
        if (!_isSpaceLocked.value || paintEngine.areaStats.value.chunkCount == 0) {
            _statusBanner.value = "扫描到房间表面后即可开始对局"
            return
        }
        val cfg = battleState.value
        if (cfg.paired && !room.state.value.connected) {
            leaveRoom()
            return
        }
        try {
            // Direct starts, rematches and the other end of a LAN match can skip the settings page.
            prepareTarget(cfg)
            if (cfg.precision) aiSpiritSystem.clearSpirits() else aiSpiritSystem.spawnSpirits(
                count = cfg.spiritCount,
                aiColor = cfg.teamPreset.aiColor,
                playerColor = cfg.teamPreset.playerColor,
                userOrigin = latestEyeOrigin,
                userForward = latestEyeForward,
            )
        } catch (error: Exception) {
            aiSpiritSystem.clearSpirits()
            if (cfg.paired) leaveRoom()
            Log.e(TAG, "Battle setup failed", error)
            _statusBanner.value = "对战场景加载失败，请重试"
            return
        }
        // Publish ACTIVE only once the scene exists. A failed rematch leaves the canvas intact.
        setAppMode(AppMode.BATTLE)
        clearActiveSpatialPointerHold()
        strokeModifiedThisChain = false
        paintEngine.resetAllToWhite()
        surfaceCanvas.clearAll()
        tactics.reset()
        matchBest=_book.value.bestFor(cfg)
        notes.clear()
        pace.reset()
        heat.value=null
        territory.reset(latestEyeOrigin,latestEyeForward)
        surfaceCanvas.buffer.battleCells=if(cfg.precision) null else territory
        matchEffects.start(latestEyeOrigin,latestEyeForward) { o,d -> paintEngine.raycast(o,d,2f)?.distance }
        setSpatialPalette3DVisible(false)
        renderer.syncDirtyChunks(paintEngine.snapshotChunks())
        syncGunColor()
        course.start(latestEyeOrigin,latestEyeForward)
        lastPaintTime=-1f
        lastOtherPaintTime=-1f
        matchClock.reset(java.lang.System.nanoTime())
        battleStateMachine.startBattle(leadIn=3)
        if (cfg.paired) room.sceneReady()
        Log.i("BlankCanvasPerf", "battle=start mode=${cfg.options.kind} duration=${cfg.totalDurationSeconds} difficulty=${cfg.difficulty} spirits=${cfg.spiritCount}")
        _windowCommands.tryEmit(SpatialWindowCommand.CloseResultWindow)
        _windowCommands.tryEmit(SpatialWindowCommand.CloseToolboxWindow)
        soundManager.accent(SpatialSoundManager.SoundEffect.TICK)
        _statusBanner.value = if (cfg.precision) "瞄准靶心 · 每次按下计一发" else "涂满空间 · 连击精灵三次可击晕"
    }

    fun stopTerritoryBattle() {
        setAppMode(AppMode.CREATIVE)
        _statusBanner.value = "已中止对战，恢复创作画布"
    }

    fun finishBattleEarly() {
        if (battleStateMachine.state.value.phase != BattlePhase.ACTIVE || battleState.value.paired) return
        val result = battleStateMachine.finishNow(paintEngine.areaStats.value)
        onBattleFinished(result.winner.titleZh)
    }

    /** Bleaches the whole room back to crisp pure white. */
    fun bleachResetRoom() {
        if (_appMode.value != AppMode.CREATIVE || !_isSpaceLocked.value) return
        if (tools.value.locked != 0) {
            showWelcomeToast("请先解锁需要清空的图层")
            return
        }
        afterCanvasSaved { clearSavedCanvas() }
    }

    private fun clearSavedCanvas() {
        paintEngine.resetAllToWhite()
        surfaceCanvas.clearAll()
        workFamily=WorkLibrary.freshId()
        editor.restored()
        if (!recordCreativeAction("清空画布", 0xFFF8FAFC.toInt(), freshDraft = true)) return
        renderer.syncDirtyChunks(paintEngine.snapshotChunks())
        soundManager.playAt(SpatialSoundManager.SoundEffect.SEMANTIC_FILL, Vec3f(0f, 1.4f, -1.0f), 0.75f)
        _statusBanner.value = "房间已一键漂白重置"
    }

    /** Ends the active continuous precision brush ribbon and records a Git-style timeline commit. */
    fun breakFineStrokeChain() {
        val reportRub = firstRub && _selectedColor.value.isEraser && tools.value.writable &&
            (editor.erasingStroke || otherEditor?.erasingStroke == true)
        otherEditor?.cancel()
        course.release()
        replayingSample = false
        if (boards.finish()) return
        if (viewer.open) { viewer.endDrag(); return }
        if (_isPalette3DVisible.value) spatialPalette3D.endDrag()
        if (_appMode.value == AppMode.CREATIVE) {
            editor.finish()
            if (surfaceCanvas.buffer.finishLayerErase()) paintEngine.syncFineSurfaceCoverage(surfaceCanvas.buffer)
            if (reportRub && !surfaceCanvas.buffer.capacityBlocked) {
                firstRub = false
                showWelcomeToast(when {
                    strokeModifiedThisChain -> "已擦除笔迹 · 擦多了可点撤销"
                    tools.value.space == PaintSpace.AIR -> "没碰到空中笔迹 · 检查画层和绘制距离"
                    else -> "没擦到第${tools.value.layer + 1}层笔迹 · 物件底色请到「调色」开「擦底色」"
                }, 3000L)
            }
        }
        surfaceCanvas.buffer.breakStrokeChain()
        audioContact = null
        lastPrecisionSplashNs = 0L
        if (strokeModifiedThisChain && _appMode.value == AppMode.CREATIVE) {
            strokeModifiedThisChain = false
            if (recordCreativeAction(lastStrokeLabelZh, lastStrokeColorArgb)) {
                if (tools.value.tool.shape) tour.event(Lesson.SHAPE)
                else if (tools.value.tool==CanvasTool.BRUSH && currentActivePaintOwner()!=PaintOwner.UNPAINTED) tour.event(Lesson.DRAW)
            }
        } else {
            syncUndoAndUsageState()
        }
    }

    // This timeline owns undo/redo. Do not also record per-triangle before/after maps in the buffer.
    private fun recordCreativeAction(labelZh: String, colorArgb: Int, loadedWork: Boolean = false,
                                     style: String = _worldVisualStyle.value.id, freshDraft: Boolean = false): Boolean {
        val previous = _timelineState.value
        val (_, next) = try { timelineGraph.recordCommit(
            labelZh = labelZh,
            colorArgb = colorArgb,
            surfaceSnapshot = surfaceCanvas.buffer.captureHistory(),
            baseCoat = paintEngine.exportBaseCoat(),
            setup = workSetup(), style = if(loadedWork) style else pendingStyle?.id ?: style,
        ) } catch (error: com.blankcanvas.spatial.core.paint.BranchLimitReachedException) {
            val (commit, state) = timelineGraph.checkoutCommit(previous.currentCommitId)
            if (commit != null) applyTimelineCommit(commit, state)
            _statusBanner.value = "${error.message}；本次绘制未写入，已恢复原节点"
            showWelcomeToast("分支已满，未修改原画。请重做到最后一步", 3200)
            return false
        }
        _timelineState.value = next
        dismissRecovery()
        if (previous.isDetachedFromTip && next.activeBranchId != previous.activeBranchId) {
            _statusBanner.value = "已从历史节点自动创建「${next.activeBranch?.nameZh ?: "新分支"}」"
        }
        syncUndoAndUsageState()
        if (loadedWork) library.beginLoadedWork() else queueDraft(freshDraft)
        return true
    }

    /**
     * Handles a direct 3D spatial tap or continuous drag spray on either an AI Spirit
     * or a room surface mesh entity.
     */
    fun handleSurfaceInteraction(
        hitPosition: Vec3f,
        hitNormal: Vec3f = Vec3f.UP,
        targetEntity: Entity? = null,
        // The emulator projects the cursor from the eye. Starting that ray at a simulated
        // controller instead introduces strong parallax at short drawing distances.
        rayOrigin: Vec3f = InputGuardLogic.pointerOrigin(isSpatialEmulator,
            _gunHoldSource.value == GunHoldSource.HMD_ASSIST, latestEyeOrigin, latestAimOrigin),
    ) {
        val t0 = java.lang.System.nanoTime()
        try {
            handleContact(hitPosition, hitNormal, targetEntity, rayOrigin)
        } finally {
            costs.note(FrameCosts.Stage.INPUT, java.lang.System.nanoTime() - t0)
        }
    }

    private fun handleContact(hitPosition: Vec3f, hitNormal: Vec3f, targetEntity: Entity?, rayOrigin: Vec3f) {
        if (_diorama.value || motion.blocked) return
        if (tour.overlay || _appMode.value == AppMode.BATTLE && !battleState.value.playing) return
        if (interceptMatchRay(latestEyeOrigin,(hitPosition-latestEyeOrigin).normalized())) return
        if (viewer.open) {
            viewer.drag((hitPosition-latestEyeOrigin).normalized())
            return
        }
        // 0. Intercept the entire colour case, including the gaps between keys.
        val toHitInit = hitPosition - rayOrigin
        val distInit = toHitInit.length()
        val aimDirInit = if (distInit > 1e-4f) toHitInit * (1f / distInit) else latestAimDirection
        if (blockedByContour(rayOrigin, aimDirInit)) return
        if(interceptContext(rayOrigin,aimDirInit)) return
        if (_isPalette3DVisible.value) {
            val eyeToHit = hitPosition - latestEyeOrigin
            val eyeDir = if (eyeToHit.lengthSquared() > 1e-6f) eyeToHit.normalized() else latestEyeForward
            if (spatialPalette3D.dragTitle(latestEyeOrigin,eyeDir)) return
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
            val rayHit = paintEngine.raycast(rayOrigin, aimDirInit, maxDistance = distInit + 0.50f)
            if (rayHit != null) {
                if (!editor.claimObjectFill()) return
                if(boardHit(rayOrigin,aimDirInit,rayHit.distance)!=null) { obscured();return }
                val chunkId = rayHit.chunkId
                val cat = rayHit.semanticCategory
                val modified = fillSemantic(cat, activePaintColor, activeOwner, chunkId, rayHit.faceIndex, rayHit.partName)
                if (modified > 0) {
                    splashFx.emitBombBurst(hitPosition, activePaintColor, count = 20)
                    soundManager.playAt(SpatialSoundManager.SoundEffect.SEMANTIC_FILL, hitPosition)
                    _statusBanner.value = fillLabel(cat,activeOwner,detail=rayHit.partName)
                }
            }
            return
        }

        // 3. Fine Surface Paint Canvas (Precision ribbon / Splatoon Scatter / Multi-Ray Paint Bomb / Eraser)
        val toHit = hitPosition - rayOrigin
        val dist = toHit.length()
        val aimDir = if (dist > 1e-4f) toHit * (1f / dist) else latestAimDirection
        val exactHit = paintEngine.raycast(rayOrigin, aimDir, maxDistance = dist + 0.40f)
        if(drawBoard(rayOrigin,aimDir,exactHit)) return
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
            chunkId = exactHit?.chunkId ?: renderer.resolveChunkId(targetEntity),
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
        if (_diorama.value || motion.blocked) return
        if (tour.overlay || _appMode.value == AppMode.BATTLE && !battleState.value.playing) return
        if (handLeft != null && paletteRequested) return
        if (_isPalette3DVisible.value) {
            val reach = firingGun.castLimit
            if (spatialPalette3D.dragTitle(origin, direction, reach)) return
            val paletteSel = spatialPalette3D.trySelectAlongRay(origin, direction, reach)
            if (paletteSel != null) {
                applyPalette3DSelection(paletteSel)
                return
            }
            // A key or a gap on the case captures the whole press through
            // notifyUiInteraction(). A ray outside the case can still draw.
        }
        if (blockedByContour(origin, direction)) return
        if(interceptContext(origin,direction)) return
        if (interceptMatchRay(origin,direction)) return
        if (viewer.open) { viewer.drag(direction); return }
        firingGun.triggerRecoil()
        if (battleStateMachine.state.value.phase == BattlePhase.ACTIVE) {
            val spiritHit = aiSpiritSystem.raycastSpirit(origin, direction)
            if (spiritHit != null) {
                triggerSpiritHit(spiritHit.first)
                return
            }
        }

        val hit = paintEngine.raycast(origin, direction, firingGun.castLimit)
        if (drawBoard(origin,direction,hit)) return
        if (hit == null) {
            if (_semanticFillEnabled.value) return
            if (_appMode.value == AppMode.CREATIVE && (tools.value.space != PaintSpace.SURFACE || tools.value.tool == CanvasTool.PICK)) {
                applyFinePaintStroke(null,origin+direction*firingGun.inkReach,direction * -1f,SemanticCategory.OTHER,
                    origin,direction,currentActivePaintColor(),currentActivePaintOwner())
            } else if (_appMode.value == AppMode.CREATIVE && tools.value.tool == CanvasTool.BRUSH) {
                strokeEditor.missSurface()
                surfaceCanvas.buffer.liftNib(drawingOther)
            }
            return
        }
        val activeColor = currentActivePaintColor()
        val activeOwner = currentActivePaintOwner()

        if (_appMode.value == AppMode.CREATIVE && _semanticFillEnabled.value) {
            if (!editor.claimObjectFill()) return
            val modified = fillSemantic(hit.semanticCategory, activeColor, activeOwner, hit.chunkId, hit.faceIndex, hit.partName)
            if (modified > 0) {
                splashFx.emitBombBurst(hit.position, activeColor, count = 20)
                soundManager.playAt(SpatialSoundManager.SoundEffect.SEMANTIC_FILL, hit.position)
                _statusBanner.value = fillLabel(hit.semanticCategory,activeOwner,detail=hit.partName)
            }
            return
        }

        applyFinePaintStroke(
            chunkId = hit.chunkId,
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
        chunkId: String?,
        hitPos: Vec3f,
        hitNormal: Vec3f,
        semanticCategory: SemanticCategory,
        rayOrigin: Vec3f,
        rayDir: Vec3f,
        color: PaintColor,
        owner: Byte,
        historical: Boolean = false,
    ) {
        val creative = _appMode.value == AppMode.CREATIVE
        if (!creative) return paintTerritory(hitPos,hitNormal,semanticCategory,rayOrigin,rayDir,color)
        if (!strokeEditor.active && !strokeModifiedThisChain) pulse()
        val tip = run {
            val s = tools.value
            val air = s.inAir(if (chunkId == null) null else (hitPos-rayOrigin).length())
            val contact = if (air) Contact(rayOrigin + rayDir*firingGun.inkReach, rayDir * -1f,SemanticCategory.OTHER,null,true)
                else Contact(hitPos,SurfacePaintBuffer.orientNormalTowardView(hitPos,hitNormal,rayOrigin),semanticCategory,
                    chunkId?.let { paintEngine.getChunk(it)?.data?.sourceGroupId })
            audioContact = contact.pos
            replayingSample = historical
            try {
                strokeEditor.sample(contact,chunkId,rayOrigin,rayDir,_brushRadiusMeters.value,color,owner==PaintOwner.UNPAINTED,_brushType.value) ?: return
            } finally {
                replayingSample = false
            }
        }
        applyBrush(tip.pos,tip.normal,tip.category,rayOrigin,rayDir,
            color.copy(a = tools.value.opacity),owner, historical)
    }

    private fun applyBrush(hitPos: Vec3f, hitNormal: Vec3f, semanticCategory: SemanticCategory,
                           rayOrigin: Vec3f, rayDir: Vec3f, color: PaintColor, owner: Byte, historical: Boolean) {
        val fineRadius = _brushRadiusMeters.value
        val orientedNormal = SurfacePaintBuffer.orientNormalTowardView(hitPos, hitNormal, rayOrigin)

        val required = when (_brushType.value) {
            BrushType.PRECISION -> if (fineRadius >= .028f) 30 else 10
            BrushType.SCATTER -> 63 + 5 * 42
            BrushType.BOMB -> 63 + 12 * 42
        }
        if (!surfaceCanvas.buffer.reserve(required)) {
            if (_appMode.value == AppMode.CREATIVE && _welcomeToastText.value == null) {
                showWelcomeToast("剩余空间不足 · 请保存或擦除部分笔迹，旧画面已保护")
            }
            return
        }
        strokeModifiedThisChain = _appMode.value == AppMode.CREATIVE
        lastStrokeColorArgb = color.toArgbInt()
        lastStrokeLabelZh = when (_brushType.value) {
            BrushType.BOMB -> "颜料炸弹"
            BrushType.SCATTER -> "飞溅涂鸦"
            BrushType.PRECISION -> "${_selectedColor.value.nameZh} 笔迹"
        }

        when (_brushType.value) {
            BrushType.PRECISION -> {
                val probe = if (semanticCategory == SemanticCategory.CURTAIN) clothProbe else surfaceProbe
                if (semanticCategory==SemanticCategory.CURTAIN && !motion.contours.present) {
                    surfaceCanvas.buffer.traceCloth(hitPos,rayOrigin,fineRadius,color,owner,probe,hitNormal) { direction,limit ->
                        paintEngine.raycast(rayOrigin,direction,limit)?.takeIf {
                            strokeEditor.accepts(it.chunkId,it.position,it.normal)
                        }
                    }
                }
                val added = surfaceCanvas.buffer.addPrecisionStroke(
                    hitPos = hitPos,
                    rawNormal = hitNormal,
                    radiusMeters = fineRadius,
                    color = color,
                    owner = owner,
                    semanticCategory = semanticCategory,
                    viewOrigin = rayOrigin,
                    probe = probe,
                    recordUndo = false,
                    continuousGesture = true,
                )
                if (added == 0) {
                    if (surfaceCanvas.buffer.capacityBlocked && _welcomeToastText.value == null)
                        showWelcomeToast("剩余空间不足 · 请保存或擦除部分笔迹")
                    return
                }
                // The current sample handles audio, particles and the visible coverage update.
                if (historical) return
                // Preserve full spatial sampling for the ink. Limit only the decorative droplets.
                val now = java.lang.System.nanoTime()
                if (!economy && (lastPrecisionSplashNs == 0L || now - lastPrecisionSplashNs >= 50_000_000L)) {
                    splashFx.emitSplash(hitPos, orientedNormal, color, count = if (lastPrecisionSplashNs == 0L) 4 else 2)
                    lastPrecisionSplashNs = now
                }
                soundManager.ink(hitPos, tools.value.finish, false)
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
                    recordUndo = false,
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
                splashFx.emitSplash(hitPos, orientedNormal, color, count = if(economy) 4 else 10)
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
                    recordUndo = false,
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
                splashFx.emitBombBurst(hitPos, color, count = if (economy) 8 else 24)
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
            if (motion.contours.blocks(rayOrigin, subDir, subHit.distance)) continue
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
                recordUndo = false,
            )
        }
    }

    private fun objectName(cat: SemanticCategory, detail: String?): String =
        if (wholeObjectFill.value && (cat == SemanticCategory.PLANT || cat == SemanticCategory.BED)) cat.displayNameZh
        else detail ?: cat.displayNameZh

    private fun fillLabel(cat:SemanticCategory,owner:Byte,all:Boolean=false,detail:String?=null):String {
        val verb=if(owner==PaintOwner.UNPAINTED) "已擦除底色" else "已上色"
        return (if(all) "全部" else "")+objectName(cat,detail)+" · "+verb
    }

    private fun fillSemantic(
        category: SemanticCategory,
        color: PaintColor,
        owner: Byte,
        chunkId: String? = null,
        face: Int = -1,
        detail: String? = null,
    ): Int {
        val creative = _appMode.value == AppMode.CREATIVE
        if (!creative || viewer.open || !_isSpaceLocked.value) return 0
        // Squeezing a controller while filling must not silently clear an object's base.
        if (owner == PaintOwner.UNPAINTED && !_selectedColor.value.isEraser) return 0
        if (strokeModifiedThisChain) breakFineStrokeChain()
        val finish = if (owner == PaintOwner.UNPAINTED) SurfaceFinish.FLAT else surfaceFinish.value
        val modified = if (chunkId == null) {
            paintEngine.paintAllBySemantic(category, color, owner, finish)
        } else {
            paintEngine.paintSemanticAtHit(chunkId, category, color, owner, face,wholeObjectFill.value, finish)
        }
        if (creative && modified > 0) {
            val action = if (owner == PaintOwner.UNPAINTED) "擦除底色" else "${finish.title}填色"
            if (!recordCreativeAction("${objectName(category,detail)} · $action", color.toArgbInt())) return 0
        }
        if(modified>0 && chunkId!=null && owner!=PaintOwner.UNPAINTED && tour.state.value.lesson==Lesson.FILL) {
            setSemanticFillEnabled(false)
            tour.event(Lesson.FILL)
        }
        return modified
    }

    /** Quick semantic fill triggered from Toolbox (e.g. "整张桌面一键上色"). */
    fun quickSemanticFill(category: SemanticCategory) {
        val color = currentActivePaintColor()
        val owner = currentActivePaintOwner()
        val modified = fillSemantic(category, color, owner)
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
            _statusBanner.value = fillLabel(category,owner,true)
        } else showWelcomeToast("没有需要改变的${category.displayNameZh}",1750L)
    }

    internal val viewer by lazy { ExhibitViewer() }

    private var scanAddresses = ScanAddresses.EMPTY
    private fun roomSource(): RoomSource = RoomSource(library.roomKey,
        if (library.roomKey.isBlank()) emptyMap() else paintEngine.snapshotChunks().associate { it.id to it.data },
        scanAddresses)

    internal suspend fun thumbnail(card: WorkCard) = library.thumbnail(card,roomSource())
    fun exportWork(card: WorkCard, animated: Boolean, onExport: (String) -> Unit) {
        library.portable(card, roomSource(), appContext ?: return, animated, onExport)
    }
    private var viewGeneration = 0

    fun arrangeWorks(pieces:List<WorkCard>,move:Boolean) {
        if(!_isSpaceLocked.value || battleState.value.phase==BattlePhase.ACTIVE) return
        val version=++viewGeneration
        library.arrange(pieces,roomSource(),move) { art ->
            if(version!=viewGeneration || !isResultMounted || !_isSpaceLocked.value ||
                battleState.value.phase==BattlePhase.ACTIVE) return@arrange
            checkpoint()
            setAppMode(AppMode.CREATIVE)
            resetControllerState()
            boards.cancel()
            setSpatialPalette3DVisible(false)
            if(move) {
                if(!tools.value.writable) { showWelcomeToast("请先打开可编辑的画层");return@arrange }
                chooseTool(CanvasTool.BRUSH)
                if(!editor.importArt(art,latestEyeOrigin,latestEyeForward)) {
                    showWelcomeToast("当前画层容量不足，已保留原画");return@arrange
                }
                breakFineStrokeChain()
                closeResultWindow()
                closeToolboxWindow()
                showWelcomeToast("笔迹已悬挂在面前，可拖动定位或撤销")
            } else {
                closeResultWindow()
                closeToolboxWindow()
                motion.setContours(false)
                boards.show(false)
                surfaceCanvas.preview(true)
                paintGun.setVisible(false)
                try {
                    viewer.show(art,"我的展厅 · ${pieces.size} 幅",latestEyeOrigin,latestEyeForward)
                    viewer.fullSize()
                } catch(e:Exception) {
                    viewer.close()
                    surfaceCanvas.preview(false)
                    boards.show(true)
                    paintGun.setVisible(true)
                    showWelcomeToast("暂时无法打开展厅")
                }
            }
        }
    }

    fun present(card: WorkCard, exportModel: Boolean? = null) {
        if (battleState.value.phase == BattlePhase.ACTIVE) return
        val version = ++viewGeneration
        library.present(card,roomSource(),appContext ?: return,exportModel) openView@{ exhibit ->
            if (!_isSpaceLocked.value || version!=viewGeneration || !isResultMounted ||
                battleState.value.phase == BattlePhase.ACTIVE) return@openView
            checkpoint()
            resetControllerState()
            setSpatialPalette3DVisible(false)
            setAppMode(AppMode.CREATIVE)
            clearActiveSpatialPointerHold()
            guide.draw(null)
            closeToolboxWindow()
            closeResultWindow()
            notifyUiInteraction(350)
            motion.setContours(false)
            surfaceCanvas.preview(true)
            boards.show(false)
            paintGun.setVisible(false)
            runCatching { viewer.show(exhibit,card.title,latestEyeOrigin,latestEyeForward) }.onFailure {
                surfaceCanvas.preview(false)
                boards.show(true)
                viewer.close()
                paintGun.setVisible(true)
                showWelcomeToast("无法打开预览，作品已保留")
            }
        }
    }

    fun closeExhibition(back: Boolean=false) {
        viewGeneration++
        if (!viewer.open) return
        viewer.close()
        if (motion.active) {
            motion.finish()
            clearActiveSpatialPointerHold()
            notifyUiInteraction(350)
            return
        }
        surfaceCanvas.preview(false)
        boards.show(_isSpaceLocked.value && _appMode.value==AppMode.CREATIVE)
        paintGun.setVisible(_isSpaceLocked.value)
        clearActiveSpatialPointerHold()
        notifyUiInteraction(350)
        if (back) openGalleryWindow()
    }

    private fun identifyRoom() {
        val chunks = paintEngine.snapshotChunks()
        scanAddresses = ScanAddresses.build(chunks, simulatedHardware)
        library.enterRoom(RoomIdentity.key(chunks))
        warnedCapacity = false
    }

    private fun captureWork(id: String, title: String, auto: Boolean): PendingWork {
        val stats = areaStats.value
        val state = _timelineState.value
        val committed = if (auto) state.activeBranchHistory.getOrNull(state.currentIndexInBranch) else null
        val header = PaintSnapshot(
            id, title, java.lang.System.currentTimeMillis(), stats.paintedPercent,
            stats.playerAreaSqm, stats.aiAreaSqm, scanAddresses.save(committed?.baseCoat ?: paintEngine.exportBaseCoat()),
            roomKey = library.roomKey, style = pendingStyle?.id ?: _worldVisualStyle.value.id,
            setup = if (_appMode.value == AppMode.CREATIVE) workSetup() else WorkSetup(),
        )
        return PendingWork(header, committed?.surface ?: surfaceCanvas.buffer.captureHistory())
    }

    private fun queueDraft(freshDraft: Boolean = false) {
        if (!_isSpaceLocked.value || _appMode.value != AppMode.CREATIVE) return
        val state = _timelineState.value
        val commit = state.activeBranchHistory.getOrNull(state.currentIndexInBranch) ?: return
        // A reset may retain boards. Save those on a different draft from the cleared drawing.
        val blank = commit.baseCoat.isEmpty() && surfaceCanvas.buffer.activeTriangleCount == 0 && boards.items.value.isEmpty()
        if (blank || freshDraft) library.emptyCanvas()
        if (blank) return
        library.queue(captureWork("", "自动草稿 · ${commit.labelZh.take(10)}", auto = true))
    }

    fun checkpoint() {
        if (_appMode.value == AppMode.CREATIVE && (strokeModifiedThisChain || editor.active)) breakFineStrokeChain()
        library.flush()
    }

    /** Complete the current stroke before saving. Never apply a delayed command to a newer scene. */
    private fun afterCanvasSaved(action: () -> Unit) {
        checkpoint()
        val generation = scanGeneration.get()
        val timeline = _timelineState.value
        val mode = _appMode.value
        val locked = _isSpaceLocked.value
        library.afterSaved {
            if (generation != scanGeneration.get() || timeline !== _timelineState.value ||
                locked != _isSpaceLocked.value || mode != _appMode.value || strokeModifiedThisChain ||
                editor.active || _focus.value.active || motion.blocked || battleState.value.phase == BattlePhase.ACTIVE) {
                showWelcomeToast("场景已变化，已保留画布，请重新操作")
            } else action()
        }
    }

    fun saveCurrentSnapshot(customTitle: String? = null, onSaved: () -> Unit = {}): Boolean {
        if (!_isSpaceLocked.value || battleState.value.phase == BattlePhase.ACTIVE) return false
        checkpoint()
        val stamp = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        val title = customTitle?.trim()?.take(48)?.ifEmpty { null } ?: "画作 $stamp"
        val creative=_appMode.value==AppMode.CREATIVE
        val work=captureWork(if(creative) WorkLibrary.revision(workFamily) else WorkLibrary.freshId(),title,auto=false)
        if (work.header.chunks.isEmpty() && surfaceCanvas.buffer.activeTriangleCount == 0 && boards.items.value.isEmpty()) {
            showWelcomeToast("画布还是空的，先画一笔吧", 2100)
            return false
        }
        return library.save(work,current=creative) {
            tour.event(Lesson.SAVE)
            soundManager.accent(SpatialSoundManager.SoundEffect.SAVE)
            onSaved()
        }
    }

    private fun restoreBrush(setup:WorkSetup) {
        val p=BrushPreset.parse(setup.brush) ?: return
        eraserTool.restored()
        firstRub = p.eraser
        _brushType.value=p.type
        _brushRadiusMeters.value=p.radius
        _selectedColor.value=if (p.eraser) BlankCanvasPalette.eraserSwatch else PaletteColor("loaded","作品色",p.color)
        if (!p.eraser) recordRecentColor(_selectedColor.value)
        spatialPalette3D.setActiveColor(_selectedColor.value)
        syncGunColor()
        editor.set(tools.value.copy(finish=p.finish,opacity=p.opacity,hardness=p.hardness,smoothing=p.smoothing,gradient=p.gradient,transition=p.transition,coat=p.coat))
    }

    fun loadWork(card: WorkCard, allowLegacy: Boolean = false) {
        if (!_isSpaceLocked.value || battleState.value.phase == BattlePhase.ACTIVE) return
        afterCanvasSaved { readSavedWork(card, allowLegacy) }
    }

    private fun readSavedWork(card: WorkCard, allowLegacy: Boolean) {
        val generation = scanGeneration.get()
        val timeline = _timelineState.value
        library.read(card) { saved ->
            if (generation != scanGeneration.get() || !_isSpaceLocked.value || battleState.value.phase == BattlePhase.ACTIVE ||
                timeline !== _timelineState.value || strokeModifiedThisChain || editor.active || motion.blocked || _focus.value.active) {
                showWelcomeToast("场景已变化，请重新选择作品")
                return@read
            }
            val snapshot = roomSource().resolve(saved, allowLegacy)
            if (snapshot == null) {
                if (card.id == recovery.value?.id) dismissRecovery()
                showWelcomeToast("作品与当前房间不匹配，已保留当前画布")
                return@read
            }
            checkpoint()
            setAppMode(AppMode.CREATIVE)
            _timelineState.value = timelineGraph.updateWorkspace(workSetup(), _worldVisualStyle.value.id)
            val count = paintEngine.restoreSnapshot(snapshot, surfaceBuffer = surfaceCanvas.buffer)
            workSession=++sessionCounter
            workFamily=snapshot.setup.family.ifBlank { if(card.draft) WorkLibrary.freshId() else card.family }
            boards.restore(snapshot.setup.boards)
            editor.restored(resetTools = true,setup = snapshot.setup)
            _layerNames.value = snapshot.setup.names
            _semanticFillEnabled.value = false
            restoreBrush(snapshot.setup)
            surfaceCanvas.syncIfDirty()
            renderer.syncDirtyChunks(paintEngine.snapshotChunks())
            if (!recordCreativeAction("载入「${snapshot.title.take(10)}」", card.color, loadedWork = true, style = snapshot.style)) return@read
            WorldVisualStyle.entries.firstOrNull { it.id == snapshot.style }?.let {
                applyRoomStyle(it, saveChange = false)
            }
            _statusBanner.value = "已载入「${snapshot.title}」 · $count 块底色"
            closeToolboxWindow()
            closeResultWindow()
        }
    }

    private var importSession=0L
    private var importRoom=""
    internal val projectImports = ProjectImports()

    fun pickerUnavailable(request: Long = 0L) {
        if (request == 0L) {
            showWelcomeToast("无选择器，请从文件夹读取",3600L)
        } else if (projectImports.finish(request, problem = ProjectImports.Problem.NO_PICKER)) {
            showWelcomeToast("请从文件夹读取", 2400L)
        }
    }

    fun pickDocument(project:Boolean=false,background:Int=0,inbox:Boolean=false): Long {
        val ctx=appContext ?: return 0L
        if(library.busy.value) return 0L
        checkpoint()
        importSession=workSession
        importRoom=library.roomKey
        val type=if(project) 1 else 0
        val request = if (project) projectImports.begin() else 0L
        if (!project) StudioFiles.inbox(ctx)
        if(inbox) {
            receiveDocument(type,background,{
                if (project) {
                    ProjectImports.newest(ctx.getExternalFilesDir(null))?.inputStream()
                } else {
                    val endings=setOf("jpg","jpeg","png","webp")
                    StudioFiles.inbox(ctx).listFiles().orEmpty().filter { it.isFile && it.extension.lowercase() in endings }
                        .maxWithOrNull(compareBy<java.io.File> { it.lastModified() }.thenBy { it.name })?.inputStream()
                }
            }, fromInbox=true, request=request) {}
            return request
        }
        try {
            val picker=android.content.Intent(ctx,com.blankcanvas.spatial.platform.StudioPickerActivity::class.java)
            picker.putExtra("kind",type).putExtra("slot",background).putExtra("request",request)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(picker)
        } catch(e:Exception) { pickerUnavailable(request) }
        return request
    }

    fun receiveDocument(type:Int,slot:Int,input:()->java.io.InputStream?,fromInbox:Boolean=false,
                        request:Long=0L,done:()->Unit) {
        val ctx=appContext
        if (type==1 && !projectImports.waiting(request)) { done();return }
        if(ctx==null || library.busy.value) {
            if (type==1) projectImports.finish(request,problem=ProjectImports.Problem.BUSY)
            done();return
        }
        val session=importSession
        val roomKey=importRoom
        library.busy.value=true
        galleryScope.launch {
            var photo:Pair<String,Float>?=null
            var added:String?=null
            val result=runCatching {
                val stream=input() ?: throw java.io.FileNotFoundException()
                stream.use {
                    if(type==1) {
                        val s=com.blankcanvas.spatial.core.paint.ProjectBundle.read(it,BoardImages.folder(ctx),
                            ctx.cacheDir,WorkLibrary.freshId())
                        library.accept(s)
                        added=s.id
                    } else photo=BoardImages.store(ctx,it)
                }
            }
            mainScope.launch {
                library.busy.value=false
                done()
                val bitmap=photo
                when {
                    type==1 -> {
                        val failure=result.exceptionOrNull()?.let { ProjectImports.failure(it,fromInbox) }
                        if (projectImports.finish(request,added.takeIf { failure==null },failure)) {
                            val message = when (failure) {
                                null -> "已导入作品副本"
                                ProjectImports.Problem.EMPTY -> "未找到 .bcp 工程"
                                ProjectImports.Problem.UNREADABLE -> "请重新选择文件"
                                else -> "导入未完成"
                            }
                            showWelcomeToast(message,2400)
                        }
                    }
                    result.exceptionOrNull() is java.io.FileNotFoundException ->
                        showWelcomeToast(StudioFiles.missingFileHint(ctx.packageName,fromInbox,false),5000)
                    result.isFailure -> showWelcomeToast("导入失败，请检查文件类型和大小",3200)
                    session!=workSession || roomKey!=library.roomKey || !_isSpaceLocked.value ||
                        _appMode.value!=AppMode.CREATIVE -> showWelcomeToast("画室已变化，请重新选择图片",2600)
                    bitmap!=null -> {
                        boards.imported(bitmap,slot.takeIf { it in 1..3 })
                        showWelcomeToast(if(slot==0) "参考图已悬挂" else "画板背景已更新",2100)
                    }
                }
            }
        }
    }

    fun dismissRecovery() { library.dismissRecovery() }
    fun deleteSnapshot(card: WorkCard) = library.delete(card)

    fun openGalleryWindow() {
        _resultTab.value = ResultWindowTab.SNAPSHOT_GALLERY
        _windowCommands.tryEmit(SpatialWindowCommand.OpenResultWindow(ResultWindowTab.SNAPSHOT_GALLERY))
    }

    fun openResultWindow(tab: ResultWindowTab = ResultWindowTab.BATTLE_SUMMARY) {
        _resultTab.value = tab
        _windowCommands.tryEmit(SpatialWindowCommand.OpenResultWindow(tab))
    }

    fun closeResultWindow() {
        viewGeneration++
        _windowCommands.tryEmit(SpatialWindowCommand.CloseResultWindow)
    }

    internal fun openDockMenu(dockPhase: BattlePhase) {
        if (!InputGuardLogic.canOpenDockMenu(dockPhase, battleState.value.phase, isResultMounted)) return
        openToolboxWindow()
    }

    fun openToolboxWindow() {
        if (_diorama.value || motion.blocked) return
        closeContext()
        boards.cancel()
        if (tour.overlay) return
        closeExhibition()
        _windowCommands.tryEmit(SpatialWindowCommand.OpenToolboxWindow)
    }

    private fun returnFromMatchSetup() {
        if (_appMode.value==AppMode.BATTLE && battleState.value.phase==BattlePhase.IDLE &&
            !room.state.value.open && pendingBattleStart?.isActive!=true && !isResultMounted) {
            setAppMode(AppMode.CREATIVE)
        }
    }

    fun closeToolboxWindow() {
        returnFromMatchSetup()
        _windowCommands.tryEmit(SpatialWindowCommand.CloseToolboxWindow)
    }

    fun toggleToolboxWindow() {
        if (_diorama.value) { exitDiorama(); return }
        if (motion.interrupted.value != null) return
        if (motion.preparing.value) { motion.cancelPreparation(); return }
        if (motion.selecting.value) closeContext()
        if (tour.overlay) { enterStudio(false); return }
        if (isToolboxMounted) returnFromMatchSetup()
        if (viewer.open) { closeExhibition(true); return }
        _windowCommands.tryEmit(SpatialWindowCommand.ToggleToolboxWindow)
    }

    /** Controllers use the tracked muzzle. The emulator keeps its screen cursor. */
    fun updateGunTrackingPose(
        position: Vec3f,
        rotation: Quat,
        source: GunHoldSource,
        isTriggerHeld: Boolean,
    ) {
        endHandGuns()
        if (wasTriggerHeld && _gunHoldSource.value!=source) {
            breakFineStrokeChain()
            suppressTriggerUntilRelease=true
        }
        paintGun.tracked = source != GunHoldSource.HMD_ASSIST || simulatedHardware
        paintGun.updatePose(position, rotation, source, eyeOrigin = latestEyeOrigin.takeIf { simulatedHardware })
        latestAimOrigin = paintGun.muzzleOrigin
        latestAimDirection = paintGun.aimDirection
        if (_gunHoldSource.value != source) {
            _gunHoldSource.value = source
        }
        val nowMs = java.lang.System.currentTimeMillis()
        if (isTriggerHeld && !wasTriggerHeld) {
            triggerHeldStartMs = nowMs
        }
        if (isTriggerHeld && !wasTriggerHeld) controllerFired=false
        val blocked=motion.blocked || isUiPointerActive(nowMs) || !soundActive || !_isSpaceLocked.value ||
            isToolboxMounted || isResultMounted || tour.overlay || console.value ||
            (_appMode.value == AppMode.BATTLE && !battleState.value.playing)
        val (allowSpray, nextSuppressed) = evaluateTriggerSprayAllowed(
            isEmulator = isSpatialEmulator,
            isSpaceLocked = _isSpaceLocked.value,
            isTriggerHeld = isTriggerHeld,
            wasTriggerHeld = wasTriggerHeld,
            isUiActive = blocked,
            alreadySuppressed = suppressTriggerUntilRelease,
            triggerHeldDurationMs = nowMs - triggerHeldStartMs,
            msSinceSpatialPointer = nowMs - lastSpatialPointerMs,
        )
        val wasSuppressedBeforeRelease = suppressTriggerUntilRelease
        suppressTriggerUntilRelease = nextSuppressed

        if (allowSpray) {
            val intervalMs = if (bombDelay()) 220L else 38L
            if (nowMs - lastTriggerSprayMs >= intervalMs) {
                controllerFired=true
                lastTriggerSprayMs = nowMs
                sprayAlongRay(paintGun.muzzleOrigin, paintGun.aimDirection)
            }
        } else if (!isTriggerHeld && wasTriggerHeld) {
            if (isSpatialPointerHeld) {
                clearActiveSpatialPointerHold()
                breakFineStrokeChain()
            } else if (!wasSuppressedBeforeRelease || controllerFired) {
                if (InputGuardLogic.shortTap(!simulatedHardware && source!=GunHoldSource.HMD_ASSIST,blocked,
                    wasSuppressedBeforeRelease,controllerFired,nowMs-triggerHeldStartMs,nowMs-lastSpatialPointerMs)) {
                    sprayAlongRay(paintGun.muzzleOrigin,paintGun.aimDirection)
                }
                breakFineStrokeChain()
            }
            suppressTriggerUntilRelease = false
        }
        wasTriggerHeld = isTriggerHeld
    }

    private fun resetFrameWindow() {
        budget.interrupt()
        lastFrameStart = 0L
        perfFrameCount = 0
        maxGapNs = 0L
        longFrames = 0
        perfWorkNs = 0L
        perfWorstNs = 0L
        perfRaycastNsAccum = 0L
        perfRaycastCount = 0
        perfLastLogMs = 0L
        costs.consume()
    }

    /** Per-frame update invoked by [BlankCanvasFrameSystem] at native 60–90 FPS VSync. */
    internal fun onFrameUpdate(deltaTime: Float) {
        // Some runtimes keep dispatching ECS callbacks while the activity is paused.
        if (!studioActive) return
        val frameStart = java.lang.System.nanoTime()
        if (lastFrameStart != 0L) {
            val gap = frameStart - lastFrameStart
            if (gap > 2_000_000_000L) {
                Log.i("BlankCanvasPerf", "frameInterruptionMs=${gap / 1_000_000L}")
                resetFrameWindow()
            } else {
                maxGapNs = maxOf(maxGapNs, gap)
                if (_isSpaceLocked.value || _isScanning.value) budget.observeGap(gap)
                if (gap >= 33_333_333L) longFrames++
            }
        }
        lastFrameStart = frameStart
        surfaceCanvas.buffer.beginFrame()
        // Guard against SDK builds that pass deltaTime in milliseconds (> 1.0f) vs seconds
        val rawSec = if (deltaTime > 1.5f) deltaTime * 0.001f else deltaTime
        val dt = rawSec.coerceIn(0.001f, 0.08f)

        // 1. Frame-locked HMD / Controller / Hand / worldRoot pose sync (zero coroutine-vs-VSync judder)
        costs.begin(frameStart)
        framePoseSync?.invoke()
        soundManager.listener = latestEyeOrigin
        soundManager.forward = latestEyeForward
        motion.update(dt)
        if (viewer.open) viewer.update(dt,_controls.value.motion,economy,simulatedHardware)
        val scenery=!_diorama.value && _isSpaceLocked.value && _appMode.value == AppMode.CREATIVE && !viewer.open && motion.interrupted.value == null &&
            _canvasOpacityMode.value == CanvasOpacityMode.IMMERSIVE
        val theme=_worldVisualStyle.value
        val prefs=_controls.value
        val showProps = scenery && !motion.contours.present
        mobile.show(showProps,latestEyeOrigin)
        ornament.show(showProps,latestEyeOrigin)
        mobile.animate(dt,theme,prefs.motion && !economy)
        val atSea = _meshSourceMode.value == MeshSourceMode.ATELIER
        if (atSea && showProps && prefs.motion && !strokeModifiedThisChain && !editor.active)
            com.blankcanvas.spatial.core.mesh.AtelierScenery.tick(dt, economy)
        val roomTone = if (atSea && theme == WorldVisualStyle.PURE_WHITE_INK) WorldVisualStyle.TIDAL_BAY else theme
        ambience.select(mainScope,if(scenery && soundActive && prefs.ambience && _roomLevel.value > 0f && !_isAudioMuted.value && roomTone.hasMobile)
            roomTone else null)

        // 1a. Continuous press-and-hold cursor spraying (BUG-020: keeps spraying smoothly at the exact
        //     cursor hit while mouse/pointer button is held down, without ever firing the offset gun ray)
        if (isSpatialPointerHeld && _isSpaceLocked.value && !isUiPointerActive()) {
            val holdHit = activeSpatialPointerHitPos
            if (holdHit != null) {
                val nowHoldMs = java.lang.System.currentTimeMillis()
                val intervalMs = if (bombDelay()) 220L else 42L
                if (nowHoldMs - lastSpatialHoldSprayMs >= intervalMs) {
                    lastSpatialHoldSprayMs = nowHoldMs
                    handleSurfaceInteraction(
                        hitPosition = holdHit,
                        targetEntity = activeSpatialPointerTarget,
                    )
                }
            }
        }

        costs.end(FrameCosts.Stage.POSE)
        splashFx.update(dt, economy)
        // Never compete with a new stroke or a heavy frame to fill the optional FX pool.
        if (_isSpaceLocked.value && !surfaceCanvas.buffer.isDirty &&
            java.lang.System.nanoTime() - frameStart < 3_500_000L) {
            splashFx.prepareBatch(if (economy) 6 else 48)
        }
        costs.end(FrameCosts.Stage.FX)
        val scanningActive = _isScanning.value && !_isSpaceLocked.value && _assembly.value == 0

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
                        val prepared = com.blankcanvas.spatial.core.paint.PaintableChunk(tile).also { it.roomZones; it.geometryFingerprint }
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

        // Group scan-only surfaces when the renderer is under pressure. Keep the complete
        // indexed data in the paint engine so the final bake, collider and save are unchanged.
        val compact = scanningActive && (economy ||
            (isSpatialEmulator && controls.value.quality == RenderLevel.AUTO))
        val currentGen = scanGeneration.get()
        var uploadedThisFrame = 0
        val chunkBudget = if (compact) 8 else 2
        while (uploadedThisFrame < chunkBudget) {
            if (uploadedThisFrame > 0 && java.lang.System.nanoTime() - frameStart > 5_000_000L) break
            val job = pendingRenderQueue.poll() ?: break
            if (job.generation != currentGen) continue
            if (removedSourceChunkIds.contains(job.chunk.data.sourceGroupId)) continue
            paintEngine.upsertPreparedChunk(job.chunk)
            scanGuideTracker.recordScannedChunk(job.chunk.data, latestEyeOrigin)
            if (compact && !job.enableCollision) {
                renderer.stageScanChunk(job.chunk)
            } else {
                renderer.upsertChunk(
                    chunk = job.chunk,
                    enableCollision = job.enableCollision || _isSpaceLocked.value,
                    animateReveal = job.animateReveal && !_isSpaceLocked.value,
                )
            }
            cachedAimSurfaceHit = null
            lastAimRayOrigin = Vec3f(Float.NaN, 0f, 0f)
            uploadedThisFrame++
        }
        if (scanningActive) renderer.uploadScanPage()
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

        val walk = depthHint.value.takeIf { scanningActive && it.enabled && it.mode == DetailMode.WALK }
        val nowGuide = android.os.SystemClock.elapsedRealtime()
        val pose = depthPose
        val trackedRoom = activeMeshSource as? RealMeshSource
        val showGuide = walk != null && !walk.unavailable && studioActive &&
            (!walk.ready || _scanGuideState.value.chunkCount > 0) &&
            !isToolboxMounted && !isResultMounted && !permissionPanelOpen.value && !wheelOpen.value &&
            !console.value && !tour.overlay && walk.walkSignal != WalkSignal.LOCATING &&
            walk.walkSignal != WalkSignal.WAITING && walk.walkSignal != WalkSignal.NOT_RETAINED
        val waypoint = if (showGuide && trackedRoom != null && !trackedRoom.personInScan &&
            _scanGuideState.value.chunkCount > 0) walk?.waypoint else null
        val liveCue = waypoint?.read(pose, nowGuide)?.takeUnless {
            walk?.walkSignal == WalkSignal.HOLD && (it.phase == CuePhase.MOVE || it.phase == CuePhase.AIM)
        }
        if (walkCue.value != liveCue) walkCue.value = liveCue
        val point = waypoint?.takeIf { liveCue != null }
        val aim = if (showGuide && liveCue == null) walk?.walkGuide?.takeIf { it.visible(pose, nowGuide) } else null
        val nextStep = aim?.step ?: WalkStep.NONE
        if (walkStep.value != nextStep) walkStep.value = nextStep
        scanWaveFx.update(
            deltaTimeSec = dt,
            isScanning = scanningActive,
            userOrigin = latestEyeOrigin,
            sectorCoverage = _scanGuideState.value.sectorCoverage,
            walkMode = walk != null,
            walkTarget = point?.mark ?: aim?.point,
            walkFloor = point?.station,
            walkSight = point?.sightRing,
            walkAccepted = liveCue?.phase == CuePhase.DONE,
            walkAligned = liveCue?.phase == CuePhase.HOLD,
        )
        worldAtmosphereFx.update(
            dt = dt,
            userOrigin = latestEyeOrigin,
            enabled = showProps && prefs.motion && !scanningActive && !economy,
            forward = latestEyeForward,
        )
        renderer.updateVisualTransitions(dt)

        if (scanningActive) {
            val nowMs = java.lang.System.currentTimeMillis()
            if (nowMs - lastScanGuideRefreshMs >= 140L) {
                lastScanGuideRefreshMs = nowMs
                val stats = paintEngine.areaStats.value
                if (studioActive) (activeMeshSource as? RealMeshSource)?.checkCurrentRoom()
                scanGuideTracker.updateUserGaze(latestEyeForward, hasChunks = stats.chunkCount > 0)
                _scanGuideState.value = scanGuideTracker.buildState(stats, isScanning = true, nowMs = nowMs)
            }
        }

        costs.end(FrameCosts.Stage.ROOM)

        // 2. Update palette hover feedback, plus Paint Gun visuals.
        // Skip passive raycast completely while scanning (gun is tucked away), and cache when aim is steady.
        focusWhileDrawing()
        val panelOpen = isResultMounted || _diorama.value ||
            isToolboxMounted && (handLeft == null || blocksStudioTools() || handControlCapturesInput())
        // The emulator moves the displayed controller sideways to keep it out of the way.
        // Its visual tip is not the origin of the pointer that will commit a fill.
        val pickingObject = wantsObjectCursor()
        val cursor = when {
            isSpatialEmulator && isSpatialPointerHeld -> activeSpatialPointerHitPos
            pickingObject -> objectCursor.point(latestEyeOrigin, latestAimOrigin, latestAimDirection)
            else -> null
        }
        val muzzle = if (cursor != null || pickingObject) latestEyeOrigin else paintGun.muzzleOrigin
        val dir = if (cursor != null && (cursor - muzzle).lengthSquared() > 1e-6f)
            (cursor - muzzle).normalized() else paintGun.aimDirection
        val paletteHoverPos = if (!scanningActive && _isPalette3DVisible.value) {
            val prevHover = spatialPalette3D.hoveredLabelZh
            val pointer = SpatialPalette3D.hoverDirection(dir, paintGun.tracked, cursor, panelOpen)
            val pos = spatialPalette3D.update(dt, muzzle, pointer, paintGun.castLimit)
            val nextHover = spatialPalette3D.hoveredLabelZh
            if (nextHover != null && nextHover != prevHover) {
                _statusBanner.value = "$nextHover"
            } else if (nextHover == null && prevHover != null && _statusBanner.value == prevHover) {
                _statusBanner.value = paletteInstructions()
            }
            pos
        } else {
            null
        }
        val aimTarget = if(battleState.value.playing) course.target?.takeIf {it.ring(muzzle,dir)>0} else null
        val spiritHit = if (!scanningActive && paletteHoverPos==null && aimTarget==null &&
            battleState.value.playing && !battleState.value.precision) {
            aiSpiritSystem.raycastSpirit(muzzle, dir)
        } else {
            null
        }
        val handPalette = handLeft != null && paletteRequested
        val surfaceHit = if (!handPalette && !panelOpen && !scanningActive && !motion.blocked && !viewer.open && paletteHoverPos==null && spiritHit==null &&
            aimTarget==null && !(_appMode.value==AppMode.BATTLE && battleState.value.precision)) {
            // The normal brush tolerates jitter. At 4 m its old angular tolerance could
            // keep an adjacent part highlighted even after the pointer moved by 17 mm.
            val fineAim = handLeft != null || _semanticFillEnabled.value || contextArmed.value
            val moved = if (fineAim) muzzle != lastAimRayOrigin || dir != lastAimRayDir else
                muzzle.distanceSquaredTo(lastAimRayOrigin) > 2.5e-6f || dir.dot(lastAimRayDir) < 0.99999f
            if (!lastAimRayOrigin.x.isFinite() || moved) {
                val t0 = java.lang.System.nanoTime()
                val hit = paintEngine.raycast(muzzle, dir, paintGun.castLimit)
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
        val boardTip=if(handPalette || panelOpen || scanningActive || viewer.open || paletteHoverPos!=null) null else boardHit(muzzle,dir,surfaceHit?.distance ?: paintGun.castLimit)
        val air = !handPalette && boardTip==null && _appMode.value == AppMode.CREATIVE && tools.value.inAir(surfaceHit?.distance)
        val paintTip = boardTip?.pos ?: if (air) muzzle + dir*paintGun.inkReach else surfaceHit?.position
        val occluded = motion.contours.present && paintTip != null &&
            motion.contours.blocks(muzzle, dir, (paintTip - muzzle).length())
        val aimPoint = paletteHoverPos ?: spiritHit?.second ?: aimTarget?.let {
            muzzle+dir*((it.center-muzzle).dot(it.normal)/dir.dot(it.normal))
        } ?: paintTip.takeUnless { occluded }
        if (frameStart-lastGuideNs >= 40_000_000L) {
            lastGuideNs = frameStart
            val contact = boardTip ?: paintTip?.let { point ->
                Contact(point,if (air) dir * -1f else surfaceHit?.normal ?: Vec3f.UP,
                    surfaceHit?.semanticCategory ?: SemanticCategory.OTHER,null,air)
            }
            val visible = paintGun.tracked && _isSpaceLocked.value && _appMode.value == AppMode.CREATIVE && !motion.blocked && !occluded &&
                !viewer.open && paletteHoverPos == null && !handPalette && !panelOpen
            val selecting = visible && !console.value && boards.task.value == null &&
                (_semanticFillEnabled.value || contextArmed.value) && contextHit.value == null
            val target = if (selecting && boardTip == null) surfaceHit else null
            val label = if (selecting && boardTip != null) "画板遮挡"
                else target?.partName ?: target?.semanticCategory?.displayNameZh
            if (pointedPart.value != label) pointedPart.value = label
            guide.draw(when {
                boards.paneStep.value==2 && _isSpaceLocked.value && !motion.blocked && !viewer.open -> boards.guide()
                !visible || console.value -> null
                boards.task.value!=null -> boards.guide(surfaceHit)
                contextHit.value!=null -> contextHit.value?.let { paintEngine.previewFill(it,currentActivePaintColor(),wholeObjectFill.value,latestEyeOrigin) }
                selecting -> target?.let { paintEngine.previewFill(it,currentActivePaintColor(),wholeObjectFill.value,latestEyeOrigin) }
                else -> editor.guide(contact,_brushRadiusMeters.value,_selectedColor.value.isEraser || temporaryEraserHeld)
            })
        }
        val aimNormal = when {
            paletteHoverPos != null -> (dir * -1f)
            aimTarget!=null -> aimTarget.normal
            boardTip!=null -> boardTip.normal
            spiritHit != null || air -> (dir * -1f)
            else -> surfaceHit?.normal
        }
        paintGun.updateVisuals(
            deltaTimeSec = dt,
            hitPoint = aimPoint,
            hitNormal = aimNormal,
            brushRadiusMeters = _brushRadiusMeters.value,
            panelOpen = panelOpen,
            penSurface = aimPoint != null && paletteHoverPos == null && spiritHit == null &&
                aimTarget == null && paintGun.penSurface(boardTip, surfaceHit, air, editor, mainTrigger),
            penHeld = mainTrigger.down && editor.dragging, surfacePen = paintGun.surfacePen,
        )

        drawOtherGun(dt, panelOpen)
        costs.end(FrameCosts.Stage.AIM)
        if (battleState.value.phase == BattlePhase.ACTIVE) {
            if (motion.interrupted.value == null) advanceMatch(dt, matchClock.step(frameStart))
            else matchClock.reset(frameStart)
        }
        costs.end(FrameCosts.Stage.MATCH)
        if (_assembly.value == 0) renderer.syncDirtyChunks(paintEngine.snapshotChunks())
        costs.end(FrameCosts.Stage.FILL)
        val inkChanged = surfaceCanvas.buffer.isDirty
        surfaceCanvas.syncIfDirty(economy = economy)
        if (!inkChanged && _assembly.value == 0 && pendingRenderQueue.isEmpty() &&
            (scanningActive || _isSpaceLocked.value) && !isSpatialPointerHeld &&
            !strokeModifiedThisChain && battleState.value.phase != BattlePhase.ACTIVE &&
            java.lang.System.nanoTime() - frameStart < 5_000_000L) {
            surfaceCanvas.prepareInkPage()
        }
        costs.end(FrameCosts.Stage.INK)

        // Lightweight wall-clock performance telemetry every 4 seconds
        perfFrameCount++
        val workNs = java.lang.System.nanoTime() - frameStart
        perfWorkNs += workNs
        perfWorstNs = maxOf(perfWorstNs, workNs)
        val nowPerfMs = android.os.SystemClock.elapsedRealtime()
        if (perfLastLogMs == 0L) perfLastLogMs = nowPerfMs
        val elapsedMs = nowPerfMs - perfLastLogMs
        if (elapsedMs >= 4000L && perfFrameCount > 0) {
            val wallFps = perfFrameCount * 1000f / elapsedMs
            if (_isSpaceLocked.value && soundActive) budget.sample(wallFps)
            val wallAvgMs = elapsedMs.toFloat() / perfFrameCount
            val avgRayUs = if (perfRaycastCount > 0) (perfRaycastNsAccum / perfRaycastCount) / 1000L else 0L
            val stats = paintEngine.areaStats.value
            Log.i(
                "BlankCanvasPerf",
                "wallFps=${"%.1f".format(wallFps)} wallMs=${"%.1f".format(wallAvgMs)} rawDt=${"%.4f".format(deltaTime)} workUs=${perfWorkNs / perfFrameCount / 1000} worstUs=${perfWorstNs / 1000} maxGapUs=${maxGapNs / 1000} gaps33=$longFrames raycastUs=$avgRayUs chunks=${stats.chunkCount} verts=${stats.totalVertices}${costs.consume()}",
            )
            perfFrameCount = 0
            maxGapNs = 0L
            longFrames = 0
            perfWorkNs = 0L
            perfWorstNs = 0L
            perfRaycastNsAccum = 0L
            perfRaycastCount = 0
            perfLastLogMs = nowPerfMs
        }
    }

    fun cleanupStage() {
        exitDiorama()
        library.cancelPendingAction()
        motion.reset()
        uiHover.clear()
        panelContact.set(null)
        objectCursor.clear()
        leaveRoom()
        closeExhibition()
        cancelStyleJobs()
        checkpoint()
        roomBuild?.cancel()
        roomBuild = null
        _assembly.value = 0
        pendingBattleStart?.cancel()
        battleStateMachine.stopBattle()
        meshCollectJob?.cancel()
        statusCollectJob?.cancel()
        scanCollectJob?.cancel()
        resetDepth()
        activeMeshSource?.stop()
        clearArena()
        resetMobile()
        boards.destroy()
        mobile.destroy()
        ornament.destroy()
        onStudioActive(false)
        targetArt.destroy()
        matchEffects.destroy()
        guide.destroy()
        paletteWarmup.cancel()
        paletteBuild?.cancel()
        paletteBuild = null
        paletteRequested = false
        audioLoad?.cancel()
        audioLoad = null
        splashFx.destroy()
        spatialPalette3D.destroy()
        worldAtmosphereFx.destroy()
        renderer.clearAll()
        surfaceCanvas.clearAll()
        soundManager.release()
    }

    private fun triggerSpiritHit(spiritId: String) {
        val (pos, burst) = aiSpiritSystem.hitSpirit(spiritId, paintLegacyVertexBurst = false) ?: return
        battleStateMachine.hit(if(burst) 3 else 1)
        pulse()
        val playerColor = battleStateMachine.state.value.teamPreset.playerColor
        if (burst) {
            battleStateMachine.recordSpiritBurst()
            stampOmnidirectionalSplatoonBurst(
                origin = pos,
                rayCount = 10,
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
        direct: TerritoryTactics.Spot? = null,
    ) {
        val twoPi = (PI * 2.0).toFloat()
        var stamped = 0
        // A challenge replaces one random splash, keeping the same geometry and scoring budget.
        if (direct != null && surfaceCanvas.buffer.addMatchPatch(direct.point, direct.normal, splatRadius,
                color, owner, direct.category, latestEyeOrigin, surfaceProbe) > 0) stamped++
        // Always probe straight downward first so floor beneath the spirit is reliably painted
        val downHit = paintEngine.raycast(origin, Vec3f(0f, -1f, 0f), maxDistance = 2.6f)
        if (downHit != null) {
            surfaceCanvas.buffer.addMatchPatch(downHit.position,downHit.normal,splatRadius*1.15f,
                color,owner,downHit.semanticCategory,latestEyeOrigin,surfaceProbe)
            stamped++
        }
        val radialCount = if (direct == null) rayCount else rayCount - 1
        for (i in 0 until radialCount) {
            val az = twoPi * i / radialCount + sprayRandom.nextFloat() * 0.4f
            val pitch = -0.65f + sprayRandom.nextFloat() * 0.95f
            val dir = Vec3f(cos(az), pitch, sin(az)).normalized()
            val hit = paintEngine.raycast(origin, dir, maxDistance = 2.4f) ?: continue
            surfaceCanvas.buffer.addMatchPatch(hit.position,hit.normal,
                splatRadius*(.70f+sprayRandom.nextFloat()*.45f),color,owner,hit.semanticCategory,
                latestEyeOrigin,surfaceProbe)
            stamped++
        }
        if (stamped > 0) {
            paintEngine.syncFineSurfaceCoverage(surfaceCanvas.buffer)
            syncUndoAndUsageState()
        }
    }

    private fun onBattleFinished(title: String) {
        clearActiveSpatialPointerHold()
        surfaceCanvas.buffer.breakStrokeChain()
        _windowCommands.tryEmit(SpatialWindowCommand.CloseToolboxWindow)
        val result = battleState.value.lastResult ?: return
        if(!battleState.value.precision) territory.frame(battleStateMachine.elapsed,result.playerPercent,result.aiPercent,final=true)
        review.value=MatchReview(notes.toList(),territory.history(),matchBest)
        clearArena()
        if (result.options.partnership!=Partnership.SOLO) room.settled()
        val next = _book.value.add(result)
        if (next!=_book.value) {
            _book.value = next
            preferences()?.edit()?.putString("matchBook",next.encode())?.apply()
        }
        if (!result.options.practice && result.winner==BattleWinner.PLAYER) {
            splashFx.emitVictoryConfetti()
            soundManager.playAt(SpatialSoundManager.SoundEffect.VICTORY, latestEyeOrigin+latestEyeForward)
        } else soundManager.accent(SpatialSoundManager.SoundEffect.END)
        Log.i("BlankCanvasPerf", "battle=finished triangles=${surfaceCanvas.buffer.activeTriangleCount}")
        _statusBanner.value = if(result.options.practice) "练习完成" else "对战结束 · $title"
        _resultTab.value = ResultWindowTab.BATTLE_SUMMARY
        _windowCommands.tryEmit(SpatialWindowCommand.OpenResultWindow(ResultWindowTab.BATTLE_SUMMARY))
    }

    private fun syncGunColor() {
        val color = currentActivePaintColor()
        val isEraser = _appMode.value == AppMode.CREATIVE && (temporaryEraserHeld || _selectedColor.value.isEraser)
        paintGun.setActiveColor(color, isEraser)
        otherGun?.setActiveColor(color, isEraser)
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
