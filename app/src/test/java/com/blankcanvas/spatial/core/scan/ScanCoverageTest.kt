package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.Vec3f
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/** Only synthetic poses and depth fields. */
class ScanCoverageTest {
    private val centre = Vec3f(0f, 1.6f, -1.5f)
    private fun pose(ms: Long = 1_000, x: Float = 0f, yaw: Int = 0): DepthPose {
        val a = Math.toRadians(yaw.toDouble())
        return DepthPose(ms, Vec3f(x, 1.6f, 0f), Vec3f(sin(a).toFloat(), 0f, -cos(a).toFloat()), Vec3f.UP)
    }

    private fun frame(p: DepthPose = pose(), z: Float = 1.5f) =
        DepthFrame(p, FloatArray(DepthFrame.COUNT) { z })

    private fun DepthFrame.fill(xs: IntRange, ys: IntRange, z: Float) {
        for (y in ys) for (x in xs) pixels[y * DepthFrame.W + x] = z
    }

    @Test fun firstViewProvidesOneUnbiasedWorldPointWithoutLoggingIt() {
        val a = frame()
        val patch = ScanCoverage.candidates(listOf(a), a.pose).single()
        assertSame(a.pose, patch.source)
        assertEquals(centre, patch.target)
        assertEquals(1, patch.support)
        assertTrue(ScanCoverage.observes(a, patch.target))
        assertFalse(patch.toString().contains("Vec3f"))
    }

    @Test fun tiltedViewUsesTheMeasuredCentreWithoutGuessingVerticalOrientation() {
        val p = pose().copy(forward = Vec3f(0f, -.6f, -.8f), up = Vec3f(0f, .8f, -.6f))
        val a = frame(p, 0f)
        a.fill(78..81, 62..65, 1.25f)
        val patch = ScanCoverage.candidates(listOf(a), p).single()
        assertEquals(p.eye + p.forward * 1.25f, patch.target)
        assertTrue(ScanCoverage.observes(a, patch.target))
    }

    @Test fun nearerDetailBeatsTheCentralWallAndIsActuallyMeasured() {
        val a = frame(z = 3.3f)
        a.fill(82..91, 61..66, 1.15f)
        val patches = ScanCoverage.candidates(listOf(a), a.pose)
        assertTrue(patches.any { it.target.z < -3f })
        assertEquals(-1.15f, patches.first().target.z, .0001f)
        assertTrue(patches.first().target.x > 0f)
        assertTrue(patches.all { ScanCoverage.observes(a, it.target) })
    }

    @Test fun onlyFreshUsableRetainedFramesCanSuggestOrVote() {
        val a = frame()
        val bad = frame(pose().copy(up = Vec3f.ZERO))
        val ref = a.copy(referenceOnly = true)
        val invalid = listOf(bad, ref, frame(z = Float.NaN), frame(z = 0f), frame(z = 4.2f))
        assertTrue(ScanCoverage.candidates(invalid, pose()).isEmpty())
        assertTrue(invalid.none { ScanCoverage.observes(it, centre) })
        assertTrue(ScanCoverage.candidates(listOf(a), bad.pose).isEmpty())
        assertTrue(ScanCoverage.candidates(listOf(a), pose(999)).isEmpty())
        assertTrue(ScanCoverage.candidates(listOf(a), pose(31_001)).isEmpty())
        assertTrue(ScanCoverage.candidates(listOf(a), pose(yaw = 180)).isEmpty())
        assertTrue(ScanCoverage.candidates(listOf(a) + List(DepthBursts.WALK_LIMIT) { ref }, pose()).isEmpty())
        val b = frame(pose(31_001, .12f))
        assertEquals(1, ScanCoverage.candidates(listOf(a, b), b.pose).single().support)
    }

    @Test fun centralOccludersMissingDataAndDepthDiscontinuitiesVetoVotes() {
        val a = frame()
        a.fill(79..80, 63..64, .85f)
        assertFalse(ScanCoverage.observes(a, centre))
        a.fill(79..80, 63..64, Float.NaN)
        assertFalse(ScanCoverage.observes(a, centre))
        a.fill(79..80, 63..64, 1.5f)
        a.fill(78..81, 62..62, Float.NaN)
        assertTrue(ScanCoverage.observes(a, centre))
        a.fill(78..78, 65..65, 2.3f)
        assertFalse(ScanCoverage.observes(a, centre))
        assertFalse(ScanCoverage.observes(frame(), Vec3f(0f, 1.6f, -4.5f)))
        assertFalse(ScanCoverage.observes(frame(), Vec3f(Float.NaN, 1.6f, -1.5f)))
    }

