package com.blankcanvas.spatial.ui.stage

import com.blankcanvas.spatial.core.gun.GunHoldSource
import com.blankcanvas.spatial.core.gun.HandTool
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.paint.BlankCanvasPalette
import com.blankcanvas.spatial.core.paint.PaintSpace
import com.blankcanvas.spatial.core.paint.ToolOptions
import com.blankcanvas.spatial.core.palette.PaletteLayout
import com.blankcanvas.spatial.core.palette.SpatialPalette3D
import org.junit.Assert.*
import org.junit.Test

class HandFeedbackTest {
    private fun message(
        source: GunHoldSource = GunHoldSource.HAND_RIGHT, tool: HandTool = HandTool.FINGER,
        options: ToolOptions = ToolOptions(), ready: Boolean = true, fill: Boolean = false,
    ) = eraserHint(source, tool, options, simulated = false, handsReady = ready, palette = true,
        fill = fill, hiddenDock = false)

    @Test fun openPaletteStillAllowsAnEraserStrokeOutsideTheKeys() {
        for (source in listOf(GunHoldSource.HAND_LEFT, GunHoldSource.HAND_RIGHT)) {
            val hint = message(source)
            assertTrue(hint.contains("色盘外") && hint.contains("指尖"))
            assertFalse(hint.contains("收起"))
            assertTrue(message(source, HandTool.GUN).contains("拇指"))
            assertTrue(message(source, HandTool.PEN).contains("笔尖"))
            assertTrue(message(source, HandTool.MIXED).contains("近处"))
        }
    }

    @Test fun controllerTakeoverAndAirDrawingReplaceTheContactHint() {
        for (source in listOf(GunHoldSource.CONTROLLER_LEFT, GunHoldSource.CONTROLLER_RIGHT)) {
            assertTrue(message(source).contains("扳机"))
            assertFalse(message(source).contains("指尖"))
        }
        assertTrue(message(options = ToolOptions(space = PaintSpace.AIR)).contains("拇指"))
        assertTrue(message(GunHoldSource.HMD_ASSIST, ready = false).contains("开启手势"))
    }

    @Test fun openPaletteDoesNotHideLayerOrFillWarnings() {
        assertTrue(message(options = ToolOptions(locked = 1)).contains("锁定"))
        assertTrue(message(options = ToolOptions(mirror = true)).contains("对称"))
        assertTrue(message(fill = true).contains("保留手绘笔迹"))
    }

    @Test fun lostTrackingCancelsHoverUntilThereIsANewAimOrARealCursor() {
        val last = Vec3f(0f, 0f, -1f)
        assertSame(last, SpatialPalette3D.hoverDirection(last, true, null, false))
        assertNull(SpatialPalette3D.hoverDirection(last, false, null, false))
        assertNull(SpatialPalette3D.hoverDirection(last, true, null, true))
        assertSame(last, SpatialPalette3D.hoverDirection(last, false, Vec3f.UP, false))
        assertSame(last, SpatialPalette3D.hoverDirection(last, true, null, false))
    }

    @Test fun aStationaryKeyReadsTheLatestEraserStateAndCurrentColour() {
        val colours = BlankCanvasPalette.swatches
        val brush = colours.first()
        val key = PaletteLayout.ERASER
        assertEquals("橡皮擦", SpatialPalette3D.hoverLabel(key, brush, colours))
        assertEquals("切回画笔", SpatialPalette3D.hoverLabel(key, BlankCanvasPalette.eraserSwatch, colours))
        assertEquals(colours[1].nameZh, SpatialPalette3D.hoverLabel(0, brush, colours.drop(1)))
        assertNull(SpatialPalette3D.hoverLabel(null, brush, colours))
        assertNull(SpatialPalette3D.hoverLabel(PaletteLayout.BACKING, brush, colours))
    }
}
