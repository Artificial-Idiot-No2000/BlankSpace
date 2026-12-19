package com.blankcanvas.spatial.ui.stage

import com.blankcanvas.spatial.core.gun.Digit
import com.blankcanvas.spatial.core.gun.GunHand
import com.blankcanvas.spatial.core.mesh.Vec3f
import org.junit.Assert.*
import org.junit.Test

class ScanWristTest {
    private val eye = Vec3f(0f, 1.56f, 0f)
    private val wrist = Vec3f(-.23f, 1.28f, -.38f)

    private fun present(left: Boolean = true, vertical: Boolean = true, at: Vec3f = wrist): GunHand {
        val axis = if (vertical) Vec3f.UP else Vec3f(0f,0f,-1f)
        val across = Vec3f(if (left) -1f else 1f,0f,0f)
        fun p(length: Float, side: Float) = at + axis*length + across*side
        fun finger(side: Float) = Digit(p(.075f,side),p(.115f,side),p(.146f,side))
        return GunHand(finger(.03f),finger(.01f),finger(-.01f),finger(-.03f),
            p(.08f,.067f),p(.064f,.053f))
    }

    @Test fun deliberateVerticalOffhandShowsAnExplicitTargetOnlyAfterDwell() {
        for (left in listOf(true,false)) {
            val gate = ScanWrist()
            val hand = present(left)
            for (t in 0L..160L step 40L)
                assertNull(gate.update(hand,wrist,left,eye,t,true))
            assertFalse(gate.acceptsTap(160))
            assertEquals(wrist,gate.update(hand,wrist,left,eye,180,true))
            assertTrue(gate.acceptsTap(180))
            // The UI hover which precedes a click must not hide its own button.
            assertEquals(wrist,gate.update(hand,wrist,left,eye,200,false))
            assertTrue(gate.acceptsTap(245))
            assertFalse(gate.acceptsTap(306))
            assertFalse(gate.acceptsTap(189))
        }
    }

    @Test fun palettePinchLowAndMissingHandsCannotOfferRoomControls() {
        for (left in listOf(true,false)) {
            val hand = present(left)
            val low = wrist + Vec3f(0f,-.17f,0f)
            val poses = listOf(
                present(left,false) to wrist,
                hand.copy(thumb=hand.index.tip) to wrist,
                present(left,at=low) to low,
                null to wrist,
                hand to null,
            )
            for ((pose,at) in poses) {
                val gate = ScanWrist()
                for (t in 0L..960L step 40L) {
                    assertNull(gate.update(pose,at,left,eye,t,true))
                    assertFalse(gate.acceptsTap(t))
                }
            }
        }
    }

    @Test fun lossBlockedStartAndSceneChangesRejectLateClicks() {
        val gate = ScanWrist()
        val hand = present()
        for (t in 0L..600L step 40L) assertNull(gate.update(hand,wrist,true,eye,t,false))
        for (t in 640L..840L step 40L) gate.update(hand,wrist,true,eye,t,true)
        assertTrue(gate.acceptsTap(840))
        assertNull(gate.update(null,null,true,eye,860,true))
        assertFalse(gate.acceptsTap(860))
        assertNull(gate.update(hand,wrist,true,eye,880,true))
        for (t in 920L..1080L step 40L) gate.update(hand,wrist,true,eye,t,true)
        assertTrue(gate.acceptsTap(1080))
        gate.clear()
        assertFalse(gate.acceptsTap(1080))
        assertNull(gate.update(hand,wrist,true,eye,1100,true))
    }
}
