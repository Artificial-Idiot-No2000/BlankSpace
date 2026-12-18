package com.blankcanvas.spatial.probe

import com.blankcanvas.spatial.core.scan.*
import kotlin.math.*

/** Compare only aggregate residuals in memory. Neither images nor camera pose
 * values are exported. Treat white-room agreement separately from repeatability. */
internal object TemporalProbe {
    private const val W=DepthFrame.W
    private const val H=DepthFrame.H
    private data class PairStats(val med:Int,val p75:Int,val near:Int,val far:Int,val used:Int)
    private fun compare(a:FloatArray,b:FloatArray,dx:Int=0,dy:Int=0,stride:Int=2):PairStats {
        val e=IntArray(W*H)
        var size=0;var near=0;var far=0
        for(v in 6 until H-6 step stride) for(u in 6 until W-6 step stride) {
            val x=a[v*W+u];val y=b[(v+dy)*W+u+dx]
            if(!DepthFrame.usable(x) || !DepthFrame.usable(y)) continue
            val mm=(abs(x-y)*1000).roundToInt()
            e[size++]=mm
            if(mm<=40) near++
            if(mm>=250) far++
        }
        if(size<40) return PairStats(-1,-1,0,0,0)
        e.sort(0,size)
        return PairStats(e[size/2],e[size*3/4],near*100/size,far*100/size,size)
    }

    fun measure(frames:List<DepthFrame>,ref:DepthReference,origin:DepthFrame,note:(String)->Unit) {
        val stable=frames.filter { it.pose.near(origin.pose,.008f,.99994f) }
        note("temporal tracked=${frames.size} steady=${stable.size} " +
            "spanMs=${if(stable.isEmpty()) 0 else stable.last().pose.ms-stable.first().pose.ms}")
        if(stable.size<3) return
        val tail=stable.last()
        val prior=DepthLens()
        for ((i,frame) in stable.withIndex()) {
            val previous=stable[max(0,i-1)]
            val p=compare(frame.pixels,previous.pixels)
            val z=compare(frame.pixels,tail.pixels)
            val target=DepthRegistration.confirm(frame,ref,prior)
            var best=p.med;var jump=0
            if(p.med>25) for(y in -3..3) for(x in -3..3) {
                val q=compare(frame.pixels,previous.pixels,x,y,5)
                if(q.med in 0 until best) { best=q.med;jump=x*x+y*y }
            }
            note("series frame=$i gapMs=${frame.pose.ms-previous.pose.ms} medMm=${p.med} p75Mm=${p.p75} " +
                "nearPct=${p.near} farPct=${p.far} bestMm=$best shiftSq=$jump lastMm=${z.med} " +
                "roomMm=${target.medianMm} room75Mm=${target.p75Mm} enough=${target.enough}")
        }
        // Max-min over a long sequence is very sensitive to a single bad read.
        // Report median absolute deviation and the survival of short bursts too.
        for(span in intArrayOf(3,5,7,9,15)) {
            if(span>stable.size) continue
            val work=FloatArray(span)
            val dispersion=IntArray(W*H)
            val output=FloatArray(W*H)
            var sites=0;var all=0;var kept=0;var wide=0
            for(i in 0 until W*H) {
                var count=0
                for(j in stable.size-span until stable.size) {
                    val v=stable[j].pixels[i]
                    if(DepthFrame.usable(v)) work[count++]=v
                }
                if(count<span) continue
                work.sort(0,count)
                val z=work[count/2]
                val limit=.019f+z*.019f
                if(work[count-1]-work[0]<limit) all++
                if(work[count-1]-work[0]>.40f) wide++
                for(j in 0 until count) work[j]=abs(work[j]-z)
                work.sort(0,count)
                dispersion[sites++]=(work[count/2]*1000).roundToInt()
                if(work[count/2]<limit*.5f) { output[i]=z;kept++ }
            }
            if (sites<120) continue
            dispersion.sort(0,sites)
            val target=DepthRegistration.confirm(origin.copy(pixels=output),ref,prior)
            note("stability n=$span sites=$sites all=$all majority=$kept wide=$wide " +
                "madMm=${dispersion[sites/2]} mad75Mm=${dispersion[sites*3/4]} " +
                "roomMm=${target.medianMm} room75Mm=${target.p75Mm} enough=${target.enough}")
        }
    }
}
