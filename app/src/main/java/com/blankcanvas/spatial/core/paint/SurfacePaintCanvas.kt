package com.blankcanvas.spatial.core.paint

import android.util.Log
import com.blankcanvas.spatial.core.mesh.CanvasOpacityMode
import com.blankcanvas.spatial.core.mesh.PaintColor
import com.blankcanvas.spatial.core.mesh.SemanticCategory
import com.blankcanvas.spatial.core.mesh.SemanticHudGroup
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshIndexSizeType
import com.pico.spatial.core.ecs.resource.MeshVertexAttribute
import com.pico.spatial.core.ecs.resource.MeshVertexAttributeType
import com.pico.spatial.core.ecs.resource.PolygonFillMode
import com.pico.spatial.core.ecs.resource.PrimitiveType
import com.pico.spatial.core.ecs.resource.RawMesh
import com.pico.spatial.core.ecs.resource.RawMeshDescriptorBuilder
import com.pico.spatial.core.ecs.resource.RawMeshStreamAttribute
import com.pico.spatial.core.ecs.resource.RawMeshStreamLayout
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.random.Random

/** Lightweight raycast hit for surface-conforming brush projection and edge clamping. */
data class SurfaceProbeHit(val position: Vec3f, val normal: Vec3f)

/**
 * Callback allowing [SurfacePaintBuffer] to project stroke rims onto the room mesh so brush discs,
 * ribbons, and organic splats wrap around curves/corners and clamp cleanly at open edges (zero overhang).
 */
fun interface SurfaceProbeFn {
    fun raycast(origin: Vec3f, direction: Vec3f, maxDistance: Float): SurfaceProbeHit?
}

/**
 * Pure Kotlin triangle ring-buffer backing [SurfacePaintCanvas] so ribbon strokes, Splatoon-style
 * organic ink splats, erasing, and deduplicated 3D surface coverage are 100% unit-testable.
 */
