package com.blankcanvas.spatial.core.mesh

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow

/**
 * Unified 4-World Spatial Art Direction Engine built on BlankCanvas's single internal scanned scene
 * representation ([SpatialMeshChunkData]: positions, normals, [contourEdges], [vertexSemantics], [sourceGroupId]).
 *
 * Paired with [ProceduralStyleTextures] (dedicated seamless 512x512 textures per [SurfaceZone]:
 * WALL / FLOOR / CEILING / FURNITURE), `shadeUnpaintedVertex` outputs clean lighting & tint
 * multipliers (`FinalRGB = TextureRGB * VertexRGB`) so every world has genuine tactile craft at 60 FPS!
 */
enum class WorldVisualStyle(
    val id: String,
    val nameZh: String,
    val shortNameZh: String,
    val subtitleZh: String,
    val previewAccentArgb: Int,
    val previewBgArgb: Int,
    // Crisp architectural contour line RGB [0..1]
    val contourR: Float,
    val contourG: Float,
    val contourB: Float,
    // 360° curved-surface inverted-hull silhouette RGB [0..1]
    val silhouetteR: Float,
    val silhouetteG: Float,
    val silhouetteB: Float,
    // UV tiling scale per meter for wall/floor vs furniture textures
    val roomUvScale: Float = 0.72f,
    val furnitureUvScale: Float = 1.25f,
    val accentGridSpacingMeters: Float = 0f,
    val accentGridR: Float = 0f,
    val accentGridG: Float = 0f,
    val accentGridB: Float = 0f,
    val accentGridAlpha: Float = 0f,
    val enableToyStuds: Boolean = false,
) {
    PURE_WHITE_INK(
        id = "pure_white_ink",
        nameZh = "纯白墨线",
        shortNameZh = "纯白墨线",
        subtitleZh = "美术馆纯白石膏 · 锐利墨线",
        previewAccentArgb = 0xFF00D2FF.toInt(),
        previewBgArgb = 0xFFF8FAFC.toInt(),
        contourR = 0.06f,
        contourG = 0.08f,
        contourB = 0.12f,
        silhouetteR = 0.05f,
        silhouetteG = 0.07f,
        silhouetteB = 0.11f,
    ),

    TOY_BRICK(
        id = "toy_brick",
        nameZh = "木玩小镇",
        shortNameZh = "木玩小镇",
        subtitleZh = "双人成行风格 · 云朵壁纸与红顶木屋",
        previewAccentArgb = 0xFFE0423F.toInt(),
        previewBgArgb = 0xFF6B8FB5.toInt(),
        contourR = 0.24f,
        contourG = 0.15f,
        contourB = 0.09f,
        silhouetteR = 0.20f,
        silhouetteG = 0.12f,
        silhouetteB = 0.07f,
        roomUvScale = 0.58f,
        furnitureUvScale = 1.35f,
    ),

    GOLDEN_AFTERNOON(
        id = "golden_afternoon",
        nameZh = "午后暖阳",
        shortNameZh = "午后暖阳",
        subtitleZh = "四点半窗格日光 · 紫蓝冷影浮尘",
        previewAccentArgb = 0xFFF59E0B.toInt(),
        previewBgArgb = 0xFFFFF4DC.toInt(),
        contourR = 0.30f,
        contourG = 0.21f,
        contourB = 0.16f,
        silhouetteR = 0.26f,
        silhouetteG = 0.18f,
        silhouetteB = 0.14f,
        roomUvScale = 0.70f,
        furnitureUvScale = 1.20f,
    ),

    SCIFI_DECK(
        id = "scifi_deck",
        nameZh = "星际科幻",
        shortNameZh = "星际科幻",
        subtitleZh = "航天钛银舱壁 · 铆钉甲板全息舱",
        previewAccentArgb = 0xFF38BDF8.toInt(),
        previewBgArgb = 0xFF1F2E44.toInt(),
        contourR = 0.28f,
        contourG = 0.90f,
        contourB = 1.00f,
        silhouetteR = 0.16f,
        silhouetteG = 0.72f,
        silhouetteB = 0.98f,
        roomUvScale = 0.65f,
        furnitureUvScale = 1.15f,
    );

    /**
     * Computes lighting & subtle tint multiplier RGB bytes `[0..255]` multiplied against the zone's
     * seamless 512x512 procedural texture (`FinalRGB = TextureRGB * VertexRGB`).
     *
     * [isLargeFlatTop] is true ONLY on genuine large horizontal furniture tops (beds, tabletops,
     * cabinets, benches — NEVER on small plant leaves or curved vases!).
     */
    fun shadeUnpaintedVertex(
        px: Float,
        py: Float,
        pz: Float,
        nx: Float,
        ny: Float,
        nz: Float,
        category: SemanticCategory,
        groupHash: Int = 0,
        isLargeFlatTop: Boolean = false,
    ): Triple<Int, Int, Int> = when (this) {
        PURE_WHITE_INK -> shadePureWhiteInk(nx, ny, nz)
        TOY_BRICK -> shadeToyTownLit(nx, ny, nz, category, groupHash, isLargeFlatTop)
        GOLDEN_AFTERNOON -> shadeGoldenAfternoonLit(px, py, pz, nx, ny, nz, category)
        SCIFI_DECK -> shadeSciFiDeckLit(py, nx, ny, nz, category)
    }

    /** Returns a matching base RGB `[0..1]` for tests / accent previews. */
    fun toyStudColorFor(category: SemanticCategory, groupHash: Int): Triple<Float, Float, Float> =
        pickToyMaterialColor(category, groupHash)

    private fun shadePureWhiteInk(nx: Float, ny: Float, nz: Float): Triple<Int, Int, Int> {
        val ndotl = (nx * 0.35f + ny * 0.85f + nz * 0.40f).coerceIn(-1f, 1f)
        val shade = 0.925f + ndotl * 0.075f
        return toRgbBytes(0.988f * shade, 0.994f * shade, 1.000f * shade)
    }

    /**
     * "It Takes Two" Rose's Playroom / Train Station warm desk-lamp lighting multiplier:
     * - Walls/Floor/Ceiling stay bright & warmly lit (`0.84..1.00`) so the 512x512 hand-painted
     *   cloud wallpaper, woven green felt carpet, and nursery timber ceiling shine warmly with
     *   ZERO eerie dark/blue Backrooms shadows!
     * - Large flat furniture tops (`isLargeFlatTop = true`) receive the iconic Train-Station
     *   Painted Crimson-Red wood glaze (`(1.00, 0.30, 0.25)`) letting wood grain peek through;
     *   vertical wooden furniture sides & organic objects stay warm hand-carved honey/walnut oak!
     */
    private fun shadeToyTownLit(
        nx: Float,
        ny: Float,
        nz: Float,
        category: SemanticCategory,
        groupHash: Int,
        isLargeFlatTop: Boolean,
    ): Triple<Int, Int, Int> {
        // Gentle, inviting nursery desk-lamp illumination (never dark or eerie!)
        val lamp = (nx * 0.32f + ny * 0.78f + nz * 0.42f).coerceIn(-1f, 1f)
        val lightR = 0.86f + lamp * 0.14f
        val lightG = 0.84f + lamp * 0.14f
        val lightB = 0.80f + lamp * 0.13f

        return when (category) {
            SemanticCategory.WALL,
            SemanticCategory.FLOOR,
            SemanticCategory.CEILING -> {
                // Keep textures bright, crisp, and warmly lit with zero harsh shadow bands
                toRgbBytes(lightR, lightG, lightB)
            }
            else -> {
                val h = groupHash and 0x7FFFFFFF
                if (isLargeFlatTop) {
                    // Iconic It Takes Two Train-Station painted crimson-red or mustard wooden roof cap!
                    val (tr, tg, tb) = if ((h % 3) != 2) {
                        Triple(0.98f, 0.28f, 0.24f) // Painted Crimson-Red Wood Glaze
                    } else {
                        Triple(1.00f, 0.82f, 0.34f) // Painted Warm Mustard-Yellow Wood Glaze
                    }
                    toRgbBytes(tr * lightR, tg * lightG, tb * lightB)
                } else {
                    // Natural carved wood warmth variation across furniture pieces (honey / walnut / warm birch)
                    val (wr, wg, wb) = when (h % 3) {
                        0 -> Triple(1.00f, 0.96f, 0.90f) // Honey Oak Wood
                        1 -> Triple(0.90f, 0.82f, 0.72f) // Warm Walnut Wood
                        else -> Triple(1.00f, 0.98f, 0.94f) // Light Birch Toy Wood
                    }
                    toRgbBytes(wr * lightR, wg * lightG, wb * lightB)
                }
            }
        }
    }

    /**
     * Golden Afternoon (4:30 PM Ghibli / Makoto Shinkai) directional sunbeam lighting multiplier
     * applied over sunlit lime plaster, honey-oak wood floor, and warm woven linen textures!
     */
    private fun shadeGoldenAfternoonLit(
        px: Float,
        py: Float,
        pz: Float,
        nx: Float,
        ny: Float,
        nz: Float,
        category: SemanticCategory,
    ): Triple<Int, Int, Int> {
        val sunX = 0.66f; val sunY = 0.50f; val sunZ = -0.56f
        val ndotsun = (nx * sunX + ny * sunY + nz * sunZ)
        val sunFactor = ((ndotsun + 0.35f) / 1.35f).coerceIn(0f, 1f)

        // Projected diagonal sunlit window-pane light bands across walls, bench & floor
        val beamU = px * 0.72f + pz * 0.69f - py * 0.55f
        val beamV = py * 0.85f + (px * 0.35f - pz * 0.40f) * 0.50f
        val stripeWave = 0.5f + 0.5f * cos(beamU * (2.0 * PI / 0.68).toFloat())
        val mullionWave = 0.5f + 0.5f * cos(beamV * (2.0 * PI / 1.05).toFloat())
        val windowPatch = smoothStep(0.42f, 0.72f, stripeWave) * smoothStep(0.18f, 0.46f, mullionWave)
        val directSunBeam = (sunFactor * 0.45f + windowPatch * (0.35f + sunFactor * 0.65f)).coerceIn(0f, 1f)

        // Dreamy lavender-periwinkle sky shadow vs radiant 4:30 PM honey-amber sunlight
        val shadowR = 0.72f; val shadowG = 0.75f; val shadowB = 0.89f
        val litR = 1.00f; val litG = 0.92f; val litB = 0.72f

        val r = (shadowR + (litR - shadowR) * directSunBeam + windowPatch * 0.08f).coerceIn(0f, 1f)
        val g = (shadowG + (litG - shadowG) * directSunBeam + windowPatch * 0.06f).coerceIn(0f, 1f)
        val b = (shadowB + (litB - shadowB) * directSunBeam).coerceIn(0f, 1f)
        return toRgbBytes(r, g, b)
    }

    /**
     * Sci-Fi Aerospace Observation Deck cabin lighting multiplier applied over machined titanium
     * bulkhead, armored gunmetal deck, skylight ceiling, and brushed titanium module textures!
     */
    private fun shadeSciFiDeckLit(
        py: Float,
        nx: Float,
        ny: Float,
        nz: Float,
        category: SemanticCategory,
    ): Triple<Int, Int, Int> {
        val heightFactor = ((py - 0.15f) / 2.6f).coerceIn(0f, 1f)
        val topLight = (nx * 0.22f + ny * 0.88f + nz * 0.36f).coerceIn(-1f, 1f)
        val base = when (category) {
            SemanticCategory.CEILING -> 0.94f
            SemanticCategory.WALL -> 0.78f + heightFactor * 0.22f
            else -> 0.82f + topLight * 0.18f
        }
        val rim = (1f - abs(ny)).pow(2f) * 0.08f
        return toRgbBytes(
            (base * 0.94f).coerceIn(0f, 1f),
            (base * 0.98f + rim * 0.6f).coerceIn(0f, 1f),
            (base * 1.00f + rim).coerceIn(0f, 1f),
        )
    }

    companion object {
        const val SCAN_VEIL_ALPHA = 0.34f
        const val SCAN_VEIL_R = 0.14f
        const val SCAN_VEIL_G = 0.72f
        const val SCAN_VEIL_B = 0.98f
        const val SCAN_CONTOUR_R = 0.12f
        const val SCAN_CONTOUR_G = 0.98f
        const val SCAN_CONTOUR_B = 1.00f
        const val SCAN_GRID_R = 0.05f
        const val SCAN_GRID_G = 0.92f
        const val SCAN_GRID_B = 1.00f
        const val SCAN_GRID_ALPHA = 0.72f

        private val TOY_FURNITURE_PALETTE = arrayOf(
            Triple(0.84f, 0.20f, 0.18f),
            Triple(0.84f, 0.58f, 0.33f),
            Triple(0.88f, 0.68f, 0.22f),
            Triple(0.72f, 0.45f, 0.25f),
            Triple(0.32f, 0.56f, 0.34f),
            Triple(0.90f, 0.80f, 0.62f),
        )

        fun pickToyMaterialColor(category: SemanticCategory, groupHash: Int): Triple<Float, Float, Float> =
            when (category) {
                SemanticCategory.WALL -> Triple(0.42f, 0.56f, 0.71f)
                SemanticCategory.CEILING -> Triple(0.90f, 0.84f, 0.74f)
                SemanticCategory.FLOOR -> Triple(0.28f, 0.47f, 0.27f)
                SemanticCategory.TABLE -> Triple(0.82f, 0.20f, 0.18f)
                SemanticCategory.SOFA -> Triple(0.84f, 0.58f, 0.33f)
                SemanticCategory.CHAIR -> Triple(0.88f, 0.68f, 0.22f)
                SemanticCategory.CABINET -> Triple(0.72f, 0.45f, 0.25f)
                SemanticCategory.LAMP -> Triple(0.86f, 0.24f, 0.20f)
                else -> TOY_FURNITURE_PALETTE[(groupHash and 0x7FFFFFFF) % TOY_FURNITURE_PALETTE.size]
            }

        private fun smoothStep(edge0: Float, edge1: Float, x: Float): Float {
            val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
            return t * t * (3f - 2f * t)
        }

        private fun toRgbBytes(r: Float, g: Float, b: Float): Triple<Int, Int, Int> = Triple(
            (r * 255f).toInt().coerceIn(0, 255),
            (g * 255f).toInt().coerceIn(0, 255),
            (b * 255f).toInt().coerceIn(0, 255),
        )

        fun fromId(id: String?): WorldVisualStyle =
            entries.firstOrNull { it.id == id } ?: PURE_WHITE_INK
    }
}
