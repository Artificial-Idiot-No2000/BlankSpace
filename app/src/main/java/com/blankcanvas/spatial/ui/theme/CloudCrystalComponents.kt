package com.blankcanvas.spatial.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import com.blankcanvas.spatial.core.HistoryHold
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import com.blankcanvas.spatial.ui.stage.viewPoint
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blankcanvas.spatial.core.BlankCanvasCoordinator
import com.blankcanvas.spatial.core.paint.BlankCanvasPalette
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.foundation.vibrant.Vibrant
import com.pico.spatial.ui.foundation.vibrant.withVibrant
import com.pico.spatial.ui.graphics.Vibrant
import com.pico.spatial.ui.platform.Material
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * High-contrast Obsidian Studio Glass visual language designed specifically to pop crisply
 * against BlankCanvas's pure-white architectural outline world.
 */
object CloudCrystalTokens {
    val WindowBackdrop = Color(0xEB0B111E)
    val WindowBorder = Color(0x80475569)
    val CardSurface = Color(0xE6131C2E)
    val CardBorder = Color(0x88526782)
    val SelectedBorder = Color(0xFFF8FAFC)
    val UnselectedPillFill = Color(0xED243249)
    val DarkPillFill = Color(0xE60F172A)
    val TextPrimary = Color(0xFFF8FAFC)
    val TextSecondary = Color(0xFFB7C7DC)
    val TextOnAccent = Color(0xFF090E1A)

    val AccentCyan = Color(0xFF00D2FF)
    val AccentMagenta = Color(0xFFFF2E93)
    val AccentGold = Color(0xFFFFD600)
    val AccentEmerald = Color(0xFF00E5A3)
}

@Composable
fun CloudCrystalSectionCard(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .backgroundMaterial(enable = true, style = Material.Regular)
            .background(CloudCrystalTokens.CardSurface)
            .border(1.dp, CloudCrystalTokens.CardBorder, RoundedCornerShape(18.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = title,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = CloudCrystalTokens.TextPrimary,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        fontSize = 11.sp,
                        color = CloudCrystalTokens.TextSecondary,
                    )
                }
                trailing?.invoke()
            }
        }
        content()
    }
}

@Composable
fun GlassSegmentPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accentColor: Color = CloudCrystalTokens.AccentCyan,
    enabled: Boolean = true,
) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier = modifier
            .studioTarget(shape, enabled)
            .background(
                if (selected) accentColor.copy(alpha = 0.92f) else CloudCrystalTokens.UnselectedPillFill,
            )
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) CloudCrystalTokens.SelectedBorder else CloudCrystalTokens.CardBorder,
                shape = shape,
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = when {
                !enabled -> CloudCrystalTokens.TextSecondary.copy(alpha = 0.6f)
                selected -> CloudCrystalTokens.TextOnAccent
                else -> CloudCrystalTokens.TextPrimary
            },
        )
    }
}

@Composable
fun TerritoryTugBar(
    playerPercent: Float,
    aiPercent: Float,
    playerColor: Color,
    aiColor: Color,
    modifier: Modifier = Modifier,
    height: Dp = 18.dp,
    relativeShareMode: Boolean = false,
) {
    val pWeight: Float
    val aWeight: Float
    val emptyWeight: Float
    if (relativeShareMode) {
        val totalPainted = (playerPercent + aiPercent).coerceAtLeast(0f)
        if (totalPainted > 0f) {
            pWeight = (playerPercent / totalPainted * 100f).coerceIn(0f, 100f)
            aWeight = (100f - pWeight).coerceAtLeast(0f)
            emptyWeight = 0f
        } else {
            pWeight = 0f
            aWeight = 0f
            emptyWeight = 100f
        }
    } else {
        pWeight = playerPercent.coerceIn(0f, 100f)
        aWeight = aiPercent.coerceIn(0f, (100f - pWeight).coerceAtLeast(0f))
        emptyWeight = (100f - pWeight - aWeight).coerceAtLeast(0f)
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(height / 2))
            .background(CloudCrystalTokens.UnselectedPillFill)
            .border(1.dp, CloudCrystalTokens.CardBorder, RoundedCornerShape(height / 2)),
    ) {
        if (pWeight > 0.05f) {
            Box(
                modifier = Modifier
                    .weight(pWeight)
                    .fillMaxHeight()
                    .background(playerColor),
            )
        }
        if (emptyWeight > 0.05f) {
            Box(
                modifier = Modifier
                    .weight(emptyWeight)
                    .fillMaxHeight()
                    .background(Color(0xFF1E293B)),
            )
        }
        if (aWeight > 0.05f) {
            Box(
                modifier = Modifier
                    .weight(aWeight)
                    .fillMaxHeight()
                    .background(aiColor),
            )
        }
    }
}

