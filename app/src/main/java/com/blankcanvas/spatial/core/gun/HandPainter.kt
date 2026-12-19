package com.blankcanvas.spatial.core.gun

import com.blankcanvas.spatial.core.mesh.Vec3f

/** Contact needs an approach, a short confirmation, and more travel to lift than to land.
 * Reappearing inside a surface, crossing a silhouette, or tracking through it cannot press. */
internal class NibContact {
    private var armed = false
    private var since = -1L
    private var down = false
    private var lastPenGap = 0f

    fun clear() {
        armed = false
        since = -1L
        down = false
        lastPenGap = 0f
    }

    val touching get() = since >= 0L || down

    fun update(gap: Float?, now: Long, pen: Boolean = false, approached: Boolean = false): Boolean {
        // An approach can carry in only from a validated direct-contact pose.
        // It transfers clearance, never a touch time, compression or a press.
        if (approached) armed = true
        // Allow the virtual 10 cm extension to sink a little farther only
        // during a measured stroke. A sudden foreground step still ends it.
        val minGap = if (pen && down) (lastPenGap - .016f).coerceIn(-.050f, MIN_GAP) else MIN_GAP
        when {
            gap == null || gap !in minGap..APPROACH -> clear()
            gap > LIFT -> {
                clear()
                armed = true
            }
            armed && gap <= .010f -> {
                if (since < 0L) since = now
                if (now - since >= 14L) down = true
            }
            // A small outward wobble can keep a pending touch alive but never
            // confirm one. Both press samples must still be within 10 mm.
            !down && (!pen || gap > .014f || now - since > 36L) -> since = -1L
        }
        if (pen && down && gap != null) lastPenGap = gap
        return down
    }

    companion object {
        const val MIN_GAP = -.033f
        const val APPROACH = .075f
        const val LIFT = .023f
    }
}

/** One recognizer per physical hand. Rendering a saved pose twice is not a new observation. */
internal class HandPainter {
    private val gun = HandGun()
    private val aim = HandAim()
    private val nib = NibContact()
    private var last = -1L
    private var result: HandBarrel? = null
    private var mode = HandTool.GUN
    private var inAir = false
    private var hybrid = false
    private var contactOwnsPress = false
    private var penApproach: Vec3f? = null
    private var compressedHit: Vec3f? = null

    fun clear() {
        penApproach = null
        compressedHit = null
        gun.clear()
        aim.clear()
        nib.clear()
        last = -1L
        result = null
        contactOwnsPress = false
    }

    // No barrel is returned while UI suppression is in force. Discard even
    // an unconfirmed press so holding through the guard cannot paint later.
    fun prepareReleased(
        hand: GunHand?, now: Long, tool: HandTool, airOnly: Boolean, allowAir: Boolean,
        wrist: Vec3f? = null,
        measure: (Vec3f, Vec3f, Float) -> Float?,
    ) {
        val pose = track(hand, now, tool, airOnly, allowAir, wrist, measure = measure)
        // A partial warm-up during the UI guard cannot prime a later contact.
        penApproach = null
        if (gun.triggerClosing || nib.touching || pose?.firing == true) clear()
    }

    // Only apply the extra tolerance to nearby, measured targets. Reject a
    // shift of more than 4 cm overall or 12 mm along the pen axis.
    private fun samePenTarget(from: Vec3f, point: Vec3f, direction: Vec3f): Boolean {
        val change = point - from
        return change.lengthSquared() <= .0016f && kotlin.math.abs(change.dot(direction)) <= .012f
    }

