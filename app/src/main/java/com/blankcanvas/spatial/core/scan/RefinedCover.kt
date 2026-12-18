package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.SpatialMeshChunkData
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.paint.ChunkRayBvh
import kotlin.math.abs
import kotlin.math.sqrt

private class FaceEdges(private val t: IntArray, used: Int, vertices: Int) {
    private val head = IntArray(vertices) { -1 }
    private val link = IntArray(used)
    init {
        for (k in 0 until used) {
            link[k] = head[t[k]]
            head[t[k]] = k
        }
    }
    private fun next(k: Int) = if (k%3 == 2) k-2 else k+1

    inline fun incident(e: Int, visit: (Int,Boolean) -> Unit): Boolean {
        val j = t[next(e)]
        var k = head[t[e]]
        var degree = 0
        while (k >= 0) {
            if (++degree > 48) return false
            if (k != e) {
                if (t[next(k)] == j) visit(k/3,false)
                if (t[next(next(k))] == j) visit(k/3,true)
            }
            k = link[k]
        }
        return true
    }

    // Only one reversed half edge is admissible, with no duplicate or branching faces.
    fun peer(e: Int): Int {
        var found = -1
        val bounded = incident(e) { f, reversed ->
            if (!reversed || found >= 0) return -2
            found = f
        }
        if (!bounded) return -2
        return found
    }
}

/** Additional proof for a large native face missed by the sparse vertex checks.
 * Walk the connected refined patch over the native face. Any exposed edge or
 * fold inside the projection leaves the original face intact. */
internal class RefinedCover(surface: SpatialMeshChunkData) {
    private val p = surface.positions
    private val t = surface.indices
    private val bvh = ChunkRayBvh(p,t)
    private val edges = FaceEdges(t,t.size,surface.vertexCount)
    private val seen = IntArray(t.size / 3)
    private val queue = IntArray(192)
    private val bary = FloatArray(9)
    private val margin = FloatArray(3)
    private var serial = 0
    private var face = -1
    private val hit = ChunkRayBvh.Hit { _,_,_,_,f -> face = f }

    // Clip a projected edge to the native barycentric triangle plus a small margin.
    private fun crosses(a: Int, b: Int): Boolean {
        var lo = 0f
        var hi = 1f
        for (i in 0..2) {
            val x = bary[a*3+i] + margin[i]
            val y = bary[b*3+i] + margin[i]
            if (x < 0f && y < 0f) return false
            if (x < 0f) lo = maxOf(lo,x/(x-y))
            if (y < 0f) hi = minOf(hi,x/(x-y))
        }
        return lo <= hi
    }

    fun covers(a: Vec3f, b: Vec3f, c: Vec3f, n: Vec3f): Boolean {
        val ab = b-a
        val ac = c-a
        val area = ab.cross(ac).dot(n)
        if (area < .004f || area > .10f) return false
        val mid = (a+b+c)*(1f/3f)
        val d = .030f
        face = -1
        val front = bvh.trace(mid+n*d,n*(-1f),0f,2*d,hit)
        if (face < 0) return false
        face = -1
        val back = bvh.trace(mid-n*d,n,0f,2*d,hit)
        if (face < 0 || abs(front+back-2*d) > .0005f) return false
        val u = ac.cross(n)*(1f/area)
        val v = n.cross(ab)*(1f/area)
        // Reserve extra support for an oblique view of the measured centre offset.
        val clearance = .003f + abs(front-d)
        margin[0] = clearance*u.length()
        margin[1] = clearance*v.length()
        margin[2] = clearance*(u+v).length()
        var read = 0
        var end = 1
        seen[face] = ++serial
        queue[0] = face
        while (read < end) {
            val f = 3*queue[read++]
            for (k in 0..2) {
                val i = 3*t[f+k]
                val x = p[i]-a.x
                val y = p[i+1]-a.y
                val z = p[i+2]-a.z
                if (abs(n.x*x+n.y*y+n.z*z) > d) return false
                val s = u.x*x+u.y*y+u.z*z
                val r = v.x*x+v.y*y+v.z*z
                bary[k*3] = s
                bary[k*3+1] = r
                bary[k*3+2] = 1f-s-r
            }
            val i = 3*t[f]
            val j = 3*t[f+1]
            val k = 3*t[f+2]
            val x = p[j]-p[i]; val y = p[j+1]-p[i+1]; val z = p[j+2]-p[i+2]
            val h = p[k]-p[i]; val l = p[k+1]-p[i+1]; val m = p[k+2]-p[i+2]
            val nx = y*m-z*l; val ny = z*h-x*m; val nz = x*l-y*h
            val length = sqrt(nx*nx+ny*ny+nz*nz)
            if (length < 1e-8f || n.x*nx+n.y*ny+n.z*nz < .80f*length) return false
            for (r in 0..2) if (crosses(r,(r+1)%3)) {
                val neighbor = edges.peer(f+r)
                if (neighbor < 0) return false
                if (seen[neighbor] == serial) continue
                if (end == queue.size) return false
                seen[neighbor] = serial
                queue[end++] = neighbor
            }
        }
        return end >= 4
    }
}

/** Before dropping an extra face, verify all surviving neighbours stay connected
 * and form at least four triangles. Bound the local search and keep on doubt. */
internal fun trimCovered(t: IntArray, used: Int, vertices: Int, pending: java.util.BitSet): Int {
    val edges = FaceEdges(t,used,vertices)
    val removed = BooleanArray(used/3)
    val seen = IntArray(used/3) { -1 }
    val adjacent = IntArray(3)
    val queue = IntArray(128)
    fun safe(f: Int): Boolean {
        var count = 0
        for (k in 0..2) {
            val j = edges.peer(f*3+k)
            if (j == -2) return false
            if (j >= 0 && !removed[j]) adjacent[count++] = j
        }
        if (count == 0) return true
        queue[0] = adjacent[0]
        seen[queue[0]] = f
        var read = 0
        var end = 1
        while (read < end) {
            val index = 3*queue[read++]
            for (k in 0..2) {
                // Connectivity of surviving native faces is undirected, even at
                // shared junctions. Only the deletion itself requires a clean fan.
                edges.incident(index+k) { j,_ ->
                    if (j != f && !removed[j] && seen[j] != f) {
                        if (end == queue.size) return false
                        seen[j] = f
                        queue[end++] = j
                    }
                }
            }
            if (end >= 4 && (1 until count).all { seen[adjacent[it]] == f }) return true
        }
        return false
    }
    var write = 0
    for (i in removed.indices) {
        if (pending[i] && safe(i)) removed[i] = true
    }
    for (i in removed.indices) if (!removed[i]) {
        for (k in 0..2) t[write++] = t[i*3+k]
    }
    return write
}