class SurfacePaintBuffer(
    val maxTriangles: Int = DEFAULT_MAX_TRIANGLES,
    private val random: Random = Random.Default,
) {
    val maxVertices: Int = maxTriangles * 3

    // Non-indexed vertex positions [x0, y0, z0, ...] and RGBA colors [r0, g0, b0, a0, ...]
    val positions: FloatArray = FloatArray(maxVertices * 3)
    val colors: ByteArray = ByteArray(maxVertices * 4)

    // Per-triangle spatial metadata for fast eraser hit-testing
    private val triCenterX = FloatArray(maxTriangles)
    private val triCenterY = FloatArray(maxTriangles)
    private val triCenterZ = FloatArray(maxTriangles)
    private val triRadius = FloatArray(maxTriangles)
    private val triActive = BooleanArray(maxTriangles)

    // Deduplicated 6cm surface voxel coverage tracking (independent of underlying mesh triangle size)
    private data class CellEntry(val owner: Byte, val group: SemanticHudGroup)
    private val surfaceCells = HashMap<Long, CellEntry>(4096)

    var playerFineAreaSqm: Float = 0f
        private set
    var aiFineAreaSqm: Float = 0f
        private set
    private val playerAreaByGroup = FloatArray(SemanticHudGroup.entries.size)
    private val aiAreaByGroup = FloatArray(SemanticHudGroup.entries.size)

    private var writeTriCursor: Int = 0
    private var layerCounter: Int = 0
    var activeTriangleCount: Int = 0
        private set

    // Continuous drag state for smooth ribbon strokes
    private var lastStrokePos: Vec3f? = null
    private var lastStrokeRawPos: Vec3f? = null
    private var lastStrokeNormal: Vec3f? = null
    private var lastStrokeColorArgb: Int = 0
    private var lastStrokeTimeMs: Long = 0L

    // 30-step per-stroke Undo / Redo history (zero extra GPU buffers)
    private class TriSnapshot(
        val pos: FloatArray,
        val col: ByteArray,
        val cx: Float,
        val cy: Float,
        val cz: Float,
        val r: Float,
        val active: Boolean,
    )

    private class UndoDelta(var prevCursor: Int) {
        val beforeTris = LinkedHashMap<Int, TriSnapshot>()
        val afterTris = LinkedHashMap<Int, TriSnapshot>()
        val beforeCells = LinkedHashMap<Long, CellEntry?>()
        val afterCells = LinkedHashMap<Long, CellEntry?>()
        var nextCursor: Int = prevCursor
    }

    private var activeUndoDelta: UndoDelta? = null
    private val undoStack = ArrayDeque<UndoDelta>()
    private val redoStack = ArrayDeque<UndoDelta>()

    val canUndo: Boolean
        get() = undoStack.isNotEmpty() || (activeUndoDelta?.beforeTris?.isNotEmpty() == true)
    val canRedo: Boolean
        get() = redoStack.isNotEmpty()
    val usagePercent: Float
        get() = (activeTriangleCount.toFloat() / maxTriangles.coerceAtLeast(1) * 100f).coerceIn(0f, 100f)

    @Volatile
    var isDirty: Boolean = false
        private set

    init {
        resetBuffersOffscreen()
    }

    fun getPlayerFineAreaForGroup(group: SemanticHudGroup): Float = playerAreaByGroup[group.ordinal]
    fun getAiFineAreaForGroup(group: SemanticHudGroup): Float = aiAreaByGroup[group.ordinal]

    /**
     * Stamps a crisp painter's stroke at [hitPos] flush against [rawNormal] (oriented toward
     * [viewOrigin] so ceilings & back-facing curtains are always visible). Automatically connects
     * consecutive drag points with a smooth continuous ribbon!
     */
    fun addPrecisionStroke(
        hitPos: Vec3f,
        rawNormal: Vec3f,
        radiusMeters: Float,
        color: PaintColor,
        owner: Byte,
        semanticCategory: SemanticCategory,
        viewOrigin: Vec3f,
        nowMs: Long = System.currentTimeMillis(),
        probe: SurfaceProbeFn? = null,
        recordUndo: Boolean = true,
    ): Int {
        ensureUndoGroup(recordUndo)
        val normal = orientNormalTowardView(hitPos, rawNormal, viewOrigin)
        val offset = nextMicroLayerOffset()
        val liftedPos = hitPos + normal * offset
        val (uAxis, vAxis) = buildTangentBasis(normal)
        val argb = color.toArgbInt()

        var addedTris = 0
        val prevPos = lastStrokePos
        val prevRaw = lastStrokeRawPos
        val prevNorm = lastStrokeNormal
        val isContinuation = prevPos != null &&
            prevRaw != null &&
            prevNorm != null &&
            (nowMs - lastStrokeTimeMs) <= CONTINUOUS_STROKE_GAP_MS &&
            lastStrokeColorArgb == argb &&
            prevNorm.dot(normal) > 0.65f

        if (isContinuation) {
            val delta = liftedPos - prevPos!!
            val dist = delta.length()
            val minSegDist = (radiusMeters * 0.28f).coerceIn(0.0010f, 0.004f)
            if (dist in minSegDist..0.32f) {
                val segDir = delta * (1f / dist)
                val sideDir = normal.cross(segDir).normalized()
                val p0 = projectRimVertex(prevRaw!!, prevNorm!!, sideDir * -1f, radiusMeters, offset, viewOrigin, probe)
                val p1 = projectRimVertex(prevRaw, prevNorm, sideDir, radiusMeters, offset, viewOrigin, probe)
                val p2 = projectRimVertex(hitPos, normal, sideDir, radiusMeters, offset, viewOrigin, probe)
                val p3 = projectRimVertex(hitPos, normal, sideDir * -1f, radiusMeters, offset, viewOrigin, probe)
                val mid = (prevPos + liftedPos) * 0.5f
                writeTriangle(p0, p1, p2, color, mid, radiusMeters + dist * 0.5f)
                writeTriangle(p0, p2, p3, color, mid, radiusMeters + dist * 0.5f)
                addedTris += 2
            }
        }

        // Surface-conforming circular cap at current tip (clamps flush at table/wall edges)
        addedTris += writeFanDisc(
            rawCenter = hitPos,
            liftedCenter = liftedPos,
            normal = normal,
            uAxis = uAxis,
            vAxis = vAxis,
            radius = radiusMeters,
            segments = 10,
            organicWobble = 0f,
            layerOffset = offset,
            viewOrigin = viewOrigin,
            color = color,
            probe = probe,
        )

        recordSurfaceCoverage(hitPos, uAxis, vAxis, radiusMeters, owner, semanticCategory.hudGroup)

        lastStrokePos = liftedPos
        lastStrokeRawPos = hitPos
        lastStrokeNormal = normal
        lastStrokeColorArgb = argb
        lastStrokeTimeMs = nowMs
        isDirty = true
        return addedTris
    }

    /**
     * Stamps a Splatoon-inspired organic liquid ink blob with wavy edges + tiny satellite droplets.
     * When [probe] is supplied, both the main splat and satellite drops conform to curves/corners
     * and never float off open edges.
     */
    fun addOrganicSplat(
        hitPos: Vec3f,
        rawNormal: Vec3f,
        radiusMeters: Float,
        color: PaintColor,
        owner: Byte,
        semanticCategory: SemanticCategory,
        viewOrigin: Vec3f,
        includeSatelliteDrops: Boolean = true,
        recordCoverage: Boolean = true,
        probe: SurfaceProbeFn? = null,
        recordUndo: Boolean = true,
    ): Int {
        ensureUndoGroup(recordUndo)
        val normal = orientNormalTowardView(hitPos, rawNormal, viewOrigin)
        val offset = nextMicroLayerOffset()
        val liftedPos = hitPos + normal * offset
        val (uAxis, vAxis) = buildTangentBasis(normal)

        var addedTris = writeFanDisc(
            rawCenter = hitPos,
            liftedCenter = liftedPos,
            normal = normal,
            uAxis = uAxis,
            vAxis = vAxis,
            radius = radiusMeters,
            segments = 14,
            organicWobble = 0.24f,
            layerOffset = offset,
            viewOrigin = viewOrigin,
            color = color,
            probe = probe,
        )

        if (includeSatelliteDrops) {
            val dropCount = 3
            for (d in 0 until dropCount) {
                val angle = random.nextFloat() * (PI.toFloat() * 2f)
                val dist = radiusMeters * (1.12f + random.nextFloat() * 0.45f)
                val dropRadius = radiusMeters * (0.16f + random.nextFloat() * 0.14f)
                val radialDir = (uAxis * cos(angle) + vAxis * sin(angle)).normalized()
                val dropRaw: Vec3f
                val dropNorm: Vec3f
                if (probe != null) {
                    val probed = probePointOnSurface(hitPos, normal, radialDir, dist, viewOrigin, probe)
                        ?: continue // Skip satellite drops that would float past an open edge!
                    dropRaw = probed.position
                    dropNorm = probed.normal
                } else {
                    dropRaw = hitPos + radialDir * dist
                    dropNorm = normal
                }
                val dropLifted = dropRaw + dropNorm * offset
                val (du, dv) = buildTangentBasis(dropNorm)
                addedTris += writeFanDisc(
                    rawCenter = dropRaw,
                    liftedCenter = dropLifted,
                    normal = dropNorm,
                    uAxis = du,
                    vAxis = dv,
                    radius = dropRadius,
                    segments = 7,
                    organicWobble = 0.15f,
                    layerOffset = offset,
                    viewOrigin = viewOrigin,
                    color = color,
                    probe = probe,
                )
            }
        }

        if (recordCoverage) {
            recordSurfaceCoverage(hitPos, uAxis, vAxis, radiusMeters * 1.05f, owner, semanticCategory.hudGroup)
        }
        // Break precision ribbon chain on scatter/bomb splats
        lastStrokePos = null
        lastStrokeRawPos = null
        isDirty = true
        return addedTris
    }

    /**
     * Cleanly erases painted surface strokes within [radiusMeters] around [impactPos],
     * revealing the crisp bleached white model and dark outlines underneath.
     */
    fun eraseAt(impactPos: Vec3f, radiusMeters: Float, recordUndo: Boolean = true): Int {
        ensureUndoGroup(recordUndo)
        var erased = 0
        for (t in 0 until maxTriangles) {
            if (!triActive[t]) continue
            val dx = triCenterX[t] - impactPos.x
            val dy = triCenterY[t] - impactPos.y
            val dz = triCenterZ[t] - impactPos.z
            val threshold = radiusMeters + triRadius[t] * 0.65f
            if (dx * dx + dy * dy + dz * dz <= threshold * threshold) {
                collapseTriangleOffscreen(t)
                erased++
            }
        }

        // Remove erased coverage cells as well
        val eraseCellR = (radiusMeters / COVERAGE_CELL_SIZE).toInt().coerceAtLeast(1)
        val cx0 = floor(impactPos.x / COVERAGE_CELL_SIZE).toInt()
        val cy0 = floor(impactPos.y / COVERAGE_CELL_SIZE).toInt()
        val cz0 = floor(impactPos.z / COVERAGE_CELL_SIZE).toInt()
        val rSq = radiusMeters * radiusMeters
        for (dx in -eraseCellR..eraseCellR) {
            for (dy in -eraseCellR..eraseCellR) {
                for (dz in -eraseCellR..eraseCellR) {
                    val wx = (cx0 + dx + 0.5f) * COVERAGE_CELL_SIZE - impactPos.x
                    val wy = (cy0 + dy + 0.5f) * COVERAGE_CELL_SIZE - impactPos.y
                    val wz = (cz0 + dz + 0.5f) * COVERAGE_CELL_SIZE - impactPos.z
                    if (wx * wx + wy * wy + wz * wz <= rSq) {
                        val key = packCellKey(cx0 + dx, cy0 + dy, cz0 + dz)
                        val removed = surfaceCells[key]
                        if (removed != null) {
                            recordCellBefore(key, removed)
                            surfaceCells.remove(key)
                            subtractCellArea(removed)
                            recordCellAfter(key, null)
                        }
                    }
                }
            }
        }

        lastStrokePos = null
        lastStrokeRawPos = null
        if (erased > 0) {
            isDirty = true
        }
        return erased
    }

    fun breakStrokeChain() {
        lastStrokePos = null
        lastStrokeRawPos = null
        commitStrokeGroup()
    }

    /** Seals the active drag/splat gesture into a single Undo step on the history stack. */
    fun commitStrokeGroup() {
        val delta = activeUndoDelta ?: return
        activeUndoDelta = null
        if (delta.beforeTris.isEmpty() && delta.beforeCells.isEmpty()) return
        delta.nextCursor = writeTriCursor
        undoStack.addLast(delta)
        while (undoStack.size > MAX_UNDO_STEPS) {
            undoStack.removeFirst()
        }
    }

    /** Reverts the last stroke/splat/erase gesture with exact triangle & coverage restoration. */
    fun undo(): Boolean {
        commitStrokeGroup()
        val delta = undoStack.removeLastOrNull() ?: return false
        for ((slot, snap) in delta.beforeTris) {
            applyTriSnapshot(slot, snap)
        }
        for ((key, prevCell) in delta.beforeCells) {
            applyCellChange(key, prevCell)
        }
        writeTriCursor = delta.prevCursor
        redoStack.addLast(delta)
        lastStrokePos = null
        lastStrokeRawPos = null
        isDirty = true
        return true
    }

    /** Re-applies the last undone stroke/splat/erase gesture. */
    fun redo(): Boolean {
        val delta = redoStack.removeLastOrNull() ?: return false
        for ((slot, snap) in delta.afterTris) {
            applyTriSnapshot(slot, snap)
        }
        for ((key, nextCell) in delta.afterCells) {
            applyCellChange(key, nextCell)
        }
        writeTriCursor = delta.nextCursor
        undoStack.addLast(delta)
        lastStrokePos = null
        lastStrokeRawPos = null
        isDirty = true
        return true
    }

    /** Exports all currently active fine-canvas triangles and coverage stats for JSON snapshots. */
    fun exportActiveSnapshot(): SurfacePaintSnapshot {
        val count = activeTriangleCount
        val coords = FloatArray(count * 9)
        val argbs = IntArray(count)
        var out = 0
        for (t in 0 until maxTriangles) {
            if (!triActive[t]) continue
            if (out >= count) break
            val pBase = t * 9
            System.arraycopy(positions, pBase, coords, out * 9, 9)
            val cBase = t * 12
            val r = colors[cBase].toInt() and 0xFF
            val g = colors[cBase + 1].toInt() and 0xFF
            val b = colors[cBase + 2].toInt() and 0xFF
            val a = colors[cBase + 3].toInt() and 0xFF
            argbs[out] = (a shl 24) or (r shl 16) or (g shl 8) or b
            out++
        }
        val finalCoords = if (out == count) coords else coords.copyOf(out * 9)
        val finalArgbs = if (out == count) argbs else argbs.copyOf(out)
        return SurfacePaintSnapshot(
            triangleCoords = finalCoords,
            triangleArgb = finalArgbs,
            playerFineAreaSqm = playerFineAreaSqm,
            aiFineAreaSqm = aiFineAreaSqm,
        )
    }

    /** Restores a previously saved [SurfacePaintSnapshot] with exact 1:1 3D stroke fidelity. */
    fun restoreActiveSnapshot(snapshot: SurfacePaintSnapshot): Int {
        clearAll()
        val count = minOf(snapshot.triangleArgb.size, snapshot.triangleCoords.size / 9, maxTriangles)
        for (i in 0 until count) {
            val base = i * 9
            val ax = snapshot.triangleCoords[base]
            val ay = snapshot.triangleCoords[base + 1]
            val az = snapshot.triangleCoords[base + 2]
            val bx = snapshot.triangleCoords[base + 3]
            val by = snapshot.triangleCoords[base + 4]
            val bz = snapshot.triangleCoords[base + 5]
            val cx = snapshot.triangleCoords[base + 6]
            val cy = snapshot.triangleCoords[base + 7]
            val cz = snapshot.triangleCoords[base + 8]
            val center = Vec3f((ax + bx + cx) / 3f, (ay + by + cy) / 3f, (az + bz + cz) / 3f)
            val a = Vec3f(ax, ay, az)
            val b = Vec3f(bx, by, bz)
            val c = Vec3f(cx, cy, cz)
            val approxR = maxOf((a - center).length(), (b - center).length(), (c - center).length())
            writeTriangle(a, b, c, PaintColor.fromArgb(snapshot.triangleArgb[i]), center, approxR)
        }
        playerFineAreaSqm = snapshot.playerFineAreaSqm
        aiFineAreaSqm = snapshot.aiFineAreaSqm
        isDirty = true
        return count
    }

    fun clearAll() {
        resetBuffersOffscreen()
        surfaceCells.clear()
        playerFineAreaSqm = 0f
        aiFineAreaSqm = 0f
        playerAreaByGroup.fill(0f)
        aiAreaByGroup.fill(0f)
        writeTriCursor = 0
        layerCounter = 0
        activeTriangleCount = 0
        lastStrokePos = null
        lastStrokeRawPos = null
        lastStrokeNormal = null
        activeUndoDelta = null
        undoStack.clear()
        redoStack.clear()
        isDirty = true
    }

    fun writePositionsTo(buffer: ByteBuffer) {
        val fb = buffer.asFloatBuffer()
        fb.put(positions)
        buffer.position(buffer.position() + positions.size * 4)
    }

    fun writeColorsTo(buffer: ByteBuffer) {
        buffer.put(colors)
    }

    fun clearDirty() {
        isDirty = false
    }

    private fun writeFanDisc(
        rawCenter: Vec3f,
        liftedCenter: Vec3f,
        normal: Vec3f,
        uAxis: Vec3f,
        vAxis: Vec3f,
        radius: Float,
        segments: Int,
        organicWobble: Float,
        layerOffset: Float,
        viewOrigin: Vec3f,
        color: PaintColor,
        probe: SurfaceProbeFn?,
    ): Int {
        val twoPi = (PI * 2.0).toFloat()
        val phase1 = if (organicWobble > 0f) random.nextFloat() * twoPi else 0f
        val phase2 = if (organicWobble > 0f) random.nextFloat() * twoPi else 0f
        val lobeFreq1 = if (random.nextBoolean()) 3f else 4f
        val lobeFreq2 = 5f

        val useInnerRing = probe != null && radius >= 0.028f && segments >= 8
        val outerRims = ArrayList<Vec3f>(segments)
        val innerRims = if (useInnerRing) ArrayList<Vec3f>(segments) else null

        for (s in 0 until segments) {
            val angle = twoPi * s / segments
            val rScale = if (organicWobble > 0f) {
                1f + organicWobble * 0.65f * sin(lobeFreq1 * angle + phase1) +
                    organicWobble * 0.35f * cos(lobeFreq2 * angle + phase2)
            } else {
                1f
            }
            val r = radius * rScale.coerceAtLeast(0.45f)
            val radialDir = (uAxis * cos(angle) + vAxis * sin(angle)).normalized()
            val outer = projectRimVertex(
                centerRaw = rawCenter,
                centerNormal = normal,
                radialDir = radialDir,
                targetRadius = r,
                layerOffset = layerOffset,
                viewOrigin = viewOrigin,
                probe = probe,
            )
            outerRims.add(outer)
            if (innerRims != null) {
                val inner = projectRimVertex(
                    centerRaw = rawCenter,
                    centerNormal = normal,
                    radialDir = radialDir,
                    targetRadius = r * 0.50f,
                    layerOffset = layerOffset + 0.0005f,
                    viewOrigin = viewOrigin,
                    probe = probe,
                )
                innerRims.add(inner)
            }
        }

        var written = 0
        if (innerRims != null) {
            for (s in 0 until segments) {
                val next = (s + 1) % segments
                val i0 = innerRims[s]
                val i1 = innerRims[next]
                val o0 = outerRims[s]
                val o1 = outerRims[next]
                writeTriangle(liftedCenter, i0, i1, color, liftedCenter, radius * 0.5f)
                writeTriangle(i0, o0, o1, color, liftedCenter, radius)
                writeTriangle(i0, o1, i1, color, liftedCenter, radius)
                written += 3
            }
        } else {
            for (s in 0 until segments) {
                val next = (s + 1) % segments
                writeTriangle(liftedCenter, outerRims[s], outerRims[next], color, liftedCenter, radius)
                written++
            }
        }
        return written
    }

    /**
     * Projects an ideal tangent-plane rim point onto the real 3D room mesh:
     * 1. Lateral obstacle check prevents penetrating concave corners (e.g. floor meeting a wall).
     * 2. Short inward surface probe snaps the rim onto flat or curved/convex surfaces.
     * 3. If the rim overhangs past an open edge into thin air (e.g. table/chair/curtain edge),
     *    4-step binary search clamps it cleanly right onto the physical edge (zero floating paint!).
     */
    private fun projectRimVertex(
        centerRaw: Vec3f,
        centerNormal: Vec3f,
        radialDir: Vec3f,
        targetRadius: Float,
        layerOffset: Float,
        viewOrigin: Vec3f,
        probe: SurfaceProbeFn?,
    ): Vec3f {
        if (probe == null || targetRadius < 0.002f) {
            return centerRaw + centerNormal * layerOffset + radialDir * targetRadius
        }

        // 1. Concave corner / perpendicular wall check along the surface tangent
        val lateralOrigin = centerRaw + centerNormal * (layerOffset + 0.006f)
        val lateralHit = probe.raycast(lateralOrigin, radialDir, targetRadius)
        if (lateralHit != null) {
            val latNorm = orientNormalTowardView(lateralHit.position, lateralHit.normal, viewOrigin)
            return lateralHit.position + latNorm * layerOffset
        }

        // 2. Fast path: test full radius on the surface (flat or convex curve)
        probePointOnSurface(centerRaw, centerNormal, radialDir, targetRadius, viewOrigin, probe)?.let { hit ->
            return hit.position + hit.normal * layerOffset
        }

        // 3. Overhang detected! Binary-search 4 steps between center (on surface) and rim (off edge)
        var lo = 0f
        var hi = targetRadius
        var bestPos = centerRaw + centerNormal * layerOffset
        repeat(EDGE_BINARY_SEARCH_STEPS) {
            val mid = (lo + hi) * 0.5f
            val hit = probePointOnSurface(centerRaw, centerNormal, radialDir, mid, viewOrigin, probe)
            if (hit != null) {
                bestPos = hit.position + hit.normal * layerOffset
                lo = mid
            } else {
                hi = mid
            }
        }
        return bestPos
    }

    /**
     * Casts a short inward probe from `centerRaw + radialDir * dist + centerNormal * probeBack`
     * along `-centerNormal` to verify surface existence without snapping to distant background walls.
     */
    private fun probePointOnSurface(
        centerRaw: Vec3f,
        centerNormal: Vec3f,
        radialDir: Vec3f,
        dist: Float,
        viewOrigin: Vec3f,
        probe: SurfaceProbeFn,
    ): SurfaceProbeHit? {
        val probeBack = (dist * 0.45f).coerceIn(0.012f, 0.045f)
        val probeDepth = (dist * 0.65f).coerceIn(0.018f, 0.065f)
        val origin = centerRaw + radialDir * dist + centerNormal * probeBack
        val hit = probe.raycast(origin, centerNormal * -1f, probeBack + probeDepth) ?: return null
        val oriented = orientNormalTowardView(hit.position, hit.normal, viewOrigin)
        if (oriented.dot(centerNormal) < 0.25f) return null
        return SurfaceProbeHit(hit.position, oriented)
    }

    private fun writeTriangle(
        a: Vec3f,
        b: Vec3f,
        c: Vec3f,
        color: PaintColor,
        center: Vec3f,
        approxRadius: Float,
    ) {
        val t = writeTriCursor
        writeTriCursor = (writeTriCursor + 1) % maxTriangles
        recordTriBefore(t)
        if (!triActive[t]) {
            triActive[t] = true
            activeTriangleCount++
        }

        val pBase = t * 9
        positions[pBase] = a.x; positions[pBase + 1] = a.y; positions[pBase + 2] = a.z
        positions[pBase + 3] = b.x; positions[pBase + 4] = b.y; positions[pBase + 5] = b.z
        positions[pBase + 6] = c.x; positions[pBase + 7] = c.y; positions[pBase + 8] = c.z

        val cr = color.toRByte()
        val cg = color.toGByte()
        val cb = color.toBByte()
        val ca = color.toAByte()
        val cBase = t * 12
        for (k in 0 until 3) {
            val o = cBase + k * 4
            colors[o] = cr
            colors[o + 1] = cg
            colors[o + 2] = cb
            colors[o + 3] = ca
        }

        triCenterX[t] = center.x
        triCenterY[t] = center.y
        triCenterZ[t] = center.z
        triRadius[t] = approxRadius
        recordTriAfter(t)
    }

    private fun collapseTriangleOffscreen(t: Int) {
        recordTriBefore(t)
        if (triActive[t]) {
            triActive[t] = false
            activeTriangleCount = (activeTriangleCount - 1).coerceAtLeast(0)
        }
        val pBase = t * 9
        for (k in 0 until 3) {
            positions[pBase + k * 3] = 0f
            positions[pBase + k * 3 + 1] = OFFSCREEN_Y
            positions[pBase + k * 3 + 2] = 0f
        }
        recordTriAfter(t)
    }

    private fun ensureUndoGroup(recordUndo: Boolean) {
        if (!recordUndo) return
        if (activeUndoDelta == null) {
            activeUndoDelta = UndoDelta(prevCursor = writeTriCursor)
            redoStack.clear()
        }
    }

    private fun captureTriSnapshot(t: Int): TriSnapshot {
        val posCopy = FloatArray(9)
        val colCopy = ByteArray(12)
        System.arraycopy(positions, t * 9, posCopy, 0, 9)
        System.arraycopy(colors, t * 12, colCopy, 0, 12)
        return TriSnapshot(posCopy, colCopy, triCenterX[t], triCenterY[t], triCenterZ[t], triRadius[t], triActive[t])
    }

    private fun recordTriBefore(t: Int) {
        val delta = activeUndoDelta ?: return
        if (!delta.beforeTris.containsKey(t)) {
            delta.beforeTris[t] = captureTriSnapshot(t)
        }
    }

    private fun recordTriAfter(t: Int) {
        val delta = activeUndoDelta ?: return
        delta.afterTris[t] = captureTriSnapshot(t)
    }

    private fun applyTriSnapshot(t: Int, snap: TriSnapshot) {
        if (triActive[t] && !snap.active) {
            activeTriangleCount = (activeTriangleCount - 1).coerceAtLeast(0)
        } else if (!triActive[t] && snap.active) {
            activeTriangleCount++
        }
        triActive[t] = snap.active
        System.arraycopy(snap.pos, 0, positions, t * 9, 9)
        System.arraycopy(snap.col, 0, colors, t * 12, 12)
        triCenterX[t] = snap.cx
        triCenterY[t] = snap.cy
        triCenterZ[t] = snap.cz
        triRadius[t] = snap.r
    }

    private fun recordCellBefore(key: Long, existing: CellEntry?) {
        val delta = activeUndoDelta ?: return
        if (!delta.beforeCells.containsKey(key)) {
            delta.beforeCells[key] = existing
        }
    }

    private fun recordCellAfter(key: Long, updated: CellEntry?) {
        val delta = activeUndoDelta ?: return
        delta.afterCells[key] = updated
    }

    private fun applyCellChange(key: Long, target: CellEntry?) {
        val current = surfaceCells[key]
        if (current == target) return
        if (current != null) subtractCellArea(current)
        if (target != null) {
            surfaceCells[key] = target
            addCellArea(target)
        } else {
            surfaceCells.remove(key)
        }
    }

    private fun resetBuffersOffscreen() {
        for (t in 0 until maxTriangles) {
            triActive[t] = false
            val pBase = t * 9
            for (k in 0 until 3) {
                positions[pBase + k * 3] = 0f
                positions[pBase + k * 3 + 1] = OFFSCREEN_Y
                positions[pBase + k * 3 + 2] = 0f
            }
        }
        colors.fill(255.toByte())
    }

    private fun recordSurfaceCoverage(
        center: Vec3f,
        uAxis: Vec3f,
        vAxis: Vec3f,
        radius: Float,
        owner: Byte,
        group: SemanticHudGroup,
    ) {
        if (owner == PaintOwner.UNPAINTED) return
        val steps = (radius / COVERAGE_CELL_SIZE).toInt().coerceIn(0, 6)
        val rSq = radius * radius
        for (iu in -steps..steps) {
            for (iv in -steps..steps) {
                val du = iu * COVERAGE_CELL_SIZE
                val dv = iv * COVERAGE_CELL_SIZE
                if (du * du + dv * dv > rSq && steps > 0) continue
                val pt = center + uAxis * du + vAxis * dv
                val cx = floor(pt.x / COVERAGE_CELL_SIZE).toInt()
                val cy = floor(pt.y / COVERAGE_CELL_SIZE).toInt()
                val cz = floor(pt.z / COVERAGE_CELL_SIZE).toInt()
                val key = packCellKey(cx, cy, cz)
                val existing = surfaceCells[key]
                if (existing?.owner == owner) continue
                recordCellBefore(key, existing)
                if (existing != null) {
                    subtractCellArea(existing)
                }
                val entry = CellEntry(owner, group)
                surfaceCells[key] = entry
                addCellArea(entry)
                recordCellAfter(key, entry)
            }
        }
    }

    private fun addCellArea(entry: CellEntry) {
        if (entry.owner == PaintOwner.PLAYER) {
            playerFineAreaSqm += COVERAGE_CELL_AREA_SQM
            playerAreaByGroup[entry.group.ordinal] += COVERAGE_CELL_AREA_SQM
        } else if (entry.owner == PaintOwner.AI) {
            aiFineAreaSqm += COVERAGE_CELL_AREA_SQM
            aiAreaByGroup[entry.group.ordinal] += COVERAGE_CELL_AREA_SQM
        }
    }

    private fun subtractCellArea(entry: CellEntry) {
        if (entry.owner == PaintOwner.PLAYER) {
            playerFineAreaSqm = (playerFineAreaSqm - COVERAGE_CELL_AREA_SQM).coerceAtLeast(0f)
            playerAreaByGroup[entry.group.ordinal] =
                (playerAreaByGroup[entry.group.ordinal] - COVERAGE_CELL_AREA_SQM).coerceAtLeast(0f)
        } else if (entry.owner == PaintOwner.AI) {
            aiFineAreaSqm = (aiFineAreaSqm - COVERAGE_CELL_AREA_SQM).coerceAtLeast(0f)
            aiAreaByGroup[entry.group.ordinal] =
                (aiAreaByGroup[entry.group.ordinal] - COVERAGE_CELL_AREA_SQM).coerceAtLeast(0f)
        }
    }

    private fun nextMicroLayerOffset(): Float {
        val layer = layerCounter % MICRO_LAYER_COUNT
        layerCounter++
        return BASE_SURFACE_OFFSET + layer * MICRO_LAYER_STEP
    }

    companion object {
        const val DEFAULT_MAX_TRIANGLES = 32_000
        private const val MAX_UNDO_STEPS = 30
        private const val OFFSCREEN_Y = -100f
        private const val BASE_SURFACE_OFFSET = 0.0030f
        private const val MICRO_LAYER_STEP = 0.00007f
        private const val MICRO_LAYER_COUNT = 80
        private const val CONTINUOUS_STROKE_GAP_MS = 180L
        private const val COVERAGE_CELL_SIZE = 0.06f
        private const val COVERAGE_CELL_AREA_SQM = COVERAGE_CELL_SIZE * COVERAGE_CELL_SIZE
        private const val EDGE_BINARY_SEARCH_STEPS = 4

        fun orientNormalTowardView(hitPos: Vec3f, rawNormal: Vec3f, viewOrigin: Vec3f): Vec3f {
            val n = rawNormal.normalized()
            val toView = viewOrigin - hitPos
            return if (n.dot(toView) < 0f) n * -1f else n
        }

        fun buildTangentBasis(normal: Vec3f): Pair<Vec3f, Vec3f> {
            val ref = if (abs(normal.y) < 0.9f) Vec3f(0f, 1f, 0f) else Vec3f(1f, 0f, 0f)
            val u = ref.cross(normal).normalized()
            val v = normal.cross(u).normalized()
            return Pair(u, v)
        }

        private fun packCellKey(cx: Int, cy: Int, cz: Int): Long {
            val mask = 0x1FFFFFL
            val px = (cx.toLong() + 0x100000L) and mask
            val py = (cy.toLong() + 0x100000L) and mask
            val pz = (cz.toLong() + 0x100000L) and mask
            return (px shl 42) or (py shl 21) or pz
        }
    }
}

