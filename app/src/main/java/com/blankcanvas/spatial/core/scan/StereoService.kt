package com.blankcanvas.spatial.core.scan

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SharedMemory
import androidx.annotation.RequiresApi
import com.pico.spatial.ml.readback.readbackContentSuspend
import com.pico.spatial.ml.securemr.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.nio.ByteOrder

/** Optional, distinct session. The camera operator must never change readback
 * permission requirements on the ordinary depth-only session. */
internal object StereoService {
    fun permitted(context:Context)=Build.VERSION.SDK_INT>=27 &&
        context.checkSelfPermission(android.Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED &&
        context.checkSelfPermission("com.picovr.permission.SPATIAL_DATA")==PackageManager.PERMISSION_GRANTED

    suspend fun read(context:Context):StereoPoints? {
        if(Build.VERSION.SDK_INT<27 || !permitted(context)) return null
        return StereoSession.read(context)
    }
}

@RequiresApi(27)
private object StereoSession {
    private val serial=Mutex()
    private var instance:SpatialMLInstance?=null
    private var current:Graph?=null
    private class Graph(session:SpatialMLSession) {
        private val pipe=session.newPipeline()
        private val camera=Tensor.MultiDimensionalInitInfo(Tensor.DataType.FLOAT32,intArrayOf(3,3))
        private val points=Tensor.MultiDimensionalInitInfo(Tensor.DataType.FLOAT32,intArrayOf(StereoPoints.COUNT,3))
        private val output=pipe.newPlaceholder(points)
        private val projection=pipe.newPlaceholder(camera)
        private val k=session.newGlobalTensor(camera)
        private val xyz=session.newGlobalTensor(points)
        private val binding=mapOf(output to xyz,projection to k)
        init {
            val image=Tensor.MultiDimensionalInitInfo(Tensor.DataType.Image.R8G8B8_U,
                intArrayOf(StereoPoints.HEIGHT,StereoPoints.WIDTH))
            val right=pipe.newLocalTensor(image)
            val left=pipe.newLocalTensor(image)
            val exposure=pipe.newLocalTensor(Tensor.TimeStampInitInfo())
            val matrix=pipe.newLocalTensor(camera)
            val uv=pipe.newLocalTensor(Tensor.Point2ArrayInitInfo(Tensor.DataType.INT32,StereoPoints.COUNT))
            val sites=StereoPoints.sites()
            SharedMemory.create("stereo-sites",sites.size*4).use { memory ->
                val bytes=memory.mapReadWrite()
                try { bytes.order(ByteOrder.nativeOrder()).asIntBuffer().put(IntArray(sites.size) { sites[it].toInt() }) }
                finally { SharedMemory.unmap(bytes) }
                uv.tensorResource=memory
            }
            // The timestamp and the images remain local to this graph. No image
            // placeholders, bitmap, persistent cache or pass-through recording.
            pipe.rectifiedVSTAccess(right,left,exposure,matrix)
            pipe.uvTo3DInCameraSpace(uv,exposure,matrix,left,right,output)
            pipe.copy(matrix,projection)
        }
        private suspend fun floats(source:GlobalTensor,n:Int)=source.readbackContentSuspend().use {
            val data=it.buffer.duplicate().order(ByteOrder.nativeOrder())
            data.rewind()
            require(data.remaining()>=n*4)
            FloatArray(n).also { dst -> data.asFloatBuffer().get(dst) }
        }
        suspend fun sample():StereoPoints? {
            pipe.submit(binding,null,null)
            val cloud=floats(xyz,StereoPoints.COUNT*3)
            return try { StereoPoints.decode(floats(k,9),cloud) }
            finally { cloud.fill(0f) }
        }
    }

    suspend fun read(context:Context):StereoPoints?=serial.withLock {
        val graph=current ?: run {
            val sdk=instance ?: SpatialMLInstance.create(context.applicationContext).also { instance=it }
            while(!sdk.ready) delay(45)
            Graph(checkNotNull(sdk.createSession(SpatialMLSession.InitInfo(
                StereoPoints.WIDTH,StereoPoints.HEIGHT,0,0,0,SpatialMLSession.ContainerType.DISABLED))))
                .also { current=it }
        }
        graph.sample()
    }
}
