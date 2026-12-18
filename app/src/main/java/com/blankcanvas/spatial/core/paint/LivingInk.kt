package com.blankcanvas.spatial.core.paint

import com.blankcanvas.spatial.core.mesh.PaintColor
import com.blankcanvas.spatial.core.mesh.Vec3f
import kotlin.math.*

private val midnight = PaintColor(.075f,.065f,.28f)
private val lilac = PaintColor(.63f,.46f,1f)
private val mint = PaintColor(.16f,1f,.78f)
private val honey = PaintColor(1f,.79f,.24f)
private val jade = PaintColor(.045f,.46f,.37f)
private val rose = PaintColor(1f,.3f,.49f)
private val pearl = PaintColor(1f,.99f,.89f)
private const val TAU = 6.2831855f
internal const val GEM = .30f

private fun PaintColor.mix(other: PaintColor, t: Float, alpha: Float = 1f) =
    blendWith(other,t).copy(a = a*alpha)

/** Static colour, silhouettes and modelling belong to the actual ink. They remain
 * visible in still exports, on very large canvases and when the effect mesh is idle. */
internal fun InkMesh.livingSegment(
    from: Contact?, tip: Contact, state: ToolOptions, radius: Float, color: PaintColor,
    length: Float, flags: Int, lift: Float, cap: Boolean,
) {
    val n = tip.normal
    val here = tip.pos + n*lift
    val delta = tip.pos - (from?.pos ?: tip.pos)
    val distance = delta.length()
    val across = n.cross(delta)
    val side = if (across.lengthSquared() > 1e-10f) across.normalized()
        else SurfacePaintBuffer.buildTangentBasis(n).second
    // Reuse the end edge on bends, including across independent editor samples.
    // Restart on reversals so the curtain cannot fold across its own centre line.
    val startSide = ribbonSide?.takeIf { from != null && it.dot(side) > .42f } ?: side
    ribbonSide = if (distance > .0001f) side else null
    val along = side.cross(n).normalized()
    val width = radius*(.74f + .26f*state.hardness)
    val start = from?.let { it.pos + it.normal*lift } ?: here
    val phase = ((flags ushr 9) and 255)*2.399963f
    val ink = state.finish
    fun base(fraction: Float, pigment: PaintColor) {
        val r = width*fraction
        if (distance > .0001f) {
            if (tip.air) tube(start,here,r,pigment,flags,5)
            else {
                val edge = side*r
                val prior = startSide*r
                tri(start-prior,here-edge,here+edge,pigment,flags)
                tri(start-prior,here+edge,start+prior,pigment,flags)
            }
        }
        if (tip.air && distance <= .0001f) {
            // A tap has no tube yet. Give its centre depth so it also reads edge-on.
            val depth = n*(r*.68f)
            var prior = here + along*r
            for (i in 1..6) {
                val a = i*TAU/6
                val next = here+(along*cos(a)+side*sin(a))*r
                tri(here+depth,prior,next,pigment.mix(pearl,.17f),flags)
                tri(here-depth,next,prior,pigment,flags)
                prior = next
            }
        } else if (!tip.air && (distance <= .0001f || cap)) disc(here,n,r,pigment,flags,8)
    }
    // A strip between two offsets measured in the local tangent plane.
    fun ribbon(a0: Float, a1: Float, b0: Float, b1: Float, z: Float, pigment: PaintColor) {
        if (distance < .0001f) return
        val a = start+(from?.normal ?: n)*z
        val b = here+n*z
        val low = a+startSide*(width*a0)
        val high = b+side*(width*b1)
        tri(low,b+side*(width*b0),high,pigment,flags)
        tri(low,high,a+startSide*(width*a1),pigment,flags)
    }
    // A submillimetre core can disappear at room scale, leaving just the
    // decorations. Keep small strokes legible without enlarging any petals
    // or sparks. Use the same triangles and keep the core inside the nib.
    val fineCore = min(.34f, .00125f / width.coerceAtLeast(.0001f))
    val step = when (ink) {
        InkFinish.GALAXY -> {
            val haze = .5f + .5f*sin(16f*length + phase)
            base(.83f,color.mix(midnight,.74f-.24f*haze))
            val a = .49f*sin(25f*(length-distance)+phase)
            val b = .49f*sin(25f*length+phase)
            val z = if (tip.air) width*.84f else .00045f
            ribbon(a-.27f,a+.27f,b-.27f,b+.27f,z,color.mix(lilac,.52f,.78f))
            ribbon(-a-.075f,-a+.075f,-b-.075f,-b+.075f,z+.0003f,color.mix(mint,.68f))
            (radius*3.1f).coerceIn(.034f,.235f)
        }
        InkFinish.BLOOM -> {
            base(max(.18f,fineCore),color.mix(jade,.79f))
            (radius*4.3f).coerceIn(.042f,.34f)
        }
        InkFinish.AURORA -> {
            // Violet crest, shifting blue-green body and a narrow luminous hem.
            val wave = .5f+.5f*cos(14f*length+phase)
            val polar = color.mix(mint,.38f+.47f*wave)
            base(.29f,polar.mix(midnight,.32f))
            fun height(s: Float) = 1.86f + .51f*sin(18f*s+phase) + .27f*cos(41f*s)
            val a = height(length-distance)
            val b = height(length)
            val z = if (tip.air) width*.30f else .0004f
            ribbon(-.37f,.08f,-.37f,.08f,z,polar.mix(pearl,.51f,.95f))
            ribbon(.08f,a*.56f,.08f,b*.56f,z,polar.mix(mint,.15f,.79f))
            ribbon(a*.56f,a,b*.56f,b,z,polar.mix(lilac,.69f,.44f))
            ribbon(a,a*1.23f,b,b*1.23f,z,polar.mix(lilac,.90f,.18f))
            (radius*1.86f).coerceIn(.024f,.135f)
        }
        InkFinish.FIREFLY -> {
            base(max(.14f,fineCore),color.mix(jade,.46f,.79f))
            (radius*3.85f).coerceIn(.04f,.27f)
        }
        InkFinish.NEON -> (radius*2.65f).coerceIn(.028f,.19f)
        else -> return
    }

    // Sample in metres, including every crossing in a sparse event. Do not accumulate
    // extra stamps when the hand is still. The first contact also works as a single tap.
    val first = if (from == null) 0 else max(1,floor((length-distance+.00001f)/step).toInt()+1)
    val last = if (from == null) 0 else floor((length+.00001f)/step).toInt()
    for (i in first..last) {
        val t = if (distance < .0001f) 1f else (1f-(length-i*step)/distance).coerceIn(0f,1f)
        val p = start+(here-start)*t
        val angle = phase + i*2.399963f
        val height = if (!tip.air) .00115f else width * when (ink) {
            InkFinish.NEON -> 1.07f
            InkFinish.GALAXY -> .94f
            InkFinish.AURORA -> .34f
            else -> .19f
        }
        ornament(ink,p+n*height,along,side,n,width,color,flags,angle,tip.air)
    }
}

