package com.blankcanvas.spatial.core.paint

import com.blankcanvas.spatial.core.mesh.PaintColor
import com.blankcanvas.spatial.core.mesh.SemanticCategory
import com.blankcanvas.spatial.core.mesh.SemanticHudGroup
import com.blankcanvas.spatial.core.mesh.SpatialMeshChunkData
import com.blankcanvas.spatial.core.mesh.Vec3f
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

data class SemanticAreaStat(
    val group: SemanticHudGroup,
    val totalAreaSqm: Float,
    val playerAreaSqm: Float,
    val aiAreaSqm: Float,
) {
    val playerPercent: Float
        get() = if (totalAreaSqm > 1e-4f) (playerAreaSqm / totalAreaSqm * 100f).coerceIn(0f, 100f) else 0f
    val aiPercent: Float
        get() = if (totalAreaSqm > 1e-4f) (aiAreaSqm / totalAreaSqm * 100f).coerceIn(0f, 100f) else 0f
}

data class PaintAreaStats(
    val totalAreaSqm: Float = 0f,
    val playerAreaSqm: Float = 0f,
    val aiAreaSqm: Float = 0f,
    val chunkCount: Int = 0,
    val totalVertices: Int = 0,
    val semanticStats: List<SemanticAreaStat> = emptyList(),
) {
    val playerPercent: Float
        get() = if (totalAreaSqm > 1e-4f) (playerAreaSqm / totalAreaSqm * 100f).coerceIn(0f, 100f) else 0f
    val aiPercent: Float
        get() = if (totalAreaSqm > 1e-4f) (aiAreaSqm / totalAreaSqm * 100f).coerceIn(0f, 100f) else 0f
    val paintedPercent: Float
        get() = (playerPercent + aiPercent).coerceIn(0f, 100f)
    val unpaintedPercent: Float
        get() = (100f - paintedPercent).coerceIn(0f, 100f)
}

data class MeshRaycastHit(
    val chunkId: String,
    val position: Vec3f,
    val normal: Vec3f,
    val distance: Float,
    val semanticCategory: SemanticCategory,
)

/**
 * Core painting engine orchestrating all [PaintableChunk]s, extensible [BrushRule]s,
 * semantic one-click filling, CPU fallback Möller–Trumbore raycasting, and live geometric area stats.
 */
