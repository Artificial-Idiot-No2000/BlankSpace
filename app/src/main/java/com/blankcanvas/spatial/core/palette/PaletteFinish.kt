package com.blankcanvas.spatial.core.palette

import android.graphics.*
import com.blankcanvas.spatial.core.paint.BlankCanvasPalette
import com.blankcanvas.spatial.core.palette.PaletteLayout as Layout

/** One atlas for the enamel case, all six collections, three tones and the selection pin. */
internal class PaletteFinish {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private lateinit var canvas: Canvas
    private val ivory = 0xfffbf9f1.toInt()
    private val gold = 0xfff1cf95.toInt()
    private val dark = 0xff101b28.toInt()
    private val black = 0xff060e18.toInt()

    fun render(): Bitmap {
        val bitmap = Bitmap.createBitmap(PaletteAtlas.WIDTH * 3/2, PaletteAtlas.HEIGHT * 3/2, Bitmap.Config.ARGB_8888)
        canvas = Canvas(bitmap)
        canvas.scale(1.5f, 1.5f)
        canvas.drawColor(dark)
        case()
        // The same sealed edges stay on the buttons as the faces change colour.
        for (edge in PaletteAtlas.Edge.entries) {
            val r = RectF(edge.center - 42f, PaletteAtlas.EDGE_Y - 3f, edge.center + 42f, PaletteAtlas.EDGE_Y + 3f)
            rect(r, 0f, LinearGradient(r.left, 0f, r.right, 0f, edge.low, edge.high, Shader.TileMode.CLAMP))
        }
        BlankCanvasPalette.moodThemes.forEachIndexed { themeIndex, theme ->
            control(bounds(PaletteAtlas.cell(Layout.THEME, themeIndex, 0)), Layout.THEME, theme.nameZh, 0)
            for (tone in 0..2) {
                val colors = SpatialPalette3D.buildOrbitalPaletteSwatches(themeIndex, tone)
                val count = if (themeIndex == 0) Layout.COLORS else 6
                repeat(count) { i -> pigment(bounds(PaletteAtlas.cell(i, themeIndex, tone)), colors[i].argb) }
            }
        }
        for (i in Layout.DEEP..Layout.CLOSE) {
            if (i == Layout.THEME) continue
            control(bounds(PaletteAtlas.cell(i, 0, -1)), i, "", -1)
            if (i <= Layout.SOFT) {
                val tone = i - Layout.DEEP
                control(bounds(PaletteAtlas.cell(i, 0, tone)), i, "", tone)
            }
        }
        val pin = bounds(PaletteAtlas.badge)
        rect(pin, 16f, gradient(pin, ivory, gold, 0xff9d7038.toInt()))
        circle(pin.centerX(), pin.centerY(), 13.5f, dark)
        circle(pin.centerX(), pin.centerY(), 11.7f, ivory)
        line(pin.left + 9.5f, pin.top + 16f, pin.left + 14f, pin.top + 20.5f, 3.2f, dark)
        line(pin.left + 14f, pin.top + 20.5f, pin.left + 23f, pin.top + 11.5f, 3.2f, dark)
        return bitmap
    }

