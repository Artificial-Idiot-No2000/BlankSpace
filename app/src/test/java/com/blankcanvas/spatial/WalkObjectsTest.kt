package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.FillTopology
import com.blankcanvas.spatial.core.paint.PaintableChunk
import com.blankcanvas.spatial.core.paint.VertexPaintEngine
import com.blankcanvas.spatial.core.scan.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*
import kotlin.random.Random

/** Controlled geometry, not product recognition or a headset measurement.
 * The gaze stays between the bodies throughout the side-step. */
class WalkObjectsTest {
    private val lens = DepthLens()
    private val mouse = Vec3f(-.13f, .75f, .01f)
    private val box = Vec3f(.115f, .75f, -.025f)

    private fun desk(y: Float = .75f, label: SemanticCategory = SemanticCategory.TABLE): SpatialMeshChunkData {
        val p = floatArrayOf(-1f, y, 1f, 1f, y, 1f, 1f, y, -1f, -1f, y, -1f)
        val t = intArrayOf(0,1,2, 0,2,3)
        return SpatialMeshChunkData("real_desk", "table", p, RealMeshSource.computeSmoothNormals(p,t),
            t, Array(4) { label }, label)
    }

    /** Analytical upper ellipsoid 68 × 110 × 36 mm, and an 118 × 78 × 43 mm
     * flat package. Small depth noise and missing rays are independent per view. */
    private fun capture(occupied: Boolean = true, hidden: Boolean = false, sweep: Boolean = false): List<DepthFrame> {
        val random = Random(4)
        val scan = DepthBursts(mode = DetailMode.WALK)
        for (j in 0..10) {
            val eye = Vec3f((j-5)*.061f, 1.32f + j*.004f, .365f + j*.003f)
            val forward = (Vec3f(0f, .75f, -.04f) - eye).normalized()
            val pose = DepthPose(120L*j, eye, forward, forward.cross(Vec3f.UP).cross(forward).normalized())
            val pixels = FloatArray(DepthFrame.COUNT) { i ->
                val x = (i % 160).toFloat()
                val y = (i / 160).toFloat()
                val r = lens.point(pose,x,y,1f) - eye
                if (r.y > -.1f || random.nextFloat() < .018f) return@FloatArray 0f
                var z = (.75f - eye.y) / r.y
                if (occupied) {
                    fun scale(v: Vec3f) = Vec3f(v.x / .034f, v.y / .036f, v.z / .055f)
                    val o = scale(eye - mouse)
                    val d = scale(r)
                    val a = o.dot(d)
                    val disc = a*a - (o.lengthSquared() - 1) * d.lengthSquared()
                    if (disc > 0) z = min(z, (-a - sqrt(disc)) / d.lengthSquared())
                    val top = (box.y + .043f - eye.y) / r.y
                    val q = eye + r * top - box
                    if (abs(q.x) < .059f && abs(q.z) < .039f) z = min(z, top)
                    val hit = eye + r*z
                    if (hidden && hit.x > .04f && j in 3..5) return@FloatArray 0f
                    if (sweep && j > 1) z = (.75f - eye.y) / r.y
                }
                z + (random.nextFloat() - .5f) * .0025f
            }
            scan.push(DepthFrame(pose, pixels), pose, 0)
        }
        return scan.snapshot()
    }

    private fun find(frames: List<DepthFrame>, excluded: TransientExclusion = TransientExclusion()) =
        WalkObjects.discover(frames, lens, emptyList(), excluded)

    @Test fun multiObjectBatchPreservesDeskAndSeparatesWholeObjectFills() {
        val native = desk()
        val room = listOf(native)
        val frames = capture()
        val review = WalkReview()
        val batch = checkNotNull(WalkObjects.prepare(room, room, emptyList(), frames, TransientExclusion(), review))
        assertEquals(2, batch.count)
        assertEquals(WalkReview.Reason.READY, review.reason)
        assertEquals(batch.count, review.ready)
        assertTrue(review.attempts >= review.ready && review.planes >= 4)
        val patch = batch.patch
        assertFalse(patch.revises)
        assertTrue(patch.summary.contains("mode=4 "))
        assertTrue(patch.summary.contains("gridMm=5 pieces=2 "))
        assertTrue(patch.summary.contains("buildMs=" + patch.receipt.durationMs))
        val whole = "v=3 mode=4 gridMm=25"
        val initial = ScanReport.publish(ScanReport.publish("", whole, false), whole, true)
        val preview = ScanReport.publish(initial, patch.summary, false)
        assertTrue(preview.endsWith("applied=0\n"))
        val records = ScanReport.publish(preview, patch.summary, true)
        assertTrue(records.startsWith(initial))
        assertTrue(records.endsWith("applied=1\n"))
        assertEquals(2, records.trim().lines().size)
        val original = PaintableChunk(native)
        val old = listOf(original)
        val result = checkNotNull(patch.assemble(old, pristine = false))
        assertEquals(2, result.size)
        assertSame(original, result.first())
        assertEquals(1, old.size)
        assertNull(patch.assemble(result, pristine = true))
        val engine = VertexPaintEngine()
        result.forEach { engine.upsertChunk(it.data) }
        fun hit(p: Vec3f) = checkNotNull(engine.raycast(Vec3f(p.x,1.3f,p.z), Vec3f(0f,-1f,0f)))
        assertEquals(.786f, hit(mouse).position.y, .006f)
        assertEquals(.793f, hit(box).position.y, .004f)
        assertEquals(.75f, hit(Vec3f.ZERO).position.y, .001f)
        val tile = result.last()
        val layout = FillTopology(tile.id, result)
        val mesh = tile.data
        val sector = BooleanArray(mesh.triangleCount)
        for (i in sector.indices) sector[i] = mesh.positions[mesh.indices[i*3]*3] > 0
        assertTrue(sector.any { it } && sector.any { !it })
        for (right in listOf(false, true)) {
            val index = sector.indices.first { sector[it] == right }
            assertTrue(layout.select(tile, SemanticCategory.OTHER, index, assembled = true))
            val selection = layout.selectedFaces()
            assertEquals(setOf(tile), selection.keys)
            val chosen = checkNotNull(selection[tile])
            assertTrue(chosen[index])
            assertFalse(sector.indices.any { chosen[it] && sector[it] != right })
            assertEquals(sector.count { it == right }, chosen.cardinality())
            val owner: Byte = if (right) 2 else 1
            assertTrue(layout.paint(PaintColor(.1f, .3f, .7f), owner) > 0)
            for (v in 0 until tile.vertexCount) {
                val expected = if (tile.getVertexPosition(v).x <= 0) 1 else if (right) 2 else 0
                assertEquals(expected, tile.getOwner(v).toInt())
            }
            assertTrue(original.exportSparseSnapshot().isEmpty())
        }
    }

