package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.SpatialMeshChunkData
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.scan.DepthFrame.Companion.H
import com.blankcanvas.spatial.core.scan.DepthFrame.Companion.W
import kotlin.math.*

internal enum class DetailMode { ROOM, TARGET, WALK, ITEM;
    val continuous get()=this==WALK || this==ITEM
    val local get()=this==TARGET || this==ITEM
}

internal data class VolumeResult(
    val patch:SpatialMeshChunkData?=null,
    val connected:Int=0,
    val gridMm:Int=0,
    val seeds:Int=0,
    val blocked:Int=0,
    val rejected:Int=0,
    val components:Int=0,
    val flat:Int=0,
    val relative:Boolean=false,
    val stereoSites:Int=0,
    val focus:Boolean=false,
    val itemObstructed:Boolean=false
)

/** Sparse projective TSDF. Each active tile owns its cells and evaluates a halo
 * of one sample, at identical integer grid coordinates across tile boundaries.
 * Working storage is independent of the room's bounding box. No GPU readback. */
internal object DepthVolume {
    internal const val SIDE=7
    private const val MAX_TILES=1600
    private const val RADIUS=.62f
    private const val STEP_MAX=.046f
    private const val BITS=20
    private const val BIAS=1 shl (BITS-1)
    private const val MASK=(1L shl BITS)-1
    private const val Y=1L shl BITS
    private const val Z=1L shl (2*BITS)
    internal fun key(x:Int,y:Int,z:Int)=
        (x+BIAS).toLong()+Y*(y+BIAS)+Z*(z+BIAS)
    internal fun coord(k:Long,axis:Int)=((k ushr (axis*BITS)) and MASK).toInt()-BIAS

    /** Identify the first subject once, in world coordinates. Later head motion
     * does not drag the selection along. An empty reticle must not scan the wall. */
    fun target(frame:DepthFrame,lens:DepthLens):Vec3f? {
        val depths=FloatArray(16)
        var n=0
        for (v in H/2-2..H/2+1) for (u in W/2-2..W/2+1) {
            val d=frame.pixels[v*W+u]
            if(d in .42f..3.1f) depths[n++]=lens.axial(u.toFloat(),v.toFloat(),d)
        }
        if (n<4) return null
        depths.sort(0,n)
        val depth=depths[n/2]
        if ((0 until n).count { abs(depth-depths[it])<.065f }*2<=n) return null
        return frame.pose.eye+frame.pose.forward*depth
    }

    /** A tabletop sweep is allowed to start with a blank reticle or a desk
     * edge. Pick an actual measured ray close to the centre of the sweep.
     * This only positions the search window. It supplies no surface votes.
     * TARGET scans still use their original, fixed first-ray selection. */
    fun deskAim(frames:List<DepthFrame>,lens:DepthLens):Pair<DepthFrame,Vec3f>? {
        val observations=ArrayList<Pair<DepthFrame,Vec3f>>()
        for(f in frames.take(60)) {
            if(f.referenceOnly || !f.pose.valid() || f.pose.forward.y>-.22f) continue
            var aim=target(f,lens)
            if(aim==null || aim.distanceSquaredTo(f.pose.eye)>1.58f) {
                // Same near-range coverage as the burst gate. Missing pixels
                // in the central 4 x 4 often occur on dark or shiny surfaces.
                val window=FloatArray(144)
                var n=0
                for(y in 58..69) for(x in 74..85) {
                    val z=f.pixels[y*W+x]
                    if(z in .35f..1.25f) window[n++]=lens.axial(x.toFloat(),y.toFloat(),z)
                }
                if(n<20) continue
                window.sort(0,n)
                val d=window[n/2]
                if((0 until n).count { abs(window[it]-d)<.085f }<n/2) continue
                aim=f.pose.eye+f.pose.forward*d
            }
            observations.add(f to aim)
        }
        if(observations.isEmpty()) return null
        val first=observations.first()
        if(observations.all { it.second.distanceSquaredTo(first.second)<.0064f }) return first
        return observations.minBy { (_,p) ->
            var cost=0f
            for((_,q) in observations) cost+=min(.30f,sqrt(p.distanceSquaredTo(q)))
            cost
        }
    }

