package com.blankcanvas.spatial.core.battle

import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.paint.BlankCanvasPalette
import com.blankcanvas.spatial.core.paint.SemanticAreaStat
import com.blankcanvas.spatial.core.paint.TeamColorPreset

enum class AppMode(val labelZh: String, val labelEn: String) {
    CREATIVE("自由涂鸦", "Creative Canvas"),
    BATTLE("白界争锋", "Territory Battle"),
}

enum class BattlePhase {
    IDLE,
    ACTIVE,
    FINISHED,
}

enum class BattleDifficulty(
    val labelZh: String,
    val labelEn: String,
    val paintIntervalSec: Float,
    val moveSpeedMps: Float,
    val paintRadiusMeters: Float,
) {
    EASY("简单", "Easy", 1.45f, 0.95f, 0.25f),
    STANDARD("标准", "Standard", 1.10f, 1.35f, 0.32f),
    INSANE("疯狂", "Insane", 0.80f, 1.85f, 0.40f),
}

enum class BattleWinner(val titleZh: String, val subtitleZh: String) {
    PLAYER("白界制霸 · 胜利！", "你以压倒性色彩掌控了这片空间"),
    AI("颜料精灵占优 · 惜败", "精灵涂满了更多区域，再来一局反击吧"),
    DRAW("势均力敌 · 平局", "双方色彩在纯白空间平分秋色"),
}

enum class BattleRank(val badge: String, val descZh: String) {
    S("S", "空间色彩大师"),
    A("A", "涂鸦先锋"),
    B("B", "白界新锐"),
    C("C", "继续挑战"),
}

data class AiSpiritHudState(
    val id: String,
    val label: String,
    val hitCount: Int = 0,
    val maxHitsToBurst: Int = 3,
    val isStunned: Boolean = false,
    val stunRemainingSec: Float = 0f,
    val position: Vec3f = Vec3f.ZERO,
) {
    val stunSeconds: Int get() = kotlin.math.ceil(stunRemainingSec.coerceAtLeast(0f)).toInt()
}

data class BattleResult(
    val winner: BattleWinner,
    val rank: BattleRank,
    val playerAreaSqm: Float,
    val aiAreaSqm: Float,
    val totalAreaSqm: Float,
    val playerPercent: Float,
    val aiPercent: Float,
    val totalCoveragePercent: Float,
    val spiritBurstsTriggered: Int,
    val semanticStats: List<SemanticAreaStat>,
    val difficulty: BattleDifficulty,
    val spiritCount: Int,
    val options: RoundOptions = RoundOptions(),
    val score: RoundScore = RoundScore(),
    val peer: PeerScore = PeerScore(),
    val duration: Int = 90,
    val early: Boolean = false,
    val personalPercent: Float = playerPercent,
    val teamId: String = "",
) {
    val finalPoints: Int get() = score.points+if(options.partnership==Partnership.TEAM) peer.points else 0
    val headline: String get() = when(winner) {
        BattleWinner.PLAYER -> if (options.partnership==Partnership.TEAM) "合作胜利" else "胜利"
        BattleWinner.AI -> "惜败"
        BattleWinner.DRAW -> "平局"
    }
}

data class BattleUiState(
    val phase: BattlePhase = BattlePhase.IDLE,
    val remainingSeconds: Float = BattleStateMachine.DEFAULT_DURATION_SECONDS,
    val totalDurationSeconds: Float = BattleStateMachine.DEFAULT_DURATION_SECONDS,
    val difficulty: BattleDifficulty = BattleDifficulty.STANDARD,
    val spiritCount: Int = 1,
    val teamPreset: TeamColorPreset = BlankCanvasPalette.teamPresets.first(),
    val spiritBurstsTriggered: Int = 0,
    val spirits: List<AiSpiritHudState> = emptyList(),
    val lastResult: BattleResult? = null,
    val options: RoundOptions = RoundOptions(),
    val score: RoundScore = RoundScore(),
    val peer: PeerScore = PeerScore(),
    val paused: Boolean = false,
    val countdown: Int = 0,
    val waiting: Boolean = false,
    val practiceSeconds:Int = 0,
) {
    val canPause: Boolean get() = phase == BattlePhase.ACTIVE && !paused && !waiting
    val playing: Boolean get() = canPause && countdown == 0
    val precision: Boolean get() = options.kind==MatchKind.PRECISION
    val paired: Boolean get() = options.partnership!=Partnership.SOLO
    val combinedPoints: Int get() = score.points+if (options.partnership==Partnership.TEAM) peer.points else 0
    fun own(local: Float): Float {
        val amount = areaUnits(local)
        return when (options.partnership) {
            Partnership.TEAM -> (amount + peer.paint + 1) / 2
            else -> amount
        } / 100f
    }

    fun opponent(ai: Float) = when (options.partnership) {
        Partnership.SOLO -> areaUnits(ai)
        Partnership.DUEL -> peer.paint
        Partnership.TEAM -> (areaUnits(ai) + peer.rival + 1) / 2
    } / 100f

    val secondsLeft: Int get() = kotlin.math.ceil(remainingSeconds.coerceAtLeast(0f)).toInt()

    val formattedTimer: String
        get() {
            val sec = if(options.practice) practiceSeconds else secondsLeft
            val m = sec / 60
            val s = sec % 60
            return "%02d:%02d".format(m, s)
        }
}
