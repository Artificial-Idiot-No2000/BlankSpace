package com.blankcanvas.spatial.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.draw.clip
import com.blankcanvas.spatial.core.mesh.WorldVisualStyle
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blankcanvas.spatial.core.BlankCanvasCoordinator as Studio
import com.blankcanvas.spatial.core.ResultWindowTab
import com.blankcanvas.spatial.core.battle.*
import com.blankcanvas.spatial.core.paint.BlankCanvasPalette
import com.blankcanvas.spatial.core.battle.BattlePhase
import com.blankcanvas.spatial.core.battle.BattleResult
import com.blankcanvas.spatial.core.paint.BrushType
import com.blankcanvas.spatial.core.paint.WorkCard
import com.blankcanvas.spatial.core.paint.WorkVersions
import com.blankcanvas.spatial.core.paint.WorkLibrary
import com.blankcanvas.spatial.core.paint.StudioFiles
import androidx.compose.ui.platform.LocalContext
import com.blankcanvas.spatial.core.paint.SavePhase
import com.blankcanvas.spatial.ui.theme.*
import com.pico.spatial.ui.foundation.layout.offset as depthOffset
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun percent(value: Float) = areaLabel(value)

@Composable
fun ResultWindowContent(modifier: Modifier = Modifier) {
    DisposableEffect(Unit) {
        Studio.isResultMounted = true
        onDispose { Studio.isResultMounted = false }
    }
    val activeTab by Studio.resultTab.collectAsState()
    val battle by Studio.battleState.collectAsState()
    val snapshots by Studio.snapshots.collectAsState()
    val area by Studio.areaStats.collectAsState()
    val summary = activeTab == ResultWindowTab.BATTLE_SUMMARY
    val locked by Studio.isSpaceLocked.collectAsState()
    val busy by Studio.libraryBusy.collectAsState()
    val ready = locked && area.chunkCount > 0 && battle.phase != BattlePhase.ACTIVE && !busy
    var legacy by remember(activeTab) { mutableStateOf<WorkCard?>(null) }
    var deleting by remember(activeTab) { mutableStateOf<WorkCard?>(null) }

    Column(modifier.registerSpatialUiSurface("result_window").fillMaxSize().clip(StudioShape)
        .background(StudioGlass, StudioShape).border(1.dp, Color.White.copy(.2f), StudioShape)
        .padding(22.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        val old = legacy
        if (old != null) {
            ConfirmCanvasAction("载入旧版作品", "旧版作品没有房间定位信息。仅在原房间载入，错位可撤销。", cancel = { legacy = null }) {
                legacy = null
                Studio.loadWork(old, allowLegacy = true)
            }
            return@Column
        }
        val pending = deleting
        if (pending != null) {
            ConfirmCanvasAction("移入回收站", "将「${pending.title}」移入回收站？之后仍可恢复。", cancel = { deleting = null }) {
                deleting = null
                Studio.deleteSnapshot(pending)
            }
            return@Column
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StudioKey("战绩", Modifier.width(114.dp), summary, icon = Glyph.Match) {
                Studio.openResultWindow(ResultWindowTab.BATTLE_SUMMARY)
            }
            StudioKey("作品库", Modifier.width(114.dp), !summary, icon = Glyph.Gallery) {
                Studio.openGalleryWindow()
            }
            val message by Studio.welcomeToastText.collectAsState()
            val status by Studio.library.saveStatus.collectAsState()
            val failed = !summary && status.phase == SavePhase.FAILED
            val feedback = when {
                failed -> "保存失败 · 已保留画布"
                !summary && status.writing -> status.label()
                busy -> "正在处理…"
                else -> message.orEmpty()
            }
            Label(feedback, 15, color = if (failed) Coral else Ice, modifier = Modifier.weight(1f))
            if (failed) StudioKey("重试保存", active = true, tint = Coral, enabled = !busy) { Studio.library.retrySave() }
            else if (!summary) StudioKey("保存当前作品", enabled = ready) { Studio.saveCurrentSnapshot() }
            IconKey(Glyph.Close) { Studio.closeResultWindow() }
        }
        if (!summary) {
            Gallery(snapshots, ready, { legacy = it }) { deleting = it }
            return@Column
        }
        val result = battle.lastResult
        if (result == null) {
            BookPanel()
            Spacer(Modifier.weight(1f))
            StudioKey("开始对战", Modifier.fillMaxWidth(), active = true, enabled = ready) {
                Studio.startTerritoryBattle()
            }
            return@Column
        }
        Scorecard(result)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StudioKey(if (result.options.partnership==Partnership.SOLO) "再来一局" else "双人房间",
                Modifier.weight(1f).depthOffset(8.dp), active = true, enabled = ready) {
                if (result.options.partnership==Partnership.SOLO) Studio.rematch()
                else {
                    Studio.setAppMode(AppMode.BATTLE)
                    Studio.closeResultWindow()
                    Studio.openToolboxWindow()
                }
            }
            if (result.options.kind==MatchKind.TERRITORY) StudioKey("保存战果", Modifier.weight(1f),
                enabled = battle.phase == BattlePhase.FINISHED && !busy) {
                Studio.saveCurrentSnapshot("争锋战果 ${result.rank.badge}级") { Studio.openGalleryWindow() }
            }
            StudioKey("回到创作", Modifier.weight(1f)) {
                Studio.setAppMode(AppMode.CREATIVE)
                Studio.closeResultWindow()
            }
        }
    }
}

