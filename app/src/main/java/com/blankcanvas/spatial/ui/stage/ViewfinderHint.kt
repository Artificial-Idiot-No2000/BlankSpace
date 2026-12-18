package com.blankcanvas.spatial.ui.stage

import com.blankcanvas.spatial.core.scan.DepthHint
import com.blankcanvas.spatial.core.scan.DetailMode
import com.blankcanvas.spatial.core.scan.WalkSignal
import com.blankcanvas.spatial.core.scan.WalkStep

/** A prompt at eye level. The side and colour of a world target must come
 * from a current pin. A recorded direction never implies a walkable path. */
internal data class ViewfinderHint(
    val action: String, val detail: String, val mayFinish: Boolean, val directions: Int
)

internal fun DepthHint.viewfinderHint(
    hasRoom: Boolean, live: WalkStep, fresh: Boolean,
): ViewfinderHint? {
    if (!enabled || mode != DetailMode.WALK || unavailable) return null
    val finish = ready && hasRoom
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
        guide.seen != 255 -> "可补看暗格方向"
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
    // Rotate the retained horizontal sectors so bit zero is always ahead.
    // A stale or nearly vertical heading must never rotate the map by guesswork.
    val directions = if (sector == null || guide.seen !in 1..255 ||
        walkSignal == WalkSignal.LOCATING || walkSignal == WalkSignal.WAITING) 0 else
        ((guide.seen ushr sector) or (guide.seen shl (8-sector))) and 255
    return ViewfinderHint(action,detail,finish,directions)
}
