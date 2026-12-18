package com.blankcanvas.spatial.core

/** A missing action/pose or a new controller cannot release the previous owner's wheel. */
internal class ShortcutStick {
    private var owner: Boolean? = null
    private var armed = false
    private var start = -1L
    val pressed get() = start >= 0L
    var open = false
        private set
    var choice: QuickAction? = null
        private set
    var adjusting = false
        private set

    fun clear() {
        owner = null
        armed = false
        start = -1L
        open = false
        choice = null
        adjusting = false
    }

    fun update(left: Boolean?, down: Boolean, x: Float, y: Float, now: Long): QuickAction? {
        if (left == null || !x.isFinite() || !y.isFinite()) {
            clear()
            return null
        }
        if (left != owner || now < start) {
            clear()
            owner = left
        }
        adjusting = false
        if (!down) {
            val release = choice
            adjusting = armed && !pressed
            armed = true
            start = -1L
            open = false
            choice = null
            return release
        }
        // Require a neutral button sample on this controller after every interruption.
        if (!armed) return null
        if (!pressed) start = now
        if (now - start >= 300L) {
            open = true
            choice = QuickAction.fromStick(x, y)
        }
        return null
    }
}
