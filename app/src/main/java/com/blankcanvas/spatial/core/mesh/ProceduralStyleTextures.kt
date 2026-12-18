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
import kotlin.math.sin
import kotlin.random.Random

/**
 * 8 fine semantic architectural material zones mapped to dedicated seamless 512x512 textures
 * and calibrated PBR roughness/metallic properties.
 */
enum class SurfaceZone(
    val uvScale: Float,
    val toyRoughness: Float,
    val toyMetallic: Float,
    val scifiRoughness: Float,
    val scifiMetallic: Float,
) {
    WALL(uvScale = 0.62f, toyRoughness = 0.86f, toyMetallic = 0.00f, scifiRoughness = 0.42f, scifiMetallic = 0.28f),
    FLOOR(uvScale = 0.68f, toyRoughness = 0.90f, toyMetallic = 0.00f, scifiRoughness = 0.48f, scifiMetallic = 0.34f),
    CEILING(uvScale = 0.60f, toyRoughness = 0.84f, toyMetallic = 0.00f, scifiRoughness = 0.35f, scifiMetallic = 0.12f),
    FLAT_ROOF_TOP(uvScale = 1.25f, toyRoughness = 0.28f, toyMetallic = 0.04f, scifiRoughness = 0.22f, scifiMetallic = 0.32f),
    WOOD_HARD(uvScale = 1.25f, toyRoughness = 0.42f, toyMetallic = 0.00f, scifiRoughness = 0.32f, scifiMetallic = 0.44f),
    SOFT_FABRIC(uvScale = 1.45f, toyRoughness = 0.90f, toyMetallic = 0.00f, scifiRoughness = 0.72f, scifiMetallic = 0.06f),
    ACCENT_CERAMIC_METAL(uvScale = 1.65f, toyRoughness = 0.20f, toyMetallic = 0.24f, scifiRoughness = 0.18f, scifiMetallic = 0.54f),
    FOLIAGE(uvScale = 1.80f, toyRoughness = 0.78f, toyMetallic = 0.00f, scifiRoughness = 0.62f, scifiMetallic = 0.04f),
}

/** The Android bitmap can differ by quality only on these zones. Other textures
 * share a cache entry so a change of detail never duplicates an entire room. */
internal data class RoomTextureKey private constructor(
    val style: WorldVisualStyle, val zone: SurfaceZone, val scale: Int,
) {
    companion object {
        fun forZone(style: WorldVisualStyle, zone: SurfaceZone, light: Boolean): RoomTextureKey {
            val detailed = isMural(style, zone) || (style.hasMobile && zone == SurfaceZone.SOFT_FABRIC)
            return RoomTextureKey(style, zone, if (detailed && !light) 2 else 1)
        }
    }
}

private fun isMural(style: WorldVisualStyle, zone: SurfaceZone) = when (style) {
    WorldVisualStyle.STAR_ATLAS -> zone == SurfaceZone.WALL || zone == SurfaceZone.CEILING || zone == SurfaceZone.FLOOR
    WorldVisualStyle.TIDAL_BAY, WorldVisualStyle.MIST_BAMBOO -> zone == SurfaceZone.WALL
    else -> false
}

/**
 * Generates and globally caches (`toGlobal()` -> fixes BUG-022 closed-resource crash!) crisp
 * multiresolution procedural [TextureResource]s for all 8 [SurfaceZone]s across all
 * [WorldVisualStyle]s.
 */
class ProceduralStyleTextures {

    private val cache = HashMap<RoomTextureKey, TextureResource>()
    internal var activeLight = false
    private var whiteNeutralTexture: TextureResource? = null

    private val repeatSampler: MaterialTextureSampler by lazy {
        MaterialTextureSampler().apply {
            sWrapMode = SamplerWrapMode.REPEAT
            tWrapMode = SamplerWrapMode.REPEAT
        }
    }

    /** Returns the [MaterialTextureParameter] for `(style, zone)` backed by a global [TextureResource]. */
    fun getTextureParameter(style: WorldVisualStyle, zone: SurfaceZone): MaterialTextureParameter {
        val tex = if (style == WorldVisualStyle.PURE_WHITE_INK) {
            getOrCreateWhiteNeutralTexture()
        } else {
            cache.getOrPut(RoomTextureKey.forZone(style,zone,activeLight)) {
                buildTextureFor(style, zone, activeLight)
            }
        }
        val atlas = style.hasMobile && zone == SurfaceZone.ACCENT_CERAMIC_METAL
        return MaterialTextureParameter(tex, repeatSampler, if (isMural(style, zone) || atlas) 1 else 0)
    }

    /** The first native bitmap conversion is lazy in SpaceOS, even for an eight-pixel swatch.
     * Only allocate this when a previously textured material actually needs a neutral binding. */
    suspend fun prepareNeutral() {
        if(whiteNeutralTexture!=null) return
        val bmp=Bitmap.createBitmap(8,8,Bitmap.Config.ARGB_8888)
        bmp.eraseColor(-1)
        try {
            val res=StudioTexture.create(bmp,"neutral")
            if(whiteNeutralTexture==null) whiteNeutralTexture=res else res.close()
        } finally {
            bmp.recycle()
        }
    }

