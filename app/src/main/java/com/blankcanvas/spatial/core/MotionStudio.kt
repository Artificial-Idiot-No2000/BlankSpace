package com.blankcanvas.spatial.core

import com.blankcanvas.spatial.core.BlankCanvasCoordinator as Studio
import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.*

/** The temporary contour preview may suspend, but never silently opt into, full-screen alerts. */
internal class ForegroundAlerts {
    val watching = MutableStateFlow(false)
    private var returnToAlerts = false

    fun select(enabled: Boolean) {
        returnToAlerts = false
        watching.value = enabled
    }

    fun beginPreview() {
        returnToAlerts = watching.value
        watching.value = false
    }

    fun endPreview() {
        if (returnToAlerts) watching.value = true
        returnToAlerts = false
    }
}

/** All transitions run on Main. Observation and preparation never write to the active document. */
internal class MotionStudio(
    private val scope: CoroutineScope,
    private val reveal: (Boolean) -> Unit,
    private val notice: (String) -> Unit,
) {
    private val alerts = ForegroundAlerts()
    val watching get() = alerts.watching
    private var previewEndedInBackground = false
    val contours = ContourSession(scope, notice, ::interrupt)
    val interrupted = MutableStateFlow<Interruption?>(null)
    val selecting = MutableStateFlow(false)
    val preparing = MutableStateFlow(false)
    val caption = MutableStateFlow<String?>(null)
    private val live = LiveMeshMonitor()
    private var job: Job? = null
    private var foreground = true
    private var target: MovingArtwork? = null
    private var tracker: FurnitureFollower? = null
    private var display = FurniturePose.IDENTITY
    private var rehearsal = false
    private var chairDemo = false
    private var elapsed = 0f
    private var observedAt = -1L
    private var lastDrawn: FurniturePose? = null
    private var wasVisible = false
    private var stageCenter = Vec3f.ZERO
    private var stageHeading = 0f
    val active get() = target != null
    val blocked get() = interrupted.value != null || preparing.value || active
    val demo get() = rehearsal

    fun setContours(enabled: Boolean, demo: Boolean = false) {
        if (!Studio.contourTrial || enabled == contours.enabled.value) return
        if (enabled && (!Studio.isSpaceLocked.value || !foreground || blocked || Studio.viewer.open ||
                selecting.value || Studio.appMode.value != com.blankcanvas.spatial.core.battle.AppMode.CREATIVE ||
                (if (demo) !Studio.simulatedHardware else !Studio.tracksRealRoom))) return
        Studio.checkpoint()
        Studio.clearActiveSpatialPointerHold()
        if (enabled) {
            alerts.beginPreview()
            contours.start(demo)
            Studio.closeToolboxWindow()
            notice(if (contours.simulated) "模拟人形 · 并非实时检测" else "等待网格 · 感知可能延迟或漏报")
        } else {
            val real = !contours.simulated && !Studio.simulatedHardware
            contours.stop()
            alerts.endPreview()
            if (real) explainPreviewEnd()
        }
        refresh()
    }

    private fun explainPreviewEnd() {
        notice(if (watching.value) "局部透传已关闭 · 恢复全屏提醒"
            else "局部透传已关闭 · 全屏提醒未开启")
    }

    fun setWatching(enabled: Boolean) {
        if (enabled && (!Studio.tracksRealRoom || !Studio.isSpaceLocked.value)) return
        if (enabled) contours.stop()
        alerts.select(enabled)
        if (!enabled && interrupted.value != null) acknowledge()
        refresh()
    }

    fun foreground(active: Boolean) {
        if (foreground == active) return
        foreground = active
        if (!active) {
            cancelPreparation()
            if (contours.enabled.value) {
                previewEndedInBackground = !contours.simulated && !Studio.simulatedHardware
                contours.stop()
                alerts.endPreview()
            }
            live.stop()
            if (!rehearsal) tracker?.lost()
            if (target != null) syncVisibility()
        } else {
            if (previewEndedInBackground) explainPreviewEnd()
            previewEndedInBackground = false
            refresh()
        }
    }

    fun reset() {
        contours.stop()
        contourFailed = false
        previewEndedInBackground = false
        alerts.select(false)
        selecting.value = false
        cancelPreparation()
        live.stop()
        if (interrupted.value != null) {
            interrupted.value = null
            reveal(active)
        }
    }

    private fun refresh() {
        live.stop()
        if (!foreground || !Studio.isSpaceLocked.value || !Studio.tracksRealRoom) return
        val binding = target.takeUnless { rehearsal }
        val local = contours.enabled.value && !contours.simulated
        if (!watching.value && binding == null && !local) return
        live.eye = Studio.latestEyeOrigin
        live.forward = Studio.latestEyeForward
        val ok = live.start(scope, Studio.paintEngine.snapshotChunks(), binding, ::interrupt,
            if (local) contours::receive else null,
            if (local) Studio.unrevealedScanPositions() else emptyList()) { points, ms ->
            val current = tracker
            if (binding != null && target === binding && current != null) {
                current.observe(binding.source, points, ms)
                observedAt = ms
                syncVisibility()
            }
        }
        if (!ok) {
            alerts.select(false)
            interrupt(Interruption.FEED_LOST)
        }
    }

    private fun interrupt(reason: Interruption) {
        if (!Studio.isSpaceLocked.value) return
        if (contours.enabled.value) {
            android.util.Log.w("RoomContour", "fallback reason=$reason")
            live.stop()
            contours.stop()
            alerts.select(false)
            contourFailed = true
        }
        if (reason == Interruption.FEED_LOST) {
            alerts.select(false)
            live.stop()
            if (!rehearsal) tracker?.lost()
        }
        if (interrupted.value != null) {
            if (reason == Interruption.FEED_LOST) interrupted.value = reason
            return
        }
        cancelPreparation()
        selecting.value = false
        Studio.checkpoint()
        Studio.resetControllerState()
        Studio.clearActiveSpatialPointerHold()
        Studio.setSpatialPalette3DVisible(false)
        if (Studio.viewer.open && !active) Studio.closeExhibition()
        if (Studio.isToolboxMounted) Studio.closeToolboxWindow()
        if (Studio.isResultMounted) Studio.closeResultWindow()
        Studio.pauseMatch(true)
        interrupted.value = reason
        reveal(true)
        syncVisibility()
    }

    private var contourFailed = false
    fun acknowledge() {
        val reason = interrupted.value ?: return
        interrupted.value = null
        Studio.notifyUiInteraction(550)
        if (contourFailed) {
            contourFailed = false
            notice("无法确认轮廓 · 局部透传与全屏提醒已关闭")
        } else if (reason == Interruption.FEED_LOST) {
            if (active && !rehearsal) {
                Studio.closeExhibition()
                return
            }
            notice("未收到可靠网格，已关闭提醒")
        }
        reveal(active)
        syncVisibility()
    }

    fun demonstratePause() {
        if (rehearsal) interrupt(Interruption.SIMULATED)
    }

    fun arm() {
        if (!Studio.isSpaceLocked.value || blocked || Studio.viewer.open) return
        setContours(false)
        Studio.checkpoint()
        Studio.closeToolboxWindow()
        Studio.armContext()
        selecting.value = true
        notice("点选画过的椅子、桌子或灯具")
    }

    fun choose(hit: MeshRaycastHit) {
        if (!selecting.value || blocked) return
        if (!MovingArtwork.supported(hit.semanticCategory)) {
            notice("请换一件家具，或取消选择")
            return
        }
        prepare(hit)
    }

    fun cancelPreparation() {
        job?.cancel()
        job = null
        preparing.value = false
    }

    fun prepare(hit: MeshRaycastHit? = null) {
        if (blocked || Studio.viewer.open || !Studio.isSpaceLocked.value) return
        setContours(false)
        val simulated = hit == null || Studio.simulatedHardware || !Studio.tracksRealRoom
        Studio.resetControllerState()
        Studio.setSpatialPalette3DVisible(false)
        Studio.checkpoint()
        Studio.clearActiveSpatialPointerHold()
        Studio.closeToolboxWindow()
        val ink = if (hit != null) Studio.surfaceCanvas.buffer.captureHistory() else null
        val coats = if (hit != null) Studio.paintEngine.exportBaseCoat() else emptyList()
        val room = Studio.paintEngine.snapshotChunks()
        preparing.value = true
        job = scope.launch {
            try {
                val piece = withContext(Dispatchers.Default) {
                    if (hit == null) MotionRehearsal.chair()
                    else MovingArtwork.bind(hit,room,checkNotNull(ink),coats,simulated)
                }
                ensureActive()
                if (piece == null || hit != null && piece.filled == 0 && piece.lines == 0) {
                    notice("未找到可绑定的笔迹或完整表面，请先在单件家具上绘画")
                    return@launch
                }
                if (!Studio.isSpaceLocked.value || Studio.viewer.open || interrupted.value != null) return@launch
                val eye = Studio.latestEyeOrigin
                val look = Studio.latestEyeForward
                val flat = Vec3f(look.x,0f,look.z).normalized()
                stageCenter = eye + flat*1.55f - Vec3f.UP*.19f
                stageHeading = atan2(-flat.x,-flat.z)
                chairDemo = hit == null
                rehearsal = simulated
                target = piece
                tracker = FurnitureFollower(piece.source,piece.reference)
                display = FurniturePose.IDENTITY
                lastDrawn = null
                wasVisible = false
                observedAt = -1L
                elapsed = 0f
                reveal(true)
                Studio.viewer.show(piece.art,"随物预览",eye,look)
                if (rehearsal) tracker?.observe(piece.source,piece.reference.points,0)
                syncVisibility()
                if (!rehearsal) refresh()
                android.util.Log.i("MovingRoom","preview demo=$simulated faces=${piece.filled} ink=${piece.lines}")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                android.util.Log.w("MovingRoom","Preview unavailable",error)
                if (active) {
                    Studio.viewer.close()
                    finish()
                }
                notice("预览暂不可用，原画已保留")
            } finally {
                if (job === coroutineContext[Job]) preparing.value = false
            }
        }
    }

    fun finish() {
        if (!active) return
        target = null
        tracker = null
        caption.value = null
        lastDrawn = null
        rehearsal = false
        if (interrupted.value == null) reveal(false)
        refresh()
    }

    private fun syncVisibility() {
        val lock = tracker ?: return
        val show = lock.visible && interrupted.value == null
        val needPose = show != wasVisible || lastDrawn != display
        if (show && !wasVisible) display = lock.pose
        wasVisible = show
        val shown = if (chairDemo) {
            val rotation = FurniturePose(0f,sin(stageHeading*.5f),0f,cos(stageHeading*.5f),Vec3f.ZERO)
            val mid = checkNotNull(target).art.center
            val point = stageCenter + rotation.rotate(display.place(mid)-mid)
            val a = stageHeading*.5f + atan2(display.y,display.w)
            val orient = FurniturePose(0f,sin(a),0f,cos(a),Vec3f.ZERO)
            orient.copy(offset=point-orient.rotate(mid))
        } else display
        if (needPose) Studio.viewer.follow(shown,show)
        lastDrawn = display
        caption.value = when {
            rehearsal -> "模拟位移 · 只读"
            !show && observedAt < 0 -> "请看向原物件，等待定位"
            !show -> "定位不确定 · 已隐藏"
            else -> "笔迹跟随中 · 只读"
        }
    }

    fun update(dt: Float) {
        if (contours.enabled.value) contours.update()
        if (live.running) {
            live.eye = Studio.latestEyeOrigin
            live.forward = Studio.latestEyeForward
        }
        val lock = tracker ?: return
        if (interrupted.value != null || !foreground) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (rehearsal) {
            elapsed += dt.coerceIn(0f,.06f)
            val ms = (elapsed * 1000).toLong()
            if (ms - observedAt >= 65) {
                val sample = MotionRehearsal.pose(lock.reference.center,elapsed)
                lock.observe(lock.source,lock.reference.points.map(sample::place),ms)
                observedAt = ms
            }
        } else if (lock.expire(now)) {
            syncVisibility()
        }
        if (!lock.visible) return
        if (display != lock.pose) {
            val next = display.toward(lock.pose,(dt*19f).coerceIn(.05f,1f),lock.reference.center)
            display = if (next.similarity(lock.pose) > .999999f &&
                next.offset.distanceSquaredTo(lock.pose.offset) < .00000025f) lock.pose else next
        }
        if (display != lastDrawn) syncVisibility()
    }
}
