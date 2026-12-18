package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.palette.PaletteLayout
import com.blankcanvas.spatial.core.palette.TrayContact
import org.junit.Assert.*
import org.junit.Test

class TrayContactTest {
    @Test fun approachPressSlideAndRearm() {
        val t = TrayContact()
        assertNull(t.update(2, .08f, 100))
        assertNull(t.update(2, .009f, 117))
        assertEquals(2, t.update(2, -.005f, 137))
        assertNull(t.update(3, -.005f, 162))
        assertNull(t.update(3, -.002f, 188))
        assertNull(t.update(3, .04f, 219))
        assertNull(t.update(3, .005f, 240))
        assertEquals(3, t.update(3, .004f, 260))
    }

    @Test fun rejectReacquisitionInsideAndCaseGaps() {
        val t = TrayContact()
        assertNull(t.update(1, .008f, 120))
        assertNull(t.update(1, .004f, 150))
        assertNull(t.update(1, .04f, 168))
        assertNull(t.update(1, .002f, 317))
        assertNull(t.update(1, .002f, 340))
        assertNull(t.update(1, .06f, 380))
        assertNull(t.update(PaletteLayout.BACKING, .002f, 400))
        assertNull(t.update(1, -.004f, 433))
        assertNull(t.update(1, -.006f, 480))
    }
}
