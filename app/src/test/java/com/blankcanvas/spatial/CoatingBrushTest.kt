package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.*
import org.junit.Assert.*
import org.junit.Test

class CoatingBrushTest {
    private val normal=Vec3f(0f,0f,1f)
    private val tint=PaintColor(.12f,.53f,.98f)
    private fun tip(x: Float, y: Float, air: Boolean=false) =
        Contact(Vec3f(x,y,-.2f),normal,SemanticCategory.TABLE,"table",air)

    @Test fun materialIsBakedInRoomSpaceWithoutRecolouringEarlierFaces() {
        val mesh=InkMesh()
        val state=ToolOptions(coat=SurfaceFinish.OAK,opacity=.63f,layer=1)
        val pos=tip(0f,0f)
        mesh.segment(null,pos,state,.03f,tint,0f,8)
        val first=mesh.faces.toList()
        mesh.segment(pos,tip(0f,.014f),state.copy(coat=SurfaceFinish.STONE),.03f,tint,.014f,8)
        assertEquals(first, mesh.faces.take(first.size))
        assertTrue(first.map { it.color.toArgbInt() }.distinct().size > 1)
        for(f in first) {
            val p=(f.a+f.b+f.c)*(1f/3f)
            val expected=SurfaceFinish.OAK.sample(p.x,p.y,p.z,0f,0f,1f,tint)
            assertEquals(expected.copy(a=.63f),f.color)
            assertEquals(state.attributes(false,SemanticCategory.TABLE,8),f.style)
        }
        val backup=SurfacePaintBuffer(1024)
        assertEquals(mesh.faces.size,backup.append(mesh))
        val snapshot=backup.exportActiveSnapshot()
        val loaded=SurfacePaintBuffer(1024)
        loaded.restoreActiveSnapshot(snapshot)
        assertArrayEquals(snapshot.triangleArgb,loaded.exportActiveSnapshot().triangleArgb)
        assertArrayEquals(snapshot.triangleCoords,loaded.exportActiveSnapshot().triangleCoords,0f)
    }

    @Test fun presetsReadOldRecordsAndPersistAllMaterialBrushes() {
        val baseline=BrushPreset(BrushType.PRECISION,.02f,tint.toArgbInt(),.8f,1f,.2f,InkFinish.INK)
        assertEquals(10,baseline.encoded().split('|').size)
        assertEquals(baseline,BrushPreset.parse(baseline.encoded()))
        for (value in SurfaceFinish.entries) {
            val selected=baseline.copy(coat=value)
            assertEquals(selected,BrushPreset.parse(selected.encoded()))
        }
    }

    @Test fun otherEffectsRemainIndependentOfTheMaterialBrush() {
        val state=ToolOptions(coat=SurfaceFinish.BRASS)
        assertTrue(state.materialBrush)
        assertFalse(state.copy(gradient=0xFF888888.toInt()).materialBrush)
        for (f in InkFinish.entries.drop(1)) assertFalse(state.copy(finish=f).materialBrush)
        val mesh=InkMesh()
        mesh.segment(tip(0f,0f,true),tip(0f,.04f,true),state,.015f,tint,.04f,25)
        assertTrue(mesh.faces.size>15)
        assertTrue(mesh.faces.all { it.color.r in 0f..1f && it.color.g in 0f..1f && it.color.b in 0f..1f })
        assertTrue(mesh.faces.map { it.color.toArgbInt() }.distinct().size>3)
    }
}
