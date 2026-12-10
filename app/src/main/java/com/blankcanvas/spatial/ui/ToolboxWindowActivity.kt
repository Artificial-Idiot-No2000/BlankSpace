package com.blankcanvas.spatial.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blankcanvas.spatial.core.BlankCanvasCoordinator
import com.blankcanvas.spatial.core.battle.AppMode
import com.blankcanvas.spatial.core.battle.BattleDifficulty
import com.blankcanvas.spatial.core.battle.BattlePhase
import com.blankcanvas.spatial.core.mesh.CanvasOpacityMode
import com.blankcanvas.spatial.core.mesh.MeshSourceMode
import com.blankcanvas.spatial.core.mesh.SemanticCategory
import com.blankcanvas.spatial.core.paint.BlankCanvasPalette
import com.blankcanvas.spatial.core.paint.BrushSizeRange
import com.blankcanvas.spatial.core.paint.BrushType
import com.blankcanvas.spatial.ui.theme.CloudCrystalSectionCard
import com.blankcanvas.spatial.ui.theme.CloudCrystalTokens
import com.blankcanvas.spatial.ui.theme.ColorSwatchChip
import com.blankcanvas.spatial.ui.theme.GlassSegmentPill
import com.blankcanvas.spatial.ui.theme.GlassTrackSlider
import com.blankcanvas.spatial.ui.theme.SpatialColorWheel
import com.blankcanvas.spatial.ui.theme.SpatialPigmentOrb
import com.blankcanvas.spatial.ui.theme.registerSpatialUiSurface
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.Switch
import com.pico.spatial.ui.design.Text

private enum class ToolboxPage {
    MAIN,
    PALETTE,
    SPACE,
}

/**
 * Window 1: Clean, single-screen Studio Toolbox with dedicated sub-pages for
 * the Color Palette & Semantic Fill and Spatial Scanning controls (zero clipping/overflow).
 */
