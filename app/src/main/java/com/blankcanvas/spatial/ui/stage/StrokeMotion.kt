package com.blankcanvas.spatial.ui.stage

import android.util.Log
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import com.pico.spatial.ui.input.pointer.position3d
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import com.blankcanvas.spatial.core.BlankCanvasCoordinator as Studio
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.paint.MotionSamples

/**
 * The spatial target detector provides the latest hit. Observe (without consuming) its
 * underlying Compose event on the initial pass to keep intermediate bends in a real drag.
 */
@OptIn(ExperimentalComposeUiApi::class)
internal class StrokeMotion(val aboveDock: (Vec3f) -> Boolean = { false }) {
    val guard = StrokeGuard()
    var down: PointerInputChange? = null
        private set
    private var pending: PointerInputChange? = null
    private var reports = 0

    fun observe(change: PointerInputChange?) {
        down = change?.takeIf { it.pressed && !it.previousPressed }
        pending = change?.takeIf { it.previousPressed && it.historical.isNotEmpty() }
    }

    /** Confirm an ambiguous first press against the earliest actual motion, not a distant endpoint. */
    fun firstMeasured(id: PointerId, time: Long, toWorld: (Vec3f) -> Vec3f?): Vec3f? {
        val change = pending ?: return null
        if (change.id != id || change.uptimeMillis != time) return null
        for (i in 0 until minOf(MotionSamples.LIMIT, change.historical.size)) {
            val sample = change.historical[i]
            if (!MotionSamples.fresh(change.previousUptimeMillis, sample.uptimeMillis, time)) continue
            val p = runCatching { sample.position3d }.getOrNull() ?: continue
            if (p.z == 0f || !p.x.isFinite() || !p.y.isFinite() || !p.z.isFinite()) continue
            return toWorld(Vec3f(p.x, p.y, p.z)) ?: continue
        }
        return null
    }

    fun replay(
        id: PointerId,
        time: Long,
        start: Vec3f,
        end: Vec3f,
        toWorld: (Vec3f) -> Vec3f?,
    ) {
        val change = pending ?: return
        pending = null
        if (change.id != id || change.uptimeMillis != time) return
        val history = change.historical
        var last = change.previousUptimeMillis
        var accepted = 0
        var spatial = 0
        val begin = System.nanoTime()
        for (slot in 0 until minOf(MotionSamples.LIMIT, history.size)) {
            val sample = history[MotionSamples.index(slot, history.size)]
            if (!MotionSamples.fresh(last, sample.uptimeMillis, time)) continue
            last = sample.uptimeMillis
            val measured = runCatching { sample.position3d?.let { Vec3f(it.x, it.y, it.z) } }.getOrNull()
            val point = MotionSamples.location(
                start, end, measured, sample.position.x - change.position.x,
                sample.position.y - change.position.y, Studio.isSpatialEmulator,
            ) ?: continue
            if (point === measured) spatial++
            val world = toWorld(point) ?: continue
            if (Studio.replayMotion(world)) accepted++
        }
        if (accepted > 0) Studio.finishMotionBatch()
        if (reports < 5) {
            reports++
            Log.i("BlankCanvasPerf", "history received=${history.size} spatial=$spatial accepted=$accepted batchUs=${(System.nanoTime() - begin) / 1000}")
        }
    }
}

internal fun PointerInputChange.viewPoint(): Vec3f? = runCatching {
    val p = position3d()
    StrokeGuard.screenPoint(p.x, p.y, p.z)
}.getOrNull()

internal fun Modifier.observeMotion(motion: StrokeMotion, world: (Vec3f) -> Vec3f?) = pointerInput(motion) {
    var reported = false
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            for (i in event.changes.indices) {
                val c = event.changes[i]
                motion.guard.observe(c.id.value, c.previousPressed, c.pressed)
            }
            val change = event.changes.singleOrNull()
            motion.observe(change)
            val released = Studio.releasedDockPointer
            if (released != null) {
                val passive = change?.takeIf { it.id.value == released && !it.pressed && !it.previousPressed &&
                    (event.type == PointerEventType.Move || event.type == PointerEventType.Enter) }
                val above = passive?.viewPoint()?.let(world)?.let(motion.aboveDock) == true
                Studio.observeDockDeparture(passive?.id?.value, passive?.uptimeMillis ?: 0L, above)
            }
            // detectSpatialPointerEvent waits for DOWN. The initial pass can also see
            // an unpressed mouse moving over a room. It must never start a stroke.
            if (change == null || change.pressed || change.previousPressed ||
                (event.type != PointerEventType.Move && event.type != PointerEventType.Enter) ||
                !Studio.wantsObjectCursor() || Studio.isUiPointerActive()) continue
            val aim = change.viewPoint()?.let(world) ?: continue
            Studio.rememberObjectCursor(aim)
            if (!reported) {
                Log.i("BlankCanvasPerf", "cursor=passive")
                reported = true
            }
        }
    }
}