    fun track(
        hand: GunHand?, now: Long, tool: HandTool, airOnly: Boolean, allowAir: Boolean,
        wrist: Vec3f? = null,
        guardRelease: Boolean = false,
        measure: (Vec3f, Vec3f, Float) -> Float?,
    ): HandBarrel? {
        if (hand == null) {
            clear()
            return null
        }
        if (tool != mode || airOnly != inAir || allowAir != hybrid || now < last || now - last > 105L) clear()
        if (now == last) return result
        last = now
        mode = tool
        inAir = airOnly
        hybrid = allowAir
        val direct = tool == HandTool.FINGER || tool == HandTool.PEN
        val surfaceFinger = tool == HandTool.FINGER && !airOnly && !allowAir
        val pose = gun.track(hand, now, pointOnly = direct && !airOnly && !allowAir,
            guardRelease = guardRelease && tool == HandTool.GUN, surfaceFinger = surfaceFinger)
        if (pose == null) {
            // The first 75 ms can contain the entire approach. Remember a
            // measured front clearance only, never a press or its dwell time.
            val before = penApproach
            penApproach = null
            compressedHit = null
            if (gun.preparing && (surfaceFinger || tool == HandTool.PEN && !airOnly)) {
                val d = hand.index.chord.normalized()
                val o = hand.index.tip - d * FINGER_DEPTH
                val distance = measure(o, d, tool.reach + NibContact.APPROACH)
                if (distance != null && distance - tool.reach in NibContact.MIN_GAP..NibContact.APPROACH) {
                    val point = o + d * distance
                    penApproach = if (distance - tool.reach > NibContact.LIFT) point
                        else before?.takeIf { samePenTarget(it, point, d) }
                }
            }
            aim.clear()
            nib.clear()
            contactOwnsPress = false
            result = null
            return null
        }
        val gap = if (tool == HandTool.GUN || airOnly) null else measure(pose.origin, pose.direction, tool.reach + NibContact.APPROACH)
            ?.minus(tool.reach)
        val before = penApproach
        penApproach = null
        val approached = before != null && gap != null &&
            samePenTarget(before, pose.origin + pose.direction * (tool.reach + gap), pose.direction)
        val pen = tool == HandTool.PEN
        val previous = compressedHit
        val point = if (pen && gap != null && gap < 0f)
            pose.origin + pose.direction * (tool.reach + gap) else null
        val discontinuity = point != null && gap != null && gap < NibContact.MIN_GAP &&
            (previous == null || !samePenTarget(previous, point, pose.direction))
        val touch = nib.update(if (discontinuity) null else gap, now, pen, approached)
        compressedHit = if (touch) point else null
        // Closing the thumb while touching a board must not shoot past its edge on lift.
        contactOwnsPress = touch || contactOwnsPress && gun.triggerClosing
        val fire = pose.firing && !contactOwnsPress
        result = if (tool == HandTool.GUN || tool == HandTool.MIXED && (gap == null || fire)) {
            val stable = aim.update(hand, wrist, now, pose)
            if (stable == null) {
                // Bad geometry during a press is tracking loss, not a release and repress.
                gun.clear()
                aim.clear()
                nib.clear()
                contactOwnsPress = false
                null
            } else if (fire == pose.firing) stable else stable.copy(firing = false)
        } else {
            // Exact touch uses the finger pad, never a delayed far-field estimate.
            aim.clear()
            pose.copy(tool = if (tool == HandTool.MIXED) HandTool.FINGER else tool,
                firing = touch || (airOnly || allowAir && gap == null) && fire)
        }
        return result
    }
}

/** Only the free hand may resize a drag. A pinch alone never creates a stroke. */
internal class AssistPinch {
    private var since = -1L
    private var held = false
    private var last = -1L

    fun update(hand: GunHand?, now: Long): Vec3f? {
        if (now < last || now - last > 105L) {
            since = -1L
            held = false
        }
        last = now
        val width = hand?.width
        if (hand == null || width == null || width !in .032f.. .126f || !hand.index.valid(width) ||
            (hand.thumb - hand.index.tip).length() / width !in 0f..(if (held) .54f else .32f)) {
            since = -1L
            held = false
            return null
        }
        if (since < 0L) since = now
        if (now - since < 45L) return null
        held = true
        return (hand.index.tip + hand.thumb) * .5f
    }
}

/** After a hand/controller switch or a lost controller, require a real trigger-up sample. */
internal class ControllerTriggerGate {
    private var owner: Boolean? = null
    private var armed = false

    fun sample(left: Boolean?, held: Boolean?): Boolean {
        if (owner != left || held == null) {
            owner = left
            armed = false
        }
        if (left != null && held == false) armed = true
        return armed && held == true
    }
}
