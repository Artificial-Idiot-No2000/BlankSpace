package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.SemanticCategory.*
import com.blankcanvas.spatial.core.mesh.SpatialMeshChunkData
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.scan.DepthFrame.Companion.H
import com.blankcanvas.spatial.core.scan.DepthFrame.Companion.W
import kotlin.math.*

internal data class ScanView(val frame:DepthFrame,val mask:DepthReference,val fit:DepthFit,
                             val verifiedStructure:Boolean=false) {
    val usable get()=(fit.enough || verifiedStructure) && (!frame.referenceOnly ||
        (fit.samples>=150 && fit.cells>=7 && fit.medianMm<=42 && fit.p75Mm<=75))
}

internal data class AlignedRoom(
    val views:List<ScanView>,
    val lens:DepthLens?,
    val constrained:Boolean=false,
    val correctionMm:Int=0,
    val checkMm:Int=-1,
    val checkP95Mm:Int=-1,
    val supports:Int=0,
    val milliDegrees:Int=0,
    val previewOnly:Boolean=false,
    val rig:CameraCorrection=CameraCorrection(Vec3f.ZERO)
)

/** One projection and one bounded translation in camera coordinates for the
 * entire capture. Do not independently snap frames to a coarse SDK surface.
 * Foreground and glass are outliers, never alignment targets. */
internal object RoomAlignment {
    private class System3 {
        var xx=0f; var xy=0f; var xz=0f; var yy=0f; var yz=0f; var zz=0f
        var x=0f; var y=0f; var z=0f
        var samples=0
        fun add(n:Vec3f,d:Float,w:Float) {
            xx+=n.x*n.x*w;xy+=n.x*n.y*w;xz+=n.x*n.z*w
            yy+=n.y*n.y*w;yz+=n.y*n.z*w;zz+=n.z*n.z*w
            x+=n.x*d*w;y+=n.y*d*w;z+=n.z*d*w
            samples++
        }
        private val trace get()=xx+yy+zz
        val nonparallel get()=xx*yy+xx*zz+yy*zz-xy*xy-yz*yz-xz*xz > .042f*trace*trace
        fun solve():Vec3f? {
            val a=yy*zz-yz*yz;val b=xz*yz-xy*zz;val c=xy*yz-xz*yy
            val d=xx*zz-xz*xz;val e=xy*xz-xx*yz;val f=xx*yy-xy*xy
            val det=a*xx+b*xy+c*xz
            if(samples<170 || det<=.0018f*trace*trace*trace) return null
            return Vec3f(a*x+b*y+c*z,b*x+d*y+e*z,c*x+e*y+f*z)*(1f/det)
        }
    }

    private inline fun correspondences(view:ScanView,lens:DepthLens,offset:Int,strict:Boolean=true,visit:(Vec3f,Float,Int,Vec3f)->Unit) {
        val ref=view.mask
        val pixels=view.frame.pixels
        for (v in 7+offset until H-7 step 4) for (u in 7+offset until W-7 step 4) {
            val index=v*W+u
            val raw=pixels[index]
            if(!DepthFrame.usable(raw)) continue
            val jump=.035f+raw*.04f
            if (abs(pixels[index-1]-raw)>jump || abs(pixels[index+1]-raw)>jump ||
                abs(pixels[index-W]-raw)>jump || abs(pixels[index+W]-raw)>jump) continue
            val dx=lens.dx(u.toFloat());val dy=lens.dy(v.toFloat())
            val i=ref.index(dx,dy)
            if(ref.protected(i)) continue
            when(ref.label(i)) {
                WALL,FLOOR,CEILING,TABLE -> Unit
                else -> continue
            }
            val n=ref.normal(i)
            if(strict && !ref.interior(i,n)) continue
            val pose=view.frame.pose
            val vertical=abs(pose.right.y*n.x+pose.up.y*n.y+pose.forward.y*n.z)
            if(strict && (ref.label(i)==WALL && vertical>.23f || ref.label(i)!=WALL && vertical<.94f)) continue
            val axis=n.x*dx+n.y*dy+n.z
            if(abs(axis)<.55f) continue
            val depth=ref.rayDepth(i,dx,dy,n)
            val z=lens.axial(u.toFloat(),v.toFloat(),raw)
            if(ref.transient(dx,dy,z)) continue
            val distance=(depth-z)*axis
            if(depth !in .42f..5.3f || abs(distance)>.085f) continue
            visit(n,distance,v*4/H*5+u*5/W,Vec3f(dx*z,dy*z,z))
        }
    }

