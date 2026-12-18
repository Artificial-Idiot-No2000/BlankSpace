package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.*
import kotlin.math.*

/**
 * Fit a finer surface net into the room budget by removing interior samples on
 * locally flat patches. No new position is ever invented. An edge may collapse
 * only if both endpoints have a single oriented ring and their link consists
 * of exactly the two incident triangles. Keep every boundary and depth break.
 * Failure returns null so WalkVolume can retry with a larger grid.
 */
internal object SurfaceBudget {
    fun fit(raw: SpatialMeshChunkData, step: Float, limit: Int, tick: () -> Unit = {}): SpatialMeshChunkData? {
        val n = raw.vertexCount
        if (step <= 0f || !step.isFinite() || limit < 8 || n > 2 * limit) return null
        if (n <= limit && raw.triangleCount <= 2 * limit) {
            if (raw.hasExtractedContours) return raw
            val lines = DepthContours.extract(raw.positions, raw.indices, step, raw.normals)
            return SpatialMeshChunkData(raw.id, raw.displayName, raw.positions, raw.normals, raw.indices,
                raw.vertexSemantics, raw.primaryCategory, lines, true, raw.sourceGroupId)
        }
        // Only unclassified depth islands enter this pass before WalkJoin.
        if (raw.primaryCategory != SemanticCategory.OTHER ||
            raw.vertexSemantics.any { it != SemanticCategory.OTHER }) return null
        return Simplify(raw, step).run(limit, tick)
    }

    private class Simplify(private val raw: SpatialMeshChunkData, private val step: Float) {
        private val p = raw.positions
        private val n = raw.vertexCount
        private val faces = raw.indices.copyOf()
        private var end = faces.size
        private var vertices = n
        private val head = IntArray(n)
        private val next = IntArray(faces.size)
        private val fixed = BooleanArray(n)
        private val edited = IntArray(n)
        private val edge2 = 6.25f * step * step
        private val tolerance2 = min(.002f, .060f * step).let { it * it }
        private val ring = IntArray(16)
        private val other = IntArray(16)
        private val tail = IntArray(16)
        private val normals = FloatArray(16 * 3)
        private val lengths = FloatArray(16)

        private fun second(k: Int) = if (k % 3 == 2) k-2 else k+1
        private fun third(k: Int) = if (k % 3 == 0) k+2 else k-1

        // Edges opposite v must form exactly one loop with no repeated vertex.
        private fun fan(v: Int, out: IntArray): Int {
            var count = 0
            var k = head[v]
            while (k >= 0) {
                if (count == out.size) return 0
                out[count] = faces[second(k)]
                tail[count++] = faces[third(k)]
                k = next[k]
            }
            if (count < 4) return 0
            for (i in 1 until count) {
                var j = i
                while (j < count && out[j] != tail[i-1]) j++
                if (j == count) return 0
                if (j != i) {
                    val t = tail[i]
                    tail[i] = tail[j]
                    tail[j] = t
                    out[j] = out[i]
                    out[i] = tail[i-1]
                }
                for (h in 0 until i) if (out[h] == out[i]) return 0
            }
            return if (tail[count-1] == out[0]) count else 0
        }

        private fun prepare(a: Int, count: Int): Boolean {
            val start = 3*a
            var sx = 0f; var sy = 0f; var sz = 0f
            for (i in 0 until count) {
                val b = ring[i]*3
                val c = ring[if (i+1 == count) 0 else i+1]*3
                val ux = p[b]-p[start]; val uy = p[b+1]-p[start+1]; val uz = p[b+2]-p[start+2]
                val vx = p[c]-p[start]; val vy = p[c+1]-p[start+1]; val vz = p[c+2]-p[start+2]
                val x = uy*vz-uz*vy; val y = uz*vx-ux*vz; val z = ux*vy-uy*vx
                val length = x*x+y*y+z*z
                if (!length.isFinite() || length < 1e-15f) return false
                sx += x; sy += y; sz += z
                normals[3*i] = x; normals[3*i+1] = y; normals[3*i+2] = z
                lengths[i] = length
            }
            // Include even the two faces which would disappear. Protect a
            // crease or tip just as strictly as a free boundary.
            val total = sx*sx + sy*sy + sz*sz
            for (i in 0 until count) {
                val dot = sx*normals[3*i] + sy*normals[3*i+1] + sz*normals[3*i+2]
                if (dot <= 0f || dot*dot < .90f*total*lengths[i]) return false
            }
            return true
        }

