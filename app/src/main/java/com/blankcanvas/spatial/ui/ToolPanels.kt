package com.blankcanvas.spatial.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.blankcanvas.spatial.core.BlankCanvasCoordinator as Studio
import com.blankcanvas.spatial.core.paint.*
import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.ui.theme.*
import com.pico.spatial.ui.foundation.layout.offset as depthOffset
import kotlin.math.*

@Composable
internal fun ToolShelf(selected: Int, select: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("画笔", "工具", "笔效", "画层","画板").forEachIndexed { i, name ->
            StudioKey(name,Modifier.width(58.dp).depthOffset(if (i==selected) 7.dp else 0.dp), i==selected) { select(i) }
        }
    }
}

@Composable
private fun ToolMark(tool: CanvasTool, tint: Color, modifier: Modifier) {
    Canvas(modifier) {
        val s = min(size.width, size.height)*.43f
        val w = max(2f,s*.125f)
        fun p(x: Float, y: Float) = center + Offset(x*s,y*s)
        fun line(a: Offset,b: Offset) = drawLine(tint,a,b,w,StrokeCap.Round)
        when(tool) {
            CanvasTool.LASSO -> {
                drawOval(tint,p(-.9f,-.86f),androidx.compose.ui.geometry.Size(s*1.8f,s*1.25f),style=Stroke(w))
                line(p(-.47f,.31f),p(.09f,.94f))
                drawCircle(tint,.18f*s,p(-.47f,.31f))
            }
            CanvasTool.BUCKET -> {
                drawPath(Path().apply { moveTo(p(-.92f,.06f).x,p(0f,.06f).y)
                    lineTo(p(-.28f,0f).x,p(0f,-.72f).y);lineTo(p(.56f,0f).x,p(0f,.06f).y)
                    lineTo(p(-.23f,0f).x,p(0f,.80f).y);close() },tint,style=Stroke(w))
                line(p(-.65f,-.9f),p(-.17f,-.29f))
                drawCircle(tint,.19f*s,p(.70f,.62f))
            }
            CanvasTool.CURVE, CanvasTool.ARC -> {
                val start=p(-.94f,.45f)
                val end=p(.94f,.45f)
                drawPath(Path().apply {
                    moveTo(start.x,start.y)
                    if(tool==CanvasTool.ARC) cubicTo(start.x,center.y-s*.86f,end.x,center.y-s*.86f,end.x,end.y)
                    else quadraticTo(center.x,center.y-s*1.6f,end.x,end.y)
                },tint,style=Stroke(w))
                drawCircle(tint,.18f*s,start); drawCircle(tint,.18f*s,end)
            }
            CanvasTool.LINE -> { line(p(-.8f,.72f),p(.8f,-.72f)); drawCircle(tint,w,p(.8f,-.72f)); drawCircle(tint,w,p(-.8f,.72f)) }
            CanvasTool.CIRCLE -> drawCircle(tint,s*.83f,style=Stroke(w))
            CanvasTool.BOX, CanvasTool.SELECT -> {
                for (x in listOf(-1f,1f)) for (y in listOf(-1f,1f)) {
                    val length = if(tool==CanvasTool.BOX) 0f else .46f
                    line(p(x,y*.72f),p(x*length,y*.72f))
                    line(p(x,y*.72f),p(x,y*length))
                }
            }
            CanvasTool.PICK -> {
                line(p(-.72f,.73f),p(.75f,-.74f))
                line(p(.07f,-.68f),p(.68f,-.07f))
                drawCircle(tint,s*.24f,p(.64f,-.64f))
                drawCircle(tint,s*.12f,p(-.95f,.96f))
            }
            CanvasTool.STAR, CanvasTool.HEART, CanvasTool.FLAKE -> {
                val anchor = Contact(com.blankcanvas.spatial.core.mesh.Vec3f.ZERO,
                    com.blankcanvas.spatial.core.mesh.Vec3f(0f,0f,1f), com.blankcanvas.spatial.core.mesh.SemanticCategory.OTHER,null)
                val path = InkPaths.outline(tool, anchor,com.blankcanvas.spatial.core.mesh.Vec3f(1f,0f,0f),.01f)
                for(i in 1..path.lastIndex) line(p(path[i-1].x,-path[i-1].y),p(path[i].x,-path[i].y))
            }
            else -> drawPath(Path().apply {
                moveTo(center.x-s,center.y+s*.63f)
                cubicTo(center.x-s*.25f,center.y-s*2.2f,center.x+s*.2f,center.y+2*s,center.x+s,center.y-s*.68f)
            },tint,style=Stroke(w*1.6f,cap=StrokeCap.Round))
        }
    }
}

