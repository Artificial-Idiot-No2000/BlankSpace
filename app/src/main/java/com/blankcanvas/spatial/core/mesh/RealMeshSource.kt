package com.blankcanvas.spatial.core.mesh

import android.util.Log
import com.blankcanvas.spatial.core.scan.PlaneEvidence
import com.blankcanvas.spatial.core.scan.CrossViewDepth
import com.blankcanvas.spatial.core.scan.StructuralFit
import com.blankcanvas.spatial.core.scan.TransientExclusion
import com.pico.spatial.core.lifecycle.Cancellable
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.sense.base.AnchorUpdate
import com.pico.spatial.sense.base.SemanticLabelType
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
import kotlinx.coroutines.channels.Channel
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
class RealMeshSource(private val refineOnLock:Boolean = false) : SpatialMeshSource {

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
    private var eventQueue: Channel<() -> Unit>? = null
    private val sessionGate = ScanSessionGate()
    private var isLocked: Boolean = false
    private var preserveExistingChunks: Boolean = false
    private val stateLock = Any()
    private val trackedMeshIds = HashSet<String>()
    private val trackedPlaneIds = HashSet<String>()
    private val retainedPlanes=HashMap<String,PinnedPlane>()
    private val lastChunkUpdateMs = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val placement = LayoutWatch()
    private val tail = ScanTail<String, MeshAnchor, SpatialMeshChunkData>()
    private val planeTail = linkedMapOf<String, PlaneAnchor>()
    private var observed=TransientExclusion()
    @Volatile internal var personInScan = false
        private set

    /** Snapshot on the depth reader. Only real mesh anchors are eligible.
     * A plane rectangle, a virtual room and a previously saved floor are not
     * evidence of free space. People are removed upstream, so veto explicitly. */
    internal fun guidanceRoom(): List<SpatialMeshChunkData>? = sessionGate.read {
        if (!_isScanning.value || isLocked || !refine || personInScan ||
            !observed.reliable || observed.count > 0) return@read null
        tail.preview(android.os.SystemClock.elapsedRealtime())
    }
    internal var lockedExclusions=TransientExclusion()
        private set
    internal var lockedVeto:List<SpatialMeshChunkData> = emptyList()
        private set

    internal fun pinDetail(id:String,pin:PinnedPlane) {
        synchronized(stateLock) {
            trackedPlaneIds.add(id)
            retainedPlanes[id]=pin
        }
    }
    internal data class FrozenScan(val room:List<SpatialMeshChunkData>,
        val veto:List<SpatialMeshChunkData>, val allowPair:Boolean, val excluded:TransientExclusion)
    private var loadMissing: (() -> Unit)? = null
    internal fun checkCurrentRoom() { loadMissing?.invoke() }
    private val refine get() = refineOnLock && !preserveExistingChunks
    internal val canUseDepth get()=refine && _isScanning.value
    private val previewInterval get() = if (refine) 950L else UPDATE_THROTTLE_MS
    internal val layoutChangeSeen get() = placement.changed

    override fun start() {
        startScanning(clearExisting = true)
    }

    override fun resumeScan() {
        startScanning(clearExisting = false)
    }