        // Bound the metric change, the length of every new edge and the angle
        // of every surviving triangle. Reject slivers and reversed normals.
        private fun cost(a: Int, b: Int, count: Int): Float {
            val v = 3*b
            val dx = p[v]-p[3*a]; val dy = p[v+1]-p[3*a+1]; val dz = p[v+2]-p[3*a+2]
            var score = (dx*dx+dy*dy+dz*dz)/edge2
            if (score > .49f) return Float.MAX_VALUE
            for (i in 0 until count) {
                val c = ring[i]*3
                if (v == c) continue
                val ux = p[c]-p[v]; val uy = p[c+1]-p[v+1]; val uz = p[c+2]-p[v+2]
                if (ux*ux+uy*uy+uz*uz > edge2) return Float.MAX_VALUE
                val d = ring[if (i+1 == count) 0 else i+1]*3
                if (v == d) continue
                val x = normals[3*i]; val y = normals[3*i+1]; val z = normals[3*i+2]
                val h = dx*x+dy*y+dz*z
                val error = h*h / (lengths[i]*tolerance2)
                if (error > 1f) return Float.MAX_VALUE
                val vx = p[d]-p[v]; val vy = p[d+1]-p[v+1]; val vz = p[d+2]-p[v+2]
                val nx = uy*vz-uz*vy; val ny = uz*vx-ux*vz; val nz = ux*vy-uy*vx
                val dot = nx*x+ny*y+nz*z
                val norm2 = nx*nx+ny*ny+nz*nz
                if (dot <= 0f || norm2 < lengths[i]*.12f || dot*dot < .93f*lengths[i]*norm2)
                    return Float.MAX_VALUE
                score += error
            }
            return score
        }

        private fun simplify(a: Int, round: Int) {
            val count = fan(a,ring)
            if (count == 0 || !prepare(a,count)) return
            var best = Float.MAX_VALUE
            var b = -1
            for (i in 0 until count) {
                val v = ring[i]
                if (edited[v] == round) continue
                val score = cost(a,v,count)
                if (score >= best) continue
                val m = fan(v,other)
                if (m == 0 || m+count > 18) continue
                var common = 0
                for (j in 0 until count) for (k in 0 until m) {
                    if (ring[j] == other[k]) common++
                }
                if (common != 2) continue
                best = score
                b = v
            }
            if (b < 0) return
            fixed[b] = true
            fixed[a] = true
            for (j in 0 until count) edited[ring[j]] = round
            var k = head[a]
            while (k >= 0) {
                faces[k] = b
                k = next[k]
            }
            vertices--
        }

        fun run(limit: Int, tick: () -> Unit): SpatialMeshChunkData? {
            for (round in 1..6) {
                tick()
                head.fill(-1)
                for (k in 0 until end) {
                    val a = faces[k]
                    next[k] = head[a]
                    head[a] = k
                }
                val before = vertices
                for (i in 0 until n) {
                    if (i%4096 == 0) tick()
                    if (vertices <= limit && end/3 - 2*(before-vertices) <= 2*limit) break
                    // Alternate direction to avoid favouring the first scan tiles.
                    val a = if (round%2 == 1) i else n-1-i
                    if (!fixed[a] && edited[a] != round) simplify(a,round)
                }
                if (before == vertices) return null
                var used = 0
                for (i in 0 until end step 3) {
                    val a = faces[i]; val b = faces[i+1]; val c = faces[i+2]
                    if (a == b || b == c || a == c) continue
                    faces[used++]=a; faces[used++]=b; faces[used++]=c
                }
                if (end-used != (before-vertices)*6) return null
                end = used
                if (vertices <= limit && end <= limit*6) {
                    head.fill(-1)
                    var count = 0
                    val positions = FloatArray(vertices*3)
                    for (k in 0 until end) {
                        val a = faces[k]
                        if (head[a] < 0) {
                            if (count == vertices) return null
                            p.copyInto(positions,3*count,3*a,3*a+3)
                            head[a] = count++
                        }
                        faces[k] = head[a]
                    }
                    if (count != vertices) return null
                    val indices = faces.copyOf(end)
                    val normals = RealMeshSource.computeSmoothNormals(positions, indices)
                    val lines = DepthContours.extract(positions, indices, step, normals)
                    return SpatialMeshChunkData(raw.id, raw.displayName, positions, normals, indices,
                        Array(count) { SemanticCategory.OTHER }, SemanticCategory.OTHER,
                        lines, true, raw.sourceGroupId)
                }
            }
            return null
        }
    }
}
