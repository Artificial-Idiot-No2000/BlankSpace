package com.blankcanvas.spatial.ui.stage

import android.util.Log
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import com.blankcanvas.spatial.core.paint.SavePhase
import com.blankcanvas.spatial.core.HandSession
import com.blankcanvas.spatial.core.HandFrames
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.alpha
import com.blankcanvas.spatial.core.paint.CanvasTool
import com.blankcanvas.spatial.core.paint.BoardTask
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.blankcanvas.spatial.WINDOW_RESULT_ID
import com.blankcanvas.spatial.WINDOW_RESULT_TAG
import com.blankcanvas.spatial.WINDOW_TOOLBOX_ID
import com.blankcanvas.spatial.WINDOW_TOOLBOX_TAG
import com.blankcanvas.spatial.core.QuickAction
import com.blankcanvas.spatial.core.DockPlane
import com.blankcanvas.spatial.core.palette.SpatialPalette3D
import com.pico.spatial.ui.platform.HandController
import com.pico.spatial.ui.platform.HandControllerHapticType
import com.pico.spatial.ui.platform.LocalHandControllerHaptic
import com.blankcanvas.spatial.core.BlankCanvasCoordinator
import com.blankcanvas.spatial.core.RoomAccess
import com.blankcanvas.spatial.core.scan.CuePhase
import com.blankcanvas.spatial.core.scan.FocusStage
import com.blankcanvas.spatial.core.scan.FocusState
import com.blankcanvas.spatial.core.scan.DepthHint
import com.blankcanvas.spatial.core.scan.DetailMode
import com.blankcanvas.spatial.core.scan.ScanCue
import com.blankcanvas.spatial.core.scan.WalkStep
import com.blankcanvas.spatial.core.BlankCanvasFrameSystem
import com.blankcanvas.spatial.core.SpatialWindowCommand
import com.blankcanvas.spatial.core.paint.BrushSizeRange
import com.blankcanvas.spatial.core.paint.EraserTool
import com.blankcanvas.spatial.core.battle.AppMode
import com.blankcanvas.spatial.core.battle.BattlePhase
import com.blankcanvas.spatial.core.gun.GunHoldSource
import com.blankcanvas.spatial.core.mesh.MeshSourceMode
import com.blankcanvas.spatial.core.mesh.ScanGuideState
import com.blankcanvas.spatial.core.mesh.SemanticCategory
import com.blankcanvas.spatial.core.mesh.SemanticHudGroup
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.PanelContact
import com.blankcanvas.spatial.ui.theme.*
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.AnchorComponent
import com.pico.spatial.core.ecs.AnchorEntity
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.ViewCoordinateSpace
import com.pico.spatial.core.ecs.anchor.AnchorTarget
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.controller.ControllerActionData
import com.pico.spatial.tracking.controller.ControllerTrackingProvider
import com.pico.spatial.tracking.controller.ControllerTrackingData
import com.pico.spatial.tracking.hand.HandTrackingProvider
import com.pico.spatial.tracking.hand.HandTrackingData
import com.pico.spatial.ui.foundation.content.AttachmentPanelStyle
import com.pico.spatial.ui.platform.MaterialHighlight
import com.blankcanvas.spatial.core.gun.HandTool
import com.blankcanvas.spatial.core.gun.HandBarrel
import com.blankcanvas.spatial.core.gun.ControllerTriggerGate
import com.blankcanvas.spatial.core.paint.PaintSpace
import com.pico.spatial.tracking.hmd.HMDTrackingProvider
import com.pico.spatial.tracking.hmd.HMDTrackingData
import com.pico.spatial.tracking.DataProvider
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.dsl.registerSystem
import com.pico.spatial.ui.foundation.dsl.unregisterSystem
import com.pico.spatial.ui.foundation.gesture.TargetEntity
import com.pico.spatial.ui.foundation.gesture.detectSpatialPointerEvent
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.platform.Material
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private const val TAG = "BlankCanvasStage"
private const val DRAW_DOCK_Y = -0.32f
private const val PANEL_DOCK_Y = -0.39f
private const val WRIST = "blankcanvas_wrist"
private const val OBJECT_MENU="blankcanvas_surface_actions"
private const val WHEEL = "blankcanvas_wheel"
private const val ATTACHMENT_RETICLE = "blankcanvas_aim_reticle"
private const val ATTACHMENT_BATTLE_HUD = "blankcanvas_battle_hud"

// Re-check the live state on click. A button left over from a previous
// scene must never dismiss a permission window, a result or a lesson.
private fun canRecallScanningRoom(inStage: Boolean): Boolean {
    val studio = BlankCanvasCoordinator
    return !inStage && studio.studioActive && studio.tracksRealRoom &&
        !studio.isSpaceLocked.value && studio.isScanning.value &&
        !studio.isToolboxMounted && !studio.isResultMounted && !studio.tour.overlay &&
        !studio.permissionPanelOpen.value && studio.assembly.value == 0 &&
        !studio.focus.value.active && !studio.focusing.value && !studio.viewer.open &&
        !studio.motion.blocked && !studio.motion.selecting.value && !studio.diorama.value &&
        !studio.console.value && !studio.wheelOpen.value &&
        studio.appMode.value == AppMode.CREATIVE && studio.battleState.value.phase == BattlePhase.IDLE
}

private fun ScanMenuRecall.onControllerMenu(inStage: Boolean, recallOnly: Boolean = false) {
    // Read live state on the main thread. The controller listener outlives recompositions.
    val studio = BlankCanvasCoordinator
    val action = press(
        nowMs = android.os.SystemClock.elapsedRealtime(),
        headsetRoom = !inStage && studio.tracksRealRoom,
        locked = studio.isSpaceLocked.value,
        toolboxMounted = studio.isToolboxMounted,
        permissionPanel = studio.permissionPanelOpen.value,
        assembling = studio.assembly.value != 0,
        focusing = studio.focus.value.active,
        creativeIdle = studio.appMode.value == AppMode.CREATIVE &&
            studio.battleState.value.phase == BattlePhase.IDLE,
        otherInteraction = studio.viewer.open || studio.motion.blocked || studio.motion.selecting.value,
    )
    when (action) {
        ScanMenuRecall.Action.TOGGLE -> if (!recallOnly) studio.toggleToolboxWindow()
        ScanMenuRecall.Action.IGNORE -> Unit
        ScanMenuRecall.Action.OPEN_ROOM -> {
            val welcome = studio.tour.overlay
            val result = studio.isResultMounted
            Log.i("StudioHealth", "scanMenu welcome=$welcome result=$result")
            if (result) studio.closeResultWindow()
            if (welcome) studio.enterStudio(false)
            studio.setToolboxPageIndex(3) // Page.ROOM
            studio.openToolboxWindow()
        }
    }
}

/**
 * Full Space 3D Stage hosting:
 * - Dual-layer white-outline room world ([BlankCanvasCoordinator.renderer])
 * - Glowing 3D AI Paint Spirits ([BlankCanvasCoordinator.aiSpiritSystem])
 * - Pooled 3D paint splash & victory confetti FX ([BlankCanvasCoordinator.splashFx])
 * - Spatial audio emitters ([BlankCanvasCoordinator.soundManager])
 * - Continuous spatial ray/pointer & tap painting on both PICO Space Pro and PICO Emulator
 * - Multi-window lifecycle management opening the Toolbox, HUD, and on-demand Result windows.
 */
