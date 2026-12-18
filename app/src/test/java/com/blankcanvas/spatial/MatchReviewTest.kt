package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.battle.*
import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.*
import org.junit.Assert.*
import org.junit.Test

class MatchReviewTest {
    private val eye=Vec3f(0f,1.55f,0f)
    private val aim=Vec3f(0f,0f,-1f)

    @Test fun practiceHasNoClockLimitRivalOrRecordAndDoesNotLeak() {
        val m=BattleStateMachine()
        val stats=PaintAreaStats()
        m.configure(RoundOptions(MatchKind.PRECISION,practice=true),90)
        m.startBattle(3)
        m.tick(3f,stats)
        m.hit(3)
        assertNull(m.tick(413.2f,stats))
        assertEquals("06:53",m.state.value.formattedTimer)
        assertEquals(0,m.state.value.score.opponent)
        assertEquals(100,m.state.value.score.points)
        m.pause(true)
        m.tick(134f,stats)
        assertEquals("06:53",m.state.value.formattedTimer)
        val result=m.finishNow(stats)
        assertEquals(MatchBook(),MatchBook().add(result.copy(early=false)))
        m.stopBattle()
        m.startBattle()
        assertFalse(m.state.value.options.practice)
        assertTrue(m.tick(90.1f,stats)!!.score.opponent>0)
    }

    @Test fun visibleRivalFiresDiscreteReproducibleScoredPasses() {
        val totals=mutableListOf<Int>()
        for(level in BattleDifficulty.entries) {
            val one=PrecisionRival()
            val steps=PrecisionRival()
            assertEquals(0,one.step(.46f,level))
            val start=one.cursor
            assertEquals(0,one.step(.71f,level))
            assertNotEquals(start,one.cursor)
            var prior=0
            var shots=0
            for(i in 1..9000) {
                val score=steps.step(i*.01f,level)
                if(score!=prior) {
                    assertEquals(steps.lastGain,score-prior)
                    assertTrue(steps.lastRing in 1..3)
                    prior=score
                    shots++
                }
            }
            val total=one.step(90f,level)
            assertTrue(shots>15)
            assertEquals(total,prior)
            assertEquals(total,one.step(90f,level))
            totals+=total
        }
        assertTrue(totals.zipWithNext().all { it.first<it.second })
    }

    @Test fun targetStatisticsUseTheIntersectionAndTimeSinceDisplay() {
        val c=TargetCourse()
        c.start(eye,aim)
        val cfg=BattleUiState(phase=BattlePhase.ACTIVE,options=RoundOptions(MatchKind.PRECISION))
        c.frame(.4f,cfg){_,_->null}
        val t=c.target!!
        val p=t.center+Vec3f(t.radius*.46f,t.radius*.06f,0f)
        val hit=c.press(.84f,true,eye,(p-eye).normalized())!!
        assertEquals(2,hit.ring)
        val sample=hit.aim!!
        assertEquals(.46f,sample.x,.0001f)
        assertEquals(.06f,sample.y,.0001f)
        assertEquals(440,sample.reactionMs)
        assertTrue(hit.impact!!.distanceSquaredTo(p)<.0001f)
        assertEquals(440,MatchReview(listOf(sample,AimSample(2f,1f,0,1240)),emptyList(),null).reactionMs)
        assertNull(MatchReview.EMPTY.reactionMs)
    }

    @Test fun ownershipTransitionsSnapshotAndExpireWithoutMutatingReplay() {
        val t=TerritoryMap()
        t.reset(eye,aim)
        val p=eye+aim*1.18f
        val n=Vec3f.UP
        t.changed(p,n,PaintOwner.UNPAINTED,PaintOwner.PLAYER)
        val first=t.frame(0f,.01f,0f)!!
        val i=first.ownership.indexOfFirst { it>0 }
        assertTrue(i>=0)
        t.changed(p,n,PaintOwner.UNPAINTED,PaintOwner.AI)
        assertEquals(127,t.frame(.33f,.01f,.01f)!!.ownership[i].toInt())
        t.changed(p,n,PaintOwner.PLAYER,PaintOwner.AI)
        assertTrue(t.edges.isNotEmpty())
        assertTrue(t.frame(1.2f,0f,.02f,true)!!.ownership[i]<0)
        assertTrue(first.ownership[i]>0)
        assertTrue(t.edges.isEmpty())
        assertEquals(2,t.history().size)
        t.reset(eye,aim)
        assertTrue(t.history().isEmpty())
    }

    @Test fun adaptivePaceStaysBoundedAndIsRankedSeparately() {
        val pace=SpiritPace()
        pace.reset()
        assertEquals(1f,pace.scale(6f,100f,0f),.001f)
        repeat(10) { pace.scale(7f+it*4,95f,2f) }
        assertEquals(1.22f,pace.scale(48f,95f,2f),.001f)
        repeat(15) { pace.scale(51f+it*4,0f,88f) }
        assertEquals(.72f,pace.scale(112f,0f,88f),.001f)
        val m=BattleStateMachine()
        m.configure(RoundOptions(adaptive=true),30)
        m.startBattle()
        val s=m.state.value
        val book=MatchBook().add(m.tick(32f,PaintAreaStats())!!)
        assertNotNull(book.bestFor(s))
        assertNull(book.bestFor(s.copy(options=RoundOptions())))
    }
}
