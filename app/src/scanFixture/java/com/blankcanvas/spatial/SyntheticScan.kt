package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.scan.*
import kotlin.math.*

internal object SyntheticScan {
    val pose=DepthPose(30,Vec3f.ZERO,Vec3f(0f,0f,-1f),Vec3f.UP)
    // A continuous surface with vertical and horizontal relief, seen from two
    // translated, tilted cameras. No SDK surface is sampled to construct it.
    val calibrated=DepthLens(64f,64f)
    fun surface(x:Float,y:Float)=-2f+.20f*sin(x*2.1f)+.14f*cos(y*2.7f)+.08f*sin(2f*(x+y))
    fun sampleSurface(p:DepthPose,lens:DepthLens=calibrated):DepthFrame {
        val data=FloatArray(DepthFrame.COUNT) { i ->
            val x=(i%160).toFloat();val y=(i/160).toFloat()
            val direction=lens.point(p,x,y,1f)-p.eye
            var lo=.4f;var hi=4.7f
            repeat(17) {
                val mid=(lo+hi)*.5f
                val v=p.eye+direction*mid
                if(v.z>surface(v.x,v.y)) lo=mid else hi=mid
            }
            if (hi>4.6f) 0f else hi
        }
        return DepthFrame(p,data)
    }
    val moved:DepthPose get() {
        val f=Vec3f(-.20f,-.12f,-1f).normalized()
        val up=f.cross(Vec3f(.2f,1f,0f)).cross(f).normalized()
        return DepthPose(1800,Vec3f(.36f,.15f,-.08f),f,up)
    }
}
