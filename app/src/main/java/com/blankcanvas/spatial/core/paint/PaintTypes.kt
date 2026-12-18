package com.blankcanvas.spatial.core.paint

import com.blankcanvas.spatial.core.mesh.PaintColor
import com.blankcanvas.spatial.core.mesh.Vec3f
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Ownership byte tags stored per vertex for territory accounting.
 */
object PaintOwner {
    const val UNPAINTED: Byte = 0
    const val PLAYER: Byte = 1
    const val AI: Byte = 2
}

/**
 * Brush radius presets in meters.
 * [radiusMeters] is used for legacy vertex-mode / unit tests; [fineStrokeRadiusMeters] drives
 * the high-precision [SurfacePaintCanvas] painter brush (1.8cm / 4.5cm / 10.5cm).
 */
enum class BrushSize(
    val labelZh: String,
    val labelEn: String,
    val radiusMeters: Float,
    val fineStrokeRadiusMeters: Float,
) {
    SMALL("细笔", "S", 0.16f, 0.012f),
    MEDIUM("中笔", "M", 0.30f, 0.035f),
    LARGE("粗笔", "L", 0.50f, 0.090f),
}

/**
 * Continuous artist brush radius range (`0.4cm` ultra-fine pen up to `12.0cm` wide roller)
 * with a quadratic perceptual slider curve so fine-detail sizes (`0.4cm..2.5cm`) get generous travel.
 */
object BrushSizeRange {
    const val MIN_RADIUS_METERS = 0.004f
    const val MAX_RADIUS_METERS = 0.120f
    const val DEFAULT_RADIUS_METERS = 0.022f

    val quickPresetsMeters: List<Pair<String, Float>> = listOf(
        "4mm 极细" to 0.004f,
        "1.2cm 细笔" to 0.012f,
        "3.5cm 中笔" to 0.035f,
        "9.0cm 粗刷" to 0.090f,
    )

    fun clamp(radiusMeters: Float): Float = radiusMeters.coerceIn(MIN_RADIUS_METERS, MAX_RADIUS_METERS)

    /** Maps normalized slider position `t` in `[0..1]` to physical radius in meters. */
    fun sliderToRadius(t: Float): Float {
        val c = t.coerceIn(0f, 1f)
        return MIN_RADIUS_METERS + (c * c) * (MAX_RADIUS_METERS - MIN_RADIUS_METERS)
    }

    /** Inverse mapping from physical radius in meters to normalized slider position `[0..1]`. */
    fun radiusToSlider(radiusMeters: Float): Float {
        val clamped = clamp(radiusMeters)
        val norm = (clamped - MIN_RADIUS_METERS) / (MAX_RADIUS_METERS - MIN_RADIUS_METERS)
        return sqrt(norm.coerceIn(0f, 1f))
    }

    fun formatLabel(radiusMeters: Float): String {
        val r = clamp(radiusMeters)
        val cm = r * 100f
        return if (cm < 1.0f) {
            "${(r * 1000f).roundToInt()}mm"
        } else {
            "${"%.1f".format(cm)}cm"
        }
    }

    fun nearestLegacySize(radiusMeters: Float): BrushSize = when {
        radiusMeters < 0.022f -> BrushSize.SMALL
        radiusMeters < 0.060f -> BrushSize.MEDIUM
        else -> BrushSize.LARGE
    }
}

/**
 * Built-in nozzle / brush behaviors matching BlankCanvas design spec.
 */
enum class BrushType(val labelZh: String, val labelEn: String, val descZh: String) {
    PRECISION("精准笔刷", "Precision", "边缘清晰的实心喷涂"),
    SCATTER("散弹喷雾", "Scatter", "随机飞溅的街头涂鸦喷雾"),
    BOMB("颜料炸弹", "Paint Bomb", "大范围高冲击爆炸染色"),
}

/**
 * Open-source extension interface for custom nozzle / brush behaviors.
 * Developers can implement [BrushRule] and register it with [VertexPaintEngine.registerBrushRule]
 * to add star stamps, rainbow gradients, dripping graffiti, or custom falloff kernels.
 */
