package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.scan.DepthFrame.Companion.H
import com.blankcanvas.spatial.core.scan.DepthFrame.Companion.W
import com.blankcanvas.spatial.core.scan.DepthVolume.SIDE
import java.util.BitSet
import kotlin.math.*

/** Bounded, projective truncated signed distance fusion. The depth and RGB
 * contribution of one exposure count as ONE vote, even at a stereo boundary.
 * Each sample belongs to exactly one brick, including brick seams. */
internal object WalkVolume {
    private const val BRICKS=5200
    private const val LIMIT=61000
    private const val MAX_NEIGHBORS=18
    private const val CELLS=SIDE*SIDE*SIDE
    private const val Y=1L shl 20
    private const val Z=1L shl 40
    private class Brick {
        val frames=BitSet(DepthBursts.WALK_LIMIT)
        var sdf:FloatArray?=null
    }
    private class View(val f:DepthFrame,val lens:DepthLens,veto:List<SpatialMeshChunkData>,
                       exclude:TransientExclusion) {
        val p=f.pose
        val d=FloatArray(W*H)
        val layer=f.layer?.takeIf { it.lens==lens }
        var stereoReads=0
        val fy=if(lens.invertY) -lens.fy else lens.fy
        var blocked=0
        var seeds=0
        init {
            val mask=if(veto.isEmpty()) null else DepthReference(veto,p,exclude)
            for(v in 2 until H-2) for(u in 2 until W-2) {
                val i=v*W+u
                val range=f.pixels[i]
                if(!DepthFrame.usable(range)) {
                    // A missing native ray can still have an accepted
                    // binocular estimate. Do not let it bypass the veto.
                    if(layer!=null && mask!=null && mask.protected(mask.index(
                            lens.dx(u.toFloat()),lens.dy(v.toFloat())))) {
                        d[i]=-1f;blocked++
                    }
                    continue
                }
                val a=lens.dx(u.toFloat());val b=lens.dy(v.toFloat())
                val z=lens.axial(u.toFloat(),v.toFloat(),range)
                if(z !in .35f..4.65f) continue
                if(mask!=null && mask.protected(mask.index(a,b)) ||
                    exclude.count>0 && exclude.contains(lens.point(p,u.toFloat(),v.toFloat(),z))) {
                    d[i]=-1f;blocked++;continue
                }
                d[i]=z;seeds++
            }
        }
        fun sample(u:Float,v:Float):Float {
            val center=(v+.5f).toInt()*W+(u+.5f).toInt()
            val z=d[center]
            if(z<0f) return -1f
            if(layer!=null && z<2.45f) {
                val high=layer.at(u,v)
                if(high>0f) { stereoReads++;return high }
            }
            if(z==0f) return 0f
            val x=u.toInt();val y=v.toInt();val j=y*W+x
            val a=d[j];val b=d[j+1];val c=d[j+W];val e=d[j+W+1]
            if(minOf(a,b,c,e)<=0f || maxOf(a,b,c,e)-minOf(a,b,c,e)>.012f+.027f*z) return z
            val s=u-x;val t=v-y
            return ((1-s)*a+s*b)*(1-t)+((1-s)*c+s*e)*t
        }
    }

    private class Blend(val step:Float,val nearBias:Boolean) {
        val trunc=max(.063f,step*3f)
        var conflicts=0
        val depths=FloatArray(MAX_NEIGHBORS)
        val distance=FloatArray(MAX_NEIGHBORS)
        val source=arrayOfNulls<View>(MAX_NEIGHBORS)
        fun value(x:Float,y:Float,z:Float,neighbors:Array<View>):Float {
            var count=0
            var free=0
            var nearest=5f
            var nearConsistent=0
            for(view in neighbors) {
                val p=view.p
                val dx=x-p.eye.x;val dy=y-p.eye.y;val dz=z-p.eye.z
                val f=p.forward
                val q=dx*f.x+dy*f.y+dz*f.z
                if(q !in .29f..4.8f) continue
                val r=p.right
                val u=DepthFrame.CX+(dx*r.x+dy*r.y+dz*r.z)*view.lens.fx/q
                if(u<1 || u>=W-2) continue
                val up=p.up
                val v=DepthFrame.CY-(dx*up.x+dy*up.y+dz*up.z)*view.fy/q
                if(v<1 || v>=H-2) continue
                val d=view.sample(u,v)
                if(d<0f) return Float.NaN
                if(d==0f) continue
                val delta=d-q
                if(delta < -trunc) continue
                if(delta>trunc) {
                    if(delta>trunc+.025f) free++
                    continue
                }
                nearest=min(nearest,q)
                depths[count]=q
                distance[count]=delta
                source[count]=view
                count++
            }
            if(count<2 || free>count+1) return Float.NaN
            var sum=0f;var weight=0f
            // Near views may refine a consensus. Never erase the farther
            // observations, or create a zero crossing from one pose.
            var support=0f
            for(j in 0 until count) {
                support+=distance[j]
                if(depths[j]<=nearest+.22f) nearConsistent++
            }
            val center=support/count
            fun measuredWeight(index:Int):Float {
                if(!nearBias || nearest>=1.6f || nearConsistent<2) return 1f
                val delta=abs(distance[index]-center)
                if(delta>.012f+nearest*.009f) return 1f
                return 1f+(.38f*(1.65f-depths[index])).coerceIn(0f,.40f)
            }
            var independent=false
            var first:DepthPose?=null
            for(j in 0 until count) {

                val p=checkNotNull(source[j]).p
                if(first==null) first=p
                else if(!independent && first.eye.distanceSquaredTo(p.eye)>.0009f) independent=true
                val w=measuredWeight(j)
                sum+=distance[j]*w
                weight+=w
            }
            if(!independent || weight==0f) return Float.NaN
            val avg=sum/weight
            if(count<=2) {
                if(abs(distance[0]-distance[1])>max(trunc,.046f+nearest*.015f)) {
                    conflicts++
                    return Float.NaN
                }
                return avg
            }
            // One robust reweighting pass rejects isolated returns behind a contour.
            val clip=.023f+.011f*nearest
            sum=0f;weight=0f
            for(j in 0 until count) {
                val w=measuredWeight(j)*min(1f,clip/max(.001f,abs(distance[j]-avg)))
                sum+=distance[j]*w;weight+=w
            }
            return sum/weight
        }
    }

