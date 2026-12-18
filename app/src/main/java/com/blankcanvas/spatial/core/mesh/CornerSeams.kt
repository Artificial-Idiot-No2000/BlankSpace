package com.blankcanvas.spatial.core.mesh

import kotlin.math.abs

/**
 * A duplicated UV corner may have drifted farther than the point weld radius.
 * Do not increase that radius. To repair a crack, require TWO open edges of
 * the same pieces meeting at a corner, with the face interiors on opposite
 * sides. A straight gap, two stacked sheets, or a third claimant cannot join.
 */
internal object CornerSeams {
    private const val MAX_EDGES = 128
    private const val GAP = .0015f

    fun repair(
        d: SpatialMeshChunkData, points: IntArray, faces: IntArray, borders: ByteArray,
        types: Array<SemanticCategory>, roomFaces: BooleanArray? = null,
    ): Array<SemanticCategory> {
        if (types.size !in 2..512) return types
        val idx = d.indices
        val p = d.positions
        fun end(e: Int) = if (e % 3 == 2) e-2 else e+1
        fun lengthSq(a: Int,b: Int): Float {
            val i = idx[a]*3
            val k = idx[b]*3
            val x = p[i]-p[k]
            val y = p[i+1]-p[k+1]
            val z = p[i+2]-p[k+2]
            return x*x + y*y + z*z
        }
        var size = 0
        var open: IntArray? = null
        for (t in borders.indices) {
            val bits = borders[t].toInt()
            if (bits == 0) continue
            // Architecture must always go through the stricter plane test.
            if (roomFaces?.get(t) == true) continue
            when (types[faces[t]]) {
                SemanticCategory.WALL, SemanticCategory.CEILING, SemanticCategory.FLOOR -> continue
                else -> Unit
            }
            for (j in 0..2) if (bits and (1 shl j) != 0) {
                val e = t*3+j
                if (lengthSq(e,end(e)) < .04f*.04f) continue
                if (size == MAX_EDGES) return types
                if (open == null) open = IntArray(MAX_EDGES)
                open[size++] = e
            }
        }
        val edges = open ?: return types
        if (size < 4) return types
        fun point(e: Int): Vec3f {
            val v = idx[e]*3
            return Vec3f(p[v], p[v+1], p[v+2])
        }
        fun direction(e: Int) = (point(end(e))-point(e)).normalized()
        fun near(a: Int,b: Int) = lengthSq(a,b) <= GAP*GAP
        fun matches(a: Int,b: Int): Boolean {
            val x = end(a)
            val y = end(b)
            if (!(near(a,b) && near(x,y) || near(a,y) && near(x,b))) return false
            val ab = direction(a)
            val n = ab.cross(point(end(x))-point(a))
            val m = ab.cross(point(end(y))-point(b))
            return n.lengthSquared() > GAP*GAP && m.lengthSquared() > GAP*GAP &&
                n.normalized().dot(m.normalized()) < -.90f
        }
        val mates = IntArray(size) { -1 }
        for (i in 0 until size) {
            val a = faces[edges[i]/3]
            for (j in 0 until i) {
                val b = faces[edges[j]/3]
                if (a == b || types[a] != types[b] || !matches(edges[i],edges[j])) continue
                mates[i] = if (mates[i] == -1) j else -2
                mates[j] = if (mates[j] == -1) i else -2
            }
        }
        fun touches(a: Int,b: Int): Boolean {
            val x = points[idx[a]]
            val y = points[idx[end(a)]]
            return points[idx[b]] == x || points[idx[b]] == y ||
                points[idx[end(b)]] == x || points[idx[end(b)]] == y
        }
        var links: IntArray? = null
        for (i in 0 until size) {
            val k = mates[i]
            if (k < 0 || mates[k] != i) continue
            val a = faces[edges[i]/3]
            val b = faces[edges[k]/3]
            if (a > b) continue
            for (j in 0 until i) {
                val l = mates[j]
                if (l < 0 || mates[l] != j || faces[edges[j]/3] != a || faces[edges[l]/3] != b) continue
                if (!touches(edges[i],edges[j]) || !touches(edges[k],edges[l])) continue
                if (abs(direction(edges[i]).dot(direction(edges[j]))) > .94f) continue
                if (links == null) links = IntArray(types.size) { -1 }
                links[a] = if (links[a] == -1 || links[a] == b) b else -2
                links[b] = if (links[b] == -1 || links[b] == a) a else -2
            }
        }
        val partners = links ?: return types
        for (i in 0 until size) {
            val j = mates[i]
            if (j < 0 || mates[j] != i) continue
            val e = edges[i]
            val a = faces[e/3]
            val b = faces[edges[j]/3]
            if (partners[a] == b && partners[b] == a)
                borders[e/3] = (borders[e/3].toInt() and (1 shl (e%3)).inv()).toByte()
        }
        val remap = IntArray(types.size)
        val reduced = ArrayList<SemanticCategory>(types.size)
        for (i in types.indices) {
            val other = partners[i]
            if (other in 0 until i && partners[other] == i) remap[i] = remap[other]
            else { remap[i] = reduced.size; reduced.add(types[i]) }
        }
        for (t in faces.indices) faces[t] = remap[faces[t]]
        return reduced.toTypedArray()
    }
}
