package com.blankcanvas.spatial.ui.stage

import com.blankcanvas.spatial.ui.stage.ScanMenuRecall.Action
import org.junit.Assert.assertEquals
import org.junit.Test

class ScanMenuRecallTest {
    @Test fun onlyARequiredMissingAttachmentNeedsAnIndependentWindow() {
        for (wheel in listOf(true, false)) for (scan in listOf(true, false)) for (dock in listOf(true, false)) {
            val panels = ScanPanelMounts(wheel, scan, dock)
            assertEquals(!wheel, panels.missing(true))
            assertEquals(!scan && !dock, panels.missing(false))
        }
    }
    private val menu = ScanMenuRecall()
    private fun press(
        now: Long = 0L, headsetRoom: Boolean = true, locked: Boolean = false,
        mounted: Boolean = false, permission: Boolean = false, assembling: Boolean = false,
        focusing: Boolean = false, creativeIdle: Boolean = true, otherInteraction: Boolean = false,
    ) = menu.press(now, headsetRoom, locked, mounted, permission, assembling, focusing,
        creativeIdle, otherInteraction)

    @Test fun pendingOpenDoesNotQueueAnotherSummonAndFailureAllowsRetry() {
        assertEquals(Action.OPEN_ROOM, press())
        assertEquals(Action.IGNORE, press(120))
        assertEquals(Action.IGNORE, press(580))
        assertEquals(Action.OPEN_ROOM, press(1000))
    }

    @Test fun mountedWindowStillTogglesAndCanImmediatelyReopenAfterClosing() {
        assertEquals(Action.OPEN_ROOM, press())
        assertEquals(Action.TOGGLE, press(60, mounted = true))
        assertEquals(Action.OPEN_ROOM, press(140))
    }

    @Test fun permissionAndPauseDoNotConsumeTheNextValidPress() {
        assertEquals(Action.IGNORE, press(permission = true))
        assertEquals(Action.OPEN_ROOM, press(10))
        menu.reset()
        assertEquals(Action.OPEN_ROOM, press(20))
    }

    @Test fun unrelatedModesKeepTheirUsualButtonAction() {
        assertEquals(Action.TOGGLE, press(headsetRoom = false))
        assertEquals(Action.TOGGLE, press(locked = true))
        assertEquals(Action.TOGGLE, press(assembling = true))
        assertEquals(Action.TOGGLE, press(focusing = true))
        assertEquals(Action.TOGGLE, press(creativeIdle = false))
        assertEquals(Action.TOGGLE, press(otherInteraction = true))
    }
}
