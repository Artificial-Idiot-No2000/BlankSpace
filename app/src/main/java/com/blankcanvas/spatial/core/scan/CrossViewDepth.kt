package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.SpatialMeshChunkData
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.scan.DepthFrame.Companion.W
import com.blankcanvas.spatial.core.scan.DepthFrame.Companion.H
import kotlin.math.*

/** Build one bounded, paintable patch directly from two translated depth views.
 * The SDK is only a veto mask. An SDK triangle (including an opening) in either
 * projection keeps its own paint identity. Never join two unobserved boundaries.
 */
internal object CrossViewDepth {
    const val ID="depth_pair"
    const val LOCAL_PREFIX="depth_focus_"
    fun isDepth(id:String)=id==ID || id.startsWith(LOCAL_PREFIX)
    private const val MAX_FACES=11500
    private data class Pairing(val a:Int,val b:Int,val priority:Float)
    internal data class Match(val lens:DepthLens,val count:Int,val good:Int,val cells:Int,
                             val median:Int,val upper:Int,val score:Int) {
        val reliable get()=count>=180 && cells>=8 && good*100>=count*70 && median<=20 && upper<=40
    }

    private fun pairs(frames:List<DepthFrame>,limit:Int=3):List<Pairing> {
        val list=mutableListOf<Pairing>()
        for(i in frames.indices) for(j in i+1 until frames.size) {
            if(frames[i].referenceOnly || frames[j].referenceOnly) continue
            val a=frames[i].pose
            val b=frames[j].pose
            val baseline=b.eye-a.eye
            val dot=a.forward.dot(b.forward)
            val lateral=baseline.cross(a.forward).length()
            if (abs(b.ms-a.ms)<550 || dot<.65f || baseline.length() !in .13f..1.1f || lateral<.105f) continue
            list+=Pairing(i,j,dot-abs(lateral-.32f)*.56f)
        }
        return list.sortedByDescending { it.priority }.take(limit)
    }

    /** Projective consistency, sampled at different sites from those used to tune the lens. */
    internal fun measure(a:DepthFrame,b:DepthFrame,lens:DepthLens,offset:Int):Match {
        val errors=IntArray(1400)
        var count=0;var good=0;var cells=0
        var near=10f;var far=0f
        fun check(from:DepthFrame,to:DepthFrame) {
            val target=to.pose
            val t=to.pixels
            for (v in 9+offset until H-9 step 5) for (u in 9+offset until W-9 step 5) {
                val range=from.pixels[v*W+u]
                if (!DepthFrame.usable(range)) continue
                val z=lens.axial(u.toFloat(),v.toFloat(),range)
                val d=lens.point(from.pose,u.toFloat(),v.toFloat(),z)-target.eye
                val q=target.forward.dot(d)
                if(q !in .42f..4.5f) continue
                val x=lens.u(target.right.dot(d),q)
                val y=lens.v(target.up.dot(d),q)
                if(x !in 5f..W-6f || y !in 5f..H-6f) continue
                val k=y.toInt()*W+x.toInt()
                val p=t[k];val r=t[k+1];val s=t[k+W];val m=t[k+W+1]
                if(!DepthFrame.usable(p) || !DepthFrame.usable(r) ||
                    !DepthFrame.usable(s) || !DepthFrame.usable(m)) continue
                if(maxOf(p,r,s,m)-minOf(p,r,s,m)>.024f+.049f*q) continue
                val dx=x-x.toInt();val dy=y-y.toInt()
                val length=((1f-dx)*p+dx*r)*(1f-dy)+((1f-dx)*s+dx*m)*dy
                val err=abs(lens.axial(x,y,length)-q)
                errors[count++]=(err*1000).roundToInt()
                if (err<.016f+.011f*q) {
                    near=min(near,q);far=max(far,q)
                    good++
                    cells=cells or (1 shl (v*4/H*5+u*5/W))
                }
            }
        }
        check(a,b);check(b,a)
        if(count<180 || far-near<.21f)
            return Match(lens,count,0,0,9999,9999,Int.MAX_VALUE)
        errors.sort(0,count)
        val median=errors[count/2]
        val upper=errors[count*3/4]
        val score=median*5+min(upper,250)*2+(count-good)*230/count
        return Match(lens,count,good,cells.countOneBits(),median,upper,score)
    }