fun interface BrushRule {
    /**
     * Evaluates paint blend strength in `[0f..1f]` for a vertex at [vertexPos] given an impact
     * at [impactPos] with effective [radiusMeters]. Returning `0f` skips painting the vertex.
     */
    fun evaluateStrength(
        impactPos: Vec3f,
        vertexPos: Vec3f,
        radiusMeters: Float,
        random: Random,
    ): Float
}

/** Built-in precision brush: crisp inner core with smooth outer rim. */
object PrecisionBrushRule : BrushRule {
    override fun evaluateStrength(
        impactPos: Vec3f,
        vertexPos: Vec3f,
        radiusMeters: Float,
        random: Random,
    ): Float {
        val distSq = impactPos.distanceSquaredTo(vertexPos)
        val rSq = radiusMeters * radiusMeters
        if (distSq > rSq) return 0f
        val ratio = sqrt(distSq) / radiusMeters.coerceAtLeast(1e-4f)
        return if (ratio <= 0.72f) 1.0f else ((1f - ratio) / 0.28f).coerceIn(0f, 1f)
    }
}

/** Built-in scatter spray: dense center with organic speckled paint droplets at the edge. */
object ScatterBrushRule : BrushRule {
    override fun evaluateStrength(
        impactPos: Vec3f,
        vertexPos: Vec3f,
        radiusMeters: Float,
        random: Random,
    ): Float {
        val effectiveR = radiusMeters * 1.45f
        val distSq = impactPos.distanceSquaredTo(vertexPos)
        val rSq = effectiveR * effectiveR
        if (distSq > rSq) return 0f
        val ratio = sqrt(distSq) / effectiveR.coerceAtLeast(1e-4f)
        if (ratio <= 0.35f) return 1.0f
        val probability = (1f - ratio) * 0.92f
        return if (random.nextFloat() < probability) {
            (0.65f + 0.35f * random.nextFloat()).coerceAtMost(1f)
        } else {
            0f
        }
    }
}

/** Built-in paint bomb: wide high-energy splat with spiky splash lobes. */
object PaintBombRule : BrushRule {
    override fun evaluateStrength(
        impactPos: Vec3f,
        vertexPos: Vec3f,
        radiusMeters: Float,
        random: Random,
    ): Float {
        val effectiveR = radiusMeters * 2.15f
        val distSq = impactPos.distanceSquaredTo(vertexPos)
        val rSq = effectiveR * effectiveR
        if (distSq > rSq) return 0f
        val ratio = sqrt(distSq) / effectiveR.coerceAtLeast(1e-4f)
        return when {
            ratio <= 0.78f -> 1.0f
            random.nextFloat() < (1f - ratio) * 2.6f -> 0.95f
            else -> 0f
        }
    }
}

/**
 * Curated high-contrast color swatch designed to pop vividly against the bleached white room.
 */
data class PaletteColor(
    val id: String,
    val nameZh: String,
    val argb: Int,
    val isEraser: Boolean = false,
) {
    val paintColor: PaintColor = if (isEraser) PaintColor.WHITE else PaintColor.fromArgb(argb)
}

data class PaletteMoodTheme(
    val id: String,
    val nameZh: String,
    val accentArgb: Int,
    val colors: List<PaletteColor>,
)

/**
 * Team color matchup preset for Territory Battle mode.
 */
data class TeamColorPreset(
    val id: String,
    val nameZh: String,
    val playerArgb: Int,
    val aiArgb: Int,
) {
    val playerColor: PaintColor = PaintColor.fromArgb(playerArgb)
    val aiColor: PaintColor = PaintColor.fromArgb(aiArgb)
}

object BlankCanvasPalette {
    // Row 1: High-saturation Neon & Graffiti
    const val ELECTRIC_CYAN = 0xFF00D2FF.toInt()
    const val NEON_MAGENTA = 0xFFFF2E93.toInt()
    const val CANARY_YELLOW = 0xFFFFD600.toInt()
    const val CORAL_ORANGE = 0xFFFF5E3A.toInt()
    const val MINT_EMERALD = 0xFF00E5A3.toInt()
    const val ULTRA_VIOLET = 0xFF8A4FFF.toInt()

    // Row 2: Classic Studio Primaries & Vivid Accents
    const val COBALT_BLUE = 0xFF2B6BFF.toInt()
    const val CRIMSON_RED = 0xFFFF2A4B.toInt()
    const val ACID_LIME = 0xFFA6FF00.toInt()
    const val SKY_AZURE = 0xFF38BDF8.toInt()
    const val AMBER_GOLD = 0xFFF59E0B.toInt()
    const val SAKURA_PINK = 0xFFFF77B7.toInt()

