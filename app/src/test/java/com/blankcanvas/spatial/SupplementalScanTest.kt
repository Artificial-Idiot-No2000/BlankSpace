package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import org.junit.Assert.*
import org.junit.Test

class SupplementalScanTest {
    private fun chunk(id:String,vararg xyz:Float):SpatialMeshChunkData {
        val category=SemanticCategory.TABLE
        return SpatialMeshChunkData(id,id,xyz,FloatArray(xyz.size){ if(it%3==1) 1f else 0f },
            IntArray(xyz.size/3){it},Array(xyz.size/3){category},category)
    }
    @Test fun supplementalMeshKeepsKnownPlaneAddressesAndOnlyNewSurfaces() {
        val old=chunk("plane1",0f,0f,0f,1f,0f,0f,0f,0f,1f)
        val original=old.positions.copyOf()
        val planes=listOf(PinnedPlane(old))
        val copy=chunk("duplicate",.1f,.002f,.1f,.35f,.002f,.1f,.1f,.002f,.35f)
        val new=chunk("new",.9f,0f,.9f,1f,0f,.9f,.9f,0f,1f)
        assertNull(PinnedPlane.trim(copy,planes))
        assertSame(new,PinnedPlane.trim(new,planes))
        val mixed=chunk("mixed",*(copy.positions+new.positions))
        val kept=PinnedPlane.trim(mixed,planes)!!
        assertEquals(1,kept.triangleCount)
        assertEquals(3,kept.vertexCount)
        assertArrayEquals(new.positions,kept.positions,0f)
        assertArrayEquals(original,old.positions,0f)
        val leg=chunk("leg",.1f,0f,.1f,.2f,0f,.1f,.2f,-.5f,.1f)
        assertSame(leg,PinnedPlane.trim(leg,planes))
        assertSame(copy,PinnedPlane.trim(copy,emptyList()))
    }
}
