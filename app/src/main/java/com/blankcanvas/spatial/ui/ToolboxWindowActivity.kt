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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.blankcanvas.spatial.core.BlankCanvasCoordinator as Studio
import com.blankcanvas.spatial.core.HandSession
import com.blankcanvas.spatial.core.battle.*
import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.*
import com.blankcanvas.spatial.ui.stage.needsQuickScan
import com.blankcanvas.spatial.ui.stage.roomToolPrompt
import com.blankcanvas.spatial.ui.theme.*
import com.pico.spatial.ui.design.Switch
import com.pico.spatial.ui.foundation.geometry.DpOffset3D
import com.pico.spatial.ui.foundation.geometry.NormalizedPoint3D
import com.pico.spatial.ui.foundation.geometry.Rotation3D
import com.pico.spatial.ui.foundation.geometry.RotationAxis3D
import com.pico.spatial.ui.foundation.layout.offset as depthOffset
import com.pico.spatial.ui.foundation.window.Augment
import com.pico.spatial.ui.foundation.window.AugmentContentAlignment
import kotlin.math.abs
import kotlin.math.roundToInt

// The first four ordinals are persisted by the coordinator. Match mode uses its own state.
private enum class Page(val tab: String, val title: String, val icon: Glyph) {
    DRAW("画笔", "画笔工作室", Glyph.Pen),
    COLOR("调色", "调色与填色", Glyph.Hue),
    HISTORY("历史", "创作时间线", Glyph.Time),
    ROOM("空间", "空间设置", Glyph.Room),
    BATTLE("对战", "白界争锋", Glyph.Match),
}

