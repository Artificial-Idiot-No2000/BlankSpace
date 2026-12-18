package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.FeatureContours
import com.blankcanvas.spatial.core.mesh.RealMeshSource
import com.blankcanvas.spatial.core.mesh.SpatialMeshChunkData
import kotlin.math.sqrt

/** Lines for an indexed depth surface. Keep the original vertex and triangle
 * numbering, including separate indices on opposite sides of a narrow gap.
 * Many good depth edges are shorter than the SDK contour filter's 35 mm. */
internal object DepthContours {
    private fun next(e: Int) = if (e % 3 == 2) e - 2 else e + 1

    /** One entry per undirected edge. Non-manifold edges have no reliable
     * outside or dihedral angle. Store indices into the triangle list. */
    internal const val OPEN = -1
    private const val SKIP = -2
    internal fun interface Contact { fun join(a: Int,b: Int) }
    internal fun linkedEdges(t: IntArray, contact: Contact): IntArray = Edges(t, contact).peer

    private class Edges(private val t: IntArray, contact: Contact? = null) {
        private val heads = IntArray(t.size) { -1 }
        private val links = IntArray(t.size)
        val peer = IntArray(t.size) { OPEN }

        private fun bucket(a: Int, b: Int) =
            ((minOf(a,b) * 73856093 xor (maxOf(a,b) * 19349663)) and Int.MAX_VALUE) % heads.size

        fun find(a: Int, b: Int): Int {
            var e = heads[bucket(a,b)]
            while (e >= 0) {
                val i = t[e]
                val j = t[next(e)]
                if (i == a && j == b || i == b && j == a) return e
                e = links[e]
            }
            return -1
        }

        init {
            for (e in t.indices) {
                val a = t[e]
                val b = t[next(e)]
                val other = find(a,b)
                if (other < 0) {
                    val slot = bucket(a,b)
                    links[e] = heads[slot]
                    heads[slot] = e
                } else {
                    contact?.join(other/3, e/3)
                    peer[other] = if (peer[other] == OPEN) e else SKIP
                    peer[e] = SKIP
                }
            }
        }
    }

    /** A cut through an SDK tile is not an object outline. Only transfer
     * original lines still supported by a triangle, even if both endpoints
     * of a deleted edge survive on other faces. */
    fun retained(m: SpatialMeshChunkData, map: IntArray, kept: IntArray): IntArray {
        val lines = if (m.hasExtractedContours || m.contourEdges.isNotEmpty()) m.contourEdges
            else FeatureContours.extract(m.positions, m.indices, m.vertexSemantics)
        if (lines.isEmpty() || kept.isEmpty()) return IntArray(0)
        val edges = Edges(kept)
        val out = IntArray(lines.size)
        var n = 0
        for (k in 0 until lines.lastIndex step 2) {
            val a = map.getOrNull(lines[k]) ?: continue
            val b = map.getOrNull(lines[k+1]) ?: continue
            if (a < 0 || b < 0 || a == b || edges.find(a,b) < 0) continue
            out[n++] = a
            out[n++] = b
        }
        return out.copyOf(n)
    }

    /** WalkObjectsMesh stores interleaved top/contact pairs. Exactly one
     * triangle of each side quad has two top corners. This also works after
     * the objects have been concatenated, including rims around holes. */
    fun itemRims(t: IntArray): IntArray {
        val out = IntArray(t.size / 3 * 2)
        var n = 0
        for (k in t.indices step 3) {
            val a = t[k]
            val b = t[k+1]
            val c = t[k+2]
            if (a % 2 + b % 2 + c % 2 != 1) continue
            if (a % 2 == 0) out[n++] = a
            if (b % 2 == 0) out[n++] = b
            if (c % 2 == 0) out[n++] = c
        }
        return out.copyOf(n)
    }

