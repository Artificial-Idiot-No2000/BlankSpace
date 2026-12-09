package com.blankcanvas.spatial.core.paint

import com.blankcanvas.spatial.core.mesh.PaintColor
import com.blankcanvas.spatial.core.mesh.Vec3f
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
 */
enum class BrushSize(val labelZh: String, val labelEn: String, val radiusMeters: Float) {
    SMALL("小", "S", 0.16f),
    MEDIUM("中", "M", 0.30f),
    LARGE("大", "L", 0.50f),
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
    const val ELECTRIC_CYAN = 0xFF00D2FF.toInt()
    const val NEON_MAGENTA = 0xFFFF2E93.toInt()
    const val CANARY_YELLOW = 0xFFFFD600.toInt()
    const val CORAL_ORANGE = 0xFFFF5E3A.toInt()
    const val MINT_EMERALD = 0xFF00E5A3.toInt()
    const val ULTRA_VIOLET = 0xFF8A4FFF.toInt()
    const val COBALT_BLUE = 0xFF2B6BFF.toInt()
    const val CRIMSON_RED = 0xFFFF2A4B.toInt()
    const val ACID_LIME = 0xFFA6FF00.toInt()
    const val BLEACH_WHITE = 0xFFF7FAFF.toInt()

    val swatches: List<PaletteColor> = listOf(
        PaletteColor("cyan", "电光青", ELECTRIC_CYAN),
        PaletteColor("magenta", "霓虹品红", NEON_MAGENTA),
        PaletteColor("yellow", "明黄", CANARY_YELLOW),
        PaletteColor("orange", "珊瑚橙", CORAL_ORANGE),
        PaletteColor("mint", "薄荷绿", MINT_EMERALD),
        PaletteColor("violet", "电光紫", ULTRA_VIOLET),
        PaletteColor("cobalt", "钴蓝", COBALT_BLUE),
        PaletteColor("crimson", "绯红", CRIMSON_RED),
        PaletteColor("lime", "荧光青柠", ACID_LIME),
        PaletteColor("eraser", "漂白橡皮", BLEACH_WHITE, isEraser = true),
    )

    val teamPresets: List<TeamColorPreset> = listOf(
        TeamColorPreset("cyber", "电光青 vs 品红", ELECTRIC_CYAN, NEON_MAGENTA),
        TeamColorPreset("solar", "明黄 vs 电光紫", CANARY_YELLOW, ULTRA_VIOLET),
        TeamColorPreset("arcade", "薄荷绿 vs 珊瑚橙", MINT_EMERALD, CORAL_ORANGE),
    )
}
