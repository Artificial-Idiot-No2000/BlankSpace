package com.blankcanvas.spatial.core.mesh

import android.util.Log
import com.pico.spatial.core.lifecycle.Cancellable
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.sense.base.AnchorUpdate
import com.pico.spatial.sense.mesh.MeshAnchor
import com.pico.spatial.sense.mesh.MeshTrackingManager
import com.pico.spatial.sense.plane.PlaneAnchor
import com.pico.spatial.sense.plane.PlaneTrackingManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.sqrt

/**
 * Physical-device spatial mesh source powered by PICO Spatial SDK 6.3.x [MeshTrackingManager].
 *
 * Requires:
 * 1. Full Space (`DefaultStage` / `Stage`)
 * 2. Runtime permission `com.picovr.permission.SPATIAL_DATA`
 *
 * Converts every live [MeshAnchor] (including vertices, triangle indices, world transform,
 * and per-vertex [com.pico.spatial.sense.base.SemanticLabelType]) into BlankCanvas's unified
 * [SpatialMeshChunkData] so both vertex painting and semantic one-click fill work seamlessly
 * on real rooms.
 */
class RealMeshSource : SpatialMeshSource {

    override val sourceName: String = "PICO Space Pro Spatial Mesh"

    private val _events = MutableSharedFlow<SpatialMeshEvent>(replay = 32, extraBufferCapacity = 128)
    override val events: Flow<SpatialMeshEvent> = _events.asSharedFlow()

    private val _isScanning = MutableStateFlow(false)
    override val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _statusMessage = MutableStateFlow("等待启动真机空间网格扫描")
    override val statusMessage: StateFlow<String> = _statusMessage.asStateFlow()

    private var meshSubscription: Cancellable? = null
    private var planeSubscription: Cancellable? = null
    private var scope: CoroutineScope? = null
    private var isLocked: Boolean = false
    private var preserveExistingChunks: Boolean = false
    private val trackedMeshIds = HashSet<String>()
    private val trackedPlaneIds = HashSet<String>()
    private val lastChunkUpdateMs = java.util.concurrent.ConcurrentHashMap<String, Long>()

    override fun start() {
        startScanning(clearExisting = true)
    }

    override fun resumeScan() {
        startScanning(clearExisting = false)
    }

    private fun startScanning(clearExisting: Boolean) {
        stopInternal(clearExisting = clearExisting)
        isLocked = false
        preserveExistingChunks = !clearExisting
        scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        _isScanning.value = true
        _statusMessage.value = if (clearExisting) {
            "正在扫描周围真实环境，请缓慢环顾房间..."
        } else {
            "正在增量补扫未覆盖角落（保留已有涂色）..."
        }

        var anyStarted = false
        try {
            meshSubscription = MeshTrackingManager.subscribeAnchorUpdate { update ->
                if (isLocked) return@subscribeAnchorUpdate
                val activeScope = scope ?: return@subscribeAnchorUpdate
                activeScope.launch {
                    handleMeshAnchorUpdate(update)
                }
            }
            MeshTrackingManager.start()
            anyStarted = true
        } catch (t: Throwable) {
            Log.w(TAG, "MeshTrackingManager failed to start: ${t.message}")
        }

        try {
            planeSubscription = PlaneTrackingManager.subscribeAnchorUpdate { update ->
                if (isLocked) return@subscribeAnchorUpdate
                val activeScope = scope ?: return@subscribeAnchorUpdate
                activeScope.launch {
                    handlePlaneAnchorUpdate(update)
                }
            }
            PlaneTrackingManager.start()
            anyStarted = true
        } catch (t: Throwable) {
            Log.w(TAG, "PlaneTrackingManager failed to start: ${t.message}")
        }

        if (!anyStarted) {
            _isScanning.value = false
            _statusMessage.value = "环境感知接口不可用（请在真机授权或使用演练扫描房间）"
        }
    }

    override fun lockSpace() {
        isLocked = true
        _isScanning.value = false
        runCatching { meshSubscription?.cancel() }
        meshSubscription = null
        runCatching { planeSubscription?.cancel() }
        planeSubscription = null
        runCatching { MeshTrackingManager.stop() }
        runCatching { PlaneTrackingManager.stop() }
        val total = trackedMeshIds.size + trackedPlaneIds.size
        _statusMessage.value = "真实空间已锁定（已白模化 $total 块环境网格）"
    }

    override fun stop() {
        stopInternal(clearExisting = true)
    }

