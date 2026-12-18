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
    OTHER("空间物体", "Object", SemanticHudGroup.FURNITURE),
    BED("床铺", "Bed", SemanticHudGroup.FURNITURE),
    // Keep the original ordinal order and the four HUD buckets. A bucket is never a fill target.
    DOOR("门", "Door", SemanticHudGroup.WALL),
    WINDOW("窗户", "Window", SemanticHudGroup.WALL),
    OPENING("开口", "Opening", SemanticHudGroup.WALL),
    BEAM("横梁", "Beam", SemanticHudGroup.WALL),
    COLUMN("立柱", "Column", SemanticHudGroup.WALL),
    CURTAIN("窗帘", "Curtain", SemanticHudGroup.WALL),
    WALL_ART("挂画", "Wall art", SemanticHudGroup.WALL),
    STAIRWAY("楼梯", "Stairs", SemanticHudGroup.FLOOR),
    PLANT("盆栽", "Plant", SemanticHudGroup.FURNITURE),
    SCREEN("屏幕", "Screen", SemanticHudGroup.FURNITURE),
    REFRIGERATOR("冰箱", "Fridge", SemanticHudGroup.FURNITURE),
    WASHING_MACHINE("洗衣机", "Washing machine", SemanticHudGroup.FURNITURE),
    AIR_CONDITIONER("空调", "Air conditioner", SemanticHudGroup.FURNITURE);

    companion object {
        fun fromPicoSemanticLabel(label: SemanticLabelType?): SemanticCategory = when (label) {
            SemanticLabelType.WALL, SemanticLabelType.VIRTUAL_WALL -> WALL
            SemanticLabelType.DOOR -> DOOR
            SemanticLabelType.WINDOW -> WINDOW
            SemanticLabelType.OPENING -> OPENING
            SemanticLabelType.CURTAIN -> CURTAIN
            SemanticLabelType.WALL_ART -> WALL_ART
            SemanticLabelType.BEAM -> BEAM
            SemanticLabelType.COLUMN -> COLUMN
            SemanticLabelType.FLOOR -> FLOOR
            SemanticLabelType.STAIRWAY -> STAIRWAY
            SemanticLabelType.CEILING -> CEILING
            SemanticLabelType.TABLE -> TABLE
            SemanticLabelType.SOFA -> SOFA
            SemanticLabelType.BED -> BED
            SemanticLabelType.CHAIR -> CHAIR
            SemanticLabelType.LAMP -> LAMP
            SemanticLabelType.PLANT -> PLANT
            SemanticLabelType.CABINET -> CABINET
            SemanticLabelType.REFRIGERATOR -> REFRIGERATOR
            SemanticLabelType.WASHING_MACHINE -> WASHING_MACHINE
            SemanticLabelType.AIR_CONDITIONER -> AIR_CONDITIONER
            SemanticLabelType.SCREEN -> SCREEN
            else -> OTHER
        }

        fun fromTagString(tag: String): SemanticCategory = ImportedLabel.parse(tag)
    }
}

/** Used only on JSON/OBJ import. Match name components, preserving compounds such as table lamp. */
private object ImportedLabel {
    private val capitals = Regex("(?<=[a-z])(?=[A-Z])")
    private val separator = Regex("[^A-Z]+")
    private val aliases = buildMap<String, SemanticCategory> {
        fun add(category: SemanticCategory, names: String) {
            for (name in names.split(' ')) put(name, category)
        }
        add(SemanticCategory.LAMP, "LAMP LAMPS LAMPSHADE LIGHT LIGHTS LIGHTING WALLLAMP FLOORLAMP DESKLAMP TABLELAMP CEILINGLIGHT CHANDELIER SCONCE")
        add(SemanticCategory.SCREEN, "SCREEN MONITOR TV DISPLAY TABLET TELEVISION")
        add(SemanticCategory.CURTAIN, "CURTAIN CURTAINS DRAPE DRAPES BLINDS")
        add(SemanticCategory.PLANT, "PLANT PLANTS PLANTER POTTEDPLANT FLOWERPOT")
        add(SemanticCategory.WALL_ART, "PICTURE PAINTING ARTWORK MURAL POSTER WALLART PHOTOFRAME PICTUREFRAME")
        add(SemanticCategory.WINDOW, "WINDOW WINDOWS WINDOWFRAME SKYLIGHT")
        add(SemanticCategory.DOOR, "DOOR DOORS DOORFRAME")
        add(SemanticCategory.OPENING, "OPENING DOORWAY ARCHWAY")
        add(SemanticCategory.COLUMN, "PILLAR COLUMN")
        add(SemanticCategory.BEAM, "BEAM")
        add(SemanticCategory.REFRIGERATOR, "REFRIGERATOR FRIDGE")
        add(SemanticCategory.WASHING_MACHINE, "WASHINGMACHINE WASHER")
        add(SemanticCategory.AIR_CONDITIONER, "AIRCONDITIONER AIRCON")
        add(SemanticCategory.STAIRWAY, "STAIRWAY STAIRS STAIR STAIRCASE")
        add(SemanticCategory.CABINET, "CABINET CABINETS SHELF SHELVES BOOKSHELF BOOKSHELVES BOOKCASE CUPBOARD NIGHTSTAND WARDROBE DRESSER DRAWERS SIDEBOARD")
        add(SemanticCategory.CHAIR, "CHAIR CHAIRS STOOL ARMCHAIR SEAT")
        add(SemanticCategory.SOFA, "SOFA COUCH BENCH SETTEE")
        add(SemanticCategory.TABLE, "TABLE TABLES DESK PLINTH TABLETOP WORKTOP COUNTERTOP")
        add(SemanticCategory.BED, "BED MATTRESS DUVET BEDDING BEDFRAME HEADBOARD PILLOW")
        add(SemanticCategory.WALL, "WALL WALLS")
        add(SemanticCategory.FLOOR, "FLOOR GROUND FLOORING")
        add(SemanticCategory.CEILING, "ROOF CEILING")
    }