@Composable
private fun BookPanel() {
    val book by Studio.book.collectAsState()
    val daily=DailyGoal.current()
    Pane(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
            listOf("对战" to "${book.games} 场","获胜" to "${book.wins} 场","当前连胜" to book.streak.toString(),
                "最高连胜" to book.longest.toString()).forEach { (label,value) ->
                Column(verticalArrangement=Arrangement.spacedBy(4.dp)) {
                    Label(label, 15, color = Mist)
                    Label(value, 21, color = Ice, bold = true)
                }
            }
        }
        Label("占地最高 ${percent(book.coverage*.01f)}    ·    精准最高 ${book.points} 分", 16)
        if (book.recent.isNotBlank()) Label("最近    "+book.recent.toList().joinToString("   "), 15, color = Mist)
        Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            for (badge in Medal.entries) {
                val on=book.owns(badge)
                Box(Modifier.weight(1f).height(40.dp)
                    .background(if(on) Color(0xFF624F3D) else Color.White.copy(.05f),CircleShape),
                    contentAlignment=Alignment.Center) {
                    Label((if(on) "★  " else "")+badge.title, 15, color = if(on) Color(0xFFFFD68D) else Mist, bold = on)
                }
            }
        }
        Label("今日挑战    ${daily.kind.label} · ${daily.title}    "+if (book.day==daily.day) "已完成" else "待完成", 15, color = if(book.day==daily.day) Ice else Pearl)
    }
}

