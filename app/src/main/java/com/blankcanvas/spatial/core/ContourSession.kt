package com.blankcanvas.spatial.core

import android.os.SystemClock
import android.util.Log
import com.blankcanvas.spatial.core.BlankCanvasCoordinator as Studio
import com.blankcanvas.spatial.core.mesh.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

/** Main-thread owner of a trial. No spatial samples survive turning it off or leaving the stage. */
internal class ContourSession(
    private val scope: CoroutineScope,
    private val notice: (String) -> Unit,
    private val onFailure: (Interruption) -> Unit,
) {
    val enabled = MutableStateFlow(false)
    private val surfaces = ForegroundSet()
    private var renderer: ContourRenderer? = null
    private var rehearsal: Job? = null
    private var grouped = false
    private var packets = 0
    private var peakDelay = 0L
    private var rejectedRays = 0
    val present get() = surfaces.present
    val simulated get() = rehearsal != null

    fun start(demo: Boolean) {
        check(Studio.contourTrial && (!demo || Studio.simulatedHardware))
        packets = 0
        peakDelay = 0L
        rejectedRays = 0
        enabled.value = true
        if (demo) {
            val eye = Studio.latestEyeOrigin
            val look = Studio.latestEyeForward
            rehearsal = scope.launch {
                try {
                    // Use the same background extraction / main-thread handoff as the sensor.
                    val model = withContext(Dispatchers.Default) { ContourRehearsal(eye, look) }
                    val start = SystemClock.elapsedRealtime()
                    while (isActive) {
                        val origin = Studio.latestEyeOrigin
                        val direction = Studio.latestEyeForward
                        val now = SystemClock.elapsedRealtime()
                        val packet = withContext(Dispatchers.Default) {
                            model.sample(origin, direction, (now - start) * .001f)
                        }
                        receive("demo", packet, now)
                        delay((75L - (SystemClock.elapsedRealtime() - now)).coerceAtLeast(16L))
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Log.w(TAG, "Demo unavailable", error)
                    onFailure(Interruption.FEED_LOST)
                }
            }
        }
        Log.i(TAG, "start simulated=$simulated")
    }

    fun stop() {
        if (!enabled.value) return
        enabled.value = false
        rehearsal?.cancel()
        rehearsal = null
        surfaces.clear()
        surfaces.uploaded()
        renderer?.close()
        renderer = null
        restore()
        Log.i(TAG, "stopped packets=$packets maxQueueMs=$peakDelay blockedInputs=$rejectedRays")
    }

    private fun restore() {
        if (!grouped) return
        // Restore independently even on SDK errors or stage teardown.
        runCatching { Studio.renderer.setContourGroup(null) }.onFailure { Log.w(TAG, "room restore", it) }
        runCatching { Studio.boards.setContourGroup(null) }.onFailure { Log.w(TAG, "boards restore", it) }
        runCatching { Studio.surfaceCanvas.setContourGroup(null) }.onFailure { Log.w(TAG, "ink restore", it) }
        grouped = false
    }

    fun receive(id: String, result: ForegroundResult, received: Long) {
        if (!enabled.value) return
        val now = SystemClock.elapsedRealtime()
        packets++
        if (packets == 1 && !simulated) notice(
            if (Studio.simulatedHardware) "已收到模拟器网格 · 无人形演示" else "已收到网格 · 轮廓试验中")
        peakDelay = maxOf(peakDelay, now - received)
        if (!simulated && (packets == 1 || packets % 48 == 0)) {
            Log.i(TAG, "mesh packets=$packets maxQueueMs=$peakDelay")
        }
        surfaces.replace(id, result, received, now)?.let(onFailure)
    }

    fun rejectInput() {
        if (++rejectedRays == 1) Log.i(TAG, "blocked foreground input")
    }

    fun blocks(origin: Vec3f, dir: Vec3f, limit: Float) = surfaces.blocks(origin, dir, limit)

    fun update() {
        if (!enabled.value) return
        val now = SystemClock.elapsedRealtime()
        try {
            if (surfaces.overdue(now)) return onFailure(Interruption.FEED_LOST)
            if (!surfaces.dirty) return
            if (present) {
                val display = renderer ?: ContourRenderer(Studio.renderer.rootEntity).also { renderer = it }
                if (!grouped) {
                    grouped = true
                    Studio.renderer.setContourGroup(display.group)
                    Studio.boards.setContourGroup(display.group)
                    Studio.surfaceCanvas.setContourGroup(display.group)
                    Log.i(TAG, "visible faces=${surfaces.faces} human=${surfaces.human} simulated=$simulated")
                }
                display.sync(surfaces)
            } else {
                renderer?.sync(surfaces)
                restore()
                Log.i(TAG, "cleared")
            }
            surfaces.uploaded()
        } catch (error: Exception) {
            Log.w(TAG, "Depth display unavailable", error)
            onFailure(Interruption.FEED_LOST)
        }
    }

    private companion object { const val TAG = "RoomContour" }
}
