package com.blankcanvas.spatial.core.mesh

import com.blankcanvas.spatial.core.paint.ChunkRayBvh
import com.blankcanvas.spatial.core.paint.PaintableChunk
import kotlin.math.*

/** World-space triangle soup, shared by the renderer and input. Never added to the locked room. */
internal class ForegroundPatch(val xyz: FloatArray, val human: Boolean) {
    val faces = xyz.size / 9
    private val tree = ChunkRayBvh(xyz, IntArray(xyz.size / 3) { it })
    fun nearest(origin: Vec3f, direction: Vec3f, limit: Float) =
        tree.trace(origin, direction, .005f, limit, hit)
    companion object {
        const val MAX_FACES = 8192
        private val hit = ChunkRayBvh.Hit { _,_,_,_,_ -> }
    }
}

internal sealed interface ForegroundResult {
    data object Clear : ForegroundResult
    data class Uncertain(val reason: Interruption) : ForegroundResult
    class Surface(val patch: ForegroundPatch) : ForegroundResult
}

/** One instance per live subscription. Only called on the mesh worker. */
internal class ForegroundExtractor(
    private val room: List<PaintableChunk>,
    unrevealed: List<FloatArray> = emptyList(),
) {
    private val stack = IntArray(64)
    private val hit = ChunkRayBvh.Hit { _,_,_,_,_ -> }

    // Locked mesh edges can be missed by a ray even at an unchanged vertex. Keep a
    // bounded, collision-resolving index of 1 cm cells. Probe adjacent cells only when
    // a 4 mm displacement crosses a cell boundary. The depth test still decides changes.
    private val cells: LongArray
    private val mask: Int
    private fun key(x: Int, y: Int, z: Int): Long =
        ((x.toLong() and 0x1fffff) shl 42) or ((y.toLong() and 0x1fffff) shl 21) or
            (z.toLong() and 0x1fffff)
    private fun slot(k: Long): Int {
        val h = k * -7046029254386353131L
        var pos = ((h ushr 32) xor h).toInt() and mask
        while (cells[pos] != Long.MIN_VALUE && cells[pos] != k) pos = (pos+1) and mask
        return pos
    }
    private fun cell(v: Float) = floor(v * 100f).toInt()

    init {
        val all = room.sumOf { it.vertexCount.toLong() } + unrevealed.sumOf { it.size / 3L }
        val total = all.coerceAtMost(262144L).toInt()
        var size = 2
        while (size < total * 2) size *= 2
        cells = LongArray(size) { Long.MIN_VALUE }
        mask = size - 1
        var remaining = size / 2
        fun index(coords: FloatArray) {
            for (i in 0 until coords.size - 2 step 3) {
                if (remaining == 0) return
                val code = key(cell(coords[i]), cell(coords[i+1]), cell(coords[i+2]))
                val index = slot(code)
                if (cells[index] == code) continue
                cells[index] = code
                remaining--
            }
        }
        for (chunk in room) index(chunk.data.positions)
        // Known but not revealed geometry can only veto static points. It is never
        // used as a receiver to justify a new cutout behind a hole in the painted room.
        for (coords in unrevealed) index(coords)
    }

    private fun known(p: Vec3f): Boolean {
        val exact = key(cell(p.x),cell(p.y),cell(p.z))
        if (cells[slot(exact)] == exact) return true
        for (x in cell(p.x-.004f)..cell(p.x+.004f))
            for (y in cell(p.y-.004f)..cell(p.y+.004f))
                for (z in cell(p.z-.004f)..cell(p.z+.004f)) {
                    val code = key(x,y,z)
                    if (code != exact && cells[slot(code)] == code) return true
                }
        return false
    }

    // For unlabelled objects we require observed free space between the live
    // surface and a real, previously mapped receiver. A hole is not evidence.
    private fun closer(p: Vec3f, eye: Vec3f, forward: Vec3f): Boolean {
        val delta = p-eye
        val d = delta.length()
        if (d !in .15f..3.2f || delta.dot(forward) < max(.15f, .48f*d)) return false
        if (known(p)) return false
        val dir = delta*(1f/d)
        var old = 10f
        for (chunk in room) {
            old = chunk.rayBvh.traceWithStack(eye,dir,.025f,old,hit,stack)
            if (old < d + .16f) return false
        }
        return old < 10f
    }

    // A single isolated class vote in a triangle fan entirely behind the eyes
    // cannot occlude the view. Never suppress a near point, many labels, bad
    // geometry or even one adjacent triangle that reaches the viewing side.
    private fun isolatedBehind(eye:Vec3f, forward:Vec3f, count:Int, indices:List<Int>,
                               human:(Int)->Boolean, point:(Int)->Vec3f):Boolean {
        if (forward.lengthSquared() !in .99f..1.01f) return false
        var id=-1
        for (i in 0 until count) if(human(i)) {
            if (id!=-1) return false
            id=i
        }
        if (id<0 || !((point(id)-eye).dot(forward)<-.60f)) return false
        var faces=0
        for (t in indices.indices step 3) {
            if (indices[t]!=id && indices[t+1]!=id && indices[t+2]!=id) continue
            for (k in t..t+2) {
                val v=indices[k]
                if (v !in 0 until count || !((point(v)-eye).dot(forward)<-.35f)) return false
            }
            faces++
        }
        return faces>0
    }

    /** Per-vertex labelling matters: an anchor can contain a wall, a person and a chair.
     * Retain actual mesh connectivity. Do not triangulate across empty space or use a box. */
    fun extract(eye: Vec3f, forward: Vec3f, count: Int, indices: List<Int>, hasHuman: Boolean,
                isHuman: (Int) -> Boolean, position: (Int) -> Vec3f): ForegroundResult {
        val unsafe = ForegroundResult.Uncertain(if (hasHuman) Interruption.PERSON else Interruption.NEW_SURFACE)
        if (count !in 3..120000 || indices.size !in 3..720000 || indices.size%3!=0 ||
            !eye.lengthSquared().isFinite() || !forward.lengthSquared().isFinite()) return unsafe
        if (hasHuman && isolatedBehind(eye,forward,count,indices,isHuman,position))
            return extract(eye,forward,count,indices,false,isHuman,position)
        val points = arrayOfNulls<Vec3f>(count)
        val flags = ByteArray(count)
        var people = 0
        var nearby = 0
        var farHuman = false
        for (i in 0 until count) {
            val p = position(i)
            if (!p.lengthSquared().isFinite()) return unsafe
            points[i] = p
            if (hasHuman && isHuman(i)) {
                val delta = p-eye
                // All vertices may be >15 cm away and still span the near plane.
                if (delta.dot(forward) < .15f) return unsafe
                if (delta.lengthSquared() > 5f*5f) {
                    farHuman=true
                    continue
                }
                flags[i]=2
                people++
            } else if (closer(p,eye,forward)) {
                flags[i]=1
                nearby++
            }
        }
        if (farHuman || hasHuman && people == 0) return unsafe
        if (people == 0 && nearby < 4) return ForegroundResult.Clear

        // Qualify each connected component separately. A valid torso on one side of a tile
        // must not admit unrelated speckles on a wall on the opposite side.
        val parents = IntArray(count) { -1 }
        fun root(index: Int): Int {
            var node = index
            while (parents[node] >= 0) {
                val parent = parents[node]
                if (parents[parent] >= 0) parents[node] = parents[parent]
                node = parent
            }
            return node
        }
        fun join(a: Int, b: Int) {
            val left = root(a)
            val right = root(b)
            if (left == right) return
            val big = if (parents[left] < parents[right]) left else right
            val small = if (big == left) right else left
            parents[big] += parents[small]
            parents[small] = big
        }
        val candidates = IntArray(min(indices.size / 3, ForegroundPatch.MAX_FACES))
        val areas = FloatArray(count)
        val tagged = BooleanArray(count)
        var size = 0
        for (t in indices.indices step 3) {
            val a = indices[t]
            val b = indices[t+1]
            val c = indices[t+2]
            if (a !in 0 until count || b !in 0 until count || c !in 0 until count) return unsafe
            val fa = flags[a].toInt()
            val fb = flags[b].toInt()
            val fc = flags[c].toInt()
            if (fa == 0 || fb == 0 || fc == 0) continue
            val person = fa + fb + fc >= 5
            if (!person && fa + fb + fc != 3) continue
            val p = points[a]!!
            val q = points[b]!!
            val r = points[c]!!
            val maxEdge = if (person) .46f else .70f
            if (maxOf(p.distanceSquaredTo(q), q.distanceSquaredTo(r), p.distanceSquaredTo(r)) >
                maxEdge * maxEdge) continue
            val area = (q-p).cross(r-p).length() * .5f
            if (area < .0000005f) continue
            if (!person && !closer((p+q+r)*(1f/3f), eye, forward)) continue
            if (size >= candidates.size) return unsafe
            candidates[size++] = t
            join(a,b)
            join(a,c)
            areas[a] += area
            if (person) tagged[a] = true
        }
        if (size == 0) return if (hasHuman || nearby >= 8) unsafe else ForegroundResult.Clear
        for (i in 0 until count) {
            if (areas[i] == 0f) continue
            val component = root(i)
            if (i != component) {
                areas[component] += areas[i]
                if (tagged[i]) tagged[component] = true
            }
        }
        val output = FloatArray(size * 9)
        var n = 0
        var taggedUsed = 0
        for (face in 0 until size) {
            val start = candidates[face]
            val component = root(indices[start])
            if (-parents[component] < 4 || areas[component] < (if (tagged[component]) .003f else .008f)) continue
            for (j in start..start+2) {
                val i = indices[j]
                val point = points[i]!!
                output[n++] = point.x
                output[n++] = point.y
                output[n++] = point.z
                if (flags[i].toInt() == 2) {
                    taggedUsed++
                    flags[i] = 0
                }
            }
        }
        if (hasHuman && taggedUsed * 4 < people * 3) return unsafe
        if (n == 0) return if (nearby >= 8) unsafe else ForegroundResult.Clear
        val coords = if (output.size == n) output else output.copyOf(n)
        return ForegroundResult.Surface(ForegroundPatch(coords, hasHuman))
    }
}

