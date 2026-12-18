package com.blankcanvas.spatial.core.gun

import com.blankcanvas.spatial.core.mesh.Vec3f

/** A raised open hand shows shortcuts. A separate, steady palm-up pose presents the palette.
 * Never infer a button press, a paint gesture, or a menu choice from a palm pose. */
internal class WristShortcuts {
    private enum class Pose { IDLE, MENU, TRAY }
    private var pose = Pose.IDLE
    private var last = -1L
    private var since = -1L
    private var lowered = -1L
    private var baseline = Vec3f.ZERO
    private var wasLeft = false
    private var presented = false
    var menu: Vec3f? = null
        private set
    var tray: Vec3f? = null
        private set

    fun clear() {
        menu = null
        tray = null
        last = -1L
        pose = Pose.IDLE
        lowered = -1L
        // Losing tracking is not evidence of lowering a hand after a dismissal.
    }

    /** Returns true exactly once per deliberate presentation. */
    fun update(
        hand: GunHand?, wrist: Vec3f?, left: Boolean, eye: Vec3f, now: Long,
        canStart: Boolean, paletteOpen: Boolean,
    ): Boolean {
        if (hand == null || wrist == null) { clear(); return false }
        if (now - last !in 0L..105L || wasLeft != left) clear()
        if (wasLeft != left) presented = false
        wasLeft = left
        if (last == now) return false
        last = now
        val next = posture(hand, wrist, left, eye)
        if (next == Pose.IDLE) {
            if (lowered < 0L) lowered = now
            if (now - lowered >= 180L) presented = false
        } else lowered = -1L
        val steady = menu != null || tray != null
        if (next != pose || !steady && wrist.distanceSquaredTo(baseline) > .0025f ||
            !canStart && !steady) {
            menu = null
            tray = null
            baseline = wrist
            pose = next
            since = now
        }
        when (pose) {
            Pose.IDLE -> Unit
            Pose.MENU -> if (!paletteOpen && now - since >= 180L) menu = wrist
            Pose.TRAY -> if (now - since >= 480L && (canStart || tray != null)) {
                if (!presented || paletteOpen) tray = (wrist + hand.middle.root)*.5f
                if (!presented) {
                    presented = true
                    return !paletteOpen
                }
            }
        }
        return false
    }

    private fun posture(hand: GunHand, at: Vec3f, left: Boolean, eye: Vec3f): Pose {
        if (at.distanceSquaredTo(eye) !in .0625f..1.21f || at.y - eye.y !in -.52f.. .16f)
            return Pose.IDLE
        val span = hand.index.root - hand.little.root
        val width = span.length()
        val axis = hand.middle.root - at
        if (width !in .032f.. .126f || axis.length() !in .04f.. .15f ||
            hand.thumb.distanceSquaredTo(hand.index.tip) < width * width * .35f) return Pose.IDLE
        val along = axis.normalized()
        fun open(d: Digit) = d.valid(width) && d.straightness() > .62f && d.chord.dot(along) > width * .58f
        if (!open(hand.index) || !open(hand.middle) || !open(hand.ring)) return Pose.IDLE
        if (along.y > .55f && hand.middle.tip.y - at.y > .085f) return Pose.MENU
        if (at.y > eye.y - .09f || !open(hand.little)) return Pose.IDLE
        val normal = span.cross(along)
        if (normal.lengthSquared() < .45f*width*width) return Pose.IDLE
        val facingUp = normal.normalized().y * if (left) -1f else 1f
        return if (facingUp > .79f) Pose.TRAY else Pose.IDLE
    }
}
