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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import com.blankcanvas.spatial.core.BlankCanvasCoordinator
import com.blankcanvas.spatial.core.BlankCanvasFrameSystem
import com.blankcanvas.spatial.core.SpatialWindowCommand
import com.blankcanvas.spatial.core.battle.AppMode
import com.blankcanvas.spatial.core.battle.BattlePhase
import com.blankcanvas.spatial.core.gun.GunHoldSource
import com.blankcanvas.spatial.core.mesh.MeshSourceMode
import com.blankcanvas.spatial.core.mesh.ScanGuideState
import com.blankcanvas.spatial.core.mesh.SemanticCategory
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.ui.theme.CloudCrystalTokens
import com.blankcanvas.spatial.ui.theme.TerritoryTugBar
import com.blankcanvas.spatial.ui.theme.pressAndHoldRepeat
import com.blankcanvas.spatial.ui.theme.registerSpatialUiSurface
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
import com.pico.spatial.tracking.hand.HandTrackingProvider
import com.pico.spatial.tracking.hmd.HMDTrackingProvider
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.dsl.registerSystem
import com.pico.spatial.ui.foundation.dsl.unregisterSystem
import com.pico.spatial.ui.foundation.gesture.TargetEntity
import com.pico.spatial.ui.foundation.gesture.detectSpatialPointerEvent
import com.pico.spatial.ui.foundation.gesture.detectSpatialTapGesture
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.platform.Material
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

