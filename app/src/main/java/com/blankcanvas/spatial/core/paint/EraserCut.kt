package com.blankcanvas.spatial.core.paint

import com.blankcanvas.spatial.core.mesh.Vec3f
import kotlin.math.*

/**
 * Subtract a swept round tip from triangles near its boundary. All faces touched by a
 * sample share the same supporting planes, so a cut through a seam meets on both sides.
 * The two sides of a straight stroke are exact. Sixteen tangents bound each round end.
 */
internal class EraserCut {
    val candidates = java.util.BitSet()
    val kept = ArrayList<Vec3f>(48)
    private var polygon = ArrayList<Vec3f>(16)
    private var inside = ArrayList<Vec3f>(16)
    private val outside = ArrayList<Vec3f>(8)
    private val planes = FloatArray((16 * 5 + 2) * 4)
    private val distances = FloatArray(3 + planes.size/4)
    private val order = IntArray(planes.size/4)
    private val priority = FloatArray(order.size)
    private var offset = 0
    private var depth = Vec3f.UP
    private var heightOffset = 0f
    private var flatLimit = 0f
    private var margin = 0f
    private var previousAxis = Vec3f.ZERO
    private var previousEnd = Vec3f.ZERO
    private var straight = false

    fun begin(to: Contact, span: Vec3f, radius: Float, lift: Float) {
        candidates.clear()
        val normal = to.normal.normalized()
        val moving = span.lengthSquared() > 1e-8f
        val along = if (moving) span.normalized()
            else SurfacePaintBuffer.buildTangentBasis(normal).first
        straight = moving && along.dot(previousAxis) > .9998f &&
            previousEnd.distanceSquaredTo(to.pos+span) < 1e-8f
        previousAxis = if (moving) along else Vec3f.ZERO
        previousEnd = to.pos
        val cross = normal.cross(along)
        val side = if (cross.lengthSquared() > 1e-8f) cross.normalized()
            else SurfacePaintBuffer.buildTangentBasis(along).first
        depth = along.cross(side).normalized()
        offset = 0
        fun plane(x: Float, y: Float, z: Float) {
            planes[offset++] = x
            planes[offset++] = y
            planes[offset++] = z
            planes[offset++] = (x*to.pos.x + y*to.pos.y + z*to.pos.z) + radius +
                max(0f, x*span.x + y*span.y + z*span.z) +
                lift*max(0f, x*depth.x + y*depth.y + z*depth.z)
        }
        // The extra reach is only toward the raised ink, never behind the contact point.
        for (slope in SLOPES) {
            val scale = sqrt(1f-slope*slope)
            for (i in DIRECTIONS.indices) {
                val x = COS[i]*scale
                val y = SIN[i]*scale
                plane(along.x*x + side.x*y + depth.x*slope,
                    along.y*x + side.y*y + depth.y*slope,
                    along.z*x + side.z*y + depth.z*slope)
            }
        }
        plane(depth.x,depth.y,depth.z)
        plane(-depth.x,-depth.y,-depth.z)
        // The first tilted tangent starts at 30°. Within a quarter-radius of the
        // center plane it cannot restrict the equatorial polygon (tan(15°) > .25).
        heightOffset = depth.dot(to.pos) + lift*.5f
        flatLimit = radius*.25f + lift*.5f
        margin = minOf(.00035f, radius*.01f)
    }

    private fun height(p: Vec3f): Float =
        abs(depth.dot(p)-heightOffset)

    private fun distance(p: Vec3f, i: Int): Float =
        planes[i]*p.x + planes[i+1]*p.y + planes[i+2]*p.z - planes[i+3]

    // A moving end cap can leave a fan of hairline slivers. Only omit a fragment
    // entirely within 1% of the tip (at most .35 mm) of the final cut. Check every
    // relevant plane so a thin, long piece outside the eraser is always retained.
    private fun beyondEdge(a: Vec3f, b: Vec3f, c: Vec3f, count: Int): Boolean {
        for (j in 0 until count) {
            val i = order[j]
            if (distance(a,i)>margin || distance(b,i)>margin || distance(c,i)>margin) return true
        }
        return false
    }

