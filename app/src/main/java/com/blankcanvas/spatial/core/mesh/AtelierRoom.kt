package com.blankcanvas.spatial.core.mesh

import java.io.InputStream
import java.lang.ref.WeakReference
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.pow
import kotlin.math.roundToInt

/** Offline palettes are sRGB. PICO's unlit vertex input expects linear UNORM.
 * Decode the authored channels once on load, including plaster luminance.
 * Paint and style colours never pass through this table. */
internal object AtelierLight {
    private val linear = IntArray(256) { code ->
        val s = code / 255.0
        val light = if (s <= .04045) s / 12.92 else ((s + .055) / 1.055).pow(2.4)
        // Less than one linear code of shadow lift before quantisation. Keep
        // true black, and protect dim nonzero pigments from collapsing to it.
        val shade = 1.0 - s
        val lifted = light + .032 * s * shade * shade * shade * shade
        (lifted * 255.0).roundToInt().coerceIn(if (code == 0) 0 else 1, 255)
    }

    fun decode(value: Byte): Int = linear[value.toInt() and 255]
}

/**
 * Baked pigment and plaster lighting, independent of the live paint owner.
 * The fourth channel stores a diffuse light value, never opacity. Both views
 * share exactly the same vertex addresses, brush history and selection graph.
 */
class AtelierSurface internal constructor(
    private val colors: ByteArray,
    private val faceParts: IntArray,
    private val labels: Array<String>,
    // Hold the single shared panorama as long as any surface is alive.
    internal val horizon: AtelierHorizon,
) {
    val partCount: Int get() = labels.size

    /** Use the same authored face partition as the fill bucket and its highlight. */
    fun partName(face: Int): String? =
        if (face in faceParts.indices) labels[faceParts[face]] else null

    fun write(v: Int, buffer: ByteBuffer, style: WorldVisualStyle): Boolean {
        if (style != WorldVisualStyle.PURE_WHITE_INK) return false
        val i = v * 4
        if (AtelierRoom.white) {
            val light = colors[i + 3]
            buffer.put(light).put(light).put(light)
        } else {
            buffer.put(colors[i]).put(colors[i + 1]).put(colors[i + 2])
        }
        buffer.put((-1).toByte())
        return true
    }
}

/** Prepared on the mesh worker. No SDK calls or references to the scene graph. */
internal class AtelierHorizon {
    lateinit var vertices: IntArray
    lateinit var indices: IntArray
}

/**
 * The SEA2 stream is little-endian. Positions use a 0.2 mm grid in the studio
 * and a 2 mm grid offshore. All indices are unsigned 16-bit local addresses.
 * Each object has one category, disjoint per-part vertices, cumulative face
 * counts, UTF-8 part labels, positions, normals, RGB + plaster light, triangles,
 * edge masks and drawn lines. UTF-8 strings have single-byte length prefixes.
 * The last record is the non-interactive panoramic mesh in its own index space.
 */
object AtelierRoom {
    const val ASSET = "atelier/coast.bin"
    @Volatile var white = false
    @Volatile internal var panorama = WeakReference<AtelierHorizon>(null)
        private set

    fun load(input: InputStream): List<SpatialMeshChunkData> {
        val src = ByteBuffer.wrap(input.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        require(src.int == 0x32414553) { "Unknown atelier asset" }
        val horizon = AtelierHorizon()
        val room = List(src.u16().also { require(it in 1..256) }) { src.surface(horizon) }
        val n = src.int.also { require(it in 3..65535) }
        val m = src.int.also { require(it in 1..120000) }
        val vertices = IntArray(n * 4)
        for (i in 0 until n) {
            for (axis in 0..2) vertices[4 * i + axis] = (src.short / 500f).toRawBits()
        }
        for (i in 0 until n) {
            val red = AtelierLight.decode(src.get())
            val green = AtelierLight.decode(src.get())
            val blue = AtelierLight.decode(src.get())
            vertices[4 * i + 3] = red or (green shl 8) or (blue shl 16) or -0x1000000
        }
        horizon.vertices = vertices
        horizon.indices = src.indices(m * 3, n)
        require(!src.hasRemaining())
        panorama = WeakReference(horizon)
        return room
    }

    private fun ByteBuffer.u8() = get().toInt() and 255
    private fun ByteBuffer.u16() = short.toInt() and 65535
    private fun ByteBuffer.bytes(count: Int) = ByteArray(count).also { get(it) }
    private fun ByteBuffer.name() = String(bytes(u8()), Charsets.UTF_8)
    private fun ByteBuffer.indices(count: Int, bound: Int) = IntArray(count) {
        u16().also { require(it < bound) }
    }

    private fun ByteBuffer.surface(horizon: AtelierHorizon): SpatialMeshChunkData {
        val key = "atelier_" + name()
        val label = name()
        val category = SemanticCategory.valueOf(name())
        val n = int.also { require(it in 3..65535) }
        val m = int.also { require(it in 1..120000) }
        val strokes = int.also { require(it in 0..120000) }
        val parts = u16().also { require(it in 1..m) }
        val groups = RegionTable(Array(parts) { category })
        // Object fill spans this prop. Part fill follows the authored face ranges.
        groups.objects.fill(0)
        val faceParts = IntArray(m)
        var first = 0
        repeat(parts) { part ->
            val end = int
            require(end > first && end <= m)
            faceParts.fill(part, first, end)
            first = end
        }
        require(first == m)
        val labels = Array(parts) { name() }
        val positions = FloatArray(3 * n) { short / 5000f }
        val normals = FloatArray(3 * n) { get().toFloat() / 127f }
        val colors = bytes(4 * n)
        for (i in colors.indices) colors[i] = AtelierLight.decode(colors[i]).toByte()
        val surface = AtelierSurface(colors, faceParts, labels, horizon)
        val faces = indices(m * 3, n)
        val borders = bytes(m)
        val edges = indices(strokes * 2, n)
        return SpatialMeshChunkData(
            id = key,
            displayName = label,
            positions = positions,
            normals = normals,
            indices = faces,
            vertexSemantics = Array(n) { category },
            primaryCategory = category,
            contourEdges = edges,
            hasExtractedContours = true,
            regions = MeshRegions(groups, faceParts, borders),
            atelier = surface,
        )
    }
}
