package com.blankcanvas.spatial.core.palette

import com.blankcanvas.spatial.core.mesh.Vec3f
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

    // Project the side choice onto a horizontal plane. A tilted head should not
    // send the tray above the user, or shift the drawing controls.
    fun beside(eye: Vec3f, look: Vec3f, right: Boolean): Vec3f {
        val horizontal = Vec3f(look.x, 0f, look.z)
        val forward = if (horizontal.lengthSquared() > 1e-4f) horizontal.normalized() else Vec3f(0f, 0f, -1f)
        val side = Vec3f(-forward.z, 0f, forward.x)
        return eye + forward * .61f + side * (if (right) .39f else -.39f) + Vec3f(0f, -.045f, 0f)
    }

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

    // Keep a near nib touching a drawing board from selecting a tray behind it.
    // Controller and pointing rays keep the original four metre limit.
    fun withinReach(t: Float, directionSq: Float, limit: Float): Boolean {
        val distance = limit.coerceAtMost(4f)
        return t > 0f && directionSq > 0f && distance > 0f && t*t*directionSq <= distance*distance
    }

    /** Null leaves the room interactive. Gaps within the case must consume the trigger. */
    fun hit(x: Float, y: Float): Int? {
        if (!shell.contains(x, y, 1f)) return null
        return slots.indices.firstOrNull { slots[it].contains(x, y, if (it < COLORS) 6f else 3f) } ?: BACKING
    }
}