@Composable
fun ColorSwatchChip(
    color: Color,
    selected: Boolean,
    isEraser: Boolean = false,
    chipSize: Dp = 36.dp,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(chipSize)
            .studioTarget(CircleShape)
            // Keep the visible rim inside the same target as the pigment.
            .clickable(onClick = onClick)
            .border(
                width = if (selected) 2.5.dp else 1.dp,
                color = if (selected) CloudCrystalTokens.SelectedBorder else CloudCrystalTokens.CardBorder,
                shape = CircleShape,
            )
            .padding(3.dp)
            .clip(CircleShape)
            .background(color),
        contentAlignment = Alignment.Center,
    ) {
        if (isEraser) {
            Text(
                text = "擦",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF1E2430),
            )
        }
    }
}

/**
 * Tactile horizontal slider supporting both direct tap-to-jump and smooth drag across
 * spatial pointer / mouse / controller ray.
 * When [gradientColors] is provided, renders a full-width gradient bar (e.g. Hue or Tone picker);
 * otherwise renders an active-fill bar tinted with [accentColor].
 */
@Composable
fun GlassTrackSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    accentColor: Color = CloudCrystalTokens.AccentCyan,
    thumbColor: Color = accentColor,
    gradientColors: List<Color>? = null,
    trackHeight: Dp = 10.dp,
    thumbSize: Dp = 20.dp,
) {
    val clamped = value.coerceIn(0f, 1f)
    val latestOnChange by rememberUpdatedState(onValueChange)
    var trackWidthPx by remember { mutableFloatStateOf(1f) }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(thumbSize + 6.dp)
            .onSizeChanged { size ->
                if (size.width > 0) trackWidthPx = size.width.toFloat()
            }
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val ratio = (offset.x / trackWidthPx).coerceIn(0f, 1f)
                    latestOnChange(ratio)
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    val ratio = (change.position.x / trackWidthPx).coerceIn(0f, 1f)
                    latestOnChange(ratio)
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        val totalWidth = maxWidth
        val trackShape = RoundedCornerShape(trackHeight / 2)
        val travelWidth = (totalWidth - thumbSize).coerceAtLeast(0.dp)

        // Track background
        if (gradientColors != null && gradientColors.size >= 2) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(trackHeight)
                    .clip(trackShape)
                    .background(Brush.horizontalGradient(gradientColors))
                    .border(1.dp, CloudCrystalTokens.CardBorder, trackShape),
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(trackHeight)
                    .clip(trackShape)
                    .background(CloudCrystalTokens.UnselectedPillFill)
                    .border(1.dp, CloudCrystalTokens.CardBorder, trackShape),
            ) {
                val fillWidth = totalWidth * clamped
                if (clamped > 0.005f) {
                    Box(
                        modifier = Modifier
                            .width(fillWidth)
                            .fillMaxHeight()
                            .clip(trackShape)
                            .background(accentColor.copy(alpha = 0.92f)),
                    )
                }
            }
        }

        // Thumb
        Box(
            modifier = Modifier
                .offset(x = travelWidth * clamped)
                .size(thumbSize)
                .clip(CircleShape)
                .background(thumbColor)
                .border(2.5.dp, CloudCrystalTokens.SelectedBorder, CircleShape),
        )
    }
}

@Composable
fun StatBadge(
    label: String,
    value: String,
    accentColor: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(CloudCrystalTokens.DarkPillFill)
            .border(1.dp, accentColor.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = value,
            fontSize = 20.sp,
            fontWeight = FontWeight.ExtraBold,
            color = accentColor,
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            fontSize = 11.sp,
            color = Color(0xD9FFFFFF),
        )
    }
}

