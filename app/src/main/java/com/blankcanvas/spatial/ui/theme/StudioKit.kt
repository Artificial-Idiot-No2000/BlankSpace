package com.blankcanvas.spatial.ui.theme

import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import com.blankcanvas.spatial.core.BlankCanvasCoordinator as Studio
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import com.blankcanvas.spatial.core.mesh.RoomTextiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blankcanvas.spatial.core.mesh.WorldVisualStyle
import com.blankcanvas.spatial.core.paint.BrushType
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.foundation.layout.offset as depthOffset
import kotlin.math.*
import kotlin.random.Random

internal val Ice = Color(0xFF81E5FF)
internal val Ink = Color(0xFF101726)
internal val Pearl = Color(0xFFF3F7FF)
internal val Mist = Color(0xFFB6C4DD)
internal val Coral = Color(0xFFFF98B5)
internal val StudioGlass = Brush.linearGradient(listOf(Color(0xFA202D48), Color(0xFA111829), Color(0xFB191831)))
internal val StudioCorner = 30.dp
internal val StudioShape = RoundedCornerShape(StudioCorner)

/** Use the same clip for the button, focus treatment and press indication.
 * A disabled button should neither glow nor imply that it can be pressed. */
internal fun Modifier.studioTarget(shape: androidx.compose.ui.graphics.Shape, enabled: Boolean = true): Modifier {
    val clipped = clip(shape)
    return if (!enabled) clipped else clipped.spatialHoverEffect().pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type == PointerEventType.Enter && event.changes.none { it.pressed })
                    Studio.buttonCue(hover = true)
            }
        }
    }
}

internal enum class Glyph(val description: String) {
    Pen("画笔"), Hue("调色"), Undo("撤销"), Redo("重做"), Time("时间线"), Room("空间"),
    Match("对战"), Sound("静音"), Mute("开启音效"), Close("收起"), Gallery("画廊"),
    Check("已选中"), Orbit("空间色盘"), Trash("清空"), Layers("菜单"),
}

@Composable
internal fun Mark(icon: Glyph, tint: Color = Pearl, sizeDp: Int = 24) {
    Canvas(Modifier.size(sizeDp.dp).semantics { contentDescription = icon.description }) {
        scale(size.minDimension / 24f, pivot = Offset.Zero) {
            val line = Stroke(1.85f, cap = StrokeCap.Round)
            fun path(vararg xy: Int) {
                val p = Path().apply {
                    moveTo(xy[0].toFloat(), xy[1].toFloat())
                    for (i in 2 until xy.size step 2) lineTo(xy[i].toFloat(), xy[i+1].toFloat())
                }
                drawPath(p, tint, style = line)
            }
            fun ring(x: Int, y: Int, r: Float) = drawCircle(tint, r, Offset(x.toFloat(),y.toFloat()), style = line)
            when (icon) {
                Glyph.Pen -> {
                    path(4,16,16,4,20,8,8,20,3,21,4,16)
                    path(13,7,17,11)
                    path(13,20,21,20)
                }
                Glyph.Hue -> {
                    ring(12,12,9.5f)
                    for (i in 0..4) {
                        val a = i * 1.22f
                        drawCircle(tint, 1.65f, Offset(12f + cos(a)*5f,12f + sin(a)*5f))
                    }
                }
                Glyph.Time -> {
                    drawArc(tint, 205f, 302f, false, Offset(3f,3f), Size(18f,18f), style = line)
                    path(2,4,3,9,8,8)
                    path(12,7,12,12,16,15)
                }
                Glyph.Room -> {
                    path(3,7,12,2,21,7,21,17,12,22,3,17,3,7,12,12,21,7)
                    path(12,12,12,22)
                }
                Glyph.Layers -> {
                    path(2,8,12,3,22,8,12,13,2,8)
                    path(3,13,12,17,21,13)
                    path(3,17,12,21,21,17)
                }
                Glyph.Match -> {
                    path(6,4,18,4,18,10,16,14,12,16,8,14,6,10,6,4)
                    path(6,6,2,6,3,10,7,12)
                    path(18,6,22,6,21,10,17,12)
                    path(12,16,12,20)
                    path(8,21,16,21)
                }
                Glyph.Close -> { path(6,6,18,18); path(18,6,6,18) }
                Glyph.Check -> path(4,12,10,18,20,6)
                Glyph.Sound, Glyph.Mute -> {
                    path(3,9,7,9,12,5,12,19,7,15,3,15,3,9)
                    if (icon == Glyph.Mute) { path(16,10,21,15); path(16,15,21,10) }
                    else for (r in listOf(5f,9f)) drawArc(tint,-40f,80f,false,Offset(12f-r,12f-r),Size(2*r,2*r),style=line)
                }
                Glyph.Undo, Glyph.Redo -> scale(if (icon == Glyph.Undo) 1f else -1f,1f,Offset(12f,12f)) {
                    path(9,5,4,10,9,15)
                    drawPath(Path().apply { moveTo(4f,10f); cubicTo(15f,9f,19f,10f,20f,18f) },tint,style=line)
                }
                Glyph.Orbit -> {
                    ring(12,12,7f)
                    drawOval(tint,Offset(1f,9f),Size(22f,6f),style=line)
                }
                Glyph.Gallery -> {
                    path(3,4,21,4,21,20,3,20,3,4)
                    path(3,17,9,11,14,16,17,13,21,17)
                    ring(16,9,1.2f)
                }
                Glyph.Trash -> {
                    path(4,6,20,6)
                    path(9,6,9,3,15,3,15,6)
                    path(6,7,7,21,17,21,18,7)
                    path(10,10,10,17)
                    path(14,10,14,17)
                }
            }
        }
    }
}

