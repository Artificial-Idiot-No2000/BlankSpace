package com.blankcanvas.spatial.core.scan

import kotlin.math.sqrt

/** A visibility cut can disconnect one or two triangles from an otherwise
 * large sheet. A corner-only contact cannot hold a paintable surface together.
 * Drop only tiny, open or zero-volume components of a validated PC room. Never fit geometry. */
internal object PcFragments {
    data class Surface(val xyz: FloatArray, val indices: IntArray)

    fun clean(input: Surface, requestedFaces: Int): Surface {
        val p = input.xyz
        val t = input.indices
        val n = t.size / 3
        if (n <= 48 || n * 2 <= requestedFaces) return input
        val parent = IntArray(n) { -1 }
        fun root(f: Int): Int {
            var i = f
            while (parent[i] >= 0) i = parent[i]
            var k = f
            while (k != i) {
                val next = parent[k]
                parent[k] = i
                k = next
            }
            return i
        }

        val peer = DepthContours.linkedEdges(t) { a,b ->
            var i = root(a)
            var j = root(b)
            if (i != j) {
                if (parent[i] > parent[j]) { val k = i; i = j; j = k }
                parent[i] += parent[j]
                parent[j] = i
            }
        }
        if (parent.none { it in -4..-1 }) return input

        val area = FloatArray(n)
        val open = BooleanArray(n)
        val lo = FloatArray(3*n) { Float.POSITIVE_INFINITY }
        val hi = FloatArray(3*n) { Float.NEGATIVE_INFINITY }
        var total = 0.0
        for (k in t.indices step 3) {
            val id = root(k/3)
            val a = 3*t[k]
            val b = 3*t[k+1]
            val c = 3*t[k+2]
            val u = p[b]-p[a]; val v = p[b+1]-p[a+1]; val w = p[b+2]-p[a+2]
            val x = p[c]-p[a]; val y = p[c+1]-p[a+1]; val z = p[c+2]-p[a+2]
            val nx = v*z-w*y; val ny = w*x-u*z; val nz = u*y-v*x
            val size = .5f * sqrt(nx*nx + ny*ny + nz*nz)
            total += size
            if (parent[id] < -4) continue
            area[id] += size
            for (e in k..k+2) {
                if (peer[e] == DepthContours.OPEN) open[id] = true
                for (axis in 0..2) {
                    val j = 3*id + axis
                    val h = p[3*t[e]+axis]
                    lo[j] = minOf(lo[j],h)
                    hi[j] = maxOf(hi[j],h)
                }
            }
        }

        // Retain tiny closed objects, long thin strips, and any room for which
        // the aggregate change would be substantial or invalidate the receipt.
        var faces = 0
        var removed = 0.0
        val skip = BooleanArray(n)
        for (i in parent.indices) {
            // Two triangles sharing all three edges are coincident copies,
            // often with opposite winding after quadric decimation. Their
            // normals cancel, but they are not an enclosed object.
            if ((!open[i] && parent[i] != -2) || area[i] > .003f) continue
            var extent2 = 0f
            for (j in 3*i..3*i+2) {
                val delta = hi[j]-lo[j]
                extent2 += delta*delta
            }
            if (extent2 > .12f*.12f) continue
            skip[i] = true
            faces -= parent[i]
            removed += area[i]
        }
        val left = n-faces
        if (faces == 0 || faces*20 > n || removed > total*.01 ||
            left < 48 || left*2 < requestedFaces) return input

        // No orphan sample may replace native faces in WalkJoin. Preserve the
        // original winding, triangle order and exact positions of survivors.
        val map = IntArray(p.size/3) { -1 }
        val kept = IntArray(3*left)
        var count = 0
        var used = 0
        for (k in t.indices step 3) {
            if (skip[root(k/3)]) continue
            for (e in k..k+2) {
                val i = t[e]
                if (map[i] < 0) map[i] = count++
                kept[used++] = map[i]
            }
        }
        val xyz = FloatArray(3*count)
        for (i in map.indices) if (map[i] >= 0)
            p.copyInto(xyz, 3*map[i], 3*i, 3*i+3)
        return Surface(xyz,kept)
    }
}
