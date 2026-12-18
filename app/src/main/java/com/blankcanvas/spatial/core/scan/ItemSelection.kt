package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.Vec3f
import kotlin.math.*

/** Intent is a short sweep, not a world-space sphere around the very first
 * hit. Rank already measured connected components by repeated proximity to
 * the optical axes. Never introduce cells, bridges or a second height layer. */
internal class ItemSelection(private val origin:Vec3f,private val side:Int,private val step:Float,
                             private val views:List<DepthPose>) {
    private class Candidate(val cells:IntArray,val near:Float,val sustained:Float,val median:Float,
                            val span:Int,val width:Int,val peak:Float,val strong:Int)
    private val candidates=ArrayList<Candidate>()

    private fun miss(pose:DepthPose,x:Float,y:Float,z:Float):Float {
        val dx=origin.x+x-pose.eye.x;val dy=origin.y+y-pose.eye.y;val dz=origin.z+z-pose.eye.z
        val sx=pose.right.x*dx+pose.right.y*dy+pose.right.z*dz
        val sy=pose.up.x*dx+pose.up.y*dy+pose.up.z*dz
        return sx*sx+sy*sy
    }

    /** A small object can touch a large keyboard through a thin bridge.
     * Try at most three separated points along the observed sweep when
     * the window centre has no isolated peak. A pivot is never a vote. */
    fun pivots(cells:IntArray,h:FloatArray,a:Float,b:Float,c:Float):List<Int> {
        val ids=IntArray(views.size) { -1 }
        val best=FloatArray(views.size) { .14f*.14f }
        for(i in cells) {
            if(h[i]<.016f) continue
            val u=i%side-side/2;val v=i/side-side/2
            if(abs(u)>=side/2-4 || abs(v)>=side/2-4) continue
            val x=u*step;val z=v*step;val y=c+a*x+b*z+h[i]
            for(j in views.indices) {
                val d=miss(views[j],x,y,z)
                if(d<best[j]) { best[j]=d;ids[j]=i }
            }
        }
        val found=ArrayList<Int>()
        for(j in views.indices.sortedBy { best[it] }) {
            val i=ids[j]
            if(i<0) continue
            if(found.none {
                val dx=i%side-it%side;val dz=i/side-it/side
                dx*dx+dz*dz<14*14
            }) found.add(i)
            if(found.size==3) break
        }
        return found
    }

    fun offer(cells:IntArray,h:FloatArray,a:Float,b:Float,c:Float) {
        val misses=FloatArray(views.size) { Float.MAX_VALUE }
        var left=side;var right=0;var front=side;var back=0;var high=0;var peak=0f
        for(i in cells) {
            val u=i%side;val v=i/side
            left=min(left,u);right=max(right,u);front=min(front,v);back=max(back,v)
            peak=max(peak,h[i])
            if(h[i]>=.015f) high++
            // Low fringes near the desk do not indicate intent.
            if(h[i]<.012f) continue
            val x=(u-side/2)*step;val z=(v-side/2)*step
            val y=c+a*x+b*z+h[i]
            for(j in views.indices) {
                misses[j]=min(misses[j],miss(views[j],x,y,z))
            }
        }
        misses.sort()
        val u=right-left+1;val v=back-front+1
        candidates.add(Candidate(cells,sqrt(misses[0]),sqrt(misses[2]),sqrt(misses[views.size/2]),
            max(u,v),min(u,v),peak,high))
    }

    fun choose(report:(String)->Unit):List<IntArray> {
        val accepted=ArrayList<IntArray>()
        val reserve=ArrayList<IntArray>()
        val ranked=candidates.sortedBy { it.sustained+it.near }
        val steady=views.count { (origin-it.eye).cross(it.forward).lengthSquared()<.0016f }*4>=3*views.size
        var lock=false
        for(item in ranked) {
            val direct=item.near<=.045f && item.sustained<=.085f
            // A sustained lock on one object means the user wants just that
            // object. During a sweep admit a neighbour only after repeated
            // nearby observations. Never select every bump on the table.
            val close=when {
                accepted.isEmpty() -> item.near<=.14f && item.sustained<=.18f
                lock -> item.near<=.025f && item.sustained<=.06f
                else -> item.near<=.10f && (item.sustained<=.105f || item.median<=.14f)
            }
            // A sweep can leave a well-observed neighbour just outside
            // the ordinary gate. A reserve must have sustained evidence,
            // must not displace a direct hit and cannot override a lock.
            val fringe=!close && !steady && views.size>=8 && item.near<=.12f &&
                item.median<=.14f && item.strong*4>=item.cells.size*3
            val eligible=(close || fringe) && item.strong>=20 &&
                item.span*step<=.24f && item.width*step>=.020f && item.span<=item.width*6 &&
                item.cells.size*5>=item.span*item.width &&
                (direct || item.cells.size>=96 && item.strong>=46 && item.peak>=.018f)
            if(eligible && accepted.size<4) {
                if(fringe) reserve.add(item.cells) else {
                    if(accepted.isEmpty()) lock=steady && item.median<=.028f
                    accepted.add(item.cells)
                }
            }
            report("itemScan part=${item.cells.size} span=${item.span} width=${item.width} high=${item.strong} " +
                "nearMm=${(item.near*1000).roundToInt()} thirdMm=${(item.sustained*1000).roundToInt()} " +
                "medianMm=${(item.median*1000).roundToInt()} eligible=${if(eligible) 1 else 0}")
        }
        if(accepted.isNotEmpty() && accepted.size<4 && reserve.isNotEmpty()) accepted.add(reserve.first())
        return accepted
    }
}
