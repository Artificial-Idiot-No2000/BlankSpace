package com.blankcanvas.spatial.ui.stage

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.ui.layout.ContentScale
import com.blankcanvas.spatial.core.mesh.MeshSourceMode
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.unit.dp
import com.blankcanvas.spatial.core.BlankCanvasCoordinator as Studio
import com.blankcanvas.spatial.core.Lesson
import com.blankcanvas.spatial.core.RoomAccess
import com.blankcanvas.spatial.platform.LaunchActivity
import com.blankcanvas.spatial.core.TourState
import com.blankcanvas.spatial.core.gun.HandTool
import com.blankcanvas.spatial.core.paint.CanvasTool
import com.blankcanvas.spatial.ui.theme.*
import com.pico.spatial.ui.foundation.layout.offset as depthOffset
import kotlinx.coroutines.delay
import kotlin.math.*
import kotlin.random.Random

private val dawn = Color(0xffffb07f)
private val aqua = Color(0xff74f4ef)
private val dusk = Color(0xff0c132c)
private val lilac = Color(0xffbc9cff)

@Composable
internal fun FirstLight(tour: TourState) {
    val motion by Studio.introMotion.collectAsState()
    val locked by Studio.isSpaceLocked.collectAsState()
    val mode by Studio.meshSourceMode.collectAsState()
    val history by Studio.timelineState.collectAsState()
    val canUndo by Studio.canUndo.collectAsState()
    val canRedo by Studio.canRedo.collectAsState()
    val fresh = !canUndo && !canRedo && history.totalCommitCount <= 1
    val portal = mode != MeshSourceMode.ATELIER && fresh
    val access by Studio.roomAccess.state.collectAsState()
    val allowScan = access == RoomAccess.State.GRANTED
    val offerScan = RoomAccess.canStartFromWelcome(tour.opening, mode, fresh) &&
        (!allowScan || !Studio.tracksRealRoom)
    val real = Studio.tracksRealRoom || mode == MeshSourceMode.REAL_DEVICE ||
        (mode == MeshSourceMode.AUTO && allowScan)
    val phase = remember { mutableFloatStateOf(if (motion) 0f else 1f) }
    LaunchedEffect(tour.quick,motion,offerScan) {
        // Draw once at a bounded rate. Never start an infinite recomposition during scanning.
        if (motion) {
            val start = withFrameNanos { it }
            do {
                val t = (withFrameNanos { it }-start)/1_450_000_000f
                phase.floatValue = t.coerceIn(0f,1f)
                if (t>=1f) break
                delay(34)
            } while (true)
        } else phase.floatValue = 1f
        if (tour.quick && !offerScan) {
            delay(if (motion) 1000 else 650)
            if (Studio.tour.state.value == tour) Studio.enterStudio(false)
        }
    }
    val shape = RoundedCornerShape(40.dp)
    Box(Modifier.registerSpatialUiSurface("first_light").size(820.dp,440.dp)
        .clip(shape).background(dusk).border(1.5.dp,Brush.linearGradient(listOf(
            aqua.copy(.65f),lilac.copy(.2f),dawn.copy(.7f))),shape)) {
        val stars = remember { val random = Random(71)
            List(147) { Offset(random.nextFloat()*820f,random.nextFloat()*340f) } }
        val stereo = !Studio.simulatedHardware
        Canvas(Modifier.fillMaxSize()) {
            scale(size.width/820f,size.height/440f,Offset.Zero) {
                sky(stars, phase.floatValue)
                if (!stereo) river(phase.floatValue)
            }
        }
        if (stereo) {
            Canvas(Modifier.fillMaxSize().depthOffset(8.dp)) {
                scale(size.width/820f,size.height/440f,Offset.Zero) { river(phase.floatValue) }
            }
        }
        Column(Modifier.align(Alignment.CenterStart)
            .then(if (stereo) Modifier.depthOffset(19.dp) else Modifier).padding(start=52.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                Mark(Glyph.Pen, aqua, 22)
                Label("B L A N K   S P A C E", 14, color=aqua, bold=true)
            }
            Spacer(Modifier.height(16.dp))
            Label("零色空间", 62, bold=true)
            Label("把身边的世界变成画布", 24, color=Color(0xffe3edf5))
            Spacer(Modifier.height(36.dp))
            Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                LaunchKey(when {
                    locked && !fresh -> "继续创作"
                    offerScan && access == RoomAccess.State.SETTINGS -> "扫描设置"
                    offerScan -> "扫描房间"
                    real && !locked -> "扫描房间"
                    mode == MeshSourceMode.ATELIER -> "进入画室"
                    else -> "开始创作"
                }, true) {
                    if (offerScan) LaunchActivity.enableRoom(fromWelcome = true)
                    else {
                        Studio.enterStudio(false)
                        if (real && !locked && fresh) Studio.requestWalkAtEntry()
                    }
                }
                LaunchKey(if (tour.resume != null) "继续教程" else "新手教程", false) { Studio.enterStudio(true) }
            }
            Spacer(Modifier.height(23.dp))
            Row(verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(9.dp)) {
                Box(Modifier.size(6.dp).background(dawn,CircleShape))
                Label(when {
                    offerScan && access == RoomAccess.State.SETTINGS -> "请在设置中允许空间数据，或直接进入画室"
                    offerScan && access == RoomAccess.State.RETRY -> "未开启扫描 · 可重试或直接进入画室"
                    offerScan && !allowScan -> "扫描需空间权限 · 画室可直接进入"
                    !Studio.simulatedHardware && (offerScan || (real && !locked && fresh)) ->
                        "先用准星对准桌沿，停稳一秒"
                    offerScan -> "已允许空间数据 · 点按开始扫描"
                    tour.quick && real && !locked -> "即将进入扫描 · 请留意周围环境"
                    tour.quick -> "即将进入 · 请留意周围环境"
                    !real && mode == MeshSourceMode.AUTO -> "当前是练习房间，可在空间菜单切换"
                    else -> "留出活动空间，避开真实障碍物"
                }, 14, color=Mist)
            }
        }
        val right = Modifier.align(Alignment.CenterEnd).padding(end=47.dp)
            .then(if (stereo) Modifier.depthOffset(15.dp) else Modifier)
        if (portal || mode == MeshSourceMode.ATELIER) {
            SeaWindow(right, mode == MeshSourceMode.ATELIER)
        } else {
            Column(right.width(285.dp).padding(20.dp), horizontalAlignment=Alignment.CenterHorizontally,
                verticalArrangement=Arrangement.spacedBy(12.dp)) {
                Mark(Glyph.Room, dawn, 65)
                Label("当前空间", 20, bold=true)
                Label("进入后可从「空间」切换房间", 15, color=Mist)
            }
        }
    }
}

