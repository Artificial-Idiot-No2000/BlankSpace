package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.*
import kotlin.math.*
import kotlin.random.Random

/** Local height field for static objects sharing a horizontal support.
 * Fits the support independently in each view. Pose drift normal to the desk
 * therefore cannot turn the desk into an object. Never fills a missing top
 * from a shape template. Only the hidden contact skirt is inferred. */
internal object ItemScan {
    private const val SIDE=161
    private const val OFFSET=SIDE/2
    private const val STEP=.004f
    private const val CELLS=SIDE*SIDE
    private val four=intArrayOf(-1,1,-SIDE,SIDE)
    private class Support(val a:Float,val b:Float,val c:Float) {
        fun y(x:Float,z:Float)=x*a+z*b+c
        fun h(p:Vec3f)=p.y-y(p.x,p.z)
    }
    private class Sample(val pose:DepthPose,val support:Support,val height:FloatArray,
                         val dense:FloatArray?,val checkMm:Int,val direct:BooleanArray)

    /** Sample triplets deterministically; require points around the target
     * across at least three quadrants, then refit only the inlier plane. */
    private fun floor(points:List<Vec3f>):Support? {
        val rim=points.filter { abs(it.x)<=.245f && abs(it.z)<=.245f && it.x*it.x+it.z*it.z>.0064f }
        if(rim.size<60) return null
        val random=Random(901)
        var best:Support?=null
        var high=max(44,rim.size/5)
        repeat(96) {
            val p=rim.random(random);val q=rim.random(random)-p;val r=rim.random(random)-p
            val det=q.x*r.z-q.z*r.x
            if(abs(det)<.008f) return@repeat
            val a=(q.y*r.z-q.z*r.y)/det;val b=(q.x*r.y-q.y*r.x)/det
            if(a*a+b*b>.09f) return@repeat
            val c=p.y-p.x*a-p.z*b
            if(c !in -.19f.. .036f) return@repeat
            val fit=Support(a,b,c)
            var inliers=0;var quadrants=0
            for(v in rim) if(abs(fit.h(v))<.008f) {
                inliers++
                quadrants=quadrants or (1 shl ((if(v.x<0) 2 else 0)+(if(v.z<0) 1 else 0)))
            }
            if(inliers>high && quadrants.countOneBits()>=3) { high=inliers;best=fit }
        }
        var fit=best ?: return null
        repeat(2) {
            var x=0f;var y=0f;var z=0f;var n=0
            var xx=0f;var xz=0f;var zz=0f;var xy=0f;var zy=0f
            for(p in rim) if(abs(fit.h(p))<.008f) {
                x+=p.x;y+=p.y;z+=p.z;n++
                xx+=p.x*p.x;zz+=p.z*p.z;xz+=p.x*p.z;xy+=p.x*p.y;zy+=p.z*p.y
            }
            if(n<42) return null
            xx-=x*x/n;zz-=z*z/n;xz-=x*z/n;xy-=x*y/n;zy-=z*y/n
            val det=xx*zz-xz*xz
            if(det<.002f) return null
            val a=(xy*zz-zy*xz)/det;val b=(zy*xx-xy*xz)/det
            if(a*a+b*b>.09f) return null
            fit=Support(a,b,(y-x*a-z*b)/n)
        }
        return fit
    }

    /** An advisory check while capturing, independent of the final room
     * transform. A first impression can never veto an actual multi-view fit. */
    fun seesTable(f:DepthFrame):Boolean {
        val lens=DepthLens()
        val center=DepthVolume.deskAim(listOf(f),lens)?.second ?: return false
        if (f.pose.eye.y-center.y < .14f) return false
        val pts=ArrayList<Vec3f>(800)
        for(y in 2..125 step 2) for(x in 2..157 step 2) {
            val z=f.pixels[y*160+x]
            if(z !in .35f..1.63f) continue
            val u=x.toFloat()
            val v=y.toFloat()
            val p=lens.point(f.pose,u,v,lens.axial(u,v,z))-center
            if(abs(p.x)<=.245f && abs(p.z)<=.245f && p.y in -.22f.. .15f) pts.add(p)
        }
        return floor(pts)!=null
    }