    fun parse(raw: String): SemanticCategory {
        val compact = raw.trim()
        val parts = separator.split(capitals.replace(compact, " ").uppercase()).filter { it.isNotEmpty() }
        // Room and object prefixes are common in model names. Prefer the most specific noun.
        val joined = parts.joinToString("")
        when {
            "窗帘" in compact || "窗簾" in compact -> return SemanticCategory.CURTAIN
            "灯" in compact || "燈" in compact -> return SemanticCategory.LAMP
            "电视柜" in compact || "電視櫃" in compact || "电视机柜" in compact ||
                "電視機櫃" in compact -> return SemanticCategory.CABINET
            "显示器" in compact || "顯示器" in compact || "屏幕" in compact ||
                "螢幕" in compact || "电视" in compact || "電視" in compact -> return SemanticCategory.SCREEN
            "挂画" in compact || "壁画" in compact || "壁畫" in compact || "相框" in compact ||
                "画框" in compact || "畫框" in compact || "掛畫" in compact -> return SemanticCategory.WALL_ART
            "植物" in compact || "盆栽" in compact || "花盆" in compact -> return SemanticCategory.PLANT
            "冰箱" in compact -> return SemanticCategory.REFRIGERATOR
            "洗衣机" in compact || "洗衣機" in compact -> return SemanticCategory.WASHING_MACHINE
            "空调" in compact || "空調" in compact -> return SemanticCategory.AIR_CONDITIONER
            "柜" in compact || "櫃" in compact || "书架" in compact || "書架" in compact -> return SemanticCategory.CABINET
            "椅" in compact || "凳" in compact -> return SemanticCategory.CHAIR
            "沙发" in compact || "沙發" in compact -> return SemanticCategory.SOFA
            "桌" in compact || "茶几" in compact || "书台" in compact -> return SemanticCategory.TABLE
            "床" in compact || "枕头" in compact || "枕頭" in compact -> return SemanticCategory.BED
            "门洞" in compact || "門洞" in compact || "开口" in compact -> return SemanticCategory.OPENING
            "窗" in compact -> return SemanticCategory.WINDOW
            "门" in compact || "門" in compact -> return SemanticCategory.DOOR
            "柱" in compact -> return SemanticCategory.COLUMN
            "梁" in compact -> return SemanticCategory.BEAM
            "楼梯" in compact || "樓梯" in compact || "台阶" in compact -> return SemanticCategory.STAIRWAY
            "天花" in compact || "顶棚" in compact -> return SemanticCategory.CEILING
            "墙" in compact || "牆" in compact -> return SemanticCategory.WALL
            "地面" in compact || "地板" in compact -> return SemanticCategory.FLOOR
            joined.endsWith("WALLART") || joined.endsWith("PICTUREFRAME") -> return SemanticCategory.WALL_ART
            joined.endsWith("WASHINGMACHINE") -> return SemanticCategory.WASHING_MACHINE
            joined.endsWith("AIRCONDITIONER") -> return SemanticCategory.AIR_CONDITIONER
            joined.endsWith("CABINETDOOR") -> return SemanticCategory.CABINET
        }
        if (joined == "BEDROOM") return SemanticCategory.OTHER
        // A "TV stand" can have a size or finish suffix. A TV on that stand is still a screen.
        for (i in parts.indices.reversed()) {
            val token = parts[i]
            if (token == "TVSTAND" || token == "TVUNIT" ||
                (i > 0 && parts[i-1] == "TV" && (token == "STAND" || token == "UNIT")))
                return SemanticCategory.CABINET
            if (aliases.containsKey(token)) break
        }
        aliases[joined]?.let { return it }
        for (i in parts.indices.reversed()) aliases[parts[i]]?.let { return it }
        return SemanticCategory.OTHER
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
