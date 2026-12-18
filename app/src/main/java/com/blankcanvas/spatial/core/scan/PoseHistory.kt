package com.blankcanvas.spatial.core.scan

/** Arrival timestamps are not exposure timestamps. Keep only a short motion
 * history and reject a read spanning a swing even if its endpoints coincide. */
internal class PoseHistory {
    private val recent=ArrayDeque<DepthPose>(32)

    @Synchronized fun record(p:DepthPose?) {
        if(p==null || !p.valid()) { recent.clear(); return }
        val last=recent.lastOrNull()
        if(last!=null && (p.ms<last.ms || p.ms-last.ms>240L)) recent.clear()
        if(recent.size==32) recent.removeFirst()
        recent.addLast(p)
    }

    @Synchronized fun still(start:Long,end:Long,anchor:DepthPose):Boolean {
        if(end-start !in 0L..165L || start-anchor.ms !in 0..120) return false
        for(p in recent) {
            if(p.ms<start-105 || p.ms>end) continue
            if(!p.near(anchor,.018f,.99975f)) return false
        }
        return true
    }
}
