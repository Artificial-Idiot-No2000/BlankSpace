package com.blankcanvas.spatial.core.palette

/** Only a tracked approach from the front of the palette is a press.
 * A slide across keys, a new tracking sample behind a key, and lingering inside
 * the case all require another approach before another selection is possible. */
internal class TrayContact {
    private var armed = false
    private var last = -1L
    private var since = -1L
    private var target: Int? = null

    fun clear() {
        armed = false
        last = -1L
        since = -1L
        target = null
    }

    fun update(key: Int?, gap: Float, now: Long): Int? {
        if (now - last !in 0L..105L) clear()
        if (key == null || gap !in -.038f.. .18f) { clear(); return null }
        last = now
        if (gap >= .032f) {
            armed = true
            target = null
        } else if (gap <= .011f && armed) {
            if (key == PaletteLayout.BACKING) { armed = false; return null }
            if (target != key) { target = key; since = now }
            if (now - since >= 18L) {
                armed = false
                return key
            }
        } else target = null
        return null
    }
}
