package com.blankcanvas.spatial.core.mesh

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Selects which spatial mesh provider supplies geometry to BlankCanvas.
 */
enum class MeshSourceMode(val labelZh: String, val labelEn: String) {
    AUTO("自动检测", "Auto Detect"),
    MOCK_ROOM("模拟器演练房间", "Simulator Studio"),
    REAL_DEVICE("真机空间网格", "Device Spatial Mesh"),
    ATELIER("海滨画室", "Seaside Atelier"),
    CUSTOM_GALLERY("自定义画廊房间", "Custom Gallery JSON"),
}

/**
 * Incremental spatial mesh lifecycle events emitted by any [SpatialMeshSource].
 */
sealed class SpatialMeshEvent {
    data class ChunkAdded(val chunk: SpatialMeshChunkData) : SpatialMeshEvent()
    data class ChunkUpdated(val chunk: SpatialMeshChunkData) : SpatialMeshEvent()
    data class ChunkRemoved(val chunkId: String) : SpatialMeshEvent()
    data object Cleared : SpatialMeshEvent()
    /** Sent after the last chunk of a finite virtual room, never by a live sensor. */
    data object RoomReady : SpatialMeshEvent()
}

/**
 * Unified abstraction over physical-device [RealMeshSource] (`MeshTrackingManager`)
 * and emulator/custom [MockRoomMeshSource].
 */
interface SpatialMeshSource {
    val sourceName: String
    val events: Flow<SpatialMeshEvent>
    val isScanning: StateFlow<Boolean>
    val statusMessage: StateFlow<String>

    fun start()

    /**
     * Resumes scanning to discover missed corners WITHOUT clearing existing chunks or painted art.
     */
    fun resumeScan() = start()

    /**
     * Stops live scanning and freezes the current room geometry so perception compute
     * is freed for 60+ FPS vertex painting & AI battle.
     */
    fun lockSpace()

    fun stop()
}
