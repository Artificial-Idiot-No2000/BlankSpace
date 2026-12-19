package com.blankcanvas.spatial.ui.stage

import com.blankcanvas.spatial.core.scan.CuePhase
import com.blankcanvas.spatial.core.scan.DepthHint
import com.blankcanvas.spatial.core.scan.DetailMode
import com.blankcanvas.spatial.core.scan.ScanCue
import com.blankcanvas.spatial.core.scan.WalkSignal
import com.blankcanvas.spatial.core.scan.WalkStep

internal enum class WalkMark { AIM, SIDE, STILL, DONE, LEFT, RIGHT, STATION }

/** Every step has a usable default even if a direction or a pose is missing. */
internal enum class WalkCue(val line: String, val mark: WalkMark, val dwellMs: Long = 0) {
    STATION("白点是你，地面青圈是建议站位 · 有空位再微调", WalkMark.STATION),
    FIND_STATION("青圈是建议站位 · 不方便移动可跳过", WalkMark.STATION),
    RING("白色准星指向正前方，金环标出补扫目标", WalkMark.AIM),
    WAIT_FOR_VIEW("金环转绿时，这个视角才被采纳", WalkMark.STILL),
    ACCEPTED("已收下这一处 · 继续下一处取景", WalkMark.DONE),
    TOUR("按准星下的提示继续取景", WalkMark.AIM),
    PICK("对准想画的桌沿或椅背，在视野中央停一秒", WalkMark.AIM),
    SHIFT("双脚站稳，身旁有空位再轻轻侧倾，保持对准", WalkMark.SIDE),
    LEAN("看住金色圆环，站稳且身旁有空位再轻轻侧倾", WalkMark.SIDE),
    WAIT("保持站稳，等待新的深度画面", WalkMark.STILL, 450),
    FOLLOW_LEFT("双脚站稳，慢慢向左看，让准星落在金环中央", WalkMark.LEFT),
    FOLLOW_RIGHT("双脚站稳，慢慢向右看，让准星落在金环中央", WalkMark.RIGHT),
    SETTLE("保持对准金色圆环，停稳一秒", WalkMark.STILL),
    EXTRA_LEFT("可直接重建，也可向左看金色圆环停一秒", WalkMark.LEFT),
    EXTRA_RIGHT("可直接重建，也可向右看金色圆环停一秒", WalkMark.RIGHT),
    ANGLE("换个角度看同一件家具的侧面，停稳一秒", WalkMark.AIM),
    READY("想扫全屋可慢慢环顾，想补细节就看家具侧面", WalkMark.DONE),
    ROOM("请看向墙脚和地面，等系统显示房间网格", WalkMark.AIM),
    ROLLING("继续观察会更新已有取景，视角数不再增加", WalkMark.DONE),
    ENDED("采集已停，选下方的重建方式继续", WalkMark.DONE),
    EXIT("点「切换快速扫描」，可以重新开始", WalkMark.STILL),
    LOCATE("先站稳，看向光线充足的墙角，等待定位", WalkMark.STILL, 450),
    STEADY("放慢转头，对准想画的地方停一秒", WalkMark.STILL, 450),
    LEFT("想多画一处，可慢慢看向左侧，停一秒", WalkMark.LEFT, 1100),
    RIGHT("想多画一处，可慢慢看向右侧，停一秒", WalkMark.RIGHT, 1100)
}

/** Counts refer to headings of retained views. They say nothing about
 * whether every surface was visible. Never replace a live arrow or a hold. */
internal fun WalkCue.prompt(seen: Int): String {
    if (this != WalkCue.READY || seen !in 1..255) return line
    val n = Integer.bitCount(seen)
    return when (n) {
        1, 2 -> "已看 $n 个方向 · 想扫全屋可慢慢转头看看两侧"
        in 3..6 -> "已看 $n 个方向 · 可斜看桌沿，让物件四周露出桌面"
        else -> "已看 $n 个方向 · 可换个角度看看家具侧面和边缘"
    }
}

internal data class WalkPlan(
    val title: String,
    val base: WalkCue,
    val suggestion: WalkCue?,
    val note: String,
    val instruction: String? = null,
    val mark: WalkMark? = null,
) {
    // Immediately retire a stale arrow. Changing counters alone never
    // restart the dwell timer, and no previous recording can supply a cue.
    fun visible(settled: WalkCue?): WalkCue =
        if (settled != null && suggestion == settled) settled else base
}

