package com.blankcanvas.spatial.core.paint

internal class InkPage(val coords: FloatArray, val argbs: IntArray, val attributes: IntArray = IntArray(0)) {
    companion object {
        val EMPTY = InkPage(FloatArray(0), IntArray(0))
    }
}

/** Pages stay in ring-buffer slot order, so erasing a triangle never shifts later shared pages. */
internal class InkHistory(
    val pages: Array<InkPage>,
    private val coverage: LongArray,
    private val playerArea: Float,
    private val aiArea: Float,
    internal val visibleLayers: Int,
) : SurfaceState {
    val indexBytes get() = 72L + pages.size*8L + coverage.size*8L

    override fun asSnapshot(): SurfacePaintSnapshot {
        val count = pages.sumOf { it.argbs.size }
        val coords = FloatArray(count * 9)
        val colors = IntArray(count)
        val attributes = IntArray(count)
        var offset = 0
        for (page in pages) {
            if (page.argbs.isEmpty()) continue
            page.coords.copyInto(coords, offset * 9)
            page.argbs.copyInto(colors, offset)
            page.attributes.copyInto(attributes, offset)
            offset += page.argbs.size
        }
        return SurfacePaintSnapshot(coords, colors, playerArea, aiArea, coverage.copyOf(), attributes, visibleLayers)
    }
}
