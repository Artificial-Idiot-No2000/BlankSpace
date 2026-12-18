package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.battle.*
import com.blankcanvas.spatial.core.paint.*
import com.blankcanvas.spatial.core.mesh.*
import org.junit.Assert.*
import org.junit.Test

class MatchPlayTest {
    private val eye = Vec3f(0f,1.55f,0f)
    private val front = Vec3f(0f,0f,-1f)

    @Test fun bonusExplainsTheEffectWithoutRepeatingTheClock() {
        for (type in PaintBonus.entries) {
            val round = RoundRules()
            round.bonus(2f, type)
            assertEquals(type.hint, round.score.feedback)
            assertEquals(6, round.score.bonusSeconds)
            round.update(3.05f, BattleUiState())
            assertEquals(5, round.score.bonusSeconds)
            assertFalse(round.score.feedback.any(Char::isDigit))
            round.update(3.2f, BattleUiState())
            assertEquals("", round.score.feedback)
            assertEquals(type, round.score.bonus)
        }
    }

    @Test fun preparedTargetIsTheFirstOneShownForEveryTeamAndMode() {
        for (team in BlankCanvasPalette.teamPresets) for (mode in MatchKind.entries) {
            val setup = BattleUiState(teamPreset = team, options = RoundOptions(mode))
            val face = TargetFace.first(setup)
            val course = TargetCourse()
            course.start(eye, front)
            course.frame(if (setup.precision) 0f else 5.01f, setup.copy(phase = BattlePhase.ACTIVE)) { _, _ -> null }
            val target = requireNotNull(course.target)
            assertTrue(face.matches(target.reward, setup.precision, team.playerArgb))
            assertEquals(face, TargetFace.of(target.reward, setup.precision, team.playerArgb))
            assertFalse(face.matches(target.reward, !setup.precision, team.playerArgb))
        }
    }

    @Test fun targetBufferFitsEveryRingAndBonusWithoutDroppingTheOuterMarks() {
        var largest = 0
        for (bonus in listOf<PaintBonus?>(null) + PaintBonus.entries) for (precision in listOf(false, true)) {
            val face = TargetFace.of(bonus, precision, 0xff00ddff.toInt())
            val mesh = face.make()
            val marks = if (bonus == null) 4 else 16
            val expected = (if (precision) 8 * 48 else 5 * 48 + 4) + marks * 2
            assertEquals(expected, mesh.faces.size)
            assertTrue(mesh.faces.size <= TargetFace.MAX_FACES)
            largest = maxOf(largest, mesh.faces.size)
        }
        assertEquals(TargetFace.MAX_FACES, largest)
    }

    @Test fun verdictFollowsDisplayedPercentageEvenForSmallPaintedAreas() {
        fun play(own: Float, other: Float): BattleResult {
            val game = BattleStateMachine(30f)
            game.startBattle()
            return game.tick(30f, PaintAreaStats(100f, own, other))!!
        }
        val lost = play(.4f, .6f)
        assertEquals("0.40%", areaLabel(lost.playerPercent))
        assertEquals("0.60%", areaLabel(lost.aiPercent))
        assertEquals(BattleWinner.AI, lost.winner)
        assertEquals(BattleWinner.PLAYER, play(.406f, .40f).winner)
        assertEquals(BattleWinner.DRAW, play(.404f, .40f).winner)
        assertEquals("100.00%", areaLabel(100f))
        for (i in 0..10000) assertEquals(i, areaUnits(i / 100f))
    }

    @Test fun temporaryLoadReducesOnlyDecorationsAndRecoveryIsGradual() {
        val budget = com.blankcanvas.spatial.core.RenderBudget()
        budget.observeGap(128_000_000L)
        budget.observeGap(16_800_000L)
        assertFalse(budget.light)
        repeat(3) { budget.observeGap(146_000_000L) }
        assertTrue(budget.light)
        repeat(2) { budget.sample(59.8f) }
        assertTrue(budget.light)
        budget.sample(59f)
        assertFalse(budget.light)
        repeat(2) { budget.sample(48f) }
        assertTrue(budget.light)
    }

