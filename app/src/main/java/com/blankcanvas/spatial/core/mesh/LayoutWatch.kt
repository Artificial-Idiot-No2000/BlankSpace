package com.blankcanvas.spatial.core.mesh

/**
 * Compare a bounded sample of a known mesh only while the user is supplementing a scan.
 * A second stable observation is required. An anchor is not an object identity, so the
 * result is only a reason to offer a rescan, never a reason to move or erase artwork.
 */
internal class LayoutWatch {
    private val saved = HashMap<String, FloatArray>()
    private val pending = HashMap<String, Pair<Long, FloatArray>>()
    private val last = HashMap<String, Long>()
    @Volatile var changed = false
        private set

    fun begin(clear: Boolean) {
        if (clear) saved.clear()
        pending.clear()
        last.clear()
        changed = false
    }

    fun forget(id: String) {
        saved.remove(id)
        pending.remove(id)
        last.remove(id)
    }
    fun remember(id: String, xyz: FloatArray) {
        if (xyz.size < 9) return
        val count = xyz.size / 3
        val points = FloatArray(COUNT*3) { i ->
            xyz[((i / 3).toLong() * (count - 1) / (COUNT - 1)).toInt()*3 + i%3]
        }
        if (points.all { it.isFinite() }) saved[id] = points else forget(id)
    }

    fun due(id: String, now: Long): Boolean {
        if (changed || id !in saved || now - (last[id] ?: -1000L) < 450L) return false
        last[id] = now
        return true
    }

    fun observe(id: String, sample: FloatArray?, now: Long) {
        val base = saved[id] ?: return
        // A single loss of tracking, a passer-by, or a re-triangulation is inconclusive.
        if (sample == null || sample.size != base.size || sample.any { !it.isFinite() } ||
            apart(base, sample, .12f) < 16) {
            pending.remove(id)
            return
        }
        val prior = pending[id]
        if (prior == null || now - prior.first > 9000L || apart(prior.second, sample, .055f) > 5) {
            pending[id] = now to sample
        } else if (now - prior.first >= 760L) {
            changed = true
        }
    }

    // Reordering the same vertices must not trigger a move. Try the original index
    // first, then the other 23 points only when that correspondence was lost.
    private fun apart(a: FloatArray, b: FloatArray, distance: Float): Int {
        val limit = distance * distance
        fun near(i: Int, j: Int): Boolean {
            val dx = a[i] - b[j]
            val dy = a[i + 1] - b[j + 1]
            val dz = a[i + 2] - b[j + 2]
            return dx * dx + dy * dy + dz * dz <= limit
        }
        var n = 0
        point@ for (i in a.indices step 3) {
            if (near(i, i)) continue
            for (j in b.indices step 3) if (near(i, j)) continue@point
            n++
        }
        return n
    }
    companion object { const val COUNT = 24 }
}
