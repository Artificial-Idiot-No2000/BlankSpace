package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.mesh.RealMeshSource
import com.blankcanvas.spatial.core.mesh.SemanticCategory
import com.blankcanvas.spatial.core.mesh.SpatialMeshChunkData
import com.blankcanvas.spatial.core.scan.DepthFrame.Companion.W
import com.blankcanvas.spatial.core.scan.DepthFrame.Companion.H
import kotlin.math.*

/** Standalone depth reconstruction. The indexed surface uses only depth, lens and pose.
 * The reference mesh is used elsewhere to verify registration, protect openings and
 * retain the user's original patch identities. No camera colour or image files. */
internal class DepthSurface private constructor(
    val eye: DepthPose, val lens:DepthLens, val xyz:FloatArray, val triangles:IntArray,
    private val axial:FloatArray, private val cells:ByteArray
) {
    companion object {
        private const val LAST=(H-1)*W
        fun build(frame:DepthFrame,lens:DepthLens):DepthSurface {
            val z=FloatArray(W*H)
            for (i in z.indices) {
                val v=frame.pixels[i]
                if (DepthFrame.usable(v)) z[i]=lens.axial((i%W).toFloat(),(i/W).toFloat(),v)
            }
            // A bilateral cross with a narrow range gate removes isolated returns.
            // Never average the foreground side of a silhouette with its background.
            val filtered=FloatArray(z.size)
            val xyz=FloatArray(z.size*3)
            for (v in 1 until H-1) for (u in 1 until W-1) {
                val i=v*W+u
                val d=z[i]
                if (d<=0f) continue
                var sum=0f;var weight=0f
                val tau=.012f+d*.016f
                for (y in -1..1) for(x in -1..1) {
                    val value=z[i+x+y*W]
                    val delta=abs(value-d)
                    if (value<=0f || delta>=tau) continue
                    val k=(if(x==0 && y==0) 2f else if(x*y==0) 1f else .6f)*(1f-delta/tau)
                    sum+=k*value
                    weight+=k
                }
                if(weight<3.2f) continue
                val value=sum/weight
                filtered[i]=value
                val p=lens.point(frame.pose,u.toFloat(),v.toFloat(),value)
                xyz[3*i]=p.x;xyz[3*i+1]=p.y;xyz[3*i+2]=p.z
            }
            val indices=IntArray((W-1)*(H-1)*6)
            val cells=ByteArray(W*H)
            var size=0
            fun emit(i:Int,a:Int,b:Int,c:Int,flag:Int) {
                val low=minOf(filtered[a],filtered[b],filtered[c])
                if (low<=0f || maxOf(filtered[a],filtered[b],filtered[c])-low > .016f+.042f*low) return
                cells[i]=(cells[i].toInt() or flag).toByte()
                indices[size++]=a
                indices[size++]=if (lens.invertY) c else b
                indices[size++]=if (lens.invertY) b else c
            }
            for (i in 0 until LAST) {
                if(i%W==W-1) continue
                val b=i+1;val c=i+W;val d=c+1
                val ad=if(filtered[i]*filtered[d]>0) abs(filtered[i]-filtered[d]) else Float.POSITIVE_INFINITY
                val bc=if(filtered[b]*filtered[c]>0) abs(filtered[b]-filtered[c]) else Float.POSITIVE_INFINITY
                if (ad<bc) {
                    emit(i,i,c,d,4)
                    emit(i,i,d,b,8)
                } else {
                    emit(i,i,c,b,1)
                    emit(i,b,c,d,2)
                }
            }
            return DepthSurface(frame.pose,lens,xyz,indices.copyOf(size),filtered,cells)
        }
    }

    /** Invalid pixels have no vertex. Preserve winding, including for flipped sensors.
     * A patch is not a classified object. Never transfer semantic identity to empty space. */
    fun patch(id:String,selected:IntArray=triangles):SpatialMeshChunkData {
        require(selected.isNotEmpty() && selected.size%3==0)
        val remap=IntArray(W*H){ -1 }
        var size=0
        for(i in selected) if (remap[i]<0) remap[i]=size++
        val points=FloatArray(size*3)
        var depth=0f
        for(i in remap.indices) if (remap[i]>=0) {
            xyz.copyInto(points,3*remap[i],3*i,3*i+3)
            depth+=axial[i]
        }
        // Unlike the volume, a pair has a perspective grid. Estimate the
        // physical pixel pitch at the mean depth of its retained points.
        val step=2f*depth/(size*(lens.fx+lens.fy))
        val indices=IntArray(selected.size){ remap[selected[it]] }
        val label=SemanticCategory.OTHER
        val normals=RealMeshSource.computeSmoothNormals(points,indices)
        return SpatialMeshChunkData(id,"深度表面",points,normals,
            indices,Array(size){label},label,DepthContours.extract(points,indices,step,normals),true)
    }

    /** Project onto the exact visible triangle. Inverse depth is affine in screen space. */
    fun sample(u:Float,v:Float): Float {
        if (u !in 1f..(W-2f) || v !in 1f..(H-2f)) return 0f
        val i=v.toInt()*W+u.toInt()
        val x=u-u.toInt();val y=v-v.toInt()
        val flags=cells[i].toInt()
        val z=axial
        return when {
            flags and 1!=0 && x+y<=1f -> 1f/((1f-x-y)/z[i]+x/z[i+1]+y/z[i+W])
            flags and 2!=0 && x+y>=1f -> 1f/((1f-y)/z[i+1]+(1f-x)/z[i+W]+(x+y-1f)/z[i+W+1])
            flags and 4!=0 && y>=x -> 1f/((1f-y)/z[i]+(y-x)/z[i+W]+x/z[i+W+1])
            flags and 8!=0 && y<=x -> 1f/((1f-x)/z[i]+(x-y)/z[i+1]+y/z[i+W+1])
            else -> 0f
        }
    }
}

/** A zero crossing of a local projective signed distance field, along a patch normal.
 * Camera rays with no measurements, grazing incidence, or an occluder cannot vote.
 * Positive and negative disagreements between views stop the displacement. */
internal class SurfaceEvidence(val surface:DepthSurface,val reference:DepthReference,val referenceOnly:Boolean=false) {
    fun offsetAt(p:Vec3f,n:Vec3f,limit:Float):Float? {
        val pose=surface.eye
        val delta=p-pose.eye
        val z=pose.forward.dot(delta)
        if (z !in .34f..4.6f) return null
        val dx=pose.right.dot(delta)/z
        val dy=pose.up.dot(delta)/z
        if(abs(dx)>1.25f || abs(dy)>.91f) return null
        val cell=reference.index(dx,dy)
        val baseline=reference.z(cell)
        // z-buffer and depth triangles must both be visible in this view.
        if (reference.protected(cell) || abs(baseline-z) > .025f+.015f*z ||
            DepthReference.excluded(reference.label(cell) ?: return null)) return null
        val cosine=delta.dot(n)/delta.length()
        if (abs(cosine)<.62f) return null
        val x=surface.lens.u(dx,1f)
        val y=surface.lens.v(dy,1f)
        val d=surface.sample(x,y)
        if (d<=0f || abs(d-z)>limit || reference.transient(dx,dy,d)) return null
        // A single unbroken triangle at a silhouette is not enough.
        val jump=.022f+.055f*d
        if (abs(surface.sample(x-1.3f,y)-d)>jump || abs(surface.sample(x+1.3f,y)-d)>jump ||
            abs(surface.sample(x,y-1.3f)-d)>jump || abs(surface.sample(x,y+1.3f)-d)>jump) return null
        return (d-z)*(delta.dot(n)/z)
    }
}
