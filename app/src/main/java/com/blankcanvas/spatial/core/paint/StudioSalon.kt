package com.blankcanvas.spatial.core.paint

import com.blankcanvas.spatial.core.mesh.Vec3f
import kotlin.math.*

/** Rebase only the visible creative triangles. Original room indices and coverage never migrate. */
internal object StudioSalon {
    private fun axes(n:Vec3f):Pair<Vec3f,Vec3f> {
        val u=Vec3f.UP.cross(n).let { if(it.lengthSquared()<.0001f) Vec3f(1f,0f,0f) else it.normalized() }
        return u to n.cross(u).normalized()
    }

    fun reframe(art:Exhibit,at:Vec3f,face:Vec3f,width:Float,stepOffset:Int=0):Exhibit {
        val scale=width/art.span
        val (a,b)=axes(art.viewingAxis)
        val (u,v)=axes(face)
        val p=art.coords
        val result=FloatArray(p.size)
        for(i in p.indices step 3) {
            val src=Vec3f(p[i],p[i+1],p[i+2])-art.center
            val next=at+(u*src.dot(a)+v*src.dot(b)+face*src.dot(art.viewingAxis))*scale
            result[i]=next.x;result[i+1]=next.y;result[i+2]=next.z
        }
        return Exhibit(result,art.rgba,IntArray(art.size){ art.steps[it]+stepOffset })
    }
    fun compose(input:List<Exhibit>):Exhibit {
        require(input.size in 1..3)
        val pieces=input.mapIndexed { i,art ->
            val x=(i-(input.size-1)*.5f)*.91f
            reframe(art,Vec3f(x,.11f,abs(x)*.19f),Vec3f(-x*.42f,0f,1f).normalized(),.70f,i*3_000_000)
        }
        // Each display has a plinth in local space. The preview leaves the user's scene and PNG intact.
        val count=pieces.sumOf { it.size }+pieces.size*36
        val coords=FloatArray(count*9)
        val colors=IntArray(count)
        val ids=IntArray(count)
        var n=0
        fun triangle(a:Vec3f,b:Vec3f,c:Vec3f,col:Int) {
            var k=n*9
            for(v in arrayOf(a,b,c)) { coords[k++]=v.x;coords[k++]=v.y;coords[k++]=v.z }
            colors[n++]=col
        }
        for(art in pieces) {
            val center=Vec3f(art.center.x,-.33f,art.center.z)
            fun point(i:Int,y:Float):Vec3f {
                val angle=2f*PI.toFloat()*i/12f
                return center+Vec3f(.38f*cos(angle),y,.23f*sin(angle))
            }
            for(i in 0..11) {
                val a=point(i,0f);val b=point(i+1,0f)
                val c=point(i,-.032f);val d=point(i+1,-.032f)
                triangle(center,a,b,0xff354963.toInt())
                triangle(a,c,b,0xff59c3cc.toInt()); triangle(c,d,b,0xff429da5.toInt())
            }
            art.coords.copyInto(coords,n*9);art.rgba.copyInto(colors,n);art.steps.copyInto(ids,n)
            n+=art.size
        }
        return Exhibit(coords,colors,ids)
    }
}