    private fun case() {
        val frame = bounds(Layout.shell)
        rect(frame, Layout.RADIUS, gradient(frame, 0xff74818d.toInt(), 0xff394552.toInt(), dark))
        frame.inset(1.65f, 1.65f)
        rect(frame, 36.35f, gradient(frame, ivory, 0xffd2dce2.toInt(), 0xff9cabb9.toInt()))
        frame.inset(2.6f, 2.6f)
        rect(frame, 33.75f, gradient(frame, 0xff987045.toInt(), gold, 0xffffedc5.toInt()))
        frame.inset(1.4f, 1.4f)
        rect(frame, 32.35f, gradient(frame, ivory, 0xffc3d1db.toInt(), 0xffeef1f3.toInt()))
        frame.top = 70.5f
        rect(frame, 28f, gradient(frame, black, 0xff475563.toInt(), 0xff657081.toInt()))
        frame.inset(1.5f, 1.5f)
        rect(frame, 26.5f, gradient(frame, 0xff344455.toInt(), 0xff202d3b.toInt(), 0xff15202d.toInt()))

        // The two values under the real brush stroke keep black and white paint visible.
        val sample = RectF(19f, 20f, 111f, 62f)
        rect(sample, 21f, gradient(sample, black, 0xff607081.toInt()))
        sample.inset(1.5f, 1.5f)
        rect(sample, 19.5f, LinearGradient(48f, 34f, 78f, 48f,
            0xffaebbc6.toInt(), 0xff101a25.toInt(), Shader.TileMode.CLAMP))
        text("空间色盘", 174f, 41f, 28f, dark)
        // The six recessed dots mark the movable title bar.
        repeat(3) { col -> repeat(2) { row ->
            val x = 241f + 9f * col
            val y = 36.5f + 9f * row
            circle(x, y + 1f, 2.4f, Color.WHITE)
            circle(x, y, 2.4f, 0xff677380.toInt())
            circle(x, y, 1.35f, 0xffac8252.toInt())
        } }
        line(25f, 229f, 455f, 229f, 1.4f, black)
        line(25f, 230.5f, 455f, 230.5f, 1f, 0x38fff3d2)

        Layout.slots.forEachIndexed { i, key ->
            val r = bounds(key)
            val rim = if (i < Layout.COLORS) 3.7f else 2.5f
            r.inset(-rim, -rim)
            r.offset(0f, 1.2f)
            rect(r, key.radius + rim, gradient(r, 0xff070f1c.toInt(), dark, 0xff687480.toInt()))
            r.inset(1.4f, 1.4f)
            rect(r, key.radius + rim - 1.4f, black)
        }
    }

    private fun bounds(s: Layout.Slot) = RectF(s.x - s.w/2, s.y - s.h/2, s.x + s.w/2, s.y + s.h/2)

    /** A lit meniscus around an unmodified colour sample. */
    private fun pigment(r: RectF, color: Int) {
        rect(r, 18f, gradient(r, 0xffffefca.toInt(), 0xff986f42.toInt(), 0xffe9c38d.toInt()))
        r.inset(2.4f, 2.4f)
        rect(r, 15.6f, gradient(r, mix(color, black, .6f), mix(color, black, .3f), mix(color, ivory, .32f)))
        r.inset(2f, 2f)
        rect(r, 13.6f, gradient(r, mix(color, ivory, .45f), color, mix(color, dark, .36f)))
        r.inset(2f, 2f)
        rect(r, 11.6f, RadialGradient(r.centerX() - 4f, r.top + 6f, 46f,
            intArrayOf(mix(color, Color.WHITE, .3f), color, color, mix(color, dark, .13f)),
            floatArrayOf(0f, .24f, .69f, 1f), Shader.TileMode.CLAMP))
        val x = r.left
        val y = r.top
        val shine = Path().apply {
            moveTo(x + 2f, y + 15f)
            cubicTo(x + 1.5f, y + 3f, x + 9f, y, x + 25f, y + 2f)
            cubicTo(x + 21f, y + 6f, x + 9f, y + 2f, x + 2f, y + 15f)
        }
        canvas.drawPath(shine, ink(0xaeffffff.toInt()))
        circle(x + 29f, y + 2.5f, 1.2f, 0x88ffffff.toInt())
        canvas.drawArc(RectF(r.right - 22f, r.bottom - 22f, r.right - 1f, r.bottom - 1f),
            14f, 62f, false, stroke(1.25f, 0x60ffffff))
    }