    // Row 3: Soft Morandi & Creamy Pastels
    const val MIST_BLUE = 0xFF7CA5C8.toInt()
    const val MATCHA_GREEN = 0xFF84C99B.toInt()
    const val LAVENDER_SOFT = 0xFFC4B5FD.toInt()
    const val PEACH_CREAM = 0xFFFDBA74.toInt()
    const val ROSE_DUST = 0xFFF4A5AE.toInt()
    const val BUTTER_YELLOW = 0xFFFEF08A.toInt()

    // Row 4: Rich Earth, Deep Tones, Charcoal Sketch & Bleach Eraser
    const val CARAMEL_BROWN = 0xFFA16207.toInt()
    const val FOREST_GREEN = 0xFF15803D.toInt()
    const val DEEP_INDIGO = 0xFF1E3A8A.toInt()
    const val SLATE_GRAY = 0xFF475569.toInt()
    const val CHARCOAL_BLACK = 0xFF111827.toInt()
    const val BLEACH_WHITE = 0xFFF7FAFF.toInt()

    val swatches: List<PaletteColor> = listOf(
        // Row 1 — Neon
        PaletteColor("cyan", "电光青", ELECTRIC_CYAN),
        PaletteColor("magenta", "霓虹品红", NEON_MAGENTA),
        PaletteColor("yellow", "明黄", CANARY_YELLOW),
        PaletteColor("orange", "珊瑚橙", CORAL_ORANGE),
        PaletteColor("mint", "薄荷绿", MINT_EMERALD),
        PaletteColor("violet", "电光紫", ULTRA_VIOLET),
        // Row 2 — Studio Vivid
        PaletteColor("cobalt", "钴蓝", COBALT_BLUE),
        PaletteColor("crimson", "绯红", CRIMSON_RED),
        PaletteColor("lime", "荧光青柠", ACID_LIME),
        PaletteColor("sky", "晴空蓝", SKY_AZURE),
        PaletteColor("amber", "琥珀金", AMBER_GOLD),
        PaletteColor("sakura", "樱花粉", SAKURA_PINK),
        // Row 3 — Morandi & Pastels
        PaletteColor("mist_blue", "雾霾蓝", MIST_BLUE),
        PaletteColor("matcha", "抹茶绿", MATCHA_GREEN),
        PaletteColor("lavender", "薰衣草", LAVENDER_SOFT),
        PaletteColor("peach", "蜜桃杏", PEACH_CREAM),
        PaletteColor("rose_dust", "豆沙粉", ROSE_DUST),
        PaletteColor("butter", "奶油黄", BUTTER_YELLOW),
        // Row 4 — Deep & Sketch + Eraser
        PaletteColor("caramel", "焦糖棕", CARAMEL_BROWN),
        PaletteColor("forest", "森林绿", FOREST_GREEN),
        PaletteColor("indigo", "深海靛", DEEP_INDIGO),
        PaletteColor("slate", "石墨灰", SLATE_GRAY),
        PaletteColor("charcoal", "炭墨黑", CHARCOAL_BLACK),
        PaletteColor("eraser", "漂白橡皮", BLEACH_WHITE, isEraser = true),
    )

    val eraserSwatch: PaletteColor = swatches.last()

    /** The eraser's display white is not a paint swatch. Keep the last real ink, including true white. */
    fun drawingInk(selected: PaletteColor, recent: List<PaletteColor>): PaletteColor =
        if (!selected.isEraser) selected else recent.firstOrNull { !it.isEraser } ?: swatches.first()

