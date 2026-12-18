package com.blankcanvas.spatial.core.paint

import com.blankcanvas.spatial.core.mesh.*
import kotlin.math.*

/** Transport a tangent frame, keeping the original grab point under the pointer on the new face. */
internal class InkPlacement(
    val source: InkRegion, val dest: InkRegion, private val scale: Float,
    val surface: Contact? = null
) {
    fun place(p: Vec3f): Vec3f {
        val d = p-source.center
        return dest.center + dest.right*(d.dot(source.right)*scale) +
            dest.up*(d.dot(source.up)*scale) + dest.normal*d.dot(source.normal)*(if(source.air) scale else 1f)
    }

    fun region() = if (source.contour.isEmpty()) dest else dest.copy(contour=source.contour.map(::place))

    companion object {
        fun between(box: InkRegion,delta: Vec3f,angle: Float,scale: Float,
                    grab: Contact?=null,to: Contact?=null): InkPlacement {
            val n=box.normal
            val target=to?.takeUnless { it.air || box.air }
            val newN=target?.normal ?: n
            val cross=n.cross(newN)
            fun rotate(axis:Vec3f):Vec3f {
                val turned=InkPaths.transform(axis,Vec3f.ZERO,Vec3f.ZERO,n,angle,1f)
                val t=1+n.dot(newN)
                return if(t>.0001f) turned+cross.cross(turned)+cross.cross(cross.cross(turned))*(1/t)
                else box.up*(2*turned.dot(box.up))-turned
            }
            val u=rotate(box.right).normalized()
            val v=newN.cross(u).normalized()
            val center=if(target!=null && grab!=null) {
                val pivot=box.center-grab.pos
                target.pos+u*(pivot.dot(box.right)*scale)+v*(pivot.dot(box.up)*scale)
            } else box.center+delta
            return InkPlacement(box,box.copy(center=center,normal=newN,right=u,up=v,
                halfX=box.halfX*scale,halfY=box.halfY*scale,halfZ=box.halfZ*scale,board=target?.board ?: box.board),scale,target)
        }
    }
}
