package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.RealMeshSource
import com.blankcanvas.spatial.core.mesh.SemanticCategory.OTHER
import com.blankcanvas.spatial.core.mesh.SpatialMeshChunkData
import com.blankcanvas.spatial.core.mesh.Vec3f
import kotlin.math.*

/** Separate paint islands, discard isolated returns and keep complete components.
 * Fit only observed, nearly coplanar islands. No hole closing or extrapolation. */
internal class DepthIslands(private val xyz:FloatArray,private val count:Int,private val step:Float) {
    private val triangles=IntArray(count*18)
    private val parent=IntArray(count){-1}
    private var length=0
    var components=0
        private set
    var flat=0
        private set
    private fun point(i:Int)=Vec3f(xyz[3*i],xyz[3*i+1],xyz[3*i+2])
    private fun root(start:Int):Int {
        var i=start
        while(parent[i]>=0) i=parent[i]
        var j=start
        while(j!=i) { val next=parent[j];parent[j]=i;j=next }
        return i
    }
    private fun union(a:Int,b:Int) {
        var i=root(a);var j=root(b)
        if (i==j) return
        if (parent[i]>parent[j]) { val tmp=i;i=j;j=tmp }
        parent[i]+=parent[j];parent[j]=i
    }
    fun quad(a:Int,b:Int,c:Int,d:Int) {
        val p=point(a);val q=point(b);val r=point(c);val s=point(d)
        if(p.distanceSquaredTo(r)<=q.distanceSquaredTo(s)) {
            face(a,b,c,p,q,r);face(a,c,d,p,r,s)
        } else {
            face(a,b,d,p,q,s);face(b,c,d,q,r,s)
        }
    }

    private fun face(a:Int,b:Int,c:Int,p:Vec3f,q:Vec3f,r:Vec3f) {
        val cap=step*step*6.5f
        if (maxOf(p.distanceSquaredTo(q),p.distanceSquaredTo(r),q.distanceSquaredTo(r))>cap ||
            (q-p).cross(r-p).lengthSquared()<step*step*step*step*.0001f) return
        union(a,b);union(a,c)
        triangles[length++]=a;triangles[length++]=b;triangles[length++]=c
    }

    fun compact(limit:Int,local:Boolean):SpatialMeshChunkData? = compact(limit,local,true)

    // A subsequent reduction invalidates the contour indices. In that case
    // let the producer of the final topology (or WalkJoin) trace it once.
    fun compact(limit:Int,local:Boolean,buildContours:Boolean):SpatialMeshChunkData? {
        val faces=IntArray(count)
        for(i in 0 until length step 3) faces[root(triangles[i])]++
        val minFaces=if(local) 12 else 24
        val keep=BooleanArray(count)
        var size=0;var kept=0
        for(i in faces.indices.filter { faces[it]>=minFaces }.sortedByDescending { faces[it] }) {
            if(size-parent[i]>limit || kept+faces[i]>limit*2) continue
            keep[i]=true
            kept+=faces[i]
            size-=parent[i]
            components++
        }
        if(kept<minFaces) return null
        val output=FloatArray(3*size)
        val indices=IntArray(3*kept)
        val map=IntArray(count){ -1 }
        // Summing tens of thousands of world positions as floats can move
        // a perfectly flat wall by millimetres. The face counts are dead
        // here, so reuse them as offsets into a small per-island sum.
        val offset=faces
        var end=0
        for(g in keep.indices) if(keep[g]) { offset[g]=end;end+=3 }
        val sums=DoubleArray(end)
        val centers=Array(count){ Vec3f.ZERO }
        val axis=Array(count){ Vec3f.ZERO }
        val area=FloatArray(count)
        val radius=FloatArray(count)
        var n=0
        for(i in 0 until count) {
            val group=root(i)
            if(!keep[group]) continue
            val c=offset[group]
            for(d in 0..2) sums[c+d]+=xyz[i*3+d].toDouble()
            map[i]=n++
        }
        for(g in keep.indices) if(keep[g]) {
            val c=offset[g]
            val scale=-1.0/parent[g]
            centers[g]=Vec3f((sums[c]*scale).toFloat(),(sums[c+1]*scale).toFloat(),(sums[c+2]*scale).toFloat())
        }
        var j=0
        for(i in 0 until length step 3) {
            val a=triangles[i];val b=triangles[i+1];val c=triangles[i+2]
            val group=root(a)
            if(!keep[group]) continue
            val normal=(point(b)-point(a)).cross(point(c)-point(a))
            axis[group]=axis[group]+normal
            area[group]+=normal.length()
            indices[j++]=map[a];indices[j++]=map[b];indices[j++]=map[c]
        }
        for(g in keep.indices) if(keep[g]) {
            axis[g]=if(area[g]>.018f && axis[g].length()>=area[g]*.993f)
                axis[g].normalized() else Vec3f.ZERO
        }
        for(i in 0 until count) if(map[i]>=0) {
            val g=root(i)
            radius[g]=max(radius[g],abs(axis[g].dot(point(i)-centers[g])))
        }
        for(g in keep.indices) if(keep[g]) {
            if (radius[g]>min(.006f,step*.32f)) axis[g]=Vec3f.ZERO
            if(axis[g]!=Vec3f.ZERO) flat++
        }
        for(i in 0 until count) if(map[i]>=0) {
            val g=root(i)
            val p=point(i)
            val fitted=p-axis[g]*axis[g].dot(p-centers[g])
            val k=map[i]*3
            output[k]=fitted.x;output[k+1]=fitted.y;output[k+2]=fitted.z
        }
        val normals=RealMeshSource.computeSmoothNormals(output,indices)
        val lines=if(buildContours) DepthContours.extract(output,indices,step,normals) else IntArray(0)
        return SpatialMeshChunkData(CrossViewDepth.ID,"多视角表面",output,normals,
            indices,Array(size){OTHER},OTHER,lines,buildContours)
    }
}
