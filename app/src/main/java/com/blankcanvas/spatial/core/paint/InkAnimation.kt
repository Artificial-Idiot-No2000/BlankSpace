package com.blankcanvas.spatial.core.paint

import com.blankcanvas.spatial.core.mesh.PaintColor
import com.blankcanvas.spatial.core.mesh.Vec3f
import java.util.BitSet
import kotlin.math.*

/** Only marked, live, visible triangles participate. An edit updates just its own
 * bit. Rebuild the short list on demand, never by walking the document every tick. */
internal class InkAnchors {
    private val visible = BitSet()
    var count = 0
        private set
    var revision = 0L
        private set
    var invalidation = 0L
        private set

    fun contains(t: Int) = count != 0 && visible[t]

    fun mark(t: Int, active: Boolean) {
        val was = visible[t]
        if (!was && !active) return
        if (was) invalidation++
        if (was != active) {
            visible.set(t,active)
            count += if (active) 1 else -1
        }
        revision++
    }

    fun clear() {
        visible.clear()
        count = 0
        revision++
        invalidation++
    }

    /** Keep recent detail, decimate older marks in stable powers of two. */
    fun select(limit: Int, take: (Int,Int) -> Unit) {
        require(limit > 0)
        val recent = limit/4
        val older = (count-recent).coerceAtLeast(0)
        var stride = 1
        while ((limit-recent)*stride < older) stride *= 2
        var order = 0
        var t = visible.nextSetBit(0)
        while (t >= 0) {
            if (order >= older || order % stride == 0) take(t,order)
            order++
            t = visible.nextSetBit(t+1)
        }
    }
}

internal class InkLight private constructor(
    val p: Vec3f, val u: Vec3f, val v: Vec3f, val n: Vec3f,
    val finish: InkFinish, val color: PaintColor, val air: Boolean, val phase: Float,
) {
    fun relativeTo(center: Vec3f) = InkLight(p-center,u,v,n,finish,color,air,phase)

    companion object {
        fun read(a: Vec3f, b: Vec3f, c: Vec3f, argb: Int, flags: Int, order: Int, board: ArtBoard?): InkLight? {
            val finish = InkStyle.finish(flags)
            if (!finish.animated || argb ushr 24 == 0) return null
            val x = b-a
            val y = c-a
            val normal = x.cross(y)
            if (normal.lengthSquared() < 1e-14f) return null
            // Tiny nibs can make a valid cross product smaller than Vec3f's
            // general-purpose normalization threshold.
            val n = normal*(1f/normal.length())
            val u = x.normalized()
            val v = n.cross(u)
            val air = board == null && flags and 4 != 0
            var size = (min(x.length(),y.length())/GEM).coerceAtMost(.18f)
            if (board != null) {
                // The outermost tips never leave their own paper, even after a board resize.
                val margin = min(board.width*.5f-abs((a-board.center).dot(board.right)),
                    board.height*.5f-abs((a-board.center).dot(board.up)))
                size = min(size,margin/3.5f)
            }
            if (!size.isFinite() || size < .001f) return null
            val stride = when(finish) {
                InkFinish.NEON -> .94f
                InkFinish.AURORA -> .64f
                InkFinish.BLOOM -> 1.27f
                else -> 2.399963f
            }
            val phase = ((flags ushr 9) and 255)*1.71f + order*stride
            return InkLight(a+n*.00075f,u*size,v*size,n*size,finish,PaintColor.fromArgb(argb),air,phase)
        }
    }
}

/** One bounded overlay for the entire work. The SDK uploads one small stream and
 * no persistent page changes when a flower opens or a light passes by. */
internal class InkAnimation {
    companion object {
        const val LIMIT = 48
        const val CAPACITY = LIMIT*16
    }

    val positions = FloatArray(CAPACITY*9)
    val colors = ByteArray(CAPACITY*12)
    private val lights = ArrayList<InkLight>(LIMIT)
    private var source: InkAnchors? = null
    private var revision = -1L
    private var budget = 0
    var triangles = 0
        private set
    private var opacity = 1f