@Composable
fun BlankCanvasStage() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val spatialNavigator = LocalSpatialNavigator.current
    // AEMU pays for creating an extra compositor window on every summon. Reuse the same
    // head-anchored panel as the welcome screen and radial dial. Headsets retain movable windows.
    val inStage=BlankCanvasCoordinator.simulatedHardware
    var inlineTools by remember { mutableStateOf(false) }
    var inlineResult by remember { mutableStateOf(false) }

    val tour by BlankCanvasCoordinator.tour.state.collectAsState()
    val systemPanel by BlankCanvasCoordinator.permissionPanelOpen.collectAsState()
    val roomAccess by BlankCanvasCoordinator.roomAccess.state.collectAsState()
    val failedStart = BlankCanvasCoordinator.roomAccess.failedStart.collectAsState().value
    val appMode by BlankCanvasCoordinator.appMode.collectAsState()
    val selectedColor by BlankCanvasCoordinator.selectedColor.collectAsState()
    val battleState by BlankCanvasCoordinator.battleState.collectAsState()
    // Timer ticks must not recompose the entire SpatialView or invalidate the input dock.
    val battlePhase by remember { derivedStateOf { battleState.phase } }
    val battleTeam by remember { derivedStateOf { battleState.teamPreset } }
    val statusBanner by BlankCanvasCoordinator.statusBanner.collectAsState()
    val brushType by BlankCanvasCoordinator.brushType.collectAsState()
    val radius by BlankCanvasCoordinator.brushRadiusMeters.collectAsState()
    val semanticFill by BlankCanvasCoordinator.semanticFillEnabled.collectAsState()
    val wholeFill by BlankCanvasCoordinator.wholeObjectFill.collectAsState()
    val canRedo by BlankCanvasCoordinator.canRedo.collectAsState()
    val isSpaceLocked by BlankCanvasCoordinator.isSpaceLocked.collectAsState()
    var showStatus by remember { mutableStateOf(false) }
    val heldBy by BlankCanvasCoordinator.gunHoldSource.collectAsState()
    LaunchedEffect(statusBanner, isSpaceLocked) {
        showStatus = true
        delay(3200L)
        showStatus = false
    }
    val isScanning by BlankCanvasCoordinator.isScanning.collectAsState()
    val scanGuideState by BlankCanvasCoordinator.scanGuideState.collectAsState()
    val assembly by BlankCanvasCoordinator.assembly.collectAsState()
    val focus by BlankCanvasCoordinator.focus.collectAsState()
    var choosingItem by remember(focus.stage) { mutableStateOf(false) }
    val fusing by BlankCanvasCoordinator.fusing.collectAsState()
    val toolOptions by BlankCanvasCoordinator.tools.collectAsState()
    val recovery by BlankCanvasCoordinator.recovery.collectAsState()
    val welcomeToastText by BlankCanvasCoordinator.welcomeToastText.collectAsState()
    val offerReview by BlankCanvasCoordinator.offerReview.collectAsState()
    val objectCount by BlankCanvasCoordinator.pendingObjects.collectAsState()
    val canvasOpacityMode by BlankCanvasCoordinator.canvasOpacityMode.collectAsState()
    val canUndo by BlankCanvasCoordinator.canUndo.collectAsState()
    val isPalette3DVisible by BlankCanvasCoordinator.isPalette3DVisible.collectAsState()
    val paletteOpening by BlankCanvasCoordinator.paletteOpening.collectAsState()

    var spatialViewContent by remember { mutableStateOf<SpatialViewContent?>(null) }

    val hmdProvider = remember { HMDTrackingProvider() }
    val controllerProvider = remember { ControllerTrackingProvider() }
    val handProvider = remember { HandTrackingProvider() }
    val handFrames = remember { HandFrames<HandTrackingData> { android.os.SystemClock.uptimeMillis() } }
    val controllerFrames = remember { HandFrames<ControllerTrackingData> { android.os.SystemClock.uptimeMillis() } }
    val controllerGate = remember { ControllerTriggerGate() }
    val fingers = remember { TrackedFingers() }
    val diorama = remember { DioramaPreview() }
    val inDiorama by BlankCanvasCoordinator.diorama.collectAsState()
    var handTool by remember { mutableStateOf(HandTool.GUN) }
    var choosingHandTool by remember { mutableStateOf(false) }
    val handsAllowed by BlankCanvasCoordinator.handsAllowed.collectAsState()
    val session = BlankCanvasCoordinator.handSession
    val handStatus by session.status.collectAsState()
    val handAttempt by session.restart.collectAsState()
    var resumed by remember(lifecycleOwner) { mutableStateOf(lifecycleOwner.lifecycle.currentState == Lifecycle.State.RESUMED) }
    LaunchedEffect(handProvider, handsAllowed, resumed, handAttempt) {
        if (handsAllowed && resumed) session.track(handProvider, handFrames)
    }
    val latestControllerAction = remember { java.util.concurrent.atomic.AtomicReference<ControllerActionData?>(null) }
    val prevMenuButtonPressed = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    val prevUndoButtonPressed = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    val surfaceMenu = remember { java.util.concurrent.atomic.AtomicReference<Entity?>(null) }
    val boardTask by BlankCanvasCoordinator.boards.task.collectAsState()
    val armed by BlankCanvasCoordinator.contextArmed.collectAsState()
    val atObject by BlankCanvasCoordinator.contextHit.collectAsState()
    val console by BlankCanvasCoordinator.console.collectAsState()
    val focusing by BlankCanvasCoordinator.focusing.collectAsState()
    val fade by androidx.compose.animation.core.animateFloatAsState(if(focusing) .12f else 1f,
        animationSpec=androidx.compose.animation.core.tween(if(focusing) 240 else 140),label="dock")
    val wristEntity = remember { java.util.concurrent.atomic.AtomicReference<Entity?>(null) }
    val controls by BlankCanvasCoordinator.controls.collectAsState()
    val wheel by BlankCanvasCoordinator.wheelOpen.collectAsState()
    val openTools by BlankCanvasCoordinator.toolboxShown.collectAsState()
    val openResult by BlankCanvasCoordinator.resultShown.collectAsState()
    val canChooseHandTool = !inDiorama && !inStage && handStatus == HandSession.Status.READY && handsAllowed &&
        isSpaceLocked && appMode == AppMode.CREATIVE && !openTools && !openResult && !controls.hideDock &&
        !console && !armed && atObject == null && !semanticFill &&
        !tour.opening && !focus.active && boardTask == null && toolOptions.tool == CanvasTool.BRUSH
    LaunchedEffect(canChooseHandTool) {
        if (!canChooseHandTool) choosingHandTool = false
    }
    // Refresh only when the actual guidance changes, including an input-device switch.
    val eraserReady = isSpaceLocked && appMode == AppMode.CREATIVE && selectedColor.isEraser &&
        !openTools && !openResult && !inDiorama && !tour.opening && !focus.active && boardTask == null
    val erasing = if (eraserReady && resumed) eraserHint(
        heldBy, handTool, toolOptions, inStage, handsAllowed && handStatus == HandSession.Status.READY,
        isPalette3DVisible, semanticFill, controls.hideDock,
    ) else null
    LaunchedEffect(erasing) {
        if (erasing != null) BlankCanvasCoordinator.showWelcomeToast(erasing, 5200L)
    }
    val haptic = LocalHandControllerHaptic.current
    DisposableEffect(haptic) {
        BlankCanvasCoordinator.feedback = {
            val source = BlankCanvasCoordinator.gunHoldSource.value
            if (source == GunHoldSource.CONTROLLER_RIGHT || source == GunHoldSource.CONTROLLER_LEFT) {
                runCatching { haptic.feedback(HandControllerHapticType.Press,
                    if (source == GunHoldSource.CONTROLLER_LEFT) HandController.Left else HandController.Right) }
            }
        }
        onDispose { BlankCanvasCoordinator.feedback = null }
    }
    val dockEntity = remember { java.util.concurrent.atomic.AtomicReference<Entity?>(null) }
    val headAnchor = remember {
        AnchorEntity(AnchorTarget.createCameraTarget()).apply {
            setName("BlankCanvasHeadAnchor")
            // Pull HUD closer (-0.62m with 0.72x scale) so nearby lamps/walls never slice through HUD text
            components[AnchorComponent::class.java]?.apply {
                positionOffset = Vector3(0f, 0f, -0.62f)
            }
            components[TransformComponent::class.java]?.apply {
                setScaleVector(Vector3(0.72f, 0.72f, 0.72f))
            }
        }
    }
    // Maps OpenXR World Space (fromEntity = null: MeshAnchor, HMD, Hand, Controller)
    // 1:1 into SpatialView's 3D Stage space via Entity.convertPositionFrom / convertRotationFrom.
    // An identity sibling tracks Stage space without relying on the SDK's internal origin.
    val stageOrigin = remember {
        Entity().apply {
            setName("BlankCanvasStageReference")
            components.set(TransformComponent())
        }
    }
    val worldRootEntity = remember {
        Entity().apply {
            setName("BlankCanvasOpenXRWorldRoot")
            components.set(TransformComponent())
        }
    }
    val lastAlignedWorldPos = remember { java.util.concurrent.atomic.AtomicReference<Vector3?>(null) }
    val lastAlignedWorldRot = remember { java.util.concurrent.atomic.AtomicReference<Quat?>(null) }
    val lastAlignedWorldScale = remember { java.util.concurrent.atomic.AtomicReference<Vector3?>(null) }

    val buttonScope = androidx.compose.runtime.rememberCoroutineScope()
    val scanMenu = remember { ScanMenuRecall() }
    val scanWrist = remember { ScanWrist() }
    var mounts by remember { mutableStateOf<ScanPanelMounts?>(null) }
    var rescueTried by remember { mutableStateOf(false) }
    // A separately hosted window still accepts a system pinch without raw hand access.
    // Only offer it automatically on confirmed missing entities, never elapsed time alone.
    val missing = !inStage && !rescueTried && resumed && !systemPanel && !openTools && !openResult &&
        !isSpaceLocked && isScanning && assembly == 0 && mounts?.missing(tour.opening) == true
    LaunchedEffect(missing, tour.opening) {
        if (missing) {
            delay(1600L)
            if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                rescueTried = true
                scanMenu.onControllerMenu(inStage, recallOnly = true)
            }
        }
    }
    // Open Toolbox + HUD multi-window workspace & manage lifecycle
    DisposableEffect(lifecycleOwner) {
        BlankCanvasCoordinator.attachContext(context)
        BlankCanvasCoordinator.beginWelcome()
        registerSystem<BlankCanvasFrameSystem>()
        val actionListener = object : ControllerTrackingProvider.ControllerActionListener {
            override fun onControllerAction(actionData: ControllerActionData) {
                if (!BlankCanvasCoordinator.studioActive) return
                latestControllerAction.set(actionData)
                val menuPressed = (actionData.right?.bButtonPressed == true) ||
                    (actionData.left?.yButtonPressed == true)
                val wasMenuPressed = prevMenuButtonPressed.getAndSet(menuPressed)
                // A / X button -> Instant Undo without opening Toolbox
                val undoPressed = (actionData.right?.aButtonPressed == true) ||
                    (actionData.left?.xButtonPressed == true)
                val wasUndoPressed = prevUndoButtonPressed.getAndSet(undoPressed)
                val toggleMenu = menuPressed && !wasMenuPressed
                val stepBack = undoPressed && !wasUndoPressed
                if (toggleMenu || stepBack) {
                    // The tracking callback may be delivered outside the scene's main thread.
                    buttonScope.launch(kotlinx.coroutines.Dispatchers.Main.immediate) {
                        if (!lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@launch
                        if (BlankCanvasCoordinator.diorama.value) {
                            if (toggleMenu) BlankCanvasCoordinator.exitDiorama()
                            else if (stepBack) diorama.adjust(DioramaPreview.Step.RESET)
                            return@launch
                        }
                        if (toggleMenu) scanMenu.onControllerMenu(inStage)
                        if (stepBack) BlankCanvasCoordinator.undoLastStroke()
                    }
                }

                // Grip roles and handedness are resolved together on the scene thread.
            }
        }
        // A new tracking observation is a stronger freshness signal than rereading
        // the previous pose from a render callback after a long frame.
        val poseListener = object : DataProvider.DataListener<HMDTrackingData> {
            override fun onProvideData(data: HMDTrackingData) {
                if (!BlankCanvasCoordinator.samplingDepth || !BlankCanvasCoordinator.studioActive) return
                val hmd=data.hmdPose ?: return
                val p=hmd.position
                val f=hmd.rotation.rotateVector(Vector3(0f,0f,-1f))
                val u=hmd.rotation.rotateVector(Vector3(0f,1f,0f))
                val sample=com.blankcanvas.spatial.core.scan.DepthPose(
                    android.os.SystemClock.elapsedRealtime(),Vec3f(p.x,p.y,p.z),
                    Vec3f(f.x,f.y,f.z),Vec3f(u.x,u.y,u.z))
                if (sample.valid() && BlankCanvasCoordinator.samplingDepth && BlankCanvasCoordinator.studioActive)
                    BlankCanvasCoordinator.depthPose=sample
            }
        }
        if (!BlankCanvasCoordinator.simulatedHardware) runCatching { hmdProvider.addListener(poseListener) }
        runCatching { hmdProvider.start() }
        runCatching {
            controllerProvider.addControllerActionListener(actionListener)
            if (!inStage) controllerFrames.subscribe(controllerProvider)
            controllerProvider.start()
        }


        val openMainPanels = {
            if (!inStage && BlankCanvasCoordinator.isToolboxMounted) {
                runCatching {
                    spatialNavigator.openWindowContainer(
                        id = WINDOW_TOOLBOX_ID,
                        tag = WINDOW_TOOLBOX_TAG,
                    )
                }
            }
        }

        openMainPanels()

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    resumed = true
                    BlankCanvasCoordinator.onStudioActive(true)
                    if (!inStage) BlankCanvasCoordinator.notifyUiInteraction(320L)
                    openMainPanels()
                }
                Lifecycle.Event.ON_PAUSE -> {
                    resumed = false
                    scanMenu.reset()
                    scanWrist.clear()
                    BlankCanvasCoordinator.onStudioActive(false)
                    BlankCanvasCoordinator.checkpoint()
                    fingers.clear()
                    diorama.release()
                    controllerGate.sample(null, null)
                    choosingHandTool = false
                    // Debounce menu and undo if the player held a button through the system UI.
                    if (!inStage) {
                        prevMenuButtonPressed.set(true)
                        prevUndoButtonPressed.set(true)
                    }
                    BlankCanvasCoordinator.resetControllerState()
                    BlankCanvasCoordinator.clearActiveSpatialPointerHold()
                    BlankCanvasCoordinator.setTemporaryEraserHeld(false)
                    latestControllerAction.set(null)
                    runCatching {
                        spatialNavigator.closeWindowContainer(WINDOW_TOOLBOX_ID, WINDOW_TOOLBOX_TAG)
                    }
                    runCatching {
                        spatialNavigator.closeWindowContainer(WINDOW_RESULT_ID, WINDOW_RESULT_TAG)
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            BlankCanvasCoordinator.onStudioActive(false)
            BlankCanvasCoordinator.framePoseSync = null
            lifecycleOwner.lifecycle.removeObserver(observer)
            runCatching { unregisterSystem<BlankCanvasFrameSystem>() }
            if (!BlankCanvasCoordinator.simulatedHardware) runCatching { hmdProvider.removeListener(poseListener) }
            runCatching { hmdProvider.stop() }
            runCatching { controllerFrames.unsubscribe(controllerProvider) }
            runCatching {
                controllerProvider.removeControllerActionListener(actionListener)
                controllerProvider.stop()
            }

            dockEntity.set(null)
            BlankCanvasCoordinator.cleanupStage()
        }
    }

    // Listen for cross-window open/close commands (e.g. Battle finished -> open Result window)
    LaunchedEffect(spatialNavigator) {
        BlankCanvasCoordinator.windowCommands.collect { command ->
            Log.i("BlankCanvasPerf","window event=${command.javaClass.simpleName} embedded=$inStage")
            if(inStage) {
                when(command) {
                    is SpatialWindowCommand.OpenResultWindow -> {
                        inlineTools=false
                        inlineResult=true
                        BlankCanvasCoordinator.setSpatialPalette3DVisible(false)
                    }
                    SpatialWindowCommand.CloseResultWindow -> inlineResult=false
                    SpatialWindowCommand.CloseToolboxWindow -> inlineTools=false
                    SpatialWindowCommand.ToggleToolboxWindow,SpatialWindowCommand.OpenToolboxWindow -> {
                        inlineResult=false
                        inlineTools=command==SpatialWindowCommand.OpenToolboxWindow || !inlineTools
                        if(inlineTools) BlankCanvasCoordinator.setSpatialPalette3DVisible(false)
                    }
                }
                BlankCanvasCoordinator.notifyUiInteraction(240L)
                return@collect
            }
            when (command) {
                is SpatialWindowCommand.OpenResultWindow -> {
                    BlankCanvasCoordinator.dismissPaletteForPanel()
                    runCatching {
                        spatialNavigator.openWindowContainer(
                            id = WINDOW_RESULT_ID,
                            tag = WINDOW_RESULT_TAG,
                        )
                    }
                }
                SpatialWindowCommand.CloseResultWindow -> {
                    runCatching {
                        spatialNavigator.closeWindowContainer(
                            id = WINDOW_RESULT_ID,
                            tag = WINDOW_RESULT_TAG,
                        )
                    }
                }
                SpatialWindowCommand.OpenToolboxWindow -> {
                    BlankCanvasCoordinator.notifyUiInteraction(380L)
                    BlankCanvasCoordinator.dismissPaletteForPanel()
                    runCatching {
                        if (BlankCanvasCoordinator.isToolboxMounted) {
                            // Always force-resummon to current eye center when user explicitly taps "打开菜单"
                            // (handles dragged-away, wall-occluded, minimized, or stale-anchor windows cleanly!)
                            spatialNavigator.closeWindowContainer(WINDOW_TOOLBOX_ID, WINDOW_TOOLBOX_TAG)
                            var waitedMs = 0L
                            while (BlankCanvasCoordinator.isToolboxMounted && waitedMs < 480L) {
                                delay(30L)
                                waitedMs += 30L
                            }
                            delay(90L)
                        }
                        if (!lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@runCatching
                        BlankCanvasCoordinator.recordToolboxSpawnPose()
                        spatialNavigator.openWindowContainer(WINDOW_TOOLBOX_ID, WINDOW_TOOLBOX_TAG)

                        // Self-healing fallback: if PICO WorldSpace kept a stale minimized/zombie container
                        // while Compose was disposed, force-close and re-open cleanly so the button NEVER deadlocks!
                        var openWaitMs = 0L
                        while (!BlankCanvasCoordinator.isToolboxMounted && openWaitMs < 360L) {
                            delay(40L)
                            openWaitMs += 40L
                        }
                        if (!BlankCanvasCoordinator.isToolboxMounted &&
                            lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                            Log.w(TAG, "Toolbox did not mount on first open; force-cycling WindowContainer")
                            spatialNavigator.closeWindowContainer(WINDOW_TOOLBOX_ID, WINDOW_TOOLBOX_TAG)
                            delay(220L)
                            if (!lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) ||
                                BlankCanvasCoordinator.isToolboxMounted) return@runCatching
                            BlankCanvasCoordinator.recordToolboxSpawnPose()
                            spatialNavigator.openWindowContainer(WINDOW_TOOLBOX_ID, WINDOW_TOOLBOX_TAG)
                        }
                        Log.i(TAG, "Toolbox window summoned to current FOV center (mounted=${BlankCanvasCoordinator.isToolboxMounted})")
                    }.onFailure {
                        Log.w(TAG, "Failed to open Toolbox window: ${it.message}")
                    }
                }
                SpatialWindowCommand.CloseToolboxWindow -> {
                    BlankCanvasCoordinator.setUiSurfaceHovered("toolbox_window", false)
                    runCatching {
                        spatialNavigator.closeWindowContainer(WINDOW_TOOLBOX_ID, WINDOW_TOOLBOX_TAG)
                    }
                }
                SpatialWindowCommand.ToggleToolboxWindow -> {
                    BlankCanvasCoordinator.notifyUiInteraction(380L)
                    runCatching {
                        if (BlankCanvasCoordinator.isToolboxMounted) {
                            if (BlankCanvasCoordinator.shouldResummonToolboxToCenter()) {
                                BlankCanvasCoordinator.dismissPaletteForPanel()
                                spatialNavigator.closeWindowContainer(WINDOW_TOOLBOX_ID, WINDOW_TOOLBOX_TAG)
                                var waitedMs = 0L
                                while (BlankCanvasCoordinator.isToolboxMounted && waitedMs < 480L) {
                                    delay(30L)
                                    waitedMs += 30L
                                }
                                delay(90L)
                                BlankCanvasCoordinator.recordToolboxSpawnPose()
                                spatialNavigator.openWindowContainer(WINDOW_TOOLBOX_ID, WINDOW_TOOLBOX_TAG)
                            } else {
                                spatialNavigator.closeWindowContainer(WINDOW_TOOLBOX_ID, WINDOW_TOOLBOX_TAG)
                            }
                        } else {
                            BlankCanvasCoordinator.dismissPaletteForPanel()
                            BlankCanvasCoordinator.recordToolboxSpawnPose()
                            spatialNavigator.openWindowContainer(WINDOW_TOOLBOX_ID, WINDOW_TOOLBOX_TAG)
                        }
                    }
                }
            }
        }
    }

    // Frame-locked VSync pose synchronization (runs directly inside BlankCanvasFrameSystem.update()
    // so worldRootEntity is NEVER dirtied redundantly and gun/HMD poses have zero 16ms coroutine judder).
    DisposableEffect(hmdProvider, controllerProvider, handProvider) {
        var dockY = DRAW_DOCK_Y
        var dockZ=0f
        var dockPitch=0f
        var anchored:Vec3f?=null
        var wristPoint: Vec3f? = null
        var reportAfter = 0L
        // The compositor's gaze hover can be elsewhere while a hand barrel crosses the dock.
        // Reject only a ray that actually reaches it, preserving a nearer board or wall.
        val crossesDock: (HandBarrel) -> Boolean = check@{ pose ->
            val dock = dockEntity.get() ?: return@check false
            if (BlankCanvasCoordinator.appMode.value != AppMode.CREATIVE) return@check false
            fun local(p: Vec3f): Vec3f {
                val v = dock.convertPositionFrom(Vector3(p.x,p.y,p.z), worldRootEntity)
                return Vec3f(v.x,v.y,v.z)
            }
            val options = BlankCanvasCoordinator.tools.value
            val length = when {
                pose.tool.reach > 0f -> pose.tool.reach + .024f
                options.space == PaintSpace.AIR -> options.reach
                else -> 2f
            }
            val o = pose.origin
            val w = if (BlankCanvasCoordinator.controls.value.hideDock) .036f else .27f
            val t = DockPlane.fraction(local(o), local(o + pose.direction*length), w, .025f)
            t > 0f && (options.space == PaintSpace.AIR ||
                BlankCanvasCoordinator.handSurfaceDistance(o, pose.direction, t*length) == null)
        }
        BlankCanvasCoordinator.framePoseSync = {
            runCatching {
                // The system window handle intercepts rays just below an open panel.
                // Shift the whole dock once on each transition, retaining the canvas targets.
                val panel = BlankCanvasCoordinator.isToolboxMounted || BlankCanvasCoordinator.isResultMounted
                val prefs = BlankCanvasCoordinator.controls.value
                val targetY = when {
                    BlankCanvasCoordinator.diorama.value -> DRAW_DOCK_Y
                    panel -> PANEL_DOCK_Y
                    prefs.dockLow -> DRAW_DOCK_Y - .055f + prefs.dockHeight
                    else -> DRAW_DOCK_Y + prefs.dockHeight
                }.coerceAtLeast(-.408f)
                val targetZ=if(panel) 0f else prefs.dockDepth
                val pitch=if(panel) 0f else prefs.dockPitch
                if (targetY!=dockY || targetZ!=dockZ || pitch!=dockPitch) {
                    dockEntity.get()?.components?.get(TransformComponent::class.java)?.apply {
                        position=Vector3(0f,targetY,targetZ)
                        setQuaternion(Quat(Vector3(1f,0f,0f),pitch))
                        dockY=targetY;dockZ=targetZ;dockPitch=pitch
                    }
                }
                val frozen=BlankCanvasCoordinator.contextHit.value?.position
                if(frozen!=anchored) {
                    surfaceMenu.get()?.components?.get(TransformComponent::class.java)?.apply {
                        if(frozen==null) position=Vector3(0f,-100f,0f) else {
                            val eye=BlankCanvasCoordinator.latestEyeOrigin
                            val axis=(frozen-eye).normalized()
                            val distance=((frozen-eye).length()*.8f).coerceIn(.48f,.92f)
                            val lateral=axis.cross(Vec3f.UP).normalized()*(if(prefs.left) .12f else -.12f)
                            val at=eye+(axis+lateral+Vec3f.UP*(if(axis.y>.23f) -.16f else .16f))*distance
                            position=Vector3(at.x,at.y,at.z)
                            setQuaternion(SpatialPalette3D.lookRotationZ((eye-at).normalized()))
                            setScaleVector(Vector3(distance,distance,distance))
                        }
                        anchored=frozen
                    }
                }

                if (spatialViewContent != null) {
                    val worldOriginPos = stageOrigin.convertPositionFrom(Vector3(0f, 0f, 0f), null)
                    val worldOriginRot = stageOrigin.convertRotationFrom(Quat.identity(), null)
                    val worldOriginScale = stageOrigin.convertScaleFrom(Vector3(1f, 1f, 1f), null)
                    val prevP = lastAlignedWorldPos.get()
                    val prevR = lastAlignedWorldRot.get()
                    val prevS = lastAlignedWorldScale.get()
                    val posChanged = prevP == null ||
                        kotlin.math.abs(worldOriginPos.x - prevP.x) > 5e-4f ||
                        kotlin.math.abs(worldOriginPos.y - prevP.y) > 5e-4f ||
                        kotlin.math.abs(worldOriginPos.z - prevP.z) > 5e-4f
                    val rotChanged = prevR == null ||
                        kotlin.math.abs(worldOriginRot.x - prevR.x) > 5e-4f ||
                        kotlin.math.abs(worldOriginRot.y - prevR.y) > 5e-4f ||
                        kotlin.math.abs(worldOriginRot.z - prevR.z) > 5e-4f ||
                        kotlin.math.abs(worldOriginRot.w - prevR.w) > 5e-4f
                    val scaleChanged = prevS == null ||
                        kotlin.math.abs(worldOriginScale.x - prevS.x) > 5e-4f ||
                        kotlin.math.abs(worldOriginScale.y - prevS.y) > 5e-4f ||
                        kotlin.math.abs(worldOriginScale.z - prevS.z) > 5e-4f

                    if (posChanged || rotChanged || scaleChanged) {
                        lastAlignedWorldPos.set(worldOriginPos)
                        lastAlignedWorldRot.set(worldOriginRot)
                        lastAlignedWorldScale.set(worldOriginScale)
                        worldRootEntity.components[TransformComponent::class.java]?.apply {
                            position = worldOriginPos
                            setQuaternion(worldOriginRot)
                            setScaleVector(worldOriginScale)
                        }
                        Log.i(TAG, "Aligned OpenXR worldRoot: pos=$worldOriginPos rot=$worldOriginRot scale=$worldOriginScale")
                    }
                }

                hmdProvider.latestData?.hmdPose?.let { hmdPose ->
                    val eye = hmdPose.position
                    BlankCanvasCoordinator.latestEyeOrigin = Vec3f(eye.x, eye.y, eye.z)
                    val fwd = hmdPose.rotation.rotateVector(Vector3(0f, 0f, -1f))
                    BlankCanvasCoordinator.latestEyeForward = Vec3f(fwd.x, fwd.y, fwd.z).normalized()

                }

                val ctrlData = if (inStage) controllerProvider.latestData else controllerFrames.fresh(180L)?.value
                val ctrlAction = latestControllerAction.get()
                val availableRight = ctrlData?.right?.takeIf { isValidPose(it.position) }
                val leftCtrl = ctrlData?.left?.takeIf { isValidPose(it.position) }
                val rightCtrl = availableRight.takeUnless { prefs.left && leftCtrl != null }
                val sample = if (!inStage && BlankCanvasCoordinator.handsAllowed.value && session.ready)
                    handFrames.fresh() else null
                if (BlankCanvasCoordinator.diorama.value) {
                    scanWrist.clear()
                    if (wristPoint != null) {
                        wristEntity.get()?.components?.get(TransformComponent::class.java)?.position = Vector3(0f,-100f,0f)
                        BlankCanvasCoordinator.setUiSurfaceHovered(WRIST,false)
                        wristPoint = null
                    }
                    fingers.clear()
                    controllerGate.sample(null,null)
                    val gripL = leftCtrl?.position?.takeIf {
                        ctrlAction?.left?.let { a -> a.gripPressed || a.gripValue > .45f } == true
                    }?.let { Vec3f(it.x,it.y,it.z) }
                    val gripR = availableRight?.position?.takeIf {
                        ctrlAction?.right?.let { a -> a.gripPressed || a.gripValue > .45f } == true
                    }?.let { Vec3f(it.x,it.y,it.z) }
                    diorama.frame(sample, gripL, gripR)
                    return@runCatching
                }
                diorama.restore()
                fingers.track(sample.takeUnless { choosingHandTool }, handTool, crossesDock)
                val hasGun = fingers.active
                val usingLeft = rightCtrl == null && (leftCtrl != null || prefs.left)
                val connected = rightCtrl != null || leftCtrl != null
                val primary = if (hasGun || !connected && !inStage) null
                    else if (usingLeft) ctrlAction?.left else ctrlAction?.right
                val secondary = if (hasGun) null else if (usingLeft) ctrlAction?.right else ctrlAction?.left
                val pressed = primary?.let { it.triggerPressed || it.triggerValue > .35f }
                val triggerHeld = if (inStage) pressed == true else
                    controllerGate.sample(usingLeft.takeIf { connected && !hasGun }, pressed)
                if (!inStage && !hasGun && pressed == null && BlankCanvasCoordinator.wasTriggerHeld)
                    BlankCanvasCoordinator.noTrackedGun()
                val spare = if (usingLeft) availableRight?.position else leftCtrl?.position
                val palmMenu = fingers.wrist(sample, freeLeft = !prefs.left,
                    enabled = prefs.wrist && !panel && !choosingHandTool && !connected)
                val offhand = spare?.let { Vec3f(it.x,it.y,it.z) } ?: palmMenu
                val grip = secondary?.let { it.gripPressed || it.gripValue > .45f } == true && spare != null
                val primaryPosition=(if(usingLeft) leftCtrl else availableRight)?.position?.let { Vec3f(it.x,it.y,it.z) }
                val twoHand= !hasGun && BlankCanvasCoordinator.secondHand(grip,primaryPosition,offhand)
                BlankCanvasCoordinator.handleSticks(primary?.thumbstickPressed == true,primary?.thumbstickValue?.x ?: 0f,
                    primary?.thumbstickValue?.y ?: 0f,grip && !twoHand,offhand,usingLeft.takeIf { primary != null })
                BlankCanvasCoordinator.setTemporaryEraserHeld(primary?.let { it.gripPressed || it.gripValue>.45f } == true &&
                    BlankCanvasCoordinator.appMode.value == AppMode.CREATIVE && !BlankCanvasCoordinator.isPalette3DVisible.value)

                val eyeNow = BlankCanvasCoordinator.latestEyeOrigin
                // The world-root wrist stays reachable even if the head-locked
                // controls did not mount. A resting controller cannot move this button.
                val raised = if (sample != null && prefs.wrist && !hasGun &&
                    !choosingHandTool && canRecallScanningRoom(inStage)) {
                    val left = !prefs.left
                    val pose = if (left) sample.value.left else sample.value.right
                    scanWrist.update(pose.gunHand(),pose.wristPosition(),left,eyeNow,
                        sample.time,!BlankCanvasCoordinator.isUiPointerActive())
                } else {
                    scanWrist.clear()
                    null
                }
                val showWrist = !hasGun && !BlankCanvasCoordinator.motion.blocked && !BlankCanvasCoordinator.focusing.value && !BlankCanvasCoordinator.viewer.open && prefs.wrist && offhand != null && !grip && !panel &&
                    BlankCanvasCoordinator.isSpaceLocked.value && !BlankCanvasCoordinator.isPalette3DVisible.value &&
                    BlankCanvasCoordinator.appMode.value==AppMode.CREATIVE && offhand.y > eyeNow.y - (if(wristPoint==null) .32f else .39f) &&
                    (offhand-eyeNow).lengthSquared() in .035f..1.6f
                val anchor = raised ?: offhand?.takeIf { showWrist }
                if (anchor != null) {
                    val target = anchor + Vec3f(0f,.105f,0f)
                    val prior = wristPoint
                    val next = if (prior == null) target else prior + (target-prior)*.35f
                    if (prior==null || prior.distanceSquaredTo(next)>.000004f) {
                        wristEntity.get()?.components?.get(TransformComponent::class.java)?.apply {
                            position = Vector3(next.x,next.y,next.z)
                            setQuaternion(SpatialPalette3D.lookRotationZ((eyeNow-next).normalized()))
                            wristPoint = next
                        }
                    }
                } else if (wristPoint != null) {
                    wristEntity.get()?.components?.get(TransformComponent::class.java)?.position = Vector3(0f,-100f,0f)
                    BlankCanvasCoordinator.setUiSurfaceHovered(WRIST,false)
                    wristPoint = null
                }
                when {
                    hasGun -> {
                        fingers.draw()
                    }
                    rightCtrl != null && isValidPose(rightCtrl.position) -> {
                        BlankCanvasCoordinator.updateGunTrackingPose(
                            position = Vec3f(rightCtrl.position.x, rightCtrl.position.y, rightCtrl.position.z),
                            rotation = rightCtrl.rotation,
                            source = GunHoldSource.CONTROLLER_RIGHT,
                            isTriggerHeld = triggerHeld,
                        )
                    }
                    leftCtrl != null && isValidPose(leftCtrl.position) -> {
                        BlankCanvasCoordinator.updateGunTrackingPose(
                            position = Vec3f(leftCtrl.position.x, leftCtrl.position.y, leftCtrl.position.z),
                            rotation = leftCtrl.rotation,
                            source = GunHoldSource.CONTROLLER_LEFT,
                            isTriggerHeld = triggerHeld,
                        )
                    }
                    !BlankCanvasCoordinator.simulatedHardware -> {
                        BlankCanvasCoordinator.noTrackedGun()
                    }
                    else -> {
                        // First-person right-hand hold anchored smoothly to HMD pose for emulator
                        val pose = hmdProvider.latestData?.hmdPose
                        if (pose != null) {
                            val pos = pose.position
                            val rot = pose.rotation
                            val right = rot.rotateVector(Vector3(1f, 0f, 0f))
                            val up = rot.rotateVector(Vector3(0f, 1f, 0f))
                            val fwd = rot.rotateVector(Vector3(0f, 0f, -1f))
                            val lateral = if(prefs.left) -.21f else .21f
                            val gunPos = Vec3f(
                                pos.x + right.x * lateral - up.x * 0.17f + fwd.x * 0.36f,
                                pos.y + right.y * lateral - up.y * 0.17f + fwd.y * 0.36f,
                                pos.z + right.z * lateral - up.z * 0.17f + fwd.z * 0.36f,
                            )
                            val convergeYaw = Quat(Vector3(0f, 1f, 0f), if(prefs.left) -.06f else .06f)
                            BlankCanvasCoordinator.updateGunTrackingPose(
                                position = gunPos,
                                rotation = (rot * convergeYaw).normalize(),
                                source = GunHoldSource.HMD_ASSIST,
                                isTriggerHeld = false,
                            )
                        }
                    }
                }
            }.onFailure { error ->
                fingers.clear()
                scanWrist.clear()
                controllerGate.sample(null, null)
                BlankCanvasCoordinator.cancelShortcutWheel()
                if (BlankCanvasCoordinator.diorama.value) {
                    BlankCanvasCoordinator.exitDiorama()
                    runCatching { diorama.restore() }
                    BlankCanvasCoordinator.showWelcomeToast("暂时无法查看沙盘，已返回画室")
                }
                val now = android.os.SystemClock.uptimeMillis()
                if (now >= reportAfter) {
                    reportAfter = now + 5000L
                    Log.w("StudioHealth", "poseSync failed type=${error.javaClass.simpleName} at=${error.stackTrace.firstOrNull()}")
                }
                BlankCanvasCoordinator.noTrackedGun()
            }
        }
        onDispose {
            runCatching { diorama.restore() }
            BlankCanvasCoordinator.onStudioActive(false)
            BlankCanvasCoordinator.framePoseSync = null
        }
    }

    val activeIndicatorColor = remember(appMode, selectedColor, battleTeam) {
        val argb = if (appMode == AppMode.BATTLE) {
            battleTeam.playerArgb
        } else {
            selectedColor.argb
        }
        Color(argb)
    }

    fun stageHit(point: Vec3f): Vec3f? {
        val content = spatialViewContent ?: return null
        return runCatching {
            val stage = content.convertPosition(
                Vector3(point.x, point.y, point.z),
                ViewCoordinateSpace.Global,
                content.localSpatialCoordinateSpace,
            )
            val world = worldRootEntity.convertPositionFrom(stage, stageOrigin)
            Vec3f(world.x, world.y, world.z)
        }.getOrNull()
    }
    val motion = remember(context) {
        StrokeMotion { hit ->
            val dock = dockEntity.get() ?: return@StrokeMotion false
            runCatching {
                fun local(p: Vec3f): Vec3f {
                    val v = dock.convertPositionFrom(Vector3(p.x,p.y,p.z), worldRootEntity)
                    return Vec3f(v.x,v.y,v.z)
                }
                DockPlane.above(local(BlankCanvasCoordinator.latestEyeOrigin), local(hit))
            }.getOrDefault(false)
        }
    }
    SpatialView(
        modifier = Modifier
            .fillMaxSize()
            // A nested tap detector consumes the initial down before drag tracking starts.
            // Handle taps, holds and drags as a single pointer sequence.
            .observeMotion(motion, ::stageHit)
            .pointerInput(context) {
                var activePointer: androidx.compose.ui.input.pointer.PointerId? = null
                var keyPointer: androidx.compose.ui.input.pointer.PointerId? = null
                var previousHit: Vec3f? = null
                var tentative: Vec3f? = null
                var project = false
                fun toWorld(point: Vec3f): Vec3f? {
                    val aim = stageHit(point) ?: return null
                    return if (project) BlankCanvasCoordinator.projectPointer(aim) else aim
                }
                fun contact(hit: Vec3f, target: Entity?, nowMs: Long) {
                    BlankCanvasCoordinator.updateActiveSpatialPointerHold(hit, target, nowMs)
                    BlankCanvasCoordinator.handleSurfaceInteraction(hitPosition = hit, targetEntity = target)
                }
                // A cursor down can reach SpatialView before Compose delivers Enter to the dock.
                // Work in the attachment's own frame, including the user's height and tilt.
                // Test only the start of a simulated press. Do not add work to ordinary drag samples.
                fun throughDock(hit: Vec3f): Boolean {
                    val dock = dockEntity.get() ?: return false
                    if (BlankCanvasCoordinator.appMode.value != AppMode.CREATIVE ||
                        BlankCanvasCoordinator.controls.value.hideDock ||
                        BlankCanvasCoordinator.isResultMounted || BlankCanvasCoordinator.viewer.open) return false
                    return runCatching {
                        fun local(p: Vec3f): Vec3f {
                            val v = dock.convertPositionFrom(Vector3(p.x,p.y,p.z), worldRootEntity)
                            return Vec3f(v.x,v.y,v.z)
                        }
                        val from = local(BlankCanvasCoordinator.latestEyeOrigin)
                        val to = local(hit)
                        // The SDK can report an empty visual bound for a Compose-only attachment.
                        // In that case keep the safety area just inside the 592 x 56 dp row.
                        val extent = runCatching { dock.getVisualBounds(dock,false,false).halfExtent }.getOrNull()
                        val w = extent?.x?.takeIf { it in .15f.. .34f } ?: .233f
                        val h = extent?.y?.takeIf { it in .015f.. .044f } ?: .021f
                        DockPlane.covers(from, to, w, h)
                    }.getOrDefault(false)
                }
                fun finishStroke() {
                    if (activePointer == null) return
                    activePointer = null
                    previousHit = null
                    tentative = null
                    BlankCanvasCoordinator.clearActiveSpatialPointerHold()
                    BlankCanvasCoordinator.breakFineStrokeChain()
                }
                try {
                    detectSpatialPointerEvent(
                        context = context,
                        targetedToEntity = TargetEntity.any(),
                    ) { pointers ->
                        // Pinches on physical pigment keys are UI events. Consume
                        // their entire sequence including off-key drags and UP.
                        val heldKey = keyPointer
                        if (heldKey != null) {
                            if (pointers.none { it.pointerId == heldKey && it.pressed }) keyPointer = null
                            return@detectSpatialPointerEvent true
                        }
                        if (activePointer == null && BlankCanvasCoordinator.isPalette3DVisible.value) {
                            for (pointer in pointers) {
                                if (!pointer.pressed || motion.guard.captured(pointer.pointerId.value)) continue
                                val key = BlankCanvasCoordinator.spatialPalette3D.keyFor(pointer.targetedEntity)
                                    ?: continue
                                keyPointer = pointer.pointerId
                                BlankCanvasCoordinator.selectPaletteKey(key)
                                return@detectSpatialPointerEvent true
                            }
                        }
                        // System pinch positions may be gaze-selected. On a headset only a
                        // tracked muzzle can commit paint. Compose controls retain their own taps.
                        if (!BlankCanvasCoordinator.simulatedHardware && !BlankCanvasCoordinator.viewer.open)
                            return@detectSpatialPointerEvent false
                        val unavailable = BlankCanvasCoordinator.diorama.value || !BlankCanvasCoordinator.isSpaceLocked.value ||
                            BlankCanvasCoordinator.motion.blocked
                        if (unavailable || BlankCanvasCoordinator.isUiPointerActive()) {
                            if (BlankCanvasCoordinator.isSpatialEmulator) {
                                // Returning false leaves the panel's click alone but PICO will still
                                // report this pointer's later moves. Keep the entire UI drag off canvas.
                                // A passive hover or old cooldown alone does not own a new drawing.
                                for (pointer in pointers) {
                                    if (!pointer.pressed) continue
                                    if (unavailable || activePointer == pointer.pointerId ||
                                        motion.down?.takeIf { it.id == pointer.pointerId }?.viewPoint()
                                            ?.let(::stageHit)?.let(BlankCanvasCoordinator::projectPointer)
                                            ?.let(::throughDock) == true) {
                                        motion.guard.capture(pointer.pointerId.value)
                                    }
                                }
                            }
                            finishStroke()
                            return@detectSpatialPointerEvent false
                        }
                        var consumed = false
                        var anyPressed = false
                        val nowMs = java.lang.System.currentTimeMillis()
                        for (pointer in pointers) {
                            // Keep each gesture on one pointer. PICO can put its last position on UP.
                            if (activePointer != null && activePointer != pointer.pointerId) continue
                            if (!pointer.pressed && activePointer == null) continue
                            if (motion.guard.captured(pointer.pointerId.value)) continue
                            val target = pointer.targetedEntity
                            val isValidPaintTarget = target == null ||
                                BlankCanvasCoordinator.renderer.isCanvasEntity(target) ||
                                BlankCanvasCoordinator.aiSpiritSystem.resolveSpiritId(target) != null
                            if (!isValidPaintTarget) continue

                            project=BlankCanvasCoordinator.isSpatialEmulator &&
                                (target==null || BlankCanvasCoordinator.renderer.isCanvasEntity(target))
                            val viewHit = runCatching {
                                val p = pointer.position3D
                                if (project) StrokeGuard.screenPoint(p.x, p.y, p.z) else Vec3f(p.x, p.y, p.z)
                            }.getOrNull()
                            val hitWorld = viewHit?.let(::toWorld)
                            val starting = activePointer == null
                            if (pointer.pressed) {
                                if (project && activePointer == null && hitWorld != null && throughDock(hitWorld)) {
                                    motion.guard.capture(pointer.pointerId.value)
                                    BlankCanvasCoordinator.notifyUiInteraction(320L)
                                    continue
                                }
                                anyPressed = true
                                activePointer = pointer.pointerId
                                BlankCanvasCoordinator.markSpatialPointerConsumed(nowMs)
                            }
                            // An emulated press immediately after using a panel may still
                            // point at the dismissed button. Wait for one confirming sample
                            // only on that ray. No provisional paint, undo step or hold job.
                            if (project && starting) {
                                val panel = BlankCanvasCoordinator.takePanelContact()
                                if (panel != null && hitWorld != null && panel.overlaps(
                                        BlankCanvasCoordinator.latestEyeOrigin, hitWorld,
                                        panel.viewPoint?.let(::stageHit), BlankCanvasCoordinator.latestAimDirection,
                                    )) {
                                    tentative = hitWorld
                                    previousHit = viewHit
                                    consumed = true
                                    continue
                                }
                            }
                            val before = previousHit
                            val first = tentative
                            if (first != null) {
                                tentative = null
                                val measured = motion.firstMeasured(pointer.pointerId, pointer.uptimeMillis, ::toWorld)
                                val confirmed = PanelContact.confirm(BlankCanvasCoordinator.latestEyeOrigin,
                                    first, measured ?: hitWorld)
                                Log.i("BlankCanvasPerf", "panelStartConfirmed=$confirmed history=${measured != null}")
                                val seed = if (confirmed) first else measured ?: hitWorld
                                if (!project || seed == null || throughDock(seed)) {
                                    if (pointer.pressed) motion.guard.capture(pointer.pointerId.value)
                                    finishStroke()
                                    consumed = true
                                    continue
                                }
                                contact(seed, target, nowMs)
                                if (seed === hitWorld) {
                                    previousHit = viewHit
                                    consumed = true
                                    continue
                                }
                            }
                            if (viewHit != null && hitWorld != null && before != null &&
                                BlankCanvasCoordinator.canReplayMotion(target)) {
                                motion.replay(pointer.pointerId, pointer.uptimeMillis, before, viewHit, ::toWorld)
                            }
                            previousHit = if (pointer.pressed && hitWorld != null) viewHit else null
                            if (!pointer.pressed) {
                                if (hitWorld != null) BlankCanvasCoordinator.samplePointerRelease(hitWorld, target)
                                consumed = true
                                continue
                            }
                            if (hitWorld != null) {
                                contact(hitWorld, target, nowMs)
                                consumed = true
                            } else if(project) {
                                BlankCanvasCoordinator.clearActiveSpatialPointerHold()
                                BlankCanvasCoordinator.breakFineStrokeChain()
                                consumed = true
                            } else {
                                BlankCanvasCoordinator.sprayAlongRay()
                                consumed = true
                            }
                        }
                        if (!anyPressed) finishStroke()
                        consumed
                    }
                } finally {
                    finishStroke()
                }
            },
        initial = { content, attachments ->
            content.addEntity(stageOrigin)
            spatialViewContent = content
            Log.i(TAG, "Mounting BlankCanvas 3D world entities into Full Space Stage")
            runCatching {
                val worldOriginPos = stageOrigin.convertPositionFrom(Vector3(0f, 0f, 0f), null)
                val worldOriginRot = stageOrigin.convertRotationFrom(Quat.identity(), null)
                val worldOriginScale = stageOrigin.convertScaleFrom(Vector3(1f, 1f, 1f), null)
                lastAlignedWorldPos.set(worldOriginPos)
                lastAlignedWorldRot.set(worldOriginRot)
                lastAlignedWorldScale.set(worldOriginScale)
                worldRootEntity.components[TransformComponent::class.java]?.apply {
                    position = worldOriginPos
                    setQuaternion(worldOriginRot)
                    setScaleVector(worldOriginScale)
                }
                Log.i(TAG, "Initial OpenXR worldRoot: pos=$worldOriginPos rot=$worldOriginRot scale=$worldOriginScale")
            }
            worldRootEntity.addChild(BlankCanvasCoordinator.renderer.rootEntity)
            worldRootEntity.addChild(BlankCanvasCoordinator.surfaceCanvas.rootEntity)
            worldRootEntity.addChild(BlankCanvasCoordinator.guide.root)
            worldRootEntity.addChild(BlankCanvasCoordinator.viewer.root)
            worldRootEntity.addChild(BlankCanvasCoordinator.aiSpiritSystem.rootEntity)
            worldRootEntity.addChild(BlankCanvasCoordinator.targetArt.root)
            worldRootEntity.addChild(BlankCanvasCoordinator.matchEffects.root)
            worldRootEntity.addChild(BlankCanvasCoordinator.splashFx.rootEntity)
            worldRootEntity.addChild(BlankCanvasCoordinator.scanWaveFx.rootEntity)
            worldRootEntity.addChild(BlankCanvasCoordinator.worldAtmosphereFx.rootEntity)
            worldRootEntity.addChild(BlankCanvasCoordinator.paintGun.rootEntity)
            worldRootEntity.addChild(BlankCanvasCoordinator.spatialPalette3D.rootEntity)
            worldRootEntity.addChild(BlankCanvasCoordinator.soundManager.rootEntity)
            content.addEntity(worldRootEntity)
            content.addEntity(headAnchor)

            attachments.entity(OBJECT_MENU)?.apply {
                setName(OBJECT_MENU)
                components[TransformComponent::class.java]?.position=Vector3(0f,-100f,0f)
                worldRootEntity.addChild(this)
                surfaceMenu.set(this)
            }
            attachments.entity(WRIST)?.apply {
                setName(WRIST)
                components[TransformComponent::class.java]?.apply {
                    position = Vector3(0f,-100f,0f)
                    setScaleVector(Vector3(.61f,.61f,.61f))
                }
                worldRootEntity.addChild(this)
                wristEntity.set(this)
            }
            val wheelPanel = attachments.entity(WHEEL)?.apply {
                setName(WHEEL)
                components[TransformComponent::class.java]?.position = Vector3(0f,0f,-.05f)
                headAnchor.addChild(this)
            }
            val dockPanel = attachments.entity(ATTACHMENT_RETICLE)?.apply {
                setName(ATTACHMENT_RETICLE)
                components[TransformComponent::class.java]?.apply {
                    position = Vector3(0f, DRAW_DOCK_Y, 0f)
                }
                headAnchor.addChild(this)
                dockEntity.set(this)
            }

            val scanPanel = attachments.entity(ATTACHMENT_BATTLE_HUD)?.apply {
                setName(ATTACHMENT_BATTLE_HUD)
                components[TransformComponent::class.java]?.apply {
                    position = Vector3(0f, 0.22f, -0.06f)
                }
                headAnchor.addChild(this)
            }

            if (!inStage) {
                mounts = ScanPanelMounts(wheelPanel != null, scanPanel != null, dockPanel != null)
                Log.i("StudioHealth", "stagePanels wheel=${wheelPanel != null} " +
                    "scan=${scanPanel != null} dock=${dockPanel != null}")
            }
            BlankCanvasCoordinator.initializeStageScene()
        },
        attachments = {
            AttachmentPanel(id=OBJECT_MENU, style=roundedPanel(22)) { ObjectMenu() }
            AttachmentPanel(id = WRIST, style = roundedPanel(30)) {
                if (controls.wrist && !isSpaceLocked && isScanning && !inStage && handsAllowed &&
                    !openTools && !openResult && !tour.opening && !systemPanel) {
                    Row(Modifier.registerSpatialUiSurface(WRIST)
                        .background(StudioGlass, RoundedCornerShape(25.dp)).padding(8.dp)) {
                        StudioKey("空间菜单", active = true, horizontalPadding = 18.dp) {
                            if (canRecallScanningRoom(inStage) && BlankCanvasCoordinator.controls.value.wrist &&
                                BlankCanvasCoordinator.handsAllowed.value && session.ready &&
                                scanWrist.acceptsTap(android.os.SystemClock.uptimeMillis())) {
                                scanMenu.onControllerMenu(inStage, recallOnly = true)
                            }
                        }
                    }
                } else if (isSpaceLocked && controls.wrist && !tour.opening) Column(Modifier.registerSpatialUiSurface(WRIST)
                    .background(StudioGlass, RoundedCornerShape(30.dp)).padding(7.dp),
                    horizontalAlignment=Alignment.CenterHorizontally,
                    verticalArrangement=Arrangement.spacedBy(6.dp)) {
                    Row(horizontalArrangement=Arrangement.spacedBy(6.dp),verticalAlignment=Alignment.CenterVertically) {
                        IconKey(Glyph.Undo,canUndo) { BlankCanvasCoordinator.quickAction(QuickAction.UNDO) }
                        IconKey(Glyph.Redo,canRedo) { BlankCanvasCoordinator.quickAction(QuickAction.REDO) }
                        StudioKey("色盘",active=true) { BlankCanvasCoordinator.quickAction(QuickAction.PALETTE) }
                        StudioKey("保存") { BlankCanvasCoordinator.quickAction(QuickAction.SAVE) }
                    }
                    if (!inStage && handsAllowed) Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        StudioKey("画笔") { BlankCanvasCoordinator.quickAction(QuickAction.BRUSH) }
                        StudioKey("取色") { BlankCanvasCoordinator.quickAction(QuickAction.PICK) }
                        StudioKey(if (selectedColor.isEraser) "退出" else "橡皮", active=selectedColor.isEraser) {
                            BlankCanvasCoordinator.quickAction(QuickAction.ERASER)
                        }
                        StudioKey("菜单") { BlankCanvasCoordinator.quickAction(QuickAction.TOOLS) }
                    }
                }
            }
            // Leave the area around the reticle clear. Only the small caption
            // below it has a backing. Other panels keep their usual material.
            val aimingWalk = !tour.opening && !systemPanel && !inlineTools && !inlineResult &&
                !console && !wheel && focus.stage != FocusStage.AIM && focus.stage != FocusStage.CAPTURE &&
                isScanning && !isSpaceLocked && assembly == 0 && !openTools && !openResult
            AttachmentPanel(id = WHEEL, style = roundedPanel(
                if (tour.opening) 40 else if (aimingWalk) 12 else 28, clear = aimingWalk)) {
                when {
                    systemPanel -> Unit
                    tour.opening -> FirstLight(tour)
                focus.stage==FocusStage.AIM || focus.stage==FocusStage.CAPTURE -> {
                    Box(Modifier.size(32.dp).border(2.dp,Ice,CircleShape),contentAlignment=Alignment.Center) {
                        Box(Modifier.size(5.dp).background(Pearl,CircleShape))
                    }
                }
                    inlineResult -> com.blankcanvas.spatial.ui.ResultWindowContent(Modifier.size(656.dp,532.dp))
                    inlineTools -> com.blankcanvas.spatial.ui.ToolboxWindowContent(Modifier.size(656.dp,532.dp),inStage=true)
                    console -> TipConsole()
                    wheel -> ShortcutWheel()
                    aimingWalk -> WalkAim()
                }
            }
            // 1. Pinned Top Slot: Battle HUD during active match, OR Scan Guide Banner while scanning
            AttachmentPanel(id = ATTACHMENT_BATTLE_HUD, style = roundedPanel(if (assembly > 0) 18 else 22)) {
                if (tour.opening) return@AttachmentPanel
                if (inDiorama) {
                    Row(Modifier.registerSpatialUiSurface("diorama_top").background(StudioGlass, RoundedCornerShape(18.dp))
                        .padding(horizontal=16.dp,vertical=10.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Column(verticalArrangement=Arrangement.spacedBy(3.dp)) {
                            Label("海滨画室沙盘  ·  只读", 17, color=Ice, bold=true)
                            Label("双手捏合或按住两侧握持键，转动或拉开双手",15)
                        }
                        StudioKey("退出沙盘") { BlankCanvasCoordinator.exitDiorama() }
                    }
                    return@AttachmentPanel
                }
                // The embedded window shares this sightline. Keep the recovery choice intact
                // and show it once the window closes, instead of clipping its action buttons.
                if ((inlineTools || inlineResult) && !focus.active && !fusing) return@AttachmentPanel
                if (appMode == AppMode.BATTLE && battlePhase == BattlePhase.ACTIVE) {
                    com.blankcanvas.spatial.ui.MatchHud()
                } else if (assembly > 0) {
                    RebuildBanner(assembly, fusing, focus)
                } else if (focus.active) {
                    FocusBanner(focus, choosingItem, welcomeToastText)
                } else if (!isSpaceLocked && failedStart != null) {
                    if (!openTools && !openResult && !systemPanel) ScanStartFailed(failedStart, roomAccess)
                } else if (isScanning && !isSpaceLocked && !BlankCanvasCoordinator.tracksRealRoom) {
                    Label("正在载入房间…", 17, Modifier.background(StudioGlass, RoundedCornerShape(18.dp)).padding(16.dp))
                } else if (isScanning && !isSpaceLocked) {
                    // The movable toolbox has its own lock action. Restore the scan panel on close.
                    if (!openTools && !openResult) GuidedScanCompassBanner(
                        guide = scanGuideState,
                        aimVisible = aimingWalk,
                        notice = welcomeToastText,
                        onLockSpace = { BlankCanvasCoordinator.lockCurrentSpace() },
                        onSwitchAtelier = { BlankCanvasCoordinator.selectMeshSourceMode(MeshSourceMode.ATELIER) },
                    )
                } else if (recovery != null && isSpaceLocked && !canUndo && appMode == AppMode.CREATIVE) {
                    Row(Modifier.registerSpatialUiSurface("recovery").background(StudioGlass, RoundedCornerShape(22.dp))
                        .padding(10.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Label("找到本房间草稿", 16, color = Pearl)
                        StudioKey("恢复", active = true) { recovery?.let { BlankCanvasCoordinator.loadWork(it) } }
                        StudioKey("稍后") { BlankCanvasCoordinator.dismissRecovery() }
                    }
                } else if (tour.lesson != null && openTools) {
                    // A mounted toolbox occupies the top of the view. The lesson moves to the dock.
                } else if (tour.lesson != null && isSpaceLocked && appMode==AppMode.CREATIVE) {
                    TourControls(tour, true, handTool = handTool, erasing = selectedColor.isEraser)
                } else if (offerReview && objectCount > 0 && isSpaceLocked &&
                    appMode == AppMode.CREATIVE && !openTools && !openResult && !systemPanel &&
                    !canUndo && welcomeToastText == null && BlankCanvasCoordinator.supportsFocus) {
                    Row(Modifier.registerSpatialUiSurface("walk_review")
                        .background(StudioGlass, RoundedCornerShape(22.dp)).padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Label("桌上物件 · ${objectCount} 处候选", 16, color = Pearl)
                        StudioKey("看青色预览", active = true) {
                            BlankCanvasCoordinator.notifyUiInteraction(350)
                            BlankCanvasCoordinator.previewWalkObjects()
                        }
                        StudioKey("稍后") {
                            BlankCanvasCoordinator.deferReview()
                            BlankCanvasCoordinator.showWelcomeToast("从菜单的「空间」页可再看青色预览", 2600L)
                        }
                    }
                } else if (welcomeToastText != null) {
                    // Gentle 4.5s post-lock welcome pill confirming pure white world is ready for painting
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(22.dp))
                            .background(CloudCrystalTokens.WindowBackdrop)
                            .border(1.5.dp, CloudCrystalTokens.AccentEmerald, RoundedCornerShape(22.dp))
                            .padding(horizontal = 18.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(CloudCrystalTokens.AccentEmerald),
                        )
                        Text(
                            text = welcomeToastText.orEmpty(),
                            color = CloudCrystalTokens.TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            // Keep actions in fixed slots even while the status changes or a repeat gesture is held.
            AttachmentPanel(id = ATTACHMENT_RETICLE, style = roundedPanel(21)) {
                if (systemPanel) return@AttachmentPanel
                if (tour.opening) {
                    if (!inStage && (!tour.quick || roomAccess != com.blankcanvas.spatial.core.RoomAccess.State.GRANTED)) {
                        Row(Modifier.registerSpatialUiSurface("welcome_access")
                            .background(StudioGlass, RoundedCornerShape(21.dp)).padding(8.dp),
                            verticalAlignment=Alignment.CenterVertically,
                            horizontalArrangement=Arrangement.spacedBy(9.dp)) {
                            HandAccessKeys(explain=true)
                            if (roomAccess != com.blankcanvas.spatial.core.RoomAccess.State.GRANTED)
                                StudioKey("扫描设置") { com.blankcanvas.spatial.platform.LaunchActivity.handSettings() }
                        }
                    }
                    return@AttachmentPanel
                }
                if (inDiorama) {
                    Row(Modifier.registerSpatialUiSurface("diorama")
                        .background(StudioGlass, RoundedCornerShape(21.dp)).padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        if (!inStage) HandAccessKeys()
                        StudioKey("左转") { diorama.adjust(DioramaPreview.Step.LEFT) }
                        StudioKey("右转") { diorama.adjust(DioramaPreview.Step.RIGHT) }
                        StudioKey("缩小") { diorama.adjust(DioramaPreview.Step.MINUS) }
                        StudioKey("放大") { diorama.adjust(DioramaPreview.Step.PLUS) }
                        StudioKey("复位") { diorama.adjust(DioramaPreview.Step.RESET) }
                        StudioKey("回到创作", active=true) { BlankCanvasCoordinator.exitDiorama() }
                    }
                    return@AttachmentPanel
                }
                if(focus.active) {
                    FocusActions(focus, choosingItem) { choosingItem = it }
                    return@AttachmentPanel
                }
                if(assembly>0) return@AttachmentPanel
                val motion = BlankCanvasCoordinator.motion
                val interruption by motion.interrupted.collectAsState()
                val choosing by motion.selecting.collectAsState()
                val preparing by motion.preparing.collectAsState()
                val caption by motion.caption.collectAsState()
                if (interruption != null || choosing || preparing || caption != null) {
                    Row(Modifier.registerSpatialUiSurface("motion_bar")
                        .background(StudioGlass, RoundedCornerShape(22.dp)).padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        when {
                            interruption != null -> {
                                Label(interruption!!.message + " · 已暂停", 16, color = Pearl)
                                StudioKey("已确认周围", active = true) { motion.acknowledge() }
                            }
                            choosing || preparing -> {
                                Label(if (preparing) "正在准备预览" else "点选画过的家具", 16, color = Pearl)
                                StudioKey("取消") {
                                    motion.cancelPreparation()
                                    BlankCanvasCoordinator.closeContext()
                                }
                            }
                            else -> {
                                Label(caption.orEmpty(), 16, color = Pearl)
                                if (motion.demo) StudioKey("模拟遮挡") { motion.demonstratePause() }
                                StudioKey("退出预览", active = true) { BlankCanvasCoordinator.closeExhibition() }
                            }
                        }
                    }
                    return@AttachmentPanel
                }
                if (inlineResult || openResult) return@AttachmentPanel
                if (!inStage && !isSpaceLocked && !openTools && BlankCanvasCoordinator.tracksRealRoom &&
                    tour.lesson == null) {
                    Row(Modifier.registerSpatialUiSurface("scan_controls")
                        .background(StudioGlass, RoundedCornerShape(21.dp)).padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        HandAccessKeys(explain=true)
                        val scanHistory by BlankCanvasCoordinator.timelineState.collectAsState()
                        if (failedStart == null && !canUndo && !canRedo &&
                            scanHistory.totalCommitCount <= 1) StudioKey("海滨画室") {
                            BlankCanvasCoordinator.selectMeshSourceMode(MeshSourceMode.ATELIER)
                        }
                        if (isScanning && battlePhase == BattlePhase.IDLE) {
                            StudioKey("空间菜单") {
                                if (canRecallScanningRoom(inStage))
                                    scanMenu.onControllerMenu(inStage, recallOnly = true)
                            }
                        } else {
                            StudioKey("菜单") { BlankCanvasCoordinator.openDockMenu(battlePhase) }
                        }
                    }
                    return@AttachmentPanel
                }
                if (boardTask==BoardTask.PANE) {
                    val step by BlankCanvasCoordinator.boards.paneStep.collectAsState()
                    Row(Modifier.registerSpatialUiSurface("pane_controls")
                        .clip(RoundedCornerShape(21.dp)).background(StudioGlass).padding(10.dp),
                        verticalAlignment=Alignment.CenterVertically,
                        horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                        Label(when(step) {
                            0 -> "瞄准窗框一角 · 开火标记"
                            1 -> "标记窗框对角"
                            else -> "检查绿框，避开门洞"
                        },16,color=Pearl)
                        if (!inStage) HandAccessKeys()
                        if(step==2) StudioKey("确认补面",active=true) { BlankCanvasCoordinator.boards.confirmPane() }
                        if(step>0) StudioKey("重选") { BlankCanvasCoordinator.boards.restartPane() }
                        StudioKey("取消") { BlankCanvasCoordinator.boards.cancel() }
                    }
                    return@AttachmentPanel
                }
                val dockPhase = battlePhase
                if (tour.lesson != null && openTools && isSpaceLocked) {
                    TourControls(tour,true,true)
                    return@AttachmentPanel
                }
                if (tour.lesson != null && !isSpaceLocked && assembly == 0) {
                    if (inStage || handsAllowed && handStatus == HandSession.Status.READY) TourControls(tour,false)
                    else Column(horizontalAlignment=Alignment.CenterHorizontally,
                        verticalArrangement=Arrangement.spacedBy(6.dp)) {
                        TourControls(tour,false)
                        Row(Modifier.registerSpatialUiSurface("lesson_access")
                            .background(StudioGlass, RoundedCornerShape(21.dp)).padding(8.dp),
                            verticalAlignment=Alignment.CenterVertically,
                            horizontalArrangement=Arrangement.spacedBy(9.dp)) { HandAccessKeys(explain=true) }
                    }
                    return@AttachmentPanel
                }
                val view by BlankCanvasCoordinator.viewer.state.collectAsState()
                if (view!=null) {
                    com.blankcanvas.spatial.ui.ExhibitControls(view!!)
                    return@AttachmentPanel
                }
                if (battlePhase==BattlePhase.ACTIVE) {
                    if (!inlineTools && !inlineResult) com.blankcanvas.spatial.ui.MatchDock()
                    return@AttachmentPanel
                }
                val creative = appMode == AppMode.CREATIVE
                if (controls.hideDock && creative && isSpaceLocked && tour.lesson==null) {
                    StudioKey("展开",Modifier.registerSpatialUiSurface("dock_reopen").width(78.dp)) {
                        BlankCanvasCoordinator.setControls(controls.copy(hideDock=false))
                    }
                    return@AttachmentPanel
                }
                val group = RoundedCornerShape(21.dp)
                if (choosingHandTool && canChooseHandTool) {
                    // A lifted palm opens the 3D tray only. Enter swatch and placement
                    // controls explicitly, so opening a tray never displaces the dock.
                    var trayTools by remember(isPalette3DVisible) { mutableStateOf(false) }
                    if (trayTools && isPalette3DVisible) {
                        HandPaletteControls { choosingHandTool = false }
                        return@AttachmentPanel
                    }
                    Row(Modifier.registerSpatialUiSurface("hand_tools").background(StudioGlass, group).padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Label("徒手画笔", 15, Modifier.padding(horizontal=8.dp))
                        HandTool.entries.forEach { tool ->
                            StudioKey(tool.title, Modifier.width(72.dp), active = handTool == tool) {
                                handTool = tool
                                choosingHandTool = false
                                BlankCanvasCoordinator.notifyUiInteraction()
                                BlankCanvasCoordinator.showWelcomeToast(handToolHint(tool, toolOptions.space))
                            }
                        }
                        if (isPalette3DVisible) StudioKey("选色与摆放") { trayTools = true }
                        StudioKey("返回") { choosingHandTool = false }
                    }
                    return@AttachmentPanel
                }
                Row(
                    Modifier.registerSpatialUiSurface("hud_bottom_dock").alpha(fade).clip(group)
                        .background(StudioGlass),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        Modifier.width(211.dp).height(56.dp).background(StudioGlass, group).padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Box(Modifier.size(39.dp).studioTarget(CircleShape,creative && isSpaceLocked)
                            .clickable(enabled=creative && isSpaceLocked) { BlankCanvasCoordinator.toggleConsole() },
                            contentAlignment=Alignment.Center) {
                            SpatialPigmentOrb(activeIndicatorColor,isEraser=creative && selectedColor.isEraser,orbSize=34.dp)
                            if(creative && isSpaceLocked) Box(Modifier.align(Alignment.BottomEnd)
                                .size(13.dp).background(Pearl,CircleShape),contentAlignment=Alignment.Center) {
                                Box(Modifier.size(6.dp).background(Color(0xff1a3455),CircleShape))
                            }
                        }
                        val targetName by BlankCanvasCoordinator.pointedPart.collectAsState()
                        val handsHint = !inStage && handStatus != HandSession.Status.READY &&
                            heldBy == GunHoldSource.HMD_ASSIST && creative && isSpaceLocked &&
                            boardTask == null && !armed && atObject == null && !console && !isPalette3DVisible
                        val hint = when {
                            !isSpaceLocked && !BlankCanvasCoordinator.tracksRealRoom -> "正在载入房间"
                            !isSpaceLocked -> "环顾房间，扫描空间"
                            creative && paletteOpening -> "正在准备色盘…"
                            handsHint -> if (!handsAllowed) "捏合点按 · 徒手需授权" else handStatus.label
                            boardTask!=null -> "按住拖动 · 松开确认"
                            armed -> targetName?.let { "点选 · $it" } ?: "点物件 · 再点这里取消"
                            atObject!=null -> "物件操作 · 点此取消"
                            console -> "调节笔尖 · 点此收起"
                            creative && selectedColor.isEraser && !semanticFill -> when {
                                !toolOptions.writable -> "当前层锁定或隐藏"
                                toolOptions.mirror -> "对称擦 · 两侧生效"
                                else -> "橡皮 ${EraserTool.label(radius)}"
                            }
                            showStatus -> statusBanner
                            !creative -> when (battlePhase) {
                                BattlePhase.ACTIVE -> "连击精灵 3 次可眩晕"
                                BattlePhase.FINISHED -> "对局已结束"
                                BattlePhase.IDLE -> "从菜单开始对战"
                            }
                            semanticFill -> {
                                val action = if (selectedColor.isEraser) "擦色" else "填色"
                                val scope = if (wholeFill) "整件" else "部件"
                                "$scope$action · ${targetName ?: selectedColor.nameZh}"
                            }
                            !toolOptions.writable -> "图层 ${toolOptions.layer+1} 暂不可画"
                            toolOptions.tool != com.blankcanvas.spatial.core.paint.CanvasTool.BRUSH ->
                                "${toolOptions.tool.title}  ·  ${toolOptions.space.title}"
                            canChooseHandTool && handTool != HandTool.GUN &&
                                heldBy == GunHoldSource.HMD_ASSIST ->
                                    handToolHint(handTool, toolOptions.space, compact = true)
                            toolOptions.finish != com.blankcanvas.spatial.core.paint.InkFinish.INK -> {
                                val setting = if (toolOptions.space == PaintSpace.SURFACE)
                                    BrushSizeRange.formatLabel(radius) else "${(toolOptions.reach*100).toInt()}cm"
                                toolOptions.finish.strokeLabel(brushType) + "  " + setting
                            }
                            toolOptions.space != com.blankcanvas.spatial.core.paint.PaintSpace.SURFACE ->
                                "${toolOptions.space.title}  ·  ${(toolOptions.reach*100).toInt()} cm"
                            toolOptions.materialBrush -> "${toolOptions.coat.title}笔  ·  ${BrushSizeRange.formatLabel(radius)}"
                            toolOptions.gradient != null -> "双色渐变 · ${BrushSizeRange.formatLabel(radius)}"
                            isPalette3DVisible && !canChooseHandTool -> selectedColor.nameZh
                            !BlankCanvasCoordinator.simulatedHardware && heldBy==GunHoldSource.HMD_ASSIST ->
                                "比八持枪 · 压拇指画"
                            else -> brushType.labelZh + "  " + BrushSizeRange.formatLabel(radius)
                        }
                        val status by BlankCanvasCoordinator.library.saveStatus.collectAsState()
                        val save = if (creative && isSpaceLocked) remember(status) { status.label() } else ""
                        val failed = status.phase==SavePhase.FAILED
                        Column(if (failed) Modifier.fillMaxSize().clickable {
                            BlankCanvasCoordinator.library.retrySave()
                        } else Modifier, verticalArrangement=Arrangement.Center) {
                            Text(text=hint,color=if(handsHint && !failed) Ice else Pearl,fontSize=14.sp,fontWeight=FontWeight.Medium,
                                maxLines=if (save.isEmpty()) 2 else 1,overflow=TextOverflow.Ellipsis)
                            if (save.isNotEmpty()) Text(save,fontSize=12.sp,maxLines=1,
                                color=if (failed) Color(0xFFFFAF86) else Color(0xFF98E8D7))
                        }
                    }
                    if (creative) {
                        val undo = canUndo && isSpaceLocked
                        val redo = canRedo && isSpaceLocked
                        Row(Modifier.background(StudioGlass, group).padding(6.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.width(54.dp).height(44.dp).studioTarget(CircleShape, undo)
                                .pressAndHoldRepeat(undo, "撤销") { BlankCanvasCoordinator.undoLastStroke() },
                                contentAlignment = Alignment.Center) {
                                Mark(Glyph.Undo, if (undo) Pearl else Mist.copy(.42f))
                            }
                            Box(Modifier.width(54.dp).height(44.dp).studioTarget(CircleShape, redo)
                                .pressAndHoldRepeat(redo, "重做") { BlankCanvasCoordinator.redoLastStroke() },
                                contentAlignment = Alignment.Center) {
                                Mark(Glyph.Redo, if (redo) Pearl else Mist.copy(.42f))
                            }
                            StudioKey(when {
                                paletteOpening -> "取消"
                                isPalette3DVisible -> "收起"
                                else -> "色盘"
                            }, Modifier.width(68.dp), active = isPalette3DVisible || paletteOpening,
                                enabled = isSpaceLocked) {
                                BlankCanvasCoordinator.setSpatialPalette3DVisible(!paletteOpening && !isPalette3DVisible)
                            }
                        }
                    }
                    Row(Modifier.background(StudioGlass, group).padding(6.dp),
                        horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        val tool=toolOptions.tool
                        if (!inStage && !openTools) HandAccessKeys()
                        if (canChooseHandTool) StudioKey(handTool.title + "  ›", Modifier.width(68.dp)) {
                            choosingHandTool = true
                        }
                        val local by motion.contours.enabled.collectAsState()
                        when {
                            creative && boardTask!=null -> StudioKey("取消",Modifier.width(92.dp)) { BlankCanvasCoordinator.boards.cancel() }
                            creative && selectedColor.isEraser -> StudioKey("回到画笔",Modifier.width(92.dp),true) {
                                BlankCanvasCoordinator.toggleEraser()
                            }
                            creative && semanticFill -> StudioKey("退出填色",Modifier.width(92.dp),true) {
                                BlankCanvasCoordinator.setSemanticFillEnabled(false)
                            }
                            creative && tool.transform -> StudioKey(if(tool==CanvasTool.COPY) "改为移动" else "改为复制",Modifier.width(92.dp)) {
                                BlankCanvasCoordinator.chooseTool(if(tool==CanvasTool.COPY) CanvasTool.MOVE else CanvasTool.COPY)
                            }
                            creative && toolOptions.constrain -> StudioKey("解锁表面",Modifier.width(92.dp)) {
                                BlankCanvasCoordinator.changeTools(toolOptions.copy(constrain=false))
                            }
                            creative && tool!=CanvasTool.BRUSH -> StudioKey("自由笔",Modifier.width(92.dp)) {
                                BlankCanvasCoordinator.chooseTool(CanvasTool.BRUSH)
                            }
                            local -> StudioKey(if (motion.contours.simulated) "停止演示" else "停止试验",
                                Modifier.width(92.dp), active = true) { motion.setContours(false) }
                            else -> StudioKey(canvasOpacityMode.shortLabelZh,Modifier.width(92.dp),
                                active=canvasOpacityMode.alpha<.99f, horizontalPadding = 5.dp) { BlankCanvasCoordinator.cycleCanvasOpacityMode() }
                        }
                        StudioKey("菜单", Modifier.width(68.dp), active = true) {
                            BlankCanvasCoordinator.openDockMenu(dockPhase)
                        }
                    }
                }
            }
        },
    )
}

// Compose clipping affects pixels only. The compositor must also clip the panel's
// depth silhouette, otherwise see-through rooms acquire fully clear square corners.
private fun roundedPanel(radius: Int, clear: Boolean = false) = AttachmentPanelStyle(
    backgroundMaterial = if (clear || BlankCanvasCoordinator.simulatedHardware)
        com.pico.spatial.ui.platform.Material.None else com.pico.spatial.ui.platform.Material.Thin,
    cornerRadius = radius.dp,
    highlight = MaterialHighlight.Hidden,
)

private fun isValidPose(v: Vector3): Boolean =
    v.x.isFinite() && v.y.isFinite() && v.z.isFinite() &&
        (kotlin.math.abs(v.x) > 1e-4f || kotlin.math.abs(v.y) > 1e-4f || kotlin.math.abs(v.z) > 1e-4f)

@Composable
private fun ScanStartFailed(kind: RoomAccess.Start, access: RoomAccess.State) {
    val allowed = access == RoomAccess.State.GRANTED
    val stats by BlankCanvasCoordinator.areaStats.collectAsState()
    val retry = when (access) {
        RoomAccess.State.GRANTED -> "重试扫描"
        RoomAccess.State.SETTINGS -> "权限设置"
        else -> "允许扫描"
    }
    Row(Modifier.registerSpatialUiSurface("scan_retry").width(548.dp)
        .background(StudioGlass, RoundedCornerShape(22.dp)).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Label(if (allowed) "房间扫描未启动" else "未允许空间数据", 17, color = Ice, bold = true)
            Label(when {
                !allowed -> "允许后，点「重试扫描」继续"
                kind == RoomAccess.Start.RESUME && stats.chunkCount > 0 -> "可重试，或用已扫表面生成画布"
                kind == RoomAccess.Start.RESUME -> "请点「重试扫描」继续补扫"
                else -> "可重试，或免扫描进入画室"
            }, 14, color = Mist)
        }
        if (kind == RoomAccess.Start.NEW) {
            StudioKey("海滨画室") { BlankCanvasCoordinator.selectMeshSourceMode(MeshSourceMode.ATELIER) }
        } else if (stats.chunkCount > 0) {
            StudioKey("使用已扫表面") { BlankCanvasCoordinator.lockCurrentSpace() }
        }
        StudioKey(retry, active = true) {
            if (allowed) BlankCanvasCoordinator.retryRoomScan()
            else com.blankcanvas.spatial.platform.LaunchActivity.enableRoom()
        }
    }
}

@Composable
private fun RebuildBanner(assembly: Int, fusing: Boolean, focus: FocusState) {
    val pc = BlankCanvasCoordinator.pcPending.collectAsState().value
    val checking by BlankCanvasCoordinator.inspectingObjects.collectAsState()
    val reviewing = fusing && checking && !focus.active && pc == null
    val stereo = BlankCanvasCoordinator.stereoProgress.collectAsState().value
    var switching by remember { mutableStateOf(false) }
    var skipping by remember { mutableStateOf(false) }
    if (pc != null && !switching) {
        val code = pc.code
        Row(
            Modifier.registerSpatialUiSurface("pc_wait").width(548.dp)
                .background(StudioGlass, RoundedCornerShape(18.dp)).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (pc.checking) {
                    Label("正在检查电脑模型", 18, color = Ice, bold = true)
                    Label(pc.message, 15)
                    Label("完成后在「空间 → 扫描结果」查看采用方式", 14, color = Mist)
                } else if (code == null) {
                    Label("正在准备电脑重建", 18, color = Ice, bold = true)
                    Label(stereo ?: pc.message, 15)
                    Label(if (stereo != null) "请保持前台 · 双目校验预计约两分钟，可跳过"
                        else "电脑已预备则自动接收，手动模式请等编号", 14, color = Mist)
                } else {
                    Label("编号   $code", 23, color = Ice, bold = true)
                    if (pc.announced) {
                        Label("已通知电脑，保持 USB 连接即可", 16)
                        Label("无需重复输入编号 · 等待电脑回传", 15)
                    } else {
                        Label("接好 USB，打开「电脑重建向导」", 16)
                        Label("先选 2，按提示输入上方 8 位编号", 15)
                    }
                    Label("约 4 分钟没收到结果，会自动改用本机", 13, color = Mist)
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (stereo != null) StudioKey("跳过 AI", Modifier.width(110.dp)) {
                    BlankCanvasCoordinator.skipFocusStereo()
                }
                StudioKey("改用本机", Modifier.width(110.dp)) {
                    switching = true
                    BlankCanvasCoordinator.cancelPcWait()
                }
            }
        }
        return
    }

    val solving = focus.stage == FocusStage.SOLVE
    val allowSkipAi = if (solving) focus.canSkipStereo else fusing && !reviewing && stereo != null && pc == null
    val title = when {
        switching && pc != null -> "正在切换到本机"
        solving -> if (focus.item) "正在提取桌上物件" else "正在修补墙面和家具"
        focus.stage == FocusStage.COMMIT -> "正在加入画布"
        skipping -> "正在准备画布"
        reviewing -> "正在检查桌上物件"
        fusing -> "本机正在整理房间表面"
        else -> "准备画布"
    }
    Row(
        Modifier.registerSpatialUiSurface("scan_assembly").background(StudioGlass, RoundedCornerShape(18.dp))
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.width(338.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Label(title, 17, Modifier.weight(1f), bold = true)
                Label("$assembly%", 16, color = Ice)
            }
            Box(Modifier.fillMaxWidth().height(6.dp).background(Mist.copy(.24f), CircleShape)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth((assembly / 100f).coerceIn(0f, 1f)).background(Ice, CircleShape))
            }
            if (solving || fusing) {
                val status = when {
                    solving -> focus.message.ifBlank { "完成后先预览，原画暂不变" }
                    skipping -> "正在准备已完成的表面"
                    reviewing -> "房间已重建，跳过不影响房间"
                    stereo != null -> stereo
                    else -> "完成后自动进入画布"
                }
                Label(status, 14, color = Mist)
            }
        }
        if (!skipping && (allowSkipAi || fusing && !focus.active && pc == null)) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (allowSkipAi) StudioKey("跳过 AI，保留深度", Modifier.width(156.dp)) {
                    BlankCanvasCoordinator.skipFocusStereo()
                }
                if (fusing && !focus.active && pc == null) StudioKey(
                    if (reviewing) "跳过物件检查" else "跳过精扫", Modifier.width(156.dp)) {
                    skipping = true
                    BlankCanvasCoordinator.useNativeNow()
                }
            }
        }
    }
}

