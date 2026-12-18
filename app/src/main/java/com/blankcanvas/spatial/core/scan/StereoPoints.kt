package com.blankcanvas.spatial.core.scan

import kotlin.math.*
import com.blankcanvas.spatial.core.scan.DepthFrame.Companion.H
import com.blankcanvas.spatial.core.scan.DepthFrame.Companion.W

/** No image or timestamp reaches this object. Rays refer to the rectified left
 * camera only. They never replace the independent depth lens or add new surfaces. */
internal class StereoPoints private constructor(
    private val x:FloatArray,private val y:FloatArray,private val z:FloatArray,
    val digest:Int,val valid:Int
) {
    companion object {
        const val WIDTH=640
        const val HEIGHT=480
        const val COUNT=512
        // Broad validation grid, plus a denser strip around the aiming reticle.
        fun sites()=FloatArray(COUNT*2).also { uv ->
            for(i in 0 until COUNT) {
                val j=i-280
                uv[i*2]=if(j<0) 35f+(i%20)*30f else 320f+(j%29-14)*4f
                uv[i*2+1]=if(j<0) 45f+(i/20)*30f else 226f+(j/29)*4f
            }
        }

        fun decode(matrix:FloatArray,points:FloatArray):StereoPoints? {
            if(matrix.size!=9 || points.size!=COUNT*3 || matrix.any { !it.isFinite() }) return null
            val fx=matrix[0];val fy=matrix[4];val cx=matrix[2];val cy=matrix[5]
            if (fx !in 90f..1300f || fy !in 90f..1300f || cx !in 120f..520f || cy !in 90f..390f ||
                abs(matrix[8]-1f)>.01f || abs(matrix[1])+abs(matrix[3])>.05f) return null
            val uv=sites()
            val x=FloatArray(COUNT);val y=FloatArray(COUNT);val z=FloatArray(COUNT)
            var valid=0
            for(i in 0 until COUNT) {
                val depth=abs(points[3*i+2])
                if(depth !in .35f..5.4f) continue
                val dx=(uv[2*i]-cx)/fx
                val dy=(cy-uv[2*i+1])/fy
                val ex=abs(points[3*i]/depth)-abs(dx)
                val ey=abs(points[3*i+1]/depth)-abs(dy)
                if(!ex.isFinite() || !ey.isFinite() || ex*ex+ey*ey>.0016f) continue
                x[i]=dx;y[i]=dy;z[i]=depth
                valid++
            }
            return if(valid<96) null else StereoPoints(x,y,z,z.contentHashCode(),valid)
        }
    }

    /** Compare with a second set of rays after estimating a robust axial offset.
     * Large parallax, unsynchronized frames and unknown scale fail closed. Any
     * correction has a 4 mm cap and applies only to measured matching pixels. */
    fun corroborate(depth:FloatArray,lens:DepthLens):Int {
        val samples=FloatArray(COUNT)
        val index=IntArray(COUNT){-1}
        val offsets=FloatArray(COUNT)
        var train=0;var cells=0
        for(i in 0 until COUNT) {
            if(z[i]<=0f) continue
            val u=lens.u(x[i],1f).roundToInt();val v=lens.v(y[i],1f).roundToInt()
            if(u !in 2 until W-2 || v !in 2 until H-2) continue
            val j=v*W+u
            val d=abs(depth[j])
            if(d<=0f) continue
            val delta=d-z[i]
            if(!delta.isFinite()) continue
            offsets[i]=delta;index[i]=j
            if(i<280 && i%2==0 && abs(delta)<.11f) {
                samples[train++]=delta
                cells=cells or (1 shl (v*4/H*5+u*5/W))
            }
        }
        if(train<42 || cells.countOneBits()<6) return 0
        samples.sort(0,train)
        val correction=samples[train/2]
        if(abs(correction)>.055f) return 0
        var check=0;var good=0
        var near=6f;var far=0f
        for(i in 1 until 280 step 2) if(index[i]>=0) {
            check++
            if(abs(offsets[i]-correction)<.033f) {
                good++
                near=min(near,z[i]);far=max(far,z[i])
            }
        }
        if(good<40 || good*100<check*75 || far-near<.24f) return 0
        val sums=FloatArray(depth.size);val counts=IntArray(depth.size)
        for(i in 0 until COUNT) {
            val j=index[i]
            if(j<0 || depth[j]<=0f) continue
            val delta=correction-offsets[i]
            if(abs(delta)>.016f) continue
            sums[j]+=delta
            counts[j]++
        }
        var used=0
        for(j in depth.indices) if(counts[j]>0) {
            depth[j]+=(sums[j]/counts[j]*.28f).coerceIn(-.004f,.004f)
            used++
        }
        return used
    }
}
