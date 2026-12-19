package com.blankcanvas.spatial.core.scan

import java.lang.ref.WeakReference
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt

internal enum class WalkStage { LEVEL, DOWN, PAIR, DONE }
internal enum class WalkTask { WAIT, LEFT, RIGHT, LEVEL, DOWN, HOLD, PAIR, DONE }

/** Eight compass bits, clockwise from -Z. No coordinates or claims of a reconstructed surface.
 * A target is a viewing sector only. Positive steps are right (yaw) or up (pitch). */
internal data class WalkCoverage(
    val seen: Int = 0, val level: Int = 0, val down: Int = 0, val paired: Int = 0,
    val heading: Int = -1, val target: Int = -1, val yawDeg: Int = 0,
    val stage: WalkStage = WalkStage.LEVEL, val task: WalkTask = WalkTask.WAIT,
    val pitchDeg: Int = 0,
) {
    val levelCount get() = level.countOneBits()
    val downCount get() = ((down or (down ushr 1)) and 0x55).countOneBits()
    val pairCount get() = paired.countOneBits()
    val complete get() = stage == WalkStage.DONE && task == WalkTask.DONE
}

/** One tracker per WALK session. Recount retained observations even at the 180-view cap.
 * Guidance only: the user's finish action and the solver's input gate remain independent. */
internal class WalkProgress {
    private val tags = IntArray(DepthBursts.WALK_LIMIT)
    private val lens = DepthLens()
    private var goal = -1
    private var phase = WalkStage.LEVEL
    private var turn = 1
    private var previous = -1L
    private var stalled = -1L
    private var offset = 0

    // DepthBursts keeps accepted samples immutable. Repeated snapshots share
    // frame identities, but a same-count replacement or a stereo refresh may
    // change any slot. A discarded depth/RGB buffer must not be kept alive.
    private val retained = arrayOfNulls<WeakReference<DepthFrame>>(tags.size)
    private var size = 0
    private var checkedAt = -1L
    private var seen = 0
    private var level = 0
    private var down = 0
    private var paired = 0
    private var near = 0
    private var nearDown = 0

    private fun refresh(frames: List<DepthFrame>, now: Long) {
        val start = maxOf(0,frames.size-tags.size)
        val count = frames.size-start
        var reuse = if (count >= size) size else 0
        for (k in 0 until count) {
            val f = frames[start+k]
            if (retained[k]?.get() !== f) {
                retained[k] = WeakReference(f)
                if (k < size) reuse = 0
            } else if ((now >= 0 && f.pose.ms > now) != (checkedAt >= 0 && f.pose.ms > checkedAt)) {
                reuse = 0
            }
        }
        for (k in count until size) retained[k] = null
        size = count
        checkedAt = now
        // Only an unchanged prefix can be reused. The original vote loop
        // below already checks each appended frame against all earlier ones.
        if (reuse == 0) {
            seen = 0
            level = 0
            down = 0
            paired = 0
            near = 0
            nearDown = 0
        }
        for (i in start+reuse until frames.size) {
            tags[i-start] = 0
            val f = frames[i]
            val h = WalkCoach.heading(f.pose)
            if (h < 0 || f.referenceOnly || f.pose.ms < 0L || (now >= 0 && f.pose.ms > now)) continue
            val z = patch(f,80,64)
            // A centre return alone or a pose staring into invalid depth is insufficient.
            var support = 0
            for (y in 52..76 step 12) for (x in 64..96 step 16)
                if (patch(f,x,y) > 0f) support++
            if (support < 5) continue
            val bit = 1 shl h
            seen = seen or bit
            val low = f.pose.forward.y <= -.32f
            if (low) down = down or bit
            else if (f.pose.forward.y in -.20f.. .26f) level = level or bit
            else continue
            if (z !in .55f..2.65f) continue
            if (low) nearDown = nearDown or bit else near = near or bit
            val tag = if (low) -bit else bit
            tags[i-start] = tag
            if (paired and bit != 0) continue
            for (j in i-1 downTo start) {
                if (tags[j-start] == tag && supports(frames[j],f)) {
                    paired = paired or bit
                    break
                }
            }
        }
    }

