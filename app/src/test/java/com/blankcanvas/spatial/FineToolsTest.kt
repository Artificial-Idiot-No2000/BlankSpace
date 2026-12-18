package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class FineToolsTest {
    private val ink=SurfacePaintBuffer(9000)
    private val n=Vec3f(0f,0f,1f)
    private fun v(x:Float,y:Float)=Vec3f(x,y,0f)
    private val tip=Contact(Vec3f.ZERO,n,SemanticCategory.WALL,"room")
    private fun frame(close:Boolean) {
        val mesh=InkMesh()
        val ring=InkPaths.outline(CanvasTool.BOX,tip.copy(pos=v(-.21f,-.13f)),v(.20f,.17f),.014f)
        for(i in 1 until ring.size-(if(close) 0 else 1))
            mesh.strip(ring[i-1],ring[i],n,.013f,PaintColor.WHITE,0)
        ink.append(mesh)
    }

    @Test fun closedFillStopsAtVisibleInkAndAnOpenBorderCannotFloodTheRoom() {
        fun fill()=InkBucket.fill(ink,tip,ToolOptions(layer=1),PaintColor.WHITE,15) { tip.copy(pos=it) }
        assertNull(fill())
        frame(false)
        assertNull(fill())
        ink.clearAll()
        frame(true)
        val initial=ink.activeTriangleCount
        val filled=checkNotNull(fill())
        assertTrue(filled.faces.size in 5..600)
        assertTrue(filled.faces.all { abs(it.a.x)<.21f && abs(it.a.y)<.17f && it.style and 3==1 })
        assertEquals(initial,ink.activeTriangleCount)
        ink.setVisibleLayers(6)
        assertNull(fill())
    }

    @Test fun planeTransferIsAtomicAndTurnsIntoTheDestinationNormal() {
        frame(true)
        val box=InkRegion.between(tip.copy(pos=v(-.3f,-.3f)),v(.3f,.3f),.01f)
        val set=ink.selectedTriangles(box,0)
        val target=Contact(Vec3f(1f,0f,0f),Vec3f(-1f,0f,0f),SemanticCategory.TABLE,"two")
        val move=InkPlacement.between(box,Vec3f.ZERO,0f,1f,tip,target)
        val before=ink.exportActiveSnapshot()
        assertEquals(-1,ink.placeSelection(set,move,false,22) { if(it.y>.02f) null else target.copy(pos=it) })
        assertArrayEquals(before.triangleCoords,ink.exportActiveSnapshot().triangleCoords,0f)
        assertEquals(set.cardinality(),ink.placeSelection(set,move,false,22){target.copy(pos=it)})
        val transferred=ink.exportActiveSnapshot()
        assertTrue(transferred.triangleCoords.asList().chunked(3).all { abs(it[0]-.997f)<.0001f })
        assertTrue(transferred.attributes.all { (it ushr 5) and 15 == SemanticCategory.TABLE.hudGroup.ordinal })
        val snapshot=ink.exportActiveSnapshot()
        val preview=InkMesh()
        ink.ghost(set,move,preview)
        assertTrue(preview.faces.all { it.color.a<.6f })
        assertArrayEquals(snapshot.triangleCoords,ink.exportActiveSnapshot().triangleCoords,0f)
    }

    @Test fun concaveLassoExcludesTheNotchAndRecoloursOnlyPinnedTriangles() {
        val p=InkRegion.lasso(tip,listOf(v(0f,0f),v(1f,0f),v(1f,.3f),v(.4f,.3f),v(.4f,1f),v(0f,1f)))!!
        assertFalse(p.contains(v(.85f,.7f)))
        assertTrue(p.contains(v(.22f,.67f)))
        val m=InkMesh()
        for(x in listOf(.22f,.85f)) m.disc(v(x,.7f),n,.02f,PaintColor.WHITE.copy(a=.5f),0)
        ink.append(m)
        val selected=ink.selectedTriangles(p,0)
        assertEquals(ink.activeTriangleCount/2,ink.tint(selected,0,PaintColor(1f,0f,0f)))
        val result=ink.exportActiveSnapshot().triangleArgb
        assertEquals(2,result.distinct().size)
        assertTrue(result.all { it ushr 24 in 127..128 })
    }

    @Test fun reorderingMovesContentAndMergePreservesContentInHistory() {
        frame(true)
        val first=ink.captureHistory()
        ink.reassignLayers(0,1,false)
        assertEquals(0,ink.layerSize(0))
        val swapped=ink.captureHistory()
        frame(true)
        ink.reassignLayers(1,0,true)
        assertEquals(0,ink.layerSize(1))
        val merged=ink.layerSize(0)
        assertEquals(first.asSnapshot().triangleArgb.size*2,merged)
        assertTrue(first.asSnapshot().attributes.all { it and 3==0 })
        assertTrue(swapped.asSnapshot().attributes.all { it and 3==1 })
    }

    @Test fun curvedAndCircularPathsShareExactEndsWithEitherBendAndSnapToReference() {
        val end=v(.5f,.3f)
        for(tool in listOf(CanvasTool.CURVE,CanvasTool.ARC)) for(bend in listOf(.68f,-.55f)) {
            val path=InkPaths.outline(tool,tip,end,.015f,bend)
            assertTrue(path.first().lengthSquared()<1e-8f)
            assertTrue(path.last().distanceSquaredTo(end)<1e-8f)
            assertTrue(abs((path[path.lastIndex/2]-end*.5f).length()-abs(bend)*end.length())<.003f)
        }
        val ref=v(.3f,.6f)
        assertEquals(0f,InkPaths.snap(tip,end,SnapAngle.NORMAL,ref).dot(ref),1e-6f)
        assertTrue(InkPaths.snap(tip,end,SnapAngle.PARALLEL,ref).cross(ref).length()<1e-5f)
        val snap=InkPaths.snap(tip,end,SnapAngle.ANGLE,null)
        assertEquals(PI/6,atan2(snap.y,snap.x).toDouble(),1e-6)
    }

    @Test fun gradientRunsFromSelectedInkToTheSavedEndpoint() {
        val c=0xff21e9ff.toInt()
        val opt=ToolOptions(gradient=c,transition=.21f)
        val mesh=InkMesh()
        mesh.segment(null,tip,opt,.02f,PaintColor.WHITE,0f,1)
        mesh.segment(null,tip,opt,.02f,PaintColor.WHITE,.3f,1)
        assertEquals(PaintColor.WHITE.toArgbInt(),mesh.faces.first().color.toArgbInt())
        val expected=PaintColor.fromArgb(c)
        assertEquals(expected.b,mesh.faces.last().color.b,.001f)
        assertEquals(expected.r,mesh.faces.last().color.r,.001f)
        val p=BrushPreset(BrushType.PRECISION,.015f,-1,.5f,1f,.4f,InkFinish.INK,gradient=c,transition=.28f)
        assertEquals(p,BrushPreset.parse(p.encoded()))
    }
}
