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
}