    private fun startScanning(clearExisting: Boolean) {
        stopInternal(clearExisting = clearExisting)
        isLocked = false
        personInScan = false
        placement.begin(clearExisting)
        preserveExistingChunks = !clearExisting
        val token = sessionGate.begin()
        val queue = Channel<() -> Unit>(Channel.UNLIMITED)
        eventQueue = queue
        scope = CoroutineScope(Dispatchers.Default + SupervisorJob()).also { worker ->
            // A single consumer preserves SDK callback order for mesh and fallback plane events.
            worker.launch {
                for (event in queue) {
                    try { event() } catch (error: Exception) {
                        Log.w(TAG, "Spatial anchor conversion failed", error)
                    }
                }
            }
        }
        _isScanning.value = true
        _statusMessage.value = if (clearExisting) {
            "正在扫描周围真实环境，请缓慢环顾房间..."
        } else {
            "正在增量补扫未覆盖角落（保留已有涂色）..."
        }

        // A snapshot may return after a live update or removal. Never let it
        // resurrect an old anchor, even if an SDK worker is still converting it.
        val seen = HashSet<String>()
        var anyStarted = false
        try {
            meshSubscription = MeshTrackingManager.subscribeAnchorUpdate { update ->
                if (isLocked) return@subscribeAnchorUpdate
                if (update.event == AnchorUpdate.Event.UNKNOWN) return@subscribeAnchorUpdate
                sessionGate.publish(token) {
                    if (refine) {
                        val id="real_${update.anchor.anchorUUID}"
                        seen.add(id)

                        if (update.event == AnchorUpdate.Event.REMOVED) tail.forget(id)
                        else tail.observe(id, update.anchor)
                    }
                    queue.trySend { handleMeshAnchorUpdate(update.anchor,update.event, token) }
                }
            }
            MeshTrackingManager.start()
            anyStarted = true
            if (refine) {
                var attempts=0
                var pending:kotlinx.coroutines.Job?=null
                var next=android.os.SystemClock.elapsedRealtime()+850L
                loadMissing=check@{
                    val now=android.os.SystemClock.elapsedRealtime()
                    if (now<next || attempts>=3 || pending?.isActive==true ||
                        synchronized(stateLock) { trackedMeshIds.size>=12 }) return@check
                    attempts++
                    next=now+5200L
                    pending=scope?.launch(Dispatchers.Main.immediate) {
                        try {
                            val loaded=kotlinx.coroutines.withTimeoutOrNull(2400L) {
                                MeshTrackingManager.loadAllAnchors()
                            } ?: return@launch
                            var added=0
                            sessionGate.publish(token) {
                                for (anchor in loaded) {
                                    val id="real_${anchor.anchorUUID}"
                                    if(!seen.add(id)) continue

                                    tail.observe(id,anchor)
                                    queue.trySend { handleMeshAnchorUpdate(anchor,AnchorUpdate.Event.LOADED,token) }
                                    added++
                                }
                                Log.i("StudioHealth","currentRoom anchors=${loaded.size} new=$added")
                            }
                        } catch(cancel:kotlinx.coroutines.CancellationException) { throw cancel }
                        catch (failure:Exception) { Log.i("StudioHealth","snapshotUnavailable=${failure.javaClass.simpleName}") }
                    }
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "MeshTrackingManager failed to start: ${t.javaClass.simpleName}")
        }

        try {
            planeSubscription = PlaneTrackingManager.subscribeAnchorUpdate { update ->
                if (isLocked) return@subscribeAnchorUpdate
                if (update.event == AnchorUpdate.Event.UNKNOWN) return@subscribeAnchorUpdate
                sessionGate.publish(token) {
                    if (refine) {
                        val id="plane_${update.anchor.anchorUUID}"
                        if (update.event != AnchorUpdate.Event.REMOVED && update.anchor.semantics == SemanticLabelType.HUMAN) {
                            personInScan = true
                            observed.add(runCatching { personBounds(update.anchor) }.getOrNull())
                        }
                        if (update.event == AnchorUpdate.Event.REMOVED || update.anchor.semantics==SemanticLabelType.HUMAN)
                            planeTail.remove(id)
                        else planeTail[id]=update.anchor
                    }
                    queue.trySend { handlePlaneAnchorUpdate(update, token) }
                }
            }
            PlaneTrackingManager.start()
            anyStarted = true
        } catch (t: Throwable) {
            Log.w(TAG, "PlaneTrackingManager failed to start: ${t.javaClass.simpleName}")
        }

        if (!anyStarted) {
            // subscribeAnchorUpdate may have succeeded before start() threw.
            // Cancel those callbacks without publishing Cleared on a supplement.
            isLocked = true
            stopInternal(clearExisting = false)
            _statusMessage.value = "房间扫描未启动，请重试或进入海滨画室"
        }
    }

    override fun lockSpace() {
        isLocked = true
        loadMissing=null
        sessionGate.invalidate()
        eventQueue?.cancel()
        eventQueue = null
        scope?.cancel()
        scope = null
        _isScanning.value = false
        runCatching { meshSubscription?.cancel() }
        meshSubscription = null
        runCatching { planeSubscription?.cancel() }
        planeSubscription = null
        runCatching { MeshTrackingManager.stop() }
        runCatching { PlaneTrackingManager.stop() }
        val total = synchronized(stateLock) { trackedMeshIds.size + trackedPlaneIds.size }
        _statusMessage.value = "真实空间已锁定（已白模化 $total 块环境网格）"
    }

    override fun stop() {
        stopInternal(clearExisting = true)
    }

    private fun stopInternal(clearExisting: Boolean) {
        sessionGate.invalidate()
        loadMissing=null
        tail.take()
        planeTail.clear()
        observed=TransientExclusion()
        eventQueue?.cancel()
        eventQueue = null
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
            lockedVeto=emptyList()
            lockedExclusions=TransientExclusion()
            synchronized(stateLock) {
                trackedMeshIds.clear()
                trackedPlaneIds.clear()
                retainedPlanes.clear()
            }
            lastChunkUpdateMs.clear()
            _events.tryEmit(SpatialMeshEvent.Cleared)
        }
    }

