package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.palette.PaletteLayout as Tray
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.HistoryHold
import com.blankcanvas.spatial.core.palette.PaletteAtlas
import com.blankcanvas.spatial.core.paint.BlankCanvasPalette
import org.junit.Assert.*
import org.junit.Test

class PaletteLayoutTest {
    @Test fun sideTrayPlacementIsRelativeToTheCurrentViewAndClearsTheBrush() {
        val eye = Vec3f(1.1f, 1.5f, -.6f)
        for (look in listOf(Vec3f(0f,.6f,-.8f), Vec3f(1f,.1f,0f), Vec3f.UP)) {
            val left = Tray.beside(eye,look,false) - eye
            val right = Tray.beside(eye,look,true) - eye
            val axis = if (look == Vec3f.UP) Vec3f(0f,0f,-1f) else Vec3f(look.x,0f,look.z).normalized()
            val across = axis.cross(Vec3f.UP)
            assertEquals(-.39f, left.dot(across), .0001f)
            assertEquals(.39f, right.dot(across), .0001f)
            for (at in listOf(left, right)) {
                assertEquals(.61f, at.dot(axis), .0001f)
                assertEquals(-.045f, at.y, .0001f)
                assertTrue(kotlin.math.abs(at.dot(across)) > Tray.WIDTH / 2000f + .12f)
            }
        }
    }

    @Test fun thePaletteBehindTheBoardCannotCatchANearNib() {
        for (reach in listOf(.113f, .213f)) {
            assertFalse(Tray.withinReach(.70f, 1f, reach))
            assertFalse(Tray.withinReach(.35f, 4f, reach))
            assertTrue(Tray.withinReach(.09f, 1f, reach))
            assertTrue(Tray.withinReach(reach, 1f, reach))
        }
        assertTrue(Tray.withinReach(.70f, 1f, 12f))
        assertTrue(Tray.withinReach(4f, 1f, 12f))
        assertFalse(Tray.withinReach(4.01f, 1f, 12f))
        assertFalse(Tray.withinReach(-.01f, 1f, 12f))
        assertFalse(Tray.withinReach(.4f, 0f, 12f))
        assertFalse(Tray.withinReach(Float.NaN, 1f, 12f))
    }

    @Test fun historyTapHasAVisibleGracePeriodBeforeRepeating() {
        val press = HistoryHold(1_200L)
        assertEquals(800L, press.remaining(1_200L))
        assertEquals(.5f, press.progress(1_600L), .0001f)
        // The emulator reproduced an unintended second undo with a 484 ms press.
        assertEquals(316L, press.remaining(1_684L))
        assertEquals(1L, press.remaining(1_999L))
        assertEquals(0L, press.remaining(2_000L))
    }

    @Test fun emulatorDoesNotCountBlockedTimeOrAReleasedTriggerAsAHold() {
        val press = HistoryHold(0L, emulator = true)
        assertTrue(press.stillHeld(34L, false))
        assertTrue(press.stillHeld(68L, true))
        assertTrue(press.stillHeld(1020L, true))
        assertEquals(876L, press.remaining(1020L))
        assertFalse(press.stillHeld(1054L, false))
        val physical = HistoryHold(0L)
        assertTrue(physical.stillHeld(33L, true))
        assertTrue(physical.stillHeld(800L, false))
        assertEquals(0L, physical.remaining(800L))
    }

    @Test fun emulatorMouseCanRepeatWithoutControllerAndNoRestoreCountsTowardNextStep() {
        val press = HistoryHold(100L, emulator = true)
        for (now in 100L..1100L step 25) {
            assertTrue(press.stillHeld(now, false))
            assertEquals(1100L - now, press.remaining(now))
        }
        press.finishedStep(2010L)
        for (now in 2010L..2260L step 25) {
            assertTrue(press.stillHeld(now, false))
            assertEquals(2260L - now, press.remaining(now))
        }
    }

    @Test fun slowHistoryRestoreDoesNotBuildUpCatchUpSteps() {
        val hold = HistoryHold(1_200L)
        assertEquals(0L, hold.remaining(3_800L))
        hold.finishedStep(4_000L)
        assertEquals(250L, hold.remaining(4_000L))
        assertEquals(0f, hold.progress(4_000L), .0001f)
        assertEquals(1L, hold.remaining(4_249L))
        assertEquals(0L, hold.remaining(4_250L))
        assertEquals(800L, HistoryHold(4_400L).remaining(4_400L))
    }

    @Test
    fun allKeysHaveIndependentTargetsWithRoomForAimJitter() {
        assertEquals(18, Tray.slots.size)
        Tray.slots.forEachIndexed { i, key ->
            for (dx in -12..12 step 6) for (dy in -12..12 step 6) {
                assertEquals(i, Tray.hit(key.x + dx, key.y + dy))
            }
            assertTrue(Tray.shell.contains(key.x, key.y))
        }
    }

    @Test
    fun shellBlocksPaintWithoutStealingSurroundingCanvas() {
        assertEquals(Tray.BACKING, Tray.hit(92f, 110f))
        assertEquals(Tray.BACKING, Tray.hit(240f, 147f))
        assertEquals(Tray.BACKING, Tray.hit(150f, 40f))
        assertNull(Tray.hit(1f, 1f))
        assertNull(Tray.hit(500f, 100f))
        assertNull(Tray.hit(240f, -5f))
    }

    @Test
    fun atlasCellsStayInsideTheTextureAndDoNotOverlap() {
        val cells = mutableSetOf(Tray.shell, PaletteAtlas.badge)
        for (theme in BlankCanvasPalette.moodThemes.indices) {
            for (tone in 0..2) for (key in Tray.slots.indices) {
                cells += PaletteAtlas.cell(key, theme, tone)
            }
        }
        assertEquals(2 + 126 + 6 + 6 + 2, cells.size)
        for (a in cells) {
            assertTrue(a.x >= a.w/2 && a.x + a.w/2 <= PaletteAtlas.WIDTH)
            assertTrue(a.y >= a.h/2 && a.y + a.h/2 <= PaletteAtlas.HEIGHT)
            for (b in cells) if (a != b) {
                assertTrue(kotlin.math.abs(a.x - b.x) >= (a.w + b.w)/2 ||
                    kotlin.math.abs(a.y - b.y) >= (a.h + b.h)/2)
            }
        }
    }
}