    private fun collect(f:DepthFrame,lens:DepthLens,center:Vec3f,guards:List<SpatialMeshChunkData>,
                        exclude:TransientExclusion):Sample? {
        val pose=f.pose
        val look=center-pose.eye
        val range=pose.forward.dot(look)
        if(range !in .34f..1.34f || look.y>-.14f || abs(look.dot(pose.right))>.66f*range ||
            abs(look.dot(pose.up))>.58f*range) return null
        val ref=if(guards.isEmpty()) null else DepthReference(guards,pose,exclude)
        if(ref!=null && ref.protected(ref.index(look.dot(pose.right)/range,look.dot(pose.up)/range))) return null
        fun sample(x:Float,y:Float,z:Float):Vec3f? {
            if(z !in .35f..1.63f || abs(z-range)>.38f) return null
            val p=lens.point(pose,x,y,z)
            val v=p-center
            if(abs(v.x)>.34f || abs(v.z)>.34f || v.y !in -.22f.. .15f) return null
            if(ref!=null && ref.protected(ref.index(lens.dx(x),lens.dy(y)))) return null
            if(exclude.count>0 && exclude.contains(p)) return null
            return v
        }
        val pts=ArrayList<Vec3f>()
        for(y in 2..125) for(x in 2..157) {
            val length=f.pixels[x+y*160]
            if(!DepthFrame.usable(length)) continue
            val u=x.toFloat();val v=y.toFloat()
            val p=sample(u,v,lens.axial(u,v,length)) ?: continue
            pts.add(p)
        }
        val fit=floor(pts) ?: return null
        val distance=FloatArray(CELLS) { Float.MAX_VALUE }
        val heights=FloatArray(CELLS) { Float.NaN }
        val layer=f.layer?.takeIf { it.lens==lens }
        // Do not mutate the native measurement while searching. Otherwise
        // the first admissible stereo pixel wins, even over a closer return.
        val dense=if(layer==null) null else FloatArray(CELLS) { Float.NaN }
        val best=if(layer==null) null else FloatArray(CELLS) { Float.MAX_VALUE }
        val radius=(range*.015f).coerceIn(.0075f,.019f)
        val search=ceil(radius/STEP).toInt()
        fun add(p:Vec3f,ai:Boolean) {
            val h=fit.h(p)
            if(h !in -.022f.. .185f) return
            // Native rays vote for cell centres. Stereo is evaluated at
            // the actual emitted corners, half a cell away on both axes.
            val offset=if(ai) .5f else 0f
            val u=(p.x/STEP+offset).roundToInt()+OFFSET;val v=(p.z/STEP+offset).roundToInt()+OFFSET
            val cap=if(ai) .0035f else radius
            val reach=if(ai) 1 else search
            for(y in max(v-reach,0)..min(v+reach,SIDE-1)) {
                val dz=(y-OFFSET-offset)*STEP-p.z
                for(x in max(u-reach,0)..min(u+reach,SIDE-1)) {
                    val dx=(x-OFFSET-offset)*STEP-p.x
                    val d=dx*dx+dz*dz
                    if(d>cap*cap) continue
                    val i=y*SIDE+x
                    if(!ai) {
                        if(d<distance[i]) { heights[i]=h;distance[i]=d }
                    } else if(best!=null && dense!=null) {
                        // Resolve exact ties by height, independently of
                        // traversal order. Every candidate passed sample().
                        if(d>best[i] || d==best[i] && h>=dense[i]) continue
                        best[i]=d;dense[i]=h
                    }
                }
            }
        }
        for(p in pts) add(p,false)
        if(layer!=null) for(i in layer.depth.indices) {
            val d=layer.depth[i]
            if(!d.isFinite() || d<=0f) continue
            val p=sample(((i%640)+.5f)*.25f-.5f,((i/640)+.5f)*.25f-.5f,d) ?: continue
            add(p,true)
        }
        // Estimate the stereo depth zero on the same measured desk. A
        // per-frame offset is a nuisance parameter, never a second view.
        if(dense!=null) {
            val hist=IntArray(65)
            var n=0
            for(i in dense.indices) {
                val h=dense[i]
                if(abs(h)<.008f && abs(heights[i])<.005f) {
                    hist[(h*4000f).roundToInt()+32]++;n++
                }
            }
            var bias=0f
            if(n>=96) {
                var sum=0
                for(j in hist.indices) {
                    sum+=hist[j]
                    if(sum*2>=n) { bias=(j-32)*.00025f;break }
                }
            }
            bias=bias.coerceIn(-.004f,.004f)
            if(bias!=0f) for(i in dense.indices) dense[i]-=bias
        }
        // Store only proximity to real native rays, not the whole distance map.
        val direct=BooleanArray(CELLS) { distance[it]<=.0035f*.0035f }
        return Sample(pose,fit,heights,dense,layer?.checkMm ?: 0,direct)
    }

