package com.blankcanvas.spatial.ui.stage

import androidx.compose.ui.geometry.Offset
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.scan.CuePhase
import com.blankcanvas.spatial.core.scan.DepthBursts
import com.blankcanvas.spatial.core.scan.DepthHint
import com.blankcanvas.spatial.core.scan.DetailMode
import com.blankcanvas.spatial.core.scan.ScanCue
import com.blankcanvas.spatial.core.scan.WalkGuide
import com.blankcanvas.spatial.core.scan.WalkSignal
import com.blankcanvas.spatial.core.scan.WalkStep
import org.junit.Assert.*
import org.junit.Test

class ScanCueHintTest {
    private val walk = DepthHint(enabled = true, mode = DetailMode.WALK, count = 3, translated = 1)
    private val ready = walk.copy(count = 5, translated = 2)
    private val station = ScanCue(CuePhase.MOVE, lateralCm = 12, forwardCm = 8, hasStation = true)
    private val turn = ScanCue(CuePhase.AIM, yawDeg = -6, pitchDeg = 3)

    private fun DepthHint.eye(cue: ScanCue?, room: Boolean = true) =
        checkNotNull(viewfinderHint(room, WalkStep.RIGHT, fresh = true, cue = cue))

    private fun DepthHint.banner(cue: ScanCue?, room: Boolean = true) =
        checkNotNull(walkPlan(room, this.ready && room, null, WalkStep.RIGHT, cue = cue))

    @Test fun stationIsRelativeToTheHeadAndNeverUsesTheLookTargetDistance() {
        val cue = station.copy(yawDeg = -9, pitchDeg = 5, targetCm = 155)
        assertEquals(Offset(12f, -8f), cue.stationOffset())
        assertEquals(Offset.Zero, cue.aimOffset())
        val hint = walk.eye(cue)
        assertTrue(hint.action.contains("脚边"))
        assertEquals("右12厘米 · 前8厘米", hint.detail)
        assertEquals("左7厘米", walk.eye(station.copy(lateralCm = -7, forwardCm = 0)).detail)
        assertEquals("前8厘米", walk.eye(station.copy(lateralCm = 0)).detail)
        assertEquals(WalkCue.STATION, walk.banner(cue).base)
        assertTrue(walk.banner(cue).base.line.contains("有空位"))
        assertFalse(walk.banner(cue).title.contains("还需侧移"))
    }

    @Test fun neverPointBackwardsOrInferAStation() {
        for (x in listOf(-12, 0, 12)) {
            val behind = station.copy(lateralCm = x, forwardCm = -1)
            val hint = walk.eye(behind)
            assertFalse(behind.showStationMap)
            assertEquals(Offset.Zero, behind.stationOffset())
            assertTrue(hint.detail.contains("原地"))
            assertFalse(hint.detail.contains("厘米") || hint.detail.contains("退"))
            assertEquals(WalkCue.FIND_STATION, walk.banner(behind).base)
            assertFalse(walk.banner(behind).base.line.contains("白点"))
        }
        val zero = station.copy(lateralCm = 0, forwardCm = 0)
        assertFalse(zero.showStationMap)
        assertFalse(walk.eye(zero).detail.contains("厘米"))
        assertNull(walk.eye(station.copy(hasStation = false)).cue)
        assertNull(walk.eye(station, room = false).cue)
    }

    @Test fun yawAndPitchOnlyRotateTheHeadEvenIfTranslationIsStillMissing() {
        val cue = turn.copy(lateralCm = 12, forwardCm = 9)
        assertEquals(Offset(-6f, -3f), cue.aimOffset())
        assertEquals(Offset.Zero, cue.stationOffset())
        assertEquals("左转 6° · 抬头 3°", walk.eye(cue).detail)
        val other = turn.copy(yawDeg = 9, pitchDeg = -4, hasStation = true)
        assertEquals(Offset(9f, 4f), other.aimOffset())
        assertEquals("右转 9° · 低头 4°", walk.eye(other).detail)
        assertEquals("抬头 3°", walk.eye(turn.copy(yawDeg = 0)).detail)
        assertEquals("左转 6°", walk.eye(turn.copy(pitchDeg = 0)).detail)
        val hint = walk.eye(cue)
        assertTrue(hint.action.contains("转头"))
        val plan = walk.copy(stereo = true).banner(cue)
        assertEquals(WalkCue.RING, plan.base)
        for (word in listOf("厘米", "侧移", "站位", "青圈", "安全", "建模", "一米")) {
            assertFalse((plan.title + plan.base.line + plan.note + hint.action + hint.detail).contains(word))
        }
    }

