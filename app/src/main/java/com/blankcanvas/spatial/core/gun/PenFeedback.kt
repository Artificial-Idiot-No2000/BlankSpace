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
    private var wrote = false
    fun reset() { resting = 0f; wrote = false }

    // The trigger may be down while the editor refuses the entire sample.
    // Preserve a real write between successive samples and while resting in place.
    fun fingerSample(before: Int, after: Int, blocked: Boolean) {
        if (blocked) wrote = false
        else if (after > before) wrote = true
    }

    fun update(surface: Boolean, held: Boolean, distance: Float, limit: Float, dt: Float,
               finger: Boolean = false): PenCue {
        val reach = if (finger) HandTool.FINGER.reach else HandTool.PEN.reach
        val valid = surface && distance > 0f && distance <= limit + .0001f &&
            distance <= reach + (if (finger) NibContact.LIFT else NibContact.APPROACH) + .0001f
        if (!finger || !valid || !held || distance < reach + NibContact.MIN_GAP) wrote = false
        val contact = if (finger) wrote else held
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
    }
}
