package com.blankcanvas.spatial.core.paint

import com.blankcanvas.spatial.core.mesh.PaintColor
import com.blankcanvas.spatial.core.mesh.SemanticCategory
import com.blankcanvas.spatial.core.mesh.SemanticHudGroup
import com.blankcanvas.spatial.core.mesh.Vec3f
import kotlin.math.*

enum class CanvasTool(val title: String) {
    BRUSH("自由笔"), PICK("吸管"), LINE("直线"), CURVE("贝塞尔"), ARC("圆弧"), BOX("矩形"), CIRCLE("圆形"),
    STAR("星章"), HEART("爱心"), FLAKE("雪花"), SELECT("框选"), LASSO("套索"), BUCKET("局部填充"),
    MOVE("移动"), COPY("复制"), AXIS("对称轴");

    val shape get() = this in LINE..FLAKE
    val stamp get() = this in STAR..FLAKE
    val transform get() = this == MOVE || this == COPY
}

enum class InkFinish(val title: String, val animated: Boolean = false) {
    // The first four ordinals and all enum names are part of the saved artwork format.
    INK("原色"), NEON("霓虹", true), PRISM("虹彩"), STARDUST("星尘"),
    GALAXY("星河", true), BLOOM("花开", true), AURORA("极光", true), FIREFLY("萤火", true);

    // Effect cards depict continuous strokes. Resolve this only on a deliberate
    // card tap, never while restoring a work, a saved spray preset or a slider.
    internal fun brushOnPick(current: BrushType) =
        if (this == INK) current else BrushType.PRECISION

    internal fun strokeLabel(brush: BrushType) = title + " · " + when (brush) {
        BrushType.PRECISION -> "连画"
        BrushType.SCATTER -> "喷雾"
        BrushType.BOMB -> "飞溅"
    }
}

/** v4 kept four bits for the four HUD groups. Use the two spare bits, leaving the
 * 21-bit stroke id, sheet id, layer, space and every legacy material unchanged. */
internal object InkStyle {
    const val ANCHOR = 1 shl 8
    private const val GROUP_MASK = 3 shl 5
    init {
        check(SemanticHudGroup.entries.size <= 4 && InkFinish.entries.size <= 8)
    }
    fun material(finish: InkFinish) =
        ((finish.ordinal and 3) shl 3) or ((finish.ordinal and 4) shl 5)
    fun finish(flags: Int) = InkFinish.entries[((flags ushr 3) and 3) or ((flags ushr 5) and 4)]
    fun group(flags: Int) = SemanticHudGroup.entries[(flags and GROUP_MASK) ushr 5]
    fun withGroup(flags: Int, category: SemanticCategory) =
        (flags and GROUP_MASK.inv()) or (category.hudGroup.ordinal shl 5)
}

enum class SnapAngle(val title:String) {
    OFF("自由"), ANGLE("15°"), PARALLEL("平行"), NORMAL("垂直")
}

enum class PaintSpace(val title: String) { SURFACE("贴面"), AIR("空中"), HYBRID("混合") }

data class ToolOptions(
    val tool: CanvasTool = CanvasTool.BRUSH,
    val finish: InkFinish = InkFinish.INK,
    val space: PaintSpace = PaintSpace.SURFACE,
    val reach: Float = 1.0f,
    val opacity: Float = 1f,
    val hardness: Float = 1f,
    val smoothing: Float = .22f,
    val layer: Int = 0,
    val visible: Int = 7,
    val locked: Int = 0,
    val constrain: Boolean = false,
    val mirror: Boolean = false,
    val guides: Boolean = true,
    val snap: SnapAngle = SnapAngle.OFF,
    val gradient: Int? = null,
    val transition: Float = .6f,
    val bend: Float = .36f,
    val board: Int = 0,
    val coat: SurfaceFinish = SurfaceFinish.FLAT,
) {
    val materialBrush get() = coat != SurfaceFinish.FLAT && finish == InkFinish.INK && gradient == null
    val writable get() = (visible and locked.inv() and (1 shl layer)) != 0
    fun attributes(air: Boolean, category: SemanticCategory, stroke: Int): Int =
        layer or (if (air) 4 else 0) or InkStyle.material(finish) or
            (category.hudGroup.ordinal shl 5) or ((stroke and 0x1FFFFF) shl 9) or ((board and 3) shl 30)
    fun inAir(hitDistance: Float?) = space == PaintSpace.AIR ||
        space == PaintSpace.HYBRID && (hitDistance == null || hitDistance > reach + .12f)
}

