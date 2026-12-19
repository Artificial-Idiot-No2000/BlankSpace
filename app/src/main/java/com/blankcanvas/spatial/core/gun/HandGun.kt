package com.blankcanvas.spatial.core.gun

import com.blankcanvas.spatial.core.mesh.Vec3f
import kotlin.math.exp

/** Samples are in the same OpenXR tracking space as the controller. No gaze or UI pointer. */
internal data class Digit(val root: Vec3f, val joint: Vec3f, val tip: Vec3f) {
    val chord get() = tip - root
    fun valid(width: Float): Boolean {
        val a = (joint-root).length() / width
        val b = (tip-joint).length() / width
        return a in .10f..1.15f && b in .07f..1.32f
    }
    fun straightness() = (joint-root).normalized().dot((tip-joint).normalized())
    fun curled(width: Float) = straightness() < .48f && chord.length() < width * 1.03f
}

internal data class GunHand(
    val index: Digit, val middle: Digit, val ring: Digit, val little: Digit,
    val thumb: Vec3f, val thumbJoint: Vec3f,
) {
    val width get() = (index.root - little.root).length()
}

// Both room and board casts ignore the first 5 cm. Start behind the finger pad so a
// contact remains on the near face even if the measured hand has entered it slightly.
internal const val FINGER_DEPTH = .09f
internal const val BARREL_HEIGHT = .012f

internal enum class HandTool(val title: String, val reach: Float) {
    GUN("指枪", 0f), FINGER("指尖", FINGER_DEPTH), PEN("笔尖", FINGER_DEPTH + .10f), MIXED("混合", FINGER_DEPTH)
}

internal data class HandBarrel(
    val position: Vec3f, val direction: Vec3f, val up: Vec3f, val firing: Boolean,
    val tool: HandTool = HandTool.GUN,
    // Keep an existing drag alive for one uncertain observation. This pose never fires.
    val releaseCheckUntil: Long = 0L,
    // Only pure surface touches supply a measured point. Never synthesize one for a gun.
    val contactPoint: Vec3f? = null,
) {
    val origin get() = position + up * BARREL_HEIGHT
    val finger get() = origin + direction * FINGER_DEPTH
}

/** A thumb must rise *before* it can fire. Measure against the knuckles, not world up,
 * so a tilted hand, either handedness and different hand sizes use the same gesture. */
internal class HandGun {
    private var readySince = -1L
    private var pressedSince = -1L
    val triggerClosing get() = pressedSince >= 0L
    private var last = -1L
    private var held = false
    val preparing get() = readySince >= 0L && !held
    private var firing = false
    private var raised = 0f
    private var previous: HandBarrel? = null

    fun clear() {
        readySince = -1
        pressedSince = -1
        last = -1
        held = false
        firing = false
        previous = null
    }

    private fun lost(): HandBarrel? {
        clear()
        return null
    }

    // Surface fingertip only. A partly folded finger may fail the gun's
    // knuckle-angle test. Require an unmistakably leading index instead:
    // EVERY other finger must still be bent, short and well behind the pad.
    private fun withdrawn(d: Digit, index: Digit, forward: Vec3f, width: Float): Boolean =
        d.straightness() < .80f && d.chord.length() < width * 1.15f &&
            d.chord.dot(forward) < width * .74f && (index.tip-d.tip).dot(forward) > width * .30f