    /** Only faces flagged by the caller can act as through-ray vetoes. */
    fun guards(references:List<SpatialMeshChunkData>):List<SpatialMeshChunkData> =
        references.filter { mesh -> mesh.id.startsWith("repair_") || mesh.vertexSemantics.any(DepthReference::excluded) }

    fun build(frames:List<DepthFrame>,lens:DepthLens,guards:List<SpatialMeshChunkData>,
              exclude:TransientExclusion,progress:(Int)->Unit={},report:(String)->Unit={},
              limit:Int=LIMIT,nearBias:Boolean=true):VolumeResult {
        if(!exclude.reliable || frames.size<3 || limit<2000) return VolumeResult()
        val origin=frames.first().pose.eye
        val active=ArrayList<View>()
        frames.filter { !it.referenceOnly && it.pose.valid() }.take(DepthBursts.WALK_LIMIT).forEachIndexed { i,f ->
            progress(6*i/frames.size)
            val view=View(f,lens,guards,exclude)
            if(view.seeds>=360) active.add(view)
        }
        var result=VolumeResult(seeds=active.sumOf { it.seeds },blocked=active.sumOf { it.blocked },
            stereoSites=active.sumOf { it.layer?.samples ?: 0 })
        if(active.size<3) return result
        val cap=limit.coerceAtMost(LIMIT)
        var step=.024f
        for(pass in 0..3) {
            val base=6+pass*22
            val scale=step*SIDE
            val map=LinkedHashMap<Long,Brick>()
            var overflow=false
            for((frame,view) in active.withIndex()) {
                if(frame%6==0) progress(base+frame*4/active.size)
                val p=view.p
                val start=p.eye-origin
                for(v in 2 until H-2) for(u in 2 until W-2) {
                    val depth=view.d[v*W+u]
                    if(depth<=0f) continue
                    val a=depth*lens.dx(u.toFloat());val b=depth*lens.dy(v.toFloat())
                    val x=(start.x+p.forward.x*depth+p.right.x*a+p.up.x*b)/scale
                    val y=(start.y+p.forward.y*depth+p.right.y*a+p.up.y*b)/scale
                    val z=(start.z+p.forward.z*depth+p.right.z*a+p.up.z*b)/scale
                    // Include both sides of a surface at tile boundaries.
                    for(c in floor(z-.27f).toInt()..floor(z+.24f).toInt())
                        for(j in floor(y-.27f).toInt()..floor(y+.24f).toInt())
                            for(i in floor(x-.27f).toInt()..floor(x+.24f).toInt()) {
                                val code=DepthVolume.key(i,j,c)
                                if(code !in map && map.size>=BRICKS) { overflow=true;break }
                                map.getOrPut(code) { Brick() }.frames.set(frame)
                            }
                    if(overflow) break
                }
                if(overflow) break
            }
            val occupied=map.values.count { it.frames.cardinality()>=2 }
            // Estimate occupied surface area before allocating SDF values.
            // Allow a slightly denser first pass for flat patches that can
            // fit via interior collapses. The brick and net bounds still apply.
            if(pass<3 && (overflow || occupied>cap/13 && step<.055f)) {
                // A second brick overflow leaves two attempts. Space them
                // geometrically up to 65 mm instead of jumping straight
                // from 36 to 55 mm. The last retry can still reach 65 mm.
                val scaleUp=when {
                    !overflow -> sqrt(occupied*20f/cap).coerceIn(1.13f,1.55f)
                    pass==1 -> min(1.52f,sqrt(.065f/step))
                    else -> 1.52f
                }
                step=min(.065f,step*scaleUp)
                continue
            }
            if(overflow || occupied==0) return result
            for(view in active) view.stereoReads=0
            val blend=Blend(step,nearBias)
            val linked=BitSet(active.size)
            var current=0
            for((code,brick) in map) {
                if(current++%8==0) progress(base+4+current*13/map.size)
                if(brick.frames.cardinality()<2) continue
                val x0=DepthVolume.coord(code,0)*scale+origin.x
                val y0=DepthVolume.coord(code,1)*scale+origin.y
                val z0=DepthVolume.coord(code,2)*scale+origin.z
                val point=Vec3f(x0+scale*.5f,y0+scale*.5f,z0+scale*.5f)
                val all=ArrayList<Int>()
                var ix=brick.frames.nextSetBit(0)
                while(ix>=0) { all.add(ix);ix=brick.frames.nextSetBit(ix+1) }
                if(all.size>MAX_NEIGHBORS) all.sortBy { active[it].p.eye.distanceSquaredTo(point) }
                val neighbors=Array(min(MAX_NEIGHBORS,all.size)) { j ->
                    linked.set(all[j]);active[all[j]]
                }
                val sdf=FloatArray(CELLS)
                var n=0
                for(z in 0 until SIDE) for(y in 0 until SIDE) for(x in 0 until SIDE) {
                    val px=x0+x*step;val py=y0+y*step;val pz=z0+z*step
                    sdf[n++]=if(exclude.count>0 && exclude.contains(Vec3f(px,py,pz))) Float.NaN
                        else blend.value(px,py,pz,neighbors)
                }
                brick.sdf=sdf
            }
            val net=DepthVolume.DepthNet(step,cap,false)
            val cube=FloatArray((SIDE+1)*(SIDE+1)*(SIDE+1))
            val shifts=longArrayOf(0L,1L,Y,Y+1,Z,Z+1,Z+Y,Z+Y+1)
            current=0
            for((code,b) in map) {
                if(current++%12==0) progress(base+17+current*4/map.size)
                if(b.sdf==null) continue
                val halo=Array(8) { map[code+shifts[it]]?.sdf }
                val bx=DepthVolume.coord(code,0)*SIDE
                val by=DepthVolume.coord(code,1)*SIDE
                val bz=DepthVolume.coord(code,2)*SIDE
                var offset=0
                for(z in 0..SIDE) for(y in 0..SIDE) for(x in 0..SIDE) {
                    val h=x/SIDE+(y/SIDE)*2+(z/SIDE)*4
                    cube[offset++]=halo[h]?.get((z%SIDE*SIDE+y%SIDE)*SIDE+x%SIDE) ?: Float.NaN
                }
                for(z in 0 until SIDE) for(y in 0 until SIDE) for(x in 0 until SIDE) {
                    val k=(z*(SIDE+1)+y)*(SIDE+1)+x
                    net.cell(DepthVolume.key(bx+x,by+y,bz+z),origin.x+(bx+x)*step,
                        origin.y+(by+y)*step,origin.z+(bz+z)*step,cube,k)
                }
                if(net.full) break
            }
            result=result.copy(connected=linked.cardinality(),gridMm=(step*1000).roundToInt(),rejected=blend.conflicts)
            report("walkVolume frames=${active.size} links=${result.connected} bricks=$occupied vertices=${net.count} gridMm=${result.gridMm} stereoReads=${active.sumOf { it.stereoReads }}")
            if (!net.full && net.count > cap && net.count <= cap*1.75f) {
                map.clear() // Release brick SDF arrays before staging the larger net.
                val dense = net.mesh(forReduction = true)
                val reduced = dense?.let { SurfaceBudget.fit(it, step, cap) { progress(base+21) } }
                report("surfaceFit from=${dense?.vertexCount} kept=${reduced?.vertexCount} cap=$cap")
                if (reduced != null) {
                    progress(98)
                    return result.copy(patch=reduced, components=net.components, flat=net.flat,
                        stereoSites=active.sumOf { if(it.stereoReads>0) it.layer?.samples ?: 0 else 0 })
                }
            }
            if(net.count>cap && pass<3) {
                step*=max(1.14f,sqrt(net.count.toFloat()/cap)*1.1f)
                continue
            }
            if(net.full || net.count>cap) return result
            val patch=net.mesh()
            progress(98)
            return result.copy(patch=patch,components=net.components,flat=net.flat,
                stereoSites=active.sumOf { if(it.stereoReads>0) it.layer?.samples ?: 0 else 0 })
        }
        return result
    }
}
