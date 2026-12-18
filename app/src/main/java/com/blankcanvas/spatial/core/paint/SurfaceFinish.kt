package com.blankcanvas.spatial.core.paint

import com.blankcanvas.spatial.core.mesh.PaintColor
import com.blankcanvas.spatial.core.mesh.SpatialMeshChunkData
import kotlin.math.abs
import kotlin.math.sin

/**
 * Evaluate in room metres so adjacent tiles share a continuous pattern. Bake once to the
 * normal vertex records. Undo, occlusion, older readers and GLB export see the same coat.
 */
enum class SurfaceFinish(val title: String) {
    FLAT("纯色"), CHALK("白瓷"), OAK("橡木"), STONE("云石"), BRASS("黄铜"), GLAZE("窑变");

    internal fun pigment(data: SpatialMeshChunkData, vertex: Int, tint: PaintColor): PaintColor {
        if (this == FLAT) return tint
        val i=vertex*3
        val xyz=data.positions
        val n=data.normals
        return sample(xyz[i],xyz[i+1],xyz[i+2],n[i],n[i+1],n[i+2],tint)
    }

    internal fun sample(x:Float,y:Float,z:Float,nx:Float,ny:Float,nz:Float,tint:PaintColor): PaintColor {
        if (this == FLAT) return tint
        val u=x+.31f*z
        val v=y+.78f*z
        val light=.72f+.28f*(.34f*nx+.84f*ny+.42f*nz).coerceIn(-1f,1f)
        val rim=1f-abs(nz*.89f+ny*.39f+nx*.22f).coerceAtMost(1f)
        fun coat(r:Float,g:Float,b:Float,shine:Float=0f) = PaintColor(
            (r*light+shine).coerceIn(0f,1f),(g*light+shine).coerceIn(0f,1f),
            (b*light+shine).coerceIn(0f,1f))
        return when(this) {
            FLAT -> tint
            CHALK -> coat(.986f,.977f,.95f, .06f*rim)
            OAK -> {
                val age = v*18f+1.8f*sin(3.5f*u+v)+.35f*sin(9f*u-3f*v)
                val grain = .068f*sin(age*2.6f)+.095f*sin(age)+.04f*sin(4f*age+u)
                coat(.81f+grain+.08f*tint.r,.54f+grain+.1f*tint.g,.31f+grain*.84f+.08f*tint.b)
            }
            STONE -> {
                val vein=abs(sin(4f*u+7f*v+1.2f*sin(u*6f-v*3f)+.55f*sin(14f*v+u)))
                val fleck=(.28f-vein).coerceAtLeast(0f)
                val base=.94f-.14f*vein
                coat(base-fleck*(1.45f-tint.r),base+.01f-fleck*(1.45f-tint.g),base+.025f-fleck*(1.45f-tint.b))
            }
            BRASS -> {
                val t=sin(4f*u+3f*v+nx*2f+nz*4f)
                val gloss=t*t*t*t
                val f=.76f+.22f*t
                coat(f,.72f*f,.36f*f,.27f*gloss+.09f*rim)
            }
            GLAZE -> {
                val wave=.45f+.26f*sin(u*7f+v*5f)+.2f*sin(4f*v-3f*u)
                val edge=.18f*rim*rim
                coat(.1f+.82f*tint.r*wave,.34f+.58f*tint.g*wave+.13f*sin(8f*u),
                    .52f+.41f*tint.b*wave+.18f*sin(9f*v),edge)
            }
        }
    }
}
