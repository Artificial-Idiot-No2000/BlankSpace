package com.blankcanvas.spatial.core.palette

import kotlin.math.abs

/** Face coordinates are millimetres from the upper left. Rendering and ray picking share this map. */
internal object PaletteLayout {
    const val WIDTH = 480f
    const val HEIGHT = 316f
    const val RADIUS = 38f
    const val COLORS = 12
    const val DEEP = COLORS
    const val VIVID = DEEP + 1
    const val SOFT = VIVID + 1
    const val THEME = SOFT + 1
    const val ERASER = THEME + 1
    const val CLOSE = ERASER + 1
    const val BACKING = -1

    data class Slot(val x: Float, val y: Float, val w: Float, val h: Float, val radius: Float) {
        fun contains(px: Float, py: Float, pad: Float = 0f): Boolean {
            val dx = (abs(px - x) - w / 2 + radius).coerceAtLeast(0f)
            val dy = (abs(py - y) - h / 2 + radius).coerceAtLeast(0f)
            return dx * dx + dy * dy <= (radius + pad) * (radius + pad)
        }
    }

    val shell = Slot(WIDTH / 2, HEIGHT / 2, WIDTH, HEIGHT, RADIUS)
    val slots = buildList {
        repeat(COLORS) { add(Slot(55f + (it % 6) * 74f, 110f + (it / 6) * 74f, 60f, 60f, 18f)) }
        repeat(3) { add(Slot(69f + it * 98f, 265f, 92f, 46f, 23f)) }
        add(Slot(342f, 41f, 108f, 42f, 21f))
        add(Slot(392f, 265f, 126f, 46f, 23f))
        add(Slot(434f, 41f, 42f, 42f, 21f))
    }

    /** Null leaves the room interactive. Gaps within the case must consume the trigger. */
    fun hit(x: Float, y: Float): Int? {
        if (!shell.contains(x, y, 1f)) return null
        return slots.indices.firstOrNull { slots[it].contains(x, y, if (it < COLORS) 6f else 3f) } ?: BACKING
    }
}
