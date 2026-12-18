package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.DockPlane
import com.blankcanvas.spatial.core.InputGuardLogic
import com.blankcanvas.spatial.core.UiHoverState
import com.blankcanvas.spatial.core.gun.BarrelTrigger
import com.blankcanvas.spatial.core.mesh.Vec3f
import org.junit.Assert.*
import org.junit.Test

class DockDepartureTest {
    private val dock = "hud_bottom_dock"
    private val menu = "toolbox_window"
    private val ui = UiHoverState()
    private var guards = 0

    private fun click(id: String = dock, pointer: Long = 5L) {
        ui.update(id, true, 10, pointer)
        ui.press(id, 20, pointer, initial = true)
        ui.press(id, 28, pointer) // A pressed move still belongs to the button.
        ui.release(id, false, false, pointer, 40)
    }

    private fun observe(at: Long, pointer: Long? = 5L, above: Boolean = true) {
        ui.observeDeparture(pointer, at, above) {
            assertTrue("Install the release guard before clearing the hit", ui.blocks(false, 9000))
            guards++
        }
    }

    private fun blocked() {
        assertTrue(ui.blocks(false, 9000))
        assertEquals(0, guards)
    }

    @Test fun missingExitNeedsTwoRealPassiveHitsOnTheSamePointer() {
        click()
        blocked() // Neither UP nor elapsed time removes physical hover.
        observe(40) // Same release timestamp.
        observe(60)
        observe(60)
        observe(62)
        blocked()
        observe(74)
        assertFalse(ui.blocks(false, 9000))
        observe(90)
        assertEquals(1, guards)
    }

    @Test fun stillOverPanelOrMissingCoordinatesCannotStartOrCompleteEvidence() {
        click()
        observe(50)
        observe(65, above = false)
        observe(80)
        observe(500) // A dropped series cannot complete a previous observation.
        observe(520, above = false)
        observe(560)
        blocked()
        observe(575)
        assertFalse(ui.blocks(false, 9000))
    }

    @Test fun noActualUpOrPressedDragCanNeverUnlock() {
        ui.update(dock, true, 10, 5)
        observe(12)
        observe(26)
        blocked()
        ui.press(dock, 30, 5, true)
        ui.press(dock, 50, 5)
        observe(100)
        observe(116)
        blocked()
        ui.release(dock, false, true, 5, 120)
        observe(130)
        observe(145)
        blocked()
        ui.release(dock, false, false) // A synthetic release without a pointer.
        observe(180)
        observe(196)
        blocked()
    }

    @Test fun leavingAHeldShotDoesNotRestartOnTheFarSideOfTheDock() {
        click()
        val hand = BarrelTrigger()
        val blocked = ui.blocks(false, 3000)
        assertFalse(hand.sample(true, blocked, 3000, 38))
        val controller = InputGuardLogic.evaluateTriggerSprayAllowed(
            false, true, true, false, blocked, false, 120, 1000)
        assertEquals(false to true, controller)
        observe(3010)
        observe(3030)
        assertFalse(ui.blocks(false, 3500))
        assertFalse(hand.sample(true, false, 3500, 38))
        assertEquals(false to true, InputGuardLogic.evaluateTriggerSprayAllowed(
            false, true, true, true, false, controller.second, 620, 1500))
        assertFalse(hand.sample(false, false, 3520, 38))
        assertTrue(hand.sample(true, false, 3570, 38))
    }


    @Test fun continuousPassiveMotionAfterUpRestartsOnlyTheTwoOutsideSamples() {
        click()
        observe(55)
        ui.update(dock, true, 4_000, 5, passiveMoveAt = 62)
        assertEquals(5L, ui.releasedDockPointer)
        blocked()
        observe(61) // Before the last button move: stale, even though later than UP.
        observe(75)
        blocked()
        ui.update(dock, true, 4_001, 5, passiveMoveAt = 82)
        observe(100)
        blocked()
        observe(116)
        assertFalse(ui.blocks(false, 9000))
        assertEquals(1, guards)
    }