    /** A low-resolution median may land on the desk behind a small object.
     * If the centre yields no valid component, look for a nearby coherent
     * foreground in the same exposure. The selection stays fixed in world
     * space and must still pass all multi-view and exclusion checks. */
    private fun foreground(first:DepthFrame,lens:DepthLens,center:Vec3f):Vec3f? {
        val pose=first.pose
        val candidates=ArrayList<Vec3f>()
        for(y in 60..67) for(x in 76..83) {
            val u=x.toFloat();val v=y.toFloat()
            val raw=first.pixels[y*160+x]
            if(!DepthFrame.usable(raw)) continue
            val z=lens.axial(u,v,raw)
            if(z !in .37f..1.25f) continue
            val q=lens.point(pose,u,v,z)
            if(q.y-center.y !in .014f.. .10f || q.distanceSquaredTo(center)>.0361f) continue
            if((q-pose.eye).cross(pose.forward).lengthSquared()>.0036f) continue
            candidates.add(q)
        }
        var chosen:Vec3f?=null
        var best=.0025f
        for(q in candidates) {
            val dist=(q-pose.eye).cross(pose.forward).lengthSquared()
            if(dist>=best || candidates.count { abs(q.y-it.y)<.015f &&
                    q.distanceSquaredTo(it)<.0016f }<3) continue
            chosen=q;best=dist
        }
        return chosen
    }

    fun build(frames:List<DepthFrame>,lens:DepthLens,guards:List<SpatialMeshChunkData>,
              exclude:TransientExclusion,progress:(Int)->Unit={},report:(String)->Unit={}):VolumeResult {
        val empty=VolumeResult(gridMm=4)
        if(!exclude.reliable || frames.size<4) return empty
        val (first,aim)=DepthVolume.deskAim(frames,lens) ?: return empty
        if(exclude.count>0 && exclude.contains(aim)) return empty
        val targets=mutableListOf(aim)
        foreground(first,lens,aim)?.let { targets.add(it) }
        // An approach may spend most of its time looking at the wrong
        // part of the desk. Try the final observations only when the main
        // window failed. A retry still needs the full multi-view evidence.
        if(frames.size>=6) {
            val end=DepthVolume.deskAim(frames.takeLast(max(3,frames.size/3)),lens)?.second
            if(end!=null && aim.distanceSquaredTo(end) in .01f.. .25f) targets.add(end)
        }
        var best=empty
        for((i,target) in targets.withIndex()) {
            val part=buildAt(frames,lens,guards,exclude,{ progress((i*100+it)/targets.size) },report,target)
            if(i!=0) report("itemScan alternate=$i used="+if(part.patch!=null) 1 else 0)
            if(part.patch!=null) return part
            if(!best.focus || part.connected>best.connected) best=part
        }
        return best
    }

