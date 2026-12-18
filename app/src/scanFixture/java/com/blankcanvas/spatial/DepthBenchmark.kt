package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.VertexPaintEngine
import com.blankcanvas.spatial.core.scan.*
import kotlin.math.*

/** Known analytic ray intersections. No recorded depth maps or camera data.
 * The unlabelled vertical cylinder sits in front of three structural planes.
 * A separate slotted panel exposes the wall through a real opening. */
internal object DepthBenchmark {
    private const val R=.225f
    private const val Z=1.89f

    fun frames(cylinder:Boolean,count:Int=7,front:Float=if(cylinder) Z-R else MeasuredRoom.RANGE,
               missing:Float=.018f,noise:Float=.004f,seed:Long=524):List<DepthFrame> {
        val center=front+R
        val room=MeasuredRoom.views(count,half=-1f)
        val lens=MeasuredRoom.lens
        val rng=java.util.Random(seed)
        return room.map { frame ->
            val eye=frame.pose.eye
            val pixels=frame.pixels
            for(i in pixels.indices) {
                val ray=lens.point(frame.pose,(i%DepthFrame.W).toFloat(),(i/DepthFrame.W).toFloat(),1f)-eye
                if(cylinder) {
                    val a=ray.x*ray.x+ray.z*ray.z
                    val b=ray.x*eye.x+ray.z*(eye.z+center)
                    val c=eye.x*eye.x+(eye.z+center)*(eye.z+center)-R*R
                    val discriminant=b*b-a*c
                    if(discriminant>=0f) {
                        val t=(-b-sqrt(discriminant))/a
                        if(t>0f && abs(eye.y+ray.y*t)<.32f) pixels[i]=min(pixels[i],t)
                    }
                } else {
                    val t=(-front-eye.z)/ray.z
                    val p=eye+ray*t
                    if(t>0f && abs(p.x)<.39f && abs(p.y)<.31f &&
                        (abs(p.x-.155f)>.072f || abs(p.y)>.194f)) pixels[i]=min(pixels[i],t)
                }
                pixels[i]=if(rng.nextFloat()<missing) 0f else pixels[i]+(rng.nextFloat()*2f-1f)*noise
            }
            frame
        }
    }

    data class Metrics(val hits:Int,val tested:Int,val p95Mm:Float,val blocked:Int,val opening:Int) {
        fun pass()=tested>0 && hits*100>=tested*96 && p95Mm<14f && blocked==0
    }

    fun measure(patch:SpatialMeshChunkData,cylinder:Boolean,
                front:Float=if(cylinder) Z-R else MeasuredRoom.RANGE):Metrics {
        val engine=VertexPaintEngine()
        engine.upsertChunk(MeasuredRoom.native.first())
        engine.upsertChunk(patch)
        val errors=ArrayList<Float>()
        var total=0;var blocked=0;var opening=0
        for(y in -5..5) for(x in -8..8) {
            val px=x*(if(cylinder) .021f else .042f)
            val py=y*.046f
            val p=Vec3f(px,py,if(cylinder) -(front+R)+sqrt(R*R-px*px) else -front)
            val hit=engine.raycast(Vec3f.ZERO,p.normalized())
            if(!cylinder) {
                if(abs(px-.155f)<.041f && abs(py)<.162f) {
                    opening++
                    if(hit?.chunkId!=MeasuredRoom.native.first().id) blocked++
                    continue
                }
                if(abs(px-.155f)<.105f && abs(py)<.221f) continue
            }
            total++
            if(hit!=null && hit.chunkId==patch.id) errors.add((hit.position-p).length()*1000f)
        }
        errors.sort()
        return Metrics(errors.size,total,errors.getOrNull(errors.size*95/100) ?: Float.MAX_VALUE,blocked,opening)
    }
}
