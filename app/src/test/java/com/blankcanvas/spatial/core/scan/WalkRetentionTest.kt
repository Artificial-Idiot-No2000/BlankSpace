package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.Vec3f
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/** Analytic sensor frames. No real room, private data, or platform provider. */
class WalkRetentionTest {
    private fun pose(i: Int, x: Float = i * .08f, yaw: Int = 0,
                     pitch: Int = 0, roll: Int = 0): DepthPose {
        val a = Math.toRadians(yaw.toDouble())
        val b = Math.toRadians(pitch.toDouble())
        val c = Math.toRadians(roll.toDouble())
        val f = Vec3f((sin(a)*cos(b)).toFloat(), sin(b).toFloat(), (-cos(a)*cos(b)).toFloat())
        val right = f.cross(Vec3f.UP).normalized()
        val up = right.cross(f) * cos(c).toFloat() + right * sin(c).toFloat()
        return DepthPose(160L * i, Vec3f(x, 1.6f, 0f), f, up)
    }

    private fun view(i: Int, p: DepthPose = pose(i)): DepthFrame {
        val z = FloatArray(DepthFrame.COUNT) { 1.2f }
        // Distinguish independent exposures, even for a flat wall.
        z[0] = .8f + .001f * i
        return DepthFrame(p, z)
    }

    private fun DepthBursts.add(f: DepthFrame) = push(f, f.pose, 0L)
    private fun line(n: Int): DepthBursts {
        val scan = DepthBursts(mode = DetailMode.WALK)
        for (i in 0 until n) assertTrue("input $i", scan.add(view(i)))
        return scan
    }

    private fun pair() = StereoPair(ByteArray(StereoPair.BYTES) { 1 },
        ByteArray(StereoPair.BYTES) { 2 }, StereoCamera(320f, 320f, 191.5f, 143.5f))

    @Test fun anOldBufferCannotGainANewPoseAfterTheRecentReadHistoryRollsOver() {
        val scan = line(180)
        val old = scan.snapshot()
        val replay = DepthFrame(pose(200, 20f), old.first().pixels.copyOf())
        assertFalse(scan.covered(replay.pose))
        assertFalse(scan.add(replay))
        assertEquals(1, scan.repeated)
        assertEquals(180, scan.count)
        assertTrue(old.indices.all { old[it] === scan.snapshot()[it] })
    }

    @Test fun manyRejectedReadsMustNotExpireAStillRetainedObservation() {
        val scan = line(2)
        val stale = scan.snapshot().first().pixels.copyOf()
        for (i in 2..115) assertFalse(scan.add(view(i, pose(i, 0f))))
        assertFalse(scan.add(DepthFrame(pose(116, .32f), stale)))
        assertEquals(2, scan.count)
        assertEquals(1, scan.repeated)
    }

    @Test fun aRefreshMustNotAdoptAnotherRetainedViewsPixels() {
        val scan = line(2)
        val before = scan.snapshot()
        val f = DepthFrame(before.last().pose.copy(ms = 540L), before.first().pixels.copyOf())
        assertTrue(scan.canRefresh(f.pose))
        val pair = pair()
        try {
            assertTrue(runCatching { scan.attachPair(pair, f) }.isFailure)
            assertSame(before.last(), scan.snapshot().last())
            assertEquals(2, scan.count)
        } finally { pair.erase() }
    }

    @Test fun refreshingOneSlotReplacesItsHashAndNeverAddsAPartner() {
        val scan = line(1)
        val fresh = view(630, pose(3, 0f))
        val pair = pair()
        try {
            scan.attachPair(pair, fresh)
            assertEquals(1, scan.count)
            assertEquals(0, scan.translated)
            for (i in 5..115) assertTrue(scan.add(view(i)))
            assertFalse(scan.add(DepthFrame(pose(118), fresh.pixels.copyOf())))
            assertEquals(1, scan.repeated)
        } finally { pair.erase() }
    }

