package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.gun.*
import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.*
import org.junit.Assert.*
import org.junit.Test

class SurfaceCueCapacityTest {
    @Test fun oneFullSharedBufferDoesNotMistakeTheIdleHandsPreviousInkForARefusal() {
        val board = ArtBoard(1,Vec3f.ZERO,Vec3f(0f,0f,1f))
        fun writer(b:SurfacePaintBuffer) = InkEditor(b,VertexPaintEngine(),{}, {_,_->}, {}).also {
            it.boardLookup = { board }
            it.set(ToolOptions(finish=InkFinish.GALAXY))
        }
        for (tool in listOf(HandTool.FINGER,HandTool.PEN)) {
            fun write(e:InkEditor,x:Float):HandBarrel {
                val p=Vec3f(x,0f,0f)
                val o=p+board.normal*tool.reach
                val d=board.normal*(-1f)
                val h=requireNotNull(board.intersect(o,d,tool.reach+NibContact.LIFT))
                e.sample(h,null,o,d,.005f,PaintColor.WHITE,false,BrushType.PRECISION)
                return HandBarrel(o-Vec3f.UP*BARREL_HEIGHT,d,Vec3f.UP,true,tool,contactPoint=h.pos)
            }
            val sizing=SurfacePaintBuffer(4096)
            write(writer(sizing),0f)
            assertTrue(sizing.activeTriangleCount>0)
            val b=SurfacePaintBuffer(sizing.activeTriangleCount)
            val a=writer(b)
            val other=a.parallelBrush().also { it.copyBrush(a) }
            val fa=PenFeedback()
            val fb=PenFeedback()
            fun sample(e:InkEditor, f:PenFeedback, x:Float):PenCue {
                val n=b.activeTriangleCount
                val before=b.capacityRefusals
                b.useOtherNib(e===other)
                val p=try { write(e,x) } finally { b.useOtherNib(false) }
                f.fingerSample(n,b.activeTriangleCount,b.capacityRefusals!=before,p)
                return f.update(true,e.dragging,tool.reach,tool.reach+NibContact.LIFT,.016f,
                    finger=tool==HandTool.FINGER, surfacePen=tool==HandTool.PEN)
            }
            assertEquals(PenCue.CONTACT,sample(a,fa,0f))
            assertNotEquals(PenCue.CONTACT,sample(other,fb,.04f))
            assertTrue(b.capacityBlocked)
            val fromOther=b.capacityRefusals
            assertTrue(fromOther>0)
            repeat(12) {
                assertEquals(PenCue.CONTACT,sample(a,fa,0f))
                assertEquals(fromOther,b.capacityRefusals)
                assertTrue(b.capacityBlocked)
            }
            // true -> true must still record this hand's own new refusal.
            assertNotEquals(PenCue.CONTACT,sample(a,fa,-.03f))
            assertTrue(b.capacityRefusals>fromOther)
        }
    }

    @Test fun directEraserRejectionsAndRepeatedFailedReservesAreObservedWithoutChangingCapacity() {
        val b=SurfacePaintBuffer(2)
        val category=SemanticCategory.WALL
        val normal=Vec3f(0f,0f,1f)
        val style=ToolOptions(layer=1).attributes(false,category,42)
        val a=Vec3f(-.01f,-.15f,-1f)
        val v=Vec3f(.01f,-.15f,-1f)
        val c=Vec3f(.01f,.15f,-1f)
        val d=Vec3f(-.01f,.15f,-1f)
        val mesh=InkMesh()
        mesh.faces.add(Facet(a,v,c,PaintColor.WHITE,style))
        mesh.faces.add(Facet(a,c,d,PaintColor.WHITE,style))
        assertEquals(2,b.append(mesh))
        assertEquals(0L,b.capacityRefusals)
        repeat(2) { assertFalse(b.reserve(1)) }
        assertEquals(2L,b.capacityRefusals)
        fun wall(x:Float)=Contact(Vec3f(x,0f,-1f),normal,category,"wall",false,0)
        assertEquals(0,b.eraseStroke(wall(-.12f),wall(.12f),.02f,1))
        assertTrue(b.capacityBlocked)
        val afterCut=b.capacityRefusals
        assertTrue(afterCut>2L)
        assertEquals(2,b.activeTriangleCount)
        assertEquals(2,b.eraseStroke(null,wall(0f),.25f,1))
        assertFalse(b.capacityBlocked)
        assertEquals(0,b.activeTriangleCount)
        assertTrue(b.reserve(2))
        assertEquals(afterCut,b.capacityRefusals)
    }
}