    private fun stopInternal(clearExisting: Boolean) {
        _isScanning.value = false
        runCatching { meshSubscription?.cancel() }
        meshSubscription = null
        runCatching { planeSubscription?.cancel() }
        planeSubscription = null
        scope?.cancel()
        scope = null
        runCatching { MeshTrackingManager.stop() }
        runCatching { PlaneTrackingManager.stop() }
        if (clearExisting) {
            trackedMeshIds.clear()
            trackedPlaneIds.clear()
            lastChunkUpdateMs.clear()
            _events.tryEmit(SpatialMeshEvent.Cleared)
        }
    }

    private fun handleMeshAnchorUpdate(update: AnchorUpdate<MeshAnchor>) {
        val anchor = update.anchor
        val chunkId = "real_${anchor.anchorUUID}"
        when (update.event) {
            AnchorUpdate.Event.ADDED,
            AnchorUpdate.Event.LOADED -> {
                if (preserveExistingChunks && trackedMeshIds.contains(chunkId)) return
                val data = convertAnchorToChunkData(chunkId, anchor) ?: return
                // Prefer full 3D MeshAnchors over fallback PlaneAnchors to avoid Z-fighting overlap
                if (trackedMeshIds.isEmpty() && trackedPlaneIds.isNotEmpty()) {
                    val planesToRemove = trackedPlaneIds.toList()
                    trackedPlaneIds.clear()
                    planesToRemove.forEach { _events.tryEmit(SpatialMeshEvent.ChunkRemoved(it)) }
                }
                trackedMeshIds.add(chunkId)
                lastChunkUpdateMs[chunkId] = System.currentTimeMillis()
                _events.tryEmit(SpatialMeshEvent.ChunkAdded(data))
                updateScanStatus(data.displayName)
            }
            AnchorUpdate.Event.UPDATED -> {
                // During incremental rescan, keep already-known chunks untouched so existing paint is preserved
                if (preserveExistingChunks && trackedMeshIds.contains(chunkId)) return
                // Throttle frequent SLAM updates per chunk to prevent main-thread hitching
                val now = System.currentTimeMillis()
                val prev = lastChunkUpdateMs[chunkId] ?: 0L
                if (now - prev < UPDATE_THROTTLE_MS) return
                lastChunkUpdateMs[chunkId] = now

                val data = convertAnchorToChunkData(chunkId, anchor) ?: return
                val existed = trackedMeshIds.contains(chunkId)
                trackedMeshIds.add(chunkId)
                _events.tryEmit(
                    if (existed) SpatialMeshEvent.ChunkUpdated(data)
                    else SpatialMeshEvent.ChunkAdded(data),
                )
            }
            AnchorUpdate.Event.REMOVED -> {
                if (preserveExistingChunks) return
                trackedMeshIds.remove(chunkId)
                lastChunkUpdateMs.remove(chunkId)
                _events.tryEmit(SpatialMeshEvent.ChunkRemoved(chunkId))
            }
            AnchorUpdate.Event.UNKNOWN -> Unit
        }
    }

    private fun handlePlaneAnchorUpdate(update: AnchorUpdate<PlaneAnchor>) {
        // Once full 3D MeshAnchors are streaming, skip duplicate PlaneAnchors
        if (trackedMeshIds.isNotEmpty()) return
        val anchor = update.anchor
        val chunkId = "plane_${anchor.anchorUUID}"
        when (update.event) {
            AnchorUpdate.Event.ADDED,
            AnchorUpdate.Event.LOADED -> {
                val data = convertPlaneAnchorToChunkData(chunkId, anchor) ?: return
                trackedPlaneIds.add(chunkId)
                _events.tryEmit(SpatialMeshEvent.ChunkAdded(data))
                updateScanStatus(data.displayName)
            }
            AnchorUpdate.Event.UPDATED -> {
                val data = convertPlaneAnchorToChunkData(chunkId, anchor) ?: return
                val existed = trackedPlaneIds.contains(chunkId)
                trackedPlaneIds.add(chunkId)
                _events.tryEmit(
                    if (existed) SpatialMeshEvent.ChunkUpdated(data)
                    else SpatialMeshEvent.ChunkAdded(data),
                )
            }
            AnchorUpdate.Event.REMOVED -> {
                trackedPlaneIds.remove(chunkId)
                _events.tryEmit(SpatialMeshEvent.ChunkRemoved(chunkId))
            }
            AnchorUpdate.Event.UNKNOWN -> Unit
        }
    }

