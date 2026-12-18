package com.blankcanvas.spatial.core.paint

import com.blankcanvas.spatial.core.mesh.PaintColor
import com.blankcanvas.spatial.core.mesh.SemanticCategory
import com.blankcanvas.spatial.core.mesh.SemanticHudGroup
import com.blankcanvas.spatial.core.mesh.SpatialMeshChunkData
import com.blankcanvas.spatial.core.mesh.Vec3f
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

data class MeshRaycastHit @JvmOverloads constructor(
    val chunkId: String,
    val position: Vec3f,
    val normal: Vec3f,
    val distance: Float,
    val semanticCategory: SemanticCategory,
    val faceIndex: Int = -1,
    val partName: String? = null,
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
    private var chunkSnapshot: List<PaintableChunk>? = null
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

    /** One atomic commit for a fresh scan only. Incremental scans never replace painted chunks. */
    internal fun commitScan(prepared: List<PaintableChunk>) = synchronized(lock) {
        chunks.clear()
        prepared.associateByTo(chunks) { it.id }
        chunkSnapshot = null
        fillIndex = null
        measured = null
        recomputeGlobalStatsLocked()
    }

    fun upsertChunk(meshData: SpatialMeshChunkData): PaintableChunk =
        upsertPreparedChunk(PaintableChunk(meshData))

    /** Registers a [PaintableChunk] already constructed (with BVH & SpatialHash) on a background worker. */
    fun upsertPreparedChunk(chunk: PaintableChunk): PaintableChunk = synchronized(lock) {
        chunks[chunk.id] = chunk
        chunkSnapshot = null
        fillIndex = null
        measured = null
        recomputeGlobalStatsLocked()
        chunk
    }

    fun removeChunk(chunkId: String) = synchronized(lock) {
        if (chunks.remove(chunkId) != null) {
            chunkSnapshot = null
            fillIndex = null
            measured = null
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
            chunkSnapshot = null
            fillIndex = null
            measured = null
            recomputeGlobalStatsLocked()
        }
        removed
    }

    fun clearAll() = synchronized(lock) {
        chunks.clear()
        chunkSnapshot = null
        fillIndex = null
        measured = null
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

    private fun snapshotLocked() = chunkSnapshot ?:
        java.util.Collections.unmodifiableList(chunks.values.toList()).also { chunkSnapshot = it }

    fun snapshotChunks(): List<PaintableChunk> = synchronized(lock) { snapshotLocked() }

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

    /** The default selects a connected part. Whole-object mode includes verified attachments. */
    @JvmOverloads
    fun paintSemanticAtHit(
        chunkId: String,
        targetCategory: SemanticCategory,
        color: PaintColor,
        owner: Byte,
        face: Int = -1,
        whole: Boolean = false,
        finish: SurfaceFinish = SurfaceFinish.FLAT,
    ): Int = synchronized(lock) {
        val modified = component(chunkId,targetCategory,face,whole)?.paint(color,owner,finish) ?: 0
        if (modified > 0) recomputeGlobalStatsLocked()
        modified
    }

    private var fillIndex: FillTopology? = null
    private var measured:FillTopology? = null
    internal fun useMeasuredConnections(index:FillTopology?)=synchronized(lock) { measured=index }

    private fun component(id: String, label: SemanticCategory, face: Int, whole: Boolean): FillTopology? {
        val tile = chunks[id] ?: return null
        if (whole) measured?.let { if(it.connectedAcross(tile,label,face)) return it }
        val source = tile.data.sourceGroupId
        val index = fillIndex?.takeIf { it.source == source }
            ?: FillTopology(source,chunks.values).also { fillIndex = it }
        return index.takeIf { it.select(tile,label,face,whole) }
    }

    @JvmOverloads
    internal fun previewFill(hit: MeshRaycastHit, color: PaintColor, whole: Boolean = false,
        eye: Vec3f? = null): InkMesh? = synchronized(lock) {
        component(hit.chunkId, hit.semanticCategory, hit.faceIndex, whole)?.highlight(hit,color,eye)
    }

    /**
     * Paints every chunk/vertex in the entire room belonging to [category] (e.g. "Fill All Tables").
     */
    @JvmOverloads
    fun paintAllBySemantic(
        category: SemanticCategory,
        color: PaintColor,
        owner: Byte,
        finish: SurfaceFinish = SurfaceFinish.FLAT,
    ): Int = synchronized(lock) {
        var total = 0
        for (chunk in chunks.values) {
            total += chunk.paintBySemantic(category, color, owner, finish)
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

    // Guarded by lock. Avoid a capturing lambda, boxed floats and temporary hit objects
    // for every candidate when projecting a stroke around the rim of a brush.
    private val rayResult = object : ChunkRayBvh.Hit {
        var face = -1
        var x = 0f
        var y = 0f
        var z = 0f
        override fun record(distance: Float, nx: Float, ny: Float, nz: Float, face: Int) {
            this.face = face
            x=nx; y=ny; z=nz
        }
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
            var closest: PaintableChunk? = null
            var face = -1

            // Rim projection fires many short rays per splat. Reject distant chunks with
            // a segment box, then let the BVH do the exact slab test once at its root.
            val ex = origin.x + dir.x * maxDistance
            val ey = origin.y + dir.y * maxDistance
            val ez = origin.z + dir.z * maxDistance
            val x0 = min(origin.x, ex) - 0.001f
            val y0 = min(origin.y, ey) - 0.001f
            val z0 = min(origin.z, ez) - 0.001f
            val x1 = max(origin.x, ex) + 0.001f
            val y1 = max(origin.y, ey) + 0.001f
            val z1 = max(origin.z, ez) + 0.001f
            val active = snapshotLocked()
            for (i in active.indices) {
                val chunk = active[i]
                val lo = chunk.boundsMin
                val hi = chunk.boundsMax
                if (hi.x < x0 || lo.x > x1 || hi.y < y0 || lo.y > y1 || hi.z < z0 || lo.z > z1) continue
                rayResult.face = -1
                bestDist = chunk.rayBvh.trace(origin,dir,minDistance,bestDist,rayResult)
                if (rayResult.face>=0) {
                    closest=chunk
                    face=rayResult.face
                }
            }
            val part=closest ?: return@synchronized null
            MeshRaycastHit(part.id,
                Vec3f(origin.x+dir.x*bestDist,origin.y+dir.y*bestDist,origin.z+dir.z*bestDist),
                Vec3f(rayResult.x,rayResult.y,rayResult.z).normalized(),bestDist,
                part.faceCategory(face),face,part.data.atelier?.partName(face) ?: part.regions.detail(face)?.label)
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

    internal fun exportBaseCoat(): List<ChunkPaintSnapshot> = synchronized(lock) {
        chunks.values.mapNotNull { it.snapshotBaseCoat() }
    }

    internal fun restoreTimelineCommit(commit: CanvasCommit, buffer: SurfacePaintBuffer) = synchronized(lock) {
        val byId = commit.baseCoat.associateBy { it.chunkId }
        for (chunk in chunks.values) chunk.restoreBaseCoat(byId[chunk.id])
        buffer.restoreActiveSnapshot(commit.surfaceSnapshot)
        syncFineSurfaceCoverage(buffer)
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
            surfaceBuffer.restoreActiveSnapshot(snapshot.surfacePaint)
            syncFineSurfaceCoverage(surfaceBuffer)
        } else {
            recomputeGlobalStatsLocked()
        }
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
}
