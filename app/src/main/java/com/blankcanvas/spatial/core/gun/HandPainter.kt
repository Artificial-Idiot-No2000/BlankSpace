package com.blankcanvas.spatial.core.gun

import com.blankcanvas.spatial.core.mesh.Vec3f

/** Contact needs an approach, a short confirmation, and more travel to lift than to land.
 * Reappearing inside a surface, crossing a silhouette, or tracking through it cannot press. */
internal class NibContact {
    private var armed = false
    private var since = -1L
    private var down = false

    fun clear() {
        armed = false
        since = -1L
        down = false
    }

    fun update(gap: Float?, now: Long): Boolean {
        when {
            gap == null || gap !in -.033f..APPROACH -> clear()
            gap > LIFT -> {
                clear()
                armed = true
            }
            armed && gap <= .010f -> {
                if (since < 0L) since = now
                if (now - since >= 14L) down = true
            }
            !down -> since = -1L
        }
        return down
    }

    companion object {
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

    fun clear() {
        gun.clear()
        aim.clear()
        nib.clear()
        last = -1L
        result = null
        contactOwnsPress = false
    }

    fun track(
        hand: GunHand?, now: Long, tool: HandTool, airOnly: Boolean, allowAir: Boolean,
        wrist: Vec3f? = null,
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
        val pose = gun.track(hand, now, pointOnly = direct && !airOnly && !allowAir)
        if (pose == null) {
            aim.clear()
            nib.clear()
            contactOwnsPress = false
            result = null
            return null
        }
        val gap = if (tool == HandTool.GUN || airOnly) null else measure(pose.origin, pose.direction, tool.reach + NibContact.APPROACH)
            ?.minus(tool.reach)
        val touch = nib.update(gap, now)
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
