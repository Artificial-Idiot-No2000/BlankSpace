package com.blankcanvas.spatial.core.mesh

import android.util.Log
import com.pico.spatial.core.lifecycle.Cancellable
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.sense.base.AnchorUpdate
import com.pico.spatial.sense.mesh.MeshAnchor
import com.pico.spatial.sense.mesh.MeshTrackingManager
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

    private var subscription: Cancellable? = null
    private var scope: CoroutineScope? = null
    private var isLocked: Boolean = false
    private val trackedIds = HashSet<String>()

    override fun start() {
        stopInternal(clearExisting = true)
        isLocked = false
        scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        _isScanning.value = true
        _statusMessage.value = "正在环视扫描真实空间网格..."

        try {
            subscription = MeshTrackingManager.subscribeAnchorUpdate { update ->
                if (isLocked) return@subscribeAnchorUpdate
                val activeScope = scope ?: return@subscribeAnchorUpdate
                activeScope.launch {
                    handleAnchorUpdate(update)
                }
            }
            MeshTrackingManager.start()
        } catch (t: Throwable) {
            Log.w(TAG, "MeshTrackingManager failed to start (likely running on emulator): ${t.message}")
            _isScanning.value = false
            _statusMessage.value = "真机网格接口不可用（请切换至模拟器房间或在真机授权）"
        }
    }

    override fun lockSpace() {
        isLocked = true
        _isScanning.value = false
        runCatching { subscription?.cancel() }
        subscription = null
        runCatching { MeshTrackingManager.stop() }
        _statusMessage.value = "真机空间已锁定（${trackedIds.size} 块网格已冻结）"
    }

    override fun stop() {
        stopInternal(clearExisting = true)
    }

    private fun stopInternal(clearExisting: Boolean) {
        _isScanning.value = false
        runCatching { subscription?.cancel() }
        subscription = null
        scope?.cancel()
        scope = null
        runCatching { MeshTrackingManager.stop() }
        if (clearExisting) {
            trackedIds.clear()
            _events.tryEmit(SpatialMeshEvent.Cleared)
        }
    }

    private fun handleAnchorUpdate(update: AnchorUpdate<MeshAnchor>) {
        val anchor = update.anchor
        val chunkId = "real_${anchor.anchorUUID}"
        when (update.event) {
            AnchorUpdate.Event.ADDED,
            AnchorUpdate.Event.LOADED -> {
                val data = convertAnchorToChunkData(chunkId, anchor) ?: return
                trackedIds.add(chunkId)
                _events.tryEmit(SpatialMeshEvent.ChunkAdded(data))
                _statusMessage.value = "已扫描 ${trackedIds.size} 块空间网格 · 点击锁定空间开始涂鸦"
            }
            AnchorUpdate.Event.UPDATED -> {
                val data = convertAnchorToChunkData(chunkId, anchor) ?: return
                val existed = trackedIds.contains(chunkId)
                trackedIds.add(chunkId)
                _events.tryEmit(
                    if (existed) SpatialMeshEvent.ChunkUpdated(data)
                    else SpatialMeshEvent.ChunkAdded(data),
                )
            }
            AnchorUpdate.Event.REMOVED -> {
                trackedIds.remove(chunkId)
                _events.tryEmit(SpatialMeshEvent.ChunkRemoved(chunkId))
            }
            AnchorUpdate.Event.UNKNOWN -> Unit
        }
    }

    private fun convertAnchorToChunkData(chunkId: String, anchor: MeshAnchor): SpatialMeshChunkData? {
        val rawVerts = anchor.vertices
        val rawIndices = anchor.indices
        if (rawVerts.isEmpty() || rawIndices.size < 3) return null

        val vertCount = rawVerts.size
        val positions = FloatArray(vertCount * 3)
        val transform = anchor.transform
        val anchorPos = transform.position
        val anchorRot = transform.rotation.toQuat()

        for (i in 0 until vertCount) {
            val local = rawVerts[i]
            val rotated = anchorRot.rotateVector(local)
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

        val indices = IntArray(rawIndices.size) { rawIndices[it] }
        val normals = computeSmoothNormals(positions, indices)

        val rawSemantics = anchor.semantics
        val categoryCounts = IntArray(SemanticCategory.entries.size)
        val vertexSemantics = Array(vertCount) { idx ->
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

        return SpatialMeshChunkData(
            id = chunkId,
            displayName = "${primaryCategory.displayNameZh} (${anchor.anchorUUID.toString().take(6)})",
            positions = positions,
            normals = normals,
            indices = indices,
            vertexSemantics = vertexSemantics,
            primaryCategory = primaryCategory,
        )
    }

    companion object {
        private const val TAG = "RealMeshSource"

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