@Composable
internal fun ColumnScope.ToolsPanel(s: ToolOptions, locked: Boolean) {
    var detail by remember { mutableStateOf(s.tool in listOf(CanvasTool.BUCKET,CanvasTool.LASSO,CanvasTool.ARC,CanvasTool.CURVE) || s.snap!=SnapAngle.OFF) }
    Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Pane(Modifier.weight(1f).fillMaxHeight()) {
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                StudioKey("常用",Modifier.weight(1f),!detail) { detail=false }
                StudioKey("精绘",Modifier.weight(1f),detail) { detail=true }
            }
            val choices = if (detail) listOf(CanvasTool.LINE,CanvasTool.CURVE,CanvasTool.ARC,
                CanvasTool.SELECT,CanvasTool.LASSO,CanvasTool.BUCKET)
            else listOf(CanvasTool.BRUSH, CanvasTool.PICK, CanvasTool.SELECT,
                CanvasTool.LINE, CanvasTool.BOX, CanvasTool.CIRCLE, CanvasTool.STAR, CanvasTool.HEART, CanvasTool.FLAKE)
            choices.chunked(3).forEach { group ->
                Row(Modifier.fillMaxWidth().weight(1f),horizontalArrangement=Arrangement.spacedBy(9.dp)) {
                    group.forEach { tool ->
                        val selected = s.tool==tool || (s.tool.transform && tool==CanvasTool.SELECT)
                        val shape = RoundedCornerShape(16.dp)
                        Column(Modifier.weight(1f).fillMaxHeight().depthOffset(if (selected) 9.dp else 0.dp)
                            .studioTarget(shape).background(if (selected) Ice.copy(.17f) else Ink.copy(.58f))
                            .border(1.dp,if (selected) Ice else Pearl.copy(.07f),shape)
                            .clickable { Studio.chooseTool(tool) }.padding(9.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            ToolMark(tool,if (selected) Ice else Pearl,Modifier.fillMaxWidth().weight(1f))
                            Label(tool.title, 15, color = if (selected) Ice else Pearl, bold = selected)
                        }
                    }
                }
            }
        }
        Pane(Modifier.width(292.dp).fillMaxHeight()) {
            if(detail) {
                Label("线段方向",18,bold=true)
                SnapAngle.entries.chunked(2).forEach { angles ->
                    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        angles.forEach { mode ->
                            StudioKey(mode.title,Modifier.weight(1f),s.snap==mode) { Studio.changeTools(s.copy(snap=mode)) }
                        }
                    }
                }
                Label(if(s.snap==SnapAngle.PARALLEL || s.snap==SnapAngle.NORMAL) "以上一条直线为基准" else "以当前画面坐标为基准",14,color=Mist)
                if(s.tool==CanvasTool.CURVE || s.tool==CanvasTool.ARC) {
                    Label("弯曲方向和幅度    ${(s.bend*100).roundToInt()}%",16,color=Ice)
                    GlassTrackSlider(s.bend/1.5f+.5f,{ Studio.changeTools(s.copy(bend=(it-.5f)*1.5f)) },accentColor=Ice)
                } else {
                    Label(when(s.tool) {
                        CanvasTool.BUCKET -> "点在封闭图案内，开放处不会溢色"
                        CanvasTool.LASSO -> "围绕想选中的部分画一圈"
                        else -> "从起点拖出直线或曲线" },14,color=Mist)
                }
            } else {
            Label("绘制空间", 18, bold = true)
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                PaintSpace.entries.forEach { space ->
                    StudioKey(space.title, Modifier.weight(1f),s.space==space) {
                        Studio.changeTools(s.copy(space=space,constrain=false,mirror=false,tool=if (s.tool.transform) CanvasTool.SELECT else s.tool))
                    }
                }
            }
            if (s.space != PaintSpace.SURFACE) {
                Label("笔尖距离    ${(s.reach*100).roundToInt()} 厘米", 16, color = Ice)
                GlassTrackSlider((s.reach-.25f)/2.75f,{Studio.changeTools(s.copy(reach=.25f+it*2.75f))}, accentColor = Ice, thumbColor = Pearl, trackHeight = 7.dp)
                Label(if (s.space == PaintSpace.HYBRID) "碰到近处表面时自动贴合" else "在房间中画出立体线条", 14, color = Mist)
            } else {
                StudioKey(if (s.constrain) "已锁定 · 点按解除" else "锁定首个表面",
                    Modifier.fillMaxWidth(),s.constrain) { Studio.changeTools(s.copy(constrain=!s.constrain)) }
                Label("防止笔迹跨到邻近墙面或家具", 14, color = Mist)
            }
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                StudioKey(if(s.mirror) "关闭对称" else "设对称轴",Modifier.weight(1f),s.mirror || s.tool==CanvasTool.AXIS) {
                    if (s.mirror) Studio.changeTools(s.copy(mirror=false)) else Studio.chooseTool(CanvasTool.AXIS)
                }
                StudioKey("辅助线",Modifier.weight(1f),s.guides) { Studio.changeTools(s.copy(guides=!s.guides)) }
            }
            }
            Spacer(Modifier.weight(1f))
            Label("当前   ${s.tool.title}  ·  图层 ${s.layer+1}", 16, color = Ice, bold = true)
            StudioKey("开始绘画", Modifier.fillMaxWidth(),active=true,enabled=locked && s.writable) { Studio.closeToolboxWindow() }
        }
    }
}

