package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.Vec3f
import kotlin.math.*

internal enum class CuePhase { MOVE, AIM, HOLD, DONE }

/** The only data sent to the panel. No scene or eye coordinates are logged or saved. */
internal data class ScanCue(
    val phase: CuePhase,
    val lateralCm: Int = 0,
    val forwardCm: Int = 0,
    val yawDeg: Int = 0,
    val pitchDeg: Int = 0,
    val targetCm: Int = 0,
    val hasStation: Boolean = false,
)

/** A frozen observation in tracking space. A new head pose changes the bearings,
 * never the intended station or target. Only the depth reader certifies DONE. */
internal class WalkWaypoint(
    val target: Vec3f,
    val station: Vec3f?,
    val desiredEye: Vec3f,
    val at: Long,
    val arrived: Boolean,
    val confirmed: Boolean,
) {
    override fun toString() = "WalkWaypoint(station=${station != null},confirmed=$confirmed)"

    /** Compute in the horizontal head frame, not the pitched viewing plane.
     * A positive yaw means right. Near the floor use the right axis to avoid
     * a 180 degree flip as the user glances down at the circle. */
    fun read(p: DepthPose?, now: Long): ScanCue? {
        if (p == null || !p.valid() || now - p.ms !in 0..120 || now - at !in 0..520 ||
            p.ms < at || p.up.y < .04f || abs(p.right.y) > .42f) return null
        val right = lateral(p)
        val ahead = Vec3f(right.z, 0f, -right.x)
        val d = target - p.eye
        val range = d.length()
        if (range !in .45f..4.15f) return null
        val yaw = atan2(d.dot(right), d.dot(ahead)) * DEG
        val pitch = (atan2(d.y, hypot(d.x,d.z)) - asin(p.forward.y.coerceIn(-1f,1f))) * DEG
        val shift = desiredEye - p.eye
        val leftRight = shift.dot(right)
        val forward = shift.dot(ahead)
        val away = hypot(shift.x,shift.z)
        val move = !confirmed && station != null && away > if (arrived) .125f else .076f
        if (abs(yaw) > 68f || abs(pitch) > 85f || away > .42f ||
            (move && (forward < -.052f || away > .35f))) return null
        val onTarget = d.dot(p.forward) >= range * .99756f
        val phase = when {
            confirmed -> CuePhase.DONE
            move -> CuePhase.MOVE
            onTarget -> CuePhase.HOLD
            else -> CuePhase.AIM
        }
        fun degrees(value: Float) = if (abs(value) < 1.5f) 0 else value.roundToInt()
        fun centimetres(value: Float) = if (abs(value) < .023f) 0 else 2 * (value * 50f).roundToInt()
        return ScanCue(phase, if (move) centimetres(leftRight) else 0,
            if (move) centimetres(forward.coerceAtLeast(0f)) else 0,
            if (phase == CuePhase.AIM) degrees(yaw) else 0,
            if (phase == CuePhase.AIM) degrees(pitch) else 0,
            5 * (range * 20f).roundToInt(), station != null)
    }

    // Both rings are stationary while the head moves. They are concentric
    // only from the intended view. The offset keeps the gold ring off the wall.
    private val view = target - desiredEye
    val mark = target - view.normalized() * min(.075f, view.length() * .07f)
    val sightRing: Vec3f? = if (station != null && !confirmed && view.length() in 1.10f..4.0f)
        desiredEye + view.normalized() * min(1.05f, max(.70f,view.length()*.48f)) else null

    companion object {
        private const val DEG = 57.29578f
        fun lateral(p: DepthPose) = if (abs(p.forward.y) < .94f)
            Vec3f(-p.forward.z,0f,p.forward.x).normalized()
        else Vec3f(p.right.x,0f,p.right.z).normalized()
    }
}
