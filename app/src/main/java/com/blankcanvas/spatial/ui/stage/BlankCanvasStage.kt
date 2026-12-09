package com.blankcanvas.spatial.ui.stage

import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.blankcanvas.spatial.WINDOW_HUD_ID
import com.blankcanvas.spatial.WINDOW_HUD_TAG
import com.blankcanvas.spatial.WINDOW_RESULT_ID
import com.blankcanvas.spatial.WINDOW_RESULT_TAG
import com.blankcanvas.spatial.WINDOW_TOOLBOX_ID
import com.blankcanvas.spatial.WINDOW_TOOLBOX_TAG
import com.blankcanvas.spatial.core.BlankCanvasCoordinator
import com.blankcanvas.spatial.core.BlankCanvasFrameSystem
import com.blankcanvas.spatial.core.SpatialWindowCommand
import com.blankcanvas.spatial.core.battle.AppMode
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.AnchorComponent
import com.pico.spatial.core.ecs.AnchorEntity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.ViewCoordinateSpace
import com.pico.spatial.core.ecs.anchor.AnchorTarget
import com.pico.spatial.core.math.Vector3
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
    val statusBanner by BlankCanvasCoordinator.statusBanner.collectAsState()

    var hudOpen by remember { mutableStateOf(true) }
    var spatialViewContent by remember { mutableStateOf<SpatialViewContent?>(null) }

    val hmdProvider = remember { HMDTrackingProvider() }
    val headAnchor = remember {
        AnchorEntity(AnchorTarget.createCameraTarget()).apply {
            setName("BlankCanvasHeadAnchor")
            components[AnchorComponent::class.java]?.apply {
                positionOffset = Vector3(0f, -0.22f, -0.85f)
            }
        }
    }

    // Open Toolbox + HUD multi-window workspace & manage lifecycle
    DisposableEffect(lifecycleOwner) {
        BlankCanvasCoordinator.attachContext(context)
        registerSystem<BlankCanvasFrameSystem>()
        runCatching { hmdProvider.start() }

        val openMainPanels = {
            runCatching {
                spatialNavigator.openWindowContainer(
                    id = WINDOW_TOOLBOX_ID,
                    tag = WINDOW_TOOLBOX_TAG,
                )
            }
            if (hudOpen) {
                runCatching {
                    spatialNavigator.openWindowContainer(
                        id = WINDOW_HUD_ID,
                        tag = WINDOW_HUD_TAG,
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
                        spatialNavigator.closeWindowContainer(WINDOW_HUD_ID, WINDOW_HUD_TAG)
                        spatialNavigator.closeWindowContainer(WINDOW_RESULT_ID, WINDOW_RESULT_TAG)
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            runCatching { unregisterSystem<BlankCanvasFrameSystem>() }
            runCatching { hmdProvider.stop() }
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
                SpatialWindowCommand.ToggleHudWindow -> {
                    hudOpen = !hudOpen
                    runCatching {
                        if (hudOpen) {
                            spatialNavigator.openWindowContainer(WINDOW_HUD_ID, WINDOW_HUD_TAG)
                        } else {
                            spatialNavigator.closeWindowContainer(WINDOW_HUD_ID, WINDOW_HUD_TAG)
                        }
                    }
                }
            }
        }
    }

    // Continuously sample HMD pose (~30Hz) so gaze/aim-assisted spraying always matches user view
    LaunchedEffect(hmdProvider) {
        while (isActive) {
            runCatching {
                val pose = hmdProvider.latestData?.hmdPose
                if (pose != null) {
                    val pos = pose.position
                    val fwd = pose.rotation.rotateVector(Vector3(0f, 0f, -1f))
                    BlankCanvasCoordinator.latestAimOrigin = Vec3f(pos.x, pos.y, pos.z)
                    BlankCanvasCoordinator.latestAimDirection = Vec3f(fwd.x, fwd.y, fwd.z).normalized()
                }
            }
            delay(33L)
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
            // Continuous press-and-drag spray painting via controller/hand/mouse ray
            .pointerInput(context) {
                detectSpatialPointerEvent(
                    context = context,
                    targetedToEntity = TargetEntity.any(),
                ) { pointers ->
                    var consumed = false
                    for (pointer in pointers) {
                        if (!pointer.pressed) continue
                        val content = spatialViewContent
                        val hitWorld = if (content != null) {
                            runCatching {
                                val p3 = pointer.position3D
                                val converted = content.convertPosition(
                                    Vector3(p3.x, p3.y, p3.z),
                                    ViewCoordinateSpace.Global,
                                    content.localSpatialCoordinateSpace,
                                )
                                Vec3f(converted.x, converted.y, converted.z)
                            }.getOrNull()
                        } else {
                            null
                        }

                        if (hitWorld != null) {
                            BlankCanvasCoordinator.handleSurfaceInteraction(
                                hitPosition = hitWorld,
                                targetEntity = pointer.targetedEntity,
                            )
                            consumed = true
                        } else {
                            // Fallback to exact HMD/aim raycast if coordinate space conversion is unavailable
                            BlankCanvasCoordinator.sprayAlongRay()
                            consumed = true
                        }
                    }
                    consumed
                }
            }
            // Crisp single-tap interaction (especially responsive for Semantic One-Click Fill & Paint Bomb)
            .pointerInput(context, density) {
                detectSpatialTapGesture(
                    context = context,
                    targetedToEntity = TargetEntity.any(),
                ) { tap ->
                    val content = spatialViewContent
                    val hitWorld = if (content != null) {
                        runCatching {
                            val p3 = tap.position
                            val converted = content.convertPosition(
                                Vector3(p3.x, p3.y, p3.z),
                                ViewCoordinateSpace.Global,
                                content.localSpatialCoordinateSpace,
                            )
                            Vec3f(converted.x, converted.y, converted.z)
                        }.getOrNull()
                    } else {
                        null
                    }

                    if (hitWorld != null) {
                        BlankCanvasCoordinator.handleSurfaceInteraction(
                            hitPosition = hitWorld,
                            targetEntity = tap.targetEntity,
                        )
                    } else {
                        BlankCanvasCoordinator.sprayAlongRay()
                    }
                }
            },
        initial = { content, attachments ->
            spatialViewContent = content
            Log.i(TAG, "Mounting BlankCanvas 3D world entities into Full Space Stage")
            content.addEntity(BlankCanvasCoordinator.renderer.rootEntity)
            content.addEntity(BlankCanvasCoordinator.aiSpiritSystem.rootEntity)
            content.addEntity(BlankCanvasCoordinator.splashFx.rootEntity)
            content.addEntity(BlankCanvasCoordinator.soundManager.rootEntity)
            content.addEntity(headAnchor)

            attachments.entity(ATTACHMENT_RETICLE)?.apply {
                setName(ATTACHMENT_RETICLE)
                components[TransformComponent::class.java]?.apply {
                    position = Vector3(0f, -0.06f, 0f)
                }
                headAnchor.addChild(this)
            }

            BlankCanvasCoordinator.initializeStageScene()
        },
        attachments = {
            // Subtle bottom-field glass status pill tethered gently to view
            AttachmentPanel(id = ATTACHMENT_RETICLE) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(24.dp))
                        .backgroundMaterial(enable = true, style = Material.Regular)
                        .background(Color(0xB310141E))
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    androidx.compose.foundation.layout.Box(
                        modifier = Modifier
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(activeIndicatorColor),
                    )
                    Text(
                        text = statusBanner,
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        },
    )
}