@Composable
private fun ColumnScope.Scorecard(result: BattleResult) {
    val palette=BlankCanvasPalette.teamPresets.firstOrNull {it.id==result.teamId} ?: BlankCanvasPalette.teamPresets.first()
    val player=Color(palette.playerArgb)
    val ai=Color(palette.aiArgb)
    val precision=result.options.kind==MatchKind.PRECISION
    val solo=result.options.partnership==Partnership.SOLO
    val a=if(precision) result.finalPoints.toFloat() else result.playerPercent
    val b=if(precision) result.score.opponent.toFloat() else result.aiPercent
    val title=if(result.options.practice) "自由练习报告" else if(result.early) "提前结算 · 不计战绩" else result.headline
    val rival=if(result.options.partnership==Partnership.DUEL) "对方" else "精灵"
    val self=if(result.options.partnership==Partnership.TEAM) "合作" else "我方"
    var details by remember(result) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(14.dp)) {
        Box(Modifier.size(74.dp),contentAlignment=Alignment.Center) {
            BrushSample(BrushType.BOMB,Ice,Modifier.fillMaxSize())
            Box(Modifier.depthOffset(16.dp).size(46.dp).background(Ice,CircleShape),contentAlignment=Alignment.Center) {
                Label(if(result.options.practice) "练" else result.rank.badge, 27, color = Ink, bold = true)
            }
        }
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(7.dp)) {
            Label(title, 22, color = Pearl, bold = true)
            Label("${result.options.kind.label}  ·  ${result.options.partnership.label}  ·  ${result.duration} 秒  ·  ${result.difficulty.labelZh}", 15, color = Mist)
        }
        StudioKey(if(details) "本局详情" else "个人记录") { details=!details }
    }
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(14.dp)) {
        if (details) BookPanel() else {
            Pane(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                    Label("$self    "+if(precision) "${result.finalPoints} 分" else percent(a), 21, color = player, bold = true)
                    if(!result.options.practice) Label("$rival    "+if(precision) "${result.score.opponent} 分" else percent(b), 21, color = ai, bold = true)
                }
                if(!result.options.practice) TerritoryTugBar(a,b,player,ai,height=13.dp,relativeShareMode=precision || !solo)
                if (precision) {
                    val s=result.score
                    Label("命中  ${s.hits} / ${s.shots}     ·     命中率 ${s.accuracy}%     ·     靶心 ${s.centers}     ·     最高连击 ${s.longest}", 16)
                } else Label("本地占地 ${"%.2f".format(result.playerAreaSqm)} m²     ·     击晕 ${result.spiritBurstsTriggered} 次     ·     房间覆盖 ${percent(result.totalCoveragePercent)}", 16)
                if (!solo) Label(if(precision) "个人 ${result.score.points} 分    ·    另一位玩家 ${result.peer.points} 分"
                    else "个人 ${percent(result.personalPercent)}    ·    另一位玩家 ${percent(result.peer.paint*.01f)}", 15, color = Mist)
                val challenge=result.options.challenge?.let {DailyGoal.current(it)}
                if(challenge!=null) Label("今日 · ${challenge.title}    "+if(challenge.met(result)) "已达成" else "未达成", 16, color = Ice, bold = true)
            }
            RoundBreakdown(result,player,ai)
            if(!precision && solo) {
                for (stat in result.semanticStats) Row(verticalAlignment=Alignment.CenterVertically) {
                    Label(stat.group.displayNameZh, 15, color = Pearl, modifier=Modifier.width(90.dp))
                    Label(percent(stat.playerPercent), 15, color = player, modifier=Modifier.width(72.dp))
                    TerritoryTugBar(stat.playerPercent,stat.aiPercent,player,ai,height=9.dp,modifier=Modifier.weight(1f))
                    Spacer(Modifier.width(16.dp))
                    Label(percent(stat.aiPercent), 15, color = ai)
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.EmptyState(icon: Glyph, title: String) {
    Column(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically)) {
        Mark(icon, Ice, 52)
        Label(title, 20, color = Mist)
    }
}

@Composable
internal fun StudioInput(value: String, hint: String, modifier: Modifier, limit: Int = 36, change: (String) -> Unit) {
    com.pico.spatial.ui.design.TextField(value, { change(it.replace("\n"," ").take(limit)) },
        modifier, placeholder = { Label(hint, 15, color = Mist) },singleLine=true)
}

@Composable
private fun ArtworkImage(card: WorkCard, modifier: Modifier) {
    val image by produceState<android.graphics.Bitmap?>(null,card.id,card.timestampMs) {
        value = null
        value = Studio.thumbnail(card)
    }
    Box(modifier.clip(RoundedCornerShape(16.dp)).background(Color(0xff10192c)),
        contentAlignment=Alignment.Center) {
        val bmp = image
        if (bmp==null) SpatialPigmentOrb(Color(card.color),orbSize=50.dp,modifier=Modifier.depthOffset(8.dp))
        else Image(bmp.asImageBitmap(),card.title,Modifier.fillMaxSize(),contentScale=ContentScale.Fit)
        if (card.draft) Label("草稿", 13, color = Ice, bold = true, modifier = Modifier.align(Alignment.TopStart).padding(10.dp))
        if (card.favorite) Label("★", 21, color = Color(0xFFFFCF75), bold = true, modifier = Modifier.align(Alignment.TopEnd).padding(9.dp))
    }
}

@Composable
private fun VersionKey(
    work: WorkCard, stamp: String, index: Int, active: Boolean, enabled: Boolean, select: () -> Unit,
) {
    val foreground = if (!enabled) Mist.copy(.46f) else if (active) Ink else Pearl
    val shape = RoundedCornerShape(15.dp)
    Column(
        modifier = Modifier.fillMaxWidth().height(62.dp).studioTarget(shape, enabled)
            .background(if (active && enabled) Ice else Color.White.copy(.085f))
            .clickable(enabled = enabled) { select(); Studio.buttonCue() }
            .padding(horizontal = 13.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Label(work.title, 16, modifier = Modifier.weight(1f), color = foreground, bold = active)
            Label("#$index", 14, color = foreground, bold = active)
        }
        Label(stamp, 14, color = if (active) foreground else Mist)
    }
}

@Composable
private fun ColumnScope.Gallery(snapshots: List<WorkCard>, ready: Boolean, legacy: (WorkCard) -> Unit, delete: (WorkCard) -> Unit) {
    var filter by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var selection by remember { mutableStateOf<String?>(null) }
    var extras by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var pendingPurge by remember { mutableStateOf<WorkCard?>(null) }
    var curating by remember { mutableStateOf(false) }
    var curated by remember { mutableStateOf<List<String>>(emptyList()) }
    val busy by Studio.libraryBusy.collectAsState()
    val fmt = remember { SimpleDateFormat("MM-dd  HH:mm", Locale.getDefault()) }
    val item = snapshots.firstOrNull { it.id==selection }
    if (item!=null) {
        var editing by remember(item.id) { mutableStateOf(false) }
        var title by remember(item.id,item.title) { mutableStateOf(item.title) }
        val roomMatch = item.roomKey.isEmpty() || item.roomKey==Studio.library.roomKey
        val style = WorldVisualStyle.entries.firstOrNull { it.id==item.style }?.shortNameZh ?: "经典白模"
        val creative by Studio.appMode.collectAsState()
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(14.dp)) {
            StudioKey("返回作品库",enabled=!busy) {selection=null;extras=false}
            Label(item.title, 19, color = Pearl, bold = true, modifier = Modifier.weight(1f))
            StudioKey(if(extras) "详情" else "版本和导出",enabled=!busy) { extras=!extras;editing=false }
            IconKey(Glyph.Trash,enabled=!busy) { delete(item) }
        }
        if (extras) {
            val versions = remember(snapshots, item.family) { WorkVersions.of(item, snapshots) }
            val clock = remember { SimpleDateFormat("MM-dd   HH:mm:ss", Locale.getDefault()) }
            var exported by remember(item.id) { mutableStateOf<String?>(null) }
            fun export(animated: Boolean) {
                exported = null
                Studio.exportWork(item, animated) { directory -> exported = directory }
            }
            Row(Modifier.fillMaxWidth().weight(1f),horizontalArrangement=Arrangement.spacedBy(14.dp)) {
                Pane(Modifier.weight(1f).fillMaxHeight()) {
                    Label("已保存的版本   ${versions.size}",17,bold=true)
                    if(versions.isEmpty()) Label("将草稿另存为作品以保留版本",14,color=Mist)
                    LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(7.dp)) {
                        itemsIndexed(versions, key = { _, work -> work.id }) { index, work ->
                            VersionKey(work, clock.format(Date(work.timestampMs)),
                                WorkVersions.number(versions.size, index), work.id == item.id, !busy) {
                                selection = work.id
                            }
                        }
                    }
                }
                Pane(Modifier.weight(1f).fillMaxHeight()) {
                    Label("携带与分享",17,bold=true)
                    StudioKey("导出可编辑工程",Modifier.fillMaxWidth(),true,enabled=!busy) { export(false) }
                    StudioKey("导出笔迹延时 GIF",Modifier.fillMaxWidth(),enabled=!busy) { export(true) }
                    StudioKey("移入当前房间",Modifier.fillMaxWidth(),enabled=ready && item.triangles>0) {
                        Studio.arrangeWorks(listOf(item),true)
                    }
                    val path = exported
                    if (path == null) {
                        Label("迁移只复制可见笔迹，可重新摆放",14,color=Mist)
                    } else {
                        Label("已导出至", 14, color = Mist)
                        com.pico.spatial.ui.design.Text(text = path, color = Ice, fontSize = 14.sp, maxLines = 3)
                    }
                }
            }
            StudioKey("返回详情",Modifier.fillMaxWidth(),enabled=!busy) { extras=false }
            return
        }
        if (editing) {
            Pane(Modifier.fillMaxWidth()) {
                Label(if(item.draft) "为草稿取名，另存为作品" else "重命名作品", 18, bold=true)
                StudioInput(title,"作品名称",Modifier.fillMaxWidth()) { title=it }
                Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    StudioKey("取消",Modifier.weight(1f)) { editing=false; title=item.title }
                    StudioKey("保存",Modifier.weight(1f),true,enabled=title.isNotBlank() && !busy) {
                        editing=false
                        Studio.library.revise(item,name=title)
                        if(item.draft) {filter=0; selection=null;query=""}
                    }
                }
            }
            return
        }
        Row(Modifier.fillMaxWidth().height(202.dp),horizontalArrangement=Arrangement.spacedBy(16.dp)) {
            ArtworkImage(item,Modifier.weight(1.05f).fillMaxHeight().depthOffset(8.dp))
            Column(Modifier.weight(1f).fillMaxHeight(),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                Label("$style    ·    ${fmt.format(Date(item.timestampMs))}", 15, color = Mist)
                Label(if(roomMatch) "覆盖 ${percent(item.coveragePercent)}" else "不同房间 · 可预览笔迹", 15, color = Ice)
                Spacer(Modifier.weight(1f))
                StudioKey("立体预览与回放",Modifier.fillMaxWidth(),true,enabled=ready,icon=Glyph.Orbit) {
                    Studio.present(item)
                }
                StudioKey("载入画布",Modifier.fillMaxWidth(),enabled=ready&&roomMatch) {
                    if (item.roomKey.isEmpty()) legacy(item) else Studio.loadWork(item)
                }
            }
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            StudioKey(if (item.favorite) "已收藏" else "收藏",Modifier.weight(1f),item.favorite,
                tint=Color(0xFFF6D599),enabled=!busy) {
                Studio.library.revise(item,favorite=!item.favorite)
                if(item.draft) {filter=1;selection=null;query=""}
            }
            StudioKey("重命名",Modifier.weight(1f),enabled=!busy) {editing=true}
            StudioKey("复制",Modifier.weight(1f),enabled=!busy) {
                Studio.library.revise(item,copy=true)
                filter=0; selection=null; query=""
            }
            StudioKey("导出 PNG",Modifier.weight(1.2f),enabled=!busy) {Studio.present(item,false)}
            StudioKey("导出 GLB",Modifier.weight(1.2f),enabled=!busy) {Studio.present(item,true)}
        }
        Label(when {
            busy -> "正在处理作品…"
            item.draft -> "收藏、重命名会将草稿另存为作品"
            creative==AppMode.BATTLE -> "载入或预览将返回创作"
            else -> "PNG 为透明背景  ·  GLB 含可见笔迹和已上色表面"
        }, 14, color = Mist)
        return
    }
    if (importing) {
        val ctx = LocalContext.current.applicationContext
        var request by remember { mutableLongStateOf(0L) }
        val last by Studio.projectImports.latest.collectAsState()
        val receipt = last.forRequest(request)
        val problem = receipt?.problem
        LaunchedEffect(receipt?.added) {
            receipt?.added?.let { id ->
                filter = 0
                query = ""
                extras = false
                selection = id
                importing = false
            }
        }
        val preview by produceState<android.graphics.Bitmap?>(null,ctx) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                // Make the displayed USB folder available before the first copy.
                runCatching { com.blankcanvas.spatial.core.paint.ProjectImports.folder(ctx.getExternalFilesDir(null)) }
                runCatching {
                    ctx.assets.open(WorkLibrary.SAILBOAT_IMAGE).use { stream ->
                        val options = android.graphics.BitmapFactory.Options().apply { inSampleSize = 4 }
                        android.graphics.BitmapFactory.decodeStream(stream, null, options)
                    }
                }.getOrNull()
            }
        }
        Row(Modifier.weight(1f).fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(14.dp)) {
            Pane(Modifier.weight(1f).fillMaxHeight()) {
                Label("星河帆船",21,bold=true)
                Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .background(Color(0xff10192c)),contentAlignment=Alignment.Center) {
                    val image = preview
                    if (image != null) Image(image.asImageBitmap(),"五种笔迹的画布实景",
                        Modifier.fillMaxSize(),contentScale=ContentScale.Fit)
                    else SpatialPigmentOrb(Ice,orbSize=42.dp,modifier=Modifier)
                }
                Label("在海滨画室里，给帆船添一轮月亮",14,color=Mist)
                StudioKey("用示例新建作品",Modifier.fillMaxWidth(),true,enabled=!busy) {
                    Studio.library.addSailboat(ctx.cacheDir, { ctx.assets.open(WorkLibrary.SAILBOAT) }) { id ->
                        query = ""
                        filter = 0
                        extras = false
                        importing = false
                        selection = id
                    }
                }
            }
            Pane(Modifier.weight(1.25f).fillMaxHeight()) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement=Arrangement.spacedBy(9.dp)) {
                    Label("导入可编辑工程",21,bold=true)
                    Label(problem?.message ?: if (receipt?.pending == true) "正在等待工程文件…"
                        else "选择 .bcp 文件，单独保存到作品库",15,
                        color=if (problem == null) Mist else Ice)
                    StudioKey("选择工程文件",Modifier.fillMaxWidth(),enabled=!busy) {
                        request = Studio.pickDocument(project=true)
                    }
                    Label("没有选择器时，把文件复制到",15,color=Mist)
                    com.pico.spatial.ui.design.Text(text=StudioFiles.inboxPath(ctx.packageName),
                        color=Ice,fontSize=15.sp,maxLines=3)
                    StudioKey(if (problem == null) "读取文件夹中的最新工程" else "重新读取最新工程",
                        Modifier.fillMaxWidth(),enabled=!busy) {
                        request = Studio.pickDocument(project=true,inbox=true)
                    }
                }
            }
        }
        StudioKey("返回作品库",Modifier.fillMaxWidth(),enabled=!busy) { importing=false }
        return
    }
    val discard=pendingPurge
    if(discard!=null) {
        ConfirmCanvasAction("永久删除","彻底移除「${discard.title}」的这个版本？此操作无法撤销。",
            cancel={pendingPurge=null}) { Studio.library.retrieve(discard,true);pendingPurge=null }
        return
    }
    Row(Modifier.fillMaxWidth().height(48.dp),verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        if(!curating) {
            listOf("全部","收藏","草稿","回收站").forEachIndexed { i,name ->
                StudioKey(name,Modifier.width(if(i==3) 78.dp else 60.dp),i==filter) {filter=i}
            }
            StudioInput(query,"搜索",Modifier.weight(1f)){query=it}
            StudioKey("导入与示例",enabled=!busy) { importing=true }
            StudioKey("布展",enabled=ready && snapshots.isNotEmpty()) { curating=true;curated=emptyList();filter=0;query="" }
        } else {
            StudioKey("取消") { curating=false }
            Label("点选 1 至 3 幅作品   ${curated.size}/3",17,modifier=Modifier.weight(1f),color=Ice)
            StudioKey("进入展厅",active=true,enabled=ready && curated.isNotEmpty()) {
                Studio.arrangeWorks(curated.mapNotNull { id -> snapshots.find { it.id==id } },false)
            }
        }
    }
    if(filter==3) {
        val bin by Studio.library.discarded.collectAsState()
        if(bin.isEmpty()) EmptyState(Glyph.Trash,"回收站是空的")
        else LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(9.dp)) {
            items(bin.filter { it.title.contains(query.trim(),true) },key={it.id}) { card ->
                Row(Modifier.fillMaxWidth().background(Ink.copy(.53f),RoundedCornerShape(18.dp)).padding(12.dp),
                    horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Label(card.title,17,bold=true)
                        Label(fmt.format(Date(card.timestampMs)),14,color=Mist)
                    }
                    StudioKey("恢复",active=true,enabled=!busy){Studio.library.retrieve(card)}
                    StudioKey("永久删除",enabled=!busy){pendingPurge=card}
                }
            }
        }
        return
    }
    val results = remember(snapshots, filter, query) {
        snapshots.filter { (filter==0 || filter==1 && it.favorite || filter==2 && it.draft)
            && it.title.contains(query.trim(),ignoreCase=true) }
    }
    if (results.isEmpty()) {
        EmptyState(Glyph.Gallery,if(query.isBlank()) "这里还没有作品" else "没有匹配的作品")
        return
    }
    key(filter,query) {
        LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(14.dp)) {
            items(results.chunked(3),key={it.first().id}) { group ->
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(14.dp)) {
                    for (card in group) key(card.id) {
                        Column(Modifier.weight(1f).studioTarget(RoundedCornerShape(21.dp), !busy).background(if(curating && card.id in curated) Ice.copy(.24f) else Color.White.copy(.06f))
                            .clickable(enabled=!busy) {
                                if(curating) {
                                    if(card.id in curated) curated=curated-card.id
                                    else if(curated.size<3) curated=curated+card.id
                                } else { selection=card.id; extras=false }
                            }.padding(9.dp),
                            verticalArrangement=Arrangement.spacedBy(6.dp)) {
                            ArtworkImage(card,Modifier.fillMaxWidth().height(112.dp).depthOffset(6.dp))
                            Label((if(curating && card.id in curated) "✓  " else "")+card.title, 16, color = Pearl, bold = true)
                            Label(fmt.format(Date(card.timestampMs)), 14, color = Mist)
                        }
                    }
                    repeat(3-group.size) {Spacer(Modifier.weight(1f))}
                }
            }
        }
    }
}

@Composable
internal fun ExhibitControls(view: com.blankcanvas.spatial.core.paint.Viewing) {
    val gallery = Studio.viewer
    Row(Modifier.registerSpatialUiSurface("exhibition_controls").background(StudioGlass,StudioShape).padding(8.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        StudioKey(if(view.playing) "暂停 ${view.progress}%" else if(view.progress==100) "回放" else "继续",
            active=view.playing) {gallery.play()}
        StudioKey("旋转",active=view.spinning) { gallery.spin() }
        StudioKey("缩小") {gallery.zoom(.78f)}
        StudioKey("放大") {gallery.zoom(1.3f)}
        StudioKey(if(view.full) "缩略" else "原尺寸",active=view.full) {gallery.fullSize()}
        StudioKey("回正") {gallery.recenter(Studio.latestEyeOrigin, Studio.latestEyeForward)}
        StudioKey("作品库",icon=Glyph.Gallery) {Studio.closeExhibition(true)}
        IconKey(Glyph.Close) {Studio.closeExhibition()}
    }
}
