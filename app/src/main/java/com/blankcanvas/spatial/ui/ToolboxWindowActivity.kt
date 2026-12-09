package com.blankcanvas.spatial.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import com.blankcanvas.spatial.core.mesh.MeshSourceMode
import com.blankcanvas.spatial.core.mesh.SemanticCategory
import com.blankcanvas.spatial.core.paint.BlankCanvasPalette
import com.blankcanvas.spatial.core.paint.BrushSize
import com.blankcanvas.spatial.core.paint.BrushType
import com.blankcanvas.spatial.ui.theme.CloudCrystalSectionCard
import com.blankcanvas.spatial.ui.theme.CloudCrystalTokens
import com.blankcanvas.spatial.ui.theme.ColorSwatchChip
import com.blankcanvas.spatial.ui.theme.GlassSegmentPill
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.Switch
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.vibrant.Vibrant
import com.pico.spatial.ui.foundation.vibrant.withVibrant
import com.pico.spatial.ui.graphics.Vibrant

/**
 * Window 1: Studio Toolbox & Mode Switcher (Cloud Crystal Planar WindowContainer).
 * Positioned to the user's left-front and freely draggable in space.
 */
@Composable
fun ToolboxWindowContent(modifier: Modifier = Modifier) {
    val appMode by BlankCanvasCoordinator.appMode.collectAsState()
    val selectedColor by BlankCanvasCoordinator.selectedColor.collectAsState()
    val brushSize by BlankCanvasCoordinator.brushSize.collectAsState()
    val brushType by BlankCanvasCoordinator.brushType.collectAsState()
    val semanticFillEnabled by BlankCanvasCoordinator.semanticFillEnabled.collectAsState()
    val meshSourceMode by BlankCanvasCoordinator.meshSourceMode.collectAsState()
    val isSpaceLocked by BlankCanvasCoordinator.isSpaceLocked.collectAsState()
    val isAudioMuted by BlankCanvasCoordinator.isAudioMuted.collectAsState()
    val battleState by BlankCanvasCoordinator.battleState.collectAsState()
    val areaStats by BlankCanvasCoordinator.areaStats.collectAsState()

    val scrollState = rememberScrollState()

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Header bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text(
                    text = "BlankCanvas",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.Vibrant.withVibrant(Vibrant.Darkest),
                )
                Text(
                    text = if (BlankCanvasCoordinator.isSpatialEmulator) {
                        "白界涂鸦 · 模拟器演练模式"
                    } else {
                        "白界涂鸦 · PICO Space Pro"
                    },
                    fontSize = 12.sp,
                    color = Color.Vibrant.withVibrant(Vibrant.Dark),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassSegmentPill(
                    label = if (isAudioMuted) "静音" else "音效开",
                    selected = !isAudioMuted,
                    accentColor = CloudCrystalTokens.AccentEmerald,
                    onClick = { BlankCanvasCoordinator.setAudioMuted(!isAudioMuted) },
                )
                GlassSegmentPill(
                    label = "战况窗",
                    selected = true,
                    accentColor = CloudCrystalTokens.AccentCyan,
                    onClick = { BlankCanvasCoordinator.toggleHudWindow() },
                )
            }
        }

        // Mode selector (Creative Canvas vs Territory Battle)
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
            // 10-Color Artist Palette
            CloudCrystalSectionCard(
                title = "高饱和调色盘",
                subtitle = "当前：${selectedColor.nameZh}",
            ) {
                val rows = BlankCanvasPalette.swatches.chunked(5)
                rows.forEach { rowSwatches ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        rowSwatches.forEach { swatch ->
                            ColorSwatchChip(
                                color = Color(swatch.argb),
                                selected = swatch.id == selectedColor.id,
                                isEraser = swatch.isEraser,
                                onClick = { BlankCanvasCoordinator.selectColor(swatch) },
                            )
                        }
                    }
                }
            }

            // Brush Nozzle & Radius
            CloudCrystalSectionCard(
                title = "喷头形态与笔刷尺寸",
                subtitle = "${brushType.labelZh} · ${(brushSize.radiusMeters * 100).toInt()}cm",
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    BrushType.entries.forEach { type ->
                        GlassSegmentPill(
                            label = type.labelZh,
                            selected = brushType == type,
                            accentColor = Color(selectedColor.argb).takeIf { !selectedColor.isEraser }
                                ?: CloudCrystalTokens.AccentCyan,
                            onClick = { BlankCanvasCoordinator.selectBrushType(type) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    BrushSize.entries.forEach { size ->
                        GlassSegmentPill(
                            label = "${size.labelZh} (${(size.radiusMeters * 100).toInt()}cm)",
                            selected = brushSize == size,
                            accentColor = CloudCrystalTokens.AccentCyan,
                            onClick = { BlankCanvasCoordinator.selectBrushSize(size) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            // Semantic One-Click Fill Highlight Feature
            CloudCrystalSectionCard(
                title = "语义一键填色",
                subtitle = if (semanticFillEnabled) "点击物体整块染色" else "已关闭",
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "开启射线语义识别填色",
                        fontSize = 13.sp,
                        color = Color.Vibrant.withVibrant(Vibrant.Darkest),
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
                        SemanticCategory.TABLE to "整张桌面",
                        SemanticCategory.SOFA to "整组沙发",
                        SemanticCategory.WALL to "全部墙面",
                        SemanticCategory.FLOOR to "房间地面",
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
        } else {
            // Battle Mode Controls
            CloudCrystalSectionCard(
                title = "白界争锋 · 阵营与难度",
                subtitle = if (battleState.phase == BattlePhase.ACTIVE) {
                    "对战进行中 ${battleState.formattedTimer}"
                } else {
                    "单人 vs AI 颜料精灵"
                },
            ) {
                // Team color presets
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

                // Difficulty selector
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

                // Spirit count selector
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "AI 精灵数量",
                        fontSize = 13.sp,
                        color = Color.Vibrant.withVibrant(Vibrant.Darkest),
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

                // Primary start / finish battle buttons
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
                                contentColor = Color(0xFF0A101C),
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
                                contentColor = Color(0xFF151822),
                            ),
                        ) {
                            Text(text = "立即结算", fontWeight = FontWeight.Bold)
                        }
                        Button(
                            onClick = { BlankCanvasCoordinator.stopTerritoryBattle() },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0x66FF2E93),
                                contentColor = Color.White,
                            ),
                        ) {
                            Text(text = "中止对战", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }

        // Spatial Mesh Source & Quick Actions
        CloudCrystalSectionCard(
            title = "空间网格与快捷操作",
            subtitle = "${areaStats.chunkCount} 块网格 · ${"%.1f".format(areaStats.totalAreaSqm)}m²",
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf(
                    MeshSourceMode.AUTO to "自动检测",
                    MeshSourceMode.MOCK_ROOM to "演练房间",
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

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = { BlankCanvasCoordinator.sprayAlongRay() },
                    modifier = Modifier.weight(1.2f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CloudCrystalTokens.AccentCyan,
                        contentColor = Color(0xFF0A101C),
                    ),
                ) {
                    Text(text = "瞄准喷涂", fontWeight = FontWeight.Bold)
                }
                Button(
                    onClick = { BlankCanvasCoordinator.bleachResetRoom() },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(text = "漂白重置")
                }
                Button(
                    onClick = { BlankCanvasCoordinator.openGalleryWindow() },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(text = "画廊快照")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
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
                    Text(
                        text = if (isSpaceLocked) "空间网格已锁定" else "空间扫描中",
                        fontSize = 12.sp,
                        color = Color.Vibrant.withVibrant(Vibrant.Dark),
                    )
                }
                GlassSegmentPill(
                    label = if (isSpaceLocked) "重新扫描空间" else "锁定空间",
                    selected = isSpaceLocked,
                    accentColor = CloudCrystalTokens.AccentEmerald,
                    onClick = { BlankCanvasCoordinator.toggleLockSpace() },
                )
            }
        }
    }
}