    fun getNeutralWhiteParameter(): MaterialTextureParameter =
        MaterialTextureParameter(getOrCreateWhiteNeutralTexture(), repeatSampler, 0)

    private fun getOrCreateWhiteNeutralTexture(): TextureResource {
        whiteNeutralTexture?.let { return it }
        val bmp = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(0xFFFFFFFF.toInt())
        // CRITICAL (BUG-022): toGlobal() prevents PICO SDK from closing the TextureResource when swapping materials!
        val res = TextureResource.create(bmp).apply { toGlobal() }
        bmp.recycle()
        whiteNeutralTexture = res
        return res
    }

    /** Only the visible world and the pending world may own textures. These resources are global,
     * so obsolete entries must be closed explicitly, after releasing every old material binding. */
    fun retain(active:WorldVisualStyle,pending:WorldVisualStyle,pendingLight:Boolean) {
        val items=cache.iterator()
        while(items.hasNext()) {
            val entry=items.next()
            val key=entry.key
            if(key!=RoomTextureKey.forZone(active,key.zone,activeLight) &&
                key!=RoomTextureKey.forZone(pending,key.zone,pendingLight)) {
                items.remove()
                runCatching { entry.value.close() }
            }
        }
    }

    suspend fun prepareStyle(style: WorldVisualStyle, light:Boolean=false, preview:Boolean=false) {
        if (style == WorldVisualStyle.PURE_WHITE_INK) return prepareNeutral()
        var worst=0L
        var totalBytes=0
        var pending:Bitmap?=null
        for (zone in SurfaceZone.entries.sortedBy { if (it==SurfaceZone.WALL) 1 else 0 }) {
            val key = RoomTextureKey.forZone(style,zone,light)
            if (key in cache) continue
            try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    pending=renderBitmap(style,zone,light)
                }
                val bmp=checkNotNull(pending)
                val start=System.nanoTime()
                if(key !in cache) {
                    cache[key]=StudioTexture.create(bmp,"${style.id}/$zone",!light && isMural(style,zone))
                    totalBytes+=bmp.byteCount
                }
                worst=maxOf(worst,System.nanoTime()-start)
            } finally {
                pending?.recycle()
                pending=null
            }
            kotlinx.coroutines.delay(if(preview) 43L else 17L)
        }
        android.util.Log.i("BlankCanvasPerf","textures name=${style.id} uploadMaxUs=${worst/1000} bytes=$totalBytes kept=${cache.size}")
    }

    private fun buildTextureFor(style: WorldVisualStyle, zone: SurfaceZone, light:Boolean): TextureResource {
        val bmp = renderBitmap(style, zone, light)
        return try { TextureResource.create(bmp).apply { toGlobal() } } finally { bmp.recycle() }
    }

    private fun renderBitmap(style: WorldVisualStyle, zone: SurfaceZone, light:Boolean=false): Bitmap {
        // Render murals and close-up textiles directly at display resolution.
        val scale = RoomTextureKey.forZone(style,zone,light).scale
        val width = if (zone == SurfaceZone.WALL && isMural(style,zone)) TEX_SIZE * 2 else TEX_SIZE
        val bmp = Bitmap.createBitmap(width * scale, TEX_SIZE * scale, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp).apply { scale(scale.toFloat(),scale.toFloat()) }
        when (style) {
            WorldVisualStyle.TIDAL_BAY, WorldVisualStyle.MIST_BAMBOO, WorldVisualStyle.STAR_ATLAS ->
                RoomTextiles(canvas,zone).draw(style)
            WorldVisualStyle.PURE_WHITE_INK -> bmp.eraseColor(0xFFFFFFFF.toInt())
            WorldVisualStyle.TOY_BRICK -> when (zone) {
                SurfaceZone.WALL -> drawItTakesTwoCloudWallpaper(canvas)
                SurfaceZone.FLOOR -> drawWovenMeadowToyCarpet(canvas)
                SurfaceZone.CEILING -> drawWarmNurseryTimberCeiling(canvas)
                SurfaceZone.FLAT_ROOF_TOP -> drawTrainStationCrimsonShingles(canvas)
                SurfaceZone.WOOD_HARD -> drawHandCarvedOakToyWood(canvas)
                SurfaceZone.SOFT_FABRIC -> drawStorybookQuiltedGinghamFabric(canvas)
                SurfaceZone.ACCENT_CERAMIC_METAL -> drawGlazedToyCeramicAndBrass(canvas)
                SurfaceZone.FOLIAGE -> drawHandcraftedFeltToyFoliage(canvas)
            }
            WorldVisualStyle.GOLDEN_AFTERNOON -> when (zone) {
                SurfaceZone.WALL -> drawFineWatercolorLimePlaster(canvas)
                SurfaceZone.FLOOR -> drawHoneyOakWoodFloor(canvas)
                SurfaceZone.CEILING -> drawSoftWarmPlasterCeiling(canvas)
                SurfaceZone.FLAT_ROOF_TOP -> drawWarmTravertineTabletop(canvas)
                SurfaceZone.WOOD_HARD -> drawSunlitWalnutCabinetWood(canvas)
                SurfaceZone.SOFT_FABRIC -> drawWarmWovenLinen(canvas)
                SurfaceZone.ACCENT_CERAMIC_METAL -> drawHandThrownTerracottaCeramic(canvas)
                SurfaceZone.FOLIAGE -> drawSunlitBotanicalFoliage(canvas)
            }
            WorldVisualStyle.SCIFI_DECK -> when (zone) {
                SurfaceZone.WALL -> drawAerospaceTitaniumBulkhead(canvas)
                SurfaceZone.FLOOR -> drawGunmetalArmorDeck(canvas)
                SurfaceZone.CEILING -> drawSciFiSkylightCeiling(canvas)
                SurfaceZone.FLAT_ROOF_TOP -> drawHoloConsoleGlassDeck(canvas)
                SurfaceZone.WOOD_HARD -> drawBrushedTitaniumModule(canvas)
                SurfaceZone.SOFT_FABRIC -> drawCarbonHexAcousticFabric(canvas)
                SurfaceZone.ACCENT_CERAMIC_METAL -> drawAnodizedChromeEnergyAccent(canvas)
                SurfaceZone.FOLIAGE -> drawEcoPodHydroponicFoliage(canvas)
            }
        }
        return bmp
    }

    // ==================== 1. IT TAKES TWO — WOODEN TOY TOWN (8 ZONES) ====================

    private fun drawItTakesTwoCloudWallpaper(canvas: Canvas) {
        val s = TEX_SIZE.toFloat()
        canvas.drawColor(0xFF6B8FB5.toInt())

        val stripePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        for (i in 0 until 8) {
            stripePaint.color = if ((i and 1) == 0) 0x16FFFFFF else 0x121B2E48
            val x0 = i * (s / 8f)
            canvas.drawRect(x0, 0f, x0 + s / 8f, s, stripePaint)
        }
        val rng = Random(101)
        val grainPaint = Paint().apply { strokeWidth = 1.5f }
        for (i in 0 until 380) {
            val x = rng.nextFloat() * s
            val y = rng.nextFloat() * s
            val len = 18f + rng.nextFloat() * 48f
            grainPaint.color = if (rng.nextBoolean()) 0x12FFFFFF else 0x12102038
            canvas.drawLine(x, y, x, (y + len).coerceAtMost(s), grainPaint)
        }

        fun drawWrappedCloud(cx: Float, cy: Float, scale: Float) {
            val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x2A365378 }
            val cloudPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xDCEEF3F8.toInt() }
            val hiPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xA0FFFFFF.toInt() }
            val puffs = listOf(
                Triple(-46f, 8f, 30f),
                Triple(-16f, -12f, 38f),
                Triple(22f, -6f, 34f),
                Triple(50f, 10f, 26f),
                Triple(4f, 12f, 32f),
            )
            for (ox in listOf(-s, 0f, s)) {
                for ((dx, dy, r) in puffs) canvas.drawCircle(cx + ox + dx * scale, cy + (dy + 7f) * scale, r * scale, shadowPaint)
                for ((dx, dy, r) in puffs) canvas.drawCircle(cx + ox + dx * scale, cy + dy * scale, r * scale, cloudPaint)
                for ((dx, dy, r) in puffs) canvas.drawCircle(cx + ox + (dx - 4f) * scale, cy + (dy - 5f) * scale, r * scale * 0.62f, hiPaint)
            }
        }
        drawWrappedCloud(130f, 130f, 1.04f)
        drawWrappedCloud(385f, 365f, 1.10f)
        drawWrappedCloud(415f, 120f, 0.72f)
        drawWrappedCloud(105f, 385f, 0.76f)

        // Subtle warm nursery molding trim along bottom seam
        val trim = Paint().apply { color = 0x30213A59; strokeWidth = 2.5f }
        canvas.drawLine(0f, 0f, 0f, s, trim)
        canvas.drawLine(s * 0.5f, 0f, s * 0.5f, s, trim)
    }

    private fun drawWovenMeadowToyCarpet(canvas: Canvas) {
        val s = TEX_SIZE.toFloat()
        canvas.drawColor(0xFF477A44.toInt())
        val rng = Random(202)
        val cell = 16
        val p = Paint()
        for (y in 0 until TEX_SIZE step cell) {
            for (x in 0 until TEX_SIZE step cell) {
                val checker = ((x / cell + y / cell) and 1) == 0
                val jitter = rng.nextInt(-9, 10)
                val r = (if (checker) 74 else 62) + jitter
                val g = (if (checker) 128 else 110) + jitter
                val b = (if (checker) 68 else 58) + jitter
                p.color = (0xFF shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)
                canvas.drawRect(x.toFloat(), y.toFloat(), (x + cell).toFloat(), (y + cell).toFloat(), p)
                p.color = if (checker) 0x24CBE8A8 else 0x221B3A19
                if (checker) {
                    canvas.drawRect(x + 2f, y + 4f, x + cell - 2f, y + 8f, p)
                } else {
                    canvas.drawRect(x + 4f, y + 2f, x + 8f, y + cell - 2f, p)
                }
            }
        }
        val stitch = Paint().apply { color = 0x2E1A3618; strokeWidth = 3f }
        canvas.drawLine(0f, 0f, s, 0f, stitch)
        canvas.drawLine(0f, s * 0.5f, s, s * 0.5f, stitch)
        canvas.drawLine(0f, 0f, 0f, s, stitch)
        canvas.drawLine(s * 0.5f, 0f, s * 0.5f, s, stitch)
    }

    private fun drawWarmNurseryTimberCeiling(canvas: Canvas) {
        val s = TEX_SIZE.toFloat()
        canvas.drawColor(0xFFE7D8C0.toInt())
        val slatCount = 6
        val slatW = s / slatCount
        val p = Paint()
        for (i in 0 until slatCount) {
            val x0 = i * slatW
            p.color = if ((i and 1) == 0) 0xFFEBDDC6.toInt() else 0xFFE1D0B5.toInt()
            canvas.drawRect(x0, 0f, x0 + slatW, s, p)
            p.color = 0x306B4A2B
            canvas.drawRect(x0, 0f, x0 + 3.5f, s, p)
            p.color = 0x26FFFFFF
            canvas.drawRect(x0 + 3.5f, 0f, x0 + 5.5f, s, p)
        }
    }

    /** Iconic It Takes Two Train-Station crimson-red painted wooden roof shingles! */
    private fun drawTrainStationCrimsonShingles(canvas: Canvas) {
        val s = TEX_SIZE.toFloat()
        canvas.drawColor(0xFFC9302E.toInt())
        val rows = 8
        val cols = 6
        val rowH = s / rows
        val colW = s / cols
        val rng = Random(311)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val shadow = Paint().apply { color = 0x45470A0A; strokeWidth = 3.5f }
        val hi = Paint().apply { color = 0x28FFD8C8; strokeWidth = 2f }

        for (r in 0 until rows) {
            val y0 = r * rowH
            val xShift = if ((r and 1) == 1) colW * 0.5f else 0f
            for (c in -1..cols) {
                val x0 = c * colW + xShift
                val v = rng.nextInt(-10, 11)
                p.color = (0xFF shl 24) or ((202 + v).coerceIn(0, 255) shl 16) or ((48 + v / 2).coerceIn(0, 255) shl 8) or (46 + v / 2).coerceIn(0, 255)
                canvas.drawRect(x0, y0, x0 + colW, y0 + rowH, p)
                canvas.drawLine(x0, y0, x0, y0 + rowH, shadow)
            }
            // Overlapping shingle lip shadow + satin highlight
            canvas.drawLine(0f, y0 + rowH - 1.5f, s, y0 + rowH - 1.5f, shadow)
            canvas.drawLine(0f, y0 + 2.5f, s, y0 + 2.5f, hi)
        }
    }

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
        val plankTints = intArrayOf(0xFFCE9458.toInt(), 0xFFC4884E.toInt(), 0xFFD49D62.toInt(), 0xFFBF8349.toInt())
        for (row in 0 until plankCount) {
            val y0 = row * plankH
            plankPaint.color = plankTints[row % plankTints.size]
            canvas.drawRect(0f, y0, s, y0 + plankH, plankPaint)
            val gradPaint = Paint().apply {
                shader = LinearGradient(
                    0f, y0, 0f, y0 + plankH,
                    intArrayOf(0x22FFF2DC, 0x00000000, 0x264D290E),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(0f, y0, s, y0 + plankH, gradPaint)
            val phaseOffset = rng.nextFloat() * 6.28f
            for (g in 0 until 14) {
                val baseY = y0 + 6f + (g + 0.5f) * ((plankH - 12f) / 14f)
                val amp = 1.8f + rng.nextFloat() * 3.8f
                val freq = if (rng.nextBoolean()) 1f else 2f
                grainPaint.color = if (g % 3 == 0) 0x38613514 else 0x22804B20
                val path = Path()
                for (st in 0..32) {
                    val t = st / 32f
                    val x = t * s
                    val y = (baseY + sin(t * 2.0 * PI * freq + phaseOffset + g * 0.4).toFloat() * amp)
                        .coerceIn(y0 + 3f, y0 + plankH - 3f)
                    if (st == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                canvas.drawPath(path, grainPaint)
            }
            val groove = Paint().apply { color = 0x553B1E0B; strokeWidth = 3.2f }
            canvas.drawLine(0f, y0 + 1.5f, s, y0 + 1.5f, groove)
            val bevelHi = Paint().apply { color = 0x2EFFE8C8; strokeWidth = 2f }
            canvas.drawLine(0f, y0 + 4.5f, s, y0 + 4.5f, bevelHi)
            val jointX = ((row * 168 + 96) % TEX_SIZE).toFloat()
            canvas.drawLine(jointX, y0, jointX, y0 + plankH, groove)
        }
    }

    /** Cozy storybook quilted cream-and-berry gingham fabric for beds, pillows & curtains! */
    private fun drawStorybookQuiltedGinghamFabric(canvas: Canvas) {
        val s = TEX_SIZE.toFloat()
        canvas.drawColor(0xFFF6EBDC.toInt())
        val step = 64f
        val stripeH = Paint().apply { color = 0x38D45B56 }
        val stripeV = Paint().apply { color = 0x304F7BA8 }
        var i = 0
        while (i * step < s) {
            if ((i and 1) == 0) {
                canvas.drawRect(0f, i * step, s, (i + 1) * step, stripeH)
                canvas.drawRect(i * step, 0f, (i + 1) * step, s, stripeV)
            }
            i++
        }
        // Fine cotton cross-thread weave + quilted diamond stitch accents
        val thread = Paint().apply { strokeWidth = 1.5f }
        for (k in 0 until TEX_SIZE step 8) {
            thread.color = if ((k % 16) == 0) 0x16FFFFFF else 0x145E4836
            canvas.drawLine(k.toFloat(), 0f, k.toFloat(), s, thread)
            canvas.drawLine(0f, k.toFloat(), s, k.toFloat(), thread)
        }
    }

    /** Glossy painted toy ceramic & warm brass diorama accent texture for vases, lamps & decor! */
    private fun drawGlazedToyCeramicAndBrass(canvas: Canvas) {
        val s = TEX_SIZE.toFloat()
        canvas.drawColor(0xFFF4E4C8.toInt())
        val band = Paint().apply { color = 0xFFE3B448.toInt() }
        canvas.drawRect(0f, s * 0.22f, s, s * 0.30f, band)
        canvas.drawRect(0f, s * 0.72f, s, s * 0.80f, band)
        val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFD94A45.toInt() }
        for (x in 32 until TEX_SIZE step 64) {
            canvas.drawCircle(x.toFloat(), s * 0.50f, 11f, dot)
        }
        val glaze = Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, s, intArrayOf(0x28FFFFFF, 0x00000000, 0x206B4920), null, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, s, s, glaze)
    }

    /** Handcrafted emerald stitched-felt & painted toy-wood foliage (plants NEVER turn blood-red!). */
    private fun drawHandcraftedFeltToyFoliage(canvas: Canvas) {
        val s = TEX_SIZE.toFloat()
        canvas.drawColor(0xFF4F8D48.toInt())
        val rng = Random(399)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        for (i in 0 until 260) {
            val x = rng.nextFloat() * s
            val y = rng.nextFloat() * s
            p.color = when (i % 3) {
                0 -> 0x447EC262
                1 -> 0x382F632C
                else -> 0x30A6DB7B
            }
            canvas.drawCircle(x, y, 10f + rng.nextFloat() * 14f, p)
        }
        val vein = Paint().apply { color = 0x38C6ED9A; strokeWidth = 2f }
        for (k in 0 until TEX_SIZE step 32) {
            canvas.drawLine(0f, k.toFloat(), s, (k + 48).toFloat() % s, vein)
        }
    }

    // ==================== 2. GOLDEN AFTERNOON (GHIBLI / SHINKAI — 8 ZONES) ====================

    /** Delicate fine-grain watercolor sunlit plaster (NO polka-dot circles!) + subtle light-oak trim. */
    private fun drawFineWatercolorLimePlaster(canvas: Canvas) {
        val s = TEX_SIZE.toFloat()
        canvas.drawColor(0xFFFCF4E6.toInt())
        val rng = Random(404)
        // Ultra-fine horizontal & vertical hand-troweled limewash strokes (no visible circles!)
        val stroke = Paint().apply { strokeWidth = 2f }
        for (i in 0 until 900) {
            val x = rng.nextFloat() * s
            val y = rng.nextFloat() * s
            val len = 12f + rng.nextFloat() * 34f
            stroke.color = if (rng.nextBoolean()) 0x0EFFFFFF else 0x0EC2A074
            canvas.drawLine(x, y, (x + len).coerceAtMost(s), y + (rng.nextFloat() - 0.5f) * 3f, stroke)
        }
        val wash = Paint().apply {
            shader = LinearGradient(
                0f, 0f, 0f, s,
                intArrayOf(0x10FFFDF8, 0x00000000, 0x14C9A478),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, s, s, wash)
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

    private fun drawSoftWarmPlasterCeiling(canvas: Canvas) {
        canvas.drawColor(0xFFFAF2E4.toInt())
        val rng = Random(406)
        val p = Paint().apply { strokeWidth = 1.5f }
        for (i in 0 until 450) {
            val x = rng.nextFloat() * TEX_SIZE
            val y = rng.nextFloat() * TEX_SIZE
            p.color = if (rng.nextBoolean()) 0x0CFFFFFF else 0x0CC4A276
            canvas.drawLine(x, y, x + 20f, y, p)
        }
    }

    private fun drawWarmTravertineTabletop(canvas: Canvas) {
        val s = TEX_SIZE.toFloat()
        canvas.drawColor(0xFFF3E2C8.toInt())
        val rng = Random(407)
        val p = Paint().apply { strokeWidth = 2.5f }
        for (i in 0 until 180) {
            val y = rng.nextFloat() * s
            p.color = if (rng.nextBoolean()) 0x1EFFFFFF else 0x22B68E60
            canvas.drawLine(0f, y, s, y, p)
        }
    }

    private fun drawSunlitWalnutCabinetWood(canvas: Canvas) {
        val s = TEX_SIZE.toFloat()
        canvas.drawColor(0xFFC89B6E.toInt())
        val p = Paint()
        for (r in 0 until 4) {
            val y0 = r * (s / 4f)
            p.color = if ((r and 1) == 0) 0xFFCE9F72.toInt() else 0xFFC29466.toInt()
            canvas.drawRect(0f, y0, s, y0 + s / 4f, p)
            p.color = 0x305A3718
            canvas.drawRect(0f, y0, s, y0 + 2.5f, p)
        }
    }

    private fun drawWarmWovenLinen(canvas: Canvas) {
        val s = TEX_SIZE.toFloat()
        canvas.drawColor(0xFFF6E8D5.toInt())
        val p = Paint().apply { strokeWidth = 2f }
        for (i in 0 until TEX_SIZE step 8) {
            p.color = if ((i % 16) == 0) 0x18B08A62 else 0x16FFFFFF
            canvas.drawLine(i.toFloat(), 0f, i.toFloat(), s, p)
            canvas.drawLine(0f, i.toFloat(), s, i.toFloat(), p)
        }
    }

    private fun drawHandThrownTerracottaCeramic(canvas: Canvas) {
        val s = TEX_SIZE.toFloat()
        canvas.drawColor(0xFFD98F6C.toInt())
        val p = Paint().apply { strokeWidth = 2f }
        for (y in 0 until TEX_SIZE step 10) {
            p.color = if ((y % 20) == 0) 0x18FFF3E2 else 0x1E783B1F
            canvas.drawLine(0f, y.toFloat(), s, y.toFloat(), p)
        }
    }

    private fun drawSunlitBotanicalFoliage(canvas: Canvas) {
        val s = TEX_SIZE.toFloat()
        canvas.drawColor(0xFF5D9453.toInt())
        val rng = Random(409)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        for (i in 0 until 240) {
            p.color = if (rng.nextBoolean()) 0x389AD474 else 0x30366330
            canvas.drawCircle(rng.nextFloat() * s, rng.nextFloat() * s, 14f, p)
        }
    }

    // ==================== 3. SCI-FI AEROSPACE OBSERVATION DECK (8 ZONES) ====================

    private fun drawAerospaceTitaniumBulkhead(canvas: Canvas) {
        val s = TEX_SIZE.toFloat()
        canvas.drawColor(0xFF2B3E5A.toInt())
        val grad = Paint().apply {
            shader = LinearGradient(
                0f, 0f, 0f, s,
                intArrayOf(0xFF395275.toInt(), 0xFF293C57.toInt(), 0xFF203048.toInt()),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, s, s, grad)

        val seam = Paint().apply { color = 0x880B1320.toInt(); strokeWidth = 4f }
        val hi = Paint().apply { color = 0x4E94D2FF; strokeWidth = 2f }
        canvas.drawLine(0f, 2f, s, 2f, seam)
        canvas.drawLine(0f, 6f, s, 6f, hi)
        canvas.drawLine(0f, s * 0.5f, s, s * 0.5f, seam)
        canvas.drawLine(2f, 0f, 2f, s, seam)
        canvas.drawLine(s * 0.5f, 0f, s * 0.5f, s, seam)

        val glow = Paint().apply { color = 0xCC33EBFF.toInt() }
        canvas.drawRect(24f, s * 0.5f - 10f, s * 0.5f - 24f, s * 0.5f - 5f, glow)
        canvas.drawRect(s * 0.5f + 24f, s * 0.5f - 10f, s - 24f, s * 0.5f - 5f, glow)

        val rivet = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x77A4D4FF }
        val pts = listOf(18f, s * 0.5f - 18f, s * 0.5f + 18f, s - 18f)
        for (rx in pts) for (ry in pts) canvas.drawCircle(rx, ry, 4f, rivet)
    }

    private fun drawGunmetalArmorDeck(canvas: Canvas) {
        val s = TEX_SIZE.toFloat()
        canvas.drawColor(0xFF1A263A.toInt())
        val tile = 128f
        val p = Paint()
        for (gy in 0 until 4) {
            for (gx in 0 until 4) {
                val x0 = gx * tile
                val y0 = gy * tile
                p.color = if (((gx + gy) and 1) == 0) 0xFF213048.toInt() else 0xFF1A263A.toInt()
                canvas.drawRect(x0 + 3f, y0 + 3f, x0 + tile - 3f, y0 + tile - 3f, p)
                p.color = 0x3070C2F5
                for (r in 0 until 4) {
                    val ry = y0 + 22f + r * 26f
                    canvas.drawRect(x0 + 18f, ry, x0 + tile - 18f, ry + 5f, p)
                }
            }
        }
        val line = Paint().apply { color = 0x5500DCFF; strokeWidth = 2.5f }
        canvas.drawLine(0f, 0f, s, 0f, line)
        canvas.drawLine(0f, 0f, 0f, s, line)
    }

    private fun drawSciFiSkylightCeiling(canvas: Canvas) {
        val s = TEX_SIZE.toFloat()
        canvas.drawColor(0xFF4F7296.toInt())
        val frame = Paint().apply { color = 0xFF1F314A.toInt() }
        val panel = Paint().apply { color = 0xFF93C8EB.toInt() }
        val pad = 22f
        val half = s * 0.5f
        for (gy in 0..1) for (gx in 0..1) {
            val x0 = gx * half; val y0 = gy * half
            canvas.drawRect(x0, y0, x0 + half, y0 + half, frame)
            canvas.drawRect(x0 + pad, y0 + pad, x0 + half - pad, y0 + half - pad, panel)
        }
    }

    /** Luminous cyan-trimmed holographic glass console surface for Sci-Fi tabletops & counters! */
    private fun drawHoloConsoleGlassDeck(canvas: Canvas) {
        val s = TEX_SIZE.toFloat()
        canvas.drawColor(0xFF1B3A5C.toInt())
        val grid = Paint().apply { color = 0x454CE8FF; strokeWidth = 2f }
        for (i in 0 until TEX_SIZE step 64) {
            canvas.drawLine(i.toFloat(), 0f, i.toFloat(), s, grid)
            canvas.drawLine(0f, i.toFloat(), s, i.toFloat(), grid)
        }
        val node = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xAA78F3FF.toInt() }
        for (y in 64 until TEX_SIZE step 128) for (x in 64 until TEX_SIZE step 128) {
            canvas.drawCircle(x.toFloat(), y.toFloat(), 6f, node)
        }
    }

    private fun drawBrushedTitaniumModule(canvas: Canvas) {
        val s = TEX_SIZE.toFloat()
        canvas.drawColor(0xFF9CB6D0.toInt())
        val p = Paint().apply { strokeWidth = 1.5f }
        val rng = Random(505)
        for (i in 0 until 320) {
            val y = rng.nextFloat() * s
            p.color = if (rng.nextBoolean()) 0x22FFFFFF else 0x1E1B2B40
            canvas.drawLine(0f, y, s, y, p)
        }
        val seam = Paint().apply { color = 0x4E1B2E45; strokeWidth = 3f }
        canvas.drawLine(0f, s * 0.5f, s, s * 0.5f, seam)
        canvas.drawLine(s * 0.5f, 0f, s * 0.5f, s, seam)
    }

    /** Deep-navy geometric carbon-weave acoustic cabin fabric for beds, sofas & curtains. */
    private fun drawCarbonHexAcousticFabric(canvas: Canvas) {
        val s = TEX_SIZE.toFloat()
        canvas.drawColor(0xFF223045.toInt())
        val cell = 24
        val p = Paint()
        for (y in 0 until TEX_SIZE step cell) {
            for (x in 0 until TEX_SIZE step cell) {
                val odd = ((x / cell + y / cell) and 1) == 1
                p.color = if (odd) 0xFF2C3E59.toInt() else 0xFF1C293D.toInt()
                canvas.drawRect(x + 2f, y + 2f, x + cell - 2f, y + cell - 2f, p)
            }
        }
    }

    /** High-gloss anodized chrome & cobalt energy-core alloy for small Sci-Fi decor & lamps. */
    private fun drawAnodizedChromeEnergyAccent(canvas: Canvas) {
        val s = TEX_SIZE.toFloat()
        val grad = Paint().apply {
            shader = LinearGradient(
                0f, 0f, s, s,
                intArrayOf(0xFFD5E6F7.toInt(), 0xFF8AA8C7.toInt(), 0xFFDCEBFB.toInt()),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, s, s, grad)
        val core = Paint().apply { color = 0xCC1BE7FF.toInt() }
        canvas.drawRect(0f, s * 0.45f, s, s * 0.55f, core)
    }

    /** Bioluminescent eco-pod fresh hydroponic greenery so plants thrive in Sci-Fi cabins too! */
    private fun drawEcoPodHydroponicFoliage(canvas: Canvas) {
        val s = TEX_SIZE.toFloat()
        canvas.drawColor(0xFF2E8564.toInt())
        val rng = Random(510)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        for (i in 0 until 240) {
            p.color = if (rng.nextBoolean()) 0x4054E3A8 else 0x301B5440
            canvas.drawCircle(rng.nextFloat() * s, rng.nextFloat() * s, 12f, p)
        }
    }

    fun destroy() {
        cache.values.forEach { runCatching { it.close() } }
        cache.clear()
        runCatching { whiteNeutralTexture?.close() }
        whiteNeutralTexture = null
    }

    companion object {
        const val TEX_SIZE = 512

        /**
         * Pure-Kotlin 8-zone triangle classifier separating walls, floors, ceilings, large flat
         * roof/tabletops, hard wood cabinetry, soft bedroom fabrics/curtains, small ceramic/metal
         * accents, and dense leafy plants!
         */
        fun classifyTriangleZone(
            category: SemanticCategory,
            triArea: Float,
            faceNy: Float,
            centerY: Float,
            chunkAvgTriArea: Float,
            chunkSpanY: Float,
            chunkSpanXZ: Float,
        ): SurfaceZone {
            // 0. Overhead downward-facing architectural ceiling surfaces (even when tagged WALL/OTHER by SLAM)
            if (faceNy < -0.78f && centerY > 2.05f && (category == SemanticCategory.WALL || category == SemanticCategory.CEILING || category == SemanticCategory.OTHER)) {
                return SurfaceZone.CEILING
            }

            // 1. Primary architectural envelope
            when (category) {
                SemanticCategory.WALL, SemanticCategory.WALL_ART, SemanticCategory.WINDOW,
            SemanticCategory.BEAM, SemanticCategory.COLUMN, SemanticCategory.OPENING -> return SurfaceZone.WALL
                SemanticCategory.FLOOR, SemanticCategory.STAIRWAY -> return SurfaceZone.FLOOR
                SemanticCategory.CEILING -> return SurfaceZone.CEILING
                SemanticCategory.SOFA, SemanticCategory.BED, SemanticCategory.CURTAIN -> return SurfaceZone.SOFT_FABRIC
                SemanticCategory.LAMP, SemanticCategory.PLANT -> return SurfaceZone.ACCENT_CERAMIC_METAL
            SemanticCategory.DOOR, SemanticCategory.SCREEN, SemanticCategory.AIR_CONDITIONER,
            SemanticCategory.WASHING_MACHINE, SemanticCategory.REFRIGERATOR -> return SurfaceZone.WOOD_HARD
                SemanticCategory.TABLE,
                SemanticCategory.CABINET -> {
                    return if (faceNy > 0.92f && triArea >= 0.012f && centerY in 0.34f..1.52f) {
                        SurfaceZone.FLAT_ROOF_TOP
                    } else {
                        SurfaceZone.WOOD_HARD
                    }
                }
                SemanticCategory.CHAIR -> return if (faceNy > 0.85f) SurfaceZone.SOFT_FABRIC else SurfaceZone.WOOD_HARD
                else -> Unit
            }

            // 2. Smart geometry heuristics for generic `OTHER` real-room scanned furniture/props:
            //    a) Tall vertical curtains/drapes -> SOFT_FABRIC
            if (chunkSpanY > 1.55f && chunkAvgTriArea < 0.022f && kotlin.math.abs(faceNy) < 0.45f) {
                return SurfaceZone.SOFT_FABRIC
            }
            //    b) Compact shelf vases, bowls, sculptures, frames & small decor -> ACCENT_CERAMIC_METAL
            //       (evaluated BEFORE foliage so dense curved ceramics on bookshelves stay glazed ceramic/brass!)
            if (chunkSpanXZ < 0.58f && chunkSpanY < 0.62f) {
                return SurfaceZone.ACCENT_CERAMIC_METAL
            }
            // Foliage is assigned only with local evidence from RoomObjectProfile. A finely
            // tessellated chair, vase or group of ornaments must not turn green as one object.
            if (chunkSpanXZ < .43f && chunkSpanY < 1.26f) return SurfaceZone.ACCENT_CERAMIC_METAL
            //    d) Large flat horizontal furniture tops (bed platform, cabinet top, window seat) -> FLAT_ROOF_TOP
            if (faceNy > 0.92f && triArea >= 0.014f && centerY in 0.34f..1.52f) {
                return SurfaceZone.FLAT_ROOF_TOP
            }
            //    e) Soft low wide cushions/bedding/pillows (medium height 0.25..0.95m, gentle curved normal) -> SOFT_FABRIC
            if (centerY in 0.25f..0.92f && faceNy in 0.45f..0.92f && chunkSpanXZ > 0.65f) {
                return SurfaceZone.SOFT_FABRIC
            }
            //    f) Remaining structured furniture frames, doors, cabinets, shelves -> WOOD_HARD
            return SurfaceZone.WOOD_HARD
        }
    }
}
