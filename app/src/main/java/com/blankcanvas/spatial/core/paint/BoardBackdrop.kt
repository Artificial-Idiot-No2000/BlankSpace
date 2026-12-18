package com.blankcanvas.spatial.core.paint

import com.blankcanvas.spatial.core.mesh.Vec3f

/** Flat fields stay as two triangles. Bounded photo mosaics use the existing unlit gallery material.
 * These faces exist only in display/export copies. They must never become paint, area or selection. */
internal class BoardBackdrop(
    val board:ArtBoard, val nx:Int=1, val ny:Int=1,
    private val texels:IntArray=intArrayOf(when(board.ground) {
        Ground.TINT -> board.tint
        Ground.GLASS -> 0
        else -> 0xfffffefa.toInt()
    }),
) {
    init { require(nx in 1..112 && ny in 1..112 && texels.size==nx*ny) }
    val faces get()=texels.size*2

    fun write(xyz:FloatArray,colors:IntArray,start:Int):Int {
        val shift=board.normal*.0025f
        fun node(x:Int,y:Int)=board.point(x.toFloat()/nx,y.toFloat()/ny)-shift
        var n=start
        fun put(a:Vec3f,b:Vec3f,c:Vec3f,color:Int) {
            var i=n*9
            xyz[i++]=a.x;xyz[i++]=a.y;xyz[i++]=a.z
            xyz[i++]=b.x;xyz[i++]=b.y;xyz[i++]=b.z
            xyz[i++]=c.x;xyz[i++]=c.y;xyz[i]=c.z
            colors[n++]=color
        }
        var top=Array(nx+1) { node(it,0) }
        for(y in 0 until ny) {
            val bottom=Array(nx+1) { node(it,y+1) }
            for(x in 0 until nx) {
                val color=texels[y*nx+x]
                put(top[x],bottom[x],top[x+1],color)
                put(top[x+1],bottom[x],bottom[x+1],color)
            }
            top=bottom
        }
        return n
    }

    companion object {
        fun single(s:PaintSnapshot):ArtBoard? {
            val board=ArtBoard.decode(s.setup.boards).singleOrNull() ?: return null
            val ink=s.surfacePaint
            return board.takeIf { s.chunks.isEmpty() && ink.attributes.size==ink.triangleCount &&
                ink.attributes.all { code -> code ushr 30==it.id } }
        }
    }
}
