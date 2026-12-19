package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.Vec3f
import kotlin.math.*

/** HMD tracking and MeshAnchor use the same OpenXR origin. Roll cannot be recovered from gaze. */
internal data class DepthPose(
    val ms:Long, val eye:Vec3f, val forward:Vec3f, val up:Vec3f
) {
    val right = forward.cross(up).normalized()
    fun valid():Boolean = eye.lengthSquared().isFinite() && forward.lengthSquared() in .99f..1.01f &&
        up.lengthSquared() in .99f..1.01f && abs(forward.dot(up)) < .01f

    fun near(other:DepthPose, metres:Float=.018f, cos:Float=.99975f):Boolean =
        eye.distanceSquaredTo(other.eye) <= metres*metres && forward.dot(other.forward)>=cos &&
            up.dot(other.up)>=cos
}

internal data class DepthFrame @JvmOverloads constructor(
    val pose:DepthPose, val pixels:FloatArray, val referenceOnly:Boolean=false, val stereo:StereoPoints?=null,
    val rgb:StereoPair?=null,val layer:StereoLayer?=null
) {
    init { require(pixels.size==COUNT) }
    companion object {
        const val W=160
        const val H=128
        const val COUNT=W*H
        const val CX=(W-1)*.5f
        const val CY=(H-1)*.5f
        fun usable(v:Float) = v in .35f..5.5f
    }
}