@Composable
private fun FocusBanner(state: FocusState, choosingItem: Boolean, notice: String?) {
    val hint by BlankCanvasCoordinator.depthHint.collectAsState()
    val subject = if (state.item) "桌上物件" else "墙面和家具"
    val title = when (state.stage) {
        FocusStage.AIM -> when {
            !choosingItem -> "局部精扫  ·  想补哪里？"
            BlankCanvasCoordinator.hasStereoOption -> "桌上物件  ·  选择扫描方式"
            else -> "桌上物件  ·  先对准物件"
        }
        FocusStage.CAPTURE -> hint.captureTitle()
        FocusStage.PREVIEW -> "$subject  ·  青色是预览，确认后加入画布"
        FocusStage.EMPTY -> if (state.item) "未识别出物件轮廓  ·  原画未变" else "未找到可修补的表面  ·  原画未变"
        else -> return
    }
    val detail = when (state.stage) {
        FocusStage.AIM -> if (choosingItem) "距静止物件约半米，斜向下看，四周留出桌面"
            else state.message.ifBlank { "对准静止物体，预览后再决定是否加入画布" }
        FocusStage.CAPTURE -> hint.capturePrompt()
        else -> state.message
    }
    val note = when (state.stage) {
        FocusStage.AIM -> if (choosingItem && !BlankCanvasCoordinator.hasStereoOption)
            "系统深度采集  ·  让目标在准星附近，换个角度再看一次"
            else if (choosingItem) "AI 双目需开启相机，图像只在头显内存中处理"
            else "想画桌上的小物件，选「桌上物件」单独扫轮廓"
        FocusStage.CAPTURE -> hint.cameraNote(notice, BlankCanvasCoordinator.hasStereoOption)
        else -> if (BlankCanvasCoordinator.hasStereoOption || state.captureReport.isBlank())
            state.captureReport else "本次使用系统深度"
    }
    Column(Modifier.width(516.dp).background(StudioGlass, RoundedCornerShape(22.dp))
        .padding(horizontal = 16.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Label(title, 18, color = Ice, bold = true)
        if (detail.isNotBlank()) Label(detail, 15)
        if (note.isNotBlank()) Label(note, 14, color = Mist)
    }
}

@Composable
private fun FocusActions(state: FocusState, choosingItem: Boolean, chooseItem: (Boolean) -> Unit) {
    if (state.stage == FocusStage.COMMIT) return
    val hint by BlankCanvasCoordinator.depthHint.collectAsState()
    Row(Modifier.registerSpatialUiSurface("focus_actions").background(StudioGlass, RoundedCornerShape(21.dp))
        .padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        StudioKey(if (state.stage == FocusStage.SOLVE) "取消并返回原画" else "返回原画") {
            BlankCanvasCoordinator.cancelFocus()
        }
        when (state.stage) {
            FocusStage.AIM -> if (choosingItem) {
                StudioKey("上一步") { chooseItem(false) }
                if (BlankCanvasCoordinator.hasStereoOption) StudioKey("开启 AI 双目") {
                    BlankCanvasCoordinator.startFocusCapture(item = true, ai = true)
                }
                StudioKey(if (BlankCanvasCoordinator.hasStereoOption) "仅用深度" else "开始取景", active = true) {
                    BlankCanvasCoordinator.startFocusCapture(item = true)
                }
            } else {
                StudioKey("修补墙面和家具") { BlankCanvasCoordinator.startFocusCapture(item = false) }
                StudioKey("桌上物件", active = true) { chooseItem(true) }
            }
            FocusStage.CAPTURE -> {
                if (hint.needsRetake) {
                    val serial = hint.serial
                    StudioKey("重新取景", active = true) { BlankCanvasCoordinator.retakeDepth(serial) }
                } else if (hint.unavailable) {
                    StudioKey("重试深度", active = !hint.ready) { BlankCanvasCoordinator.startFocusCapture() }
                } else if (!hint.atCapacity || hint.stereo) {
                    StereoControl(hint.stereo, state.item)
                }
                val noPair = state.item && hint.stereo && hint.stats.stereoFrames == 0
                if (!hint.needsRetake && (!hint.unavailable || hint.ready)) {
                    StudioKey(if (noPair) "仅用深度预览" else "生成预览", active = true, enabled = hint.ready) {
                        BlankCanvasCoordinator.previewFocus()
                    }
                }
            }
            FocusStage.EMPTY, FocusStage.PREVIEW -> {
                val empty = state.stage == FocusStage.EMPTY
                if (state.item) {
                    if (BlankCanvasCoordinator.hasStereoOption) StudioKey("AI 双目重扫") { BlankCanvasCoordinator.startFocusCapture(item = true, ai = true) }
                    StudioKey(if (BlankCanvasCoordinator.hasStereoOption) "仅用深度重扫" else "重新取景", active = empty) {
                        BlankCanvasCoordinator.startFocusCapture(item = true)
                    }
                } else {
                    StudioKey("重新取景", active = empty && !state.canExtend) {
                        BlankCanvasCoordinator.startFocusCapture(item = false)
                    }
                    if (state.canExtend && BlankCanvasCoordinator.canRetryItems) {
                        StudioKey("试提取物件") { BlankCanvasCoordinator.retryItems() }
                    } else {
                        StudioKey("改扫桌上物件") { BlankCanvasCoordinator.startFocusCapture(item = true) }
                    }
                    if (state.canExtend) StudioKey("补拍视角", active = empty) {
                        BlankCanvasCoordinator.startFocusCapture(extend = true)
                    }
                }
                if (!empty) StudioKey("确认加入", active = true) { BlankCanvasCoordinator.applyFocus() }
            }
            else -> Unit
        }
    }
}

@Composable
private fun StereoControl(on: Boolean, ai: Boolean, modifier: Modifier = Modifier) {
    if (!BlankCanvasCoordinator.hasStereoOption) return
    val name = if (ai) "AI 双目" else "双目测点"
    StudioKey((if (on) "关闭" else "开启") + name, modifier) { BlankCanvasCoordinator.toggleStereo() }
}

@Composable
private fun GuidedScanCompassBanner(
    guide: ScanGuideState,
    aimVisible: Boolean,
    notice: String?,
    onLockSpace: () -> Unit,
    onSwitchAtelier: () -> Unit,
) {
    val depth by BlankCanvasCoordinator.depthHint.collectAsState()
    val precision = BlankCanvasCoordinator.canUseDepth
    val requested by BlankCanvasCoordinator.roomAccess.pendingGuide.collectAsState()
    val permissionPanel by BlankCanvasCoordinator.permissionPanelOpen.collectAsState()
    LaunchedEffect(requested, precision, permissionPanel) {
        if (requested && precision && !permissionPanel) BlankCanvasCoordinator.beginRequestedWalk()
    }
    val hasRoom = guide.chunkCount > 0
    val canLock = hasRoom && (!depth.enabled || depth.ready)
    val walking = depth.enabled && depth.mode == DetailMode.WALK
    val canUsePc = precision && walking && canLock
    var explainPc by remember(depth.serial, canUsePc) { mutableStateOf(false) }
    val ready = if (depth.enabled) canLock else guide.isReadyToLock
    val complete = if (walking) depth.recommended(hasRoom) else ready
    val tint = if (complete) CloudCrystalTokens.AccentEmerald else CloudCrystalTokens.AccentCyan
    val fallback = !depth.enabled && guide.showFallbackHint
    // WALK counts supported viewing tasks, never a percentage of surfaces.
    // Reconstruction stays available independently of the recommended route.
    val live by BlankCanvasCoordinator.walkStep.collectAsState()
    val fresh = if (walking && aimVisible) rememberWalkFresh(depth) else false
    val spatial = if (walking && aimVisible) BlankCanvasCoordinator.walkCue.collectAsState() else null
    val stereoOption = BlankCanvasCoordinator.hasStereoOption
    // Only the small viewfinder needs to recompose for every degree or centimetre.
    val walk = remember(depth, hasRoom, canUsePc, notice, live, fresh, stereoOption, spatial) {
        derivedStateOf {
            depth.walkPlan(hasRoom, canUsePc, notice, if (fresh) live else WalkStep.NONE,
                stereoOption, spatial?.value, fresh)
        }
    }.value
    val request = walk?.suggestion
    var settled by remember(depth.serial, walk?.base, request) { mutableStateOf<WalkCue?>(null) }
    if (request != null) {
        // Counters can change many times per second. Only a sustained
        // request may override the current step.
        LaunchedEffect(depth.serial, walk?.base, request) {
            delay(request.dwellMs)
            settled = request
        }
    }
    val cue = walk?.visible(settled)
    val progress by animateFloatAsState(
        targetValue = when {
            walking -> depth.walkFraction(hasRoom)
            depth.enabled -> minOf(depth.translated / 2f, 1f)
            else -> guide.progress.coerceIn(0f, 1f)
        },
        animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
        label = "scanProgress",
    )
    Column(
        Modifier.registerSpatialUiSurface("hud_top_banner").width(548.dp)
            .background(StudioGlass, RoundedCornerShape(22.dp))
            .border(1.dp, tint.copy(.54f), RoundedCornerShape(22.dp))
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        if (explainPc && canUsePc) {
            Label("电脑重建  ·  需要 USB 线和电脑工具", 18, color = Ice, bold = true)
            Label(if (depth.stereo && depth.stats.stereoFrames > 0)
                "头显先验证 AI 双目，再显示 8 位编号" else "头显准备好扫描数据后，会显示 8 位编号", 15)
            Label("电脑已选「等待一次」可免输编号 · 仅传深度和位姿", 14, color = Mist)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StudioKey("继续取景", Modifier.weight(1f)) { explainPc = false }
                StudioKey("本机重建", Modifier.weight(1f), action = onLockSpace)
                StudioKey("准备电脑重建", Modifier.weight(1.2f), active = true) {
                    BlankCanvasCoordinator.lockSpaceOnPc()
                }
            }
            return@Column
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            if (depth.enabled) {
                val markerTint = when (cue) {
                    WalkCue.STATION, WalkCue.FIND_STATION -> Ice
                    WalkCue.RING -> CloudCrystalTokens.AccentGold
                    WalkCue.ACCEPTED -> CloudCrystalTokens.AccentEmerald
                    else -> tint
                }
                WalkMarker(walk?.mark ?: cue?.mark ?: if (complete) WalkMark.DONE else WalkMark.AIM, markerTint)
            } else ScanCompassRing(guide.sectorCoverage, guide.activeSectorIndex, guide.progress, guide.isReadyToLock)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val title = when {
                    walk != null -> walk.title
                    depth.enabled -> depth.captureTitle()
                    fallback -> "还没扫到房间"
                    guide.planesOnly -> "系统扫描  ·  目前只看到平面"
                    guide.isReadyToLock -> "系统扫描  ·  可以进入画布"
                    else -> "系统扫描  ·  缓慢环顾房间"
                }
                val prompt = walk?.instruction ?: when {
                    (cue == WalkCue.ROLLING || cue == WalkCue.READY) && depth.walkDirections(fresh) != 0 ->
                        if (cue == WalkCue.ROLLING) "继续取景会择优更新 · 亮格仅代表看过的方向"
                        else "亮格是看过的方向 · 暗格可补扫，亮满也可能缺面"
                    cue != null -> cue.prompt(depth.walkSeen)
                    depth.enabled -> depth.capturePrompt(hasRoom)
                    fallback -> "看向光线充足的墙面，或免扫描进入海滨画室"
                    !hasRoom -> "扫过墙角和地面，看到网格就能快速进入"
                    guide.planesOnly -> "想画家具，请再看一看边缘"
                    guide.isReadyToLock && precision -> "想画桌椅？选「行走精扫」，看向桌沿或椅背"
                    else -> guide.hintZh.substringBefore("。")
                }
                Label(title, 17, color = tint, bold = true)
                Box(Modifier.fillMaxWidth().height(4.dp).background(Mist.copy(.22f), CircleShape)) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(progress).background(tint, CircleShape))
                }
                Label(prompt, 15)
                if (depth.enabled) {
                    val note = walk?.note ?: depth.cameraNote(notice, BlankCanvasCoordinator.hasStereoOption)
                    if (note.isNotBlank()) Label(note, 14, color = Mist)
                } else {
                    val seen = guide.discoveredCategories
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ScanMilestoneChip("墙面", SemanticCategory.WALL in seen)
                        ScanMilestoneChip("地面", guide.scannedFloor || SemanticCategory.FLOOR in seen)
                        ScanMilestoneChip("天花板", guide.scannedCeiling || SemanticCategory.CEILING in seen)
                        ScanMilestoneChip("空间物品", seen.any {
                            it.hudGroup == SemanticHudGroup.FURNITURE || it == SemanticCategory.TABLE
                        })
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (depth.needsRetake) {
                StudioKey("切换快速扫描", Modifier.weight(1f)) { BlankCanvasCoordinator.toggleDepth() }
                val serial = depth.serial
                StudioKey("重新取景", Modifier.weight(1f), active = true) {
                    BlankCanvasCoordinator.retakeDepth(serial)
                }
            } else if (depth.enabled) {
                StudioKey("切换快速扫描", Modifier.weight(1.1f), active = depth.unavailable && !depth.ready) {
                    BlankCanvasCoordinator.toggleDepth()
                }
                if (!depth.unavailable && (!depth.atCapacity || depth.stereo))
                    StereoControl(depth.stereo, walking, Modifier.weight(1.1f))
                if (walking && precision) StudioKey("电脑重建…", Modifier.weight(1f), enabled = canUsePc) {
                    explainPc = true
                }
                StudioKey("本机重建", Modifier.weight(1f), active = true, tint = tint,
                    enabled = canLock, action = onLockSpace)
            } else if (fallback) {
                StudioKey("海滨画室 · 免扫描", Modifier.weight(1f), active = true, action = onSwitchAtelier)
            } else {
                StudioKey(if (guide.planesOnly) "只画平面" else "快速进入", Modifier.weight(1f),
                    active = canLock, enabled = canLock, tint = tint, action = onLockSpace)
                if (precision) {
                    StudioKey("行走精扫 · 推荐", Modifier.weight(1.2f), active = !canLock) {
                        BlankCanvasCoordinator.toggleDepth(walk = true)
                    }
                    StudioKey("原地深度精扫", Modifier.weight(1f)) { BlankCanvasCoordinator.toggleDepth() }
                }
            }
        }
    }
}