@Composable
internal fun Label(value: String, size: Int, modifier: Modifier = Modifier, color: Color = Pearl, bold: Boolean = false) {
    Text(text = value, modifier = modifier, fontSize = size.sp, color = color, maxLines = 1,
        overflow = TextOverflow.Ellipsis, fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium)
}

@Composable
internal fun IconKey(icon: Glyph, enabled: Boolean = true, action: () -> Unit) {
    Box(Modifier.size(44.dp).studioTarget(CircleShape, enabled).background(Color.White.copy(.08f))
        .clickable(enabled = enabled, onClick = { action(); if (icon != Glyph.Sound) Studio.buttonCue() }), contentAlignment = Alignment.Center) {
        Mark(icon, if (enabled) Pearl else Mist.copy(.4f), 23)
    }
}

@Composable
internal fun StudioKey(
    name: String, modifier: Modifier = Modifier, active: Boolean = false, tint: Color = Ice,
    enabled: Boolean = true, icon: Glyph? = null, horizontalPadding: Dp = 9.dp, action: () -> Unit,
) {
    val fg = when { !enabled -> Mist.copy(.46f); active -> Ink; else -> Pearl }
    val shape = RoundedCornerShape(15.dp)
    Row(modifier.height(44.dp).studioTarget(shape, enabled).background(if (active && enabled) tint else Color.White.copy(.085f))
        .clickable(enabled = enabled, onClick = { action(); Studio.buttonCue() }).padding(horizontal = horizontalPadding),
        horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) Mark(icon, fg, 21)
        Label(name, 15, color = fg, bold = active)
    }
}

@Composable
internal fun Pane(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.background(Color.White.copy(.055f),RoundedCornerShape(22.dp)).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
}