    private fun buildAt(frames:List<DepthFrame>,lens:DepthLens,guards:List<SpatialMeshChunkData>,
                        exclude:TransientExclusion,progress:(Int)->Unit,report:(String)->Unit,
                        target:Vec3f):VolumeResult {
        var result=VolumeResult(gridMm=4)
        if(exclude.count>0 && exclude.contains(target)) return result
        result=result.copy(focus=true)
        val views=ArrayList<Sample>()
        for((i,f) in frames.take(60).withIndex()) {
            progress(70*i/frames.size)
            if(views.any { it.pose.eye.distanceSquaredTo(f.pose.eye)<.00032f }) continue
            val view=collect(f,lens,target,guards,exclude) ?: continue
            views.add(view)
        }
        report("itemScan planes=${views.size} frames=${frames.size}")
        if(views.size<3) return result
        fun median(value:(Support)->Float)=views.map { value(it.support) }.sorted()[views.size/2]
        val plane=Support(median { it.a },median { it.b },median { it.c })
        val good=views.filter { abs(it.support.c-plane.c)<.022f && abs(it.support.a-plane.a)<.11f &&
            abs(it.support.b-plane.b)<.11f }
        result=result.copy(connected=good.size)
        // Match the ITEM burst gate. In particular a 40–50 mm lateral
        // baseline reported as ready must not be silently refused here.
        if(good.size<3 || good.none { a -> good.any { b ->
            val d=b.pose.eye-a.pose.eye
            abs(b.pose.ms-a.pose.ms)>=140L && a.pose.forward.dot(b.pose.forward)>=.5f &&
                d.lengthSquared()<=1.21f && min(d.cross(a.pose.forward).lengthSquared(),
                    d.cross(b.pose.forward).lengthSquared())>=.0016f
        } }) return result
        val data=FloatArray(good.size)
        val height=FloatArray(CELLS)
        val support=BooleanArray(CELLS)
        for(i in 0 until CELLS) {
            var n=0
            for(view in good) {
                val h=view.height[i]
                if(h.isFinite()) data[n++]=h
            }
            if(n<max(3,(good.size+2)/3)) continue
            data.sort(0,n)
            val h=data[(n-1)/2]
            if(h<.009f) continue
            var agree=0
            for(j in 0 until n) if(abs(data[j]-h)<.012f && data[j]>.0065f) agree++
            if(agree<max(3,(n+1)/2)) continue
            support[i]=true; height[i]=h
        }
        progress(80)
        val on=BooleanArray(CELLS)
        for(y in 1 until SIDE-1) for(x in 1 until SIDE-1) {
            val i=x+y*SIDE
            var n=0;var total=0f
            for(dy in -1..1) for(dx in -1..1) {
                val j=i+dy*SIDE+dx
                if(support[j]) { n++;total+=height[j] }
            }
            if(support[i] && n>=4 || n>=7) {
                on[i]=true
                height[i]=if(support[i]) height[i]*.6f+.4f*total/n else total/n
            }
        }
        clearUnsupportedBridges(on,good)
        result=result.copy(seeds=on.count { it })
        val queue=IntArray(CELLS)
        val selection=ItemSelection(target,SIDE,STEP,good.map { it.pose })
        for(i in on.indices) if(on[i]) {
            queue[0]=i;on[i]=false
            var tail=1;var head=0;var peak=0f
            var minX=SIDE;var maxX=-SIDE;var minZ=SIDE;var maxZ=-SIDE
            var boundary=false
            while(head<tail) {
                val j=queue[head++];val x=j%SIDE-OFFSET;val y=j/SIDE-OFFSET
                minX=min(minX,x);maxX=max(maxX,x);minZ=min(minZ,y);maxZ=max(maxZ,y)
                if(abs(x)>=OFFSET-2 || abs(y)>=OFFSET-2) boundary=true
                peak=max(peak,height[j])
                for(dir in four) if(on[j+dir]) { on[j+dir]=false;queue[tail++]=j+dir }
            }
            if(tail<65 || peak<.014f) continue
            val region=queue.copyOf(tail)
            val cells=if(boundary || tail>2500 || max(maxX-minX,maxZ-minZ)>=60) {
                val part=split(region,height,OFFSET*SIDE+OFFSET) ?:
                    selection.pivots(region,height,plane.a,plane.b,plane.c).firstNotNullOfOrNull {
                        split(region,height,it)
                    }
                report("itemScan joined=$tail edge=${if(boundary) 1 else 0} split=${part?.size ?: 0}")
                part ?: continue
            } else region
            selection.offer(cells,height,plane.a,plane.b,plane.c)
        }
        val selected=selection.choose(report)
        report("itemScan valid=${good.size} raised=${result.seeds} selected=${selected.sumOf { it.size }} pieces=${selected.size} layers=${good.count { it.dense!=null }}")
        if(selected.isEmpty()) return result
        for(piece in selected) for(i in piece) on[i]=true
        progress(92)
        val (mesh,used)=surface(target,plane,on,height,good)
        if(exclude.count>0) for(i in mesh.positions.indices step 3) {
            if(exclude.contains(Vec3f(mesh.positions[i],mesh.positions[i+1],mesh.positions[i+2]))) return result
        }
        report("itemScan stereo=$used")
        return result.copy(patch=mesh,components=selected.size,stereoSites=used)
    }

