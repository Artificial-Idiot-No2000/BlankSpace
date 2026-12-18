package com.blankcanvas.spatial.core.mesh

import org.json.JSONObject
import kotlin.math.ceil
import kotlin.math.max

/**
 * Open-source extensibility loader supporting:
 * 1. Declarative JSON room definitions (`assets/rooms/` JSON files or local storage)
 * 2. Standard Wavefront `.obj` room meshes (with optional semantic `o`/`g` group tags
 *    and automatic triangle subdivision so vertex painting stays smooth).
 */
object CustomRoomLoader {

    /**
     * Parses a declarative JSON room specification into subdivided [SpatialMeshChunkData] chunks.
     *
     * Schema:
     * ```json
     * {
     *   "roomName": "Minimalist Gallery Studio",
     *   "subdivisionStep": 0.12,
     *   "boxes": [
     *     { "id": "desk", "label": "TABLE", "center": [0, 0.45, -1.35], "size": [1.1, 0.9, 0.7] }
     *   ]
     * }
     * ```
     */
    fun parseRoomJson(jsonText: String): List<SpatialMeshChunkData> {
        val root = JSONObject(jsonText)
        val defaultStep = root.optDouble("subdivisionStep", 0.12).toFloat().coerceIn(0.06f, 0.30f)
        val boxes = root.optJSONArray("boxes") ?: return emptyList()

        val chunks = mutableListOf<SpatialMeshChunkData>()
        for (i in 0 until boxes.length()) {
            val box = boxes.getJSONObject(i)
            val id = box.optString("id", "custom_box_$i")
            val labelStr = box.optString("label", id)
            val category = SemanticCategory.fromTagString(labelStr)
            val step = box.optDouble("subdivisionStep", defaultStep.toDouble()).toFloat()
            val cArr = box.getJSONArray("center")
            val sArr = box.getJSONArray("size")
            val center = Vec3f(
                cArr.getDouble(0).toFloat(),
                cArr.getDouble(1).toFloat(),
                cArr.getDouble(2).toFloat(),
            )
            val size = Vec3f(
                sArr.getDouble(0).toFloat(),
                sArr.getDouble(1).toFloat(),
                sArr.getDouble(2).toFloat(),
            )
            val builder = SubdividedMeshBuilder(category)
            builder.addBox(center, size, step)
            chunks += builder.build(id = id, displayName = "${category.displayNameZh} ($id)")
        }
        return chunks
    }

    /**
     * Parses a Wavefront `.obj` string into one or more [SpatialMeshChunkData] chunks,
     * automatically splitting by `o` / `g` group headers and mapping names to [SemanticCategory].
     * Triangles whose longest edge exceeds [maxEdgeLength] meters are automatically subdivided
     * for crisp vertex-color painting.
     */
    fun parseObjMesh(
        objText: String,
        defaultChunkId: String = "custom_obj",
        maxEdgeLength: Float = 0.14f,
    ): List<SpatialMeshChunkData> {
        val rawPositions = mutableListOf<Vec3f>()
        // Material groups such as "wood" may restart under each OBJ object. Keep
        // their ownership, while retaining historical IDs for unambiguous names.
        data class Group(val parent: String, val name: String)
        val groups = linkedMapOf<Group, MutableList<Triple<Int, Int, Int>>>()
        var currentGroup = Group(defaultChunkId, defaultChunkId)
        val separator = Regex("\\s+")

        for (rawLine in objText.lineSequence()) {
            val line = rawLine.substringBefore('#').trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val parts = line.split(separator)
            when (parts[0]) {
                "o", "g" -> {
                    val name = parts.drop(1).joinToString("_")
                    currentGroup = if (parts[0] == "o") {
                        val obj = name.ifBlank { defaultChunkId }
                        Group(obj, obj)
                    } else Group(currentGroup.parent, name.ifBlank { currentGroup.parent })
                }
                "v" -> {
                    if (parts.size >= 4) {
                        rawPositions += Vec3f(
                            parts[1].toFloat(),
                            parts[2].toFloat(),
                            parts[3].toFloat(),
                        )
                    }
                }
                "f" -> {
                    if (parts.size >= 4) {
                        val faceIndices = parts.drop(1).mapNotNull { token ->
                            val idxStr = token.substringBefore('/')
                            val rawIdx = idxStr.toIntOrNull() ?: return@mapNotNull null
                            if (rawIdx > 0) rawIdx - 1 else rawPositions.size + rawIdx
                        }
                        if (faceIndices.size >= 3) {
                            val tris = groups.getOrPut(currentGroup) { mutableListOf() }
                            for (k in 1 until faceIndices.size - 1) {
                                tris += Triple(faceIndices[0], faceIndices[k], faceIndices[k + 1])
                            }
                        }
                    }
                }
            }
        }

        val result = mutableListOf<SpatialMeshChunkData>()
        val usedIds = HashSet<String>()
        for ((group, triangles) in groups) {
            if (triangles.isEmpty()) continue
            val groupName = group.name
            val direct = SemanticCategory.fromTagString(groupName)
            val category = if (direct == SemanticCategory.OTHER) SemanticCategory.fromTagString(group.parent) else direct
            val builder = SubdividedMeshBuilder(category)
            for ((i0, i1, i2) in triangles) {
                if (i0 !in rawPositions.indices || i1 !in rawPositions.indices || i2 !in rawPositions.indices) {
                    continue
                }
                builder.addSubdividedTriangle(
                    rawPositions[i0],
                    rawPositions[i1],
                    rawPositions[i2],
                    maxEdgeLength,
                )
            }
            if (builder.vertexCount > 0) {
                val base = "obj_${groupName.lowercase()}"
                var id = base
                var number = 1
                while (!usedIds.add(id)) id = "${base}_${++number}"
                result += builder.build(
                    id = id,
                    displayName = "${category.displayNameZh} ($groupName)",
                )
            }
        }
        return result
    }
}

