package com.blankcanvas.spatial.core.gun

import com.blankcanvas.spatial.core.mesh.Vec3f
import kotlin.math.exp

/**
 * A few mm of reconstructed fingertip error can mean several degrees downrange,
 * especially when the index points away from the tracking cameras. Only accelerate
 * for a turn supported by the proximal phalanx and palm, or a sustained new aim.
 * Neither wrist orientation nor head pose contributes to the actual target angle.
 */
internal class HandAim {
    private var time = -1L
    private var root = Vec3f.ZERO
    private var direction = Vec3f.ZERO
    private var up = Vec3f.UP
    private var previousRaw = Vec3f.ZERO
    private var previousTurn = Vec3f.ZERO
    private var proximal = Vec3f.ZERO
    private var palm: Vec3f? = null
    private var width = 0f
    private var reach = 0f

    fun clear() { time = -1L }

    private fun confidence(value: Float, low: Float, high: Float): Float {
        val t = ((value - low) / (high - low)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun palmAxis(hand: GunHand, wrist: Vec3f?, size: Float): Vec3f? {
        if (wrist == null) return null
        val v = (hand.middle.root + hand.ring.root) * .5f - wrist
        if (v.lengthSquared() !in .36f * size * size..6.25f * size * size) return null
        return v.normalized()
    }

    /** Input is an already validated, extended finger. Never delay the trigger. */
    fun update(hand: GunHand, wrist: Vec3f?, now: Long, pose: HandBarrel): HandBarrel? {
        val index = hand.index
        val chord = index.chord
        val length = chord.length()
        val raw = chord * (1f / length)
        val near = (index.joint - index.root).normalized()
        val span = index.root - hand.little.root
        val size = span.length()
        val axis = palmAxis(hand, wrist, size)
        if (time < 0L) {
            previousTurn = Vec3f.ZERO
            proximal = near
            root = index.root
            direction = raw
            up = pose.up
            reach = length
            width = size
        } else {
            val dt = (now - time).toFloat()
            val error = raw - direction
            val angle = error.length() // Unit chord, approximately radians for small turns.
            val offset = index.root - root
            val travel = offset.length()
            val along = error * (1f / angle.coerceAtLeast(.0001f))
            val fingerTurn = (near - proximal).dot(along)
            val oldPalm = palm
            val shared = if (axis != null && oldPalm != null)
                minOf(fingerTurn, (axis - oldPalm).dot(along)) else fingerTurn * .65f
            // A new pose must not bridge a tracking jump. In particular, a displaced
            // fingertip alone is never sufficient evidence of a large instant turn.
            if (length / reach !in .76f..1.25f || size / width !in .76f..1.25f ||
                travel > .042f + dt * .0033f || angle > .17f + dt * .011f ||
                angle > .25f && shared < angle * .35f) return null

            // Near the face even a complete reconstructed hand can alternate between
            // two orientations. Check the preceding sample before trusting that turn.
            val sustained = (previousRaw - direction).dot(along)
            val trend = confidence(maxOf(sustained, previousTurn.dot(along)), -.003f, .024f)
            // Repeating an inferred fingertip alone is common during occlusion. Compare
            // the proximal change against the same filtered instant as the gun axis.
            val motion = maxOf(confidence(shared, .008f, .047f) * trend,
                confidence(minOf(sustained, fingerTurn), .012f, .066f))
            previousTurn = raw - previousRaw
            val correction = error - previousTurn * (.5f * confidence(-sustained, .012f, .045f))
            val limit = .043f + motion * .40f
            val gain = (1f - exp(-dt * (.011f + .104f * motion))) *
                minOf(1f, limit / correction.length().coerceAtLeast(.0001f))
            direction = (direction + correction * gain).normalized()
            proximal = (proximal + (near - proximal) * gain).normalized()

            // Independent gains: translating a steady hand must not unlock angular jitter.
            val move = confidence(travel, .003f, .022f)
            root += offset * (1f - exp(-dt * (.035f + .13f * move)))
            val settle = 1f - exp(-dt / 120f)
            width += (size - width) * settle
            reach += (length - reach) * settle
            val tilt = span - direction * span.dot(direction)
            if (tilt.lengthSquared() < .16f * size * size) return null
            val roll = up + (tilt.normalized() - up) * (1f - exp(-dt / 34f))
            up = (roll - direction * roll.dot(direction)).normalized()
        }
        time = now
        previousRaw = raw
        palm = axis
        // Keep the rendered barrel, laser and hit test on this single index ray.
        val position = root + direction * (reach - FINGER_DEPTH) - up * BARREL_HEIGHT
        return HandBarrel(position, direction, up, pose.firing)
    }
}