    private fun shift(views:List<ScanView>,lens:DepthLens):Vec3f? {
        var estimate=Vec3f.ZERO
        repeat(4) {
            val eq=System3()
            for (view in views) correspondences(view,lens,0) { normal,distance,_,_ ->
                val residual=abs(distance-normal.dot(estimate))
                eq.add(normal,distance,min(1f,.012f/max(.0001f,residual)))
            }
            estimate=eq.solve() ?: return null
            if (estimate.length()>.065f) return null
        }
        return estimate.takeIf { it.length()>=.004f }
    }

    private class Check {
        val directions=System3()
        var support=0
        var total=0f
        var median=-1
        var upper=-1
        var count=0
        val valid get()=support>=2 && directions.nonparallel && median in 0..25 && upper in 0..60
    }

    /** A coarse mesh may represent a missing object as its back wall. Check
     * the well-observed structural portions independently when that foreground
     * dominates whole-image error. This never authorizes a lone view. */
    private fun structural(view:ScanView,lens:DepthLens):Boolean {
        if(view.frame.referenceOnly || view.fit.cells<7 || view.fit.samples<160 ||
            view.fit.inliers*100<view.fit.samples*32) return false
        val quality=check(listOf(view),lens)
        return quality.support==1 && quality.directions.nonparallel && quality.count>=105 &&
            quality.median in 0..23 && quality.upper in 0..60
    }

    private fun check(views:List<ScanView>,lens:DepthLens):Check {
        val quality=Check()
        val errors=IntArray(views.size*W*H/16)
        for(view in views) {
            var cells=0
            var points=0
            val start=quality.count
            correspondences(view,lens,2) { n,d,sector,_ ->
                val e=abs(d)
                errors[quality.count++]=(e*1000).roundToInt()
                quality.total+=min(.055f,e)
                if (e<=.038f) {
                    cells=cells or (1 shl sector)
                    points++
                    // Test independence in world space. Turning the head in front
                    // of a single wall does not create a second plane.
                    val p=view.frame.pose
                    quality.directions.add(p.right*n.x+p.up*n.y+p.forward*n.z,0f,1f)
                }
            }
            if (points>=68 && cells.countOneBits()>=5 && points*4>=(quality.count-start)*3) quality.support++
        }
        if(quality.count>0) {
            errors.sort(0,quality.count)
            quality.median=errors[quality.count/2]
            quality.upper=errors[quality.count*95/100]
            quality.total/=quality.count
        }
        return quality
    }

    /** Never exchange consistency with the physical room for a lower
     * disagreement between two images. Recheck independently after ICP. */
    fun refine(room:List<SpatialMeshChunkData>,base:AlignedRoom,exclusions:TransientExclusion,
               tick:()->Unit,report:(String)->Unit):AlignedRoom {
        if(!base.constrained || base.previewOnly) return base
        val lens=base.lens ?: return base
        val frames=DepthBundle.propose(base.views,lens,tick,report) ?: return base
        val revised=base.views.mapIndexed { i,v ->
            val f=frames[i]
            if(f===v.frame) return@mapIndexed v
            tick()
            val mask=DepthReference(room,f.pose,exclusions)
            val next=ScanView(f,mask,DepthRegistration.confirm(f,mask,lens))
            val checked=if(!next.usable && structural(next,lens)) next.copy(verifiedStructure=true) else next
            if(!checked.usable) return base
            checked
        }
        val before=check(base.views.filter { it.usable && !it.frame.referenceOnly },lens)
        val after=check(revised.filter { it.usable && !it.frame.referenceOnly },lens)
        if(!after.valid || after.support<before.support || after.count*100<before.count*94 ||
            after.median>before.median+2 || after.upper>before.upper+3 ||
            after.total>before.total+.0015f) return base
        val count=frames.indices.count { frames[it]!==base.views[it].frame }
        report("depthPolish views=$count holdoutMm=${after.median} holdout95Mm=${after.upper}")
        return base.copy(views=revised,checkMm=after.median,checkP95Mm=after.upper,supports=after.support)
    }

