package com.blankcanvas.spatial.core.paint

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A single flight, with no backlog of intermediate frames. The page stays owned by the
 * scene, but its packed stream is frozen until the transfer returns. New edits accumulate
 * in the canvas's dirty ranges. Only the blocking SDK write runs off the scene thread.
 */
internal class InkTransfer(
    private val scene: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val writer: CoroutineDispatcher = Dispatchers.IO,
) {
    private var pending: Any? = null
    val busy: Boolean get() = pending != null
    fun owns(page: Any) = pending === page
    var enabled = true
        private set

    fun submit(page: Any, write: () -> Boolean, done: (Result<Boolean>, Long) -> Unit) {
        check(enabled && !busy)
        pending = page
        scene.launch {
            var elapsedUs = 0L
            val result = try {
                withContext(writer) {
                    val start = System.nanoTime()
                    try {
                        Result.success(write())
                    } finally {
                        elapsedUs = (System.nanoTime() - start) / 1000L
                    }
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
            pending = null
            if (result.getOrNull() != true) enabled = false
            done(result, elapsedUs)
        }
    }
}
