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

    fun upsertChunk(meshData: SpatialMeshChunkData): PaintableChunk = synchronized(lock) {
        val chunk = PaintableChunk(meshData)
        chunks[meshData.id] = chunk
        recomputeGlobalStatsLocked()
        chunk
    }

    fun removeChunk(chunkId: String) = synchronized(lock) {
        if (chunks.remove(chunkId) != null) {
            recomputeGlobalStatsLocked()
        }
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
        val chunk = chunks[chunkId] ?: return 0
        val modified = chunk.paintBySemantic(targetCategory, color, owner)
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
                val pos = chunk.data.positions
                val idx = chunk.data.indices
                var t = 0
                while (t + 2 < idx.size) {
                    val i0 = idx[t]
                    val i1 = idx[t + 1]
                    val i2 = idx[t + 2]
                    val p0 = i0 * 3
                    val p1 = i1 * 3
                    val p2 = i2 * 3

                    val v0x = pos[p0]; val v0y = pos[p0 + 1]; val v0z = pos[p0 + 2]
                    val e1x = pos[p1] - v0x; val e1y = pos[p1 + 1] - v0y; val e1z = pos[p1 + 2] - v0z
                    val e2x = pos[p2] - v0x; val e2y = pos[p2 + 1] - v0y; val e2z = pos[p2 + 2] - v0z

                    val hx = dir.y * e2z - dir.z * e2y
                    val hy = dir.z * e2x - dir.x * e2z
                    val hz = dir.x * e2y - dir.y * e2x
                    val a = e1x * hx + e1y * hy + e1z * hz

                    if (abs(a) > 1e-6f) {
                        val f = 1f / a
                        val sx = origin.x - v0x
                        val sy = origin.y - v0y
                        val sz = origin.z - v0z
                        val u = f * (sx * hx + sy * hy + sz * hz)
                        if (u in 0f..1f) {
                            val qx = sy * e1z - sz * e1y
                            val qy = sz * e1x - sx * e1z
                            val qz = sx * e1y - sy * e1x
                            val v = f * (dir.x * qx + dir.y * qy + dir.z * qz)
                            if (v >= 0f && u + v <= 1f) {
                                val dist = f * (e2x * qx + e2y * qy + e2z * qz)
                                if (dist in minDistance..bestDist) {
                                    bestDist = dist
                                    val hitPos = Vec3f(
                                        origin.x + dir.x * dist,
                                        origin.y + dir.y * dist,
                                        origin.z + dir.z * dist,
                                    )
                                    val nx = e1y * e2z - e1z * e2y
                                    val ny = e1z * e2x - e1x * e2z
                                    val nz = e1x * e2y - e1y * e2x
                                    val hitNormal = Vec3f(nx, ny, nz).normalized()
                                    bestHit = MeshRaycastHit(
                                        chunkId = chunk.id,
                                        position = hitPos,
                                        normal = hitNormal,
                                        distance = dist,
                                        semanticCategory = chunk.getVertexSemantic(i0),
                                    )
                                }
                            }
                        }
                    }
                    t += 3
                }
            }
            bestHit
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

    /** Exports current painted state of all chunks into a serializable [PaintSnapshot]. */
    fun exportSnapshot(id: String, title: String, timestampMs: Long): PaintSnapshot =
        synchronized(lock) {
            val stats = _areaStats.value
            val chunkSnapshots = chunks.values.mapNotNull { chunk ->
                val sparse = chunk.exportSparseSnapshot()
                if (sparse.isEmpty()) null else ChunkPaintSnapshot(chunk.id, sparse)
            }
            PaintSnapshot(
                id = id,
                title = title,
                timestampMs = timestampMs,
                coveragePercent = stats.paintedPercent,
                playerAreaSqm = stats.playerAreaSqm,
                aiAreaSqm = stats.aiAreaSqm,
                chunks = chunkSnapshots,
            )
        }

    /** Restores painted state from [snapshot] onto matching loaded chunks. */
    fun restoreSnapshot(snapshot: PaintSnapshot): Int = synchronized(lock) {
        for (chunk in chunks.values) {
            chunk.resetToWhite()
        }
        var restoredChunks = 0
        for (chunkSnap in snapshot.chunks) {
            val chunk = chunks[chunkSnap.chunkId] ?: continue
            chunk.applySparseSnapshot(chunkSnap.vertices)
            restoredChunks++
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