    fun align(room:List<SpatialMeshChunkData>,frames:List<DepthFrame>,
              exclusions:TransientExclusion=TransientExclusion(),tick:()->Unit={},
              report:(String)->Unit={}):AlignedRoom {
        val initial=frames.map { f ->
            tick()
            val ref=DepthReference(room,f.pose,exclusions)
            ScanView(f,ref,DepthRegistration.register(f,ref))
        }
        val voters=initial.filter { it.usable }
        // A lone low-overlap view may prefer an implausible focal length. Compare
        // the finalists over different views, rechecking both sample partitions.
        val options=voters.map { it.fit.lens }.distinct().toMutableList()
        if (options.isEmpty() && frames.size>=2 && initial.count {
                !it.frame.referenceOnly && it.fit.samples>=160 && it.fit.cells>=7
            }>=2) options.add(DepthLens())
        if (options.isEmpty()) {
            for (v in initial) report("depth fit "+v.fit.summary())
            return AlignedRoom(initial,null)
        }
        if (options.size>1 && DepthLens() !in options) options.add(DepthLens())
        var highest=Long.MIN_VALUE
        var base=initial
        var lens=options.first()
        for (choice in options) {
            tick()
            val projected=initial.map { v -> if(v.fit.lens==choice) v else
                v.copy(fit=DepthRegistration.confirm(v.frame,v.mask,choice)) }
            val score=projected.sumOf { v ->
                val f=v.fit
                if(v.usable) (f.inliers+f.cells*30-4*f.medianMm+300).toLong() else 0L
            }
            if (score>highest) { highest=score;base=projected;lens=choice }
        }
        for (v in base) report("depth fit "+v.fit.summary())
        val broad=base
        fun candidate(v:ScanView)=!v.frame.referenceOnly && (v.usable ||
            v.fit.lens==DepthLens() && v.fit.samples>=160 && v.fit.cells>=7 &&
                v.fit.inliers*100>=v.fit.samples*32)
        val tracked=base.filter(::candidate)
        if (tracked.size<2) return AlignedRoom(base,lens)
        val before=check(tracked,lens)
        report("depthPrior supports=${before.support} holdoutMm=${before.median} holdout95Mm=${before.upper}")
        var accepted=base
        var quality=before
        var best=CameraCorrection(Vec3f.ZERO)
        fun validate(model:CameraCorrection) {
            val adjusted=base.map { v ->
                tick()
                val frame=v.frame.copy(pose=model.apply(v.frame.pose))
                val ref=DepthReference(room,frame.pose,exclusions)
                ScanView(frame,ref,DepthRegistration.confirm(frame,ref,lens))
            }
            val valid=adjusted.filter(::candidate)
            val after=check(valid,lens)
            report("depthCandidate shiftMm=${model.mm} rotationMdeg=${model.milliDegrees} " +
                "verify=${after.count} medianMm=${after.median} p95Mm=${after.upper} anchors=${after.support}")
            if(after.valid && valid.size>=tracked.size && after.count*100>=before.count*90 &&
                after.total+.002f<before.total*.88f && after.median<=before.median &&
                after.upper<=before.upper+2 && after.total+.0005f<quality.total) {
                accepted=adjusted
                quality=after
                best=model
            }
        }
        if(before.median>=4 || before.upper>=18) {
            shift(tracked,lens)?.let { validate(CameraCorrection(it)) }
            if(quality.median>=4 || quality.upper>=18) {
                val fit=CameraCorrection.Fit(tracked.size*W*H/16)
                for(v in tracked) correspondences(v,lens,0) { n,d,_,p -> fit.add(n,p,d) }
                val stable=fit.solve()
                stable?.let(::validate)
                if(stable==null || best.milliDegrees==0 && quality.median>=8) {
                    // Sparse side planes may not have a full interior. Use a
                    // broader training set, still validating on clean interiors.
                    val extended=CameraCorrection.Fit(tracked.size*W*H/16)
                    for(v in tracked) correspondences(v,lens,0,false) { n,d,_,p -> extended.add(n,p,d) }
                    extended.solve()?.let(::validate)
                }
            }
        }
        if(quality.valid) {
            accepted=accepted.map { v ->
                if(!v.usable && candidate(v) && structural(v,lens)) v.copy(verifiedStructure=true) else v
            }
            // New foreground must be anchored by at least two vetted views.
            if(accepted.count { it.usable && !it.frame.referenceOnly }<2) {
                accepted=broad
                best=CameraCorrection(Vec3f.ZERO)
                quality=check(broad.filter { it.usable && !it.frame.referenceOnly },lens)
            }
        }
        report("depthWorld supports=${quality.support} shiftMm=${best.mm} rotationMdeg=${best.milliDegrees} " +
            "holdoutMm=${quality.median} holdout95Mm=${quality.upper} constrained=${quality.valid}")
        return AlignedRoom(accepted,lens.takeIf { accepted.any { it.usable } },quality.valid,best.mm,quality.median,quality.upper,quality.support,best.milliDegrees,rig=best)
    }
}
