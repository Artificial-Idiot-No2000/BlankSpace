package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.SemanticCategory
import com.blankcanvas.spatial.core.mesh.SpatialMeshChunkData
import com.blankcanvas.spatial.core.mesh.Vec3f
import kotlin.math.*
import com.blankcanvas.spatial.core.scan.DepthFrame.Companion.W
import com.blankcanvas.spatial.core.scan.DepthFrame.Companion.H

/** Rasterize the measured room once into a wide pinhole view, entirely in memory.
 * Hold out alternate sample sites for checking calibration. A shared wall distance
 * only at the center cannot validate an entire depth projection. */
internal class DepthReference @JvmOverloads constructor(
    room:List<SpatialMeshChunkData>,val pose:DepthPose,
    private val exclusions:TransientExclusion=TransientExclusion()
) {
    companion object {
        private const val STRIDE=241
        private const val CX=120
        private const val CY=96
        private const val FY=80f
        private const val SIZE=STRIDE*(2*CY+1)
        fun excluded(c:SemanticCategory):Boolean = when(c) {
            SemanticCategory.OPENING,SemanticCategory.DOOR,SemanticCategory.WINDOW -> true
            else -> false
        }
    }
    private val range=FloatArray(SIZE){ Float.POSITIVE_INFINITY }
    private val material=ByteArray(SIZE){ -1 }
    private val guarded=java.util.BitSet(SIZE)
    private val normals=IntArray(SIZE)

    fun index(dx:Float,dy:Float):Int {
        val x=(CX+dx*FY).roundToInt()
        val y=(CY-dy*FY).roundToInt()
        return if(x in 0 until STRIDE && y in 0..2*CY) y*STRIDE+x else -1
    }
    fun z(i:Int)=if (i>=0) range[i] else Float.POSITIVE_INFINITY
    fun label(i:Int)=if (i>=0 && material[i]>=0) SemanticCategory.entries[material[i].toInt()] else null
    fun protected(i:Int)=i<0 || guarded[i]
    fun transient(x:Float,y:Float,z:Float):Boolean {
        if(!exclusions.reliable) return true
        if(exclusions.count==0) return false
        return exclusions.contains(pose.eye+pose.forward*z+pose.right*(x*z)+pose.up*(y*z))
    }

    /** Camera axes (right, up, forward). Retain the actual triangle normal so a
     * sloping wall is sampled at the incoming ray, not at the raster bin center. */
    fun normal(i:Int):Vec3f {
        val packed=normals[i]
        return Vec3f((packed shl 22 shr 22)/511f,(packed shl 12 shr 22)/511f,(packed shr 20)/511f)
    }

    /** Only use the interior of a locally planar measured region for pose
     * fitting. A bevel, triangle bridging an edge, or wall/window seam is
     * still a possible paint surface, but is a poor extrinsic reference. */
    fun interior(i:Int,n:Vec3f):Boolean {
        if (i<2*STRIDE || i>=SIZE-2*STRIDE || i%STRIDE !in 2..STRIDE-3) return false
        val center=range[i]
        if (!center.isFinite()) return false
        val axis=n.x*((i%STRIDE-CX)/FY)+n.y*((CY-i/STRIDE)/FY)+n.z
        for(dir in 0..3) {
            val offset=when(dir) { 0 -> -2;1 -> 2;2 -> -2*STRIDE;else -> 2*STRIDE }
            val j=i+offset
            if (guarded[j] || material[j]!=material[i] || abs(n.dot(normal(j)))<.985f) return false
            val other=n.x*((j%STRIDE-CX)/FY)+n.y*((CY-j/STRIDE)/FY)+n.z
            if(abs(other*range[j]-axis*center)>.014f) return false
        }
        return true
    }

    fun rayDepth(i:Int,dx:Float,dy:Float,n:Vec3f):Float {
        val cosine=n.x*dx+n.y*dy+n.z
        if (abs(cosine)<.25f) return Float.NaN
        val center=n.x*((i%STRIDE-CX)/FY)+n.y*((CY-i/STRIDE)/FY)+n.z
        return range[i]*center/cosine
    }

    /** Windows, repairs and openings veto the ray even if the scene mesh has
     * painted an ordinary wall in front of the opening. Dilate by one bin. */
    fun admits(x:Float,y:Float,z:Float,foreground:Boolean):Boolean {
        if(transient(x,y,z)) return false
        val center=index(x,y)
        if(center<STRIDE || center>=SIZE-STRIDE || center%STRIDE !in 1..STRIDE-2) return false
        val minimum=z+max(.12f,z*.06f)
        for (v in -1..1) for(u in -1..1) {
            val i=center+v*STRIDE+u
            if(guarded[i]) return false
            if (!range[i].isFinite()) continue
            if (!foreground || range[i]<minimum) return false
            when(label(i)) {
                SemanticCategory.WALL,SemanticCategory.FLOOR,SemanticCategory.CEILING -> Unit
                else -> return false
            }
        }
        return true
    }

    init {
        // Clip triangles against the near plane before projection. In particular
        // a floor polygon can extend behind the head while covering the entire view.
        val px=FloatArray(4);val py=FloatArray(4);val pz=FloatArray(4)
        val near=.12f
        for (chunk in room) {
            val count=chunk.vertexCount
            val x=FloatArray(count);val y=FloatArray(count);val z=FloatArray(count)
            val p=chunk.positions
            for (i in 0 until count) {
                val a=p[3*i]-pose.eye.x;val b=p[3*i+1]-pose.eye.y;val c=p[3*i+2]-pose.eye.z
                x[i]=pose.right.x*a+pose.right.y*b+pose.right.z*c
                y[i]=pose.up.x*a+pose.up.y*b+pose.up.z*c
                z[i]=pose.forward.x*a+pose.forward.y*b+pose.forward.z*c
            }
            val t=chunk.indices
            val l=chunk.vertexSemantics
            for(k in 0 until t.size-2 step 3) {
                val a=t[k];val b=t[k+1];val c=t[k+2]
                if (a !in z.indices || b !in z.indices || c !in z.indices ||
                    maxOf(z[a],z[b],z[c])<near || !z[a].isFinite() || !z[b].isFinite() || !z[c].isFinite()) continue
                val tag=when {
                    chunk.id.startsWith("repair_") -> SemanticCategory.WINDOW
                    excluded(l[a]) -> l[a]
                    excluded(l[b]) -> l[b]
                    excluded(l[c]) -> l[c]
                    l[a]==l[b] || l[a]==l[c] -> l[a]
                    l[b]==l[c] -> l[b]
                    else -> SemanticCategory.OTHER
                }
                val bx=x[b]-x[a]; val by=y[b]-y[a]; val bz=z[b]-z[a]
                val cx=x[c]-x[a]; val cy=y[c]-y[a]; val cz=z[c]-z[a]
                val nx=by*cz-bz*cy; val ny=bz*cx-bx*cz; val nz=bx*cy-by*cx
                val length=sqrt(nx*nx+ny*ny+nz*nz)
                if (!length.isFinite() || length<1e-8f) continue
                val packed=((nx/length*511).roundToInt() and 1023) or
                    (((ny/length*511).roundToInt() and 1023) shl 10) or
                    ((nz/length*511).roundToInt() shl 20)
                var n=0
                var prev=c
                for(j in k..k+2) {
                    val i=t[j]
                    if ((z[prev]>=near)!=(z[i]>=near)) {
                        val w=(near-z[prev])/(z[i]-z[prev])
                        px[n]=CX+FY*(x[prev]+w*(x[i]-x[prev]))/near
                        py[n]=CY-FY*(y[prev]+w*(y[i]-y[prev]))/near
                        pz[n++]=1f/near
                    }
                    if (z[i]>=near) {
                        px[n]=CX+FY*x[i]/z[i];py[n]=CY-FY*y[i]/z[i];pz[n++]=1f/z[i]
                    }
                    prev=i
                }
                for (j in 2 until n) raster(px,py,pz,j-1,j,tag,packed)
            }
        }
    }

    private fun raster(x:FloatArray,y:FloatArray,z:FloatArray,b:Int,c:Int,tag:SemanticCategory,packed:Int) {
        val x0=maxOf(0,ceil(minOf(x[0],x[b],x[c])).toInt())
        val x1=minOf(STRIDE-1,maxOf(x[0],x[b],x[c]).toInt())
        val y0=maxOf(0,ceil(minOf(y[0],y[b],y[c])).toInt())
        val y1=minOf(2*CY,maxOf(y[0],y[b],y[c]).toInt())
        if (x1<x0 || y1<y0) return
        val bx=x[b]-x[0]; val by=y[b]-y[0]; val cx=x[c]-x[0]; val cy=y[c]-y[0]
        val det=bx*cy-by*cx
        if (abs(det)<.00001f) return
        val block=excluded(tag)
        for (v in y0..y1) for (u in x0..x1) {
            val px=u-x[0];val py=v-y[0]
            val s=(px*cy-py*cx)/det;val q=(py*bx-px*by)/det;val r=1f-s-q
            if (minOf(s,q,r)<-.0001f) continue
            val depth=1f/(s*z[b]+q*z[c]+r*z[0])
            val i=v*STRIDE+u
            if (block) guarded.set(i)
            if(depth<range[i]) {
                range[i]=depth
                material[i]=tag.ordinal.toByte()
                normals[i]=packed
            }
        }
    }
}

