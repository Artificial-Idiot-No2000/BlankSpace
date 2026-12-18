package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.scan.PcFragments
import org.junit.Assert.*
import org.junit.Test

class PcFragmentsTest {
    private fun example(
        add: List<Float>, faces: List<Int>, count: Int = 12, step: Float = .10f,
    ): PcFragments.Surface {
        val p = mutableListOf<Float>()
        val t = mutableListOf<Int>()
        for (y in 0..count) for (x in 0..count) {
            p.addAll(listOf(x*step, y*step, 0f))
            if (y < count && x < count) {
                val a = y*(count+1)+x
                val b = a+count+1
                t.addAll(listOf(a, a+1, b, b, a+1, b+1))
            }
        }
        val offset = p.size/3
        p.addAll(add)
        t.addAll(faces.map { if (it < 0) 0 else it+offset })
        return PcFragments.Surface(p.toFloatArray(),t.toIntArray())
    }
    private val tip = listOf(-.025f,0f,0f, 0f,-.025f,0f)
    private val one = listOf(-1,0,1)

    @Test fun cornerContactsAreNotContinuousAndKeepVertexOrderOfFaces() {
        val input = example(tip,one)
        val copy = input.indices.clone()
        val r = PcFragments.clean(input,289)
        assertEquals(288*3,r.indices.size)
        assertEquals(169*3,r.xyz.size)
        for (k in r.indices.indices) for (axis in 0..2)
            assertEquals(input.xyz[copy[k]*3+axis],r.xyz[r.indices[k]*3+axis],0f)
        assertArrayEquals(copy,input.indices)
    }
    @Test fun smallOpenTwoFacePatchIsDiscardedAsAUnit() {
        val mesh = example(tip+listOf(-.025f,-.025f,0f),one+listOf(1,0,2))
        assertEquals(288*3,PcFragments.clean(mesh,290).indices.size)
    }
    @Test fun reverseCoincidentPairDoesNotFormAClosedObject() {
        val mesh = example(tip,one+one.reversed())
        assertEquals(288*3,PcFragments.clean(mesh,290).indices.size)
    }
    @Test fun closedTinyTetrahedronRemains() {
        val mesh = example(tip+listOf(0f,0f,.025f),
            listOf(-1,0,1, 1,0,2, -1,1,2, 0,-1,2))
        assertSame(mesh,PcFragments.clean(mesh,292))
    }
    @Test fun areaAndExtentAreIndependentCaps() {
        for (coords in listOf(listOf(-.15f,0f,0f, 0f,-.005f,0f),
            listOf(-.081f,0f,0f,0f,-.081f,0f))) {
            val mesh = example(coords,one)
            assertSame(mesh,PcFragments.clean(mesh,289))
        }
    }
    @Test fun connectedSliverAndNonManifoldSupportRemain() {
        val mesh = example(tip,one)
        val attached = PcFragments.Surface(mesh.xyz,mesh.indices+intArrayOf(0,1,169,169,1,14))
        assertSame(attached,PcFragments.clean(attached,291))
    }
    @Test fun tooMuchAreaOrTooFewSurvivorsReturnsOriginal() {
        val small = example(tip,one,step=.008f)
        assertSame(small,PcFragments.clean(small,289))
        val full = example(tip,one)
        assertSame(full,PcFragments.clean(full,577))
        val tiny = example(tip,one,count=4)
        assertSame(tiny,PcFragments.clean(tiny,33))
    }
    @Test fun noDataAndContinuousFacesPassThrough() {
        for (mesh in listOf(example(emptyList(),emptyList()),
            PcFragments.Surface(floatArrayOf(),intArrayOf())))
            assertSame(mesh,PcFragments.clean(mesh,mesh.indices.size/3))
    }
}