    @Test fun alignmentOrHoldingAloneCannotAcknowledgeAView() {
        val aligned = turn.copy(yawDeg = 0, pitchDeg = 0)
        val hold = turn.copy(phase = CuePhase.HOLD)
        val done = turn.copy(phase = CuePhase.DONE)
        for (cue in listOf(aligned, hold, done)) assertEquals(Offset.Zero, cue.aimOffset())
        assertTrue(walk.eye(aligned).detail.contains("环心"))
        assertEquals(WalkCue.RING, walk.banner(aligned).base)
        assertEquals(WalkCue.WAIT_FOR_VIEW, walk.banner(hold).base)
        assertTrue(walk.eye(hold).detail.contains("等待"))
        assertFalse(walk.eye(hold).action.contains("已采纳"))
        assertEquals(WalkCue.ACCEPTED, walk.banner(done).base)
        assertTrue(walk.eye(done).action.contains("已采纳"))
        assertFalse(walk.eye(done).mayFinish)
        assertTrue(walk.eye(done).detail.isEmpty())
    }

    @Test fun liveCueReplacesLegacyArrowSectorAndDelayedAdviceUntilWithdrawn() {
        val old = ready.copy(walkGuide = WalkGuide(200, 0, 3, WalkStep.RIGHT, Vec3f(0f, 1f, -1f)))
        assertEquals(0, old.eye(turn).directions)
        assertEquals(WalkCue.RING, old.banner(turn).visible(WalkCue.RIGHT))
        assertTrue(old.eye(turn).detail.contains("左转"))
        assertEquals(turn, old.viewfinderHint(true, WalkStep.NONE, fresh = false, cue = turn)?.cue)
        assertEquals(3, old.eye(null).directions)
        assertTrue(old.eye(null).action.contains("向右"))
        assertEquals(WalkCue.EXTRA_RIGHT, old.banner(null).base)
        val covered = ready.copy(walkSignal = WalkSignal.COVERED, walkHeading = 0, walkSeen = 3)
        assertNotNull(covered.banner(null).suggestion)
        assertNull(covered.banner(turn).suggestion)
    }

    @Test fun everyPhaseKeepsRebuildAvailableIncludingAtCapacity() {
        for (phase in CuePhase.entries) for (n in listOf(5, DepthBursts.WALK_LIMIT)) {
            val depth = ready.copy(count = n)
            val cue = station.copy(phase = phase)
            assertTrue(depth.eye(cue).mayFinish)
            assertTrue(depth.banner(cue).title.contains("重建"))
            assertFalse(depth.eye(cue, room = false).mayFinish)
            assertNull(depth.eye(cue, room = false).cue)
            assertEquals(WalkCue.ROOM, depth.banner(cue, room = false).base)
        }
    }

    @Test fun trackingLossStopAndOtherModesCannotBorrowLiveDirections() {
        val motion = walk.copy(walkSignal = WalkSignal.HOLD)
        for (cue in listOf(station, turn)) {
            assertNull(motion.eye(cue).cue)
            assertEquals(WalkCue.STEADY, motion.banner(cue).suggestion)
            assertNull(walk.eye(cue, room = false).cue)
        }
        for (phase in listOf(CuePhase.HOLD, CuePhase.DONE)) {
            val cue = turn.copy(phase = phase)
            assertEquals(cue, motion.eye(cue).cue)
            assertNull(motion.banner(cue).suggestion)
        }
        for (signal in listOf(WalkSignal.LOCATING, WalkSignal.WAITING)) {
            val paused = ready.copy(walkSignal = signal)
            for (phase in CuePhase.entries) {
                val cue = station.copy(phase = phase)
                assertNull(paused.eye(cue).cue)
                assertEquals(paused.banner(null), paused.banner(cue))
            }
        }
        assertEquals(WalkCue.ENDED, ready.copy(unavailable = true).banner(turn).base)
        for (depth in listOf(walk.copy(enabled = false), walk.copy(unavailable = true)) +
            DetailMode.entries.filter { it != DetailMode.WALK }.map { walk.copy(mode = it) }) {
            assertNull(depth.viewfinderHint(true, WalkStep.NONE, true, station))
            assertEquals(depth.walkPlan(true, false, null), depth.walkPlan(true, false, null, cue = station))
        }
    }
}
