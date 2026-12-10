package com.blankcanvas.spatial.core.mesh

/**
 * Unified Style Descriptor built on top of BlankCanvas's single internal scanned scene
 * representation ([SpatialMeshChunkData]: positions, normals, extracted [contourEdges],
 * [vertexSemantics], and [sourceGroupId]).
 *
 * Every visual style — and the dedicated Holographic Scan Veil mode — consumes the EXACT SAME
 * unified geometry and contour edges, guaranteeing that high quality during scanning translates
 * 1:1 into every target creative style without re-scanning or re-meshing.
 */
enum class WorldVisualStyle(
    val id: String,
    val nameZh: String,
    val shortNameZh: String,
    val subtitleZh: String,
    val previewAccentArgb: Int,
    val previewBgArgb: Int,
    // Base unpainted surface RGB [0..1]
    val surfaceR: Float,
    val surfaceG: Float,
    val surfaceB: Float,
    // Directional plaster/sculptural shading base & contrast amplitude
    val shadeBase: Float,
    val shadeContrast: Float,
    // Crisp architectural contour line RGB [0..1]
    val contourR: Float,
    val contourG: Float,
    val contourB: Float,
    // 360° curved-surface inverted-hull silhouette RGB [0..1]
    val silhouetteR: Float,
    val silhouetteG: Float,
    val silhouetteB: Float,
    // Optional subtle semantic tint modulation on unpainted surfaces (e.g. floor slightly darker)
    val floorDarkenFactor: Float = 1.0f,
    val ceilingLightenFactor: Float = 1.0f,
) {
    PURE_WHITE_INK(
        id = "pure_white_ink",
        nameZh = "纯白墨线",
        shortNameZh = "纯白墨线",
        subtitleZh = "经典画室白模 · 锐利墨线",
        previewAccentArgb = 0xFF0F172A.toInt(),
        previewBgArgb = 0xFFF8FAFC.toInt(),
        surfaceR = 0.988f,
        surfaceG = 0.994f,
        surfaceB = 1.000f,
        shadeBase = 0.925f,
        shadeContrast = 0.075f,
        contourR = 0.06f,
        contourG = 0.08f,
        contourB = 0.12f,
        silhouetteR = 0.05f,
        silhouetteG = 0.07f,
        silhouetteB = 0.11f,
    ),

    ARCHITECT_BLUEPRINT(
        id = "architect_blueprint",
        nameZh = "建筑蓝图",
        shortNameZh = "建筑蓝图",
        subtitleZh = "普鲁士工程蓝 · 发光制图线",
        previewAccentArgb = 0xFF67E8F9.toInt(),
        previewBgArgb = 0xFF0E2952.toInt(),
        surfaceR = 0.075f,
        surfaceG = 0.195f,
        surfaceB = 0.385f,
        shadeBase = 0.88f,
        shadeContrast = 0.16f,
        contourR = 0.74f,
        contourG = 0.96f,
        contourB = 1.00f,
        silhouetteR = 0.45f,
        silhouetteG = 0.86f,
        silhouetteB = 1.00f,
        floorDarkenFactor = 0.86f,
        ceilingLightenFactor = 1.08f,
    ),

    CYBER_NEON(
        id = "cyber_neon",
        nameZh = "赛博暗夜",
        shortNameZh = "赛博暗夜",
        subtitleZh = "黑曜暗室 · 电光霓虹轮廓",
        previewAccentArgb = 0xFF00E5FF.toInt(),
        previewBgArgb = 0xFF0B1020.toInt(),
        surfaceR = 0.045f,
        surfaceG = 0.058f,
        surfaceB = 0.098f,
        shadeBase = 0.86f,
        shadeContrast = 0.22f,
        contourR = 0.08f,
        contourG = 0.96f,
        contourB = 1.00f,
        silhouetteR = 0.56f,
        silhouetteG = 0.34f,
        silhouetteB = 1.00f,
        floorDarkenFactor = 0.80f,
        ceilingLightenFactor = 1.06f,
    ),

    WARM_CLAY_SKETCH(
        id = "warm_clay_sketch",
        nameZh = "暖陶素描",
        shortNameZh = "暖陶素描",
        subtitleZh = "羊皮纸暖陶 · 炭笔手绘感",
        previewAccentArgb = 0xFF92400E.toInt(),
        previewBgArgb = 0xFFF2E6D4.toInt(),
        surfaceR = 0.945f,
        surfaceG = 0.892f,
        surfaceB = 0.808f,
        shadeBase = 0.905f,
        shadeContrast = 0.105f,
        contourR = 0.23f,
        contourG = 0.15f,
        contourB = 0.10f,
        silhouetteR = 0.20f,
        silhouetteG = 0.12f,
        silhouetteB = 0.08f,
        floorDarkenFactor = 0.94f,
        ceilingLightenFactor = 1.03f,
    );

    /** Computes stylized unpainted surface RGB bytes `[0..255]` for a vertex normal & semantic category. */
    fun shadeUnpaintedVertex(
        nx: Float,
        ny: Float,
        nz: Float,
        category: SemanticCategory,
    ): Triple<Int, Int, Int> {
        val ndotl = (nx * 0.35f + ny * 0.85f + nz * 0.40f).coerceIn(-1f, 1f)
        val semFactor = when (category) {
            SemanticCategory.FLOOR -> floorDarkenFactor
            SemanticCategory.CEILING -> ceilingLightenFactor
            else -> 1.0f
        }
        val shade = (shadeBase + ndotl * shadeContrast) * semFactor
        val r = (surfaceR * shade * 255f).toInt().coerceIn(0, 255)
        val g = (surfaceG * shade * 255f).toInt().coerceIn(0, 255)
        val b = (surfaceB * shade * 255f).toInt().coerceIn(0, 255)
        return Triple(r, g, b)
    }

    companion object {
        /**
         * Dedicated Holo-LiDAR Architectural Scan specification used during active room scanning:
         * - Crystalline translucent sapphire-cyan glass veil (34% opacity) contrasts unmistakably
         *   against warm real-world passthrough while keeping furniture & obstacles crystal clear.
         * - Luminous electric-cyan architectural contours + 0.5m orthogonal architectural laser grid
         *   (reusing the EXACT same unified geometry & `contourEdges` as all 4 target styles!).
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

        fun fromId(id: String?): WorldVisualStyle =
            entries.firstOrNull { it.id == id } ?: PURE_WHITE_INK
    }
}