    private class Projection(view:ScanView,val lens:DepthLens,val links:Long,val bit:Long,
                             canAddFront:Boolean,focus:Vec3f?) {
        val pose=view.frame.pose
        val eye=pose.eye
        val forward=pose.forward
        val up=pose.up
        val right=pose.right
        val scaleY=if(lens.invertY) lens.fy else -lens.fy
        // Signed permission. A negative depth can occlude a point but cannot
        // create a new one. A valid measured zero is never synthesized.
        val depth=FloatArray(W*H)
        val guard=java.util.BitSet(W*H)
        var accepted=0
        var blocked=0
        val stereoSites:Int
        val noisy:Boolean
        init {
            val mask=view.mask
            for(v in 4 until H-4) for(u in 4 until W-4) {
                val dx=lens.dx(u.toFloat());val dy=lens.dy(v.toFloat())
                if(abs(dx)>1.18f || abs(dy)>.9f) continue
                val i=v*W+u
                if(mask.protected(mask.index(dx,dy))) guard.set(i)
                val raw=view.frame.pixels[i]
                if(!DepthFrame.usable(raw)) continue
                val z=lens.axial(u.toFloat(),v.toFloat(),raw)
                depth[i]=-z
                if(z !in .42f..3.9f) continue
                if(focus!=null && lens.point(pose,u.toFloat(),v.toFloat(),z)
                        .distanceSquaredTo(focus)>RADIUS*RADIUS) continue
                if(!mask.admits(dx,dy,z,canAddFront)) { blocked++;continue }
                depth[i]=z
                accepted++
            }
            noisy=DepthDenoise.noisy(depth)
            if(noisy) DepthDenoise.filter(depth)
            stereoSites=view.frame.stereo?.corroborate(depth,lens) ?: 0
        }

        // Subpixel interpolation within one layer only. A one-column foreground
        // return still participates, even if it could not form a single triangle.
        fun silhouette(u:Float,v:Float,candidate:Float,tolerance:Float):Boolean {
            val x=(u+.5f).toInt();val y=(v+.5f).toInt()
            for (dy in -1..1) for (dx in -1..1) {
                val sx=x+dx-u;val sy=y+dy-v
                if (sx*sx+sy*sy>1.26f) continue
                val value=depth[(y+dy)*W+x+dx]
                // At grazing incidence the last foreground pixel can be
                // several centimetres closer than this tangent point. It
                // only makes the neighbouring background ray abstain.
                if(value>0f && candidate-value in -tolerance..max(tolerance,.064f)) return true
            }
            return false
        }

        fun sample(u:Float,v:Float,candidate:Float,spacing:Float):Float {
            val center=(v+.5f).toInt()*W+(u+.5f).toInt()
            if (guard[center]) return Float.NaN
            val d=depth[center]
            if(d<=0f) return d
            val x=u.toInt();val y=v.toInt();val i=y*W+x
            val a=depth[i];val b=depth[i+1];val c=depth[i+W];val e=depth[i+W+1]
            if(minOf(a,b,c,e)<=0f || maxOf(a,b,c,e)-minOf(a,b,c,e)>.014f+.038f*d) {
                // A nearby return on the foremost silhouette is an occluder.
                // A lone pixel cannot extrapolate a sloping surface beyond
                // its measured depth. Keep its exact neighbourhood for
                // thin features which never cover a full 2x2 footprint.
                val gap=d-candidate
                return if(gap<=.052f && abs(gap)>max(.018f,spacing*1.5f)) 0f else d
            }
            val p=u-x;val q=v-y
            return 1f/(((1-p)/a+p/b)*(1-q)+((1-p)/c+p/e)*q)
        }
    }

    private class Field(val views:Array<Projection>,val spacing:Float,val focus:Vec3f?,val relative:Boolean) {
        var rejected=0
        private val truncation=max(.036f,spacing*2.2f)
        private val noisy=views.any { it.noisy }
        private val residuals=FloatArray(views.size)
        private val weights=FloatArray(views.size)
        private val voting=arrayOfNulls<Projection>(views.size)