    private fun updateScanStatus(latestLabel: String) {
        val total = trackedMeshIds.size + trackedPlaneIds.size
        _statusMessage.value = "环境扫描白模化：已识别 [$latestLabel]（共 $total 块）"
    }

    private fun convertPlaneAnchorToChunkData(chunkId: String, anchor: PlaneAnchor): SpatialMeshChunkData? {
        val category = SemanticCategory.fromPicoSemanticLabel(anchor.semantics)
        val transform = anchor.transform
        val anchorPos = transform.position
        val anchorRot = transform.rotation.toQuat()
        val builder = SubdividedMeshBuilder(category)

        val rawVerts = anchor.vertices
        val rawIndices = anchor.indices
        if (rawVerts.size >= 3 && rawIndices.size >= 3) {
            val worldVerts = rawVerts.map { local ->
                val rotated = anchorRot.rotateVector(local)
                Vec3f(
                    rotated.x + anchorPos.x,
                    rotated.y + anchorPos.y,
                    rotated.z + anchorPos.z,
                )
            }
            var t = 0
            while (t + 2 < rawIndices.size) {
                val i0 = rawIndices[t]
                val i1 = rawIndices[t + 1]
                val i2 = rawIndices[t + 2]
                if (i0 in worldVerts.indices && i1 in worldVerts.indices && i2 in worldVerts.indices) {
                    builder.addSubdividedTriangle(
                        worldVerts[i0],
                        worldVerts[i1],
                        worldVerts[i2],
                        maxEdgeLength = 0.14f,
                        category = category,
                    )
                }
                t += 3
            }
        } else {
            val size = anchor.boundingBoxSize
            val w = size.x.coerceAtLeast(0.25f)
            val h = size.y.coerceAtLeast(0.25f)
            val right = anchorRot.rotateVector(Vector3(w, 0f, 0f))
            val forward = anchorRot.rotateVector(Vector3(0f, 0f, h))
            val origin = Vec3f(
                anchorPos.x - (right.x + forward.x) * 0.5f,
                anchorPos.y - (right.y + forward.y) * 0.5f,
                anchorPos.z - (right.z + forward.z) * 0.5f,
            )
            builder.addSubdividedQuad(
                origin = origin,
                uAxis = Vec3f(right.x, right.y, right.z),
                vAxis = Vec3f(forward.x, forward.y, forward.z),
                stepMeters = 0.14f,
                category = category,
                emitBorderContour = true,
            )
        }

        if (builder.vertexCount == 0) return null
        return builder.build(
            id = chunkId,
            displayName = "${category.displayNameZh}平面 (${anchor.anchorUUID.toString().take(4)})",
        )
    }