@Composable
private fun Param(title: String, x: Float, low: Float = 0f, change: (Float)->Unit) {
    Row(verticalAlignment=Alignment.CenterVertically) {
        Label(title, 16, color = Mist)
        Spacer(Modifier.weight(1f))
        Label("${(100*x).roundToInt()}%", 16, color = Ice, bold = true)
    }
    GlassTrackSlider((x-low)/(1f-low),{change(low+it*(1f-low))}, accentColor = Ice, thumbColor = Pearl, trackHeight = 7.dp)
}

@Composable
private fun EffectSample(effect: InkFinish, c: Color, selected: Boolean, modifier: Modifier) {
    // Only the chosen live swatch invalidates its drawing. No timer on other shelves.
    var tick by remember(effect) { mutableIntStateOf(0) }
    LaunchedEffect(effect,selected) {
        if (selected && effect.animated) while (true) {
            kotlinx.coroutines.delay(83L)
            tick = (tick+1)%72
        }
    }
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0 || h <= 0) return@Canvas
        val phase = (if (selected) tick else 0)*PI.toFloat()/36f
        val r = min(w*.078f,h*.124f)
        val gold = Color(0xFFFFD573)
        val mint = Color(0xFF58FFD2)
        val violet = Color(0xFFAB8AFF)
        val tint = if (c.red+c.green+c.blue < .54f) lerp(c,Mist,.46f) else c
        fun at(t: Float) = Offset(w*(.09f+t*.82f),h*(.52f+.19f*cos(t*5.9f+.38f)))
        fun curve(dy: (Float)->Float) = Path().apply {
            for(i in 0..32) {
                val t = i/32f
                val q = at(t)+Offset(0f,r*dy(t))
                if (i==0) moveTo(q.x,q.y) else lineTo(q.x,q.y)
            }
        }
        val line = curve { 0f }
        fun band(color: Color, width: Float) =
            drawPath(line,color,style=Stroke(r*width,cap=StrokeCap.Round))
        fun star(p: Offset, s: Float, color: Color) {
            drawPath(Path().apply {
                moveTo(p.x,p.y-s*1.38f)
                for (i in 1..7) {
                    val a = i*PI.toFloat()/4f
                    val d = if (i%2==0) s else s*.32f
                    lineTo(p.x+sin(a)*d,p.y-cos(a)*d*1.38f)
                }
                close()
            },color)
        }
        when (effect) {
            InkFinish.INK -> band(tint,1.32f)
            InkFinish.PRISM -> drawPath(line,Brush.horizontalGradient(listOf(Coral,gold,mint,Ice,violet)),
                style=Stroke(r*1.35f,cap=StrokeCap.Round))
            InkFinish.NEON -> {
                for (i in 2..4) band(tint.copy(.13f),i.toFloat())
                band(tint,1.48f)
                band(Pearl,.48f)
                star(at(.5f-.41f*cos(phase*2)),r,Pearl)
            }
            InkFinish.GALAXY, InkFinish.STARDUST -> {
                val galaxy = effect==InkFinish.GALAXY
                band(lerp(tint,Color(0xFF372971),.67f),if(galaxy) 2.45f else 1.61f)
                if (galaxy) drawPath(curve { .59f*sin(13f*it) },Brush.horizontalGradient(listOf(violet,tint,Ice)),
                    style=Stroke(.61f*r,cap=StrokeCap.Round))
                for (i in 1..21) {
                    val p = at(i/22f)+Offset(0f,r*sin(i*7.99f)*1.62f)
                    drawCircle(if (i%2==0) violet else Ice,r*.11f,p)
                }
                for (i in 1..4) {
                    val p = at(i/5f)
                    val s = r*(if (galaxy) .82f+.26f*sin(phase*3+i*2f) else .58f)
                    star(p,s,if (i%2==0) gold else Pearl)
                }
            }
            InkFinish.BLOOM -> {
                band(mint.copy(.68f),.28f)
                for (i in 0..2) {
                    val p = at(.13f+i*.37f)
                    val s = r*(1f+.19f*sin(phase*2-i))
                    for (j in 0..4) {
                        val a = j*1.256637f+i
                        val q = p+Offset(cos(a)*s,sin(a)*s)
                        drawLine(lerp(tint,Coral,.31f+j*.12f),p,q,s*.95f,StrokeCap.Round)
                        drawCircle(Pearl.copy(.38f),s*.25f,q)
                    }
                    drawCircle(gold,s*.43f,p)
                }
            }
            InkFinish.AURORA -> {
                for(i in 0..26) {
                    val t = i/26f
                    val p = at(t)+Offset(0f,r*.93f)
                    val q = p-Offset(r*.28f,r*(1.96f+.66f*cos(phase*2-t*14)))
                    drawLine(Brush.linearGradient(listOf(mint,lerp(tint,Ice,.4f),violet.copy(.23f)),p,q),p,q,r*.51f,StrokeCap.Round)
                }
                drawPath(curve { .93f },mint,style=Stroke(r*.38f,cap=StrokeCap.Round))
            }
            InkFinish.FIREFLY -> {
                band(lerp(tint,mint,.48f).copy(.65f),.26f)
                for (i in 0..5) {
                    val a = phase*2+i*2.4f
                    val p = at(.05f+i*.18f)+Offset(r*.4f*cos(a),r*1.08f*sin(a))
                    val s = r*(1.22f+.42f*cos(a))
                    drawCircle(Brush.radialGradient(listOf(gold,gold.copy(0f)),p,s),s,p)
                    drawCircle(Pearl,r*.27f,p)
                }
            }
        }
    }
}

