package com.blankcanvas.spatial.core.paint

import com.blankcanvas.spatial.core.mesh.Vec3f
import kotlin.math.abs
import kotlin.math.max

/** Bound the work for a single input event. The live endpoint is handled separately. */
internal object MotionSamples {
    const val LIMIT = 12

    fun index(slot: Int, size: Int): Int =
        if (size <= LIMIT) slot else ((2L * slot + 1L) * size / (2 * LIMIT)).toInt()

    fun fresh(last: Long, time: Long, end: Long): Boolean =
        time > last && time < end && end - time <= 800L

    /**
     * Prefer a recorded 3D location. Some emulator builds only attach XY to older samples.
     * In that case a common depth is safe only for a flat run. The room raycast then verifies
     * each proposed hit, including on transitions from a wall to an occluding object.
     */
    fun location(
        start: Vec3f, end: Vec3f, recorded: Vec3f?, dx: Float, dy: Float, screen: Boolean,
    ): Vec3f? {
        if (recorded != null && recorded.x.isFinite() && recorded.y.isFinite() &&
            recorded.z.isFinite() && recorded.z != 0f) return recorded
        if (!screen || !dx.isFinite() || !dy.isFinite() || !end.z.isFinite() || !start.z.isFinite()) return null
        if (abs(start.z - end.z) > max(.002f, .002f * abs(end.z))) return null
        return Vec3f(end.x + dx, end.y + dy, end.z)
    }
}