        // Discard at most one isolated noisy measurement. Never waive a
        // protected ray, an observation of empty space, or a second layer.
        // At least three votes and an independently matched pair must remain.
        private fun consensus(count:Int,spread:Float):Float {
            if(!noisy || count<4) return Float.NaN
            var lo=0;var hi=0
            for(i in 1 until count) {
                if(residuals[i]<residuals[lo]) lo=i
                if(residuals[i]>residuals[hi]) hi=i
            }
            var left=Float.MAX_VALUE;var right=-Float.MAX_VALUE
            for(i in 0 until count) if(i!=lo && i!=hi) {
                left=min(left,residuals[i])
                right=max(right,residuals[i])
            }
            val lowGap=left-residuals[lo]
            val highGap=residuals[hi]-right
            if(abs(lowGap-highGap)<.005f) return Float.NaN
            val remove=if(highGap>lowGap) hi else lo
            if(voting[remove]?.noisy!=true || max(lowGap,highGap)<.011f ||
                residuals[hi]-residuals[lo]-max(lowGap,highGap)>spread) return Float.NaN
            var mask=0L;var match=false
            var sum=0f;var weight=0f
            for(i in 0 until count) if(i!=remove) {
                val v=checkNotNull(voting[i])
                if(v.links and mask!=0L) match=true
                mask=mask or v.bit
                sum+=residuals[i]*weights[i]
                weight+=weights[i]
            }
            return if(match) sum/weight else Float.NaN
        }
        fun distance(x:Float,y:Float,z:Float):Float {
            if(focus!=null) {
                val a=x-focus.x;val b=y-focus.y;val c=z-focus.z
                if (a*a+b*b+c*c>RADIUS*RADIUS) return Float.NaN
            }
            var mask=0L
            var independent=false
            var sum=0f;var weight=0f
            var low=Float.MAX_VALUE;var high=-Float.MAX_VALUE
            var firstX=0f;var firstY=0f;var firstZ=0f
            var conflict=false
            var votes=0
            for(view in views) {
                val a=x-view.eye.x;val b=y-view.eye.y;val c=z-view.eye.z
                val depth=a*view.forward.x+b*view.forward.y+c*view.forward.z
                if(depth !in .37f..4.1f) continue
                val u=DepthFrame.CX+view.lens.fx*(a*view.right.x+b*view.right.y+c*view.right.z)/depth
                val v=DepthFrame.CY+view.scaleY*(a*view.up.x+b*view.up.y+c*view.up.z)/depth
                if(u !in 4f..W-5f || v !in 4f..H-5f) continue
                val d=view.sample(u,v,depth,spacing)
                if (d.isNaN()) return Float.NaN
                if (d==0f) continue
                val residual=abs(d)-depth
                // A closer measured surface occludes this sample. A farther one
                // supplies evidence of free space and can reject a moving object.
                if(residual < -truncation) continue
                if(d<0f || residual>truncation) {
                    // At a silhouette, a sub-pixel shift can select the distant
                    // wall instead of a very narrow foreground. Such a neighbor
                    // abstains. It never supplies a surface measurement.
                    if(residual>.052f && !view.silhouette(u,v,depth,truncation) ||
                        abs(residual)<=spacing) conflict=true
                    continue
                }
                val length2=a*a+b*b+c*c
                if(weight==0f) {
                    val inv=1f/sqrt(length2)
                    firstX=a*inv;firstY=b*inv;firstZ=c*inv
                } else if(a*firstX+b*firstY+c*firstZ<.42f*sqrt(length2)) {
                    // Never average the front and back sides of a thin object.
                    return Float.NaN
                }
                if(view.links and mask!=0L) independent=true
                mask=mask or view.bit
                low=min(low,residual);high=max(high,residual)
                val w=1f/max(.35f,length2)
                if(noisy) {
                    residuals[votes]=residual
                    weights[votes]=w
                    voting[votes++]=view
                }
                sum+=residual*w;weight+=w
            }
            if (!independent || relative && mask.countOneBits()<3) return Float.NaN
            if(conflict) { rejected++;return Float.NaN }
            val spread=max(.032f,spacing*1.25f)
            if(high-low>spread) {
                val stable=consensus(votes,spread)
                if(!stable.isFinite()) rejected++
                return stable
            }
            return sum/weight
        }
    }

