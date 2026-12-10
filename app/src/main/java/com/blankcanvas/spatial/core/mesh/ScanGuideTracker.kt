package com.blankcanvas.spatial.core.mesh

import com.blankcanvas.spatial.core.paint.PaintAreaStats
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.floor

enum class ScanPhase {
    INITIALIZING,
    SCANNING_SURROUNDINGS,
    READY_TO_LOCK,
    LOCKED,
}

/**
 * Snapshot of the user's real-time 360° spatial scan progress, driving the visual
 * 8-sector compass ring, semantic discovery pills, smooth progress bar, and contextual hints.
 */
data class ScanGuideState(
    val phase: ScanPhase = ScanPhase.INITIALIZING,
    /** 8 horizontal compass sectors around the user (0=Front, 1=FR, 2=R, 3=BR, 4=Back, 5=BL, 6=L, 7=FL). */
    val sectorCoverage: List<Boolean> = List(8) { false },
    /** Index (0..7) of the horizontal sector the user is currently looking at. */
    val activeSectorIndex: Int = 0,
    val scannedCeiling: Boolean = false,
    val scannedFloor: Boolean = false,
    val discoveredCategories: Set<SemanticCategory> = emptySet(),
    val chunkCount: Int = 0,
    val totalAreaSqm: Float = 0f,
    /** Overall readiness progress in `[0f..1f]`. */
    val progress: Float = 0f,
    val isReadyToLock: Boolean = false,
    val showFallbackHint: Boolean = false,
    val headlineZh: String = "正在唤醒空间感知...",
    val hintZh: String = "请保持光线充足，准备环顾四周将房间转化为白界画布",
) {
    val coveredSectorCount: Int
        get() = sectorCoverage.count { it }
}

/**
 * Pure Kotlin tracker computing 360° horizontal sector coverage, vertical sweep, semantic
 * object discovery, and dynamic human-friendly guidance prompts during real-device / emulator scanning.
 */
class ScanGuideTracker {

    private val sectors = BooleanArray(SECTOR_COUNT)
    private var activeSector = 0
    private var scannedCeiling = false
    private var scannedFloor = false
    private val categories = LinkedHashSet<SemanticCategory>()
    private var scanStartMs: Long = 0L
    private var locked: Boolean = false

    fun reset(nowMs: Long = System.currentTimeMillis()) {
        sectors.fill(false)
        activeSector = 0
        scannedCeiling = false
        scannedFloor = false
        categories.clear()
        scanStartMs = nowMs
        locked = false
    }

    fun markLocked() {
        locked = true
    }

    fun markResumed(nowMs: Long = System.currentTimeMillis()) {
        locked = false
        if (scanStartMs == 0L) scanStartMs = nowMs
    }

    /** Records a newly scanned spatial mesh chunk's direction and semantic category relative to [userOrigin]. */
    fun recordScannedChunk(chunk: SpatialMeshChunkData, userOrigin: Vec3f) {
        categories.add(chunk.primaryCategory)
        if (chunk.primaryCategory == SemanticCategory.CEILING) scannedCeiling = true
        if (chunk.primaryCategory == SemanticCategory.FLOOR) scannedFloor = true

        // Sample chunk vertices to light up all 360° sectors where real geometry now exists
        val pos = chunk.positions
        val stride = (chunk.vertexCount / 24).coerceAtLeast(1)
        var v = 0
        while (v < chunk.vertexCount) {
            val b = v * 3
            val dx = pos[b] - userOrigin.x
            val dy = pos[b + 1] - userOrigin.y
            val dz = pos[b + 2] - userOrigin.z
            if (dx * dx + dz * dz > 0.16f) {
                sectors[directionToSector(dx, dz)] = true
            }
            if (dy > 0.75f) scannedCeiling = true
            if (dy < -0.75f) scannedFloor = true
            v += stride
        }
    }

    /** Updates current HMD gaze direction so the compass highlights where the user is looking. */
    fun updateUserGaze(forward: Vec3f, hasChunks: Boolean) {
        val fwd = forward.normalized()
        activeSector = directionToSector(fwd.x, fwd.z)
        if (hasChunks) {
            sectors[activeSector] = true
            if (fwd.y > 0.38f) scannedCeiling = true
            if (fwd.y < -0.40f) scannedFloor = true
        }
    }