@Composable
fun ToolboxWindowContent(modifier: Modifier = Modifier, inStage:Boolean=false) {
    val began=remember { System.nanoTime() }
    val mode by Studio.appMode.collectAsState()
    val index by Studio.toolboxPageIndex.collectAsState()
    val battle by Studio.battleState.collectAsState()
    val muted by Studio.isAudioMuted.collectAsState()
    val locked by Studio.isSpaceLocked.collectAsState()
    val tools by Studio.tools.collectAsState()
    var shelf by remember { mutableIntStateOf(if (tools.tool.transform) 3 else 0) }
    val requested by Studio.requestedShelf.collectAsState()
    LaunchedEffect(requested) { requested?.let { shelf = it; Studio.requestedShelf.value = null } }
    val page = if (mode == AppMode.BATTLE) Page.BATTLE else Page.entries[index.coerceIn(0, 3)]
    val inMatch = battle.phase == BattlePhase.ACTIVE
    var settings by remember(page) { mutableStateOf(false) }
    var question by remember(page, locked) { mutableStateOf<CanvasQuestion?>(null) }
    val ask: Confirm = { title, message, action ->
        val before = Studio.timelineState.value
        question = CanvasQuestion(title, message) {
            if (before === Studio.timelineState.value) action()
            else Studio.showWelcomeToast("画布已变化，请重新确认")
        }
    }

    fun go(to: Page) {
        if (inMatch || question != null) return
        Studio.setToolboxPageIndex(if (to == Page.BATTLE) 0 else to.ordinal)
        Studio.setAppMode(if (to == Page.BATTLE) AppMode.BATTLE else AppMode.CREATIVE)
    }

    DisposableEffect(Unit) {
        Studio.setToolboxMounted(true)
        android.util.Log.i("BlankCanvasPerf","menu mountedUs=${(System.nanoTime()-began)/1000} embedded=$inStage")
        onDispose { Studio.setToolboxMounted(false) }
    }

    val rail by Studio.controls.collectAsState()
    val navigation: @Composable () -> Unit = {
            Column(Modifier.registerSpatialUiSurface("studio_rail").width(86.dp).clip(StudioShape)
                .background(StudioGlass, StudioShape).border(1.dp, Color.White.copy(.16f), StudioShape)
                .padding(9.dp,14.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Page.entries.forEach { p ->
                    if (p == Page.BATTLE) Box(Modifier.width(38.dp).height(1.dp).background(Mist.copy(.3f)))
                    val selected = p == page
                    val accent = if (p == Page.BATTLE) Coral else Ice
                    Column(Modifier.fillMaxWidth().height(73.dp).studioTarget(RoundedCornerShape(20.dp))
                        .background(if (selected) accent else Color.Transparent)
                        .clickable { go(p) },
                        verticalArrangement = Arrangement.spacedBy(5.dp,Alignment.CenterVertically),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Mark(p.icon, if (selected) Ink else accent, 26)
                        Label(p.tab, 15, color = if (selected) Ink else Pearl, bold = selected)
                    }
                }
            }
    }
    if (!inStage && !inMatch && question==null) {
        Augment(
            anchor = if(rail.railRight) NormalizedPoint3D.Right else NormalizedPoint3D.Left,
            alignment = if(rail.railRight) AugmentContentAlignment.CenterLeft else AugmentContentAlignment.CenterRight,
            offset = DpOffset3D((if(rail.railRight) 20 else -20).dp, 0.dp, 42.dp),
            rotation3D = Rotation3D(if(rail.railRight) 10f else -10f,RotationAxis3D.Y, if(rail.railRight) NormalizedPoint3D.Left else NormalizedPoint3D.Right),
            // This detached rail owns its glass and rim. Keep the compositor
            // mask on the very same radius so no second outline peeks through.
            cornerRadius = StudioCorner,
            enableMaterialBackground = false,
        ) {
            navigation()
        }
    }
    Box(if(inStage) Modifier.size(866.dp,532.dp) else Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {
        if(inStage && !inMatch && question==null) {
            Box(Modifier.align(if(rail.railRight) Alignment.CenterEnd else Alignment.CenterStart)) { navigation() }
        }

    Column(modifier.registerSpatialUiSurface("toolbox_window").fillMaxSize().clip(StudioShape)
        .background(StudioGlass,StudioShape).border(1.dp,Color.White.copy(.2f),StudioShape)
        .padding(22.dp),verticalArrangement = Arrangement.spacedBy(16.dp)) {
        question?.let { prompt ->
            ConfirmCanvasAction(prompt.title, prompt.message, { question = null }) {
                question = null
                prompt.action()
            }
            return@Column
        }
        Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Mark(page.icon, if (page == Page.BATTLE) Coral else Ice,30)
            if (page == Page.DRAW) ToolShelf(shelf) { shelf = it } else Label(page.title, 25, bold = true)
            Spacer(Modifier.weight(1f))
            if (page == Page.HISTORY || page == Page.ROOM && locked) {
                val status by Studio.library.saveStatus.collectAsState()
                val busy by Studio.libraryBusy.collectAsState()
                if (status.phase == SavePhase.FAILED) {
                    if (page == Page.ROOM) StudioKey("重试保存", active = true, tint = Coral, enabled = !busy) {
                        Studio.library.retrySave()
                    } else Label("保存失败 · 画布已保留", 14, color = Coral)
                } else if (status.writing || page == Page.HISTORY && status.phase == SavePhase.SAVED) {
                    Label(remember(status) { status.label() }, 14, color = if (status.writing) Ice else Mist)
                }
            }
            if (page == Page.ROOM) StudioKey(if(settings) "扫描设置" else "交互与画质",active=settings) { settings = !settings }
            if (page == Page.DRAW || page == Page.HISTORY) {
                val undo by Studio.canUndo.collectAsState()
                val redo by Studio.canRedo.collectAsState()
                Box(Modifier.size(44.dp).studioTarget(CircleShape, undo).background(Color.White.copy(.08f))
                    .pressAndHoldRepeat(undo, "撤销") { Studio.undoLastStroke() },
                    contentAlignment = Alignment.Center) { Mark(Glyph.Undo, if (undo) Pearl else Mist.copy(.4f)) }
                Box(Modifier.size(44.dp).studioTarget(CircleShape, redo).background(Color.White.copy(.08f))
                    .pressAndHoldRepeat(redo, "重做") { Studio.redoLastStroke() },
                    contentAlignment = Alignment.Center) { Mark(Glyph.Redo, if (redo) Pearl else Mist.copy(.4f)) }
                Box(Modifier.width(1.dp).height(24.dp).background(Mist.copy(.22f)))
            }
            IconKey(if (muted) Glyph.Mute else Glyph.Sound) { Studio.setAudioMuted(!muted) }
            IconKey(Glyph.Close) { Studio.closeToolboxWindow() }
        }
        when (page) {
            Page.DRAW -> when (shelf) {
                1 -> ToolsPanel(tools,locked)
                2 -> BrushLab(tools)
                3 -> LayersPanel(tools, ask)
                4 -> BoardsPanel(locked, ask)
                else -> Drawing(locked) { go(Page.COLOR) }
            }
            Page.COLOR -> Mixing(locked, ask)
            Page.HISTORY -> History(ask)
            Page.ROOM -> if (settings) InteractionPanel(locked) else Room(locked, ask)
            Page.BATTLE -> Battle(battle, inMatch)
        }
    }
    }
}

@Composable
private fun ColumnScope.Drawing(locked: Boolean, mix: () -> Unit) {
    val color by Studio.selectedColor.collectAsState()
    val radius by Studio.brushRadiusMeters.collectAsState()
    val brush by Studio.brushType.collectAsState()
    val fill by Studio.semanticFillEnabled.collectAsState()
    val whole by Studio.wholeObjectFill.collectAsState()
    val outline by Studio.showStyleOutlines.collectAsState()
    val style by Studio.worldVisualStyle.collectAsState()
    val current by Studio.tools.collectAsState()
    val pigment = if (color.isEraser) Pearl else Color(color.argb)

    Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Pane(Modifier.weight(1f).fillMaxHeight()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StudioKey(if (color.isEraser) "回到画笔" else "橡皮擦", Modifier.width(105.dp),
                    active = color.isEraser, enabled = locked) { Studio.toggleEraser() }
                Spacer(Modifier.weight(1f))
                val mode = when {
                    color.isEraser && fill -> "擦底色"
                    fill -> if (whole) "整件填色中" else "部件填色中"
                    color.isEraser -> "第${current.layer+1}层 · 擦笔迹"
                    current.tool != CanvasTool.BRUSH -> current.tool.title
                    current.materialBrush -> current.coat.title + "笔"
                    current.gradient != null -> "双色渐变"
                    current.finish != InkFinish.INK -> current.finish.strokeLabel(brush)
                    else -> brush.labelZh
                }
                Label(mode, 15, color = Mist)
            }
            if (color.isEraser) Column(Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically)) {
                Label(when {
                    fill -> "点高亮范围擦除物件底色"
                    !current.writable -> "请在「画层」选择可编辑层"
                    current.mirror -> "对称开启 · 会同时擦除两侧"
                    else -> "按住扳机，拖过笔迹"
                }, 17, bold = true)
                if (fill) StudioKey("改擦笔迹") { Studio.setSemanticFillEnabled(false) }
                else Label("指枪压拇指 · 指尖或笔尖贴住拖动", 15, color = Mist)
            } else Row(Modifier.weight(1f),horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BrushType.entries.forEach { type ->
                    val on = brush == type && current.tool==CanvasTool.BRUSH && !fill && !color.isEraser
                    val shape = RoundedCornerShape(16.dp)
                    Column(Modifier.weight(1f).fillMaxHeight().depthOffset(if (on) 11.dp else 0.dp).studioTarget(shape)
                        .background(if (on) Ice.copy(.12f) else Ink.copy(.6f))
                        .border(if (on) 2.dp else 1.dp, if (on) Ice else Color.White.copy(.08f),shape)
                        .clickable {
                            Studio.setSemanticFillEnabled(false)
                            Studio.selectBrushType(type)
                        }.padding(horizontal = 10.dp, vertical = 6.dp),horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        BrushSample(type,pigment,Modifier.weight(1f).fillMaxWidth())
                        Label(listOf("精绘","喷雾","飞溅")[type.ordinal], 15, color = if (on) Ice else Pearl, bold = on)
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Label(if (color.isEraser) "橡皮半径" else "笔刷半径", 16, color = Mist)
                Spacer(Modifier.weight(1f))
                Label(if (color.isEraser) EraserTool.label(radius) else BrushSizeRange.formatLabel(radius), 18, color = Ice, bold = true)
            }
            GlassTrackSlider(BrushSizeRange.radiusToSlider(radius),
                { Studio.setBrushRadiusMeters(BrushSizeRange.sliderToRadius(it)) }, accentColor = Ice, thumbColor = Pearl, trackHeight = 7.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BrushSizeRange.quickPresetsMeters.forEach { (name, r) ->
                    StudioKey(if (color.isEraser) EraserTool.label(r) else name.substringAfter(' '),
                        Modifier.weight(1f),abs(r-radius)<.001f) { Studio.setBrushRadiusMeters(r) }
                }
            }
        }
        Column(Modifier.width(212.dp).fillMaxHeight().background(Brush.verticalGradient(
            listOf(pigment.copy(.16f),Color.White.copy(.055f))),RoundedCornerShape(22.dp)).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Box(Modifier.fillMaxWidth().weight(1f).studioTarget(RoundedCornerShape(22.dp)).clickable(onClick = mix),
                contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    for (i in 0..2) {
                        val w = size.width*(.91f-i*.13f)
                        val h = w*.24f
                        drawOval(Pearl.copy(.22f),Offset(center.x-w/2,center.y-h/2),Size(w,h),style=Stroke(density))
                    }
                }
                SpatialPigmentOrb(pigment, Modifier.depthOffset(32.dp), color.isEraser, 95.dp)
            }
            Label(if (color.isEraser) "橡皮擦" else color.nameZh, 17, color = Pearl, bold = true)
            Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.SpaceBetween) {
                BlankCanvasPalette.swatches.take(6).forEach { swatch ->
                    ColorSwatchChip(Color(swatch.argb), !color.isEraser && color.argb == swatch.argb, chipSize = 28.dp,
                        onClick = { Studio.selectColor(swatch) })
                }
            }
            val opening by Studio.paletteOpening.collectAsState()
            StudioKey(if (opening) "取消打开" else "空间色盘",Modifier.fillMaxWidth().depthOffset(10.dp),
                active = true,enabled = locked,icon = Glyph.Orbit) {
                Studio.setSpatialPalette3DVisible(!opening)
            }
            StudioKey("色轮与填色",Modifier.fillMaxWidth(),action = mix)
        }
    }
    var showThemes by remember { mutableStateOf(style == WorldVisualStyle.PURE_WHITE_INK || style.ordinal>=4) }
    val preparing by Studio.preparingTheme.collectAsState()
    LaunchedEffect(showThemes,locked,style) {
        if(showThemes && locked && style==WorldVisualStyle.PURE_WHITE_INK) Studio.primeStyle(WorldVisualStyle.TIDAL_BAY)
    }
    Row(Modifier.fillMaxWidth().height(30.dp),verticalAlignment = Alignment.CenterVertically) {
        Label(if(preparing!=null) "准备中…" else "空间风格", 18, bold = true)
        Spacer(Modifier.width(18.dp))
        listOf("房间主题","基础风格").forEachIndexed { i, name ->
            val selected = (i==0) == showThemes
            Label(name, 15, color = if(selected) Pearl else Mist, bold = selected, modifier = Modifier
                .studioTarget(CircleShape).background(if(selected) Color(0xFF364F70) else Color.Transparent)
                .clickable { showThemes = i==0 }.padding(14.dp,4.dp))
        }
        Spacer(Modifier.weight(1f))
        if (style.hasMobile) {
            val show by Studio.showMobile.collectAsState()
            val mode by Studio.canvasOpacityMode.collectAsState()
            if (mode == CanvasOpacityMode.IMMERSIVE) {
                Label("立体摆件", 15, color = Mist)
                Spacer(Modifier.width(8.dp))
                Switch(checked = show,onCheckedChange = { Studio.setShowMobile(it) })
            } else Label("透视下隐藏摆件", 14, color = Mist)
            Spacer(Modifier.width(20.dp))
        }
        if (style != WorldVisualStyle.PURE_WHITE_INK) {
            Label("描边", 15, color = Mist)
            Spacer(Modifier.width(10.dp))
            Switch(checked = outline,onCheckedChange = { Studio.setShowStyleOutlines(it) })
        }
    }
    Row(Modifier.fillMaxWidth().height(98.dp),horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        WorldVisualStyle.entries.filter { (it.ordinal>=4)==showThemes }.forEach { scene ->
            StyleScene(scene,style == scene,Modifier.weight(1f).fillMaxHeight()) { Studio.selectWorldVisualStyle(scene) }
        }
    }
}

