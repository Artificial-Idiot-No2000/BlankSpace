package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.RoomAccess
import com.blankcanvas.spatial.core.RoomAccess.State
import com.blankcanvas.spatial.core.mesh.MeshSourceMode
import org.junit.Assert.*
import org.junit.Test

class RoomAccessTest {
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
