package com.blankcanvas.spatial.ui.stage

import com.blankcanvas.spatial.core.scan.CuePhase
import com.blankcanvas.spatial.core.scan.DepthHint
import com.blankcanvas.spatial.core.scan.DetailMode
import com.blankcanvas.spatial.core.scan.ScanCue
import com.blankcanvas.spatial.core.scan.WalkSignal
import com.blankcanvas.spatial.core.scan.WalkStep
import kotlin.math.abs

/** A prompt at eye level. The side and colour of a world target must come
 * from a current pin. A recorded direction never implies a walkable path. */
internal data class ViewfinderHint(
    val action: String, val detail: String, val mayFinish: Boolean, val directions: Int,
    val cue: ScanCue? = null,
    val target: Int = -1, val dx: Int = 0, val dy: Int = 0,
)

// This is the renderer's live cue. It expires independently of the old
// depth-sector sample. Both attachments must drop it on the same conditions.
internal fun DepthHint.displayCue(cue: ScanCue?, hasRoom: Boolean): ScanCue? {
    if (cue == null || !enabled || mode != DetailMode.WALK || unavailable ||
        !hasRoom || walkSignal == WalkSignal.LOCATING ||
        walkSignal == WalkSignal.WAITING || walkSignal == WalkSignal.NOT_RETAINED) return null
    if (walkSignal == WalkSignal.HOLD && (cue.phase == CuePhase.MOVE || cue.phase == CuePhase.AIM)) return null
    if (cue.phase == CuePhase.MOVE && !cue.hasStation) return null
    return cue
}

// Report the location of the circle, never a route. Do not display a vector
// behind the wearer, even if only its forward component is negative.
internal val ScanCue.showStationMap: Boolean
    get() = phase == CuePhase.MOVE && hasStation && forwardCm >= 0 &&
        (lateralCm != 0 || forwardCm != 0)

private fun ScanCue.stationDetail(): String {
    if (forwardCm < 0) return when {
        lateralCm < 0 -> "原地左转找青圈"
        lateralCm > 0 -> "原地右转找青圈"
        else -> "原地转身找青圈"
    }
    if (!showStationMap) return "站稳，等待站位更新"
    val side = if (lateralCm < 0) "左" else "右"
    return listOfNotNull(
        if (lateralCm != 0) "$side${abs(lateralCm)}厘米" else null,
        if (forwardCm > 0) "前${forwardCm}厘米" else null,
    ).joinToString(" · ")
}

private fun ScanCue.angleDetail(): String {
    val turn = if (yawDeg < 0) "左转" else "右转"
    val tilt = if (pitchDeg < 0) "低头" else "抬头"
    return listOfNotNull(
        if (yawDeg != 0) "$turn ${abs(yawDeg)}°" else null,
        if (pitchDeg != 0) "$tilt ${abs(pitchDeg)}°" else null,
    ).joinToString(" · ").ifEmpty { "让准星落在环心" }
}

private fun ScanCue.caption(finish: Boolean): ViewfinderHint {
    val action = when (phase) {
        CuePhase.MOVE -> if (showStationMap) "先看脚边，再看青圈" else "先停步，看清脚边"
        CuePhase.AIM -> if (hasStation) "站稳，对准金环" else "转头对准金环"
        CuePhase.HOLD -> "保持对准，稳住"
        CuePhase.DONE -> "已采纳这个视角"
    }
    val detail = when (phase) {
        CuePhase.MOVE -> stationDetail()
        CuePhase.AIM -> angleDetail()
        CuePhase.HOLD -> "等待采纳"
        CuePhase.DONE -> "" // Brief confirmation only. The banner keeps the rebuild choices.
    }
    return ViewfinderHint(action, detail, finish, directions = 0, cue = this)
}

// Both the caption and the scan banner must agree on whether a dial exists.
// A stale pose still has useful historical counts, but no forward direction.
internal fun DepthHint.walkDirections(fresh: Boolean): Int {
    val guide = walkGuide ?: return 0
    if (!fresh || !enabled || mode != DetailMode.WALK || unavailable ||
        walkSignal == WalkSignal.LOCATING || walkSignal == WalkSignal.WAITING ||
        guide.heading !in 0..7 || guide.seen !in 1..255) return 0
    // Rotate the retained sectors so bit zero is always ahead.
    return ((guide.seen ushr guide.heading) or (guide.seen shl (8 - guide.heading))) and 255
}

internal fun DepthHint.viewfinderHint(
    hasRoom: Boolean, live: WalkStep, fresh: Boolean, cue: ScanCue? = null,
): ViewfinderHint? {
    if (!enabled || mode != DetailMode.WALK || unavailable) return null
    val finish = ready && hasRoom
    displayCue(cue, hasRoom)?.let { return it.caption(finish) }
    coveragePrompt(hasRoom, fresh)?.let { task ->
        return ViewfinderHint(task.action, task.detail, finish, task.mask,
            target = task.target, dx = task.dx, dy = task.dy)
    }
    val guide = walkGuide
    val sector = guide?.heading?.takeIf { fresh && it in 0..7 }
    val bit = if (sector != null) 1 shl sector else 0
    val step = if (fresh && guide != null && guide.step == live && guide.point != null) live else WalkStep.NONE
    val action = when {
        ready && !hasRoom -> "看向墙脚和地面"
        walkSignal == WalkSignal.LOCATING -> "站稳，看明亮墙角"
        walkSignal == WalkSignal.WAITING -> "停稳，等深度更新"
        walkSignal == WalkSignal.HOLD -> "慢一点，停稳一秒"
        count == 0 -> "对准桌沿或椅背"
        step == WalkStep.LEFT -> "向左看，对准金环"
        step == WalkStep.RIGHT -> "向右看，对准金环"
        step == WalkStep.SETTLE -> "对准金环，停一秒"
        step == WalkStep.LEAN -> "看住金环，轻侧倾"
        translated < 2 -> "看住原处，轻侧倾"
        !ready -> "斜看家具侧面"
        guide == null || bit == 0 -> "可补看桌沿或墙角"
        guide.seen and bit == 0 -> "对准前方，停一秒"
        guide.downSeen and bit == 0 -> "斜下看桌面或墙脚"
        guide.levelSeen and bit == 0 -> "抬头平视墙角"
        guide.seen in 1..254 -> "可补看暗格方向"
        else -> "可补看家具侧面"
    }
    val detail = when {
        finish && rollingWalk -> "已满 $count · 上方可重建"
        finish -> "$count 视角 · 上方可重建"
        ready -> "等待房间网格"
        walkSignal == WalkSignal.LOCATING -> "等待稳定定位"
        count == 0 -> "放在准星中央，停一秒"
        translated < 2 -> "双脚站稳，留出侧方空间"
        else -> "已取 $count / 5 个视角"
    }
    return ViewfinderHint(action,detail,finish,walkDirections(fresh))
}