    /** 6 curated VR mood themes (36 harmonious studio pigments) for 1-tap aesthetic switching. */
    val moodThemes: List<PaletteMoodTheme> = listOf(
        PaletteMoodTheme(
            id = "neon",
            nameZh = "霓虹",
            accentArgb = ELECTRIC_CYAN,
            colors = listOf(
                PaletteColor("cyan", "电光青", ELECTRIC_CYAN),
                PaletteColor("magenta", "霓虹品红", NEON_MAGENTA),
                PaletteColor("yellow", "明黄", CANARY_YELLOW),
                PaletteColor("lime", "荧光青柠", ACID_LIME),
                PaletteColor("violet", "电光紫", ULTRA_VIOLET),
                PaletteColor("orange", "珊瑚橙", CORAL_ORANGE),
            ),
        ),
        PaletteMoodTheme(
            id = "studio",
            nameZh = "画室",
            accentArgb = COBALT_BLUE,
            colors = listOf(
                PaletteColor("cobalt", "钴蓝", COBALT_BLUE),
                PaletteColor("crimson", "绯红", CRIMSON_RED),
                PaletteColor("amber", "琥珀金", AMBER_GOLD),
                PaletteColor("mint", "薄荷绿", MINT_EMERALD),
                PaletteColor("sky", "晴空蓝", SKY_AZURE),
                PaletteColor("sakura", "樱花粉", SAKURA_PINK),
            ),
        ),
        PaletteMoodTheme(
            id = "morandi",
            nameZh = "奶油",
            accentArgb = LAVENDER_SOFT,
            colors = listOf(
                PaletteColor("mist_blue", "雾霾蓝", MIST_BLUE),
                PaletteColor("matcha", "抹茶绿", MATCHA_GREEN),
                PaletteColor("lavender", "薰衣草", LAVENDER_SOFT),
                PaletteColor("peach", "蜜桃杏", PEACH_CREAM),
                PaletteColor("rose_dust", "豆沙粉", ROSE_DUST),
                PaletteColor("butter", "奶油黄", BUTTER_YELLOW),
            ),
        ),
        PaletteMoodTheme(
            id = "sunset",
            nameZh = "日落",
            accentArgb = CORAL_ORANGE,
            colors = listOf(
                PaletteColor("sun_gold", "落日金", 0xFFFFB703.toInt()),
                PaletteColor("sun_tangerine", "橘子海", 0xFFFB8500.toInt()),
                PaletteColor("sun_coral", "晚霞红", 0xFFFF595E.toInt()),
                PaletteColor("sun_rose", "玫瑰紫", 0xFFD63384.toInt()),
                PaletteColor("sun_plum", "暮色梅", 0xFF7B2CBF.toInt()),
                PaletteColor("sun_twilight", "夜幕蓝", 0xFF2B2D6E.toInt()),
            ),
        ),
        PaletteMoodTheme(
            id = "forest",
            nameZh = "森系",
            accentArgb = MINT_EMERALD,
            colors = listOf(
                PaletteColor("for_sprout", "嫩芽绿", 0xFF80ED99.toInt()),
                PaletteColor("for_jade", "翡翠青", 0xFF38A3A5.toInt()),
                PaletteColor("for_pine", "松柏绿", FOREST_GREEN),
                PaletteColor("for_olive", "橄榄苔", 0xFF6B8E23.toInt()),
                PaletteColor("for_bark", "焦糖木", CARAMEL_BROWN),
                PaletteColor("for_sand", "暖沙米", 0xFFDDB892.toInt()),
            ),
        ),
        PaletteMoodTheme(
            id = "ink",
            nameZh = "墨韵",
            accentArgb = SLATE_GRAY,
            colors = listOf(
                PaletteColor("charcoal", "炭墨黑", CHARCOAL_BLACK),
                PaletteColor("slate", "石墨灰", SLATE_GRAY),
                PaletteColor("ink_silver", "宣纸灰", 0xFF94A3B8.toInt()),
                PaletteColor("indigo", "深海靛", DEEP_INDIGO),
                PaletteColor("ink_cinnabar", "朱砂印", 0xFFC81E1E.toInt()),
                PaletteColor("ink_ochre", "赭石棕", 0xFF92400E.toInt()),
            ),
        ),
    )

    /** Builds a custom [PaletteColor] directly from VR Color Wheel HSV `(hueDeg, sat, value)`. */
    fun customFromHsv(hueDeg: Float, saturation: Float, value: Float): PaletteColor {
        val argb = hsvToArgb(hueDeg, saturation, value)
        val hex = formatHexRgb(argb)
        return PaletteColor(id = "custom_$hex", nameZh = "自调 $hex", argb = argb)
    }

