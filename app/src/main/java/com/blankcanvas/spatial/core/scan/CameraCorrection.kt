package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.Vec3f
import kotlin.math.*

/** A single rigid camera-to-tracked-head correction. This model cannot stretch
 * a room or change a baseline. All coordinates below are right/up/forward. */
internal class CameraCorrection(val origin:Vec3f,val angle:Vec3f=Vec3f.ZERO) {
    val mm get()=(origin.length()*1000).roundToInt()
    val milliDegrees get()=Math.toDegrees(angle.length().toDouble()).times(1000).roundToInt()

    fun apply(p:DepthPose):DepthPose {
        fun world(q:Vec3f)=p.right*q.x+p.up*q.y+p.forward*q.z
        fun rotate(v:Vec3f):Vec3f {
            val a=angle.length()
            if(a<.000001f) return v
            val axis=angle*(1f/a)
            return v*cos(a)+axis.cross(v)*sin(a)+axis*(axis.dot(v)*(1f-cos(a)))
        }
        return p.copy(eye=p.eye+world(origin),forward=world(rotate(Vec3f(0f,0f,1f))).normalized(),
            up=world(rotate(Vec3f.UP)).normalized())
    }

    /** Iteratively reweighted point-to-plane least squares. The angular
     * Jacobian is p cross n. Solve only with a full-rank, well-conditioned
     * system, and let the caller reject it on a separate set of pixels. */
    internal class Fit(capacity:Int) {
        private val data=FloatArray(capacity*7)
        private var size=0
        fun add(n:Vec3f,p:Vec3f,d:Float) {
            if(size+7>data.size) return
            val r=p.cross(n)
            data[size++]=n.x;data[size++]=n.y;data[size++]=n.z
            data[size++]=r.x;data[size++]=r.y;data[size++]=r.z
            data[size++]=d
        }
        fun solve(translationOnlyAllowed:Boolean=false):CameraCorrection? {
            if(size<240*7) return null
            val theta=DoubleArray(6)
            repeat(5) { iteration ->
                val eq=Array(6){DoubleArray(7)}
                var start=0
                while(start<size) {
                    var error=data[start+6].toDouble()
                    for(j in 0..5) error-=theta[j]*data[start+j]
                    val w=min(1.0,(if(iteration==0) .024 else .012)/max(.0001,abs(error)))
                    for(j in 0..5) {
                        val v=w*data[start+j]
                        for(k in 0..6) eq[j][k]+=v*data[start+k]
                    }
                    start+=7
                }
                val observations=eq[0][0]+eq[1][1]+eq[2][2]
                for(i in 0..5) {
                    var pivot=i
                    for(j in i+1..5) if(abs(eq[j][i])>abs(eq[pivot][i])) pivot=j
                    val temp=eq[pivot];eq[pivot]=eq[i];eq[i]=temp
                    val scale=eq[i][i]
                    if(abs(scale)<observations*.006 || !scale.isFinite()) return null
                    for(j in i..6) eq[i][j]/=scale
                    for(j in 0..5) if(j!=i) {
                        val m=eq[j][i]
                        for(k in i..6) eq[j][k]-=m*eq[i][k]
                    }
                }
                for(i in 0..5) theta[i]=eq[i][6]
            }
            fun vector(i:Int)=Vec3f(theta[i].toFloat(),theta[i+1].toFloat(),theta[i+2].toFloat())
            val t=vector(0);val angle=vector(3)
            if(t.length() !in 0f..0.065f || angle.length() !in 0f..0.04f ||
                !translationOnlyAllowed && angle.length()<.0015f) return null
            return CameraCorrection(t,angle)
        }
    }
}