internal data class DepthFit(
    val lens:DepthLens, val samples:Int, val inliers:Int, val cells:Int,
    val medianMm:Int, val p75Mm:Int, val enough:Boolean
) {
    fun summary()="fx=${lens.fx.roundToInt()} fy=${lens.fy.roundToInt()} radial=${lens.radial} flip=${lens.invertY} " +
        "samples=$samples inliers=$inliers cells=$cells medianMm=$medianMm p75Mm=$p75Mm accepted=$enough"
}

internal object DepthRegistration {
    internal val candidates = buildList {
        for ((x,y) in listOf(57.05f to 64f,64f to 64f,57f to 57f,72f to 72f,80f to 80f,
            52f to 52f,69f to 64f,62f to 70f)) {
            for (flip in listOf(false,true)) for(radial in listOf(false,true))
                add(DepthLens(x,y,radial,flip))
        }
    }

    fun confirm(frame:DepthFrame,reference:DepthReference,lens:DepthLens):DepthFit =
        register(frame,reference,forced=lens)

    fun register(frame:DepthFrame,reference:DepthReference,forced:DepthLens?=null,
                 inspect:((String)->Unit)?=null):DepthFit {
        val errors=IntArray(W*H/8)
        fun test(lens:DepthLens, offset:Int):DepthFit {
            var count=0; var close=0; var cells=0
            for (v in 5+offset until H-5 step 3) for (u in 5+offset until W-5 step 3) {
                val raw=frame.pixels[v*W+u]
                if (!DepthFrame.usable(raw)) continue
                val x=u.toFloat(); val y=v.toFloat()
                val k=reference.index(lens.dx(x),lens.dy(y))
                val z=reference.z(k)
                if (z !in .30f..5.6f || reference.protected(k) || DepthReference.excluded(reference.label(k) ?: continue)) continue
                val measured=lens.axial(x,y,raw)
                if(reference.transient(lens.dx(x),lens.dy(y),measured)) continue
                val projected=reference.rayDepth(k,lens.dx(x),lens.dy(y),reference.normal(k))
                val value=abs(measured-if(projected.isFinite() && abs(projected-z)<.06f) projected else z)
                errors[count++]=(value*1000f).roundToInt()
                if (value<.04f+.022f*z) {
                    close++
                    cells=cells or (1 shl (v*4/H*5+u*5/W))
                }
            }
            errors.sort(0,count)
            val median=if(count==0) 9999 else errors[count/2]
            val p75=if(count==0) 9999 else errors[count*3/4]
            val spread=cells.countOneBits()
            return DepthFit(lens,count,close,spread,median,p75,
                count>=92 && spread>=6 && close*100>=count*55 && median<=70)
        }
        fun score(f:DepthFit):Int =
            f.medianMm.coerceAtMost(600)*2+f.p75Mm.coerceAtMost(250)/3+
                140*(f.samples-f.inliers)/maxOf(f.samples,1)-minOf(f.cells,12)*3-
                minOf(f.inliers,420)/10+(if (f.samples<92) 500 else 0)
        if(forced!=null) {
            val verify=test(forced,2)
            return verify.copy(enough=verify.enough && test(forced,0).enough)
        }
        var best=test(candidates.first(),0)
        inspect?.invoke("baseline "+best.summary())
        for (i in 1 until candidates.size) {
            val fit=test(candidates[i],0)
            if(score(fit)+3<score(best)) best=fit
        }
        val check=test(best.lens,2)
        return check.copy(enough=check.enough && best.enough)
    }
}
