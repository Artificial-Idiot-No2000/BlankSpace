package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.palette.PaletteWarmup
import org.junit.Assert.*
import org.junit.Test

class PaletteWarmupTest {
    @Test fun lowMemoryOrLittleHeadroomNeverTriggersAutomaticWarmup() {
        val m = 1024L * 1024L
        assertTrue(PaletteWarmup.room(false, 512*m, 128*m, 96*m))
        assertFalse(PaletteWarmup.room(true, 512*m, 128*m, 96*m))
        assertFalse(PaletteWarmup.room(false, 200*m, 128*m, 96*m))
        assertFalse(PaletteWarmup.room(false, 120*m, 128*m, 96*m))
        assertFalse(PaletteWarmup.room(false, 512*m, 128*m, 22*m))
        assertFalse(PaletteWarmup.allowed(null))
    }
}
