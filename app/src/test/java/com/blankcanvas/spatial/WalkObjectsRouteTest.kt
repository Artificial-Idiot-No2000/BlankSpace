package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.PaintableChunk
import com.blankcanvas.spatial.core.scan.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*
import kotlin.random.Random

/** Analytical walk past a small table. No gaze lock on either object.
 * The rest of the walk sees a floor or a far wall, still looking down.
 * All samples pass the normal WALK collection rules before discovery. */
class WalkObjectsRouteTest {
    private val lens = DepthLens()
    private fun slab(id: String, label: SemanticCategory, xyz: FloatArray): SpatialMeshChunkData {
        val t = intArrayOf(0,1,2, 0,2,3)
        return SpatialMeshChunkData("real_$id", id, xyz, RealMeshSource.computeSmoothNormals(xyz,t),
            t, Array(4) { label }, label)
    }
    internal fun desk(height: Float = .77f, tag: SemanticCategory = SemanticCategory.TABLE) =
        slab("desk", tag, floatArrayOf(-.56f,height,.38f, .56f,height,.38f, .56f,height,-.38f, -.56f,height,-.38f))
    internal fun room() = listOf(desk(),
        slab("floor", SemanticCategory.FLOOR, floatArrayOf(-20f,0f,2f, 20f,0f,2f, 20f,0f,-2f, -20f,0f,-2f)),
        slab("wall", SemanticCategory.WALL, floatArrayOf(-20f,0f,-2f, 20f,0f,-2f, 20f,4f,-2f, -20f,4f,-2f)))

    internal fun route(
        count: Int = 180,
        crossing: Int = 87,
        step: Float = .185f,
        pitch: Float = 37f,
        slide: Float = 0f,
        occupied: (Int) -> Boolean = { true }
    ): List<DepthFrame> {
        val input = DepthBursts(mode = DetailMode.WALK)
        val random = Random(950)
        val radians = pitch * PI.toFloat()/180
        val forward = Vec3f(0f, -sin(radians), -cos(radians))
        val up = Vec3f(0f, cos(radians), -sin(radians))
        val basis = DepthPose(0L, Vec3f.ZERO, forward, up)
        val rays = Array(DepthFrame.COUNT) { i ->
            lens.point(basis, (i%160).toFloat(), (i/160).toFloat(), 1f)
        }
        fun box(eye: Vec3f, ray: Vec3f, x: Float, rx: Float, rz: Float, height: Float): Float {
            if (ray.z > -.001f || abs(ray.x) < 1e-6f) return Float.POSITIVE_INFINITY
            val a = (x-rx-eye.x)/ray.x
            val b = (x+rx-eye.x)/ray.x
            val near = maxOf(min(a,b), (rz-eye.z)/ray.z, (height-eye.y)/ray.y)
            val far = minOf(max(a,b), (-rz-eye.z)/ray.z, (.77f-eye.y)/ray.y)
            return if (near <= far) near else Float.POSITIVE_INFINITY
        }
        for (i in 0 until count) {
            val j = i-crossing
            val eye = Vec3f(j.coerceIn(-8,8)*step + (j-j.coerceIn(-8,8))*.065f,
                1.60f + .012f*sin(1.8f*j), .72f + .02f*cos(.93f*j))
            val pose = DepthPose(i*240L, eye, forward, up)
            val visible = occupied(j)
            val depth = FloatArray(rays.size) { n ->
                val ray = rays[n]
                var z = if (ray.z < 0f) (-2f-eye.z)/ray.z else 10f
                if (ray.y < -.01f) {
                    z = min(z, -eye.y/ray.y)
                    val table = (.77f-eye.y)/ray.y
                    if (abs(eye.x+ray.x*table) < .56f && abs(eye.z+ray.z*table) < .38f) z = min(z,table)
                    if (visible && abs(j)<=20) {
                        z = min(z,box(eye,ray,-.13f + j*slide,.048f,.041f,.81f))
                        z = min(z,box(eye,ray,.13f + j*slide,.054f,.039f,.825f))
                    }
                }
                if (random.nextFloat() < .017f) 0f else z + (random.nextFloat()-.5f)*.002f
            }
            check(input.push(DepthFrame(pose,depth),pose,0))
        }
        return input.snapshot()
    }

    @Test fun shortTablePassSurvivesLongWalkAndPreservesExistingRoom() {
        val frames = route()
        val room = room()
        val old = room.map { PaintableChunk(it) }
        val uniform = List(72) { frames[it * frames.lastIndex / 71] }
        val initial = WalkObjects.discover(uniform, lens, emptyList(), TransientExclusion()).single()
        val extended = WalkObjects.discover(frames, lens, emptyList(), TransientExclusion())
        assertEquals(2, extended.size)
        assertArrayEquals(initial.data.indices, extended.first().data.indices)
        assertArrayEquals(initial.data.positions, extended.first().data.positions, 0f)
        assertEquals(initial.views, extended.first().views)
        val review = WalkReview()
        val batch = checkNotNull(WalkObjects.prepare(room, room, emptyList(), frames, TransientExclusion(), review))
        assertEquals(180, review.down)
        assertTrue(review.planes in 4..72)
        assertEquals(WalkReview.Reason.READY, review.reason)
        assertEquals(2, batch.count)
        assertEquals(12, batch.patch.receipt.roomSamples)
        assertFalse(batch.patch.revises)
        val result = checkNotNull(batch.patch.assemble(old, pristine = false))
        assertEquals(old.size + 1, result.size)
        for (i in old.indices) assertSame(old[i], result[i])
        val mesh = result.last().data
        val (lo, hi) = mesh.computeBounds()
        assertTrue(lo.x < -.10f && hi.x > .10f)
        for (i in mesh.indices.indices step 3) {
            val sign = mesh.positions[mesh.indices[i]*3] > 0f
            for (j in 0..2) assertEquals(sign, mesh.positions[mesh.indices[i+j]*3] > 0f)
        }
    }

    @Test fun noExtraVotesForEmptyTransientOrProtectedSurfaces() {
        fun detect(frames: List<DepthFrame>, excluded: TransientExclusion = TransientExclusion()) =
            WalkObjects.discover(frames,lens,emptyList(),excluded)
        assertTrue(detect(route { false }).isEmpty())
        assertTrue(detect(route { it in 0..1 }).isEmpty())
        assertTrue(detect(route(step = .255f, slide = .020f)).isEmpty())
        val frames = route()
        val guard = TransientExclusion()
        guard.add(TransientExclusion.Box(Vec3f(-.23f,.7f,-.12f),Vec3f(-.04f,.9f,.12f)))
        val item = detect(frames,guard).single()
        assertTrue(item.data.computeBounds().first.x > 0f)
        guard.add(null)
        assertTrue(detect(frames,guard).isEmpty())
        val glass = listOf(desk(.83f,SemanticCategory.WINDOW))
        assertTrue(WalkObjects.discover(frames,lens,glass,TransientExclusion()).isEmpty())
        var calls = 0
        val cancelled = WalkObjects.discover(frames, lens, emptyList(), TransientExclusion()) { ++calls > 16 }
        assertTrue(cancelled.isEmpty())
        assertTrue(calls >= 17)
        val native = room()
        assertNull(WalkObjects.prepare(native, listOf(desk(.87f)), emptyList(), frames, TransientExclusion()))
        assertNull(WalkObjects.prepare(native, listOf(desk(tag=SemanticCategory.FLOOR)), emptyList(), frames, TransientExclusion()))
    }
}