    /** Freeze on main after invalidating the subscription. No callback or future scan
     * can mutate the batch while the worker is converting the last observations. */
    internal fun finalizer(includeDepth:Boolean): (() -> FrozenScan)? {
        check(isLocked)
        val meshes=tail.take()
        val planes=planeTail.toMap()
        val excluded=observed.copy()
        planeTail.clear()
        if (!refine) return null
        return {
            var updated=0
            val chunks=meshes.mapNotNull { (id,slot) ->
                val anchor=slot.pending ?: return@mapNotNull slot.ready
                updated++
                val human=anchor.semantics.contains(SemanticLabelType.HUMAN)
                if(human) excluded.add(runCatching { personBounds(anchor) }.getOrNull())
                val converted=runCatching { convertAnchorToChunkData(id,anchor,human) }.getOrNull()
                converted ?: slot.ready?.takeUnless { human }
            }
            val surfaces=planes.mapNotNull { (id,anchor) ->
                // A bounding box is not evidence of a pane. Use measured polygons.
                if (chunks.isNotEmpty() && (anchor.semantics!=SemanticLabelType.WINDOW ||
                        anchor.vertices.size<3 || anchor.indices.size<3)) return@mapNotNull null
                runCatching { convertPlaneAnchorToChunkData(id,anchor) }.getOrNull()
            }
            val references=if (chunks.isEmpty()) emptyList() else planes.values.mapNotNull { anchor ->
                runCatching { measuredPlane(anchor) }.getOrNull()
            }
            val native=if (chunks.isEmpty()) surfaces else StructuralFit.apply(chunks,references) {
                Log.i("StudioHealth",it)
            }
            val result=if (chunks.isEmpty()) native else WindowSurface.repair(native,surfaces) { Log.i("StudioHealth",it) }
            Log.i("StudioHealth","scan anchors=${meshes.size} trailing=$updated planes=${planes.size} " +
                "polygons=${surfaces.size} meshes=${chunks.size} locked=${result.size} " +
                "verts=${result.sumOf { it.vertexCount }} triangles=${result.sumOf { it.triangleCount }}")
            // These are exclusion masks, never extra geometry. For a detected
            // opening even an imprecise bound is preferable to silently closing it.
            val veto=if (chunks.isEmpty()) emptyList() else planes.mapNotNull { (id,anchor) ->
                when(SemanticCategory.fromPicoSemanticLabel(anchor.semantics)) {
                    SemanticCategory.DOOR,SemanticCategory.WINDOW,SemanticCategory.OPENING ->
                        runCatching { convertPlaneAnchorToChunkData(id,anchor) }.getOrNull()
                    else -> null
                }
            }
            Log.i("StudioHealth","depthGuards regions=${excluded.count} reliable=${excluded.reliable} openings=${veto.size}")
            FrozenScan(result,veto,includeDepth && excluded.reliable,excluded)
        }
    }

    internal fun preparePins(final:List<SpatialMeshChunkData>) =
        final.filterNot { it.id.startsWith("real_") }
            .associate { it.id to PinnedPlane(it,CrossViewDepth.isDepth(it.id)) }

    internal fun acceptLock(final:List<SpatialMeshChunkData>,pins:Map<String,PinnedPlane>,
                            veto:List<SpatialMeshChunkData> = emptyList(),excluded:TransientExclusion=TransientExclusion()) {
        lockedVeto=veto
        lockedExclusions=excluded
        synchronized(stateLock) {
            trackedMeshIds.clear()
            trackedPlaneIds.clear()
            retainedPlanes.clear()
            for (m in final) {
                if (m.id.startsWith("real_")) {
                    trackedMeshIds.add(m.id)
                    placement.remember(m.id,m.positions)
                }
            }
            trackedPlaneIds.addAll(pins.keys)
            retainedPlanes.putAll(pins)
        }
        _statusMessage.value = "真实空间已锁定（已白模化 ${trackedMeshIds.size+pins.size} 块环境网格）"
    }

