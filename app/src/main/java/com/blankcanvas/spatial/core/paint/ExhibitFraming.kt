package com.blankcanvas.spatial.core.paint

import com.blankcanvas.spatial.core.mesh.Vec3f
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Initial framing only. Keep the bottom of the model above the head-anchored
 * controls while looking forward. Zoom, free rotation and life size stay manual. */
internal object ExhibitFraming {
    const val DEPTH = 1.07f
    const val DROP = .03f
    const val DEFAULT_SPAN = .64f
    private const val SLOPE = .32f // tan(17.7 degrees), above the control strip

    fun initialSpan(extent: Vec3f, span: Float, yaw: Float, pitch: Float): Float {
        // Rotation is Y * X, as in ExhibitViewer.pose. At a point (x,y,z)
        // after rotation, downward slope = (DROP - s*y) / (DEPTH - s*z).
        // Maximise SLOPE*z - y over the centred box without visiting vertices.
        val sy = sin(yaw)
        val cy = cos(yaw)
        val sp = sin(pitch)
        val cp = cos(pitch)
        val support = .5f * (abs(SLOPE * sy) * extent.x +
            abs(SLOPE * cy * sp - cp) * extent.y +
            abs(SLOPE * cy * cp + sp) * extent.z)
        if (support <= 0f) return DEFAULT_SPAN
        return min(DEFAULT_SPAN, (SLOPE * DEPTH - DROP) * span / support)
    }
}
