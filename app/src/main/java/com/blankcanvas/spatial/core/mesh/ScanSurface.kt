package com.blankcanvas.spatial.core.mesh

/** Reject a triangle if any corner is labelled HUMAN. Never leave orphan human vertices
 * in the bounds, semantic statistics, contour pass, layout sampler or saved mesh. */
internal class ScanSurface(val indices: IntArray, val original: IntArray?) {
    companion object {
        fun clean(count: Int, raw: List<Int>, people: BooleanArray?): ScanSurface? {
            if (count < 3 || raw.size < 3) return null
            val out = IntArray(raw.size - raw.size % 3)
            val remap = if (people == null) null else IntArray(count) { -1 }
            var vertices = 0
            var size = 0
            for (i in 0 until out.size step 3) {
                val a = raw[i]
                val b = raw[i+1]
                val c = raw[i+2]
                if (a !in 0 until count || b !in 0 until count || c !in 0 until count) continue
                if (people != null && (people[a] || people[b] || people[c])) continue
                for (j in i..i+2) {
                    val v = raw[j]
                    if (remap != null && remap[v] < 0) remap[v] = vertices++
                    out[size++] = remap?.get(v) ?: v
                }
            }
            if (size == 0) return null
            val original = if (remap == null) null else IntArray(vertices).also { ids ->
                for (i in remap.indices) if (remap[i] >= 0) ids[remap[i]] = i
            }
            return ScanSurface(if (size == out.size) out else out.copyOf(size), original)
        }
    }
}
