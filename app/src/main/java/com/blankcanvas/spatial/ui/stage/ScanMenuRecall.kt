package com.blankcanvas.spatial.ui.stage

/** If a required attachment was never created the user cannot recover by pointing
 * at it. A mounted window still takes priority, including intentionally opened works. */
internal data class ScanPanelMounts(val wheel: Boolean, val scan: Boolean, val dock: Boolean) {
    fun missing(opening: Boolean): Boolean = if (opening) !wheel else !scan && !dock
}

/** B/Y press edges only. A mounted window retains the usual close/recenter behavior. */
internal class ScanMenuRecall {
    enum class Action { TOGGLE, IGNORE, OPEN_ROOM }

    private var retryAtMs = 0L

    fun reset() { retryAtMs = 0L }

    fun press(
        nowMs: Long,
        headsetRoom: Boolean,
        locked: Boolean,
        toolboxMounted: Boolean,
        permissionPanel: Boolean,
        assembling: Boolean,
        focusing: Boolean,
        creativeIdle: Boolean,
        otherInteraction: Boolean,
    ): Action {
        if (!headsetRoom || locked || toolboxMounted || assembling || focusing ||
            !creativeIdle || otherInteraction) {
            reset()
            return Action.TOGGLE
        }
        if (permissionPanel || nowMs < retryAtMs) return Action.IGNORE
        // Allow the existing 360 ms mount check and 220 ms retry to finish before
        // accepting another summon. A failed open must remain manually retryable.
        retryAtMs = nowMs + 1000L
        return Action.OPEN_ROOM
    }
}