    fun build(aligned:AlignedRoom,mode:DetailMode,limit:Int,
              progress:(Int)->Unit={},report:(String)->Unit={}):VolumeResult {
        val lens=aligned.lens ?: return VolumeResult()
        val active=aligned.views.filter { (it.usable || aligned.previewOnly) && !it.frame.referenceOnly }.take(DepthBursts.MAX_VIEWS)
        if (!aligned.constrained && !(aligned.previewOnly && mode==DetailMode.TARGET && active.size>=3) ||
            active.size<2 || limit<180) return VolumeResult()
        val local=mode==DetailMode.TARGET
        val focus=if(local) {
            val start=aligned.views.firstOrNull { !it.frame.referenceOnly } ?: return VolumeResult()
            target(start.frame,lens) ?: return VolumeResult()
        } else null
        val links=LongArray(active.size)
        for(i in active.indices) {
            progress(6*i/active.size)
            val a=active[i].frame
            val neighbors=active.indices.filter { j -> j!=i && a.pose.forward.dot(active[j].frame.pose.forward)>.55f }
                .sortedBy { j -> abs(a.pose.eye.distanceSquaredTo(active[j].frame.pose.eye)-.095f) }
            var tested=0
            for(j in neighbors) {
                if(links[i].countOneBits()>=6 || tested>=10) break
                if (links[i] and (1L shl j)!=0L) continue
                tested++
                if(!CrossViewDepth.supports(a,active[j].frame,lens)) continue
                links[i]=links[i] or (1L shl j)
                links[j]=links[j] or (1L shl i)
            }
        }
        val views=active.indices.filter { links[it]!=0L }.map { i ->
            Projection(active[i],lens,links[i],1L shl i,aligned.constrained || aligned.previewOnly,focus)
        }.toTypedArray()
        var result=VolumeResult(relative=aligned.previewOnly,connected=views.size,seeds=views.sumOf { it.accepted },
            blocked=views.sumOf { it.blocked },stereoSites=views.sumOf { it.stereoSites },focus=focus!=null)
        report("depthSeeds linked=${views.size} seeds=${result.seeds} blocked=${result.blocked} local=$local")
        if(result.seeds<24) return result
        val origin=views[0].eye
        var step=if(local) .010f else .021f
        for(attempt in 0..4) {
            progress(7+attempt*15)
            val blocks=blocks(views,origin,step)
            if (blocks.size>MAX_TILES) {
                if (step>=STEP_MAX) return result
                step=min(STEP_MAX,step*1.36f)
                continue
            }
            val field=Field(views,step,focus,aligned.previewOnly)
            val net=DepthNet(step,limit,local)
            val samples=FloatArray((SIDE+1)*(SIDE+1)*(SIDE+1))
            for ((index,block) in blocks.withIndex()) {
                if(index%8==0) progress(7+attempt*15+index*14/blocks.size)
                val bx=coord(block,0)*SIDE;val by=coord(block,1)*SIDE;val bz=coord(block,2)*SIDE
                var j=0
                for(z in bz..bz+SIDE) for(y in by..by+SIDE) for(x in bx..bx+SIDE) {
                    samples[j++]=field.distance(origin.x+x*step,origin.y+y*step,origin.z+z*step)
                }
                for (z in bz until bz+SIDE) for(y in by until by+SIDE) for(x in bx until bx+SIDE) {
                    val ix=(z-bz)*(SIDE+1)*(SIDE+1)+(y-by)*(SIDE+1)+(x-bx)
                    net.cell(key(x,y,z),origin.x+x*step,origin.y+y*step,origin.z+z*step,samples,ix)
                }
                if(net.full) break
            }
            result=result.copy(gridMm=(step*1000).roundToInt(),rejected=field.rejected)
            if(net.count>limit && step<STEP_MAX && attempt<4) {
                step=min(STEP_MAX,step*max(1.15f,sqrt(net.count.toFloat()/limit)*1.05f))
                continue
            }
            if(net.full) return result
            val patch=net.mesh()
            report("depthVolume gridMm=${result.gridMm} tiles=${blocks.size} rejects=${field.rejected} " +
                "components=${net.components} flat=${net.flat} faces=${patch?.triangleCount ?: 0}")
            return result.copy(patch=patch,components=net.components,flat=net.flat)
        }
        return result
    }

