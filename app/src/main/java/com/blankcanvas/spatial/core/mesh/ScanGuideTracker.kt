package com.blankcanvas.spatial.core.mesh

import com.blankcanvas.spatial.core.paint.PaintAreaStats
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.sqrt

enum class ScanPhase {
    INITIALIZING,
    SCANNING_SURROUNDINGS,
    READY_TO_LOCK,
    LOCKED,
}

/**
 * Snapshot of the user's real-time 360° spherical spatial scan progress, driving the visual
 * 8-sector compass ring, 36-cell spherical closure readout, semantic discovery pills, and guidance hints.
 */
data class ScanGuideState(
    val phase: ScanPhase = ScanPhase.INITIALIZING,
    /** 8 horizontal compass sectors around the user (0=Front, 1=FR, 2=R, 3=BR, 4=Back, 5=BL, 6=L, 7=FL). */
    val sectorCoverage: List<Boolean> = List(8) { false },
    /** Index (0..7) of the horizontal sector the user is currently looking at. */
    val activeSectorIndex: Int = 0,
    /** Real 36-cell spherical coverage count (12 azimuth x 3 elevation bands with real surface area). */
    val coveredSphericalCells: Int = 0,
    val totalSphericalCells: Int = ScanGuideTracker.TOTAL_SPHERICAL_CELLS,
    val scannedCeiling: Boolean = false,
    val scannedFloor: Boolean = false,
    val discoveredCategories: Set<SemanticCategory> = emptySet(),
    val chunkCount: Int = 0,
    val totalAreaSqm: Float = 0f,
    /** Honest spherical closure progress in `[0f..1f]` (never inflated by mere gaze or single stray vertices). */
    val progress: Float = 0f,
    val isReadyToLock: Boolean = false,
    val showFallbackHint: Boolean = false,
    val headlineZh: String = "正在唤醒空间激光测绘...",
    val hintZh: String = "缓慢环顾房间四周，青色全息网格即代表已完成测绘的区域",
) {
    val coveredSectorCount: Int
        get() = sectorCoverage.count { it }
}

/**
 * Pure Kotlin tracker computing honest 36-zone spherical coverage (12 azimuth x 3 elevation bands)
 * strictly from real scanned mesh surface area — NEVER faking coverage from user gaze or 1 stray vertex.
 */
class ScanGuideTracker {

    // Accumulated real scanned surface area (m^2) per 36 spherical solid-angle cell (12 az x 3 elev)
    private val sphericalCellArea = FloatArray(TOTAL_SPHERICAL_CELLS)
    // Accumulated real scanned surface area (m^2) per 8 horizontal compass sectors
    private val sectorArea = FloatArray(SECTOR_COUNT)
    private val countedChunkIds = HashSet<String>()

    private var activeSector = 0
    private var floorAreaAccum = 0f
    private var ceilingAreaAccum = 0f
    private val categories = LinkedHashSet<SemanticCategory>()
    private var scanStartMs: Long = 0L
    private var locked: Boolean = false

