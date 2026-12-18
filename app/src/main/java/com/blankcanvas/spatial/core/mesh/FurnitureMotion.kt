package com.blankcanvas.spatial.core.mesh

import kotlin.math.*

/** A pose maps the original room coordinates to the observed room coordinates, in metres.
 * Never integrate frame deltas into the artwork. Every estimate starts with the locked geometry. */
internal data class FurniturePose(
    val x: Float, val y: Float, val z: Float, val w: Float, val offset: Vec3f,
) {
    fun rotate(point: Vec3f): Vec3f {
        val axis = Vec3f(x,y,z)
        val t = axis.cross(point) * 2f
        return point + t * w + axis.cross(t)
    }

    fun place(point: Vec3f) = rotate(point) + offset

    fun similarity(other: FurniturePose) = abs(x*other.x + y*other.y + z*other.z + w*other.w)

    fun toward(other: FurniturePose, t: Float, pivot: Vec3f): FurniturePose {
        val a = 1f - t
        val b = if (x*other.x + y*other.y + z*other.z + w*other.w < 0) -t else t
        val qx = x*a + other.x*b
        val qy = y*a + other.y*b
        val qz = z*a + other.z*b
        val qw = w*a + other.w*b
        val n = sqrt(qx*qx+qy*qy+qz*qz+qw*qw)
        // Interpolate the observed centre. Blending room-space translation directly
        // would make a rotating chair swing in an arc about the room origin.
        val rotation = FurniturePose(qx/n,qy/n,qz/n,qw/n,Vec3f.ZERO)
        val center = place(pivot)*a + other.place(pivot)*t
        return rotation.copy(offset = center - rotation.rotate(pivot))
    }

    companion object {
        val IDENTITY = FurniturePose(0f,0f,0f,1f,Vec3f.ZERO)
    }
}

/** Absolute orientation by Horn's quaternion method. Input consists of corresponding, widely
 * separated landmarks, never the centroid of an arbitrary SDK mesh block. No scale or reflection. */
internal class RigidLandmarks(val points: List<Vec3f>) {
    val center = points.fold(Vec3f.ZERO, Vec3f::plus) * (1f / points.size.coerceAtLeast(1))
    private val centered = points.map { it - center }
    private val axis = centered.maxByOrNull { it.lengthSquared() } ?: Vec3f.ZERO
    val usable = points.size in 4..64 && axis.lengthSquared() >= .0025f &&
        centered.any { axis.cross(it).lengthSquared() >= axis.lengthSquared() * .000625f }

    fun fit(observed: List<Vec3f>): FurniturePose? {
        if (!usable || observed.size != points.size) return null
        val to = observed.fold(Vec3f.ZERO, Vec3f::plus) * (1f / observed.size)
        if (!to.lengthSquared().isFinite()) return null
        val m = DoubleArray(9)
        for (i in observed.indices) {
            val a = centered[i]
            val b = observed[i] - to
            m[0] += a.x*b.x.toDouble(); m[1] += a.x*b.y.toDouble(); m[2] += a.x*b.z.toDouble()
            m[3] += a.y*b.x.toDouble(); m[4] += a.y*b.y.toDouble(); m[5] += a.y*b.z.toDouble()
            m[6] += a.z*b.x.toDouble(); m[7] += a.z*b.y.toDouble(); m[8] += a.z*b.z.toDouble()
        }
        val n = doubleArrayOf(
            m[0]+m[4]+m[8], m[5]-m[7], m[6]-m[2], m[1]-m[3],
            m[5]-m[7], m[0]-m[4]-m[8], m[1]+m[3], m[2]+m[6],
            m[6]-m[2], m[1]+m[3], m[4]-m[0]-m[8], m[5]+m[7],
            m[1]-m[3], m[2]+m[6], m[5]+m[7], m[8]-m[0]-m[4],
        )
        // Symmetric Jacobi diagonalization also handles 180-degree turns and planar objects.
        val v = DoubleArray(16) { if (it % 5 == 0) 1.0 else 0.0 }
        for (pass in 0 until 10) {
            var changed = false
            for (p in 0..2) for (q in p+1..3) {
                val pq = n[4*p+q]
                if (abs(pq) < 1e-12) continue
                changed = true
                val angle = .5 * atan2(2*pq,n[5*q]-n[5*p])
                val c = cos(angle)
                val s = sin(angle)
                for (i in 0..3) {
                    val ip = 4*i+p
                    val iq = 4*i+q
                    val a = n[ip]; val b = n[iq]
                    n[ip] = c*a-s*b; n[iq] = s*a+c*b
                    val d = v[ip]; val e = v[iq]
                    v[ip] = c*d-s*e; v[iq] = s*d+c*e
                }
                for (i in 0..3) {
                    val a = n[p*4+i]; val b = n[q*4+i]
                    n[p*4+i] = c*a-s*b; n[q*4+i] = s*a+c*b
                }
            }
            if (!changed) break
        }
        val k = (0..3).maxBy { n[it*5] }
        val r = FurniturePose(v[4+k].toFloat(),v[8+k].toFloat(),v[12+k].toFloat(),v[k].toFloat(),Vec3f.ZERO)
        val pose = r.copy(offset = to - r.rotate(center))
        var sum = 0f
        for (i in points.indices) {
            val error = pose.place(points[i]).distanceSquaredTo(observed[i])
            if (!error.isFinite() || error > .042f*.042f) return null
            sum += error
        }
        return pose.takeIf { sum <= points.size * .018f*.018f }
    }
}

/** Do not guess which chair it is. Require the selected source, a verified rest pose, a
 * rigid fit and continuity. Recover only near the last accepted pose, after two good updates. */
internal class FurnitureFollower(val source: String, val reference: RigidLandmarks) {
    var pose = FurniturePose.IDENTITY
        private set
    var visible = false
        private set
    private var seen = false
    private var candidate: FurniturePose? = null
    private var lastMs = -1L
    fun lost() {
        visible = false
        candidate = null
    }

    fun expire(now: Long): Boolean {
        if (!visible || lastMs < 0L || now - lastMs <= 1800L) return false
        lost()
        return true
    }

    fun observe(id: String, points: List<Vec3f>?, ms: Long): Boolean {
        if (id != source || ms < lastMs || ms == lastMs && points != null) return false
        expire(ms)
        lastMs = ms
        val fit = points?.let(reference::fit)
        val center = reference.center
        if (fit == null || fit.similarity(pose) < (if (visible) .92388f else .99f) ||
            pose.place(center).distanceSquaredTo(fit.place(center)) >
                (if (visible) .36f*.36f else .055f*.055f)) {
            lost()
            return false
        }
        if (!visible && seen) {
            val prev = candidate
            candidate = fit
            if (prev == null || prev.similarity(fit) < .998f ||
                prev.place(center).distanceSquaredTo(fit.place(center)) > .035f*.035f) return false
        }
        seen = true
        visible = true
        candidate = null
        if (pose.place(center).distanceSquaredTo(fit.place(center)) > .0025f*.0025f ||
            pose.similarity(fit) < .99999f) pose = fit
        return true
    }
}
