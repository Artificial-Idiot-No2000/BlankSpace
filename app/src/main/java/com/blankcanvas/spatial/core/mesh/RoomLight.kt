package com.blankcanvas.spatial.core.mesh

import com.blankcanvas.spatial.core.paint.PaintableChunk
import kotlin.math.*

/** Eight-centimetre occupancy samples for contact shading. Private to a single background bake. */
internal class RoomLight {
    // One sample per grid cell. Independent of the physical room's absolute coordinates.
    private val grid=HashMap<Long,Int>()
    private fun bin(x:Float)=floor(x*12f).toInt()
    private fun key(x:Int,y:Int,z:Int)=((x.toLong() and 0x1FFFFF) shl 42) or
        ((y.toLong() and 0x1FFFFF) shl 21) or (z.toLong() and 0x1FFFFF)
    fun include(x:Float,y:Float,z:Float) {
        if(grid.size>65000) return
        val k=key(bin(x),bin(y),bin(z))
        grid[k]=1
    }
    fun add(chunk:PaintableChunk) {
        if(chunk.primaryCategory==SemanticCategory.CEILING) return
        val p=chunk.data.positions
        for(j in 0 until chunk.vertexCount step max(1,chunk.vertexCount/12000)) {
            include(p[3*j],p[3*j+1],p[3*j+2])
        }
    }

    fun shade(x:Float,y:Float,z:Float,nx:Float,ny:Float,nz:Float):Float {
        // Lift the hemisphere above the local plane to avoid darkening coplanar neighbours.
        val i=bin(x+nx*.118f)
        val j=bin(y+ny*.118f)
        val k=bin(z+nz*.118f)
        var n=if(grid.containsKey(key(i,j,k))) 2 else 0
        if(abs(nx)<.69f) {
            if(grid.containsKey(key(i-1,j,k))) n++
            if(grid.containsKey(key(i+1,j,k))) n++
        }
        if(abs(ny)<.69f) {
            if(grid.containsKey(key(i,j-1,k))) n++
            if(grid.containsKey(key(i,j+1,k))) n++
        }
        if(abs(nz)<.69f) {
            if(grid.containsKey(key(i,j,k-1))) n++
            if(grid.containsKey(key(i,j,k+1))) n++
        }
        return 1f-.046f*min(n,5)
    }

    fun apply(c:PaintableChunk,id:Int,zone:SurfaceZone,colors:ByteArray,offset:Int) {
        if(zone==SurfaceZone.CEILING) return
        val p=c.data.positions
        val n=c.data.normals
        val v=id*3
        if(v+2>=n.size) return
        val x=p[v]
        val y=p[v+1]
        val z=p[v+2]
        if(zone==SurfaceZone.WALL) {
            if(c.data.vertexSemantics.getOrNull(id)==SemanticCategory.WALL) return
            // Framed décor was already promoted to a world-space mural. Its small side
            // bevels should not pick up the much darker pottery lighting at the seam.
            val tone=(236f+5f*n[v]+6f*n[v+2]).toInt().toByte()
            for(k in 0..2) colors[offset+k]=tone
            return
        }
        var light=shade(x,y,z,n[v],n[v+1],n[v+2])
        if(zone==SurfaceZone.SOFT_FABRIC) {
            // Rolls at the seams are strongest at a glancing angle.
            val wave=sin(15f*x+3f*sin(6f*z)+y*4f)*sin(10f*z+3f*y)
            val creases=cos(37f*x+4f*sin(8f*z)+y*2f)
            light*=.936f+.051f*wave+.025f*creases+.045f*abs(n[v+1])
            if(c.data.vertexSemantics.getOrNull(id)==SemanticCategory.BED) {
                // The mattress sides catch less light than the raised head and pillows.
                val height=((y-.38f)*2.6f).coerceIn(0f,1f)
                light*=.90f+.18f*height+.044f*max(0f,n[v+1])
            }
        }
        if(light==1f) return
        for(k in offset..offset+2)
            colors[k]=((colors[k].toInt() and 255)*light+.5f).toInt().coerceIn(0,255).toByte()
    }
}
