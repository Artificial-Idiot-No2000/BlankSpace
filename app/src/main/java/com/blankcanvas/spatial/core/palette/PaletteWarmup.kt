package com.blankcanvas.spatial.core.palette

import android.app.ActivityManager
import android.content.Context

/** Optional prewarm only. A direct request must still work with the normal
 * on-demand path. Leave room for the upload, its native copy and active ink. */
internal object PaletteWarmup {
    private const val MIB = 1024L * 1024L
    private const val ATLAS = (PaletteAtlas.WIDTH * 3 / 2) * (PaletteAtlas.HEIGHT * 3 / 2) * 4L

    fun room(low: Boolean, available: Long, threshold: Long, heapFree: Long): Boolean =
        !low && available - threshold >= 4 * ATLAS + 64 * MIB && heapFree >= 2 * ATLAS + 16 * MIB

    fun allowed(context: Context?): Boolean {
        val service = context?.getSystemService(ActivityManager::class.java) ?: return false
        val memory = ActivityManager.MemoryInfo()
        service.getMemoryInfo(memory)
        val vm = Runtime.getRuntime()
        return room(memory.lowMemory, memory.availMem, memory.threshold,
            vm.maxMemory() - (vm.totalMemory() - vm.freeMemory()))
    }
}