/**
 * Single-Draw-Call 3D Surface Paint Canvas mounted in the Full Space Stage.
 * Renders up to 24,000 fine surface-conforming brush ribbon & Splatoon ink splat triangles
 * completely decoupled from the underlying scanned room's triangle size.
 */
class SurfacePaintCanvas(
    maxTriangles: Int = SurfacePaintBuffer.DEFAULT_MAX_TRIANGLES,
) {
    val rootEntity: Entity = Entity().apply { setName("SurfacePaintCanvasRoot") }
    val buffer: SurfacePaintBuffer = SurfacePaintBuffer(maxTriangles)

    private var canvasMesh: MeshResource? = null
    private var canvasEntity: ModelEntity? = null
    private var canvasMaterial: UnlitMaterial? = null
    private var currentOpacityMode: CanvasOpacityMode = CanvasOpacityMode.IMMERSIVE
    private var initialized = false
    private var entityAttached = false

    /** Keeps painted ink synced with Safety Passthrough opacity so people/pets remain visible behind painted walls. */
    fun setCanvasOpacityMode(mode: CanvasOpacityMode) {
        currentOpacityMode = mode
        val mat = canvasMaterial ?: return
        applyOpacityMode(mat, mode)
    }

    private fun applyOpacityMode(mat: UnlitMaterial, mode: CanvasOpacityMode) {
        if (mode.alpha >= 0.99f) {
            mat.setBlendingMode(BlendingMode.OPAQUE)
            mat.setOpacity(1.0f)
            mat.setBaseColor(Color4.WHITE)
            mat.setDepthWrite(true)
        } else {
            // Keep ink slightly richer than bare white walls while remaining safely see-through
            val inkAlpha = (mode.alpha + 0.08f).coerceAtMost(0.92f)
            mat.setBlendingMode(BlendingMode.TRANSPARENT)
            mat.setOpacity(inkAlpha)
            mat.setBaseColor(Color4(1f, 1f, 1f, inkAlpha))
            mat.setDepthWrite(true)
        }
    }

    fun initialize() {
        if (initialized) return
        try {
            val descriptor = RawMeshDescriptorBuilder().use { b ->
                b
                    .streamLayout(RawMeshStreamLayout(POS_STREAM_SLOT, 0, 12))
                    .streamLayout(RawMeshStreamLayout(COLOR_STREAM_SLOT, 0, 4))
                    .streamAttribute(
                        RawMeshStreamAttribute(
                            attribute = MeshVertexAttribute.POSITION,
                            valueType = MeshVertexAttributeType.FLOAT3,
                            isNormalized = false,
                            recordByteOffset = 0,
                            streamLayoutIndex = POS_STREAM_SLOT,
                        ),
                    )
                    .streamAttribute(
                        RawMeshStreamAttribute(
                            attribute = MeshVertexAttribute.COLOR,
                            valueType = MeshVertexAttributeType.UBYTE4,
                            isNormalized = true,
                            recordByteOffset = 0,
                            streamLayoutIndex = COLOR_STREAM_SLOT,
                        ),
                    )
                    .vertexCount(buffer.maxVertices)
                    .indexCount(buffer.maxVertices)
                    .indexType(MeshIndexSizeType.UNSIGNED_INT)
                    .isDynamic(true)
                    // Generous room bounds so frustum culling never clips strokes on ceilings/walls
                    .boundingBox(BoundingBox(Vector3(0f, 1.5f, 0f), Vector3(12f, 8f, 12f)))
                    .addSubMesh(0, buffer.maxVertices, 0, "surface_paint_strokes", PrimitiveType.TRIANGLES)
                    .build()
            }

            val rawMesh = RawMesh.create(descriptor)
            rawMesh.populateVertexBuffer(POS_STREAM_SLOT) { bb ->
                bb.order(ByteOrder.nativeOrder())
                buffer.writePositionsTo(bb)
                true
            }
            rawMesh.populateVertexBuffer(COLOR_STREAM_SLOT) { bb ->
                bb.order(ByteOrder.nativeOrder())
                buffer.writeColorsTo(bb)
                true
            }
            rawMesh.populateIndicesBuffer { bb ->
                bb.order(ByteOrder.nativeOrder())
                for (i in 0 until buffer.maxVertices) {
                    bb.putInt(i)
                }
                true
            }

            val mesh = MeshResource.createWithRawMesh(rawMesh, "fine_surface_paint_canvas").also {
                canvasMesh = it
            }
            val mat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
                setBaseColor(Color4.WHITE)
                setPolygonFillMode(PolygonFillMode.FILL)
                setCullingMode(MaterialCullingMode.NONE)
                setApplyToneMapping(false)
                applyOpacityMode(this, currentOpacityMode)
                toGlobal()
            }.also { canvasMaterial = it }

            canvasEntity = ModelEntity(mesh, mat).apply {
                setName("FineSurfacePaintMesh")
            }
            // Attach to scene graph lazily on first paint stroke so GPU never shades empty triangles!
            entityAttached = false

            buffer.clearDirty()
            initialized = true
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to initialize SurfacePaintCanvas: ${t.message}", t)
        }
    }

    /** Flushes modified fine paint strokes to GPU in-place (1 Draw Call, < 0.2ms). */
    fun syncIfDirty() {
        if (!initialized || !buffer.isDirty) return
        val entity = canvasEntity
        if (entity != null) {
            val hasStrokes = buffer.activeTriangleCount > 0
            if (hasStrokes && !entityAttached) {
                rootEntity.addChild(entity)
                entityAttached = true
            } else if (!hasStrokes && entityAttached) {
                rootEntity.removeChild(entity)
                entityAttached = false
            }
        }
        val mesh = canvasMesh ?: return
        val posOk = runCatching {
            mesh.updateRawMeshVertexBuffer(POS_STREAM_SLOT) { bb ->
                bb.order(ByteOrder.nativeOrder())
                buffer.writePositionsTo(bb)
                true
            }
        }.getOrDefault(false)
        val colOk = runCatching {
            mesh.updateRawMeshVertexBuffer(COLOR_STREAM_SLOT) { bb ->
                bb.order(ByteOrder.nativeOrder())
                buffer.writeColorsTo(bb)
                true
            }
        }.getOrDefault(false)
        if (posOk && colOk) {
            buffer.clearDirty()
        }
    }

    fun clearAll() {
        buffer.clearAll()
        syncIfDirty()
    }

    fun destroy() {
        runCatching { canvasEntity?.destroy() }
        runCatching { canvasMesh?.close() }
        canvasEntity = null
        canvasMesh = null
        canvasMaterial = null
        entityAttached = false
        initialized = false
    }

    companion object {
        private const val TAG = "SurfacePaintCanvas"
        private const val POS_STREAM_SLOT = 0
        private const val COLOR_STREAM_SLOT = 1
    }
}