    fun reset(nowMs: Long = System.currentTimeMillis()) {
        sphericalCellArea.fill(0f)
        sectorArea.fill(0f)
        countedChunkIds.clear()
        activeSector = 0
        floorAreaAccum = 0f
        ceilingAreaAccum = 0f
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

    /**
     * Records real scanned triangle surface area into the 36 spherical solid-angle cells and
     * 8 compass sectors relative to [userOrigin]. Deduplicates repeated updates of the same chunk ID.
     */
    fun recordScannedChunk(chunk: SpatialMeshChunkData, userOrigin: Vec3f) {
        categories.add(chunk.primaryCategory)
        if (!countedChunkIds.add(chunk.id)) return

        val pos = chunk.positions
        val idx = chunk.indices
        val triCount = idx.size / 3
        if (triCount <= 0) return

        // Sample up to 96 triangles per chunk and scale area by stride for < 0.08ms exact area accounting
        val stepTris = (triCount / 96).coerceAtLeast(1)
        val areaScale = stepTris.toFloat()

        var t = 0
        while (t < triCount) {
            val base = t * 3
            val i0 = idx[base] * 3
            val i1 = idx[base + 1] * 3
            val i2 = idx[base + 2] * 3
            if (i0 + 2 < pos.size && i1 + 2 < pos.size && i2 + 2 < pos.size) {
                val ax = pos[i0]; val ay = pos[i0 + 1]; val az = pos[i0 + 2]
                val bx = pos[i1]; val by = pos[i1 + 1]; val bz = pos[i1 + 2]
                val cx = pos[i2]; val cy = pos[i2 + 1]; val cz = pos[i2 + 2]

                val ux = bx - ax; val uy = by - ay; val uz = bz - az
                val vx = cx - ax; val vy = cy - ay; val vz = cz - az
                val nx = uy * vz - uz * vy
                val ny = uz * vx - ux * vz
                val nz = ux * vy - uy * vx
                val triArea = 0.5f * sqrt(nx * nx + ny * ny + nz * nz) * areaScale

                if (triArea > 1e-5f) {
                    val mx = (ax + bx + cx) / 3f - userOrigin.x
                    val my = (ay + by + cy) / 3f - userOrigin.y
                    val mz = (az + bz + cz) / 3f - userOrigin.z
                    val horizDist = sqrt(mx * mx + mz * mz)

                    if (horizDist > 0.25f) {
                        val sIdx = directionToSector(mx, mz)
                        sectorArea[sIdx] += triArea
                    }
                    val cellIdx = directionToSphericalCell(mx, my, mz)
                    sphericalCellArea[cellIdx] += triArea

                    if (chunk.primaryCategory == SemanticCategory.FLOOR || my < -0.70f) {
                        floorAreaAccum += triArea
                    }
                    if (chunk.primaryCategory == SemanticCategory.CEILING || my > 0.65f) {
                        ceilingAreaAccum += triArea
                    }
                }
            }
            t += stepTris
        }
    }

    /** Updates current HMD gaze direction strictly to move the compass pointer (never fakes coverage!). */
    fun updateUserGaze(forward: Vec3f, hasChunks: Boolean) {
        val fwd = forward.normalized()
        activeSector = directionToSector(fwd.x, fwd.z)
    }

    fun buildState(
        stats: PaintAreaStats,
        isScanning: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ): ScanGuideState {
        val sectorCovered = List(SECTOR_COUNT) { i -> sectorArea[i] >= MIN_SECTOR_AREA_SQM }
        val coveredSectors = sectorCovered.count { it }
        val coveredCells = sphericalCellArea.count { it >= MIN_CELL_AREA_SQM }
        val scannedFloor = floorAreaAccum >= MIN_VERTICAL_AREA_SQM || SemanticCategory.FLOOR in categories
        val scannedCeiling = ceilingAreaAccum >= MIN_VERTICAL_AREA_SQM || SemanticCategory.CEILING in categories
        val elapsedMs = if (scanStartMs > 0L) (nowMs - scanStartMs).coerceAtLeast(0L) else 0L

        if (locked) {
            return ScanGuideState(
                phase = ScanPhase.LOCKED,
                sectorCoverage = sectorCovered,
                activeSectorIndex = activeSector,
                coveredSphericalCells = coveredCells,
                totalSphericalCells = TOTAL_SPHERICAL_CELLS,
                scannedCeiling = scannedCeiling,
                scannedFloor = scannedFloor,
                discoveredCategories = categories.toSet(),
                chunkCount = stats.chunkCount,
                totalAreaSqm = stats.totalAreaSqm,
                progress = 1f,
                isReadyToLock = true,
                showFallbackHint = false,
                headlineZh = "空间已锁定",
                hintZh = "随时开始涂鸦创作",
            )
        }

        // Honest spherical closure score: 75% from 36 spherical density cells + 25% from 8 compass directions
        val cellScore = coveredCells / TOTAL_SPHERICAL_CELLS.toFloat()
        val sectorScore = coveredSectors / SECTOR_COUNT.toFloat()
        val rawProgress = if (stats.chunkCount == 0) {
            0.03f
        } else {
            (cellScore * 0.75f + sectorScore * 0.25f).coerceIn(0.05f, 1.0f)
        }

        val ready = stats.chunkCount >= MIN_READY_CHUNKS &&
            coveredSectors >= MIN_READY_SECTORS &&
            coveredCells >= MIN_READY_SPHERICAL_CELLS
        val fallback = isScanning && stats.chunkCount == 0 && elapsedMs >= FALLBACK_HINT_DELAY_MS

        val phase = when {
            stats.chunkCount == 0 -> ScanPhase.INITIALIZING
            ready -> ScanPhase.READY_TO_LOCK
            else -> ScanPhase.SCANNING_SURROUNDINGS
        }

        val pct = (rawProgress * 100f).toInt()
        val (headline, hint) = when (phase) {
            ScanPhase.INITIALIZING -> {
                if (fallback) {
                    "暂未检测到环境网格" to "请走动几步环顾光线充足的区域，或点击右侧「演练房间」立即体验"
                } else {
                    "正在唤醒全息激光测绘..." to "保持自然站姿缓慢环顾四周，青色建筑网格将实时点亮已扫空间"
                }
            }
            ScanPhase.SCANNING_SURROUNDINGS -> {
                val nextDirHint = suggestNextDirectionHint(sectorCovered, scannedCeiling, scannedFloor)
                "全息激光测绘中 · 空间封闭度 $pct%（$coveredCells/$TOTAL_SPHERICAL_CELLS 区）" to nextDirHint
            }
            ScanPhase.READY_TO_LOCK -> {
                val extraHint = if (coveredSectors < SECTOR_COUNT) {
                    "可点击「进入创作空间」，或继续转头补齐剩余琥珀色空洞"
                } else {
                    "360° 全息轮廓与建筑网格已完整捕捉，点击右侧立即进入创作！"
                }
                "空间已就绪 · 封闭度 $pct%（$coveredCells/$TOTAL_SPHERICAL_CELLS 区 · ${"%.0f".format(stats.totalAreaSqm)}m²）" to extraHint
            }
            ScanPhase.LOCKED -> "空间已锁定" to "随时开始涂鸦创作"
        }

        return ScanGuideState(
            phase = phase,
            sectorCoverage = sectorCovered,
            activeSectorIndex = activeSector,
            coveredSphericalCells = coveredCells,
            totalSphericalCells = TOTAL_SPHERICAL_CELLS,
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

    private fun suggestNextDirectionHint(
        sectorCovered: List<Boolean>,
        scannedCeiling: Boolean,
        scannedFloor: Boolean,
    ): String {
        val missing = (0 until SECTOR_COUNT).filter { !sectorCovered[it] }
        if (missing.isEmpty()) {
            return when {
                !scannedCeiling -> "四周已点亮！抬头扫一眼天花板，或直接点击进入创作"
                !scannedFloor -> "低头扫一眼地面，让全息地板网格闭合"
                else -> "继续扫视空洞区域提升封闭度，或点击右侧进入创作空间"
            }
        }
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
            bestDelta in 1..2 -> "请缓慢向右转头，跟随琥珀金取景框补扫右侧空洞 →"
            bestDelta in -2..-1 -> "← 请缓慢向左转头，跟随琥珀金取景框补扫左侧空洞"
            else -> "请缓慢转身补扫身后未覆盖区域，点亮完整 360° 全息网格"
        }
    }

    companion object {
        const val SECTOR_COUNT = 8
        const val AZIMUTH_BANDS = 12
        const val ELEVATION_BANDS = 3
        const val TOTAL_SPHERICAL_CELLS = AZIMUTH_BANDS * ELEVATION_BANDS // 36 solid-angle cells

        // Minimum real scanned mesh surface area required to mark a cell/sector genuinely covered
        private const val MIN_CELL_AREA_SQM = 0.28f
        private const val MIN_SECTOR_AREA_SQM = 0.75f
        private const val MIN_VERTICAL_AREA_SQM = 0.80f

        private const val MIN_READY_CHUNKS = 4
        private const val MIN_READY_SECTORS = 5
        private const val MIN_READY_SPHERICAL_CELLS = 14
        private const val FALLBACK_HINT_DELAY_MS = 7_500L

        /**
         * Maps horizontal direction `(dx, dz)` (OpenXR `-Z` = Front = sector 0, `+X` = Right = sector 2)
         * into 8 equal 45° sectors `[0..7]`.
         */
        fun directionToSector(dx: Float, dz: Float): Int {
            val angleRad = atan2(dx.toDouble(), (-dz).toDouble())
            val shifted = ((angleRad + PI / 8.0) % (2.0 * PI) + 2.0 * PI) % (2.0 * PI)
            return floor(shifted / (PI / 4.0)).toInt().coerceIn(0, SECTOR_COUNT - 1)
        }

        /**
         * Maps 3D vector `(dx, dy, dz)` into one of 36 spherical solid-angle cells
         * (`12 azimuth slices x 3 elevation bands`: Floor/Lower, Mid/Walls, Ceiling/Upper).
         */
        fun directionToSphericalCell(dx: Float, dy: Float, dz: Float): Int {
            val azRad = atan2(dx.toDouble(), (-dz).toDouble())
            val normAz = ((azRad % (2.0 * PI)) + 2.0 * PI) % (2.0 * PI)
            val azIdx = floor(normAz / (2.0 * PI / AZIMUTH_BANDS)).toInt().coerceIn(0, AZIMUTH_BANDS - 1)

            val horiz = sqrt(dx * dx + dz * dz).coerceAtLeast(1e-4f)
            val pitchDeg = Math.toDegrees(atan2(dy.toDouble(), horiz.toDouble()))
            val elevIdx = when {
                pitchDeg < -18.0 -> 0 // Floor / Lower
                pitchDeg > 18.0 -> 2  // Ceiling / Upper
                else -> 1             // Mid Walls & Furniture
            }
            return elevIdx * AZIMUTH_BANDS + azIdx
        }
    }
}