    @Test fun repeatedPassiveMotionNeverClearsGenuineHoverByItself() {
        click()
        repeat(35) {
            val t = 60L + it*20L
            ui.update(dock, true, 1000+t, 5, passiveMoveAt = t)
            observe(t+9)
            blocked()
        }
        observe(768)
        assertFalse(ui.blocks(false, 9000))
        assertEquals(1, guards)
    }

    @Test fun anAmbiguousOrLateMoveDoesNotBorrowTheRelease() {
        for (i in 0..5) {
            ui.clear()
            click()
            when (i) {
                0 -> ui.update(dock, true, 52, 6, passiveMoveAt = 52)
                1 -> ui.update(dock, true, 52, null, passiveMoveAt = 52)
                2 -> ui.update(menu, true, 52, 5, passiveMoveAt = 52)
                3 -> ui.update(dock, true, 52, 5, passiveMoveAt = 39)
                4 -> ui.update(dock, true, 52, 5) // Re-entry, not a continuing Move.
                else -> ui.press(dock, 52, 5, true)
            }
            ui.update(dock, true, 65, 5, passiveMoveAt = 65)
            observe(70)
            observe(85)
            blocked()
        }
    }

    @Test fun aNewHoverOtherPointerOrPressInvalidatesEarlierProof() {
        for (i in 0..5) {
            ui.clear()
            click()
            observe(52)
            when (i) {
                0 -> ui.update(dock, true, 62, 5)
                1 -> ui.update(dock, true, 62, 6)
                2 -> ui.update(menu, true, 62, 5)
                3 -> ui.press(dock, 62, 5, true)
                4 -> observe(62, null) // Ineligible surface or a mixed/pressed event.
                else -> observe(62, 6)
            }
            observe(81)
            observe(98)
            blocked()
        }
    }

    @Test fun multiplePointersAndMismatchedPressOrUpStayCaptured() {
        for (i in 0..3) {
            ui.clear()
            ui.update(dock, true, 10, 5)
            if (i == 0) ui.update(dock, true, 14, 6)
            if (i == 1) ui.update(menu, true, 14, 5)
            ui.press(dock, 20, if (i == 2) 6L else 5L, true)
            ui.release(dock, false, false, if (i == 3) 6L else 5L, 44)
            if (i == 1) ui.update(menu, false, 48)
            observe(72)
            observe(90)
            blocked()
        }
    }

    @Test fun noOtherPanelAndNoOldSessionCanUseTheException() {
        for (id in listOf(menu, "hand_palette", "hand_tools", "wrist", "dock_reopen", "scan_controls")) {
            ui.clear()
            click(id)
            observe(60)
            observe(80)
            blocked()
        }
        ui.clear()
        click()
        observe(60)
        ui.clear()
        ui.update(dock, true, 73, 5)
        observe(80)
        observe(100)
        blocked()
    }

    @Test fun aPhysicalTapWithoutHoverAndDesktopReleaseKeepTheirExistingRules() {
        ui.press(dock, 20, 5, true)
        ui.release(dock, false, false, 5, 40)
        assertNull(ui.releasedDockPointer)
        assertFalse(ui.blocks(false, 50))
        ui.update(dock, true, 70, 5)
        ui.press(dock, 80, 5, true)
        ui.release(dock, true, false, 5, 90)
        assertNull(ui.releasedDockPointer)
        assertFalse(ui.blocks(true, 110))
    }

    @Test fun useTheIntersectionInTheMovingDocksOwnCoordinates() {
        val eye = Vec3f(.01f, .28f, .80f)
        assertTrue(DockPlane.above(eye, Vec3f(0f, .28f, -.9f)))
        // End is behind the row, but the pointer actually crossed its centre.
        assertFalse(DockPlane.above(eye, Vec3f(0f, -.28f, -.80f)))
        assertFalse(DockPlane.above(eye, Vec3f(.9f, -.12f, -.80f)))
        assertFalse(DockPlane.above(eye, Vec3f(0f, .35f, .1f)))
        assertFalse(DockPlane.above(eye, Vec3f(0f, .35f, 0f)))
        assertFalse(DockPlane.above(eye, Vec3f(0f, Float.NaN, -.5f)))
        assertFalse(DockPlane.above(Vec3f.ZERO, Vec3f(0f, .6f, -.6f)))
    }
}
