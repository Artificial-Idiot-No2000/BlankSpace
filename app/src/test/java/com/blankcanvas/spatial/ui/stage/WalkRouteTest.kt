package com.blankcanvas.spatial.ui.stage

import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.scan.*
import org.junit.Assert.*
import org.junit.Test

class WalkRouteTest {
    private val walk = DepthHint(enabled = true, count = 3, mode = DetailMode.WALK,
        translated = 2, walkHeading = 0, walkSeen = 3, walkSignal = WalkSignal.COVERED)
    private val ready = walk.copy(count = 5)
    private fun DepthHint.withStep(step: WalkStep) = copy(
        walkGuide = WalkGuide(2000, walkHeading, walkSeen, step,
            if (step == WalkStep.SECTOR) null else Vec3f(0f, 1.6f, -1.3f)))
    private fun DepthHint.plan(live: WalkStep, room: Boolean = true): WalkPlan =
        checkNotNull(walkPlan(room, true, null, live))

    @Test fun aWorldPointAndItsCurrentDirectionShareOnePrompt() {
        assertEquals(WalkCue.LEAN, walk.copy(translated = 0).withStep(WalkStep.LEAN).plan(WalkStep.LEAN).base)
        assertEquals(WalkCue.FOLLOW_LEFT, walk.withStep(WalkStep.LEFT).plan(WalkStep.LEFT).base)
        assertEquals(WalkCue.FOLLOW_RIGHT, walk.withStep(WalkStep.RIGHT).plan(WalkStep.RIGHT).base)
        assertEquals(WalkCue.SETTLE, walk.withStep(WalkStep.SETTLE).plan(WalkStep.SETTLE).base)
        val preview = ready.withStep(WalkStep.LEFT).plan(WalkStep.LEFT)
        assertEquals(WalkCue.EXTRA_LEFT, preview.base)
        assertTrue(preview.title.contains("重建"))
        assertNull(preview.suggestion)
        assertTrue(preview.note.contains("可选"))
    }

    @Test fun staleFramesAndMissingRoomKeepTheOriginalStopOrReadyActions() {
        val recent = ready.withStep(WalkStep.LEFT)
        for (step in listOf(WalkStep.NONE, WalkStep.RIGHT, WalkStep.SECTOR)) {
            val plan = recent.plan(step)
            assertEquals(WalkCue.READY, plan.base)
            assertNull(plan.suggestion)
        }
        assertEquals(WalkCue.ROOM, recent.plan(WalkStep.LEFT, room = false).base)
        assertEquals(WalkCue.ENDED, recent.copy(unavailable = true).plan(WalkStep.LEFT).base)
        val full = recent.copy(count = 180, stereo = true, stats = CaptureStats(stereoFrames = 6)).plan(WalkStep.LEFT)
        assertEquals(WalkCue.ROLLING, full.base)
        assertTrue(full.note.contains("已拍 6 对"))
        assertNull(full.suggestion)
        assertEquals(WalkCue.STEADY, recent.copy(walkSignal = WalkSignal.HOLD).plan(WalkStep.LEFT).suggestion)
        assertEquals(WalkCue.WAIT, recent.copy(walkSignal = WalkSignal.WAITING).plan(WalkStep.LEFT).suggestion)
        assertEquals(WalkCue.LOCATE, recent.copy(walkSignal = WalkSignal.LOCATING).plan(WalkStep.LEFT).suggestion)
    }

    @Test fun headingOnlyFallbackCannotImplyAWorldPinOrSurfaceProgress() {
        val weak = ready.withStep(WalkStep.SECTOR)
        val plan = weak.plan(WalkStep.SECTOR)
        assertEquals(WalkCue.READY, plan.visible(null))
        assertEquals(WalkCue.LEFT, plan.visible(WalkCue.LEFT))
        assertFalse(plan.visible(WalkCue.LEFT).line.contains("圆环"))
        assertNull(weak.plan(WalkStep.NONE).suggestion)
        for (cue in WalkCue.entries) {
            assertFalse(cue.line.contains("%"))
            assertFalse(cue.line.contains("后退"))
            assertFalse(cue.line.contains("向前走"))
        }
        assertTrue(WalkCue.SHIFT.line.contains("空位"))
        assertTrue(WalkCue.LEAN.line.contains("空位"))
    }
}