    private fun deferMeshUpdate(id: String, anchor: MeshAnchor, token: Long, waitMs: Long) {
        sessionGate.publish(token) {
            val owner = scope ?: return@publish
            val queue = eventQueue ?: return@publish
            val ticket = tail.defer(id, anchor) ?: return@publish
            owner.launch {
                kotlinx.coroutines.delay(waitMs)
                // Never convert on the timer. Recheck session and slot on the
                // original consumer, then reuse its full update path.
                queue.trySend {
                    var latest: MeshAnchor? = null
                    sessionGate.publish(token) { latest = tail.due(id, ticket) }
                    latest?.let { handleMeshAnchorUpdate(it, AnchorUpdate.Event.UPDATED, token) }
                }
            }
        }
    }

    private fun handleMeshAnchorUpdate(anchor: MeshAnchor, event: AnchorUpdate.Event, token: Long) {
        val chunkId = "real_${anchor.anchorUUID}"
        val shouldConvert = sessionGate.publish(token) {
            // Check session validity before beginning expensive geometry conversion.
        }
        if (!shouldConvert) return
        val hasPerson = event != AnchorUpdate.Event.REMOVED &&
            event != AnchorUpdate.Event.UNKNOWN && anchor.semantics.contains(SemanticLabelType.HUMAN)
        if (synchronized(stateLock) { preserveExistingChunks && trackedMeshIds.contains(chunkId) }) {
            val now = android.os.SystemClock.elapsedRealtime()
            val removed = event == AnchorUpdate.Event.REMOVED
            var check = false
            sessionGate.publish(token) {
                if (removed || hasPerson) placement.observe(chunkId, null, now)
                else check = placement.due(chunkId, now)
            }
            if (check) {
                val sample = sampleAnchor(anchor)
                sessionGate.publish(token) { placement.observe(chunkId, sample, now) }
            }
            return
        }
        if (!hasPerson && event == AnchorUpdate.Event.UPDATED) {
            val elapsed = android.os.SystemClock.elapsedRealtime() - (lastChunkUpdateMs[chunkId] ?: -5000L)
            val waitMs = previewInterval - elapsed
            if (waitMs > 0L) {
                if (refine) deferMeshUpdate(chunkId, anchor, token, waitMs)
                return
            }
        }
        if (hasPerson && refine) sessionGate.publish(token) { personInScan = true }
        val converted = if (event == AnchorUpdate.Event.REMOVED || event == AnchorUpdate.Event.UNKNOWN) null
            else convertAnchorToChunkData(chunkId, anchor, hasPerson)?.let { mesh ->
                val planes=synchronized(stateLock) { if(preserveExistingChunks) retainedPlanes.values.toList() else emptyList() }
                PinnedPlane.trim(mesh,planes)
            }
        val exclusion=if(hasPerson && refine) runCatching { personBounds(anchor) }.getOrNull() else null
        sessionGate.publish(token) {
            if (hasPerson && refine) observed.add(exclusion)
            if (refine && event != AnchorUpdate.Event.REMOVED && (converted!=null || hasPerson))
                tail.complete(chunkId,anchor,converted,android.os.SystemClock.elapsedRealtime())
            if (hasPerson && converted == null) {
                if (!preserveExistingChunks && synchronized(stateLock) { trackedMeshIds.remove(chunkId) }) {
                    placement.forget(chunkId)
                    lastChunkUpdateMs.remove(chunkId)
                    _events.tryEmit(SpatialMeshEvent.ChunkRemoved(chunkId))
                }
                return@publish
            }
            when (event) {
                AnchorUpdate.Event.ADDED,
                AnchorUpdate.Event.LOADED -> {
                    val skip = synchronized(stateLock) { preserveExistingChunks && trackedMeshIds.contains(chunkId) }
                    if (skip) return@publish
                    val data = converted ?: return@publish
                    // Prefer full 3D MeshAnchors over fallback PlaneAnchors to avoid Z-fighting overlap
                    val planesToRemove: List<String> = synchronized(stateLock) {
                        val toRemove = if (!preserveExistingChunks && trackedPlaneIds.isNotEmpty()) {
                            trackedPlaneIds.toList().also { trackedPlaneIds.clear();retainedPlanes.clear() }
                        } else {
                            emptyList()
                        }
                        trackedMeshIds.add(chunkId)
                        toRemove
                    }
                    planesToRemove.forEach { _events.tryEmit(SpatialMeshEvent.ChunkRemoved(it)) }
                placement.remember(chunkId, data.positions)
                    lastChunkUpdateMs[chunkId] = android.os.SystemClock.elapsedRealtime()
                    _events.tryEmit(SpatialMeshEvent.ChunkAdded(data))
                    updateScanStatus(data.displayName)
                }
                AnchorUpdate.Event.UPDATED -> {
                    // During incremental rescan, keep already-known chunks untouched so existing paint is preserved
                    val skip = synchronized(stateLock) { preserveExistingChunks && trackedMeshIds.contains(chunkId) }
                    if (skip) return@publish
                    lastChunkUpdateMs[chunkId] = android.os.SystemClock.elapsedRealtime()

                    val data = converted ?: return@publish
                    val replaced=synchronized(stateLock) {
                        if(preserveExistingChunks) emptyList() else trackedPlaneIds.toList().also {
                            trackedPlaneIds.clear()
                            retainedPlanes.clear()
                        }
                    }
                    replaced.forEach { _events.tryEmit(SpatialMeshEvent.ChunkRemoved(it)) }
                placement.remember(chunkId, data.positions)
                    val existed = synchronized(stateLock) {
                        val had = trackedMeshIds.contains(chunkId)
                        trackedMeshIds.add(chunkId)
                        had
                    }
                    _events.tryEmit(
                        if (existed) SpatialMeshEvent.ChunkUpdated(data)
                        else SpatialMeshEvent.ChunkAdded(data),
                    )
                }
                AnchorUpdate.Event.REMOVED -> {
                    if (preserveExistingChunks) return@publish
                    synchronized(stateLock) { trackedMeshIds.remove(chunkId) }
                    lastChunkUpdateMs.remove(chunkId)
                placement.forget(chunkId)
                    _events.tryEmit(SpatialMeshEvent.ChunkRemoved(chunkId))
                }
                AnchorUpdate.Event.UNKNOWN -> Unit
        }
        }
    }

