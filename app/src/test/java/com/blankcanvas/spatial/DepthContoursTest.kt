package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.PaintableChunk
import com.blankcanvas.spatial.core.scan.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

/** Analytic depth fixtures. Count original mesh edges before seam splitting
 * and check the indexed line batch after paint preparation. */
class DepthContoursTest {
    private fun key(a: Int, b: Int) = (minOf(a,b).toLong() shl 32) or maxOf(a,b).toLong()

    private fun checkLines(m: SpatialMeshChunkData): Set<Long> {
        assertTrue(m.hasExtractedContours)
        val lines = m.contourEdges
        assertTrue(lines.isNotEmpty() && lines.size % 2 == 0)
        val all = HashSet<Long>()
        for (i in m.indices.indices) {
            all.add(key(m.indices[i], m.indices[if (i%3 == 2) i-2 else i+1]))
        }
        val seen = HashSet<Long>()
        for (i in lines.indices step 2) {
            val k = key(lines[i], lines[i+1])
            assertTrue(k in all && seen.add(k))
        }
        return seen
    }

    @Test fun shortFoldAndLargeOpeningSurviveButPinholeAndSpikeDoNot() {
        val step = .024f
        val p = FloatArray(21*21*3)
        fun v(x: Int, y: Int) = x + 21*y
        for (x in 0..20) for (y in 0..20) {
            val k = 3*v(x,y)
            p[k] = minOf(x,10)*step + if (x == 15 && y == 14) step else 0f
            p[k+1] = y*step
            p[k+2] = minOf(0,10-x)*step
        }
        val parts = DepthIslands(p, p.size/3, step)
        for (x in 0 until 20) for (y in 0 until 20) {
            if (x in 3..6 && y in 3..6 || x == 16 && y == 7) continue
            parts.quad(v(x,y),v(x+1,y),v(x+1,y+1),v(x,y+1))
        }
        val m = checkNotNull(parts.compact(1000,false))
        val lines = checkLines(m)
        // The hole removed unused vertices, so check the final coordinates.
        val ridge = (m.contourEdges.indices step 2).count { k ->
            fun onCorner(i: Int) = m.positions[3*i] == 10*step && m.positions[3*i+2] == 0f
            onCorner(m.contourEdges[k]) && onCorner(m.contourEdges[k+1])
        }
        assertEquals(20, ridge)
        assertEquals(80 + 16 + 20, lines.size)
        val joined = WalkJoin(m,24).merge(emptyList()).single()
        assertSame(m.contourEdges, joined.contourEdges)
        assertSame(m.indices, joined.indices)
        val batch = RoomMeshData.offset(listOf(PaintableChunk(joined)),true,.002f)
        assertArrayEquals(m.contourEdges,batch.indices)
    }

    @Test fun pcJoinRemapsOnlySupportedNativeLinesAndTracesTheFinalPatch() {
        // Both endpoints of 0-1 survive, but its only face is replaced.
        val p = floatArrayOf(0f,0f,0f, .08f,0f,0f, 0f,.08f,0f,
            -.3f,0f,0f, -.3f,.3f,0f, .31f,.31f,0f, .31f,0f,0f)
        val t = intArrayOf(0,1,2, 0,4,3, 1,6,5)
        val tag = SemanticCategory.WALL
        val original = SpatialMeshChunkData("real_tile","wall",p,RealMeshSource.computeSmoothNormals(p,t),
            t,Array(7){tag},tag,intArrayOf(0,1, 1,5, 3,4, 1,2),true,"sdk_group")
        val q = FloatArray(25*3)
        for (v in 0..24) {
            q[3*v] = v%5*.02f
            q[3*v+1] = v/5*.02f
        }
        val parts = DepthIslands(q,25,.02f)
        for (i in 0..19) if (i%5 != 4) parts.quad(i,i+1,i+6,i+5)
        val surface = checkNotNull(parts.compact(25,false,buildContours=false))
        assertFalse(surface.hasExtractedContours)
        val join = WalkJoin(surface,20)
        val (old,patch) = join.merge(listOf(original))
        assertEquals(1,join.replaced)
        assertEquals(original.id,old.id)
        assertEquals(original.sourceGroupId,old.sourceGroupId)
        assertEquals(setOf(key(3,5),key(2,1)),checkLines(old))
        assertEquals(16,checkLines(patch).size)
        assertTrue(patch.vertexSemantics.any { it == tag })
        assertTrue(surface.vertexSemantics.all { it == SemanticCategory.OTHER })
        assertArrayEquals(intArrayOf(0,1, 1,5, 3,4, 1,2),original.contourEdges)
        assertSame(surface.positions,patch.positions)
        assertSame(surface.indices,patch.indices)
    }

