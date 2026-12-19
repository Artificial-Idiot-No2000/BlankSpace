package com.blankcanvas.spatial.core.gun

import com.blankcanvas.spatial.core.mesh.Vec3f

/** Metres for the ring radius. The existing centre sphere has a 10 mm radius. */
internal enum class PenCue(val radius: Float, val dotX: Float, val dotY: Float) {
    NONE(0f, 0f, 0f),
    APPROACH(.016f, .001f, .001f),
    CONTACT(.0105f, .65f, .65f),
    LIFT(.014f, .86f, .17f),
}

/** One per hand. This only selects artwork. It never arms, prolongs or starts a stroke. */
internal class PenFeedback {
    private var resting = 0f
    private var writer: HandTool? = null
    private var writtenAt: Vec3f? = null
    private fun forgetInk() { writer = null; writtenAt = null }
    fun reset() { resting = 0f; forgetInk() }

    // Called only for an attempted write, never for frames skipped by the trigger.
    // A resting nib may add no triangles. Keep the last actual write as the anchor
    // so a series of individually tiny rejected moves cannot carry it across a wall.
    fun fingerSample(before: Int, after: Int, blocked: Boolean, pose: HandBarrel? = null) {
        val tool = pose?.tool ?: HandTool.FINGER
        val point = pose?.contactPoint
        val anchor = writtenAt
        when {
            blocked || after < before || tool != HandTool.FINGER && tool != HandTool.PEN ||
                pose != null && (!pose.firing || point == null || !point.lengthSquared().isFinite()) -> forgetInk()
            after > before -> { writer = tool; writtenAt = point }
            writer != tool || point != null && (anchor == null ||
                point.distanceSquaredTo(anchor) > .008f * .008f) -> forgetInk()
        }
    }

    fun update(surface: Boolean, held: Boolean, distance: Float, limit: Float, dt: Float,
               finger: Boolean = false, surfacePen: Boolean = false): PenCue {
        val reach = if (finger) HandTool.FINGER.reach else HandTool.PEN.reach
        val valid = surface && distance > 0f && distance <= limit + .0001f &&
            distance <= reach + (if (finger) NibContact.LIFT else NibContact.APPROACH) + .0001f
        val proof = finger || surfacePen
        // Accepted PEN strokes may compress by 50 mm. Entry is still controlled by NibContact.
        val minGap = if (finger) NibContact.MIN_GAP else -.050f
        val tool = if (finger) HandTool.FINGER else HandTool.PEN
        if (!proof || !valid || !held || writer != tool || distance < reach + minGap - .0001f ||
            distance > reach + NibContact.LIFT + .0001f) forgetInk()
        val contact = if (proof) writer != null else held
        // Never flash a lift instruction during ordinary press confirmation.
        val restingGap = if (finger) .010f else TIP_RADIUS
        resting = if (valid && !held && distance <= reach + restingGap)
            (resting + dt).coerceAtMost(.14f) else 0f
        return when {
            !valid -> PenCue.NONE
            contact -> PenCue.CONTACT
            resting >= .14f -> PenCue.LIFT
            else -> PenCue.APPROACH
        }
    }

    companion object {
        const val TIP_RADIUS = .0054f

        // An inhibited hold remains down until release even when the UI is closed.
        fun canShowInk(trigger: BarrelTrigger, allowed: Boolean, ready: Boolean,
                       permissionOpen: Boolean, writable: Boolean): Boolean =
            !trigger.inhibited && allowed && ready && !permissionOpen && writable
    }
}
