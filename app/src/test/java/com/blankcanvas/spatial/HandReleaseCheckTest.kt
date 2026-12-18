package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.gun.*
import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.*
import org.junit.Assert.*
import org.junit.Test

class HandReleaseCheckTest {
    private fun hand(height: Float, side: Float = .13f, x: Float = 0f): GunHand {
        fun p(a: Float, h: Float, s: Float = 0f) = Vec3f(x-.065f*s,.065f*h,.6f-.065f*a)
        fun curl(h: Float) = Digit(p(0f,h),p(.51f,h,.15f),p(.06f,h,.48f))
        return GunHand(Digit(p(0f,0f),p(.56f,0f),p(1.16f,0f)),
            curl(-.32f),curl(-.66f),curl(-1f),p(.25f,height,side),p(.02f,height-.21f,side+.01f))
    }

    private inner class Rig(val guarded: Boolean = true, val mode: HandTool = HandTool.GUN) {
        val painter = HandPainter()
        val trigger = BarrelTrigger()
        fun read(t: Long, h: GunHand?, guard: Boolean = guarded) =
            painter.track(h,t,mode,false,false,guardRelease=guard) { _,_,_ -> null }
        fun pose(t: Long, height: Float) = read(t,hand(height))!!
        fun shot(t: Long, p: HandBarrel?, blocked: Boolean = false) =
            trigger.sample(p,blocked,t,38L)
        fun hold() {
            assertNull(read(0,hand(.86f)))
            assertFalse(pose(80,.86f).firing)
            assertFalse(pose(97,.43f).firing)
            assertTrue(shot(124,pose(124,.43f)))
            assertFalse(shot(138,pose(138,.43f)))
            assertFalse(shot(152,pose(152,.43f)))
            assertTrue(trigger.down)
        }
    }

    @Test fun aSingleMarginalFrameNeverFiresOrConsumesTheNextShot() {
        for (h in listOf(hand(.56f),hand(.36f,.51f))) {
            val r = Rig()
            r.hold()
            val edge = r.read(166,h)!!
            assertFalse(edge.firing)
            assertEquals(190L,edge.releaseCheckUntil)
            assertFalse(r.shot(166,edge))
            assertSame(edge,r.read(166,h))
            assertFalse(r.shot(179,edge))
            assertTrue(r.trigger.down)
            assertTrue(r.shot(180,r.pose(180,.43f)))
            assertFalse(r.shot(194,r.pose(194,.86f)))
            assertFalse(r.trigger.down)
            assertFalse(r.shot(208,r.pose(208,.43f)))
            assertTrue(r.shot(235,r.pose(235,.43f)))
        }
    }

    @Test fun secondHighOrUncertainReadingEndsTheStrokeAndRequiresANewPress() {
        for (next in listOf(.56f,.5f,.86f)) {
            val r = Rig()
            r.hold()
            assertFalse(r.shot(166,r.pose(166,.56f)))
            assertFalse(r.shot(180,r.pose(180,next)))
            assertFalse(r.trigger.down)
            assertFalse(r.shot(194,r.pose(194,.43f)))
            assertFalse(r.shot(218,r.pose(218,.43f)))
            assertTrue(r.shot(219,r.pose(219,.43f)))
        }
    }

    @Test fun aRepeatedPoseCannotExtendTheWindowOrStartAnIdleGun() {
        val r=Rig()
        r.hold()
        val check = r.pose(166,.56f)
        val idle=BarrelTrigger()
        assertFalse(idle.sample(check,false,169L,38L))
        assertFalse(idle.down)
        assertFalse(r.shot(166,check))
        assertFalse(r.shot(191,check))
        assertFalse(r.trigger.down)
        assertFalse(r.shot(193,r.pose(193,.43f)))
        assertTrue(r.shot(218,r.pose(218,.43f)))
    }

