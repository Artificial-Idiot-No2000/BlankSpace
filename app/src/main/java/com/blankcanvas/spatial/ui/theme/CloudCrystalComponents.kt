package com.blankcanvas.spatial.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.foundation.vibrant.Vibrant
import com.pico.spatial.ui.foundation.vibrant.withVibrant
import com.pico.spatial.ui.graphics.Vibrant
import com.pico.spatial.ui.platform.Material

/**
 * High-contrast Obsidian Studio Glass visual language designed specifically to pop crisply
 * against BlankCanvas's pure-white architectural outline world.
 */
object CloudCrystalTokens {
    val WindowBackdrop = Color(0xEB0B111E)
    val WindowBorder = Color(0x80475569)
    val CardSurface = Color(0xE6131C2E)
    val CardBorder = Color(0x66475569)
    val SelectedBorder = Color(0xFFF8FAFC)
    val UnselectedPillFill = Color(0xCC1E293B)
    val DarkPillFill = Color(0xE60F172A)
    val TextPrimary = Color(0xFFF8FAFC)
    val TextSecondary = Color(0xFF94A3B8)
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
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    fontSize = 12.sp,
                    color = CloudCrystalTokens.TextSecondary,
                )
            }
        }
        content()
    }
}

@Composable
fun GlassSegmentPill(
    label: String,
    selected: Boolean,
    accentColor: Color = CloudCrystalTokens.AccentCyan,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .spatialHoverEffect()
            .background(
                if (selected) accentColor.copy(alpha = 0.92f) else CloudCrystalTokens.UnselectedPillFill,
            )
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) CloudCrystalTokens.SelectedBorder else CloudCrystalTokens.CardBorder,
                shape = shape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) CloudCrystalTokens.TextOnAccent else CloudCrystalTokens.TextPrimary,
        )
    }
}

@Composable
fun TerritoryTugBar(
    playerPercent: Float,
    aiPercent: Float,
    playerColor: Color,
    aiColor: Color,
    height: Dp = 18.dp,
    relativeShareMode: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val pWeight: Float
    val aWeight: Float
    val emptyWeight: Float
    if (relativeShareMode) {
        val totalPainted = (playerPercent + aiPercent).coerceAtLeast(0f)
        if (totalPainted > 0.005f) {
            pWeight = (playerPercent / totalPainted * 100f).coerceIn(2f, 98f)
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
            .clip(CircleShape)
            .spatialHoverEffect()
            .border(
                width = if (selected) 2.5.dp else 1.dp,
                color = if (selected) CloudCrystalTokens.SelectedBorder else CloudCrystalTokens.CardBorder,
                shape = CircleShape,
            )
            .padding(3.dp)
            .clip(CircleShape)
            .background(color)
            .clickable(onClick = onClick),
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
    accentColor: Color = CloudCrystalTokens.AccentCyan,
    thumbColor: Color = accentColor,
    gradientColors: List<Color>? = null,
    trackHeight: Dp = 10.dp,
    thumbSize: Dp = 20.dp,
    modifier: Modifier = Modifier,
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
