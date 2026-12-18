package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.Vec3f
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/** Synthetic trajectories only. No device, private capture or pose injection. */
class WalkCoachTest {
    private val covered = WalkSignal.COVERED
    private val active = WalkSignal.ACTIVE

    private fun pose(ms: Long, x: Float = 0f, yaw: Int = 0): DepthPose {
        val a = Math.toRadians(yaw.toDouble())
        return DepthPose(ms, Vec3f(x, 1.6f, 0f), Vec3f(sin(a).toFloat(), 0f, -cos(a).toFloat()), Vec3f.UP)
    }

    private fun frame(p: DepthPose, z: Float = 1.5f) =
        DepthFrame(p, FloatArray(DepthFrame.COUNT) { z }.also { it[0] = p.ms / 10000f })

    private fun WalkCoach.dwell(views: List<DepthFrame>, p: DepthPose, translated: Int,
                                ticks: Int = 4): WalkGuide {
        var result = update(views, p, covered, translated)
        for (i in 1..ticks) result = update(views, p.copy(ms = p.ms + i * 100L), covered, translated)
        return result
    }

    @Test fun anUnrecordedDirectionOrReferenceViewCannotBecomeAPin() {
        val a = frame(pose(1000))
        val b = frame(pose(1150, yaw = 90)).copy(referenceOnly = true)
        val result = WalkCoach().dwell(listOf(a, b), pose(1300, yaw = 90), 0)
        assertEquals(2, result.heading)
        assertEquals(1, result.seen)
        assertNull(result.point)
        assertEquals(WalkStep.NONE, result.step)
        assertNull(WalkCoach().dwell(emptyList(), pose(1300), 0).point)
        assertNull(WalkCoach().dwell(listOf(a), pose(34000), 0).point)
    }

    @Test fun aPureTurnThroughAllSectorsDoesNotReplaceTranslation() {
        val scan = DepthBursts(mode = DetailMode.WALK)
        for (i in 0..7) {
            val p = pose(1000L + i * 200, yaw = i * 45)
            assertTrue(scan.push(frame(p), p, 20))
        }
        assertEquals(0, scan.translated)
        val still = WalkCoach().dwell(scan.snapshot(), pose(2600), scan.translated)
        assertEquals(255, still.seen)
        assertEquals(WalkStep.LEAN, still.step)
        val side = pose(3100, .12f)
        assertTrue(scan.push(frame(side), side, 20))
        assertTrue(scan.translated >= 2)
        val done = WalkCoach().dwell(scan.snapshot(), side, scan.translated, 20)
        assertEquals(WalkStep.NONE, done.step)
        assertNull(done.point)
    }

    @Test fun movingSidewaysKeepsTheMeasuredWorldPointAndChangesTheLookDirection() {
        for (sign in listOf(1, -1)) {
            val coach = WalkCoach()
            val views = listOf(frame(pose(1000)))
            val first = coach.dwell(views, pose(1100), 0)
            assertEquals(WalkStep.LEAN, first.step)
            assertNotNull(first.point)
            val lateral = pose(1600, sign * .24f)
            assertEquals(WalkStep.NONE, coach.update(views, lateral, active, 0).step)
            val aim = coach.update(views, lateral.copy(ms = 1800), active, 0)
            assertEquals(if (sign > 0) WalkStep.LEFT else WalkStep.RIGHT, aim.step)
            assertEquals(first.point, aim.point)
            assertTrue(aim.visible(lateral.copy(ms = 1800), 1801))
            val settle = coach.update(views, pose(1900, sign * .24f, -sign * 9), active, 0)
            assertEquals(WalkStep.SETTLE, settle.step)
            assertEquals(first.point, settle.point)
            assertNull(coach.update(views, pose(2000, sign * .24f), active, 2).point)
        }
    }

    @Test fun headShakeAloneDoesNotPromptAnOppositeTurnOrCounterfeitAShift() {
        val views = listOf(frame(pose(1000)))
        val coach = WalkCoach()
        coach.dwell(views, pose(1200), 0)
        for (i in 1..12) {
            val p = pose(1600L + 120 * i, .019f, if (i % 2 == 1) -19 else 19)
            val result = coach.update(views, p, active, 0)
            assertEquals(WalkStep.NONE, result.step)
            assertNull(result.point)
        }
        assertEquals(WalkStep.LEAN, coach.dwell(views, pose(3200), 0).step)
    }

