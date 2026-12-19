package com.blankcanvas.spatial.ui.stage

import com.blankcanvas.spatial.core.scan.*
import kotlin.math.abs

/** A cue describes where to look, not where it is safe to stand. */
internal data class CoveragePrompt(
    val title: String, val instruction: String,
    val action: String, val detail: String, val mark: WalkMark,
    val mask: Int = 0, val target: Int = -1, val dx: Int = 0, val dy: Int = 0,
    val finished: Boolean = false,
)

internal fun DepthHint.recommended(hasRoom: Boolean) =
    mode == DetailMode.WALK && enabled && !unavailable && ready && hasRoom &&
        coverage?.stage == WalkStage.DONE

// One input gate and fifteen supported viewing tasks. Recount after replacement.
// An unavailable scanner can still reconstruct its retained frames.
internal fun DepthHint.walkFraction(hasRoom: Boolean): Float {
    val gate = if (hasRoom) minOf(count / 5f, translated / 2f, 1f) else 0f
    val c = coverage ?: return gate / 16f
    return ((gate + c.levelCount + c.downCount + minOf(3,c.pairCount))/16f).coerceIn(0f,1f)
}

// Safe to show without a live head pose, including in the space menu.
internal val WalkCoverage.phaseLabel: String
    get() = when (stage) {
        WalkStage.LEVEL -> "平视环顾 $levelCount/8"
        WalkStage.DOWN -> "斜下补看 $downCount/4"
        WalkStage.PAIR -> "换角度复看 ${minOf(pairCount,3)}/3"
        WalkStage.DONE -> "建议取景已达标"
    }

internal fun DepthHint.coveragePrompt(hasRoom: Boolean, fresh: Boolean): CoveragePrompt? {
    val c = coverage ?: return null
    if (!enabled || mode != DetailMode.WALK || unavailable || !ready || !hasRoom) return null
    val phase = c.phaseLabel
    if (recommended(hasRoom)) return CoveragePrompt(
        "$phase  ·  $count 视角", "可开始重建 · 若仍有遮挡，可继续补看",
        "建议取景已达标","上方选择重建方式",WalkMark.DONE,finished = true)
    val title = "$phase  ·  $count 视角  ·  可提前重建"
    // Keep a useful next action even during blocking stereo reads. Never
    // carry an old turning direction or a station through tracking loss.
    val wait = when {
        walkSignal == WalkSignal.LOCATING -> "站稳，等待定位"
        walkSignal == WalkSignal.WAITING -> if (rollingWalk) "停稳，或换个角度" else "停稳，等深度更新"
        walkSignal == WalkSignal.HOLD -> "慢一点，停稳一秒"
        !fresh -> "保持对准，等更新"
        c.heading !in 0..7 && c.pitchDeg != 0 -> null
        c.heading !in 0..7 || c.task == WalkTask.WAIT -> "摆正头部，平视"
        else -> null
    }
    if (wait != null) return CoveragePrompt(title, "$wait · 恢复后继续下一处", wait, phase, WalkMark.STILL)
    if (c.pitchDeg != 0) {
        val up = c.pitchDeg > 0
        val step = if (up) "抬头 ${c.pitchDeg}°" else "低头 ${-c.pitchDeg}°"
        val y = if (up) -1 else 1
        if (c.heading !in 0..7)
            return CoveragePrompt(title,"先$step，慢慢回到平视",step,phase,WalkMark.AIM,dy=y)
    }
    val bits = when (c.stage) {
        WalkStage.LEVEL -> c.level
        WalkStage.DOWN -> ((c.down or (c.down ushr 1)) and 0x55) * 3
        WalkStage.PAIR -> c.paired
        else -> 0
    }
    val dial = ((bits ushr c.heading) or (bits shl (8-c.heading))) and 255
    val next = if (c.target in 0..7) (c.target-c.heading+8)%8 else -1
    fun prompt(short: String, long: String, mark: WalkMark, x: Int = 0, y: Int = 0) =
        CoveragePrompt(title,long,short,phase,mark,dial,next,x,y)
    return when (c.task) {
        WalkTask.LEFT, WalkTask.RIGHT -> {
            val left = c.task == WalkTask.LEFT
            val side = if (left) "左" else "右"
            val degrees = abs(c.yawDeg)
            val task = when (c.stage) {
                WalkStage.DOWN -> "斜下看桌面或墙脚"
                WalkStage.PAIR -> "找一处近景换角度复看"
                else -> "平视墙角或家具"
            }
            prompt("向${side}转 $degrees°", "原地向${side}慢转 $degrees° · $task",
                if (left) WalkMark.LEFT else WalkMark.RIGHT, if (left) -1 else 1)
        }
        WalkTask.LEVEL, WalkTask.DOWN -> {
            val down = c.task == WalkTask.DOWN
            val pitch = if (down && c.pitchDeg == 0) -25 else c.pitchDeg
            val step = when {
                pitch < 0 -> "低头 ${-pitch}°"
                pitch > 0 -> "抬头 $pitch°"
                else -> "平视前方"
            }
            val aim = if (down) "斜下看桌沿或墙脚" else "平视墙角或家具"
            prompt(if (c.pitchDeg == 0) aim else step,"先$step · $aim",
                WalkMark.AIM,y=-pitch.compareTo(0))
        }
        WalkTask.HOLD -> prompt("对准前方，停稳","保持对准一秒 · 取到有效深度再转头",WalkMark.STILL)
        WalkTask.PAIR -> if (c.target < 0)
            prompt("看近处桌沿或椅背","原地找清晰近景 · 方便时换角度再看同一处",WalkMark.AIM)
        else prompt("换角度看同一处","双脚站稳 · 侧方有空位时轻轻侧倾，保持对准",WalkMark.SIDE)
        else -> prompt("站稳，保持对准","保持稳定，等待新的取景信息",WalkMark.STILL)
    }
}
