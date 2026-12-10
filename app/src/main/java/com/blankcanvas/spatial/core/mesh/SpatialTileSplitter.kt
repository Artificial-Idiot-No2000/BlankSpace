package com.blankcanvas.spatial.core.mesh

import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max

/**
 * Splits oversized single-piece room chunks (e.g. an entire room floor or wraparound wall from
 * the PICO Emulator's pre-baked mesh) into spatial tiles (`~1.45m`) so gaze-driven progressive
 * scanning behaves like a real physical PICO Space Pro depth sensor rather than popping the entire
 * room at once.
 */
object SpatialTileSplitter {

    fun splitLargeChunkIfNeeded(
        chunk: SpatialMeshChunkData,
        tileSizeMeters: Float = 2.25f,
        splitThresholdMeters: Float = 2.65f,
    ): List<SpatialMeshChunkData> {
        if (chunk.triangleCount < 16) return listOf(chunk)
        val (minB, maxB) = chunk.computeBounds()
        val spanX = maxB.x - minB.x
        val spanY = maxB.y - minB.y
        val spanZ = maxB.z - minB.z
        if (max(spanX, max(spanY, spanZ)) <= splitThresholdMeters) {
            return listOf(chunk)
        }

        val pos = chunk.positions
        val norm = chunk.normals
        val idx = chunk.indices
        val sem = chunk.vertexSemantics

        // Bucket triangle indices by spatial tile of each triangle's centroid
        val buckets = LinkedHashMap<Long, MutableList<Int>>()
        var t = 0
        while (t + 2 < idx.size) {
            val i0 = idx[t]
            val i1 = idx[t + 1]
            val i2 = idx[t + 2]
            if (i0 in 0 until chunk.vertexCount && i1 in 0 until chunk.vertexCount && i2 in 0 until chunk.vertexCount) {
                val cx = (pos[i0 * 3] + pos[i1 * 3] + pos[i2 * 3]) * (1f / 3f)
                val cy = (pos[i0 * 3 + 1] + pos[i1 * 3 + 1] + pos[i2 * 3 + 1]) * (1f / 3f)
                val cz = (pos[i0 * 3 + 2] + pos[i1 * 3 + 2] + pos[i2 * 3 + 2]) * (1f / 3f)
                val gx = floor(cx / tileSizeMeters).toInt()
                val gy = floor(cy / tileSizeMeters).toInt()
                val gz = floor(cz / tileSizeMeters).toInt()
                val key = packTileKey(gx, gy, gz)
                buckets.getOrPut(key) { ArrayList(64) }.add(t)
            }
            t += 3
        }

        if (buckets.size <= 1) return listOf(chunk)

        // Pre-index original contour line segments by vertex so each tile keeps its exact architectural lines
        val contourEdgePairs = HashMap<Long, Boolean>(chunk.contourEdges.size)
        var e = 0
        while (e + 1 < chunk.contourEdges.size) {
            val a = chunk.contourEdges[e]
            val b = chunk.contourEdges[e + 1]
            contourEdgePairs[packEdge(a, b)] = true
            e += 2
        }

        val tiles = ArrayList<SpatialMeshChunkData>(buckets.size)
        var tileIdx = 0
        for ((_, triStarts) in buckets) {
            val remap = HashMap<Int, Int>(triStarts.size * 2)
            val tilePos = ArrayList<Float>(triStarts.size * 6)
            val tileNorm = ArrayList<Float>(triStarts.size * 6)
            val tileSem = ArrayList<SemanticCategory>(triStarts.size * 2)
            val tileIndices = IntArray(triStarts.size * 3)
            val tileOutline = ArrayList<Int>(triStarts.size * 2)
            val emittedOutline = HashSet<Long>()

            fun remapVert(oldIdx: Int): Int {
                remap[oldIdx]?.let { return it }
                val newIdx = tileSem.size
                remap[oldIdx] = newIdx
                val p = oldIdx * 3
                tilePos.add(pos[p]); tilePos.add(pos[p + 1]); tilePos.add(pos[p + 2])
                if (p + 2 < norm.size) {
                    tileNorm.add(norm[p]); tileNorm.add(norm[p + 1]); tileNorm.add(norm[p + 2])
                } else {
                    tileNorm.add(0f); tileNorm.add(1f); tileNorm.add(0f)
                }
                tileSem.add(sem[oldIdx])
                return newIdx
            }

            fun maybeEmitOutline(oldA: Int, oldB: Int, newA: Int, newB: Int) {
                val origKey = packEdge(oldA, oldB)
                if (contourEdgePairs.containsKey(origKey) && emittedOutline.add(origKey)) {
                    tileOutline.add(newA)
                    tileOutline.add(newB)
                }
            }

            var outI = 0
            for (triStart in triStarts) {
                val o0 = idx[triStart]
                val o1 = idx[triStart + 1]
                val o2 = idx[triStart + 2]
                val n0 = remapVert(o0)
                val n1 = remapVert(o1)
                val n2 = remapVert(o2)
                tileIndices[outI++] = n0
                tileIndices[outI++] = n1
                tileIndices[outI++] = n2
                maybeEmitOutline(o0, o1, n0, n1)
                maybeEmitOutline(o1, o2, n1, n2)
                maybeEmitOutline(o2, o0, n2, n0)
            }

            tiles.add(
                SpatialMeshChunkData(
                    id = "${chunk.id}_t$tileIdx",
                    displayName = chunk.displayName,
                    positions = tilePos.toFloatArray(),
                    normals = tileNorm.toFloatArray(),
                    indices = tileIndices,
                    vertexSemantics = tileSem.toTypedArray(),
                    primaryCategory = chunk.primaryCategory,
                    contourEdges = tileOutline.toIntArray(),
                    hasExtractedContours = true,
                    sourceGroupId = chunk.sourceGroupId,
                ),
            )
            tileIdx++
        }
        return tiles
    }

