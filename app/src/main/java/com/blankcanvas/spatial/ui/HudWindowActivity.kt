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
import com.blankcanvas.spatial.core.battle.BattlePhase
import com.blankcanvas.spatial.ui.theme.CloudCrystalSectionCard
import com.blankcanvas.spatial.ui.theme.CloudCrystalTokens
import com.blankcanvas.spatial.ui.theme.TerritoryTugBar
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.vibrant.Vibrant
import com.pico.spatial.ui.foundation.vibrant.withVibrant
import com.pico.spatial.ui.graphics.Vibrant

/**
 * Window 2: Lightweight Floating Battle & Semantic Area Dashboard (Cloud Crystal WindowContainer).
 * Positioned upper-right relative to the Toolbox, displaying:
 * - Real-time 90-second battle countdown (or Creative Canvas coverage badge)
 * - Live player vs AI geometric area percentage tug-of-war bar (exact m²)
 * - AI Spirit hit pips (0/3 -> Paint Burst stun countdown)
 * - Per-semantic surface area occupancy (Walls / Floor / Desk / Furniture)
 */
@Composable
fun HudWindowContent(modifier: Modifier = Modifier) {
    val appMode by BlankCanvasCoordinator.appMode.collectAsState()
    val areaStats by BlankCanvasCoordinator.areaStats.collectAsState()
    val battleState by BlankCanvasCoordinator.battleState.collectAsState()

    val playerColor = Color(battleState.teamPreset.playerArgb)
    val aiColor = Color(battleState.teamPreset.aiArgb)
    val isUrgent = battleState.phase == BattlePhase.ACTIVE && battleState.remainingSeconds <= 15f

    Column(
        modifier = modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(24.dp))
            .background(CloudCrystalTokens.WindowBackdrop)
            .border(1.5.dp, CloudCrystalTokens.WindowBorder, RoundedCornerShape(24.dp))
            .verticalScroll(rememberScrollState())
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Header + Countdown / Mode Pill
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text(
                    text = if (appMode == AppMode.BATTLE) "白界争锋 · 实时战况" else "空间涂色仪表盘",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = CloudCrystalTokens.TextPrimary,
                )
                Text(
                    text = "可涂色总面积 ${"%.1f".format(areaStats.totalAreaSqm)} m²",
                    fontSize = 12.sp,
                    color = CloudCrystalTokens.TextSecondary,
                )
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        when {
                            isUrgent -> CloudCrystalTokens.AccentMagenta.copy(alpha = 0.85f)
                            appMode == AppMode.BATTLE -> Color(0xCC111827)
                            else -> CloudCrystalTokens.AccentCyan.copy(alpha = 0.25f)
                        },
                    )
                    .border(
                        width = 1.5.dp,
                        color = if (isUrgent) Color.White else CloudCrystalTokens.CardBorder,
                        shape = RoundedCornerShape(14.dp),
                    )
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Text(
                    text = if (appMode == AppMode.BATTLE) {
                        battleState.formattedTimer
                    } else {
                        "${"%.1f".format(areaStats.paintedPercent)}%"
                    },
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Black,
                    color = Color.White,
                )
            }
        }

        // Territory Coverage Tug-of-War Card
        CloudCrystalSectionCard(
            title = "房间表面占领占比",
            subtitle = "纯白剩余 ${"%.1f".format(areaStats.unpaintedPercent)}%",
        ) {
            TerritoryTugBar(
                playerPercent = areaStats.playerPercent,
                aiPercent = areaStats.aiPercent,
                playerColor = playerColor,
                aiColor = aiColor,
                height = 20.dp,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text(
                        text = "玩家领地 ${"%.1f".format(areaStats.playerPercent)}%",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = playerColor,
                    )
                    Text(
                        text = "${"%.2f".format(areaStats.playerAreaSqm)} m²",
                        fontSize = 11.sp,
                        color = CloudCrystalTokens.TextSecondary,
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "AI 精灵 ${"%.1f".format(areaStats.aiPercent)}%",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = aiColor,
                    )
                    Text(
                        text = "${"%.2f".format(areaStats.aiAreaSqm)} m²",
                        fontSize = 11.sp,
                        color = CloudCrystalTokens.TextSecondary,
                    )
                }
            }
        }

        // Active AI Spirits Tracker (Battle Mode)
        if (appMode == AppMode.BATTLE && battleState.spirits.isNotEmpty()) {
            CloudCrystalSectionCard(
                title = "AI 颜料精灵状态",
                subtitle = "颜料爆裂 ×${battleState.spiritBurstsTriggered}",
            ) {
                battleState.spirits.forEach { spirit ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0x33101828))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = spirit.label,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                        )
                        if (spirit.isStunned) {
                            Text(
                                text = "颜料爆裂 · 眩晕 ${"%.1f".format(spirit.stunRemainingSec)}s",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = playerColor,
                            )
                        } else {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Text(
                                    text = "命中",
                                    fontSize = 11.sp,
                                    color = Color(0xCCFFFFFF),
                                )
                                repeat(spirit.maxHitsToBurst) { pip ->
                                    Box(
                                        modifier = Modifier
                                            .size(10.dp)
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

        // Per-Semantic Surface Area Breakdown
        CloudCrystalSectionCard(
            title = "分语义表面占领进度",
            subtitle = "基于三角形真实几何面积",
        ) {
            areaStats.semanticStats.forEach { stat ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "${stat.group.displayNameZh} (${stat.group.displayNameEn})",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = CloudCrystalTokens.TextPrimary,
                        )
                        Text(
                            text = "我 ${"%.0f".format(stat.playerPercent)}% · AI ${"%.0f".format(stat.aiPercent)}% · ${"%.1f".format(stat.totalAreaSqm)}m²",
                            fontSize = 11.sp,
                            color = CloudCrystalTokens.TextSecondary,
                        )
                    }
                    TerritoryTugBar(
                        playerPercent = stat.playerPercent,
                        aiPercent = stat.aiPercent,
                        playerColor = playerColor,
                        aiColor = aiColor,
                        height = 10.dp,
                    )
                }
                Spacer(modifier = Modifier.height(2.dp))
            }
        }
    }
}