    private fun convertAnchorToChunkData(chunkId: String, anchor: MeshAnchor): SpatialMeshChunkData? {
        val rawVerts = anchor.vertices
        val rawIndices = anchor.indices
        if (rawVerts.isEmpty() || rawIndices.size < 3) return null

        val vertCount = rawVerts.size
        val positions = FloatArray(vertCount * 3)
        val transform = anchor.transform
        val anchorPos = transform.position
        val anchorRot = transform.quaternion
        val anchorScale = transform.scale

        for (i in 0 until vertCount) {
            val local = rawVerts[i]
            val scaled = Vector3(
                local.x * anchorScale.x,
                local.y * anchorScale.y,
                local.z * anchorScale.z,
            )
            val rotated = anchorRot.rotateVector(scaled)
            val world = Vector3(
                rotated.x + anchorPos.x,
                rotated.y + anchorPos.y,
                rotated.z + anchorPos.z,
            )
            val base = i * 3
            positions[base] = world.x
            positions[base + 1] = world.y
            positions[base + 2] = world.z
        }

        val rawIndicesArr = IntArray(rawIndices.size) { rawIndices[it] }
        val rawSemantics = anchor.semantics
        val categoryCounts = IntArray(SemanticCategory.entries.size)
        val rawVertexSemantics = Array(vertCount) { idx ->
            val label = if (idx < rawSemantics.size) rawSemantics[idx] else null
            val cat = SemanticCategory.fromPicoSemanticLabel(label)
            categoryCounts[cat.ordinal]++
            cat
        }

        var primaryCategory = SemanticCategory.OTHER
        var maxCount = -1
        for (cat in SemanticCategory.entries) {
            if (categoryCounts[cat.ordinal] > maxCount) {
                maxCount = categoryCounts[cat.ordinal]
                primaryCategory = cat
            }
        }

        // 1. ALWAYS extract clean architectural contour edges from the ORIGINAL unsubdivided mesh
        // first so selective subdivision NEVER introduces T-junction crack lines on curtains/walls.
        val contourEdges = extractFeatureContourEdges(positions, rawIndicesArr, rawVertexSemantics)

        // 2. Selectively subdivide only large sparse triangles (> 30cm) while preserving original
        // vertex indices [0 until vertCount] verbatim so [contourEdges] stays 100% valid and
        // already-dense triangles reuse existing vertices with zero duplication!
        val needsSubdivision = vertCount < MAX_SUBDIVIDED_VERTICES_PER_CHUNK &&
            hasLargeTriangle(positions, rawIndicesArr, MAX_UNSUBDIVIDED_EDGE_METERS)
        val finalPositions: FloatArray
        val finalIndices: IntArray
        val finalNormals: FloatArray
        val finalSemantics: Array<SemanticCategory>

        if (needsSubdivision) {
            val outPos = ArrayList<Float>(positions.size + 4096)
            for (v in positions) outPos.add(v)
            val outSem = ArrayList<SemanticCategory>(vertCount + 1500)
            for (s in rawVertexSemantics) outSem.add(s)
            val outIdx = ArrayList<Int>(rawIndicesArr.size * 2)

            val thresholdSq = MAX_UNSUBDIVIDED_EDGE_METERS * MAX_UNSUBDIVIDED_EDGE_METERS
            var t = 0
            while (t + 2 < rawIndicesArr.size) {
                val i0 = rawIndicesArr[t]
                val i1 = rawIndicesArr[t + 1]
                val i2 = rawIndicesArr[t + 2]
                t += 3
                if (i0 !in 0 until vertCount || i1 !in 0 until vertCount || i2 !in 0 until vertCount) continue

                val e01 = edgeLenSq(positions, i0, i1)
                val e12 = edgeLenSq(positions, i1, i2)
                val e20 = edgeLenSq(positions, i2, i0)
                val maxLenSq = maxOf(e01, e12, e20)

                val currentVerts = outPos.size / 3
                if (maxLenSq <= thresholdSq || currentVerts >= MAX_SUBDIVIDED_VERTICES_PER_CHUNK) {
                    outIdx.add(i0)
                    outIdx.add(i1)
                    outIdx.add(i2)
                } else {
                    val longest = sqrt(maxLenSq)
                    val subdiv = kotlin.math.ceil(longest / SUBDIVIDED_TARGET_EDGE_METERS)
                        .toInt()
                        .coerceIn(2, 10)
                    val ax = positions[i0 * 3]; val ay = positions[i0 * 3 + 1]; val az = positions[i0 * 3 + 2]
                    val bx = positions[i1 * 3]; val by = positions[i1 * 3 + 1]; val bz = positions[i1 * 3 + 2]
                    val cx = positions[i2 * 3]; val cy = positions[i2 * 3 + 1]; val cz = positions[i2 * 3 + 2]
                    val sem = rawVertexSemantics[i0]

                    val rowStarts = IntArray(subdiv + 1)
                    for (row in 0..subdiv) {
                        rowStarts[row] = outPos.size / 3
                        val colsInRow = subdiv - row
                        for (col in 0..colsInRow) {
                            val u = col.toFloat() / subdiv
                            val v = row.toFloat() / subdiv
                            val w = 1f - u - v
                            outPos.add(ax * w + bx * u + cx * v)
                            outPos.add(ay * w + by * u + cy * v)
                            outPos.add(az * w + bz * u + cz * v)
                            outSem.add(sem)
                        }
                    }
                    for (row in 0 until subdiv) {
                        val cols = subdiv - row
                        val currStart = rowStarts[row]
                        val nextStart = rowStarts[row + 1]
                        for (col in 0 until cols) {
                            val v0 = currStart + col
                            val v1 = currStart + col + 1
                            val v2 = nextStart + col
                            outIdx.add(v0); outIdx.add(v1); outIdx.add(v2)
                            if (col < cols - 1) {
                                val v3 = nextStart + col + 1
                                outIdx.add(v1); outIdx.add(v3); outIdx.add(v2)
                            }
                        }
                    }
                }
            }

            finalPositions = FloatArray(outPos.size) { outPos[it] }
            finalIndices = IntArray(outIdx.size) { outIdx[it] }
            finalNormals = computeSmoothNormals(finalPositions, finalIndices)
            finalSemantics = outSem.toTypedArray()
        } else {
            finalPositions = positions
            finalIndices = rawIndicesArr
            finalNormals = computeSmoothNormals(finalPositions, finalIndices)
            finalSemantics = rawVertexSemantics
        }

        return SpatialMeshChunkData(
            id = chunkId,
            displayName = "${primaryCategory.displayNameZh} (${anchor.anchorUUID.toString().take(6)})",
            positions = finalPositions,
            normals = finalNormals,
            indices = finalIndices,
            vertexSemantics = finalSemantics,
            primaryCategory = primaryCategory,
            contourEdges = contourEdges,
        )
    }

