package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.SemanticCategory
import com.blankcanvas.spatial.core.mesh.SpatialMeshChunkData
import com.blankcanvas.spatial.core.mesh.Vec3f
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Vetoes for a short viewing-position suggestion on the depth reader. The room
 * is an immutable, incomplete observation, never a clearance guarantee. The
 * caller must separately veto people already removed from the mesh stream.
 */
internal class ScanFooting(room: List<SpatialMeshChunkData>) {
    private class Block(val mesh: SpatialMeshChunkData, val low: Vec3f, val high: Vec3f)
    private val blocks = checked(room)

    // No second copy of the room or per-refresh ray tree. Never truncate the
    // input to fit a budget: a discarded face might be the only obstacle.
    private fun checked(room: List<SpatialMeshChunkData>): List<Block> {
        if (room.size !in 1..512) return emptyList()
        var vertices = 128_000
        var triangles = 160_000
        val result = ArrayList<Block>(room.size)
        for (m in room) {
            if (m.vertexCount !in 3..vertices || m.triangleCount !in 1..triangles ||
                m.positions.size % 3 != 0 || m.indices.size % 3 != 0 ||
                m.vertexSemantics.size != m.vertexCount || m.normals.size != m.positions.size ||
                m.indices.any { it !in 0 until m.vertexCount } ||
                m.positions.any { !coordinate(it) } || m.normals.any { !it.isFinite() }) return emptyList()
            vertices -= m.vertexCount
            triangles -= m.triangleCount
            val (lo, hi) = m.computeBounds()
            result.add(Block(m, lo, hi))
        }
        return result
    }

    private fun coordinate(v: Float) = v >= -64f && v <= 64f
    private fun valid(p: Vec3f) = coordinate(p.x) && coordinate(p.y) && coordinate(p.z)

    private inline fun clear(lo: Vec3f, hi: Vec3f,
                             accept: (SpatialMeshChunkData, Int, Vec3f, Vec3f, Vec3f) -> Boolean): Boolean {
        if (blocks.isEmpty()) return false
        var budget = 2048
        for (block in blocks) {
            if (block.high.x < lo.x || block.low.x > hi.x || block.high.z < lo.z || block.low.z > hi.z ||
                block.high.y < lo.y || block.low.y > hi.y) continue
            val m = block.mesh
            val p = m.positions
            val t = m.indices
            for (i in t.indices step 3) {
                val a = t[i]*3
                val b = t[i+1]*3
                val c = t[i+2]*3
                if (maxOf(p[a],p[b],p[c]) < lo.x || minOf(p[a],p[b],p[c]) > hi.x ||
                    maxOf(p[a+2],p[b+2],p[c+2]) < lo.z || minOf(p[a+2],p[b+2],p[c+2]) > hi.z ||
                    maxOf(p[a+1],p[b+1],p[c+1]) < lo.y || minOf(p[a+1],p[b+1],p[c+1]) > hi.y) continue
                if (--budget < 0 || !accept(m, i, Vec3f(p[a],p[a+1],p[a+2]),
                        Vec3f(p[b],p[b+1],p[b+2]), Vec3f(p[c],p[c+1],p[c+2]))) return false
            }
        }
        return true
    }