@Composable
private fun ColumnScope.Mixing(locked: Boolean, confirm: Confirm) {
    val color by Studio.selectedColor.collectAsState()
    val recent by Studio.recentColors.collectAsState()
    val fill by Studio.semanticFillEnabled.collectAsState()
    val whole by Studio.wholeObjectFill.collectAsState()
    val coating by Studio.surfaceFinish.collectAsState()
    val settings by Studio.tools.collectAsState()
    val pen = settings.materialBrush && !fill && !color.isEraser
    var materials by remember { mutableStateOf(false) }
    // A reopened palette must not treat the eraser's display white as the previous ink.
    val ink = BlankCanvasPalette.drawingInk(color, recent)
    val hsv = remember { BlankCanvasPalette.toHsv(ink.argb) }
    var hue by remember { mutableFloatStateOf(hsv.first) }
    var sat by remember { mutableFloatStateOf(hsv.second) }
    var value by remember { mutableFloatStateOf(hsv.third.coerceAtLeast(.12f)) }
    var theme by remember { mutableIntStateOf(0) }
    var personal by remember { mutableStateOf(false) }
    fun pick(c: PaletteColor) {
        val (h,s,v) = BlankCanvasPalette.toHsv(c.argb)
        hue = h; sat = s; value = v.coerceAtLeast(.12f)
        Studio.selectColor(c)
    }
    fun applyColor() = Studio.selectColor(BlankCanvasPalette.customFromHsv(hue,sat,value))
    Row(Modifier.weight(1f),horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Pane(Modifier.width(250.dp).fillMaxHeight()) {
            SpatialColorWheel(hue,sat,value,{ h,s -> hue=h; sat=s; applyColor() },
                modifier = Modifier.align(Alignment.CenterHorizontally),wheelSize = 184.dp)
            GlassTrackSlider(((value-.12f)/.88f).coerceIn(0f,1f),{ value=.12f+it*.88f;applyColor() },
                gradientColors = listOf(Color.Black,Color(BlankCanvasPalette.hsvToArgb(hue,sat,1f))), thumbColor = Pearl)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StudioKey(if (color.isEraser) "回到画笔" else "橡皮擦", Modifier.weight(1f), color.isEraser) {
                    if (color.isEraser) pick(ink) else Studio.toggleEraser()
                }
                if (color.isEraser && !fill) StudioKey("调大小",Modifier.weight(1f)) { Studio.toggleConsole() }
            }
        }
        Pane(Modifier.weight(1f).fillMaxHeight()) {
            Row(verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SpatialPigmentOrb(Color(color.argb), Modifier.depthOffset(18.dp), color.isEraser, 42.dp)
                Label(if (color.isEraser) (if (fill) "点物件擦底色" else "拖过笔迹来擦") else color.nameZh,
                    17, modifier=Modifier.weight(1f),bold = true)
                if (materials || pen) StudioKey(if (pen) "退出材质笔" else "材质笔",
                    active=pen,enabled=locked && (pen || coating!=SurfaceFinish.FLAT)) {
                    Studio.setMaterialPen(if (pen) SurfaceFinish.FLAT else coating)
                }
                StudioKey(if (materials) "回色板" else "材质",active=materials) { materials=!materials }
                if (!materials && !pen) StudioKey(if(personal) "主题色" else "我的色板",active=personal) { personal=!personal }
            }
            if (materials) {
                MaterialSamples(coating, ink.paintColor, locked) { Studio.chooseSurfaceFinish(it) }
            } else if(personal) {
                val swatches by Studio.mySwatches.collectAsState()
                val name by Studio.paletteName.collectAsState()
                var edit by remember(name){ mutableStateOf(name) }
                var mode by remember { mutableIntStateOf(0) }
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    StudioInput(edit,"色板名称",Modifier.weight(1f),12){ edit=it }
                    StudioKey("更名",enabled=edit.isNotBlank() && edit.trim()!=name) { Studio.renamePalette(edit) }
                }
                repeat(2) { row ->
                    Row(horizontalArrangement=Arrangement.spacedBy(11.dp),verticalAlignment=Alignment.CenterVertically) {
                        repeat(6) { col ->
                            val i=row*6+col
                            val old=swatches[i]
                            val chosen = !color.isEraser && old == color.argb
                            Box(Modifier.size(40.dp).studioTarget(CircleShape)
                                .background(if(old==null) Color.White.copy(.09f) else Color(old))
                                .border(if (chosen) 3.dp else 1.dp, if (chosen) Pearl else Mist, CircleShape)
                                .clickable {
                                    if(old!=null && mode==0) pick(PaletteColor("swatch$i","$name · ${i+1}",old))
                                    else Studio.useSwatch(i,mode==1,mode==2)
                                    mode=0
                                },contentAlignment=Alignment.Center) {
                                if(old==null) Label("＋",19)
                            }
                        }
                    }
                }
                Row(horizontalArrangement=Arrangement.spacedBy(9.dp)) {
                    StudioKey("取色",Modifier.weight(1f),mode==0){ mode=0 }
                    StudioKey("存入",Modifier.weight(1f),mode==1,enabled=!color.isEraser){ mode=1 }
                    StudioKey("移除",Modifier.weight(1f),mode==2){ mode=2 }
                }
            } else {
            BlankCanvasPalette.moodThemes.chunked(3).forEachIndexed { row, items ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items.forEachIndexed { i, item ->
                        val k = row*3+i
                        StudioKey(item.nameZh,Modifier.weight(1f),theme==k) { theme=k }
                    }
                }
            }
            @Composable
            fun Swatches(items: List<PaletteColor>) {
                Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.spacedBy(15.dp)) {
                    items.take(6).forEach { swatch ->
                        ColorSwatchChip(Color(swatch.argb), !color.isEraser && color.argb == swatch.argb, chipSize = 36.dp,onClick={ pick(swatch) })
                    }
                }
            }
            Swatches(BlankCanvasPalette.moodThemes[theme].colors)
            if (recent.isNotEmpty()) { Label("最近使用", 15, color = Mist); Swatches(recent) }
            }
        }
    }
    Row(Modifier.fillMaxWidth().height(32.dp),verticalAlignment = Alignment.CenterVertically) {
        Label(if (color.isEraser) "擦底色" else if(pen) settings.coat.title + "笔" else if(coating == SurfaceFinish.FLAT) "整块填色" else coating.title + "填色", 17, bold = true)
        Spacer(Modifier.width(18.dp))
        StudioKey("部件", Modifier.width(74.dp),active = !whole) { Studio.changeFillScope(false) }
        Spacer(Modifier.width(6.dp))
        StudioKey("整件", Modifier.width(74.dp),active = whole) { Studio.changeFillScope(true) }
        Spacer(Modifier.weight(1f))
        Label(if (pen) "切换为填色" else if (color.isEraser) {
            if (fill) "点高亮范围擦底色" else "当前只擦笔迹"
        } else if (whole) "合并匹配部件" else "只填选中区域", 15, color = Mist)
        Spacer(Modifier.width(12.dp))
        Switch(checked = fill,onCheckedChange = { Studio.setSemanticFillEnabled(it) })
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf(SemanticCategory.TABLE to "桌面",SemanticCategory.SOFA to "沙发",SemanticCategory.BED to "床铺",
            SemanticCategory.WALL to "墙面",SemanticCategory.FLOOR to "地面").forEach { (cat,name) ->
            StudioKey(if (color.isEraser) "擦全部$name" else "全部$name",Modifier.weight(1f),
                enabled = locked && (!color.isEraser || fill)) {
                if (color.isEraser) confirm("擦掉全部${name}底色？", "会清除房间内全部${name}的底色和材质，保留手绘笔迹。") {
                    if (Studio.selectedColor.value.isEraser && Studio.semanticFillEnabled.value)
                        Studio.quickSemanticFill(cat)
                } else Studio.quickSemanticFill(cat)
            }
        }
    }
}

