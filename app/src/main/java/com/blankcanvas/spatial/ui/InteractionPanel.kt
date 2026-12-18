package com.blankcanvas.spatial.ui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.blankcanvas.spatial.core.BlankCanvasCoordinator as Studio
import com.blankcanvas.spatial.core.RenderLevel
import com.blankcanvas.spatial.ui.theme.*
import com.pico.spatial.ui.design.Switch

@Composable
private fun Choice(title: String, active: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().height(44.dp),verticalAlignment=Alignment.CenterVertically) {
        Label(title, 16)
        Spacer(Modifier.weight(1f))
        Switch(checked=active,onCheckedChange=change)
    }
}

@Composable
internal fun ColumnScope.InteractionPanel(locked: Boolean) {
    val prefs by Studio.controls.collectAsState()
    var help by remember { mutableStateOf(false) }
    var layout by remember { mutableStateOf(false) }
    var mixing by remember { mutableStateOf(false) }
    if (mixing) {
        val fx by Studio.fxLevel.collectAsState()
        val room by Studio.roomLevel.collectAsState()
        val muted by Studio.isAudioMuted.collectAsState()
        Row(Modifier.fillMaxWidth().weight(1f),horizontalArrangement=Arrangement.spacedBy(14.dp)) {
            Pane(Modifier.weight(1f).fillMaxHeight()) {
                Label("绘画与操作",18,bold=true)
                Label("音效  "+(fx*100+.5f).toInt()+"%",16,color=Ice)
                GlassTrackSlider(fx, { Studio.mixAudio(it,room) })
                Choice("全部静音", muted) { Studio.setAudioMuted(it) }
                Spacer(Modifier.weight(1f))
                StudioKey("试听填色",Modifier.fillMaxWidth(),enabled=!muted && fx>0f) {
                    Studio.soundManager.playAt(com.blankcanvas.spatial.core.audio.SpatialSoundManager.SoundEffect.SEMANTIC_FILL,
                        Studio.soundManager.listener + Studio.soundManager.forward)
                }
            }
            Pane(Modifier.weight(1f).fillMaxHeight()) {
                Label("房间氛围",18,bold=true)
                Label("环境声  "+(room*100+.5f).toInt()+"%",16,color=Ice)
                GlassTrackSlider(room, { Studio.mixAudio(fx,it) })
                Choice("主题环境声",prefs.ambience) { Studio.setControls(prefs.copy(ambience=it)) }
                Label("在沉浸模式下随房间主题播放",14,color=Mist)
                Spacer(Modifier.weight(1f))
                StudioKey("恢复默认音量",Modifier.fillMaxWidth()) { Studio.mixAudio(.8f,.7f) }
            }
        }
        StudioKey("返回交互设置",Modifier.fillMaxWidth(),true) { mixing=false }
        return
    }
    if(layout) {
        Row(Modifier.fillMaxWidth().weight(1f),horizontalArrangement=Arrangement.spacedBy(14.dp)) {
            Pane(Modifier.weight(1f).fillMaxHeight()) {
                Label("底栏位置",18,bold=true)
                Label("高度",15,color=Mist)
                GlassTrackSlider((prefs.dockHeight+.045f)/.155f,{ Studio.setControls(prefs.copy(dockHeight=it*.155f-.045f)) })
                Label("距离",15,color=Mist)
                GlassTrackSlider((.05f-prefs.dockDepth)/.22f,{ Studio.setControls(prefs.copy(dockDepth=.05f-it*.22f)) })
                Label("倾角",15,color=Mist)
                GlassTrackSlider((prefs.dockPitch+.30f)/.70f,{ Studio.setControls(prefs.copy(dockPitch=it*.70f-.30f)) })
                Label("关闭面板后按新位置显示",14,color=Ice)
            }
            Pane(Modifier.weight(1f).fillMaxHeight()) {
                Label("空间偏好",18,bold=true)
                Choice("侧栏放在右手边",prefs.railRight){ Studio.setControls(prefs.copy(railRight=it)) }
                Choice("落笔时淡出底栏",prefs.focus){ Studio.setControls(prefs.copy(focus=it)) }
                Choice("主题动态效果",prefs.motion){ Studio.setControls(prefs.copy(motion=it)) }
                Choice("主题环境声",prefs.ambience){ Studio.setControls(prefs.copy(ambience=it)) }
                Spacer(Modifier.weight(1f))
                StudioKey("重置位置",Modifier.fillMaxWidth()) {
                    Studio.setControls(prefs.copy(dockLow=false,dockHeight=0f,dockDepth=0f,dockPitch=0f,railRight=false))
                }
            }
        }
        StudioKey("返回交互设置",Modifier.fillMaxWidth(),true) { layout=false }
        return
    }
    if (help) {
        FieldGuide { help = false }
        return
    }
    Row(Modifier.fillMaxWidth().weight(1f),horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Pane(Modifier.weight(1f).fillMaxHeight()) {
            Label("手柄与手势", 18, bold = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StudioKey("左手画",Modifier.weight(1f),prefs.left) { Studio.setControls(prefs.copy(left=true)) }
                StudioKey("右手画",Modifier.weight(1f),!prefs.left) { Studio.setControls(prefs.copy(left=false)) }
            }
            Choice("抬起副手显示菜单",prefs.wrist) { Studio.setControls(prefs.copy(wrist=it)) }
            if (Studio.simulatedHardware) {
                Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
                    Label("手柄触感", 16)
                    Spacer(Modifier.weight(1f))
                    Label("仅头显可用", 14, color = Mist)
                }
            } else {
                Choice("手柄触感",prefs.haptics) { Studio.setControls(prefs.copy(haptics=it)) }
            }
            Choice("记住色盘位置",prefs.pinned) { Studio.setControls(prefs.copy(pinned=it)) }
            Spacer(Modifier.weight(1f))
            StudioKey("把色盘移回面前",Modifier.fillMaxWidth(),enabled=locked) { Studio.showPaletteCentered() }
        }
        Pane(Modifier.weight(1f).fillMaxHeight()) {
            Label("舒适度", 18, bold=true)
            Choice("低位操作栏",prefs.dockLow) { Studio.setControls(prefs.copy(dockLow=it)) }
            Choice("收起操作栏",prefs.hideDock) { Studio.setControls(prefs.copy(hideDock=it)) }
            Label("环境和粒子细节", 16, color = Mist)
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                RenderLevel.entries.forEach { level ->
                    StudioKey(level.title,Modifier.weight(1f),prefs.quality==level) {
                        Studio.setControls(prefs.copy(quality=level))
                    }
                }
            }
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                StudioKey("位置与专注",Modifier.weight(1.45f)) { layout=true }
                StudioKey("声音",Modifier.weight(1f)) { mixing=true }
            }
            Spacer(Modifier.weight(1f))
            StudioKey("查看使用引导", Modifier.fillMaxWidth(),true) { help=true }
        }
    }
}