class VertexPaintEngine(
    private val random: Random = Random.Default,
) {
    private val lock = Any()
    private val chunks = LinkedHashMap<String, PaintableChunk>()
    private val scratchIndices = ArrayList<Int>(256)

    // Fine surface paint canvas coverage overlay (6cm deduplicated 3D surface cells)
    private var fineOverlayPlayerSqm: Float = 0f
    private var fineOverlayAiSqm: Float = 0f
    private val fineOverlayPlayerByGroup = FloatArray(SemanticHudGroup.entries.size)
    private val fineOverlayAiByGroup = FloatArray(SemanticHudGroup.entries.size)

    private val customBrushRules = HashMap<BrushType, BrushRule>().apply {
        put(BrushType.PRECISION, PrecisionBrushRule)
        put(BrushType.SCATTER, ScatterBrushRule)
        put(BrushType.BOMB, PaintBombRule)
    }

    private val _areaStats = MutableStateFlow(PaintAreaStats())
    val areaStats: StateFlow<PaintAreaStats> = _areaStats.asStateFlow()

    /** Registers or overrides a [BrushRule] for open-source brush extensibility. */
    fun registerBrushRule(type: BrushType, rule: BrushRule) {
        synchronized(lock) {
            customBrushRules[type] = rule
        }
    }

    fun upsertChunk(meshData: SpatialMeshChunkData): PaintableChunk =
        upsertPreparedChunk(PaintableChunk(meshData))

    /** Registers a [PaintableChunk] already constructed (with BVH & SpatialHash) on a background worker. */
    fun upsertPreparedChunk(chunk: PaintableChunk): PaintableChunk = synchronized(lock) {
        chunks[chunk.id] = chunk
        recomputeGlobalStatsLocked()
        chunk
    }

    fun removeChunk(chunkId: String) = synchronized(lock) {
        if (chunks.remove(chunkId) != null) {
            recomputeGlobalStatsLocked()
        }
    }

    /**
     * Removes [sourceGroupId] AND every split spatial tile (`_t0.._tN`) sharing [sourceGroupId],
     * returning all removed chunk IDs so the renderer can destroy every associated entity.
     */
    fun removeChunksBySourceGroup(sourceGroupId: String): List<String> = synchronized(lock) {
        val removed = ArrayList<String>()
        val it = chunks.entries.iterator()
        while (it.hasNext()) {
            val (id, chunk) = it.next()
            if (id == sourceGroupId || chunk.data.sourceGroupId == sourceGroupId) {
                removed.add(id)
                it.remove()
            }
        }
        if (removed.isNotEmpty()) {
            recomputeGlobalStatsLocked()
        }
        removed
    }

    fun clearAll() = synchronized(lock) {
        chunks.clear()
        resetFineOverlayLocked()
        recomputeGlobalStatsLocked()
    }

    /** Synchronizes deduplicated 3D surface coverage from [SurfacePaintBuffer] into live stats. */
    fun syncFineSurfaceCoverage(buffer: SurfacePaintBuffer) = synchronized(lock) {
        fineOverlayPlayerSqm = buffer.playerFineAreaSqm
        fineOverlayAiSqm = buffer.aiFineAreaSqm
        for (group in SemanticHudGroup.entries) {
            val idx = group.ordinal
            fineOverlayPlayerByGroup[idx] = buffer.getPlayerFineAreaForGroup(group)
            fineOverlayAiByGroup[idx] = buffer.getAiFineAreaForGroup(group)
        }
        recomputeGlobalStatsLocked()
    }

    fun snapshotChunks(): List<PaintableChunk> = synchronized(lock) {
        chunks.values.toList()
    }

    fun getChunk(chunkId: String): PaintableChunk? = synchronized(lock) {
        chunks[chunkId]
    }

    /**
     * Paints around world position [impactPos] across all intersecting chunks.
     * Returns total vertices modified.
     */
    fun paintAtPoint(
        impactPos: Vec3f,
        brushSize: BrushSize,
        brushType: BrushType,
        color: PaintColor,
        owner: Byte,
        radiusMultiplier: Float = 1.0f,
    ): Int = synchronized(lock) {
        val baseRadius = brushSize.radiusMeters * radiusMultiplier
        val queryRadius = when (brushType) {
            BrushType.PRECISION -> baseRadius
            BrushType.SCATTER -> baseRadius * 1.45f
            BrushType.BOMB -> baseRadius * 2.15f
        }
        val rule = customBrushRules[brushType] ?: PrecisionBrushRule
        var totalModified = 0
        for (chunk in chunks.values) {
            totalModified += chunk.paintAtPoint(
                impactPos = impactPos,
                baseRadius = baseRadius,
                queryRadius = queryRadius,
                color = color,
                owner = owner,
                brushRule = rule,
                random = random,
                scratchIndices = scratchIndices,
            )
        }
        if (totalModified == 0) {
            // Fallback for sparse surfaces (e.g. ceiling/tall curtain triangles wider than brush radius)
            val fallbackRadius = max(queryRadius * 4.5f, 1.80f)
            for (chunk in chunks.values) {
                val hitCount = chunk.paintNearestVertices(
                    impactPos = impactPos,
                    searchRadius = fallbackRadius,
                    color = color,
                    owner = owner,
                    scratchIndices = scratchIndices,
                )
                totalModified += hitCount
                if (totalModified > 0) break
            }
        }
        if (totalModified > 0) {
            recomputeGlobalStatsLocked()
        }
        totalModified
    }

    /**
     * Paints a spherical explosion (used for Paint Bomb & 3-hit AI Spirit Burst stun).
     */
    fun paintBurst(
        center: Vec3f,
        radiusMeters: Float,
        color: PaintColor,
        owner: Byte,
    ): Int = synchronized(lock) {
        var totalModified = 0
        for (chunk in chunks.values) {
            totalModified += chunk.paintAtPoint(
                impactPos = center,
                baseRadius = radiusMeters * 0.55f,
                queryRadius = radiusMeters,
                color = color,
                owner = owner,
                brushRule = PaintBombRule,
                random = random,
                scratchIndices = scratchIndices,
            )
        }
        if (totalModified == 0) {
            val fallbackRadius = max(radiusMeters * 2.0f, 0.85f)
            for (chunk in chunks.values) {
                val hitCount = chunk.paintNearestVertices(
                    impactPos = center,
                    searchRadius = fallbackRadius,
                    color = color,
                    owner = owner,
                    scratchIndices = scratchIndices,
                )
                totalModified += hitCount
                if (totalModified > 0) break
            }
        }
        if (totalModified > 0) {
            recomputeGlobalStatsLocked()
        }
        totalModified
    }

    /**
     * Semantic One-Click Fill:
     * - If the tapped chunk represents a single object (e.g. a desk `mock_desk`, sofa, lamp, wall),
     *   fills that entire object AND optionally all vertices of that same [SemanticCategory]
     *   in the chunk (so real-device multi-semantic MeshAnchors only fill the targeted semantic label!).
     */
    fun paintSemanticAtHit(
        chunkId: String,
        targetCategory: SemanticCategory,
        color: PaintColor,
        owner: Byte,
    ): Int = synchronized(lock) {
        val clickedChunk = chunks[chunkId] ?: return 0
        val groupId = clickedChunk.data.sourceGroupId
        var modified = 0
        // Fill all spatial tiles belonging to the same original wall/furniture object
        for (chunk in chunks.values) {
            if (chunk.id == chunkId || chunk.data.sourceGroupId == groupId) {
                modified += chunk.paintBySemantic(targetCategory, color, owner)
            }
        }
        if (modified > 0) {
            recomputeGlobalStatsLocked()
        }
        modified
    }

    /**
     * Paints every chunk/vertex in the entire room belonging to [category] (e.g. "Fill All Tables").
     */
    fun paintAllBySemantic(
        category: SemanticCategory,
        color: PaintColor,
        owner: Byte,
    ): Int = synchronized(lock) {
        var total = 0
        for (chunk in chunks.values) {
            total += chunk.paintBySemantic(category, color, owner)
        }
        if (total > 0) {
            recomputeGlobalStatsLocked()
        }
        total
    }

    /** Bleaches the entire spatial world back to pure white. */
    fun resetAllToWhite() = synchronized(lock) {
        for (chunk in chunks.values) {
            chunk.resetToWhite()
        }
        resetFineOverlayLocked()
        recomputeGlobalStatsLocked()
    }

    /**
     * Exact Möller–Trumbore raycast against all loaded spatial chunks.
     * Used for continuous aim spraying (emulator + HMD/controller ray) and AI surface projection.
     */
    fun raycast(
        origin: Vec3f,
        direction: Vec3f,
        maxDistance: Float = 12f,
        minDistance: Float = 0.05f,
    ): MeshRaycastHit? =
        synchronized(lock) {
            val dir = direction.normalized()
            var bestDist = maxDistance
            var bestHit: MeshRaycastHit? = null

            for (chunk in chunks.values) {
                if (!rayIntersectsAabb(origin, dir, chunk.boundsMin, chunk.boundsMax, bestDist)) {
                    continue
                }
                bestDist = chunk.rayBvh.raycast(origin, dir, minDistance, bestDist) { dist, nx, ny, nz, i0 ->
                    val hitPos = Vec3f(
                        origin.x + dir.x * dist,
                        origin.y + dir.y * dist,
                        origin.z + dir.z * dist,
                    )
                    bestHit = MeshRaycastHit(
                        chunkId = chunk.id,
                        position = hitPos,
                        normal = Vec3f(nx, ny, nz).normalized(),
                        distance = dist,
                        semanticCategory = chunk.getVertexSemantic(i0),
                    )
                }
            }
            bestHit
        }

    /** Computes the aggregate world-space bounding box across all currently loaded room chunks. */
    fun computeWorldBounds(): Pair<Vec3f, Vec3f>? = synchronized(lock) {
        if (chunks.isEmpty()) return null
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY
        for (chunk in chunks.values) {
            minX = min(minX, chunk.boundsMin.x)
            minY = min(minY, chunk.boundsMin.y)
            minZ = min(minZ, chunk.boundsMin.z)
            maxX = max(maxX, chunk.boundsMax.x)
            maxY = max(maxY, chunk.boundsMax.y)
            maxZ = max(maxZ, chunk.boundsMax.z)
        }
        Vec3f(minX, minY, minZ) to Vec3f(maxX, maxY, maxZ)
    }

    /** Picks a smart next waypoint on a room surface for an AI Paint Spirit. */
    fun pickAiPaintTarget(): Vec3f? = synchronized(lock) {
        val candidates = chunks.values.filter { it.primaryCategory != SemanticCategory.CEILING }
        if (candidates.isEmpty()) return null
        repeat(8) {
            val chunk = candidates[random.nextInt(candidates.size)]
            val pt = chunk.findPreferredAiTarget(random)
            if (pt != null) return pt
        }
        return Vec3f(0f, 0.8f, -1.5f)
    }

    /** Exports current painted state (both base coat + optional fine surface strokes) into [PaintSnapshot]. */
    fun exportSnapshot(
        id: String,
        title: String,
        timestampMs: Long,
        surfaceBuffer: SurfacePaintBuffer? = null,
    ): PaintSnapshot =
        synchronized(lock) {
            val stats = _areaStats.value
            val chunkSnapshots = chunks.values.mapNotNull { chunk ->
                val sparse = chunk.exportSparseSnapshot()
                if (sparse.isEmpty()) null else ChunkPaintSnapshot(chunk.id, sparse)
            }
            val fineSnap = surfaceBuffer?.exportActiveSnapshot() ?: SurfacePaintSnapshot()
            PaintSnapshot(
                id = id,
                title = title,
                timestampMs = timestampMs,
                coveragePercent = stats.paintedPercent,
                playerAreaSqm = stats.playerAreaSqm,
                aiAreaSqm = stats.aiAreaSqm,
                chunks = chunkSnapshots,
                surfacePaint = fineSnap,
            )
        }

    /** Restores painted state (both base coat + fine surface strokes) from [snapshot]. */
    fun restoreSnapshot(
        snapshot: PaintSnapshot,
        surfaceBuffer: SurfacePaintBuffer? = null,
    ): Int = synchronized(lock) {
        for (chunk in chunks.values) {
            chunk.resetToWhite()
        }
        resetFineOverlayLocked()
        var restoredChunks = 0
        for (chunkSnap in snapshot.chunks) {
            val chunk = chunks[chunkSnap.chunkId] ?: continue
            chunk.applySparseSnapshot(chunkSnap.vertices)
            restoredChunks++
        }
        if (surfaceBuffer != null) {
            val restoredTris = surfaceBuffer.restoreActiveSnapshot(snapshot.surfacePaint)
            if (restoredTris > 0) {
                fineOverlayPlayerSqm = surfaceBuffer.playerFineAreaSqm
                fineOverlayAiSqm = surfaceBuffer.aiFineAreaSqm
            }
        }
        recomputeGlobalStatsLocked()
        restoredChunks
    }

    private fun resetFineOverlayLocked() {
        fineOverlayPlayerSqm = 0f
        fineOverlayAiSqm = 0f
        fineOverlayPlayerByGroup.fill(0f)
        fineOverlayAiByGroup.fill(0f)
    }

    private fun recomputeGlobalStatsLocked() {
        var totalArea = 0f
        var playerArea = 0f
        var aiArea = 0f
        var totalVerts = 0

        val groupTotals = FloatArray(SemanticHudGroup.entries.size)
        val groupPlayer = FloatArray(SemanticHudGroup.entries.size)
        val groupAi = FloatArray(SemanticHudGroup.entries.size)

        for (chunk in chunks.values) {
            totalArea += chunk.totalArea
            playerArea += chunk.playerArea
            aiArea += chunk.aiArea
            totalVerts += chunk.vertexCount
            for (group in SemanticHudGroup.entries) {
                val idx = group.ordinal
                groupTotals[idx] += chunk.getTotalAreaForGroup(group)
                groupPlayer[idx] += chunk.getPlayerAreaForGroup(group)
                groupAi[idx] += chunk.getAiAreaForGroup(group)
            }
        }

        val semanticList = SemanticHudGroup.entries.map { group ->
            val idx = group.ordinal
            val tot = groupTotals[idx]
            val pCombined = (groupPlayer[idx] + fineOverlayPlayerByGroup[idx]).coerceAtMost(tot)
            val aCombined = (groupAi[idx] + fineOverlayAiByGroup[idx]).coerceAtMost((tot - pCombined).coerceAtLeast(0f))
            SemanticAreaStat(
                group = group,
                totalAreaSqm = tot,
                playerAreaSqm = pCombined,
                aiAreaSqm = aCombined,
            )
        }

        val combinedPlayer = (playerArea + fineOverlayPlayerSqm).coerceAtMost(totalArea)
        val combinedAi = (aiArea + fineOverlayAiSqm).coerceAtMost((totalArea - combinedPlayer).coerceAtLeast(0f))

        _areaStats.value = PaintAreaStats(
            totalAreaSqm = totalArea,
            playerAreaSqm = combinedPlayer,
            aiAreaSqm = combinedAi,
            chunkCount = chunks.size,
            totalVertices = totalVerts,
            semanticStats = semanticList,
        )
    }

    private fun rayIntersectsAabb(
        origin: Vec3f,
        dir: Vec3f,
        minB: Vec3f,
        maxB: Vec3f,
        maxDist: Float,
    ): Boolean {
        var tMin = 0f
        var tMax = maxDist

        fun slab(o: Float, d: Float, lo: Float, hi: Float): Boolean {
            if (abs(d) < 1e-7f) {
                return o in lo..hi
            }
            val invD = 1f / d
            var t0 = (lo - o) * invD
            var t1 = (hi - o) * invD
            if (t0 > t1) {
                val tmp = t0; t0 = t1; t1 = tmp
            }
            tMin = max(tMin, t0)
            tMax = min(tMax, t1)
            return tMax >= tMin
        }

        return slab(origin.x, dir.x, minB.x - 0.02f, maxB.x + 0.02f) &&
            slab(origin.y, dir.y, minB.y - 0.02f, maxB.y + 0.02f) &&
            slab(origin.z, dir.z, minB.z - 0.02f, maxB.z + 0.02f)
    }
}
