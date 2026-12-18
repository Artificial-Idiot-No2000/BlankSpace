package com.blankcanvas.spatial.core.scan

import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import com.pico.spatial.ml.readback.readbackContentSuspend
import com.pico.spatial.ml.securemr.*
import java.nio.ByteOrder
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** This is a separate, explicitly authorized readback session. On failure we
 * never change service flags or request broader privileges. No disk or network. */
internal object PicoStereoInput {
    suspend fun read(context:Context):StereoPair? {
        if(Build.VERSION.SDK_INT<27 || !StereoService.permitted(context)) return null
        return RectifiedPair.read(context)
    }
}

@RequiresApi(27)
private object RectifiedPair {
    private const val W=640
    private const val H=480
    private const val L=(W-StereoPair.WIDTH)/2
    private const val T=(H-StereoPair.HEIGHT)/2
    private val serial=Mutex()
    private var owner:SpatialMLInstance?=null
    private var reader:Reader?=null

    private class Reader(session:SpatialMLSession) {
        private val pipeline=session.newPipeline()
        private val img=Tensor.MultiDimensionalInitInfo(Tensor.DataType.Image.R8G8B8_U,intArrayOf(H,W))
        private val mat=Tensor.MultiDimensionalInitInfo(Tensor.DataType.FLOAT32,intArrayOf(3,3))
        private val l=session.newGlobalTensor(img)
        private val r=session.newGlobalTensor(img)
        private val k=session.newGlobalTensor(mat)
        private val left=pipeline.newPlaceholder(img)
        private val right=pipeline.newPlaceholder(img)
        private val intr=pipeline.newPlaceholder(mat)
        private val bindings=mapOf(left to l,right to r,intr to k)
        init {
            val stamp=pipeline.newLocalTensor(Tensor.TimeStampInitInfo())
            pipeline.rectifiedVSTAccess(right,left,stamp,intr)
        }
        private suspend fun crop(src:GlobalTensor,dst:ByteArray) {
            src.readbackContentSuspend().use { content ->
                val buffer=content.buffer.duplicate()
                buffer.rewind()
                require(buffer.remaining()==W*H*3)
                for(y in 0 until StereoPair.HEIGHT) {
                    buffer.position(((T+y)*W+L)*3)
                    buffer.get(dst,y*StereoPair.WIDTH*3,StereoPair.WIDTH*3)
                }
            }
        }
        suspend fun sample():StereoPair? {
            pipeline.submit(bindings,null,null)
            val m=k.readbackContentSuspend().use { content ->
                val bytes=content.buffer.duplicate().order(ByteOrder.nativeOrder())
                bytes.rewind()
                require(bytes.remaining()==9*4)
                FloatArray(9).also { bytes.asFloatBuffer().get(it) }
            }
            require(m.all { it.isFinite() } && kotlin.math.abs(m[8]-1f)<.01f &&
                kotlin.math.abs(m[1])+kotlin.math.abs(m[3])<.05f)
            val camera=StereoCamera(m[0],m[4],m[2]-L,m[5]-T)
            val a=ByteArray(StereoPair.BYTES)
            val b=ByteArray(StereoPair.BYTES)
            var ok=false
            try {
                crop(l,a);crop(r,b)
                if(a.contentEquals(b)) return null
                return StereoPair(a,b,camera).also { ok=true }
            } finally { if(!ok) { a.fill(0);b.fill(0) } }
        }
    }
    suspend fun read(context:Context)=serial.withLock {
        val current=reader ?: run {
            val sdk=owner ?: SpatialMLInstance.create(context.applicationContext).also { owner=it }
            while(!sdk.ready) delay(30)
            Reader(checkNotNull(sdk.createSession(SpatialMLSession.InitInfo(
                W,H,0,0,0,SpatialMLSession.ContainerType.DISABLED)))).also { reader=it }
        }
        check(StereoService.permitted(context))
        // On Space Pro the first submission can return identical eyes.
        // Reject and scrub it, then allow one fresh submission. The caller
        // still enforces the original motion and total read-time limits.
        current.sample() ?: run {
            delay(32)
            check(StereoService.permitted(context))
            current.sample()
        }
    }
}