/**
 * Registers a Compose UI panel or floating window so controller/hand/mouse rays hovering or
 * clicking inside it NEVER fire the 3D Paint Gun onto room geometry behind the UI.
 */
fun Modifier.registerSpatialUiSurface(surfaceId: String): Modifier = composed {
    DisposableEffect(surfaceId) {
        onDispose {
            BlankCanvasCoordinator.setUiSurfaceHovered(surfaceId, false)
        }
    }
    pointerInput(surfaceId) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val single = event.changes.singleOrNull()
                if ((event.type == PointerEventType.Press || event.type == PointerEventType.Release) &&
                    BlankCanvasCoordinator.isSpatialEmulator) {
                    BlankCanvasCoordinator.recordPanelContact(single?.viewPoint())
                }
                when (event.type) {
                    PointerEventType.Enter,
                    PointerEventType.Move -> {
                        // A pressed drag does not establish a passive hover.
                        // Preserve a separate hovering pointer on the same panel.
                        val down = event.changes.any { it.pressed }
                        if (down) BlankCanvasCoordinator.pressUiSurface(surfaceId,
                            single?.takeIf { it.previousPressed }?.id?.value)
                        if (event.changes.isEmpty() || event.changes.any { !it.pressed && !it.previousPressed })
                            BlankCanvasCoordinator.setUiSurfaceHovered(surfaceId, true, single?.id?.value,
                                passiveMoveAt = single?.uptimeMillis?.takeIf { event.type == PointerEventType.Move })
                        if (event.changes.any { !it.pressed && it.previousPressed })
                            BlankCanvasCoordinator.releaseUiSurface(surfaceId, down)
                    }
                    PointerEventType.Press -> {
                        val down = single?.takeIf { it.pressed && !it.previousPressed }
                        BlankCanvasCoordinator.pressUiSurface(surfaceId, down?.id?.value, initial = true)
                        BlankCanvasCoordinator.notifyUiInteraction(320L)
                    }
                    PointerEventType.Release -> {
                        val up = single?.takeIf { !it.pressed && it.previousPressed }
                        BlankCanvasCoordinator.releaseUiSurface(surfaceId, event.changes.any { it.pressed },
                            up?.id?.value, up?.uptimeMillis ?: 0L)
                    }
                    PointerEventType.Exit -> {
                        BlankCanvasCoordinator.setUiSurfaceHovered(surfaceId, false)
                    }
                    else -> Unit
                }
            }
        }
    }
}

/**
 * VR-native luminous 360° HSV radial color wheel designed for effortless controller-laser
 * and hand-pinch sweeping in 3D space (angle = hue 0..360°, radius = saturation 0..1).
 */
