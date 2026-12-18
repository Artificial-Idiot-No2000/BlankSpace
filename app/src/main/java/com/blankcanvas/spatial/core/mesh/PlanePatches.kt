package com.blankcanvas.spatial.core.mesh

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Local angle checks alone can walk all the way round a rounded corner. Fit a fixed
 * reference to the largest face and, where possible, one broad neighbour. Opposite winding
 * is common on scans. All work here is done on mesh changes, never during aiming.
 */
internal class PlanePatches(private val d: SpatialMeshChunkData) {
    private val normals = FloatArray(d.triangleCount * 3)
    private val sizes = FloatArray(d.triangleCount)
    private val links = IntArray(normals.size) { -1 }
    private var bevel: IntArray? = null
    private var varied = false
    private var count = 0

    fun include(t: Int, a: Int, b: Int, c: Int): Boolean {
        val p = d.positions
        val u=p[b]-p[a]; val v=p[b+1]-p[a+1]; val w=p[b+2]-p[a+2]
        val x=p[c]-p[a]; val y=p[c+1]-p[a+1]; val z=p[c+2]-p[a+2]
        val nx=v*z-w*y; val ny=w*x-u*z; val nz=u*y-v*x
        val len=sqrt(nx*nx+ny*ny+nz*nz)
        if (len <= 1e-10f || !len.isFinite()) return false
        normals[t*3]=nx/len; normals[t*3+1]=ny/len; normals[t*3+2]=nz/len
        sizes[t]=len*.5f
        count++
        return true
    }

    private fun alignment(a: Int,b: Int): Float {
        val n=normals
        return abs(n[a]*n[b]+n[a+1]*n[b+1]+n[a+2]*n[b+2])
    }

    fun connect(edge: Int, other: Int): Boolean {
        val a=edge/3*3
        val b=other/3*3
        val cosine=alignment(a,b)
        if (links[other] != -1) return false
        if (cosine < .994522f) {
            // A needle-shaped triangle on a floor can flip its normal with
            // sub-millimetre movement. Keep only a one-way link to that edge.
            if (floorSliver(edge, b/3)) links[other] = -2-edge
            else if (floorSliver(other, a/3)) links[edge] = -2-other
            else if (cosine < .95106f) { // local turn over 18 degrees
                rememberBevel(edge,other)
                return false
            }
            if (links[edge] < -1 || links[other] < -1) {
                varied = true
                return true
            }
        }
        links[edge]=other/3
        links[other]=edge/3
        if (cosine<.9999995f) varied=true
        return true
    }

    // A narrow bevel can appear almost flat if a few millimetres of
    // material are represented by only one stretched quad. Use a real
    // crease at its far end for corroboration. Flat slivers by themselves
    // must not divide a wall.
    private fun rememberBevel(edge: Int, other: Int) {
        val t=edge/3
        val u=other/3
        if (abs(normals[t*3+1])>.5f || abs(normals[u*3+1])>.5f) return
        val p=d.positions
        val a=d.indices[edge]*3
        val b=d.indices[if (edge%3==2) edge-2 else edge+1]*3
        val height=abs(p[a+1]-p[b+1])
        if (height<.25f || 2f*maxOf(sizes[t],sizes[u])>.006f*height) return
        // Keep the far face for one turn, -2 for two distinct turns.
        val flags=bevel ?: IntArray(sizes.size) { -1 }.also { bevel=it }
        if (flags[t]!=u) flags[t]=if (flags[t]==-1) u else -2
        if (flags[u]!=t) flags[u]=if (flags[u]==-1) t else -2
        if (flags[t]==-2 || flags[u]==-2) varied=true
    }

    private fun onBevel(t: Int, aligned: Boolean): Boolean {
        val flags=bevel ?: return false
        val k=t*3
        val far=flags[t]
        // A coplanar strip can simply end at a sharp corner. Reject a
        // nearly parallel face only if the narrow return bends again.
        if (aligned && (far<0 || flags[far]!=-2)) return false
        if (!shortEdge(k)) return false
        if (far != -1) return true
        for (j in k..k+2) {
            val side=links[j]
            if (side>=0 && flags[side]!=-1) return true
        }
        return false
    }

