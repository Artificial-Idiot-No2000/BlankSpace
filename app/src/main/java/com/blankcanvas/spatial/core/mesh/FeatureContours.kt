package com.blankcanvas.spatial.core.mesh

import kotlin.math.sqrt

/** Mesh envelopes used for scan outlines. All buffers are local to a single conversion. */
internal object FeatureContours {
    private const val CREASE_COS = .7431f // cos(42°)
    private const val MIN_LENGTH_SQ = .035f*.035f

    fun extract(p: FloatArray, indices: IntArray, labels: Array<SemanticCategory>?): IntArray {
        if (indices.size<3) return IntArray(0)
        val vertices = p.size/3
        // An unlabelled sample is not a material boundary. PICO often gives
        // an entire mesh one label, so skip per-edge votes on that path.
        val classes = labels?.takeIf(::hasNamedBoundary)
        // Keep the original 2 mm contour grid. Painting uses a stricter weld radius.
        val points = canonicalPoints(p,vertices)
        val heads = IntArray(vertices) { -1 }
        val links = IntArray(indices.size)
        val mark = ByteArray(indices.size) // 1 open, 2 crease, 0 interior
        val normals = FloatArray(indices.size)
        var size = 0
        var k = 0
        while (k+2<indices.size) {
            val t=k
            k+=3
            val a=indices[t]; val b=indices[t+1]; val c=indices[t+2]
            if (a !in points.indices || b !in points.indices || c !in points.indices) continue
            val i=a*3; val j=b*3; val h=c*3
            val u=p[j]-p[i]; val v=p[j+1]-p[i+1]; val w=p[j+2]-p[i+2]
            val x=p[h]-p[i]; val y=p[h+1]-p[i+1]; val z=p[h+2]-p[i+2]
            var nx=v*z-w*y; var ny=w*x-u*z; var nz=u*y-v*x
            val len=sqrt(nx*nx+ny*ny+nz*nz)
            if (len<1e-6f) continue
            nx/=len; ny/=len; nz/=len
            normals[t]=nx; normals[t+1]=ny; normals[t+2]=nz
            for (edge in t until k) {
                val first=indices[edge]
                val second=indices[if (edge==t+2) t else edge+1]
                val p0=points[first]; val p1=points[second]
                if (p0==p1) continue
                val low=minOf(p0,p1)
                val high=maxOf(p0,p1)
                var prev=heads[low]
                while (prev>=0) {
                    val other=if (prev%3==2) prev-2 else prev+1
                    if (points[indices[prev]]==high || points[indices[other]]==high) break
                    prev=links[prev]
                }
                if (prev<0) {
                    links[edge]=heads[low]
                    heads[low]=edge
                    mark[edge]=if (classes!=null && distinct(classes,first,second)) 2 else 1
                    size+=2
                } else if (mark[prev].toInt()!=2) {
                    val face=prev-prev%3
                    val crease=normals[face]*nx+normals[face+1]*ny+normals[face+2]*nz < CREASE_COS ||
                        classes!=null && (distinct(classes,first,second) ||
                            namedSeam(classes,indices,prev,first,second))
                    if (crease && mark[prev].toInt()==0) size+=2
                    if (!crease && mark[prev].toInt()!=0) size-=2
                    mark[prev]=if (crease) 2 else 0
                }
            }
        }
        val result=IntArray(size)
        var n=0
        for (e in mark.indices) {
            if (mark[e].toInt()==0) continue
            val a=indices[e]; val b=indices[if (e%3==2) e-2 else e+1]
            val i=3*a; val j=3*b
            val x=p[i]-p[j]; val y=p[i+1]-p[j+1]; val z=p[i+2]-p[j+2]
            if (x*x+y*y+z*z<MIN_LENGTH_SQ) continue
            result[n++]=a; result[n++]=b
        }
        return if (n==size) result else result.copyOf(n)
    }

    private fun hasNamedBoundary(labels: Array<SemanticCategory>): Boolean {
        var first=SemanticCategory.OTHER
        for (type in labels) if (type!=SemanticCategory.OTHER) {
            if (first!=SemanticCategory.OTHER && type!=first) return true
            first=type
        }
        return false
    }

    private fun distinct(labels: Array<SemanticCategory>, a: Int, b: Int) =
        a<labels.size && b<labels.size && labels[a]!=labels[b] &&
            labels[a]!=SemanticCategory.OTHER && labels[b]!=SemanticCategory.OTHER

    // On a duplicated UV seam each side may carry a different, uniform
    // material. Test both ends of both copies, even on coplanar panels.
    private fun namedSeam(labels: Array<SemanticCategory>, idx: IntArray,
        edge: Int, a: Int, b: Int): Boolean {
        val i = idx[edge]
        if (!distinct(labels,i,a) || b>=labels.size || labels[a]!=labels[b]) return false
        val j = idx[if (edge%3==2) edge-2 else edge+1]
        return j<labels.size && labels[i]==labels[j]
    }

    private fun canonicalPoints(p: FloatArray, count: Int): IntArray {
        var capacity=16
        while (capacity<count*2) capacity=capacity shl 1
        val slots=IntArray(capacity) { -1 }
        val keys=LongArray(count)
        val mask=capacity-1
        return IntArray(count) { v ->
            val a=v*3
            val x=Math.round(p[a]*500f).toLong()+1_000_000L
            val y=Math.round(p[a+1]*500f).toLong()+1_000_000L
            val z=Math.round(p[a+2]*500f).toLong()+1_000_000L
            val key=(x shl 42) or ((y and 0x1FFFFFL) shl 21) or (z and 0x1FFFFFL)
            var at=((x.toInt()*73856093) xor (y.toInt()*19349663) xor (z.toInt()*83492791)) and mask
            while (slots[at]>=0 && keys[slots[at]]!=key) at=(at+1) and mask
            if (slots[at]<0) { slots[at]=v; keys[v]=key }
            slots[at]
        }
    }
}
