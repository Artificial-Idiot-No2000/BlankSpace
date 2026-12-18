package com.blankcanvas.spatial.ui.stage

import com.blankcanvas.spatial.core.scan.CaptureStats
import com.blankcanvas.spatial.core.scan.DepthHint
import com.blankcanvas.spatial.core.scan.DetailMode
import com.blankcanvas.spatial.core.scan.WalkSignal
import org.junit.Assert.*
import org.junit.Test

class WalkGuidanceTest {
    private val start = DepthHint(enabled = true, mode = DetailMode.WALK)
    private val enough = start.copy(count = 5, translated = 2)
    private fun DepthHint.plan(room: Boolean = true, pc: Boolean = true) =
        checkNotNull(walkPlan(room,pc,null))

    @Test fun aRoomByItselfCannotQualifyAsAWalkScan() {
        assertEquals(WalkCue.PICK, start.plan().base)
        assertEquals(WalkCue.SHIFT, start.copy(count = 31, translated = 1).plan().base)
        assertEquals(WalkCue.ANGLE, start.copy(count = 4, translated = 2).plan().base)
        assertEquals(WalkCue.ROOM, enough.plan(room = false).base)
        assertEquals(WalkCue.READY, enough.plan().base)
        assertTrue(enough.plan().title.contains("电脑"))
        assertFalse(enough.plan(pc = false).title.contains("电脑"))
        assertFalse(enough.plan(room = false).title.contains("重建"))
    }

    @Test fun noArrowWithoutAnUnambiguousRecordedHeading() {
        val h = enough.copy(walkSignal = WalkSignal.COVERED, walkHeading = 0)
        assertNull(h.plan().suggestion)
        assertNull(h.copy(walkSeen = 1).plan().suggestion)
        assertNull(h.copy(walkSeen = 2).plan().suggestion)
        assertNull(h.copy(walkSeen = 255).plan().suggestion)
        assertNull(h.copy(walkSeen = 3, walkHeading = -1).plan().suggestion)
        assertNull(h.copy(walkSeen = 3, translated = 1).plan().suggestion)
        assertNull(h.copy(walkSeen = 3).plan(room = false).suggestion)
        assertNull(h.copy(walkSeen = 3, walkSignal = WalkSignal.ACTIVE).plan().suggestion)
    }

    @Test fun optionalDirectionsWrapAndOnlyShowAfterDwell() {
        for (heading in 0..7) {
            val h = enough.copy(walkSignal = WalkSignal.COVERED, walkHeading = heading)
            val direction = 1 shl heading
            val left = h.copy(walkSeen = direction or (1 shl ((heading+1)%8))).plan()
            val right = h.copy(walkSeen = direction or (1 shl ((heading+7)%8))).plan()
            assertEquals(WalkCue.LEFT,left.suggestion)
            assertEquals(WalkCue.RIGHT,right.suggestion)
            assertEquals(WalkCue.READY,left.visible(null))
            assertEquals(WalkCue.LEFT,left.visible(WalkCue.LEFT))
            assertEquals(WalkCue.READY,right.visible(WalkCue.LEFT))
            assertTrue(WalkCue.LEFT.dwellMs >= 1000)
            assertTrue(WalkCue.RIGHT.dwellMs >= 1000)
        }
    }

    @Test fun motionAndTrackingHavePriorityOverOptionalSides() {
        val h = enough.copy(walkHeading = 0, walkSeen = 3)
        val hold = h.copy(walkSignal = WalkSignal.HOLD).plan()
        val lost = h.copy(walkSignal = WalkSignal.LOCATING).plan()
        assertEquals(WalkCue.STEADY, hold.suggestion)
        assertEquals(WalkCue.LOCATE, lost.suggestion)
        assertEquals(WalkCue.READY, lost.visible(WalkCue.LEFT))
        assertTrue(hold.title.contains("重建"))
    }

