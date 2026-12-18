package com.blankcanvas.spatial.ui.stage

import com.blankcanvas.spatial.core.mesh.Vec3f

/** A UI press keeps ownership until UP. A missing UP must not poison a later DOWN. */
internal class StrokeGuard {
    private val held = HashSet<Long>()

    fun capture(id: Long) { held.add(id) }
    fun captured(id: Long) = held.isNotEmpty() && id in held

    fun observe(id: Long, wasPressed: Boolean, pressed: Boolean) {
        if (held.isNotEmpty() && (!wasPressed || !pressed)) held.remove(id)
    }

    companion object {
        // PICO position3d() substitutes screen XY with z=0 if spatial data is absent.
        // Such an XY value is not a point in the picking shell's coordinate system.
        fun screenPoint(x: Float, y: Float, z: Float): Vec3f? =
            if (z != 0f && x.isFinite() && y.isFinite() && z.isFinite()) Vec3f(x, y, z) else null
    }
}