private fun DepthHint.unseenSide(): WalkCue? {
    // The current sector must have been recorded. Point only to a missing
    // adjacent heading, never backwards, and never suggest a walking path.
    if (walkHeading !in 0..7 || walkSeen and (1 shl walkHeading) == 0) return null
    val left = walkSeen and (1 shl ((walkHeading+7)%8)) != 0
    val right = walkSeen and (1 shl ((walkHeading+1)%8)) != 0
    return when {
        left && !right -> WalkCue.RIGHT
        right && !left -> WalkCue.LEFT
        else -> null
    }
}

internal fun DepthHint.walkPlan(
    hasRoom: Boolean, canUsePc: Boolean, notice: String?, live: WalkStep = WalkStep.NONE,
    stereoOption: Boolean = true, cue: ScanCue? = null, fresh: Boolean = true,
): WalkPlan? {
    if (!enabled || mode != DetailMode.WALK) return null
    val stopped = unavailable
    val spatial = displayCue(cue, hasRoom)
    val base = when {
        stopped && !ready -> WalkCue.EXIT
        ready && !hasRoom -> WalkCue.ROOM
        stopped -> WalkCue.ENDED
        ready && rollingWalk -> WalkCue.ROLLING
        ready -> WalkCue.READY
        count == 0 -> WalkCue.PICK
        translated < 2 -> WalkCue.SHIFT
        else -> WalkCue.ANGLE
    }
    // A station is optional. Never pair a live turn/hold with "还需侧移".
    val title = if (spatial != null && !ready) captureTitle() else when (base) {
        WalkCue.PICK -> "行走精扫  ·  先选一处想画的地方"
        WalkCue.EXIT -> "深度暂不可用"
        WalkCue.ROLLING -> "已满 $count 个视角 · 可直接重建"
        WalkCue.ROOM -> "已有 $count 个视角  ·  等待房间网格"
        WalkCue.READY -> if (canUsePc) "已达最低取景量 · $count 视角 · 本机或电脑重建"
            else "已达最低取景量 · $count 视角 · 可本机重建"
        WalkCue.ENDED -> if (canUsePc) "可选本机或电脑重建  ·  已采 $count 个视角"
            else "可本机重建  ·  已采 $count 个视角"
        WalkCue.SHIFT -> "已采 $count 个视角  ·  还需侧移"
        else -> "行走精扫  ·  已采 $count / 5 个视角"
    }
    // A queued Compose update may race a new capture. Only use the action
    // that still belongs to the current sample and is visible in the scene.
    val active = live.takeIf { it == walkGuide?.step && !stopped &&
        base != WalkCue.ROLLING && base != WalkCue.ROOM &&
        (walkSignal == WalkSignal.ACTIVE || walkSignal == WalkSignal.COVERED) }
    val action = if (spatial != null) when (spatial.phase) {
        CuePhase.MOVE -> if (spatial.showStationMap) WalkCue.STATION else WalkCue.FIND_STATION
        CuePhase.AIM -> WalkCue.RING
        CuePhase.HOLD -> WalkCue.WAIT_FOR_VIEW
        CuePhase.DONE -> WalkCue.ACCEPTED
    } else when (active) {
        WalkStep.LEAN -> WalkCue.LEAN
        WalkStep.SETTLE -> WalkCue.SETTLE
        WalkStep.LEFT -> if (ready) WalkCue.EXTRA_LEFT else WalkCue.FOLLOW_LEFT
        WalkStep.RIGHT -> if (ready) WalkCue.EXTRA_RIGHT else WalkCue.FOLLOW_RIGHT
        else -> base
    }
    val suggestion = when {
        spatial != null || stopped || base == WalkCue.ROLLING -> null
        walkSignal == WalkSignal.LOCATING -> WalkCue.LOCATE
        walkSignal == WalkSignal.WAITING -> WalkCue.WAIT
        walkSignal == WalkSignal.HOLD -> WalkCue.STEADY
        base == WalkCue.READY && walkSignal == WalkSignal.COVERED &&
            (walkGuide == null || active == WalkStep.SECTOR) -> unseenSide()
        else -> null
    }
    val note = when {
        base == WalkCue.EXIT -> ""
        stereo && stats.stereoFrames > 0 -> "AI 已拍 ${stats.stereoFrames} 对  ·  尚未加入，重建时校验"
        stopped -> "本次仅用深度"
        stereo && ready -> "AI 暂未拍到  ·  可以只用深度重建"
        stereo && spatial != null -> "AI 双目已开，暂未拍到"
        stereo -> "AI 双目已开，暂未拍到  ·  在约一米处停稳"
        else -> cameraNote(notice, stereoOption)
    }
    coveragePrompt(hasRoom, fresh)?.let { mode ->
        if (spatial == null) return WalkPlan(mode.title, WalkCue.TOUR, null, note,
            mode.instruction, mode.mark)
        return WalkPlan(mode.title, action, null, note)
    }
    return WalkPlan(title, action, suggestion, note)
}