    @Test fun sustainedSlowFramesReactBeforeTheFirstReportAndBriefPausesDoNotFlap() {
        val budget = com.blankcanvas.spatial.core.RenderBudget()
        repeat(30) {
            budget.observeGap(55_000_000L)
            budget.observeGap(16_666_667L)
        }
        assertFalse(budget.light)
        repeat(5) { budget.observeGap(44_000_000L) }
        budget.interrupt()
        budget.observeGap(44_000_000L)
        assertFalse(budget.light)
        repeat(5) { budget.observeGap(44_000_000L) }
        assertTrue(budget.light)
        repeat(2) { budget.sample(60f) }
        assertTrue(budget.light)
        repeat(12) { budget.observeGap(16_666_667L) }
        budget.sample(60f)
        assertFalse(budget.light)
        repeat(12) { budget.observeGap(27_000_000L) }
        assertTrue(budget.light)
    }

    @Test fun menuAndFocusLossCanPauseTheCountdownWithoutStartingTheClock() {
        for (kind in MatchKind.entries) {
            val m = BattleStateMachine()
            val room = PaintAreaStats(100f,0f,0f)
            m.configure(RoundOptions(kind),30)
            assertFalse(m.state.value.canPause)
            m.startBattle(3)
            m.tick(1.3f,room)
            assertFalse(m.state.value.playing)
            assertTrue(m.state.value.canPause)
            m.pause(true)
            assertFalse(m.state.value.canPause)
            m.tick(45f,room)
            assertEquals(2, m.state.value.countdown)
            assertEquals(30, m.state.value.secondsLeft)
            m.pause(false)
            m.tick(1.8f,room)
            assertTrue(m.state.value.playing)
            assertTrue(m.state.value.canPause)
            assertFalse(m.state.value.copy(waiting=true).canPause)
            m.tick(31f,room)
            assertFalse(m.state.value.canPause)
        }
    }

    @Test fun clockIncludesStallsButNotPausedTime() {
        val clock = MatchClock()
        val m = BattleStateMachine(30f)
        val room = PaintAreaStats(100f, 0f, 0f)
        m.startBattle(3)
        clock.reset(0L)
        assertNull(m.tick(clock.step(3_000_000_000L), room))
        assertTrue(m.state.value.playing)
        assertNull(m.tick(clock.step(6_200_000_000L), room))
        assertEquals(27, m.state.value.secondsLeft)
        m.pause(true)
        clock.reset(6_200_000_000L)
        assertNull(m.tick(clock.step(91_000_000_000L), room))
        assertEquals(27, m.state.value.secondsLeft)
        m.pause(false)
        clock.reset(95_000_000_000L)
        assertNull(m.tick(clock.step(121_790_000_000L), room))
        assertNotNull(m.tick(clock.step(121_810_000_000L), room))
    }

    @Test fun countdownPauseRulesAndStreak() {
        val m = BattleStateMachine()
        val stats = PaintAreaStats(100f,20f,10f)
        m.configure(RoundOptions(MatchKind.TERRITORY),30)
        m.startBattle(3)
        m.hit(3)
        assertEquals(0,m.state.value.score.hits)
        m.tick(.5f,stats)
        m.pause(true)
        m.tick(90f,stats)
        assertEquals(3,m.state.value.countdown)
        m.pause(false)
        m.tick(3.5f,stats)
        assertEquals(29,m.state.value.secondsLeft)
        assertTrue(m.state.value.playing)
        m.configure(RoundOptions(MatchKind.PRECISION),180)
        assertFalse(m.state.value.precision)
        m.bonus(PaintBonus.DRIFT)
        m.tick(2f,stats)
        m.pause(true)
        m.tick(80f,stats)
        assertEquals(4,m.state.value.score.bonusSeconds)
        m.pause(false)
        m.tick(4f,stats)
        assertNull(m.state.value.score.bonus)
        val result = m.tick(23f,stats)!!
        assertEquals(BattleWinner.PLAYER,result.winner)
        assertSame(result,m.finishNow(PaintAreaStats()))
        assertNull(m.tick(2f,stats))
        val book = MatchBook().add(result).add(result).add(result.copy(winner=BattleWinner.AI))
        assertEquals(2,book.longest)
        assertEquals(0,book.streak)
        assertEquals("胜胜负",book.recent)
        assertEquals(book,MatchBook.read(book.encode()))
        assertEquals(MatchBook(),MatchBook.read("bad"))
        m.startBattle()
        assertEquals(book,book.add(m.finishNow(stats)))
    }

