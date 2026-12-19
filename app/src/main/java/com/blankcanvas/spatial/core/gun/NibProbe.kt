package com.blankcanvas.spatial.core.gun

import com.blankcanvas.spatial.core.mesh.Vec3f
import kotlin.math.abs
import kotlin.math.ceil

/** A measured front face. Board IDs and room groups belong to different namespaces. */
internal data class NibSurface(
    val distance: Float,
    val normal: Vec3f,
    val group: String,
    val board: Int = 0,
)

/** Preserve the distance-only API for other input paths and simple test fixtures. */
internal fun interface NibProbe : (Vec3f, Vec3f, Float) -> Float? {
    fun hit(o: Vec3f, d: Vec3f, limit: Float): NibSurface?

    override fun invoke(o: Vec3f, d: Vec3f, limit: Float): Float? = hit(o, d, limit)?.distance
}

internal fun NibProbe.target(o: Vec3f, d: Vec3f, limit: Float): NibTarget? {
    val face = hit(o, d, limit) ?: return null
    if (face.distance !in .05f..limit || face.normal.lengthSquared() !in .99f..1.01f) return null
    return NibTarget(o, o + d * face.distance, face)
}

internal class NibTarget(val origin: Vec3f, val point: Vec3f, val face: NibSurface) {
    /** This stronger plane test can relax the depth check on a compressed pen. */
    fun nearPlane(from: NibTarget): Boolean {
        val delta = point - from.point
        return face.normal.dot(from.face.normal) > .90f &&
            abs(delta.dot(face.normal)) <= .005f && abs(delta.dot(from.face.normal)) <= .005f
    }

    /** A smooth, known prop can turn visibly within a few centimetres. Check
     * the actual midpoint depth before extending a compressed stroke over it. */
    fun followsProp(from: NibTarget, probe: NibProbe): Boolean {
        if (!face.group.startsWith("atelier_") || face.group != from.face.group ||
            abs(face.distance - from.face.distance) > .006f || face.normal.dot(from.face.normal) <= .25f)
            return false
        val o = (origin + from.origin) * .5f
        val ray = (point + from.point) * .5f - o
        val depth = ray.length()
        if (depth < .05f) return false
        val mid = probe.hit(o, ray * (1f / depth), depth + .005f) ?: return false
        return mid.board == 0 && mid.group == face.group && abs(mid.distance - depth) <= .005f
    }

    /** Only veto uncertain motion. Never use an intermediate ray to invent a drawing sample. */
    fun continues(from: NibTarget, probe: NibProbe, touching: Boolean): Boolean {
        if (face.board != from.face.board) return false
        val board = face.board != 0
        val seam = face.group != from.face.group
        if (board && (seam || !nearPlane(from))) return false
        // Each authored prop is independent. Scan groups, in contrast, can be
        // contiguous tiles of the very same surface.
        val prop = face.group.startsWith("atelier_")
        if (seam && (prop || from.face.group.startsWith("atelier_"))) return false
        val delta = point - from.point
        val span = delta.length()
        if (touching && span > .080f) return false
        val step = prop && face.normal.dot(from.face.normal) > .995f &&
            abs(delta.dot(face.normal)) > .006f && abs(delta.dot(from.face.normal)) > .006f
        if (!seam && !step && (!touching || span <= .008f)) return true

        // A scanned surface may be corrugated. Keep the endpoint contact thresholds
        // unchanged and allow measured relief between them, but no holes or boards.
        fun between(t: Float): NibTarget? {
            val o = from.origin + (origin - from.origin) * t
            val ray = (from.point + delta * t) - o
            val depth = ray.length()
            if (depth < .05f) return null
            val tolerance = if (board) .004f else .042f
            val sample = probe.target(o,ray * (1f / depth),depth + tolerance) ?: return null
            val f = sample.face
            return sample.takeIf {
                f.board == face.board && (f.group == face.group || f.group == from.face.group) &&
                    f.distance >= depth - tolerance
            }
        }
        // Different scan tiles must actually meet, even if their normals happen to agree.
        if (seam) {
            if (span < .0005f) return false
            var a = from
            var b = this
            var low = 0f
            var high = 1f
            repeat(7) {
                val t = (low + high) * .5f
                val sample = between(t) ?: return false
                if (sample.face.group == from.face.group) { low = t; a = sample }
                else { high = t; b = sample }
            }
            if (a.point.distanceSquaredTo(b.point) > .002f * .002f) return false
        }
        // A parallel depth step is distinct from two sides of a corrugation.
        if (step) {
            val mid = between(.5f) ?: return false
            if (mid.face.normal.dot(face.normal) > .995f &&
                abs((mid.point - from.point).dot(face.normal) - .5f * delta.dot(face.normal)) > .003f)
                return false
        }
        val steps = ceil(span / .008f).toInt().coerceAtMost(10)
        for (i in 1 until steps) if (between(i.toFloat() / steps) == null) return false
        return true
    }
}