    @Test fun aSmallAcceptedMoveThenACoveredPoseMustNotTellTheUserToWaitForever() {
        val scan = DepthBursts(mode = DetailMode.WALK)
        val coach = WalkCoach()
        val first = pose(1000)
        assertTrue(scan.push(frame(first), first, 20))
        coach.dwell(scan.snapshot(), pose(1100), 0)
        val small = pose(1700, .056f)
        assertTrue(scan.push(frame(small), small, 20))
        assertEquals(0, scan.translated)
        coach.update(scan.snapshot(), small, active, scan.translated)
        val overlap = pose(1800, .08f)
        assertTrue(scan.covered(overlap))
        val cue = coach.dwell(scan.snapshot(), overlap, scan.translated)
        assertEquals(WalkStep.LEAN, cue.step)
        val usable = pose(2300, .116f)
        assertFalse(scan.covered(usable))
        assertTrue(scan.push(frame(usable), usable, 20))
        assertTrue(scan.translated >= 2)
        assertNotEquals(WalkStep.LEAN, coach.update(scan.snapshot(), usable, active, scan.translated).step)
    }

    @Test fun aNewAcceptedBaselineFirstGuidesBackToTheOriginalDetail() {
        val scan = DepthBursts(mode = DetailMode.WALK)
        val coach = WalkCoach()
        val first = pose(1000)
        assertTrue(scan.push(frame(first), first, 20))
        val old = coach.dwell(scan.snapshot(), pose(1100), 0)
        val side = pose(1700, .24f)
        assertTrue(scan.push(frame(side), side, 20))
        assertEquals(2, scan.translated)
        coach.update(scan.snapshot(), side, active, scan.translated)
        val aim = coach.dwell(scan.snapshot(), side.copy(ms = 1800), 2)
        assertEquals(WalkStep.LEFT, aim.step)
        assertEquals(old.point, aim.point)
        val back = pose(2400, .24f, -9)
        assertTrue(scan.push(frame(back), back, 20))
        assertNull(coach.update(scan.snapshot(), back, active, scan.translated).point)
    }

    @Test fun aSavedLeftDetailMakesTheUncentredRightEdgeTheNextUsefulView() {
        val coach = WalkCoach()
        val views = listOf(frame(pose(1000)), frame(pose(1200, .12f, -19)), frame(pose(1400, .12f)))
        val cue = coach.dwell(views, pose(1500, .12f), 3)
        assertEquals(WalkStep.RIGHT, cue.step)
        assertTrue(cue.point!!.x > .12f)
        val aligned = pose(2000, .12f, 19)
        val hold = coach.update(views, aligned, active, 3)
        assertEquals(WalkStep.SETTLE, hold.step)
        assertEquals(cue.point, hold.point)
        // Only an accepted view retires this target.
        val captured = coach.update(views + frame(aligned), aligned.copy(ms = 2100), active, 4)
        assertNull(captured.point)
    }

    @Test fun holesJumpsAndNearOrFarPixelsRemainUnmarked() {
        val bad = listOf(0f, .39f, 5.1f, Float.NaN, Float.POSITIVE_INFINITY)
        for (z in bad) {
            val f = frame(pose(1000), z)
            assertNull(WalkCoach().dwell(listOf(f), pose(1100), 0).point)
        }
        val mixed = frame(pose(1000))
        for (y in 62..65) for (x in 78..79) mixed.pixels[y * DepthFrame.W + x] = 3.1f
        assertNull(WalkCoach().dwell(listOf(mixed), pose(1100), 0).point)
        for (y in 62..65) mixed.pixels[y * DepthFrame.W + 79] = 1.5f
        assertNotNull(WalkCoach().dwell(listOf(mixed), pose(1100), 0).point)
    }

    @Test fun poseLossSensorStallSteepPitchOrRollAndMotionAllRetireTheMarker() {
        val coach = WalkCoach()
        val views = listOf(frame(pose(1000)))
        val tracked = coach.dwell(views, pose(1100), 0)
        assertTrue(tracked.visible(pose(1500), 1500))
        assertFalse(tracked.visible(pose(1500), 1621))
        assertFalse(tracked.visible(pose(2000), 2000))
        assertFalse(tracked.visible(null, 1500))
        assertFalse(tracked.visible(pose(1500, yaw = 180), 1500))
        val pitch = pose(1500).copy(forward = Vec3f.UP, up = Vec3f(0f, 0f, 1f))
        val roll = pose(1500).copy(up = Vec3f(1f, 0f, 0f))
        for (p in listOf(pitch, roll, pose(1500, Float.NaN))) {
            assertEquals(-1, WalkCoach.heading(p))
            assertFalse(tracked.visible(p, 1500))
        }
        assertNull(coach.update(views, pose(2600), covered, 0).point)
        assertNull(coach.update(views, pose(2700), WalkSignal.HOLD, 0).point)
        assertNull(coach.update(views, null, WalkSignal.LOCATING, 0).point)
        assertNull(coach.update(views, pose(2800), covered, 0).point)
        assertNotNull(coach.dwell(views, pose(2900), 0).point)
    }

    private fun ready(rightNeighbour: Boolean = true): List<DepthFrame> =
        listOf(frame(pose(1000, .12f, if (rightNeighbour) 45 else -45)),
            frame(pose(1200, .32f)), frame(pose(1400, .2f)), frame(pose(1600, .1f)), frame(pose(1800)))