    private fun floorSliver(edge: Int, base: Int): Boolean {
        if (sizes[base] < .05f || abs(normals[base*3+1]) < .999f) return false
        val p = d.positions
        val a = d.indices[edge]*3
        val b = d.indices[if (edge%3==2) edge-2 else edge+1]*3
        val dx = p[a]-p[b]
        val dz = p[a+2]-p[b+2]
        val length = sqrt(dx*dx+dz*dz)
        return length >= .1f && 2f*sizes[edge/3] < .0015f*length
    }

    private companion object {
        const val WALL_BAND = .0015f
        const val FLOOR_BAND = .002f
    }

    private var nx = 0f
    private var ny = 0f
    private var nz = 0f
    private var offset = 0f

    private fun shortEdge(k: Int): Boolean {
        val p = d.positions
        var a = d.indices[k+2]*3
        for (j in k..k+2) {
            val b = d.indices[j]*3
            val x = p[b]-p[a]
            val y = p[b+1]-p[a+1]
            val z = p[b+2]-p[a+2]
            if (x*x+y*y+z*z < .005f*.005f) return true
            a = b
        }
        return false
    }

    // A shallow return may shift less than a millimetre at the first
    // corner. Require a second, independent point on its far edge before
    // rejecting it. An isolated noisy vertex is not enough to split a wall.
    private fun shallowReturn(origin: Int, from: Int, face: Int): Boolean {
        val p = d.positions
        val idx = d.indices
        val k = face*3
        fun depth(v: Int) = (p[v]-p[origin])*nx + (p[v+1]-p[origin+1])*ny +
            (p[v+2]-p[origin+2])*nz - offset
        fun continuation(a: Int,b: Int,c: Int,v: Int): Boolean {
            // Compare the two displacements, not merely the depth. The
            // next facet can be the edge of an opening, not a second sample
            // of this panel. Reject fans and unrelated perpendicular sides.
            val x=p[c]-p[a]
            val y=p[c+1]-p[a+1]
            val z=p[c+2]-p[a+2]
            val dx=p[v]-p[b]-x
            val dy=p[v+1]-p[b+1]-y
            val dz=p[v+2]-p[b+2]-z
            val w=x*x+y*y+z*z
            return w in .0001f..1f && dx*dx+dy*dy+dz*dz < w*.025f
        }
        for (j in 0..2) if (links[k+j]==from) {
            val a=idx[k+j]*3
            val b=idx[k+(j+1)%3]*3
            val c=idx[k+(j+2)%3]*3
            val far=depth(c)
            if (abs(far)<.00065f) return false
            val near=depth(a)+depth(b)
            for (side in 1..2) {
                val other=links[k+(j+side)%3]
                if (other<0 || other==from) continue
                // The opposite corner across the diagonal provides the
                // other end of the return. Keep each sample local.
                for (m in 0..2) if (links[3*other+m]==face) {
                    val v=idx[3*other+(m+2)%3]*3
                    val continues=if (side==1) continuation(a,b,c,v) else continuation(b,a,c,v)
                    if (!continues) continue
                    val second=depth(v)
                    if (far*second<=0f) continue
                    val change=abs(far+second-near)
                    if (abs(second)>=.00065f && change>.0015f) return true
                    // A small return can have its own UV island, with two
                    // adjoining turns on the far side of the quad. A narrow
                    // trim facet can lose its apparent turn under noise.
                    if (abs(second)<.0005f || change<=.0012f) continue
                    val base = from*3
                    if ((base..base+2).any { idx[it]==a/3 || idx[it]==b/3 }) continue
                    var turns=0
                    var trim=false
                    for (e in other*3..other*3+2) {
                        val sideFace=links[e]
                        if (sideFace<0 || sideFace==face) continue
                        if (alignment(other*3,sideFace*3)<.99863f) turns++
                        else if (shortEdge(sideFace*3)) trim=true
                    }
                    if (turns==2 || turns==1 && trim) return true
                }
            }
        }
        return false
    }

