package com.blankcanvas.spatial.ui.stage

import com.blankcanvas.spatial.core.Lesson
import com.blankcanvas.spatial.core.gun.GunHoldSource
import com.blankcanvas.spatial.core.gun.HandTool
import com.blankcanvas.spatial.core.paint.CanvasTool
import com.blankcanvas.spatial.core.paint.PaintSpace
import com.blankcanvas.spatial.core.paint.ToolOptions

private enum class StrokeGesture { AIR, AIM, MIXED, TOUCH_OR_AIR, TOUCH }

// HandPainter skips contact measurements in air, even with the mixed hand tool.
private fun strokeGesture(tool: HandTool, space: PaintSpace) = when {
    space == PaintSpace.AIR -> StrokeGesture.AIR
    tool == HandTool.GUN -> StrokeGesture.AIM
    tool == HandTool.MIXED -> StrokeGesture.MIXED
    space == PaintSpace.HYBRID -> StrokeGesture.TOUCH_OR_AIR
    else -> StrokeGesture.TOUCH
}

internal fun handToolHint(tool: HandTool, space: PaintSpace, compact: Boolean = false): String =
    when (strokeGesture(tool, space)) {
        StrokeGesture.AIR -> when {
            compact -> "比八压拇指 · 空中画"
            tool == HandTool.FINGER || tool == HandTool.PEN -> "比八压拇指，在${tool.title}处画空中线"
            else -> "比八压拇指画空中线，抬起停笔"
        }
        StrokeGesture.AIM -> if (compact) "比八持枪 · 压拇指画" else "比八瞄准 · 压拇指画，抬起停笔"
        StrokeGesture.MIXED -> if (compact) "近触 · 远处压拇指" else "比八，近处用指尖轻触，远处压拇指"
        StrokeGesture.TOUCH_OR_AIR -> if (compact) "轻触 · 空中压拇指" else
            "比八，贴面用${tool.title}轻触，空中压拇指"
        StrokeGesture.TOUCH -> when {
            tool == HandTool.PEN && compact -> "轻触绿点落笔，红环抬起"
            tool == HandTool.PEN -> "伸食指，笔尖轻触 · 绿点落笔，红环先抬起再碰"
            compact -> "伸食指 · 轻触落笔"
            else -> "伸食指，收拢后三指 · 用${tool.title}轻触画面"
        }
    }

internal fun firstStrokeHint(
    tool: HandTool, options: ToolOptions, inTools: Boolean, simulated: Boolean, fillOrErase: Boolean,
): String = when {
    !options.writable -> "先到画层页挑选一个显示且未锁定的图层"
    inTools -> "点「回到房间」，再画一条弧线"
    fillOrErase || options.tool != CanvasTool.BRUSH -> "先点「自由笔」，再画一条弧线"
    simulated -> "用鼠标在墙面按住拖出弧线，再松开"
    else -> when (strokeGesture(tool, options.space)) {
        StrokeGesture.AIR -> "比八压拇指画空中弧线，抬起停笔 · 手柄按扳机"
        StrokeGesture.AIM -> Lesson.DRAW.hint
        StrokeGesture.MIXED -> "比八画弧线，近处轻触，远处压拇指 · 手柄按扳机"
        StrokeGesture.TOUCH_OR_AIR -> "比八画弧线，贴面用${tool.title}轻触，空中压拇指 · 手柄按扳机"
        StrokeGesture.TOUCH -> "伸食指，收拢后三指，用${tool.title}轻触画弧后移开 · 手柄按扳机"
    }
}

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