    /** An interpolated shoulder can cover a thin strip of observed desk.
     * A short neck between two open ends is removable only when directly
     * measured floor returns corroborate it across independent exposures.
     * Any near native foreground hit protects the entire neck. */
    private fun clearUnsupportedBridges(on:BooleanArray,views:List<Sample>) {
        val remove=BooleanArray(CELLS)
        fun check(first:Int,along:Int,across:Int,remaining:Int) {
            if(on[first-along] || on[first-2*along]) return
            var span=0
            while(span<=8 && span<remaining && on[first+span*along]) {
                val here=first+span*along
                if(!on[here-3*across] || !on[here+3*across]) return
                span++
            }
            if(span>8 || span+1>=remaining || on[first+(span+1)*along]) return
            var eyes=0;var hits=0
            for(view in views) {
                var desk=false
                for(k in -2..span+1) {
                    val i=first+k*along
                    if(!view.direct[i]) continue
                    val h=view.height[i]
                    if(k in 0 until span && h>.008f) return
                    if(abs(h)<.005f) {
                        desk=true
                        if(k in 0 until span) hits++
                    }
                }
                if(desk) eyes++
            }
            if(eyes>=3 && hits>=max(2,span/2)) {
                for(k in 0 until span) remove[first+k*along]=true
            }
        }
        for(y in 3 until SIDE-3) for(x in 3 until SIDE-3) {
            val i=y*SIDE+x
            if(!on[i]) continue
            check(i,1,SIDE,SIDE-x)
            check(i,SIDE,1,SIDE-y)
        }
        for(i in on.indices) if(remove[i]) on[i]=false
    }

    // A keyboard can be connected to the subject by one or two uncertain
    // rows. Seek an interior maximum close to the reticle, cut at a saddle,
    // and regrow only through observed cells on this side of the saddle.
    private fun split(region:IntArray,height:FloatArray,pivot:Int):IntArray? {
        val member=BooleanArray(CELLS)
        var peak=0f
        for(i in region) {
            member[i]=true
            val x=i%SIDE-pivot%SIDE;val z=i/SIDE-pivot/SIDE
            if(x*x+z*z<=9*9) peak=max(peak,height[i])
        }
        if(peak<.016f) return null
        for(fraction in floatArrayOf(.42f,.54f,.66f,.76f)) {
            val level=max(.011f,peak*fraction)
            val core=BooleanArray(CELLS)
            var seed=-1;var closest=82
            for(i in region) {
                val x=i%SIDE-OFFSET;val z=i/SIDE-OFFSET
                if(abs(x)>=OFFSET-1 || abs(z)>=OFFSET-1) continue
                if(height[i]<level || four.any { !member[i+it] || height[i+it]<level }) continue
                core[i]=true
                val dx=i%SIDE-pivot%SIDE;val dz=i/SIDE-pivot/SIDE
                val d=dx*dx+dz*dz
                if(d<closest) { seed=i;closest=d }
            }
            if(seed<0) continue
            val chosen=BooleanArray(CELLS)
            val list=IntArray(region.size)
            var n=1;var pos=0
            list[0]=seed;chosen[seed]=true
            var edge=false
            while(pos<n) {
                val i=list[pos++]
                if(abs(i%SIDE-OFFSET)>=OFFSET-4 || abs(i/SIDE-OFFSET)>=OFFSET-4) edge=true
                for(d in four) if(core[i+d] && !chosen[i+d]) { chosen[i+d]=true;list[n++]=i+d }
            }
            if(edge || n !in 34..1650) continue
            // Constrained expansion recovers the sloped shoulders. Competing
            // elevated surfaces are separate owners and cannot be crossed.
            var start=0
            repeat(4) {
                val end=n
                for(j in start until end) {
                    val i=list[j]
                    for(d in four) {
                        val k=i+d
                        if(!member[k] || chosen[k] || core[k] || height[k]>height[i]+.005f) continue
                        if(four.any { core[k+it] && !chosen[k+it] }) continue
                        chosen[k]=true;list[n++]=k
                    }
                }
                start=end
            }
            if(n in 65..2200 && (0 until n).none {
                abs(list[it]%SIDE-OFFSET)>=OFFSET-2 || abs(list[it]/SIDE-OFFSET)>=OFFSET-2
            }) return list.copyOf(n)
        }
        return null
    }