    private fun hasLargeTriangle(positions: FloatArray, indices: IntArray, maxEdgeMeters: Float): Boolean {
        val thresholdSq = maxEdgeMeters * maxEdgeMeters
        val vertCount = positions.size / 3
        var t = 0
        while (t + 2 < indices.size) {
            val i0 = indices[t]
            val i1 = indices[t + 1]
            val i2 = indices[t + 2]
            t += 3
            if (i0 !in 0 until vertCount || i1 !in 0 until vertCount || i2 !in 0 until vertCount) continue
            if (edgeLenSq(positions, i0, i1) > thresholdSq ||
                edgeLenSq(positions, i1, i2) > thresholdSq ||
                edgeLenSq(positions, i2, i0) > thresholdSq
            ) {
                return true
            }
        }
        return false
    }

    private fun edgeLenSq(positions: FloatArray, a: Int, b: Int): Float {
        val ia = a * 3
        val ib = b * 3
        val dx = positions[ib] - positions[ia]
        val dy = positions[ib + 1] - positions[ia + 1]
        val dz = positions[ib + 2] - positions[ia + 2]
        return dx * dx + dy * dy + dz * dz
    }

    companion object {
        private const val TAG = "RealMeshSource"
        // Subdivide large sparse flat triangles (> 30cm, e.g. ceilings/curtains/walls) down to ~22cm
        private const val MAX_UNSUBDIVIDED_EDGE_METERS = 0.30f
        private const val SUBDIVIDED_TARGET_EDGE_METERS = 0.22f
        private const val MAX_SUBDIVIDED_VERTICES_PER_CHUNK = 14000
        // Throttle per-chunk SLAM UPDATED events to <= 2 Hz to prevent main-thread stutter
        private const val UPDATE_THROTTLE_MS = 500L
        // cos(42 degrees) ~= 0.7431: keeps crisp 90°/60° architectural corners while preventing
        // wavy cloth/curtains from turning into cluttered black scribble.
        private const val CREASE_COS_THRESHOLD = 0.7431f
        // Ignore micro-fragment noise edges shorter than 3.5cm on real SLAM meshes
        private const val MIN_CONTOUR_EDGE_LEN_SQ = 0.035f * 0.035f

        /**
         * Extracts clean architectural contour edges from an arbitrary scanned triangle mesh:
         * - Open boundary edges (belonging to only 1 triangle)
         * - Sharp dihedral crease edges (adjacent face normals angle > 26°)
         * - Semantic boundary edges (endpoints have different semantic labels, e.g. desk vs wall)
         * Coplanar interior diagonals are filtered out so flat walls/tables stay crisp pure white.
         */
        fun extractFeatureContourEdges(
            positions: FloatArray,
            indices: IntArray,
            vertexSemantics: Array<SemanticCategory>? = null,
        ): IntArray {
            if (indices.size < 3) return IntArray(0)

            // Quantize vertex positions to 2mm grid so duplicated vertices along UV/normal seams match
            val vertCount = positions.size / 3
            val spatialKeys = LongArray(vertCount) { v ->
                val b = v * 3
                val qx = Math.round(positions[b] * 500f).toLong() + 1_000_000L
                val qy = Math.round(positions[b + 1] * 500f).toLong() + 1_000_000L
                val qz = Math.round(positions[b + 2] * 500f).toLong() + 1_000_000L
                (qx shl 42) or ((qy and 0x1FFFFFL) shl 21) or (qz and 0x1FFFFFL)
            }

            class EdgeRecord(
                val v0: Int,
                val v1: Int,
                var nx: Float,
                var ny: Float,
                var nz: Float,
                var count: Int = 1,
                var isCrease: Boolean = false,
            )

            val edgeMap = HashMap<Long, EdgeRecord>(indices.size)
            var t = 0
            while (t + 2 < indices.size) {
                val i0 = indices[t]
                val i1 = indices[t + 1]
                val i2 = indices[t + 2]
                t += 3
                if (i0 !in 0 until vertCount || i1 !in 0 until vertCount || i2 !in 0 until vertCount) continue

                val p0 = i0 * 3
                val p1 = i1 * 3
                val p2 = i2 * 3
                val ax = positions[p1] - positions[p0]
                val ay = positions[p1 + 1] - positions[p0 + 1]
                val az = positions[p1 + 2] - positions[p0 + 2]
                val bx = positions[p2] - positions[p0]
                val by = positions[p2 + 1] - positions[p0 + 1]
                val bz = positions[p2 + 2] - positions[p0 + 2]
                var fnx = ay * bz - az * by
                var fny = az * bx - ax * bz
                var fnz = ax * by - ay * bx
                val len = sqrt(fnx * fnx + fny * fny + fnz * fnz)
                if (len < 1e-6f) continue
                fnx /= len
                fny /= len
                fnz /= len

                val triEdges = intArrayOf(i0, i1, i1, i2, i2, i0)
                var e = 0
                while (e < 6) {
                    val u = triEdges[e]
                    val v = triEdges[e + 1]
                    e += 2
                    val ku = spatialKeys[u]
                    val kv = spatialKeys[v]
                    val key = if (ku <= kv) {
                        ku * 1_000_003L xor kv
                    } else {
                        kv * 1_000_003L xor ku
                    }
                    val rec = edgeMap[key]
                    if (rec == null) {
                        val isSemanticEdge = vertexSemantics != null &&
                            u < vertexSemantics.size && v < vertexSemantics.size &&
                            vertexSemantics[u] != vertexSemantics[v]
                        edgeMap[key] = EdgeRecord(u, v, fnx, fny, fnz, count = 1, isCrease = isSemanticEdge)
                    } else {
                        rec.count++
                        val dot = rec.nx * fnx + rec.ny * fny + rec.nz * fnz
                        if (dot < CREASE_COS_THRESHOLD) {
                            rec.isCrease = true
                        }
                    }
                }
            }

            val result = ArrayList<Int>(edgeMap.size / 2)
            for (rec in edgeMap.values) {
                if (rec.count == 1 || rec.isCrease) {
                    val a = rec.v0 * 3
                    val b = rec.v1 * 3
                    val dx = positions[b] - positions[a]
                    val dy = positions[b + 1] - positions[a + 1]
                    val dz = positions[b + 2] - positions[a + 2]
                    val lenSq = dx * dx + dy * dy + dz * dz
                    if (lenSq >= MIN_CONTOUR_EDGE_LEN_SQ) {
                        result.add(rec.v0)
                        result.add(rec.v1)
                    }
                }
            }
            return result.toIntArray()
        }

        fun computeSmoothNormals(positions: FloatArray, indices: IntArray): FloatArray {
            val normals = FloatArray(positions.size)
            var t = 0
            while (t + 2 < indices.size) {
                val i0 = indices[t] * 3
                val i1 = indices[t + 1] * 3
                val i2 = indices[t + 2] * 3
                if (i0 + 2 < positions.size && i1 + 2 < positions.size && i2 + 2 < positions.size) {
                    val ax = positions[i1] - positions[i0]
                    val ay = positions[i1 + 1] - positions[i0 + 1]
                    val az = positions[i1 + 2] - positions[i0 + 2]
                    val bx = positions[i2] - positions[i0]
                    val by = positions[i2 + 1] - positions[i0 + 1]
                    val bz = positions[i2 + 2] - positions[i0 + 2]
                    val nx = ay * bz - az * by
                    val ny = az * bx - ax * bz
                    val nz = ax * by - ay * bx
                    normals[i0] += nx; normals[i0 + 1] += ny; normals[i0 + 2] += nz
                    normals[i1] += nx; normals[i1 + 1] += ny; normals[i1 + 2] += nz
                    normals[i2] += nx; normals[i2 + 1] += ny; normals[i2 + 2] += nz
                }
                t += 3
            }

            var v = 0
            while (v + 2 < normals.size) {
                val nx = normals[v]
                val ny = normals[v + 1]
                val nz = normals[v + 2]
                val len = sqrt(nx * nx + ny * ny + nz * nz)
                if (len > 1e-6f) {
                    normals[v] = nx / len
                    normals[v + 1] = ny / len
                    normals[v + 2] = nz / len
                } else {
                    normals[v] = 0f
                    normals[v + 1] = 1f
                    normals[v + 2] = 0f
                }
                v += 3
            }
            return normals
        }
    }
}
