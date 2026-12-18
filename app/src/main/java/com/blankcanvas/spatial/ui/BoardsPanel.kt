package com.blankcanvas.spatial.ui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.blankcanvas.spatial.core.BlankCanvasCoordinator as Studio
import com.blankcanvas.spatial.core.paint.*
import com.blankcanvas.spatial.ui.theme.*
import kotlin.math.roundToInt

@Composable
internal fun ColumnScope.BoardsPanel(locked:Boolean,confirm: Confirm) {
    val desk=Studio.boards
    val sheets by desk.items.collectAsState()
    val id by desk.active.collectAsState()
    val timeline by Studio.timelineState.collectAsState()
    val blocked=timeline.editNeedsFreeBranch
    val busy by desk.busy.collectAsState()
    val loading by Studio.libraryBusy.collectAsState()
    val sheet=sheets.firstOrNull { it.id==id }
    var tab by remember { mutableIntStateOf(0) }
    var ratio by remember { mutableFloatStateOf(1.5f) }
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
        for(i in 1..3) {
            val b=sheets.firstOrNull { it.id==i }
            StudioKey(if(b?.reference==true) "参考 $i" else "画板 $i", Modifier.weight(1f),id==i && b!=null,enabled=b!=null) {
                desk.active.value=i
            }
        }
        StudioKey(if(blocked) "分支已满" else "＋ 新画板",Modifier.weight(1.1f),
            active=sheet==null && !blocked,enabled=locked && sheets.size<3 && !blocked) {
            if(desk.add(ratio)) tab=0
        }
    }
    Row(Modifier.weight(1f).fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(14.dp)) {
        Pane(Modifier.width(209.dp).fillMaxHeight()) {
            Label("空间画板",18,bold=true)
            listOf("纸张与背景","位置与方向","参考图片").forEachIndexed { i,title ->
                StudioKey(title,Modifier.fillMaxWidth(),tab==i) { tab=i }
            }
            Spacer(Modifier.weight(1f))
            Label(if(blocked) "请重做到最后一步" else if(sheet==null) "最多同时摆放 3 幅" else
                "${(sheet.width*100).roundToInt()} × ${(sheet.height*100).roundToInt()} cm",15,color=Ice)
        }
        Pane(Modifier.weight(1f).fillMaxHeight()) {
            when(tab) {
                0 -> {
                    Label("新画板比例",16,color=Mist)
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        listOf(1.5f to "横向",1f to "正方形",.667f to "竖向").forEach { (x,n) ->
                            StudioKey(n,Modifier.weight(1f),x==ratio) { ratio=x }
                        }
                    }
                    if(sheet!=null) {
                        Label("当前画板",16,color=Mist)
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            Ground.entries.forEach { g ->
                                StudioKey(g.label,Modifier.weight(1f),sheet.ground==g && !sheet.reference,enabled=!loading) {
                                    if(g==Ground.PHOTO && sheet.image.isEmpty()) Studio.pickDocument(background=sheet.id)
                                    else desk.ground(g)
                                }
                            }
                        }
                        StudioKey("移除这一幅",Modifier.fillMaxWidth(),enabled=locked) {
                            confirm("移除画板", "这块画板和板上的笔迹会一起移除。可通过撤销恢复。") { desk.remove() }
                        }
                    } else {
                        Label(if(locked) "选好比例后，点右上角新建" else "请先锁定房间",16,color=Ice)
                        Label("画板随作品保存，也能独立导出",15,color=Mist)
                    }
                }
                1 -> if(sheet==null) Label("先建一块画板",17,color=Mist) else {
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        StudioKey("缩小",Modifier.weight(1f)) { desk.adjust(scale=1f/1.12f) }
                        StudioKey("放大",Modifier.weight(1f)) { desk.adjust(scale=1.12f) }
                        StudioKey("移回面前",Modifier.weight(1.2f)) { desk.adjust(reset=true) }
                    }
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        StudioKey("拉近",Modifier.weight(1f)){ desk.adjust(depth=-.12f) }
                        StudioKey("推远",Modifier.weight(1f)){ desk.adjust(depth=.12f) }
                        StudioKey("转左",Modifier.weight(1f)){ desk.adjust(turn=-.14f) }
                        StudioKey("转右",Modifier.weight(1f)){ desk.adjust(turn=.14f) }
                    }
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        StudioKey("上仰",Modifier.weight(1f)){ desk.adjust(tilt=-.14f) }
                        StudioKey("下俯",Modifier.weight(1f)){ desk.adjust(tilt=.14f) }
                        StudioKey("逆时针",Modifier.weight(1f)){ desk.adjust(roll=.14f) }
                        StudioKey("顺时针",Modifier.weight(1f)){ desk.adjust(roll=-.14f) }
                    }
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        StudioKey("并排摆放",Modifier.weight(1f),enabled=sheets.size>1) { desk.lineup() }
                        StudioKey("拖动摆放",Modifier.weight(1f),true) { desk.begin(BoardTask.MOVE) }
                    }
                }
                else -> {
                    Label("选择一张照片或插画",17,bold=true)
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        StudioKey("悬挂参考图",Modifier.weight(1f),true,enabled=locked && !loading && sheets.size<3) {
                            Studio.pickDocument()
                        }
                        StudioKey("作为背景",Modifier.weight(1f),enabled=locked && !loading && sheet!=null) {
                            Studio.pickDocument(background=id)
                        }
                    }
                    StudioKey("读取 Import 文件夹最新图片",Modifier.fillMaxWidth(),enabled=locked && !loading) {
                        Studio.pickDocument(background=if(sheets.size==3) id else 0,inbox=true)
                    }
                    if(sheet!=null && sheet.image.isNotEmpty()) {
                        StudioKey(if(sheet.reference) "切为可绘画背景" else "切为只读参考图",Modifier.fillMaxWidth()) { desk.flipReference() }
                    } else Label(if(sheets.size==3) "三幅已满，将更新当前画板背景" else "支持 JPG、PNG、WebP",14,color=Mist)
                }
            }
        }
    }
    Row(horizontalArrangement=Arrangement.spacedBy(9.dp)) {
        StudioKey("图案贴墙",Modifier.weight(1f),enabled=locked && sheet!=null && !sheet.reference){ desk.begin(BoardTask.STAMP) }
        StudioKey(if(busy) "正在导出…" else "高清 PNG",Modifier.weight(1f),enabled=!busy && locked && sheet!=null){ desk.export() }
        StudioKey("回到画室",Modifier.weight(1f),true){
            if(sheet!=null && !sheet.reference) {
                Studio.chooseTool(CanvasTool.BRUSH)
                Studio.changeTools(Studio.tools.value.copy(space=PaintSpace.SURFACE,constrain=false))
            }
            Studio.closeToolboxWindow()
        }
    }
}