    @Test fun depthPairKeepsTheRimAcrossDifferentPixelPitches() {
        for (z in listOf(.65f,2.5f)) {
            val f = DepthFrame(MeasuredRoom.camera,FloatArray(DepthFrame.COUNT) { z })
            val m = DepthSurface.build(f,DepthLens()).patch(CrossViewDepth.ID)
            assertEquals(2*(DepthFrame.W-3 + DepthFrame.H-3),checkLines(m).size)
        }
    }

    @Test fun walkingReconstructionPublishesLinesToTheBakedRoom() {
        val r = DepthDetail.reconstruct(MeasuredRoom.native,MeasuredRoom.views(7,noise=.002f),
            true,emptyList(),DetailMode.WALK)
        val m = checkNotNull(r.patch)
        assertSame(m,r.room.last())
        assertSame(m,r.volume.patch)
        val lines = checkLines(m)
        assertTrue(lines.size > 50 && lines.size < m.triangleCount/3)
        assertTrue(m.contourEdges.any { abs(m.positions[it*3+2] + MeasuredRoom.RANGE) < .03f })
        val prepared = PaintableChunk(m)
        assertArrayEquals(m.contourEdges,RoomMeshData.offset(listOf(prepared),true,.002f).indices)
    }

    @Test fun automaticFiveMillimetreObjectsHaveOnlyMeasuredTopRimsThroughCommit() {
        fun item(x: Float): SpatialMeshChunkData {
            val center = Vec3f(x,0f,0f)
            val points = buildList {
                for (i in -20..20) for (j in -20..20) {
                    val h = if (abs(i) <= 8 && abs(j) <= 6) .035f else 0f
                    add(center + Vec3f(i*.005f,h,j*.005f))
                }
            }
            val views = List(5) { i ->
                val pose = DepthPose(i*180L,center+Vec3f((i-2)*.06f,.5f,0f),
                    Vec3f(0f,-1f,0f),Vec3f(0f,0f,-1f))
                WalkObjects.View(pose,WalkObjects.Plane(0f,0f,0f),points)
            }
            return checkNotNull(WalkObjectsMesh.build(center,views,TransientExclusion()) { false }).data
        }
        val items = listOf(item(-.12f),item(.12f))
        for (m in items) assertEquals(2*(17+13),checkLines(m).size)
        val both = WalkObjectsMesh.combine(items)
        assertEquals(120,checkLines(both).size)
        assertTrue(both.contourEdges.all { it%2 == 0 && both.positions[it*3+1] > .03f })
        val r = ScanResult(listOf(both),patch=both,mode=DetailMode.ITEM,
            volume=VolumeResult(patch=both,components=2,gridMm=5))
        val patch = checkNotNull(ScanSession.prepare(r,emptySet()))
        val saved = checkNotNull(patch.assemble(emptyList(),true)).single()
        assertArrayEquals(both.contourEdges,patch.chunk.data.contourEdges)
        assertArrayEquals(both.contourEdges,saved.data.contourEdges)
        assertTrue(saved.pristine)
    }
}