@Composable
fun SpatialColorWheel(
    hueDeg: Float,
    saturation: Float,
    value: Float,
    onHueSatChange: (Float, Float) -> Unit,
    modifier: Modifier = Modifier,
    wheelSize: Dp = 160.dp,
) {
    val latestOnChange by rememberUpdatedState(onHueSatChange)
    var wheelPx by remember { mutableFloatStateOf(320f) }

    val spectrumColors = remember(value) {
        val v = value.coerceIn(0.20f, 1.0f)
        listOf(
            Color(BlankCanvasPalette.hsvToArgb(0f, 1f, v)),
            Color(BlankCanvasPalette.hsvToArgb(60f, 1f, v)),
            Color(BlankCanvasPalette.hsvToArgb(120f, 1f, v)),
            Color(BlankCanvasPalette.hsvToArgb(180f, 1f, v)),
            Color(BlankCanvasPalette.hsvToArgb(240f, 1f, v)),
            Color(BlankCanvasPalette.hsvToArgb(300f, 1f, v)),
            Color(BlankCanvasPalette.hsvToArgb(360f, 1f, v)),
        )
    }

    fun pickAt(pos: Offset) {
        val half = wheelPx * 0.5f
        val radius = (half - 10f).coerceAtLeast(1f)
        val dx = pos.x - half
        val dy = pos.y - half
        val dist = hypot(dx, dy)
        val sat = (dist / radius).coerceIn(0f, 1f)
        var angle = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
        if (angle < 0f) angle += 360f
        BlankCanvasCoordinator.notifyUiInteraction(260L)
        latestOnChange(angle, sat)
    }

    val activeColor = Color(BlankCanvasPalette.hsvToArgb(hueDeg, saturation, value))

    Box(
        modifier = modifier
            .size(wheelSize)
            .onSizeChanged { wheelPx = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(Unit) {
                detectTapGestures { offset -> pickAt(offset) }
            }
            .pointerInput(Unit) {
                detectDragGestures { change, _ ->
                    change.consume()
                    pickAt(change.position)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width * 0.5f, size.height * 0.5f)
            val outerR = (size.minDimension * 0.5f - 8f).coerceAtLeast(10f)

            // Subtle ambient aura ring reflecting active pigment
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(activeColor.copy(alpha = 0.34f), Color.Transparent),
                    center = center,
                    radius = size.minDimension * 0.5f,
                ),
                radius = size.minDimension * 0.5f,
                center = center,
            )

            // Full 360° Hue sweep wheel
            drawCircle(
                brush = Brush.sweepGradient(colors = spectrumColors, center = center),
                radius = outerR,
                center = center,
            )

            // Radial saturation fade (pure white/light core -> full chroma rim)
            val centerTone = Color(BlankCanvasPalette.hsvToArgb(0f, 0f, value.coerceIn(0.20f, 1f)))
            drawCircle(
                brush = Brush.radialGradient(
                    0.0f to centerTone,
                    0.22f to centerTone.copy(alpha = 0.82f),
                    0.72f to centerTone.copy(alpha = 0.14f),
                    1.0f to Color.Transparent,
                    center = center,
                    radius = outerR,
                ),
                radius = outerR,
                center = center,
            )

            // Crisp studio glass rim
            drawCircle(
                color = Color(0x66FFFFFF),
                radius = outerR,
                center = center,
                style = Stroke(width = 2.5f),
            )

            // Glowing floating laser reticle cursor on the wheel
            val rad = Math.toRadians(hueDeg.toDouble())
            val cursorDist = outerR * saturation.coerceIn(0f, 1f)
            val cx = center.x + (cos(rad) * cursorDist).toFloat()
            val cy = center.y + (sin(rad) * cursorDist).toFloat()
            val cursorPos = Offset(cx, cy)

            drawCircle(color = Color(0x99000000), radius = 12f, center = cursorPos)
            drawCircle(color = activeColor, radius = 9.5f, center = cursorPos)
            drawCircle(color = Color.White, radius = 10.5f, center = cursorPos, style = Stroke(width = 3f))
        }
    }
}

/**
 * 3D-shaded floating glass pigment orb showing live specular depth & glow for the selected VR paint.
 */
@Composable
fun SpatialPigmentOrb(
    color: Color,
    modifier: Modifier = Modifier,
    isEraser: Boolean = false,
    orbSize: Dp = 66.dp,
) {
    Box(
        modifier = modifier.size(orbSize),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width * 0.5f, size.height * 0.5f)
            val r = size.minDimension * 0.42f
            val base = if (isEraser) Color(0xFFF1F5F9) else color

            // Outer ambient glow halo
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(base.copy(alpha = 0.52f), Color.Transparent),
                    center = center,
                    radius = size.minDimension * 0.5f,
                ),
                radius = size.minDimension * 0.5f,
                center = center,
            )

            // 3D sphere shading (top-left bright key light -> rich midtone -> deep bottom-right shadow)
            val highlightCenter = Offset(center.x - r * 0.32f, center.y - r * 0.34f)
            drawCircle(
                brush = Brush.radialGradient(
                    0.0f to Color.White.copy(alpha = 0.85f),
                    0.28f to base,
                    0.82f to base.copy(
                        red = base.red * 0.68f,
                        green = base.green * 0.68f,
                        blue = base.blue * 0.68f,
                    ),
                    1.0f to Color(0xFF0A0F1A).copy(alpha = 0.72f),
                    center = highlightCenter,
                    radius = r * 1.48f,
                ),
                radius = r,
                center = center,
            )

            // Crisp specular rim highlight
            drawCircle(
                color = Color.White.copy(alpha = 0.75f),
                radius = r,
                center = center,
                style = Stroke(width = 2.2f),
            )
        }
        if (isEraser) {
            Text(
                text = "擦",
                fontSize = 18.sp,
                fontWeight = FontWeight.Black,
                color = Color(0xFF0F172A),
            )
        }
    }
}

