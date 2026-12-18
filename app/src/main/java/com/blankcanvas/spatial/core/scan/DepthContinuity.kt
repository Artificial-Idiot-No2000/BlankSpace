package com.blankcanvas.spatial.core.scan

import kotlin.math.abs

/**
 * When tracking is intermittent, other foreground readbacks can veto the
 * pixels of ONE tracked observation. They never contribute a position, depth,
 * pose or independent view. A surviving sample still requires a strong SDK
 * reference and can never be used to fill unobserved space.
 */
internal class DepthContinuity {
    private data class Reading(val time:Long,val hash:Int,val pixels:FloatArray)
    private val history=ArrayDeque<Reading>(5)
    private var interrupted=false
    private var lastTracked:DepthPose?=null
    var pending:DepthFrame?=null
        private set
    var peakAgreement=0
        private set

    fun pause() { interrupted=true }

    fun clear() {
        history.clear()
        lastTracked=null
        interrupted=false
        pending=null
    }

    fun read(time:Long,pixels:FloatArray,pose:DepthPose?) {
        if(pixels.size!=DepthFrame.COUNT || pending!=null) return
        if(pose!=null) {
            if(!pose.valid() || time-pose.ms !in 0..175) return
            if(lastTracked?.near(pose,.026f,.9994f)==false) clear()
            lastTracked=pose
        } else pause()
        while(history.isNotEmpty() && time-history.first().time>25000) history.removeFirst()
        val hash=pixels.contentHashCode()
        if (history.any { it.hash==hash } || history.lastOrNull()?.let { time-it.time<80 }==true) return
        if (pose!=null && interrupted && history.size>=2) {
            val previous=history[history.lastIndex].pixels
            val earlier=history[history.lastIndex-1].pixels
            val checked=FloatArray(pixels.size)
            var valid=0;var kept=0;var cells=0;var edges=0;var edgeMatches=0
            var lo=10f;var hi=0f
            for (i in pixels.indices) {
                val z=pixels[i]
                if(!DepthFrame.usable(z)) continue
                valid++
                val left=if(i%DepthFrame.W==0) z else pixels[i-1]
                val edge=DepthFrame.usable(left) && abs(z-left)>.06f+.04f*z
                if(edge) edges++
                val a=previous[i];val b=earlier[i]
                if(!DepthFrame.usable(a) || !DepthFrame.usable(b)) continue
                val tolerance=.017f+.016f*z
                if(abs(z-a)>tolerance || abs(z-b)>tolerance) continue
                if(edge && abs(previous[i-1]-left)<tolerance && abs(earlier[i-1]-left)<tolerance) edgeMatches++
                val u=i%DepthFrame.W;val v=i/DepthFrame.W
                cells=cells or (1 shl (v*4/DepthFrame.H*5+u*5/DepthFrame.W))
                lo=minOf(lo,z);hi=maxOf(hi,z)
                checked[i]=z
                kept++
            }
            val agreement=100*kept/maxOf(1,valid)
            peakAgreement=maxOf(peakAgreement,agreement)
            if(agreement>=83 && kept>=DepthFrame.COUNT/2 && cells.countOneBits()>=12 &&
                hi-lo>.32f && edges>=40 && edgeMatches*2>=edges) {
                pending=DepthFrame(pose,checked,referenceOnly=true)
                history.clear()
                return
            }
        }
        if(history.size==5) history.removeFirst()
        history.addLast(Reading(time,hash,pixels))
    }
}
