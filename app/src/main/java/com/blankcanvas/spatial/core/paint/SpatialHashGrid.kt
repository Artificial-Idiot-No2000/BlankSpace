package com.blankcanvas.spatial.core.paint

import com.blankcanvas.spatial.core.mesh.Vec3f
import kotlin.math.floor

/**
 * Lightweight 3D uniform spatial hash grid (`0.2m x 0.2m x 0.2m` voxel cells)
 * enabling sub-millisecond radius vertex lookups for real-time 60+ FPS vertex painting.
 */
class SpatialHashGrid(
    private val cellSize: Float = DEFAULT_CELL_SIZE,
) {
    private val invCellSize: Float = 1f / cellSize
    private val buckets = HashMap<Long, IntArrayBuilder>()

    /** Indexes all vertices in [positions] (`[x0, y0, z0, x1, y1, z1, ...]`). */
    fun buildFromPositions(positions: FloatArray) {
        buckets.clear()
        val count = positions.size / 3
        for (v in 0 until count) {
            val base = v * 3
            val cx = cellCoord(positions[base])
            val cy = cellCoord(positions[base + 1])
            val cz = cellCoord(positions[base + 2])
            val key = packCellKey(cx, cy, cz)
            buckets.getOrPut(key) { IntArrayBuilder() }.add(v)
        }
    }

    /**
     * Collects every vertex index within Euclidean distance [radius] of [center] into [outIndices].
     * Does not clear [outIndices] if caller wants to accumulate; caller typically resets before call.
     */
    fun queryRadius(
        center: Vec3f,
        radius: Float,
        positions: FloatArray,
        outIndices: MutableList<Int>,
    ) {
        if (radius <= 0f || buckets.isEmpty()) return
        val rSq = radius * radius
        val minX = cellCoord(center.x - radius)
        val maxX = cellCoord(center.x + radius)
        val minY = cellCoord(center.y - radius)
        val maxY = cellCoord(center.y + radius)
        val minZ = cellCoord(center.z - radius)
        val maxZ = cellCoord(center.z + radius)

        for (cx in minX..maxX) {
            for (cy in minY..maxY) {
                for (cz in minZ..maxZ) {
                    val bucket = buckets[packCellKey(cx, cy, cz)] ?: continue
                    val data = bucket.data
                    val size = bucket.size
                    for (i in 0 until size) {
                        val vIdx = data[i]
                        val base = vIdx * 3
                        val dx = positions[base] - center.x
                        val dy = positions[base + 1] - center.y
                        val dz = positions[base + 2] - center.z
                        if (dx * dx + dy * dy + dz * dz <= rSq) {
                            outIndices.add(vIdx)
                        }
                    }
                }
            }
        }
    }

    val cellCount: Int
        get() = buckets.size

    private fun cellCoord(v: Float): Int = floor(v * invCellSize).toInt()

    private class IntArrayBuilder(initialCapacity: Int = 8) {
        var data: IntArray = IntArray(initialCapacity)
            private set
        var size: Int = 0
            private set

        fun add(value: Int) {
            if (size == data.size) {
                data = data.copyOf(data.size * 2)
            }
            data[size++] = value
        }
    }

    companion object {
        const val DEFAULT_CELL_SIZE = 0.20f

        /** Packs signed 21-bit 3D cell coordinates into a single collision-free 64-bit Long key. */
        fun packCellKey(cx: Int, cy: Int, cz: Int): Long {
            val mask = 0x1FFFFFL
            val px = (cx.toLong() + 0x100000L) and mask
            val py = (cy.toLong() + 0x100000L) and mask
            val pz = (cz.toLong() + 0x100000L) and mask
            return (px shl 42) or (py shl 21) or pz
        }
    }
}
