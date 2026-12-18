package com.blankcanvas.spatial.ui.stage

import com.blankcanvas.spatial.core.DockPlane
import com.blankcanvas.spatial.core.mesh.Vec3f
import org.junit.Assert.*
import org.junit.Test

class StrokeGuardTest {
    @Test fun leavingTheDockWhileHeldDoesNotTransferAButtonPressToTheWall() {
        val guard = StrokeGuard()
        val eye = Vec3f(0f,0f,1f)
        val id = 12L
        val through = Vec3f(0f,0f,-1f)
        val elsewhere = Vec3f(.5f,.25f,-1f)
        guard.observe(id, false, true)
        assertTrue(DockPlane.covers(eye, through, .233f, .021f))
        guard.capture(id)
        assertFalse(DockPlane.covers(eye, elsewhere, .233f, .021f))
        repeat(120) {
            guard.observe(id, true, true)
            assertTrue(guard.captured(id))
        }
        guard.observe(id, true, false)
        assertFalse(guard.captured(id))
    }

    @Test fun captureIsPerPointerAndACancelledPressCannotPoisonIdReuse() {
        val g = StrokeGuard()
        g.capture(0)
        g.observe(1, false, true)
        assertFalse(g.captured(1))
        g.capture(1)
        g.observe(0, false, true)
        assertFalse(g.captured(0))
        assertTrue(g.captured(1))
        g.observe(1, true, false)
        assertFalse(g.captured(1))
    }

    @Test fun passiveMotionNeverCapturesAFollowingTapOrDrag() {
        val g = StrokeGuard()
        g.observe(1, false, false)
        g.observe(1, false, true)
        assertFalse(g.captured(1))
        repeat(19) {
            g.observe(1, true, true)
            assertFalse(g.captured(1))
        }
    }

    @Test fun rejectMissingDepthAndInvalidCoordinatesButKeepBothDirections() {
        assertNull(StrokeGuard.screenPoint(993f,-3566f,0f))
        assertNull(StrokeGuard.screenPoint(1f,2f,-0f))
        assertNull(StrokeGuard.screenPoint(Float.NaN,2f,-1f))
        assertNull(StrokeGuard.screenPoint(1f,Float.POSITIVE_INFINITY,-1f))
        assertNull(StrokeGuard.screenPoint(1f,2f,Float.NEGATIVE_INFINITY))
        assertEquals(Vec3f(0f,0f,-1f),StrokeGuard.screenPoint(0f,0f,-1f))
        assertEquals(Vec3f(1f,2f,3f),StrokeGuard.screenPoint(1f,2f,3f))
    }
}