/** On-press history steps with a small countdown on the active button only. */
internal fun Modifier.pressAndHoldRepeat(
    enabled: Boolean,
    label: String,
    onTrigger: () -> Boolean,
): Modifier = composed {
    val scope = rememberCoroutineScope()
    val latestEnabled by rememberUpdatedState(enabled)
    val latestOnTrigger by rememberUpdatedState(onTrigger)
    var progress by remember { mutableFloatStateOf(0f) }
    semantics {
        role = Role.Button
        contentDescription = label
        if (enabled) onClick(label) { latestOnTrigger() } else disabled()
    }.drawWithContent {
        drawContent()
        val fraction = progress
        if (enabled && fraction > 0f) {
            val diameter = (size.minDimension - 5.dp.toPx()).coerceAtLeast(0f)
            drawArc(
                color = Ice, startAngle = -90f, sweepAngle = 360f * fraction, useCenter = false,
                topLeft = Offset((size.width - diameter) / 2, (size.height - diameter) / 2),
                size = Size(diameter, diameter), style = Stroke(2.dp.toPx()),
            )
        }
    }.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val down = awaitPointerEvent(PointerEventPass.Main)
                val emulator = BlankCanvasCoordinator.isSpatialEmulator
                if (down.type == PointerEventType.Exit || emulator && down.type != PointerEventType.Press) continue
                val pointer = down.changes.firstOrNull {
                    it.pressed && if (emulator) !it.previousPressed
                    else down.type == PointerEventType.Press || (!it.previousPressed && !it.isConsumed)
                } ?: continue
                pointer.consume()
                BlankCanvasCoordinator.notifyUiInteraction(320L)
                // This press belongs to this button, even if it just reached the end of history.
                val pressedAt = android.os.SystemClock.uptimeMillis()
                val repeatJob = if (latestEnabled && latestOnTrigger()) {
                    if (emulator) android.util.Log.i("BlankCanvasPerf", "historyStep=press action=$label")
                    scope.launch {
                        val hold = HistoryHold(android.os.SystemClock.uptimeMillis(), emulator)
                        while (isActive && latestEnabled) {
                            val now = android.os.SystemClock.uptimeMillis()
                            if (!hold.stillHeld(now, BlankCanvasCoordinator.wasTriggerHeld)) break
                            val remaining = hold.remaining(now)
                            if (remaining > 0L) {
                                progress = hold.progress(now)
                                delay(minOf(remaining, 34L))
                            } else {
                                BlankCanvasCoordinator.notifyUiInteraction(320L)
                                if (!latestOnTrigger()) break
                                if (emulator) android.util.Log.i("BlankCanvasPerf",
                                    "historyStep=repeat action=$label heldMs=${now - pressedAt}")
                                hold.finishedStep(android.os.SystemClock.uptimeMillis())
                            }
                        }
                    }
                } else null
                try {
                    while (true) {
                        val next = awaitPointerEvent(PointerEventPass.Main)
                        if (next.type == PointerEventType.Exit ||
                            next.changes.none { it.id == pointer.id && it.pressed }) break
                    }
                } finally {
                    repeatJob?.cancel()
                    if (emulator) android.util.Log.i("BlankCanvasPerf",
                        "historyStep=end action=$label heldMs=${android.os.SystemClock.uptimeMillis() - pressedAt}")
                    progress = 0f
                }
            }
        }
    }
}

/** Replaces the window body so clicks cannot reach the controls behind a confirmation. */
@Composable
fun ConfirmCanvasAction(title: String, message: String, cancel: () -> Unit, confirm: () -> Unit) {
    Box(Modifier.fillMaxSize().padding(18.dp), contentAlignment = Alignment.Center) {
        Column(
            Modifier.width(460.dp).background(Color.White.copy(.055f), StudioShape)
                .border(1.dp, Color.White.copy(.14f), StudioShape).padding(26.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Label("$title？", 23, bold = true)
            Text(text = message, color = Mist, fontSize = 17.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                StudioKey("取消", Modifier.weight(1f), action = cancel)
                StudioKey(title, Modifier.weight(1f), active = true, tint = CloudCrystalTokens.AccentGold, action = confirm)
            }
        }
    }
}