    private fun blocks(views:Array<Projection>,origin:Vec3f,spacing:Float):Set<Long> {
        val size=spacing*SIDE
        val active=LinkedHashSet<Long>()
        for(view in views) for(i in view.depth.indices) {
            val z=view.depth[i]
            if (z<=0f) continue
            val p=view.lens.point(view.pose,(i%W).toFloat(),(i/W).toFloat(),z)-origin
            // Include adjacent cells at tile boundaries. Filled cells get one
            // owner even when observed hundreds of times from different views.
            for (c in floor((p.z-spacing)/size).toInt()..floor((p.z+spacing)/size).toInt())
                for (b in floor((p.y-spacing)/size).toInt()..floor((p.y+spacing)/size).toInt())
                    for (a in floor((p.x-spacing)/size).toInt()..floor((p.x+spacing)/size).toInt()) {
                        active.add(key(a,b,c))
                        if (active.size>MAX_TILES) return active
                    }
        }
        return active
    }

    // A Surface Nets vertex for every observed sign-changing cell. Only emit a
    // quad when the four cells around the same crossing all have observations.
    internal class DepthNet(val step:Float,val limit:Int,val local:Boolean) {
        private val capacity=limit*2
        private val position=FloatArray(capacity*3)
        private val lookup=HashMap<Long,Int>()
        private val keys=LongArray(capacity)
        private val signs=IntArray(capacity)
        private val distances=FloatArray(8)
        private val row=SIDE+1
        private val plane=row*row
        private val offsets=intArrayOf(0,1,row,row+1,plane,plane+1,plane+row,plane+row+1)
        var count=0
        var components=0
        var flat=0
        val full get()=count>=capacity

        fun cell(key:Long,x:Float,y:Float,z:Float,data:FloatArray,start:Int) {
            if(full) return
            var bits=0
            for (i in 0..7) {
                val d=data[start+offsets[i]]
                if(!d.isFinite()) return
                distances[i]=d
                if(d>=0f) bits=bits or (1 shl i)
            }
            if(bits==0 || bits==255) return
            var sx=0f;var sy=0f;var sz=0f;var total=0
            for (i in 0..6) for (axis in 0..2) {
                val j=i or (1 shl axis)
                if (i==j || ((bits shr i) xor (bits shr j)) and 1==0) continue
                val w=(distances[i]/(distances[i]-distances[j])).coerceIn(.015f,.985f)
                sx+=if(axis==0) w else (i and 1).toFloat()
                sy+=if(axis==1) w else ((i shr 1) and 1).toFloat()
                sz+=if(axis==2) w else ((i shr 2) and 1).toFloat()
                total++
            }
            position[count*3]=x+sx*step/total
            position[count*3+1]=y+sy*step/total
            position[count*3+2]=z+sz*step/total
            signs[count]=bits
            keys[count]=key
            lookup[key]=count++
        }

        fun mesh(forReduction: Boolean = false):SpatialMeshChunkData? {
            if(count<12) return null
            val parts=DepthIslands(position,count,step)
            val axes=longArrayOf(1L,Y,Z)
            for(i in 0 until count) {
                val code=signs[i]
                val key=keys[i]
                for(axis in 0..2) {
                    if((code xor (code shr (1 shl axis))) and 1==0) continue
                    val u=axes[(axis+1)%3];val v=axes[(axis+2)%3]
                    val j=lookup[key-u] ?: continue
                    val m=lookup[key-u-v] ?: continue
                    val n=lookup[key-v] ?: continue
                    if(code and 1==0) parts.quad(i,j,m,n) else parts.quad(i,n,m,j)
                }
            }
            // In the oversized walk path, retain every complete island
            // before choosing vertices to keep. Six faces per source cell
            // is the hard upper bound. Trace contours on the final mesh.
            val mesh=if(forReduction) parts.compact(count*3,local,buildContours=false)
                else parts.compact(limit,local)
            components=parts.components;flat=parts.flat
            return mesh
        }
    }
}
