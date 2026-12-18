package com.blankcanvas.spatial.core.mesh

/**
 * Two earlier algorithms saved the first corner on each side of a colour
 * boundary. A revised plane can split, join or move such a boundary. Only
 * where the partitions disagree, give each affected corner its own address.
 * New records use a disjoint range. The small alias maps contain no mesh data.
 */
internal class SeamHistory private constructor(
    val earlier: Map<Int,IntArray>,
    val recent: Map<Int,IntArray>,
    val formerlyUnsplit: Set<Int>,
) {
    class Split(val separate: BooleanArray, val history: SeamHistory)

    companion object {
        fun find(d: SpatialMeshChunkData, current: IntArray, old: IntArray): Split? {
            val idx = d.indices
            val first = IntArray(d.vertexCount) { -1 }
            val next = IntArray(idx.size)
            for (k in d.triangleCount*3-1 downTo 0) {
                val v = idx[k]
                if (v !in first.indices) continue
                next[k] = first[v]
                first[v] = k
            }
            val earlier = HashMap<Int,MutableList<Int>>()
            val recent = HashMap<Int,MutableList<Int>>()
            val formerlyUnsplit = HashSet<Int>()
            val a = HashMap<Int,Int>()
            val b = HashMap<Int,Int>()
            var separate: BooleanArray? = null
            // Non-architectural neighbours retain their ordinary group.
            fun prior(t: Int) = if (old[t]>=0) old[t] else current[t].inv()
            for (v in first.indices) {
                var k = first[v]
                if (k<0 || next[k]<0) continue
                // Most vertices are internal to one region in both versions.
                // No split is possible there, even when the region was renumbered.
                val before = prior(k/3)
                val after = current[k/3]
                k = next[k]
                while (k>=0 && prior(k/3)==before && current[k/3]==after) k=next[k]
                if (k<0) continue
                k = first[v]
                a.clear()
                b.clear()
                var changed = false
                while (k>=0) {
                    val t = k/3
                    val x = a.getOrPut(prior(t)) { k }
                    val y = b.getOrPut(current[t]) { k }
                    if (x!=y) changed = true
                    k = next[k]
                }
                // A single old colour already broadcasts to all its new sides.
                if (!changed) continue
                if (a.size==1) {
                    formerlyUnsplit.add(v)
                    continue
                }
                if (separate==null) separate = BooleanArray(first.size)
                separate[v] = true
                k = first[v]
                while (k>=0) {
                    val t = k/3
                    val key = a.getValue(prior(t))
                    earlier.getOrPut(key) { ArrayList() }.add(k)
                    if (b.size>1) recent.getOrPut(b.getValue(current[t])) { ArrayList() }.add(k)
                    k = next[k]
                }
            }
            if (separate==null) return null
            return Split(separate,SeamHistory(earlier.mapValues { it.value.toIntArray() },
                recent.mapValues { it.value.toIntArray() }, formerlyUnsplit))
        }
    }
}
