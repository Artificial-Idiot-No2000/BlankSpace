package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.paint.BlankCanvasPalette
import com.blankcanvas.spatial.core.paint.PaletteColor
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test

class EraserReturnTest {
    private val palette = BlankCanvasPalette
    private val eraser = palette.eraserSwatch

    @Test fun reopenWhileErasingReturnsToTheOriginalPigment() {
        val coral = palette.swatches.first { it.argb == BlankCanvasPalette.CORAL_ORANGE }
        assertSame(coral, palette.drawingInk(eraser, listOf(coral, palette.swatches.first())))
        assertSame(coral, palette.drawingInk(eraser, listOf(eraser, coral)))
        assertSame(coral, palette.drawingInk(coral, emptyList()))
    }

    @Test fun deliberateWhiteAndImportedInksAreNotErasers() {
        for (ink in listOf(PaletteColor("white", "白", eraser.argb), PaletteColor("custom", "自选", 0xFF713274.toInt()))) {
            assertSame(ink, palette.drawingInk(eraser, listOf(ink)))
            assertSame(ink, palette.drawingInk(ink, listOf(palette.swatches.first())))
        }
        assertFalse(palette.drawingInk(eraser, emptyList()).isEraser)
    }
}