data class BrushPreset(
    val type: BrushType, val radius: Float, val color: Int,
    val opacity: Float, val hardness: Float, val smoothing: Float, val finish: InkFinish,
    val eraser: Boolean = false, val gradient:Int?=null, val transition:Float=.6f,
    val coat: SurfaceFinish = SurfaceFinish.FLAT,
) {
    fun encoded() = listOf(type.name, radius, color, opacity, hardness, smoothing, finish.name, eraser, gradient ?: "", transition).joinToString("|") +
        if (coat == SurfaceFinish.FLAT) "" else "|${coat.name}"
    companion object {
        fun parse(text: String?): BrushPreset? = runCatching {
            val p = text!!.split('|')
            fun number(i: Int) = p[i].toFloat().also { require(it.isFinite()) }
            BrushPreset(BrushType.valueOf(p[0]), BrushSizeRange.clamp(number(1)), p[2].toInt(),
                number(3).coerceIn(.1f,1f), number(4).coerceIn(.05f,1f),
                number(5).coerceIn(0f,1f), InkFinish.valueOf(p[6]), p.getOrNull(7) == "true",p.getOrNull(8)?.toIntOrNull(),
                if (p.size>9) number(9).coerceIn(.05f,3f) else .6f,
                SurfaceFinish.entries.firstOrNull { it.name == p.getOrNull(10) } ?: SurfaceFinish.FLAT)
        }.getOrNull()
    }
}

internal data class Contact(
    val pos: Vec3f, val normal: Vec3f, val category: SemanticCategory,
    val group: String?, val air: Boolean = false, val board: Int = 0,
) {
    fun matches(p: Contact) = board == p.board && air == p.air && (air || (group == p.group &&
        normal.dot(p.normal) > .86f && abs((p.pos - pos).dot(normal)) < .065f))
}

/** Mirrors across a vertical axis on a wall or across the local length of a table. */
internal class MirrorPlane(val origin: Vec3f, val right: Vec3f) {
    private fun flip(v: Vec3f) = v - right * (2f * v.dot(right))
    fun reflect(p: Contact) = p.copy(pos = origin + flip(p.pos - origin), normal = flip(p.normal))
}

/** Adaptive low pass. Large motions and discontinuities pass through without trailing. */
internal class TipFilter {
    private var last: Contact? = null
    fun reset() { last = null }
    fun next(now: Contact, amount: Float): Contact {
        val previous = last
        if (previous == null || amount <= 0f || !previous.matches(now)) {
            last = now
            return now
        }
        val delta = now.pos - previous.pos
        val distance = delta.length()
        val pos = if (distance <= .0009f * amount) previous.pos else
            previous.pos + delta * (1f - amount * .86f / (1f + distance * 28f))
        return now.copy(pos = pos).also { last = it }
    }
}

internal data class InkRegion(
    val center: Vec3f, val normal: Vec3f, val right: Vec3f, val up: Vec3f,
    val halfX: Float, val halfY: Float, val halfZ: Float,
    val contour: List<Vec3f> = emptyList(), val board: Int = 0, val air: Boolean = false,
) {
    fun contains(p: Vec3f): Boolean {
        val delta = p - center
        val x = delta.dot(right)
        val y = delta.dot(up)
        if (abs(x)>halfX || abs(y)>halfY || abs(delta.dot(normal))>halfZ) return false
        if (contour.isEmpty()) return true
        var inside = false
        var a = contour.last() - center
        for (vertex in contour) {
            val b = vertex-center
            val by=b.dot(up)
            val ay=a.dot(up)
            if ((by>y)!=(ay>y) && x < (a.dot(right)-b.dot(right))*(y-by)/(ay-by)+b.dot(right)) inside=!inside
            a=b
        }
        return inside
    }

    fun corners(): List<Vec3f> {
        if(contour.isNotEmpty()) return contour+contour.first()
        val x = right * halfX
        val y = up * halfY
        return listOf(center-x-y, center+x-y, center+x+y, center-x+y, center-x-y)
    }

    companion object {
        fun lasso(start: Contact, points: List<Vec3f>): InkRegion? {
            if (points.size<3) return null
            val (u,v)=SurfacePaintBuffer.buildTangentBasis(start.normal)
            val flat = points.map { it - start.normal*((it-start.pos).dot(start.normal)) }
            val minX = flat.minOf { (it-start.pos).dot(u) }
            val minY = flat.minOf { (it-start.pos).dot(v) }
            val width = flat.maxOf { (it-start.pos).dot(u) } - minX
            val height = flat.maxOf { (it-start.pos).dot(v) } - minY
            if (width<.004f || height<.004f) return null
            val origin=start.pos+u*(minX+width*.5f)+v*(minY+height*.5f)
            return InkRegion(origin,start.normal,u,v,width*.5f,height*.5f,
                if(start.air) .24f else .08f,flat,start.board,start.air)
        }

        fun between(start: Contact, end: Vec3f, radius: Float): InkRegion {
            val (u,v) = SurfacePaintBuffer.buildTangentBasis(start.normal)
            val d = end - start.pos
            val small = max(.045f, radius * 1.7f)
            return InkRegion((end + start.pos) * .5f, start.normal, u,v,
                max(abs(d.dot(u))*.5f,small),max(abs(d.dot(v))*.5f,small),
                if (start.air) max(.24f,abs(d.dot(start.normal))*.5f+.07f) else .08f, board=start.board,air=start.air)
        }
    }
}

