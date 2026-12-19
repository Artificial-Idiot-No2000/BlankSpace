package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.gun.*
import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.*
import org.junit.Assert.*
import org.junit.Test

class FingerWriteProofTest {
    @Test fun boardPressCanHaveADragEvenIfNoTriangleFits() {
        val normal = Vec3f(0f,0f,1f)
        val board = ArtBoard(1,Vec3f.ZERO,normal)
        for (capacity in listOf(1,2048)) {
            val buffer = SurfacePaintBuffer(capacity)
            val editor = InkEditor(buffer,VertexPaintEngine(),{}, {_,_->}, {})
            editor.boardLookup = { board }
            editor.set(ToolOptions(finish=InkFinish.GALAXY))
            val p = PenFeedback()
            val reach = HandTool.FINGER.reach
            val o = normal*reach
            val d = normal*(-1f)
            val hit = requireNotNull(board.intersect(o,d,reach+NibContact.LIFT))
            val before = buffer.activeTriangleCount
            editor.sample(hit,null,o,d,.005f,PaintColor.WHITE,false,BrushType.PRECISION)
            p.fingerSample(before,buffer.activeTriangleCount,buffer.capacityBlocked)
            assertTrue(editor.dragging)
            val cue = p.update(true,editor.dragging,reach,reach+NibContact.LIFT,.016f,true)
            assertEquals(capacity>1,buffer.activeTriangleCount>0)
            assertEquals(capacity>1,cue==PenCue.CONTACT)
        }
    }
}