/** A burst may span several readings. Duplicated or stale tensors are not independent evidence. */
internal class DepthBursts @JvmOverloads constructor(initial:List<DepthFrame> = emptyList(),private val target:Boolean=false,
                     private val mode:DetailMode=DetailMode.ROOM) {
    private val walking=mode.continuous
    private val item=mode==DetailMode.ITEM
    private val capacity=limit(mode)
    private val partial=ArrayList<DepthFrame>(3)
    private val hashes=LinkedHashSet<Int>()
    private val views=ArrayList<DepthFrame>(initial)
    private val partners=BooleanArray(capacity)
    // The 96-entry sensor history also contains rejected reads. A retained WALK
    // observation can outlive it. Keep one compact hash alongside each view.
    private val keptHashes=if(mode==DetailMode.WALK) IntArray(capacity) else null
    private val walkDirections=if(mode==DetailMode.WALK) IntArray(capacity) else null
    private val walkDetails=if(mode==DetailMode.WALK) WalkDetails(capacity) else null
    var translated=0
        private set
    var missedTarget=0
        private set

    init {
        require(initial.size<capacity)
        for((index,frame) in initial.withIndex()) {
            val hash=frame.pixels.contentHashCode()
            hashes.add(hash)
            keptHashes?.set(index,hash)
            link(index)
        }
    }
    var unique=0
        private set
    var rejected=0
        private set
    var replaced=0
        private set
    var capacityRejected=0
        private set
    var repeated=0
        private set
    var settling=0
        private set
    val count get()=views.size
    val ready get()=count>=capacity && mode!=DetailMode.WALK

    private var interrupted=false
    var reconciled=0
        private set

    fun pause() {
        if (partial.isNotEmpty()) interrupted=true
    }
    fun resetPose() {
        partial.clear()
        interrupted=false
    }
    // Count each eligible viewpoint once. Mirror the geometry tested by
    // CrossViewDepth so a large step or pure head turn cannot unlock fusion.
    private fun link(i:Int) {
        val f=views[i]
        if(f.referenceOnly) return
        for(j in 0 until i) {
            val g=views[j]
            if(walking && !g.referenceOnly) {
                if(partners[i] && partners[j]) continue
                val d=f.pose.eye-g.pose.eye
                val minimum=if(item) .0016f else .0049f
                if(abs(f.pose.ms-g.pose.ms)<140L || f.pose.forward.dot(g.pose.forward)<.50f ||
                    d.lengthSquared()>1.21f || min(d.cross(f.pose.forward).lengthSquared(),
                        d.cross(g.pose.forward).lengthSquared())<minimum) continue
                if(!partners[i]) { translated++;partners[i]=true }
                if(!partners[j]) { translated++;partners[j]=true }
                continue
            }
            if(g.referenceOnly || abs(f.pose.ms-g.pose.ms)<420L ||
                f.pose.forward.dot(g.pose.forward)<=.55f) continue
            val d=f.pose.eye-g.pose.eye
            if(d.lengthSquared() !in .0081f..1.44f ||
                min(d.cross(f.pose.forward).lengthSquared(),d.cross(g.pose.forward).lengthSquared())<.0081f) continue
            if(!partners[i]) { translated++;partners[i]=true }
            if(!partners[j]) { translated++;partners[j]=true }
        }
    }
    fun attachStereo(sample:StereoPoints):Boolean {
        val last=views.lastOrNull() ?: return false
        if(last.referenceOnly || views.any { it.stereo?.digest==sample.digest }) return false
        views[views.lastIndex]=last.copy(stereo=sample)
        return true
    }
    fun snapshot()=views.toList()
    private fun retained(pixels:FloatArray,hash:Int,end:Int):Boolean {
        val kept=keptHashes ?: return false
        for(i in 0 until end) if(kept[i]==hash && views[i].pixels.contentEquals(pixels)) return true
        return false
    }

    // Refresh may reuse the last pose but must not re-date someone else's
    // depth buffer as a new observation at a different position.
    fun freshForPair(pixels:FloatArray):Boolean =
        keptHashes==null || !retained(pixels,pixels.contentHashCode(),views.lastIndex)

    fun covered(p:DepthPose):Boolean = views.any {
        !it.referenceOnly && when {
            item -> it.pose.near(p,.021f,.9985f)
            // At capacity a modest roll at the same position and direction
            // contributes no parallax. Don't evict a translated observation
            // just to change the orientation of the image corners.
            walking && views.size==capacity -> it.pose.near(p,.054f,.995f) ||
                (it.pose.eye.distanceSquaredTo(p.eye)<=.011f*.011f &&
                    it.pose.forward.dot(p.forward)>=.99984f && it.pose.up.dot(p.up)>=.952f)
            walking -> it.pose.near(p,.054f,.995f)
            else -> it.pose.near(p,.115f,.976f)
        }
    }

    fun nearForStereo(fresh:DepthFrame?=null):Boolean {
        val last=fresh ?: views.lastOrNull() ?: return false
        val limit=if(item) 1.17f else 1.85f
        var count=0
        for(y in 42..85 step 2) for(x in 51..108 step 2) {
            if(last.pixels[y*DepthFrame.W+x] in .35f..limit && ++count>=55) return true
        }
        return false
    }
    fun wantPair(now:Long,fresh:DepthFrame?=null):Boolean {
        if(!walking) return false
        val last=views.lastOrNull() ?: return false
        val prior=views.filter { it.rgb?.released==false }
        if(prior.size>=(if(item) 7 else 12) ||
            prior.any { it.pose.near(last.pose,if(item) .055f else .19f,.952f) } ||
            prior.lastOrNull()?.let { now-it.pose.ms<if(item) 300 else 620 }==true) return false
        return nearForStereo(fresh)
    }

    /** When the user pauses after a step, the first RGB read may be too
     * early or the service still warming up. Refresh the last observation
     * only, with fresh depth. This does not create a second vote. */
    fun canRefresh(p:DepthPose,enabledAt:Long=-1L):Boolean {
        if(!walking) return false
        val f=views.lastOrNull() ?: return false
        // The permission sheet can outlast the original retry window. Allow a
        // bounded new attempt, always replacing depth and RGB together.
        return f.rgb?.released!=false && p.ms-f.pose.ms>=110 &&
            p.ms-max(f.pose.ms,enabledAt) in 0..8000 &&
            p.near(f.pose,.011f,.99984f) && wantPair(p.ms)
    }

    fun attachPair(pair:StereoPair,refresh:DepthFrame?=null,enabledAt:Long=-1L) {
        check(walking && views.isNotEmpty())
        val previous=views.last()
        require(previous.rgb?.released!=false)
        if(refresh!=null) {
            require(canRefresh(refresh.pose,enabledAt) && nearForStereo(refresh) && freshForPair(refresh.pixels))
            require(refresh.pixels.count(DepthFrame::usable)>=DepthFrame.COUNT/10)
        }
        views[views.lastIndex]=(refresh ?: previous).copy(rgb=pair)
        if(refresh!=null) {
            keptHashes?.set(views.lastIndex,refresh.pixels.contentHashCode())
            walkDetails?.invalidate(views.lastIndex)
            partners.fill(false);translated=0
            for(i in views.indices) link(i)
        }
    }

    // Keep the whole route represented. At capacity trade a redundant pair
    // for a genuinely new angle; the first 180 frames must not win by default.
    private fun makeRoom(frame:DepthFrame):Boolean {
        fun separation(a:DepthPose,b:DepthPose):Float =
            a.eye.distanceSquaredTo(b.eye)+.8f*(1f-a.forward.dot(b.forward)).coerceAtLeast(0f)+
                .16f*(1f-a.up.dot(b.up)).coerceAtLeast(0f)
        // Include the candidate so the last witness can be replaced in kind.
        // Recompute from live poses after refreshes and earlier evictions.
        val directions=checkNotNull(walkDirections)
        var seen=WalkCoach.evidence(frame)
        var shared=0
        var nearest=Float.MAX_VALUE
        for(i in views.indices) {
            val f=views[i]
            nearest=min(nearest,separation(f.pose,frame.pose))
            val bits=WalkCoach.evidence(f)
            directions[i]=bits
            shared=shared or (seen and bits)
            seen=seen or bits
        }
        val uniqueDirections=seen and shared.inv()
        fun removable(index:Int):Boolean = (directions[index] and uniqueDirections)==0 &&
            views[index].rgb?.released!=false && views[index].layer==null &&
            !(translated==2 && partners[index])
        // Be conservative only for an isolated two-view near detail.
        // Both already have a real partner. If no third pose can be in
        // either camera neighbourhood, they can only support each other.
        fun isolated(i:Int,j:Int):Boolean {
            if(!partners[i] || !partners[j]) return false
            val a=views[i].pose
            val b=views[j].pose
            fun nearby(p:DepthPose):Boolean =
                (p.eye.distanceSquaredTo(a.eye)<=1.21f && p.forward.dot(a.forward)>=.50f) ||
                (p.eye.distanceSquaredTo(b.eye)<=1.21f && p.forward.dot(b.forward)>=.50f)
            if(nearby(frame.pose)) return false
            for(k in views.indices) if(k!=i && k!=j && !views[k].referenceOnly &&
                nearby(views[k].pose)) return false
            return nearForStereo(views[i]) && nearForStereo(views[j])
        }
        var lowest=nearest*.95f
        var drop=-1
        val details=checkNotNull(walkDetails)
        details.begin()
        for(i in 1 until views.size) for(j in 0 until i) {
            val dist=separation(views[i].pose,views[j].pose)
            if(dist>=lowest) continue
            // Do not lose the only translation pair that enables a solve.
            if((!removable(j) && !removable(i)) || isolated(i,j)) continue
            // A close camera can have seen a different side of a thin object.
            // Prefer the old tie-break, then try its neighbour, then other pairs.
            val pick=when {
                removable(j) && !details.last(j,views,frame) -> j
                removable(i) && !details.last(i,views,frame) -> i
                else -> continue
            }
            drop=pick;lowest=dist
        }
        if(drop<0) return false
        details.remove(drop)
        keptHashes?.let { it.copyInto(it,drop,drop+1,views.size) }
        views.removeAt(drop)
        partners.fill(false);translated=0
        for(i in views.indices) link(i)
        return true
    }

    private fun moving(frame:DepthFrame,end:DepthPose,requestMs:Long,hash:Int):Boolean {
        val p=frame.pose
        val last=views.lastOrNull()?.pose
        if(ready || requestMs !in 0L..80L || frame.referenceOnly || !p.valid() || !end.valid() ||
            end.ms-p.ms !in 0L..120L || !p.near(end,if(item) .013f else .035f,if(item) .9997f else .9988f) ||
            last!=null && p.ms-last.ms<72 || covered(p)) { rejected++;return false }
        var good=0
        var center=0
        for(i in frame.pixels.indices) {
            val z=frame.pixels[i]
            if(!DepthFrame.usable(z)) continue
            good++
            if(z<=1.25f && i%160 in 74..85 && i/160 in 58..69) center++
        }
        if(item && (center<20 || p.forward.y>-.22f)) { missedTarget++;rejected++;return false }
        if(good<DepthFrame.COUNT/10) { rejected++;return false }
        if(views.size==capacity) {
            if(!makeRoom(frame)) { capacityRejected++;rejected++;return false }
            replaced++
        }
        keptHashes?.set(views.size,hash)
        views.add(frame);link(views.lastIndex)
        return true
    }

    // Accept short stationary bursts. After a pause require a much closer pose
    // AND scene consistency over the entire image. An isolated bad sample
    // must never add a surface. Do not turn an invalid pixel into a far wall.
    fun push(frame:DepthFrame, end:DepthPose, requestMs:Long):Boolean {
        val a=frame.pose
        val hash=frame.pixels.contentHashCode()
        if (!hashes.add(hash)) { repeated++;return false }
        if (hashes.size>96) hashes.remove(hashes.first())
        if(retained(frame.pixels,hash,views.size)) { repeated++;return false }
        unique++
        if(walking) return moving(frame,end,requestMs,hash)
        if (ready || requestMs !in 0..105 || !a.valid() || !end.valid() ||
            end.ms-a.ms !in 0..160 || !a.near(end) || covered(a)) {
            resetPose()
            rejected++
            return false
        }
        var good=0; var lo=Float.MAX_VALUE; var hi=0f
        for (d in frame.pixels) if (DepthFrame.usable(d)) { good++;lo=min(lo,d);hi=max(hi,d) }
        if (good<DepthFrame.COUNT/10 || hi-lo<.026f) { rejected++;return false }
        if (partial.isNotEmpty()) {
            val first=partial.first().pose
            if (a.ms<=partial.last().pose.ms || a.ms-first.ms>2100 && !interrupted ||
                a.ms-first.ms>32000 || !a.near(first,.016f,.99982f) ||
                !end.near(first,.019f,.99975f)) resetPose()
            if (interrupted && (!a.near(first,.006f,.99998f) || !end.near(first,.006f,.99998f) ||
                    !first.near(partial.last().pose,.006f,.99998f))) resetPose()
        }
        partial.add(frame)
        if (partial.size<3) return false
        val p=partial[0];val q=partial[1];val r=partial[2]
        val resumed=interrupted
        resetPose()
        if (r.pose.ms-p.pose.ms < 95) { rejected++; return false }
        val fused=FloatArray(DepthFrame.COUNT)
        var keep=0
        var visible=0
        var still=0
        for (i in fused.indices) {
            val x=p.pixels[i]; val y=q.pixels[i]; val z=r.pixels[i]
            if (DepthFrame.usable(x) || DepthFrame.usable(y) || DepthFrame.usable(z)) visible++
            if (!DepthFrame.usable(x) || !DepthFrame.usable(y) || !DepthFrame.usable(z)) continue
            val low=minOf(x,y,z); val high=maxOf(x,y,z)
            if (high-low > (if (resumed) .014f + low*.015f else .019f + low*.019f)) continue
            if(abs(x-z)<minOf(.010f,.004f+.003f*low)) still++
            fused[i]=x+y+z-low-high
            keep++
        }
        // The first few frames after a head turn can still converge even
        // while tracking appears stationary. Slide past them instead of pinning
        // a sparse early observation for the remainder of the scan.
        if(!resumed && (keep*100<visible*76 || still*100<keep*60)) {
            partial.add(q)
            partial.add(r)
            settling++
            rejected++
            return false
        }
        if (keep<DepthFrame.COUNT/10 || (resumed && (keep<DepthFrame.COUNT/3 || keep*100<visible*82))) {
            rejected++
            return false
        }
        val next=DepthFrame(q.pose,fused,referenceOnly=resumed)
        if(target && views.isEmpty() && (resumed || DepthVolume.target(next,DepthLens())==null)) {
            missedTarget++
            rejected++
            return false
        }
        if(resumed) reconciled++
        views.add(next)
        link(views.lastIndex)
        return true
    }
    companion object {
        const val MAX_VIEWS=40
        const val WALK_LIMIT=180
        fun limit(mode: DetailMode) = when (mode) {
            DetailMode.WALK -> WALK_LIMIT
            DetailMode.ITEM -> 60
            else -> MAX_VIEWS
        }
    }
}

/** These are projection hypotheses, not factory calibration. Depth may be radial range
 * or camera Z. The selection is verified against independent projected geometry. */
internal data class DepthLens(
    val fx:Float=57.05f, val fy:Float=64f,
    val radial:Boolean=false, val invertY:Boolean=false
) {
    fun dx(x:Float)=(x-DepthFrame.CX)/fx
    fun dy(y:Float)=(DepthFrame.CY-y)/(if (invertY) -fy else fy)
    fun u(x:Float,z:Float)=DepthFrame.CX+x*fx/z
    fun v(y:Float,z:Float)=DepthFrame.CY-y*(if(invertY) -fy else fy)/z
    fun axial(x:Float,y:Float,length:Float):Float {
        if (!radial) return length
        val a=dx(x);val b=dy(y)
        return length/sqrt(1f+a*a+b*b)
    }
    fun point(pose:DepthPose,x:Float,y:Float,z:Float):Vec3f =
        pose.eye + pose.forward*z + pose.right*(dx(x)*z) + pose.up*(dy(y)*z)
}