    private fun handlePlaneAnchorUpdate(update: AnchorUpdate<PlaneAnchor>, token: Long) {
        // Once full 3D MeshAnchors are streaming, skip duplicate PlaneAnchors
        if (synchronized(stateLock) { trackedMeshIds.isNotEmpty() }) return
        val anchor = update.anchor
        val chunkId = "plane_${anchor.anchorUUID}"
        if (synchronized(stateLock) { preserveExistingChunks && chunkId in trackedPlaneIds }) return
        val converted = if (update.event == AnchorUpdate.Event.REMOVED || update.event == AnchorUpdate.Event.UNKNOWN) null
            else if (anchor.semantics == SemanticLabelType.HUMAN) {
            sessionGate.publish(token) {
                val existed = synchronized(stateLock) {
                    retainedPlanes.remove(chunkId)
                    trackedPlaneIds.remove(chunkId)
                }
                if (existed) _events.tryEmit(SpatialMeshEvent.ChunkRemoved(chunkId))
            }
            return
        } else convertPlaneAnchorToChunkData(chunkId, anchor)?.let { plane ->
            val retained=synchronized(stateLock) {
                if(preserveExistingChunks) retainedPlanes.filterKeys { CrossViewDepth.isDepth(it) }.values.toList() else emptyList()
            }
            if(retained.isEmpty()) plane else PinnedPlane.trim(plane,retained)
        }
        val coverage=converted?.let(::PinnedPlane)
        sessionGate.publish(token) {
            when (update.event) {
                AnchorUpdate.Event.ADDED,
                AnchorUpdate.Event.LOADED -> {
                    val data = converted ?: return@publish
                    val added = synchronized(stateLock) {
                        if (trackedMeshIds.isNotEmpty()) false
                        else {
                            trackedPlaneIds.add(chunkId)
                            retainedPlanes[chunkId]=checkNotNull(coverage)
                            true
                        }
                    }
                    if (!added) return@publish
                    _events.tryEmit(SpatialMeshEvent.ChunkAdded(data))
                    updateScanStatus(data.displayName)
                }
                AnchorUpdate.Event.UPDATED -> {
                    val data = converted ?: return@publish
                    val existed = synchronized(stateLock) {
                        if (trackedMeshIds.isNotEmpty()) return@publish
                        val had = trackedPlaneIds.contains(chunkId)
                        trackedPlaneIds.add(chunkId)
                        retainedPlanes[chunkId]=checkNotNull(coverage)
                        had
                    }
                    _events.tryEmit(
                        if (existed) SpatialMeshEvent.ChunkUpdated(data)
                        else SpatialMeshEvent.ChunkAdded(data),
                    )
                }
                AnchorUpdate.Event.REMOVED -> {
                    synchronized(stateLock) { trackedPlaneIds.remove(chunkId);retainedPlanes.remove(chunkId) }
                    _events.tryEmit(SpatialMeshEvent.ChunkRemoved(chunkId))
                }
                AnchorUpdate.Event.UNKNOWN -> Unit
        }
        }
    }

