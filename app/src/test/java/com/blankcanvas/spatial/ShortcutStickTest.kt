package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.QuickAction
import com.blankcanvas.spatial.core.ShortcutStick
import org.junit.Assert.*
import org.junit.Test

class ShortcutStickTest {
    private val stick = ShortcutStick()

    private fun selectUndo() {
        assertNull(stick.update(false, false, 0f, 0f, 0))
        assertNull(stick.update(false, true, 0f, -1f, 10))
        assertNull(stick.update(false, true, 0f, -1f, 310))
        assertTrue(stick.open)
        assertEquals(QuickAction.UNDO, stick.choice)
    }

    @Test fun onlyTheSameControllerCanReleaseOnce() {
        selectUndo()
        assertEquals(QuickAction.UNDO, stick.update(false, false, 0f, 0f, 325))
        assertFalse(stick.open)
        assertFalse(stick.adjusting)
        assertNull(stick.update(false, false, 0f, 1f, 350))
        assertTrue(stick.adjusting)
    }

    @Test fun poseTimeoutOrHandTakeoverCancelsHeldSelection() {
        selectUndo()
        assertNull(stick.update(null, false, 0f, 0f, 505))
        assertFalse(stick.open)
        assertFalse(stick.adjusting)
        assertNull(stick.choice)
        assertNull(stick.update(false, true, -1f, 0f, 520))
        assertNull(stick.update(false, true, -1f, 0f, 920))
        assertFalse(stick.open)
        assertNull(stick.update(false, false, 0f, 0f, 940))
        assertNull(stick.update(false, true, -1f, 0f, 950))
        assertNull(stick.update(false, true, -1f, 0f, 1250))
        assertEquals(QuickAction.SAVE, stick.update(false, false, 0f, 0f, 1270))
    }

    @Test fun changingHandsWithoutAnEmptyFrameIsNotARelease() {
        selectUndo()
        assertNull(stick.update(true, false, 0f, 0f, 330))
        assertFalse(stick.open)
        selectUndo()
        assertNull(stick.update(true, true, 1f, 0f, 330))
        assertNull(stick.update(true, true, 1f, 0f, 700))
        assertNull(stick.update(true, false, 0f, 0f, 720))
    }

    @Test fun pauseInterruptedFrameAndInvalidDataCancelSelection() {
        selectUndo()
        stick.clear()
        assertNull(stick.update(false, true, 0f, -1f, 1000))
        assertNull(stick.update(false, true, 0f, -1f, 1400))
        assertNull(stick.update(false, false, 0f, 0f, 1410))
        selectUndo()
        assertNull(stick.update(false, false, Float.NaN, 0f, 315))
        assertNull(stick.choice)
        selectUndo()
        assertNull(stick.update(false, false, 0f, 0f, 1))
    }

    @Test fun shortClickAndReturningToCenterRemainNoOps() {
        stick.update(true, false, 0f, 0f, 0)
        stick.update(true, true, 1f, 0f, 10)
        stick.update(true, true, 1f, 0f, 309)
        assertFalse(stick.open)
        assertNull(stick.update(true, false, 1f, 0f, 320))
        selectUndo()
        assertNull(stick.update(false, true, .1f, -.1f, 315))
        assertTrue(stick.open)
        assertNull(stick.update(false, false, 0f, 0f, 325))
    }
}