    private fun control(r: RectF, index: Int, theme: String, tone: Int) {
        val selected = index == Layout.DEEP + tone
        val x = r.centerX()
        val y = r.centerY()
        canvas.save()
        canvas.scale(PaletteAtlas.CONTROL_SCALE, PaletteAtlas.CONTROL_SCALE, x, y)
        val radius = r.height() / 2
        val fg = if (selected) dark else ivory
        val rim = if (selected) gradient(r, ivory, gold, 0xffad7840.toInt())
            else gradient(r, 0xffc1cdd7.toInt(), 0xff8194a3.toInt(), 0xff506070.toInt())
        rect(r, radius, rim)
        r.inset(2.7f, 2.7f)
        val surface = if (selected) gradient(r, ivory, 0xffffe7be.toInt(), 0xffefc888.toInt())
            else gradient(r, 0xff304153.toInt(), 0xff202f40.toInt(), 0xff172433.toInt())
        rect(r, radius - 2.7f, surface)
        when (index) {
            Layout.CLOSE -> {
                line(x - 8, y - 8, x + 8, y + 8, 4f, fg)
                line(x - 8, y + 8, x + 8, y - 8, 4f, fg)
            }
            Layout.THEME -> {
                text(theme, x - 14f, y, 23f, ivory)
                val cx = x + 27
                canvas.drawArc(RectF(cx - 8, y - 8, cx + 8, y + 8), 15f, 282f, false, stroke(3f, gold))
                line(cx + 4, y - 12, cx + 5, y - 6, 3f, gold)
                line(cx + 5, y - 6, cx - 1, y - 5, 3f, gold)
            }
            Layout.ERASER -> {
                canvas.save()
                // Leave the upper right corner clear for the selected-key badge.
                val cx = x - 44
                canvas.rotate(40f, cx, y)
                rect(RectF(cx - 7, y - 10, cx + 7, y + 10), 3.5f, ivory)
                rect(RectF(cx - 7, y - 10, cx + 7, y + 2), 3f, 0xfffc968f.toInt())
                line(cx - 6, y + 2f, cx + 6, y + 2f, 2f, dark)
                canvas.restore()
                text("橡皮擦", x + 4f, y, 22f, ivory)
            }
            else -> {
                val k = index - Layout.DEEP
                circle(x - 24, y, 8.5f, if (selected) dark else gold)
                circle(x - 24, y, 6.7f, intArrayOf(0xff132438.toInt(), 0xff129edf.toInt(), 0xffc7ecff.toInt())[k])
                text(listOf("深色", "原色", "柔色")[k], x + 11, y, 23f, fg)
            }
        }
        canvas.restore()
    }

    private fun ink(color: Int) = paint.apply {
        style = Paint.Style.FILL
        shader = null
        this.color = color
    }

    private fun stroke(size: Float, color: Int) = ink(color).apply {
        style = Paint.Style.STROKE
        strokeWidth = size
        strokeCap = Paint.Cap.ROUND
    }

    private fun text(s: String, x: Float, y: Float, size: Float, color: Int) {
        val p = ink(color)
        p.typeface = Typeface.DEFAULT_BOLD
        p.textAlign = Paint.Align.CENTER
        p.textSize = size
        canvas.drawText(s, x, y - (p.ascent() + p.descent()) / 2f, p)
    }

    private fun rect(r: RectF, a: Float, c: Int) = canvas.drawRoundRect(r, a, a, ink(c))
    private fun rect(r: RectF, a: Float, fill: Shader) =
        canvas.drawRoundRect(r, a, a, ink(Color.WHITE).apply { shader = fill })

    private fun gradient(r: RectF, vararg colors: Int) =
        LinearGradient(0f, r.top, 0f, r.bottom, colors, null, Shader.TileMode.CLAMP)

    private fun circle(x: Float, y: Float, r: Float, color: Int) = canvas.drawCircle(x, y, r, ink(color))
    private fun line(x: Float, y: Float, x2: Float, y2: Float, size: Float, color: Int) =
        canvas.drawLine(x, y, x2, y2, stroke(size, color))

    private fun mix(a: Int, b: Int, t: Float): Int {
        fun channel(n: Int) = (((a ushr n) and 255) * (1-t) + ((b ushr n) and 255) * t).toInt()
        return Color.rgb(channel(16), channel(8), channel(0))
    }
}
