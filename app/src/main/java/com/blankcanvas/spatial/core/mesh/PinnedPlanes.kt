package com.blankcanvas.spatial.core.mesh

import com.blankcanvas.spatial.core.paint.ChunkRayBvh
import kotlin.math.*

/** A locked fallback plane is a paint address. During an incremental scan it keeps its geometry,
 * vertex indices and ID. Only newly arriving meshes are trimmed, on the scan worker. */
internal class PinnedPlane(data:SpatialMeshChunkData,private val curved:Boolean=false) {
    private val bvh=ChunkRayBvh(data.positions,data.indices)
    private val normal:Vec3f
    private val base:Vec3f
    private val lo:Vec3f
    private val hi:Vec3f
    init {
        val p=data.positions
        fun point(i:Int)=Vec3f(p[i*3],p[i*3+1],p[i*3+2])
        var a=Vec3f.ZERO
        var n=Vec3f.ZERO
        val ids=data.indices
        for(t in 0 until ids.size-2 step 3) {
            a=point(ids[t])
            n=(point(ids[t+1])-a).cross(point(ids[t+2])-a)
            if(n.lengthSquared()>1e-10f) break
        }
        base=a
        normal=if(n.lengthSquared()>1e-10f) n.normalized() else Vec3f.ZERO
        var min=base
        var max=base
        for(i in 0 until data.vertexCount) {
            val q=point(i)
            min=Vec3f(minOf(min.x,q.x),minOf(min.y,q.y),minOf(min.z,q.z))
            max=Vec3f(maxOf(max.x,q.x),maxOf(max.y,q.y),maxOf(max.z,q.z))
        }
        lo=min
        hi=max
    }

    private fun onPlane(p:Vec3f)=abs((p-base).dot(normal))<.018f
    private fun covers(p:Vec3f):Boolean {
        if(p.x<lo.x-.02f || p.x>hi.x+.02f || p.y<lo.y-.02f || p.y>hi.y+.02f ||
            p.z<lo.z-.02f || p.z>hi.z+.02f) return false
        val d=bvh.raycast(p+normal*.03f,normal * -1f,0f,.06f) { _,_,_,_,_ -> }
        return d<.06f
    }

    // The depth patch can curve. Test the incoming face normal locally using
    // a private BVH, never the render thread's traversal stack.
    private fun coincides(p:Vec3f,n:Vec3f):Boolean {
        if(p.x<lo.x-.022f || p.x>hi.x+.022f || p.y<lo.y-.022f || p.y>hi.y+.022f ||
            p.z<lo.z-.022f || p.z>hi.z+.022f) return false
        var aligned=false
        bvh.raycast(p+n*.021f,n * -1f,0f,.042f) { _,x,y,z,_ ->
            val dot=x*n.x+y*n.y+z*n.z
            aligned=dot*dot>.9f*(x*x+y*y+z*z)
        }
        return aligned
    }

    /** Do not remove a vertical chair leg merely because one end touches a retained floor. */
    fun samePatch(a:Vec3f,b:Vec3f,c:Vec3f):Boolean {
        if(curved) {
            val n=(b-a).cross(c-a)
            if(n.lengthSquared()<1e-11f) return false
            val direction=n.normalized()
            return coincides((a+b+c)*(1f/3f),direction) && coincides(a,direction) &&
                coincides(b,direction) && coincides(c,direction)
        }
        if(!onPlane(a) || !onPlane(b) || !onPlane(c)) return false
        val face=(b-a).cross(c-a)
        val cosN=face.dot(normal)
        if(cosN*cosN<face.lengthSquared()*.95f) return false
        return covers((a+b+c)*(1f/3f)) && covers(a) && covers(b) && covers(c)
    }

    companion object {
        fun trim(incoming:SpatialMeshChunkData,planes:List<PinnedPlane>):SpatialMeshChunkData? {
            if(planes.isEmpty()) return incoming
            val p=incoming.positions
            val src=incoming.indices
            val retained=IntArray(src.size)
            var used=0
            fun at(i:Int)=Vec3f(p[i*3],p[i*3+1],p[i*3+2])
            for(t in 0 until src.size-2 step 3) {
                val a=at(src[t]);val b=at(src[t+1]);val c=at(src[t+2])
                if(planes.any { it.samePatch(a,b,c) }) continue
                retained[used++]=src[t];retained[used++]=src[t+1];retained[used++]=src[t+2]
            }
            if(used==0) return null
            if(used==src.size) return incoming
            // Remove unreferenced vertices so they don't pollute semantic fill or coverage statistics.
            val mapping=IntArray(incoming.vertexCount){-1}
            var count=0
            val idx=IntArray(used) { k ->
                val v=retained[k]
                if(mapping[v]<0) mapping[v]=count++
                mapping[v]
            }
            val pos=FloatArray(3*count)
            val norms=FloatArray(3*count)
            val labels=Array(count){ incoming.primaryCategory }
            for(i in mapping.indices) {
                val dest=mapping[i]
                if(dest<0) continue
                p.copyInto(pos,3*dest,3*i,3*i+3)
                if(i*3+2<incoming.normals.size) incoming.normals.copyInto(norms,3*dest,3*i,3*i+3)
                labels[dest]=incoming.vertexSemantics.getOrElse(i){ incoming.primaryCategory }
            }
            return SpatialMeshChunkData(incoming.id,incoming.displayName,pos,norms,idx,labels,
                incoming.primaryCategory,RealMeshSource.extractFeatureContourEdges(pos,idx,labels),
                hasExtractedContours=true,sourceGroupId=incoming.sourceGroupId)
        }
    }
}