private data class CanvasQuestion(val title: String, val message: String, val action: () -> Unit)
internal typealias Confirm = (String, String, () -> Unit) -> Unit

@Composable
private fun ColumnScope.History(confirm: Confirm) {
    val state by Studio.timelineState.collectAsState()
    val history = state.activeBranchHistory
    val current = state.currentIndexInBranch.coerceIn(0,history.lastIndex.coerceAtLeast(0))
    val offset = (current-2).coerceIn(0,(history.size-4).coerceAtLeast(0))
    val usage by Studio.canvasUsagePercent.collectAsState()
    Row(Modifier.weight(1f),horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Pane(Modifier.width(245.dp).fillMaxHeight()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Label("分支", 18, bold = true)
                Spacer(Modifier.weight(1f))
                StudioKey("＋ 新建") { Studio.createTimelineBranch() }
            }
            state.branches.chunked(2).forEach { items ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items.forEach { b ->
                        StudioKey(b.nameZh,Modifier.weight(1f),state.activeBranchId == b.id) {
                            Studio.checkoutTimelineBranch(b.id)
                        }
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            if (state.activeBranchId != CreativeTimelineGraph.MAIN_BRANCH_ID) {
                Label("从步骤 ${state.activeBranch?.forkedFromCommitId ?: 0} 分出", 14, color = Mist)
                StudioKey("删除此分支",Modifier.fillMaxWidth(),icon = Glyph.Trash) {
                    val id = state.activeBranchId
                    confirm("删除分支", "「${state.activeBranch?.nameZh}」独有的画面也会删除。此操作无法撤销。") { Studio.deleteTimelineBranch(id) }
                }
            } else Label("笔迹容量已用 ${"%.1f".format(usage)}%", 14, color = Mist)
        }
        Pane(Modifier.weight(1f).fillMaxHeight()) {
            Row {
                Label("回看步骤", 18, bold = true)
                Spacer(Modifier.weight(1f))
                Label("${current+1} / ${history.size.coerceAtLeast(1)}", 16, color = Ice)
            }
            GlassTrackSlider(if (history.size<=1) 1f else current.toFloat()/history.lastIndex,{ t ->
                if (history.size>1) {
                    val target = history[(t*history.lastIndex).roundToInt().coerceIn(0,history.lastIndex)]
                    if (target.id != state.currentCommitId) Studio.checkoutTimelineCommit(target.id)
                }
            }, accentColor = Ice)
            history.drop(offset).take(4).reversed().forEach { item ->
                val active = item.id == state.currentCommitId
                Row(Modifier.fillMaxWidth().height(42.dp).studioTarget(RoundedCornerShape(12.dp))
                    .background(if (active) Ice.copy(.16f) else Ink.copy(.45f))
                    .clickable { Studio.checkoutTimelineCommit(item.id) }.padding(horizontal=12.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(12.dp).background(Color(item.colorArgb),CircleShape))
                    Label("#${item.id}  ${item.labelZh}", 15, color = if (active) Ice else Pearl, bold = active, modifier = Modifier.weight(1f))
                    if (active) Mark(Glyph.Check,Ice,18)
                }
            }
            Spacer(Modifier.weight(1f))
            Label(if (state.isDetachedFromTip) "继续绘画会创建新分支" else "长按撤销可连续回退", 14, color = Mist)
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val busy by Studio.libraryBusy.collectAsState()
        val saved by Studio.library.saveStatus.collectAsState()
        val failed = saved.phase == SavePhase.FAILED
        StudioKey("清空画布",Modifier.weight(1f), enabled = !busy && !failed, icon = Glyph.Trash) {
            confirm("清空画布", "清除所有图层的笔迹，保留画板。可撤销。") { Studio.bleachResetRoom() }
        }
        StudioKey("作品库",Modifier.weight(1f),icon = Glyph.Gallery) { Studio.openGalleryWindow() }
        StudioKey(if (failed) "重试保存" else if (busy && saved.writing) "正在保存…" else "保存作品",
            Modifier.weight(1f),active = true, tint = if (failed) Coral else Ice, enabled = !busy) {
            if (failed) Studio.library.retrySave()
            else Studio.saveCurrentSnapshot()
        }
    }
}

@Composable
private fun ColumnScope.MotionPanel(back: () -> Unit) {
    val guard by Studio.motion.watching.collectAsState()
    val local by Studio.motion.contours.enabled.collectAsState()
    val simulated = Studio.simulatedHardware || !Studio.tracksRealRoom
    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Pane(Modifier.weight(1f).fillMaxHeight()) {
            if (Studio.contourTrial) {
                Label("前景感知", 19, color = Ice, bold = true)
                Label(if (Studio.simulatedHardware) "网格实测与人形演示独立" else "全屏提醒或局部透传，二选一", 16)
                Label(if (!Studio.simulatedHardware && simulated) "需先扫描真实房间" else "可能延迟或漏报，请留意周围", 14, color = Mist)
                Spacer(Modifier.weight(1f))
                if (Studio.simulatedHardware) {
                    val meshActive = local && !Studio.motion.contours.simulated
                    StudioKey(if (meshActive) "停止网格试验" else "读取模拟器网格", Modifier.fillMaxWidth(),
                        active = meshActive, enabled = Studio.tracksRealRoom && (!local || meshActive)) {
                        Studio.motion.setContours(!local)
                    }
                } else {
                    StudioKey(if (guard) "关闭全屏提醒" else "开启全屏提醒", Modifier.fillMaxWidth(),
                        active = guard) { Studio.motion.setWatching(!guard) }
                }
                val action = when {
                    local && Studio.motion.contours.simulated -> "关闭人形演示"
                    Studio.simulatedHardware -> "演示局部透传"
                    local -> "关闭局部透传"
                    else -> "试用局部透传"
                }
                val meshTrial = Studio.simulatedHardware && local && !Studio.motion.contours.simulated
                StudioKey(action, Modifier.fillMaxWidth(), active = local && !meshTrial,
                    enabled = !meshTrial && (Studio.simulatedHardware || Studio.tracksRealRoom)) {
                    Studio.motion.setContours(!local, demo = Studio.simulatedHardware)
                }
            } else {
                Label("前景提醒", 19, color = Ice, bold = true)
                Label("发现人体或近处新表面时", 16)
                Label("暂停落笔，暂时隐藏画布", 16)
                Spacer(Modifier.weight(1f))
                Label(if (simulated) "需在头显中扫描真实房间" else "依赖网格更新，可能延迟或漏报", 14, color = Mist)
                Label("请始终留意周围环境", 14, color = Mist)
                StudioKey(if (guard) "关闭提醒" else "开启提醒", Modifier.fillMaxWidth(),
                    active = guard, enabled = !simulated) { Studio.motion.setWatching(!guard) }
            }
        }
        Pane(Modifier.weight(1f).fillMaxHeight()) {
            Label("随物预览", 19, color = Ice, bold = true)
            Label("在家具上画好后，选中它", 16)
            Label("预览结束后保留原画", 16)
            Spacer(Modifier.weight(1f))
            Label(if (simulated) "使用模拟轨迹，可试验遮挡" else "定位不确定时隐藏笔迹", 14, color = Mist)
            StudioKey(if (simulated) "选物模拟位移" else "选择家具", Modifier.fillMaxWidth(), active = true) {
                Studio.motion.arm()
            }
            StudioKey("体验演示椅", Modifier.fillMaxWidth()) { Studio.motion.prepare() }
        }
    }
    StudioKey("返回空间设置", Modifier.fillMaxWidth()) { back() }
}

@Composable
private fun ColumnScope.ScanDetails(
    data: com.blankcanvas.spatial.core.scan.ScanReceipt,
    previewCount: Int,
    canChange: Boolean,
    back: () -> Unit,
) {
    Pane(Modifier.weight(1f).fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            Label(data.title,21,color=Ice,bold=true)
            Spacer(Modifier.weight(1f))
            Label(data.outcome,16,color=Pearl,bold=true)
        }
        if(data.usedDepth) {
            Row(Modifier.fillMaxWidth().weight(1f),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                listOf("保留视角" to data.views.toString(),data.alignmentTitle to data.alignmentValue,
                    "融合视角" to data.linked.toString(),"新增三角面" to data.faces.toString()).forEach { (key,value) ->
                    Column(Modifier.weight(1f).fillMaxHeight().background(Ice.copy(.075f),RoundedCornerShape(16.dp)),
                        verticalArrangement=Arrangement.spacedBy(6.dp,Alignment.CenterVertically),
                        horizontalAlignment=Alignment.CenterHorizontally) {
                        Label(value,24,color=Ice,bold=true)
                        Label(key,14,color=Mist)
                    }
                }
            }
            val method = if (Studio.hasStereoOption) data.aiReport else "系统深度"
            val retained = if (data.replacements > 0 || data.refusedAtCapacity > 0)
                "  ·  换帧 ${data.replacements} 次  满额跳过 ${data.refusedAtCapacity} 次" else ""
            Label("$method   ·   ${data.durationMs/1000} 秒$retained",14,color=Pearl)
        } else {
            Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center) { Mark(Glyph.Room,Ice,76) }
        }
        if (data.objectHint.isNotBlank()) Label(data.objectHint, 14, color = Pearl)
        Label(data.tip,15,color=if (data.verifyAlignment) Ice else Mist)
    }
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
        StudioKey("返回空间",Modifier.weight(1f)) { back() }
        if (previewCount > 0) {
            StudioKey("青色预览 $previewCount 处", Modifier.weight(1f), active = true, enabled = canChange) {
                Studio.previewWalkObjects()
            }
        }
        StudioKey("局部精扫", Modifier.weight(1f), active = previewCount == 0) { Studio.beginFocus() }
    }
}

