package com.blankcanvas.spatial.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
 * Shared Cloud Crystal glassmorphism visual language for BlankCanvas's 3 Spatial Windows.
 */
object CloudCrystalTokens {
    val AccentCyan = Color(0xFF00D2FF)
    val AccentMagenta = Color(0xFFFF2E93)
    val AccentGold = Color(0xFFFFD600)
    val AccentEmerald = Color(0xFF00E5A3)
    val CardBorder = Color(0x38FFFFFF)
    val SelectedBorder = Color(0xE6FFFFFF)
    val SubtleGlassFill = Color(0x22FFFFFF)
    val DarkPillFill = Color(0x400E1320)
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
            .background(Color.Vibrant.withVibrant(Vibrant.Light))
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
                color = Color.Vibrant.withVibrant(Vibrant.Darkest),
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    fontSize = 12.sp,
                    color = Color.Vibrant.withVibrant(Vibrant.Dark),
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
                if (selected) accentColor.copy(alpha = 0.28f) else CloudCrystalTokens.SubtleGlassFill,
            )
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) accentColor else CloudCrystalTokens.CardBorder,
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
            color = if (selected) Color.White else Color.Vibrant.withVibrant(Vibrant.Darkest),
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
    modifier: Modifier = Modifier,
) {
    val pWeight = playerPercent.coerceIn(0f, 100f)
    val aWeight = aiPercent.coerceIn(0f, (100f - pWeight).coerceAtLeast(0f))
    val emptyWeight = (100f - pWeight - aWeight).coerceAtLeast(0f)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(height / 2))
            .background(Color(0x33FFFFFF))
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
                    .background(Color(0x28FFFFFF)),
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
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .spatialHoverEffect()
            .border(
                width = if (selected) 3.dp else 1.dp,
                color = if (selected) CloudCrystalTokens.SelectedBorder else CloudCrystalTokens.CardBorder,
                shape = CircleShape,
            )
            .padding(4.dp)
            .clip(CircleShape)
            .background(color)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (isEraser) {
            Text(
                text = "白",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF1E2430),
            )
        }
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
