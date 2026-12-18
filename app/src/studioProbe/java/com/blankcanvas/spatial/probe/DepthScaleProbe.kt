package com.blankcanvas.spatial.probe

import android.content.Context
import android.os.SystemClock
import com.pico.spatial.ml.readback.readbackContentSuspend
import com.pico.spatial.ml.securemr.*
import java.nio.ByteOrder
import kotlin.math.*
import kotlinx.coroutines.*

/** A local instrument only. Compare different output shapes within a single
 * pipeline submission. A provider can still advance between two operators.
 * Never serialize a tensor or assume that output size implies sensor detail.
 */
internal object DepthScaleProbe {
    private const val W=160
    private const val H=128

    private class Readout(s:SpatialMLSession,pipe:Pipeline,val scale:Int) {
        private val shape=Tensor.MultiDimensionalInitInfo(
            Tensor.DataType.FLOAT32,intArrayOf(H*scale,W*scale))
        val global=s.newGlobalTensor(shape)
        val target=pipe.newPlaceholder(shape)
        init { pipe.getDepthMap(target) }
        suspend fun read()=global.readbackContentSuspend().use { content ->
            val buffer=content.buffer.duplicate().order(ByteOrder.nativeOrder())
            buffer.rewind()
            FloatArray(W*H*scale*scale).also { buffer.asFloatBuffer().get(it) }
        }
    }

    fun run(app:Context,foreground:()->Boolean,note:(String)->Unit):Boolean = runBlocking(Dispatchers.IO) {
        check(android.os.Build.VERSION.SDK_INT>=27) { "SpatialML is unavailable before API 27" }
        val service=SpatialMLInstance.create(app.applicationContext)
        withTimeout(7500) { while(!service.ready) delay(40) }
        val session=checkNotNull(service.createSession(
            SpatialMLSession.InitInfo(W*2,H*2,0,0,0,SpatialMLSession.ContainerType.DISABLED)))
        val pipe=session.newPipeline()
        val small=Readout(session,pipe,1);val large=Readout(session,pipe,2)
        val bind=mapOf(small.target to small.global,large.target to large.global)
        val until=SystemClock.elapsedRealtime()+65000
        var reads=0
        var unique=0
        val hashes=HashSet<Int>()
        while (reads<30 && unique<7 && SystemClock.elapsedRealtime()<until) {
            if (!foreground()) { delay(40);continue }
            val start=SystemClock.elapsedRealtime()
            pipe.submit(bind,null,null)
            val low=withTimeout(5000) { small.read() }
            val high=withTimeout(5000) { large.read() }
            val ms=SystemClock.elapsedRealtime()-start
            if (hashes.add(high.contentHashCode()) && high.count { it in .3f..5.5f }>W*H &&
                low.count { it in .3f..5.5f }>W*H/4) {
                unique++
                note("scale n=$unique readMs=$ms "+compare(low,high))
            }
            reads++
            low.fill(0f);high.fill(0f)
            delay(142)
        }
        note("scale reads=$reads changes=$unique")
        unique>=2
    }

    private fun compare(low:FloatArray,high:FloatArray):String {
        var sites=0;var identical=0;var near=0;var linear=0;var same4=0;var sign=0
        val diffs=FloatArray(high.size)
        val rough=FloatArray(high.size)
        for(y in 2 until H*2-2) for(x in 2 until W*2-2) {
            val i=y*2*W+x
            val d=high[i]
            val k=(y/2)*W+x/2
            if (d !in .3f..5.5f || low[k] !in .3f..5.5f) continue
            val a=k+(if(x%2==0) -1 else 1)
            val b=if(y%2==0) -W else W
            val u=low[a];val v=low[k+b];val w=low[a+b]
            if (u !in .3f..5.5f || v !in .3f..5.5f || w !in .3f..5.5f) continue
            val predicted=(9f*low[k]+3f*u+3f*v+w)/16f
            val error=abs(predicted-d)
            val e=abs(low[k]-d)
            if(e<.00001f) identical++
            if(e<.0005f) near++
            if(error<.00001f) linear++
            if(x%2==0 && y%2==0 && d==high[i+1] && d==high[i+2*W] && d==high[i+2*W+1]) same4++
            val l=high[i-1]-d;val r=high[i+1]-d
            if(l*r>0f && min(abs(l),abs(r))>.0015f) sign++
            diffs[sites]=min(e,error)*1000f
            rough[sites]=abs(l+r)*1000f
            sites++
        }
        if(sites==0) return "sites=0"
        diffs.sort(0,sites);rough.sort(0,sites)
        return "sites=$sites equal=$identical nearestHalfMm=$near linear=$linear flat2x2=$same4 " +
            "turns=$sign medianMm=${diffs[sites/2]} p90Mm=${diffs[sites*9/10]} curveMm=${rough[sites/2]}"
    }
}