    private fun nearPlane(source: Int, t: Int, tolerance: Float, sliver: Boolean = false, from: Int = -1): Boolean {
        val k = t*3
        if (!sliver) {
            val cosine = abs(nx*normals[k]+ny*normals[k+1]+nz*normals[k+2])
            if (cosine < .965926f) return false // 15 degrees on noisy mesh
            if (tolerance==WALL_BAND && onBevel(t,cosine>=.9999995f)) return false
            if (tolerance <= FLOOR_BAND && cosine < .999391f) {
                // A short return may lie right inside the depth band. A
                // long, thin triangle on a flat arch has no such short edge,
                // but up to 10 degrees of apparent tilt from quantisation.
                if (cosine < .984808f || shortEdge(k)) return false
            }
        }
        val p = d.positions
        val a = d.indices[source*3]*3
        var peak = .00065f
        var outside = -1
        for (j in k..k+2) {
            val b = d.indices[j]*3
            val distance = abs((p[b]-p[a])*nx+(p[b+1]-p[a+1])*ny+(p[b+2]-p[a+2])*nz-offset)
            if (distance > tolerance) return false
            if (distance > peak) {
                peak = distance
                outside = b
            }
        }
        if (outside >= 0 && tolerance == WALL_BAND && !sliver) {
            if (from >= 0 && shallowReturn(a,from,t)) return false
            // Account for independent errors along the three scan axes.
            // A diagonal wall can see a larger projected error.
            val step=.001f*(abs(nx)+abs(ny)+abs(nz)).coerceIn(1f,1.5f)
            if (peak<=step) return true
            for (j in k..k+2) {
                val b = d.indices[j]*3
                if (b == outside) continue
                val x = p[b]-p[outside]
                val y = p[b+1]-p[outside+1]
                val z = p[b+2]-p[outside+2]
                val width2=x*x+y*y+z*z
                if (width2 < 1f && abs(x*nx+y*ny+z*nz)>step+.0002f*width2) return false
            }
        }
        return true
    }

    /** Use the area-weighted orientation and centroid of two broad agreeing
     * facets. Otherwise a sub-millimetre error at one vertex can tilt the
     * reference far enough to lose the other end of a long wall. */
    private fun fit(source: Int, neighbour: Int) {
        val a = source*3
        val b = neighbour*3
        val p = d.positions
        val start = d.indices[a]*3
        val sign = if (normals[a]*normals[b]+normals[a+1]*normals[b+1]+normals[a+2]*normals[b+2]<0f) -1f else 1f
        val x = normals[a]*sizes[source] + sign*normals[b]*sizes[neighbour]
        val y = normals[a+1]*sizes[source] + sign*normals[b+1]*sizes[neighbour]
        val z = normals[a+2]*sizes[source] + sign*normals[b+2]*sizes[neighbour]
        val length = sqrt(x*x+y*y+z*z)
        if (!length.isFinite() || length<=0f) return
        nx = x/length
        ny = y/length
        nz = z/length
        // Only constrain a near-upright reference if its measured drift
        // along gravity is below the noise floor. Never snap the heading.
        if (abs(ny) < .00035f*(abs(nx)+abs(nz))) ny = 0f
        fun centroid(t: Int): Float {
            var sum = 0f
            for (i in 0..2) {
                val v = d.indices[t*3+i]*3
                sum += (p[v]-p[start])*nx + (p[v+1]-p[start+1])*ny + (p[v+2]-p[start+2])*nz
            }
            return sum/3f
        }
        offset = (centroid(source)*sizes[source] + centroid(neighbour)*sizes[neighbour]) /
            (sizes[source]+sizes[neighbour])
    }

    /** Small SLAM facets keep a wider band. The large modelled faces get
     * a much tighter test, including when the input contains slight drift. */
    private fun band(t: Int, parent: IntArray): Float {
        nx = normals[t*3]
        ny = normals[t*3+1]
        nz = normals[t*3+2]
        offset = 0f
        if (sizes[t] < .20f) return .025f
        var partner = -1
        for (j in 0..2) {
            val neighbour = links[t*3+j]
            if (neighbour < 0 || parent[neighbour] >= 0 || sizes[neighbour] < .05f ||
                partner >= 0 && sizes[neighbour] <= sizes[partner]) continue
            if (nearPlane(t,neighbour,.0001f) || sizes[neighbour] >= .20f &&
                alignment(t*3,neighbour*3) > .99999f && nearPlane(t,neighbour,.002f)) partner = neighbour
        }
        if (partner < 0) return .025f
        // Preserve the exact slope of a uniformly tilted wall, however tall.
        if (!nearPlane(t,partner,.00001f)) fit(t,partner)
        return if (abs(ny) > .99999f) FLOOR_BAND else WALL_BAND
    }