    fun floor(fromEye: Vec3f, toEye: Vec3f): Vec3f? {
        if (!valid(fromEye) || !valid(toEye)) return null
        val delta = toEye - fromEye
        if (abs(delta.y) > .05f || delta.x*delta.x + delta.z*delta.z > .35f*.35f) return null
        val x0 = min(fromEye.x, toEye.x)
        val x1 = max(fromEye.x, toEye.x)
        val z0 = min(fromEye.z, toEye.z)
        val z1 = max(fromEye.z, toEye.z)
        val y0 = min(fromEye.y, toEye.y)
        val y1 = max(fromEye.y, toEye.y)
        val lo = Vec3f(x0-.32f, y0-2.15f, z0-.32f)
        val hi = Vec3f(x1+.32f, y1+.30f, z1+.32f)
        val support = Support(x0-.24, x1+.24, z0-.24, z1+.24)
        var low = Float.POSITIVE_INFINITY
        var high = Float.NEGATIVE_INFINITY
        var height: Float? = null
        // The enclosing box intentionally also vetoes ambiguous corner hits.
        // PlaneAnchor can be a filled bounding rectangle over an opening.
        val usable = clear(lo, hi) { m, i, a, b, c ->
            if (m.id.startsWith("plane_")) return@clear false
            for (k in i..i+2) if (m.vertexSemantics[m.indices[k]] != SemanticCategory.FLOOR) return@clear false
            low = minOf(low, minOf(a.y,b.y,c.y))
            high = maxOf(high, maxOf(a.y,b.y,c.y))
            if (high-low > .025f || y1-low > 2.05f || y0-high < 1.20f) return@clear false
            val n = (b-a).cross(c-a)
            val area = side(a,b,c)
            if (abs(area) < 1e-7 || n.x*n.x + n.z*n.z > .0064*area*area) return@clear false
            // All floor and obstacle vetoes above apply to the full 32 cm margin.
            // Only faces touching the 24 cm support box can cover its interior.
            if (!support.touches(a,b,c)) return@clear true
            if (support.faces.size >= 1024) return@clear false
            // Positive winding in the x,z projection, independently per face.
            val face = if (area > 0) Face(a,b,c) else Face(a,c,b)
            support.faces.add(face)
            if (height == null) height = face.heightAt(toEye)
            true
        }
        val y = height ?: return null
        if (!usable || !support.continuous()) return null
        return Vec3f(toEye.x, y, toEye.z)
    }

    /** A measured target can sit a little behind its coarse room surface. */
    fun sight(eye: Vec3f, target: Vec3f): Boolean {
        if (!valid(eye) || !valid(target)) return false
        val ray = target - eye
        val length = ray.length()
        if (length !in .10f..5f) return false
        val d = ray * (1f - .03f/length)
        val end = eye + d
        val lo = Vec3f(min(eye.x,end.x), min(eye.y,end.y), min(eye.z,end.z))
        val hi = Vec3f(max(eye.x,end.x), max(eye.y,end.y), max(eye.z,end.z))
        return clear(lo, hi) { _, _, a, b, c ->
            val startSide = volume(a,b,c,eye)
            val endSide = volume(a,b,c,end)
            if (min(startSide,endSide) > 1e-10 || max(startSide,endSide) < -1e-10) return@clear true
            // Opposite edge signs separate the line from the triangle. Include
            // shared edges, either winding and ambiguous coplanar contacts.
            val s = volume(eye,end,a,b)
            val t = volume(eye,end,b,c)
            val r = volume(eye,end,c,a)
            minOf(s,t,r) < -1e-10 && maxOf(s,t,r) > 1e-10
        }
    }

    private class Face(val a: Vec3f, val b: Vec3f, val c: Vec3f) {
        fun heightAt(q: Vec3f): Float? {
            val u = side(b,c,q)
            val v = side(c,a,q)
            val w = side(a,b,q)
            if (minOf(u,v,w) < -1e-12) return null
            return ((u*a.y + v*b.y + w*c.y)/(u+v+w)).toFloat()
        }
    }

    // Clip a segment parameter to the half plane where a linear function
    // (values a and b at the two endpoints) is nonnegative.
    private class Span {
        var lo = 0.0
        var hi = 1.0
        fun reset() { lo = 0.0; hi = 1.0 }
        fun clip(a: Double, b: Double): Boolean {
            if (a < 0) {
                if (b <= 0) return false
                lo = max(lo, a/(a-b))
            } else if (b < 0) hi = min(hi, a/(a-b))
            return lo < hi
        }
    }