    private fun updateScanStatus(latestLabel: String) {
        val total = synchronized(stateLock) { trackedMeshIds.size + trackedPlaneIds.size }
        _statusMessage.value = "环境扫描白模化：已识别 [$latestLabel]（共 $total 块）"
    }

    private fun measuredPlane(anchor: PlaneAnchor):PlaneEvidence? {
        val category=SemanticCategory.fromPicoSemanticLabel(anchor.semantics)
        if (category!=SemanticCategory.WALL && category!=SemanticCategory.CEILING &&
            category!=SemanticCategory.FLOOR && category!=SemanticCategory.TABLE) return null
        if (anchor.vertices.size !in 3..2048 || anchor.indices.size !in 3..3072) return null
        return PlaneEvidence.measured(category, planePoints(anchor), anchor.indices.toIntArray())
    }

    private fun planePoints(anchor:PlaneAnchor):List<Vec3f> {
        val transform=anchor.transform
        val pos=transform.position
        val q=transform.rotation.toQuat()
        val scale=transform.scale
        return anchor.vertices.map { v ->
            val p=q.rotateVector(Vector3(v.x*scale.x,v.y*scale.y,v.z*scale.z))
            Vec3f(p.x+pos.x,p.y+pos.y,p.z+pos.z)
        }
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
            val worldVerts = planePoints(anchor)
            if (worldVerts.any { !it.x.isFinite() || !it.y.isFinite() || !it.z.isFinite() }) return null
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
            if (!size.x.isFinite() || !size.y.isFinite() || size.x !in .01f..24f || size.y !in .01f..24f) return null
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
        val built = builder.build(
            id = chunkId,
            displayName = "${category.displayNameZh}平面 (${anchor.anchorUUID.toString().take(4)})",
        )
        val borderContours = if (built.contourEdges.isNotEmpty()) {
            built.contourEdges
        } else {
            extractFeatureContourEdges(built.positions, built.indices, built.vertexSemantics)
        }
        return SpatialMeshChunkData(
            id = built.id,
            displayName = built.displayName,
            positions = built.positions,
            normals = built.normals,
            indices = built.indices,
            vertexSemantics = built.vertexSemantics,
            primaryCategory = built.primaryCategory,
            contourEdges = borderContours,
            hasExtractedContours = true,
            sourceGroupId = built.sourceGroupId,
            regions = built.regions,
        )
    }

    private fun personBounds(anchor:MeshAnchor):TransientExclusion.Box? {
        val raw=anchor.vertices
        val labels=anchor.semantics
        if (labels.size!=raw.size) return null
        val t=anchor.transform
        val p=t.position;val s=t.scale;val q=t.quaternion
        val bounds=TransientExclusion.Bounds()
        for(i in raw.indices) if(labels[i]==SemanticLabelType.HUMAN) {
            val v=raw[i]
            val r=q.rotateVector(Vector3(v.x*s.x,v.y*s.y,v.z*s.z))
            bounds.include(r.x+p.x,r.y+p.y,r.z+p.z)
        }
        return bounds.box()
    }

    private fun personBounds(anchor:PlaneAnchor):TransientExclusion.Box? {
        val bounds=TransientExclusion.Bounds()
        if(anchor.vertices.size in 3..2048) {
            for(p in planePoints(anchor)) bounds.include(p.x,p.y,p.z)
        } else {
            val size=anchor.boundingBoxSize
            if(size.x !in .01f..4f || size.y !in .01f..4f) return null
            val p=anchor.transform.position
            val radius=.5f*kotlin.math.sqrt(size.x*size.x+size.y*size.y)
            bounds.include(p.x-radius,p.y-radius,p.z-radius)
            bounds.include(p.x+radius,p.y+radius,p.z+radius)
        }
        return bounds.box()
    }