    @Test fun repeatsAreStillRejectedAfterMultipleMiddleEvictions() {
        val scan = line(180)
        for (i in 181..330) scan.add(view(i))
        val before = scan.snapshot()
        assertTrue(before.last().pose.eye.x > 24f)
        for (i in before.indices) {
            val f = DepthFrame(pose(500 + i, 80f + i), before[i].pixels.copyOf())
            assertFalse("replayed kept index $i", scan.add(f))
        }
        assertEquals(180, scan.repeated)
        assertTrue(before.indices.all { before[it] === scan.snapshot()[it] })
    }

    @Test fun aModestRollAtTheSameSightlineCannotDisplaceAnOlderViewAtCapacity() {
        val scan = line(180)
        val old = scan.snapshot()
        val x = old.last().pose.eye.x
        val roll = view(181, pose(181, x, roll = 17))
        assertTrue(scan.covered(roll.pose))
        assertFalse(scan.add(roll))
        assertSame(old.first(), scan.snapshot().first())
        // A new direction remains eligible, even with the same camera roll.
        val yaw = view(182, pose(182, x, yaw = 35, roll = 17))
        assertFalse(scan.covered(yaw.pose))
        assertTrue(scan.add(yaw))
        assertSame(yaw, scan.snapshot().last())
    }

    @Test fun rollFilterDoesNotSuppressUsefulTranslationOrInitialAcquisition() {
        val scan = line(180)
        val x = scan.snapshot().last().pose.eye.x
        assertFalse(scan.covered(pose(181, x + .025f, roll = 17)))
        assertFalse(scan.covered(pose(181, x, yaw = 3, roll = 17)))
        assertFalse(scan.covered(pose(181, x, roll = 35)))
        val fresh = line(1)
        assertTrue(fresh.add(view(1, pose(1, 0f, roll = 17))))
        assertEquals(0, fresh.translated)
        val item = DepthBursts(mode = DetailMode.ITEM)
        assertFalse(item.covered(pose(1, 0f, roll = 17)))
    }

    @Test fun aNewUnsupportedDirectionCannotEraseTheOnlyUsableBaseline() {
        val scan = line(2)
        // Exactly two views have a physical baseline. The other 178 are
        // rotations at a remote common centre, outside the 1.1 m link radius.
        for (i in 2 until 180) {
            val j = i - 2
            val p = pose(i, 3f, (j % 24) * 15, (j / 24 - 4) * 12)
            assertTrue("rotation $j", scan.add(view(i, p)))
        }
        assertEquals(2, scan.translated)
        assertTrue(scan.add(view(181, pose(181, 6f, 180))))
        assertEquals(180, scan.count)
        assertEquals(2, scan.translated)
        assertEquals(0L, scan.snapshot().first().pose.ms)
        assertTrue(DepthHint(count = scan.count, mode = DetailMode.WALK, translated = scan.translated).ready)
    }

    @Test fun anIsolatedNearPairSurvivesEvenWhenTheRestOfTheRoomHasManyPartners() {
        val scan = line(2)
        for (i in 2 until 180) {
            val far = view(i, pose(i, 3f + i * .13f))
            far.pixels.fill(2.5f, 1)
            assertTrue(scan.add(far))
        }
        assertEquals(180, scan.translated)
        val pair = scan.snapshot().take(2)
        assertTrue(scan.add(view(181, pose(181, 32f))))
        val kept = scan.snapshot()
        assertSame(pair[0], kept[0])
        assertSame(pair[1], kept[1])
        assertEquals(32f, kept.last().pose.eye.x, .0001f)
        assertEquals(180, scan.count)
    }

    @Test fun anIsolatedDistantDuplicatePairDoesNotGetPermanentPriority() {
        val scan = DepthBursts(mode = DetailMode.WALK)
        for (i in 0 until 180) {
            val far = view(i, pose(i, if (i < 2) i * .08f else 3f + i * .13f))
            far.pixels.fill(3f, 1)
            assertTrue(scan.add(far))
        }
        assertTrue(scan.add(view(181, pose(181, 32f))))
        assertNotEquals(0L, scan.snapshot().first().pose.ms)
    }