    /** Extracts exact `(hueDeg, saturation, value)` in `[0..360]`, `[0..1]`, `[0..1]` from ARGB. */
    fun toHsv(argb: Int): Triple<Float, Float, Float> {
        val r = ((argb ushr 16) and 0xFF) / 255f
        val g = ((argb ushr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        val cMax = max(r, max(g, b))
        val cMin = min(r, min(g, b))
        val delta = cMax - cMin
        val hue = when {
            delta < 1e-4f -> 200f
            cMax == r -> 60f * (((g - b) / delta) % 6f)
            cMax == g -> 60f * (((b - r) / delta) + 2f)
            else -> 60f * (((r - g) / delta) + 4f)
        }.let { if (it < 0f) it + 360f else it }
        val sat = if (cMax < 1e-4f) 0f else delta / cMax
        return Triple(hue, sat.coerceIn(0f, 1f), cMax.coerceIn(0f, 1f))
    }

    /**
     * Builds a custom [PaletteColor] from continuous `hueDeg` in `[0..360]` and artistic `tone` in `[0..1]`:
     * - `tone = 0.0` -> deep shadow (`S = 0.92, V = 0.16`)
     * - `tone = 0.5` -> pure vivid pigment (`S = 1.00, V = 1.00`)
     * - `tone = 1.0` -> light pastel tint (`S = 0.14, V = 1.00`)
     */
    fun customFromHueAndTone(hueDeg: Float, tone: Float): PaletteColor {
        val h = ((hueDeg % 360f) + 360f) % 360f
        val t = tone.coerceIn(0f, 1f)
        val s: Float
        val v: Float
        if (t <= 0.5f) {
            val k = t / 0.5f
            s = 0.92f + 0.08f * k
            v = 0.16f + 0.84f * k
        } else {
            val k = (t - 0.5f) / 0.5f
            s = 1.0f - 0.86f * k
            v = 1.0f
        }
        val argb = hsvToArgb(h, s, v)
        val hex = formatHexRgb(argb)
        return PaletteColor(id = "custom_$hex", nameZh = "自定义 $hex", argb = argb)
    }

    /** Extracts approximate `(hueDeg, tone)` from an ARGB color to keep mixer sliders synchronized. */
    fun toHueAndTone(argb: Int): Pair<Float, Float> {
        val r = ((argb ushr 16) and 0xFF) / 255f
        val g = ((argb ushr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        val cMax = max(r, max(g, b))
        val cMin = min(r, min(g, b))
        val delta = cMax - cMin

        val hue = when {
            delta < 1e-4f -> 200f
            cMax == r -> 60f * (((g - b) / delta) % 6f)
            cMax == g -> 60f * (((b - r) / delta) + 2f)
            else -> 60f * (((r - g) / delta) + 4f)
        }.let { if (it < 0f) it + 360f else it }

        val sat = if (cMax < 1e-4f) 0f else delta / cMax
        val value = cMax
        val tone = if (value < 0.96f) {
            ((value - 0.16f) / 0.84f * 0.5f).coerceIn(0f, 0.5f)
        } else {
            (0.5f + ((1f - sat) / 0.86f) * 0.5f).coerceIn(0.5f, 1f)
        }
        return Pair(hue, tone)
    }

    fun hsvToArgb(hueDeg: Float, saturation: Float, value: Float): Int {
        val h = ((hueDeg % 360f) + 360f) % 360f
        val s = saturation.coerceIn(0f, 1f)
        val v = value.coerceIn(0f, 1f)
        val c = v * s
        val x = c * (1f - abs((h / 60f) % 2f - 1f))
        val m = v - c
        val (rp, gp, bp) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val r = ((rp + m) * 255f).roundToInt().coerceIn(0, 255)
        val g = ((gp + m) * 255f).roundToInt().coerceIn(0, 255)
        val b = ((bp + m) * 255f).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun formatHexRgb(argb: Int): String = String.format("#%06X", argb and 0xFFFFFF)

    val teamPresets: List<TeamColorPreset> = listOf(
        TeamColorPreset("cyber", "电光青 vs 品红", ELECTRIC_CYAN, NEON_MAGENTA),
        TeamColorPreset("solar", "明黄 vs 电光紫", CANARY_YELLOW, ULTRA_VIOLET),
        TeamColorPreset("arcade", "薄荷绿 vs 珊瑚橙", MINT_EMERALD, CORAL_ORANGE),
    )
}