    @Test fun partialOcclusionAndRepeatedPassesPreserveBothClosedComponents() {
        val frames = capture(hidden = true)
        val route = frames + frames.map { f -> f.copy(pose = f.pose.copy(ms = f.pose.ms + 6_000),
            pixels = FloatArray(f.pixels.size) { i -> f.pixels[i] + .0002f }) }
        val objects = find(route)
        assertEquals(2, objects.size)
        for (obj in objects) {
            assertTrue(obj.views.size >= 3)
            val mesh = obj.data
            assertTrue(mesh.positions.all { it.isFinite() })
            val edges = HashSet<Pair<Int,Int>>()
            for (k in mesh.indices.indices step 3) {
                for (j in 0..2) {
                    val a = mesh.indices[k+j]
                    val b = mesh.indices[k+(j+1)%3]
                    assertTrue(a != b && edges.add(a to b))
                }
            }
            assertTrue(edges.all { (a,b) -> b to a in edges })
        }
    }

    @Test fun rejectsEmptyDesktopWallLowAngleTransientAndInsufficientParallax() {
        val frames = capture()
        assertTrue(find(capture(occupied = false)).isEmpty())
        assertTrue(find(capture(sweep = true)).isEmpty())
        assertTrue(find(frames.take(3)).isEmpty())
        assertTrue(find(frames.map { it.copy(pose = it.pose.copy(eye = frames.first().pose.eye)) }).isEmpty())
        val low = Vec3f(0f, -.12f, -1f).normalized()
        val directions = frames.map { it.copy(pose = it.pose.copy(forward = low, up = low.cross(Vec3f.UP).cross(low).normalized())) }
        assertTrue(find(directions).isEmpty())
        val wall = frames.map { f ->
            val p = f.pose
            DepthFrame(p, FloatArray(DepthFrame.COUNT) { i ->
                val ray = lens.point(p, (i%160).toFloat(), (i/160).toFloat(), 1f) - p.eye
                (-.55f - p.eye.z) / ray.z
            })
        }
        assertTrue(find(wall).isEmpty())
    }

    @Test fun protectsPeopleOpeningsFloorAndPreviouslyCoveredObjects() {
        val frames = capture()
        val guard = TransientExclusion()
        guard.add(TransientExclusion.Box(Vec3f(-.23f,.7f,-.12f), Vec3f(-.04f,.9f,.12f)))
        val right = find(frames, guard).single()
        assertTrue(right.data.computeBounds().first.x > 0f)
        guard.add(TransientExclusion.Box(Vec3f(.03f,.7f,-.12f), Vec3f(.22f,.9f,.12f)))
        assertTrue(find(frames, guard).isEmpty())
        guard.add(null)
        assertTrue(find(frames, guard).isEmpty())
        val glass = desk(.81f, SemanticCategory.WINDOW)
        assertTrue(WalkObjects.discover(frames, lens, listOf(glass), TransientExclusion()).isEmpty())
        val native = listOf(desk())
        val above = WalkReview()
        assertNull(WalkObjects.prepare(native, listOf(desk(.83f)), emptyList(), frames, TransientExclusion(), above))
        assertEquals(WalkReview.Reason.COVERED, above.reason)
        assertTrue(above.blocked > 0)
        val insufficient = WalkReview()
        assertNull(WalkObjects.prepare(native, native, emptyList(), frames.take(3), TransientExclusion(), insufficient))
        assertEquals(WalkReview.Reason.LOOK_DOWN, insufficient.reason)
        assertNull(WalkObjects.prepare(native, listOf(desk(label = SemanticCategory.FLOOR)), emptyList(),
            frames, TransientExclusion()))
    }

    @Test fun abortNeverPublishesPartialPreview() {
        val frames = capture()
        val room = listOf(desk())
        var calls = 0
        val stopReason = WalkReview()
        val cancelled = WalkObjects.prepare(room, room, emptyList(), frames, TransientExclusion(), stopReason) { ++calls > 3 }
        assertNull(cancelled)
        assertEquals(WalkReview.Reason.STOPPED, stopReason.reason)
        assertTrue(calls >= 4)
        var stop = 0
        assertTrue(WalkObjects.discover(frames, lens, emptyList(), TransientExclusion()) { ++stop > 15 }.isEmpty())
        assertEquals(2, find(frames).size)
    }
}
