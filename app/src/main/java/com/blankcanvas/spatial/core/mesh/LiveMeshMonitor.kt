package com.blankcanvas.spatial.core.mesh

import android.os.SystemClock
import android.util.Log
import com.blankcanvas.spatial.core.paint.MovingArtwork
import com.blankcanvas.spatial.core.paint.PaintableChunk
import com.pico.spatial.core.lifecycle.Cancellable
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.sense.base.AnchorUpdate
import com.pico.spatial.sense.base.SemanticLabelType
import com.pico.spatial.sense.mesh.MeshAnchor
import com.pico.spatial.sense.mesh.MeshTrackingManager
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.util.concurrent.atomic.AtomicBoolean

/** A second, opt-in subscription only while the room is locked. It cannot publish
 * geometry or mutate the painting engine. All SDK start/stop calls run on Main. */
internal class LiveMeshMonitor {
    @Volatile var eye = Vec3f.ZERO
    @Volatile var forward = Vec3f(0f,0f,-1f)
    private var worker: Job? = null
    private var subscription: Cancellable? = null
    private class Event(val update: AnchorUpdate<MeshAnchor>, val received: Long)
    private var queue: Channel<Event>? = null
    val running get() = queue != null

    fun stop() {
        val old = queue ?: return
        queue = null
        old.cancel()
        worker?.cancel()
        worker = null
        runCatching { subscription?.cancel() }
        subscription = null
        runCatching { MeshTrackingManager.stop() }
    }

