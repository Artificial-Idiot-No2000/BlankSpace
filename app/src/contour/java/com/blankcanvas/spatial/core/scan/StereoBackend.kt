package com.blankcanvas.spatial.core.scan

import android.app.ActivityManager
import android.content.Context
import android.os.ParcelFileDescriptor
import java.nio.channels.FileChannel

internal object StereoBackend {
    const val available=true
    fun open(context:Context):StereoEstimator? {
        val manager=context.getSystemService(ActivityManager::class.java) ?: return null
        val info=ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        if(info.lowMemory || info.availMem-info.threshold < 650L*1024*1024) return null
        val model=context.assets.openFd("fast.onnx").use { asset ->
            // Use an ordinary file channel with APK-relative offsets. Each
            // owner closes its own descriptor on all Android versions.
            ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(asset.fileDescriptor)).use { stream ->
                stream.channel.map(FileChannel.MapMode.READ_ONLY,asset.startOffset,asset.declaredLength)
            }
        }
        return CfastStereo(model)
    }
}
