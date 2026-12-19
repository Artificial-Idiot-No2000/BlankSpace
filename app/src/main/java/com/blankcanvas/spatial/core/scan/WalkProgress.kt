package com.blankcanvas.spatial.core.scan

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt

internal enum class WalkStage { LEVEL, DOWN, PAIR, DONE }
internal enum class WalkTask { WAIT, LEFT, RIGHT, LEVEL, DOWN, HOLD, PAIR, DONE }

/** Eight compass bits, clockwise from -Z. No coordinates or claims of a reconstructed surface.
 * A target is a viewing sector only. yawDeg is one head turn, positive to the right. */
internal data class WalkCoverage(
    val seen: Int = 0, val level: Int = 0, val down: Int = 0, val paired: Int = 0,
    val heading: Int = -1, val target: Int = -1, val yawDeg: Int = 0,
    val stage: WalkStage = WalkStage.LEVEL, val task: WalkTask = WalkTask.WAIT,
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

    fun update(frames: List<DepthFrame>, pose: DepthPose?, signal: WalkSignal): WalkCoverage {
        val heading = WalkCoach.heading(pose)
        val now = pose?.ms ?: -1L
        var seen = 0
        var level = 0
        var down = 0
        var paired = 0
        var near = 0
        var nearDown = 0
        val start = maxOf(0,frames.size-tags.size)
        for (i in start until frames.size) {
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
        if (pose == null || heading < 0 || now < 0 ||
            (signal != WalkSignal.ACTIVE && signal != WalkSignal.COVERED)) {
            goal = -1
            return base.copy(stage=stage)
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
        if (stage == WalkStage.PAIR || !pitchOK || signal != WalkSignal.COVERED ||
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
        return base.copy(stage=stage,target=goal,task=task)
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
            val ray = lens.point(p,u.toFloat(),64f,z)-q.eye
            val expected = ray.dot(q.forward)
            if (expected !in .45f..3f) continue
            val x = lens.u(ray.dot(q.right),expected).roundToInt()
            val y = lens.v(ray.dot(q.up),expected).roundToInt()
            val observed = patch(b,x,y)
            if (abs(observed-expected) <= .04f+.03f*expected && ++agree >= 2) return true
        }
        return false
    }
}
