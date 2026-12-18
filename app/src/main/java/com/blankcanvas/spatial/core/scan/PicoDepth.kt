package com.blankcanvas.spatial.core.scan

import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import android.content.pm.PackageManager
import com.pico.spatial.ml.readback.readbackContentSuspend
import com.pico.spatial.ml.securemr.*
import java.nio.ByteOrder
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

/**
 * Only the SpatialML depth operator. No VST images, camera access, storage or network.
 * Keep a single service graph per process. A synchronous caller must never run on the
 * render thread. The service has no timestamp output for depth, so the submission
 * interval is a bound on the request, NOT a capture timestamp.
 */
internal object PicoDepth {
    suspend fun read(context:Context):FloatArray {
        if (Build.VERSION.SDK_INT<27) throw UnsupportedOperationException("SpatialML requires API 27")
        return DepthService.read(context)
    }
}

// Keep the SpatialML types out of the entry class on older systems.
@RequiresApi(27)
private object DepthService {
    private const val WIDTH=DepthFrame.W
    private const val HEIGHT=DepthFrame.H
    private val serial = Mutex()
    private var instance: SpatialMLInstance? = null
    private var graph: Graph? = null

    private class Graph(session: SpatialMLSession) {
        private val shape = Tensor.MultiDimensionalInitInfo(
            Tensor.DataType.FLOAT32, intArrayOf(HEIGHT, WIDTH)
        )
        private val result = session.newGlobalTensor(shape)
        private val pipeline = session.newPipeline()
        private val destination = pipeline.newPlaceholder(shape)
        private val binding = mapOf(destination to result)
        init {
            pipeline.getDepthMap(destination)
        }
        suspend fun snapshot(): FloatArray {
            pipeline.submit(binding, null, null)
            return result.readbackContentSuspend().use { content ->
                val data = content.buffer.duplicate().order(ByteOrder.nativeOrder())
                data.rewind()
                require(data.remaining() >= WIDTH * HEIGHT * 4)
                FloatArray(WIDTH * HEIGHT).also { data.asFloatBuffer().get(it) }
            }
        }
    }

    private suspend fun acquire(context: Context): Graph {
        graph?.let { return it }
        val service = instance ?: SpatialMLInstance.create(context.applicationContext).also { instance = it }
        withTimeout(5000) { while (!service.ready) delay(50) }
        val session = checkNotNull(service.createSession(
            SpatialMLSession.InitInfo(WIDTH, HEIGHT, 0, 0, 0, SpatialMLSession.ContainerType.DISABLED)
        ))
        return Graph(session).also { graph = it }
    }

    suspend fun read(context: Context): FloatArray = serial.withLock {
        check(context.checkSelfPermission("com.picovr.permission.SPATIAL_DATA") == PackageManager.PERMISSION_GRANTED)
        try {
            acquire(context).snapshot()
        } catch (ex: Exception) {
            if (ex !is kotlinx.coroutines.CancellationException) graph = null
            throw ex
        }
    }
}
