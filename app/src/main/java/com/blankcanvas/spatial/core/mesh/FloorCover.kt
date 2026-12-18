package com.blankcanvas.spatial.core.mesh

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A floor-labelled, thin sheet may be an independent covering. Its outer lip
 * turns down on all four sides, while an interior riser must still split a floor.
 * This only changes the planarity test. Welded edges and category boundaries
 * are still required, and no other scan can be joined here.
 */
internal object FloorCover {
    fun matches(d: SpatialMeshChunkData): Boolean {
        if (d.primaryCategory != SemanticCategory.FLOOR || d.triangleCount < 10 ||
            d.vertexSemantics.size != d.vertexCount) return false
        val p = d.positions
        var low = Float.POSITIVE_INFINITY
        var high = Float.NEGATIVE_INFINITY
        var missing = 0
        for (v in d.vertexSemantics.indices) {
            when (d.vertexSemantics[v]) {
                SemanticCategory.FLOOR -> Unit
                SemanticCategory.OTHER -> missing++
                else -> return false
            }
            val y = p[v*3+1]
            low = minOf(low,y)
            high = maxOf(high,y)
            if (high-low > .035f) return false
        }
        if (missing*4 > d.vertexCount || high-low < .004f) return false

        val axes = FurnitureAxes()
        var area = 0f
        var top = 0f
        var level = 0f
        faces(d) { a,b,c,nx,ny,nz,size ->
            area += size
            top += ny*.5f
            level += ny*(p[a+1]+p[b+1]+p[c+1]-3*low)/6f
            axes.add(nx,ny,nz,size)
        }
        // Reject enclosed slabs, upturned trays, and noisy or mostly vertical meshes.
        if (area < .8f || abs(top) < .94f*area || level/top < .35f*(high-low)) return false
        val yaw = axes.heading() ?: return false
        val cos = cos(yaw).toFloat()
        val sin = sin(yaw).toFloat()
        val bounds = ObjectParts.Bounds()
        for (v in d.vertexSemantics.indices) {
            val x = p[3*v]
            val z = p[3*v+2]
            bounds.expand(x*cos+z*sin,z*cos-x*sin)
        }
        val width = bounds.x1-bounds.x0
        val depth = bounds.z1-bounds.z0
        if (minOf(width,depth) < .7f || abs(top)/(width*depth) !in .8f..1.02f) return false
        val rim = FloatArray(4)
        faces(d) { a,b,c,_,ny,_,size ->
            if (abs(ny) >= 1.9f*size) return@faces
            val x = (p[a]+p[b]+p[c])/3
            val z = (p[a+2]+p[b+2]+p[c+2])/3
            val u = x*cos+z*sin
            val v = z*cos-x*sin
            val left = u-bounds.x0
            val right = bounds.x1-u
            val near = v-bounds.z0
            val far = bounds.z1-v
            val dist = minOf(minOf(left,right),minOf(near,far))
            if (dist > .035f) return false
            if (abs(ny) < 1.4f*size) {
                val side = when (dist) { left -> 0; right -> 1; near -> 2; else -> 3 }
                rim[side] += size
            }
        }
        return minOf(rim[0],rim[1]) > .0015f*depth && minOf(rim[2],rim[3]) > .0015f*width
    }

    private inline fun faces(d: SpatialMeshChunkData, visit: (Int,Int,Int,Float,Float,Float,Float) -> Unit) {
        val p = d.positions
        val idx = d.indices
        for (t in 0 until d.triangleCount) {
            val a = idx[t*3]
            val b = idx[t*3+1]
            val c = idx[t*3+2]
            if (a !in 0 until d.vertexCount || b !in 0 until d.vertexCount || c !in 0 until d.vertexCount) continue
            val i = a*3
            val j = b*3
            val k = c*3
            val x = p[j]-p[i]
            val y = p[j+1]-p[i+1]
            val z = p[j+2]-p[i+2]
            val u = p[k]-p[i]
            val v = p[k+1]-p[i+1]
            val w = p[k+2]-p[i+2]
            val nx = y*w-z*v
            val ny = z*u-x*w
            val nz = x*v-y*u
            visit(i,j,k,nx,ny,nz,sqrt(nx*nx+ny*ny+nz*nz)*.5f)
        }
    }
}
