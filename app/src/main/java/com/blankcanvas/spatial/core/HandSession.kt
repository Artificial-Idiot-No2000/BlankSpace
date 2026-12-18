package com.blankcanvas.spatial.core

import android.util.Log
import com.pico.spatial.tracking.DataProvider
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive

/** The SDK keeps latestData across stop/start. Only callbacks from this session are observations. */
internal class HandFrames<T : Any>(private val clock: () -> Long) {
    class Sample<T>(val value: T, val time: Long)
    private inner class Feed : DataProvider.DataListener<T> {
        @Volatile var latest: Sample<T>? = null
        override fun onProvideData(data: T) {
            if (latest?.value !== data) latest = Sample(data, clock())
        }
    }
    @Volatile private var listener: Feed? = null

    fun subscribe(provider: DataProvider<T>) {
        val current = Feed()
        listener = current
        provider.addListener(current)
    }

    fun unsubscribe(provider: DataProvider<T>) {
        val old = listener
        listener = null
        if (old != null) provider.removeListener(old)
    }

    fun fresh(maxAge: Long = 105L): Sample<T>? = listener?.latest?.takeIf { clock() - it.time in 0..maxAge }
}

/** Permission is independent of whether the runtime has started delivering hand poses. */
internal class HandSession {
    enum class Access(val label: String) {
        FIRST("开启手势"), ASKING("等待授权"), DENIED("重新授权"), SETTINGS("应用权限")
    }
    private val prompt = MutableStateFlow(Access.FIRST)
    val access = prompt.asStateFlow()

    fun requestingPermission() { prompt.value = Access.ASKING }

    fun permissionResult(granted: Boolean, canAskAgain: Boolean) {
        prompt.value = when {
            granted -> Access.FIRST
            canAskAgain -> Access.DENIED
            else -> Access.SETTINGS
        }
    }

    fun refreshPermission(granted: Boolean) {
        if (granted) prompt.value = Access.FIRST
    }

    enum class Status(val label: String) {
        IDLE("开启手势"), STARTING("手势启动中"), READY("手势已开启"),
        RETRY("重试手势"), UNSUPPORTED("设备不支持手势")
    }

    private val current = MutableStateFlow(Status.IDLE)
    val status = current.asStateFlow()
    private val attempts = MutableStateFlow(0)
    val restart = attempts.asStateFlow()
    val ready get() = current.value == Status.READY

    fun retry() {
        if (current.value != Status.RETRY) return
        current.value = Status.STARTING
        attempts.value++
    }

    /** The stage owns this job. Revoke, pause and retry all dispose the preceding session. */
    suspend fun <T : Any> track(provider: DataProvider<T>, frames: HandFrames<T>? = null) {
        current.value = Status.STARTING
        val started = runCatching {
            frames?.subscribe(provider)
            provider.start()
        }.onFailure {
            Log.w("BlankCanvasStage", "Hand tracking did not start", it)
        }.isSuccess
        try {
            var pending = 0
            while (currentCoroutineContext().isActive) {
                val support = runCatching { provider.supportState }.getOrNull()
                val state = if (started) runCatching { provider.state }.getOrNull() else null
                current.value = when {
                    support == DataProvider.SupportState.DEVICE_NOT_SUPPORTED -> Status.UNSUPPORTED
                    !started || state == DataProvider.State.STOPPED ||
                        support == DataProvider.SupportState.WITHOUT_PERMISSION -> Status.RETRY
                    state == DataProvider.State.STARTED && (frames == null || frames.fresh(4000L) != null) ->
                        Status.READY
                    pending >= 8 -> Status.RETRY
                    else -> Status.STARTING
                }
                pending = if (ready) 0 else (pending + 1).coerceAtMost(8)
                // Pending services may still come online after the retry affordance appears.
                if (!started || current.value == Status.UNSUPPORTED) kotlinx.coroutines.awaitCancellation()
                delay(if (ready) 1500L else 500L)
            }
        } finally {
            current.value = Status.IDLE
            runCatching { frames?.unsubscribe(provider) }
            if (started) runCatching { provider.stop() }
        }
    }
}