/** The portal is rendered from the actual packaged geometry. Decode off the
 * render thread and keep the whole doorway usable while the image loads. */
@Composable
private fun SeaWindow(modifier: Modifier, current: Boolean) {
    val view = com.blankcanvas.spatial.ui.seaPreview()
    val arch = RoundedCornerShape(topStart=158.dp,topEnd=158.dp,bottomStart=25.dp,bottomEnd=25.dp)
    Box(modifier.size(315.dp,350.dp).studioTarget(arch).background(Color(0xff204a60))
        .border(2.dp, Brush.verticalGradient(listOf(Color(0xffffe8ba), Color(0x88a9e3eb))), arch)
        .clickable {
            Studio.enterStudio(false)
            if (!current) Studio.selectMeshSourceMode(MeshSourceMode.ATELIER)
        }) {
        view?.let { Image(it, null, Modifier.fillMaxSize(), contentScale=ContentScale.Crop) }
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(133.dp)
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xe60a2034), Color(0xff0a1f31)))))
        Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal=23.dp,vertical=19.dp),
            verticalAlignment=Alignment.CenterVertically) {
            Column(verticalArrangement=Arrangement.spacedBy(3.dp)) {
                Label("海滨画室", 24, bold=true)
                Label(if (current) "回到画架前" else "免扫描 · 直接创作", 15, color=Color(0xffffdfac))
            }
            Spacer(Modifier.weight(1f))
            Box(Modifier.size(44.dp).background(Color(0xfffee3b6),CircleShape), contentAlignment=Alignment.Center) {
                Label("→", 24, color=dusk, bold=true)
            }
        }
    }
}

