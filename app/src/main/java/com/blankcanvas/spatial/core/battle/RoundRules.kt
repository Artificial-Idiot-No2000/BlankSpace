package com.blankcanvas.spatial.core.battle

import java.time.LocalDate
import kotlin.math.*

enum class MatchKind(val label: String) {
    TERRITORY("经典占地"), PRECISION("精准射击")
}

enum class Partnership(val label: String) { SOLO("单人"), DUEL("双人对决"), TEAM("双人合作") }

enum class PaintBonus(val title: String, val hint: String, val color: Int) {
    WIDE("扩彩","扩大范围",0xFF68EAEE.toInt()),
    DRIFT("凝时","减缓移动",0xFFAB9AFF.toInt()),
    ECHO("回响","强化得分",0xFFFFCC68.toInt())
}

/** One hundredth of a percentage point is the shared unit for the HUD, wire and verdict. */
internal fun areaUnits(percent: Float) = (percent * 100f + .5f).toInt().coerceIn(0, 10000)

internal fun areaLabel(value: Float): String {
    val units = areaUnits(value)
    return "${units / 100}.${units / 10 % 10}${units % 10}%"
}

/** The SDK step is animation time. Measure the timer separately, excluding paused intervals. */
internal class MatchClock {
    private var previous: Long? = null

    fun reset(now: Long) { previous = now }

    fun step(now: Long): Float {
        val then = previous
        previous = now
        return if (then == null) 0f else (now - then).coerceAtLeast(0L) * 1e-9f
    }
}

/** Percentages are hundredths of a percent when transmitted. No spatial data crosses the link. */
data class PeerScore(val paint: Int=0, val rival: Int=0, val points: Int=0, val finished: Boolean=false)

data class RoundScore(
    val points: Int=0,
    val opponent: Int=0,
    val shots: Int=0,
    val hits: Int=0,
    val centers: Int=0,
    val combo: Int=0,
    val longest: Int=0,
    val bonus: PaintBonus?=null,
    val bonusSeconds: Int=0,
    val feedback: String="",
) {
    val accuracy: Int get() = if (shots==0) 0 else (hits*100f/shots).roundToInt()
}

data class RoundOptions(
    val kind: MatchKind=MatchKind.TERRITORY,
    val partnership: Partnership=Partnership.SOLO,
    val challenge: Long?=null,
    val practice:Boolean=false,
    val adaptive:Boolean=false,
)

/** Scoring uses active time so pausing never expires an effect or loses a combo. */
internal class RoundRules {
    var score = RoundScore()
        private set
    val rival=PrecisionRival()
    private var last = -100f
    fun comboLeft(at:Float)=if(score.combo>0) (1f-(at-last)/2.6f).coerceIn(0f,1f) else 0f
    private var bonusUntil = 0f
    private var feedbackUntil = 0f

    fun bonus(at: Float, type: PaintBonus) {
        bonusUntil = at+6f
        feedbackUntil = at+1.1f
        score = score.copy(bonus=type,bonusSeconds=6,feedback=type.hint)
    }

    fun hit(at: Float, ring: Int, classic: Boolean = false) {
        require(ring in 0..3)
        val landed = ring>0
        val combo = if (!landed) 0 else if (at-last<=2.6f) score.combo+1 else 1
        last = at
        val gain=if(classic) 0 else roundPoints(ring,combo)*(if(score.bonus==PaintBonus.ECHO) 2 else 1)
        val feedback = when {
            !landed -> "脱靶"
            classic && ring==3 -> "精灵击晕"
            classic -> "命中精灵"
            ring==3 -> "正中  +$gain"
            else -> "+$gain"
        }
        feedbackUntil = at+.7f
        score = score.copy(points=score.points+gain,shots=score.shots+1,hits=score.hits+if(landed) 1 else 0,
            centers=score.centers+if(ring==3) 1 else 0, longest=max(score.longest,combo),
            combo=combo, feedback=feedback)
    }

    fun update(at: Float, cfg: BattleUiState) {
        val remaining = ceil((bonusUntil-at).coerceAtLeast(0f)).toInt()
        val combo = if (at-last>2.6f) 0 else score.combo
        val msg = if (at>=feedbackUntil) "" else score.feedback
        val rival = when {
            !cfg.precision || cfg.options.practice -> 0
            cfg.options.partnership==Partnership.DUEL -> cfg.peer.points
            else -> this.rival.step(at,cfg.difficulty)*if(cfg.options.partnership==Partnership.TEAM) 2 else 1
        }
        if (remaining!=score.bonusSeconds || combo!=score.combo || msg!=score.feedback || rival!=score.opponent) {
            score = score.copy(bonusSeconds=remaining, combo=combo, feedback=msg, opponent=rival,
                bonus=if(remaining==0) null else score.bonus)
        }
    }
}

