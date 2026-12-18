package com.blankcanvas.spatial.core.mesh

import kotlin.math.max
import kotlin.math.min

/** Closed double-sided picking surface, with a safety margin around standing and seated gaze. */
internal class PointerShell(val vertices:FloatArray,val indices:IntArray) {
    companion object {
        fun build(lo:Vec3f,hi:Vec3f):PointerShell {
            val x0=min(lo.x,-.5f)-.03f
            val y0=min(lo.y,.25f)-.03f
            val z0=min(lo.z,-.5f)-.03f
            val x1=max(hi.x,.5f)+.03f
            val y1=max(hi.y,2.2f)+.03f
            val z1=max(hi.z,.5f)+.03f
            val v=floatArrayOf(x0,y0,z0,x1,y0,z0,x1,y1,z0,x0,y1,z0,
                x0,y0,z1,x1,y0,z1,x1,y1,z1,x0,y1,z1)
            val indices=IntArray(72)
            var i=0
            fun quad(a:Int,b:Int,c:Int,d:Int) {
                for(n in intArrayOf(a,b,c,a,c,d,c,b,a,d,c,a)) indices[i++]=n
            }
            quad(0,1,2,3);quad(4,7,6,5)
            quad(0,4,5,1);quad(3,2,6,7)
            quad(0,3,7,4);quad(1,5,6,2)
            return PointerShell(v,indices)
        }
    }
}
