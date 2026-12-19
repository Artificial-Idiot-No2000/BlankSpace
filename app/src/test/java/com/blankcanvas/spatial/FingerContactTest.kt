package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.gun.*
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.paint.ArtBoard
import org.junit.Assert.*
import org.junit.Test

/** Synthetic joints in metres, measured with the production board intersection. */
class FingerContactTest {
    private val board = ArtBoard(1,Vec3f(.24f,.34f,-.55f),Vec3f(0f,0f,1f),.40f)
    private val forward = Vec3f(0f,0f,-1f)
    private val touch = HandTool.FINGER

    private fun hand(mm: Int, relaxed: Int = 0, w: Float = .065f, mirror: Boolean = false,
                     x: Float = 0f, raised: Boolean = false): GunHand {
        val base = board.center + Vec3f(x,0f,mm*.001f+1.16f*w)
        val side = if (mirror) 1f else -1f
        fun p(a: Float, h: Float, s: Float = 0f) = base + Vec3f(side*s,h,-a)*w
        fun rear(h: Float, bit: Int) = if (relaxed and bit == 0)
            Digit(p(0f,h),p(.51f,h,.15f),p(.06f,h,.48f))
            else Digit(p(0f,h),p(.405f,h,.285f),p(.52f,h,.79f))
        val height = if (raised) .86f else .18f
        return GunHand(Digit(base,p(.56f,0f),p(1.16f,0f)),rear(-.32f,1),rear(-.66f,2),
            rear(-1f,4),p(.25f,height,.13f),p(.02f,height-.21f,.14f))
    }

    private fun distance(o: Vec3f, d: Vec3f, max: Float) =
        board.intersect(o,d,max)?.pos?.let { (it-o).length() }

    private fun HandPainter.read(t: Long, h: GunHand?) =
        track(h,t,touch,false,false,measure=::distance)?.firing == true

    @Test fun fastApproachDuringValidationDoesNotSpendAnyOfTheConfirmationTime() {
        val painter = HandPainter()
        for ((ms,gap) in listOf(0L to 45,20L to 34,40L to 16,60L to 6,74L to 6,75L to 6,88L to 6))
            assertFalse(painter.read(ms,hand(gap)))
        assertTrue(painter.read(89L,hand(6)))
    }

    @Test fun withdrawnRearDigitsAndRelaxedThumbCanTouchWithEitherHand() {
        for (mirror in listOf(false,true)) for (width in listOf(.045f,.065f,.088f)) for (bits in 1..7) {
            val p = HandPainter()
            fun at(mm:Int) = hand(mm,bits,width,mirror)
            assertFalse(p.read(0L,at(40)))
            assertFalse(p.read(80L,at(40)))
            assertFalse(p.read(105L,at(4)))
            assertTrue("mirror=$mirror width=$width bits=$bits",p.read(125L,at(4)))
            assertFalse(p.read(150L,at(40)))
        }
    }

    @Test fun aPartiallyFoldedRearFingerDoesNotBreakAnExistingLine() {
        val painter = HandPainter()
        for (t in 0L..80L step 20L) assertFalse(painter.read(t,hand(40)))
        assertFalse(painter.read(100L,hand(4)))
        assertTrue(painter.read(120L,hand(4)))
        for (i in 1..24) {
            val h = hand(4,relaxed=i%8,x=i*.003f)
            assertTrue("uninterrupted $i",painter.read(120L+i*16L,h))
        }
    }

    @Test fun aSecondExtendedFingerOpenPalmPinchAndInvalidJointsStillDisarm() {
        for (case in 0..6) {
            val painter = HandPainter()
            val h = hand(4,7)
            fun straight(d:Digit) = Digit(d.root,d.root+forward*.034f,d.root+forward*.071f)
            val bad = when(case) {
                0 -> h.copy(middle=straight(h.middle))
                1 -> h.copy(ring=straight(h.ring))
                2 -> h.copy(little=straight(h.little))
                3 -> h.copy(middle=straight(h.middle),ring=straight(h.ring),little=straight(h.little))
                4 -> h.copy(thumb=h.index.tip,thumbJoint=h.index.tip+Vec3f(.015f,0f,0f))
                5 -> h.copy(ring=h.ring.copy(tip=Vec3f(Float.NaN,0f,0f)))
                else -> h.copy(middle=Digit(h.middle.root,h.middle.root+Vec3f(-.019f,0f,-.032f),
                    h.middle.root+forward*.061f))
            }
            assertFalse(painter.read(0L,hand(40)))
            assertFalse(painter.read(80L,hand(40)))
            for (t in 100L..240L step 20L)
                assertNull(painter.track(bad,t,touch,false,false,measure=::distance))
            for (t in 260L..400L step 20L) assertFalse(painter.read(t,h))
        }
    }

    @Test fun heldThroughPanelLossOrModeChangeNeedsANewMeasuredApproach() {
        for (case in 0..3) {
            val p = HandPainter()
            p.read(0L,hand(40))
            p.read(80L,hand(40))
            p.read(105L,hand(4))
            assertTrue(p.read(125L,hand(4)))
            when (case) {
                0 -> assertFalse(p.read(140L,null))
                1 -> p.clear()
                2 -> assertNull(p.track(hand(4),140L,HandTool.GUN,false,false,measure=::distance))
                else -> p.prepareReleased(hand(4),140L,touch,false,false,measure=::distance)
            }
            for (t in 160L..300L step 20L) assertFalse(p.read(t,hand(4)))
            assertFalse(p.read(330L,hand(42)))
            assertFalse(p.read(360L,hand(4)))
            assertTrue(p.read(380L,hand(4)))
        }
    }

    @Test fun warmupCannotBridgeGuardMissingHitDifferentTargetOrTrackingJump() {
        for (case in 0..5) {
            val p = HandPainter()
            if (case == 0) p.prepareReleased(hand(40),0L,touch,false,false,measure=::distance)
            else assertFalse(p.read(0L,hand(if (case == 1) 4 else 40)))
            when(case) {
                2 -> assertFalse(p.read(20L,null))
                3 -> assertFalse(p.read(20L,hand(4,x=.07f)))
                4 -> assertFalse(p.read(20L,hand(4,x=.28f)))
                5 -> assertFalse(p.read(20L,hand(4).copy(index=hand(4).index.copy(tip=Vec3f.ZERO))))
            }
            for (t in 40L..240L step 20L) assertFalse("case=$case t=$t",p.read(t,hand(4)))
        }
    }

    @Test fun theRelaxedShapeCannotPrimeAGunPenMixedOrAirTrigger() {
        for (tool in HandTool.entries) for (space in 0..2) {
            if (tool == touch && space == 0) continue
            val painter = HandPainter()
            for (t in 0L..180L step 20L) {
                val h = hand(if (t < 100L) 40 else 4,7,raised=t < 100L)
                assertNull(painter.track(h,t,tool,space==1,space==2,measure=::distance))
            }
        }
    }
}