    @Test fun bullseyeRejectsBackFacesAndHoldingTrigger() {
        val course = TargetCourse()
        course.start(eye,front)
        val state = BattleUiState(phase=BattlePhase.ACTIVE,options=RoundOptions(MatchKind.PRECISION))
        course.frame(0f,state) { _,_-> 1.1f }
        val t = course.target!!
        assertTrue((t.center-eye).length() < 1.1f)
        val d = (t.center-eye).normalized()
        fun aim(f: Float) = (t.center+Vec3f(t.radius*f,0f,0f)-eye).normalized()
        assertEquals(3,t.ring(eye,d))
        assertEquals(2,t.ring(eye,aim(.48f)))
        assertEquals(1,t.ring(eye,aim(.94f)))
        assertEquals(0,t.ring(eye,aim(1.08f)))
        assertEquals(0,t.ring(t.center+front,front * -1f))
        assertEquals(3,course.press(.1f,true,eye,d)!!.ring)
        course.frame(.6f,state) {_,_-> null}
        val next=course.target!!
        assertNotEquals(t.center,next.center)
        val aim = (next.center-eye).normalized()
        assertEquals(-1,course.press(.6f,true,eye,aim)!!.ring)
        course.release()
        assertEquals(3,course.press(.7f,true,eye,aim)!!.ring)
        course.frame(.9f,state.copy(paused=true)) {_,_-> null}
        assertNull(course.target)
    }

    @Test fun precisionComboExpiryAccuracyAndDailyAwardOnlyOnce() {
        val m=BattleStateMachine()
        val stats=PaintAreaStats()
        val daily = DailyGoal.current(7)
        m.configure(RoundOptions(MatchKind.PRECISION,challenge=daily.day),90)
        m.startBattle()
        m.bonus(PaintBonus.ECHO)
        repeat(5) { m.hit(3);m.tick(.5f,stats) }
        assertEquals(1200,m.state.value.score.points)
        m.hit(0)
        m.tick(4f,stats)
        assertEquals(0,m.state.value.score.combo)
        assertEquals(83,m.state.value.score.accuracy)
        m.hit(1)
        assertEquals(1230,m.state.value.score.points)
        val result=m.tick(84f,stats)!!
        assertTrue(daily.met(result))
        val r=MatchBook().add(result).add(result)
        assertTrue(r.owns(Medal.CENTER))
        assertEquals(1,r.challenges)
        assertEquals(1230,r.points)
    }

    @Test fun pairedRoundAwaitsFinalScoreAndBothSidesAgree() {
        val a=BattleStateMachine()
        val b=BattleStateMachine()
        for (mode in listOf(Partnership.DUEL,Partnership.TEAM)) {
            for (m in listOf(a,b)) {
                m.configure(RoundOptions(MatchKind.TERRITORY,mode),30)
                m.startBattle()
            }
            val first=PaintAreaStats(100f,20f,4f)
            val second=PaintAreaStats(50f,8f,3f)
            assertNull(a.tick(30f,first))
            assertTrue(a.state.value.waiting)
            b.peer(PeerScore(2000,400,finished=true))
            val rb=b.tick(30f,second)!!
            a.peer(PeerScore(1600,600,finished=true))
            val ra=a.tick(.1f,first)!!
            assertEquals(BattleWinner.PLAYER,ra.winner)
            if (mode==Partnership.DUEL) assertEquals(BattleWinner.AI,rb.winner)
            else {
                assertEquals(ra.winner,rb.winner)
                assertEquals(18f,ra.playerPercent,.0001f)
                assertEquals(5f,rb.aiPercent,.0001f)
            }
        }
    }