    fun update(frames: List<DepthFrame>, pose: DepthPose?, signal: WalkSignal): WalkCoverage {
        val heading = WalkCoach.heading(pose)
        val now = pose?.ms ?: -1L
        refresh(frames,now)
        val base = WalkCoverage(seen,level,down,paired,heading)
        val stage = when {
            level != 255 -> WalkStage.LEVEL
            base.downCount < 4 -> WalkStage.DOWN
            base.pairCount < 3 -> WalkStage.PAIR
            else -> WalkStage.DONE
        }
        if (phase != stage || now-previous !in 0L..600L) {
            goal = -1
            turn = 1
        }
        phase = stage
        previous = now
        val revisit = signal == WalkSignal.COVERED || signal == WalkSignal.NOT_RETAINED
        if (pose == null || now < 0 || (!revisit && signal != WalkSignal.ACTIVE)) {
            goal = -1
            return base.copy(stage=stage)
        }
        // Head-relative steps like yaw. At a steep tilt recover the horizon
        // first. A roll, invalid basis or lost tracking gives no arrow.
        fun pitchStep(to: Int): Int {
            val f = pose.forward
            val degrees = Math.toDegrees(atan2(f.y.toDouble(), kotlin.math.hypot(f.x, f.z).toDouble()))
            return (to - degrees).roundToInt().coerceIn(-30,30)
        }
        if (heading < 0) {
            goal = -1
            val steep = pose.valid() && pose.up.y >= 0f && abs(pose.right.y) <= .35f &&
                abs(pose.forward.y) >= .85f
            return base.copy(stage=stage,pitchDeg=if (steep) pitchStep(0) else 0)
        }
        if (stage == WalkStage.DONE) return base.copy(stage=stage,task=WalkTask.DONE)
        // Spread downward views around the room: 0/1, 2/3, 4/5 and 6/7.
        val groups = (down or (down ushr 1)) and 0x55
        val gaps = when (stage) {
            WalkStage.LEVEL -> 255 xor level
            WalkStage.DOWN -> 255 xor (groups*3)
            else -> (near or nearDown) and paired.inv()
        }
        // No nearby depth target yet. Ask generically for detail, never invent a station.
        if (gaps == 0) return base.copy(stage=stage,task=WalkTask.PAIR)
        val yaw = Math.toDegrees(atan2(pose.forward.x.toDouble(),-pose.forward.z.toDouble()))
        fun angle(h: Int) = (h*45.0-yaw+540.0)%360.0-180.0
        val choose = goal < 0 || gaps and (1 shl goal) == 0
        if (choose) {
            stalled = -1L
            offset = 0
            var best = Double.MAX_VALUE
            for (h in 0..7) {
                if (gaps and (1 shl h) == 0) continue
                val error = angle(h)
                val cost = abs(error) + if (error*turn < 0) 1.0 else 0.0
                if (cost < best) { best = cost; goal = h }
            }
        }
        var delta = angle(goal)
        // Keep a chosen turn through small tracking noise at the antipode.
        if (abs(delta) >= 179.99 || (!choose && abs(delta) >= 176.0)) delta = abs(delta)*turn
        val low = stage == WalkStage.DOWN || (stage == WalkStage.PAIR && near and (1 shl goal) == 0)
        val pitchOK = if (low) pose.forward.y <= -.32f else pose.forward.y in -.20f.. .26f
        // A frame with valid peripheral depth can suppress new reads at this
        // exact pose. After a dwell, try another ray in the SAME sector. A
        // turn never counts as progress without a measured replacement.
        if (heading != goal) offset = 0
        if (stage == WalkStage.PAIR || !pitchOK || !revisit ||
            abs(delta+offset) > (if (offset == 0) 11.0 else 3.0)) {
            stalled = -1L
        } else if (stalled < 0) {
            stalled = now
        } else if (now-stalled >= 800L) {
            offset = if (offset != 0) -offset else if (delta >= 0) 10 else -10
            stalled = -1L
        }
        delta += offset
        if (abs(delta) > (if (offset == 0) 11.0 else 3.0)) {
            turn = if (delta > 0) 1 else -1
            return base.copy(stage=stage,target=goal,yawDeg=delta.roundToInt().coerceIn(-45,45),
                task=if (turn > 0) WalkTask.RIGHT else WalkTask.LEFT)
        }
        val task = when {
            low && pose.forward.y > -.32f -> WalkTask.DOWN
            !low && pose.forward.y !in -.20f.. .26f -> WalkTask.LEVEL
            stage == WalkStage.PAIR -> WalkTask.PAIR
            else -> WalkTask.HOLD
        }
        val pitch = when (task) {
            WalkTask.DOWN -> pitchStep(-25)
            WalkTask.LEVEL -> pitchStep(0)
            else -> 0
        }
        return base.copy(stage=stage,target=goal,task=task,pitchDeg=pitch)
    }

    private fun patch(f: DepthFrame, u: Int, v: Int): Float {
        if (u !in 1..158 || v !in 1..126) return 0f
        val z = f.pixels[v*DepthFrame.W+u]
        if (z !in .35f..4.65f) return 0f
        var good = 0
        for (y in v-1..v+1) for (x in u-1..u+1) {
            val sample = f.pixels[y*DepthFrame.W+x]
            if (DepthFrame.usable(sample) && abs(sample-z) <= .025f+.02f*z) good++
        }
        return if (good >= 6) z else 0f
    }

    private fun supports(a: DepthFrame, b: DepthFrame): Boolean {
        val p = a.pose
        val q = b.pose
        if (q.ms-p.ms < 140L || a.pixels === b.pixels || p.forward.dot(q.forward) < .94f) return false
        val dx = q.eye.x-p.eye.x
        val dz = q.eye.z-p.eye.z
        if (q.eye.distanceSquaredTo(p.eye) > .60f*.60f || abs(q.eye.y-p.eye.y) > .12f ||
            abs(dx*p.right.x+dz*p.right.z) < .07f ||
            abs(dx*q.right.x+dz*q.right.z) < .07f) return false
        // Nominal projection before calibration. Require actual overlapping
        // depth in the second view, never infer support from angle alone.
        var agree = 0
        for (u in 72..88 step 8) {
            val z = patch(a,u,64)
            if (z !in .55f..2.65f) continue
            // Preserve DepthLens.point's float operation order. Subtract
            // the second eye last, especially at half-pixel rounding ties.
            val tx = lens.dx(u.toFloat())*z
            val ty = lens.dy(64f)*z
            val rx = p.eye.x + p.forward.x*z + p.right.x*tx + p.up.x*ty - q.eye.x
            val ry = p.eye.y + p.forward.y*z + p.right.y*tx + p.up.y*ty - q.eye.y
            val rz = p.eye.z + p.forward.z*z + p.right.z*tx + p.up.z*ty - q.eye.z
            val expected = rx*q.forward.x + ry*q.forward.y + rz*q.forward.z
            if (expected !in .45f..3f) continue
            val x = lens.u(rx*q.right.x + ry*q.right.y + rz*q.right.z,expected).roundToInt()
            val y = lens.v(rx*q.up.x + ry*q.up.y + rz*q.up.z,expected).roundToInt()
            val observed = patch(b,x,y)
            if (abs(observed-expected) <= .04f+.03f*expected && ++agree >= 2) return true
        }
        return false
    }
}
