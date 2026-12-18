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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.blankcanvas.spatial.core.BlankCanvasCoordinator as Studio
import com.blankcanvas.spatial.core.ResultWindowTab
import com.blankcanvas.spatial.core.battle.*
import com.blankcanvas.spatial.core.paint.BlankCanvasPalette
import com.blankcanvas.spatial.core.paint.BrushType
import com.blankcanvas.spatial.ui.theme.*
import com.pico.spatial.ui.foundation.layout.offset as depthOffset
import kotlin.math.*

private fun percent(n: Float) = areaLabel(n)

@Composable
private fun MatchPoster(state: BattleUiState, modifier: Modifier) {
    val primary = Color(state.teamPreset.playerArgb)
    val rival = Color(state.teamPreset.aiArgb)
    val precision = state.precision
    Box(modifier.background(Brush.linearGradient(listOf(primary.copy(.29f),Color(0xff212a46),
        rival.copy(.24f))),RoundedCornerShape(24.dp)),contentAlignment=Alignment.Center) {
        Canvas(Modifier.fillMaxSize().clip(RoundedCornerShape(24.dp))) {
            val ring = size.minDimension*.28f
            for(i in 1..5) drawCircle(primary.copy(.07f),ring*i*.61f,style=Stroke(density))
            repeat(17) { n ->
                drawCircle(if(n%2==0) primary else rival,density*(1.4f+n%3*.8f),
                    Offset(size.width*.08f+size.width*.83f*((n*29)%91)/91f,size.height*((n*43)%97)/97f))
            }
        }
        if (precision) {
            Canvas(Modifier.size(134.dp).depthOffset(15.dp)) {
                val r = size.minDimension*.43f
                drawCircle(Pearl,r*1.06f)
                drawCircle(primary,r)
                drawCircle(Pearl,r*.66f)
                drawCircle(Coral,r*.32f)
                repeat(4) { i ->
                    val a = PI.toFloat()*i/2
                    val d = Offset(cos(a)*r,sin(a)*r)
                    drawLine(Pearl,center+d*1.09f,center+d*1.29f,density*3f)
                }
            }
            Box(Modifier.size(16.dp).depthOffset(30.dp).background(Pearl,CircleShape))
        } else {
            BrushSample(BrushType.BOMB,primary,Modifier.size(130.dp).offset((-34).dp,(-15).dp).depthOffset(12.dp))
            BrushSample(BrushType.BOMB,rival,Modifier.size(108.dp).offset(36.dp,21.dp).depthOffset(22.dp))
            Box(Modifier.size(62.dp).depthOffset(37.dp).background(Ink,CircleShape),contentAlignment=Alignment.Center) {
                Label(if(state.options.partnership==Partnership.TEAM) "组队" else "VS", 23, color = Pearl, bold = true)
            }
        }
    }
}

