package com.blankcanvas.spatial.core.paint

import android.util.Log
import com.blankcanvas.spatial.core.mesh.DynamicColorMesh
import com.blankcanvas.spatial.core.mesh.TriangleVisibility
import com.blankcanvas.spatial.core.mesh.CanvasOpacityMode
import com.blankcanvas.spatial.core.mesh.PaintColor
import com.blankcanvas.spatial.core.mesh.SemanticCategory
import com.blankcanvas.spatial.core.mesh.SemanticHudGroup
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.pico.spatial.core.ecs.Entity
import com.blankcanvas.spatial.core.mesh.contourOrder
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.PolygonFillMode
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt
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
 * Pure Kotlin paged triangle buffer backing [SurfacePaintCanvas] so ribbon strokes, Splatoon-style
 * organic ink splats, erasing, and deduplicated 3D surface coverage are 100% unit-testable.
 */
class SurfacePaintBuffer(
    val maxTriangles: Int = DEFAULT_MAX_TRIANGLES,
    private val random: Random = Random.Default,
) {
    val maxVertices: Int = maxTriangles * 3

    // Keep CPU storage aligned with each independently uploaded mesh. Resizing a shared
    // array would invalidate the references held by already-visible SDK pages.
    internal class Geometry(val size: Int) {
        val positions = FloatArray(size*9)
        val colors = ByteArray(size*12)
        val cx = FloatArray(size)
        val cy = FloatArray(size)
        val cz = FloatArray(size)
        val radius = FloatArray(size)
    }
    private val geometry = arrayOfNulls<Geometry>((maxTriangles + PAGE_TRIANGLES - 1) / PAGE_TRIANGLES)
    internal val allocatedTriangles get() = geometry.sumOf { it?.size ?: 0 }
    internal fun geometryPage(page: Int) =
        geometry[page] ?: Geometry(pageSize(page)).also { geometry[page] = it }
    private fun geometryFor(t: Int) = geometryPage(t / PAGE_TRIANGLES)

    /** Contiguous diagnostic copies. Rendering and hit testing work directly on individual pages. */
    val positions: FloatArray get() = FloatArray(maxVertices * 3).also { result ->
        geometry.forEachIndexed { i,p -> p?.positions?.copyInto(result, i*PAGE_TRIANGLES*9) }
    }
    val colors: ByteArray get() = ByteArray(maxVertices * 4).also { result ->
        geometry.forEachIndexed { i,p -> p?.colors?.copyInto(result, i*PAGE_TRIANGLES*12) }
    }

    private val triActive = BooleanArray(maxTriangles)
    private val occupied = java.util.BitSet(maxTriangles)
    private val attributes = IntArray(maxTriangles)
    internal val inkAnchors = InkAnchors()
    internal var inkBoardLookup: ((Int) -> ArtBoard?)? = null
    private var highWater = 0
    var visibleLayers = 7
        private set
    var paintAttributes = 0
    var hasTransparency = false
        private set
    // Shared by two nibs. A probe of the current flag alone may report the
    // previous hand's refusal when the active nib is stationary and skips reserve().
    internal var capacityRefusals = 0L
        private set
    var capacityBlocked = false
        private set(value) {
            if (value) capacityRefusals++
            field = value
        }

    /** A stamp must fit in full. A wrapped cursor can only reuse erased slots. */
    internal fun reserve(count: Int): Boolean {
        capacityBlocked = count > maxTriangles - activeTriangleCount
        return !capacityBlocked
    }

    internal fun visible(t: Int) = (visibleLayers and (1 shl (attributes[t] and 3))) != 0

    fun setVisibleLayers(mask: Int) {
        val changedLayers = visibleLayers xor (mask and 7)
        if (changedLayers == 0) return
        visibleLayers = mask and 7
        for (i in 0 until highWater) {
            if (triActive[i] && changedLayers and (1 shl (attributes[i] and 3)) != 0) {
                markTriangle(i, true)
                isDirty = true
            }
        }
    }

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

    // Separate interpolation history, one document and one undo group for a simultaneous stroke.
    private class Nib {
        var lastStrokePos: Vec3f? = null
        var lastStrokeRawPos: Vec3f? = null
        var lastStrokeNormal: Vec3f? = null
        var lastStrokeColorArgb: Int = 0
        var lastStrokeRadius = 0f
        var lastStrokeOwner = PaintOwner.UNPAINTED
        var lastStrokeTimeMs: Long = 0L
        var lastCategory:SemanticCategory?=null
        fun clear() {
            lastStrokePos = null
            lastStrokeRawPos = null
            lastStrokeNormal = null
            lastCategory=null
        }
    }
    private val mainNib = Nib()
    private val otherNib = Nib()
    private var nib = mainNib

    internal fun useOtherNib(other: Boolean) { nib = if (other) otherNib else mainNib }
    internal fun liftNib(other: Boolean) { (if (other) otherNib else mainNib).clear() }

    // 30-step per-stroke Undo / Redo history (zero extra GPU buffers)
    private class TriSnapshot(
        val pos: FloatArray,
        val col: ByteArray,
        val cx: Float,
        val cy: Float,
        val cz: Float,
        val r: Float,
        val active: Boolean,
        val attributes: Int,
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

    init { require(maxTriangles > 0) }

    fun getPlayerFineAreaForGroup(group: SemanticHudGroup): Float = playerAreaByGroup[group.ordinal]
    fun getAiFineAreaForGroup(group: SemanticHudGroup): Float = aiAreaByGroup[group.ordinal]

    // A center ray is much cheaper than projecting every point on the rim of a new cap.
    // Budget the two independently, including when several pointer events share one frame.
    private var clothRays = CLOTH_RAYS_PER_FRAME
    private var clothStamps = CLOTH_STAMPS_PER_FRAME
    internal fun beginFrame() {
        clothRays = CLOTH_RAYS_PER_FRAME
        clothStamps = CLOTH_STAMPS_PER_FRAME
    }

    private fun sameSlope(point: Vec3f, normal: Vec3f): Boolean {
        val previous = nib.lastStrokeRawPos ?: return false
        val n = nib.lastStrokeNormal ?: return false
        return n.dot(normal) > .97f && abs((point - previous).dot(n)) <= .0025f
    }

    private fun stampCloth(hit: MeshRaycastHit, eye: Vec3f, radius: Float, color: PaintColor,
                           owner: Byte, probe: SurfaceProbeFn): Boolean {
        // Leave enough room for the actual input sample, even just before the canvas fills up.
        if (clothStamps == 0 || maxTriangles-activeTriangleCount < (if (radius >= .028f) 72 else 32)) {
            nib.clear()
            return false
        }
        clothStamps--
        addPrecisionStroke(hit.position, hit.normal, radius, color, owner, hit.semanticCategory,
            eye, probe = probe, recordUndo = false, continuousGesture = true)
        return true
    }

    /** A straight chord can run through a fold. Re-sample visible cloth itself
     * in the painter's view. Leave holes, other objects and big depth jumps alone. */
    internal fun traceCloth(end:Vec3f, eye:Vec3f, radius:Float, color:PaintColor, owner:Byte,
                            probe:SurfaceProbeFn, endNormal: Vec3f? = null,
                            intersect:(Vec3f,Float)->MeshRaycastHit?) {
        val from=nib.lastStrokeRawPos ?: return
        if (nib.lastCategory!=SemanticCategory.CURTAIN || nib.lastStrokeOwner!=owner ||
            nib.lastStrokeColorArgb!=color.toArgbInt() || nib.lastStrokeRadius!=radius) return
        val a=from-eye
        val b=end-eye
        val near=minOf(a.length(),b.length())
        val chord=(end-from).length()
        if (near<.1f || chord>1.25f || abs(a.length()-b.length())>.45f) {
            nib.clear()
            return
        }
        val projected=(a.normalized()-b.normalized()).length()*near
        val spacing = (radius * .80f).coerceIn(.006f, .013f)
        if (projected <= spacing) return
        val steps = kotlin.math.ceil(projected / spacing).toInt().coerceIn(1, clothRays + 1)
        if (steps == 1 || projected > steps * .032f) {
            // With no observations, never turn two separated sheets into a straight bridge.
            if (chord > radius * 1.2f) nib.clear()
            return
        }
        var previous: MeshRaycastHit? = null
        for (i in 1 until steps) {
            clothRays--
            val ray=a+(b-a)*(i.toFloat()/steps)
            val depth = ray.length()
            val hit=intersect(ray.normalized(),depth+.24f)
            if (hit==null || hit.semanticCategory!=SemanticCategory.CURTAIN ||
                abs(hit.distance-depth)>.24f) {
                previous?.let { if (!stampCloth(it, eye, radius, color, owner, probe)) return }
                previous = null
                nib.clear()
                continue
            }
            // Keep both sides of a crease. Straight, verified spans only need a short ribbon.
            val normal = orientNormalTowardView(hit.position, hit.normal, eye)
            if (!sameSlope(hit.position, normal)) {
                previous?.let { if (!stampCloth(it, eye, radius, color, owner, probe)) return }
                if (!stampCloth(hit, eye, radius, color, owner, probe)) return
                previous = null
            } else if (nib.lastStrokeRawPos!!.distanceSquaredTo(hit.position) >= .078f*.078f) {
                if (!stampCloth(hit, eye, radius, color, owner, probe)) return
                previous = null
            } else previous = hit
        }
        if (endNormal == null || !sameSlope(end, orientNormalTowardView(end, endNormal, eye))) {
            previous?.let { stampCloth(it, eye, radius, color, owner, probe) }
        }
    }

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
        continuousGesture: Boolean = false,
    ): Int {
        val capCost = if (probe != null && radiusMeters >= .028f) 30 else 10
        val interval = nowMs - nib.lastStrokeTimeMs
        val sameStroke = interval in 0L..(if (continuousGesture) HELD_SAMPLE_GAP_MS else CONTINUOUS_STROKE_GAP_MS)
        // A stationary precision hold already has a cap. Avoid duplicating geometry and probes.
        val previous = nib.lastStrokeRawPos
        if (previous != null && sameStroke && nib.lastStrokeColorArgb == color.toArgbInt() &&
            nib.lastStrokeRadius == radiusMeters && nib.lastStrokeOwner == owner &&
            (previous == hitPos || continuousGesture && previous.distanceSquaredTo(hitPos) < 0.000001f)) {
            nib.lastStrokeTimeMs = nowMs
            return 0
        }
        if (!reserve(capCost)) return 0
        val normal = orientNormalTowardView(hitPos, rawNormal, viewOrigin)
        val offset = nextMicroLayerOffset()
        val cloth = semanticCategory == SemanticCategory.CURTAIN
        val liftedPos = lift(hitPos, normal, offset, viewOrigin, cloth)
        val (uAxis, vAxis) = buildTangentBasis(normal)
        val argb = color.toArgbInt()

        var addedTris = 0
        val prevPos = nib.lastStrokePos
        val prevRaw = nib.lastStrokeRawPos
        val prevNorm = nib.lastStrokeNormal
        val touchesCloth = semanticCategory == SemanticCategory.CURTAIN || nib.lastCategory == SemanticCategory.CURTAIN
        val isContinuation = prevPos != null &&
            prevRaw != null &&
            prevNorm != null &&
            sameStroke &&
            nib.lastStrokeOwner == owner &&
            nib.lastStrokeColorArgb == argb &&
            prevNorm.dot(normal) > 0.65f &&
            (!touchesCloth || nib.lastCategory == semanticCategory &&
                abs((hitPos - prevRaw).dot(prevNorm + normal)) < .009f)

        ensureUndoGroup(recordUndo)
        if (isContinuation) {
            val delta = liftedPos - prevPos!!
            val dist = delta.length()
            val minSegDist = (radiusMeters * 0.28f).coerceIn(0.0010f, 0.004f)
            // At low frame rates a single drag can skip several decimetres. Verify the
            // intermediate surface before joining sparse samples, never across an open gap.
            val maxJoin = if (continuousGesture) 1.85f else .85f
            val verify = dist > .32f || continuousGesture && probe != null && dist > .09f
            val join = dist in minSegDist..maxJoin && (!verify ||
                (probe != null && prevNorm!!.dot(normal) > .96f &&
                    hasContinuousSurface(prevRaw!!, hitPos, normal, dist, probe)))
            if (join) {
                // Split long recovered segments. An eraser must only cut near the contact,
                // never remove a metre of ribbon with one touch.
                val pieces = if (continuousGesture) kotlin.math.ceil(dist / .065f).toInt() else 1
                if (!reserve(capCost + 2 * pieces)) return 0
                val segDir = delta * (1f / dist)
                val sideDir = normal.cross(segDir).normalized()
                val p0 = projectRimVertex(prevRaw!!, prevNorm!!, sideDir * -1f, radiusMeters, offset, viewOrigin, probe, cloth)
                val p1 = projectRimVertex(prevRaw, prevNorm, sideDir, radiusMeters, offset, viewOrigin, probe, cloth)
                val p2 = projectRimVertex(hitPos, normal, sideDir, radiusMeters, offset, viewOrigin, probe, cloth)
                val p3 = projectRimVertex(hitPos, normal, sideDir * -1f, radiusMeters, offset, viewOrigin, probe, cloth)
                var left = p0
                var right = p1
                val r = radiusMeters + dist * .5f / pieces
                for (i in 1..pieces) {
                    val f = i.toFloat() / pieces
                    val endLeft = if (i == pieces) p3 else p0 + (p3 - p0) * f
                    val endRight = if (i == pieces) p2 else p1 + (p2 - p1) * f
                    val mid = prevPos + delta * ((i - .5f) / pieces)
                    writeTriangle(left, right, endRight, color, mid, r)
                    writeTriangle(left, endRight, endLeft, color, mid, r)
                    left = endLeft
                    right = endRight
                }
                // Count the actual path, not only the two tip positions.
                val intervals = kotlin.math.ceil(dist / COVERAGE_CELL_SIZE).toInt()
                for (i in 1 until intervals) {
                    val point = prevRaw + (hitPos - prevRaw) * (i.toFloat() / intervals)
                    recordSurfaceCoverage(point, uAxis, vAxis, radiusMeters, owner, semanticCategory.hudGroup)
                }
                addedTris += 2 * pieces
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
            cloth = cloth,
        )

        recordSurfaceCoverage(hitPos, uAxis, vAxis, radiusMeters, owner, semanticCategory.hudGroup)

        nib.lastStrokePos = liftedPos
        nib.lastStrokeRawPos = hitPos
        nib.lastStrokeNormal = normal
        nib.lastStrokeColorArgb = argb
        nib.lastStrokeRadius = radiusMeters
        nib.lastStrokeOwner = owner
        nib.lastCategory = semanticCategory
        nib.lastStrokeTimeMs = nowMs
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
        if (!reserve((if (probe != null && radiusMeters >= .028f) 42 else 14) +
                (if (includeSatelliteDrops) 21 else 0))) return 0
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
        // AI attacks may land between two samples of a player's active drag.
        if (owner != PaintOwner.AI) {
        nib.clear()
        }
        isDirty = true
        return addedTris
    }

    /**
     * Cleanly erases painted surface strokes within [radiusMeters] around [impactPos],
     * revealing the crisp bleached white model and dark outlines underneath.
     */
    fun eraseAt(impactPos: Vec3f, radiusMeters: Float, recordUndo: Boolean = true, layer: Int? = null, board:Int=0): Int =
        erase(impactPos, radiusMeters, recordUndo, layer, board, null, null)

    /** The editor has already checked that both ends are on one continuous drawing surface. */
    internal fun eraseStroke(from: Contact?, to: Contact, radius: Float, layer: Int): Int =
        erase(to.pos, radius, false, layer, to.board, from?.pos, to)

    private val eraserCut by lazy(LazyThreadSafetyMode.NONE) { EraserCut() }

    private fun erase(impactPos: Vec3f, radiusMeters: Float, recordUndo: Boolean, layer: Int?,
                      board: Int, from: Vec3f?, tip: Contact?): Int {
        if (tip != null) capacityBlocked = false
        if (activeTriangleCount == 0) return 0
        if (!radiusMeters.isFinite() || radiusMeters <= 0f || !impactPos.lengthSquared().isFinite() ||
            from?.lengthSquared()?.isFinite() == false || tip?.normal?.lengthSquared()?.isFinite() == false) return 0
        ensureUndoGroup(recordUndo)
        // One pass over the ink even on long drags. Never scan the whole canvas per interpolated dot.
        val span = (from ?: impactPos) - impactPos
        val length2 = span.lengthSquared()
        val inverse = if (length2 > .00000001f) 1f/length2 else 0f
        val air = tip?.air
        val airBit = if (air == true) 4 else 0
        val lift = if (tip == null || tip.air) 0f
            else BASE_SURFACE_OFFSET + MICRO_LAYER_COUNT*MICRO_LAYER_STEP + (layer ?: 0)*LAYER_GAP
        var cut: EraserCut? = null
        var erased = 0
        for (t in 0 until highWater) {
            if (!triActive[t] || attributes[t] ushr 30 != board || layer != null && (attributes[t] and 3) != layer ||
                air != null && board == 0 && (attributes[t] and 4) != airBit) continue
            val page = geometryFor(t)
            val slot = t % PAGE_TRIANGLES
            var dx = page.cx[slot] - impactPos.x
            var dy = page.cy[slot] - impactPos.y
            var dz = page.cz[slot] - impactPos.z
            if (inverse != 0f) {
                val f = ((dx*span.x + dy*span.y + dz*span.z) * inverse).coerceIn(0f,1f)
                dx -= f*span.x
                dy -= f*span.y
                dz -= f*span.z
            }
            val d2 = dx*dx + dy*dy + dz*dz
            if (tip == null) {
                // The low-level stamp removal API retains its whole-triangle behavior.
                val threshold = radiusMeters + page.radius[slot] * .65f
                if (d2 > threshold*threshold) continue
            } else {
                val bound = page.radius[slot] + .001f
                val outer = radiusMeters + bound + lift
                if (d2 > outer*outer) continue
                val inner = radiusMeters - bound
                if (inner < 0f || d2 > inner*inner) {
                    // Defer only boundary faces. Fully covered faces free slots first, and
                    // no newly allocated fragment can be revisited by this sweep.
                    if (cut == null) cut = eraserCut.also { it.begin(tip,span,radiusMeters,lift) }
                    cut.candidates.set(t)
                    continue
                }
            }
            collapseTriangleOffscreen(t)
            erased++
        }
        if (cut != null) {
            var t = cut.candidates.nextSetBit(0)
            while (t >= 0) {
                if (cut.trim(vertex(t,0),vertex(t,1),vertex(t,2)) && replaceTrimmed(t,cut.kept)) erased++
                t = cut.candidates.nextSetBit(t+1)
            }
        }

        if (erased == 0) return 0
        if (tip == null) capacityBlocked = false
        nib.clear()
        isDirty = true
        // Room coverage belongs to visible surface ink, not to a nearby sheet or air stroke.
        if (air == true || board != 0) return erased
        if (layer != null) needsLayerRecount = true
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

        return erased
    }

    /** Preserve the original layer, stroke ID, board, material and alpha on every piece. */
    private fun replaceTrimmed(t: Int, points: List<Vec3f>): Boolean {
        if (points.isEmpty()) {
            collapseTriangleOffscreen(t)
            return true
        }
        if (points.size/3 - 1 > maxTriangles-activeTriangleCount) {
            capacityBlocked = true
            return false
        }
        // A trimmed ornament no longer has its original centre and tangent. Never
        // turn each of its fragments into an independent light on the erased path.
        val style = attributes[t] and InkStyle.ANCHOR.inv()
        val argb = argbAt(t)
        val rgb = PaintColor.fromArgb(argb)
        val color = if (argb ushr 24 == 0) rgb.copy(a=0f) else rgb
        for (i in points.indices step 3) {
            val a = points[i]
            val b = points[i+1]
            val c = points[i+2]
            val center = (a+b+c)*(1f/3)
            val radius = sqrt(maxOf(center.distanceSquaredTo(a),center.distanceSquaredTo(b),center.distanceSquaredTo(c)))
            writeTriangle(a,b,c,color,center,radius,style,if (i==0) t else -1)
        }
        return true
    }

    fun breakStrokeChain() {
        mainNib.clear()
        otherNib.clear()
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
        mainNib.clear()
        otherNib.clear()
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
        mainNib.clear()
        otherNib.clear()
        isDirty = true
        return true
    }

    private val historyPages = arrayOfNulls<InkPage>((maxTriangles + HISTORY_PAGE - 1) / HISTORY_PAGE)

    // A separate cache from GPU dirtiness: the renderer clears its flags before pointer-up.
    internal fun captureHistory(): InkHistory {
        val pages = Array(historyPages.size) { page ->
            historyPages[page] ?: packPage(page).also { historyPages[page] = it }
        }
        val cells = LongArray(surfaceCells.size * 2)
        var index = 0
        for ((key, cell) in surfaceCells) {
            cells[index++] = key
            cells[index++] = (cell.group.ordinal.toLong() shl 8) or cell.owner.toLong()
        }
        return InkHistory(pages, cells, playerFineAreaSqm, aiFineAreaSqm, visibleLayers)
    }

    private fun packPage(page: Int): InkPage {
        val start = page * HISTORY_PAGE
        if (start >= highWater) return InkPage.EMPTY
        val end = minOf(highWater, start + HISTORY_PAGE)
        var count = 0
        for (t in start until end) if (triActive[t]) count++
        if (count == 0) return InkPage.EMPTY
        val coords = FloatArray(count * 9)
        val argbs = IntArray(count)
        val props = IntArray(count)
        var out = 0
        for (t in start until end) {
            if (!triActive[t]) continue
            val p = (t % PAGE_TRIANGLES)*9
            geometryFor(t).positions.copyInto(coords, out*9, p, p+9)
            props[out] = attributes[t]
            argbs[out++] = argbAt(t)
        }
        return InkPage(coords, argbs, props)
    }

    fun exportActiveSnapshot(): SurfacePaintSnapshot = captureHistory().asSnapshot()

    /** Restores a previously saved [SurfacePaintSnapshot] with exact 1:1 3D stroke fidelity. */
    fun restoreActiveSnapshot(snapshot: SurfacePaintSnapshot): Int {
        val count = snapshot.triangleArgb.size
        require(count <= maxTriangles && snapshot.triangleCoords.size >= count * 9)
        require(snapshot.attributes.isEmpty() || snapshot.attributes.size == count)
        clearAll()
        visibleLayers = snapshot.visibleLayers and 7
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
            paintAttributes = snapshot.attributes.getOrElse(i) { 0 }
            val argb = snapshot.triangleArgb[i]
            // Palette RGB defaults to opaque, but archived ARGB always contains an explicit alpha.
            val decoded = PaintColor.fromArgb(argb)
            writeTriangle(a, b, c, if (argb ushr 24 == 0) decoded.copy(a = 0f) else decoded, center, approxR)
        }
        paintAttributes = 0
        val cells = snapshot.coverageCells
        for (i in 0 until cells.lastIndex step 2) {
            val meta = cells[i + 1]
            val group = SemanticHudGroup.entries.getOrNull((meta ushr 8).toInt()) ?: continue
            val owner = meta.toByte()
            if (owner == PaintOwner.PLAYER || owner == PaintOwner.AI) {
                applyCellChange(cells[i], CellEntry(owner, group))
            }
        }
        // Preserve aggregate coverage from v2 files, including those re-saved in v3.
        playerFineAreaSqm = snapshot.playerFineAreaSqm
        aiFineAreaSqm = snapshot.aiFineAreaSqm
        isDirty = true
        return count
    }

    // An upload started before a restore must never attach the previous work to this canvas.
    internal var generation = 0L
        private set

    fun clearAll() {
        generation++
        for (page in live.indices) {
            if (live[page] > 0) {
                changed[page] = true
                firstDirty[page] = 0
                endDirty[page] = pageSize(page)
            }
        }
        live.fill(0)
        historyPages.fill(null)
        resetBuffersOffscreen()
        occupied.clear()
        inkAnchors.clear()
        visibleLayers = 7
        needsLayerRecount=false
        paintAttributes = 0
        highWater = 0
        hasTransparency = false
        capacityBlocked = false
        surfaceCells.clear()
        playerFineAreaSqm = 0f
        aiFineAreaSqm = 0f
        playerAreaByGroup.fill(0f)
        aiAreaByGroup.fill(0f)
        writeTriCursor = 0
        layerCounter = 0
        activeTriangleCount = 0
        mainNib.clear()
        otherNib.clear()
        activeUndoDelta = null
        undoStack.clear()
        redoStack.clear()
        isDirty = true
    }

    internal val pageCount = geometry.size
    internal val pageToPrepare: Int
        get() = (highWater + PAGE_TRIANGLES / 4) / PAGE_TRIANGLES

    private val live = IntArray(pageCount)
    private val changed = BooleanArray(pageCount)
    private val firstDirty = IntArray(pageCount) { PAGE_TRIANGLES }
    private val endDirty = IntArray(pageCount)
    internal fun firstDirtyVertex(page: Int) = firstDirty[page] * 3
    internal fun endDirtyVertex(page: Int) = endDirty[page] * 3
    internal fun pageDirty(page: Int) = changed[page]
    internal fun anyPageDirty() = changed.any { it }
    internal fun pageVisible(page: Int) = live[page] > 0

    /** Detached pages have no live vertices. Undo data is immutable and independent. */
    internal fun releaseEmptyPage(index: Int): Boolean {
        if (geometry[index] == null || live[index] > 0 || changed[index]) return false
        geometry[index] = null
        return true
    }
    internal fun pageSize(page: Int) = minOf(PAGE_TRIANGLES, maxTriangles - page * PAGE_TRIANGLES)

    private fun markTriangle(t: Int, active: Boolean) {
        val anchor = attributes[t] and InkStyle.ANCHOR != 0
        if (anchor || inkAnchors.contains(t)) inkAnchors.mark(t, anchor && active && visible(t))
        historyPages[t / HISTORY_PAGE] = null
        val page = t / PAGE_TRIANGLES
        val slot = t % PAGE_TRIANGLES
        firstDirty[page] = minOf(firstDirty[page], slot)
        endDirty[page] = maxOf(endDirty[page], slot + 1)
        changed[page] = true
        if (triActive[t] == active) return
        val delta = if (active) 1 else -1
        live[page] += delta
        activeTriangleCount += delta
        triActive[t] = active
        occupied.set(t, active)
        if (active && t >= highWater) highWater = t + 1
    }

    internal fun retryPage(page: Int) {
        changed[page] = true
        firstDirty[page] = 0
        endDirty[page] = pageSize(page)
        isDirty = true
    }

    internal fun uploaded(page: Int) {
        changed[page] = false
        firstDirty[page] = PAGE_TRIANGLES
        endDirty[page] = 0
    }

    fun clearDirty() {
        changed.fill(false)
        firstDirty.fill(PAGE_TRIANGLES)
        endDirty.fill(0)
        isDirty = false
    }

    internal var battleCells:com.blankcanvas.spatial.core.battle.CellListener?=null

    internal fun ownerAt(point: Vec3f): Byte {
        val x = floor(point.x / COVERAGE_CELL_SIZE).toInt()
        val y = floor(point.y / COVERAGE_CELL_SIZE).toInt()
        val z = floor(point.z / COVERAGE_CELL_SIZE).toInt()
        return surfaceCells[packCellKey(x, y, z)]?.owner ?: PaintOwner.UNPAINTED
    }

    /** Constant cost per mark so a three-minute match cannot consume the creative paint budget. */
    internal fun addMatchPatch(hitPos: Vec3f, rawNormal: Vec3f, radiusMeters: Float, color: PaintColor,
                               owner: Byte, semanticCategory: SemanticCategory, viewOrigin: Vec3f,
                               probe: SurfaceProbeFn? = null): Int {
        if (!reserve(14)) return 0
        val normal = orientNormalTowardView(hitPos,rawNormal,viewOrigin)
        val (u,v) = buildTangentBasis(normal)
        val offset = nextMicroLayerOffset()
        val r = radiusMeters.coerceIn(.045f,.30f)
        val drawn = writeFanDisc(hitPos,hitPos+normal*offset,normal,u,v,r,14,.16f,
            offset,viewOrigin,color,probe,dense=false)
        if (drawn>0) {
            recordSurfaceCoverage(hitPos,u,v,r,owner,semanticCategory.hudGroup)
            isDirty = true
        }
        return drawn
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
        dense: Boolean = true,
        cloth: Boolean = false,
    ): Int {
        val twoPi = (PI * 2.0).toFloat()
        val phase1 = if (organicWobble > 0f) random.nextFloat() * twoPi else 0f
        val phase2 = if (organicWobble > 0f) random.nextFloat() * twoPi else 0f
        val lobeFreq1 = if (random.nextBoolean()) 3f else 4f
        val lobeFreq2 = 5f

        val useInnerRing = dense && probe != null && radius >= 0.028f && segments >= 8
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
                cloth = cloth,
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
                    cloth = cloth,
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

    private fun hasContinuousSurface(
        from: Vec3f, to: Vec3f, normal: Vec3f, distance: Float, probe: SurfaceProbeFn,
    ): Boolean {
        val intervals = kotlin.math.ceil(distance / COVERAGE_CELL_SIZE).toInt()
        for (i in 1 until intervals) {
            val point = from + (to - from) * (i.toFloat() / intervals)
            val hit = probe.raycast(point + normal * 0.015f, normal * -1f, 0.030f) ?: return false
            if (abs(hit.normal.dot(normal)) < 0.94f || (hit.position - point).lengthSquared() > 0.0001f) return false
        }
        return true
    }

    // Opposite face normals pull the two sides of a painted ridge apart. A tiny lift
    // toward the painter keeps the projected contact point fixed on both slopes.
    private fun lift(p: Vec3f, normal: Vec3f, offset: Float, eye: Vec3f, cloth: Boolean): Vec3f =
        p + (if (cloth) (eye-p).normalized() else normal) * offset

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
        cloth: Boolean,
    ): Vec3f {
        if (probe == null || targetRadius < 0.002f) {
            return lift(centerRaw + radialDir * targetRadius, centerNormal, layerOffset, viewOrigin, cloth)
        }

        // 1. Concave corner / perpendicular wall check along the surface tangent
        val lateralOrigin = centerRaw + centerNormal * (layerOffset + 0.006f)
        val lateralHit = probe.raycast(lateralOrigin, radialDir, targetRadius)
        if (lateralHit != null) {
            val latNorm = orientNormalTowardView(lateralHit.position, lateralHit.normal, viewOrigin)
            return lift(lateralHit.position, latNorm, layerOffset, viewOrigin, cloth)
        }

        // 2. Fast path: test full radius on the surface (flat or convex curve)
        probePointOnSurface(centerRaw, centerNormal, radialDir, targetRadius, viewOrigin, probe)?.let { hit ->
            return lift(hit.position, hit.normal, layerOffset, viewOrigin, cloth)
        }

        // 3. Overhang detected! Binary-search 4 steps between center (on surface) and rim (off edge)
        var lo = 0f
        var hi = targetRadius
        var bestPos = lift(centerRaw, centerNormal, layerOffset, viewOrigin, cloth)
        repeat(EDGE_BINARY_SEARCH_STEPS) {
            val mid = (lo + hi) * 0.5f
            val hit = probePointOnSurface(centerRaw, centerNormal, radialDir, mid, viewOrigin, probe)
            if (hit != null) {
                bestPos = lift(hit.position, hit.normal, layerOffset, viewOrigin, cloth)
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
        style: Int = paintAttributes,
        replace: Int = -1,
    ): Int {
        var t = replace
        if (t < 0) {
            t = occupied.nextClearBit(writeTriCursor)
            if (t >= maxTriangles) t = occupied.nextClearBit(0)
            check(t < maxTriangles) { "Triangle reservation exceeded" }
            writeTriCursor = (t + 1) % maxTriangles
        }
        recordTriBefore(t)
        attributes[t] = style
        if (color.a < .999f) hasTransparency = true
        markTriangle(t, true)
        val page = geometryFor(t)
        val positions = page.positions
        val colors = page.colors
        val pBase = t % PAGE_TRIANGLES * 9
        positions[pBase] = a.x; positions[pBase + 1] = a.y; positions[pBase + 2] = a.z
        positions[pBase + 3] = b.x; positions[pBase + 4] = b.y; positions[pBase + 5] = b.z
        positions[pBase + 6] = c.x; positions[pBase + 7] = c.y; positions[pBase + 8] = c.z

        val cr = color.toRByte()
        val cg = color.toGByte()
        val cb = color.toBByte()
        val ca = color.toAByte()
        val cBase = t % PAGE_TRIANGLES * 12
        for (k in 0 until 3) {
            val o = cBase + k * 4
            colors[o] = cr
            colors[o + 1] = cg
            colors[o + 2] = cb
            colors[o + 3] = ca
        }

        val slot = t % PAGE_TRIANGLES
        page.cx[slot] = center.x
        page.cy[slot] = center.y
        page.cz[slot] = center.z
        page.radius[slot] = approxRadius
        recordTriAfter(t)
        return t
    }

    private fun collapseTriangleOffscreen(t: Int) {
        recordTriBefore(t)
        markTriangle(t, false)
        val positions = geometryFor(t).positions
        val pBase = t % PAGE_TRIANGLES * 9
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
        val page = geometryFor(t)
        System.arraycopy(page.positions, t % PAGE_TRIANGLES * 9, posCopy, 0, 9)
        System.arraycopy(page.colors, t % PAGE_TRIANGLES * 12, colCopy, 0, 12)
        val slot = t % PAGE_TRIANGLES
        return TriSnapshot(posCopy, colCopy, page.cx[slot], page.cy[slot], page.cz[slot],
            page.radius[slot], triActive[t], attributes[t])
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
        attributes[t] = snap.attributes
        markTriangle(t, snap.active)
        val page = geometryFor(t)
        System.arraycopy(snap.pos, 0, page.positions, t % PAGE_TRIANGLES * 9, 9)
        System.arraycopy(snap.col, 0, page.colors, t % PAGE_TRIANGLES * 12, 12)
        val slot = t % PAGE_TRIANGLES
        page.cx[slot] = snap.cx
        page.cy[slot] = snap.cy
        page.cz[slot] = snap.cz
        page.radius[slot] = snap.r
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
        triActive.fill(false,0,highWater)
        for (i in geometry.indices) {
            val page = geometry[i] ?: continue
            val count = (highWater - i*PAGE_TRIANGLES).coerceIn(0,page.size)
            val points = page.positions
            points.fill(0f,0,count*9)
            for (p in 1 until count*9 step 3) points[p] = OFFSCREEN_Y
            page.colors.fill(255.toByte(),0,count*12)
        }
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
                battleCells?.changed(Vec3f((cx+.5f)*COVERAGE_CELL_SIZE,(cy+.5f)*COVERAGE_CELL_SIZE,
                    (cz+.5f)*COVERAGE_CELL_SIZE),uAxis.cross(vAxis),existing?.owner ?: PaintOwner.UNPAINTED,owner)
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

    // Creative edits only. The battle counter uses independent per-hit team ownership.
    internal fun append(mesh: InkMesh): Int {
        if (mesh.faces.isEmpty() || !reserve(mesh.faces.size)) return 0
        for (face in mesh.faces) {
            val c = (face.a + face.b + face.c) * (1f/3f)
            val r = sqrt(maxOf(c.distanceSquaredTo(face.a), c.distanceSquaredTo(face.b), c.distanceSquaredTo(face.c)))
            writeTriangle(face.a,face.b,face.c,face.color,c,r,face.style)
            if (face.style and 4 == 0) {
                val group = InkStyle.group(face.style)
                recordSurfaceCoverage(c, Vec3f.ZERO, Vec3f.ZERO, 0f, PaintOwner.PLAYER, group)
            }
        }
        isDirty = true
        return mesh.faces.size
    }

    private fun argbAt(t: Int): Int {
        val colors = geometryFor(t).colors
        val i = t % PAGE_TRIANGLES * 12
        return (colors[i+3].toInt() shl 24) or ((colors[i].toInt() and 255) shl 16) or
            ((colors[i+1].toInt() and 255) shl 8) or (colors[i+2].toInt() and 255)
    }

    private fun vertex(t: Int, k: Int): Vec3f {
        val positions = geometryFor(t).positions
        val p = (t % PAGE_TRIANGLES)*9 + k*3
        return Vec3f(positions[p], positions[p+1], positions[p+2])
    }

    internal fun lightAt(t: Int, order: Int): InkLight? {
        val flags = attributes[t]
        val boardId = flags ushr 30
        val board = if (boardId == 0) null else inkBoardLookup?.invoke(boardId) ?: return null
        return InkLight.read(vertex(t,0), vertex(t,1), vertex(t,2), argbAt(t), flags, order, board)
    }

    private fun centerOf(t: Int): Vec3f {
        val page = geometryFor(t)
        val slot = t % PAGE_TRIANGLES
        return Vec3f(page.cx[slot], page.cy[slot], page.cz[slot])
    }

    /** Pick actual triangles rather than the nearest control point of a long stroke. */
    fun sample(origin: Vec3f, direction: Vec3f, distance: Float = 12f): Int? {
        var best = distance
        var argb: Int? = null
        for (t in 0 until highWater) {
            if (!triActive[t] || !visible(t)) continue
            val page = geometryFor(t)
            val slot = t % PAGE_TRIANGLES
            val x = page.cx[slot] - origin.x
            val y = page.cy[slot] - origin.y
            val z = page.cz[slot] - origin.z
            val along = x*direction.x + y*direction.y + z*direction.z
            val r = page.radius[slot] + .008f
            if (along < -r || along > best+r || x*x+y*y+z*z-along*along > r*r) continue
            val a = vertex(t,0)
            val e1 = vertex(t,1)-a
            val e2 = vertex(t,2)-a
            val h = direction.cross(e2)
            val det = e1.dot(h)
            if (abs(det) < 1e-10f) continue
            val s = origin-a
            val u = s.dot(h)/det
            if (u !in -.0005f..1.0005f) continue
            val q = s.cross(e1)
            val v = direction.dot(q)/det
            if (v < -.0005f || u+v > 1.0005f) continue
            val depth = e2.dot(q)/det
            if (depth in .001f..best) { best = depth; argb = argbAt(t) }
        }
        return argb
    }

    internal fun layerSize(layer: Int): Int {
        var count = 0
        for (t in 0 until highWater) if (triActive[t] && (attributes[t] and 3)==layer) count++
        return count
    }

    internal fun selectedTriangles(region: InkRegion, layer: Int) = java.util.BitSet(highWater).apply {
        for (i in 0 until highWater) {
            if (triActive[i] && (attributes[i] and 3) == layer && attributes[i] ushr 30==region.board && region.contains(centerOf(i))) set(i)
        }
    }

    internal fun selectedCount(region: InkRegion, layer: Int) = selectedTriangles(region,layer).cardinality()

    internal fun reassignLayers(a: Int, b: Int, merge: Boolean): Boolean {
        require(a in 0..2 && b in 0..2 && a!=b)
        var any=false
        for(t in 0 until highWater) if(triActive[t]) {
            val current=attributes[t] and 3
            val dest=when {
                current==a -> b
                current==b && !merge -> a
                else -> continue
            }
            val page=geometryFor(t)
            val index=t%PAGE_TRIANGLES
            if (attributes[t] and 4==0 || attributes[t] ushr 30!=0) {
                val p=vertex(t,0)
                val n=(vertex(t,1)-p).cross(vertex(t,2)-p)
                if(n.lengthSquared()>1e-14f) {
                    val lift=n.normalized()*((dest-current)*.006f)
                    for(k in 0..2) {
                        val j=index*9+k*3
                        page.positions[j]+=lift.x
                        page.positions[j+1]+=lift.y
                        page.positions[j+2]+=lift.z
                    }
                    page.cx[index]+=lift.x; page.cy[index]+=lift.y; page.cz[index]+=lift.z
                }
            }
            attributes[t]=(attributes[t] and 3.inv()) or dest
            markTriangle(t,true)
            any=true
        }
        if(any) { isDirty=true; rebuildCreativeCoverage() }
        return any
    }

    internal fun tint(indices: java.util.BitSet, layer:Int, color:PaintColor): Int {
        var count=0
        var t=indices.nextSetBit(0)
        while (t>=0 && t<highWater) {
            if (triActive[t] && attributes[t] and 3==layer) {
                val colors=geometryFor(t).colors
                val i=t%PAGE_TRIANGLES*12
                for(k in 0..2) {
                    colors[i+k*4]=color.toRByte()
                    colors[i+k*4+1]=color.toGByte()
                    colors[i+k*4+2]=color.toBByte()
                }
                markTriangle(t,true)
                count++
            }
            t=indices.nextSetBit(t+1)
        }
        if(count>0) isDirty=true
        return count
    }

    internal fun ghost(indices: java.util.BitSet, placement: InkPlacement, mesh: InkMesh, limit: Int=560) {
        val stride=(indices.cardinality()+limit-1)/limit
        val lift=placement.dest.normal*.022f
        var t=indices.nextSetBit(0)
        var visited=0
        while(t>=0 && t<highWater) {
            if (triActive[t] && visited++%stride==0) {
                fun v(k:Int)=placement.place(vertex(t,k))+lift
                val c=PaintColor.fromArgb(argbAt(t)).blendWith(PaintColor(.28f,.91f,1f),.25f).copy(a=.53f)
                mesh.faces.add(Facet(v(0),v(1),v(2),c,0))
            }
            t=indices.nextSetBit(t+1)
        }
    }

    internal fun touchesLocked(indices:java.util.BitSet,locked:Int):Boolean {
        var i=indices.nextSetBit(0)
        while(i>=0) {
            if(locked and (1 shl (attributes[i] and 3)) != 0) return true
            i=indices.nextSetBit(i+1)
        }
        return false
    }

    internal fun insertArt(art:Exhibit,layer:Int,stroke:Int):java.util.BitSet {
        check(reserve(art.size))
        val inserted=java.util.BitSet()
        val points=art.coords
        fun v(i:Int)=Vec3f(points[i],points[i+1],points[i+2])
        paintAttributes=layer or 4 or ((stroke and 0x1FFFFF) shl 9)
        for(i in art.rgba.indices) {
            val a=v(i*9);val b=v(i*9+3);val c=v(i*9+6)
            val p=(a+b+c)*(1f/3)
            val r=sqrt(maxOf(p.distanceSquaredTo(a),p.distanceSquaredTo(b),p.distanceSquaredTo(c)))
            inserted.set(writeTriangle(a,b,c,PaintColor.fromArgb(art.rgba[i]),p,r))
        }
        isDirty=true
        return inserted
    }

    internal fun onBoard(id:Int)=java.util.BitSet(highWater).apply {
        for(i in 0 until highWater) if(triActive[i] && attributes[i] ushr 30==id) set(i)
    }

    /** Stage every transformed vertex before mutating the canvas. A hole, edge or an incompatible
     * normal cancels the entire placement. Never leave part of an illustration on its old wall. */
    internal fun placeSelection(indices: java.util.BitSet, placement: InkPlacement, duplicate: Boolean,
                                strokeId: Int, project: ((Vec3f)->Contact?)? = null): Int {
        val count=indices.cardinality()
        if(count==0 || count>highWater || (duplicate && !reserve(count))) return 0
        val staged=FloatArray(count*9)
        val tags=IntArray(count)
        var t=indices.nextSetBit(0)
        var j=0
        val dest=placement.dest
        val n=dest.normal
        val lifted=placement.surface!=null && !dest.air
        while(t>=0) {
            if(t>=highWater || !triActive[t]) return 0
            var style=attributes[t]
            var middle=Vec3f.ZERO
            for (k in 0..2) {
                var p=placement.place(vertex(t,k))
                if(lifted && project!=null) {
                    val z=(p-dest.center).dot(n)
                    val aligned=project(p-n*z) ?: return -1
                    p=aligned.pos+aligned.normal*z.coerceIn(.003f,.026f)
                    style=InkStyle.withGroup(style, aligned.category)
                    style=(style and 0x3FFFFFFB) or (dest.board shl 30) or (if(dest.board!=0) 4 else 0)
                }
                middle+=p
                val i=j*9+k*3
                staged[i]=p.x; staged[i+1]=p.y; staged[i+2]=p.z
            }
            if(lifted && project!=null) {
                val p=middle*(1f/3)
                if (project(p-n*(p-dest.center).dot(n))==null) return -1
            }
            tags[j++]=style
            t=indices.nextSetBit(t+1)
        }
        val inserted=if(duplicate) java.util.BitSet() else null
        t=indices.nextSetBit(0)
        j=0
        while(t>=0) {
            val base=j*9
            fun p(k:Int):Vec3f {
                val start=base+k*3
                return Vec3f(staged[start],staged[start+1],staged[start+2])
            }
            val a=p(0); val b=p(1); val c=p(2)
            val center=(a+b+c)*(1f/3)
            val r=sqrt(maxOf(a.distanceSquaredTo(center),b.distanceSquaredTo(center),c.distanceSquaredTo(center)))
            if (duplicate) {
                paintAttributes=(tags[j] and 0xC00001FF.toInt()) or ((strokeId and 0x1fffff) shl 9)
                inserted!!.set(writeTriangle(a,b,c,PaintColor.fromArgb(argbAt(t)),center,r))
            } else {
                val page=geometryFor(t)
                val slot=t%PAGE_TRIANGLES
                staged.copyInto(page.positions,slot*9,base,base+9)
                page.cx[slot]=center.x; page.cy[slot]=center.y; page.cz[slot]=center.z
                page.radius[slot]=r
                attributes[t]=tags[j]
                markTriangle(t,true)
            }
            t=indices.nextSetBit(t+1)
            j++
        }
        if(inserted!=null) { indices.clear();indices.or(inserted) }
        capacityBlocked=false
        isDirty=true
        rebuildCreativeCoverage()
        return count
    }

    internal fun eachNearbyFace(origin: Vec3f, extent: Float, board:Int,
                                       visit: (Vec3f, Vec3f, Vec3f) -> Unit) {
        for(t in 0 until highWater) {
            if(!triActive[t] || !visible(t) || attributes[t] ushr 30!=board || centerOf(t).distanceSquaredTo(origin)>extent*extent) continue
            visit(vertex(t,0),vertex(t,1),vertex(t,2))
        }
    }

    /** Reserve copies before the first mutation. New slots must never be selected a second time. */
    internal fun editLayer(layer: Int, region: InkRegion? = null, copy: Boolean = false, delete: Boolean = false,
                           offset: Vec3f = Vec3f.ZERO, angle: Float = 0f, scale: Float = 1f, strokeId: Int = 0,
                           pinned: java.util.BitSet? = null): Int {
        val chosen = java.util.BitSet(highWater)
        if (pinned!=null) {
            var index=pinned.nextSetBit(0)
            while (index>=0 && index<highWater) {
                if(triActive[index] && attributes[index] and 3 == layer) chosen.set(index)
                index=pinned.nextSetBit(index+1)
            }
        } else for (t in 0 until highWater) {
            if (!triActive[t] || (attributes[t] and 3) != layer) continue
            if (region == null || region.contains(centerOf(t))) chosen.set(t)
        }
        val count = chosen.cardinality()
        if (count == 0 || copy && !reserve(count)) return 0
        val pivot = region?.center ?: Vec3f.ZERO
        val axis = region?.normal ?: Vec3f.UP
        fun move(v: Vec3f) = InkPaths.transform(v,pivot,offset,axis,angle,scale)
        if (copy || delete) pinned?.clear()
        var t = chosen.nextSetBit(0)
        while (t >= 0) {
            if (delete) {
                collapseTriangleOffscreen(t)
            } else if (copy) {
                paintAttributes = (attributes[t] and 0xC00001FF.toInt()) or ((strokeId and 0x1fffff) shl 9)
                val slot = writeTriangle(move(vertex(t,0)), move(vertex(t,1)), move(vertex(t,2)),
                    PaintColor.fromArgb(argbAt(t)), move(centerOf(t)), geometryFor(t).radius[t % PAGE_TRIANGLES] * scale)
                pinned?.set(slot)
            } else {
                val page = geometryFor(t)
                val positions = page.positions
                val slot = t % PAGE_TRIANGLES
                for (k in 0..2) {
                    val p = move(vertex(t,k))
                    val dest = slot*9 + k*3
                    positions[dest] = p.x
                    positions[dest+1] = p.y
                    positions[dest+2] = p.z
                }
                val c = move(centerOf(t))
                page.cx[slot] = c.x
                page.cy[slot] = c.y
                page.cz[slot] = c.z
                page.radius[slot] *= scale
                markTriangle(t,true)
            }
            t = chosen.nextSetBit(t+1)
        }
        capacityBlocked = false
        isDirty = true
        rebuildCreativeCoverage()
        return count
    }

    // One rebuild at the end of a layered erase. A lower visible stroke may still own a cell.
    private var needsLayerRecount = false
    internal fun finishLayerErase(): Boolean {
        if (!needsLayerRecount) return false
        rebuildCreativeCoverage()
        return true
    }

    internal fun rebuildCreativeCoverage() {
        needsLayerRecount=false
        surfaceCells.clear()
        playerFineAreaSqm = 0f
        aiFineAreaSqm = 0f
        playerAreaByGroup.fill(0f)
        aiAreaByGroup.fill(0f)
        var lastKey=Long.MIN_VALUE
        fun add(x: Float,y: Float,z: Float,group: SemanticHudGroup) {
            val key=packCellKey(floor(x/COVERAGE_CELL_SIZE).toInt(),floor(y/COVERAGE_CELL_SIZE).toInt(),
                floor(z/COVERAGE_CELL_SIZE).toInt())
            if (lastKey==key) return
            lastKey=key
            if (surfaceCells.containsKey(key)) return
            val cell=CellEntry(PaintOwner.PLAYER,group)
            surfaceCells[key]=cell
            addCellArea(cell)
        }
        for (i in 0 until highWater) {
            if (!triActive[i] || attributes[i] and 4 != 0 || !visible(i)) continue
            val group = InkStyle.group(attributes[i])
            val page = geometryFor(i)
            val slot = i % PAGE_TRIANGLES
            val x = page.cx[slot]
            val y = page.cy[slot]
            val z = page.cz[slot]
            add(x,y,z,group)
            if (page.radius[slot] > .035f) {
                val positions = page.positions
                for (k in 0..2) {
                    val j = slot*9 + k*3
                    val dx=positions[j]-x;val dy=positions[j+1]-y;val dz=positions[j+2]-z
                    val steps=kotlin.math.ceil(kotlin.math.sqrt(dx*dx+dy*dy+dz*dz)/COVERAGE_CELL_SIZE).toInt().coerceIn(1,24)
                    for (s in 1..steps) {
                        val t=s.toFloat()/steps
                        add(x+dx*t,y+dy*t,z+dz*t,group)
                    }
                }
            }
        }
    }

    internal fun maxStrokeId(): Int {
        var n = 0
        for (i in 0 until highWater) if (triActive[i]) n = maxOf(n, (attributes[i] ushr 9) and 0x1fffff)
        return n
    }

    private fun nextMicroLayerOffset(): Float {
        val layer = layerCounter % MICRO_LAYER_COUNT
        layerCounter++
        return BASE_SURFACE_OFFSET + layer * MICRO_LAYER_STEP + (paintAttributes and 3)*LAYER_GAP
    }

    companion object {
        // PICO uploads a whole dynamic stream. A page is 96 KiB, independent of total capacity.
        internal const val PAGE_TRIANGLES = 2048
        private const val HISTORY_PAGE = 512
        const val DEFAULT_MAX_TRIANGLES = 128_000
        private const val MAX_UNDO_STEPS = 30
        private const val OFFSCREEN_Y = -100f
        private const val BASE_SURFACE_OFFSET = 0.0030f
        internal const val LAYER_GAP = .006f
        private const val MICRO_LAYER_STEP = 0.00007f
        private const val MICRO_LAYER_COUNT = 80
        private const val CONTINUOUS_STROKE_GAP_MS = 380L
        private const val HELD_SAMPLE_GAP_MS = 2200L
        private const val CLOTH_RAYS_PER_FRAME = 64
        private const val CLOTH_STAMPS_PER_FRAME = 16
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
 * Paged 3D surface paint canvas. Only changed pages cross the SDK boundary.
 * Renders up to 128,000 fine surface-conforming brush ribbon and ink splat triangles
 * completely decoupled from the underlying scanned room's triangle size.
 */
class SurfacePaintCanvas(
    maxTriangles: Int = SurfacePaintBuffer.DEFAULT_MAX_TRIANGLES,
    backgroundUploads: Boolean = false,
) {
    val rootEntity: Entity = Entity().apply { setName("SurfacePaintCanvasRoot") }
    val buffer: SurfacePaintBuffer = SurfacePaintBuffer(maxTriangles)

    private class Page(val data: DynamicColorMesh, val entity: ModelEntity, var attached: Boolean = false) {
        fun close() {
            runCatching { entity.destroy() }
            runCatching { data.mesh.close() }
        }
    }
    private val transfer = if (backgroundUploads) InkTransfer() else null
    private var lights: InkLightRenderer? = null
    private var transfers = 0
    private var shownGeneration = buffer.generation
    private val pages = arrayOfNulls<Page>(buffer.pageCount)
    private var canvasMaterial: UnlitMaterial? = null
    private var transparentInk = false
    private var contourGroup: DrawOrderGroup? = null

    internal fun setContourGroup(group: DrawOrderGroup?) {
        if (contourGroup === group) return
        contourGroup = group
        lights?.setGroup(group)
        canvasMaterial?.let { applyOpacityMode(it, currentOpacityMode) }
        for (page in pages) page?.entity?.contourOrder(group, 5)
    }
    private var currentOpacityMode: CanvasOpacityMode = CanvasOpacityMode.IMMERSIVE
    private var initialized = false

    /** Keeps painted ink synced with Safety Passthrough opacity so people/pets remain visible behind painted walls. */
    fun setCanvasOpacityMode(mode: CanvasOpacityMode) {
        currentOpacityMode = mode
        val mat = canvasMaterial ?: return
        applyOpacityMode(mat, mode)
    }

    private fun applyOpacityMode(mat: UnlitMaterial, mode: CanvasOpacityMode) {
        if (mode.alpha >= 0.99f) {
            mat.setBlendingMode(if (transparentInk || contourGroup != null) BlendingMode.TRANSPARENT else BlendingMode.OPAQUE)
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
            canvasMaterial = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
                setBaseColor(Color4.WHITE)
                setPolygonFillMode(PolygonFillMode.FILL)
                setCullingMode(MaterialCullingMode.NONE)
                setApplyToneMapping(false)
                applyOpacityMode(this, currentOpacityMode)
                toGlobal()
            }
            initialized = true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize paint material", e)
        }
    }

    private var previewing = false

    fun preview(open: Boolean) {
        if (previewing == open) return
        if (open) lights?.hide()
        if (!open) hideReplacedPages()
        previewing = open
        for (page in pages) if (page != null && page.attached) {
            if (open) rootEntity.removeChild(page.entity) else rootEntity.addChild(page.entity)
        }
        if (!open) syncIfDirty()
    }

    private fun createPage(i: Int, material: UnlitMaterial): Page {
        val page = buffer.geometryPage(i)
        val first = i * SurfacePaintBuffer.PAGE_TRIANGLES
        val data = DynamicColorMesh(
            "paint_$i", page.size * 3, page.positions, page.colors,
            srgbInk = true, visibility = TriangleVisibility { buffer.visible(first + it) },
        )
        return try {
            Page(data, ModelEntity(data.mesh, material)).also { page ->
                contourGroup?.let { page.entity.contourOrder(it, 5) }
                pages[i] = page
            }
        } catch (e: Exception) {
            runCatching { data.mesh.close() }
            throw e
        }
    }

    private var idlePage = 0
    private var warmupFailed = false

    /** Pay SDK mesh setup before a press. Empty geometry stays detached from the scene. */
    internal fun prepareInkPage() {
        if (previewing || warmupFailed || buffer.isDirty || transfer?.busy == true) return
        val material = canvasMaterial ?: return
        val i = buffer.pageToPrepare
        val old = idlePage
        idlePage = (old + 1) % pages.size
        if (old > i && pages[old]?.attached != true && buffer.releaseEmptyPage(old)) {
            pages[old]?.let { retired ->
                retired.close()
                pages[old] = null
            }
            return
        }
        if (i !in pages.indices || pages[i] != null) return
        val start = System.nanoTime()
        try {
            createPage(i, material)
            Log.i(TAG, "Prepared page $i in ${(System.nanoTime() - start) / 1000} us")
        } catch (e: Exception) {
            // Keep on-demand creation in syncIfDirty as the fallback.
            warmupFailed = true
            Log.w(TAG, "Ink page warm-up deferred", e)
        }
    }

    private var nextPage = 0

    private fun hideReplacedPages() {
        if (transfer == null || shownGeneration == buffer.generation) return
        for (page in pages) if (page != null && page.attached) {
            if (!previewing) rootEntity.removeChild(page.entity)
            page.attached = false
        }
        shownGeneration = buffer.generation
    }

    private fun attach(page: Page) {
        if (page.attached) return
        if (!previewing) rootEntity.addChild(page.entity)
        page.attached = true
    }

    private fun submitAsync(queue: InkTransfer, i: Int, page: Page, start: Int, end: Int) {
        val generation = buffer.generation
        page.data.packVertices(start, end)
        // From now on new edits on this page belong to the next frame, even while PICO waits.
        buffer.uploaded(i)
        queue.submit(page, page.data::submitPacked) { result, us ->
            if (++transfers <= 3 || us >= 16_000L) {
                Log.i("BlankCanvasPerf", "inkTransferUs=$us page=$i ok=${result.getOrNull() == true}")
            }
            when {
                pages[i] !== page -> page.close() // Scene torn down while a write was in progress.
                generation != buffer.generation || !buffer.pageVisible(i) -> Unit
                result.getOrNull() != true -> {
                    buffer.retryPage(i)
                    Log.w(TAG, "Retrying ink on the scene thread", result.exceptionOrNull())
                }
                !page.attached -> try {
                    attach(page)
                } catch (e: Exception) {
                    buffer.retryPage(i)
                    Log.w(TAG, "Retrying ink attachment", e)
                }
            }
        }
    }

    fun syncIfDirty(economy: Boolean = false) {
        if (previewing) return
        val material = canvasMaterial ?: return
        if (lights == null && buffer.inkAnchors.count > 0) {
            lights = InkLightRenderer(rootEntity,buffer,transfer != null).also { it.setGroup(contourGroup) }
        }
        lights?.tick(currentOpacityMode.alpha,economy,buffer.isDirty || transfer?.busy == true)
        if (!buffer.isDirty) return
        try {
            hideReplacedPages()
            if (transparentInk != buffer.hasTransparency) {
                transparentInk = buffer.hasTransparency
                applyOpacityMode(material, currentOpacityMode)
            }
            val deadline = System.nanoTime() + 3_000_000L
            var submissions = 0
            var firstDeferred = -1
            repeat(pages.size) {
                val i = nextPage
                nextPage = (i + 1) % pages.size
                if (!buffer.pageDirty(i)) return@repeat
                var page = pages[i]
                if (!buffer.pageVisible(i)) {
                    if (page != null && page.attached) {
                        rootEntity.removeChild(page.entity)
                        page.attached = false
                    }
                    buffer.uploaded(i)
                    return@repeat
                }
                if (transfer?.busy == true) {
                    // Still allow later empty pages to detach immediately on undo/erase.
                    if (firstDeferred < 0) firstDeferred = i
                    return@repeat
                }
                if (submissions > 0 && (submissions >= 3 || System.nanoTime() >= deadline)) {
                    nextPage = i
                    return
                }
                submissions++
                if (page == null) {
                    page = createPage(i, material)
                } else {
                    // Empty pages detach without uploading. Reusing one needs a full refresh.
                    val start = if (page.attached) buffer.firstDirtyVertex(i) else 0
                    val end = if (page.attached) buffer.endDirtyVertex(i) else buffer.pageSize(i) * 3
                    if (transfer?.enabled == true) {
                        submitAsync(transfer, i, page, start, end)
                        return@repeat
                    }
                    if (!page.data.upload(start, end)) return // Retry this range without resending earlier pages.
                }
                attach(page)
                buffer.uploaded(i)
            }
            if (firstDeferred >= 0) nextPage = firstDeferred
            if (!buffer.anyPageDirty()) buffer.clearDirty()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to sync paint page", e)
        }
    }

    fun clearAll() {
        buffer.clearAll()
        syncIfDirty()
    }

    fun destroy() {
        lights?.destroy()
        lights = null
        pages.filterNotNull().forEach { page ->
            if (page.attached && !previewing) runCatching { rootEntity.removeChild(page.entity) }
            if (transfer?.owns(page) != true) page.close()
        }
        pages.fill(null)
        warmupFailed = false
        canvasMaterial = null
        initialized = false
    }

    companion object {
        private const val TAG = "SurfacePaintCanvas"
    }
}