/** Only the main thread owns live visibility and ray blocking. */
internal class ForegroundSet {
    private class Entry(val patch:ForegroundPatch,val at:Long)
    private val active=LinkedHashMap<String,Entry>()
    var faces=0
        private set
    val present get()=active.isNotEmpty()
    val human get()=active.values.any { it.patch.human }
    var dirty=false
        private set
    fun uploaded() { dirty=false }
    fun clear() {
        dirty=dirty || present
        active.clear()
        faces=0
    }
    fun replace(id:String, result:ForegroundResult, stamp:Long, now:Long):Interruption? {
        val prior=active[id]
        if (prior!=null && stamp<prior.at) return null
        if (result is ForegroundResult.Uncertain) return result.reason
        val next=(result as? ForegroundResult.Surface)?.patch
        if (next!=null && now-stamp>TIMEOUT) return Interruption.FEED_LOST
        if (prior!=null) {
            active.remove(id)
            faces-=prior.patch.faces
            dirty=true
        }
        if (next!=null) {
            if (faces+next.faces>ForegroundPatch.MAX_FACES || active.size>=24) return Interruption.FEED_LOST
            active[id]=Entry(next,stamp)
            faces+=next.faces
            dirty=true
        }
        return null
    }
    fun overdue(now:Long)=active.values.any { now-it.at>TIMEOUT }
    fun copyInto(out:FloatArray) {
        var offset=0
        for (entry in active.values) {
            val data=entry.patch.xyz
            data.copyInto(out,offset)
            offset+=data.size
        }
    }
    fun blocks(origin:Vec3f,direction:Vec3f,limit:Float):Boolean {
        if (!present || limit<=.005f) return false
        val dir=direction.normalized()
        for (entry in active.values) if (entry.patch.nearest(origin,dir,limit)<limit) return true
        return false
    }
    companion object { const val TIMEOUT=900L }
}
