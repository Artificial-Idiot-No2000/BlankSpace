package com.blankcanvas.spatial

import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.scan.*
import kotlinx.coroutines.*
import kotlin.math.*

/** Runs in the signed trial process after the owner has granted camera access.
 * No raw pixels, transforms or free-form exception messages are recorded. */
class SensorProbe:Instrumentation() {
    override fun onCreate(arguments:Bundle?) { super.onCreate(arguments);start() }
    private fun note(line:String) = sendStatus(0,Bundle().apply { putString("sensor",line) })
    private fun failure(e:Throwable):String =
        generateSequence(e) { it.cause }.take(3).joinToString("/") { t ->
            t.javaClass.simpleName+"@"+t.stackTrace.take(4).joinToString(",") { it.className.substringAfterLast('.')+"."+it.methodName+"#"+it.lineNumber }
        }
    private fun now()=SystemClock.elapsedRealtime()
    // Aggregate-only diagnostics independent of the production acceptance tests.
    private fun diagnose(depth:FloatArray,pair:StereoPair,d:FloatArray) {
        val k=pair.camera
        val w=StereoPair.WIDTH
        val ds=d.filter { it.isFinite() }.sorted()
        if(ds.isEmpty()) return
        note("cx=${k.cx} cy=${k.cy} positive=${ds.count { it>.8f }} finite=${ds.size} d10=${ds[ds.size/10]} d50=${ds[ds.size/2]} d90=${ds[ds.size*9/10]}")
        // Estimate shift direction from the rectified images. No image bytes leave this process.
        val shifts=(-65..65).map { shift ->
            var cost=0L
            for(y in 12..275 step 3) for(x in 72..311 step 2) {
                val i=3*(y*w+x)+1
                cost+=abs((pair.left[i].toInt() and 255)-(pair.right[i-shift*3].toInt() and 255))
            }
            shift to cost
        }
        val winner=shifts.minBy { it.second }
        note("bestShift=${winner.first} residualPct=${100*winner.second/max(1L,shifts[65].second)}")
        for(lens in listOf(DepthLens(),DepthLens(radial=true),DepthLens(invertY=true))) {
            val values=ArrayList<Pair<Float,Float>>()
            for(y in 6..121) for(x in 8..151) {
                val p=y*160+x
                val t=depth[p]
                if(t !in .35f..3.2f) continue
                val z=lens.axial(x.toFloat(),y.toFloat(),t)
                val u=(k.fx*lens.dx(x.toFloat())+k.cx).roundToInt()
                val v=(-k.fy*lens.dy(y.toFloat())+k.cy).roundToInt()
                if(u !in 4..379 || v !in 4..283) continue
                val a=d[v*w+u]
                if(a in .8f..130f && u-a>=2) values.add(z to a)
            }
            if(values.size<27){note("insufficient=${values.size}");continue}
            val mid=values.size/2
            val slope=values.map { it.first*it.second }.sorted()[mid]
            val residuals=values.map { abs(slope/it.second-it.first) }.sorted()
            note("radial=${lens.radial} inverted=${lens.invertY} support=${values.size} near2400=${values.count { it.first<2.4f }} z50mm=${(1000*values.map { it.first }.sorted()[mid]).toInt()} effectiveBaselineMm=${1000*slope/k.fx} absMedianMm=${(1000*residuals[mid]).toInt()} absP70mm=${(1000*residuals[values.size*7/10]).toInt()}")
        }
    }
    override fun onStart() {
        var success=false
        try {
            val app=targetContext
            check(StereoService.permitted(app))
            app.startActivity(Intent(Intent.ACTION_MAIN).apply {
                setClassName(app.packageName,"com.blankcanvas.spatial.platform.LaunchActivity")
                addCategory(Intent.CATEGORY_LAUNCHER)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
            runBlocking {
                delay(3200)
                withTimeout(105000) {
                    withTimeout(6000) { PicoDepth.read(app) }
                    delay(400)
                    var usable=0
                    for(i in 1..4) {
                        val depth=withTimeout(4000) { PicoDepth.read(app) }
                        val near=(42..85 step 2).sumOf { y -> (51..108 step 2).count { x ->
                            depth[y*160+x] in .35f..1.85f
                        } }
                        note("try=$i usableDepth="+depth.count(DepthFrame::usable)+" near=$near need=55")
                        val start=now()
                        val pair=try { withTimeoutOrNull(4000) { PicoStereoInput.read(app) } }
                            catch(e:Exception) { note("readFailure="+failure(e)); null }
                        if(pair==null) {
                            note("readMs="+(now()-start)+" pair=0")
                            delay(450)
                            continue
                        }
                        try {
                            val ms=now()-start
                            note("readMs=$ms pair=1 width=384 height=288 fx="+pair.camera.fx+" fy="+pair.camera.fy)
                            if(ms<=160 && ++usable>=2 || i==4) {
                                // align() operates on this frame's local pixel grid only.
                                // No device motion, world pose or multi-view fit is inferred here.
                                val local=DepthPose(start,Vec3f(0f,0f,0f),Vec3f(0f,0f,-1f),Vec3f(0f,1f,0f))
                                val t=now()
                                val backend=StereoBackend.open(app)
                                if(backend==null) { note("backend=0");break }
                                backend.use {
                                    val t0=now()
                                    val d=backend.estimate(pair)
                                    val t1=now()
                                    val layer=try {
                                        val frame=DepthFrame(local,depth)
                                        val accepted=StereoGeometry.diagnose(frame,DepthLens(),pair.camera,d) { note(it) }
                                        val dt=now()-t1
                                        // Previously selected by a real 90-view sweep. This comparison
                                        // is diagnostic only. Never choose a projection by best score.
                                        val other=StereoGeometry.diagnose(frame,DepthLens(57f,57f),pair.camera,d) { note(it) }
                                        note("comparison fx=57 fy=57 sites="+(other?.samples ?: 0)+
                                            " checkMm="+(other?.checkMm ?: -1)+" baselineMm="+(other?.baselineMm ?: -1))
                                        diagnose(depth,pair,d)
                                        note("alignOnlyMs=$dt")
                                        accepted
                                    }
                                              finally { d.fill(0f) }
                                    note("initMs="+(t0-t)+" inferenceMs="+(t1-t0)+" analysisMs="+(now()-t1)+
                                         " sites="+(layer?.samples ?: 0)+" checkMm="+(layer?.checkMm ?: -1)+
                                         " baselineMm="+(layer?.baselineMm ?: -1))
                                    success=layer!=null
                                }
                                break
                            }
                        } finally { pair.erase(); depth.fill(0f) }
                        delay(450)
                    }
                }
            }
        } catch(e:Throwable) { note("failure="+failure(e)) }
        finally { finish(if(success) -1 else 0,Bundle().apply { putBoolean("aligned",success) }) }
    }
}