    fun frame(buffer: SurfacePaintBuffer, time: Float, alpha: Float = 1f, economy: Boolean = false): Int {
        val index = buffer.inkAnchors
        val limit = if (economy) LIMIT/2 else LIMIT
        if (index !== source || revision != index.revision || limit != budget) {
            lights.clear()
            index.select(limit) { t,i -> buffer.lightAt(t,i)?.let { lights.add(it) } }
            source = index
            revision = index.revision
            budget = limit
        }
        return paint(alpha) { for (light in lights) draw(light,time) }
    }

    /** Preview cues were already selected by the library worker. Reveal only
     * anchors in the submitted prefix, never scan pages or rebuild their bases. */
    fun preview(cues: List<ExhibitCue>, revealed: Int, time: Float, economy: Boolean): Int = paint(1f) {
        val n = min(cues.size, if (economy) LIMIT/2 else LIMIT)
        // As in InkAnchors.select, reserve the last quarter for recent marks.
        // Sampling the entire list twice can drop even the very last flower.
        val older = n - n/4
        for (i in 0 until n) {
            val index = if (i < older) i*(cues.size-n/4)/older else cues.size-n+i
            val cue = cues[index]
            if (cue.triangle >= revealed) break
            draw(cue.light,time)
        }
    }

    private inline fun paint(alpha: Float, drawAll: () -> Unit): Int {
        val old = triangles
        triangles = 0
        opacity = alpha
        drawAll()
        if (triangles < old) positions.fill(0f,triangles*9,old*9)
        return triangles
    }

    private fun vertex(i: Int, p: Vec3f, col: PaintColor, alpha: Float) {
        positions[i*3] = p.x
        positions[i*3+1] = p.y
        positions[i*3+2] = p.z
        colors[i*4] = col.toRByte()
        colors[i*4+1] = col.toGByte()
        colors[i*4+2] = col.toBByte()
        colors[i*4+3] = (255f*opacity*col.a*alpha).roundToInt().coerceIn(0,255).toByte()
    }

    private fun face(a: Vec3f, b: Vec3f, c: Vec3f, col: PaintColor, strength: Float, edge: Float = strength) {
        val i = triangles++*3
        vertex(i,a,col,strength)
        vertex(i+1,b,col,edge)
        vertex(i+2,c,col,edge)
    }

    private fun diamond(p: Vec3f, x: Vec3f, y: Vec3f, col: PaintColor, alpha: Float) {
        face(p-x,p-y,p+x,col,alpha)
        face(p-x,p+x,p+y,col,alpha)
    }

    private fun glow(p: Vec3f, x: Vec3f, y: Vec3f, col: PaintColor, alpha: Float) {
        face(p,p+x,p+y,col,alpha,0f)
        face(p,p+y,p-x,col,alpha,0f)
        face(p,p-x,p-y,col,alpha,0f)
        face(p,p-y,p+x,col,alpha,0f)
    }