@Composable
internal fun ColumnScope.Battle(state: BattleUiState, live: Boolean) {
    val stats by Studio.areaStats.collectAsState()
    val book by Studio.book.collectAsState()
    val daily = DailyGoal.current()
    val precision=state.precision
    val team=state.teamPreset
    val seconds=state.totalDurationSeconds.toInt()
    LaunchedEffect(live, precision, team) {
        if (!live) {
            // Let the tab and selection render before the first native mesh is created.
            kotlinx.coroutines.delay(420)
            Studio.prepareFirstTarget()
        }
    }
    var lobby by remember { mutableStateOf(false) }
    val room by Studio.room.state.collectAsState()
    if (!live && (lobby || room.open)) {
        Lobby(state) {lobby=false}
        return
    }
    var help by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }

    if (confirm && live) {
        ConfirmCanvasAction("中止本局","本局不计入战绩，将恢复对战前的画布。",cancel={confirm=false}) {
            confirm=false
            Studio.stopTerritoryBattle()
        }
        return
    }
    if (help) {
        Pane(Modifier.fillMaxWidth().weight(1f)) {
            Label("玩法与增益", 21, color = Pearl, bold = true)
            Label("占地  ·  持续涂色争夺区域。连中精灵三次可击晕并夺回附近区域。", 15)
            Label("精准  ·  松开再按才能发射。外环 30 分、中环 60 分、靶心 100 分。", 15)
            Label("2.6 秒内连续命中，每次加 10 分，最多额外加 50 分。", 15, color = Mist)
            Label("击中加号或金边靶，获得 6 秒增益", 17, color = Ice, bold = true)
            for (bonus in PaintBonus.entries) {
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(14.dp).background(Color(bonus.color),CircleShape))
                    Label(bonus.title, 16, color = Color(bonus.color), bold = true)
                    Label(when(bonus) {
                        PaintBonus.WIDE -> "扩大涂色范围或靶面"
                        PaintBonus.DRIFT -> "精灵或靶面移动变慢"
                        PaintBonus.ECHO -> "占地额外飞溅，精准双倍得分"
                    }, 15)
                }
            }
        }
        StudioKey("知道了",Modifier.fillMaxWidth(),active=true) {help=false}
        return
    }
    if (live) {
        Row(Modifier.weight(1f),horizontalArrangement=Arrangement.spacedBy(16.dp)) {
            MatchPoster(state,Modifier.weight(1f).fillMaxHeight())
            Column(Modifier.weight(1.2f).fillMaxHeight(),verticalArrangement=Arrangement.spacedBy(13.dp,Alignment.CenterVertically)) {
                Label(if(state.waiting) "等待对方结算" else if (state.paused) "已暂停" else "对战进行中", 22, color = Ice, bold = true)
                Label(state.formattedTimer, 36, color = Pearl, bold = true)
                Label(state.options.kind.label+" · "+state.options.partnership.label, 17)
                Label(if(precision) "${state.combinedPoints} 分    连击 ${state.score.combo}" else
                    "己方 ${percent(state.own(stats.playerPercent))}    对方 ${percent(state.opponent(stats.aiPercent))}", 16, color = Mist)
                StudioKey("玩法说明",Modifier.fillMaxWidth()) {help=true}
            }
        }
        Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            StudioKey("中止并返回",Modifier.weight(1f)) {confirm=true}
            if (!state.paired) StudioKey(if(state.options.practice) "练习报告" else "提前结算",Modifier.weight(1f),enabled=state.countdown==0) {Studio.finishBattleEarly()}
            StudioKey(if(room.peerPause && !room.myPause) "对方暂停" else if(state.paused) "继续对战" else "暂停",Modifier.weight(1.25f),true,enabled=!state.waiting && (!room.peerPause || room.myPause)) {
                Studio.pauseMatch(!state.paused)
            }
        }
        return
    }

    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
        for (kind in MatchKind.entries) {
            StudioKey(kind.label,Modifier.weight(1f),state.options.kind==kind,tint=Coral) {
                Studio.chooseRules(kind,seconds,state.options.partnership)
            }
        }
        StudioKey("双人",Modifier.width(74.dp)) {lobby=true}
        StudioKey("玩法",Modifier.width(74.dp)) {help=true}
        StudioKey("战绩",Modifier.width(76.dp)) { Studio.openResultWindow(ResultWindowTab.BATTLE_SUMMARY) }
    }
    Row(Modifier.fillMaxWidth().weight(1f),horizontalArrangement=Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(.82f).fillMaxHeight(),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            MatchPoster(state,Modifier.weight(1f).fillMaxWidth())
            Label(if(precision) "瞄准靶心，连续命中" else "抢占房间，涂色更多获胜", 17, bold=true)
            Label(if(precision) "每次按下一发  ·  连击加分" else "按住涂色  ·  连中三次击晕精灵", 14, color = Mist)
            if(precision) StudioKey("自由练习 · 不限时",Modifier.fillMaxWidth(),enabled=stats.chunkCount>0 && !room.open) {
                Studio.practice()
            } else StudioKey(if(state.options.adaptive) "动态难度 · 已开启" else "动态难度",Modifier.fillMaxWidth(),
                state.options.adaptive,enabled=!room.open) { Studio.setAdaptive(!state.options.adaptive) }
        }
        Pane(Modifier.weight(1.18f).fillMaxHeight()) {
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
                Label("时长", 15, color = Mist)
                for (t in listOf(30,90,180)) StudioKey("${t} 秒",Modifier.weight(1f),seconds==t) {
                    Studio.chooseRules(state.options.kind,t,state.options.partnership)
                }
            }
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
                Label("难度", 15, color = Mist)
                for (level in BattleDifficulty.entries) StudioKey(level.labelZh,Modifier.weight(1f),state.difficulty==level) {
                    Studio.setBattleDifficulty(level)
                }
            }
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
                Label("配色", 15, color = Mist)
                for (pair in BlankCanvasPalette.teamPresets) {
                    val on=pair.id==team.id
                    Row(Modifier.weight(1f).height(46.dp).studioTarget(RoundedCornerShape(16.dp))
                        .background(if(on) Ice.copy(.13f) else Ink.copy(.6f))
                        .border(if(on) 2.dp else 1.dp,if(on) Ice else Mist.copy(.12f),RoundedCornerShape(16.dp))
                        .clickable {Studio.setTeamPreset(pair)},
                        horizontalArrangement=Arrangement.Center,verticalAlignment=Alignment.CenterVertically) {
                        SpatialPigmentOrb(Color(pair.playerArgb),orbSize=27.dp)
                        SpatialPigmentOrb(Color(pair.aiArgb),orbSize=27.dp)
                    }
                }
            }
            if (!precision) {
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp), verticalAlignment=Alignment.CenterVertically) {
                    Label("精灵", 15, color = Mist)
                    for(count in 1..2) StudioKey("$count 只",Modifier.weight(1f),state.spiritCount==count) {
                        Studio.setSpiritCount(count)
                    }
                }
            } else Row(Modifier.height(44.dp),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                Label("外环 30", 15, color = Mist);Label("中环 60", 15, color = Pearl);Label("靶心 100", 15, color = Coral, bold = true)
            }
            val best = book.bestFor(state)
            Label("同规则最佳    "+when { best==null -> "暂无记录"; precision -> "$best 分"; else -> percent(best*.01f) }, 15, color = Ice)
        }
    }
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        StudioKey("返回创作",Modifier.weight(.78f)) {Studio.setAppMode(AppMode.CREATIVE)}
        StudioKey(if(book.day==daily.day) "今日挑战已完成" else "今日 · ${daily.title}",Modifier.weight(1.52f),
            enabled=stats.chunkCount>0) {Studio.dailyMatch()}
        StudioKey(if(stats.chunkCount>0) "开始对战" else "先扫描房间",
            Modifier.weight(1.18f).depthOffset(12.dp), true,Coral,stats.chunkCount>0,Glyph.Match) {Studio.startTerritoryBattle()}
    }
}