    private fun sampleAnchor(anchor: MeshAnchor): FloatArray? {
        val raw = anchor.vertices
        if (raw.size < 3) return null
        val transform = anchor.transform
        val p = transform.position
        val s = transform.scale
        val q = transform.quaternion
        val count = LayoutWatch.COUNT
        val out = FloatArray(count * 3)
        for (i in 0 until count) {
            val v = raw[(i.toLong() * (raw.size - 1) / (count - 1)).toInt()]
            val r = q.rotateVector(Vector3(v.x*s.x,v.y*s.y,v.z*s.z))
            out[i*3] = r.x+p.x
            out[i*3+1] = r.y+p.y
            out[i*3+2] = r.z+p.z
        }
        return out
    }

    private fun convertAnchorToChunkData(chunkId: String, anchor: MeshAnchor, hasPerson: Boolean): SpatialMeshChunkData? {
        val rawVerts = anchor.vertices
        val rawIndices = anchor.indices
        if (rawVerts.isEmpty() || rawIndices.size < 3) return null

        val rawSemantics = anchor.semantics
        val people = if (hasPerson) BooleanArray(rawVerts.size) {
            rawSemantics.getOrNull(it) == SemanticLabelType.HUMAN
        } else null
        val cleaned = ScanSurface.clean(rawVerts.size, rawIndices, people) ?: return null
        val vertCount = cleaned.original?.size ?: rawVerts.size
        val positions = FloatArray(vertCount * 3)
        val transform = anchor.transform
        val anchorPos = transform.position
        val anchorRot = transform.quaternion
        val anchorScale = transform.scale

        for (i in 0 until vertCount) {
            val local = rawVerts[cleaned.original?.get(i) ?: i]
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
            if (!world.x.isFinite() || !world.y.isFinite() || !world.z.isFinite()) return null
            val base = i * 3
            positions[base] = world.x
            positions[base + 1] = world.y
            positions[base + 2] = world.z
        }

        val rawIndicesArr = cleaned.indices
        val categoryCounts = IntArray(SemanticCategory.entries.size)
        val rawVertexSemantics = Array(vertCount) { idx ->
            val label = rawSemantics.getOrNull(cleaned.original?.get(idx) ?: idx)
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

        // Extract clean architectural contour edges directly from the raw scanned mesh.
        // Heavy triangle subdivision is no longer needed because SurfacePaintCanvas renders
        // fine 1.8cm–10.5cm strokes independently of underlying triangle size!
        val normals = computeSmoothNormals(positions, rawIndicesArr)
        val contourEdges = extractFeatureContourEdges(positions, rawIndicesArr, rawVertexSemantics)

        return SpatialMeshChunkData(
            id = chunkId,
            displayName = "${primaryCategory.displayNameZh} (${anchor.anchorUUID.toString().take(6)})",
            positions = positions,
            normals = normals,
            indices = rawIndicesArr,
            vertexSemantics = rawVertexSemantics,
            primaryCategory = primaryCategory,
            contourEdges = contourEdges,
            hasExtractedContours = true,
        )
    }

    companion object {
        private const val TAG = "RealMeshSource"
        // Throttle per-chunk SLAM UPDATED events to prevent redundant full-room rebuild storms during scan
        private const val UPDATE_THROTTLE_MS = 4_000L
        /** Preserve open borders, semantic transitions and the original 42° crease filter. */
        fun extractFeatureContourEdges(
            positions: FloatArray,
            indices: IntArray,
            vertexSemantics: Array<SemanticCategory>? = null,
        ): IntArray = FeatureContours.extract(positions,indices,vertexSemantics)

        fun computeSmoothNormals(positions: FloatArray, indices: IntArray): FloatArray {
            val normals = FloatArray(positions.size)
            var t = 0
            while (t + 2 < indices.size) {
                val i0 = indices[t] * 3
                val i1 = indices[t + 1] * 3
                val i2 = indices[t + 2] * 3
                if (i0 in 0..positions.size-3 && i1 in 0..positions.size-3 && i2 in 0..positions.size-3) {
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
