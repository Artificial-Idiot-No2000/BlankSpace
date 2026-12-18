package com.blankcanvas.spatial.core.paint

import kotlin.math.roundToInt

/** The slider and saved presets store the pen radius. Only the erase footprint is larger. */
internal class EraserTool {
    private var pen = BrushSizeRange.DEFAULT_RADIUS_METERS
    private var rubber = BrushSizeRange.DEFAULT_RADIUS_METERS

    fun enter(current: Float): Float {
        pen = current
        return rubber
    }

    fun leave(current: Float): Float {
        rubber = current
        return pen
    }

    // A work may open directly in erase mode. Do not carry the previous work's pen into it.
    fun restored() {
        pen = BrushSizeRange.DEFAULT_RADIUS_METERS
        rubber = BrushSizeRange.DEFAULT_RADIUS_METERS
    }

    companion object {
        fun radius(size: Float) = size * 1.65f
        fun label(size: Float): String {
            val mm = (radius(size) * 1000).roundToInt()
            return if (mm < 10) "${mm}mm" else "${mm/10}.${mm%10}cm"
        }
    }
}