    /** Refine only an already measured surface. Native votes exclusively
     * decide occupancy, gaps, split corners and which objects are selected. */
    private class StereoRelief(private val views:List<Sample>,private val on:BooleanArray) {
        private val stereo=views.filter { it.dense!=null }
        private val values=FloatArray(views.size)
        private val pooled=FloatArray(views.size)
        private val local=intArrayOf(-SIDE-1,-SIDE,-1,0)
        private val used=BooleanArray(CELLS)
        val sites:Int get()=used.count { it }
        private val detail=FloatArray(CELLS) { Float.NaN }
        private val lower=FloatArray(CELLS)
        private val upper=FloatArray(CELLS)

        /** One native estimate per exposure. Only a majority of precise
         * layers can override local smoothing. Less reliable layers must
         * agree with a trimmed native estimate and have much lower weight. */
        fun height(i:Int,raw:Float):Float {
            var count=0;var precise=0;var n=0
            for(view in views) {
                var sum=0f;var valid=0
                for(k in local) {
                    val h=view.height[i+k]
                    if(on[i+k] && h>.0065f && abs(h-raw)<.011f) { sum+=h;valid++ }
                }
                if(valid==0) continue
                val native=sum/valid
                val d=view.dense?.get(i) ?: Float.NaN
                if(d>.0065f && abs(d-raw)<.011f && abs(d-native)<.012f) {
                    values[count++]=d
                    if(view.checkMm<=4) precise++
                }
                pooled[n++]=native
            }
            if(count<3) return raw
            values.sort(0,count)
            val median=(values[(count-1)/2]+values[count/2])*.5f
            val spread=values[count*3/4]-values[count/4]
            if(spread>=.008f) return raw
            pooled.sort(0,n)
            val trim=n/5
            var s=0f
            for(j in trim until n-trim) s+=pooled[j]
            val mean=s/(n-2*trim)
            // A locally wrong stereo return can pass a global calibration
            // check in a largely flat room. Check the native consensus too.
            if(abs(median-mean)>.0055f) return raw
            val weight=if(precise*2>count) .94f else .09f
            val quality=(1f-max(0f,spread-.002f)/.006f).coerceIn(0f,1f)
            val goal=mean+(median-mean)*weight*quality
            used[i]=true
            val y=raw+(goal-raw).coerceIn(-.006f,.006f)*.91f
            if(precise>=3 && quality>.35f && local.all { on[i+it] }) {
                detail[i]=y
                lower[i]=min(y,min(pooled[0],values[0]))
                upper[i]=max(y,max(pooled[n-1],values[count-1]))
            }
            return y
        }

        fun restoreInterior(p:FloatArray,vertices:IntArray) {
            // A ridge must be measured at adjacent interior vertices. Ignore
            // steep jumps and sub-millimetre differences dominated by noise.
            for(i in detail.indices) {
                val h=detail[i]
                if(!h.isFinite()) continue
                fun curve(step:Int):Float {
                    val a=h-detail[i-step];val b=h-detail[i+step]
                    if(!(abs(a)<.007f && abs(b)<.007f)) return 0f
                    val difference=.5f*(a+b)
                    return difference-difference.coerceIn(-.00055f,.00055f)
                }
                val correction=.65f*(curve(1)+curve(SIDE))
                p[3*vertices[i]+1]+=correction.coerceIn(-.0014f,.0014f).coerceIn(lower[i]-h,upper[i]-h)
            }
        }