    fun buildState(
        stats: PaintAreaStats,
        isScanning: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ): ScanGuideState {
        val coveredCount = sectors.count { it }
        val elapsedMs = if (scanStartMs > 0L) (nowMs - scanStartMs).coerceAtLeast(0L) else 0L

        if (locked) {
            return ScanGuideState(
                phase = ScanPhase.LOCKED,
                sectorCoverage = sectors.toList(),
                activeSectorIndex = activeSector,
                scannedCeiling = scannedCeiling,
                scannedFloor = scannedFloor,
                discoveredCategories = categories.toSet(),
                chunkCount = stats.chunkCount,
                totalAreaSqm = stats.totalAreaSqm,
                progress = 1f,
                isReadyToLock = true,
                showFallbackHint = false,
                headlineZh = "白界空间已锁定",
                hintZh = "随时开始涂鸦创作",
            )
        }

        val sectorScore = coveredCount / SECTOR_COUNT.toFloat()
        val areaScore = (stats.totalAreaSqm / TARGET_AREA_SQM).coerceIn(0f, 1f)
        val verticalBonus = (if (scannedFloor) 0.08f else 0f) + (if (scannedCeiling) 0.07f else 0f)
        val rawProgress = if (stats.chunkCount == 0) {
            0.05f
        } else {
            (sectorScore * 0.55f + areaScore * 0.30f + verticalBonus).coerceIn(0.12f, 1.0f)
        }

        val ready = stats.chunkCount >= MIN_READY_CHUNKS &&
            (coveredCount >= MIN_READY_SECTORS || stats.totalAreaSqm >= 18f)
        val fallback = isScanning && stats.chunkCount == 0 && elapsedMs >= FALLBACK_HINT_DELAY_MS

        val phase = when {
            stats.chunkCount == 0 -> ScanPhase.INITIALIZING
            ready -> ScanPhase.READY_TO_LOCK
            else -> ScanPhase.SCANNING_SURROUNDINGS
        }

        val (headline, hint) = when (phase) {
            ScanPhase.INITIALIZING -> {
                if (fallback) {
                    "暂未检测到环境网格" to "请走动几步环顾光线充足的区域，或点击右侧「演练房间」立即体验"
                } else {
                    "正在唤醒环境感知 · 轻透视安全扫描" to "保持自然站姿，缓慢左右转头即可将真实房间白模化"
                }
            }
            ScanPhase.SCANNING_SURROUNDINGS -> {
                val nextDirHint = suggestNextDirectionHint()
                "环境白模化中 · 已覆盖 ${(rawProgress * 100f).toInt()}%（${stats.chunkCount} 块）" to nextDirHint
            }
            ScanPhase.READY_TO_LOCK -> {
                val pct = (rawProgress * 100f).toInt().coerceAtLeast(80)
                "空间已就绪 · 覆盖 $pct%（${stats.chunkCount} 块 / ${"%.0f".format(stats.totalAreaSqm)}m²）" to
                    "点击右侧「进入白界创作」锁定房间，之后也可随时补扫角落"
            }
            ScanPhase.LOCKED -> "白界空间已锁定" to "随时开始涂鸦创作"
        }

        return ScanGuideState(
            phase = phase,
            sectorCoverage = sectors.toList(),
            activeSectorIndex = activeSector,
            scannedCeiling = scannedCeiling,
            scannedFloor = scannedFloor,
            discoveredCategories = categories.toSet(),
            chunkCount = stats.chunkCount,
            totalAreaSqm = stats.totalAreaSqm,
            progress = rawProgress,
            isReadyToLock = ready,
            showFallbackHint = fallback,
            headlineZh = headline,
            hintZh = hint,
        )
    }

    private fun suggestNextDirectionHint(): String {
        val missing = (0 until SECTOR_COUNT).filter { !sectors[it] }
        if (missing.isEmpty()) {
            return when {
                !scannedCeiling -> "四周已扫全！抬头扫一眼天花板，或直接点击进入创作"
                !scannedFloor -> "低头扫一眼地面后，即可点击进入白界创作"
                else -> "房间 360° 轮廓已完整捕捉，点击右侧即可进入白界！"
            }
        }
        // Pick the nearest uncovered sector clockwise or counter-clockwise from activeSector
        var bestDelta = 8
        for (idx in missing) {
            val cw = (idx - activeSector + SECTOR_COUNT) % SECTOR_COUNT
            val ccw = (activeSector - idx + SECTOR_COUNT) % SECTOR_COUNT
            val signed = if (cw <= ccw) cw else -ccw
            if (kotlin.math.abs(signed) < kotlin.math.abs(bestDelta)) {
                bestDelta = signed
            }
        }
        return when {
            bestDelta in 1..2 -> "请缓慢向右转头，点亮右侧未扫描区域 →"
            bestDelta in -2..-1 -> "← 请缓慢向左转头，点亮左侧未扫描区域"
            else -> "请缓慢转身扫描身后区域，点亮完整 360° 轮廓"
        }
    }

    companion object {
        const val SECTOR_COUNT = 8
        private const val TARGET_AREA_SQM = 36f
        private const val MIN_READY_CHUNKS = 4
        private const val MIN_READY_SECTORS = 4
        private const val FALLBACK_HINT_DELAY_MS = 7_500L

        /**
         * Maps horizontal direction `(dx, dz)` (OpenXR `-Z` = Front = sector 0, `+X` = Right = sector 2)
         * into 8 equal 45° sectors `[0..7]`.
         */
        fun directionToSector(dx: Float, dz: Float): Int {
            // angle = 0 at Front (0, -1), +PI/2 at Right (+1, 0), +-PI at Back (0, +1), -PI/2 at Left (-1, 0)
            val angleRad = atan2(dx.toDouble(), (-dz).toDouble())
            val shifted = ((angleRad + PI / 8.0) % (2.0 * PI) + 2.0 * PI) % (2.0 * PI)
            return floor(shifted / (PI / 4.0)).toInt().coerceIn(0, SECTOR_COUNT - 1)
        }
    }
}