@Composable
fun ToolboxWindowContent(modifier: Modifier = Modifier) {
    val appMode by BlankCanvasCoordinator.appMode.collectAsState()
    val selectedColor by BlankCanvasCoordinator.selectedColor.collectAsState()
    val recentColors by BlankCanvasCoordinator.recentColors.collectAsState()
    val canUndo by BlankCanvasCoordinator.canUndo.collectAsState()
    val canRedo by BlankCanvasCoordinator.canRedo.collectAsState()
    val canvasUsagePercent by BlankCanvasCoordinator.canvasUsagePercent.collectAsState()
    val brushRadiusMeters by BlankCanvasCoordinator.brushRadiusMeters.collectAsState()
    val brushType by BlankCanvasCoordinator.brushType.collectAsState()
    val semanticFillEnabled by BlankCanvasCoordinator.semanticFillEnabled.collectAsState()
    val meshSourceMode by BlankCanvasCoordinator.meshSourceMode.collectAsState()
    val isSpaceLocked by BlankCanvasCoordinator.isSpaceLocked.collectAsState()
    val gazeScanSimEnabled by BlankCanvasCoordinator.gazeScanSimEnabled.collectAsState()
    val isAudioMuted by BlankCanvasCoordinator.isAudioMuted.collectAsState()
    val battleState by BlankCanvasCoordinator.battleState.collectAsState()
    val areaStats by BlankCanvasCoordinator.areaStats.collectAsState()
    val gunHoldSource by BlankCanvasCoordinator.gunHoldSource.collectAsState()
    val canvasOpacityMode by BlankCanvasCoordinator.canvasOpacityMode.collectAsState()

    val pageIndex by BlankCanvasCoordinator.toolboxPageIndex.collectAsState()
    val currentPage = ToolboxPage.entries[pageIndex.coerceIn(0, ToolboxPage.entries.lastIndex)]
    fun navigateTo(page: ToolboxPage) = BlankCanvasCoordinator.setToolboxPageIndex(page.ordinal)

    DisposableEffect(Unit) {
        BlankCanvasCoordinator.setToolboxMounted(true)
        onDispose {
            BlankCanvasCoordinator.setToolboxMounted(false)
        }
    }

    Column(
        modifier = modifier
            .registerSpatialUiSurface("toolbox_window")
            .fillMaxSize()
            .clip(RoundedCornerShape(24.dp))
            .background(CloudCrystalTokens.WindowBackdrop)
            .border(1.5.dp, CloudCrystalTokens.WindowBorder, RoundedCornerShape(24.dp))
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when (currentPage) {
            ToolboxPage.MAIN -> {
                // Header bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column {
                        Text(
                            text = "BlankCanvas",
                            fontSize = 22.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = CloudCrystalTokens.TextPrimary,
                        )
                        Text(
                            text = "白界涂鸦 · ${gunHoldSource.labelZh}",
                            fontSize = 12.sp,
                            color = CloudCrystalTokens.AccentCyan,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlassSegmentPill(
                            label = if (isAudioMuted) "静音" else "音效",
                            selected = !isAudioMuted,
                            accentColor = CloudCrystalTokens.AccentEmerald,
                            onClick = { BlankCanvasCoordinator.setAudioMuted(!isAudioMuted) },
                        )
                        GlassSegmentPill(
                            label = "收起",
                            selected = false,
                            accentColor = CloudCrystalTokens.AccentMagenta,
                            onClick = { BlankCanvasCoordinator.closeToolboxWindow() },
                        )
                    }
                }

                // Mode Switcher
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    GlassSegmentPill(
                        label = "自由涂鸦",
                        selected = appMode == AppMode.CREATIVE,
                        accentColor = CloudCrystalTokens.AccentCyan,
                        onClick = { BlankCanvasCoordinator.setAppMode(AppMode.CREATIVE) },
                        modifier = Modifier.weight(1f),
                    )
                    GlassSegmentPill(
                        label = "白界争锋 (90s)",
                        selected = appMode == AppMode.BATTLE,
                        accentColor = CloudCrystalTokens.AccentMagenta,
                        onClick = { BlankCanvasCoordinator.setAppMode(AppMode.BATTLE) },
                        modifier = Modifier.weight(1f),
                    )
                }

                if (appMode == AppMode.CREATIVE) {
                    // Current Paint Color Summary -> Click to open dedicated Palette page
                    CloudCrystalSectionCard(
                        title = "当前颜料",
                        subtitle = if (semanticFillEnabled) "语义整块填色已开" else "点击右侧切换颜色",
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(CloudCrystalTokens.UnselectedPillFill)
                                .border(1.dp, CloudCrystalTokens.CardBorder, RoundedCornerShape(14.dp))
                                .clickable { navigateTo(ToolboxPage.PALETTE) }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                SpatialPigmentOrb(
                                    color = Color(selectedColor.argb),
                                    isEraser = selectedColor.isEraser,
                                    orbSize = 38.dp,
                                )
                                Column {
                                    Text(
                                        text = selectedColor.nameZh,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = CloudCrystalTokens.TextPrimary,
                                    )
                                    Text(
                                        text = "VR 空间色轮 + 36 款灵感色系 / 语义铺底",
                                        fontSize = 11.sp,
                                        color = CloudCrystalTokens.TextSecondary,
                                    )
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(CloudCrystalTokens.AccentCyan)
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    text = "调色盘 →",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = CloudCrystalTokens.TextOnAccent,
                                )
                            }
                        }
                    }

                    // Nozzle & Continuous Fine Brush Size Slider (4mm ~ 12cm)
                    val brushAccent = Color(selectedColor.argb).takeIf { !selectedColor.isEraser }
                        ?: CloudCrystalTokens.AccentCyan
                    CloudCrystalSectionCard(
                        title = "喷涂枪形态与笔刷粗细",
                        subtitle = "${brushType.labelZh} · 半径 ${BrushSizeRange.formatLabel(brushRadiusMeters)}",
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            BrushType.entries.forEach { type ->
                                GlassSegmentPill(
                                    label = type.labelZh,
                                    selected = brushType == type,
                                    accentColor = brushAccent,
                                    onClick = { BlankCanvasCoordinator.selectBrushType(type) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }

                        // Smooth drag/tap slider with live dot preview on both ends
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(CloudCrystalTokens.TextSecondary),
                            )
                            GlassTrackSlider(
                                value = BrushSizeRange.radiusToSlider(brushRadiusMeters),
                                onValueChange = { t ->
                                    BlankCanvasCoordinator.setBrushRadiusMeters(BrushSizeRange.sliderToRadius(t))
                                },
                                accentColor = brushAccent,
                                thumbColor = brushAccent,
                                modifier = Modifier.weight(1f),
                            )
                            Box(
                                modifier = Modifier
                                    .size(18.dp)
                                    .clip(CircleShape)
                                    .background(brushAccent.copy(alpha = 0.85f))
                                    .border(1.dp, CloudCrystalTokens.SelectedBorder, CircleShape),
                            )
                        }

                        // 4 Quick-jump presets including 4mm ultra-fine needle pen
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            BrushSizeRange.quickPresetsMeters.forEach { (label, presetRadius) ->
                                val isClose = kotlin.math.abs(brushRadiusMeters - presetRadius) < 0.0025f
                                GlassSegmentPill(
                                    label = label,
                                    selected = isClose,
                                    accentColor = CloudCrystalTokens.AccentCyan,
                                    onClick = { BlankCanvasCoordinator.setBrushRadiusMeters(presetRadius) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }

                    // Core Quick Actions: Undo / Redo / Bleach / Gallery (single crisp row)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        GlassSegmentPill(
                            label = "撤销",
                            selected = canUndo,
                            accentColor = CloudCrystalTokens.AccentCyan,
                            onClick = { BlankCanvasCoordinator.undoLastStroke() },
                            modifier = Modifier.weight(0.9f),
                        )
                        GlassSegmentPill(
                            label = "重做",
                            selected = canRedo,
                            accentColor = CloudCrystalTokens.AccentEmerald,
                            onClick = { BlankCanvasCoordinator.redoLastStroke() },
                            modifier = Modifier.weight(0.9f),
                        )
                        GlassSegmentPill(
                            label = "漂白重置",
                            selected = false,
                            accentColor = CloudCrystalTokens.AccentMagenta,
                            onClick = { BlankCanvasCoordinator.bleachResetRoom() },
                            modifier = Modifier.weight(1.1f),
                        )
                        GlassSegmentPill(
                            label = "画廊快照",
                            selected = false,
                            accentColor = CloudCrystalTokens.AccentGold,
                            onClick = { BlankCanvasCoordinator.openGalleryWindow() },
                            modifier = Modifier.weight(1.1f),
                        )
                    }

                    Text(
                        text = "快捷操作：手柄摇杆调粗细 · A/X 撤销 · 握持键临时橡皮 · B/Y 菜单",
                        fontSize = 11.sp,
                        color = CloudCrystalTokens.TextSecondary,
                    )
                } else {
                    // Battle Mode Setup (Clean single screen)
                    CloudCrystalSectionCard(
                        title = "白界争锋 · 对局配置",
                        subtitle = if (battleState.phase == BattlePhase.ACTIVE) {
                            "对战进行中 ${battleState.formattedTimer}"
                        } else {
                            "开局后顶部自动显示常驻战况条"
                        },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            BlankCanvasPalette.teamPresets.forEach { preset ->
                                GlassSegmentPill(
                                    label = preset.nameZh,
                                    selected = battleState.teamPreset.id == preset.id,
                                    accentColor = Color(preset.playerArgb),
                                    onClick = { BlankCanvasCoordinator.setTeamPreset(preset) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            BattleDifficulty.entries.forEach { diff ->
                                GlassSegmentPill(
                                    label = diff.labelZh,
                                    selected = battleState.difficulty == diff,
                                    accentColor = CloudCrystalTokens.AccentMagenta,
                                    onClick = { BlankCanvasCoordinator.setBattleDifficulty(diff) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "AI 精灵",
                                fontSize = 13.sp,
                                color = CloudCrystalTokens.TextPrimary,
                            )
                            GlassSegmentPill(
                                label = "1 只精灵",
                                selected = battleState.spiritCount == 1,
                                accentColor = CloudCrystalTokens.AccentMagenta,
                                onClick = { BlankCanvasCoordinator.setSpiritCount(1) },
                                modifier = Modifier.weight(1f),
                            )
                            GlassSegmentPill(
                                label = "2 只精灵",
                                selected = battleState.spiritCount == 2,
                                accentColor = CloudCrystalTokens.AccentMagenta,
                                onClick = { BlankCanvasCoordinator.setSpiritCount(2) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (battleState.phase != BattlePhase.ACTIVE) {
                            Button(
                                onClick = { BlankCanvasCoordinator.startTerritoryBattle() },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(battleState.teamPreset.playerArgb),
                                    contentColor = CloudCrystalTokens.TextOnAccent,
                                ),
                            ) {
                                Text(
                                    text = "开始 90 秒占地对决",
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        } else {
                            Button(
                                onClick = { BlankCanvasCoordinator.finishBattleEarly() },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = CloudCrystalTokens.AccentGold,
                                    contentColor = CloudCrystalTokens.TextOnAccent,
                                ),
                            ) {
                                Text(text = "立即结算", fontWeight = FontWeight.Bold)
                            }
                            Button(
                                onClick = { BlankCanvasCoordinator.stopTerritoryBattle() },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(0xCCFF2E93),
                                    contentColor = Color.White,
                                ),
                            ) {
                                Text(text = "中止对战", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.weight(1f))

                // Compact Bottom Space Status Footer -> Opens Space Settings sub-page
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(CloudCrystalTokens.CardSurface)
                        .border(1.dp, CloudCrystalTokens.CardBorder, RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isSpaceLocked) CloudCrystalTokens.AccentEmerald
                                    else CloudCrystalTokens.AccentGold,
                                ),
                        )
                        val usageSuffix = if (canvasUsagePercent >= 70f) {
                            " · 画布 ${canvasUsagePercent.toInt()}%"
                        } else {
                            ""
                        }
                        Text(
                            text = "${areaStats.chunkCount} 块白模 · 覆盖 ${"%.0f".format(areaStats.paintedPercent)}%$usageSuffix",
                            fontSize = 12.sp,
                            color = CloudCrystalTokens.TextSecondary,
                        )
                    }
                    GlassSegmentPill(
                        label = "空间扫描 →",
                        selected = false,
                        accentColor = CloudCrystalTokens.AccentEmerald,
                        onClick = { navigateTo(ToolboxPage.SPACE) },
                    )
                }
            }

            ToolboxPage.PALETTE -> {
                // VR-Native Spatial Artist Palette: Interactive 360° HSV Color Wheel + 3D Pigment Orb
                // + 6 Curated Mood Themes (36 colors) + Recent 6 Colors + Compact Semantic Fill
                val startHsv = remember { BlankCanvasPalette.toHsv(selectedColor.argb) }
                var wheelHue by remember { mutableStateOf(startHsv.first) }
                var wheelSat by remember { mutableStateOf(startHsv.second.coerceAtLeast(0.15f)) }
                var wheelVal by remember { mutableStateOf(startHsv.third.coerceAtLeast(0.25f)) }
                var selectedThemeIdx by remember { mutableIntStateOf(0) }

                val activeTheme = BlankCanvasPalette.moodThemes[selectedThemeIdx]
                val brightnessGradient = remember(wheelHue, wheelSat) {
                    listOf(
                        Color(BlankCanvasPalette.hsvToArgb(wheelHue, wheelSat, 0.12f)),
                        Color(BlankCanvasPalette.hsvToArgb(wheelHue, wheelSat, 0.60f)),
                        Color(BlankCanvasPalette.hsvToArgb(wheelHue, wheelSat, 1.0f)),
                    )
                }

                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    GlassSegmentPill(
                        label = "← 返回",
                        selected = false,
                        accentColor = CloudCrystalTokens.AccentCyan,
                        onClick = { navigateTo(ToolboxPage.MAIN) },
                    )
                    Text(
                        text = "VR 空间调色盘",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = CloudCrystalTokens.TextPrimary,
                    )
                    GlassSegmentPill(
                        label = if (selectedColor.isEraser) "橡皮中" else "漂白橡皮",
                        selected = selectedColor.isEraser,
                        accentColor = CloudCrystalTokens.AccentCyan,
                        onClick = {
                            if (selectedColor.isEraser) {
                                BlankCanvasCoordinator.selectColor(
                                    BlankCanvasPalette.customFromHsv(wheelHue, wheelSat, wheelVal),
                                )
                            } else {
                                BlankCanvasCoordinator.selectColor(BlankCanvasPalette.eraserSwatch)
                            }
                        },
                    )
                }

                // Hero Spatial Studio Stage: Luminous 360° Color Wheel + 3D-Shaded Live Pigment Orb
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(CloudCrystalTokens.CardSurface)
                        .border(1.dp, CloudCrystalTokens.CardBorder, RoundedCornerShape(18.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SpatialColorWheel(
                        hueDeg = wheelHue,
                        saturation = wheelSat,
                        value = wheelVal,
                        wheelSize = 154.dp,
                        onHueSatChange = { h, s ->
                            wheelHue = h
                            wheelSat = s
                            BlankCanvasCoordinator.selectColor(
                                BlankCanvasPalette.customFromHsv(h, s, wheelVal),
                            )
                        },
                    )

                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        SpatialPigmentOrb(
                            color = Color(selectedColor.argb),
                            isEraser = selectedColor.isEraser,
                            orbSize = 64.dp,
                        )
                        Text(
                            text = selectedColor.nameZh,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = CloudCrystalTokens.TextPrimary,
                        )
                        Text(
                            text = if (selectedColor.isEraser) "激光扫色轮自动切回画笔" else "枪身与激光已同步",
                            fontSize = 10.sp,
                            color = CloudCrystalTokens.TextSecondary,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "明度",
                                fontSize = 11.sp,
                                color = CloudCrystalTokens.TextSecondary,
                            )
                            GlassTrackSlider(
                                value = ((wheelVal - 0.12f) / 0.88f).coerceIn(0f, 1f),
                                onValueChange = { t ->
                                    wheelVal = 0.12f + t * 0.88f
                                    BlankCanvasCoordinator.selectColor(
                                        BlankCanvasPalette.customFromHsv(wheelHue, wheelSat, wheelVal),
                                    )
                                },
                                gradientColors = brightnessGradient,
                                thumbColor = Color(BlankCanvasPalette.hsvToArgb(wheelHue, wheelSat, wheelVal)),
                                trackHeight = 10.dp,
                                thumbSize = 18.dp,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                // Curated Mood Theme Palette (6 Aesthetic Themes x 6 Big VR Pigment Beads + Recent 6)
                CloudCrystalSectionCard(
                    title = "灵感色系 · ${activeTheme.nameZh}",
                    subtitle = "36 款精选颜料",
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        BlankCanvasPalette.moodThemes.forEachIndexed { idx, theme ->
                            GlassSegmentPill(
                                label = theme.nameZh,
                                selected = idx == selectedThemeIdx,
                                accentColor = Color(theme.accentArgb),
                                onClick = { selectedThemeIdx = idx },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        activeTheme.colors.forEach { swatch ->
                            ColorSwatchChip(
                                color = Color(swatch.argb),
                                selected = swatch.argb == selectedColor.argb && !selectedColor.isEraser,
                                chipSize = 40.dp,
                                onClick = {
                                    BlankCanvasCoordinator.selectColor(swatch)
                                    val (h, s, v) = BlankCanvasPalette.toHsv(swatch.argb)
                                    wheelHue = h
                                    wheelSat = s
                                    wheelVal = v
                                },
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "最近使用",
                            fontSize = 11.sp,
                            color = CloudCrystalTokens.TextSecondary,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            recentColors.forEach { recent ->
                                ColorSwatchChip(
                                    color = Color(recent.argb),
                                    selected = recent.argb == selectedColor.argb && !selectedColor.isEraser,
                                    chipSize = 26.dp,
                                    onClick = {
                                        BlankCanvasCoordinator.selectColor(recent)
                                        val (h, s, v) = BlankCanvasPalette.toHsv(recent.argb)
                                        wheelHue = h
                                        wheelSat = s
                                        wheelVal = v
                                    },
                                )
                            }
                        }
                    }
                }

                // Compact Semantic One-Click Fill Footer
                CloudCrystalSectionCard(
                    title = "语义一键填色",
                    subtitle = "识别物体，一秒铺底色",
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "喷涂命中即整块染色",
                            fontSize = 12.sp,
                            color = CloudCrystalTokens.TextPrimary,
                        )
                        Switch(
                            checked = semanticFillEnabled,
                            onCheckedChange = { BlankCanvasCoordinator.setSemanticFillEnabled(it) },
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(
                            SemanticCategory.TABLE to "桌面",
                            SemanticCategory.SOFA to "沙发",
                            SemanticCategory.WALL to "墙面",
                            SemanticCategory.FLOOR to "地面",
                        ).forEach { (cat, label) ->
                            GlassSegmentPill(
                                label = label,
                                selected = false,
                                accentColor = CloudCrystalTokens.AccentGold,
                                onClick = { BlankCanvasCoordinator.quickSemanticFill(cat) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            ToolboxPage.SPACE -> {
                // Dedicated Sub-page 2: Spatial Scanning & Mesh Source
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    GlassSegmentPill(
                        label = "← 返回",
                        selected = false,
                        accentColor = CloudCrystalTokens.AccentCyan,
                        onClick = { navigateTo(ToolboxPage.MAIN) },
                    )
                    Text(
                        text = "空间扫描与网格源",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = CloudCrystalTokens.TextPrimary,
                    )
                    Spacer(modifier = Modifier.size(28.dp))
                }

                CloudCrystalSectionCard(
                    title = "空间网格来源",
                    subtitle = "${areaStats.chunkCount} 块网格 · ${"%.1f".format(areaStats.totalAreaSqm)}m²",
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf(
                            MeshSourceMode.AUTO to "自动检测",
                            MeshSourceMode.MOCK_ROOM to "演练房间",
                        ).forEach { (mode, label) ->
                            GlassSegmentPill(
                                label = label,
                                selected = meshSourceMode == mode,
                                accentColor = CloudCrystalTokens.AccentCyan,
                                onClick = { BlankCanvasCoordinator.selectMeshSourceMode(mode) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf(
                            MeshSourceMode.REAL_DEVICE to "真机网格",
                            MeshSourceMode.CUSTOM_GALLERY to "画廊JSON",
                        ).forEach { (mode, label) ->
                            GlassSegmentPill(
                                label = label,
                                selected = meshSourceMode == mode,
                                accentColor = CloudCrystalTokens.AccentCyan,
                                onClick = { BlankCanvasCoordinator.selectMeshSourceMode(mode) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                CloudCrystalSectionCard(
                    title = "安全透视与真实环境混合",
                    subtitle = canvasOpacityMode.labelZh,
                ) {
                    Text(
                        text = "真机默认开启手部实景显现与系统深度遮挡；可随时调低白模不透明度以清晰观察周围家人与宠物动态。",
                        fontSize = 11.sp,
                        color = CloudCrystalTokens.TextSecondary,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CanvasOpacityMode.entries.forEach { mode ->
                            GlassSegmentPill(
                                label = mode.shortLabelZh,
                                selected = canvasOpacityMode == mode,
                                accentColor = CloudCrystalTokens.AccentEmerald,
                                onClick = { BlankCanvasCoordinator.setCanvasOpacityMode(mode) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                CloudCrystalSectionCard(
                    title = "雷达扫描控制",
                    subtitle = if (isSpaceLocked) "空间白模已锁定" else "雷达波扫描中...",
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "真机逐区扫描模拟",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = CloudCrystalTokens.TextPrimary,
                            )
                            Text(
                                text = "按头显视线逐步白模化，还原真机环顾扫图手感",
                                fontSize = 11.sp,
                                color = CloudCrystalTokens.TextSecondary,
                            )
                        }
                        Switch(
                            checked = gazeScanSimEnabled,
                            onCheckedChange = { BlankCanvasCoordinator.setGazeScanSimEnabled(it) },
                        )
                    }
                    if (!isSpaceLocked) {
                        Button(
                            onClick = { BlankCanvasCoordinator.lockCurrentSpace() },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CloudCrystalTokens.AccentEmerald,
                                contentColor = CloudCrystalTokens.TextOnAccent,
                            ),
                        ) {
                            Text(
                                text = "完成扫描并锁定白模",
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = { BlankCanvasCoordinator.resumeIncrementalScan() },
                                modifier = Modifier.weight(1.2f),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = CloudCrystalTokens.AccentCyan,
                                    contentColor = CloudCrystalTokens.TextOnAccent,
                                ),
                            ) {
                                Text(
                                    text = "继续补扫角落",
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            Button(
                                onClick = { BlankCanvasCoordinator.fullRescanSpace() },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(0xCCFF2E93),
                                    contentColor = Color.White,
                                ),
                            ) {
                                Text(
                                    text = "清空重扫",
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
