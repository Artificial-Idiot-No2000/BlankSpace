package com.blankcanvas.spatial.core.mesh

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Unified 4-World Spatial Art Direction Engine built on BlankCanvas's single internal scanned scene
 * representation ([SpatialMeshChunkData]: positions, normals, [contourEdges], [vertexSemantics], [sourceGroupId]).
 *
 * Every world transforms the SAME scanned room with genuinely distinct:
 * - Semantic material color-blocking & spatial lighting models
 * - Procedural world-space surface light/pattern projection (window sunbeams, hull vertical lighting, wood tiles)
 * - Optional batched 3D architectural geometry overlays (3D LEGO studs, toy brick seams, Sci-Fi bulkhead seams)
 * - Dedicated 3D ambient atmosphere particles (drifting golden sun-dust, rising cyan holo-motes, pastel toy cubes)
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
    // Optional architectural panel/brick seam overlay (null = disabled)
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
        nameZh = "积木玩具",
        shortNameZh = "积木玩具",
        subtitleZh = "木质玩具小镇 · 红顶原木与云朵壁纸",
        previewAccentArgb = 0xFFD93838.toInt(),
        previewBgArgb = 0xFF5D84B0.toInt(),
        contourR = 0.20f,
        contourG = 0.12f,
        contourB = 0.07f,
        silhouetteR = 0.17f,
        silhouetteG = 0.10f,
        silhouetteB = 0.06f,
        accentGridSpacingMeters = 0.32f,
        accentGridR = 0.28f,
        accentGridG = 0.18f,
        accentGridB = 0.11f,
        accentGridAlpha = 0.36f,
        enableToyStuds = true,
    ),

    GOLDEN_AFTERNOON(
        id = "golden_afternoon",
        nameZh = "午后暖阳",
        shortNameZh = "午后暖阳",
        subtitleZh = "四点半窗格日光 · 紫蓝冷影浮尘",
        previewAccentArgb = 0xFFF59E0B.toInt(),
        previewBgArgb = 0xFFFFF4DC.toInt(),
        contourR = 0.29f,
        contourG = 0.20f,
        contourB = 0.15f,
        silhouetteR = 0.25f,
        silhouetteG = 0.17f,
        silhouetteB = 0.14f,
    ),

    SCIFI_DECK(
        id = "scifi_deck",
        nameZh = "星际科幻",
        shortNameZh = "星际科幻",
        subtitleZh = "航天钛银舱壁 · 装甲缝线全息舱",
        previewAccentArgb = 0xFF38BDF8.toInt(),
        previewBgArgb = 0xFF141E30.toInt(),
        contourR = 0.28f,
        contourG = 0.90f,
        contourB = 1.00f,
        silhouetteR = 0.16f,
        silhouetteG = 0.72f,
        silhouetteB = 0.98f,
        accentGridSpacingMeters = 0.85f,
        accentGridR = 0.20f,
        accentGridG = 0.84f,
        accentGridB = 1.00f,
        accentGridAlpha = 0.40f,
    );

    /**
     * Computes world-space stylized unpainted vertex RGB bytes `[0..255]` using full 3D position,
     * surface normal, semantic category, and discrete object group hash.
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
    ): Triple<Int, Int, Int> = when (this) {
        PURE_WHITE_INK -> shadePureWhiteInk(nx, ny, nz)
        TOY_BRICK -> shadeToyBrick(px, py, pz, nx, ny, nz, category, groupHash)
        GOLDEN_AFTERNOON -> shadeGoldenAfternoon(px, py, pz, nx, ny, nz, category)
        SCIFI_DECK -> shadeSciFiDeck(px, py, pz, nx, ny, nz, category, groupHash)
    }

    /** Returns a matching base RGB `[0..1]` for 3D LEGO studs placed on a surface of this category/group. */
    fun toyStudColorFor(category: SemanticCategory, groupHash: Int): Triple<Float, Float, Float> =
        pickToyMaterialColor(category, groupHash)

    private fun shadePureWhiteInk(nx: Float, ny: Float, nz: Float): Triple<Int, Int, Int> {
        val ndotl = (nx * 0.35f + ny * 0.85f + nz * 0.40f).coerceIn(-1f, 1f)
        val shade = 0.925f + ndotl * 0.075f
        return toRgbBytes(0.988f * shade, 0.994f * shade, 1.000f * shade)
    }

    /**
     * Handcrafted Wooden Toy Town shading inspired by "It Takes Two" (Rose's Playroom / Train Station):
     * - Walls: Storybook dusty sky-blue nursery wallpaper with soft painted puffy cream clouds
     * - Floor: Tactile woven meadow-green toy playmat carpet + miniature grey-cream toy road band
     * - Furniture: Warm hand-carved honey-oak / walnut wooden toy houses with iconic painted
     *   crimson-red toy station roof caps on upward-facing tops & subtle horizontal wood grain!
     * - Lighting: Warm golden playroom desk-lamp key light + rich cozy miniature-diorama shadows
     */
    private fun shadeToyBrick(
        px: Float,
        py: Float,
        pz: Float,
        nx: Float,
        ny: Float,
        nz: Float,
        category: SemanticCategory,
        groupHash: Int,
    ): Triple<Int, Int, Int> {
        val h = groupHash and 0x7FFFFFFF

        val (baseR, baseG, baseB) = when (category) {
            SemanticCategory.WALL -> {
                // Deep storybook dusty-blue nursery wallpaper (It Takes Two Rose's Playroom) with warm cloud puffs
                val skyR = 0.25f; val skyG = 0.41f; val skyB = 0.62f
                val cloudWave = (0.5f + 0.5f * cos(px * 2.1f + pz * 1.9f)) *
                    (0.5f + 0.5f * sin(py * 2.4f - 0.6f))
                val cloudMask = smoothStep(0.56f, 0.82f, cloudWave) *
                    smoothStep(0.70f, 1.35f, py)
                val panelSeam = if (abs((px + pz) % 0.85f) < 0.03f) 0.92f else 1.0f
                Triple(
                    (skyR + (0.78f - skyR) * cloudMask * 0.68f) * panelSeam,
                    (skyG + (0.82f - skyG) * cloudMask * 0.68f) * panelSeam,
                    (skyB + (0.87f - skyB) * cloudMask * 0.68f) * panelSeam,
                )
            }
            SemanticCategory.CEILING -> {
                // Cozy warm nursery ceiling timber & soft cream plaster
                val beam = 0.90f + 0.10f * cos(px * 4.0f)
                Triple(0.74f * beam, 0.65f * beam, 0.53f * beam)
            }
            SemanticCategory.FLOOR -> {
                // Rich velvety woven meadow-green toy playmat carpet + miniature grey-cream toy road ribbon
                val roadCurve = sin(pz * 0.95f) * 0.55f
                val distToRoad = abs(px - roadCurve)
                val isRoad = distToRoad < 0.34f
                val weave = if (((floor(px / 0.14f).toInt() + floor(pz / 0.14f).toInt()) and 1) == 0) 1.06f else 0.91f
                if (isRoad) {
                    val isDash = distToRoad < 0.045f && ((floor(pz / 0.24f).toInt() and 1) == 0)
                    if (isDash) Triple(0.90f, 0.87f, 0.78f) else Triple(0.36f * weave, 0.35f * weave, 0.39f * weave)
                } else {
                    Triple(0.18f * weave, 0.39f * weave, 0.19f * weave)
                }
            }
            else -> {
                // Handcrafted wooden toy buildings & blocks:
                // Horizontal upward-facing tops wear iconic painted Train-Station Crimson Red / Mustard roof caps!
                val isRoofTop = ny > 0.72f && py > 0.32f
                val woodGrain = 0.91f + 0.09f * sin(py * 26f + px * 5f + pz * 5f)
                if (isRoofTop) {
                    when (h % 4) {
                        0, 1, 2 -> Triple(0.76f, 0.12f, 0.11f) // Iconic Train-Station Painted Crimson Red Roof
                        else -> Triple(0.84f, 0.61f, 0.16f)    // Warm Painted Toy Mustard-Gold Roof
                    }
                } else {
                    when (h % 5) {
                        0, 1 -> Triple(0.72f * woodGrain, 0.45f * woodGrain, 0.22f * woodGrain) // Honey-Caramel Wooden House Wall
                        2 -> Triple(0.58f * woodGrain, 0.34f * woodGrain, 0.17f * woodGrain)    // Deep Walnut Toy Timber
                        3 -> Triple(0.80f * woodGrain, 0.63f * woodGrain, 0.40f * woodGrain)    // Warm Natural Beech Toy Block
                        else -> Triple(0.72f * woodGrain, 0.16f * woodGrain, 0.14f * woodGrain) // Painted Toy Red Accent Block
                    }
                }
            }
        }

        // Cozy golden playroom desk-lamp key light + rich warm-umber miniature-diorama ambient shadows
        val lampDot = (nx * 0.45f + ny * 0.76f + nz * -0.46f)
        val key = ((lampDot + 0.42f) / 1.42f).coerceIn(0f, 1f)
        val warmLightR = 0.46f + key * 0.64f
        val warmLightG = 0.41f + key * 0.56f
        val warmLightB = 0.40f + key * 0.40f
        val lacquer = lampDot.coerceAtLeast(0f).pow(8f) * 0.11f

        val r = (baseR * warmLightR + lacquer * 1.00f).coerceIn(0f, 1f)
        val g = (baseG * warmLightG + lacquer * 0.90f).coerceIn(0f, 1f)
        val b = (baseB * warmLightB + lacquer * 0.72f).coerceIn(0f, 1f)
        return toRgbBytes(r, g, b)
    }

    /**
     * Golden Afternoon (4:30 PM Ghibli / Makoto Shinkai) shading:
     * - Warm directional golden sunlight vs dreamy cool lavender-periwinkle sky shadow bounce
     * - Projected diagonal sunlit window-pane light dapples across floors, beds, and walls!
     */
    private fun shadeGoldenAfternoon(
        px: Float,
        py: Float,
        pz: Float,
        nx: Float,
        ny: Float,
        nz: Float,
        category: SemanticCategory,
    ): Triple<Int, Int, Int> {
        // 4:30 PM Golden Hour Sun streaming diagonally across the room
        val sunX = 0.66f; val sunY = 0.50f; val sunZ = -0.56f
        val ndotsun = (nx * sunX + ny * sunY + nz * sunZ)
        val sunFactor = ((ndotsun + 0.30f) / 1.30f).coerceIn(0f, 1f)

        // Crisp Makoto Shinkai / Ghibli diagonal sunlit window-pane light bands across walls, bench & floor
        val beamU = px * 0.72f + pz * 0.69f - py * 0.55f
        val beamV = py * 0.85f + (px * 0.35f - pz * 0.40f) * 0.50f
        val stripeWave = 0.5f + 0.5f * cos(beamU * (2.0 * PI / 0.68).toFloat())
        val mullionWave = 0.5f + 0.5f * cos(beamV * (2.0 * PI / 1.05).toFloat())
        val windowPatch = smoothStep(0.42f, 0.72f, stripeWave) * smoothStep(0.18f, 0.46f, mullionWave)
        val directSunBeam = (sunFactor * 0.42f + windowPatch * (0.35f + sunFactor * 0.65f)).coerceIn(0f, 1f)

        // Rich warm-home semantic base albedo (sun-baked plaster, terracotta-oak floor, warm linen)
        val (albedoR, albedoG, albedoB) = when (category) {
            SemanticCategory.FLOOR -> Triple(0.88f, 0.68f, 0.46f) // Sun-warmed honey-terracotta wood
            SemanticCategory.CEILING -> Triple(0.95f, 0.89f, 0.78f) // Warm golden-bounced ceiling
            SemanticCategory.WALL -> Triple(0.96f, 0.88f, 0.74f) // Sunlit Mediterranean cream wall
            else -> Triple(0.95f, 0.83f, 0.67f) // Warm apricot-linen furniture
        }

        // Dramatic Ghibli warm-vs-cool contrast: dreamy lavender-periwinkle sky shadow vs honey-amber sunlight
        val shadowR = 0.60f; val shadowG = 0.64f; val shadowB = 0.82f
        val litR = 1.08f; val litG = 0.91f; val litB = 0.64f

        val lightR = shadowR + (litR - shadowR) * directSunBeam
        val lightG = shadowG + (litG - shadowG) * directSunBeam
        val lightB = shadowB + (litB - shadowB) * directSunBeam

        // Radiant golden-hour bloom inside bright diagonal window-beam pools
        val bloom = windowPatch * (0.20f + sunFactor * 0.14f)
        val r = (albedoR * lightR + bloom * 1.00f).coerceIn(0f, 1f)
        val g = (albedoG * lightG + bloom * 0.78f).coerceIn(0f, 1f)
        val b = (albedoB * lightB + bloom * 0.30f).coerceIn(0f, 1f)
        return toRgbBytes(r, g, b)
    }

    /**
     * Sci-Fi Aerospace Observation Deck shading:
     * - Multi-zone titanium-ceramic hull architecture (gunmetal armored deck, satin titanium walls
     *   with cool overhead cabin strip-light gradient, bright skylight ceiling, brushed silver-cyan furniture)
     * - Crisp metallic top-light & Fresnel-style specular rim so furniture reads as machined hardware!
     */
    private fun shadeSciFiDeck(
        px: Float,
        py: Float,
        pz: Float,
        nx: Float,
        ny: Float,
        nz: Float,
        category: SemanticCategory,
        groupHash: Int,
    ): Triple<Int, Int, Int> {
        val heightFactor = ((py - 0.15f) / 2.6f).coerceIn(0f, 1f)
        val topLight = (nx * 0.22f + ny * 0.90f + nz * 0.36f).coerceIn(-1f, 1f)
        val metalSpec = topLight.coerceAtLeast(0f).pow(4f) * 0.26f
        val rimGlow = (1f - abs(ny)).pow(2f) * 0.10f

        val (baseR, baseG, baseB) = when (category) {
            SemanticCategory.FLOOR -> {
                // Armored gunmetal titanium deck with subtle recessed deck bay tiles
                val bay = ((floor(px / 0.85f).toInt() + floor(pz / 0.85f).toInt()) and 1)
                if (bay == 0) Triple(0.09f, 0.13f, 0.21f) else Triple(0.115f, 0.165f, 0.255f)
            }
            SemanticCategory.CEILING -> {
                // Luminous frosted aerospace skylight ceiling panels
                val panel = 0.86f + 0.14f * cos(px * 3.2f) * cos(pz * 3.2f)
                Triple(0.36f * panel, 0.50f * panel, 0.66f * panel)
            }
            SemanticCategory.WALL -> {
                // Satin ceramic-titanium bulkhead brightening gently toward ceiling light-strips
                val strip = 0.72f + heightFactor * 0.42f
                Triple(0.15f * strip, 0.21f * strip, 0.31f * strip)
            }
            else -> {
                // Machined brushed aerospace alloy furniture modules (distinct silver-slate & cool indigo accents)
                if ((groupHash and 1) == 0) {
                    Triple(0.46f, 0.56f, 0.69f) // Brushed satin titanium-silver
                } else {
                    Triple(0.28f, 0.42f, 0.58f) // Anodized aerospace slate-blue
                }
            }
        }

        val diffuse = 0.76f + topLight * 0.24f
        val r = (baseR * diffuse + metalSpec * 0.65f + rimGlow * 0.12f).coerceIn(0f, 1f)
        val g = (baseG * diffuse + metalSpec * 0.94f + rimGlow * 0.78f).coerceIn(0f, 1f)
        val b = (baseB * diffuse + metalSpec * 1.00f + rimGlow * 1.00f).coerceIn(0f, 1f)
        return toRgbBytes(r, g, b)
    }

    companion object {
        /**
         * Dedicated Holo-LiDAR Architectural Scan specification used during active room scanning:
         * - Crystalline translucent sapphire-cyan glass veil (34% opacity) contrasts unmistakably
         *   against warm real-world passthrough while keeping furniture & obstacles crystal clear.
         * - Luminous electric-cyan architectural contours + 0.5m orthogonal architectural laser grid.
         */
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

        // Iconic "It Takes Two" Train-Station handcrafted painted wooden toy peg/dowel colors
        private val TOY_FURNITURE_PALETTE = arrayOf(
            Triple(0.84f, 0.20f, 0.18f), // Painted Train-Station Crimson Red
            Triple(0.84f, 0.58f, 0.33f), // Hand-Carved Honey Beech Wood
            Triple(0.88f, 0.68f, 0.22f), // Classic Painted Toy Mustard Yellow
            Triple(0.72f, 0.45f, 0.25f), // Warm Walnut Wood Dowel
            Triple(0.32f, 0.56f, 0.34f), // Toy Meadow Pine Green
            Triple(0.90f, 0.80f, 0.62f), // Painted Cream Toy Trim
        )

        fun pickToyMaterialColor(category: SemanticCategory, groupHash: Int): Triple<Float, Float, Float> =
            when (category) {
                SemanticCategory.WALL -> Triple(0.39f, 0.55f, 0.74f)    // Storybook sky-blue nursery wall
                SemanticCategory.CEILING -> Triple(0.86f, 0.79f, 0.69f) // Warm nursery wood ceiling
                SemanticCategory.FLOOR -> Triple(0.30f, 0.53f, 0.29f)   // Woven meadow playmat green
                SemanticCategory.TABLE -> Triple(0.82f, 0.20f, 0.18f)   // Crimson roof wood top
                SemanticCategory.SOFA -> Triple(0.84f, 0.58f, 0.33f)    // Honey-beech wooden bench
                SemanticCategory.CHAIR -> Triple(0.88f, 0.68f, 0.22f)   // Mustard wooden chair
                SemanticCategory.CABINET -> Triple(0.72f, 0.45f, 0.25f) // Warm walnut wood cabinet
                SemanticCategory.LAMP -> Triple(0.86f, 0.24f, 0.20f)    // Painted red station lamp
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
