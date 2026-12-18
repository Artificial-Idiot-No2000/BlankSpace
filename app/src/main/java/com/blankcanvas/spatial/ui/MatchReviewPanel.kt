package com.blankcanvas.spatial.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.blankcanvas.spatial.core.BlankCanvasCoordinator as Studio
import com.blankcanvas.spatial.core.battle.*
import com.blankcanvas.spatial.ui.theme.*
import kotlin.math.*

@Composable
internal fun HeatGrid(frame:MapFrame?,a:Color,b:Color,modifier:Modifier) {
    Canvas(modifier.background(Ink,RoundedCornerShape(12.dp)).padding(5.dp)) {
        val step=size.minDimension/TerritoryMap.SIDE
        val margin=(size.width-size.minDimension)*.5f
        val center=Offset(size.width*.5f,size.height*.5f)
        val cell=Size(step*.89f,step*.89f)
        for(i in 0 until TerritoryMap.SIDE*TerritoryMap.SIDE) {
            val code=frame?.ownership?.get(i)?.toInt() ?: 0
            val shade=when(code) {
                0 -> Mist.copy(.067f)
                127 -> Color(0xFFFFD275)
                else -> (if(code>0) a else b).copy(alpha=.41f+abs(code)*.005f)
            }
            drawRect(shade,Offset(margin+(i%TerritoryMap.SIDE)*step,i/TerritoryMap.SIDE*step),cell)
        }
        drawCircle(Pearl,step*.62f,center)
        drawLine(Pearl,center,center-Offset(0f,step*1.63f),step*.39f)
    }
}

@Composable
internal fun RoundBreakdown(result:BattleResult,a:Color,b:Color) {
    val history by Studio.review.collectAsState()
    val precision=result.options.kind==MatchKind.PRECISION
    val best=history.previousBest
    val current=if(precision) result.score.points else areaUnits(result.personalPercent)
    val text=when {
        result.options.practice -> "自由练习 · 不计入个人战绩"
        result.early -> "提前结束 · 不计入个人战绩"
        best==null -> "首次完成这组规则"
        else -> {
            val diff=current-best
            val value=if(precision) "$best 分" else areaLabel(best*.01f)
            val change=if(precision) "${abs(diff)} 分" else "%.2f 个百分点".format(abs(diff)*.01f)
            "此前同规则最佳 $value   ·   "+when {diff==0->"持平";diff>0->"提高 $change";else->"相差 $change"}
        }
    }
    if(precision) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(20.dp)) {
            Canvas(Modifier.size(134.dp).background(Ink,RoundedCornerShape(20.dp))) {
                val r=size.minDimension*.362f
                val c=Offset(size.width/2,size.height/2)
                for(t in listOf(.32f,.66f,1f)) {
                    drawCircle(if(t==.32f) Coral.copy(.38f) else Ice.copy(.062f),r*t,c)
                    drawCircle(Pearl.copy(.42f),r*t,c,style=Stroke(1.dp.toPx()))
                }
                for(v in history.shots) {
                    val scale=r*min(1f,1.27f/max(.01f,hypot(v.x,v.y)))
                    val p=c+Offset(v.x*scale,-v.y*scale)
                    drawCircle(when(v.ring){0 -> Coral;3 -> Color(0xFFFFD66D);else -> a},2.35.dp.toPx(),p)
                }
            }
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(9.dp)) {
                Label("落点分布    ·    平均用时 "+(history.reactionMs?.let { if(it<1000) "$it 毫秒" else "%.2f 秒".format(it/1000f) } ?: "—"),17,bold=true)
                Label("从出靶到命中计时，脱靶用红点标示",14,color=Mist)
                Label(text,15,color=Ice)
            }
        }
    } else {
        val frames=history.frames
        if(frames.isEmpty()) { Label(text,15,color=Ice);return }
        var index by remember(history) { mutableIntStateOf(frames.lastIndex) }
        var running by remember(history) { mutableStateOf(false) }
        LaunchedEffect(running) {
            if(!running) return@LaunchedEffect
            while(index<frames.lastIndex) {
                kotlinx.coroutines.delay((6500L/frames.size).coerceIn(36L,185L))
                index++
            }
            running=false
        }
        val now=frames[index.coerceIn(frames.indices)]
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(18.dp)) {
            HeatGrid(now,a,b,Modifier.size(142.dp))
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(9.dp)) {
                Label("本地占地   ${now.elapsed.toInt()} 秒      ${areaLabel(now.team)}   /   ${areaLabel(now.rival)}",16,bold=true)
                Label(if(result.options.partnership==Partnership.SOLO) "金色代表争夺区域，白点为开局位置" else
                    "地图显示本地争夺，比分包含双人成绩",14,color=Mist)
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    StudioKey(if(running) "暂停" else if(index==frames.lastIndex) "回放" else "继续",Modifier.weight(1f),true) {
                        if(index==frames.lastIndex) index=0
                        running=!running
                    }
                    StudioKey("前一段",Modifier.weight(1f),enabled=index>0) {
                        running=false;index=(index-frames.size/8-1).coerceAtLeast(0)
                    }
                    StudioKey("最后",Modifier.weight(1f),enabled=index<frames.lastIndex) {
                        running=false;index=frames.lastIndex
                    }
                }
                Label(text,15,color=Ice)
            }
        }
    }
}