// Both panels follow the same absolute expiry, even if one is reopened later.
@Composable
private fun rememberWalkFresh(depth: DepthHint): Boolean {
    val sample = depth.walkGuide?.at ?: return false
    if (sample < 0L) return false
    var fresh by remember(depth.serial, sample) {
        mutableStateOf(android.os.SystemClock.elapsedRealtime() - sample in 0L..620L)
    }
    LaunchedEffect(depth.serial, sample) {
        val remaining = sample + 621L - android.os.SystemClock.elapsedRealtime()
        if (remaining in 1L..621L) delay(remaining)
        fresh = false
    }
    return fresh
}

// A fixed, open centre marks the actual view direction, not the user's
// eye gaze or a claim that a particular surface has been reconstructed.
@Composable
private fun WalkAim() {
    val depth by BlankCanvasCoordinator.depthHint.collectAsState()
    if (!depth.enabled || depth.mode != DetailMode.WALK || depth.unavailable) return
    val live by BlankCanvasCoordinator.walkStep.collectAsState()
    val spatial by BlankCanvasCoordinator.walkCue.collectAsState()
    val room by BlankCanvasCoordinator.scanGuideState.collectAsState()
    val fresh = rememberWalkFresh(depth)
    val hint = depth.viewfinderHint(room.chunkCount > 0, live, fresh, spatial) ?: return
    val cue = hint.cue
    val step = live.takeIf { fresh && it == depth.walkGuide?.step }
    val tint = when (cue?.phase) {
        CuePhase.MOVE -> Ice
        CuePhase.AIM, CuePhase.HOLD -> CloudCrystalTokens.AccentGold
        CuePhase.DONE -> CloudCrystalTokens.AccentEmerald
        null -> if (depth.recommended(room.chunkCount > 0)) CloudCrystalTokens.AccentEmerald else Ice
    }
    // The target is exactly at the physical centre, including when digit
    // counts grow or when a two-line instruction changes.
    Box(Modifier.size(226.dp, 156.dp), contentAlignment = Alignment.Center) {
        WalkReticle(depth, step, cue, tint, hint)
        Row(Modifier.align(Alignment.BottomCenter)
            .background(StudioGlass, RoundedCornerShape(15.dp))
            .border(1.dp,tint.copy(.5f), RoundedCornerShape(15.dp))
            .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            if (cue?.showStationMap == true) StationMap(cue)
            else if (hint.directions != 0 || hint.target >= 0) WalkDirections(hint.directions, hint.target)
            Column(if (cue != null) Modifier.width(150.dp) else Modifier,
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text(hint.action, color = if (cue?.phase == CuePhase.DONE) tint else Pearl,
                    fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                if (hint.detail.isNotEmpty()) Text(hint.detail, color = tint,
                    fontSize = if (cue != null) 14.sp else 12.sp, maxLines = 1)
            }
        }
    }
}

@Composable
private fun WalkDirections(directions: Int, target: Int) {
    Canvas(Modifier.size(39.dp)) {
        val s = size.minDimension / 40f
        for (i in 0..7) {
            val captured = (directions and (1 shl i)) != 0
            drawArc(
                color = if (i == target) CloudCrystalTokens.AccentGold else if (captured) Ice else Color(0xff52647b),
                startAngle = -108f + i*45f, sweepAngle = 36f, useCenter = false,
                topLeft = Offset(4f*s,4f*s), size = Size(32f*s,32f*s),
                style = Stroke(width = 5f*s)
            )
        }
        val ahead = center - Offset(0f,8f*s)
        drawLine(Pearl,center + Offset(0f,6f*s),ahead,2.4f*s,StrokeCap.Round)
        for (side in listOf(-1f,1f))
            drawLine(Pearl,ahead,ahead+Offset(4f*side*s,5f*s),2.4f*s,StrokeCap.Round)
    }
}

@Composable
private fun WalkReticle(depth: DepthHint, step: WalkStep?, cue: ScanCue?, tint: Color, hint: ViewfinderHint) {
    val direction = when {
        cue != null -> cue.aimOffset()
        hint.dx != 0 || hint.dy != 0 -> Offset(hint.dx.toFloat(),hint.dy.toFloat())
        step == WalkStep.LEFT -> Offset(-1f, 0f)
        step == WalkStep.RIGHT -> Offset(1f, 0f)
        else -> Offset.Zero
    }
    val hold = depth.walkSignal != com.blankcanvas.spatial.core.scan.WalkSignal.ACTIVE &&
        depth.walkSignal != com.blankcanvas.spatial.core.scan.WalkSignal.COVERED &&
        depth.walkSignal != com.blankcanvas.spatial.core.scan.WalkSignal.NOT_RETAINED
    val accent = when {
        cue?.phase == CuePhase.AIM -> Pearl
        cue != null -> tint
        hold || step == WalkStep.SETTLE -> CloudCrystalTokens.AccentGold
        else -> Ice
    }
    val pointer = CloudCrystalTokens.AccentGold
    Canvas(Modifier.size(40.dp)) {
        val r = 8.8.dp.toPx()
        if (cue?.phase != CuePhase.MOVE) {
            drawCircle(Color(0xA9213346),r,style=Stroke(width=3.5.dp.toPx()))
            drawCircle(accent,r,style=Stroke(width=1.6.dp.toPx()))
        }
        drawCircle(Color(0xBF213346),2.1.dp.toPx())
        drawCircle(Color.White,1.1.dp.toPx())
        if (direction != Offset.Zero) {
            val unit = direction / direction.getDistance()
            val tip = center + unit * 17.dp.toPx()
            val tail = tip - unit * 4.dp.toPx()
            val wing = Offset(-unit.y, unit.x) * 4.dp.toPx()
            fun chevron(color: Color, width: Float) {
                drawLine(color, tail - wing, tip, width, StrokeCap.Round)
                drawLine(color, tail + wing, tip, width, StrokeCap.Round)
            }
            chevron(Color(0xC4213346), 4.dp.toPx())
            chevron(pointer, 2.dp.toPx())
        }
    }
}

@Composable
private fun WalkMarker(mark: WalkMark, tint: Color) {
    val color = when (mark) {
        WalkMark.STILL, WalkMark.LEFT, WalkMark.RIGHT -> CloudCrystalTokens.AccentGold
        else -> tint
    }
    Canvas(Modifier.size(56.dp)) {
        val s = size.minDimension / 56f
        drawCircle(color.copy(alpha = .09f), 26f*s)
        drawCircle(color.copy(alpha = .56f), 26f*s, style = Stroke(width = 1.5f*s))
        fun line(x0: Float, y0: Float, x1: Float, y1: Float) {
            drawLine(color, Offset(x0*s, y0*s), Offset(x1*s, y1*s),
                strokeWidth = 3.1f*s, cap = StrokeCap.Round)
        }
        when (mark) {
            WalkMark.STATION -> {
                // A pair of footprints, with no implied direction of travel.
                for (x in listOf(21f, 35f)) {
                    drawOval(color, Offset((x-4.5f)*s, 16f*s), Size(9f*s, 15f*s))
                    drawCircle(color, 3.6f*s, Offset(x*s, 36f*s))
                }
            }
            WalkMark.AIM -> {
                drawCircle(color, 10f*s, style = Stroke(width = 2.4f*s))
                drawCircle(color, 3.5f*s)
                line(28f,11f,28f,16f)
                line(28f,40f,28f,45f)
                line(11f,28f,16f,28f)
                line(40f,28f,45f,28f)
            }
            WalkMark.STILL -> {
                line(22f,17f,22f,39f)
                line(34f,17f,34f,39f)
            }
            WalkMark.DONE -> {
                line(15f,28f,24f,37f)
                line(24f,37f,42f,18f)
            }
            else -> {
                line(12f,28f,44f,28f)
                if (mark != WalkMark.RIGHT) {
                    line(12f,28f,21f,19f)
                    line(12f,28f,21f,37f)
                }
                if (mark != WalkMark.LEFT) {
                    line(44f,28f,35f,19f)
                    line(44f,28f,35f,37f)
                }
            }
        }
    }
}

@Composable
private fun ScanCompassRing(
    sectorCoverage: List<Boolean>,
    activeSectorIndex: Int,
    progress: Float,
    isReady: Boolean,
) {
    Box(
        modifier = Modifier.size(56.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokePx = 5.5.dp.toPx()
            val inset = strokePx / 2f + 2f
            val arcSize = Size(size.width - inset * 2f, size.height - inset * 2f)
            val topLeft = Offset(inset, inset)
            val sweepDeg = 35f

            for (i in 0 until 8) {
                // Sector 0 = Front (-90 deg in Canvas coordinates), clockwise 45 deg per sector
                val startAngle = -90f + i * 45f - sweepDeg / 2f
                val covered = sectorCoverage.getOrElse(i) { false }
                val isCurrentGaze = i == activeSectorIndex
                val segColor = when {
                    isCurrentGaze && covered -> Color(0xFFFFFFFF)
                    isCurrentGaze -> CloudCrystalTokens.AccentGold
                    covered && isReady -> CloudCrystalTokens.AccentEmerald
                    covered -> CloudCrystalTokens.AccentCyan
                    else -> Color(0xFF334155)
                }
                drawArc(
                    color = segColor,
                    startAngle = startAngle,
                    sweepAngle = sweepDeg,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round),
                )
            }
        }
        Text(
            text = "${(progress * 100f).toInt()}%",
            color = if (isReady) CloudCrystalTokens.AccentEmerald else CloudCrystalTokens.TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.ExtraBold,
        )
    }
}

@Composable
private fun ScanMilestoneChip(label: String, discovered: Boolean) {
    val bg = if (discovered) CloudCrystalTokens.AccentEmerald.copy(alpha = 0.22f) else Color(0x661E293B)
    val border = if (discovered) CloudCrystalTokens.AccentEmerald else CloudCrystalTokens.CardBorder
    val fg = if (discovered) CloudCrystalTokens.AccentEmerald else CloudCrystalTokens.TextSecondary
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(8.dp))
            .padding(horizontal = 7.dp, vertical = 2.dp),
    ) {
        Text(
            text = if (discovered) "$label ✓" else label,
            color = fg,
            fontSize = 10.sp,
            fontWeight = if (discovered) FontWeight.Bold else FontWeight.Medium,
        )
    }
}