@Composable
internal fun MatchHud() {
    // Only the scoreboard observes changing timers and scores.
    val state by Studio.battleState.collectAsState()
    val area by Studio.areaStats.collectAsState()
    val a=Color(state.teamPreset.playerArgb)
    val b=Color(state.teamPreset.aiArgb)
    val connection by Studio.room.state.collectAsState()
    val urgent=state.secondsLeft in 1..10 && !state.options.practice
    val beat=remember { Animatable(0f) }
    LaunchedEffect(state.secondsLeft,urgent,state.playing) {
        if(urgent && state.playing && !Studio.economy) {
            beat.snapTo(1f)
            beat.animateTo(0f,tween(520))
        } else beat.snapTo(0f)
    }
    val score=state.score
    val first=state.own(area.playerPercent)
    val second=state.opponent(area.aiPercent)
    val p1=if (state.precision) state.combinedPoints.toFloat() else first
    val p2=if (state.precision) score.opponent.toFloat() else second
    Column(Modifier.registerSpatialUiSurface("hud_top_banner").width(436.dp)
        .background(StudioGlass, RoundedCornerShape(23.dp))
        .drawBehind {
            val alpha=beat.value
            if(alpha>0f) drawRoundRect(Coral.copy(alpha*.19f),cornerRadius=CornerRadius(23.dp.toPx()))
        }
        .border(1.dp,if(urgent) Coral else Mist.copy(.22f),RoundedCornerShape(23.dp))
        .padding(16.dp,9.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            Label(if(state.precision) "${state.combinedPoints} 分" else percent(first), 21, color = a, bold = true, modifier = Modifier.weight(1f))
            val time = when {
                state.paired && connection.reconnecting -> "正在重连"
                state.paired && connection.syncing -> "同步中"
                state.waiting -> "等待结算"
                state.paused -> "已暂停"
                state.countdown>0 -> "准备  ${state.countdown}"
                else -> state.formattedTimer
            }
            Box(Modifier.weight(1.22f).depthOffset(12.dp),contentAlignment=Alignment.Center) {
                Label(time, 23, color = if(urgent) Coral else Pearl, bold = true)
            }
            Box(Modifier.weight(1f),contentAlignment=Alignment.CenterEnd) {
                Label(if(state.options.practice) "自由练习" else if(state.precision) "${score.opponent} 分" else percent(second), 21, color = b, bold = true)
            }
        }
        if(state.options.practice) TerritoryTugBar(score.accuracy.toFloat(),100f-score.accuracy,a,Mist.copy(.12f),height=8.dp)
        else TerritoryTugBar(p1,p2,a,b,height=10.dp,relativeShareMode=true)
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            when {
                connection.reconnecting -> Label("已暂停，等待对方恢复连接",15,color=Ice)
                connection.syncing -> Label("等待双方场景就绪",15,color=Ice)
                state.waiting -> Label("本地成绩已锁定", 15, color = Mist)
                state.paused -> Label("继续后恢复计时", 15, color = Mist)
                state.countdown>0 -> Label(if(state.precision) "瞄准彩靶，松开再按" else "按住涂色，连击精灵", 15, color = Pearl)
                state.precision -> Label("命中 ${score.accuracy}%   ·   ${score.combo} 连击", 15, color = Pearl)
                else -> for ((i,s) in state.spirits.withIndex()) {
                    Row(horizontalArrangement=Arrangement.spacedBy(5.dp),verticalAlignment=Alignment.CenterVertically) {
                        Label(if(s.isStunned) "击晕 ${s.stunSeconds} 秒" else "精灵 ${i+1}", 14, color = Mist)
                        if (!s.isStunned) repeat(s.maxHitsToBurst) { j ->
                            Box(Modifier.size(8.dp).background(if(j<s.hitCount) Coral else Mist.copy(.28f), CircleShape))
                        }
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            if (score.feedback.isNotBlank() && state.playing) Label(score.feedback, 15, color = Ice, bold = true)
            score.bonus?.let {Label("${it.title} ${score.bonusSeconds} 秒", 14, color = Color(it.color), bold = true)}
        }
    }
}

private data class DockStatus(
    val options: RoundOptions,
    val paused: Boolean,
    val waiting: Boolean,
    val pausedByPeer: Boolean,
)

@Composable
internal fun MatchDock() {
    val room by Studio.room.state.collectAsState()
    val game by Studio.battleState.collectAsState()
    val state by remember {
        derivedStateOf {
            DockStatus(game.options, game.paused, game.waiting, room.peerPause && !room.myPause)
        }
    }
    val paired=state.options.partnership
    val challenge = state.options.challenge
    val hint=when {
        state.waiting -> "等待另一位玩家"
        challenge!=null -> DailyGoal.current(challenge).title
        state.options.practice -> "练习 · 不限时"
        state.options.adaptive -> "动态难度"
        room.reconnecting -> "重连中"
        room.syncing -> "双方同步中"
        paired!=Partnership.SOLO -> paired.label+" · "+(room.latency?.let { "$it ms" } ?: "测延迟")
        state.options.kind==MatchKind.PRECISION -> "瞄准靶心  ·  松开再按"
        else -> "击中加号获得增益"
    }
    Row(Modifier.registerSpatialUiSurface("hud_match_controls").background(StudioGlass,StudioShape)
        .padding(9.dp),horizontalArrangement=Arrangement.spacedBy(9.dp),verticalAlignment=Alignment.CenterVertically) {
        if(state.options.kind==MatchKind.TERRITORY) {
            val snapshot by Studio.heat.collectAsState()
            HeatGrid(snapshot,Color(game.teamPreset.playerArgb),Color(game.teamPreset.aiArgb),Modifier.size(72.dp))
        }
        Label(hint, 15, color = Pearl, bold = true, modifier = Modifier.padding(horizontal=8.dp))
        if(state.options.practice) StudioKey("结束练习",Modifier.width(110.dp),enabled=game.countdown==0) { Studio.finishBattleEarly() }
        StudioKey(if(state.pausedByPeer) "对方暂停" else if(state.paused) "继续" else "暂停",Modifier.width(96.dp),true,enabled=!state.waiting && !state.pausedByPeer && !room.syncing) {
            Studio.pauseMatch(!state.paused)
        }
        StudioKey("菜单",Modifier.width(78.dp)) {Studio.openDockMenu(BattlePhase.ACTIVE)}
    }
}

@Composable
private fun ColumnScope.Lobby(state: BattleUiState, done: ()->Unit) {
    val room by Studio.room.state.collectAsState()
    val locked by Studio.isSpaceLocked.collectAsState()
    val context=androidx.compose.ui.platform.LocalContext.current
    val discovery=remember(room.status,context) { RoomDiscovery(context) }
    val nearby by discovery.nearby.collectAsState()
    DisposableEffect(discovery) {
        if(room.status==RoomStatus.INVITING || room.status==RoomStatus.CLOSED || room.status==RoomStatus.ERROR)
            discovery.start(room.status==RoomStatus.INVITING,Studio.room.boundPort)
        onDispose { discovery.close() }
    }
    var ip by remember { mutableStateOf("") }
    var manual by remember { mutableStateOf(false) }
    var found by remember { mutableIntStateOf(0) }
    var pin by remember { mutableStateOf("") }
    var style by remember { mutableStateOf(Partnership.DUEL) }
    val setup=room.setup
    val kind=setup?.kind ?: state.options.kind
    val format=setup?.style ?: style
    val linked=room.connected
    val active=room.status==RoomStatus.INVITING || room.status==RoomStatus.OPENING
    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        StudioKey(if(linked || active) "离开房间" else "返回") {Studio.leaveRoom();done()}
        Label("局域网双人", 20, color = Pearl, bold = true)
        Spacer(Modifier.weight(1f))
        Label(if(locked) "同一 Wi-Fi  ·  各自锁定房间" else "请先锁定房间", 15, color = if(locked) Mist else Coral)
    }
    if (active || linked) {
        Pane(Modifier.fillMaxWidth().weight(1f)) {
            Label(when {
                linked -> if (room.hosting) "已连接  ·  你是房主" else "已加入  ·  等待房主开始"
                room.status==RoomStatus.INVITING -> "把以下信息告诉另一位玩家"
                else -> "正在连接…"
            }, 19, color = Ice, bold = true)
            if (room.status==RoomStatus.INVITING) {
                Label("地址    ${room.address}", 23, color = Pearl, bold = true)
                Label("房间码    ${room.pin}", 30, color = Ice, bold = true)
            }
            if (setup!=null) {
                Label("${kind.label}   ·   ${format.label}   ·   ${setup.duration} 秒   ·   ${setup.difficulty.labelZh}", 17)
                Label(if(format==Partnership.TEAM) {
                    if(kind==MatchKind.PRECISION) "两人总分挑战精灵队" else "两地平均覆盖率对抗精灵队"
                } else if(kind==MatchKind.PRECISION) "两人各自打靶，比最终得分" else "各自涂色与精灵争地，比最终个人覆盖率", 16, color = Mist)
            }
            if(linked) Label(if (room.ready) "两位玩家已准备" else "等待客人准备", 16, color = if(room.ready) Ice else Mist, bold = true)
            Spacer(Modifier.weight(1f))
            Label((room.latency?.let { "往返 $it ms   ·   " } ?: "")+"仅交换对局数据，不传房间或作品", 14, color = Mist)
        }
        if(linked) {
            if (room.hosting) StudioKey("开始双人对战",Modifier.fillMaxWidth(),active=true,enabled=room.ready) {
                Studio.room.begin()
            } else StudioKey(if(room.ready) "取消准备" else "准备好",Modifier.fillMaxWidth(),active=true,enabled=setup!=null) {
                Studio.room.ready()
            }
        }
        return
    }
    Row(Modifier.weight(1f),horizontalArrangement=Arrangement.spacedBy(14.dp)) {
        Pane(Modifier.weight(1f).fillMaxHeight()) {
            Label("创建房间", 19, color = Pearl, bold = true)
            Label("${state.options.kind.label}    ${state.totalDurationSeconds.toInt()} 秒    ${state.difficulty.labelZh}", 15, color = Mist)
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                for (option in listOf(Partnership.DUEL,Partnership.TEAM)) {
                    StudioKey(option.label,Modifier.weight(1f),style==option) {style=option}
                }
            }
            Label(if(style==Partnership.TEAM) "合并双方成绩挑战精灵" else "比较两位玩家的成绩", 15, color = Mist)
            Spacer(Modifier.weight(1f))
            StudioKey("创建房间码",Modifier.fillMaxWidth(),true,enabled=locked) {Studio.hostDuo(style)}
        }
        Pane(Modifier.weight(1f).fillMaxHeight()) {
            val auto=nearby.isNotEmpty() && !manual
            val selected=if(auto) nearby[found%nearby.size] else ip
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
                Label("加入房间", 19,color=Pearl,bold=true)
                if(nearby.isNotEmpty()) Label(if(manual) "附近房间" else "手动输入",15,color=Ice,
                    modifier=Modifier.studioTarget(CircleShape).clickable { manual=!manual }.padding(10.dp,7.dp))
            }
            if(auto) StudioKey(if(nearby.size==1) "已发现  $selected" else
                "${found%nearby.size+1}/${nearby.size}   $selected   ›",Modifier.fillMaxWidth(),true) { found++ }
            else StudioInput(ip,"局域网地址 · 自动搜索中",Modifier.fillMaxWidth(),15) {ip=it.filter {c->c.isDigit()||c=='.'};manual=true}
            StudioInput(pin,"六位房间码",Modifier.fillMaxWidth(),6) {pin=it.filter {c->c.isDigit()}}
            Spacer(Modifier.weight(1f))
            StudioKey("加入",Modifier.fillMaxWidth(),true,enabled=locked&&selected.isNotBlank()&&pin.length==6) {
                Studio.room.join(selected,pin)
            }
        }
    }
    Label(room.message.ifBlank {"房主先选择玩法和难度  ·  仅向熟人分享地址与房间码"}, 15, color = if(room.status==RoomStatus.ERROR) Coral else Mist)
}
