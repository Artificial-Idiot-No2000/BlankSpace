package com.blankcanvas.spatial.core.battle

import com.blankcanvas.spatial.core.paint.PaintAreaStats
import com.blankcanvas.spatial.core.paint.TeamColorPreset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Pure Kotlin state machine driving the paint and precision match loop.
 * Decoupled from Android/ECS APIs for deterministic JVM unit testing.
 */
class BattleStateMachine(
    private val durationSeconds: Float = DEFAULT_DURATION_SECONDS,
) {
    private val _state = MutableStateFlow(
        BattleUiState(
            remainingSeconds = durationSeconds,
            totalDurationSeconds = durationSeconds,
        ),
    )
    val state: StateFlow<BattleUiState> = _state.asStateFlow()

    private var internalRemainingSec: Float = durationSeconds
    private var preparation = 0f
    private var rules = RoundRules()
    private var practiced=0f
    private var startPractice=false
    internal val opponent get()=rules.rival
    internal val comboLeft get()=rules.comboLeft(elapsed)
    val elapsed get() = if(state.value.options.practice) practiced else (state.value.totalDurationSeconds-internalRemainingSec).coerceAtLeast(0f)

    // Daily eligibility is a one-shot request. Keep the challenge on the result for
    // a deliberate rematch, never on the ordinary Start button after exit or finish.
    private var nextChallenge: Long? = null
    fun configure(options: RoundOptions, seconds: Int) {
        if (seconds !in listOf(30,90,180) || _state.value.phase == BattlePhase.ACTIVE) return
        if(options.practice && (options.kind!=MatchKind.PRECISION || options.partnership!=Partnership.SOLO || options.challenge!=null)) return
        if(options.adaptive && (options.kind!=MatchKind.TERRITORY || options.partnership!=Partnership.SOLO || options.challenge!=null)) return
        startPractice=options.practice
        nextChallenge = options.challenge
        _state.update {
            if (it.phase==BattlePhase.ACTIVE) it else it.copy(
                options=options,remainingSeconds=seconds.toFloat(),totalDurationSeconds=seconds.toFloat())
        }
    }

    fun pause(value: Boolean) {
        _state.update { if(it.phase!=BattlePhase.ACTIVE || it.waiting) it else it.copy(paused=value) }
    }

    /** Reconnect never gives extra round time. Both peers use the later acknowledged clock. */
    internal fun align(at:Float) {
        val s=_state.value
        if(!at.isFinite() || !s.paired || s.phase!=BattlePhase.ACTIVE || s.waiting) return
        if(at<=0f) {
            if(elapsed==0f && preparation>0f) {
                preparation=3f
                _state.value=s.copy(countdown=3)
            }
            return
        }
        preparation=0f
        internalRemainingSec=minOf(internalRemainingSec,(s.totalDurationSeconds-at).coerceAtLeast(0f))
        _state.value=s.copy(remainingSeconds=internalRemainingSec,countdown=0)
    }

    fun bonus(type: PaintBonus) {
        if (!_state.value.playing) return
        rules.bonus(elapsed,type)
        _state.update { it.copy(score=rules.score) }
    }

    fun hit(ring: Int) {
        val s = _state.value
        if (!s.playing) return
        rules.hit(elapsed,ring,!s.precision)
        _state.value = s.copy(score=rules.score)
    }

    fun peer(score: PeerScore) {
        _state.update {
            if (!it.paired || it.phase!=BattlePhase.ACTIVE || it.peer.finished) it else it.copy(peer=score)
        }
    }

    fun setDifficulty(difficulty: BattleDifficulty) {
        _state.update { if (it.phase == BattlePhase.ACTIVE) it else it.copy(difficulty = difficulty) }
    }

    fun setSpiritCount(count: Int) {
        _state.update { if (it.phase == BattlePhase.ACTIVE) it else it.copy(spiritCount = count.coerceIn(1, 2)) }
    }

    fun setTeamPreset(preset: TeamColorPreset) {
        _state.update { if (it.phase == BattlePhase.ACTIVE) it else it.copy(teamPreset = preset) }
    }

    fun startBattle(leadIn: Int = 0) {
        val practice=startPractice
        startPractice=false
        practiced=0f
        val challenge = nextChallenge
        nextChallenge = null
        preparation = leadIn.coerceIn(0,5).toFloat()
        internalRemainingSec = _state.value.totalDurationSeconds
        rules = RoundRules()
        _state.update {
            it.copy(
                phase=BattlePhase.ACTIVE, remainingSeconds=internalRemainingSec,
                options=it.options.copy(challenge=challenge,practice=practice),practiceSeconds=0,
                spiritBurstsTriggered=0, spirits=emptyList(), lastResult=null, paused=false,
                countdown=preparation.toInt(), score=rules.score, waiting=false, peer=PeerScore()
            )
        }
    }

    fun stopBattle() {
        startPractice=false
        nextChallenge = null
        internalRemainingSec = _state.value.totalDurationSeconds
        preparation = 0f
        _state.update { it.copy(phase=BattlePhase.IDLE, options=it.options.copy(challenge=null,practice=false),remainingSeconds=internalRemainingSec,spirits=emptyList(),
            paused=false,countdown=0,waiting=false,score=RoundScore(),peer=PeerScore()) }
    }

    fun recordSpiritBurst() {
        _state.update { it.copy(spiritBurstsTriggered = it.spiritBurstsTriggered + 1) }
    }

    /**
     * Updates HUD spirit badges only when a visible field (`hitCount` / `isStunned` / count) changes,
     * avoiding 60Hz XR AttachmentPanel re-rasterization from continuous 3D spirit movement.
     */
    fun updateSpiritStates(spirits: List<AiSpiritHudState>) {
        val prev = _state.value.spirits
        if (prev.size == spirits.size) {
            var changed = false
            for (i in spirits.indices) {
                val a = prev[i]
                val b = spirits[i]
                if (a.id != b.id || a.hitCount != b.hitCount || a.isStunned != b.isStunned ||
                    a.stunSeconds != b.stunSeconds || a.maxHitsToBurst != b.maxHitsToBurst) {
                    changed = true
                    break
                }
            }
            if (!changed) return
        }
        _state.update { it.copy(spirits = spirits) }
    }

    /**
     * Advances the battle timer by [deltaSeconds]. Emits UI timer updates only when the displayed
     * integer second changes (1 Hz instead of 60 Hz) to keep XR Battle HUD at full 60–90 FPS.
     */
    fun tick(deltaSeconds: Float, stats: PaintAreaStats): BattleResult? {
        var s = _state.value
        if (s.phase!=BattlePhase.ACTIVE || s.paused || !deltaSeconds.isFinite() || deltaSeconds<0f) return null
        var dt = deltaSeconds
        if (preparation>0f) {
            val used = minOf(preparation,dt)
            preparation -= used
            dt -= used
            val count = kotlin.math.ceil(preparation).toInt()
            if (count!=s.countdown) {
                s = s.copy(countdown=count)
                _state.value = s
            }
            if (preparation>0f) return null
        }
        if(s.options.practice) {
            practiced+=dt
            rules.update(practiced,s)
            if(rules.score!=s.score || practiced.toInt()!=s.practiceSeconds)
                _state.value=s.copy(score=rules.score,practiceSeconds=practiced.toInt())
            return null
        }
        internalRemainingSec = (internalRemainingSec-dt).coerceAtLeast(0f)
        rules.update(elapsed,s)
        val waiting = internalRemainingSec==0f && s.paired && !s.peer.finished
        if (kotlin.math.ceil(internalRemainingSec).toInt()!=s.secondsLeft ||
            rules.score!=s.score || s.waiting!=waiting) {
            s = s.copy(remainingSeconds=internalRemainingSec,score=rules.score,waiting=waiting)
            _state.value = s
        }
        if (internalRemainingSec>0f || waiting) return null
        return complete(stats,early=false)
    }

    fun finishNow(stats: PaintAreaStats): BattleResult {
        _state.value.lastResult?.takeIf { _state.value.phase==BattlePhase.FINISHED }?.let { return it }
        return complete(stats,early=true)
    }

    private fun complete(stats: PaintAreaStats, early: Boolean): BattleResult {
        val current = _state.value
        val result = evaluateResult(current,stats,early)
        _state.value = current.copy(phase=BattlePhase.FINISHED, remainingSeconds=0f, lastResult=result,
            paused=false, countdown=0, waiting=false)
        return result
    }

    private fun evaluateResult(current: BattleUiState, stats: PaintAreaStats, early: Boolean): BattleResult {
        val player = current.own(stats.playerPercent)
        val other = current.opponent(stats.aiPercent)
        val diff = if(current.precision) (current.combinedPoints-current.score.opponent).toFloat() else player-other
        val verdict = if (current.precision) current.combinedPoints.compareTo(current.score.opponent)
            else areaUnits(player).compareTo(areaUnits(other))
        val winner = when {
            verdict > 0 -> BattleWinner.PLAYER
            verdict < 0 -> BattleWinner.AI
            else -> BattleWinner.DRAW
        }
        val high = if (current.precision) current.score.longest>=5 && current.score.accuracy>=80
            else diff>=10f || player>=32f || current.spiritBurstsTriggered>=2
        val rank = when {
            winner==BattleWinner.PLAYER && high -> BattleRank.S
            winner==BattleWinner.PLAYER -> BattleRank.A
            winner==BattleWinner.DRAW || player>=20f || current.precision && current.score.hits>=5 -> BattleRank.B
            else -> BattleRank.C
        }

        return BattleResult(
            winner = winner,
            rank = rank,
            playerAreaSqm = stats.playerAreaSqm,
            aiAreaSqm = stats.aiAreaSqm,
            totalAreaSqm = stats.totalAreaSqm,
            playerPercent = player,
            aiPercent = other,
            totalCoveragePercent = stats.paintedPercent,
            spiritBurstsTriggered = current.spiritBurstsTriggered,
            semanticStats = stats.semanticStats,
            difficulty = current.difficulty,
            spiritCount = current.spiritCount,
            options=current.options, score=current.score, peer=current.peer,
            duration=if(current.options.practice) practiced.toInt() else current.totalDurationSeconds.toInt(), early=early, personalPercent=stats.playerPercent,
            teamId=current.teamPreset.id,
        )
    }

    companion object {
        const val DEFAULT_DURATION_SECONDS = 90f
    }
}
