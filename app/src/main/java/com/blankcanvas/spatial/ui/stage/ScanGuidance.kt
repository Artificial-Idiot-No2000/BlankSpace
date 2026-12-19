package com.blankcanvas.spatial.ui.stage

import com.blankcanvas.spatial.core.scan.DepthHint
import com.blankcanvas.spatial.core.scan.DetailMode
import com.blankcanvas.spatial.core.scan.WalkSignal

private val DepthHint.minimumViews: Int
    get() = when (mode) {
        DetailMode.WALK -> 5
        DetailMode.ITEM -> 4
        else -> maxOf(2, priorCount + 1)
    }

internal fun DepthHint.captureTitle(): String {
    val title = when (mode) {
        DetailMode.WALK -> "行走精扫"
        DetailMode.ROOM -> "深度精扫"
        DetailMode.ITEM -> "桌上物件"
        DetailMode.TARGET -> "墙面和家具"
    }
    val views = if (count < minimumViews && !ready) "$count / $minimumViews" else "$count"
    return "$title  ·  $views 个视角"
}

internal fun DepthHint.capturePrompt(hasRoom: Boolean = true): String = when {
    needsRetake -> if (mode == DetailMode.ITEM) "取景已满 · 点「重新取景」，对准物件侧移约 10 厘米"
        else "取景已满 · 点「重新取景」，对准同一处侧移约 20 厘米"
    unavailable && !ready -> if (mode.local) "深度暂不可用，请重试或返回原画" else "深度暂不可用，请点「切换快速扫描」"
    !hasRoom && ready -> "请环顾墙面和地面，等房间网格出现"
    unavailable -> "采集已停止，可以用已有的视角继续"
    pending -> "对准同一处停一秒，等深度稳定"
    mode==DetailMode.ITEM && stats.checkedTables>=3 && stats.seenTables<2 ->
        if(atCapacity) "桌面参照较少 · 可先试算，下次让周围桌面入镜"
        else "还没看清桌面 · 稍往上移，斜看物件和四周桌面"
    ready && mode.local -> "先生成预览，从侧面看是否贴合，确认后再加入画布"
    ready && atCapacity -> "取景已满 · 点「本机重建」生成画布"
    ready -> "可以继续补扫，或点「本机重建」生成画布"
    count >= minimumViews && translated < 2 ->
        if (mode == DetailMode.ITEM) "看着同一件物品，向一侧移约 10 厘米再停稳"
        else "看着同一处，向一侧移约 20 厘米再停稳"
    help.isNotBlank() -> help
    mode == DetailMode.ITEM -> "距物件约半米，斜向下看，四周留出桌面"
    else -> "对准同一处，侧移后停一秒"
}

// An interrupted read can still leave enough views to reconstruct. Never
// replace that option with a shortcut that discards the captured views.
internal val DepthHint.needsQuickScan: Boolean
    get() = enabled && !mode.local && unavailable && !ready && !needsRetake

/** The space menu hides the viewfinder. Keep the next action visible here too. */
internal fun DepthHint.roomToolPrompt(hasRoom: Boolean): String = when {
    !enabled -> "开启行走精扫，看向桌沿或椅背"
    needsRetake -> "取景已满，点「重新取景」后再侧移"
    needsQuickScan || ready && !hasRoom -> capturePrompt(hasRoom)
    ready && mode == DetailMode.WALK -> {
        // No world rings or head-relative arrows are visible in this menu.
        val next = when {
            unavailable || coverage == null -> "已有 $count 个视角"
            recommended(hasRoom) -> coverage.phaseLabel
            walkSignal == WalkSignal.LOCATING -> "站稳，等待定位"
            walkSignal == WalkSignal.WAITING -> "停稳，或换个角度"
            walkSignal == WalkSignal.HOLD -> "放慢转头，先站稳"
            else -> coverage.phaseLabel
        }
        "$next · 可选本机或电脑重建"
    }
    ready -> "已有 $count 个视角，可用本机重建"
    walkSignal == WalkSignal.LOCATING -> WalkCue.LOCATE.line
    walkSignal == WalkSignal.WAITING -> WalkCue.WAIT.line
    walkSignal == WalkSignal.HOLD -> WalkCue.STEADY.line
    count == 0 -> WalkCue.PICK.line
    translated < 2 -> WalkCue.SHIFT.line
    else -> WalkCue.ANGLE.line
}

/** Capture counts describe input only. Only the solver's report can say AI contributed. */
internal fun DepthHint.cameraNote(notice: String? = null, stereoOption: Boolean = true): String = when {
    needsRetake -> if (mode.local) "只重置本轮取景，原画保留" else "重新取景会保留系统网格"
    unavailable && !ready -> ""
    atCapacity && !stereo -> "本次使用系统深度"
    !stereoOption -> "正在使用系统深度  ·  无需相机权限"
    !stereo && notice?.startsWith("相机未授权") == true -> "相机未授权  ·  仍可只用深度继续扫描"
    !stereo && help.startsWith("双目") && help.contains("不可用") -> help
    !mode.continuous && stereo -> "相机双目测点已开启  ·  已采 ${stats.stereoFrames} 组"
    !mode.continuous -> "正在使用系统深度  ·  可选择相机双目测点"
    !stereo -> "仅用深度  ·  可选 AI 双目，图像只在头显内存中处理"
    stats.stereoFrames > 0 -> "已采 ${stats.stereoFrames} 对双目图  ·  通过校验才会用于重建"
    unavailable -> "未采到双目图  ·  仅用深度"
    mode == DetailMode.ITEM -> "还没有双目图  ·  距物件约半米，斜看桌面停一秒"
    else -> "还没有双目图  ·  靠近家具到约一米，停一秒"
}