/**
 * Reusable geometry builder that generates uniformly subdivided quads, boxes, cylinders,
 * and subdivided arbitrary triangles with accurate normals and crisp structural contour lines.
 */
class SubdividedMeshBuilder(private val defaultCategory: SemanticCategory) {
    private val positions = ArrayList<Float>(1024)
    private val normals = ArrayList<Float>(1024)
    private val indices = ArrayList<Int>(2048)
    private val semantics = ArrayList<SemanticCategory>(512)
    private val contourEdges = ArrayList<Int>(256)
    private val divisions = ArrayList<Int>()
    private var refinedFaces = 0

    val vertexCount: Int
        get() = positions.size / 3

    fun addVertex(p: Vec3f, n: Vec3f, category: SemanticCategory = defaultCategory): Int {
        val idx = vertexCount
        positions.add(p.x)
        positions.add(p.y)
        positions.add(p.z)
        normals.add(n.x)
        normals.add(n.y)
        normals.add(n.z)
        semantics.add(category)
        return idx
    }

    /**
     * Adds a subdivided rectangular panel defined by [origin] (corner), [uAxis] (full width vector),
     * and [vAxis] (full height vector). Outward normal is `normalize(uAxis x vAxis)`.
     */
    fun addSubdividedQuad(
        origin: Vec3f,
        uAxis: Vec3f,
        vAxis: Vec3f,
        stepMeters: Float,
        category: SemanticCategory = defaultCategory,
        emitBorderContour: Boolean = true,
    ) {
        val uLen = uAxis.length()
        val vLen = vAxis.length()
        if (uLen < 1e-4f || vLen < 1e-4f) return

        val cols = max(1, ceil(uLen / stepMeters).toInt())
        val rows = max(1, ceil(vLen / stepMeters).toInt())
        val normal = uAxis.cross(vAxis).normalized()

        val baseIndex = vertexCount
        for (r in 0..rows) {
            val tv = r.toFloat() / rows
            for (c in 0..cols) {
                val tu = c.toFloat() / cols
                val pos = origin + (uAxis * tu) + (vAxis * tv)
                addVertex(pos, normal, category)
            }
        }

        val stride = cols + 1
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val i00 = baseIndex + r * stride + c
                val i10 = i00 + 1
                val i01 = i00 + stride
                val i11 = i01 + 1
                indices.add(i00)
                indices.add(i10)
                indices.add(i11)

                indices.add(i00)
                indices.add(i11)
                indices.add(i01)
            }
        }

        if (emitBorderContour) {
            // Outer border edges of the quad for crisp architectural outlines
            for (c in 0 until cols) {
                contourEdges.add(baseIndex + c)
                contourEdges.add(baseIndex + c + 1)
                contourEdges.add(baseIndex + rows * stride + c)
                contourEdges.add(baseIndex + rows * stride + c + 1)
            }
            for (r in 0 until rows) {
                contourEdges.add(baseIndex + r * stride)
                contourEdges.add(baseIndex + (r + 1) * stride)
                contourEdges.add(baseIndex + r * stride + cols)
                contourEdges.add(baseIndex + (r + 1) * stride + cols)
            }
        }
    }

    /**
     * Adds an axis-aligned 3D box centered at [center] with full dimensions [size],
     * subdivided uniformly on all 6 outward-facing faces.
     */
    fun addBox(
        center: Vec3f,
        size: Vec3f,
        stepMeters: Float,
        category: SemanticCategory = defaultCategory,
        skipBottom: Boolean = false,
    ) {
        val hx = size.x * 0.5f
        val hy = size.y * 0.5f
        val hz = size.z * 0.5f

        val minX = center.x - hx
        val maxX = center.x + hx
        val minY = center.y - hy
        val maxY = center.y + hy
        val minZ = center.z - hz
        val maxZ = center.z + hz

        val dx = Vec3f(size.x, 0f, 0f)
        val dy = Vec3f(0f, size.y, 0f)
        val dz = Vec3f(0f, 0f, size.z)

        // +Y Top
        addSubdividedQuad(Vec3f(minX, maxY, maxZ), dx, dz * -1f, stepMeters, category)
        // -Y Bottom
        if (!skipBottom) {
            addSubdividedQuad(Vec3f(minX, minY, minZ), dx, dz, stepMeters, category)
        }
        // +Z Front
        addSubdividedQuad(Vec3f(minX, minY, maxZ), dx, dy, stepMeters, category)
        // -Z Back
        addSubdividedQuad(Vec3f(maxX, minY, minZ), dx * -1f, dy, stepMeters, category)
        // +X Right
        addSubdividedQuad(Vec3f(maxX, minY, maxZ), dz * -1f, dy, stepMeters, category)
        // -X Left
        addSubdividedQuad(Vec3f(minX, minY, minZ), dz, dy, stepMeters, category)
    }

    /**
     * Adds a vertical tapered cylinder / frustum (ideal for lampshades & stands).
     */
    fun addCylinderFrustum(
        bottomCenter: Vec3f,
        bottomRadius: Float,
        topRadius: Float,
        height: Float,
        radialSegments: Int,
        heightSegments: Int,
        category: SemanticCategory = defaultCategory,
    ) {
        val baseIndex = vertexCount
        val twoPi = (Math.PI * 2.0).toFloat()
        for (h in 0..heightSegments) {
            val tv = h.toFloat() / heightSegments
            val y = bottomCenter.y + height * tv
            val radius = bottomRadius + (topRadius - bottomRadius) * tv
            for (s in 0..radialSegments) {
                val angle = twoPi * s / radialSegments
                val cosA = kotlin.math.cos(angle)
                val sinA = kotlin.math.sin(angle)
                val pos = Vec3f(
                    bottomCenter.x + radius * cosA,
                    y,
                    bottomCenter.z + radius * sinA,
                )
                val slopeY = (bottomRadius - topRadius) / max(height, 1e-4f)
                val n = Vec3f(cosA, slopeY, sinA).normalized()
                addVertex(pos, n, category)
            }
        }

        val stride = radialSegments + 1
        for (h in 0 until heightSegments) {
            for (s in 0 until radialSegments) {
                val i00 = baseIndex + h * stride + s
                val i10 = i00 + 1
                val i01 = i00 + stride
                val i11 = i01 + 1
                indices.add(i00)
                indices.add(i01)
                indices.add(i11)

                indices.add(i00)
                indices.add(i11)
                indices.add(i10)
            }
        }
        // Top & bottom ring contours
        for (s in 0 until radialSegments) {
            contourEdges.add(baseIndex + s)
            contourEdges.add(baseIndex + s + 1)
            contourEdges.add(baseIndex + heightSegments * stride + s)
            contourEdges.add(baseIndex + heightSegments * stride + s + 1)
        }

        // Intermediate horizontal rings on tall cylinders (e.g. floor lamp stem) so slender
        // obstacles remain clearly visible from every angle and height.
        if (height > 0.40f && heightSegments >= 2) {
            val ringStep = max(1, heightSegments / max(2, (height / 0.32f).toInt()))
            var h = ringStep
            while (h < heightSegments) {
                val rowBase = baseIndex + h * stride
                for (s in 0 until radialSegments) {
                    contourEdges.add(rowBase + s)
                    contourEdges.add(rowBase + s + 1)
                }
                h += ringStep
            }
        }

        // Vertical meridian ribs around the cylinder circumference so poles/stems/shades
        // always have crisp silhouette outlines against the pure-white room.
        val ribCount = if (radialSegments >= 12) 6 else 4
        val emittedRibs = HashSet<Int>(ribCount)
        for (k in 0 until ribCount) {
            val seg = (k * radialSegments / ribCount).coerceIn(0, radialSegments - 1)
            if (emittedRibs.add(seg)) {
                for (h in 0 until heightSegments) {
                    contourEdges.add(baseIndex + h * stride + seg)
                    contourEdges.add(baseIndex + (h + 1) * stride + seg)
                }
            }
        }
    }

    /**
     * Subdivides a single arbitrary triangle uniformly until edge lengths are <= [maxEdgeLength].
     */
    fun addSubdividedTriangle(
        a: Vec3f,
        b: Vec3f,
        c: Vec3f,
        maxEdgeLength: Float,
        category: SemanticCategory = defaultCategory,
    ) {
        val ab = (b - a).length()
        val bc = (c - b).length()
        val ca = (a - c).length()
        val longest = max(ab, max(bc, ca))
        val subdivisions = max(1, ceil(longest / maxEdgeLength).toInt()).coerceAtMost(6)
        val normal = (b - a).cross(c - a).normalized()

        divisions.add(subdivisions)
        refinedFaces += subdivisions * subdivisions
        if (subdivisions == 1) {
            val i0 = addVertex(a, normal, category)
            val i1 = addVertex(b, normal, category)
            val i2 = addVertex(c, normal, category)
            indices.add(i0)
            indices.add(i1)
            indices.add(i2)
            return
        }

        // Barycentric triangular grid
        val rowStarts = IntArray(subdivisions + 1)
        for (row in 0..subdivisions) {
            rowStarts[row] = vertexCount
            val colsInRow = subdivisions - row
            for (col in 0..colsInRow) {
                val u = col.toFloat() / subdivisions
                val v = row.toFloat() / subdivisions
                val w = 1f - u - v
                val pos = Vec3f(
                    a.x * w + b.x * u + c.x * v,
                    a.y * w + b.y * u + c.y * v,
                    a.z * w + b.z * u + c.z * v,
                )
                addVertex(pos, normal, category)
            }
        }

        for (row in 0 until subdivisions) {
            val cols = subdivisions - row
            val currStart = rowStarts[row]
            val nextStart = rowStarts[row + 1]
            for (col in 0 until cols) {
                val v0 = currStart + col
                val v1 = currStart + col + 1
                val v2 = nextStart + col
                indices.add(v0)
                indices.add(v1)
                indices.add(v2)
                if (col < cols - 1) {
                    val v3 = nextStart + col + 1
                    indices.add(v1)
                    indices.add(v3)
                    indices.add(v2)
                }
            }
        }
    }

    fun build(id: String, displayName: String): SpatialMeshChunkData {
        val mesh = SpatialMeshChunkData(
            id = id,
            displayName = displayName,
            positions = positions.toFloatArray(),
            normals = normals.toFloatArray(),
            indices = indices.toIntArray(),
            vertexSemantics = semantics.toTypedArray(),
            primaryCategory = defaultCategory,
            contourEdges = contourEdges.toIntArray(),
        )
        // Only the original triangles know that a 2-segment and a 3-segment edge are
        // the same edge. Retain the existing refined vertex order and room identity.
        if (divisions.size < 2 || refinedFaces != mesh.triangleCount || divisions.all { it == divisions[0] }) return mesh
        return SurfaceAnalysis.inheritRegions(mesh, divisions)
    }
}
