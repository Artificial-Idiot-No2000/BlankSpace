package com.blankcanvas.spatial.core

import com.blankcanvas.spatial.core.mesh.Vec3f
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** Read-only transform of the virtual studio. Model data stays at its authored scale. */
internal data class DioramaPose(val center: Vec3f, val size: Float, val yaw: Float) {
    val translation get() = center - turn(PIVOT, yaw) * size
    fun point(p: Vec3f) = translation + turn(p, yaw) * size

    companion object {
        val PIVOT = Vec3f(0f, 1.45f, -.55f)
        fun turn(p: Vec3f, yaw: Float): Vec3f {
            val c = cos(yaw)
            val s = sin(yaw)
            return Vec3f(c*p.x + s*p.z, p.y, c*p.z - s*p.x)
        }
    }
}

/** Move about the midpoint of the two pinches. Keep the floor level and rebase on regrip. */
internal class AtelierDiorama {
    private var front = Vec3f(0f,0f,-1f)
    private var home = Vec3f.ZERO
    var pose: DioramaPose? = null
        private set
    private var start: DioramaPose? = null
    private var from = Vec3f.ZERO
    private var span = Vec3f.ZERO
    private var previousL = Vec3f.ZERO
    private var previousR = Vec3f.ZERO
    private var last = -1L
    private var controllers = false

    fun reset(eye: Vec3f, forward: Vec3f) {
        if (!eye.valid() || !forward.valid()) return
        val flat = Vec3f(forward.x, 0f, forward.z)
        front = if (flat.lengthSquared() > .01f) flat.normalized() else Vec3f(0f,0f,-1f)
        home = eye + front*1.12f - Vec3f.UP*.27f
        // Show the open arcade instead of the solid rear wall when first placed.
        pose = DioramaPose(home, .093f, atan2(-front.x,-front.z) + kotlin.math.PI.toFloat())
        release()
    }

    fun close() {
        release()
        pose = null
    }

    fun release() {
        start = null
        last = -1L
    }

    fun adjust(factor: Float, radians: Float) {
        val before = pose ?: return
        if (!factor.isFinite() || factor <= 0f || !radians.isFinite()) return
        release()
        pose = before.copy(size = (before.size*factor).coerceIn(.045f,.36f), yaw = before.yaw + radians)
    }

    fun update(left: Vec3f?, right: Vec3f?, grips: Boolean, now: Long) {
        val current = pose ?: return
        if (left == null || right == null || !left.valid() || !right.valid()) return release()
        val delta = right - left
        if (delta.lengthSquared() !in .0144f..2.56f || delta.x*delta.x + delta.z*delta.z < .0064f) return release()
        val mid = (left + right)*.5f
        val before = start
        if (before == null || controllers != grips || now - last !in 0L..150L ||
            left.distanceSquaredTo(previousL) > .0361f || right.distanceSquaredTo(previousR) > .0361f) {
            controllers = grips
            start = current
            span = delta
            from = mid
        } else {
            val yaw = atan2(span.z*delta.x - span.x*delta.z, span.x*delta.x + span.z*delta.z)
            val size = (before.size * delta.length() / span.length()).coerceIn(.045f,.36f)
            val pivot = mid + DioramaPose.turn(before.center - from, yaw) * (size / before.size)
            val offset = pivot - home
            val radius = offset.length()
            val center = if (radius > .60f) home + offset*(.60f/radius) else pivot
            if (center.distanceSquaredTo(current.center) > .000004f ||
                kotlin.math.abs(size - current.size) > .00035f ||
                kotlin.math.abs(before.yaw + yaw - current.yaw) > .0035f)
                pose = DioramaPose(center, size, before.yaw + yaw)
        }
        last = now
        previousL = left
        previousR = right
    }

    private fun Vec3f.valid() = x.isFinite() && y.isFinite() && z.isFinite() && lengthSquared() < 10_000f
}
