package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.gun.*
import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.*
import org.junit.Assert.*
import org.junit.Test

class SurfaceInkCueTest {
    private val tools = listOf(HandTool.PEN, HandTool.FINGER)
    private fun PenFeedback.cue(tool:HandTool, gap:Float=.003f, held:Boolean=true, valid:Boolean=true) =
        update(valid, held, tool.reach+gap, tool.reach+NibContact.LIFT, .016f,
            finger=tool==HandTool.FINGER, surfacePen=tool==HandTool.PEN)

    private fun pose(tool:HandTool, mm:Int=0) = HandBarrel(
        Vec3f.ZERO, Vec3f(0f,0f,-1f), Vec3f.UP, true, tool,
        contactPoint=Vec3f(mm*.001f,1f,-.5f))

    @Test fun realBoardSampleNeedsRealInkIncludingWhenCapacityIsFull() {
        for (tool in tools) for (finish in listOf(InkFinish.INK, InkFinish.GALAXY))
            for (capacity in listOf(1, 4096)) {
            val rig = NibRig(45,tool)
            val buffer = SurfacePaintBuffer(capacity)
            val editor = InkEditor(buffer,VertexPaintEngine(),{}, {_,_->}, {})
            editor.boardLookup = { rig.board }
            editor.set(ToolOptions(finish=finish))
            val f = PenFeedback()
            val trigger = BarrelTrigger()
            val reach = tool.reach+NibContact.LIFT
            rig.prime()
            repeat(20) { k ->
                assertTrue(rig.sample(3f,k*2f))
                val pose = requireNotNull(rig.pose)
                val hit = requireNotNull(rig.board.intersect(pose.origin,pose.direction,reach))
                if (trigger.sampleInk(pose,false,rig.t,finish==InkFinish.INK,false)) {
                    val count = buffer.activeTriangleCount
                    editor.sample(hit,null,pose.origin,pose.direction,.005f,PaintColor.WHITE,false,BrushType.PRECISION)
                    f.fingerSample(count,buffer.activeTriangleCount,buffer.capacityBlocked,pose)
                }
                assertTrue(trigger.down && editor.dragging)
                assertEquals(capacity>1,buffer.activeTriangleCount>0)
                assertEquals(capacity==1,buffer.capacityBlocked)
                val green = f.cue(tool,(hit.pos-pose.origin).length()-tool.reach)==PenCue.CONTACT
                assertEquals("frame=$k tool=$tool capacity=$capacity finish=$finish",capacity>1,green)
            }
        }
    }

    @Test fun acceptedCompressedPenKeepsItsWriteWithoutPermittingDeepEntry() {
        val r=NibRig(45)
        val f=PenFeedback()
        r.compress()
        for (mm in listOf(43f,46f,49f,49.9f)) {
            assertTrue(r.sample(-mm))
            val p=requireNotNull(r.pose)
            f.fingerSample(1,2,false,p)
            val measured = (requireNotNull(p.contactPoint)-p.origin).length()-HandTool.PEN.reach
            assertEquals(PenCue.CONTACT,f.cue(HandTool.PEN,measured))
        }
        assertEquals(PenCue.CONTACT,f.cue(HandTool.PEN,-.050f))
        assertNotEquals(PenCue.CONTACT,f.cue(HandTool.PEN,-.051f))
        assertNotEquals(PenCue.CONTACT,f.cue(HandTool.PEN,-.043f))
        val cold=NibRig(45)
        repeat(12) { assertFalse(cold.sample(-43f)) }
    }

    @Test fun idleFramesAndSmallJitterAreNotBlockedOrDriftingAttempts() {
        for (tool in tools) {
            val f=PenFeedback()
            f.fingerSample(0,10,false,pose(tool))
            repeat(60) { k ->
                if (k%3==2) f.fingerSample(10,10,false,pose(tool,k%7))
                assertEquals(PenCue.CONTACT,f.cue(tool))
            }
            f.fingerSample(10,10,false,pose(tool,10))
            assertNotEquals(PenCue.CONTACT,f.cue(tool))
            f.fingerSample(10,10,false,pose(tool))
            assertNotEquals(PenCue.CONTACT,f.cue(tool))
            f.fingerSample(10,20,false,pose(tool))
            assertEquals(PenCue.CONTACT,f.cue(tool))
            f.fingerSample(20,20,true,pose(tool))
            assertNotEquals(PenCue.CONTACT,f.cue(tool))
            f.fingerSample(20,28,false,pose(tool))
            assertEquals(PenCue.CONTACT,f.cue(tool))
            assertNotEquals(PenCue.CONTACT,f.cue(tool,held=false))
            assertNotEquals(PenCue.CONTACT,f.cue(tool))
        }
    }

    @Test fun losingPermissionLayerSessionFocusOrUiHoldDoesNotResurrectAnotherHandsCue() {
        for (tool in tools) for (reason in 0..6) {
            val a=PenFeedback()
            val b=PenFeedback()
            val ta=BarrelTrigger()
            val tb=BarrelTrigger()
            fun allowed(t:BarrelTrigger, fault:Int = -1) =
                PenFeedback.canShowInk(t,fault!=0,fault!=1,fault==2,fault!=3) && fault!=4
            for ((t,f) in listOf(ta to a,tb to b)) {
                assertTrue(t.sampleInk(pose(tool),false,0L,true,false))
                f.fingerSample(0,10,false,pose(tool))
                assertEquals(PenCue.CONTACT,f.cue(tool,valid=allowed(t)))
            }
            if (reason==5) ta.suppress()
            if (reason==6) assertFalse(ta.sampleInk(pose(tool),true,20L,true,false))
            assertTrue(ta.down)
            assertEquals(PenCue.NONE,a.cue(tool,valid=allowed(ta,reason)))
            assertEquals(PenCue.CONTACT,b.cue(tool,valid=allowed(tb)))
            assertNotEquals(PenCue.CONTACT,a.cue(tool,valid=allowed(ta)))
            if (reason>=5) {
                assertFalse(ta.sampleInk(pose(tool),false,80L,true,false))
                assertFalse(allowed(ta))
                assertFalse(ta.sampleInk(null,false,100L,true,false))
                assertTrue(allowed(ta))
            }
            a.fingerSample(10,10,false,pose(tool))
            assertNotEquals(PenCue.CONTACT,a.cue(tool))
            a.fingerSample(10,28,false,pose(tool))
            assertEquals(PenCue.CONTACT,a.cue(tool))
        }
    }

    @Test fun nonContactAndUnmeasuredSamplesCannotPrimeEitherSurfaceTool() {
        for (tool in tools) {
            val f=PenFeedback()
            val other=tools.first { it!=tool }
            val p=pose(tool)
            for (bad in listOf(p.copy(contactPoint=null),p.copy(firing=false),
                p.copy(contactPoint=Vec3f(Float.NaN,0f,0f)),pose(other),
                pose(HandTool.GUN),pose(HandTool.MIXED))) {
                f.fingerSample(0,10,false,p)
                assertEquals(PenCue.CONTACT,f.cue(tool))
                f.fingerSample(10,20,false,bad)
                assertNotEquals(PenCue.CONTACT,f.cue(tool))
            }
            // The existing non-ink PEN path (e.g. an eraser) does not count triangles.
            assertEquals(PenCue.CONTACT,f.update(true,true,HandTool.PEN.reach,.21f,.02f))
            assertNotEquals(PenCue.CONTACT,f.cue(tool))
        }
    }
}
