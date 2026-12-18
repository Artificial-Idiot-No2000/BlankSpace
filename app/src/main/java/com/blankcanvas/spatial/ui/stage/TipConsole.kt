package com.blankcanvas.spatial.ui.stage

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.blankcanvas.spatial.core.BlankCanvasCoordinator as Studio
import com.blankcanvas.spatial.core.paint.BrushSizeRange
import com.blankcanvas.spatial.core.paint.EraserTool
import com.blankcanvas.spatial.ui.theme.*
import com.pico.spatial.ui.foundation.layout.offset as depthOffset
import kotlin.math.*

@Composable
private fun Dial(title: String, value: String, setting:Float, accent: Color, changed:(Float)->Unit) {
    val update by rememberUpdatedState(changed)
    Box(Modifier.size(206.dp).studioTarget(CircleShape).pointerInput(Unit) {
        awaitEachGesture {
            val first=awaitFirstDown(requireUnconsumed=false)
            fun turn(p:Offset) {
                val diff=p-Offset(size.width*.5f,size.height*.5f)
                if(diff.getDistance()<size.width*.10f) return
                val angle=atan2(diff.x,-diff.y)*180f/PI.toFloat()
                update(((angle+137f)/274f).coerceIn(0f,1f))
            }
            turn(first.position)
            first.consume()
            while(true) {
                val p=awaitPointerEvent().changes.firstOrNull { it.id==first.id } ?: break
                if(!p.pressed) break
                turn(p.position)
                p.consume()
            }
        }
    }, contentAlignment=Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val r=size.minDimension*.4f
            drawCircle(Brush.radialGradient(listOf(Color(0xff26354D),Color(0xff0A1528))),r*1.17f)
            val stroke=Stroke(width=r*.105f,cap=StrokeCap.Round)
            val start=center-Offset(r,r)
            val bounds=Size(r*2,r*2)
            drawArc(Color.White.copy(.12f),133f,274f,false,start,bounds,style=stroke)
            drawArc(accent,133f,274f*setting,false,start,bounds,style=stroke)
            for(i in 0..24) {
                val theta=(-137f+274f*i/24f)*PI.toFloat()/180f
                val n=Offset(sin(theta),-cos(theta))
                drawLine(if(i/24f<=setting) accent else Mist.copy(.44f),
                    center+n*r*.86f,center+n*r*(if(i%3==0) .76f else .81f),r*.015f)
            }
            val theta=(-137f+274f*setting)*PI.toFloat()/180f
            val point=center+Offset(sin(theta),-cos(theta))*r
            drawCircle(accent.copy(.23f),r*.20f,point)
            drawCircle(Pearl,r*.117f,point)
        }
        Column(Modifier.depthOffset(14.dp),horizontalAlignment=Alignment.CenterHorizontally) {
            Label(title,16,color=accent)
            Label(value,23,bold=true)
        }
    }
}

@Composable
internal fun TipConsole() {
    val s by Studio.tools.collectAsState()
    val brush by Studio.brushRadiusMeters.collectAsState()
    val color by Studio.selectedColor.collectAsState()
    val fill by Studio.semanticFillEnabled.collectAsState()
    val shape=RoundedCornerShape(32.dp)
    Column(Modifier.width(537.dp).registerSpatialUiSurface("tip_console").background(StudioGlass,shape)
        .border(1.dp,Ice.copy(.29f),shape).padding(24.dp,18.dp),
        verticalArrangement=Arrangement.spacedBy(10.dp),horizontalAlignment=Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            Label("旋转调节",21,bold=true)
            Spacer(Modifier.weight(1f))
            Label(if (color.isEraser) "橡皮 · 第${s.layer+1}层" else color.nameZh,17,color=Mist)
            Spacer(Modifier.width(15.dp))
            IconKey(Glyph.Close){ Studio.closeContext() }
        }
        if (color.isEraser && fill) Column(Modifier.height(206.dp),
            horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(12.dp,Alignment.CenterVertically)) {
            Label("擦底色按高亮范围生效",18,bold=true)
            StudioKey("改擦笔迹，调节大小") { Studio.setSemanticFillEnabled(false) }
            StudioKey("回到画笔") { Studio.toggleEraser(); Studio.closeContext() }
        } else Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly) {
            Dial(if (color.isEraser) "橡皮半径" else "笔刷半径",
                if (color.isEraser) EraserTool.label(brush) else BrushSizeRange.formatLabel(brush),
                BrushSizeRange.radiusToSlider(brush),Ice) {
                Studio.setBrushRadiusMeters(BrushSizeRange.sliderToRadius(it))
            }
            if (color.isEraser) Column(Modifier.size(206.dp),verticalArrangement=Arrangement.spacedBy(10.dp,Alignment.CenterVertically)) {
                Label("沿左边圆环调大小",17,bold=true)
                Label("擦错可点底栏撤销",15,color=Mist)
                StudioKey("回到画笔", Modifier.fillMaxWidth()) {
                    Studio.toggleEraser()
                    Studio.closeContext()
                }
            } else Dial("不透明度","${(s.opacity*100).roundToInt()}%",(s.opacity-.1f)/.9f,Color(0xffD1B0FF)) {
                Studio.changeTools(s.copy(opacity=.1f+it*.9f))
            }
        }
        Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            StudioKey("物件菜单",Modifier.weight(1f)) { Studio.armContext() }
            StudioKey("调整透视",Modifier.weight(1f)) { Studio.cycleCanvasOpacityMode() }
            StudioKey("完成",Modifier.weight(1f),true) { Studio.closeContext() }
        }
    }
}

@Composable
internal fun ObjectMenu() {
    val hit by Studio.contextHit.collectAsState()
    val aimed=hit ?: return
    val whole by Studio.wholeObjectFill.collectAsState()
    val eraser by Studio.selectedColor.collectAsState()
    val shape=RoundedCornerShape(24.dp)
    Column(Modifier.width(366.dp).registerSpatialUiSurface("object_menu")
        .background(StudioGlass,shape).border(1.dp,Ice.copy(.3f),shape).padding(13.dp),
        verticalArrangement=Arrangement.spacedBy(9.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Label(aimed.partName ?: aimed.semanticCategory.displayNameZh,18,modifier=Modifier.weight(1f),color=Ice,bold=true)
            StudioKey("部件",Modifier.width(65.dp),active = !whole) { Studio.changeFillScope(false) }
            Spacer(Modifier.width(6.dp))
            StudioKey("整件",Modifier.width(65.dp),active = whole) { Studio.changeFillScope(true) }
            Spacer(Modifier.width(8.dp))
            IconKey(Glyph.Close) { Studio.closeContext() }
        }
        Row(horizontalArrangement=Arrangement.spacedBy(9.dp)) {
            StudioKey(if(eraser.isEraser) "擦底色" else "整块填色",Modifier.weight(1.2f),true) { Studio.contextFill() }
            StudioKey("取色",Modifier.weight(1f)) { Studio.contextPick() }
            StudioKey("锁面",Modifier.weight(1f)) { Studio.contextPin() }
        }
    }
}
