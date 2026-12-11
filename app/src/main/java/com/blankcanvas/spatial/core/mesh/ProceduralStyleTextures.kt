package com.blankcanvas.spatial.core.mesh

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import com.pico.spatial.core.ecs.resource.MaterialTextureParameter
import com.pico.spatial.core.ecs.resource.MaterialTextureSampler
import com.pico.spatial.core.ecs.resource.SamplerWrapMode
import com.pico.spatial.core.ecs.resource.TextureResource
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** Architectural surface zone mapped to its own dedicated seamless 512x512 procedural texture. */
enum class SurfaceZone {
    WALL,
    FLOOR,
    CEILING,
    FURNITURE,
}

/**
 * Generates and caches crisp seamless 512x512 procedural [TextureResource]s for every
 * ([WorldVisualStyle], [SurfaceZone]) pair using Android [Bitmap] + [Canvas].
 *
 * Paired with world-space box-projected `UV0` and `SamplerWrapMode.REPEAT`, this gives every
 * scanned real-world room authentic tactile pixel-level material craft (hand-painted "It Takes Two"
 * cloud wallpaper, woven green toy felt carpet, warm carved oak wood planks, sunlit lime plaster,
 * machined aerospace titanium bulkheads) at locked 60 FPS with zero external asset bloat!
 */
class ProceduralStyleTextures {

    private val cache = HashMap<Pair<WorldVisualStyle, SurfaceZone>, TextureResource>()
    private var whiteNeutralTexture: TextureResource? = null

    private val repeatSampler: MaterialTextureSampler by lazy {
        MaterialTextureSampler().apply {
            sWrapMode = SamplerWrapMode.REPEAT
            tWrapMode = SamplerWrapMode.REPEAT
        }
    }

    /** Returns the [MaterialTextureParameter] for `(style, zone)` (created lazily and cached). */
    fun getTextureParameter(style: WorldVisualStyle, zone: SurfaceZone): MaterialTextureParameter {
        val tex = if (style == WorldVisualStyle.PURE_WHITE_INK) {
            getOrCreateWhiteNeutralTexture()
        } else {
            cache.getOrPut(style to zone) {
                buildTextureFor(style, zone)
            }
        }
        return MaterialTextureParameter(tex, repeatSampler, 0)
    }

    /** Returns a clean neutral 4x4 white texture (used during scan veil & pure white ink mode). */
    fun getNeutralWhiteParameter(): MaterialTextureParameter =
        MaterialTextureParameter(getOrCreateWhiteNeutralTexture(), repeatSampler, 0)

    private fun getOrCreateWhiteNeutralTexture(): TextureResource {
        whiteNeutralTexture?.let { return it }
        val bmp = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(0xFFFFFFFF.toInt())
        val res = TextureResource.create(bmp)
        bmp.recycle()
        whiteNeutralTexture = res
        return res
    }

