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

        // Index outlines once by their lower original endpoint. A small tile should not
        // allocate a map and boxed floats for every corner of every triangle.
        val contour=chunk.contourEdges
        val heads=IntArray(chunk.vertexCount) { -1 }
        val links=IntArray(contour.size/2)
        val emitted=IntArray(links.size) { -1 }
        for (e in links.indices) {
            val lo=minOf(contour[e*2],contour[e*2+1])
            if (lo !in heads.indices) continue
            links[e]=heads[lo]
            heads[lo]=e
        }

        val regions=SurfaceAnalysis.index(chunk)
        val tiles=ArrayList<SpatialMeshChunkData>(buckets.size)
        val remap=IntArray(chunk.vertexCount) { -1 }
        val original=IntArray(chunk.vertexCount)
        for (triStarts in buckets.values) {
            val tileIdx=tiles.size
            val tileIndices=IntArray(triStarts.size*3)
            val outline=IntArray(minOf(contour.size,triStarts.size*6))
            var vertices=0
            var edges=0
            var dst=0
            for (start in triStarts) {
                for (j in 0..2) {
                    val src=idx[start+j]
                    if (remap[src]<0) {
                        original[vertices]=src
                        remap[src]=vertices++
                    }
                    tileIndices[dst++]=remap[src]
                }
                if (links.isEmpty()) continue
                for (j in 0..2) {
                    val a=idx[start+j]; val b=idx[start+(j+1)%3]
                    val hi=maxOf(a,b)
                    var e=heads[minOf(a,b)]
                    while (e>=0) {
                        if (maxOf(contour[2*e],contour[2*e+1])==hi) {
                            if (emitted[e]!=tileIdx) {
                                emitted[e]=tileIdx
                                outline[edges++]=remap[a]; outline[edges++]=remap[b]
                            }
                            break
                        }
                        e=links[e]
                    }
                }
            }
            val tilePos=FloatArray(vertices*3)
            val tileNorm=FloatArray(vertices*3)
            val tileSem=Array(vertices) { i ->
                val v=original[i]
                val a=v*3
                val b=i*3
                pos.copyInto(tilePos,b,a,a+3)
                if (a+2<norm.size) norm.copyInto(tileNorm,b,a,a+3) else tileNorm[b+1]=1f
                remap[v]=-1
                sem[v]
            }
            tiles.add(SpatialMeshChunkData(
                id = "${chunk.id}_t$tileIdx",
                displayName = chunk.displayName,
                positions = tilePos,
                normals = tileNorm,
                indices = tileIndices,
                vertexSemantics = tileSem,
                primaryCategory = chunk.primaryCategory,
                contourEdges = outline.copyOf(edges),
                hasExtractedContours = true,
                sourceGroupId = chunk.sourceGroupId,
                regions = regions.tile(triStarts),
            ))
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

    /** Read-only references for change detection. A tile hidden by the gaze tutorial
     * is still part of the scan. Never reveal it or make it paintable here. */
    internal fun stagedPositions(): List<FloatArray> = synchronized(lock) {
        staged.values.map { it.data.positions }
    }

    /** Releases all remaining staged tiles (e.g. if user toggles gaze-sim off mid-scan). */
    fun drainAll(): List<SpatialMeshChunkData> = synchronized(lock) {
        val all = staged.values.map { it.data }
        staged.clear()
        all
    }
}
