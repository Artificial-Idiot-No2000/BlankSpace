package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.ScanPreviewIndex
import com.blankcanvas.spatial.core.mesh.SemanticCategory
import com.blankcanvas.spatial.core.mesh.SpatialMeshChunkData
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class ScanPreviewTest {
    private fun part(id: String, x: Float, count: Int = 1, edge: Boolean = false) = SpatialMeshChunkData(
        id, id, floatArrayOf(x,0f,-2f, x+1,0f,-2f, x,1f,-2f),
        FloatArray(9) { if (it%3 == 2) 1f else 0f }, IntArray(count*3) { it%3 },
        Array(3) { SemanticCategory.WALL }, SemanticCategory.WALL,
        if (edge) intArrayOf(0,1) else intArrayOf(),
    )

    @Test fun updatesCrossingPageEdgesNeverLeaveGhostTriangles() {
        val scan = ScanPreviewIndex(2)
        val xyz = FloatArray(18)
        val rgba = ByteArray(24)
        scan.put(part("a", 1f))
        scan.put(part("b", 2f, 2))
        scan.put(part("c", 3f))
        assertEquals(2,scan.pageCount)
        scan.write(0,xyz,rgba)
        assertEquals(1f,xyz[0],0f)
        assertEquals(2f,xyz[9],0f)
        assertTrue((rgba[2].toInt() and 255) > 150)
        scan.uploaded(0)
        scan.write(1,xyz,rgba)
        assertEquals(2f,xyz[0],0f)
        assertEquals(3f,xyz[9],0f)
        scan.uploaded(1)
        assertNull(scan.pending)
        scan.put(part("b", 4f))
        assertEquals(0,scan.pending)
        scan.write(0,xyz,rgba)
        assertEquals(4f,xyz[9],0f)
        scan.uploaded(0)
        assertEquals(1,scan.pending)
        scan.write(1,xyz,rgba)
        assertEquals(3f,xyz[0],0f)
        assertTrue(xyz.drop(9).all { it == 0f })
        assertTrue(rgba.drop(12).all { it == 0.toByte() })
        scan.uploaded(1)
        scan.remove("c")
        assertEquals(1,scan.pageCount)
        assertEquals(1,scan.pending)
        scan.uploaded(1)
        scan.remove("missing")
        assertNull(scan.pending)
        scan.clear()
        assertEquals(0,scan.triangles)
        assertNull(scan.pending)
    }

    @Test fun contourCanBeSplitBetweenTwoPages() {
        val scan = ScanPreviewIndex(2)
        val xyz = FloatArray(18)
        val rgba = ByteArray(24)
        val source = part("panel", 1f, edge = true)
        val before = source.positions.clone()
        scan.put(source)
        assertEquals(3, scan.triangles)
        scan.write(0,xyz,rgba)
        val first = xyz.copyOfRange(9,18)
        assertTrue((rgba[13].toInt() and 255) > (rgba[1].toInt() and 255))
        scan.write(1,xyz,rgba)
        assertArrayEquals(first.copyOfRange(0,3),xyz.copyOfRange(0,3),0f)
        assertArrayEquals(first.copyOfRange(6,9),xyz.copyOfRange(3,6),0f)
        assertTrue(first[1] != first[7])
        assertArrayEquals(before,source.positions,0f)
    }

    @Test fun busyTrackerCannotStarveLaterPages() {
        val scan = ScanPreviewIndex(1)
        scan.put(part("first",1f))
        scan.put(part("second",2f))
        scan.put(part("third",3f))
        scan.uploaded(0)
        repeat(90) { scan.put(part("first",it.toFloat())) }
        assertEquals(1, scan.pending)
        scan.uploaded(1)
        assertEquals(2, scan.pending)
        scan.uploaded(2)
        assertEquals(0, scan.pending)
        scan.uploaded(0)
        scan.put(part("bad",1f).also { it.indices[2] = -1 })
        val xyz = FloatArray(9){ 25f }
        scan.write(3, xyz, ByteArray(12))
        assertTrue(xyz.all { it == 0f })
    }

    @Test fun randomizedReplacementsAndRemovalsAgreeWithFullSnapshot() {
        val scan = ScanPreviewIndex(11)
        val rendered = mutableMapOf<Int, FloatArray>()
        val expected = linkedMapOf<String, List<Float>>()
        val rng = Random(132)
        val xyz = FloatArray(99)
        val colors = ByteArray(132)
        fun flushOne() {
            val page = scan.pending ?: return
            if (page >= scan.pageCount) rendered.remove(page)
            else {
                scan.write(page, xyz, colors)
                rendered[page] = FloatArray(11) { xyz[it*9] }
            }
            scan.uploaded(page)
        }
        repeat(700) { i ->
            val id = "wall${rng.nextInt(36)}"
            if (rng.nextInt(4)==0) {
                scan.remove(id)
                expected.remove(id)
            } else {
                val n = rng.nextInt(1,17)
                val x = i+1f
                expected[id] = List(n) { x }
                scan.put(part(id,x,n))
            }
            flushOne()
            if (i%25 == 24) {
                while (scan.pending != null) flushOne()
                val values = expected.values.flatten()
                assertEquals(values.size, scan.triangles)
                assertEquals(scan.pageCount, rendered.size)
                val all = rendered.toSortedMap().values.flatMap { it.toList() }
                assertEquals(values, all.take(values.size))
                assertTrue(all.drop(values.size).all { it == 0f })
            }
        }
    }
}