    @Test fun anActualLiftOrAJumpCannotJoinAcrossTheGap() {
        for (h in listOf(hand(.59f),hand(.86f),hand(.3f,.75f),hand(.56f,x=.06f))) {
            val r=Rig()
            r.hold()
            assertFalse(r.shot(166,r.read(166,h)))
            assertFalse(r.trigger.down)
        }
        val r = Rig()
        r.hold()
        assertFalse(r.shot(166,r.pose(166,.56f)))
        assertFalse(r.shot(180,r.read(180,hand(.43f,x=.06f))))
        assertFalse(r.trigger.down)
    }

    @Test fun lostTrackingPinchingAndUiNeverResumeThePriorDrag() {
        val h=hand(.43f)
        val pinch=h.copy(thumb=h.index.tip+Vec3f(.01f,0f,0f),thumbJoint=h.index.tip+Vec3f(.02f,0f,0f))
        for (lost in listOf(null,pinch,hand(.43f,x=.25f))) {
            val r=Rig()
            r.hold()
            assertFalse(r.shot(166,r.pose(166,.56f)))
            assertFalse(r.shot(180,r.read(180,lost)))
            assertFalse(r.trigger.down)
            assertNull(r.read(194,hand(.43f)))
        }
        val r = Rig()
        r.hold()
        assertFalse(r.shot(166,r.pose(166,.56f),blocked=true))
        assertFalse(r.shot(180,r.pose(180,.43f)))
        assertFalse(r.shot(194,r.pose(194,.43f)))
        assertFalse(r.shot(208,r.pose(208,.86f)))
        assertFalse(r.trigger.down)
        val p = Rig()
        p.hold()
        assertFalse(p.shot(166,p.pose(166,.56f)))
        p.painter.prepareReleased(hand(.43f),180,HandTool.GUN,false,false) { _,_,_ -> null }
        assertNull(p.read(194,hand(.43f)))
    }

    @Test fun disabledAndMixedModesKeepTheOriginalImmediateRelease() {
        for (r in listOf(Rig(guarded=false),Rig(mode=HandTool.MIXED))) {
            r.hold()
            val up = r.pose(166,.56f)
            assertEquals(0L,up.releaseCheckUntil)
            assertFalse(r.shot(166,up))
            assertFalse(r.trigger.down)
            assertFalse(r.shot(180,r.pose(180,.43f)))
            assertTrue(r.shot(205,r.pose(205,.43f)))
        }
    }

    @Test fun repeatedThresholdCrossingsProduceOneVisibleLineWithoutExtraShots() {
        val normal = Vec3f(0f,0f,1f)
        val board = ArtBoard(1,Vec3f.ZERO,normal)
        val ink=SurfacePaintBuffer(8000)
        val editor=InkEditor(ink,VertexPaintEngine(),{}, {_,_->}, {})
        editor.boardLookup={ board }
        editor.set(ToolOptions(finish=InkFinish.GALAXY))
        val r=Rig()
        var lifts=0
        var shots=0
        for(i in 0..103) {
            val ms=i*1000L/72L
            val height=when {
                i !in 9..94 -> .86f
                i%5==3 -> .56f
                else -> .43f
            }
            val p=r.read(ms,hand(height,x=((i-14).coerceIn(0,76)-38)*.009f))
            val was=r.trigger.down
            if (r.shot(ms,p)) {
                assertEquals(.43f,height,.0001f)
                val contact=board.intersect(p!!.origin,p.direction,12f)!!
                editor.sample(contact,null,p.origin,p.direction,.005f,PaintColor.WHITE,false,BrushType.PRECISION)
                shots++
            }
            if (was && !r.trigger.down) { editor.finish(); lifts++ }
        }
        assertEquals(1,lifts)
        assertTrue(shots in 18..28)
        assertEquals(setOf(1),ink.exportActiveSnapshot().attributes.map { (it ushr 9) and 0x1fffff }.toSet())
        for (i in -280..280) assertNotNull(ink.sample(Vec3f(i/1000f,0f,1f),normal * -1f))
    }
}
