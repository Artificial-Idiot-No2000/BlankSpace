package com.blankcanvas.spatial.ui.stage

import com.blankcanvas.spatial.core.gun.HandTool
import com.blankcanvas.spatial.core.paint.CanvasTool
import com.blankcanvas.spatial.core.paint.PaintSpace
import com.blankcanvas.spatial.core.paint.ToolOptions
import org.junit.Assert.*
import org.junit.Test

class HandDrawingHintTest {
    private fun lesson(tool: HandTool, space: PaintSpace) =
        firstStrokeHint(tool, ToolOptions(space = space), inTools = false, simulated = false, fillOrErase = false)

    private fun prompts(tool: HandTool, space: PaintSpace) = listOf(
        handToolHint(tool, space), handToolHint(tool, space, compact = true), lesson(tool, space),
    )

    @Test fun airOnlyAlwaysUsesTheThumbEvenWhenTheHandToolIsMixed() {
        for (tool in HandTool.entries) for (text in prompts(tool, PaintSpace.AIR)) {
            assertTrue(text, "空中" in text && "拇指" in text)
            assertFalse(text, "触" in text || "贴面" in text || "近处" in text)
        }
    }

    @Test fun theContactGuideOnlyPromisesFeedbackForDirectSurfaceTips() {
        for (compact in listOf(false, true)) {
            val text = handToolHint(HandTool.PEN, PaintSpace.SURFACE, compact)
            assertTrue(text, "红环" in text && "绿点" in text)
            assertFalse("绿点" in handToolHint(HandTool.PEN, PaintSpace.AIR, compact))
            val finger = handToolHint(HandTool.FINGER, PaintSpace.SURFACE, compact)
            assertTrue(finger, "绿点" in finger && "红环" in finger)
            for (space in listOf(PaintSpace.AIR, PaintSpace.HYBRID))
                assertFalse("绿点" in handToolHint(HandTool.FINGER, space, compact))
            for (tool in listOf(HandTool.MIXED, HandTool.GUN))
                assertFalse("绿点" in handToolHint(tool, PaintSpace.SURFACE, compact))
        }
    }

    @Test fun surfaceTipsTeachTouchAndLiftEvenAfterReplayingTheFirstLesson() {
        for (tool in listOf(HandTool.FINGER, HandTool.PEN)) {
            for (text in prompts(tool, PaintSpace.SURFACE)) {
                assertTrue(text, "轻触" in text)
                assertFalse(text, "拇指" in text)
            }
            val text = lesson(tool, PaintSpace.SURFACE)
            assertTrue(text, tool.title in text && "移开" in text)
            assertTrue(text, "后三指" in text)
        }
    }

    @Test fun mixedHandToolAndMixedPaintSpaceUseDifferentTargets() {
        for (space in listOf(PaintSpace.SURFACE, PaintSpace.HYBRID)) {
            for (text in prompts(HandTool.MIXED, space))
                assertTrue(text, "触" in text && "远处" in text && "拇指" in text)
            for (text in prompts(HandTool.GUN, space))
                assertTrue(text, "拇指" in text && "触" !in text)
        }
        for (tool in listOf(HandTool.FINGER, HandTool.PEN)) {
            for (text in prompts(tool, PaintSpace.HYBRID))
                assertTrue(text, "轻触" in text && "空中" in text && "拇指" in text && "远处" !in text)
        }
    }

    @Test fun disabledBrushAndEmulatorPromptsTakePrecedence() {
        fun note(options: ToolOptions = ToolOptions(), menu: Boolean = false,
                 desktop: Boolean = false, fillOrErase: Boolean = false) =
            firstStrokeHint(HandTool.FINGER, options, menu, desktop, fillOrErase)
        assertTrue("画层" in note(ToolOptions(locked = 1), menu = true))
        assertTrue("画层" in note(ToolOptions(visible = 0)))
        assertTrue("回到房间" in note(menu = true))
        assertTrue("自由笔" in note(ToolOptions(tool = CanvasTool.LINE)))
        assertTrue("自由笔" in note(fillOrErase = true))
        assertTrue("鼠标" in note(desktop = true))
    }

    @Test fun allDrawingLessonsRetainControllerHelpAndShortDockLabels() {
        for (tool in HandTool.entries) for (space in PaintSpace.entries) {
            val text = lesson(tool, space)
            assertTrue(text, "扳机" in text && "弧" in text && text.length <= 30)
            val dock = handToolHint(tool, space, compact = true)
            assertTrue(dock, dock.length <= 11)
        }
    }
}