@Composable
private fun ColumnScope.Room(locked: Boolean, confirm: Confirm) {
    var movement by remember(locked) { mutableStateOf(false) }
    var report by remember(locked) { mutableStateOf(false) }
    val receipt by Studio.lastScan.collectAsState()
    val details=receipt
    val proposals by Studio.pendingObjects.collectAsState()
    val previewCount = if (locked && Studio.supportsFocus) proposals else 0
    val busy by Studio.libraryBusy.collectAsState()
    val saved by Studio.library.saveStatus.collectAsState()
    val canChange = !busy && saved.phase != SavePhase.FAILED
    if (report && locked && details!=null && Studio.supportsFocus) {
        ScanDetails(details, previewCount, canChange) { report=false }
        return
    }
    if (movement && locked) {
        MotionPanel { movement = false }
        return
    }
    val stats by Studio.areaStats.collectAsState()
    val source by Studio.meshSourceMode.collectAsState()
    val scanning by Studio.isScanning.collectAsState()
    val assembly by Studio.assembly.collectAsState()
    val depth by Studio.depthHint.collectAsState()
    val hasRoom = stats.chunkCount > 0
    val failedStart by Studio.roomAccess.failedStart.collectAsState()
    val access by Studio.roomAccess.state.collectAsState()
    val permitted = access == com.blankcanvas.spatial.core.RoomAccess.State.GRANTED
    val permissionKey = if (access == com.blankcanvas.spatial.core.RoomAccess.State.SETTINGS)
        "扫描权限设置" else "允许真机扫描"
    val virtual = !Studio.tracksRealRoom
    val opacity by Studio.canvasOpacityMode.collectAsState()
    val gaze by Studio.gazeScanSimEnabled.collectAsState()
    fun reset(title: String, action: () -> Unit) {
        if (Studio.timelineState.value.totalCommitCount > 1 || Studio.canUndo.value) {
            confirm(title, "新空间从空白开始。只保留当前画面的存档，撤销记录和分支会清空。", action)
        } else action()
    }
    Row(Modifier.weight(1f),horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Pane(Modifier.width(236.dp).fillMaxHeight()) {
            Label("房间来源", 18, bold = true)
            listOf(MeshSourceMode.AUTO to "自动检测", MeshSourceMode.REAL_DEVICE to "真机扫描",
                MeshSourceMode.ATELIER to "海滨画室", MeshSourceMode.MOCK_ROOM to "练习房间",
                MeshSourceMode.CUSTOM_GALLERY to "艺术画廊").forEach { (m,name) ->
                val needsAccess = m == MeshSourceMode.REAL_DEVICE && !permitted
                val title = if (needsAccess) permissionKey else name
                val canSelect = needsAccess || Studio.roomAccess.permitsChange(m, fromReal = !virtual)
                StudioKey(title,Modifier.fillMaxWidth(),source==m, enabled = canSelect && (canChange || source == m)) {
                    // Getting permission does not authorize replacing an existing drawing.
                    if (needsAccess) com.blankcanvas.spatial.platform.LaunchActivity.enableRoom()
                    else if (source != m) reset("切换到$name") { Studio.selectMeshSourceMode(m) }
                }
            }
            Spacer(Modifier.weight(1f))
            if (!virtual && (permitted || gaze)) Row(verticalAlignment=Alignment.CenterVertically) {
                Label("视线扫描模拟", 15)
                Spacer(Modifier.weight(1f))
                Switch(checked=gaze,onCheckedChange = {
                    if (it && canChange) reset("开启视线模拟") { Studio.setGazeScanSimEnabled(true) }
                    else if (!it) Studio.setGazeScanSimEnabled(false)
                })
            }
        }
        Pane(Modifier.weight(1f).fillMaxHeight()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val title = when {
                    locked -> "房间已锁定"
                    assembly > 0 -> "准备画布 · $assembly%"
                    virtual -> "正在载入房间"
                    failedStart != null -> if (permitted) "房间扫描未启动" else "未允许空间数据"
                    else -> "扫描中"
                }
                Label(title, 18, color = Ice, bold = true)
                Spacer(Modifier.weight(1f))
                if (locked) {
                    val watching by Studio.motion.watching.collectAsState()
                    val local by Studio.motion.contours.enabled.collectAsState()
                    val name = when {
                        local && Studio.motion.contours.simulated -> "人形演示中"
                        local -> "局部透传 · 开"
                        watching -> "前景提醒 · 开"
                        Studio.simulatedHardware || !Studio.tracksRealRoom -> "动态感知 · 试验"
                        else -> "前景提醒 · 关"
                    }
                    StudioKey(name, Modifier.width(162.dp), active = local || watching) { movement = true }
                }
            }
            Row(Modifier.weight(1f),verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                if (locked && source == MeshSourceMode.ATELIER) {
                    val count = remember(stats.chunkCount) {
                        Studio.paintEngine.snapshotChunks().sumOf { it.data.atelier?.partCount ?: 0 }
                    }
                    val frame = Modifier.size(114.dp, 104.dp)
                        .depthOffset(12.dp).clip(RoundedCornerShape(19.dp))
                    Box(frame.background(Ice.copy(.11f))) {
                        SeaPortrait(Modifier.fillMaxSize())
                    }
                    Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
                        Label("海滨画室", 23, bold=true)
                        Label("${stats.chunkCount} 个物件  ·  $count 个部件", 15, color=Mist)
                        Label("整件上色，或只涂一个部件", 14, color=Ice)
                    }
                } else {
                    if (previewCount > 0) {
                        // Reuse the decorative room icon's space. A fourth equal-width
                        // action would clip the count and the neighbouring hand controls.
                        Column(Modifier.width(136.dp), horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Label("桌上物件", 16, bold = true)
                            StudioKey("青色预览 $previewCount 处", Modifier.fillMaxWidth(), active = true,
                                enabled = canChange) { Studio.previewWalkObjects() }
                            Label("确认后才加入画布", 14, color = Mist)
                        }
                    } else Box(Modifier.size(104.dp).depthOffset(20.dp).background(Ice.copy(.11f),CircleShape),
                        contentAlignment=Alignment.Center) { Mark(Glyph.Room, Ice, 60) }
                    Column(Modifier.weight(1f), verticalArrangement=Arrangement.spacedBy(6.dp)) {
                        Label("${"%.1f".format(stats.totalAreaSqm)} m²", 26, bold = true)
                        Label("${stats.chunkCount} 块表面", 15, color = Mist)
                        Label("已涂 ${"%.1f".format(stats.paintedPercent)}%", 15, color = Mist)
                    }
                }
            }
            if (locked && source != MeshSourceMode.ATELIER && Studio.lastDepthResult.isNotBlank()) {
                Label(Studio.lastDepthResult, 13, color = Ice)
            }
            if (locked && source == MeshSourceMode.ATELIER) {
                val white by Studio.atelierWhite.collectAsState()
                val style by Studio.worldVisualStyle.collectAsState()
                val base = style == com.blankcanvas.spatial.core.mesh.WorldVisualStyle.PURE_WHITE_INK
                Row(horizontalArrangement=Arrangement.spacedBy(9.dp)) {
                    StudioKey("空间沙盘", Modifier.weight(1f)) { Studio.enterDiorama() }
                    StudioKey("画室原色", Modifier.weight(1f), base && !white) { Studio.changeAtelierFinish(false) }
                    StudioKey("纯白画布", Modifier.weight(1f), base && white) { Studio.changeAtelierFinish(true) }
                }
            } else Label("画布不透明度", 17, bold = true)
            Row(horizontalArrangement=Arrangement.spacedBy(9.dp)) {
                CanvasOpacityMode.entries.forEach { m ->
                    StudioKey(m.shortLabelZh, Modifier.weight(1f), m == opacity, horizontalPadding = 5.dp) { Studio.setCanvasOpacityMode(m) }
                }
            }
            if (locked && (Studio.tracksRealRoom || !Studio.simulatedHardware)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (Studio.tracksRealRoom) {
                        StudioKey("补窗面", Modifier.weight(1f)) { Studio.boards.beginPane() }
                        if (Studio.supportsFocus && details != null)
                            StudioKey("扫描结果", Modifier.weight(1f)) { report = true }
                    }
                    if (!Studio.simulatedHardware) {
                        val allowed by Studio.handsAllowed.collectAsState()
                        val tracking by Studio.handSession.status.collectAsState()
                        if (!allowed || tracking == HandSession.Status.RETRY) {
                            StudioKey(if (allowed) "重试手势" else "开启手势", Modifier.weight(1f)) {
                                if (allowed) Studio.handSession.retry()
                                else com.blankcanvas.spatial.platform.LaunchActivity.enableHands()
                            }
                        } else Label(tracking.label, 14, Modifier.weight(1f), color = Mist)
                    } else if (!Studio.supportsFocus) {
                        Label("选窗框对角 · 占一块画板",13,color=Mist)
                    }
                }
            } else if (Studio.tracksRealRoom) {
                Label(when {
                    failedStart != null -> if (permitted) "请重试，或选择免扫描的海滨画室" else "请先允许空间数据，再重试扫描"
                    assembly > 0 -> "正在准备画布，请稍候"
                    !Studio.canUseDepth && !depth.needsQuickScan -> "环顾四周，等想画的表面出现后再锁定"
                    else -> depth.roomToolPrompt(hasRoom)
                },14,color=Mist)
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        StudioKey("退出画室",Modifier.weight(1f),enabled = canChange && assembly==0) {
            confirm("退出零色空间", "当前草稿保存完成后退出应用。") { Studio.exitAfterSaving() }
        }
        if (locked) {
            val resetLabel = if (virtual) "重置房间" else "清空重扫"
            StudioKey(resetLabel, Modifier.weight(1f), enabled = canChange && (virtual || permitted)) {
                reset(resetLabel) { Studio.fullRescanSpace() }
            }
            if (Studio.tracksRealRoom) {
                StudioKey("更新摆放", Modifier.weight(1f), enabled = canChange && permitted) {
                    confirm("保存并重扫", "会保存当前画面。新房间从空白开始，原笔迹不会跟随家具移动。") {
                        Studio.refreshMovedFurniture()
                    }
                }
            }
            if (Studio.supportsFocus) StudioKey("局部精扫",Modifier.weight(1f),true,enabled = canChange) { Studio.beginFocus() }
            if (virtual) {
                StudioKey("返回创作", Modifier.weight(1f), true) { Studio.closeToolboxWindow() }
            } else {
                StudioKey(if (permitted) "继续补扫" else permissionKey, Modifier.weight(1f),
                    !Studio.supportsFocus, enabled = canChange) {
                    if (permitted) Studio.resumeIncrementalScan()
                    else com.blankcanvas.spatial.platform.LaunchActivity.enableRoom()
                }
            }
        } else if (virtual) {
            val preparing = scanning || assembly > 0
            StudioKey(if (preparing) "载入完成后自动锁定" else "重新载入", Modifier.weight(1f), enabled = !preparing && canChange) {
                Studio.fullRescanSpace()
            }
        } else {
            val quickScanSerial = depth.takeIf { failedStart == null && it.needsQuickScan }?.serial
            StudioKey(when {
                quickScanSerial != null -> "切换快速扫描"
                failedStart == null -> "继续扫描"
                permitted -> "重试扫描"
                else -> permissionKey
            },Modifier.weight(1f),true,enabled=assembly==0) {
                if (quickScanSerial != null) {
                    val current = Studio.depthHint.value
                    if (current.serial == quickScanSerial && current.needsQuickScan) {
                        Studio.toggleDepth()
                        Studio.closeToolboxWindow()
                    }
                } else if (failedStart != null && !permitted) com.blankcanvas.spatial.platform.LaunchActivity.enableRoom()
                else {
                    if (failedStart != null) Studio.retryRoomScan()
                    Studio.closeToolboxWindow()
                }
            }
            if (Studio.canUseDepth && !depth.enabled) {
                StudioKey("行走精扫",Modifier.weight(1f),enabled=assembly==0) {
                    if (!Studio.depthHint.value.enabled) Studio.toggleDepth(walk=true)
                    Studio.closeToolboxWindow()
                }
            } else if (Studio.canUseDepth && depth.enabled &&
                depth.mode == com.blankcanvas.spatial.core.scan.DetailMode.WALK) {
                StudioKey("电脑重建…",Modifier.weight(1f),enabled=assembly==0 && hasRoom && depth.ready) {
                    val captureSerial = Studio.depthHint.value.serial
                    confirm("准备电脑重建", "仅将这次的深度和位姿交给你的电脑。接好 USB，电脑已选择「等待一次」可自动接收，否则请按头显编号启动。") {
                        if (Studio.depthHint.value.serial == captureSerial && Studio.depthHint.value.ready &&
                            !Studio.isSpaceLocked.value && Studio.assembly.value == 0) {
                            Studio.closeToolboxWindow()
                            Studio.lockSpaceOnPc()
                        }
                    }
                }
            }
            if (depth.needsRetake) {
                val serial = depth.serial
                StudioKey("重新取景",Modifier.weight(1f),enabled=assembly==0 && Studio.canUseDepth) {
                    Studio.retakeDepth(serial)
                    Studio.closeToolboxWindow()
                }
            } else if (failedStart != com.blankcanvas.spatial.core.RoomAccess.Start.NEW) {
                StudioKey(if(depth.enabled) "本机重建" else "锁定房间",Modifier.weight(1f),
                    enabled=hasRoom && assembly==0 && (!depth.enabled || depth.ready)) {
                    // A mounted toolbox blocks the physical trigger. If the last
                    // surface vanished before the click, keep recovery in view.
                    if (Studio.assembly.value == 0 && !Studio.isSpaceLocked.value) {
                        Studio.lockCurrentSpace()
                        if (Studio.assembly.value > 0 || Studio.isSpaceLocked.value) {
                            Studio.closeToolboxWindow()
                            Studio.setToolboxPageIndex(0)
                        }
                    }
                }
            }
        }
    }
}
