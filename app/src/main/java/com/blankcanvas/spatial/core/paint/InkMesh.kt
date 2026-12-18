package com.blankcanvas.spatial.core.paint

import com.blankcanvas.spatial.core.mesh.PaintColor
import com.blankcanvas.spatial.core.mesh.Vec3f
import kotlin.math.*

internal data class Facet(val a: Vec3f, val b: Vec3f, val c: Vec3f, val color: PaintColor, val style: Int)

/** One resolved stamp. The renderer and the persistent ink store consume the same triangles. */
internal class InkMesh {
    val faces = ArrayList<Facet>()
    internal var ribbonSide: Vec3f? = null
    internal fun tri(a: Vec3f, b: Vec3f, c: Vec3f, color: PaintColor, style: Int) {
        faces.add(Facet(a, b, c, color, style))
    }

    fun strip(start: Vec3f, end: Vec3f, normal: Vec3f, width: Float, color: PaintColor, style: Int) {
        val side = normal.cross(end - start)
        if (side.lengthSquared() < 1e-10f) return
        val offset = side.normalized() * width
        tri(start-offset, start+offset, end+offset, color, style)
        tri(start-offset, end+offset, end-offset, color, style)
    }

    fun disc(c: Vec3f, normal: Vec3f, radius: Float, color: PaintColor, style: Int, n: Int = 10) {
        val (u,v) = SurfacePaintBuffer.buildTangentBasis(normal)
        var previous = c + u * radius
        for (i in 1..n) {
            val a = (2f * PI.toFloat() * i) / n
            val next = c + u * (radius*cos(a)) + v * (radius*sin(a))
            tri(c,previous,next,color,style)
            previous = next
        }
    }

    /** The strip already covers the back half. Keep the original angular
     * resolution at the visible tip without stacking four redundant half-discs. */
    private fun roundTip(c: Vec3f, normal: Vec3f, delta: Vec3f, radius: Float, tint: PaintColor, flags: Int) {
        val side = normal.cross(delta)
        if (side.lengthSquared() < 1e-10f) return disc(c,normal,radius,tint,flags)
        val y = side.normalized()*radius
        val x = y.cross(normal)
        var previous = c-y
        for (i in 1..5) {
            val a = i*PI.toFloat()/5f
            val next = c+x*sin(a)-y*cos(a)
            tri(c,previous,next,tint,flags)
            previous = next
        }
    }

    /** Air strokes have a closed cross section, visible when the artist walks around the work. */
    internal fun tube(from: Vec3f, to: Vec3f, r: Float, col: PaintColor, style: Int, sides: Int = 8) {
        val axis = (to-from).normalized()
        val (u,v) = SurfacePaintBuffer.buildTangentBasis(axis)
        var prior = u*r
        for (i in 1..sides) {
            val a = 2f*PI.toFloat()*i/sides
            val edge = (u*cos(a)+v*sin(a))*r
            val lit = col.blendWith(PaintColor.WHITE, .17f * (.5f + .5f*cos(a))).copy(a = col.a)
            tri(from+prior,to+prior,to+edge,lit,style)
            tri(from+prior,to+edge,from+edge,lit,style)
            tri(from,from+edge,from+prior,col,style)
            tri(to,to+prior,to+edge,col,style)
            prior = edge
        }
    }

    // A four-point flare with a small waist stays legible against a light wall.
    private fun sparkle(c: Vec3f, u: Vec3f, v: Vec3f, size: Float, color: PaintColor, style: Int) {
        val side = u * size
        val top = v * (size * 1.56f)
        fun petal(a: Vec3f, b: Vec3f) {
            val waist = c + (a + b) * .19f
            tri(c,c + a,waist,color,style)
            tri(c,waist,c + b,color,style)
        }
        petal(side,top)
        petal(top,side * -1f)
        petal(side * -1f,top * -1f)
        petal(top * -1f,side)
    }