        fun adjustPerimeter(p:FloatArray,xyz:FloatArray,vertices:IntArray,previous:IntArray,
                            next:IntArray,plane:Support) {
            // For an observed perimeter, require a raised interior and a desk
            // exterior in the SAME exposure before accepting a sub-cell nudge.
            // Follow the existing boundary winding, including inner holes.
            for(i in 0 until CELLS) {
                val id=vertices[i]
                if(id<0 || vertices[i+CELLS]>=0) continue
                val a=previous[id/2];val b=next[id/2]
                if(a<0 || b<0) continue
                val ex=p[6*a+2]-p[6*b+2]
                val ez=p[6*b]-p[6*a]
                val length=sqrt(ex*ex+ez*ez)
                if(length<STEP*.5f) continue
                val dx=ex/length;val dz=ez/length
                val offset=dx.roundToInt()+dz.roundToInt()*SIDE
                val k=id*3
                if(i%SIDE !in 1 until SIDE-1 || i/SIDE !in 1 until SIDE-1) continue
                val level=max(.009f,(p[k+1]-p[k+4])*.47f)
                var above=0;var below=0
                for(view in stereo) {
                    if(view.checkMm>4) continue
                    val samples=view.dense ?: continue
                    if(!(samples[i-offset]>level && abs(samples[i+offset])<.005f)) continue
                    if(samples[i]>level) above++
                    else if(abs(samples[i])<.005f) below++
                }
                val votes=above+below
                if(votes<3 || max(above,below)*4<votes*3) continue
                // Never extend over a narrow concavity or into a neighbour.
                if(above>below) {
                    var blocked=false
                    for(step in 2..10) {
                        val x=i%SIDE+(dx*step).roundToInt()
                        val z=i/SIDE+(dz*step).roundToInt()
                        if(x !in 1 until SIDE || z !in 1 until SIDE) break
                        if(local.any { on[x+z*SIDE+it] }) { blocked=true;break }
                    }
                    if(blocked) continue
                }
                used[i]=true
                val change=if(above>below) STEP*.20f else -STEP*.20f
                val x=(xyz[k]-p[k]+dx*change).coerceIn(-STEP*.20f,STEP*.20f)
                val z=(xyz[k+2]-p[k+2]+dz*change).coerceIn(-STEP*.20f,STEP*.20f)
                val y=plane.a*x+plane.b*z
                xyz[k]=p[k]+x;xyz[k+1]=p[k+1]+y;xyz[k+2]=p[k+2]+z
                xyz[k+3]=p[k+3]+x;xyz[k+4]=p[k+4]+y;xyz[k+5]=p[k+5]+z
            }
        }
    }