@Composable
internal fun BrushSample(type: BrushType, pigment: Color, modifier: Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val color = if (pigment.red + pigment.blue + pigment.green < .48f) Color(0xFFABB8D0) else pigment
        val rnd = Random(83)
        when (type) {
            BrushType.PRECISION -> {
                val ribbon = Path().apply {
                    moveTo(.05f*w,.80f*h)
                    cubicTo(.38f*w,-.7f*h,.52f*w,1.42f*h,.96f*w,.17f*h)
                    cubicTo(.60f*w,1.8f*h,.38f*w,-.11f*h,.05f*w,.80f*h)
                }
                drawPath(ribbon, Brush.linearGradient(listOf(Color.White, color, color)))
            }
            BrushType.SCATTER -> repeat(190) {
                val x = rnd.nextFloat()
                val y = (rnd.nextFloat()+rnd.nextFloat()-1f)*.52f
                drawCircle(color.copy(alpha = .95f - abs(y)), (rnd.nextFloat()*2.1f+.55f)*density,
                    Offset(w*(.05f+x*.9f), h*(.70f-.40f*x+y)))
            }
            BrushType.BOMB -> {
                drawCircle(color, h*.31f)
                for (i in 0..24) {
                    val a = i*2.39996f
                    val end = center + Offset(cos(a)*min(w, h*1.35f),sin(a)*h)*(.22f+rnd.nextFloat()*.25f)
                    val r = (.018f+rnd.nextFloat()*.05f)*h
                    drawCircle(color,r,end)
                    if (i%3 == 0) drawLine(color,center,end,r*1.4f,StrokeCap.Round)
                }
            }
        }
    }
}

