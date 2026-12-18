package com.blankcanvas.spatial.core.gun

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
    fun reset() { resting = 0f }

    fun update(surface: Boolean, held: Boolean, distance: Float, limit: Float, dt: Float): PenCue {
        // The passive cursor may be cached from the previous tool or be a synthetic air point.
        val valid = surface && distance > 0f && distance <= limit + .0001f &&
            distance <= HandTool.PEN.reach + NibContact.APPROACH + .0001f
        // Do not flash the lift hint during ordinary touch confirmation. Lose contact immediately.
        resting = if (valid && !held && distance <= HandTool.PEN.reach + TIP_RADIUS)
            (resting + dt).coerceAtMost(.14f) else 0f
        return when {
            !valid -> PenCue.NONE
            held -> PenCue.CONTACT
            resting >= .14f -> PenCue.LIFT
            else -> PenCue.APPROACH
        }
    }

    companion object {
        const val TIP_RADIUS = .0054f
    }
}
