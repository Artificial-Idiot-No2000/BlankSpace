package com.blankcanvas.spatial.core.paint

import com.blankcanvas.spatial.core.mesh.DynamicColorMesh
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.mesh.FurniturePose
import com.blankcanvas.spatial.core.mesh.contourOrder
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.*

internal data class Viewing(val title: String, val playing: Boolean=false, val full: Boolean=false,
                            val spinning: Boolean=false, val progress: Int=100)

/** Non-destructive, world-anchored gallery. Prepare and submit at most one mesh page per frame. */
internal class ExhibitViewer {
    val root = Entity().apply { setName("Exhibition"); components.set(TransformComponent()) }
    val state = MutableStateFlow<Viewing?>(null)
    val open get() = state.value != null
    private var data: Exhibit? = null
    private var lights: InkLightRenderer? = null
    private var inkOrder: DrawOrderGroup? = null
    private var following = false
    private var hidden = false

    /** The GPU keeps the same local mesh. Only the object pose changes on live updates. */
    fun follow(pose: FurniturePose, visible: Boolean) {
        val art = data ?: return
        if (!following) lights?.hide()
        following = true
        val center = pose.place(art.center)
        root.components[TransformComponent::class.java]?.apply {
            position = Vector3(center.x,center.y,center.z)
            setScaleVector(Vector3(1f,1f,1f))
            setQuaternion(Quat(pose.x,pose.y,pose.z,pose.w))
        }
        if (hidden == visible) {
            for (page in pages) if (page.drawn > 0) {
                if (visible) root.addChild(page.model) else root.removeChild(page.model)
            }
            hidden = !visible
        }
    }
    private var material: UnlitMaterial? = null
    private class Page(val mesh: DynamicColorMesh, val model: ModelEntity, var drawn: Int = 0)
    private val pages = ArrayList<Page>()
    private var revealed = 0
    private var progress = 1f
    private var yaw = 0f
    private var pitch = 0f
    private var distance = ExhibitFraming.DEFAULT_SPAN
    private var previous: Vec3f? = null
    private var lastDraw = 0f
    private var origin = Vec3f.ZERO
    private var forward = Vec3f.ZERO
    private var yawBase = 0f
    private var defaultYaw = 0f
    private var defaultPitch = 0f
    private val pageSize = 3072

    fun show(exhibit: Exhibit, label: String, eye: Vec3f, look: Vec3f) {
        close()
        val eyeAxis = exhibit.viewingAxis
        defaultYaw = -asin(eyeAxis.x.coerceIn(-1f,1f))
        defaultPitch = atan2(eyeAxis.y, eyeAxis.z)
        data = exhibit
        progress = 1f
        revealed = exhibit.size
        val mode = if (exhibit.rgba.any { it ushr 24 < 255 }) BlendingMode.TRANSPARENT else BlendingMode.OPAQUE
        if (material == null) material = UnlitMaterial.create(mode).apply {
            setCullingMode(MaterialCullingMode.NONE)
            setApplyToneMapping(false)
            setBaseColor(Color4.WHITE)
            toGlobal()
        }
        material?.setBlendingMode(mode)
        // Mixed-alpha pages and lights share a pose and bounds. A distance tie can
        // draw solid petals over their animation after a page is reattached.
        if (mode == BlendingMode.TRANSPARENT && exhibit.cues.isNotEmpty()) inkOrder = DrawOrderGroup.create()
        state.value = Viewing(label)
        recenter(eye,look)
    }

    fun recenter(eye: Vec3f, look: Vec3f) {
        origin = eye
        val flat = Vec3f(look.x,0f,look.z)
        forward = if (flat.lengthSquared()<.001f) Vec3f(0f,0f,-1f) else flat.normalized()
        yawBase = atan2(-forward.x,-forward.z)
        yaw = defaultYaw
        pitch = defaultPitch
        distance = data?.let { art ->
            ExhibitFraming.initialSpan(art.maxPoint - art.minPoint, art.span, yaw, pitch)
        } ?: ExhibitFraming.DEFAULT_SPAN
        state.value = state.value?.copy(full=false,spinning=false)
        pose()
    }

    fun play() {
        val s = state.value ?: return
        if (progress>=1f) {
            lights?.hide()
            progress=0f
            for (page in pages) if (page.drawn>0) {
                root.removeChild(page.model)
                page.drawn = 0
            }
            revealed = data?.backdrop ?: 0
        }
        state.value = s.copy(playing=!s.playing,progress=(100*progress).toInt())
    }

    fun fullSize() {
        val s = state.value ?: return
        state.value = s.copy(full=!s.full,spinning=false)
        pose()
    }

