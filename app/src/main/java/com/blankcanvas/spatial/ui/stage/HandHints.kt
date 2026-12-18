package com.blankcanvas.spatial.ui.stage

import com.blankcanvas.spatial.core.gun.GunHoldSource
import com.blankcanvas.spatial.core.gun.HandTool
import com.blankcanvas.spatial.core.paint.PaintSpace
import com.blankcanvas.spatial.core.paint.ToolOptions

/** The same tip can switch between direct contact and air strokes without changing colour. */
internal fun eraserHint(
    source: GunHoldSource, tool: HandTool, options: ToolOptions,
    simulated: Boolean, handsReady: Boolean, palette: Boolean, fill: Boolean, hiddenDock: Boolean,
): String {
    if (fill) return "点高亮物件擦底色 · 保留手绘笔迹"
    if (!options.writable) return "第${options.layer + 1}层已锁定或隐藏 · 到「画层」选择可编辑层"
    val action = when {
        simulated -> "按住拖过笔迹"
        source == GunHoldSource.CONTROLLER_LEFT || source == GunHoldSource.CONTROLLER_RIGHT ->
            "按住扳机拖过笔迹"
        source == GunHoldSource.HMD_ASSIST && !handsReady -> "按住扳机拖动 · 徒手请先开启手势"
        tool == HandTool.GUN || options.space == PaintSpace.AIR -> "指枪压下拇指拖过笔迹"
        tool == HandTool.MIXED -> "近处轻触擦，远处压拇指擦"
        else -> "${tool.title}贴住笔迹拖动"
    }
    return when {
        palette && options.mirror -> "色盘外对称擦除 · $action"
        palette -> "在色盘外擦除 · $action"
        options.mirror -> "对称擦除会同时擦两侧 · $action"
        hiddenDock -> "$action · 展开底栏可调大小或回到画笔"
        else -> "$action · 点左下色球调大小 · 点「回到画笔」退出"
    }
}
