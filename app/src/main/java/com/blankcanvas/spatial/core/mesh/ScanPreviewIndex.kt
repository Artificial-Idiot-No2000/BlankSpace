package com.blankcanvas.spatial.core.mesh

import kotlin.math.max
import kotlin.math.min

/**
 * Mutable scan preview only. The original indexed chunks, collision geometry, room statistics and
 * final bake never depend on these pages. Keep a dirty queue so a busy first tile can't starve
 * all the other walls when the tracker repeatedly replaces that tile.
 */
internal class ScanPreviewIndex(val pageSize: Int = 8192) {
    init { require(pageSize > 0) }

    private val parts = linkedMapOf<String, SpatialMeshChunkData>()
    private val dirty = linkedSetOf<Int>()
    var triangles = 0
        private set
    val pageCount get() = (triangles + pageSize - 1) / pageSize
    val pending get() = dirty.firstOrNull()

    // A contour is a thin double-sided strip made from two triangles.
    private val SpatialMeshChunkData.count get() = triangleCount + (contourEdges.size / 2) * 2

    fun put(data: SpatialMeshChunkData) = change(data.id, data)

    fun remove(id: String) = change(id, null)

    private fun change(id: String, replacement: SpatialMeshChunkData?) {
        val old = parts[id]
        if (old === replacement) return
        var start = triangles
        if (old != null) {
            start = 0
            for (part in parts.values) {
                if (part.id == id) break
                start += part.count
            }
        }
        val before = triangles
        val added = replacement?.count ?: 0
        triangles += added - (old?.count ?: 0)
        if (replacement == null) parts.remove(id) else parts[id] = replacement
        // With equal lengths the remainder stays at the same offsets.
        val end = if (before == triangles) start + added else max(before, triangles)
        if (end > start) for (page in start / pageSize..(end-1) / pageSize) dirty.add(page)
    }

    fun uploaded(page: Int) { dirty.remove(page) }

    fun clear() {
        parts.clear()
        dirty.clear()
        triangles = 0
    }

    /** Empty slots stay degenerate when a page shrinks. One staging area serves every page. */
    fun write(page: Int, xyz: FloatArray, rgba: ByteArray) {
        require(page in 0 until pageCount && xyz.size == pageSize*9 && rgba.size == pageSize*12)
        xyz.fill(0f)
        rgba.fill(0)
        val first = page * pageSize
        val last = first + pageSize
        var offset = 0
        for (part in parts.values) {
            if (offset >= last) break
            val stop = offset + part.count
            if (stop > first) {
                val a = max(first - offset, 0)
                val b = min(last - offset, part.count)
                val base = offset - first
                for (t in a until min(b, part.triangleCount)) {
                    writeFace(part, t, (base+t)*3, xyz, rgba)
                }
                for (t in max(a, part.triangleCount) until b) {
                    writeContour(part, t - part.triangleCount, (base+t)*3, xyz, rgba)
                }
            }
            offset = stop
        }
    }

    private fun writeFace(d: SpatialMeshChunkData, tri: Int, dest: Int, xyz: FloatArray, rgba: ByteArray) {
        val indices = d.indices
        val p = d.positions
        val n = d.normals
        val index = tri * 3
        for (i in 0..2) if (indices[index+i] !in 0 until d.vertexCount) return
        for (i in 0..2) {
            val src = indices[index+i] * 3
            val out = (dest+i) * 3
            xyz[out] = p[src]
            xyz[out+1] = p[src+1]
            xyz[out+2] = p[src+2]
            val light = if (src+2 < n.size) (n[src]*.35f + n[src+1]*.85f + n[src+2]*.40f).coerceIn(-1f,1f)
                else 0f
            val intensity = (.84f + light*.16f) * 255f
            val c = (dest+i) * 4
            rgba[c] = (WorldVisualStyle.SCAN_VEIL_R*intensity).toInt().toByte()
            rgba[c+1] = (WorldVisualStyle.SCAN_VEIL_G*intensity).toInt().toByte()
            rgba[c+2] = (WorldVisualStyle.SCAN_VEIL_B*intensity).toInt().toByte()
            rgba[c+3] = -1
        }
    }

    private fun writeContour(d: SpatialMeshChunkData, tri: Int, dest: Int, xyz: FloatArray, rgba: ByteArray) {
        val edge = tri - tri%2
        val v = d.contourEdges[edge]
        val w = d.contourEdges[edge+1]
        if (v !in 0 until d.vertexCount || w !in 0 until d.vertexCount) return
        fun point(f: FloatArray, i: Int) = Vec3f(f[i*3], f[i*3+1], f[i*3+2])
        val a = point(d.positions,v)
        val b = point(d.positions,w)
        val normal = if (v*3+2 < d.normals.size) point(d.normals,v) else Vec3f.UP
        val across = (b-a).cross(normal)
        if (across.lengthSquared() < 1e-10f) return
        val side = across.normalized() * .005f
        val lift = normal * .004f
        fun emit(i: Int, position: Vec3f) {
            val k = (dest+i)*3
            xyz[k] = position.x + lift.x
            xyz[k+1] = position.y + lift.y
            xyz[k+2] = position.z + lift.z
            val c = (dest+i)*4
            rgba[c] = (WorldVisualStyle.SCAN_CONTOUR_R*255f).toInt().toByte()
            rgba[c+1] = (WorldVisualStyle.SCAN_CONTOUR_G*255f).toInt().toByte()
            rgba[c+2] = (WorldVisualStyle.SCAN_CONTOUR_B*255f).toInt().toByte()
            rgba[c+3] = -1
        }
        emit(0,a-side)
        if (tri%2==0) {
            emit(1,b-side)
            emit(2,b+side)
        } else {
            emit(1,b+side)
            emit(2,a+side)
        }
    }
}