    @Test fun optionalTurnWrapsNeedsDwellAndDoesNotAskForALapOnReturn() {
        for (rightNeighbour in listOf(true, false)) {
            val views = ready(rightNeighbour)
            val coach = WalkCoach()
            assertNull(coach.dwell(views, pose(2000), 5, 10).point)
            val guide = coach.update(views, pose(3100), covered, 5)
            assertEquals(if (rightNeighbour) WalkStep.LEFT else WalkStep.RIGHT, guide.step)
            assertNotNull(guide.point)
            assertFalse(guide.visible(pose(3100, yaw = if (rightNeighbour) -38 else 38), 3100))
            val back = pose(3200, yaw = if (rightNeighbour) -25 else 25)
            assertEquals(WalkStep.SETTLE, coach.update(views, back, active, 5).step)
            assertNull(coach.update(views + frame(back), back, active, 6).point)
            assertNull(coach.dwell(views, pose(3300), 5, 15).point)
        }
    }

    @Test fun repeatedOrMissingDepthClearsTheCueAndRequiresFreshDwell() {
        val coach = WalkCoach()
        val views = listOf(frame(pose(1000)))
        assertNotNull(coach.dwell(views, pose(1200), 0).point)
        for (i in 1..15) {
            val status = coach.update(views, pose(1600L + 100 * i), WalkSignal.WAITING, 0)
            assertNull(status.point)
            assertEquals(WalkStep.NONE, status.step)
        }
        assertNull(coach.update(views, pose(3200), covered, 0).point)
        assertNotNull(coach.dwell(views, pose(3300), 0).point)
    }

    @Test fun aRevisitToAnotherNearbyStoredPoseDoesNotReissueTheOldArrow() {
        val coach = WalkCoach()
        val views = ready()
        val aim = coach.dwell(views, pose(2000), 5, 12)
        assertEquals(WalkStep.LEFT, aim.step)
        val turnAway = pose(3300, .12f, 45)
        assertNull(coach.update(views, turnAway, covered, 5).point)
        val back = coach.dwell(views, pose(3400), 5, 20)
        assertNull(back.point)
        assertEquals(WalkStep.NONE, back.step)
    }

    @Test fun longStationaryHoldsDoNotPulseOrKeepAStaleMarkerForever() {
        val coach = WalkCoach()
        val views = listOf(frame(pose(1000)))
        val start = coach.dwell(views, pose(1100), 0)
        for (ms in 1600L..31000L step 200L) {
            val mark = coach.update(views, pose(ms), covered, 0)
            assertEquals(WalkStep.LEAN, mark.step)
            assertEquals(start.point, mark.point)
        }
        assertNull(coach.update(views, pose(31100), covered, 0).point)
    }

    @Test fun aReplacementAtTheSameCountCancelsTheOldPin() {
        val coach = WalkCoach()
        val hook = coach.dwell(listOf(frame(pose(1000))), pose(1100), 0)
        assertNotNull(hook.point)
        val next = listOf(frame(pose(1600), 2.6f))
        assertNull(coach.update(next, pose(1600), covered, 0).point)
        val refreshed = coach.dwell(next, pose(1700), 0)
        assertTrue(hook.point!!.distanceSquaredTo(refreshed.point!!) > .8f)
    }

    @Test fun rollingWindowPreservesTheOnlyHeadingAndStillRecountsTheLiveWindow() {
        val scan = DepthBursts(mode = DetailMode.WALK)
        val coach = WalkCoach()
        // The first, closest pair straddles the sector boundary. The only
        // sample looking into sector 1 must survive the arrival of frame 181.
        for (i in 0 until DepthBursts.WALK_LIMIT) {
            val p = when (i) {
                0 -> pose(1000, yaw = 26)
                1 -> pose(1160, yaw = 19)
                else -> pose(1000L + i * 160, i * .13f)
            }
            assertTrue("frame $i", scan.push(frame(p), p, 20))
        }
        assertEquals(180, scan.count)
        assertFalse(scan.ready)
        val old = coach.dwell(scan.snapshot(), pose(30000), scan.translated, 15)
        assertEquals(3, old.seen)
        assertNull(old.point)
        val replacement = pose(31700, .5f, 180)
        assertTrue(scan.push(frame(replacement), replacement, 20))
        assertEquals(180, scan.count)
        val fresh = coach.dwell(scan.snapshot(), replacement, scan.translated, 15)
        assertEquals(19, fresh.seen)
        assertEquals(WalkStep.NONE, fresh.step)
        assertNull(fresh.point)
        // A different same-sized snapshot can lose a heading. Don't cache a running OR.
        val revised = scan.snapshot().map {
            if (it.pose.ms == 1000L) frame(pose(1000, -.3f)) else it
        }
        assertEquals(17, coach.dwell(revised, replacement.copy(ms = 34000), scan.translated).seen)
    }
}
