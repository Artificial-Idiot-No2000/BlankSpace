package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.SemanticCategory
import com.blankcanvas.spatial.core.mesh.PaintColor
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.paint.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class EraserToolTest {
    @Test fun switchingSizesKeepsTheOriginalPenAndNeverInheritsAHugeBrush() {
        val sizes = EraserTool()
        assertEquals(.022f, sizes.enter(.12f), .00001f)
        assertEquals(.12f, sizes.leave(.012f), .00001f)
        assertEquals(.012f, sizes.enter(.004f), .00001f)
        assertEquals(.004f, sizes.leave(.09f), .00001f)
        sizes.restored()
        assertEquals(.022f, sizes.leave(.09f), .00001f)
    }

    @Test fun sizeLabelReportsTheFullContactRadiusWithoutClippingToThePenLimit() {
        assertEquals("7mm", EraserTool.label(.004f))
        assertEquals("3.6cm", EraserTool.label(.022f))
        assertEquals("19.8cm", EraserTool.label(.12f))
    }

    private val ink = SurfacePaintBuffer(4096)
    private val events = mutableListOf<String>()
    private val editor = InkEditor(ink, VertexPaintEngine(), {}, { title, _ -> events.add(title) }, {})
    private val category = SemanticCategory.WALL
    private val tip = Contact(Vec3f(0f,0f,-1f),Vec3f(0f,0f,1f),category,"wall")

    @Test fun guideStillShowsTheEraserFootprintWithOrdinaryPenGuidesOff() {
        editor.set(ToolOptions(guides=false))
        assertNull(editor.guide(tip,.022f,false))
        val ring = checkNotNull(editor.guide(tip,.022f,true))
        assertTrue(ring.faces.isNotEmpty())
        for (face in ring.faces) for (vertex in listOf(face.a,face.b,face.c)) {
            val r = sqrt(vertex.x*vertex.x + vertex.y*vertex.y)
            assertTrue(abs(r - EraserTool.radius(.022f)) < .003f)
        }
        assertNull(editor.guide(tip,.022f,false))
    }

    private fun mark(x:Float,layer:Int) {
        val mesh = InkMesh()
        val attr = ToolOptions(layer=layer).attributes(false,category,1)
        mesh.faces.add(Facet(Vec3f(x-.001f,-.001f,-1f), Vec3f(x+.001f,-.001f,-1f),
            Vec3f(x,.001f,-1f), PaintColor.WHITE, attr))
        ink.append(mesh)
    }

    private fun dab() {
        editor.sample(tip,null,Vec3f.ZERO,tip.pos,.022f,PaintColor.WHITE,true,BrushType.BOMB)
        editor.finish()
        ink.finishLayerErase()
    }

    @Test fun aSingleDabRespectsLayerAndRadiusAndRestoresExactly() {
        mark(.030f,0)
        mark(.044f,0)
        mark(.030f,1)
        val before=ink.captureHistory()
        dab()
        val after=ink.captureHistory()
        assertEquals(1,ink.layerSize(0))
        assertEquals(1,ink.layerSize(1))
        assertEquals(listOf("橡皮擦除"),events)
        dab()
        assertEquals(1,events.size)
        ink.restoreActiveSnapshot(before.asSnapshot())
        assertEquals(3,ink.activeTriangleCount)
        ink.restoreActiveSnapshot(after.asSnapshot())
        assertEquals(2,ink.activeTriangleCount)
    }

    @Test fun aHiddenOrLockedLayerDoesNotTriggerAnEdit() {
        mark(0f,0)
        editor.set(ToolOptions(locked=1))
        dab()
        editor.set(ToolOptions(visible=6))
        dab()
        assertEquals(1,ink.layerSize(0))
        assertTrue(events.isEmpty())
    }
}
