package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.scan.DepthFrame.Companion.H
import com.blankcanvas.spatial.core.scan.DepthFrame.Companion.W
import kotlin.math.*

/** Reduce uncorrelated noise within a measured layer. Only opposing samples
 * can vote: the inverse depth of a plane is affine in image space. The input
 * is already masked, so neither absent nor protected rays can acquire depth.
 * Never use an estimate from an earlier pixel as a new observation. */
internal object DepthDenoise {
    /** Use the whole field to distinguish noisy measurements from the
     * expected curvature of a small subject. Both signs contain range,
     * but only a positive site may be modified. */
    fun noisy(depth:FloatArray):Boolean {
        var total=0
        var rough=0
        for(y in 6 until H-6 step 3) for(x in 6 until W-6 step 3) {
            val i=y*W+x
            val center=abs(depth[i])
            if(center<=0f) continue
            val a=abs(depth[i-1]);val b=abs(depth[i+1])
            if(a<=0f || b<=0f || abs(center-a)>.08f || abs(center-b)>.08f) continue
            total++
            if(abs(center-2f*a*b/(a+b))>.012f) rough++
        }
        return total>=96 && rough*100>total*34
    }

    fun filter(depth:FloatArray) {
        val src=depth.copyOf()
        val pairs=intArrayOf(1,W,W-1,W+1)
        val votes=FloatArray(pairs.size)
        for(y in 5 until H-5) for(x in 5 until W-5) {
            val i=y*W+x
            val center=src[i]
            if(center<=0f) continue
            var count=0
            val limit=.037f+.018f*center
            for(offset in pairs) {
                val a=src[i-offset]
                val b=src[i+offset]
                if(a<=0f || b<=0f || abs(a-center)>limit || abs(b-center)>limit ||
                    abs(a-b)>.028f+.035f*center) continue
                val estimate=2f*a*b/(a+b)
                if(abs(estimate-center)<.042f) votes[count++]=estimate
            }
            if(count<2) continue
            votes.sort(0,count)
            val median=(votes[(count-1)/2]+votes[count/2])*.5f
            if(abs(median-center)<.004f) continue
            var sum=center
            var weight=1
            for(k in 0 until count) if(abs(votes[k]-median)<.018f) {
                sum+=votes[k]
                weight++
            }
            if(weight>=3) depth[i]=sum/weight
        }
    }
}
