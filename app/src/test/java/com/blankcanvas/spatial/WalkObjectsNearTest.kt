package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.scan.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*
import kotlin.random.Random

/** Independent tabletop fixture: compact low relief adjacent to a broad
 * raised panel with key rows. Side steps keep the gaze between the two. */
class WalkObjectsNearTest {
    private val shift = Vec3f(1.7f, .07f, -2.3f)
    private val lens = DepthLens()

    private fun rotate(p: Vec3f, yaw: Float) =
        Vec3f(p.x*cos(yaw) + p.z*sin(yaw), p.y, p.z*cos(yaw) - p.x*sin(yaw))

    private fun scene(
        height: Float = 0f,
        keys: Boolean = true,
        yaw: Float = 0f,
        slot: Float = 0f,
        stepped: Boolean = false,
        occluded: Boolean = false,
    ): List<DepthFrame> {
        val samples = DepthBursts(mode = DetailMode.WALK)
        val random = Random(5523)
        for (n in 0 until 14) {
            val eye = Vec3f(-.37f + .058f*n, .66f + .002f*n, .43f)
            val forward = (Vec3f(.01f, 0f, -.04f) - eye).normalized()
            val up = forward.cross(Vec3f.UP).cross(forward).normalized()
            val local = DepthPose(n*130L, eye, forward, up)
            val pose = DepthPose(local.ms, shift + rotate(eye, yaw), rotate(forward, yaw), rotate(up, yaw))
            val d = FloatArray(DepthFrame.COUNT) { i ->
                val r = lens.point(local, (i%160).toFloat(), (i/160).toFloat(), 1f) - eye
                if (r.y >= -.15f || random.nextFloat() < .025f) return@FloatArray 0f
                var z = -eye.y/r.y
                fun hit(level: Float): Vec3f = eye + r*((level-eye.y)/r.y)
                if (stepped && hit(.018f).x < .04f) z = (.018f-eye.y)/r.y
                if (keys) {
                    val p = hit(.029f)
                    if (p.x in -.36f.. .097f && abs(p.z) < .08f) {
                        // A depth dropout between the number pad and the rest
                        // of the board is not an observed strip of tabletop.
                        if (abs(p.x) < slot*.5f) return@FloatArray 0f
                        val cap = abs(p.x % .019f) > .003f && abs(p.z % .019f) > .003f
                        z = ((if (cap) .029f else .023f)-eye.y)/r.y
                    }
                }
                if (height > 0f) {
                    fun scale(p: Vec3f) = Vec3f(p.x/.034f, p.y/height, p.z/.052f)
                    val origin = scale(eye - Vec3f(.15f, 0f, .006f))
                    val u = scale(r)
                    val b = origin.dot(u)
                    val det = b*b - (origin.lengthSquared()-1f)*u.lengthSquared()
                    if (det > 0) z = min(z, (-b-sqrt(det)) / u.lengthSquared())
                }
                if (occluded && n in 7..9 && (eye + r*z).x > .105f) return@FloatArray 0f
                z + (random.nextFloat() - .5f) * .002f
            }
            samples.push(DepthFrame(pose, d), pose, 0)
        }
        return samples.snapshot()
    }

    private fun detect(input: List<DepthFrame>) =
        WalkObjects.discover(input, lens, emptyList(), TransientExclusion())

    @Test fun emptySlabAndBroadKeyRowsDoNotBecomeSmallObjects() {
        assertTrue(detect(scene(keys = false)).isEmpty())
        assertTrue(detect(scene(keys = false, stepped = true)).isEmpty())
        assertTrue(detect(scene()).isEmpty())
        assertTrue(detect(scene(yaw = .63f)).isEmpty())
        assertTrue(detect(scene(height = .006f, keys = false)).isEmpty())
    }

    @Test fun missingDepthAcrossOneSurfaceIsNotAGap() {
        for (gap in listOf(.022f, .028f, .035f, .043f, .050f)) {
            for (yaw in listOf(0f, .63f, -1.14f)) {
                val objects = detect(scene(yaw = yaw, slot = gap))
                assertTrue("gap=$gap yaw=$yaw", objects.isEmpty())
            }
        }
    }

    @Test fun tiltedCaptureSeparatesLowProfileWithoutCuttingOffKeys() {
        for (yaw in listOf(0f, .63f, -1.14f)) {
            val found = detect(scene(height = .034f, yaw = yaw, occluded = true))
            assertEquals("yaw=$yaw", 1, found.size)
            val mesh = found.single().data
            val xyz = mesh.positions
            var peak = 0f
            for (i in xyz.indices step 3) {
                val local = rotate(Vec3f(xyz[i], xyz[i+1], xyz[i+2]) - shift, -yaw)
                assertTrue(local.x in .101f.. .205f)
                assertTrue(abs(local.z) < .075f)
                peak = max(peak, local.y)
            }
            assertEquals(.034f, peak, .006f)
        }
    }

    @Test fun shallowRiseNeedsIndependentSupportAndClearPerimeter() {
        val input = scene(height = .015f, keys = false, yaw = .7f)
        val found = detect(input)
        assertEquals(1, found.size)
        assertTrue(found.single().views.size >= 5)
        assertTrue(detect(input.take(4)).isEmpty())
    }
}
