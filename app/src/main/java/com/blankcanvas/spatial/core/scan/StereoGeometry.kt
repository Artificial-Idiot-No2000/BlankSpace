package com.blankcanvas.spatial.core.scan

import kotlin.math.*
import com.blankcanvas.spatial.core.scan.DepthFrame.Companion.W
import com.blankcanvas.spatial.core.scan.DepthFrame.Companion.H

/** A dense observation remains in the depth camera's own ray coordinates. Empty
 * rays stay empty. The array contains neither brightness nor identifiable pixels. */
internal class StereoLayer(val depth:FloatArray,val samples:Int,val checkMm:Int,val anchorCount:Int,
                           val baselineMm:Int,val offsetMm:Int,val lens:DepthLens) {
    init { require(depth.size==W*H*16) }
    fun at(u:Float,v:Float):Float {
        val x=((u+.5f)*4).toInt()
        val y=((v+.5f)*4).toInt()
        if(x !in 0 until W*4 || y !in 0 until H*4) return 0f
        return depth[x+y*W*4]
    }
}

/** Fit metric scale and disparity intercept on one part of the native depth
 * lattice, then independently test on withheld pixels. No headset baseline,
 * synchrony, pixel pitch or left-camera origin is assumed to be exact. */
internal object StereoGeometry {
    private const val SW=StereoPair.WIDTH
    private const val SH=StereoPair.HEIGHT
    private val identity=floatArrayOf(1f,0f,0f,0f,1f,0f,0f,0f,1f)
    private data class Fit(val slope:Float,val offset:Float,val dx:Float,val dy:Float,
                           val score:Float,val med:Float,val p70:Float,val n:Int,val focused:Boolean,val mixed:Boolean) {
        // Require improvement on both held-out percentiles and on training.
        fun strongerThan(other:Fit) = med<other.med && p70<other.p70 && score<other.score*.9f
    }
    // Reused by all offsets for a single frame. Never retained across frames.
    private class Scratch {
        val z=FloatArray(5400)
        val px=FloatArray(z.size)
        val group=IntArray(z.size)
        val check=BooleanArray(z.size)
        val a=FloatArray(z.size)
    }
    /** Optional counters only. They never hold frame data or a camera transform. */
    private class Counts {
        var range=0; var smooth=0; var front=0; var projected=0; var valid=0; var near=0
        var train=0; var test=0; var base=-1; var bias=0; var good=0; var cells=0
        var median=-1; var p70=-1; var reason="support"
        var score=Float.MAX_VALUE; var farTest=0; var farGood=0
        val mixed get()=near>=97 && (valid-near)*4>=valid
        fun summary()="range=$range smooth=$smooth front=$front projected=$projected disp=$valid near2400=$near " +
            "train=$train test=$test baseMm=$base biasMilliPx=$bias good=$good cells=$cells " +
            "medianMm=$median p70Mm=$p70 farTest=$farTest farGood=$farGood result=$reason"
    }
    private fun focalFit(raw:FloatArray,lens:DepthLens,k:StereoCamera,d:FloatArray,ox:Float,oy:Float,
                         c:Counts,focus:Boolean,s:Scratch):Fit? {
        val r=k.rotation ?: identity
        val z=s.z; val px=s.px; val group=s.group; val check=s.check; val a=s.a
        var n=0;var m=0
        for(y in 6 until H-6) for(x in 8 until W-8) {
            val p=y*W+x
            val t=raw[p]
            if(t !in .35f..3.2f) continue
            c.range++
            val maxGap=.017f+.023f*t
            if(!(abs(t-raw[p-1])<=maxGap && abs(t-raw[p+1])<=maxGap &&
                 abs(t-raw[p-W])<=maxGap && abs(t-raw[p+W])<=maxGap)) continue
            c.smooth++
            val h=lens.axial(x.toFloat(),y.toFloat(),t)
            val xx=lens.dx(x.toFloat())*h-ox
            val yy=-lens.dy(y.toFloat())*h-oy
            val zz=r[6]*xx+r[7]*yy+r[8]*h
            if(zz !in .34f..3.2f || (k.rotation==null && h<.35f)) continue
            c.front++
            val u=(k.fx*(r[0]*xx+r[1]*yy+r[2]*h)/zz+k.cx+.5f).toInt()
            val v=(k.fy*(r[3]*xx+r[4]*yy+r[5]*h)/zz+k.cy+.5f).toInt()
            if(u !in 4 until SW-4 || v !in 4 until SH-4) continue
            c.projected++
            val value=d[v*SW+u]
            if(value !in .8f..130f || u-value<2f || n>=z.size) continue
            c.valid++
            if(h in .35f..2.4f) c.near++
            z[n]=zz; px[n]=value
            check[n]=(x*5+y*3)%7<2
            group[n]=(u*4/SW)+4*(v*3/SH)
            if(!check[n]) a[m++]=value*zz
            n++
        }
        c.train=m; c.test=n-m
        if(m<70 || n-m<27) return null
        a.sort(0,m)
        val first=a[m/2]
        c.base=(first*1000/k.fx).roundToInt(); c.reason="baseline"
        if(first/k.fx !in .026f.. .124f) return null
        var slope=first;var bias=0f
        // Reweighted regression on inverse depth, retaining scale-only on a flat scene.
        repeat(3) {
            var total=0.0;var sx=0.0;var sy=0.0;var sxx=0.0;var sxy=0.0
            for(i in 0 until n) if(!check[i]) {
                val x=1.0/z[i];val y=px[i]
                val delta=abs(slope*x+bias-y)
                val threshold=.45+.025*y
                if(delta>threshold*3) continue
                val w=min(1.0,threshold*.4/max(.001,delta))
                total+=w;sx+=w*x;sy+=w*y;sxx+=w*x*x;sxy+=w*x*y
            }
            if(total>=45 && sxx*total-sx*sx>.0025*total*total) {
                val f=((sxy*total-sx*sy)/(sxx*total-sx*sx)).toFloat()
                val b=((sy-f*sx)/total).toFloat()
                if(abs(f-first)<.16f*first && abs(b)<1.9f) { slope=f;bias=b }
            }
        }
        c.base=(slope*1000/k.fx).roundToInt(); c.bias=(bias*1000).roundToInt()
        if(slope/k.fx !in .026f.. .124f) return null
        var cells=0;var test=0;var good=0;var cost=0f
        var train=0
        for(i in 0 until n) {
            val dz=if(px[i]-bias>.2f) abs(slope/(px[i]-bias)-z[i]) else 10f
            val scale=.013f+.021f*z[i]
            if(!check[i]) {
                if(!focus || z[i]<=2.4f) {
                    cost+=min(4f,dz/scale)
                    train++
                }
                continue
            }
            // The dense layer ends at 2.4 m. A distant wall can dominate the
            // metric errors even at subpixel disparity noise. Keep the SAME
            // full training fit. Independently check all withheld near rays
            // in metres and require the remote holdout to agree in disparity.
            if(focus && z[i]>2.4f) {
                c.farTest++
                if(abs(slope/z[i]+bias-px[i])<=.45f+.025f*px[i]) c.farGood++
                continue
            }
            a[test++]=dz
            if(dz<=scale) { good++;cells=cells or (1 shl group[i]) }
        }
        c.test=test; c.good=good; c.cells=cells.countOneBits()
        if(focus) {
            c.reason="nearSupport"
            c.train=train
            if(c.train<70 || test<27 || c.farTest<27 || c.farTest*4<n-m) return null
        }
        c.score=cost/train+.9f*(abs(ox)+abs(oy))
        a.sort(0,test)
        val med=a[test/2]
        val p70=a[test*7/10]
        val reason=when {
            focus && c.farGood*100<c.farTest*64 -> "farConflict"
            good*100<test*(if(focus) 85 else 64) -> "inliers"
            cells.countOneBits()<5 -> "coverage"
            med>.036f -> "median"
            p70>.065f -> "p70"
            else -> null
        }
        c.median=(med*1000).roundToInt(); c.p70=(p70*1000).roundToInt()
        c.reason=reason ?: "ok"
        if(reason!=null) return null
        return Fit(slope,bias,ox,oy,c.score,med,p70,c.train+c.test,focus,c.mixed)
    }

