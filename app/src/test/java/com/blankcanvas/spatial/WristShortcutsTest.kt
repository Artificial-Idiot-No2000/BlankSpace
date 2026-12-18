package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.HandSession
import com.blankcanvas.spatial.core.gun.Digit
import com.blankcanvas.spatial.core.gun.GunHand
import com.blankcanvas.spatial.core.gun.WristShortcuts
import com.blankcanvas.spatial.core.mesh.Vec3f
import org.junit.Assert.*
import org.junit.Test

class WristShortcutsTest {
    private val eye = Vec3f(0f,1.56f,0f)
    private val wrist = Vec3f(-.23f,1.28f,-.38f)

    private fun open(left: Boolean, up: Boolean = false, at: Vec3f = wrist): GunHand {
        val axis = if (up) Vec3f.UP else Vec3f(0f,0f,-1f)
        val across = Vec3f(if (left) -1f else 1f,0f,0f)
        fun p(length: Float, side: Float) = at + axis*length + across*side
        fun finger(side: Float) = Digit(p(.075f,side),p(.115f,side),p(.146f,side))
        return GunHand(finger(.03f),finger(.01f),finger(-.01f),finger(-.03f),
            p(.08f,.067f),p(.064f,.053f))
    }

    @Test fun trayUsesTheCorrectSideAndCannotBeReopenedByHoldingOrTrackingLoss() {
        for (left in listOf(false,true)) {
            val gate = WristShortcuts()
            val hand = open(left)
            for (t in 0L..450L step 50) {
                assertFalse(gate.update(hand,wrist,left,eye,t,true,false))
                assertNull(gate.tray)
                assertNull(gate.menu)
            }
            assertTrue(gate.update(hand,wrist,left,eye,500L,true,false))
            assertNotNull(gate.tray)
            assertFalse(gate.update(hand,wrist,left,eye,550L,false,true))
            assertFalse(gate.update(hand,wrist,left,eye,600L,true,false))
            assertFalse(gate.update(null,null,left,eye,650L,true,false))
            for (t in 700L..1300L step 50) assertFalse(gate.update(hand,wrist,left,eye,t,true,false))
            val back = open(!left)
            for (t in 1350L..1550L step 50) assertFalse(gate.update(back,wrist,left,eye,t,true,false))
            for (t in 1600L..2050L step 50) assertFalse(gate.update(hand,wrist,left,eye,t,true,false))
            assertTrue(gate.update(hand,wrist,left,eye,2100L,true,false))
        }
    }

    @Test fun uprightPalmShowsOnlyTheMenuAndPinchingClosesIt() {
        val gate = WristShortcuts()
        val hand = open(true,up=true)
        for (t in 0L..150L step 50) {
            assertFalse(gate.update(hand,wrist,true,eye,t,true,false))
            assertNull(gate.menu)
        }
        assertFalse(gate.update(hand,wrist,true,eye,200L,true,false))
        assertEquals(wrist,gate.menu)
        assertFalse(gate.update(hand,wrist,true,eye,250L,false,false))
        assertEquals(wrist,gate.menu)
        assertFalse(gate.update(hand.copy(thumb=hand.index.tip),wrist,true,eye,300L,true,false))
        assertNull(gate.menu)
        assertNull(gate.tray)
    }

    @Test fun motionBackOfHandPanelHoverAndGapsDoNotSummonAPalette() {
        val gate = WristShortcuts()
        for (t in 0L..800L step 50) {
            val moving = wrist + Vec3f(t*.00025f,0f,0f)
            assertFalse(gate.update(open(true,at=moving),moving,true,eye,t,true,false))
        }
        gate.clear()
        for (t in 900L..1600L step 50)
            assertFalse(gate.update(open(false),wrist,true,eye,t,true,false))
        for (t in 1700L..2400L step 50)
            assertFalse(gate.update(open(true),wrist,true,eye,t,false,false))
        assertFalse(gate.update(open(true),wrist,true,eye,2900L,true,false))
        assertNull(gate.tray)
    }

    @Test fun denialRetryAndSettingsAreIndependentOfServiceReadiness() {
        val session = HandSession()
        assertEquals(HandSession.Access.FIRST,session.access.value)
        session.requestingPermission()
        assertEquals(HandSession.Access.ASKING,session.access.value)
        session.permissionResult(false,true)
        assertEquals(HandSession.Access.DENIED,session.access.value)
        session.requestingPermission()
        session.permissionResult(false,false)
        assertEquals(HandSession.Access.SETTINGS,session.access.value)
        session.refreshPermission(false)
        assertEquals(HandSession.Access.SETTINGS,session.access.value)
        session.refreshPermission(true)
        assertEquals(HandSession.Access.FIRST,session.access.value)
        assertFalse(session.ready)
    }
}
