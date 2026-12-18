package com.blankcanvas.spatial.core.scan

import android.content.Context
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Bounded offline processing. No GPU tensors or RGB buffers enter the paint engine. */
internal object StereoSolve {
    private val lock=Mutex()
    fun erase(frames:List<DepthFrame>) { for(f in frames) f.rgb?.erase() }

    suspend fun prepare(context:Context?,frames:List<DepthFrame>,lens:DepthLens,item:Boolean,begin:Long,
                        skip:()->Boolean,feedback:(String?)->Unit={},progress:(Int)->Unit):List<DepthFrame> {
        val indices=frames.indices.filter { frames[it].rgb?.released==false }
        if(indices.isEmpty()) return frames
        val out=frames.map { it.copy(rgb=null) }.toMutableList()
        try {
            if(context==null || !StereoService.permitted(context) || !StereoBackend.available) return out
            lock.withLock {
                if(skip()) return out
                feedback("正在加载 AI · 共 ${indices.size} 对双目")
                val model=StereoBackend.open(context) ?: return out
                model.use {
                    var previous=0L
                    // Spread the first few attempts over the whole recording in
                    // case inference is slower on this headset than on the host.
                    val pool=indices.toMutableList()
                    val seen=ArrayList<DepthPose>()
                    var count=0
                    var accepted=0
                    while(pool.isNotEmpty()) {
                        currentCoroutineContext().ensureActive()
                        val now=SystemClock.elapsedRealtime()
                        if(skip() || now-begin+previous*13/10L>120000L || !StereoService.permitted(context)) break
                        val index=if(seen.isEmpty()) pool.first() else pool.maxByOrNull { j ->
                            val p=frames[j].pose
                            seen.minOf { q -> p.eye.distanceSquaredTo(q.eye)+
                                (1f-q.forward.dot(p.forward))*(if(item) .05f else .5f) }
                        }!!
                        pool.remove(index)
                        val frame=frames[index]
                        seen.add(frame.pose)
                        val pair=frame.rgb ?: continue
                        if(pair.released) continue
                        feedback("AI 双目 ${count+1}/${indices.size} · 已校准 $accepted 对")
                        val disparity=model.estimate(pair)
                        val layer=try {
                            StereoGeometry.align(frame,lens,pair.camera,disparity)
                        } finally { disparity.fill(0f);pair.erase() }
                        if(layer!=null) {
                            out[index]=out[index].copy(layer=layer)
                            accepted++
                        }
                        previous=SystemClock.elapsedRealtime()-now
                        count++
                        Log.i("StudioHealth","stereoAI attempt=$count sites=${layer?.samples ?: 0} " +
                            "checkMm=${layer?.checkMm ?: -1} elapsedMs=$previous")
                        progress(count*100/indices.size)
                    }
                }
            }
        } catch(e:CancellationException) {
            throw e
        } catch(e:Exception) {
            Log.i("StudioHealth","stereoFallback=${e.javaClass.simpleName}")
        } catch(_:LinkageError) {
            Log.i("StudioHealth","stereoFallback=runtime")
        } finally {
            erase(frames)
            feedback(null)
        }
        return out
    }
}