    private fun packTileKey(gx: Int, gy: Int, gz: Int): Long {
        val mask = 0x1FFFFFL
        val px = (gx.toLong() + 0x100000L) and mask
        val py = (gy.toLong() + 0x100000L) and mask
        val pz = (gz.toLong() + 0x100000L) and mask
        return (px shl 42) or (py shl 21) or pz
    }

    private fun packEdge(a: Int, b: Int): Long {
        val lo = minOf(a, b).toLong()
        val hi = maxOf(a, b).toLong()
        return (lo shl 32) or (hi and 0xFFFFFFFFL)
    }
}

/**
 * Simulates real physical PICO Space Pro SLAM progressive room scanning on the Emulator:
 * holds all incoming pre-baked room tiles and reveals ONLY the tiles inside the user's live
 * HMD forward viewing cone (`~42°` half-angle) at a realistic paced cadence so you can feel
 * and tune the real-device scanning guidance, 3D frontier beacons, and ink-wash wave animations!
 */
class GazeScanSimulator(
    private val halfConeCos: Float = cos(Math.toRadians(42.0)).toFloat(),
    private val maxRangeMeters: Float = 6.0f,
    private val paceIntervalMs: Long = 110L,
) {
    private data class StagedTile(
        val data: SpatialMeshChunkData,
        val center: Vec3f,
    )

    private val lock = Any()
    private val staged = LinkedHashMap<String, StagedTile>()
    private val seenSourceChunkIds = HashSet<String>()
    private val removedSourceChunkIds = HashSet<String>()
    private var lastEmitMs: Long = 0L

    val pendingCount: Int
        get() = synchronized(lock) { staged.size }

    fun clear() = synchronized(lock) {
        staged.clear()
        seenSourceChunkIds.clear()
        removedSourceChunkIds.clear()
        lastEmitMs = 0L
    }

    /** Marks a source chunk ID as active again (called synchronously on ChunkAdded before async staging). */
    fun markSourceActive(sourceChunkId: String) = synchronized(lock) {
        removedSourceChunkIds.remove(sourceChunkId)
    }

    /**
     * Removes any staged tiles belonging to [sourceChunkId] (including split `_t0.._tN` tiles)
     * and remembers the removal so an in-flight background split cannot re-insert stale tiles.
     */
    fun removeSourceChunk(sourceChunkId: String) = synchronized(lock) {
        removedSourceChunkIds.add(sourceChunkId)
        seenSourceChunkIds.remove(sourceChunkId)
        val it = staged.entries.iterator()
        while (it.hasNext()) {
            val data = it.next().value.data
            if (data.sourceGroupId == sourceChunkId || data.id == sourceChunkId) {
                it.remove()
            }
        }
    }

    /**
     * Splits oversized chunks into spatial tiles and stages them awaiting the user's gaze sweep.
     * Ignores duplicate updates for chunks already staged/revealed so scanning never thrashes CPU/GPU.
     */
    fun stageChunk(chunk: SpatialMeshChunkData) {
        val shouldStage = synchronized(lock) {
            if (removedSourceChunkIds.contains(chunk.sourceGroupId) || removedSourceChunkIds.contains(chunk.id)) {
                false
            } else {
                seenSourceChunkIds.add(chunk.id)
            }
        }
        if (!shouldStage) return
        val tiles = SpatialTileSplitter.splitLargeChunkIfNeeded(chunk)
        synchronized(lock) {
            if (removedSourceChunkIds.contains(chunk.sourceGroupId) || removedSourceChunkIds.contains(chunk.id)) {
                return
            }
            for (tile in tiles) {
                val (minB, maxB) = tile.computeBounds()
                val center = Vec3f(
                    (minB.x + maxB.x) * 0.5f,
                    (minB.y + maxB.y) * 0.5f,
                    (minB.z + maxB.z) * 0.5f,
                )
                staged[tile.id] = StagedTile(tile, center)
            }
        }
    }

    /**
     * Reveals up to [maxPerCall] staged tiles currently inside the user's HMD forward gaze cone,
     * prioritized closest-to-gaze-center first so objects bloom naturally right where you look!
     */
    fun pollVisibleTiles(
        eyeOrigin: Vec3f,
        eyeForward: Vec3f,
        nowMs: Long = System.currentTimeMillis(),
        maxPerCall: Int = 2,
    ): List<SpatialMeshChunkData> = synchronized(lock) {
        if (staged.isEmpty()) return emptyList()
        if (lastEmitMs != 0L && nowMs - lastEmitMs < paceIntervalMs) return emptyList()

        val fwd = eyeForward.normalized()
        val candidates = ArrayList<Pair<StagedTile, Float>>()
        for (tile in staged.values) {
            val delta = tile.center - eyeOrigin
            val dist = delta.length()
            if (dist > maxRangeMeters) continue
            val alignment = if (dist < 0.35f) 1.0f else (delta * (1f / dist)).dot(fwd)
            if (alignment >= halfConeCos) {
                // Prefer tiles right in the center of gaze and slightly nearer
                val score = alignment - dist * 0.04f
                candidates.add(tile to score)
            }
        }
        if (candidates.isEmpty()) return emptyList()

        candidates.sortByDescending { it.second }
        val takeCount = minOf(maxPerCall, candidates.size)
        val revealed = ArrayList<SpatialMeshChunkData>(takeCount)
        for (i in 0 until takeCount) {
            val tile = candidates[i].first
            staged.remove(tile.data.id)
            revealed.add(tile.data)
        }
        lastEmitMs = nowMs
        revealed
    }

    /** Releases all remaining staged tiles (e.g. if user toggles gaze-sim off mid-scan). */
    fun drainAll(): List<SpatialMeshChunkData> = synchronized(lock) {
        val all = staged.values.map { it.data }
        staged.clear()
        all
    }
}