@Composable
internal fun ColumnScope.BrushLab(s: ToolOptions) {
    val color by Studio.selectedColor.collectAsState()
    val brush by Studio.brushType.collectAsState()
    val presets by Studio.presets.collectAsState()
    var storing by remember { mutableStateOf(false) }
    val recent by Studio.recentColors.collectAsState()
    val fill by Studio.semanticFillEnabled.collectAsState()
    val ink = BlankCanvasPalette.drawingInk(color, recent)
    val usingInk = !color.isEraser && !fill
    var gradientPage by remember { mutableStateOf(s.gradient != null && usingInk) }
    Row(Modifier.fillMaxWidth().weight(1f),horizontalArrangement=Arrangement.spacedBy(14.dp)) {
        Pane(Modifier.weight(1f).fillMaxHeight()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Label(if (gradientPage) "双色渐变" else "笔触材质", 18, bold = true)
                Spacer(Modifier.width(10.dp))
                val detail = when {
                    !usingInk -> if (gradientPage) "选色切回画笔" else "选笔效切回画笔"
                    gradientPage -> if (s.gradient == null) "待选终点" else "已启用"
                    s.finish != InkFinish.INK -> s.finish.strokeLabel(brush)
                    else -> ""
                }
                Label(detail, 14, Modifier.weight(1f), color = Ice)
                StudioKey(if (gradientPage) "返回材质" else "双色渐变",
                    active = !gradientPage && usingInk && s.gradient != null) { gradientPage = !gradientPage }
            }
            if(gradientPage) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(20.dp).background(Color(ink.argb), CircleShape).border(1.dp, Pearl, CircleShape))
                    Label("起点色", 15, color = Mist)
                    Label("选择下方的终点色", 16, bold = true)
                }
                val swatches by Studio.mySwatches.collectAsState()
                // A preset may refer to a colour no longer in the recent or personal palette.
                val choices = (swatches.filterNotNull() + recent.map { it.argb } + BlankCanvasPalette.swatches.map { it.argb })
                    .distinct().filter { it != ink.argb }.take(12)
                val end = s.gradient
                val colors = if (end != null && end != ink.argb && end !in choices)
                    choices.take(11) + end else choices
                colors.chunked(6).forEach { row ->
                    Row(horizontalArrangement=Arrangement.spacedBy(9.dp)) {
                        row.forEach { c ->
                            ColorSwatchChip(Color(c), usingInk && s.gradient == c, chipSize = 36.dp, onClick = {
                                // Selecting an endpoint commits to drawing, just like a finish card.
                                // Merely browsing this page must not switch off the eraser.
                                if (color.isEraser) Studio.selectColor(ink)
                                Studio.setSemanticFillEnabled(false)
                                Studio.changeTools(s.copy(coat = SurfaceFinish.FLAT, finish = InkFinish.INK,
                                    gradient = c, tool = CanvasTool.BRUSH))
                                Studio.buttonCue()
                            })
                        }
                    }
                }
                Label("过渡距离  ${(s.transition*100).roundToInt()} cm",16,color=Ice)
                GlassTrackSlider((s.transition-.05f)/2.95f,{ Studio.changeTools(s.copy(transition=.05f+it*2.95f)) },
                    gradientColors=listOf(Color(ink.argb), Color(s.gradient ?: ink.argb)))
                Spacer(Modifier.weight(1f))
                StudioKey("关闭渐变",Modifier.fillMaxWidth(),enabled=s.gradient!=null) { Studio.changeTools(s.copy(gradient=null)) }
            } else {
            val finishes = listOf(InkFinish.GALAXY,InkFinish.BLOOM,InkFinish.AURORA,InkFinish.NEON,
                InkFinish.FIREFLY,InkFinish.STARDUST,InkFinish.PRISM,InkFinish.INK)
            finishes.chunked(4).forEach { row ->
                Row(Modifier.fillMaxWidth().weight(1f),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    row.forEach { finish ->
                        val on = finish==s.finish && s.gradient==null && !s.materialBrush && usingInk
                        val shape = RoundedCornerShape(18.dp)
                        Column(Modifier.weight(1f).fillMaxHeight().depthOffset(if(on) 10.dp else 0.dp)
                            .studioTarget(shape).background(Brush.verticalGradient(listOf(
                                if(on) Color(0xFF203E5B) else Ink.copy(.69f), Ink.copy(.96f))))
                            .border(if(on) 2.dp else 1.dp,if(on) Ice else Mist.copy(.18f),shape)
                            .clickable { Studio.selectInkFinish(finish) }
                            .padding(horizontal=6.dp,vertical=9.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                            Box(Modifier.fillMaxWidth().weight(1f)) {
                                EffectSample(finish, Color(ink.argb), on, Modifier.fillMaxSize())
                                if (on) Box(Modifier.align(Alignment.TopEnd)) { Mark(Glyph.Check, Ice, 15) }
                            }
                            Label(finish.title, 16, color = if (on) Ice else Pearl, bold = on)
                        }
                    }
                }
            }
            }
        }
        Pane(Modifier.width(292.dp).fillMaxHeight()) {
            Param("不透明度",s.opacity,.10f) { Studio.changeTools(s.copy(opacity=it)) }
            Param("边缘硬度",s.hardness,.05f) { Studio.changeTools(s.copy(hardness=it)) }
            Param("防抖",s.smoothing) { Studio.changeTools(s.copy(smoothing=it)) }
            Spacer(Modifier.weight(1f))
            StudioKey("恢复默认笔效",Modifier.fillMaxWidth()) {
                Studio.changeTools(s.copy(coat=com.blankcanvas.spatial.core.paint.SurfaceFinish.FLAT,finish=InkFinish.INK,gradient=null,opacity=1f,hardness=1f,smoothing=.22f))
            }
        }
    }
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(9.dp),verticalAlignment=Alignment.CenterVertically) {
        Label(if(storing) "选择保存位置" else "我的笔刷", 16, color = Mist)
        for (i in 0..2) {
            val p = presets[i]
            val title = when {
                p == null -> "＋  ${i+1}"
                p.eraser -> "${i+1}  橡皮"
                p.gradient != null -> "${i+1}  渐变"
                p.coat != SurfaceFinish.FLAT -> "${i+1}  ${p.coat.title}笔"
                else -> "${i+1}  ${p.finish.title}"
            }
            StudioKey(title, Modifier.weight(1f), active = storing, tint = Ice) {
                if (storing || p == null) Studio.savePreset(i) else {
                    Studio.loadPreset(i)
                    gradientPage = !p.eraser && p.gradient != null
                }
                storing = false
            }
        }
        StudioKey(if(storing) "取消" else "存入",Modifier.width(78.dp),storing) { storing = !storing }
    }
}

