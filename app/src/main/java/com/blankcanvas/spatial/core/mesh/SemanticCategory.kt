package com.blankcanvas.spatial.core.mesh

import com.pico.spatial.sense.base.SemanticLabelType

/**
 * High-level semantic category assigned to every vertex/chunk in BlankCanvas.
 * Maps seamlessly from PICO Spatial SDK's [SemanticLabelType] on physical headsets
 * and from procedural / JSON / OBJ labels on PICO Emulator.
 */
enum class SemanticCategory(
    val displayNameZh: String,
    val displayNameEn: String,
    val hudGroup: SemanticHudGroup,
) {
    WALL("墙面", "Wall", SemanticHudGroup.WALL),
    FLOOR("地面", "Floor", SemanticHudGroup.FLOOR),
    CEILING("天花板", "Ceiling", SemanticHudGroup.WALL),
    TABLE("桌面", "Desk / Table", SemanticHudGroup.TABLE),
    SOFA("沙发", "Sofa", SemanticHudGroup.FURNITURE),
    CHAIR("座椅", "Chair", SemanticHudGroup.FURNITURE),
    LAMP("灯具", "Lamp", SemanticHudGroup.FURNITURE),
    CABINET("书架/柜", "Cabinet", SemanticHudGroup.FURNITURE),
    OTHER("空间物体", "Object", SemanticHudGroup.FURNITURE);

    companion object {
        fun fromPicoSemanticLabel(label: SemanticLabelType?): SemanticCategory =
            when (label) {
                SemanticLabelType.WALL,
                SemanticLabelType.VIRTUAL_WALL,
                SemanticLabelType.DOOR,
                SemanticLabelType.WINDOW,
                SemanticLabelType.CURTAIN,
                SemanticLabelType.WALL_ART,
                SemanticLabelType.BEAM,
                SemanticLabelType.COLUMN -> WALL
                SemanticLabelType.FLOOR,
                SemanticLabelType.STAIRWAY -> FLOOR
                SemanticLabelType.CEILING -> CEILING
                SemanticLabelType.TABLE -> TABLE
                SemanticLabelType.SOFA,
                SemanticLabelType.BED -> SOFA
                SemanticLabelType.CHAIR -> CHAIR
                SemanticLabelType.LAMP -> LAMP
                SemanticLabelType.CABINET,
                SemanticLabelType.REFRIGERATOR,
                SemanticLabelType.WASHING_MACHINE,
                SemanticLabelType.AIR_CONDITIONER,
                SemanticLabelType.SCREEN -> CABINET
                else -> OTHER
            }

        fun fromTagString(tag: String): SemanticCategory {
            val upper = tag.trim().uppercase()
            return when {
                upper.contains("WALL") || upper.contains("DOOR") || upper.contains("WINDOW") -> WALL
                upper.contains("FLOOR") || upper.contains("GROUND") -> FLOOR
                upper.contains("CEILING") || upper.contains("ROOF") -> CEILING
                upper.contains("TABLE") || upper.contains("DESK") || upper.contains("PLINTH") -> TABLE
                upper.contains("SOFA") || upper.contains("COUCH") || upper.contains("BENCH") -> SOFA
                upper.contains("CHAIR") || upper.contains("STOOL") -> CHAIR
                upper.contains("LAMP") || upper.contains("LIGHT") -> LAMP
                upper.contains("CABINET") || upper.contains("SHELF") || upper.contains("BOOK") -> CABINET
                else -> OTHER
            }
        }
    }
}

/**
 * Aggregated semantic groups displayed in the HUD Dashboard window.
 */
enum class SemanticHudGroup(val displayNameZh: String, val displayNameEn: String) {
    WALL("墙面", "Walls"),
    FLOOR("地面", "Floor"),
    TABLE("桌面", "Desk"),
    FURNITURE("家具", "Furniture"),
}