    /** Each occupied cell produces a pair of top and contact triangles.
     * Shared corners follow the measured perimeter; no primitive is fitted. */
    private fun surface(center:Vec3f,plane:Support,on:BooleanArray,h:FloatArray,views:List<Sample>):Pair<SpatialMeshChunkData,Int> {
        val p=FloatArray(12*CELLS)
        val vertices=IntArray(CELLS*2) { -1 }
        val previous=IntArray(CELLS*2) { -1 }
        val next=IntArray(CELLS*2) { -1 }
        val t=IntArray(on.count { it }*36)
        var n=0;var r=0
        // Do not smooth across vertical discontinuities, or move any
        // measured height by more than half a cell.
        val filtered=h.copyOf()
        for(i in on.indices) if(on[i]) {
            var sum=0f;var weight=0f
            for(dz in -1..1) for(dx in -1..1) {
                val j=i+dx+dz*SIDE
                if(!on[j]) continue
                val delta=h[j]-h[i]
                val w=max(0f,1f-abs(delta)/.011f)
                sum+=w*delta;weight+=w
            }
            filtered[i]+=(sum/weight).coerceIn(-STEP*.5f,STEP*.5f)
        }
        val stereo=if(views.count { it.dense!=null }>=3) StereoRelief(views,on) else null
        fun corner(i:Int,cell:Int):Int {
            // Diagonally touching cells must not share an upright edge.
            val split=on[i]==on[i-SIDE-1] && on[i-1]==on[i-SIDE] && on[i]!=on[i-1]
            val key=if(split && cell<=i-SIDE) i+CELLS else i
            if(vertices[key]>=0) return vertices[key]
            var total=0f;var count=0
            for(dz in -1..0) for(dx in -1..0) {
                val j=i+dx+dz*SIDE
                if(on[j] && (!split || cell==j)) { total+=filtered[j];count++ }
            }
            val x=(i%SIDE-OFFSET-.5f)*STEP
            val z=(i/SIDE-OFFSET-.5f)*STEP
            val y=center.y+plane.y(x,z)
            val index=n/3
            vertices[key]=index
            val raw=total/count
            val top=if(split || stereo==null) raw else stereo.height(i,raw)
            p[n++]=center.x+x;p[n++]=y+top;p[n++]=center.z+z
            p[n++]=center.x+x;p[n++]=y+.0005f;p[n++]=center.z+z
            return index
        }
        fun quad(a:Int,b:Int,c:Int,d:Int) {
            t[r++]=a;t[r++]=b;t[r++]=c;t[r++]=a;t[r++]=c;t[r++]=d
        }
        fun edge(a:Int,b:Int) {
            next[a/2]=b/2;previous[b/2]=a/2
            quad(a,a+1,b+1,b)
        }
        for(i in on.indices) if(on[i]) {
            val a=corner(i,i);val b=corner(i+SIDE,i);val c=corner(i+SIDE+1,i);val d=corner(i+1,i)
            quad(a,b,c,d);quad(d+1,c+1,b+1,a+1)
            if(!on[i-1]) edge(a,b)
            if(!on[i+SIDE]) edge(b,c)
            if(!on[i+1]) edge(c,d)
            if(!on[i-SIDE]) edge(d,a)
        }
        stereo?.restoreInterior(p,vertices)
        val xyz=p.copyOf(n);val indices=t.copyOf(r)
        // Follow the actual perimeter (including holes). Move top and foot
        // together by less than half a sample to reduce stair stepping.
        val temp=FloatArray(n)
        repeat(3) {
            xyz.copyInto(temp)
            for(j in 0 until n/6) {
                val a=previous[j];val b=next[j]
                if(a<0 || b<0) continue
                val k=j*6
                fun relax(axis:Int):Float {
                    val aim=.50f*temp[k+axis]+.25f*(temp[a*6+axis]+temp[b*6+axis])
                    // Keep the displacement below 1/4 of a grid step per
                    // axis so even the narrowest projected triangle cannot flip.
                    return (aim-p[k+axis]).coerceIn(-STEP*.20f,STEP*.20f)
                }
                val dx=relax(0);val dz=relax(2)
                val dy=plane.a*dx+plane.b*dz
                xyz[k]=p[k]+dx;xyz[k+1]=p[k+1]+dy;xyz[k+2]=p[k+2]+dz
                xyz[k+3]=p[k+3]+dx;xyz[k+4]=p[k+4]+dy;xyz[k+5]=p[k+5]+dz
            }
        }
        stereo?.adjustPerimeter(p,xyz,vertices,previous,next,plane)
        // Explicit line pairs prevent the renderer's triangle fallback from
        // hiding the object's relief. Only trace observed top perimeters.
        val outline=IntArray(next.count { it>=0 }*2)
        var k=0
        for(i in 0 until n/6) if(next[i]>=0) {
            outline[k++]=2*i
            outline[k++]=2*next[i]
        }
        return SpatialMeshChunkData(CrossViewDepth.ID,"桌上物件",xyz,
            RealMeshSource.computeSmoothNormals(xyz,indices),indices,
            Array(n/3) { SemanticCategory.OTHER },SemanticCategory.OTHER,outline) to (stereo?.sites ?: 0)
    }
}