internal object InkPaths {
    private const val TAU = (PI * 2).toFloat()

    fun snap(start: Contact, end: Vec3f, mode: SnapAngle, reference: Vec3f?): Vec3f {
        if (mode == SnapAngle.OFF) return end
        val (u,v)=SurfacePaintBuffer.buildTangentBasis(start.normal)
        val d=end-start.pos
        val heading=reference ?: u
        val parallel=atan2(heading.dot(v),heading.dot(u))
        val angle=when(mode) {
            SnapAngle.ANGLE -> round(atan2(d.dot(v),d.dot(u))/(TAU/24))*(TAU/24)
            SnapAngle.PARALLEL -> parallel
            else -> parallel + TAU*.25f
        }
        val axis=u*cos(angle)+v*sin(angle)
        return start.pos+axis*(if(mode==SnapAngle.ANGLE) hypot(d.dot(u),d.dot(v)) else d.dot(axis))
    }

    /** The preview and the committed geometry use exactly the same control points. */
    fun outline(tool: CanvasTool, start: Contact, end: Vec3f, brush: Float, bend: Float=.36f): List<Vec3f> {
        val c = start.pos
        val (u,v) = SurfacePaintBuffer.buildTangentBasis(start.normal)
        val d = end - c
        val dx = d.dot(u)
        val dy = d.dot(v)
        val extent = sqrt(dx*dx + dy*dy).coerceIn(max(.025f, brush*1.5f),3f)
        val r = if (tool.stamp) max(extent, brush * 3.5f + .035f) else extent
        fun point(x: Float, y: Float) = c + u * (x*r) + v * (y*r)
        fun closed(n: Int, vertex: (Float, Int) -> Vec3f) = List(n+1) {
            vertex((it % n)*TAU/n,it % n)
        }
        return when (tool) {
            CanvasTool.LINE -> listOf(c, c + u * dx + v * dy)
            CanvasTool.CURVE, CanvasTool.ARC -> {
                val delta=u*dx+v*dy
                val distance=delta.length()
                if (distance<.003f || abs(bend)<.01f) return listOf(c,c+delta)
                val n=(v*dx-u*dy)*(1f/distance)
                val h=bend.coerceIn(-.85f,.85f)*distance
                val radius=h*.5f+distance*distance/(8*h)
                val center=c+delta*.5f+n*(h-radius)
                val theta=2*atan(2*h/distance)
                val steps=(distance*64).toInt().coerceIn(24,112)
                List(steps+1) { i ->
                    val t=i.toFloat()/steps
                    if (tool==CanvasTool.CURVE) c+delta*t+n*(4*t*(1-t)*h)
                    else center+delta*(radius*sin((2*t-1)*theta)/distance)+n*(radius*cos((2*t-1)*theta))
                }
            }
            CanvasTool.BOX, CanvasTool.SELECT -> listOf(c, c+u*dx, c+u*dx+v*dy, c+v*dy, c)
            CanvasTool.CIRCLE -> closed((r*86).toInt().coerceIn(32,96)) { a,_ -> point(cos(a),sin(a)) }
            CanvasTool.STAR -> closed(10) { a,i ->
                val s = if (i%2==0) 1f else .43f
                point(-sin(a)*s,cos(a)*s)
            }
            CanvasTool.HEART -> closed(48) { a,_ ->
                val s = sin(a)
                point(s*s*s,(13*cos(a)-5*cos(2*a)-2*cos(3*a)-cos(4*a))/16f)
            }
            CanvasTool.FLAKE -> buildList {
                add(c)
                repeat(6) { i ->
                    val a = TAU*i/6
                    fun arm(x: Float,y: Float) = point(x*cos(a)-y*sin(a),x*sin(a)+y*cos(a))
                    val fork = arm(.58f,0f)
                    add(fork); add(arm(.80f,.23f)); add(fork); add(arm(1f,0f))
                    add(fork); add(arm(.80f,-.23f)); add(fork); add(c)
                }
            }
            else -> listOf(c,end)
        }
    }

    fun rainbow(distance: Float, opacity: Float): PaintColor {
        fun wave(p: Float) = .565f + .435f * cos(TAU*(distance*1.45f+p))
        return PaintColor(wave(0f),wave(-.33333f),wave(.33333f),opacity)
    }

    /** A stable 3D similarity transform around a selection's centre. */
    fun transform(v: Vec3f, center: Vec3f, offset: Vec3f, axis: Vec3f, radians: Float, scale: Float): Vec3f {
        val p = (v - center) * scale
        val c = cos(radians)
        return center + offset + p*c + axis.cross(p)*sin(radians) + axis*(axis.dot(p)*(1f-c))
    }
}