    @Test fun aimConeIsCircularAndBothPlausibleImageOrientationsMustAgree() {
        val a = frame()
        assertTrue(ScanCoverage.observes(a, centre.copy(x = .19f)))
        assertFalse(ScanCoverage.observes(a, centre.copy(x = .24f)))
        assertFalse(ScanCoverage.observes(a, centre.copy(x = .16f, y = 1.76f)))
        val above = centre.copy(y = 1.75f)
        assertTrue(ScanCoverage.observes(a, above))
        a.fill(76..83, 67..74, .7f)
        assertFalse(ScanCoverage.observes(a, above))
        assertFalse(ScanCoverage.observes(a, centre.copy(y = 1.45f)))
        val edge = frame()
        edge.fill(89..90, 62..65, .9f)
        assertFalse(ScanCoverage.observes(edge, centre.copy(x = .19f)))
    }

    @Test fun usefulRequiresEffectiveTranslationAndParallaxFromBothEyes() {
        val eye = pose().eye
        val side = pose(x = .12f).eye
        assertTrue(ScanCoverage.useful(eye, side, centre))
        assertTrue(ScanCoverage.useful(side, eye, centre))
        assertFalse(ScanCoverage.useful(eye, eye, centre))
        assertFalse(ScanCoverage.useful(eye, eye.copy(z = -.32f), centre))
        assertFalse(ScanCoverage.useful(eye, eye.copy(x = .06f), centre))
        assertFalse(ScanCoverage.useful(eye, eye.copy(x = 1.3f), centre))
        assertFalse(ScanCoverage.useful(eye, side, centre.copy(z = -3.5f)))
        assertFalse(ScanCoverage.useful(eye, side, eye))
    }

    @Test fun freshIndependentViewsVoteOncePerPositionAndDisappearAfterEviction() {
        val a = frame()
        val b = frame(pose(1_200, .12f))
        val c = frame(pose(1_400, -.12f))
        val now = pose(2_000)
        fun support(vararg views: DepthFrame) = ScanCoverage.candidates(views.toList(), now).single().support
        assertEquals(1, support(a, frame(pose(1_300, yaw = 4))))
        assertEquals(1, support(a, b.copy(referenceOnly = true)))
        assertEquals(1, support(a, frame(pose(1_070, .12f))))
        assertEquals(1, support(a, b.copy(pixels = a.pixels)))
        assertEquals(2, support(a, b, frame(pose(1_600, .12f))))
        assertEquals(3, support(a, b, c))
        assertEquals(2, support(a, c))
        assertEquals(1, support(a))
    }

    @Test fun aWeaklySeenSpotTakesPrecedenceOverASupportedCentre() {
        val a = frame()
        val b = frame(pose(1_200, .12f))
        val side = frame(pose(1_500, yaw = 22), 1.85f)
        val patches = ScanCoverage.candidates(listOf(a, b, side), pose(1_600))
        assertEquals(1, patches.first().support)
        assertSame(side.pose, patches.first().source)
        assertEquals(2, patches.last().support)
    }

    @Test fun fullWindowIsBoundedAndRepeatable() {
        val views = List(DepthBursts.WALK_LIMIT) { i ->
            val p = pose(1_000 + i * 150L, ((i % 6) - 2.5f) * .3f)
            frame(p.copy(eye = p.eye.copy(y = 1.6f + ((i / 6) % 3 - 1) * .4f)))
        }
        val patches = ScanCoverage.candidates(views, pose(28_000))
        assertEquals(8, patches.size)
        assertEquals(patches, ScanCoverage.candidates(views, pose(28_000)))
        assertTrue(patches.all { patch ->
            val source = views.single { it.pose === patch.source }
            patch.support > 0 && ScanCoverage.observes(source, patch.target)
        })
    }
}
