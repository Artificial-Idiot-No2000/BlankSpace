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
import com.blankcanvas.spatial.core.ResultWindowTab
import com.blankcanvas.spatial.core.battle.AppMode
import com.blankcanvas.spatial.core.battle.BattleRank
import com.blankcanvas.spatial.ui.theme.CloudCrystalSectionCard
import com.blankcanvas.spatial.ui.theme.CloudCrystalTokens
import com.blankcanvas.spatial.ui.theme.GlassSegmentPill
import com.blankcanvas.spatial.ui.theme.StatBadge
import com.blankcanvas.spatial.ui.theme.TerritoryTugBar
import com.blankcanvas.spatial.ui.theme.registerSpatialUiSurface
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.vibrant.Vibrant
import com.pico.spatial.ui.foundation.vibrant.withVibrant
import com.pico.spatial.ui.graphics.Vibrant
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Window 3: Battle Settlement & Artwork Snapshot Gallery (Cloud Crystal WindowContainer).
 * Opened on demand when a 90s Territory Battle ends or when the user opens the Gallery.
 */
@Composable
fun ResultWindowContent(modifier: Modifier = Modifier) {
    val activeTab by BlankCanvasCoordinator.resultTab.collectAsState()
    val battleState by BlankCanvasCoordinator.battleState.collectAsState()
    val snapshots by BlankCanvasCoordinator.snapshots.collectAsState()
    val areaStats by BlankCanvasCoordinator.areaStats.collectAsState()

    val playerColor = Color(battleState.teamPreset.playerArgb)
    val aiColor = Color(battleState.teamPreset.aiArgb)

    Column(
        modifier = modifier
            .registerSpatialUiSurface("result_window")
            .fillMaxSize()
            .clip(RoundedCornerShape(24.dp))
            .background(CloudCrystalTokens.WindowBackdrop)
            .border(1.5.dp, CloudCrystalTokens.WindowBorder, RoundedCornerShape(24.dp))
            .verticalScroll(rememberScrollState())
            .padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Title & Close Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "BlankCanvas · 结算与画廊",
                fontSize = 22.sp,
                fontWeight = FontWeight.ExtraBold,
                color = CloudCrystalTokens.TextPrimary,
            )
            GlassSegmentPill(
                label = "关闭窗口",
                selected = false,
                accentColor = CloudCrystalTokens.AccentMagenta,
                onClick = { BlankCanvasCoordinator.closeResultWindow() },
            )
        }

        // Tab Switcher
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GlassSegmentPill(
                label = "对战结算报告",
                selected = activeTab == ResultWindowTab.BATTLE_SUMMARY,
                accentColor = CloudCrystalTokens.AccentGold,
                onClick = { BlankCanvasCoordinator.openResultWindow(ResultWindowTab.BATTLE_SUMMARY) },
                modifier = Modifier.weight(1f),
            )
            GlassSegmentPill(
                label = "涂色作品画廊 (${snapshots.size})",
                selected = activeTab == ResultWindowTab.SNAPSHOT_GALLERY,
                accentColor = CloudCrystalTokens.AccentCyan,
                onClick = { BlankCanvasCoordinator.openGalleryWindow() },
                modifier = Modifier.weight(1f),
            )
        }

        if (activeTab == ResultWindowTab.BATTLE_SUMMARY) {
            val result = battleState.lastResult
            if (result == null) {
                CloudCrystalSectionCard(title = "尚未完成对战") {
                    Text(
                        text = "切换到「白界争锋」并完成一局 90 秒占地对决后，这里将展示 S/A/B/C 评级、真实几何涂色面积和分语义战报。",
                        fontSize = 14.sp,
                        color = CloudCrystalTokens.TextSecondary,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Button(
                        onClick = { BlankCanvasCoordinator.startTerritoryBattle() },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CloudCrystalTokens.AccentCyan,
                            contentColor = Color(0xFF0A101C),
                        ),
                    ) {
                        Text(text = "立即开启 90 秒白界争锋", fontWeight = FontWeight.Bold)
                    }
                }
            } else {
                val rankColor = when (result.rank) {
                    BattleRank.S -> CloudCrystalTokens.AccentGold
                    BattleRank.A -> CloudCrystalTokens.AccentCyan
                    BattleRank.B -> CloudCrystalTokens.AccentEmerald
                    BattleRank.C -> CloudCrystalTokens.AccentMagenta
                }

                // Hero Result Card with S/A/B/C Rank Medallion
                CloudCrystalSectionCard(
                    title = result.winner.titleZh,
                    subtitle = "${result.difficulty.labelZh}难度 · ${result.spiritCount} 只精灵",
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(76.dp)
                                .clip(CircleShape)
                                .background(rankColor.copy(alpha = 0.22f))
                                .border(3.dp, rankColor, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = result.rank.badge,
                                fontSize = 36.sp,
                                fontWeight = FontWeight.Black,
                                color = rankColor,
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "${result.rank.badge} 级评价 · ${result.rank.descZh}",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = CloudCrystalTokens.TextPrimary,
                            )
                            Text(
                                text = result.winner.subtitleZh,
                                fontSize = 13.sp,
                                color = CloudCrystalTokens.TextSecondary,
                            )
                            Text(
                                text = "全房间总覆盖率：${"%.1f".format(result.totalCoveragePercent)}%（${"%.1f".format(result.totalAreaSqm)} m²）",
                                fontSize = 12.sp,
                                color = CloudCrystalTokens.TextSecondary,
                            )
                        }
                    }

                    TerritoryTugBar(
                        playerPercent = result.playerPercent,
                        aiPercent = result.aiPercent,
                        playerColor = playerColor,
                        aiColor = aiColor,
                        height = 20.dp,
                        relativeShareMode = true,
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        StatBadge(
                            label = "玩家面积 (${"%.1f".format(result.playerAreaSqm)}m²)",
                            value = "${"%.1f".format(result.playerPercent)}%",
                            accentColor = playerColor,
                            modifier = Modifier.weight(1f),
                        )
                        StatBadge(
                            label = "AI 面积 (${"%.1f".format(result.aiAreaSqm)}m²)",
                            value = "${"%.1f".format(result.aiPercent)}%",
                            accentColor = aiColor,
                            modifier = Modifier.weight(1f),
                        )
                        StatBadge(
                            label = "颜料爆裂次数",
                            value = "${result.spiritBurstsTriggered}",
                            accentColor = CloudCrystalTokens.AccentGold,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                // Semantic Breakdown Recap
                CloudCrystalSectionCard(title = "分语义战果明细") {
                    result.semanticStats.forEach { stat ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = stat.group.displayNameZh,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = CloudCrystalTokens.TextPrimary,
                            )
                            Text(
                                text = "玩家 ${"%.1f".format(stat.playerPercent)}% (${"%.2f".format(stat.playerAreaSqm)}m²)  vs  AI ${"%.1f".format(stat.aiPercent)}%",
                                fontSize = 12.sp,
                                color = CloudCrystalTokens.TextSecondary,
                            )
                        }
                    }
                }

                // Rematch & Save Actions
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Button(
                        onClick = { BlankCanvasCoordinator.startTerritoryBattle() },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = playerColor,
                            contentColor = Color(0xFF0A101C),
                        ),
                    ) {
                        Text(text = "再来一局", fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = {
                            BlankCanvasCoordinator.saveCurrentSnapshot("争锋战果 ${result.rank.badge}级")
                            BlankCanvasCoordinator.openGalleryWindow()
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(text = "保存战果快照")
                    }
                    Button(
                        onClick = {
                            BlankCanvasCoordinator.setAppMode(AppMode.CREATIVE)
                            BlankCanvasCoordinator.closeResultWindow()
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(text = "回到自由创作")
                    }
                }
            }
        } else {
            // Snapshot Gallery Tab
            CloudCrystalSectionCard(
                title = "本地 JSON 空间作品快照",
                subtitle = "当前覆盖率 ${"%.1f".format(areaStats.paintedPercent)}%",
            ) {
                Button(
                    onClick = { BlankCanvasCoordinator.saveCurrentSnapshot() },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CloudCrystalTokens.AccentCyan,
                        contentColor = Color(0xFF0A101C),
                    ),
                ) {
                    Text(
                        text = "保存当前空间涂色快照（导出为 JSON）",
                        fontWeight = FontWeight.Bold,
                    )
                }

                if (snapshots.isEmpty()) {
                    Text(
                        text = "暂无已保存的空间作品。在自由涂鸦或对战结束后点击上方按钮即可保存整间房间的涂色状态。",
                        fontSize = 13.sp,
                        color = CloudCrystalTokens.TextSecondary,
                    )
                } else {
                    val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
                    snapshots.forEach { snap ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0x33101828))
                                .border(1.dp, CloudCrystalTokens.CardBorder, RoundedCornerShape(14.dp))
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = snap.title,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                )
                                Text(
                                    text = "${fmt.format(Date(snap.timestampMs))} · 覆盖 ${"%.1f".format(snap.coveragePercent)}% · ${snap.paintedVertexCount} 染色顶点",
                                    fontSize = 11.sp,
                                    color = Color(0xCCFFFFFF),
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                GlassSegmentPill(
                                    label = "载入",
                                    selected = true,
                                    accentColor = CloudCrystalTokens.AccentEmerald,
                                    onClick = { BlankCanvasCoordinator.loadSnapshot(snap) },
                                )
                                GlassSegmentPill(
                                    label = "删除",
                                    selected = false,
                                    accentColor = CloudCrystalTokens.AccentMagenta,
                                    onClick = { BlankCanvasCoordinator.deleteSnapshot(snap.id) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