@Composable
private fun LaunchKey(label: String, primary: Boolean, choose: ()->Unit) {
    val contour = RoundedCornerShape(20.dp)
    Row(Modifier.width(if(primary) 156.dp else 134.dp).height(57.dp)
        .then(if (Studio.simulatedHardware) Modifier else Modifier.depthOffset(if (primary) 12.dp else 4.dp))
        .studioTarget(contour)
        .background(if (primary) Brush.horizontalGradient(listOf(aqua,Ice)) else Brush.linearGradient(
            listOf(Color(0xcc393c64),Color(0xdd27304b))))
        .border(1.dp,Color.White.copy(.25f),contour).clickable(onClick=choose),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp,Alignment.CenterHorizontally)) {
        Label(label,18,bold=true,color=if(primary) dusk else Pearl)
        if (primary) Label("→",23,color=dusk)
    }
}

private fun DrawScope.sky(stars: List<Offset>, phase: Float) {
    val eased=1f-(1f-phase).pow(3)
    val glow = Offset(608f,197f-29f*eased)
    drawRect(Brush.radialGradient(listOf(Color(0xff447f8c),Color(0xff1b4059),Color(0xff102138),dusk),glow,586f))
    for ((i,star) in stars.withIndex()) {
        if (star.x < 398 && star.y > 40) continue
        val a = .5f+.18f*cos(i*1.25f+phase*6.28f)
        drawCircle(Pearl.copy(a), if (i%7==1) 1.43f else .73f, star)
        if (i%19==1) {
            drawLine(Pearl.copy(a),star-Offset(4f,0f),star+Offset(4f,0f),1f)
            drawLine(Pearl.copy(a),star-Offset(0f,5f),star+Offset(0f,5f),1f)
        }
    }
    for(i in 0..2) {
        drawCircle((if (i==1) dawn else aqua).copy(.2f),194f+12*i,Offset(612f,242f),
            style=Stroke(if (i==1) 1.1f else .7f))
    }
}

private fun DrawScope.river(phase: Float) {
    val end = (120*(1f-(1f-phase).pow(3))).roundToInt()
    if (end < 1) return
    for ((strand,col) in listOf(Color(0xff00c6b7),aqua,Color(0xfffedca9),dawn).withIndex()) {
        val path=Path()
        for (j in 0..end) {
            val t=j/120f
            val x=885f-550*t
            val y=336f+46f*sin(t*8.4f+strand*.19f)+98*t*t+4f*strand
            if (j==0) path.moveTo(x,y) else path.lineTo(x,y)
        }
        drawPath(path,col.copy(.09f),style=Stroke(15f,cap=StrokeCap.Round))
        drawPath(path,col.copy(.8f),style=Stroke(if(strand==2) 3.4f else 1.6f,cap=StrokeCap.Round))
    }
}