    private fun buildTextureFor(style: WorldVisualStyle, zone: SurfaceZone): TextureResource {
        val bmp = Bitmap.createBitmap(TEX_SIZE, TEX_SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        when (style) {
            WorldVisualStyle.PURE_WHITE_INK -> bmp.eraseColor(0xFFFFFFFF.toInt())
            WorldVisualStyle.TOY_BRICK -> when (zone) {
                SurfaceZone.WALL -> drawItTakesTwoCloudWallpaper(canvas)
                SurfaceZone.FLOOR -> drawWovenMeadowToyCarpet(canvas)
                SurfaceZone.CEILING -> drawWarmNurseryTimberCeiling(canvas)
                SurfaceZone.FURNITURE -> drawHandCarvedOakToyWood(canvas)
            }
            WorldVisualStyle.GOLDEN_AFTERNOON -> when (zone) {
                SurfaceZone.WALL -> drawSunlitLimePlaster(canvas)
                SurfaceZone.FLOOR -> drawHoneyOakWoodFloor(canvas)
                SurfaceZone.CEILING -> drawSoftCreamPlaster(canvas)
                SurfaceZone.FURNITURE -> drawWarmWovenLinen(canvas)
            }
            WorldVisualStyle.SCIFI_DECK -> when (zone) {
                SurfaceZone.WALL -> drawAerospaceTitaniumBulkhead(canvas)
                SurfaceZone.FLOOR -> drawGunmetalArmorDeck(canvas)
                SurfaceZone.CEILING -> drawSciFiSkylightCeiling(canvas)
                SurfaceZone.FURNITURE -> drawBrushedTitaniumModule(canvas)
            }
        }
        val res = TextureResource.create(bmp)
        bmp.recycle()
        return res
    }

    // ==================== 1. IT TAKES TWO — WOODEN TOY TOWN TEXTURES ====================

    /** Storybook dusty sky-blue nursery wallpaper with fluffy hand-painted puffy white clouds & wallpaper seams. */
    private fun drawItTakesTwoCloudWallpaper(canvas: Canvas) {
        val s = TEX_SIZE.toFloat()
        // Base cozy dusty storybook blue
        canvas.drawColor(0xFF6B8FB5.toInt())

        // Subtle vertical woven nursery wallpaper stripes
        val stripePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        for (i in 0 until 8) {
            stripePaint.color = if ((i and 1) == 0) 0x16FFFFFF else 0x121B2E48
            val x0 = i * (s / 8f)
            canvas.drawRect(x0, 0f, x0 + s / 8f, s, stripePaint)
        }
        // Subtle fine vertical paper tooth grain
        val rng = Random(101)
        val grainPaint = Paint().apply { strokeWidth = 1.5f }
        for (i in 0 until 420) {
            val x = rng.nextFloat() * s
            val y = rng.nextFloat() * s
            val len = 18f + rng.nextFloat() * 48f
            grainPaint.color = if (rng.nextBoolean()) 0x12FFFFFF else 0x12102038
            canvas.drawLine(x, y, x, (y + len).coerceAtMost(s), grainPaint)
        }

        // Seamless wrapping hand-painted puffy storybook clouds (drawn with tile wrapping!)
        fun drawWrappedCloud(cx: Float, cy: Float, scale: Float) {
            val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x2A365378 }
            val cloudPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xD8EEF3F8.toInt() }
            val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x99FFFFFF.toInt() }
            val puffs = listOf(
                Triple(-46f, 8f, 30f),
                Triple(-16f, -12f, 38f),
                Triple(22f, -6f, 34f),
                Triple(50f, 10f, 26f),
                Triple(4f, 12f, 32f),
            )
            for (ox in listOf(-s, 0f, s)) {
                for ((dx, dy, r) in puffs) {
                    canvas.drawCircle(cx + ox + dx * scale, cy + (dy + 7f) * scale, r * scale, shadowPaint)
                }
                for ((dx, dy, r) in puffs) {
                    canvas.drawCircle(cx + ox + dx * scale, cy + dy * scale, r * scale, cloudPaint)
                }
                for ((dx, dy, r) in puffs) {
                    canvas.drawCircle(cx + ox + (dx - 4f) * scale, cy + (dy - 5f) * scale, r * scale * 0.65f, highlightPaint)
                }
            }
        }
        drawWrappedCloud(130f, 135f, 1.05f)
        drawWrappedCloud(385f, 375f, 1.12f)
        drawWrappedCloud(420f, 125f, 0.72f)
        drawWrappedCloud(110f, 395f, 0.78f)

        // Subtle wallpaper panel seam lines
        val seamPaint = Paint().apply {
            color = 0x261E3452
            strokeWidth = 2f
        }
        canvas.drawLine(0f, 0f, 0f, s, seamPaint)
        canvas.drawLine(s * 0.5f, 0f, s * 0.5f, s, seamPaint)
    }

    /** Tactile woven playroom meadow-green felt carpet turf (inspired by It Takes Two's green mat). */
    private fun drawWovenMeadowToyCarpet(canvas: Canvas) {
        val s = TEX_SIZE.toFloat()
        canvas.drawColor(0xFF477844.toInt())

        val rng = Random(202)
        val cell = 16
        val p = Paint()
        // Authentic woven felt-carpet crosshatch grid
        for (y in 0 until TEX_SIZE step cell) {
            for (x in 0 until TEX_SIZE step cell) {
                val checker = ((x / cell + y / cell) and 1) == 0
                val jitter = rng.nextInt(-10, 11)
                val r = (if (checker) 74 else 62) + jitter
                val g = (if (checker) 126 else 108) + jitter
                val b = (if (checker) 70 else 58) + jitter
                p.color = (0xFF shl 24) or
                    (r.coerceIn(0, 255) shl 16) or
                    (g.coerceIn(0, 255) shl 8) or
                    b.coerceIn(0, 255)
                canvas.drawRect(x.toFloat(), y.toFloat(), (x + cell).toFloat(), (y + cell).toFloat(), p)

                // Woven yarn highlight thread inside each stitch
                p.color = if (checker) 0x22CBE8A8 else 0x221E3D1C
                if (checker) {
                    canvas.drawRect(x + 2f, y + 4f, x + cell - 2f, y + 8f, p)
                } else {
                    canvas.drawRect(x + 4f, y + 2f, x + 8f, y + cell - 2f, p)
                }
            }
        }
        // Subtle stitched mat seam lines every 256px
        val stitch = Paint().apply {
            color = 0x301B3819
            strokeWidth = 3f
        }
        canvas.drawLine(0f, 0f, s, 0f, stitch)
        canvas.drawLine(0f, s * 0.5f, s, s * 0.5f, stitch)
        canvas.drawLine(0f, 0f, 0f, s, stitch)
        canvas.drawLine(s * 0.5f, 0f, s * 0.5f, s, stitch)
    }

    /** Hand-carved warm honey-oak & beech wooden toy planks (rich wood grain, subtle knots & beveled joinery). */
    private fun drawHandCarvedOakToyWood(canvas: Canvas) {
        val s = TEX_SIZE.toFloat()
        canvas.drawColor(0xFFC99056.toInt())

        val rng = Random(303)
        val plankCount = 4
        val plankH = s / plankCount
        val plankPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val grainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.2f
        }

        val plankTints = intArrayOf(
            0xFFCE9458.toInt(),
            0xFFC4884E.toInt(),
            0xFFD49D62.toInt(),
            0xFFBF8349.toInt(),
        )

        for (row in 0 until plankCount) {
            val y0 = row * plankH
            plankPaint.color = plankTints[row % plankTints.size]
            canvas.drawRect(0f, y0, s, y0 + plankH, plankPaint)

            // Subtle warm gradient across each hand-sanded wooden plank
            val gradPaint = Paint().apply {
                shader = LinearGradient(
                    0f, y0, 0f, y0 + plankH,
                    intArrayOf(0x22FFF2DC, 0x00000000, 0x264D290E),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(0f, y0, s, y0 + plankH, gradPaint)

            // Seamless wavy wood-grain fibers (periodic in X so tiling has zero seam!)
            val phaseOffset = rng.nextFloat() * 6.28f
            for (g in 0 until 14) {
                val baseY = y0 + 6f + (g + 0.5f) * ((plankH - 12f) / 14f)
                val amp = 1.8f + rng.nextFloat() * 3.8f
                val freq = if (rng.nextBoolean()) 1f else 2f
                grainPaint.color = if (g % 3 == 0) 0x38613514 else 0x22804B20
                val path = Path()
                val steps = 32
                for (st in 0..steps) {
                    val t = st.toFloat() / steps
                    val x = t * s
                    val y = (baseY + sin(t * 2.0 * PI * freq + phaseOffset + g * 0.4).toFloat() * amp)
                        .coerceIn(y0 + 3f, y0 + plankH - 3f)
                    if (st == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                canvas.drawPath(path, grainPaint)
            }

            // Carved wooden bevel groove between planks
            val groove = Paint().apply {
                color = 0x553B1E0B
                strokeWidth = 3.2f
            }
            canvas.drawLine(0f, y0 + 1.5f, s, y0 + 1.5f, groove)
            val bevelHi = Paint().apply {
                color = 0x2EFFE8C8
                strokeWidth = 2f
            }
            canvas.drawLine(0f, y0 + 4.5f, s, y0 + 4.5f, bevelHi)

            // Staggered vertical block joinery seam
            val jointX = ((row * 168 + 96) % TEX_SIZE).toFloat()
            canvas.drawLine(jointX, y0, jointX, y0 + plankH, groove)
        }
    }

    /** Warm cozy nursery painted timber ceiling beams. */
    private fun drawWarmNurseryTimberCeiling(canvas: Canvas) {
        val s = TEX_SIZE.toFloat()
        canvas.drawColor(0xFFE6D7BE.toInt())
        val slatCount = 6
        val slatW = s / slatCount
        val p = Paint()
        for (i in 0 until slatCount) {
            val x0 = i * slatW
            p.color = if ((i and 1) == 0) 0xFFEADCC5.toInt() else 0xFFE2D2B8.toInt()
            canvas.drawRect(x0, 0f, x0 + slatW, s, p)
            p.color = 0x2E6B4A2B
            canvas.drawRect(x0, 0f, x0 + 3f, s, p)
            p.color = 0x22FFFFFF
            canvas.drawRect(x0 + 3f, 0f, x0 + 5f, s, p)
        }
    }

    // ==================== 2. GOLDEN AFTERNOON (MAKOTO SHINKAI / GHIBLI) TEXTURES ====================

    private fun drawSunlitLimePlaster(canvas: Canvas) {
        val s = TEX_SIZE.toFloat()
        canvas.drawColor(0xFFFDF5E6.toInt())
        val rng = Random(404)
        val brush = Paint(Paint.ANTI_ALIAS_FLAG)
        for (i in 0 until 260) {
            val cx = rng.nextFloat() * s
            val cy = rng.nextFloat() * s
            val r = 24f + rng.nextFloat() * 54f
            brush.color = if (rng.nextBoolean()) 0x10FFFDF8 else 0x10C49E72
            for (ox in listOf(-s, 0f, s)) {
                for (oy in listOf(-s, 0f, s)) {
                    if (cx + ox + r >= 0f && cx + ox - r <= s && cy + oy + r >= 0f && cy + oy - r <= s) {
                        canvas.drawCircle(cx + ox, cy + oy, r, brush)
                    }
                }
            }
        }
    }

    private fun drawHoneyOakWoodFloor(canvas: Canvas) {
        val s = TEX_SIZE.toFloat()
        canvas.drawColor(0xFFDFBA8A.toInt())
        val planks = 6
        val ph = s / planks
        val p = Paint()
        val rng = Random(405)
        for (r in 0 until planks) {
            val y0 = r * ph
            val shift = rng.nextInt(-8, 9)
            p.color = (0xFF shl 24) or ((224 + shift) shl 16) or ((186 + shift) shl 8) or (136 + shift)
            canvas.drawRect(0f, y0, s, y0 + ph, p)
            p.color = 0x20855628
            for (k in 0 until 6) {
                val ly = y0 + 8f + k * (ph / 6.5f)
                canvas.drawLine(0f, ly, s, ly, p)
            }
            p.color = 0x3866401E
            canvas.drawRect(0f, y0, s, y0 + 2.5f, p)
            val jx = ((r * 190 + 70) % TEX_SIZE).toFloat()
            canvas.drawRect(jx, y0, jx + 2.5f, y0 + ph, p)
        }
    }

    private fun drawSoftCreamPlaster(canvas: Canvas) {
        canvas.drawColor(0xFFFAF2E4.toInt())
        val rng = Random(406)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        for (i in 0 until 120) {
            p.color = if (rng.nextBoolean()) 0x0CFFFFFF else 0x0CC9A87C
            canvas.drawCircle(rng.nextFloat() * TEX_SIZE, rng.nextFloat() * TEX_SIZE, 36f, p)
        }
    }

    private fun drawWarmWovenLinen(canvas: Canvas) {
        val s = TEX_SIZE.toFloat()
        canvas.drawColor(0xFFF6E8D5.toInt())
        val p = Paint().apply { strokeWidth = 2f }
        for (i in 0 until TEX_SIZE step 8) {
            p.color = if ((i % 16) == 0) 0x16B08A62 else 0x14FFFFFF
            canvas.drawLine(i.toFloat(), 0f, i.toFloat(), s, p)
            canvas.drawLine(0f, i.toFloat(), s, i.toFloat(), p)
        }
    }

    // ==================== 3. SCI-FI AEROSPACE OBSERVATION DECK TEXTURES ====================

    private fun drawAerospaceTitaniumBulkhead(canvas: Canvas) {
        val s = TEX_SIZE.toFloat()
        canvas.drawColor(0xFF283A54.toInt())
        val grad = Paint().apply {
            shader = LinearGradient(
                0f, 0f, 0f, s,
                intArrayOf(0xFF344B6B.toInt(), 0xFF263750.toInt(), 0xFF1F2E44.toInt()),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, s, s, grad)

        // Precision machined bulkhead seams
        val seam = Paint().apply { color = 0x800B1320.toInt(); strokeWidth = 4f }
        val hi = Paint().apply { color = 0x458CCBFF; strokeWidth = 2f }
        canvas.drawLine(0f, 2f, s, 2f, seam)
        canvas.drawLine(0f, 6f, s, 6f, hi)
        canvas.drawLine(0f, s * 0.5f, s, s * 0.5f, seam)
        canvas.drawLine(2f, 0f, 2f, s, seam)
        canvas.drawLine(s * 0.5f, 0f, s * 0.5f, s, seam)

        // Subtle glowing cyan cabin status strip along mid-panel
        val glow = Paint().apply { color = 0xAA2CE6FF.toInt() }
        canvas.drawRect(24f, s * 0.5f - 10f, s * 0.5f - 24f, s * 0.5f - 5f, glow)
        canvas.drawRect(s * 0.5f + 24f, s * 0.5f - 10f, s - 24f, s * 0.5f - 5f, glow)

        // Corner rivets
        val rivet = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x6694C5F5 }
        val pts = listOf(18f, s * 0.5f - 18f, s * 0.5f + 18f, s - 18f)
        for (rx in pts) {
            for (ry in pts) {
                canvas.drawCircle(rx, ry, 4f, rivet)
            }
        }
    }

    private fun drawGunmetalArmorDeck(canvas: Canvas) {
        val s = TEX_SIZE.toFloat()
        canvas.drawColor(0xFF162030.toInt())
        val tile = 128f
        val p = Paint()
        for (gy in 0 until 4) {
            for (gx in 0 until 4) {
                val x0 = gx * tile
                val y0 = gy * tile
                p.color = if (((gx + gy) and 1) == 0) 0xFF1B273A.toInt() else 0xFF151F30.toInt()
                canvas.drawRect(x0 + 3f, y0 + 3f, x0 + tile - 3f, y0 + tile - 3f, p)
                // Anti-slip aerospace deck tread ribs
                p.color = 0x2665B5E8
                for (r in 0 until 4) {
                    val ry = y0 + 22f + r * 26f
                    canvas.drawRect(x0 + 18f, ry, x0 + tile - 18f, ry + 5f, p)
                }
            }
        }
        val line = Paint().apply { color = 0x4400D4FF; strokeWidth = 2.5f }
        canvas.drawLine(0f, 0f, s, 0f, line)
        canvas.drawLine(0f, 0f, 0f, s, line)
    }

    private fun drawSciFiSkylightCeiling(canvas: Canvas) {
        val s = TEX_SIZE.toFloat()
        canvas.drawColor(0xFF4A6B8C.toInt())
        val frame = Paint().apply { color = 0xFF1C2C42.toInt() }
        val panel = Paint().apply { color = 0xFF83B8D9.toInt() }
        val pad = 22f
        val half = s * 0.5f
        for (gy in 0..1) {
            for (gx in 0..1) {
                val x0 = gx * half
                val y0 = gy * half
                canvas.drawRect(x0, y0, x0 + half, y0 + half, frame)
                canvas.drawRect(x0 + pad, y0 + pad, x0 + half - pad, y0 + half - pad, panel)
            }
        }
    }

    private fun drawBrushedTitaniumModule(canvas: Canvas) {
        val s = TEX_SIZE.toFloat()
        canvas.drawColor(0xFF93ADC7.toInt())
        val p = Paint().apply { strokeWidth = 1.5f }
        val rng = Random(505)
        for (i in 0 until 320) {
            val y = rng.nextFloat() * s
            p.color = if (rng.nextBoolean()) 0x1EFFFFFF else 0x1E1B2B40
            canvas.drawLine(0f, y, s, y, p)
        }
        val seam = Paint().apply { color = 0x451B2E45; strokeWidth = 3f }
        canvas.drawLine(0f, s * 0.5f, s, s * 0.5f, seam)
        canvas.drawLine(s * 0.5f, 0f, s * 0.5f, s, seam)
    }

    fun destroy() {
        cache.values.forEach { runCatching { it.close() } }
        cache.clear()
        runCatching { whiteNeutralTexture?.close() }
        whiteNeutralTexture = null
    }

    companion object {
        const val TEX_SIZE = 512

        /** Pure-Kotlin semantic classifier mapping any [SemanticCategory] into one of the 4 texture zones. */
        fun classifyZone(category: SemanticCategory): SurfaceZone = when (category) {
            SemanticCategory.WALL -> SurfaceZone.WALL
            SemanticCategory.FLOOR -> SurfaceZone.FLOOR
            SemanticCategory.CEILING -> SurfaceZone.CEILING
            else -> SurfaceZone.FURNITURE
        }
    }
}
