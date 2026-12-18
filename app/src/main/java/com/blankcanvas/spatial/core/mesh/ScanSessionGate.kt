package com.blankcanvas.spatial.core.mesh

/** Rejects results from a stopped scan, including conversions that ignore coroutine cancellation. */
internal class ScanSessionGate {
    private var epoch = 0L
    private var active = false

    @Synchronized fun begin(): Long {
        epoch++
        active = true
        return epoch
    }

    @Synchronized fun invalidate() {
        epoch++
        active = false
    }

    @Synchronized fun publish(token: Long, action: () -> Unit): Boolean {
        if (!active || token != epoch) return false
        action()
        return true
    }
}
