package com.blankcanvas.spatial.core.palette

import com.blankcanvas.spatial.core.palette.PaletteLayout as Layout

/** Shared pixel-space coordinates for baking and sampling. Six lower-row pigments are common to all themes. */
internal object PaletteAtlas {
    const val WIDTH = 640
    const val HEIGHT = 1280
    // Keep the 960 × 1920 upload. Tighter pigment rows leave enough room for
    // 2 px/mm on the controls, while pigments and the shell stay at 1.5 px/mm.
    const val CONTROL_SCALE = 4f / 3f
    val badge = Layout.Slot(600f, 426f, 32f, 32f, 16f)

    // The shell ends at 316 and the first button row starts below 329. These independent
    // horizontal ramps fill the gutter, so a side wall never interpolates across a label.
    const val EDGE_Y = 322f
    enum class Edge(val center: Float, val low: Int, val high: Int) {
        SEAL(48f, 0xff08111c.toInt(), 0xff1d2935.toInt()),
        GRAPHITE(144f, 0xff1a2532.toInt(), 0xff526172.toInt()),
        IVORY(240f, 0xff9ba9b6.toInt(), 0xfff9f8ef.toInt()),
        BRASS(336f, 0xff916035.toInt(), 0xffffe4ae.toInt()),
        GOLD(432f, 0xffd2a669.toInt(), 0xfffff9e6.toInt()),
    }

    /** Centres in atlas units, sizes in physical mm. Only the front UVs get scaled. */
    fun cell(index: Int, theme: Int, tone: Int): Layout.Slot {
        val slot = Layout.slots[index]
        return when (index) {
            in 0 until Layout.COLORS -> {
                val id = if (index < 6) (theme * 3 + tone) * 6 + index else 108 + tone * 6 + index - 6
                slot.copy(x = 32f + (id % 10) * 64f, y = 490f + (id / 10) * 63f)
            }
            Layout.THEME -> slot.copy(x = 560f, y = 32f + theme * 60f)
            Layout.CLOSE -> slot.copy(x = 430f, y = 360f)
            Layout.ERASER -> slot.copy(x = 476f, y = 426f)
            else -> slot.copy(x = 66f + (index - Layout.DEEP) * 128f,
                y = if (index == Layout.DEEP + tone) 426f else 360f)
        }
    }
}
