package com.blankcanvas.spatial.core.mesh

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow

/**
 * Unified Spatial Art Direction Engine built on BlankCanvas's single internal scanned scene
 * representation ([SpatialMeshChunkData]: positions, normals, [contourEdges], [vertexSemantics], [sourceGroupId]).
 *
 * Paired with [ProceduralStyleTextures] (dedicated tiled textures and high-resolution murals per [SurfaceZone]:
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
    val usesPbr: Boolean = false,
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
        usesPbr = false,
    ),

    TOY_BRICK(
        id = "toy_brick",
        nameZh = "木玩小镇",
        shortNameZh = "木玩小镇",
        subtitleZh = "双人成行风格 · 8区质感与真实PBR光照",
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
        usesPbr = true,
    ),

    GOLDEN_AFTERNOON(
        id = "golden_afternoon",
        nameZh = "午后暖阳",
        shortNameZh = "午后暖阳",
        subtitleZh = "四点半窗格日光 · 水彩灰泥与蜂蜜橡木",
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
        usesPbr = false,
    ),

    SCIFI_DECK(
        id = "scifi_deck",
        nameZh = "星际科幻",
        shortNameZh = "星际科幻",
        subtitleZh = "航天钛银舱壁 · 真实PBR金属高光甲板",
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
        usesPbr = true,
    ),
    TIDAL_BAY("tidal_bay", "潮汐蓝湾", "潮汐蓝湾", "水光流纹与珊瑚色陶瓷",
        0xFFF59471.toInt(), 0xFF17728B.toInt(), .08f,.28f,.35f,.04f,.21f,.26f,.51f,.89f),
    MIST_BAMBOO("mist_bamboo", "雾隐竹林", "雾隐竹林", "青竹剪影与浅色编织亚麻",
        0xFFD98A52.toInt(), 0xFF638D7D.toInt(), .17f,.26f,.21f,.12f,.23f,.17f,.44f,.93f),
    STAR_ATLAS("star_atlas", "星夜图鉴", "星夜图鉴", "金色天球刻度与靛蓝星幕",
        0xFFF3CC8C.toInt(), 0xFF24284B.toInt(), .56f,.50f,.75f,.49f,.37f,.58f,.49f,.82f);

    val hasMobile: Boolean get() = this == TIDAL_BAY || this == MIST_BAMBOO || this == STAR_ATLAS

    /**
     * Computes lighting & subtle tint multiplier RGB bytes `[0..255]` multiplied against the zone's
     * procedural texture (`FinalRGB = TextureRGB * VertexRGB`).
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
        TIDAL_BAY, MIST_BAMBOO, STAR_ATLAS -> {
            if (category == SemanticCategory.WALL || category == SemanticCategory.CEILING) {
                shadePureWhiteInk(nx,ny,nz)
            } else {
                // Diffuse sky and a cool bounce from below. Never applied to painted vertices.
                val key = (-.49f*nx + .76f*ny + .41f*nz).coerceIn(-1f,1f)
                val upper = (py/.7f).coerceIn(0f,1f)
                val light = (.735f + .20f*key + .10f*upper).coerceIn(.47f,1f)
                val bounce = (1f-light)*.15f
                toRgbBytes(light,light + bounce*.25f,light+bounce)
            }
        }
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
     * "It Takes Two" Wooden Toy Town vertex tint multiplier (paired with 8 dedicated 512x512 zone
     * textures + real PICO [PhysicallyBasedMaterial] 2-point studio directional lights):
     * - Keeps vertex multipliers bright and neutral (`0.93..1.00`) so real PBR directional lights
     *   and specular highlights sculpt the room cleanly without double-darkening or muddying the
     *   8 distinct architectural textures (cloud wallpaper, woven green carpet, crimson roof
     *   shingles, hand-carved oak, gingham fabric, glazed ceramic/brass, stitched felt foliage).
     */
    private fun shadeToyTownLit(
        nx: Float,
        ny: Float,
        nz: Float,
        category: SemanticCategory,
        groupHash: Int,
        isLargeFlatTop: Boolean,
    ): Triple<Int, Int, Int> {
        val softFill = (nx * 0.22f + ny * 0.65f + nz * 0.32f).coerceIn(-1f, 1f)
        val ao = 0.96f + softFill * 0.04f
        if (category == SemanticCategory.WALL ||
            category == SemanticCategory.FLOOR ||
            category == SemanticCategory.CEILING ||
            isLargeFlatTop
        ) {
            return toRgbBytes(ao, ao * 0.99f, ao * 0.97f)
        }
        val h = groupHash and 0x7FFFFFFF
        val (wr, wg, wb) = when (h % 3) {
            0 -> Triple(1.00f, 0.98f, 0.95f)
            1 -> Triple(0.95f, 0.91f, 0.87f)
            else -> Triple(0.99f, 0.99f, 0.97f)
        }
        return toRgbBytes(wr * ao, wg * ao, wb * ao)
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
     * Sci-Fi Aerospace Observation Deck vertex tint multiplier (paired with 8 dedicated 512x512
     * aerospace textures + real PICO [PhysicallyBasedMaterial] metallic reflections & 2-point
     * starlight/cyan directional lights): stays bright and neutral (`0.92..1.00`) to avoid
     * double-darkening with PBR lighting.
     */
    private fun shadeSciFiDeckLit(
        py: Float,
        nx: Float,
        ny: Float,
        nz: Float,
        category: SemanticCategory,
    ): Triple<Int, Int, Int> {
        val heightFactor = ((py - 0.15f) / 2.6f).coerceIn(0f, 1f)
        val softFill = (nx * 0.20f + ny * 0.75f + nz * 0.30f).coerceIn(-1f, 1f)
        val base = when (category) {
            SemanticCategory.CEILING -> 0.99f
            SemanticCategory.WALL -> 0.92f + heightFactor * 0.08f
            else -> 0.94f + softFill * 0.06f
        }
        return toRgbBytes(
            (base * 0.96f).coerceIn(0f, 1f),
            (base * 0.99f).coerceIn(0f, 1f),
            base.coerceIn(0f, 1f),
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
                SemanticCategory.WALL, SemanticCategory.WINDOW, SemanticCategory.OPENING, SemanticCategory.COLUMN,
            SemanticCategory.WALL_ART, SemanticCategory.BEAM -> Triple(0.42f, 0.56f, 0.71f)
                SemanticCategory.CEILING -> Triple(0.90f, 0.84f, 0.74f)
                SemanticCategory.FLOOR, SemanticCategory.STAIRWAY -> Triple(0.28f, 0.47f, 0.27f)
                SemanticCategory.TABLE -> Triple(0.82f, 0.20f, 0.18f)
                SemanticCategory.SOFA -> Triple(0.84f, 0.58f, 0.33f)
                SemanticCategory.BED -> Triple(0.66f, 0.72f, 0.84f)
                SemanticCategory.CHAIR -> Triple(0.88f, 0.68f, 0.22f)
                SemanticCategory.CABINET, SemanticCategory.DOOR -> Triple(0.72f, 0.45f, 0.25f)
            SemanticCategory.CURTAIN -> Triple(0.46f, 0.65f, 0.84f)
            SemanticCategory.PLANT -> Triple(0.90f, 0.78f, 0.57f)
            SemanticCategory.SCREEN, SemanticCategory.REFRIGERATOR, SemanticCategory.WASHING_MACHINE,
            SemanticCategory.AIR_CONDITIONER -> Triple(0.60f, 0.71f, 0.77f)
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