/** One real facet of the centre jewel stores the ornament's local frame. Its
 * vertices survive normal copy, move, resize, layer edits, history and file IO. */
private fun InkMesh.ornament(
    ink: InkFinish, p: Vec3f, u: Vec3f, v: Vec3f, n: Vec3f, r: Float,
    color: PaintColor, flags: Int, angle: Float, air: Boolean,
) {
    fun gem(at: Vec3f, tint: PaintColor, size: Float = r, turn: Float = 0f) {
        val axis = if (turn==0f) u else u*cos(turn)+v*sin(turn)
        val x = axis*(size*GEM)
        val y = n.cross(x)
        tri(at,at+x,at+y,tint,flags or InkStyle.ANCHOR)
        tri(at,at+y,at-x,tint,flags)
        tri(at,at-x,at-y,tint,flags)
        tri(at,at-y,at+x,tint,flags)
    }
    fun diamond(c: Vec3f, x: Vec3f, y: Vec3f, light: PaintColor, shade: PaintColor = light) {
        tri(c-x,c-y,c+x,light,flags)
        tri(c-x,c+x,c+y,shade,flags)
    }
    val front = n*.00052f
    when (ink) {
        InkFinish.GALAXY -> {
            val size = r*(.79f+.20f*cos(angle))
            val star = p + v*(r*.51f*sin(angle))
            val halo = color.mix(lilac,.69f)
            diamond(star,u*size,v*(size*.19f),halo)
            diamond(star,u*(size*.16f),v*(size*1.31f),color.mix(honey,.83f))
            gem(star+front,color.mix(pearl,.91f),size)
            repeat(3) { j ->
                val k = angle + j*2.14f
                val q = p + u*(r*.95f*cos(k)) + v*(r*(.95f+.33f*j)*sin(k))
                val s = r*(.09f + .05f*j)
                diamond(q,u*s,v*s,color.mix(if (j==1) mint else pearl,.78f))
            }
        }
        InkFinish.BLOOM -> {
            val bud = r*(.92f+.16f*cos(angle))
            val leaf = color.mix(jade,.88f)
            for (sign in -1..1 step 2) {
                val branch = (u*(1.61f*sign)+v*(.83f*sign))*bud
                diamond(p+branch*.51f,branch*.51f,(v-u*.47f)*(bud*.35f*sign),leaf,leaf.mix(mint,.48f))
            }
            val blossom = p+front
            val petal = color.mix(rose,.29f)
            repeat(5) { j ->
                val a = j*TAU/5f+angle*.38f
                val axis = (u*cos(a)+v*sin(a))*bud
                val side = (v*cos(a)-u*sin(a))*bud
                val tip = blossom+axis*1.22f + if (air) n*(bud*.34f) else front
                val l = blossom+axis*.76f-side*.47f
                val h = blossom+axis*.76f+side*.47f
                val shoulder = tip-axis*.11f
                val left = shoulder-side*.32f
                val right = shoulder+side*.32f
                val ridge = blossom+axis*.73f + if (air) n*(bud*.18f) else front*.52f
                tri(blossom,l,ridge,petal,flags)
                tri(blossom,ridge,h,petal.mix(rose,.49f),flags)
                tri(l,left,ridge,petal.mix(pearl,.39f),flags)
                tri(left,tip,ridge,petal.mix(pearl,.64f),flags)
                tri(ridge,tip,right,petal.mix(pearl,.48f),flags)
                tri(ridge,right,h,petal.mix(pearl,.24f),flags)
            }
            gem(blossom+front,color.mix(honey,.88f),bud,angle*.38f)
        }
        InkFinish.AURORA -> {
            val k = r*(1.1f+.27f*cos(angle))
            diamond(p+v*k,u*(r*.19f),v*k,color.mix(mint,.77f,.55f),color.mix(lilac,.61f,.43f))
            gem(p+front,color.mix(mint,.63f))
        }
        InkFinish.FIREFLY -> {
            val light = p + v*(r*.78f*sin(angle))
            val gold = color.mix(honey,.78f)
            disc(light,n,r*.87f,gold.copy(a=color.a*.17f),flags,8)
            disc(light+front,n,r*.47f,color.mix(jade,.60f),flags,7)
            gem(light+front*2f,gold)
            val trail = p - v*(r*.87f*cos(angle))
            diamond(trail,u*(r*.14f),v*(r*.19f),color.mix(mint,.66f))
        }
        InkFinish.NEON -> gem(p,color.mix(pearl,.68f))
        else -> Unit
    }
}