    @Test fun spiritsContestOlderLivePatchesOnlyOnceAndForgetThemOnRestart() {
        val ink = SurfacePaintBuffer()
        val tactics = TerritoryTactics()
        val normal = Vec3f(0f,0f,1f)
        val a = Vec3f(.2f, 1.1f, -1.4f)
        val b = Vec3f(-.5f, .9f, -1.4f)
        fun stamp(point: Vec3f, time: Float, side: Byte = PaintOwner.PLAYER) {
            ink.addMatchPatch(point,normal,.14f,PaintColor.WHITE,side,SemanticCategory.WALL,eye)
            if (side == PaintOwner.PLAYER) tactics.observe(point,normal,SemanticCategory.WALL,time)
        }
        fun next(now: Float, behind: Boolean = false, level: BattleDifficulty = BattleDifficulty.STANDARD) =
            tactics.plan(now,level,behind,24,ink)
        stamp(a,.1f)
        stamp(b,.6f)
        assertNull(next(1.6f))
        assertNull(next(1.9f, level = BattleDifficulty.EASY))
        assertEquals(a,next(2f))
        assertNull(next(2.1f, true))
        assertNull(tactics.land(b,2.7f,ink))
        assertEquals(a,tactics.land(a,3.2f,ink)?.point)
        assertNull(tactics.land(a,3.2f,ink))
        assertNull(next(6.6f))
        assertEquals(b,next(6.6f,true))
        stamp(b,6.7f,PaintOwner.AI)
        assertNull(tactics.land(b,7f,ink))
        stamp(a,8f)
        tactics.reset()
        assertNull(next(10f,true))
        stamp(b,13f)
        assertNull(next(22f,true))
        stamp(a,23f)
        assertEquals(a,next(24f,true,BattleDifficulty.INSANE))
    }

    @Test fun spiritHoldsItsChosenStationAndDoesNotBurstAfterLagOrStun() {
        val spirit = AiSpiritAgent("one","测试",front)
        val random = kotlin.random.Random(81)
        var calls = 0
        fun advance(t: Float) = spirit.update(.016f, BattleDifficulty.STANDARD, { calls++; front },
            random, elapsedSec = t)
        repeat(4) { assertNull(advance(.1f)) }
        assertEquals(1,calls)
        assertEquals(front,advance(.3f))
        assertEquals(1,calls)
        assertNull(advance(.01f))
        assertEquals(2,calls)
        repeat(3) { spirit.registerPlayerHit() }
        assertNull(advance(3.2f))
        assertFalse(spirit.isStunned)
        assertNull(advance(.08f))
        assertEquals(3,calls)
    }

    @Test fun threeMinutesContinuousPaintingAtMaximumDifficulty() {
        val b=SurfacePaintBuffer()
        val normal=Vec3f(0f,0f,1f)
        fun stamp(i:Int,owner:Byte) {
            val n=b.addMatchPatch(Vec3f(i%80*.06f,i%41*.06f,-1f),normal,.19f,PaintColor.WHITE,
                owner,SemanticCategory.WALL,eye)
            assertEquals(14,n)
        }
        // 11 player paints/s, two spirits attacking every .8s, worst-case burst per spirit every 3s.
        for (i in 0 until 180) {
            repeat(11){stamp(it+i*11,PaintOwner.PLAYER)}
            if (i%4==0) repeat(2*5*5){stamp(i*5+it,PaintOwner.AI)}
            if (i%3==0) repeat(2*11){stamp(i*11+it,PaintOwner.PLAYER)}
        }
        assertEquals(77700,b.activeTriangleCount)
        assertFalse(b.capacityBlocked)
        assertTrue(b.playerFineAreaSqm>0f && b.aiFineAreaSqm>0f)
    }
}