data class DailyGoal(val day: Long, val kind: MatchKind, val count: Int, val title: String) {
    fun met(result: BattleResult) = !result.options.practice && !result.options.adaptive && !result.early && result.options.challenge==day &&
        result.options.partnership == Partnership.SOLO && result.difficulty == BattleDifficulty.STANDARD &&
        result.duration == 90 && result.spiritCount == 1 && result.options.kind == kind && when(kind) {
            MatchKind.TERRITORY -> result.spiritBurstsTriggered >= count
            MatchKind.PRECISION -> result.score.centers >= count
        }

    companion object {
        fun current(day: Long=LocalDate.now().toEpochDay()): DailyGoal {
            val i = Math.floorMod(day,6L).toInt()
            return if (i%2==0) {
                val n = 1+i/2
                DailyGoal(day,MatchKind.TERRITORY,n,"击晕精灵 $n 次")
            } else {
                val n = 3+i
                DailyGoal(day,MatchKind.PRECISION,n,"命中靶心 $n 次")
            }
        }
    }
}

enum class Medal(val title: String) { CHAMPION("首场胜利"), CENTER("五连中"), BURST("击晕三次") }

/** A small, versioned record. A corrupt preference never blocks a new round. */
data class MatchBook(val games: Int=0, val wins: Int=0, val streak: Int=0, val longest: Int=0,
                     val coverage: Int=0, val points: Int=0, val medals: Int=0, val day: Long=-1L,
                     val challenges: Int=0, val recent: String="", val personal: Map<String, Int> = emptyMap()) {
    fun bestFor(state: BattleUiState) = personal[key(state.options,state.totalDurationSeconds.toInt(),
        state.difficulty,state.spiritCount)]
    fun owns(medal: Medal) = medals and (1 shl medal.ordinal)!=0

    fun add(result: BattleResult): MatchBook {
        if (result.early || result.options.practice) return this
        val win = result.winner==BattleWinner.PLAYER
        val run = if(win) streak+1 else 0
        var badges = medals
        fun unlock(m: Medal) { badges = badges or (1 shl m.ordinal) }
        if (win) unlock(Medal.CHAMPION)
        if (result.options.kind==MatchKind.PRECISION && result.score.longest>=5) unlock(Medal.CENTER)
        if (result.spiritBurstsTriggered>=3) unlock(Medal.BURST)
        val current = result.options.challenge
        val completed = current!=null && current>day && DailyGoal.current(current).met(result)
        val mark = when(result.winner) { BattleWinner.PLAYER -> "胜"; BattleWinner.AI -> "负"; BattleWinner.DRAW -> "平" }
        val bucket = key(result.options,result.duration,result.difficulty,result.spiritCount)
        val value = if(result.options.kind == MatchKind.PRECISION) result.score.points
            else (result.personalPercent*100f).roundToInt()
        return copy(personal=personal + (bucket to max(value,personal[bucket] ?: 0)),games=games+1,wins=wins+if(win) 1 else 0,streak=run,longest=max(run,longest),
            coverage=if (result.options.kind==MatchKind.TERRITORY) max(coverage,(result.personalPercent*100).roundToInt()) else coverage,
            points=max(points,result.score.points),medals=badges,day=if(completed) current!! else day,
            challenges=if(completed) challenges+1 else challenges,recent=(recent+mark).takeLast(6))
    }

    fun encode() = listOf("v2",games,wins,streak,longest,coverage,points,medals,day,challenges,recent,
        personal.entries.joinToString(",") { "${it.key}=${it.value}" }).joinToString("|")
    companion object {
        private fun key(options: RoundOptions, duration: Int, level: BattleDifficulty, count: Int): String =
            listOf(options.kind,options.partnership,duration,level,if(options.kind==MatchKind.PRECISION) 0 else count).joinToString(".") +
                if(options.adaptive) ".auto" else ""
        fun read(s: String?): MatchBook = runCatching {
            val p = checkNotNull(s).split('|')
            require(p.size==11 && p[0]=="v1" || p.size==12 && p[0]=="v2")
            val personal = p.getOrNull(11).orEmpty().split(",").mapNotNull { pair ->
                val value = pair.substringAfter("=").toIntOrNull()?.takeIf { it >= 0 } ?: return@mapNotNull null
                pair.substringBefore("=") to value
            }.toMap()
            fun field(i: Int) = p[i].toInt().also {require(it>=0)}
            MatchBook(field(1),field(2),field(3),field(4),field(5),field(6),field(7),
                p[8].toLong(),field(9),p[10].takeLast(6),personal)
        }.getOrDefault(MatchBook())
    }
}
