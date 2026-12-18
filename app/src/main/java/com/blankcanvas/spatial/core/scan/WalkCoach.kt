package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.ScanGuideTracker
import com.blankcanvas.spatial.core.mesh.Vec3f
import kotlin.math.abs

internal enum class WalkStep { NONE, LEAN, LEFT, RIGHT, SETTLE, SECTOR }

/** One in-memory sightline. The estimated point is a look target, never geometry
 * for fusion, a traversable position or an assertion of surface completeness. */
internal data class WalkGuide(
    val at: Long, val heading: Int, val seen: Int,
    val step: WalkStep = WalkStep.NONE, val point: Vec3f? = null,
    // Accepted headings only, split by pitch. Never persist location or infer
    // that a wall, a piece of furniture or a floor has been reconstructed.
    val levelSeen: Int = 0, val downSeen: Int = 0,
) {
    override fun toString() = "WalkGuide(step=$step)"

    // The sensor can block for seconds. Check new HMD poses on the render thread
    // instead of allowing an old arrow to keep pointing across the user's view.
    fun visible(p: DepthPose?, now: Long): Boolean {
        if (step == WalkStep.NONE || now - at !in 0..420 || p == null ||
            now - p.ms !in 0..120 || p.ms < at || WalkCoach.heading(p) < 0) return false
        val target = point ?: return step == WalkStep.SECTOR && heading == WalkCoach.heading(p)
        val x = bearing(p, target) ?: return false
        return when (step) {
            WalkStep.LEFT -> x < -.048f
            WalkStep.RIGHT -> x > .048f
            else -> abs(x) < .115f
        }
    }

    companion object {
        // Signed horizontal slope in current head space. The top strip is
        // reserved for controls. No behind-the-back or steep turn cues.
        fun bearing(p: DepthPose, target: Vec3f): Float? {
            val d = target - p.eye
            val z = d.dot(p.forward)
            if (z !in .49f..3.9f || abs(d.dot(p.up)) > z * .16f) return null
            return (d.dot(p.right) / z).takeIf { abs(it) <= .66f }
        }
    }
}

/** One instance per WALK capture, only on the depth reader. Retains no frames.
 * Keep a fixed world point as the head moves. Never slide it with the gaze. */
internal class WalkCoach {
    private enum class Need { BASELINE, VIEWS, OPTIONAL }
    private data class Pin(val source: DepthPose, val point: Vec3f, val need: Need, val start: Long)
    private var pin: Pin? = null
    private var previous = -1L
    private var offeredFrom: Vec3f? = null
    private var request = WalkStep.NONE
    private var since = 0L
    private var shown = false
    private val patch = FloatArray(16)

    private fun clear() {
        pin = null
        request = WalkStep.NONE
        shown = false
    }

    fun update(frames: List<DepthFrame>, p: DepthPose?, signal: WalkSignal, translated: Int): WalkGuide {
        // The 181st accepted view may replace an earlier one. Iterate the actual
        // retained list, including a same-count stereo refresh, never a running OR.
        var bits = 0
        for (frame in frames) bits = bits or evidence(frame)
        val seen = bits and 255
        val level = (bits ushr 8) and 255
        val down = (bits ushr 16) and 255
        val h = heading(p)
        val at = p?.ms ?: -1L
        val base = WalkGuide(at, h, seen, levelSeen = level, downSeen = down)
        val gap = at - previous
        previous = at
        if (gap !in 0..420) clear()
        val need = when {
            translated < 2 -> Need.BASELINE
            frames.size < 5 -> Need.VIEWS
            else -> Need.OPTIONAL
        }
        if (p == null || h < 0 || frames.isEmpty() ||
            (signal != WalkSignal.ACTIVE && signal != WalkSignal.COVERED) ||
            (frames.size >= DepthBursts.WALK_LIMIT && translated >= 2) ||
            (need == Need.OPTIONAL && seen == 255)) {
            clear()
            return base
        }
        pin?.let { old ->
            val x = WalkGuide.bearing(p, old.point)
            if (x == null || at - old.source.ms !in 0..30000 ||
                (need != Need.BASELINE && at - old.start !in 0..7000) ||
                old.source.eye.distanceSquaredTo(p.eye) > .36f ||
                frames.none { !it.referenceOnly && it.pose == old.source }) {
                clear()
            } else if (old.need != need) {
                // After a real side shift the same spot can be off-axis.
                // Finish looking back at it before choosing an adjacent detail.
                if (old.need == Need.BASELINE && need == Need.VIEWS && abs(x) >= .14f &&
                    lateral(p, old.source) >= .07f) pin = old.copy(need = need, start = at)
                else clear()
            }
        }
        if (pin == null) {
            if (signal != WalkSignal.COVERED) return base
            val source = frames.lastOrNull { !it.referenceOnly && at - it.pose.ms in 0..30000 &&
                it.pose.valid() && it.pose.near(p, .054f, .995f) } ?: return base
            // A single optional suggestion at a stop. Don't ask for a lap,
            // chase a target behind the user, or direct anyone's feet.
            if (need == Need.OPTIONAL && offeredFrom?.let { it.distanceSquaredTo(p.eye) < .36f } == true)
                return base
            val target = if (need == Need.BASELINE) point(source, 0)
                else edge(frames, source, p, h, seen, need == Need.OPTIONAL)
            if (target == null) {
                // Preserve the existing sector cue when depth at the edge is
                // unreliable. A heading alone can never produce a world marker.
                return if (need == Need.OPTIONAL) base.copy(step = WalkStep.SECTOR) else base
            }
            pin = Pin(source.pose, target, need, at)
        }
        val active = pin ?: return base
        val x = WalkGuide.bearing(p, active.point) ?: run { clear(); return base }
        // The first 5.5 cm shift can pass the new-pose check before a pair
        // reaches 7 cm. A held pose still classified as covered cannot supply
        // the missing baseline, no matter how long the user waits.
        val lean = need == Need.BASELINE &&
            (signal == WalkSignal.COVERED || lateral(p, active.source) < .07f)
        val aligned = abs(x) <= if (request == WalkStep.SETTLE) .105f else .07f
        // A head turn alone gives no parallax. A new retained frame, not
        // merely reaching the ring, resolves the request for another view.
        if ((lean && abs(x) > .11f) ||
            (need != Need.BASELINE && aligned && signal == WalkSignal.COVERED) ||
            need != Need.BASELINE && frames.any { !it.referenceOnly && it.pose.ms > active.start &&
                abs(WalkGuide.bearing(it.pose, active.point) ?: 1f) < .12f }) {
            clear()
            return base
        }
        val next = when {
            lean -> WalkStep.LEAN
            aligned -> WalkStep.SETTLE
            x < 0f -> WalkStep.LEFT
            else -> WalkStep.RIGHT
        }
        if (next != request) {
            request = next
            since = at
        }
        val wait = when {
            shown && next == WalkStep.SETTLE -> 0L
            need == Need.OPTIONAL && !shown -> 1100L
            shown -> 180L
            else -> 360L
        }
        if (at - since < wait) return base
        if (need == Need.OPTIONAL && !shown) offeredFrom = active.source.eye
        shown = true
        return base.copy(step = next, point = active.point)
    }