@Composable
internal fun StyleScene(style: WorldVisualStyle, selected: Boolean, modifier: Modifier, choose: () -> Unit) {
    val shape = RoundedCornerShape(17.dp)
    val white = style == WorldVisualStyle.PURE_WHITE_INK
    val preview=produceState<ImageBitmap?>(null,style) {
        value=if(style.hasMobile) withContext(Dispatchers.Default) {
            RoomTextiles.preview(style).asImageBitmap()
        } else null
    }
    val colors = when (style) {
        WorldVisualStyle.PURE_WHITE_INK -> listOf(0xFFE6EFFB,0xFFFFFFFF,0xFFB9CAD9,0xFF849FB5,0xFF405270)
        WorldVisualStyle.TOY_BRICK -> listOf(0xFF409DD2,0xFFBCEAC8,0xFF79B896,0xFF357777,0xFFFFB05E)
        WorldVisualStyle.GOLDEN_AFTERNOON -> listOf(0xFFFF9870,0xFFFFD694,0xFFE1986D,0xFFAE5E64,0xFF612F50)
        WorldVisualStyle.TIDAL_BAY -> listOf(0xFF136E96,0xFF98F8EC,0xFF37C4BC,0xFF13618A,0xFFF6DDB1)
        WorldVisualStyle.MIST_BAMBOO -> listOf(0xFF75A492,0xFFFFF2D0,0xFF98BA98,0xFF446F5C,0xFF204940)
        WorldVisualStyle.STAR_ATLAS -> listOf(0xFF191D4C,0xFF884C9B,0xFF654B99,0xFF2E2965,0xFFFFD78A)
        WorldVisualStyle.SCIFI_DECK -> listOf(0xFF222556,0xFF866AF3,0xFF5946AC,0xFF302470,0xFF9CFCFF)
    }.map { Color(it) }
    Box(modifier.depthOffset(if (selected) 12.dp else 0.dp).studioTarget(shape).clickable(onClick = choose), contentAlignment = Alignment.BottomStart) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val mural=preview.value
            if(mural!=null && style.hasMobile) {
                drawImage(mural,dstSize=IntSize(w.toInt().coerceAtLeast(1),h.toInt().coerceAtLeast(1)))
            } else {
            drawRect(Brush.verticalGradient(colors.take(2)))
            drawCircle(if (white) colors[2] else Color(0xFFFFF5CA),h*.145f,Offset(.72f*w,.28f*h))
            for (i in 0..1) {
                val path = Path().apply {
                    moveTo(0f,h)
                    for (n in 0..6) lineTo(w*n/6f,h*(.40f+i*.18f+.16f*sin(n*2.24f + i*2.5f)))
                    lineTo(w,h); close()
                }
                drawPath(path, colors[i+2])
                if (white) drawPath(path,colors[4],style=Stroke(density*.85f))
            }
            if (style == WorldVisualStyle.TIDAL_BAY) {
                repeat(4) { n ->
                    val y = (.44f+n*.055f)*h
                    val water = Path().apply {
                        moveTo(0f,y)
                        for(i in 0..48) lineTo(w*i/48f,y+h*.025f*sin(i*.62f+n))
                    }
                    drawPath(water,colors[4],style=Stroke(density*1.2f))
                }
                drawPath(Path().apply {
                    moveTo(w*.42f,h*.18f); lineTo(w*.28f,h*.45f); lineTo(w*.42f,h*.45f); close()
                },Color.White)
            } else if(style == WorldVisualStyle.MIST_BAMBOO) {
                for (i in 0..4) {
                    val x = (.06f+.10f*i)*w
                    val k = if(i%2==0) 1 else -1
                    drawLine(colors[4],Offset(x,h),Offset(x+k*.09f*w,0f),density*(2f+i*.42f))
                    for (j in 0..2) {
                        val y = h*(.14f+.13f*j+i*.04f)
                        val u = x+k*.09f*w*(1-y/h)
                        drawPath(Path().apply {
                            moveTo(u,y);quadraticTo(u+w*.065f,y-h*.09f,u+w*.12f,y-h*.04f)
                            quadraticTo(u+w*.04f,y-h*.04f,u,y);close()
                        },colors[4])
                    }
                }
            } else if (style == WorldVisualStyle.STAR_ATLAS) {
                drawCircle(colors[0],h*.132f,Offset(.75f*w,.24f*h))
                repeat(26) { drawCircle(colors[4],density*(.72f+it%3*.25f),
                    Offset((it*61%97)*w*.01f,(it*13%41)*h*.01f)) }
                val stars = listOf(Offset(.08f*w,.19f*h),Offset(.29f*w,.3f*h),Offset(.38f*w,.14f*h),Offset(.53f*w,.21f*h))
                stars.zipWithNext().forEach { (a,b) -> drawLine(colors[4],a,b,density*.7f) }
                stars.forEach { drawCircle(Color.White,2*density,it) }
            } else if (style == WorldVisualStyle.SCIFI_DECK) {
                drawOval(colors[4],Offset(.51f*w,.24f*h),Size(.42f*w,h*.09f),style=Stroke(density))
                repeat(16) { drawCircle(Color.White,density*.8f,Offset((it*61%97)*w*.01f,(it*13%39)*h*.01f)) }
            } else if (style == WorldVisualStyle.TOY_BRICK) {
                repeat(3) { i ->
                    val x = (.1f+i*.22f)*w
                    val y = (.37f+i%2*.10f)*h
                    drawRect(Color(0xFFFFE2AC),Offset(x,y),Size(.17f*w,.24f*h))
                    drawPath(Path().apply {moveTo(x-.02f*w,y);lineTo(x+.085f*w,y-.18f*h);lineTo(x+.19f*w,y);close()},Color(0xFFE4594C))
                    drawRect(colors[3],Offset(x+.04f*w,y+.04f*h),Size(.045f*w,.09f*h))
                }
            } else {
                repeat(5) { i ->
                    val x = (.18f+.085f*i)*w
                    val y = (.3f+.07f*(i%3))*h
                    drawPath(Path().apply {moveTo(x,y);lineTo(x-.055f*w,y+h*.34f);lineTo(x+.055f*w,y+h*.34f);close()},colors[4])
                }
            }
            }
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color(0xF50B1120)),h*.48f,h))
        }
        Label(style.shortNameZh, 15, color = Color.White, bold = true, modifier = Modifier.padding(12.dp,9.dp))
        if (selected) {
            Box(Modifier.fillMaxSize().border(2.dp,Ice,shape))
            Box(Modifier.align(Alignment.TopEnd).padding(7.dp).size(22.dp).background(Ice,CircleShape),
                contentAlignment=Alignment.Center) { Mark(Glyph.Check,Ink,16) }
        }
    }
}
