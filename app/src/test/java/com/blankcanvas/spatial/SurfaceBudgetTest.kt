package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.scan.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

/** Synthetic tests. All geometry in metres. */
class SurfaceBudgetTest {
    private val step = .024f

    private fun panel(width: Int, height: Int, hole: Boolean = false, fold: Boolean = false): SpatialMeshChunkData {
        val vertices = ArrayList<Float>()
        val triangles = ArrayList<Int>()
        val ids = IntArray(width * height) { -1 }
        fun at(x: Int, y: Int): Int {
            val key = x + y*width
            if (ids[key] < 0) {
                ids[key] = vertices.size/3
                vertices.add(x*step)
                vertices.add(y*step)
                vertices.add(if (fold) abs(x-width/2)*step else 0f)
            }
            return ids[key]
        }
        for (y in 0 until height-1) for (x in 0 until width-1) {
            if (hole && x in 6..9 && y in 5..8) continue
            val a = at(x,y); val b = at(x+1,y); val c = at(x,y+1); val d = at(x+1,y+1)
            triangles.addAll(listOf(a,b,d,a,d,c))
        }
        val p = vertices.toFloatArray()
        val t = triangles.toIntArray()
        return SpatialMeshChunkData("panel", "test", p, RealMeshSource.computeSmoothNormals(p,t),
            t, Array(p.size/3) { SemanticCategory.OTHER }, SemanticCategory.OTHER, sourceGroupId = "fixture")
    }

    private fun SpatialMeshChunkData.point(i: Int) =
        Vec3f(positions[3*i], positions[3*i+1], positions[3*i+2])
    private fun SpatialMeshChunkData.key(i: Int) =
        (positions[3*i]/step).roundToInt() + 1000*(positions[3*i+1]/step).roundToInt()
    private fun SpatialMeshChunkData.edge(i: Int, j: Int): Pair<Int,Int> {
        val a = key(i)
        val b = key(j)
        return min(a,b) to max(a,b)
    }

    private fun boundary(m: SpatialMeshChunkData, characteristic: Int): Set<Pair<Int,Int>> {
        val edges = HashMap<Pair<Int,Int>,Int>()
        val used = HashSet<Int>()
        for (k in m.indices.indices step 3) {
            val a = m.point(m.indices[k]); val b = m.point(m.indices[k+1]); val c = m.point(m.indices[k+2])
            assertTrue((b-a).cross(c-a).z > 0f)
            for (i in 0..2) {
                val start = m.indices[k+i]
                val end = m.indices[k+(i+1)%3]
                used.add(start)
                val e = m.edge(start,end)
                edges[e] = 1 + (edges[e] ?: 0)
                assertTrue(m.point(start).distanceSquaredTo(m.point(end)) <= 6.251f*step*step)
            }
        }
        assertEquals(m.vertexCount, used.size)
        assertEquals(characteristic, m.vertexCount-edges.size+m.triangleCount)
        assertTrue(edges.values.all { it == 1 || it == 2 })
        return edges.filterValues { it == 1 }.keys
    }

    private fun lines(m: SpatialMeshChunkData): Set<Pair<Int,Int>> {
        assertTrue(m.hasExtractedContours)
        val e = m.contourEdges
        assertEquals(0, e.size%2)
        return (e.indices step 2).map { m.edge(e[it],e[it+1]) }.toSet()
    }

    @Test fun reductionKeepsOuterAndInnerBoundariesAndWinding() {
        val input = panel(18,15,hole = true)
        val p = input.positions.copyOf()
        val t = input.indices.copyOf()
        val cap = 208
        val out = checkNotNull(SurfaceBudget.fit(input,step,cap))
        assertEquals(cap, out.vertexCount)
        assertEquals(input.triangleCount - 2*(input.vertexCount-cap), out.triangleCount)
        assertTrue(out.triangleCount <= 2*cap)
        val edges = boundary(input,0)
        assertEquals(edges, boundary(out,0))
        assertEquals(edges, lines(out))
        val source = (0 until input.vertexCount).map { input.point(it) }.toSet()
        assertEquals(input.sourceGroupId, out.sourceGroupId)
        for (i in 0 until out.vertexCount) {
            assertTrue(out.point(i) in source)
            assertEquals(1f, out.normals[i*3+2], .00001f)
        }
        assertArrayEquals(p, input.positions, 0f)
        assertArrayEquals(t, input.indices)
        assertArrayEquals(out.indices, checkNotNull(SurfaceBudget.fit(input,step,cap)).indices)
    }

    @Test fun rightAngleCreaseSurvivesAndIsTracedAfterCompaction() {
        val input = panel(21,18,fold = true)
        val out = checkNotNull(SurfaceBudget.fit(input, step, 325))
        assertEquals(boundary(input,1),boundary(out,1))
        val crease = (0 until 17).map { 10+1000*it to 10+1000*(it+1) }
        assertTrue(lines(out).containsAll(crease))
    }

    @Test fun boundaryOnlyStripCannotFitByCuttingOffAnEnd() {
        val strip = panel(22,2)
        assertNull(SurfaceBudget.fit(strip, step, 30))
        assertNull(SurfaceBudget.fit(strip, step, 9))
        assertNull(SurfaceBudget.fit(strip, Float.NaN, 30))
        val unchanged = checkNotNull(SurfaceBudget.fit(strip, step, 44))
        assertSame(strip.positions, unchanged.positions)
        assertEquals(boundary(strip,1), lines(unchanged))
        assertSame(unchanged, SurfaceBudget.fit(unchanged,step,44))
    }

    @Test fun categoriesAndCancellationCannotLeakPartialEdits() {
        val mesh = panel(12,12)
        val indices = mesh.indices.copyOf()
        val cancel = IllegalStateException("cancelled")
        try {
            SurfaceBudget.fit(mesh, step, 120) { throw cancel }
            fail("must propagate cancellation")
        } catch (ex: IllegalStateException) { assertSame(cancel, ex) }
        mesh.vertexSemantics[4] = SemanticCategory.WALL
        assertNull(SurfaceBudget.fit(mesh, step, 120))
        assertArrayEquals(indices, mesh.indices)
    }

    @Test fun twoBrickOverflowsKeepRoomBudgetWithoutDroppingTheFarEnd() {
        // A long, synthetic wall crosses a brick seam on the second grid.
        val frames = List(46) { i ->
            val pose = DepthPose(100L*i, Vec3f(.4f*i,1f,0f), Vec3f(0f,0f,-1f), Vec3f(0f,1f,0f))
            DepthFrame(pose, FloatArray(DepthFrame.COUNT) { 3.57f })
        }
        val result = WalkVolume.build(frames, DepthLens(), emptyList(), TransientExclusion())
        val m = checkNotNull(result.patch)
        assertTrue(result.gridMm in 24..50)
        assertTrue(m.vertexCount <= 61000 && m.triangleCount <= 122000)
        assertTrue(m.hasExtractedContours && m.contourEdges.isNotEmpty())
        val xs = (0 until m.vertexCount).map { m.positions[3*it] }
        assertTrue(xs.min() < -4f && xs.max() > 21f)
        for (v in 0 until m.vertexCount) assertEquals(-3.57f,m.positions[3*v+2],.002f)
    }
}
