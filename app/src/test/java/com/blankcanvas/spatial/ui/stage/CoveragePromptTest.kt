package com.blankcanvas.spatial.ui.stage

import com.blankcanvas.spatial.core.scan.*
import org.junit.Assert.*
import org.junit.Test

/** Exercise both HUD attachments on the same retained coverage. No device input. */
class CoveragePromptTest {
    private val low = WalkCoverage(seen=255,level=255,heading=7,target=7,
        stage=WalkStage.DOWN,task=WalkTask.DOWN)
    private val walk = DepthHint(enabled=true,mode=DetailMode.WALK,count=8,translated=3,
        walkSignal=WalkSignal.COVERED,coverage=low)
    private fun DepthHint.caption(fresh:Boolean=true,cue:ScanCue?=null) =
        checkNotNull(viewfinderHint(true,WalkStep.NONE,fresh,cue))
    private fun DepthHint.banner(fresh:Boolean=true,cue:ScanCue?=null) =
        checkNotNull(walkPlan(true,true,null,cue=cue,fresh=fresh))

    @Test fun eightOrOneHundredEightyViewsAreNeverACompletionCondition() {
        for (n in listOf(8,40,180)) {
            val s=walk.copy(count=n)
            assertTrue(s.ready)
            assertFalse(s.recommended(true))
            assertTrue(s.walkFraction(true) < 1f)
            assertEquals(WalkCue.TOUR,s.banner().base)
            assertTrue(s.banner().title.contains("斜下补看 0/4"))
            assertFalse(s.banner().title.contains("已达最低"))
            assertTrue(s.banner().title.contains("提前"))
            assertTrue(checkNotNull(s.banner().instruction).contains("低头"))
            assertTrue(s.caption().action.contains("斜下"))
            assertEquals(1,s.caption().dy)
            assertEquals(0,s.caption().target)
            assertTrue(s.caption().mayFinish)
        }
    }

    @Test fun dialRotatesWithHeadAndHighlightsTheSameTargetAsTheArrow() {
        for (side in listOf(-1,1)) {
            val c = low.copy(down=4,target=(7+side+8)%8,yawDeg=side*27,
                task=if (side==1) WalkTask.RIGHT else WalkTask.LEFT)
            val s = walk.copy(coverage=c)
            assertEquals(if(side==1) 1 else 7,s.caption().target)
            assertEquals(side,s.caption().dx)
            assertEquals(24,s.caption().directions)
            assertTrue(s.caption().action.contains("27°"))
            assertEquals(if(side==1) WalkMark.RIGHT else WalkMark.LEFT,s.banner().mark)
        }
    }

    @Test fun lostPoseRetainsTheNextTaskButRetiresEveryDirectionalMark() {
        val turn=walk.copy(coverage=low.copy(target=0,task=WalkTask.RIGHT,yawDeg=34))
        for (signal in listOf(WalkSignal.WAITING,WalkSignal.LOCATING,WalkSignal.HOLD,WalkSignal.COVERED)) {
            val h=turn.copy(walkSignal=signal)
            val fresh=signal!=WalkSignal.COVERED
            val mark=h.caption(fresh)
            assertEquals(-1,mark.target)
            assertEquals(0,mark.dx)
            assertEquals(0,mark.dy)
            assertFalse(mark.action.contains("°"))
            assertTrue(mark.detail.contains("0/4"))
            assertNotNull(h.banner(fresh).instruction)
        }
    }

    @Test fun measuredStationWinsTemporarilyThenSectorGuidanceReturns() {
        val real = ScanCue(CuePhase.MOVE,lateralCm=22,forwardCm=10,hasStation=true)
        assertEquals(real,walk.caption(cue=real).cue)
        assertEquals(WalkCue.STATION,walk.banner(cue=real).base)
        assertNull(walk.banner(cue=real).instruction)
        assertTrue(walk.banner(cue=real).title.contains("0/4"))
        assertEquals(WalkCue.TOUR,walk.banner().base)
        assertNull(walk.caption().cue)
    }

    @Test fun onlySupportedRoutePlusRealRoomOffersTheFinishState() {
        val c=low.copy(down=0x55,paired=7,stage=WalkStage.DONE,task=WalkTask.DONE)
        val done=walk.copy(count=26,coverage=c)
        assertTrue(done.recommended(true))
        assertFalse(done.recommended(false))
        assertFalse(done.copy(translated=1).recommended(true))
        assertFalse(done.copy(unavailable=true).recommended(true))
        assertEquals(1f,done.walkFraction(true),0f)
        assertTrue(done.walkFraction(false)<1f)
        assertTrue(done.caption().action.contains("达标"))
        assertEquals(-1,done.caption().target)
        assertFalse(done.banner().title.contains("提前"))
        val revised=done.copy(coverage=c.copy(paired=5,stage=WalkStage.PAIR,task=WalkTask.PAIR))
        assertTrue(revised.walkFraction(true)<1f)
        assertTrue(revised.caption().detail.contains("2/3"))
        assertFalse(revised.recommended(true))
    }
}
