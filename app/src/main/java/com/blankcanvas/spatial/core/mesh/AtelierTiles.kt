package com.blankcanvas.spatial.core.mesh

// Generated from SEA2 by authoring/atelier/materials/emit.py. Never used for scans.
internal object AtelierTiles {
    fun coverage(id: String, count: Int): ByteArray {
        val mask = ByteArray(count) { -1 }
        when (id) {
            "atelier_agave" -> if (count == 719) {
                mask.fill(SurfaceZone.ACCENT_CERAMIC_METAL.ordinal.toByte(), 0, 181)
            }
            "atelier_agave2" -> if (count == 719) {
                mask.fill(SurfaceZone.ACCENT_CERAMIC_METAL.ordinal.toByte(), 0, 181)
            }
            "atelier_arcade" -> if (count == 2466) {
                mask.fill(SurfaceZone.WALL.ordinal.toByte(), 0, 600)
                mask.fill(SurfaceZone.WALL.ordinal.toByte(), 1180, 1575)
                mask.fill(SurfaceZone.WALL.ordinal.toByte(), 1799, 2194)
                mask.fill(SurfaceZone.WALL.ordinal.toByte(), 2418, 2466)
            }
            "atelier_base" -> if (count == 194) {
                mask.fill(SurfaceZone.FLOOR.ordinal.toByte(), 0, 48)
                mask.fill(SurfaceZone.FLOOR.ordinal.toByte(), 120, 194)
            }
            "atelier_brushes" -> if (count == 840) {
                mask.fill(SurfaceZone.ACCENT_CERAMIC_METAL.ordinal.toByte(), 0, 127)
            }
            "atelier_cabinet" -> if (count == 5168) {
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 0, 1828)
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 1852, 2060)
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 2084, 2292)
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 2316, 2524)
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 2548, 2756)
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 2780, 3232)
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 3308, 3604)
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 3680, 3976)
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 4052, 4348)
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 4424, 4720)
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 4796, 5092)
            }
            "atelier_canvas" -> if (count == 1483) {
                mask.fill(SurfaceZone.SOFT_FABRIC.ordinal.toByte(), 0, 1015)
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 1015, 1251)
            }
            "atelier_chair" -> if (count == 890) {
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 0, 192)
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 268, 398)
                mask.fill(SurfaceZone.SOFT_FABRIC.ordinal.toByte(), 398, 676)
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 676, 792)
                mask.fill(SurfaceZone.SOFT_FABRIC.ordinal.toByte(), 792, 890)
            }
            "atelier_citrus" -> if (count == 807) {
                mask.fill(SurfaceZone.ACCENT_CERAMIC_METAL.ordinal.toByte(), 0, 267)
            }
            "atelier_column_-2.515" -> if (count == 812) {
                mask.fill(SurfaceZone.FLOOR.ordinal.toByte(), 0, 498)
                mask.fill(SurfaceZone.FLOOR.ordinal.toByte(), 578, 812)
            }
            "atelier_column_2.515" -> if (count == 812) {
                mask.fill(SurfaceZone.FLOOR.ordinal.toByte(), 0, 498)
                mask.fill(SurfaceZone.FLOOR.ordinal.toByte(), 578, 812)
            }
            "atelier_curtain" -> if (count == 2411) {
                mask.fill(SurfaceZone.SOFT_FABRIC.ordinal.toByte(), 0, 1216)
            }
            "atelier_desk" -> if (count == 2142) {
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 0, 92)
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 134, 226)
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 268, 408)
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 450, 542)
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 584, 828)
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 932, 980)
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 1084, 2142)
            }
            "atelier_door" -> if (count == 2298) {
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 0, 1124)
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 1232, 1912)
            }
            "atelier_easel" -> if (count == 1688) {
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 0, 560)
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 628, 796)
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 1000, 1340)
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 1364, 1388)
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 1422, 1446)
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 1480, 1528)
            }
            "atelier_east" -> if (count == 2010) {
                mask.fill(SurfaceZone.WALL.ordinal.toByte(), 0, 1416)
            }
            "atelier_eaves" -> if (count == 360) {
                mask.fill(SurfaceZone.FLOOR.ordinal.toByte(), 0, 144)
            }
            "atelier_fern" -> if (count == 719) {
                mask.fill(SurfaceZone.ACCENT_CERAMIC_METAL.ordinal.toByte(), 0, 181)
            }
            "atelier_ivy" -> if (count == 1310) {
                mask.fill(SurfaceZone.ACCENT_CERAMIC_METAL.ordinal.toByte(), 0, 141)
            }
            "atelier_jasminpot" -> if (count == 302) {
                mask.fill(SurfaceZone.ACCENT_CERAMIC_METAL.ordinal.toByte(), 0, 183)
            }
            "atelier_mural0" -> if (count == 917) {
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 0, 240)
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 288, 424)
            }
            "atelier_mural1" -> if (count == 917) {
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 0, 240)
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 288, 424)
            }
            "atelier_olive" -> if (count == 2411) {
                mask.fill(SurfaceZone.ACCENT_CERAMIC_METAL.ordinal.toByte(), 0, 201)
            }
            "atelier_oranges" -> if (count == 3211) {
                mask.fill(SurfaceZone.ACCENT_CERAMIC_METAL.ordinal.toByte(), 0, 201)
            }
            "atelier_palette" -> if (count == 727) {
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 0, 256)
            }
            "atelier_parapet" -> if (count == 912) {
                mask.fill(SurfaceZone.FLOOR.ordinal.toByte(), 0, 912)
            }
            "atelier_paving" -> if (count == 11058) {
                mask.fill(SurfaceZone.FLOOR.ordinal.toByte(), 0, 11058)
            }
            "atelier_pilasters" -> if (count == 816) {
                mask.fill(SurfaceZone.FLOOR.ordinal.toByte(), 0, 180)
                mask.fill(SurfaceZone.FLOOR.ordinal.toByte(), 204, 384)
                mask.fill(SurfaceZone.FLOOR.ordinal.toByte(), 408, 588)
                mask.fill(SurfaceZone.FLOOR.ordinal.toByte(), 612, 792)
            }
            "atelier_pitcher" -> if (count == 550) {
                mask.fill(SurfaceZone.ACCENT_CERAMIC_METAL.ordinal.toByte(), 0, 261)
            }
            "atelier_rafters" -> if (count == 1896) {
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 0, 1896)
            }
            "atelier_rear" -> if (count == 2896) {
                mask.fill(SurfaceZone.WALL.ordinal.toByte(), 0, 1988)
                mask.fill(SurfaceZone.WALL.ordinal.toByte(), 2000, 2186)
                mask.fill(SurfaceZone.WALL.ordinal.toByte(), 2198, 2582)
            }
            "atelier_rear_face" -> if (count == 1376) {
                mask.fill(SurfaceZone.FLOOR.ordinal.toByte(), 1184, 1376)
            }
            "atelier_roof" -> if (count == 758) {
                mask.fill(SurfaceZone.WALL.ordinal.toByte(), 0, 758)
            }
            "atelier_rug" -> if (count == 997) {
                mask.fill(SurfaceZone.SOFT_FABRIC.ordinal.toByte(), 0, 997)
            }
            "atelier_sculpture" -> if (count == 3029) {
                mask.fill(SurfaceZone.ACCENT_CERAMIC_METAL.ordinal.toByte(), 0, 1485)
            }
            "atelier_sofa" -> if (count == 2562) {
                mask.fill(SurfaceZone.SOFT_FABRIC.ordinal.toByte(), 282, 1764)
                mask.fill(SurfaceZone.SOFT_FABRIC.ordinal.toByte(), 1801, 2082)
                mask.fill(SurfaceZone.SOFT_FABRIC.ordinal.toByte(), 2119, 2400)
                mask.fill(SurfaceZone.SOFT_FABRIC.ordinal.toByte(), 2437, 2562)
            }
            "atelier_stand" -> if (count == 852) {
                mask.fill(SurfaceZone.FLOOR.ordinal.toByte(), 0, 498)
            }
            "atelier_table" -> if (count == 721) {
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 0, 38)
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 80, 118)
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 160, 198)
            }
            "atelier_tea" -> if (count == 630) {
                mask.fill(SurfaceZone.ACCENT_CERAMIC_METAL.ordinal.toByte(), 300, 430)
                mask.fill(SurfaceZone.ACCENT_CERAMIC_METAL.ordinal.toByte(), 502, 540)
            }
            "atelier_terrace" -> if (count == 1830) {
                mask.fill(SurfaceZone.FLOOR.ordinal.toByte(), 0, 1830)
            }
            "atelier_vases" -> if (count == 1058) {
                mask.fill(SurfaceZone.ACCENT_CERAMIC_METAL.ordinal.toByte(), 0, 292)
                mask.fill(SurfaceZone.ACCENT_CERAMIC_METAL.ordinal.toByte(), 462, 1058)
            }
            "atelier_wall_canvas" -> if (count == 2384) {
                mask.fill(SurfaceZone.SOFT_FABRIC.ordinal.toByte(), 0, 1080)
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 1080, 1562)
                mask.fill(SurfaceZone.WOOD_HARD.ordinal.toByte(), 1610, 1842)
            }
            "atelier_west" -> if (count == 2680) {
                mask.fill(SurfaceZone.WALL.ordinal.toByte(), 0, 1016)
                mask.fill(SurfaceZone.WALL.ordinal.toByte(), 1340, 2086)
            }
        }
        return mask
    }
}