    private fun draw(s: InkLight, time: Float) {
        val p = s.p
        val x = s.u
        val y = s.v
        val tint = s.color
        val white = PaintColor.WHITE.copy(a=tint.a)
        val phase = s.phase
        when (s.finish) {
            InkFinish.GALAXY -> {
                val orbit = time*1.45f + phase
                val k = .5f+.5f*sin(time*3.2f+phase)
                val angle = .19f*sin(orbit)
                val u = x*cos(angle)+y*sin(angle)
                val v = y*cos(angle)-x*sin(angle)
                glow(p,u*1.42f,v*1.52f,tint,.28f+.45f*k)
                diamond(p,u*(.45f+.79f*k),v*.12f,white,.89f)
                diamond(p,u*.12f,v*(.5f+1.08f*k),white,.89f)
                val mote = p+x*(1.24f*cos(orbit))+y*(1.35f*sin(orbit))
                diamond(mote,u*.15f,v*.24f,tint,.91f)
                diamond(mote,u*.25f,v*.09f,white,.94f)
            }
            InkFinish.BLOOM -> {
                val opening = .5f+.5f*sin(time*1.63f-phase)
                val tintPetal = tint.blendWith(PaintColor(1f,.49f,.65f),.54f).copy(a=tint.a)
                val centre = if (s.air) p+s.n*.15f else p
                repeat(5) { i ->
                    val a = i*1.2566371f + .13f*(opening-.5f)
                    val axis = x*cos(a)+y*sin(a)
                    val side = (y*cos(a)-x*sin(a))*(.12f+.28f*opening)
                    val start = centre+axis*.17f
                    val fold = centre+axis*(.32f+.43f*opening)
                    val tip = centre+axis*(.49f+.74f*opening) + if (s.air) s.n*(.59f-.23f*opening) else Vec3f.ZERO
                    face(start,fold-side,tip,tintPetal,.84f,.44f)
                    face(tip,fold+side,start,white,.87f,.23f)
                }
                glow(centre,x*.51f,y*.51f,tint,.83f)
                diamond(centre,x*.135f,y*.135f,white,.94f)
            }
            InkFinish.AURORA -> {
                val wave = time*2.18f-phase
                val teal = tint.blendWith(PaintColor(.24f,1f,.86f),.65f).copy(a=tint.a)
                val blue = tint.blendWith(PaintColor(.56f,.44f,1f),.65f).copy(a=tint.a)
                for (i in -1..1) {
                    val t = wave+i*.53f
                    val foot = p+x*(.44f*i)
                    val mid = foot+y*(.75f+.31f*cos(t))+x*(.29f*sin(t))
                    val tip = foot+y*(1.81f+.83f*cos(t))+x*(.59f*sin(t)) +
                        if (s.air) s.n*(.41f+.30f*sin(t)) else Vec3f.ZERO
                    val w = x*(.15f+.06f*sin(t))
                    face(foot,mid-w,mid+w,teal,.84f,.59f)
                    face(mid-w,foot,foot-w,white,.13f,.54f)
                    face(mid,mid-w,tip,blue,.60f,.05f)
                    face(mid,mid+w,tip,teal,.62f,.04f)
                }
                glow(p,x*.82f,y*.37f,teal,.77f)
            }
            InkFinish.NEON -> {
                val k = .5f+.5f*cos(time*3.93f-phase)
                val peak = k*k*k
                val hot = p+x*(.51f*sin(time*3.93f-phase))
                glow(hot,x*1.66f,y*1.18f,tint,.15f+.59f*peak)
                diamond(hot,x*(.21f+1.12f*peak),y*(.10f+.21f*peak),white,.31f+.65f*k)
                diamond(hot,x*.09f,y*(.23f+.56f*peak),white,.62f*peak)
            }
            InkFinish.FIREFLY -> {
                val a = phase+time*1.81f
                val pulse = .5f+.5f*sin(a*1.73f)
                val q = p+x*(.82f*cos(a))+y*(.72f*sin(a*1.54f)) +
                    if (s.air) s.n*(.64f+.55f*sin(a)) else Vec3f.ZERO
                val gold = tint.blendWith(PaintColor(1f,.93f,.23f),.52f).copy(a=tint.a)
                val r = .74f+.58f*pulse
                glow(q,x*r,y*r,gold,.76f)
                glow(q,x*.67f,y*.67f,gold,.95f)
                diamond(q,x*.21f,y*(.24f+.09f*pulse),white,.96f)
                val wing = .36f+.16f*sin(a*9f)
                for (sign in -1..1 step 2) {
                    val w = x*(wing*sign)+y*.41f
                    diamond(q+w*.46f,w*.54f,y*.117f,white,.69f)
                }
                diamond(p+(q-p)*.47f,x*.11f,y*.13f,gold,.83f)
            }
            else -> Unit
        }
    }
}