    // Cut the strongest constraints first. Cutting a triangle at the rounded tip in
    // arbitrary plane order leaves a fan of unnecessary fragments outside the final arc.
    private fun boundary(a: Vec3f, b: Vec3f, c: Vec3f): Int {
        val flat = maxOf(height(a),height(b),height(c)) <= flatLimit
        val limit = if (flat) 16*4 else offset
        var count = 0
        for (i in 0 until limit step 4) {
            val da = distance(a,i)
            val db = distance(b,i)
            val dc = distance(c,i)
            if (minOf(da,db,dc) >= -EPS) return -1
            if (maxOf(da,db,dc) <= EPS) continue
            // The long sides are stable across a straight pass. Peel them off
            // before subdividing the rounded end that will move on next frame.
            val weight = if (straight && i < 8) Float.POSITIVE_INFINITY else da+db+dc
            var k = count++
            while (k>0 && weight>priority[k-1]) {
                priority[k] = priority[k-1]
                order[k] = order[k-1]
                k--
            }
            priority[k] = weight
            order[k] = i
        }
        return count
    }

    /** False leaves the original slot intact, including its cached history and color. */
    fun trim(a: Vec3f, b: Vec3f, c: Vec3f): Boolean {
        kept.clear()
        val count = boundary(a,b,c)
        if (count <= 0) return count == 0
        polygon.clear()
        polygon.add(a)
        polygon.add(b)
        polygon.add(c)
        for (index in 0 until count) {
            var p = order[index]
            val x = planes[p++]
            val y = planes[p++]
            val z = planes[p++]
            val limit = planes[p++]
            var lo = Float.POSITIVE_INFINITY
            var hi = Float.NEGATIVE_INFINITY
            for (i in polygon.indices) {
                val v = polygon[i]
                val d = x*v.x + y*v.y + z*v.z - limit
                distances[i] = if (abs(d)<EPS) 0f else d
                lo = min(lo, distances[i])
                hi = max(hi, distances[i])
            }
            // A shared edge or a tangent has no area. Repeating the same pass must not
            // split the faces again or create an undo step.
            if (lo >= 0f) return false
            if (hi <= 0f) continue
            inside.clear()
            outside.clear()
            var previous = polygon.last()
            var before = distances[polygon.lastIndex]
            for (i in polygon.indices) {
                val point = polygon[i]
                val d = distances[i]
                if (before*d < 0f) {
                    val cut = previous + (point-previous)*(before/(before-d))
                    inside.add(cut)
                    outside.add(cut)
                }
                if (d <= 0f) inside.add(point)
                if (d >= 0f) outside.add(point)
                previous = point
                before = d
            }
            for (i in 2 until outside.size) {
                if (hasArea(outside[0],outside[i-1],outside[i]) &&
                    beyondEdge(outside[0],outside[i-1],outside[i],count)) {
                    kept.add(outside[0])
                    kept.add(outside[i-1])
                    kept.add(outside[i])
                }
            }
            val swap = polygon
            polygon = inside
            inside = swap
        }
        for (i in 2 until polygon.size) {
            if (hasArea(polygon[0],polygon[i-1],polygon[i])) return true
        }
        return false
    }

    private fun hasArea(a: Vec3f, b: Vec3f, c: Vec3f) =
        (b-a).cross(c-a).lengthSquared() > 1e-16f

    private companion object {
        const val EPS = .000002f
        val SLOPES = floatArrayOf(0f, .5f, -.5f, .8660254f, -.8660254f)
        val DIRECTIONS = intArrayOf(4,12,0,8,2,6,10,14,1,3,5,7,9,11,13,15)
        val COS = FloatArray(16) { cos(DIRECTIONS[it]*PI/8).toFloat() }
        val SIN = FloatArray(16) { sin(DIRECTIONS[it]*PI/8).toFloat() }
    }
}