    /** Independent optical verification for a user-confirmed local preview.
     * Never auto-lock from this result. Relative agreement cannot exclude a
     * shared world offset. Require a connected three-view subset, a meaningful
     * lens margin, and the same lens on withheld samples. */
    fun localLens(frames:List<DepthFrame>,tick:()->Unit={},report:(String)->Unit={}):DepthLens? {
        if(frames.size !in 3..DepthBursts.MAX_VIEWS || frames.first().referenceOnly) return null
        val candidates=pairs(frames,48).sortedByDescending { it.a==0 || it.b==0 }
            .filterNot { frames[it.a].pixels.contentEquals(frames[it.b].pixels) }.take(6)
        if(candidates.size<2 || candidates.none { it.a==0 }) return null
        data class Score(val lens:DepthLens,val links:Int,val cost:Int)
        val scores=ArrayList<Score>()
        for(lens in DepthRegistration.candidates) {
            tick()
            var connected=1L
            var cost=0;var links=0
            val edges=ArrayList<Pairing>()
            for(pair in candidates) {
                val a=frames[pair.a];val b=frames[pair.b]
                val fit=measure(a,b,lens,0)
                if(!fit.reliable) continue
                if(!measure(a,b,lens,2).reliable) continue
                cost+=fit.score
                links++
                edges.add(pair)
            }
            if(links<2) continue
            repeat(edges.size) {
                for(e in edges) {
                    val pair=(1L shl e.a) or (1L shl e.b)
                    if(connected and pair!=0L) connected=connected or pair
                }
            }
            if(connected.countOneBits()>=3) scores+=Score(lens,links,cost/links+(candidates.size-links)*17)
        }
        val best=scores.minByOrNull { it.cost } ?: return null
        if(scores.any { it!==best && it.cost<best.cost+9 &&
                (it.lens.radial!=best.lens.radial || it.lens.invertY!=best.lens.invertY ||
                    abs(it.lens.fx-best.lens.fx)>3f || abs(it.lens.fy-best.lens.fy)>3f) }) return null
        report("depthRelative links=${best.links} candidates=${candidates.size} score=${best.cost} previewOnly=true")
        return best.lens
    }

    fun reconstruct(frames:List<DepthFrame>, masks:List<DepthReference>,
                    lens:DepthLens?,limit:Int,report:(String)->Unit={}):SpatialMeshChunkData? {
        if (limit<120 || frames.size<2 || frames.size!=masks.size) return null
        for (pair in pairs(frames)) {
            val a=frames[pair.a];val b=frames[pair.b]
            if(a.pixels.contentEquals(b.pixels)) continue
            val options=(if(lens!=null) listOf(lens) else DepthRegistration.candidates)
                .map { measure(a,b,it,0) }.sortedBy { it.score }
            val best=options.first()
            if (!best.reliable) continue
            // Refuse ambiguous calibration. For instance a sideways sweep along
            // a flat wall cannot resolve a vertical flip or the vertical focal length.
            if (options.drop(1).any { it.score<best.score+12 && (
                    it.lens.radial!=best.lens.radial || it.lens.invertY!=best.lens.invertY ||
                    abs(it.lens.fx-best.lens.fx)>3f || abs(it.lens.fy-best.lens.fy)>3f) }) continue
            val hold=measure(a,b,best.lens,2)
            report("depthPair samples=${hold.count} good=${hold.good} cells=${hold.cells} " +
                "medianMm=${hold.median} p75Mm=${hold.upper} accepted=${hold.reliable}")
            if (!hold.reliable) continue
            val first=DepthSurface.build(a,best.lens)
            val second=DepthSurface.build(b,best.lens)
            val patch=consensus(first,second,masks[pair.a],masks[pair.b],limit)
            if(patch!=null) return patch
        }
        return null
    }

    /** Candidate edges in the observation graph must pass on independent pixels.
     * For scans with a world reference, allow a narrower depth span while still
     * requiring translation, overlap, and bidirectional reprojection. */
    fun supports(a:DepthFrame,b:DepthFrame,lens:DepthLens):Boolean {
        if (a.referenceOnly || b.referenceOnly || abs(a.pose.ms-b.pose.ms)<420L ||
            a.pose.forward.dot(b.pose.forward)<.55f) return false
        val delta=b.pose.eye-a.pose.eye
        if (delta.lengthSquared() !in .0081f..1.44f ||
            delta.cross(a.pose.forward).lengthSquared()<.0064f || a.pixels.contentEquals(b.pixels)) return false
        val fit=measure(a,b,lens,0)
        return fit.reliable && measure(a,b,lens,2).reliable
    }

