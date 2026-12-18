package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.RoomAccess
import com.blankcanvas.spatial.core.RoomAccess.State
import com.blankcanvas.spatial.core.mesh.MeshSourceMode
import org.junit.Assert.*
import org.junit.Test

class RoomAccessTest {
    @Test fun failedFirstScanNeedsAnExplicitRetryAndKeepsTheWalkRequest() {
        val r = RoomAccess()
        r.result(true, false)
        r.requestGuide()
        assertFalse(r.tryStart(RoomAccess.Start.NEW, locked = false) { false })
        assertEquals(RoomAccess.Start.NEW, r.failedStart.value)
        assertTrue(r.pendingGuide.value)
        assertNull(r.retryKind(locked = false, busy = true))
        assertNull(r.retryKind(locked = true, busy = false))
        val kind = checkNotNull(r.retryKind(locked = false, busy = false))
        assertTrue(r.tryStart(kind, locked = false) { true })
        assertNull(r.failedStart.value)
        assertTrue(r.takeGuide(true))
        assertFalse(r.takeGuide(true))
    }

    @Test fun settingsGrantDoesNotRunTheTrackerOrTurnAResumeIntoANewRoom() {
        val r = RoomAccess()
        var starts = 0
        assertFalse(r.tryStart(RoomAccess.Start.RESUME, locked = false) { starts++; true })
        assertEquals(0, starts)
        assertNull(r.retryKind(locked = false, busy = false))
        r.result(false, false)
        r.refresh(true)
        assertEquals(0, starts)
        assertEquals(RoomAccess.Start.RESUME, r.retryKind(locked = false, busy = false))
        assertFalse(r.pendingGuide.value)
        r.resetSource()
        assertNull(r.retryKind(locked = false, busy = false))
    }

    @Test fun failedSupplementKeepsTheCurrentCanvasOutOfNewRoomRecovery() {
        val r = RoomAccess()
        r.refresh(true)
        assertFalse(r.tryStart(RoomAccess.Start.RESUME, locked = true) { false })
        assertNull(r.failedStart.value)
        assertNull(r.retryKind(locked = false, busy = false))
        assertTrue(r.tryStart(RoomAccess.Start.RESUME, locked = true) { true })
    }

    @Test fun losingAccessCannotTurnARealRescanIntoAPracticeRoom() {
        val r = RoomAccess()
        r.refresh(true)
        assertTrue(r.permitsChange(MeshSourceMode.AUTO, fromReal = true))
        r.refresh(false)
        assertFalse(r.permitsChange(MeshSourceMode.AUTO, fromReal = true))
        assertFalse(r.permitsChange(MeshSourceMode.REAL_DEVICE, fromReal = false))
        assertTrue(r.permitsChange(MeshSourceMode.AUTO, fromReal = false))
        assertTrue(r.permitsChange(MeshSourceMode.ATELIER, fromReal = true))
        assertTrue(r.permitsChange(MeshSourceMode.MOCK_ROOM, fromReal = true))
    }

    @Test fun guideWaitsForAnExplicitScanThenConsumesOnce() {
        val r = RoomAccess()
        r.requestGuide()
        r.result(true,false)
        assertFalse(r.takeGuide(true))
        r.requestGuide()
        assertFalse(r.takeGuide(false))
        assertTrue(r.pendingGuide.value)
        assertTrue(r.takeGuide(true))
        assertFalse(r.takeGuide(true))
        r.refresh(true)
        assertFalse(r.takeGuide(true))
    }
    @Test fun guideDoesNotOutliveTheRoomOrPermission() {
        val r = RoomAccess()
        r.refresh(true)
        r.requestGuide()
        r.cancelGuide()
        assertFalse(r.takeGuide(true))
        r.requestGuide()
        r.refresh(false)
        r.refresh(true)
        assertFalse(r.takeGuide(true))
        r.requestGuide()
        r.result(false,true)
        r.result(true,false)
        assertFalse(r.takeGuide(true))
    }

    @Test fun launchAndResumeOnlyCheck() {
        val access = RoomAccess()
        repeat(3) { access.refresh(false) }
        assertEquals(State.ASK, access.state.value)
        assertFalse(access.granted)
        access.refresh(true)
        assertTrue(access.granted)
        access.refresh(false)
        assertEquals(State.ASK, access.state.value)
    }

    @Test fun grantFromSettingsAndRevocation() {
        val access = RoomAccess()
        access.result(false, false)
        access.refresh(false)
        assertEquals(State.SETTINGS, access.state.value)
        access.refresh(true)
        assertTrue(access.granted)
        access.refresh(false)
        assertFalse(access.granted)
    }

    @Test fun denyThenRetry() {
        val access = RoomAccess()
        access.result(false, true)
        access.refresh(false)
        assertEquals(State.RETRY, access.state.value)
        access.result(true, false)
        assertEquals(State.GRANTED, access.state.value)
    }

    @Test fun onlyAFreshWelcomeCanSwitchRoomsAfterGrant() {
        for (mode in MeshSourceMode.entries) {
            assertEquals(mode == MeshSourceMode.AUTO, RoomAccess.canStartFromWelcome(true, mode, true))
            assertFalse(RoomAccess.canStartFromWelcome(false, mode, true))
            assertFalse(RoomAccess.canStartFromWelcome(true, mode, false))
        }
    }
}