    @Test fun protectedRgbStillSurvivesTheEntireWindow() {
        val scan = line(1)
        val pair = pair()
        try {
            scan.attachPair(pair)
            for (i in 1..320) scan.add(view(i))
            assertEquals(180, scan.count)
            assertSame(pair, scan.snapshot().first().rgb)
            assertFalse(pair.released)
        } finally { pair.erase() }
    }

    // Make the first two poses the closest pair. Both are genuine, independently
    // accepted observations just beyond the 54 mm proximity filter.
    private fun replace(first: DepthPose, second: DepthPose, rest: DepthPose = second,
                        incoming: DepthPose = pose(181, 32f, yaw = 180)): List<DepthFrame> {
        val scan = DepthBursts(mode = DetailMode.WALK)
        assertTrue(scan.add(view(0, first)))
        assertTrue(scan.add(view(1, second)))
        for (i in 2 until 180) {
            val p = pose(i, 3f + i * .13f)
            assertTrue(scan.add(view(i, rest.copy(ms = p.ms, eye = p.eye))))
        }
        val next = view(181, incoming)
        assertTrue("new coverage must still be accepted", scan.add(next))
        assertEquals(180, scan.count)
        return scan.snapshot().also { assertSame(next, it.last()) }
    }

    @Test fun theLastLevelViewSurvivesBothPitchBoundaries() {
        for ((inside, outside) in listOf(15 to 16, -11 to -12)) {
            val level = pose(0, pitch = inside)
            val other = pose(1, .056f, pitch = outside)
            val kept = replace(level, other)
            assertSame(level, kept.first().pose)
            assertFalse(kept.any { it.pose === other })
        }
    }

    @Test fun theLastDownwardViewSurvivesACloserShallowViewInItsOwnSector() {
        val down = pose(0, yaw = 315, pitch = -19)
        val kept = replace(down, pose(1, .056f, yaw = 315, pitch = -18))
        assertSame(down, kept.first().pose)
    }

    @Test fun theOnlyHeadingStillCountsOutsideTheTwoPitchBands() {
        val first = pose(0, yaw = 22, pitch = 25)
        val other = pose(1, .056f, yaw = 23, pitch = 25)
        assertNotEquals(WalkCoach.heading(first), WalkCoach.heading(other))
        assertSame(first, replace(first, other).first().pose)
    }

    @Test fun twoUniqueNeighboursForceTheSearchToFindADifferentRedundantPair() {
        val a = pose(0, yaw = 22)
        val b = pose(1, .056f, yaw = 23)
        val kept = replace(a, b, pose(2, yaw = 22, pitch = 16))
        assertSame(a, kept[0].pose)
        assertSame(b, kept[1].pose)
    }

    @Test fun anEquivalentIncomingViewCanReplaceTheOriginalWithoutFreezingTheFirstSlot() {
        val original = pose(0, pitch = 15)
        val kept = replace(original, pose(1, .056f, pitch = 16), incoming = pose(181, 32f))
        assertFalse(kept.any { it.pose === original })
        assertEquals(1, kept.count { it.pose.forward.y in -.20f.. .26f })
    }

    @Test fun allEightLevelAndDownwardDirectionsSurviveRepeatedExchanges() {
        val scan = DepthBursts(mode = DetailMode.WALK)
        val pitch = intArrayOf(15, 16, -19, -18)
        for (i in 0 until 32) {
            val p = pose(i, (i % 2) * .056f, (i / 4) * 45, pitch[i % 4])
            assertTrue(scan.add(view(i, p)))
        }
        // Only the 16 even slots witness a required pitch. Their very close
        // odd neighbours do not, and must remain available for replacement.
        val first = scan.snapshot()
        for (i in 32 until 220) {
            // After filling the window, offer a larger baseline than the existing spacing.
            val x = if (i < 180) 3f + i * .13f else 26.4f + (i - 179) * .24f
            assertTrue("frame $i", scan.add(view(i, pose(i, x, pitch = 25))))
        }
        val kept = scan.snapshot()
        assertEquals(180, kept.size)
        for ((i, f) in first.withIndex()) assertEquals("slot $i", i % 2 == 0, kept.any { it === f })
    }
}
