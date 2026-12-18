package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.*
import kotlin.math.*

/** Replace observed native faces at lock, before the first paint operation.
 * Unobserved surfaces, openings and manually repaired panels keep their native
 * geometry. A vertex near the back of a wall is not evidence for the front. */
internal class WalkJoin(private val surface:SpatialMeshChunkData,gridMm:Int) {
    private val step=gridMm*.001f
    private val cell=max(.10f,step*2.1f)
    private val labels=Array(surface.vertexCount) { SemanticCategory.OTHER }
    private val scores=FloatArray(surface.vertexCount) { Float.MAX_VALUE }
    private val heads=HashMap<Long,Int>()
    private val next=IntArray(surface.vertexCount)
    private val precise by lazy(LazyThreadSafetyMode.NONE) { RefinedCover(surface) }
    private fun index(x:Float)=floor(x/cell).toInt()
    private fun point(p:FloatArray,i:Int)=Vec3f(p[3*i],p[3*i+1],p[3*i+2])
    var replaced=0
        private set

    init {
        for(i in next.indices) {
            val p=point(surface.positions,i)
            next[i]=heads.put(DepthVolume.key(index(p.x),index(p.y),index(p.z)),i) ?: -1
        }
    }

    private fun matches(p:Vec3f,n:Vec3f,tag:SemanticCategory):Boolean {
        var ok=false
        val x=index(p.x);val y=index(p.y);val z=index(p.z)
        val q=surface.positions;val normals=surface.normals
        val tolerance=min(.087f,.045f+step)
        val tangent=step*step*1.62f
        for(k in z-1..z+1) for(j in y-1..y+1) for(i in x-1..x+1) {
            var a=heads[DepthVolume.key(i,j,k)] ?: continue
            while(a>=0) {
                val b=a*3
                val dx=q[b]-p.x;val dy=q[b+1]-p.y;val dz=q[b+2]-p.z
                val distance=dx*dx+dy*dy+dz*dz
                val along=dx*n.x+dy*n.y+dz*n.z
                val angle=abs(normals[b]*n.x+normals[b+1]*n.y+normals[b+2]*n.z)
                val lateral=distance-along*along
                if(angle>.56f && abs(along)<tolerance && lateral<tangent) ok=true
                if(tag!=SemanticCategory.OTHER && angle>.76f && abs(along)<.048f &&
                    lateral<.005f && distance<scores[a]) {
                    scores[a]=distance;labels[a]=tag
                }
                a=next[a]
            }
        }
        return ok
    }

    private fun trim(m:SpatialMeshChunkData):SpatialMeshChunkData? {
        if(m.id.startsWith("repair_") || CrossViewDepth.isDepth(m.id) ||
            DepthReference.excluded(m.primaryCategory)) return m
        val keep=IntArray(m.indices.size)
        val pending = java.util.BitSet()
        var used=0
        val vertices=ByteArray(m.vertexCount)
        fun present(i:Int,n:Vec3f):Boolean {
            if(vertices[i].toInt()==0) vertices[i]=if(matches(point(m.positions,i),n,m.vertexSemantics[i])) 1 else -1
            return vertices[i].toInt()==1
        }
        for(i in m.indices.indices step 3) {
            val a=m.indices[i];val b=m.indices[i+1];val c=m.indices[i+2]
            val sa=m.vertexSemantics[a];val sb=m.vertexSemantics[b];val sc=m.vertexSemantics[c]
            if(!DepthReference.excluded(sa) && !DepthReference.excluded(sb) && !DepthReference.excluded(sc)) {
                val p=point(m.positions,a);val q=point(m.positions,b);val r=point(m.positions,c)
                val n=(q-p).cross(r-p).normalized()
                val category=if(sa==sb || sa==sc) sa else if(sb==sc) sb else m.primaryCategory
                val mid=(p+q+r)*(1f/3f)
                val center=matches(mid,n,category)
                // Keep the border of the SDK surface whenever an observed
                // patch covers only part of a triangle. Check long edges too.
                val covered=present(a,n) and present(b,n) and present(c,n)
                val wide=maxOf(p.distanceSquaredTo(q),q.distanceSquaredTo(r),r.distanceSquaredTo(p))>step*step*4f
                if(center && covered && (!wide || matches((p+q)*.5f,n,category) &&
                    matches((q+r)*.5f,n,category) && matches((r+p)*.5f,n,category))) {
                    replaced++
                    continue
                }
                // A decimated surface can span a native triangle between samples.
                // Require actual uninterrupted face support, never a wider tolerance.
                if (wide && precise.covers(p,q,r,n)) pending.set(used/3)
            }
            keep[used++]=a;keep[used++]=b;keep[used++]=c
        }
        if (!pending.isEmpty) {
            val left = trimCovered(keep,used,m.vertexCount,pending)
            replaced += (used-left)/3
            used = left
        }
        if(used==0) return null
        if(used==keep.size) return m
        // Compact the remainder so bounds and connected regions cannot
        // include unused vertices of surfaces that were just superseded.
        val map=IntArray(m.vertexCount){ -1 }
        var count=0
        for(i in 0 until used) {
            val a=keep[i]
            if(map[a]<0) map[a]=count++
            keep[i]=map[a]
        }
        val xyz=FloatArray(count*3);val normals=FloatArray(count*3)
        val tags=Array(count) { SemanticCategory.OTHER }
        for(i in map.indices) {
            val j=map[i]
            if(j<0) continue
            m.positions.copyInto(xyz,j*3,i*3,i*3+3)
            m.normals.copyInto(normals,j*3,i*3,i*3+3)
            tags[j]=m.vertexSemantics[i]
        }
        val triangles=keep.copyOf(used)
        return SpatialMeshChunkData(m.id,m.displayName,xyz,normals,triangles,
            tags,m.primaryCategory,DepthContours.retained(m,map,triangles),true,m.sourceGroupId)
    }

    fun merge(room:List<SpatialMeshChunkData>,tick:()->Unit={}):List<SpatialMeshChunkData> {
        val output=room.mapNotNull { tick();trim(it) }.toMutableList()
        // Local depth islands already have lines. PC simplification and
        // visibility clipping change the topology, so trace the final patch.
        val contours=if(surface.hasExtractedContours) surface.contourEdges
            else DepthContours.extract(surface.positions,surface.indices,step,surface.normals)
        output.add(SpatialMeshChunkData(surface.id,"行走精扫",surface.positions,surface.normals,
            surface.indices,labels,SemanticCategory.OTHER,contours,true,surface.sourceGroupId))
        return output
    }
}