    // The inverse projection below uses the transpose. Scaling, shear or an
    // accidental mirror cannot be used as a depth-to-left camera rotation.
    private fun properRotation(r:FloatArray):Boolean {
        for(i in 0..2) for(j in 0..i) {
            val dot=r[3*i]*r[3*j]+r[3*i+1]*r[3*j+1]+r[3*i+2]*r[3*j+2]
            if(abs(dot-(if(i==j) 1f else 0f)) !in 0f.. .002f) return false
        }
        return r[0]*(r[4]*r[8]-r[5]*r[7])+r[1]*(r[5]*r[6]-r[3]*r[8])+
            r[2]*(r[3]*r[7]-r[4]*r[6])>0f
    }

    fun align(frame:DepthFrame,lens:DepthLens,k:StereoCamera,d:FloatArray):StereoLayer? =
        solve(frame,lens,k,d,null)

    /** Same fit, thresholds and output as align. Emits aggregate counts only. */
    fun diagnose(frame:DepthFrame,lens:DepthLens,k:StereoCamera,d:FloatArray,
                 note:(String)->Unit):StereoLayer? = solve(frame,lens,k,d,note)

    private fun solve(frame:DepthFrame,lens:DepthLens,k:StereoCamera,d:FloatArray,
                      note:((String)->Unit)?):StereoLayer? {
        val tag=if(note!=null) "stereo fx=${lens.fx} fy=${lens.fy} radial=${lens.radial} " +
            "invertY=${lens.invertY} rotated=${k.rotation!=null}" else ""
        if(d.size!=SW*SH) { note?.invoke("$tag result=shape size=${d.size}"); return null }
        if(!lens.fx.isFinite() || !lens.fy.isFinite() || lens.fx<=0 || lens.fy<=0) {
            note?.invoke("$tag result=intrinsics"); return null
        }
        val rotation=k.rotation
        if(rotation!=null && !properRotation(rotation)) { note?.invoke("$tag result=rotation"); return null }
        val raw=frame.pixels
        val scratch=Scratch()
        var minCost=Float.MAX_VALUE
        var preferredX=0f; var preferredY=0f; var mixed=false; var recovered=false
        fun attempt(x:Float,y:Float,focus:Boolean=false):Fit? {
            val c=Counts()
            val fit=focalFit(raw,lens,k,d,x,y,c,focus,scratch)
            if(!focus && c.score<minCost) {
                minCost=c.score; preferredX=x; preferredY=y
                mixed=c.mixed
            }
            note?.invoke("$tag dxMm=${(x*1000).roundToInt()} dyMm=${(y*1000).roundToInt()} focus=$focus ${c.summary()}")
            return fit
        }
        // Rectified research recordings supply an optical rotation and share
        // the source optical center. On an HMD, search small lateral offsets.
        var best=attempt(0f,0f)
        if(k.rotation==null) {
            for(x in floatArrayOf(-.048f,-.032f,-.016f,.016f,.032f,.048f)) {
                val fit=attempt(x,0f) ?: continue
                if(fit.score<(best?.score ?: Float.MAX_VALUE)) best=fit
            }
            // If every horizontal candidate failed, retain the training-only
            // optimum for a bounded two-axis check. Do not tune on the holdout.
            val horizontal=preferredX
            val dx=best?.dx ?: 0f
            for(y in floatArrayOf(-.016f,.016f)) {
                val fit=attempt(dx,y) ?: continue
                if(fit.score<(best?.score ?: Float.MAX_VALUE)) best=fit
            }
            recovered=best==null
            if(recovered && horizontal!=0f) {
                for(y in floatArrayOf(-.016f,.016f)) {
                    val fit=attempt(horizontal,y) ?: continue
                    if(fit.score<(best?.score ?: Float.MAX_VALUE)) best=fit
                }
            }
            // Only one near-field check, on the training winner. No lens,
            // rotation, scale or intercept is fitted to the held-out samples.
            if(best==null && mixed) best=attempt(preferredX,preferredY,true)
        }
        val fit=best ?: run { note?.invoke("$tag result=noFit sites=0"); return null }
        // The far wall can hide an incorrect vertical FoV. Challenge only
        // mixed-depth HMD views and the two new recovery paths, at the same
        // offset. Never substitute the competing lens for the room lens.
        if(k.rotation==null && (recovered || fit.mixed)) {
            val other=when {
                lens.fx==57f && lens.fy==57f -> lens.copy(fx=57.05f,fy=64f)
                lens.fx==57.05f && lens.fy==64f -> lens.copy(fx=57f,fy=57f)
                else -> null
            }
            if(other!=null) {
                val checks=Counts()
                val primary=if(fit.mixed && !fit.focused)
                    focalFit(raw,lens,k,d,fit.dx,fit.dy,checks,true,scratch) else fit
                val rival=Counts()
                val alt=focalFit(raw,other,k,d,fit.dx,fit.dy,rival,fit.mixed,scratch)
                val conflict=when {
                    alt==null -> false
                    primary==null -> recovered || checks.reason!="nearSupport"
                    recovered -> !primary.strongerThan(alt)
                    else -> alt.strongerThan(primary)
                }
                note?.invoke("$tag otherFy=${other.fy} recovered=$recovered mixed=${fit.mixed} " +
                    "primaryMm=${primary?.let { (it.med*1000).roundToInt() } ?: -1} " +
                    "otherMedianMm=${rival.median} otherP70Mm=${rival.p70} otherFit=${rival.reason} conflict=$conflict")
                if(conflict) { note?.invoke("$tag result=lensConflict sites=0"); return null }
            }
        }
        val r=k.rotation ?: identity
        val hi=FloatArray(W*H*16)
        val low=FloatArray(raw.size)
        for(i in raw.indices) if(raw[i] in .35f..3.3f) low[i]=lens.axial((i%W).toFloat(),(i/W).toFloat(),raw[i])
        var sites=0
        var valid=0; var leftRange=0; var range=0; var inside=0; var visible=0
        var supported=0; var weighted=0; var verified=0
        for(y in 2 until SH-2) for(x in 2 until SW-2) {
            val disparity=d[y*SW+x]
            if(disparity !in .8f..130f || disparity>=x-1 || disparity-fit.offset<.2f) continue
            valid++
            val zz=fit.slope/(disparity-fit.offset)
            if(zz !in .345f..2.55f) continue
            leftRange++
            val xx=(x-k.cx)*zz/k.fx
            val yy=(y-k.cy)*zz/k.fy
            val z=r[2]*xx+r[5]*yy+r[8]*zz
            if(z !in .35f..2.4f) continue
            range++
            val u=lens.u(r[0]*xx+r[3]*yy+r[6]*zz+fit.dx,z)
            val v=lens.v(-(r[1]*xx+r[4]*yy+r[7]*zz+fit.dy),z)
            val ax=(u+.5f).toInt();val ay=(v+.5f).toInt()
            if(ax !in 2 until W-2 || ay !in 2 until H-2) continue
            inside++
            val center=ay*W+ax
            val tol=.012f+.012f*z
            val rawCenter=low[center]
            // A far background prediction cannot displace a closer observed
            // surface except on the last half-pixel of a measured silhouette.
            if(rawCenter>0f && z>rawCenter+.05f && abs(u-ax)<.29f && abs(v-ay)<.29f) continue
            visible++
            var support=0;var weight=0f;var diff=0f
            for(j in -1..1) for(i in -1..1) {
                val delta=low[center+j*W+i]-z
                if(abs(delta)>tol*1.65f) continue
                val a=u-ax-i;val b=v-ay-j
                val w=1f/(.4f+a*a+b*b)
                support++;weight+=w;diff+=delta*w
            }
            if(support<2) continue
            supported++
            if(weight<.84f) continue
            weighted++
            if(abs(diff/weight)>.013f+.011f*z) continue
            verified++
            val value=z+(diff/weight*.45f).coerceIn(-.010f,.010f)
            val ix=((v+.5f)*4).toInt()*W*4+((u+.5f)*4).toInt()
            if(hi[ix]==0f) sites++
            if(hi[ix]==0f || value<hi[ix]) hi[ix]=value
        }
        note?.invoke("$tag dxMm=${(fit.dx*1000).roundToInt()} dyMm=${(fit.dy*1000).roundToInt()} " +
            "dense=$valid leftRange=$leftRange range=$range inside=$inside visible=$visible " +
            "support=$supported weighted=$weighted verified=$verified sites=$sites result=${if(sites<480) "sites" else "ok"}")
        if(sites<480) return null
        return StereoLayer(hi,sites,(fit.med*1000).roundToInt(),fit.n,
            (1000*fit.slope/k.fx).roundToInt(),(fit.dx*1000).roundToInt(),lens)
    }
}