@Composable
internal fun TourControls(
    tour: TourState, locked: Boolean, inTools: Boolean = false,
    handTool: HandTool = HandTool.GUN, erasing: Boolean = false,
) {
    val step = tour.lesson ?: return
    val saving by Studio.libraryBusy.collectAsState()
    val prev = step.ordinal > if (locked) 1 else 0
    val canUndo by Studio.canUndo.collectAsState()
    val canRedo by Studio.canRedo.collectAsState()
    val labels = Studio.tools.collectAsState().value
    val inPalette by Studio.isPalette3DVisible.collectAsState()
    val openingPalette by Studio.paletteOpening.collectAsState()
    val message by Studio.welcomeToastText.collectAsState()
    val finish = step==Lesson.FINISH
    val fill by Studio.semanticFillEnabled.collectAsState()
    val note = when {
        step==Lesson.FILL && fill -> "指向高亮物件并点一下，完成后会自动回到画笔"
        step==Lesson.SHAPE && inTools && labels.tool.shape -> "选好图形后，点「开始绘画」回到房间拖出图形"
        step==Lesson.LAYER && inTools -> "点左边另一层的名称，确保它可见、可画"
        step==Lesson.SAVE && saving -> "正在写入作品，请稍候"
        step==Lesson.SAVE && !message.isNullOrBlank() && message!!.contains("失败") -> message!!
        step==Lesson.DRAW -> firstStrokeHint(handTool, labels, inTools, Studio.simulatedHardware, fill || erasing)
        step==Lesson.WIDTH && inPalette -> "先收起色盘，再到画笔页选择另一种粗细"
        step==Lesson.WIDTH && Studio.simulatedHardware -> "打开画笔页，选择与当前不同的笔宽"
        step==Lesson.COLOR && openingPalette -> "正在准备色盘，打开后选一块不同的颜料"
        step==Lesson.COLOR && inPalette -> "选一块不同的颜料，然后收起色盘"
        step==Lesson.UNDO && !canUndo -> "先在墙上画一笔，就可以尝试撤销"
        step==Lesson.REDO && !canRedo -> "先撤销一笔，右弯箭头就会亮起"
        step==Lesson.SHAPE && labels.tool.shape -> "在墙面拖动，看清轮廓后松开完成图形"
        else -> step.hint
    }
    val action = when (step) {
        Lesson.LOCK -> "知道了"
        Lesson.DRAW -> if (labels.writable) "自由笔" else "选画层"
        Lesson.UNDO -> "撤销"
        Lesson.REDO -> "重做"
        Lesson.COLOR -> when {
            openingPalette -> "取消打开"
            inPalette -> "收起色盘"
            else -> "打开色盘"
        }
        Lesson.WIDTH -> "调笔宽"
        Lesson.SHAPE -> "选图形"
        Lesson.FILL -> if(fill) "关闭填色" else "整块填色"
        Lesson.LAYER -> "选画层"
        Lesson.SAVE -> "保存作品"
        Lesson.FINISH -> "完成"
    }
    Column(Modifier.registerSpatialUiSurface("tour_controls").width(610.dp)
        .background(StudioGlass,RoundedCornerShape(25.dp)).padding(16.dp,12.dp),
        verticalArrangement=Arrangement.spacedBy(9.dp)) {
        if(inTools) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                Label("%02d / 10".format(step.ordinal+1),15,color=aqua,bold=true)
                Label(if(step==Lesson.SAVE) "已换层，回到房间后点「保存作品」" else note,
                    15,modifier=Modifier.weight(1f),color=Pearl)
                StudioKey("回到房间") { Studio.closeToolboxWindow() }
            }
            return@Column
        }
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(9.dp)) {
            Label(if (finish) "已实操  ${tour.completedCount}/10" else "%02d / 10".format(step.ordinal+1),
                14,color=aqua,bold=true)
            Label(step.title,18,bold=true)
            Spacer(Modifier.weight(1f))
            repeat(10) { i ->
                Box(Modifier.size(if (i==step.ordinal) 23.dp else 11.dp,6.dp).background(
                    when { i==step.ordinal -> aqua; tour.passed and (1 shl i)!=0 -> lilac; else -> Color.White.copy(.18f) },CircleShape))
            }
        }
        Label(note,16,color=Pearl)
        Row(horizontalArrangement=Arrangement.spacedBy(9.dp),verticalAlignment=Alignment.CenterVertically) {
            StudioKey("上一步",enabled=prev) { Studio.tour.back(locked) }
            if (!finish && step!=Lesson.LOCK) StudioKey("跳过本步") { if(step==Lesson.FILL) Studio.setSemanticFillEnabled(false); Studio.tour.next() }
            if (!finish) StudioKey("稍后练习") { if(step==Lesson.FILL) Studio.setSemanticFillEnabled(false); Studio.tour.leave() }
            Spacer(Modifier.weight(1f))
            if (step!=Lesson.LOCK) StudioKey(action,Modifier.width(122.dp),true,enabled=when(step) {
                Lesson.UNDO -> canUndo
                Lesson.REDO -> canRedo
                Lesson.SAVE -> !saving
                else -> true
            }) {
                Studio.notifyUiInteraction(280)
                when(step) {
                    Lesson.DRAW -> if (!labels.writable) Studio.openLessonShelf(3) else Studio.chooseTool(CanvasTool.BRUSH)
                    Lesson.UNDO -> Studio.undoLastStroke()
                    Lesson.REDO -> Studio.redoLastStroke()
                    Lesson.COLOR -> Studio.setSpatialPalette3DVisible(!openingPalette && !inPalette)
                    Lesson.WIDTH -> Studio.openLessonShelf(0)
                    Lesson.SHAPE -> Studio.openLessonShelf(1)
                    Lesson.FILL -> {
                        if(!fill) Studio.chooseTool(CanvasTool.BRUSH)
                        Studio.setSemanticFillEnabled(!fill)
                    }
                    Lesson.LAYER -> Studio.openLessonShelf(3)
                    Lesson.SAVE -> Studio.saveCurrentSnapshot()
                    Lesson.FINISH -> Studio.tour.next()
                    Lesson.LOCK -> Unit
                }
            }
        }
    }
}