private const val TAG = "BlankCanvasStage"
private const val ATTACHMENT_RETICLE = "blankcanvas_aim_reticle"
private const val ATTACHMENT_BATTLE_HUD = "blankcanvas_battle_hud"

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
    val density = LocalDensity.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val spatialNavigator = LocalSpatialNavigator.current

    val appMode by BlankCanvasCoordinator.appMode.collectAsState()
    val selectedColor by BlankCanvasCoordinator.selectedColor.collectAsState()
    val battleState by BlankCanvasCoordinator.battleState.collectAsState()
    val areaStats by BlankCanvasCoordinator.areaStats.collectAsState()
    val statusBanner by BlankCanvasCoordinator.statusBanner.collectAsState()
    val gunHoldSource by BlankCanvasCoordinator.gunHoldSource.collectAsState()
    val isScanning by BlankCanvasCoordinator.isScanning.collectAsState()
    val isSpaceLocked by BlankCanvasCoordinator.isSpaceLocked.collectAsState()
    val scanGuideState by BlankCanvasCoordinator.scanGuideState.collectAsState()
    val welcomeToastText by BlankCanvasCoordinator.welcomeToastText.collectAsState()
    val canvasOpacityMode by BlankCanvasCoordinator.canvasOpacityMode.collectAsState()
    val canUndo by BlankCanvasCoordinator.canUndo.collectAsState()
    val isPalette3DVisible by BlankCanvasCoordinator.isPalette3DVisible.collectAsState()

    // Tracks last SpatialView pointer press timestamp to deduplicate tap-on-release double painting
    val lastSpatialPointerPressMs = remember { java.util.concurrent.atomic.AtomicLong(0L) }
    var spatialViewContent by remember { mutableStateOf<SpatialViewContent?>(null) }

    val hmdProvider = remember { HMDTrackingProvider() }
    val controllerProvider = remember { ControllerTrackingProvider() }
    val handProvider = remember { HandTrackingProvider() }
    val latestControllerAction = remember { java.util.concurrent.atomic.AtomicReference<ControllerActionData?>(null) }
    val prevMenuButtonPressed = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    val prevUndoButtonPressed = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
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
    val worldRootEntity = remember {
        Entity().apply {
            setName("BlankCanvasOpenXRWorldRoot")
            components.set(TransformComponent())
        }
    }
    val lastAlignedWorldPos = remember { java.util.concurrent.atomic.AtomicReference<Vector3?>(null) }
    val lastAlignedWorldRot = remember { java.util.concurrent.atomic.AtomicReference<Quat?>(null) }
    val lastAlignedWorldScale = remember { java.util.concurrent.atomic.AtomicReference<Vector3?>(null) }

    // Open Toolbox + HUD multi-window workspace & manage lifecycle
    DisposableEffect(lifecycleOwner) {
        BlankCanvasCoordinator.attachContext(context)
        registerSystem<BlankCanvasFrameSystem>()
        val actionListener = object : ControllerTrackingProvider.ControllerActionListener {
            override fun onControllerAction(actionData: ControllerActionData) {
                latestControllerAction.set(actionData)
                val menuPressed = (actionData.right?.bButtonPressed == true) ||
                    (actionData.left?.yButtonPressed == true)
                val wasMenuPressed = prevMenuButtonPressed.getAndSet(menuPressed)
                if (menuPressed && !wasMenuPressed) {
                    BlankCanvasCoordinator.toggleToolboxWindow()
                }

                // A / X button -> Instant Undo without opening Toolbox
                val undoPressed = (actionData.right?.aButtonPressed == true) ||
                    (actionData.left?.xButtonPressed == true)
                val wasUndoPressed = prevUndoButtonPressed.getAndSet(undoPressed)
                if (undoPressed && !wasUndoPressed) {
                    BlankCanvasCoordinator.undoLastStroke()
                }

                // Hold Grip -> Temporary Eraser mode
                val gripHeld = (actionData.right?.let { it.gripPressed || it.gripValue > 0.45f } == true) ||
                    (actionData.left?.let { it.gripPressed || it.gripValue > 0.45f } == true)
                BlankCanvasCoordinator.setTemporaryEraserHeld(gripHeld)
            }
        }
        runCatching { hmdProvider.start() }
        runCatching {
            controllerProvider.addControllerActionListener(actionListener)
            controllerProvider.start()
        }
        runCatching { handProvider.start() }

        val openMainPanels = {
            if (BlankCanvasCoordinator.isToolboxMounted) {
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
                Lifecycle.Event.ON_RESUME -> openMainPanels()
                Lifecycle.Event.ON_PAUSE -> {
                    runCatching {
                        spatialNavigator.closeWindowContainer(WINDOW_TOOLBOX_ID, WINDOW_TOOLBOX_TAG)
                        spatialNavigator.closeWindowContainer(WINDOW_RESULT_ID, WINDOW_RESULT_TAG)
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            BlankCanvasCoordinator.framePoseSync = null
            lifecycleOwner.lifecycle.removeObserver(observer)
            runCatching { unregisterSystem<BlankCanvasFrameSystem>() }
            runCatching { hmdProvider.stop() }
            runCatching {
                controllerProvider.removeControllerActionListener(actionListener)
                controllerProvider.stop()
            }
            runCatching { handProvider.stop() }
            BlankCanvasCoordinator.cleanupStage()
        }
    }

    // Listen for cross-window open/close commands (e.g. Battle finished -> open Result window)
    LaunchedEffect(spatialNavigator) {
        BlankCanvasCoordinator.windowCommands.collect { command ->
            when (command) {
                is SpatialWindowCommand.OpenResultWindow -> {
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
                    // Auto-hide 3D Floating Palette so it never overlaps or blocks the Toolbox menu
                    if (BlankCanvasCoordinator.isPalette3DVisible.value) {
                        BlankCanvasCoordinator.setSpatialPalette3DVisible(false)
                    }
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
                        BlankCanvasCoordinator.recordToolboxSpawnPose()
                        spatialNavigator.openWindowContainer(WINDOW_TOOLBOX_ID, WINDOW_TOOLBOX_TAG)

                        // Self-healing fallback: if PICO WorldSpace kept a stale minimized/zombie container
                        // while Compose was disposed, force-close and re-open cleanly so the button NEVER deadlocks!
                        var openWaitMs = 0L
                        while (!BlankCanvasCoordinator.isToolboxMounted && openWaitMs < 360L) {
                            delay(40L)
                            openWaitMs += 40L
                        }
                        if (!BlankCanvasCoordinator.isToolboxMounted) {
                            Log.w(TAG, "Toolbox did not mount on first open; force-cycling WindowContainer")
                            spatialNavigator.closeWindowContainer(WINDOW_TOOLBOX_ID, WINDOW_TOOLBOX_TAG)
                            delay(220L)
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
                                if (BlankCanvasCoordinator.isPalette3DVisible.value) {
                                    BlankCanvasCoordinator.setSpatialPalette3DVisible(false)
                                }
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
                            if (BlankCanvasCoordinator.isPalette3DVisible.value) {
                                BlankCanvasCoordinator.setSpatialPalette3DVisible(false)
                            }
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
        BlankCanvasCoordinator.framePoseSync = {
            runCatching {
                spatialViewContent?.let { content ->
                    val stageOrigin = content.localSpatialCoordinateSpace.origin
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

                val ctrlData = controllerProvider.latestData
                val ctrlAction = latestControllerAction.get()
                val rightCtrl = ctrlData?.right
                val leftCtrl = ctrlData?.left

                val handData = handProvider.latestData
                val rightAim = handData?.rightAim
                val leftAim = handData?.leftAim

                when {
                    rightCtrl != null && isValidPose(rightCtrl.position) -> {
                        val triggerHeld = ctrlAction?.right?.let {
                            it.triggerPressed || it.triggerValue > 0.35f
                        } ?: false
                        ctrlAction?.right?.thumbstickValue?.y?.let { stickY ->
                            BlankCanvasCoordinator.adjustBrushRadiusByThumbstick(stickY, 0.016f)
                        }
                        BlankCanvasCoordinator.updateGunTrackingPose(
                            position = Vec3f(rightCtrl.position.x, rightCtrl.position.y, rightCtrl.position.z),
                            rotation = rightCtrl.rotation,
                            source = GunHoldSource.CONTROLLER_RIGHT,
                            isTriggerHeld = triggerHeld,
                        )
                    }
                    leftCtrl != null && isValidPose(leftCtrl.position) -> {
                        val triggerHeld = ctrlAction?.left?.let {
                            it.triggerPressed || it.triggerValue > 0.35f
                        } ?: false
                        ctrlAction?.left?.thumbstickValue?.y?.let { stickY ->
                            BlankCanvasCoordinator.adjustBrushRadiusByThumbstick(stickY, 0.016f)
                        }
                        BlankCanvasCoordinator.updateGunTrackingPose(
                            position = Vec3f(leftCtrl.position.x, leftCtrl.position.y, leftCtrl.position.z),
                            rotation = leftCtrl.rotation,
                            source = GunHoldSource.CONTROLLER_LEFT,
                            isTriggerHeld = triggerHeld,
                        )
                    }
                    rightAim != null && rightAim.isReady && isValidPose(rightAim.aimPose.position) -> {
                        val pinchHeld = (handData.rightPinch?.pinchValue ?: 0f) > 0.65f
                        BlankCanvasCoordinator.updateGunTrackingPose(
                            position = Vec3f(
                                rightAim.aimPose.position.x,
                                rightAim.aimPose.position.y,
                                rightAim.aimPose.position.z,
                            ),
                            rotation = rightAim.aimPose.rotation,
                            source = GunHoldSource.HAND_RIGHT,
                            isTriggerHeld = pinchHeld,
                        )
                    }
                    leftAim != null && leftAim.isReady && isValidPose(leftAim.aimPose.position) -> {
                        val pinchHeld = (handData.leftPinch?.pinchValue ?: 0f) > 0.65f
                        BlankCanvasCoordinator.updateGunTrackingPose(
                            position = Vec3f(
                                leftAim.aimPose.position.x,
                                leftAim.aimPose.position.y,
                                leftAim.aimPose.position.z,
                            ),
                            rotation = leftAim.aimPose.rotation,
                            source = GunHoldSource.HAND_LEFT,
                            isTriggerHeld = pinchHeld,
                        )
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
                            val gunPos = Vec3f(
                                pos.x + right.x * 0.21f - up.x * 0.17f + fwd.x * 0.36f,
                                pos.y + right.y * 0.21f - up.y * 0.17f + fwd.y * 0.36f,
                                pos.z + right.z * 0.21f - up.z * 0.17f + fwd.z * 0.36f,
                            )
                            val convergeYaw = Quat(Vector3(0f, 1f, 0f), 0.06f)
                            BlankCanvasCoordinator.updateGunTrackingPose(
                                position = gunPos,
                                rotation = (rot * convergeYaw).normalize(),
                                source = GunHoldSource.HMD_ASSIST,
                                isTriggerHeld = false,
                            )
                        }
                    }
                }
            }
        }
        onDispose {
            BlankCanvasCoordinator.framePoseSync = null
        }
    }

    val activeIndicatorColor = remember(appMode, selectedColor, battleState.teamPreset) {
        val argb = if (appMode == AppMode.BATTLE) {
            battleState.teamPreset.playerArgb
        } else {
            selectedColor.argb
        }
        Color(argb)
    }

    SpatialView(
        modifier = Modifier
            .fillMaxSize()
            // Continuous press-and-drag spray painting via controller/hand/mouse ray
            .pointerInput(context) {
                detectSpatialPointerEvent(
                    context = context,
                    targetedToEntity = TargetEntity.any(),
                ) { pointers ->
                    if (!BlankCanvasCoordinator.isSpaceLocked.value || BlankCanvasCoordinator.isUiPointerActive()) {
                        BlankCanvasCoordinator.clearActiveSpatialPointerHold()
                        return@detectSpatialPointerEvent false
                    }
                    var consumed = false
                    var anyPressed = false
                    val nowMs = java.lang.System.currentTimeMillis()
                    for (pointer in pointers) {
                        if (!pointer.pressed) continue
                        val target = pointer.targetedEntity
                        val isValidPaintTarget = target == null ||
                            BlankCanvasCoordinator.renderer.isCanvasEntity(target) ||
                            BlankCanvasCoordinator.aiSpiritSystem.resolveSpiritId(target) != null
                        if (!isValidPaintTarget) continue

                        anyPressed = true
                        lastSpatialPointerPressMs.set(nowMs)
                        BlankCanvasCoordinator.markSpatialPointerConsumed(nowMs)

                        val content = spatialViewContent
                        val hitWorld = if (content != null) {
                            runCatching {
                                val p3 = pointer.position3D
                                val stageOrigin = content.localSpatialCoordinateSpace.origin
                                val inStage = content.convertPosition(
                                    Vector3(p3.x, p3.y, p3.z),
                                    ViewCoordinateSpace.Global,
                                    content.localSpatialCoordinateSpace,
                                )
                                val inOpenXRWorld = worldRootEntity.convertPositionFrom(inStage, stageOrigin)
                                Vec3f(inOpenXRWorld.x, inOpenXRWorld.y, inOpenXRWorld.z)
                            }.getOrNull()
                        } else {
                            null
                        }

                        if (hitWorld != null) {
                            BlankCanvasCoordinator.updateActiveSpatialPointerHold(
                                hitPos = hitWorld,
                                targetEntity = target,
                                nowMs = nowMs,
                            )
                            BlankCanvasCoordinator.handleSurfaceInteraction(
                                hitPosition = hitWorld,
                                targetEntity = target,
                            )
                            consumed = true
                        } else {
                            BlankCanvasCoordinator.sprayAlongRay()
                            consumed = true
                        }
                    }
                    if (!anyPressed && lastSpatialPointerPressMs.get() > 0L) {
                        BlankCanvasCoordinator.clearActiveSpatialPointerHold()
                        BlankCanvasCoordinator.breakFineStrokeChain()
                    }
                    consumed
                }
            }
            // Crisp single-tap interaction (deduplicated against detectSpatialPointerEvent to prevent double dots)
            .pointerInput(context, density) {
                detectSpatialTapGesture(
                    context = context,
                    targetedToEntity = TargetEntity.any(),
                ) { tap ->
                    val nowMs = java.lang.System.currentTimeMillis()
                    if (!BlankCanvasCoordinator.isSpaceLocked.value || BlankCanvasCoordinator.isUiPointerActive(nowMs)) {
                        return@detectSpatialTapGesture
                    }
                    if (nowMs - lastSpatialPointerPressMs.get() < 220L) {
                        // Already painted cleanly on press by detectSpatialPointerEvent; avoid duplicate stroke!
                        return@detectSpatialTapGesture
                    }
                    val target = tap.targetEntity
                    val isValidPaintTarget = target == null ||
                        BlankCanvasCoordinator.renderer.isCanvasEntity(target) ||
                        BlankCanvasCoordinator.aiSpiritSystem.resolveSpiritId(target) != null
                    if (!isValidPaintTarget) return@detectSpatialTapGesture

                    BlankCanvasCoordinator.markSpatialPointerConsumed(nowMs)
                    val content = spatialViewContent
                    val hitWorld = if (content != null) {
                        runCatching {
                            val p3 = tap.position
                            val stageOrigin = content.localSpatialCoordinateSpace.origin
                            val inStage = content.convertPosition(
                                Vector3(p3.x, p3.y, p3.z),
                                ViewCoordinateSpace.Global,
                                content.localSpatialCoordinateSpace,
                            )
                            val inOpenXRWorld = worldRootEntity.convertPositionFrom(inStage, stageOrigin)
                            Vec3f(inOpenXRWorld.x, inOpenXRWorld.y, inOpenXRWorld.z)
                        }.getOrNull()
                    } else {
                        null
                    }

                    if (hitWorld != null) {
                        BlankCanvasCoordinator.handleSurfaceInteraction(
                            hitPosition = hitWorld,
                            targetEntity = target,
                        )
                    } else {
                        BlankCanvasCoordinator.sprayAlongRay()
                    }
                    BlankCanvasCoordinator.breakFineStrokeChain()
                }
            },
        initial = { content, attachments ->
            spatialViewContent = content
            Log.i(TAG, "Mounting BlankCanvas 3D world entities into Full Space Stage")
            runCatching {
                val stageOrigin = content.localSpatialCoordinateSpace.origin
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
            worldRootEntity.addChild(BlankCanvasCoordinator.aiSpiritSystem.rootEntity)
            worldRootEntity.addChild(BlankCanvasCoordinator.splashFx.rootEntity)
            worldRootEntity.addChild(BlankCanvasCoordinator.scanWaveFx.rootEntity)
            worldRootEntity.addChild(BlankCanvasCoordinator.worldAtmosphereFx.rootEntity)
            worldRootEntity.addChild(BlankCanvasCoordinator.paintGun.rootEntity)
            worldRootEntity.addChild(BlankCanvasCoordinator.spatialPalette3D.rootEntity)
            worldRootEntity.addChild(BlankCanvasCoordinator.soundManager.rootEntity)
            content.addEntity(worldRootEntity)
            content.addEntity(headAnchor)

            attachments.entity(ATTACHMENT_RETICLE)?.apply {
                setName(ATTACHMENT_RETICLE)
                components[TransformComponent::class.java]?.apply {
                    position = Vector3(0f, -0.27f, 0f)
                }
                headAnchor.addChild(this)
            }

            attachments.entity(ATTACHMENT_BATTLE_HUD)?.apply {
                setName(ATTACHMENT_BATTLE_HUD)
                components[TransformComponent::class.java]?.apply {
                    position = Vector3(0f, 0.22f, -0.06f)
                }
                headAnchor.addChild(this)
            }

            BlankCanvasCoordinator.initializeStageScene()
        },
        attachments = {
            // 1. Pinned Top Slot: Battle HUD during active match, OR Scan Guide Banner while scanning
            AttachmentPanel(id = ATTACHMENT_BATTLE_HUD) {
                if (appMode == AppMode.BATTLE && battleState.phase == BattlePhase.ACTIVE) {
                    val playerColor = Color(battleState.teamPreset.playerArgb)
                    val aiColor = Color(battleState.teamPreset.aiArgb)
                    val isUrgent = battleState.remainingSeconds <= 15f

                    Column(
                        modifier = Modifier
                            .registerSpatialUiSurface("hud_top_banner")
                            .width(420.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(CloudCrystalTokens.WindowBackdrop)
                            .border(
                                width = 1.5.dp,
                                color = if (isUrgent) CloudCrystalTokens.AccentMagenta else CloudCrystalTokens.WindowBorder,
                                shape = RoundedCornerShape(20.dp),
                            )
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val totalTurf = areaStats.playerAreaSqm + areaStats.aiAreaSqm
                        val playerShare = if (totalTurf > 0.001f) areaStats.playerAreaSqm / totalTurf * 100f else 50f
                        val aiShare = if (totalTurf > 0.001f) 100f - playerShare else 50f

                        Row(
                            modifier = Modifier.width(388.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "我方 ${"%.0f".format(playerShare)}% (${"%.1f".format(areaStats.playerAreaSqm)}m²)",
                                color = playerColor,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.ExtraBold,
                            )
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        if (isUrgent) CloudCrystalTokens.AccentMagenta
                                        else Color(0xFF1E293B),
                                    )
                                    .padding(horizontal = 12.dp, vertical = 3.dp),
                            ) {
                                Text(
                                    text = battleState.formattedTimer,
                                    color = Color.White,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Black,
                                )
                            }
                            Text(
                                text = "AI ${"%.0f".format(aiShare)}% (${"%.1f".format(areaStats.aiAreaSqm)}m²)",
                                color = aiColor,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.ExtraBold,
                            )
                        }

                        TerritoryTugBar(
                            playerPercent = areaStats.playerPercent,
                            aiPercent = areaStats.aiPercent,
                            playerColor = playerColor,
                            aiColor = aiColor,
                            height = 12.dp,
                            relativeShareMode = true,
                        )

                        if (battleState.spirits.isNotEmpty()) {
                            Row(
                                modifier = Modifier.width(388.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                battleState.spirits.forEach { spirit ->
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        Text(
                                            text = if (spirit.isStunned) {
                                                "${spirit.label} 眩晕 ${"%.1f".format(spirit.stunRemainingSec)}s"
                                            } else {
                                                spirit.label
                                            },
                                            color = if (spirit.isStunned) playerColor else CloudCrystalTokens.TextSecondary,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        if (!spirit.isStunned) {
                                            repeat(spirit.maxHitsToBurst) { pip ->
                                                Box(
                                                    modifier = Modifier
                                                        .size(7.dp)
                                                        .clip(CircleShape)
                                                        .background(
                                                            if (pip < spirit.hitCount) CloudCrystalTokens.AccentGold
                                                            else Color(0x44FFFFFF),
                                                        ),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else if (isScanning && !isSpaceLocked) {
                    GuidedScanCompassBanner(
                        guide = scanGuideState,
                        onLockSpace = { BlankCanvasCoordinator.lockCurrentSpace() },
                        onSwitchMockRoom = { BlankCanvasCoordinator.selectMeshSourceMode(MeshSourceMode.MOCK_ROOM) },
                    )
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

            // 2. Pinned Bottom Dock: active color + fixed-width status + fixed-slot press-and-hold Undo + 3D Palette + Menu
            AttachmentPanel(id = ATTACHMENT_RETICLE) {
                Row(
                    modifier = Modifier
                        .registerSpatialUiSurface("hud_bottom_dock")
                        .clip(RoundedCornerShape(24.dp))
                        .background(CloudCrystalTokens.WindowBackdrop)
                        .border(1.dp, CloudCrystalTokens.WindowBorder, RoundedCornerShape(24.dp))
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(activeIndicatorColor),
                    )
                    // Fixed width prevents Undo & action buttons from EVER shifting horizontally (BUG-021)
                    Text(
                        text = "${gunHoldSource.labelZh} · $statusBanner",
                        color = CloudCrystalTokens.TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.width(228.dp),
                    )
                    if (appMode == AppMode.CREATIVE) {
                        val undoEnabled = canUndo && isSpaceLocked
                        Box(
                            modifier = Modifier
                                .width(54.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(
                                    if (undoEnabled) Color(0xE61E3A5F)
                                    else Color(0x661E293B),
                                )
                                .border(
                                    width = 1.dp,
                                    color = if (undoEnabled) CloudCrystalTokens.AccentCyan else CloudCrystalTokens.CardBorder.copy(alpha = 0.45f),
                                    shape = RoundedCornerShape(14.dp),
                                )
                                .pressAndHoldRepeat(enabled = undoEnabled) {
                                    BlankCanvasCoordinator.undoLastStroke()
                                }
                                .padding(vertical = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "撤销",
                                color = if (undoEnabled) CloudCrystalTokens.TextPrimary else CloudCrystalTokens.TextSecondary.copy(alpha = 0.55f),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .width(60.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(
                                    when {
                                        isPalette3DVisible -> CloudCrystalTokens.AccentCyan
                                        isSpaceLocked -> CloudCrystalTokens.UnselectedPillFill
                                        else -> Color(0x661E293B)
                                    },
                                )
                                .border(
                                    width = 1.dp,
                                    color = if (isPalette3DVisible) Color.White else CloudCrystalTokens.CardBorder,
                                    shape = RoundedCornerShape(14.dp),
                                )
                                .clickable(enabled = isSpaceLocked) {
                                    BlankCanvasCoordinator.toggleSpatialPalette3D()
                                }
                                .padding(vertical = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "3D色盘",
                                color = when {
                                    isPalette3DVisible -> CloudCrystalTokens.TextOnAccent
                                    isSpaceLocked -> CloudCrystalTokens.TextPrimary
                                    else -> CloudCrystalTokens.TextSecondary.copy(alpha = 0.55f)
                                },
                                fontSize = 11.sp,
                                fontWeight = FontWeight.ExtraBold,
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                if (canvasOpacityMode.alpha < 0.99f) CloudCrystalTokens.AccentEmerald
                                else CloudCrystalTokens.UnselectedPillFill,
                            )
                            .border(1.dp, CloudCrystalTokens.CardBorder, RoundedCornerShape(14.dp))
                            .clickable { BlankCanvasCoordinator.cycleCanvasOpacityMode() }
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = canvasOpacityMode.shortLabelZh,
                            color = if (canvasOpacityMode.alpha < 0.99f) CloudCrystalTokens.TextOnAccent else CloudCrystalTokens.TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(CloudCrystalTokens.AccentCyan)
                            .clickable { BlankCanvasCoordinator.openToolboxWindow() }
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = "打开菜单",
                            color = CloudCrystalTokens.TextOnAccent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold,
                        )
                    }
                }
            }
        },
    )
}

private fun isValidPose(v: Vector3): Boolean =
    v.x.isFinite() && v.y.isFinite() && v.z.isFinite() &&
        (kotlin.math.abs(v.x) > 1e-4f || kotlin.math.abs(v.y) > 1e-4f || kotlin.math.abs(v.z) > 1e-4f)

/**
 * Flagship real-device spatial scan onboarding banner featuring:
 * - Animated 8-sector 360° compass ring tracking both scanned mesh coverage and live head gaze
 * - Smooth animated progress bar & contextual directional guidance ("turn right / look up")
 * - Semantic milestone pills (墙面 / 地面 / 天花板 / 家具) lighting up as real surfaces lock in
 * - Pulsing readiness CTA button + graceful Mock Room fallback when SLAM takes >7.5s
 */
@Composable
private fun GuidedScanCompassBanner(
    guide: ScanGuideState,
    onLockSpace: () -> Unit,
    onSwitchMockRoom: () -> Unit,
) {
    // Keep continuous 60fps pulsing in native 3D ECS (SpatialScanWaveEffect) instead of
    // infinite Compose recompositions on AttachmentPanel (which throttles SurfaceComposerClient IPC).
    val animatedProgress by animateFloatAsState(
        targetValue = guide.progress.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
        label = "scanProgress",
    )

    val borderColor = if (guide.isReadyToLock) {
        CloudCrystalTokens.AccentEmerald
    } else {
        CloudCrystalTokens.AccentCyan
    }

    val hasWall = SemanticCategory.WALL in guide.discoveredCategories
    val hasFloor = guide.scannedFloor || SemanticCategory.FLOOR in guide.discoveredCategories
    val hasCeiling = guide.scannedCeiling || SemanticCategory.CEILING in guide.discoveredCategories
    val hasFurniture = guide.discoveredCategories.any {
        it in setOf(
            SemanticCategory.TABLE,
            SemanticCategory.SOFA,
            SemanticCategory.CHAIR,
            SemanticCategory.CABINET,
            SemanticCategory.LAMP,
            SemanticCategory.OTHER,
        )
    }

    Row(
        modifier = Modifier
            .registerSpatialUiSurface("hud_top_banner")
            .width(548.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(CloudCrystalTokens.WindowBackdrop)
            .border(1.5.dp, borderColor, RoundedCornerShape(22.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 1. Live 360° 8-Sector Scan Compass Ring
        ScanCompassRing(
            sectorCoverage = guide.sectorCoverage,
            activeSectorIndex = guide.activeSectorIndex,
            progress = animatedProgress,
            isReady = guide.isReadyToLock,
        )

        // 2. Headline + Smooth Progress Bar + Contextual Hint + Semantic Badges
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                text = guide.headlineZh,
                color = CloudCrystalTokens.TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.ExtraBold,
            )

            // Smooth animated progress track
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Color(0xFF1E293B)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(animatedProgress.coerceIn(0.04f, 1f))
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(
                            if (guide.isReadyToLock) CloudCrystalTokens.AccentEmerald
                            else CloudCrystalTokens.AccentCyan,
                        ),
                )
            }

            Text(
                text = guide.hintZh,
                color = CloudCrystalTokens.TextSecondary,
                fontSize = 11.sp,
            )

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ScanMilestoneChip("墙面", hasWall)
                ScanMilestoneChip("地面", hasFloor)
                ScanMilestoneChip("天花板", hasCeiling)
                ScanMilestoneChip("空间物品", hasFurniture)
            }
        }

        // 3. Action Column: Ready CTA + Optional Fallback
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val ctaBg = if (guide.isReadyToLock) {
                CloudCrystalTokens.AccentEmerald
            } else {
                CloudCrystalTokens.UnselectedPillFill
            }
            val ctaTextColor = if (guide.isReadyToLock) {
                CloudCrystalTokens.TextOnAccent
            } else {
                CloudCrystalTokens.TextPrimary
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(ctaBg)
                    .border(
                        width = if (guide.isReadyToLock) 1.5.dp else 1.dp,
                        color = if (guide.isReadyToLock) Color.White else CloudCrystalTokens.CardBorder,
                        shape = RoundedCornerShape(14.dp),
                    )
                    .clickable(onClick = onLockSpace)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (guide.isReadyToLock) "进入创作空间" else "直接锁定",
                    color = ctaTextColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold,
                )
            }

            if (guide.showFallbackHint) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(CloudCrystalTokens.DarkPillFill)
                        .border(1.dp, CloudCrystalTokens.AccentCyan.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                        .clickable(onClick = onSwitchMockRoom)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = "演练房间",
                        color = CloudCrystalTokens.AccentCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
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