    fun spin() {
        val s = state.value ?: return
        state.value = s.copy(spinning=!s.spinning)
    }

    fun zoom(factor: Float) {
        distance = (distance*factor).coerceIn(.18f,1.35f)
        state.value = state.value?.copy(full=false)
        pose()
    }

    fun drag(direction: Vec3f) {
        if (following) return
        val s = state.value ?: return
        if (s.spinning) state.value = s.copy(spinning=false)
        previous?.let { last ->
            val diff = direction-last
            yaw += 3.6f*diff.dot(forward.cross(Vec3f.UP))
            pitch = (pitch - diff.y*3.6f).coerceIn(-1.57f,1.57f)
            pose()
        }
        previous = direction
    }

    fun endDrag() { previous = null }

    private fun pose() {
        val art = data ?: return
        val life = state.value?.full == true
        val size = if (life) 1f else distance/art.span
        val center = origin + forward*(if (life) (art.span*.58f).coerceIn(1.1f,2.25f) else ExhibitFraming.DEPTH) -
            Vec3f.UP*(if(life) .23f else ExhibitFraming.DROP)
        val hy = .5f*(yawBase+yaw)
        val hx = .5f*pitch
        root.components[TransformComponent::class.java]?.apply {
            position = Vector3(center.x,center.y,center.z)
            setScaleVector(Vector3(size,size,size))
            setQuaternion(Quat(cos(hy)*sin(hx),sin(hy)*cos(hx),-sin(hy)*sin(hx),cos(hy)*cos(hx)))
        }
    }

    fun update(dt: Float, animate: Boolean, economy: Boolean, backgroundUploads: Boolean) {
        if (hidden) return
        val s = state.value ?: return
        val art = data ?: return
        if (!animate) lights?.hide()
        if (s.spinning) {
            yaw += dt*.45f
            pose()
        }
        if (s.playing) {
            lastDraw += dt
            if (lastDraw>=.066f) {
                progress = min(1f,progress+lastDraw/(3f+(art.size-art.backdrop)/2600f).coerceAtMost(22f))
                lastDraw = 0f
                revealed = art.backdrop+((art.size-art.backdrop)*progress).roundToInt()
                state.value = s.copy(playing=progress<1f, progress=(100*progress).toInt())
            }
        }
        for (pageId in 0 until (revealed+pageSize-1)/pageSize) {
            val start = pageId*pageSize
            val length = min(pageSize,art.size-start)
            val take = min(length,revealed-start)
            val page = pages.getOrNull(pageId)
            if (page == null) {
                val xyz = FloatArray(length*9)
                val colors = ByteArray(length*12)
                for (i in 0 until length) {
                    val argb = art.rgba[start+i]
                    for (v in 0..2) {
                        val point = i*3+v
                        val f = start*9+point*3
                        xyz[point*3]=art.coords[f]-art.center.x
                        xyz[point*3+1]=art.coords[f+1]-art.center.y
                        xyz[point*3+2]=art.coords[f+2]-art.center.z
                        colors[point*4]=(argb ushr 16).toByte()
                        colors[point*4+1]=(argb ushr 8).toByte()
                        colors[point*4+2]=argb.toByte()
                        colors[point*4+3]=(argb ushr 24).toByte()
                    }
                }
                val mesh = DynamicColorMesh("exhibition_$pageId", length*3,xyz,colors,
                    srgbInk = true, visibility = { it+start<revealed })
                val next = Page(mesh,ModelEntity(mesh.mesh,checkNotNull(material)),take)
                inkOrder?.let { next.model.contourOrder(it,5) }
                pages.add(next)
                root.addChild(next.model)
                return
            } else if (page.drawn!=take) {
                if (page.mesh.upload(page.drawn*3,length*3)) {
                    if (page.drawn==0) root.addChild(page.model)
                    page.drawn = take
                }
                return
            }
        }
        // Submit at most one mesh per frame. Page creation and reveal take
        // priority, including on a retry after a failed page upload.
        if (animate && !following && art.cues.isNotEmpty() && art.cues[0].triangle < revealed) {
            val overlay = lights ?: InkLightRenderer(root,art.cues,backgroundUploads).also {
                it.setGroup(inkOrder)
                lights = it
            }
            overlay.preview(economy,revealed)
        }
    }

    fun close() {
        lights?.destroy()
        lights = null
        inkOrder = null
        for (page in pages) {
            if (!hidden && page.drawn>0) root.removeChild(page.model)
            page.model.destroy()
            page.mesh.mesh.close()
        }
        pages.clear()
        following = false
        hidden = false
        state.value = null
        data = null
        previous = null
        lastDraw = 0f
    }
}