    fun track(hand: GunHand?, now: Long, pointOnly: Boolean = false, guardRelease: Boolean = false,
              surfaceFinger: Boolean = false): HandBarrel? {
        if (hand == null) return lost()
        if (now < last || now-last > 105L) clear()
        val widthVector = hand.index.root - hand.little.root
        val width = widthVector.length()
        if (width !in .032f..0.126f || !hand.index.valid(width) || !hand.middle.valid(width) ||
            !hand.ring.valid(width) || !hand.little.valid(width) ||
            (hand.thumb - hand.thumbJoint).length() / width !in .08f..1.1f ||
            (hand.thumb-hand.index.root).length() > width * 2.25f) return lost()

        val index = hand.index
        // A system selection pinch has priority even if the other fingers are curled.
        if (hand.thumb.distanceSquaredTo(index.tip) < width * width * .15f) return lost()
        val reach = index.chord.length()
        val straight = index.straightness() > (if (held) .50f else .74f)
        if (!straight || reach < width * .65f) return lost()
        val forward = index.chord.normalized()
        if (!hand.middle.curled(width) || !hand.ring.curled(width) || !hand.little.curled(width)) {
            if (!pointOnly || !surfaceFinger || reach < width * .90f || index.straightness() < .65f ||
                !withdrawn(hand.middle,index,forward,width) || !withdrawn(hand.ring,index,forward,width) ||
                !withdrawn(hand.little,index,forward,width)) return lost()
        }

        // The thumb must not steer the barrel as the trigger closes.
        val span = widthVector - forward * forward.dot(widthVector)
        if (span.lengthSquared() < .25f * width * width) return lost()
        val up = span.normalized()
        val relative = hand.thumb-index.root
        val axial = relative.dot(forward).coerceIn(0f, reach)
        val gap = (relative-forward*axial).length() / width
        val height = relative.dot(up)/width
        if (!gap.isFinite() || !height.isFinite()) return lost()
        val dt = if (last < 0) 0L else now-last
        last = now
        if (!held) {
            if (!pointOnly && (height < .36f || gap < .52f || (hand.thumb-hand.thumbJoint).dot(up) < .025f*width))
                return lost()
            if (readySince < 0) readySince = now
            if (now-readySince < 75L) return null
            raised = gap.coerceAtMost(1.30f)
            held = true
        }
        raised = maxOf(raised, gap.coerceAtMost(1.30f))
        val press = (raised*.56f).coerceIn(.29f,.53f)
        val anchor = index.tip - up * BARREL_HEIGHT - forward * FINGER_DEPTH
        val before = previous
        if (before != null && (before.position.distanceSquaredTo(anchor) > .026f ||
            before.direction.dot(forward) < .76f || before.up.dot(up) < .25f)) return lost()

        val pressed = gap <= press && height < .44f
        val released = gap >= press+.13f || height > .55f
        // One reconstructed thumb sample just past the release threshold can split
        // a stroke into taps. Require a fresh, nearby, fully pressed sample to resume.
        val pending = before?.releaseCheckUntil ?: 0L
        val nearby = guardRelease && !pointOnly && firing && dt in 1L..24L && before != null &&
            before.position.distanceSquaredTo(anchor) <= .0016f &&
            before.direction.dot(forward) > .997f && before.up.dot(up) > .94f
        val pause = pending == 0L && nearby && released && gap <= press+.155f && height <= .575f
        if (pending != 0L && (!nearby || now > pending || !pressed)) {
            firing = false
            pressedSince = -1
        }
        if (pointOnly) {
            firing = false
            pressedSince = -1
        } else if (pressed) {
            if (pressedSince < 0) pressedSince = now
            if (now-pressedSince >= 25L) firing = true
        } else if (released && !pause) {
            firing = false
            pressedSince = -1
        } else if (!firing) pressedSince = -1

        val pose = if (before != null) {
            // Light time-based smoothing while steady. Preserve fast changes and releases.
            val fast = before.direction.dot(forward) < .998f || before.position.distanceSquaredTo(anchor) > .0004f
            val blend = 1f-exp(-dt.coerceAtLeast(1L).toFloat() / if (fast) 9f else if (pointOnly) 15f else 31f)
            val direction = (before.direction*(1f-blend)+forward*blend).normalized()
            val tilt = before.up*(1f-blend)+up*blend
            HandBarrel(before.position*(1f-blend)+anchor*blend, direction,
                (tilt-direction*tilt.dot(direction)).normalized(), firing && !pause,
                releaseCheckUntil = if (pause) now + 24L else 0L)
        } else HandBarrel(anchor, forward, up, firing)
        previous = pose
        return pose
    }
}

/** Independent repeat and release latches for the two guns. Crossing UI while held
 * or losing a hand cannot start another line on the far side of the panel. */
internal class BarrelTrigger {
    var down = false
        private set
    var inhibited = false
        private set
    private var next = 0L
    private var writtenAt = 0L
    private var writtenPoint: Vec3f? = null
    fun reset() { down=false; inhibited=false; next=0L; writtenPoint=null }

    /** A 38 ms chord can disappear behind a curved prop. Take an earlier real sample
     * after 8 mm of travel, without increasing the rate for a resting nib or a spray. */
    fun sampleInk(pose: HandBarrel?, blocked: Boolean, now: Long, precision: Boolean, bomb: Boolean): Boolean {
        val point = if (precision && !bomb && pose?.firing == true &&
            (pose.tool == HandTool.PEN || pose.tool == HandTool.FINGER)) pose.contactPoint else null
        val from = writtenPoint
        if (point != null && from != null && now - writtenAt >= 10L &&
            point.distanceSquaredTo(from) >= .008f * .008f) next = minOf(next, now)
        if (!sample(pose, blocked, now, if (bomb) 220L else 38L)) return false
        writtenPoint = point
        writtenAt = now
        return true
    }

    fun suppress() { if (down) inhibited=true }
    fun sample(pose: HandBarrel?, blocked: Boolean, now: Long, interval: Long): Boolean {
        if (pose != null && pose.releaseCheckUntil != 0L && now <= pose.releaseCheckUntil) {
            if (blocked) suppress()
            return false
        }
        return sample(pose?.firing == true, blocked, now, interval)
    }
    fun sample(held: Boolean, blocked: Boolean, now: Long, interval: Long): Boolean {
        if (!held) { reset(); return false }
        down = true
        if (blocked) inhibited=true
        if (inhibited || now < next) return false
        next=now+interval
        return true
    }
}