    /**
     * First-generation split saves used the largest triangle alone as the
     * reference, with no fitted normal or terminal sliver. Reuse the scan's
     * graph, areas, sort order and queue to recover those colour addresses.
     * This pass never controls the selectable or highlighted faces.
     */
    private fun earlierSlots(order: LongArray, queue: IntArray, current: IntArray): IntArray? {
        val old = IntArray(current.size) { -1 }
        val p = d.positions
        val idx = d.indices
        var changed = false
        // A signed terminal link used to be an ordinary edge or a hard break.
        // The current traversal is finished, so its scratch links can be reused.
        for (e in links.indices) if (links[e] < -1) {
            val other = -2-links[e]
            if (alignment(e/3*3,other/3*3) >= .95106f) {
                links[e] = other/3
                links[other] = e/3
            } else links[e] = -1
        }
        for (i in order.lastIndex downTo 0) {
            val first = order[i].toInt()
            if (old[first] >= 0) continue
            val k = first*3
            val a = idx[k]*3
            fun near(t: Int, tolerance: Float): Boolean {
                if (alignment(k,t*3) < .965926f) return false
                for (j in t*3..t*3+2) {
                    val b = idx[j]*3
                    val distance = (p[b]-p[a])*normals[k] + (p[b+1]-p[a+1])*normals[k+1] +
                        (p[b+2]-p[a+2])*normals[k+2]
                    if (abs(distance)>tolerance) return false
                }
                return true
            }
            var tolerance = .025f
            if (sizes[first]>=.2f) for (edge in k..k+2) {
                val neighbour=links[edge]
                if (neighbour>=0 && sizes[neighbour]>=.05f && near(neighbour,.0001f)) {
                    tolerance=.001f
                    break
                }
            }
            var read=0
            var size=1
            queue[0]=first
            old[first]=first
            while (read<size) {
                val t=queue[read++]
                if (current[t]!=first) changed=true
                for (edge in t*3..t*3+2) {
                    val neighbour=links[edge]
                    if (neighbour>=0 && old[neighbour]<0 && near(neighbour,tolerance)) {
                        old[neighbour]=first
                        queue[size++]=neighbour
                    }
                }
            }
        }
        return if (changed) old else null
    }

    fun assign(parent: IntArray,borders: ByteArray): IntArray? {
        if (count==0) return null
        // Flat grids need neither a sort nor per-neighbour plane distance checks.
        val order=if (varied) LongArray(count) else null
        if (order!=null) {
            var n=0
            for (t in sizes.indices) if (sizes[t]>0f)
                order[n++]=(sizes[t].toRawBits().toLong() shl 32) or t.toLong()
            order.sort()
        }
        val queue=IntArray(count)
        for (x in (order?.lastIndex ?: sizes.lastIndex) downTo 0) {
            val first=order?.get(x)?.toInt() ?: x
            if (sizes[first]<=0f || parent[first]>=0) continue
            val tolerance=if (varied) band(first,parent) else 0f
            var start=0
            var end=1
            queue[0]=first
            parent[first]=first
            while (start<end) {
                val t=queue[start++]
                for (j in 0..2) {
                    val dest=links[t*3+j]
                    if (dest == -1) continue
                    if (dest < -1) {
                        // Negative links encode a terminal edge. Never use it
                        // to propagate to a step or the next patch.
                        val edge = -2-dest
                        val leaf = edge/3
                        if (parent[leaf]<0 && nearPlane(first,leaf,minOf(tolerance,FLOOR_BAND),sliver=true)) {
                            parent[leaf]=first
                            borders[leaf]=(borders[leaf].toInt() and (1 shl (edge%3)).inv()).toByte()
                            borders[t]=(borders[t].toInt() and (1 shl j).inv()).toByte()
                        }
                        continue
                    }
                    if (parent[dest]<0 && (!varied || nearPlane(first,dest,tolerance,from=t))) {
                        parent[dest]=first
                        queue[end++]=dest
                    }
                    if (parent[dest]==first) borders[t]=(borders[t].toInt() and (1 shl j).inv()).toByte()
                }
            }
        }
        val earlier = if (order!=null) earlierSlots(order,queue,parent) else null
        for (t in sizes.indices) if (parent[t]==t) parent[t]=-1
        return earlier
    }
}