    @Test fun noMoreCapturePromptsAfterStop() {
        assertEquals(WalkCue.EXIT, start.copy(unavailable = true).plan().base)
        assertEquals(WalkCue.ENDED, enough.copy(unavailable = true).plan().base)
        assertEquals(WalkCue.ROOM, enough.copy(unavailable = true).plan(room = false).base)
    }

    @Test fun aRollingWindowStillAcceptsCameraUpdatesWithoutAskingForMoreViews() {
        val full = enough.copy(count = 180, walkSignal = WalkSignal.COVERED, walkHeading = 0, walkSeen = 3)
        assertEquals(WalkCue.ROLLING, full.plan().base)
        assertTrue(full.plan().title.contains("可直接重建"))
        assertTrue(full.plan().base.line.contains("更新已有取景"))
        assertNull(full.plan().suggestion)
        assertTrue(full.plan().note.contains("可选"))
        val camera = full.copy(stereo = true, stats = CaptureStats(stereoFrames = 8))
        assertTrue(camera.plan().note.contains("已拍 8 对"))
        assertEquals(WalkCue.ROOM, full.plan(room = false).base)
        assertEquals(WalkCue.SHIFT, full.copy(translated = 1).plan().base)
        assertEquals(WalkCue.ENDED, full.copy(unavailable = true).plan().base)
        assertEquals(WalkCue.READY, full.copy(count = 179).plan().base)
    }

    @Test fun cameraCountsCannotAssertSuccessfulReconstruction() {
        val active = enough.copy(stereo = true)
        assertTrue(active.plan().note.contains("只用深度"))
        val captured = active.copy(stats = CaptureStats(stereoFrames = 7))
        val note = captured.plan().note
        assertTrue(note.contains("已拍 7 对") && note.contains("尚未加入"))
        assertTrue(captured.copy(stereo = false).plan().note.contains("可选"))
        assertTrue(enough.walkPlan(true,true,"相机未授权")!!.note.contains("未授权"))
        for (mode in listOf(DetailMode.ROOM, DetailMode.TARGET, DetailMode.ITEM))
            assertNull(captured.copy(mode = mode).walkPlan(true,true,null))
        assertNull(captured.copy(enabled = false).walkPlan(true,true,null))
    }

    @Test fun enoughForReconstructionIsNotAClaimOfFullCoverage() {
        val first = enough.copy(count = 5, walkSeen = 1).plan()
        assertTrue(first.title.contains("最低取景量"))
        assertTrue(first.base.prompt(1).contains("1 个方向"))
        assertTrue(first.base.prompt(3).contains("两侧"))
        assertTrue(first.base.prompt(0b10101).contains("桌沿"))
        for (mask in 0..255) {
            val line = WalkCue.READY.prompt(mask)
            assertTrue(line.length * 15 <= 450)
            assertFalse(line.contains("完成") || line.contains("全部") || line.contains("%"))
            for (cue in WalkCue.entries) if (cue != WalkCue.READY) assertEquals(cue.line, cue.prompt(mask))
        }
        for (mask in listOf(-1, 0, 256)) assertEquals(WalkCue.READY.line, WalkCue.READY.prompt(mask))
        assertFalse(enough.copy(count = 5, translated = 1).plan().title.contains("已达"))
        assertFalse(enough.plan(room = false).title.contains("已达"))
        assertFalse(enough.copy(unavailable = true).plan().title.contains("已达"))
    }

    @Test fun linesFitThe450DpTextColumnAtNominalSize() {
        for (s in WalkSignal.values()) for (n in listOf(0,1,3,4,5,180))
            for (on in listOf(false,true)) for (pair in listOf(0,12)) {
                val plan = start.copy(count = n, translated = n, stereo = on,
                    walkSignal = s, stats = CaptureStats(stereoFrames = pair)).plan()
                assertTrue(plan.title, plan.title.length * 17 <= 450)
                assertTrue(plan.note, plan.note.length * 14 <= 450)
            }
        for (step in WalkCue.values()) assertTrue(step.line, step.line.length*15 <= 450)
    }
}