    private fun consensus(a:DepthSurface,b:DepthSurface,am:DepthReference,bm:DepthReference,
                          limit:Int):SpatialMeshChunkData? {
        val allowed=BooleanArray(W*H)
        val points=a.xyz
        val lens=a.lens
        // Do not alter the original samples until all projections are checked.
        val adjusted=FloatArray(W*H)
        // Bound the field, not the draw order, so one broad surface cannot
        // consume the room budget or be truncated in the middle of a triangle.
        val scale=min(1f,sqrt(limit/5700f))
        val rx=44f*scale;val ry=39f*scale
        for(v in 9 until H-9) for(u in 9 until W-9) {
            val left=(u-DepthFrame.CX)/rx;val top=(v-DepthFrame.CY)/ry
            if(left*left+top*top>1f) continue
            val i=v*W+u
            val x=lens.dx(u.toFloat());val y=lens.dy(v.toFloat())
            if(abs(x)>.99f || abs(y)>.78f) continue
            val p=Vec3f(points[i*3],points[i*3+1],points[i*3+2])
            val ray=p-a.eye.eye
            val z=ray.dot(a.eye.forward)
            if(z !in .48f..3.5f || !am.admits(x,y,z,false)) continue
            val d=p-b.eye.eye
            val q=d.dot(b.eye.forward)
            if(q !in .45f..3.6f) continue
            val bx=b.eye.right.dot(d)/q
            val by=b.eye.up.dot(d)/q
            if(abs(bx)>.99f || abs(by)>.78f || !bm.admits(bx,by,q,false)) continue
            val s=lens.u(bx,1f);val t=lens.v(by,1f)
            val sample=b.sample(s,t)
            val delta=sample-q
            if(abs(delta)>.011f+.009f*q) continue
            val step=.02f+.047f*q
            if(abs(sample-b.sample(s+1f,t))>step || abs(sample-b.sample(s-1f,t))>step ||
               abs(sample-b.sample(s,t+1f))>step || abs(sample-b.sample(s,t-1f))>step) continue
            val cos=ray.dot(d)/sqrt(ray.lengthSquared()*d.lengthSquared())
            if (cos !in .72f..0.9996f) continue
            val axis=ray.dot(b.eye.forward)
            if(axis<.60f*z) continue
            adjusted[i]=delta*.5f/axis
            allowed[i]=true
        }

        // Connected components on retained triangles. Prefer a whole island to
        // clipping by triangle order. Drop isolated returns and oversized patches.
        val parent=IntArray(W*H){-1}
        fun root(start:Int):Int {
            var i=start
            while(parent[i]>=0) i=parent[i]
            var j=start
            while(j!=i) { val next=parent[j];parent[j]=i;j=next }
            return i
        }
        fun unite(i:Int,j:Int) {
            var r=root(i);var s=root(j)
            if(r==s) return
            if(parent[r]>parent[s]) { val tmp=s;s=r;r=tmp }
            parent[r]+=parent[s]
            parent[s]=r
        }
        val tris=a.triangles
        val live=IntArray(tris.size)
        var count=0
        for(k in tris.indices step 3) {
            val i=tris[k];val j=tris[k+1];val m=tris[k+2]
            if(!allowed[i] || !allowed[j] || !allowed[m]) continue
            unite(i,j);unite(i,m)
            live[count++]=i;live[count++]=j;live[count++]=m
        }
        if (count<300) return null
        val faces=IntArray(W*H)
        for(k in 0 until count step 3) faces[root(live[k])]++
        val keep=BooleanArray(W*H)
        var room=limit;var total=0
        for(r in faces.indices.filter { faces[it]>=90 }.sortedByDescending { faces[it] }) {
            if(-parent[r]>room || total+faces[r]>MAX_FACES) continue
            keep[r]=true
            room+=parent[r];total+=faces[r]
        }
        if (total<100) return null
        val selected=IntArray(total*3)
        var out=0
        for(k in 0 until count step 3) if(keep[root(live[k])]) {
            selected[out++]=live[k];selected[out++]=live[k+1];selected[out++]=live[k+2]
        }
        for(i in allowed.indices) if(allowed[i] && keep[root(i)]) {
            val origin=a.eye.eye
            points[i*3]+=(points[i*3]-origin.x)*adjusted[i]
            points[i*3+1]+=(points[i*3+1]-origin.y)*adjusted[i]
            points[i*3+2]+=(points[i*3+2]-origin.z)*adjusted[i]
        }
        return a.patch(ID,selected)
    }
}