    fun segment(from: Contact?, tip: Contact, state: ToolOptions, radius: Float, pigment: PaintColor,
                length: Float, stroke: Int, cap: Boolean = true) {
        val begin = faces.size
        val color = when (state.finish) {
            InkFinish.PRISM -> InkPaths.rainbow(length, state.opacity)
            else -> (state.gradient?.let {
                val fraction = (length/state.transition.coerceAtLeast(.05f)).coerceIn(0f,1f)
                pigment.blendWith(PaintColor.fromArgb(it), fraction*fraction*(3f-2f*fraction))
            } ?: pigment).copy(a = state.opacity)
        }
        val flags = state.attributes(tip.air || tip.board>0,tip.category,stroke) or (tip.board shl 30)
        val n = tip.normal
        val delta = from?.let { tip.pos - it.pos }
        val connected = delta != null && delta.lengthSquared() > 1e-8f
        val lift = if (tip.air) 0f else .004f + state.layer*SurfacePaintBuffer.LAYER_GAP + (stroke%60)*.00005f
        if (state.finish.animated && state.finish != InkFinish.NEON) {
            livingSegment(from, tip, state, radius, color, length, flags, lift, cap)
            return
        }
        fun band(r: Float, z: Float, col: PaintColor) {
            val here = tip.pos + n*(lift+z)
            if (connected) {
                val there = from.pos + from.normal*(lift+z)
                if (tip.air) tube(there,here,r,col,flags) else strip(there,here,n,r,col,flags)
            }
            if ((!tip.air && cap) || !connected) {
                if (state.finish == InkFinish.NEON && connected) roundTip(here,n,delta,r,col,flags)
                else disc(here,n,r,col,flags)
                if (tip.air) {
                    val (u,v) = SurfacePaintBuffer.buildTangentBasis(n)
                    disc(here,u,r,col,flags,8)
                    disc(here,v,r,col,flags,8)
                }
            }
        }

        val soft = 1f-state.hardness
        if (soft > .01f && tip.air) {
            band(radius,0f,color.copy(a=color.a*(.18f+.3f*state.hardness)))
            band(radius*(1f-soft*.30f),0f,color.copy(a=color.a*.30f))
        } else if (soft > .01f) {
            // Feathered bands lie just behind the solid centre for predictable depth ordering.
            for (i in 0..3) {
                band(radius*(1f-.17f*soft*i), -.0012f + i*.00026f,
                    color.copy(a = color.a*(.10f+.075f*i)))
            }
        }
        val core = radius*(1f-soft*.66f)
        when (state.finish) {
            InkFinish.NEON -> {
                if (!tip.air) {
                    band(radius*1.75f,-.001f,color.copy(a = .14f*color.a))
                    band(radius*1.32f,-.0004f,color.copy(a = .30f*color.a))
                    band(core,0f,color)
                    band(core*.36f,.00055f,color.blendWith(PaintColor.WHITE,.84f).copy(a=color.a))
                } else {
                    band(core,0f,color.blendWith(PaintColor.WHITE,.25f).copy(a=color.a))
                    if (from != null) strip(from.pos+n*radius,tip.pos+n*radius,n,radius*.25f,PaintColor.WHITE.copy(a=color.a),flags)
                }
                livingSegment(from, tip, state, radius, color, length, flags, lift, cap)
            }
            InkFinish.STARDUST -> {
                val night = PaintColor(.075f,.068f,.30f)
                val base = color.blendWith(night,.60f).copy(a=color.a)
                band(core,0f,base)
                if (!tip.air) band(core*.40f,.00045f,color.blendWith(night,.12f).copy(a=color.a))
                // Spacing is in metres. Slow hands should not pile up a cluster every frame.
                val step = (radius * 3.1f).coerceIn(.032f,.16f)
                val index = floor(length / step).toInt()
                if (!connected || floor((length - delta.length()) / step).toInt() != index) {
                    val (u,v) = SurfacePaintBuffer.buildTangentBasis(n)
                    val phase = index * 2.41f + stroke
                    val height = if (tip.air) radius * 1.24f else lift + .0011f
                    val p = tip.pos + n*height + (u*cos(phase)+v*sin(phase))*radius*.53f
                    val size = radius * (.61f + .18f*cos(phase*2f))
                    sparkle(p, u,v, size*1.23f,night.copy(a=color.a*.85f),flags)
                    sparkle(p+n*.00048f,u,v,size,PaintColor(1f,.88f,.48f,color.a),flags)
                    sparkle(p+n*.0008f,u,v,size*.61f,PaintColor.WHITE.copy(a=color.a),flags)
                    val dot = tip.pos + n*height - (u*cos(phase)+v*sin(phase))*radius*1.36f
                    sparkle(dot,u,v,radius*.27f,PaintColor(.61f,.74f,1f,color.a),flags)
                }
            }
            else -> band(if (tip.air) radius else core,0f,color)
        }
        if (state.materialBrush) {
            // Bake only the new faces. The texture is sampled in room metres
            // like the fill bucket, so it does not restart at every press.
            for (i in begin until faces.size) {
                val face = faces[i]
                val p = (face.a + face.b + face.c) * (1f / 3f)
                val axis = if (tip.air) {
                    val cross = (face.b-face.a).cross(face.c-face.a)
                    if (cross.lengthSquared() > 1e-13f) cross.normalized() else n
                } else n
                val coat = state.coat.sample(p.x,p.y,p.z,axis.x,axis.y,axis.z,face.color)
                faces[i] = face.copy(color = coat.copy(a=face.color.a))
            }
        }
    }

    fun outline(points: List<Vec3f>, normal: Vec3f, width: Float, color: PaintColor) {
        for (i in 1..points.lastIndex) strip(points[i-1],points[i],normal,width,color,0)
    }
}