    private fun lateral(p: DepthPose, source: DepthPose): Float =
        abs((p.eye - source.eye).dot(source.forward.cross(Vec3f.UP).normalized()))

    private fun edge(frames: List<DepthFrame>, source: DepthFrame, p: DepthPose,
                     h: Int, seen: Int, optional: Boolean): Vec3f? {
        val left = seen and (1 shl ((h + 7) % 8)) != 0
        val right = seen and (1 shl ((h + 1) % 8)) != 0
        if (optional && (left == right || seen and (1 shl h) == 0)) return null
        val first = if (left && !right) 1 else -1
        for (side in intArrayOf(first, -first)) {
            if (optional && side != first) break
            val candidate = point(source, side * if (optional) 27 else 20) ?: continue
            val x = WalkGuide.bearing(p, candidate) ?: continue
            if (x * side < .17f) continue
            // Avoid a previously centred direction at this stop. Older other-side
            // observations elsewhere in the room don't prove this side was seen.
            if (frames.any { !it.referenceOnly && it.pose.eye.distanceSquaredTo(p.eye) <= .36f &&
                    abs(WalkGuide.bearing(it.pose, candidate) ?: 1f) < .16f }) continue
            return candidate
        }
        return null
    }

    private fun point(view: DepthFrame, offset: Int): Vec3f? {
        // A 4x4 patch straddling the central row avoids relying on unknown
        // vertical orientation. Ignore holes, background jumps and far noise.
        var n = 0
        for (y in 62..65) for (x in 78..81) {
            val z = view.pixels[y * DepthFrame.W + x + offset]
            if (z in .65f..3.7f) patch[n++] = z
        }
        if (n < 12) return null
        patch.sort(0, n)
        val z = patch[n / 2]
        var agree = 0
        for (i in 0 until n) if (abs(patch[i] - z) <= .04f + .018f * z) agree++
        if (agree < 12) return null
        val ray = (view.pose.forward + view.pose.right * (offset / DepthLens().fx)).normalized()
        // A small forward bias keeps the ring clear of the scanned surface.
        return view.pose.eye + ray * (z - .055f)
    }

    companion object {
        // Eight bits each for any usable heading, level views and downward views.
        fun evidence(f:DepthFrame):Int {
            if(f.referenceOnly) return 0
            val h=WalkCoach.heading(f.pose)
            if(h !in 0..7) return 0
            val bit=1 shl h
            val y=f.pose.forward.y
            return when {
                y in -.20f..0.26f -> bit or (bit shl 8)
                y<=-.32f -> bit or (bit shl 16)
                else -> bit
            }
        }

        fun heading(p: DepthPose?): Int {
            if (p == null || !p.valid() || p.up.y < .48f || abs(p.right.y) > .35f) return -1
            val f = p.forward
            return if (f.x * f.x + f.z * f.z >= .25f) ScanGuideTracker.directionToSector(f.x, f.z) else -1
        }
    }
}
