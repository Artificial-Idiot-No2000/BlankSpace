package com.blankcanvas.spatial.core.paint

import com.blankcanvas.spatial.core.mesh.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.*

/** One gesture can contain two mirrored marks, but it must become only one history node. */
internal class InkEditor(
    private val canvas: SurfacePaintBuffer,
    private val engine: VertexPaintEngine,
    private val message: (String) -> Unit,
    private val changed: (String, Int) -> Unit,
    private val pick: (PaletteColor) -> Unit,
) {
    val options = MutableStateFlow(ToolOptions())
    val selectionSize = MutableStateFlow(0)
    private var selection: InkRegion? = null
    private var pinned: java.util.BitSet? = null
    private var plane: MirrorPlane? = null
    private var focus: Contact? = null
    private var start: Contact? = null
    private var end: Contact? = null
    private var previous: Contact? = null
    private var previousTwin: Contact? = null
    private var ribbonSide: Vec3f? = null
    private var twinSide: Vec3f? = null
    private val contour = ArrayList<Vec3f>()
    private var lastLine: Vec3f? = null
    internal var boardLookup: ((Int)->ArtBoard?)? = null
        set(value) {
            field = value
            canvas.inkBoardLookup = value
        }
    val boardInProgress get()=start?.board ?: 0
    private var handAngle=0f
    private var handScale=1f
    fun gesture(angle:Float, scale: Float) {
        if (!state.tool.transform || start==null) return
        handAngle=angle
        handScale=scale.coerceIn(.15f,5f)
    }
    /** This operation reserves the complete import before writing a single triangle. */
    fun importArt(art:Exhibit,origin:Vec3f,forward:Vec3f):Boolean {
        if(!state.writable || !canvas.reserve(art.size)) return false
        val eye=origin+forward*1.08f
        val n=forward * -1f
        val copy=StudioSalon.reframe(art,eye,n,.76f)
        val inserted=canvas.insertArt(copy,state.layer,++stroke)
        val (u,v)=SurfacePaintBuffer.buildTangentBasis(n)
        selection=InkRegion(eye,n,u,v,.45f,.45f,.48f,air=true)
        selectionSize.value=inserted.cardinality()
        pinned=inserted
        focus=null;plane=null
        options.value=state.copy(tool=CanvasTool.MOVE,mirror=false,constrain=false,space=PaintSpace.AIR,reach=1.08f)
        changed("移入笔迹",copy.rgba.first())
        return true
    }

    fun recolor(color: PaintColor) {
        if (!state.writable) return
        val indices=pinned ?: return
        if(canvas.tint(indices,state.layer,color)>0) changed("选区改色",color.toArgbInt())
    }
    private fun path(a: Contact,b: Contact):List<Vec3f> {
        val snapped=if (state.tool==CanvasTool.LINE || state.tool==CanvasTool.ARC || state.tool==CanvasTool.CURVE)
            InkPaths.snap(a,b.pos,state.snap,lastLine) else b.pos
        return InkPaths.outline(state.tool,a,snapped,radius,state.bend)
    }
    private val filter = TipFilter()
    private var consumed = false
    private var travel = 0f
    private var stroke = 0
    private var radius = .022f
    private var pigment = PaintColor.WHITE
    private var erasing = false
    private var full = false
    private val state get() = options.value

    /** A second freehand stroke shares the layer and tool, never its tip filter or drag. */
    internal fun parallelBrush() = InkEditor(canvas, engine, message, changed, pick).also {
        it.boardLookup = boardLookup
        it.stroke = 1 shl 18
    }

    internal fun copyBrush(primary: InkEditor) {
        options.value = primary.state
        plane = primary.plane
        focus = primary.focus
    }
    val active get() = start != null || consumed
    val dragging get() = start != null && !consumed
    val erasingStroke get() = dragging && erasing

    // A grip change during a delayed input batch must not change its recorded action.
    fun canReplayDrag(erase: Boolean, type: BrushType) =
        dragging && erase == erasing && (erase || type == BrushType.PRECISION)

    fun reset() {
        cancel()
        selection = null
        pinned = null
        selectionSize.value = 0
        focus = null
        plane = null
        options.value = ToolOptions()
        stroke = 0
    }

    fun restored(resetLocks: Boolean = false, resetTools: Boolean = false, setup: WorkSetup? = null) {
        if (resetTools) {
            focus = null
            plane = null
            options.value = state.copy(tool = CanvasTool.BRUSH, constrain = false, mirror = false)
        }
        cancel()
        clearSelection()
        val active = (setup?.active ?: state.layer).takeIf { canvas.visibleLayers and (1 shl it) != 0 }
            ?: (0..2).firstOrNull { canvas.visibleLayers and (1 shl it) != 0 } ?: 0
        options.value = state.copy(layer = active, visible = canvas.visibleLayers,
            locked = setup?.locked ?: if (resetLocks) 0 else state.locked)
        stroke = maxOf(stroke, canvas.maxStrokeId())
    }

    fun set(next: ToolOptions) {
        if (state.layer != next.layer || state.space != next.space || state.visible != next.visible ||
            !next.writable || !next.tool.transform) clearSelection()
        if (state.constrain != next.constrain || state.space != next.space) focus = null
        if (!next.mirror) plane = null
        options.value = if (next.tool.transform && pinned==null) next.copy(tool=CanvasTool.BRUSH) else next
        if (next.visible != canvas.visibleLayers) {
            canvas.setVisibleLayers(next.visible)
            canvas.rebuildCreativeCoverage()
            engine.syncFineSurfaceCoverage(canvas)
        }
    }

    fun clearSelection() {
        selection = null
        pinned = null
        selectionSize.value = 0
        if (state.tool.transform) options.value = state.copy(tool = CanvasTool.BRUSH)
    }

    fun cancel() {
        start = null
        end = null
        previous = null
        previousTwin = null
        ribbonSide = null
        twinSide = null
        travel = 0f
        erasing = false
        consumed = false
        full = false
        filter.reset()
        contour.clear()
        handAngle=0f; handScale=1f
    }

    fun accepts(chunkId: String, position: Vec3f, normal: Vec3f): Boolean {
        val locked = focus ?: return true
        val group = engine.getChunk(chunkId)?.data?.sourceGroupId
        return !state.constrain || locked.air || (locked.group == group &&
            abs(normal.dot(locked.normal)) > .86f && abs((position - locked.pos).dot(locked.normal)) < .065f)
    }

    private fun contactOnPlane(c: Contact, at: Vec3f): Contact? {
        if (c.board>0) return boardLookup?.invoke(c.board)?.contact(at)
        if (c.air) return c.copy(pos = at)
        val hit = engine.raycast(at+c.normal*.055f,c.normal * -1f,maxDistance=.11f,minDistance=.001f) ?: return null
        val normal = if (hit.normal.dot(c.normal)<0) hit.normal * -1f else hit.normal
        if (normal.dot(c.normal) < .85f || !accepts(hit.chunkId,hit.position,normal)) return null
        return Contact(hit.position,normal,hit.semanticCategory,engine.getChunk(hit.chunkId)?.data?.sourceGroupId)
    }

    val selectionNormal get()=selection?.normal
    fun pin(contact:Contact) { focus=contact }

    fun sampleColor(ray: Vec3f, dir: Vec3f, hit: Contact, id: String?) {
        val fine = canvas.sample(ray,dir,(hit.pos-ray).length()+.035f)
        val base = if (id == null) null else engine.getChunk(id)?.let { chunk ->
            val pos = chunk.data.positions
            var nearest = -1
            var dist = Float.MAX_VALUE
            for (i in 0 until chunk.vertexCount) {
                val dx = pos[i*3]-hit.pos.x
                val dy = pos[i*3+1]-hit.pos.y
                val dz = pos[i*3+2]-hit.pos.z
                val d = dx*dx+dy*dy+dz*dz
                if (d < dist) { nearest = i; dist = d }
            }
            if (nearest >= 0) chunk.getVertexColorArgb(nearest) else null
        }
        val argb = fine ?: base
        if (argb != null) {
            pick(PaletteColor("picked_$argb","采样色",argb or (255 shl 24)))
            options.value = state.copy(tool = CanvasTool.BRUSH)
            message("已取色 · 回到画笔")
        } else message("请指向笔迹或房间表面")
    }

    private fun sampleSpacing(air: Boolean): Float = if (state.materialBrush) .014f else when (state.finish) {
        InkFinish.PRISM -> if (air) .026f else .013f
        InkFinish.STARDUST -> .032f
        InkFinish.AURORA -> .022f
        InkFinish.GALAXY, InkFinish.BLOOM, InkFinish.FIREFLY, InkFinish.NEON -> .032f
        else -> .060f
    }

    // The tutorial may switch straight back to the brush before the trigger comes up.
    // Share the same one-press state as the pipette, not a timeout based on frame rate.
    fun claimObjectFill(): Boolean {
        if (active) return false
        consumed = true
        return true
    }

    /** Check visibility from the controller or eye, including anything in front of the path. */
    private fun visiblePoint(tip: Contact, origin: Vec3f, p: Vec3f): Boolean {
        val ray = p - origin
        val distance = ray.length()
        if (distance !in .05f..12f) return false
        val dir = ray * (1f / distance)
        // A paper or reference picture in front of the wall interrupts this gesture.
        boardLookup?.let { find ->
            for (id in 1..3) {
                if (id != tip.board && find(id)?.intersect(origin,dir,distance+.001f) != null) return false
            }
        }
        val hit = engine.raycast(origin,dir,maxDistance=distance+.006f,minDistance=.001f)
        if (tip.board != 0) return hit == null || hit.distance >= distance-.005f
        return hit != null && hit.semanticCategory == tip.category &&
            engine.getChunk(hit.chunkId)?.data?.sourceGroupId == tip.group &&
            abs(hit.normal.dot(tip.normal)) > .85f &&
            hit.position.distanceSquaredTo(p) <= .005f*.005f
    }

    // A scan can split one plane across several source groups. Check only the
    // exceptional join, from the actual brush origin and with the board guard.
    private fun flatSeam(a: Contact, b: Contact, origin: Vec3f): Boolean {
        if (!state.finish.animated || state.constrain || state.mirror || a.air || b.air ||
            a.board != 0 || b.board != 0 || a.group == null || b.group == null ||
            a.category != b.category || a.normal.dot(b.normal) < .985f) return false
        when (b.category) {
            SemanticCategory.WALL, SemanticCategory.FLOOR, SemanticCategory.CEILING,
            SemanticCategory.TABLE, SemanticCategory.OTHER -> Unit
            else -> return false
        }
        val d = b.pos-a.pos
        if (d.lengthSquared() > .10f*.10f || abs(d.dot(a.normal)) > .002f ||
            abs(d.dot(b.normal)) > .002f) return false
        fun chunkAt(t: Float): String? {
            val p = a.pos + d*t
            val ray = p-origin
            val distance = ray.length()
            if (distance !in .05f..12f) return null
            val dir = ray*(1f/distance)
            boardLookup?.let { find ->
                for (id in 1..3) if (find(id)?.intersect(origin,dir,distance+.001f) != null) return null
            }
            val hit = engine.raycast(origin,dir,maxDistance=distance+.0025f,minDistance=.001f) ?: return null
            if (hit.semanticCategory != b.category || abs(hit.normal.dot(b.normal)) < .985f ||
                hit.position.distanceSquaredTo(p) > .002f*.002f) return null
            return hit.chunkId
        }
        // Narrow gaps can sit entirely between uniform samples. Refine a
        // change of supporting chunk to within .25 mm. Bound work on dense scans.
        val steps = ceil(d.length()/.004f).toInt().coerceIn(2,25)
        var prior = chunkAt(0f) ?: return false
        var changes = 0
        for (i in 1..steps) {
            var high = i.toFloat()/steps
            val current = chunkAt(high) ?: return false
            if (prior == current) continue
            if (++changes > 3) return false
            var low = (i-1).toFloat()/steps
            repeat(4) {
                val mid = (low+high)*.5f
                when (chunkAt(mid)) {
                    prior -> low = mid
                    current -> high = mid
                    else -> return false
                }
            }
            prior = current
        }
        return true
    }

    /** A gap, a new surface or a discontinuous ray only gets a dab. */
    private fun eraseFrom(a: Contact?, b: Contact, size: Float, origin: Vec3f): Contact? {
        if (a == null || !a.matches(b) || canvas.activeTriangleCount == 0) return null
        val delta = b.pos - a.pos
        val length = delta.length()
        if (length !in .0001f..1.25f) return null
        val sparse = length > .45f
        if (a.air) return if (sparse) null else a
        if (a.category != b.category || abs(delta.dot(b.normal)) > .005f) return null
        if (sparse) {
            // Refuse near-field jumps even if both rays happen to end on one large wall.
            val first = a.pos - origin
            val last = b.pos - origin
            if (first.dot(last) < .75f*first.length()*last.length() ||
                abs(delta.dot(a.normal)) > .005f || a.normal.dot(b.normal) < .985f) return null
            if (b.board != 0) {
                val sheet = boardLookup?.invoke(b.board) ?: return null
                if (sheet.reference || sheet.contact(a.pos) == null || sheet.contact(b.pos) == null ||
                    abs(sheet.normal.dot(b.pos-sheet.center)) > .005f) return null
            }
        }
        val steps = ceil(length / size.coerceIn(.012f, .024f)).toInt()
        for (i in 1 until steps) {
            val expected = a.pos + delta*(i.toFloat()/steps)
            if (!visiblePoint(b,origin,expected)) return null
        }
        return a
    }

    fun missSurface() {
        previous = null
        previousTwin = null
        filter.reset()
    }

    /** Return a filtered contact for the ordinary conforming brush, or consume the input here. */
    fun sample(hit: Contact, id: String?, origin: Vec3f, direction: Vec3f, size: Float, color: PaintColor,
               erase: Boolean, type: BrushType): Contact? {
        if (consumed) return null
        if (erase && pinned!=null) clearSelection()
        if (state.tool == CanvasTool.PICK && !erase) {
            consumed = true
            sampleColor(origin,direction,hit,id)
            return null
        }
        if (state.tool == CanvasTool.AXIS && !erase) {
            consumed = true
            plane = MirrorPlane(hit.pos,SurfacePaintBuffer.buildTangentBasis(hit.normal).first)
            options.value = state.copy(tool = CanvasTool.BRUSH, mirror = true)
            message("对称轴已固定")
            return null
        }
        if (!state.writable) {
            consumed = true
            message("当前图层已锁定或隐藏")
            return null
        }
        if (state.tool==CanvasTool.BUCKET && !erase) {
            consumed=true
            pigment=color
            val patch=InkBucket.fill(canvas,hit,state.copy(board=hit.board),color,++stroke) { point ->
                contactOnPlane(hit,point)?.takeIf { hit.air || hit.group==it.group }
            }
            if(patch==null) message("请点在闭合线条内部，确保边缘无缺口且距落点小于 96 cm")
            else commit(patch,"局部填充")
            return null
        }
        if (!state.tool.transform && start!=null && start!!.board!=hit.board) {
            if (erasing) missSurface()
            return null
        }
        if (state.constrain && !hit.air) {
            if (focus == null) { focus = hit; message("已锁定首个表面") }
            if (focus?.matches(hit) != true) {
                previous = null
                previousTwin = null
                canvas.breakStrokeChain()
                return null
            }
        }
        if (start != null && erasing != erase) {
            cancel()
            canvas.breakStrokeChain()
        }
        if (start == null) {
            stroke++
            start = hit
            radius = size
            pigment = color
            erasing = erase
        }
        // A hybrid gesture may cross the air/surface boundary several times. Never
        // rejoin the contact from two transitions ago when returning to a surface.
        if (end?.let { it.air != hit.air || it.board!=hit.board } == true) {
            previous = null
            previousTwin = null
            filter.reset()
            canvas.breakStrokeChain()
        }
        end = hit
        if (!erasing && state.tool==CanvasTool.LASSO &&
            (contour.isEmpty() || hit.pos.distanceSquaredTo(contour.last())>.000036f)) {
            if(contour.size>=384) {
                for(i in 1..191) contour[i]=contour[i*2]
                contour.subList(192,contour.size).clear()
            }
            contour.add(hit.pos)
        }
        if (!erasing && state.tool != CanvasTool.BRUSH) return null
        val point = filter.next(hit,state.smoothing)
        if (erasing) {
            val before = previous
            previous = point
            val r = EraserTool.radius(size)
            var count = canvas.eraseStroke(eraseFrom(before, point, r, origin), point, r, state.layer)
            var blocked = canvas.capacityBlocked
            plane?.let {
                val twin = it.reflect(point)
                count += canvas.eraseStroke(eraseFrom(previousTwin, twin, r, origin), twin, r, state.layer)
                blocked = blocked || canvas.capacityBlocked
                previousTwin = twin
            }
            if (blocked && !full) {
                message("画布空间不足，部分笔迹已保留。请先擦除整笔或清理图层")
                full = true
            }
            if (count > 0) {
                val title = when {
                    state.mirror -> "对称擦除"
                    hit.board != 0 -> "画板擦除"
                    else -> "橡皮擦除"
                }
                changed(title, 0xfff8fafc.toInt())
            }
            return null
        }
        val useMesh = state.materialBrush || hit.air || hit.board!=0 || state.gradient!=null || state.mirror || state.finish != InkFinish.INK || state.hardness < .995f
        if (!useMesh) {
            canvas.paintAttributes = state.attributes(hit.air,hit.category,stroke)
            return point
        }
        val prev = previous?.takeIf {
            it.air == point.air && it.pos.distanceSquaredTo(point.pos) < 1.85f * 1.85f &&
                (point.air || it.normal.dot(point.normal) > .82f &&
                    ((!state.finish.animated && !state.materialBrush) || it.group == point.group ||
                        type == BrushType.PRECISION && flatSeam(it,point,origin)))
        }
        val spacing = if (state.finish.animated && type != BrushType.PRECISION)
            (size*.9f).coerceIn(.012f,.065f) else (size * .28f).coerceIn(.0015f, .012f)
        if (prev != null && prev.pos.distanceSquaredTo(point.pos) < spacing*spacing &&
            (type == BrushType.PRECISION || state.finish.animated)) return null
        val mesh = InkMesh()
        fun strokeAt(a: Contact?, b: Contact) {
            if (type == BrushType.PRECISION) {
                val length = if (a != null) (b.pos - a.pos).length() else 0f
                val steps = ceil(length / sampleSpacing(b.air)).toInt().coerceIn(1, 150)
                var last = a
                var seam: Boolean? = if (a != null && !state.mirror && !b.air &&
                    a.group != b.group && state.finish.animated) true else null
                for (i in 1..steps) {
                    val f = i.toFloat() / steps
                    val next = if (a == null || i == steps) b else contactOnPlane(b, a.pos + (b.pos - a.pos) * f)
                        ?.takeIf {
                            if ((!state.finish.animated && !state.materialBrush) || it.group == b.group) true
                            else {
                                // A narrow group may occur only between two hits in the same group.
                                if (seam == null) seam = flatSeam(a,b,origin)
                                seam == true && it.category == b.category && it.normal.dot(b.normal) > .985f &&
                                    abs((it.pos-b.pos).dot(b.normal)) <= .002f
                            }
                        }
                    if (next != null) mesh.segment(last, next, state, size, pigment,
                        travel - (1f-f) * length, stroke, cap = i == steps)
                    last = next
                }
            } else {
                val (u,v) = SurfacePaintBuffer.buildTangentBasis(b.normal)
                val bomb = type == BrushType.BOMB
                val count = if (state.finish.animated) {
                    // A burst gets one live centre. Satellite drops stay small and static.
                    mesh.segment(null,b,state,if (bomb) size*1.65f else size*.64f,pigment,travel,stroke)
                    if (bomb) 7 else 4
                } else if (bomb) 10 else 5
                if (bomb && !state.finish.animated) mesh.segment(null,b,state,size*1.65f,pigment,travel,stroke)
                for (i in 0 until count) {
                    val angle = kotlin.random.Random.nextFloat()*2f*PI.toFloat()
                    val dist = size*kotlin.random.Random.nextFloat()*2.5f
                    val tip = contactOnPlane(b,b.pos+(u*cos(angle)+v*sin(angle))*dist) ?: continue
                    val drop = size*(.12f+.35f*kotlin.random.Random.nextFloat())
                    if (state.finish.animated) {
                        val lift = if (tip.air) 0f else .004f + state.layer*SurfacePaintBuffer.LAYER_GAP
                        mesh.disc(tip.pos+tip.normal*lift,tip.normal,drop,pigment.copy(a=state.opacity*.65f),
                            state.attributes(tip.air || tip.board>0,tip.category,stroke) or (tip.board shl 30),6)
                    } else mesh.segment(null,tip,state,drop,pigment,travel+i*.023f,stroke)
                }
            }
        }
        if (prev != null) travel += (point.pos-prev.pos).length()
        mesh.ribbonSide = if (prev != null) ribbonSide else null
        strokeAt(prev,point)
        ribbonSide = mesh.ribbonSide
        if (state.mirror) plane?.let { mirror ->
            val twin = mirror.reflect(point)
            val target = if (twin.pos.distanceSquaredTo(point.pos) > size*size*.25f)
                contactOnPlane(twin, twin.pos) else null
            if (target != null) {
                val prior = if (prev != null) previousTwin else null
                mesh.ribbonSide = if (prior != null) twinSide else null
                strokeAt(prior,target)
                twinSide = mesh.ribbonSide
            }
            previousTwin = target
        }
        previous = point
        commit(mesh, if (state.materialBrush) state.coat.title + "笔" else if (hit.air && !state.finish.animated) "空间笔迹" else state.finish.title)
        return null
    }

    private fun commit(mesh: InkMesh, name: String) {
        if (mesh.faces.isEmpty()) return
        val id=mesh.faces.first().style ushr 30
        val clipped=if(id==0) mesh else boardLookup?.invoke(id)?.clip(mesh) ?: return
        if(clipped.faces.isEmpty()) return
        if (canvas.append(clipped)>0) {
            changed(name,pigment.toArgbInt())
        } else if (!full) {
            message("画布空间不足 · 已保留原作")
            full = true
        }
    }

    fun finish() {
        val a = start
        val b = end
        if (!consumed && a != null && b != null && !erasing) {
            when {
                state.tool.shape -> {
                    val mesh = InkMesh()
                    val points = path(a,b)
                    if(state.tool==CanvasTool.LINE && (points.last()-a.pos).lengthSquared()>.000025f)
                        lastLine=points.last()-a.pos
                    val width = if (state.tool.stamp) radius*.45f else radius
                    fun draw(path: List<Vec3f>, anchor: Contact) {
                        var prev: Contact? = null
                        var length = 0f
                        for (i in path.indices) {
                            val p = path[i]
                            val last = if (i==0) p else path[i-1]
                            val delta = p-last
                            // Subdivide long edges so open doors and gaps break a surface line.
                            val steps = ceil(delta.length()/sampleSpacing(anchor.air)).toInt().coerceIn(1,512)
                            for (s in 1..steps) {
                                val next = contactOnPlane(anchor,last + delta*(s.toFloat()/steps))
                                if (next != null) {
                                    if (prev != null) length += (next.pos-prev.pos).length()
                                    mesh.segment(prev,next,state,width,pigment,length,stroke,cap = s == steps)
                                }
                                prev = next
                            }
                        }
                    }
                    draw(points,a)
                    if (state.mirror) plane?.let { mirror ->
                        draw(points.map { mirror.reflect(a.copy(pos = it)).pos },mirror.reflect(a))
                    }
                    if (mesh.faces.isEmpty()) message("此处无法贴合 · 可切换到空中绘制")
                    commit(mesh,state.tool.title)
                }
                state.tool == CanvasTool.SELECT || state.tool==CanvasTool.LASSO -> {
                    val region = if(state.tool==CanvasTool.SELECT) InkRegion.between(a,b.pos,radius)
                        else InkRegion.lasso(a,contour) ?: run { message("沿笔迹外围画一圈"); cancel(); return }
                    val selected = canvas.selectedTriangles(region,state.layer)
                    val count = selected.cardinality()
                    pinned = selected.takeIf { count>0 }
                    selection = region.takeIf { count > 0 }
                    selectionSize.value = count
                    message(if (count == 0) "当前图层未选中笔迹" else "选区已建立 · 可拖动，更多操作在画层页")
                    if (count > 0) options.value = state.copy(tool = CanvasTool.MOVE)
                }
                state.tool.transform -> {
                    val offset = b.pos - a.pos
                    if (offset.lengthSquared() > .00001f || abs(handAngle)>.01f || abs(handScale-1f)>.01f)
                        transform(offset,copy=state.tool==CanvasTool.COPY,angle=handAngle,scale=handScale,grab=a,target=b)
                }
            }
        }
        cancel()
    }

    fun transform(offset: Vec3f = Vec3f.ZERO, copy: Boolean = false, delete: Boolean = false,
                  angle: Float = 0f, scale: Float = 1f, grab:Contact?=null,target:Contact?=null): Boolean {
        val region = selection ?: return false
        if (!state.writable) return false
        val selected = pinned ?: return false
        val extent=maxOf(region.halfX,region.halfY)
        if ((scale>1f && extent*scale>6f) || (scale<1f && extent*scale<.004f)) {
            message("已达选区缩放范围")
            return false
        }
        val placement=InkPlacement.between(region,offset,angle,scale,grab,target)
        val dest=placement.surface
        val count=if (delete) canvas.editLayer(state.layer,region,delete=true,pinned=selected)
        else canvas.placeSelection(selected,placement,copy,++stroke) { p ->
            if(dest==null) null else contactOnPlane(dest,p)?.takeIf { it.group==dest.group }
        }
        if (count <= 0) {
            message(when { count<0 -> "新表面放不下完整选区，请移开边缘或缩小后再试"
                canvas.capacityBlocked -> "画布空间不足，未复制"
                else -> "选区为空" })
            return false
        }
        if (delete) clearSelection() else {
            selection=placement.region()
            selectionSize.value = selected.cardinality()
        }
        changed(when { delete -> "删除选区"; copy -> "复制选区"; else -> "变换选区" },pigment.toArgbInt())
        return true
    }

    private data class GuideKey(
        val cursor: Contact?, val start: Contact?, val end: Contact?, val options: ToolOptions,
        val radius: Float, val size: Float, val plane: MirrorPlane?, val selection: InkRegion?,
        val erase:Boolean, val angle:Float, val scale:Float
    )

    private var guideKey: GuideKey? = null
    private var cachedGuide: InkMesh? = null

    fun guide(cursor: Contact?, size: Float, erase:Boolean=false): InkMesh? {
        if (!erase && selection==null && plane==null && !state.guides && start==null) return null
        val a = start
        val b = end
        val contact = b ?: cursor
        val key = GuideKey(contact, a, b, state, radius, size, plane, selection,erase,handAngle,handScale)
        if (key == guideKey) return cachedGuide
        guideKey = key
        val color = PaintColor(.12f,.9f,1f)
        val mesh = InkMesh()
        if (selection != null) {
            val box = selection!!
            val moving=a!=null && b!=null && state.tool.transform
            val preview = if(moving) InkPlacement.between(box,b!!.pos-a!!.pos,handAngle,handScale,a,b) else null
            val frame=preview?.region() ?: box
            mesh.outline(frame.corners().map { it + frame.normal*.026f },frame.normal,.003f,color)
            if(preview!=null) pinned?.let { canvas.ghost(it,preview,mesh,(980-mesh.faces.size).coerceIn(32,720)) }
        }
        if (contact != null) {
            val n = contact.normal
            val lift = n*.024f
            if (!erase && a!=null && b!=null && (state.tool.shape || state.tool == CanvasTool.SELECT)) {
                val points = path(a,b)
                mesh.outline(points.map { it + a.normal*.024f },a.normal,.004f,color)
            } else if (!erase && state.tool==CanvasTool.LASSO && contour.size>1) {
                mesh.outline((contour+contour.first()).map { it+lift },n,.0028f,color)
            } else if (erase || state.guides && !state.tool.transform) {
                val (u,v)=SurfacePaintBuffer.buildTangentBasis(n)
                val r=if(erase) EraserTool.radius(size) else size
                val ring=List(37) { i ->
                    val angle=i*PI.toFloat()/18
                    contact.pos+lift+(u*cos(angle)+v*sin(angle))*r
                }
                val outline=if(erase) PaintColor(1f,.32f,.20f) else if(!state.writable) PaintColor(1f,.69f,.27f) else color
                mesh.outline(ring,n,min(.0016f,r*.16f),outline)
            }
            plane?.let {
                val axis = it.right.cross(n)
                val p = it.origin+lift
                mesh.strip(p-axis*.34f,p+axis*.34f,n,.002f,PaintColor(1f,.68f,.23f),0)
            }
        }
        return mesh.takeIf { it.faces.isNotEmpty() }.also { cachedGuide = it }
    }
}
