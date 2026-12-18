package com.blankcanvas.spatial.core.mesh

import kotlin.math.sqrt

/**
 * Pure Kotlin 3D vector used across core geometry, spatial hashing, and unit tests
 * without requiring Android/PICO JNI initialization.
 */
data class Vec3f(val x: Float, val y: Float, val z: Float) {
    operator fun plus(other: Vec3f) = Vec3f(x + other.x, y + other.y, z + other.z)
    operator fun minus(other: Vec3f) = Vec3f(x - other.x, y - other.y, z - other.z)
    operator fun times(scalar: Float) = Vec3f(x * scalar, y * scalar, z * scalar)

    fun dot(other: Vec3f): Float = x * other.x + y * other.y + z * other.z

    fun cross(other: Vec3f): Vec3f =
        Vec3f(
            y * other.z - z * other.y,
            z * other.x - x * other.z,
            x * other.y - y * other.x,
        )

    fun lengthSquared(): Float = x * x + y * y + z * z
    fun length(): Float = sqrt(lengthSquared())

    fun normalized(): Vec3f {
        val len = length()
        return if (len > 1e-6f) Vec3f(x / len, y / len, z / len) else UP
    }

    fun distanceSquaredTo(other: Vec3f): Float {
        val dx = x - other.x
        val dy = y - other.y
        val dz = z - other.z
        return dx * dx + dy * dy + dz * dz
    }

    companion object {
        val ZERO = Vec3f(0f, 0f, 0f)
        val UP = Vec3f(0f, 1f, 0f)
    }
}

/**
 * Pure Kotlin RGBA color packed as normalized floats [0f..1f] and ARGB Int.
 */
data class PaintColor(
    val r: Float,
    val g: Float,
    val b: Float,
    val a: Float = 1f,
) {
    fun toRByte(): Byte = (r.coerceIn(0f, 1f) * 255f + 0.5f).toInt().toByte()
    fun toGByte(): Byte = (g.coerceIn(0f, 1f) * 255f + 0.5f).toInt().toByte()
    fun toBByte(): Byte = (b.coerceIn(0f, 1f) * 255f + 0.5f).toInt().toByte()
    fun toAByte(): Byte = (a.coerceIn(0f, 1f) * 255f + 0.5f).toInt().toByte()

    fun toArgbInt(): Int {
        val ai = (a.coerceIn(0f, 1f) * 255f + 0.5f).toInt() and 0xFF
        val ri = (r.coerceIn(0f, 1f) * 255f + 0.5f).toInt() and 0xFF
        val gi = (g.coerceIn(0f, 1f) * 255f + 0.5f).toInt() and 0xFF
        val bi = (b.coerceIn(0f, 1f) * 255f + 0.5f).toInt() and 0xFF
        return (ai shl 24) or (ri shl 16) or (gi shl 8) or bi
    }

    fun blendWith(target: PaintColor, alpha: Float): PaintColor {
        val t = alpha.coerceIn(0f, 1f)
        val inv = 1f - t
        return PaintColor(
            r = r * inv + target.r * t,
            g = g * inv + target.g * t,
            b = b * inv + target.b * t,
            a = 1f,
        )
    }

    companion object {
        val WHITE = PaintColor(0.97f, 0.98f, 1.0f, 1f)
        val OUTLINE_DARK = PaintColor(0.15f, 0.16f, 0.20f, 1f)

        fun fromArgb(argb: Int): PaintColor {
            val a = ((argb ushr 24) and 0xFF) / 255f
            val r = ((argb ushr 16) and 0xFF) / 255f
            val g = ((argb ushr 8) and 0xFF) / 255f
            val b = (argb and 0xFF) / 255f
            return PaintColor(r, g, b, if (a == 0f) 1f else a)
        }
    }
}

/**
 * Immutable geometry payload for one spatial mesh chunk (either from PICO's MeshTrackingManager
 * or from MockRoomMeshSource / CustomRoomLoader).
 *
 * Positions and normals are stored in world space (meters, right-handed Y-up) with 3 floats per vertex.
 */
class SpatialMeshChunkData @JvmOverloads constructor(
    val id: String,
    val displayName: String,
    val positions: FloatArray,
    val normals: FloatArray,
    val indices: IntArray,
    val vertexSemantics: Array<SemanticCategory>,
    val primaryCategory: SemanticCategory,
    val contourEdges: IntArray = IntArray(0),
    val hasExtractedContours: Boolean = contourEdges.isNotEmpty(),
    val sourceGroupId: String = id,
    internal val regions: MeshRegions? = null,
    val atelier: AtelierSurface? = null,
) {
    /** New saves address both sides of a seam separately. Old vertex records cover both. */
    internal fun canRestore(index: Int) = regions?.seams?.let { it.resolve(index,indices) >= 0 }
        ?: (index in 0 until vertexCount)

    internal inline fun forSavedVertex(index: Int, earlier: Boolean = false, action: (Int) -> Unit) {
        val seams = regions?.seams
        if (seams == null) {
            if (index in 0 until vertexCount) action(index)
        } else {
            val aliases = seams.aliases(index,earlier)
            if (aliases!=null) {
                for (k in aliases) action(indices[k])
                return
            }
            var v = seams.resolve(index,indices)
            while (v >= 0) {
                action(v)
                v = seams.nextLegacy(index,v)
            }
        }
    }

    val vertexCount: Int
        get() = positions.size / 3

    val triangleCount: Int
        get() = indices.size / 3

    /** Computes axis-aligned bounding box (min, max) in world space. */
    fun computeBounds(): Pair<Vec3f, Vec3f> {
        if (vertexCount == 0) return Vec3f.ZERO to Vec3f.ZERO
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY
        var i = 0
        while (i < positions.size) {
            val x = positions[i]
            val y = positions[i + 1]
            val z = positions[i + 2]
            if (x < minX) minX = x
            if (y < minY) minY = y
            if (z < minZ) minZ = z
            if (x > maxX) maxX = x
            if (y > maxY) maxY = y
            if (z > maxZ) maxZ = z
            i += 3
        }
        return Vec3f(minX, minY, minZ) to Vec3f(maxX, maxY, maxZ)
    }
}
