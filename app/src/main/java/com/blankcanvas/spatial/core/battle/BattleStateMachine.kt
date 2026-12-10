package com.blankcanvas.spatial.core.battle

import com.blankcanvas.spatial.core.paint.PaintAreaStats
import com.blankcanvas.spatial.core.paint.TeamColorPreset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Pure Kotlin state machine driving the 90-second Territory Battle ("白界争锋") loop.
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

    fun setDifficulty(difficulty: BattleDifficulty) {
        _state.update { it.copy(difficulty = difficulty) }
    }

    fun setSpiritCount(count: Int) {
        _state.update { it.copy(spiritCount = count.coerceIn(1, 2)) }
    }

    fun setTeamPreset(preset: TeamColorPreset) {
        _state.update { it.copy(teamPreset = preset) }
    }

    fun startBattle() {
        internalRemainingSec = durationSeconds
        _state.update {
            it.copy(
                phase = BattlePhase.ACTIVE,
                remainingSeconds = durationSeconds,
                totalDurationSeconds = durationSeconds,
                spiritBurstsTriggered = 0,
                lastResult = null,
            )
        }
    }

    fun stopBattle() {
        internalRemainingSec = durationSeconds
        _state.update {
            it.copy(
                phase = BattlePhase.IDLE,
                remainingSeconds = durationSeconds,
                spirits = emptyList(),
            )
        }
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
                if (a.id != b.id || a.hitCount != b.hitCount || a.isStunned != b.isStunned || a.maxHitsToBurst != b.maxHitsToBurst) {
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
        val current = _state.value
        if (current.phase != BattlePhase.ACTIVE) return null

        internalRemainingSec = (internalRemainingSec - deltaSeconds).coerceAtLeast(0f)
        if (internalRemainingSec > 0f) {
            if (internalRemainingSec.toInt() != current.remainingSeconds.toInt() || deltaSeconds >= 0.5f) {
                _state.value = current.copy(remainingSeconds = internalRemainingSec)
            }
            return null
        }

        val result = evaluateResult(current, stats)
        _state.value = current.copy(
            phase = BattlePhase.FINISHED,
            remainingSeconds = 0f,
            lastResult = result,
        )
        return result
    }

    /** Forces immediate completion (useful for demo shortcuts or early finish). */
    fun finishNow(stats: PaintAreaStats): BattleResult {
        val current = _state.value
        val result = evaluateResult(current, stats)
        _state.value = current.copy(
            phase = BattlePhase.FINISHED,
            remainingSeconds = 0f,
            lastResult = result,
        )
        return result
    }

    private fun evaluateResult(current: BattleUiState, stats: PaintAreaStats): BattleResult {
        val diff = stats.playerPercent - stats.aiPercent
        val winner = when {
            diff > 0.3f -> BattleWinner.PLAYER
            diff < -0.3f -> BattleWinner.AI
            else -> BattleWinner.DRAW
        }

        val rank = when {
            winner == BattleWinner.PLAYER &&
                (diff >= 10f || stats.playerPercent >= 32f || current.spiritBurstsTriggered >= 2) ->
                BattleRank.S
            winner == BattleWinner.PLAYER -> BattleRank.A
            winner == BattleWinner.DRAW || stats.playerPercent >= 20f -> BattleRank.B
            else -> BattleRank.C
        }

        return BattleResult(
            winner = winner,
            rank = rank,
            playerAreaSqm = stats.playerAreaSqm,
            aiAreaSqm = stats.aiAreaSqm,
            totalAreaSqm = stats.totalAreaSqm,
            playerPercent = stats.playerPercent,
            aiPercent = stats.aiPercent,
            totalCoveragePercent = stats.paintedPercent,
            spiritBurstsTriggered = current.spiritBurstsTriggered,
            semanticStats = stats.semanticStats,
            difficulty = current.difficulty,
            spiritCount = current.spiritCount,
        )
    }

    companion object {
        const val DEFAULT_DURATION_SECONDS = 90f
    }
}
