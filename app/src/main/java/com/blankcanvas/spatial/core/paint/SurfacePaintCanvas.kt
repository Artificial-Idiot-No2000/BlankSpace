package com.blankcanvas.spatial.core.paint

import android.util.Log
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
    private var lastStrokeNormal: Vec3f? = null
    private var lastStrokeColorArgb: Int = 0
    private var lastStrokeTimeMs: Long = 0L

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
    ): Int {
        val normal = orientNormalTowardView(hitPos, rawNormal, viewOrigin)
        val offset = nextMicroLayerOffset()
        val liftedPos = hitPos + normal * offset
        val (uAxis, vAxis) = buildTangentBasis(normal)
        val argb = color.toArgbInt()

        var addedTris = 0
        val prevPos = lastStrokePos
        val prevNorm = lastStrokeNormal
        val isContinuation = prevPos != null &&
            prevNorm != null &&
            (nowMs - lastStrokeTimeMs) <= CONTINUOUS_STROKE_GAP_MS &&
            lastStrokeColorArgb == argb &&
            prevNorm.dot(normal) > 0.65f

        if (isContinuation) {
            val delta = liftedPos - prevPos
            val dist = delta.length()
            val minSegDist = (radiusMeters * 0.28f).coerceIn(0.0010f, 0.004f)
            if (dist in minSegDist..0.32f) {
                val segDir = delta * (1f / dist)
                val side = normal.cross(segDir).normalized() * radiusMeters
                val p0 = prevPos - side
                val p1 = prevPos + side
                val p2 = liftedPos + side
                val p3 = liftedPos - side
                val mid = (prevPos + liftedPos) * 0.5f
                writeTriangle(p0, p1, p2, color, mid, radiusMeters + dist * 0.5f)
                writeTriangle(p0, p2, p3, color, mid, radiusMeters + dist * 0.5f)
                addedTris += 2
            }
        }

        // Rounded circular cap at current tip
        addedTris += writeFanDisc(
            center = liftedPos,
            uAxis = uAxis,
            vAxis = vAxis,
            radius = radiusMeters,
            segments = 10,
            organicWobble = 0f,
            color = color,
        )

        recordSurfaceCoverage(hitPos, uAxis, vAxis, radiusMeters, owner, semanticCategory.hudGroup)

        lastStrokePos = liftedPos
        lastStrokeNormal = normal
        lastStrokeColorArgb = argb
        lastStrokeTimeMs = nowMs
        isDirty = true
        return addedTris
    }

    /**
     * Stamps a Splatoon-inspired organic liquid ink blob with wavy edges + tiny satellite droplets.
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
    ): Int {
        val normal = orientNormalTowardView(hitPos, rawNormal, viewOrigin)
        val offset = nextMicroLayerOffset()
        val liftedPos = hitPos + normal * offset
        val (uAxis, vAxis) = buildTangentBasis(normal)

        var addedTris = writeFanDisc(
            center = liftedPos,
            uAxis = uAxis,
            vAxis = vAxis,
            radius = radiusMeters,
            segments = 14,
            organicWobble = 0.24f,
            color = color,
        )

        if (includeSatelliteDrops) {
            val dropCount = 3
            for (d in 0 until dropCount) {
                val angle = random.nextFloat() * (PI.toFloat() * 2f)
                val dist = radiusMeters * (1.12f + random.nextFloat() * 0.45f)
                val dropRadius = radiusMeters * (0.16f + random.nextFloat() * 0.14f)
                val dropCenter = liftedPos +
                    uAxis * (cos(angle) * dist) +
                    vAxis * (sin(angle) * dist)
                addedTris += writeFanDisc(
                    center = dropCenter,
                    uAxis = uAxis,
                    vAxis = vAxis,
                    radius = dropRadius,
                    segments = 7,
                    organicWobble = 0.15f,
                    color = color,
                )
            }
        }

        if (recordCoverage) {
            recordSurfaceCoverage(hitPos, uAxis, vAxis, radiusMeters * 1.05f, owner, semanticCategory.hudGroup)
        }
        // Break precision ribbon chain on scatter/bomb splats
        lastStrokePos = null
        isDirty = true
        return addedTris
    }

    /**
     * Cleanly erases painted surface strokes within [radiusMeters] around [impactPos],
     * revealing the crisp bleached white model and dark outlines underneath.
     */
    fun eraseAt(impactPos: Vec3f, radiusMeters: Float): Int {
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
                        val removed = surfaceCells.remove(key)
                        if (removed != null) {
                            subtractCellArea(removed)
                        }
                    }
                }
            }
        }

        lastStrokePos = null
        if (erased > 0) {
            isDirty = true
        }
        return erased
    }

    fun breakStrokeChain() {
        lastStrokePos = null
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
        lastStrokeNormal = null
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
        center: Vec3f,
        uAxis: Vec3f,
        vAxis: Vec3f,
        radius: Float,
        segments: Int,
        organicWobble: Float,
        color: PaintColor,
    ): Int {
        val twoPi = (PI * 2.0).toFloat()
        val phase1 = if (organicWobble > 0f) random.nextFloat() * twoPi else 0f
        val phase2 = if (organicWobble > 0f) random.nextFloat() * twoPi else 0f
        val lobeFreq1 = if (random.nextBoolean()) 3f else 4f
        val lobeFreq2 = 5f

        var prevRim: Vec3f? = null
        var firstRim: Vec3f? = null
        for (s in 0 until segments) {
            val angle = twoPi * s / segments
            val rScale = if (organicWobble > 0f) {
                1f + organicWobble * 0.65f * sin(lobeFreq1 * angle + phase1) +
                    organicWobble * 0.35f * cos(lobeFreq2 * angle + phase2)
            } else {
                1f
            }
            val r = radius * rScale.coerceAtLeast(0.45f)
            val rim = center + uAxis * (cos(angle) * r) + vAxis * (sin(angle) * r)
            if (firstRim == null) firstRim = rim
            if (prevRim != null) {
                writeTriangle(center, prevRim, rim, color, center, radius)
            }
            prevRim = rim
        }
        if (prevRim != null && firstRim != null) {
            writeTriangle(center, prevRim, firstRim, color, center, radius)
        }
        return segments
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
    }

    private fun collapseTriangleOffscreen(t: Int) {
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
                if (existing != null) {
                    subtractCellArea(existing)
                }
                val entry = CellEntry(owner, group)
                surfaceCells[key] = entry
                addCellArea(entry)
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
        const val DEFAULT_MAX_TRIANGLES = 24_000
        private const val OFFSCREEN_Y = -100f
        private const val BASE_SURFACE_OFFSET = 0.0030f
        private const val MICRO_LAYER_STEP = 0.00007f
        private const val MICRO_LAYER_COUNT = 80
        private const val CONTINUOUS_STROKE_GAP_MS = 180L
        private const val COVERAGE_CELL_SIZE = 0.06f
        private const val COVERAGE_CELL_AREA_SQM = COVERAGE_CELL_SIZE * COVERAGE_CELL_SIZE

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
    private var initialized = false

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
                toGlobal()
            }.also { canvasMaterial = it }

            canvasEntity = ModelEntity(mesh, mat).apply {
                setName("FineSurfacePaintMesh")
            }.also { rootEntity.addChild(it) }

            buffer.clearDirty()
            initialized = true
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to initialize SurfacePaintCanvas: ${t.message}", t)
        }
    }

    /** Flushes modified fine paint strokes to GPU in-place (1 Draw Call, < 0.2ms). */
    fun syncIfDirty() {
        if (!initialized || !buffer.isDirty) return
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
        initialized = false
    }

    companion object {
        private const val TAG = "SurfacePaintCanvas"
        private const val POS_STREAM_SLOT = 0
        private const val COLOR_STREAM_SLOT = 1
    }
}
