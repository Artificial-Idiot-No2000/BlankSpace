package com.blankcanvas.spatial.core.paint

import com.blankcanvas.spatial.core.mesh.PaintColor
import com.blankcanvas.spatial.core.mesh.PigmentLight
import com.blankcanvas.spatial.core.mesh.SemanticCategory
import com.blankcanvas.spatial.core.mesh.SemanticHudGroup
import com.blankcanvas.spatial.core.mesh.SpatialMeshChunkData
import com.blankcanvas.spatial.core.mesh.Vec3f
import java.nio.ByteBuffer
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Runtime paintable spatial mesh chunk holding:
 * - Static geometry + 3D [SpatialHashGrid]
 * - Per-vertex sRGB + coverage bytes, decoded only in the GPU upload copy
 * - Per-vertex territory ownership (`0=Unpainted, 1=Player, 2=AI`)
 * - Exact precomputed per-vertex geometric surface area weights (`1/3` of each incident triangle's area)
 *   enabling O(1) incremental player/AI/semantic area updates on every painted vertex.
 */
class PaintableChunk(
    raw: SpatialMeshChunkData,
) {
    val data = com.blankcanvas.spatial.core.mesh.SurfaceAnalysis.prepare(raw)
    // Identity of the SDK conversion we already prepared. Seams may have duplicated vertices.
    internal val sourceObservation = java.lang.ref.WeakReference(raw)
    internal val regions = requireNotNull(data.regions)
    internal val geometryFingerprint by lazy {
        val coords = raw.positions
        var hash = 1125899906842597L
        // Vertices are indexed in the save file. Even a reordered mesh needs confirmation.
        for (f in coords) hash = 31L * hash + kotlin.math.round(f * 1000f).toLong()
        "${raw.vertexCount}:$hash:${raw.indices.contentHashCode()}"
    }
    internal val roomZones by lazy { com.blankcanvas.spatial.core.mesh.RoomPartition.prepare(this) }
    internal var pristine = true
        private set
    val id: String = data.id
    val displayName: String = data.displayName
    val primaryCategory: SemanticCategory = data.primaryCategory
    val vertexCount: Int = data.vertexCount
    val triangleCount: Int = data.triangleCount

    // Fine strokes, AI splats and object fills use the ray BVH. Only the legacy point-brush
    // API needs a vertex grid, so don't allocate a second index for every scanned tile.
    val spatialHash: SpatialHashGrid by lazy {
        SpatialHashGrid().apply { buildFromPositions(data.positions) }
    }

    /** Flat-array BVH accelerating exact Möller–Trumbore raycasts by 50x–200x. */
    val rayBvh: ChunkRayBvh = ChunkRayBvh(data.positions, data.indices)

    /** Axis-aligned bounding box in world coordinates for fast ray-chunk culling. */
    val boundsMin: Vec3f
    val boundsMax: Vec3f

    /**
     * Spatial scan materialization sweep progress in `[0f..1f]`.
     * While `< 1f`, a luminous blueprint-cyan sweep band rises across the newly scanned object
     * before settling into crisp pure paper white.
     */
    @Volatile
    var scanRevealProgress: Float = 1.0f
        private set

    /** Per-vertex RGBA bytes `[r0, g0, b0, a0, r1, g1, b1, a1, ...]` uploaded to GPU Stream 1. */
    private val colorBytes: ByteArray = ByteArray(vertexCount * 4)

    /** Per-vertex ownership: [PaintOwner.UNPAINTED], [PaintOwner.PLAYER], or [PaintOwner.AI]. */
    private val owners: ByteArray = ByteArray(vertexCount)

    // Rendering also clears isDirty, so snapshot reuse must track paint changes independently.
    private var cachedBaseCoat: ChunkPaintSnapshot? = null
    private var baseCoatChanged = false

    internal fun snapshotBaseCoat(): ChunkPaintSnapshot? {
        if (baseCoatChanged) {
            val records = exportSparseSnapshot()
            cachedBaseCoat = if (records.isEmpty()) null else ChunkPaintSnapshot(id, records)
            baseCoatChanged = false
        }
        return cachedBaseCoat
    }

    internal fun restoreBaseCoat(snapshot: ChunkPaintSnapshot?) {
        if (!baseCoatChanged && cachedBaseCoat === snapshot) return
        if (snapshot == null) resetToWhite() else applySparseSnapshot(snapshot.vertices)
        cachedBaseCoat = snapshot
        baseCoatChanged = false
    }

    /** Exact geometric area contribution (`m²`) of each vertex = sum(triangleArea / 3). */
    private val vertexAreaWeights: FloatArray = FloatArray(vertexCount)

    /** True only for vertices belonging to large flat horizontal furniture tops (never plant leaves!). */
    private val largeFlatTopMask: BooleanArray = BooleanArray(vertexCount)

    /** Total geometric surface area (`m²`) of this chunk. */
    val totalArea: Float

    var playerArea: Float = 0f
        private set

    var aiArea: Float = 0f
        private set

    private val totalAreaByGroup = FloatArray(SemanticHudGroup.entries.size)
    private val playerAreaByGroup = FloatArray(SemanticHudGroup.entries.size)
    private val aiAreaByGroup = FloatArray(SemanticHudGroup.entries.size)

    @Volatile
    var isDirty: Boolean = true
        private set

    init {
        val (minB, maxB) = data.computeBounds()
        boundsMin = minB
        boundsMax = maxB

        // Initialize all vertices to crisp bleached white
        val wr = PaintColor.WHITE.toRByte()
        val wg = PaintColor.WHITE.toGByte()
        val wb = PaintColor.WHITE.toBByte()
        val wa = PaintColor.WHITE.toAByte()
        for (v in 0 until vertexCount) {
            val base = v * 4
            colorBytes[base] = wr
            colorBytes[base + 1] = wg
            colorBytes[base + 2] = wb
            colorBytes[base + 3] = wa
        }

        // Precompute exact triangle areas: A_i = 0.5 * |(v1 - v0) x (v2 - v0)|
        val pos = data.positions
        val idx = data.indices
        var sumArea = 0f
        var t = 0
        while (t + 2 < idx.size) {
            val i0 = idx[t]
            val i1 = idx[t + 1]
            val i2 = idx[t + 2]
            if (i0 in 0 until vertexCount && i1 in 0 until vertexCount && i2 in 0 until vertexCount) {
                val p0 = i0 * 3
                val p1 = i1 * 3
                val p2 = i2 * 3
                val ux = pos[p1] - pos[p0]
                val uy = pos[p1 + 1] - pos[p0 + 1]
                val uz = pos[p1 + 2] - pos[p0 + 2]
                val vx = pos[p2] - pos[p0]
                val vy = pos[p2 + 1] - pos[p0 + 1]
                val vz = pos[p2 + 2] - pos[p0 + 2]
                val cx = uy * vz - uz * vy
                val cy = uz * vx - ux * vz
                val cz = ux * vy - uy * vx
                val crossLen = sqrt(cx * cx + cy * cy + cz * cz)
                val triArea = 0.5f * crossLen
                if (triArea >= 0.015f && crossLen > 1e-5f && (cy / crossLen) > 0.94f) {
                    val my = (pos[p0 + 1] + pos[p1 + 1] + pos[p2 + 1]) / 3f
                    if (my in 0.34f..1.48f) {
                        largeFlatTopMask[i0] = true
                        largeFlatTopMask[i1] = true
                        largeFlatTopMask[i2] = true
                    }
                }
                if (triArea > 0f) {
                    val share = triArea / 3f
                    vertexAreaWeights[i0] += share
                    vertexAreaWeights[i1] += share
                    vertexAreaWeights[i2] += share
                    sumArea += triArea
                }
            }
            t += 3
        }
        totalArea = sumArea

        // Accumulate total area per semantic HUD group
        for (v in 0 until vertexCount) {
            val groupIdx = data.vertexSemantics[v].hudGroup.ordinal
            totalAreaByGroup[groupIdx] += vertexAreaWeights[v]
        }
    }

    fun getOwner(vertexIndex: Int): Byte = owners[vertexIndex]

    fun getVertexColorArgb(vertexIndex: Int): Int {
        val base = vertexIndex * 4
        val r = colorBytes[base].toInt() and 0xFF
        val g = colorBytes[base + 1].toInt() and 0xFF
        val b = colorBytes[base + 2].toInt() and 0xFF
        val a = colorBytes[base + 3].toInt() and 0xFF
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun getVertexPosition(vertexIndex: Int): Vec3f {
        val base = vertexIndex * 3
        return Vec3f(data.positions[base], data.positions[base + 1], data.positions[base + 2])
    }

    internal fun faceCategory(face: Int) = regions.category(face)

    internal fun paintIndices(indices: IntArray, color: PaintColor, owner: Byte,
                              finish: SurfaceFinish = SurfaceFinish.FLAT): Int {
        var changed = 0
        for (v in indices) {
            val pigment = if (owner == PaintOwner.UNPAINTED) color else finish.pigment(data, v, color)
            if (owners[v] == owner && getVertexColorArgb(v) == pigment.toArgbInt()) continue
            applyVertexPaint(v, pigment, owner, 1f)
            changed++
        }
        if (changed > 0) isDirty = true
        return changed
    }

    fun getVertexSemantic(vertexIndex: Int): SemanticCategory = data.vertexSemantics[vertexIndex]

    fun getTotalAreaForGroup(group: SemanticHudGroup): Float = totalAreaByGroup[group.ordinal]
    fun getPlayerAreaForGroup(group: SemanticHudGroup): Float = playerAreaByGroup[group.ordinal]
    fun getAiAreaForGroup(group: SemanticHudGroup): Float = aiAreaByGroup[group.ordinal]

    /**
     * Paints vertices within [queryRadius] around [impactPos] using [brushRule].
     * Returns the number of vertices modified.
     */
    fun paintAtPoint(
        impactPos: Vec3f,
        baseRadius: Float,
        queryRadius: Float,
        color: PaintColor,
        owner: Byte,
        brushRule: BrushRule,
        random: Random,
        scratchIndices: MutableList<Int>,
    ): Int {
        if (!intersectsSphereAabb(impactPos, queryRadius)) return 0
        scratchIndices.clear()
        spatialHash.queryRadius(impactPos, queryRadius, data.positions, scratchIndices)
        if (scratchIndices.isEmpty()) return 0

        var modified = 0
        val pos = data.positions
        for (i in 0 until scratchIndices.size) {
            val vIdx = scratchIndices[i]
            val pBase = vIdx * 3
            val vPos = Vec3f(pos[pBase], pos[pBase + 1], pos[pBase + 2])
            val strength = brushRule.evaluateStrength(impactPos, vPos, baseRadius, random)
            if (strength > 0.05f) {
                applyVertexPaint(vIdx, color, owner, strength)
                modified++
            }
        }
        if (modified > 0) {
            isDirty = true
        }
        return modified
    }

    /**
     * Fallback for sparse large triangles (e.g. high ceilings or walls whose vertices exceed
     * the brush radius): paints up to [maxCount] nearest vertices within [searchRadius].
     */
    fun paintNearestVertices(
        impactPos: Vec3f,
        searchRadius: Float,
        color: PaintColor,
        owner: Byte,
        scratchIndices: MutableList<Int>,
        maxCount: Int = 3,
    ): Int {
        if (!intersectsSphereAabb(impactPos, searchRadius)) return 0
        scratchIndices.clear()
        spatialHash.queryRadius(impactPos, searchRadius, data.positions, scratchIndices)
        if (scratchIndices.isEmpty()) return 0

        val pos = data.positions
        scratchIndices.sortBy { vIdx ->
            val pBase = vIdx * 3
            val dx = pos[pBase] - impactPos.x
            val dy = pos[pBase + 1] - impactPos.y
            val dz = pos[pBase + 2] - impactPos.z
            dx * dx + dy * dy + dz * dz
        }

        val count = minOf(maxCount, scratchIndices.size)
        for (i in 0 until count) {
            applyVertexPaint(scratchIndices[i], color, owner, 1.0f)
        }
        isDirty = true
        return count
    }

    /**
     * One-click semantic fill: paints every vertex matching [targetCategory] in this chunk.
     */
    @JvmOverloads
    fun paintBySemantic(
        targetCategory: SemanticCategory,
        color: PaintColor,
        owner: Byte,
        finish: SurfaceFinish = SurfaceFinish.FLAT,
    ): Int {
        var modified = 0
        val semantics = data.vertexSemantics
        for (v in 0 until vertexCount) {
            if (semantics[v] == targetCategory && vertexAreaWeights[v] > 0f) {
                val pigment = if (owner == PaintOwner.UNPAINTED) color else finish.pigment(data, v, color)
                if (owners[v] == owner && getVertexColorArgb(v) == pigment.toArgbInt()) continue
                applyVertexPaint(v, pigment, owner, 1.0f)
                modified++
            }
        }
        if (modified > 0) {
            isDirty = true
        }
        return modified
    }

    /**
     * Paints the entire chunk regardless of vertex category (used when tapping an isolated furniture object).
     */
    fun paintWholeChunk(color: PaintColor, owner: Byte): Int {
        if (vertexCount == 0) return 0
        for (v in 0 until vertexCount) {
            applyVertexPaint(v, color, owner, 1.0f)
        }
        isDirty = true
        return vertexCount
    }

    /**
     * Restores every vertex in this chunk to pure bleached white and resets area counters.
     */
    fun resetToWhite() {
        pristine = true
        cachedBaseCoat = null
        baseCoatChanged = false
        val wr = PaintColor.WHITE.toRByte()
        val wg = PaintColor.WHITE.toGByte()
        val wb = PaintColor.WHITE.toBByte()
        val wa = PaintColor.WHITE.toAByte()
        for (v in 0 until vertexCount) {
            val base = v * 4
            colorBytes[base] = wr
            colorBytes[base + 1] = wg
            colorBytes[base + 2] = wb
            colorBytes[base + 3] = wa
            owners[v] = PaintOwner.UNPAINTED
        }
        playerArea = 0f
        aiArea = 0f
        playerAreaByGroup.fill(0f)
        aiAreaByGroup.fill(0f)
        isDirty = true
    }

    /**
     * Restores a sparse list of painted vertices from a saved JSON snapshot.
     */
    fun applySparseSnapshot(entries: List<PaintedVertexRecord>) {
        resetToWhite()
        data.forSavedColors(entries) { v, entry ->
            val color = PaintColor.fromArgb(entry.argb)
            applyVertexPaint(v, color, entry.owner, 1.0f)
        }
        isDirty = true
    }

    /** Collects sparse non-white vertex records for compact JSON snapshot export. */
    fun exportSparseSnapshot(): List<PaintedVertexRecord> {
        val result = ArrayList<PaintedVertexRecord>()
        val whiteArgb = PaintColor.WHITE.toArgbInt()
        for (v in 0 until vertexCount) {
            val owner = owners[v]
            val argb = getVertexColorArgb(v)
            if (owner != PaintOwner.UNPAINTED || argb != whiteArgb) {
                result.add(PaintedVertexRecord(regions.seams?.saveIndex(v) ?: v, owner, argb))
            }
        }
        return result
    }

    /**
     * Copies per-vertex RGBA colors into the GPU upload [ByteBuffer].
     * Unpainted vertices receive subtle directional plaster shading based on surface normal so
     * curved surfaces (cylinders, rounded furniture, pillars) retain crisp 3D depth instead of
     * blending flatly into white walls.
     */
    fun setScanRevealProgress(progress: Float) {
        val clamped = progress.coerceIn(0f, 1f)
        if (kotlin.math.abs(clamped - scanRevealProgress) > 0.004f || (clamped >= 0.999f && scanRevealProgress < 1f)) {
            scanRevealProgress = clamped
            isDirty = true
        }
    }

    fun markDirty() {
        isDirty = true
    }

    fun writeColorBytes(
        buffer: ByteBuffer,
        style: com.blankcanvas.spatial.core.mesh.WorldVisualStyle = com.blankcanvas.spatial.core.mesh.WorldVisualStyle.PURE_WHITE_INK,
        scanVeilMode: Boolean = false,
    ) {
        val normals = data.normals
        val positions = data.positions
        val semantics = data.vertexSemantics
        val reveal = scanRevealProgress
        val revealing = reveal < 0.995f
        val minY = boundsMin.y
        val invHeight = 1f / (boundsMax.y - minY).coerceAtLeast(0.15f)

        val groupHash = (data.sourceGroupId.hashCode() * 31) xor id.hashCode()
        for (v in 0 until vertexCount) {
            writeSingleVertexColor(v, buffer, style, scanVeilMode, groupHash)
        }
    }

    /** Writes 4 RGBA bytes for a single vertex [v] into [buffer] (used by 4-zone textured batching). */
    fun writeSingleVertexColor(
        v: Int,
        buffer: ByteBuffer,
        style: com.blankcanvas.spatial.core.mesh.WorldVisualStyle = com.blankcanvas.spatial.core.mesh.WorldVisualStyle.PURE_WHITE_INK,
        scanVeilMode: Boolean = false,
        groupHash: Int = (data.sourceGroupId.hashCode() * 31) xor id.hashCode(),
        backgroundOnly: Boolean = false,
    ) {
        val normals = data.normals
        val positions = data.positions
        val semantics = data.vertexSemantics
        val reveal = if(backgroundOnly) 1f else scanRevealProgress
        val revealing = reveal < 0.995f
        val minY = boundsMin.y
        val invHeight = 1f / (boundsMax.y - minY).coerceAtLeast(0.15f)
        val cBase = v * 4
        if ((backgroundOnly || owners[v] == PaintOwner.UNPAINTED) && v * 3 + 2 < normals.size) {
            if (!scanVeilMode && data.atelier?.write(v, buffer, style) == true) return
            val nBase = v * 3
            val px = positions[nBase]
            val py = positions[nBase + 1]
            val pz = positions[nBase + 2]
            val nx = normals[nBase]
            val ny = normals[nBase + 1]
            val nz = normals[nBase + 2]
            var rf: Float
            var gf: Float
            var bf: Float

            if (scanVeilMode) {
                val ndotl = (nx * 0.35f + ny * 0.85f + nz * 0.40f).coerceIn(-1f, 1f)
                val sheen = 0.84f + ndotl * 0.16f
                rf = com.blankcanvas.spatial.core.mesh.WorldVisualStyle.SCAN_VEIL_R * sheen * 255f
                gf = com.blankcanvas.spatial.core.mesh.WorldVisualStyle.SCAN_VEIL_G * sheen * 255f
                bf = com.blankcanvas.spatial.core.mesh.WorldVisualStyle.SCAN_VEIL_B * sheen * 255f
            } else {
                val cat = if (v < semantics.size) semantics[v] else primaryCategory
                val (sr, sg, sb) = style.shadeUnpaintedVertex(
                    px = px,
                    py = py,
                    pz = pz,
                    nx = nx,
                    ny = ny,
                    nz = nz,
                    category = cat,
                    groupHash = groupHash,
                    isLargeFlatTop = largeFlatTopMask[v],
                )
                rf = sr.toFloat()
                gf = sg.toFloat()
                bf = sb.toFloat()
            }

            if (revealing) {
                val hNorm = ((positions[nBase + 1] - minY) * invHeight).coerceIn(0f, 1f)
                val bandDist = kotlin.math.abs(hNorm - reveal)
                val bandGlow = (1f - bandDist / 0.34f).coerceIn(0f, 1f)
                val tailTint = (1f - reveal) * 0.48f
                val mix = (bandGlow * 0.95f + tailTint).coerceIn(0f, 0.98f)
                rf = rf * (1f - mix) + 120f * mix
                gf = gf * (1f - mix) + 248f * mix
                bf = bf * (1f - mix) + 255f * mix
            }

            buffer.put(rf.toInt().coerceIn(0, 255).toByte())
            buffer.put(gf.toInt().coerceIn(0, 255).toByte())
            buffer.put(bf.toInt().coerceIn(0, 255).toByte())
            buffer.put(255.toByte())
        } else {
            buffer.put(PigmentLight.channel(colorBytes[cBase]))
            buffer.put(PigmentLight.channel(colorBytes[cBase + 1]))
            buffer.put(PigmentLight.channel(colorBytes[cBase + 2]))
            buffer.put(colorBytes[cBase + 3])
        }
    }

    fun clearDirty() {
        isDirty = false
    }

    /**
     * Picks a candidate unpainted or player-owned vertex in this chunk for AI Spirit navigation.
     */
    fun findPreferredAiTarget(random: Random): Vec3f? {
        if (vertexCount == 0) return null
        // Sample up to 24 random vertices and prefer unpainted or player-owned targets
        var fallback: Vec3f? = null
        repeat(24) {
            val idx = random.nextInt(vertexCount)
            val owner = owners[idx]
            val pos = getVertexPosition(idx)
            if (pos.y in 0.05f..2.25f) {
                if (owner != PaintOwner.AI) return pos
                fallback = pos
            }
        }
        return fallback
    }

    private fun applyVertexPaint(
        vertexIndex: Int,
        color: PaintColor,
        newOwner: Byte,
        strength: Float,
    ) {
        val base = vertexIndex * 4
        pristine = false
        baseCoatChanged = true
        if (strength >= 0.99f) {
            colorBytes[base] = color.toRByte()
            colorBytes[base + 1] = color.toGByte()
            colorBytes[base + 2] = color.toBByte()
            colorBytes[base + 3] = color.toAByte()
        } else {
            val curR = (colorBytes[base].toInt() and 0xFF) / 255f
            val curG = (colorBytes[base + 1].toInt() and 0xFF) / 255f
            val curB = (colorBytes[base + 2].toInt() and 0xFF) / 255f
            val inv = 1f - strength
            colorBytes[base] = ((curR * inv + color.r * strength).coerceIn(0f, 1f) * 255f + 0.5f).toInt().toByte()
            colorBytes[base + 1] = ((curG * inv + color.g * strength).coerceIn(0f, 1f) * 255f + 0.5f).toInt().toByte()
            colorBytes[base + 2] = ((curB * inv + color.b * strength).coerceIn(0f, 1f) * 255f + 0.5f).toInt().toByte()
            colorBytes[base + 3] = 255.toByte()
        }

        val oldOwner = owners[vertexIndex]
        if (oldOwner != newOwner) {
            val weight = vertexAreaWeights[vertexIndex]
            val groupIdx = data.vertexSemantics[vertexIndex].hudGroup.ordinal
            when (oldOwner) {
                PaintOwner.PLAYER -> {
                    playerArea = (playerArea - weight).coerceAtLeast(0f)
                    playerAreaByGroup[groupIdx] = (playerAreaByGroup[groupIdx] - weight).coerceAtLeast(0f)
                }
                PaintOwner.AI -> {
                    aiArea = (aiArea - weight).coerceAtLeast(0f)
                    aiAreaByGroup[groupIdx] = (aiAreaByGroup[groupIdx] - weight).coerceAtLeast(0f)
                }
            }
            when (newOwner) {
                PaintOwner.PLAYER -> {
                    playerArea = (playerArea + weight).coerceAtMost(totalArea)
                    playerAreaByGroup[groupIdx] =
                        (playerAreaByGroup[groupIdx] + weight).coerceAtMost(totalAreaByGroup[groupIdx])
                }
                PaintOwner.AI -> {
                    aiArea = (aiArea + weight).coerceAtMost(totalArea)
                    aiAreaByGroup[groupIdx] =
                        (aiAreaByGroup[groupIdx] + weight).coerceAtMost(totalAreaByGroup[groupIdx])
                }
            }
            owners[vertexIndex] = newOwner
        }
    }

    private fun intersectsSphereAabb(center: Vec3f, radius: Float): Boolean {
        val closestX = center.x.coerceIn(boundsMin.x, boundsMax.x)
        val closestY = center.y.coerceIn(boundsMin.y, boundsMax.y)
        val closestZ = center.z.coerceIn(boundsMin.z, boundsMax.z)
        val dx = center.x - closestX
        val dy = center.y - closestY
        val dz = center.z - closestZ
        return dx * dx + dy * dy + dz * dz <= radius * radius
    }
}

internal inline fun SpatialMeshChunkData.forSavedColors(records: List<PaintedVertexRecord>,
                                                       action: (Int,PaintedVertexRecord) -> Unit) {
    val seams = regions?.seams
    val earlier = seams?.history!=null && records.any { seams.earlierOnly(it.vertexIndex) }
    for (record in records) forSavedVertex(record.vertexIndex,earlier) { action(it,record) }
}

data class PaintedVertexRecord(
    val vertexIndex: Int,
    val owner: Byte,
    val argb: Int,
)
