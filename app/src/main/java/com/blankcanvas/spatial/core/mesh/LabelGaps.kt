package com.blankcanvas.spatial.core.mesh

import com.blankcanvas.spatial.core.mesh.SemanticCategory.*
import kotlin.math.abs

/**
 * One or two tiny completely unlabelled triangles can interrupt an otherwise
 * well observed leaf or cushion. Interior gaps need original labels across
 * different edges. Terminal leaves require a narrow, continuous strip.
 * A filled-in label never votes for any other face.
 * The edge lists borrow the scratch space used later by SurfaceAnalysis.
 */
internal class LabelGaps(
    private val d: SpatialMeshChunkData,
    private val points: IntArray,
    private val raw: IntArray,
    private val votes: IntArray,
    private val heads: IntArray,
    private val links: IntArray,
) {
    private val idx = d.indices

    private fun vertex(edge: Int) = points[idx[edge]]
    private fun end(edge: Int) = if (edge%3==2) edge-2 else edge+1

    private fun smallPatch(t: Int): Int {
        val k=t*3
        val a=votes[vertex(k)]
        val b=votes[vertex(k+1)]
        val c=votes[vertex(k+2)]
        val solid=(a ushr 31)+(b ushr 31)+(c ushr 31)
        if (solid>=2) return 0
        val bits=(a or b or c) and Int.MAX_VALUE
        if (bits.countOneBits()!=1) return 0
        val type=SemanticCategory.entries[bits.countTrailingZeroBits()]
        val limit=when (type) {
            PLANT -> .06f
            SOFA, BED, CHAIR -> {
                if (solid==0 || a==0 || b==0 || c==0) return 0
                .08f
            }
            else -> return 0
        }
        val p=d.positions
        for (e in k..k+2) {
            val i=idx[e]*3
            val j=idx[end(e)]*3
            val x=p[i]-p[j]
            val y=p[i+1]-p[j+1]
            val z=p[i+2]-p[j+2]
            if (x*x+y*y+z*z>limit*limit) return 0
        }
        return type.ordinal+1
    }

    /** Return the third corner opposite an edge. An ambiguous edge vetoes the patch. */
    private fun opposite(edge: Int): Int {
        val a=vertex(edge)
        val b=vertex(end(edge))
        val hi=maxOf(a,b)
        var candidate=-1
        var e=heads[minOf(a,b)]
        while (e>=0) {
            if (e!=edge && (vertex(e)==hi || vertex(end(e))==hi)) {
                if (candidate>=0) return -2
                candidate=end(end(e))
            }
            e=links[e]
        }
        return candidate
    }

    private val plantTag = PLANT.ordinal+1
    private val plantBit = 1 shl PLANT.ordinal

    // On a terminal leaf the open end has no further samples. Only follow
    // a unique strip of up to two tiny facets back to a real plant sample.
    // Detect a fold using the two opposite corners, independent of winding.
    private fun point(corner: Int): Vec3f {
        val k=idx[corner]*3
        return Vec3f(d.positions[k],d.positions[k+1],d.positions[k+2])
    }

    private fun inward(face: Int, skip: Int): Int {
        var result=-1
        var edge=-1
        for (e in face*3..face*3+2) {
            val corner=opposite(e)
            if (corner == -2) return -1
            if (corner<0 || corner/3==skip) continue
            if (result>=0) return -1
            result=corner
            edge=e
        }
        if (edge<0) return -1
        val p=point(edge)
        val axis=point(end(edge))-p
        val a=axis.cross(point(end(end(edge)))-p)
        val b=axis.cross(point(result)-p)
        val dot=a.dot(b)
        if (dot>=0f) return -1
        val scale=a.lengthSquared()*b.lengthSquared()
        if (dot*dot<.5f*scale) {
            // The normal of a very thin tip can rotate considerably with
            // sub-millimetre noise. Require a measured opposite corner and
            // independent support directly across this edge. Never chain it.
            if (skip>=0 || dot*dot<.25f*scale || a.lengthSquared()>.0025f*.0025f*axis.lengthSquared() ||
                raw[vertex(result)]!=plantBit || !supportedPlant(result)) return -1
        }
        return result
    }

    private fun observed(t: Int): Boolean {
        val k=3*t
        return (raw[vertex(k)] or raw[vertex(k+1)] or raw[vertex(k+2)])==plantBit
    }

    private fun supportedPlant(corner: Int): Boolean {
        val k=corner/3*3
        val a=votes[vertex(k)]
        val b=votes[vertex(k+1)]
        val c=votes[vertex(k+2)]
        return ((a or b or c) and Int.MAX_VALUE)==plantBit &&
            (a ushr 31)+(b ushr 31)+(c ushr 31)>=2
    }

    private fun leafEnd(t: Int,tags: ByteArray) {
        val next=inward(t,-1)
        if (next<0) return
        if (!supportedPlant(next)) {
            val inner=next/3
            if (abs(tags[inner].toInt())!=plantTag) return
            val root=inward(inner,t)
            if (root<0 || raw[vertex(root)]!=plantBit || !supportedPlant(root)) return
            // With no observed vertex on the end itself, also require a taper.
            fun width2(opposite: Int) = point(end(opposite)).distanceSquaredTo(point(end(end(opposite))))
            if (!observed(t) && width2(next)>width2(root)) return
            tags[inner]=plantTag.toByte()
        }
        tags[t]=plantTag.toByte()
    }

    private fun bounded(t: Int, tags: ByteArray): Boolean {
        val k=t*3
        for (e in k..k+2) if (raw[vertex(e)]!=0 || votes[vertex(e)]==0) return false
        var source=-1
        var independent=false
        var second=-1
        var face=t
        while (true) {
            var witnessed=false
            for (edge in face*3..face*3+2) {
                val corner=opposite(edge)
                if (corner == -2) return false
                if (corner == -1) continue
                val v=vertex(corner)
                if (raw[v]!=0) {
                    witnessed=true
                    if (source<0) source=v else if (source!=v) independent=true
                } else if (votes[v]<0 && abs(tags[t].toInt())==plantTag && supportedPlant(corner)) {
                    // Across a leaf edge the opposite corner can itself
                    // see two distinct original locations. Still require
                    // a direct sample on another side of this triangle.
                    independent=true
                } else if (corner/3!=t) {
                    if (second>=0 || abs(tags[corner/3].toInt())!=abs(tags[t].toInt())) return false
                    second=corner/3
                }
            }
            if (!witnessed) return false
            if (second<0 || face==second) return independent
            face=second
        }
    }

    /** Bound any gap by graph distance to a measured corner, regardless of
     * how many other triangles the component contains. */
    private fun closeToSample(k: Int): Boolean {
        for (e in k..k+2) {
            val c = opposite(e)
            if (c<0) continue
            if (d.vertexSemantics[idx[c]]==PLANT) return true
            for (edge in c/3*3..c/3*3+2) {
                val root = opposite(edge)
                if (root>=0 && d.vertexSemantics[idx[root]]==PLANT) return true
            }
        }
        return false
    }

    // A small open blade may have only two original labels, each at a
    // different end. Check its OWN welded component, not votes propagated
    // along a chain. Require many other independently observed blades.
    private fun recoverLeaves(tags: ByteArray) {
        if (tags.none { it < 0 }) return
        val p = d.positions
        val state = ByteArray(tags.size)
        val seen = IntArray(points.size)
        val queue = IntArray(tags.size)
        var examples = 0
        for (seed in tags.indices) {
            if (state[seed].toInt()!=0) continue
            var head = 0
            var count = 1
            queue[0] = seed
            state[seed] = 1
            var positions = 0
            var known = 0
            var sharedPair = false
            var boundary = 0
            var area = 0f
            var valid = true
            var gap = false
            while (head < count) {
                val t = queue[head++]
                val k = t*3
                if (tags[t]<0) gap = true
                var observed = 0
                for (e in k..k+2) {
                    val v = vertex(e)
                    // Never count coincident UV copies, conflicting edges or
                    // another blade touching this one only at a point.
                    val sample = d.vertexSemantics[idx[e]]==PLANT
                    if (sample) observed++
                    if (abs(seen[v])!=seed+1) {
                        seen[v] = -(seed+1)
                        positions++
                    }
                    if (sample && seen[v]<0) {
                        seen[v] = seed+1
                        known++
                    }
                    val corner = opposite(e)
                    if (corner == -2) valid = false
                    if (corner < 0) boundary++
                    else {
                        val neighbour = corner/3
                        if (state[neighbour].toInt()==0) {
                            queue[count++] = neighbour
                            state[neighbour] = 1
                        }
                        if (tags[t]<0) {
                            val start = point(e)
                            val axis = point(end(e))-start
                            val a = axis.cross(point(end(end(e)))-start)
                            val b = axis.cross(point(corner)-start)
                            if (a.dot(b)>=0f) valid = false
                        }
                    }
                    val i = idx[e]*3
                    val j = idx[end(e)]*3
                    val x = p[i]-p[j]
                    val y = p[i+1]-p[j+1]
                    val z = p[i+2]-p[j+2]
                    if (x*x+y*y+z*z > .07f*.07f) valid = false
                }
                if (observed>=2) sharedPair = true
                if (observed==0 && valid && !closeToSample(k)) valid = false
                if (valid) {
                    val i=idx[k]*3
                    val j=idx[k+1]*3
                    val h=idx[k+2]*3
                    val x=p[j]-p[i]; val y=p[j+1]-p[i+1]; val z=p[j+2]-p[i+2]
                    val u=p[h]-p[i]; val v=p[h+1]-p[i+1]; val w=p[h+2]-p[i+2]
                    val nx=y*w-z*v; val ny=z*u-x*w; val nz=x*v-y*u
                    area += kotlin.math.sqrt(nx*nx+ny*ny+nz*nz)*.5f
                }
            }
            if (!valid || count !in 4..72 || boundary<4 || area !in .00004f.. .008f) continue
            if (known*4>=positions*3) examples++
            if (!gap || known<2 || known*3<positions || known==2 && sharedPair) continue
            if (positions-known>4 && known*2<positions) continue
            for (i in 0 until count) state[queue[i]]=2
        }
        if (examples>=8) for (i in tags.indices) if (state[i].toInt()==2) tags[i]=plantTag.toByte()
    }

    fun resolve(tags: ByteArray) {
        var pending=false
        for (t in tags.indices) if (tags[t]<0) {
            // Negative tags denote candidates. Keep their magnitude
            // stable so processing order cannot change a neighbour's proof.
            tags[t]=(-smallPatch(t)).toByte()
            if (tags[t]<0) pending=true
        }
        if (!pending) return
        var leaves = d.primaryCategory==PLANT && tags.size in 48..12000 &&
            d.vertexSemantics.all { it==PLANT || it==OTHER } &&
            d.vertexSemantics.count { it==OTHER }*4<=points.size
        for (t in tags.indices) {
            val k=t*3
            if (idx[k] !in points.indices || idx[k+1] !in points.indices || idx[k+2] !in points.indices) {
                leaves = false
                continue
            }
            val a=vertex(k)
            val b=vertex(k+1)
            val c=vertex(k+2)
            if (a==b || b==c || a==c) {
                leaves = false
                continue
            }
            for (e in k..k+2) {
                val x=vertex(e)
                val y=vertex(end(e))
                if (!leaves && raw[x]!=0 && raw[y]!=0) continue
                val head=minOf(x,y)
                links[e]=heads[head]
                heads[head]=e
            }
        }
        for (t in tags.indices) if (tags[t]<0) {
            if (bounded(t,tags)) tags[t]=(-tags[t]).toByte()
            else if (tags[t].toInt() == -plantTag) leafEnd(t,tags)
        }
        if (leaves) recoverLeaves(tags)
        heads.fill(-1)
    }
}