@Composable
internal fun ColumnScope.LayersPanel(s: ToolOptions, confirm: Confirm) {
    val count by Studio.selectionCount.collectAsState()
    val usage by Studio.canvasUsagePercent.collectAsState()
    val canEdit = s.writable && count>0
    val names by Studio.layerNames.collectAsState()
    val color by Studio.selectedColor.collectAsState()
    var manage by remember { mutableStateOf(false) }
    var edit by remember(names,s.layer) { mutableStateOf(names[s.layer]) }
    if(manage) {
        Pane(Modifier.fillMaxWidth().weight(1f)) {
            Label("管理图层    ${s.layer+1} / 3",19,bold=true)
            Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                StudioInput(edit,"图层名称",Modifier.weight(1f),12) { edit=it }
                StudioKey("确认更名",active=true,enabled=edit.isNotBlank() && edit.trim()!=names[s.layer] && s.writable) {
                    Studio.renameLayer(edit)
                }
            }
            Label("排序与合并",17,color=Mist)
            Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                for(d in listOf(1,-1)) {
                    val to=s.layer+d
                    StudioKey(if(d==1) "上移一层" else "下移一层",Modifier.weight(1f),enabled=s.writable && to in 0..2) {
                        Studio.moveLayer(to)
                    }
                }
            }
            StudioKey("向下合并",Modifier.fillMaxWidth(),enabled=s.layer>0 && s.writable) {
                confirm("向下合并", "将「${names[s.layer]}」合入「${names[s.layer-1]}」。合并后仍可撤销。") {
                    Studio.moveLayer(s.layer-1,true)
                }
            }
            Label(if(!s.writable) "当前图层已隐藏或锁定" else "只能与已显示、未锁定的层交换或合并",14,color=Mist)
        }
        StudioKey("返回图层",Modifier.fillMaxWidth(),true) { manage=false }
        return
    }
    Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement=Arrangement.spacedBy(14.dp)) {
        Pane(Modifier.weight(1f).fillMaxHeight()) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Label("独立笔迹层", 18, bold=true)
                Spacer(Modifier.weight(1f))
                StudioKey("管理图层") { manage=true }
            }
            for (i in 2 downTo 0) {
                val bit = 1 shl i
                val on = s.visible and bit != 0
                val lock = s.locked and bit != 0
                val active = s.layer == i
                Row(Modifier.fillMaxWidth().weight(1f).depthOffset(if(active) 9.dp else 0.dp)
                    .background(if(active) Ice.copy(.12f) else Ink.copy(.40f),RoundedCornerShape(16.dp)).padding(7.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    StudioKey(names[i],Modifier.weight(1f),active) {
                        Studio.changeTools(s.copy(layer=i,tool=CanvasTool.BRUSH))
                    }
                    StudioKey(if(on) "显示" else "隐藏",Modifier.width(68.dp),!on) {
                        Studio.changeTools(s.copy(visible=s.visible xor bit,tool=CanvasTool.BRUSH))
                    }
                    StudioKey(if(lock) "锁定" else "可画",Modifier.width(68.dp),lock,Coral) {
                        Studio.changeTools(s.copy(locked=s.locked xor bit))
                    }
                }
            }
            Label("底色独立保留 · 笔迹 ${usage.roundToInt()}%", 14, color = Mist)
        }
        Pane(Modifier.width(279.dp).fillMaxHeight()) {
            Label(if(count>0) "选区已就绪" else "局部编辑", 18, bold=true)
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                for(tool in listOf(CanvasTool.SELECT,CanvasTool.LASSO)) StudioKey(tool.title,Modifier.weight(1f),s.tool==tool,enabled=s.writable) {
                    Studio.chooseTool(tool)
                    Studio.closeToolboxWindow()
                }
            }
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                for(tool in listOf(CanvasTool.MOVE,CanvasTool.COPY)) StudioKey(tool.title,Modifier.weight(1f),s.tool==tool,enabled=canEdit) {
                    Studio.chooseTool(tool)
                    Studio.closeToolboxWindow()
                }
            }
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                StudioKey("左转 15°",Modifier.weight(1f),enabled=canEdit) { Studio.changeSelection(angle=.2617994f) }
                StudioKey("右转 15°",Modifier.weight(1f),enabled=canEdit) { Studio.changeSelection(angle=-.2617994f) }
            }
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                StudioKey("缩小",Modifier.weight(1f),enabled=canEdit) { Studio.changeSelection(scale=1f/1.1f) }
                StudioKey("放大",Modifier.weight(1f),enabled=canEdit) { Studio.changeSelection(scale=1.1f) }
            }
            Spacer(Modifier.weight(1f))
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                StudioKey("用当前色",Modifier.weight(1f),enabled=canEdit && !color.isEraser) { Studio.recolorSelection() }
                StudioKey("删除选区",Modifier.weight(1f),enabled=canEdit) { Studio.changeSelection(delete=true) }
            }
        }
    }
    Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        StudioKey("清空当前层",Modifier.weight(1f),enabled=s.writable) {
            confirm("清空当前层", "只清除「${names[s.layer]}」的笔迹。可撤销。") { Studio.clearLayer() }
        }
        StudioKey("取消选区",Modifier.weight(1f),enabled=count>0) { Studio.editor.clearSelection() }
        StudioKey("回到画笔",Modifier.weight(1f),true,enabled=s.writable) {
            Studio.editor.clearSelection()
            Studio.chooseTool(CanvasTool.BRUSH)
            Studio.closeToolboxWindow()
        }
    }
}
