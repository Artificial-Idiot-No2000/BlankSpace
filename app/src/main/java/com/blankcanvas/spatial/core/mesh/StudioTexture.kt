package com.blankcanvas.spatial.core.mesh

import android.graphics.Bitmap
import android.util.Log
import com.pico.spatial.core.ecs.resource.TextureCreateOption
import com.pico.spatial.core.ecs.resource.TextureMipmapMode
import com.pico.spatial.core.ecs.resource.TextureResource
import kotlinx.coroutines.*

/**
 * Bitmap conversion in the PICO service can take longer than a frame, even when the artwork
 * was drawn off thread. Serialize these transfers. The scene thread retains ownership of
 * material binding, scene mutations and disposal, including a cancellation during transfer.
 */
internal object StudioTexture {
    @OptIn(ExperimentalCoroutinesApi::class)
    private val queue=Dispatchers.IO.limitedParallelism(1)
    @Volatile private var onWorker=true

    suspend fun create(bitmap:Bitmap, tag:String, mipmap:Boolean=false):TextureResource {
        var texture:TextureResource?=null
        val started=System.nanoTime()
        val options=TextureCreateOption().apply {
            mipmapMode=if(mipmap) TextureMipmapMode.GENERATE_ALL else TextureMipmapMode.NONE
        }
        fun upload(){ texture=TextureResource.create(bitmap,options) }
        try {
            if(onWorker) {
                try { withContext(queue) { upload() } }
                catch(cancelled:CancellationException) { throw cancelled }
                catch(e:Exception) {
                    currentCoroutineContext().ensureActive()
                    Log.w("StudioTexture","Worker transfer unavailable for $tag",e)
                    upload()
                    onWorker=false
                }
            } else upload()
            val finished=System.nanoTime()
            val res=checkNotNull(texture)
            res.toGlobal()
            Log.i("BlankCanvasPerf","transfer $tag worker=$onWorker bytes=${bitmap.byteCount} durationUs=${(finished-started)/1000} retainUs=${(System.nanoTime()-finished)/1000}")
            texture=null
            return res
        } finally {
            texture?.let { runCatching { it.close() } }
        }
    }
}