    fun start(scope: CoroutineScope, room: List<PaintableChunk>, target: MovingArtwork?,
              alert: (Interruption) -> Unit,
              contour: ((String, ForegroundResult, Long) -> Unit)? = null,
              unrevealed: List<FloatArray> = emptyList(),
              sample: (List<Vec3f>?, Long) -> Unit): Boolean {
        stop()
        val channel = Channel<Event>(96)
        val overflow = AtomicBoolean(false)
        val check = ForegroundCheck(room)
        val binding = target?.let { FurnitureObservations(it.parts) }
        queue = channel
        worker = scope.launch(Dispatchers.Default) {
            // An event-driven feed can be quiet once the room is stable. Check only
            // initial availability, and let the target expire independently thereafter.
            val started = AtomicBoolean(false)
            launch {
                // Static emulator callbacks have gaps over 6 s. This is only the first
                // sample grace period. A visible cutout still expires after 900 ms.
                delay(if (contour != null) 10000L else 5000L)
                if (!started.get()) withContext(Dispatchers.Main.immediate) {
                    if (queue === channel) alert(Interruption.FEED_LOST)
                }
            }
            val extractor = contour?.let {
                Log.i("RoomContour", "baseline locked=${room.size} unrevealed=${unrevealed.size}")
                ForegroundExtractor(room, unrevealed)
            }
            var nextAlert = 0L
            val recent = LinkedHashMap<String,Long>()
            suspend fun warn(reason: Interruption) {
                val now = SystemClock.elapsedRealtime()
                if (now < nextAlert && reason != Interruption.FEED_LOST) return
                nextAlert = now + 700
                withContext(Dispatchers.Main.immediate) { if (queue === channel) alert(reason) }
            }
            for (event in channel) {
                val update = event.update
                ensureActive()
                try {
                    if (overflow.getAndSet(false)) {
                        warn(Interruption.FEED_LOST)
                        break
                    }
                    val anchor = update.anchor
                    val id = "real_" + anchor.anchorUUID
                    val selected = binding?.contains(id) == true
                    val now = SystemClock.elapsedRealtime()
                    val removed = update.event == AnchorUpdate.Event.REMOVED
                    if (update.event == AnchorUpdate.Event.UNKNOWN) continue
                    if (!removed) started.set(true)
                    val human = !removed && anchor.semantics.contains(SemanticLabelType.HUMAN)
                    if (contour != null && removed) {
                        withContext(Dispatchers.Main.immediate) {
                            if (queue === channel) contour(id, ForegroundResult.Clear, event.received)
                        }
                        continue
                    }
                    if (contour == null) {
                        if (!removed && !human && now < (recent[id] ?: 0L)) continue
                        if (recent.size >= 192) recent.clear()
                        if (removed || human) recent.remove(id) else recent[id] = now + if (selected) 70L else 200L
                        if (human) warn(Interruption.PERSON)
                    }
                    if (selected && (removed || human)) {
                        binding!!.remove(id,now) {}
                        withContext(Dispatchers.Main.immediate) { if (queue === channel) sample(null,now) }
                        continue
                    }
                    if (removed || human && contour == null) continue
                    val raw = anchor.vertices
                    val transform = anchor.transform
                    val scale = transform.scale
                    val position = transform.position
                    val rotation = transform.quaternion
                    fun point(index: Int): Vec3f {
                        val v = raw[index]
                        val r = rotation.rotateVector(Vector3(v.x*scale.x,v.y*scale.y,v.z*scale.z))
                        return Vec3f(r.x+position.x,r.y+position.y,r.z+position.z)
                    }
                    if (extractor != null) {
                        val labels = anchor.semantics
                        val indices=anchor.indices
                        val result = extractor.extract(eye, forward, raw.size, indices, human,
                            { labels.getOrNull(it) == SemanticLabelType.HUMAN }, ::point)
                        if (human && result is ForegroundResult.Uncertain) {
                            // Counts only. Distinguish weak labels from lost/invalid geometry.
                            var near=0; var behind=0; var distant=0; var visible=0; var faces=0
                            val gaze=forward
                            val view=eye
                            for (v in raw.indices) if (labels.getOrNull(v)==SemanticLabelType.HUMAN) {
                                val delta=point(v)-view
                                if (delta.dot(gaze)<-.6f) behind++
                                else if (delta.dot(gaze)<.15f) near++
                                else if (delta.lengthSquared()>25f) distant++
                                else visible++
                            }
                            for (t in 0 until indices.size-2 step 3) {
                                if ((0..2).count { k ->
                                    labels.getOrNull(indices[t+k])==SemanticLabelType.HUMAN
                                }>=2) faces++
                            }
                            android.util.Log.i("StudioHealth","uncertain humanTags=${near+behind+distant+visible} near=$near behind=$behind distant=$distant candidates=$visible connectedFaces=$faces")
                        }
                        withContext(Dispatchers.Main.immediate) {
                            if (queue === channel) contour(id, result, event.received)
                        }
                        continue
                    }
                    if (selected) {
                        val labels = anchor.semantics
                        var publish = false
                        var mapped: List<Vec3f>? = null
                        binding!!.read(id,raw.size,now,{ i ->
                            val label = SemanticCategory.fromPicoSemanticLabel(labels.getOrNull(i))
                            if (label == target?.label || label == SemanticCategory.OTHER) point(i) else null
                        }) { points -> publish = true; mapped = points }
                        if (publish) withContext(Dispatchers.Main.immediate) {
                            if (queue === channel) sample(mapped,now)
                        }
                    } else if (raw.size >= 4) {
                        val n = minOf(24,raw.size)
                        val points = List(n) { point((it.toLong()*(raw.size-1)/(n-1)).toInt()) }
                        val reason = check.inspect(false, eye, forward, points)
                        if (reason != null) warn(reason)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Log.w("MovingRoom","Observation failed",error)
                    warn(Interruption.FEED_LOST)
                }
            }
        }
        return try {
            subscription = MeshTrackingManager.subscribeAnchorUpdate { update ->
                if (channel.trySend(Event(update, SystemClock.elapsedRealtime())).isFailure) overflow.set(true)
            }
            MeshTrackingManager.start()
            true
        } catch (error: Throwable) {
            Log.w("MovingRoom","Unable to monitor locked room",error)
            stop()
            false
        }
    }
}
