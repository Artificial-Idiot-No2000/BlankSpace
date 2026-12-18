package com.blankcanvas.spatial.core.scan

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/** Shared by Android arm64 and the desktop replay. CPU only, one model at a time,
 * no spinning worker pool between inferences. Input buffers are reused then scrubbed. */
internal class CfastStereo(model:ByteBuffer,threads:Int=3):StereoEstimator {
    private val channels=StereoPair.WIDTH*StereoPair.HEIGHT
    private val shape=longArrayOf(1,3,StereoPair.HEIGHT.toLong(),StereoPair.WIDTH.toLong())
    private val mean=floatArrayOf(.485f,.456f,.406f)
    private val sigma=floatArrayOf(.229f,.224f,.225f)
    private val env=OrtEnvironment.getEnvironment()
    private val a=buffer()
    private val b=buffer()
    private val session=OrtSession.SessionOptions().use { options ->
        options.setIntraOpNumThreads(threads.coerceIn(1,5))
        options.setInterOpNumThreads(1)
        options.setMemoryPatternOptimization(false)
        options.setCPUArenaAllocator(false)
        options.addConfigEntry("session.intra_op.allow_spinning","0")
        env.createSession(model,options)
    }

    private fun buffer()=ByteBuffer.allocateDirect(StereoPair.BYTES*4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private fun input(bytes:ByteArray,dst:FloatBuffer):OnnxTensor {
        dst.clear()
        for(c in 0..2) {
            val m=mean[c];val scale=sigma[c]
            var i=c
            while(i<bytes.size) {
                dst.put(((bytes[i].toInt() and 255)/255f-m)/scale)
                i+=3
            }
        }
        dst.flip()
        return OnnxTensor.createTensor(env,dst,shape)
    }
    override fun estimate(pair:StereoPair):FloatArray {
        check(!pair.released)
        input(pair.left,a).use { left ->
            input(pair.right,b).use { right ->
                session.run(mapOf("left_image" to left,"right_image" to right)).use { prediction ->
                    val z=(prediction[0] as OnnxTensor).floatBuffer
                    check(z.remaining()==channels)
                    return FloatArray(channels).also { z.get(it) }
                }
            }
        }
    }
    override fun close() {
        try { session.close() }
        finally {
            for(buf in listOf(a,b)) {
                buf.clear()
                while(buf.hasRemaining()) buf.put(0f)
            }
        }
    }
}