    /**
     * Given one supported interior point, any hole in the swept rectangle
     * exposes part of a triangle edge there. Require coverage on the OTHER
     * side of every such edge, over its entire clipped length. This catches
     * gaps between samples even with duplicate faces and accepts split seams.
     */
    private class Support(val x0: Double, val x1: Double, val z0: Double, val z1: Double) {
        val faces = ArrayList<Face>()
        private val edge = Span()
        private val overlap = Span()
        private var budget = 160_000

        fun touches(a: Vec3f, b: Vec3f, c: Vec3f) =
            maxOf(a.x,b.x,c.x) >= x0 && minOf(a.x,b.x,c.x) <= x1 &&
            maxOf(a.z,b.z,c.z) >= z0 && minOf(a.z,b.z,c.z) <= z1

        private data class Directed(val a: Vec3f, val b: Vec3f)

        fun continuous(): Boolean {
            if (faces.size > 96) {
                // All faces have the same projected winding. Exactly reversed
                // endpoints prove full coverage on the other side. No snapping
                // or gap tolerance. Keep the original bounded geometric test
                // for every unmatched edge, including split seams and holes.
                val edges = LinkedHashSet<Directed>()
                // The larger budget is for dense tessellation, not repeated
                // faces or several same-side owners of the same directed edge.
                fun add(a: Vec3f, b: Vec3f) = edges.add(Directed(a,b)) || faces.size <= 256
                for (f in faces) {
                    if (!add(f.a,f.b) || !add(f.b,f.c) || !add(f.c,f.a)) return false
                }
                for (e in edges) if (Directed(e.b,e.a) !in edges && !covered(e.a,e.b)) return false
                return true
            }
            for (f in faces) if (!covered(f.a,f.b) || !covered(f.b,f.c) || !covered(f.c,f.a)) return false
            return true
        }

        private fun covered(p: Vec3f, q: Vec3f): Boolean {
            edge.reset()
            if (!edge.clip(p.x-x0,q.x-x0) || !edge.clip(x1-p.x,x1-q.x) ||
                !edge.clip(p.z-z0,q.z-z0) || !edge.clip(z1-p.z,z1-q.z)) return true
            var start = edge.lo
            while (start < edge.hi - 1e-10) {
                var end = start
                for (f in faces) {
                    if (--budget < 0) return false
                    if (side(p,q,f.a) >= -1e-12 && side(p,q,f.b) >= -1e-12 &&
                        side(p,q,f.c) >= -1e-12) continue
                    overlap.reset()
                    if (!overlap.clip(side(f.a,f.b,p),side(f.a,f.b,q)) ||
                        !overlap.clip(side(f.b,f.c,p),side(f.b,f.c,q)) ||
                        !overlap.clip(side(f.c,f.a,p),side(f.c,f.a,q))) continue
                    if (overlap.lo <= start + 1e-10) end = max(end, overlap.hi)
                    if (end >= edge.hi - 1e-10) return true
                }
                if (end <= start) return false
                start = end
            }
            return true
        }
    }

    private companion object {
        fun volume(o: Vec3f, a: Vec3f, b: Vec3f, c: Vec3f): Double {
            val x = a.x.toDouble()-o.x
            val y = a.y.toDouble()-o.y
            val z = a.z.toDouble()-o.z
            val u = b.x.toDouble()-o.x
            val v = b.y.toDouble()-o.y
            val w = b.z.toDouble()-o.z
            return (y*w-z*v)*(c.x.toDouble()-o.x) + (z*u-x*w)*(c.y.toDouble()-o.y) +
                (x*v-y*u)*(c.z.toDouble()-o.z)
        }

        fun side(a: Vec3f, b: Vec3f, p: Vec3f): Double =
            (b.x.toDouble()-a.x)*(p.z.toDouble()-a.z) - (b.z.toDouble()-a.z)*(p.x.toDouble()-a.x)
    }
}