    fun extract(p: FloatArray, t: IntArray, step: Float,
                normals: FloatArray = RealMeshSource.computeSmoothNormals(p,t)): IntArray {
        if (t.isEmpty()) return IntArray(0)
        val peer = Edges(t).peer
        val faces = FloatArray(t.size)
        for (k in t.indices step 3) {
            val i = t[k]*3
            val j = t[k+1]*3
            val h = t[k+2]*3
            val u = p[j]-p[i]; val v = p[j+1]-p[i+1]; val w = p[j+2]-p[i+2]
            val x = p[h]-p[i]; val y = p[h+1]-p[i+1]; val z = p[h+2]-p[i+2]
            val nx = v*z-w*y; val ny = w*x-u*z; val nz = u*y-v*x
            val len = sqrt(nx*nx + ny*ny + nz*nz)
            if (len <= 1e-8f) continue
            faces[k] = nx/len
            faces[k+1] = ny/len
            faces[k+2] = nz/len
        }
        // A fold must also appear in the area-weighted normals on either
        // side. A single tilted sliver in a flat wall fails this second test.
        val degree = IntArray(p.size / 3)
        for (e in peer.indices) {
            val other = peer[e]
            if (other < 0) continue
            val i = e - e%3
            val j = other - other%3
            val a = 3*t[next(next(e))]
            val b = 3*t[next(next(other))]
            val cosine = dot(faces,i,j)
            if (cosine !in -.75f.. .866f || dot(normals,a,b) > .866f || t[e] == t[other]) {
                peer[e] = SKIP
                continue
            }
            degree[t[e]]++
            degree[t[next(e)]]++
        }
        // Filter complete runs by their physical extent, never by the
        // length of a single sample. Keep rims and creases independent so
        // a noisy spoke cannot ride along a long outer perimeter.
        val span = (3f*step).coerceIn(.024f,.12f)
        val runs = Runs(p, span)
        for (rim in booleanArrayOf(true,false)) {
            runs.reset()
            for (e in peer.indices) {
                if (peer[e] == SKIP || (peer[e] == OPEN) != rim) continue
                val a = t[e]
                val b = t[next(e)]
                if (!rim && (degree[a] > 3 || degree[b] > 3)) peer[e] = SKIP
                else runs.join(a,b)
            }
            for (e in peer.indices) {
                if (peer[e] != SKIP && (peer[e] == OPEN) == rim && !runs.keep(t[e])) peer[e] = SKIP
            }
        }
        val out = IntArray(peer.count { it != SKIP } * 2)
        var n = 0
        for (e in peer.indices) if (peer[e] != SKIP) {
            out[n++] = t[e]
            out[n++] = t[next(e)]
        }
        return out
    }

    private fun dot(v: FloatArray, a: Int, b: Int) =
        v[a]*v[b] + v[a+1]*v[b+1] + v[a+2]*v[b+2]

    private class Runs(private val p: FloatArray, span: Float) {
        private val threshold = span*span
        private val parent = IntArray(p.size/3)
        private val lo = FloatArray(p.size)
        private val hi = FloatArray(p.size)
        fun reset() {
            parent.fill(-1)
            p.copyInto(lo)
            p.copyInto(hi)
        }
        private fun root(v: Int): Int {
            var i = v
            while (parent[i] >= 0) i = parent[i]
            return i
        }
        fun join(a: Int, b: Int) {
            var i = root(a)
            var j = root(b)
            if (i == j) return
            if (parent[i] > parent[j]) { val tmp = i; i = j; j = tmp }
            parent[i] += parent[j]
            parent[j] = i
            for (axis in 0..2) {
                val k = i*3 + axis
                val l = j*3 + axis
                lo[k] = minOf(lo[k],lo[l])
                hi[k] = maxOf(hi[k],hi[l])
            }
        }
        fun keep(v: Int): Boolean {
            val i = root(v)*3
            val dx = hi[i]-lo[i]
            val dy = hi[i+1]-lo[i+1]
            val dz = hi[i+2]-lo[i+2]
            return dx*dx + dy*dy + dz*dz >= threshold
        }
    }
}
