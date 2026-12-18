package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.*
import org.junit.Assert.*
import org.junit.Test

class SurfaceFinishTest {
    private val tint=PaintColor(.23f,.42f,.84f)
    private fun tile()=PaintableChunk(SpatialMeshChunkData("tile", "desk",
        floatArrayOf(0f,0f,0f, 0f,0f,.4f, .4f,0f,0f, .4f,0f,.4f),
        FloatArray(12){if(it%3==1) 1f else 0f}, intArrayOf(0,1,2,1,3,2),
        Array(4){SemanticCategory.TABLE}, SemanticCategory.TABLE))
    @Test fun partDoesNotPaintUnselectedVertices() {
        val mesh=tile()
        val targets=intArrayOf(0,1,2)
        for (finish in SurfaceFinish.entries) {
            mesh.resetToWhite()
            assertEquals(3,mesh.paintIndices(targets,tint,PaintOwner.PLAYER,finish))
            assertEquals(0,mesh.paintIndices(targets,tint,PaintOwner.PLAYER,finish))
            assertEquals(PaintOwner.UNPAINTED,mesh.getOwner(3))
            val original=mesh.exportSparseSnapshot()
            val loaded=tile()
            loaded.applySparseSnapshot(original)
            for(v in 0..3) assertEquals(mesh.getVertexColorArgb(v),loaded.getVertexColorArgb(v))
            assertEquals(3,loaded.paintIndices(targets,PaintColor.WHITE,PaintOwner.UNPAINTED,finish))
            assertTrue(loaded.exportSparseSnapshot().isEmpty())
        }
    }
    @Test fun spatialVariationIsStableAndBounded() {
        for(f in SurfaceFinish.entries) {
            val samples=(0..40).map {
                val v = f.sample(.05f*it,.4f,.2f,0f,1f,0f,tint)
                assertTrue(v.r in 0f..1f && v.g in 0f..1f && v.b in 0f..1f && v.a==1f)
                v.toArgbInt()
            }
            if (f==SurfaceFinish.FLAT) assertEquals(setOf(tint.toArgbInt()),samples.toSet())
            if (f!=SurfaceFinish.FLAT && f!=SurfaceFinish.CHALK) assertTrue(samples.distinct().size>6)
        }
    }
}
