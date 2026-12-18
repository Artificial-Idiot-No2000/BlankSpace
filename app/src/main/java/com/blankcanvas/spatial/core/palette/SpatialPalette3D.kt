package com.blankcanvas.spatial.core.palette

import com.blankcanvas.spatial.core.mesh.PaintColor
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.paint.BlankCanvasPalette
import com.blankcanvas.spatial.core.paint.PaletteColor
import com.blankcanvas.spatial.core.palette.PaletteLayout as Layout
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.simulation.CollisionFilter
import com.pico.spatial.core.ecs.simulation.CollisionGroup
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.*
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import kotlin.math.abs
import kotlin.math.sqrt

sealed class Palette3DSelection {
    data class PickColor(val swatch: PaletteColor, val worldPos: Vec3f) : Palette3DSelection()
    data class ToggleEraser(val worldPos: Vec3f) : Palette3DSelection()
    data class CycleTheme(val themeNameZh: String, val worldPos: Vec3f) : Palette3DSelection()
    data class SetToneLevel(val toneLabelZh: String, val worldPos: Vec3f) : Palette3DSelection()
    data class DismissPalette(val worldPos: Vec3f) : Palette3DSelection()
    data object Backing : Palette3DSelection()
}

/** A world-anchored paint case. Only the keys in transition receive transform updates. */
class SpatialPalette3D {
    val rootEntity = Entity().apply {
        setName("SpatialPalette3DRoot")
        components.set(TransformComponent())
    }

    private val meshes = mutableListOf<MeshResource>()
    private val keys = mutableListOf<ModelEntity>()
    private val lifts = FloatArray(Layout.slots.size)
    private var anchor: Entity? = null
    private var check: ModelEntity? = null
    private val faces = mutableListOf<PaletteGeometry.Face>()
    private var pendingFaces = false
    private var stroke: UnlitMaterial? = null
    private var caseMaterial: UnlitMaterial? = null
    private var texture: TextureResource? = null
    private var centre = Vec3f.ZERO
    private var right = Vec3f(1f, 0f, 0f)
    private var up = Vec3f(0f, 1f, 0f)
    private var normal = Vec3f(0f, 0f, 1f)
    private var theme = 0
    private var tone = 1
    private var swatches = buildOrbitalPaletteSwatches(theme, tone)
    private val options = kotlinx.coroutines.flow.MutableStateFlow(swatches)
    internal val available: kotlinx.coroutines.flow.StateFlow<List<PaletteColor>> get() = options
    private var active = BlankCanvasPalette.swatches.first()
    private var selected = -1

    private var dragOffset: Vec3f? = null
    val dragging get() = dragOffset != null
    private var range = .9f
    private var yaw = 0f
    private var placed = false
    var leftHanded = false
    var pin = true

    var isVisible = false
        private set
    var hoveredLabelZh: String? = null
        private set

    private fun material() = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
        setCullingMode(MaterialCullingMode.NONE)
        setBaseColor(Color4.WHITE)
        setApplyToneMapping(false)
    }

    val ready get() = check != null

    /** The atlas is drawn on a worker. Submit at most two keys at a time on the scene thread. */
    suspend fun prepare(bitmap: android.graphics.Bitmap, idle: () -> Boolean = { false }) {
        if (anchor != null) {
            bitmap.recycle()
            return
        }
        val body = Entity().apply {
            setName("PaintCase")
            components.set(TransformComponent())
        }
        anchor = body
        val finish = material().also { caseMaterial = it }
        val ink = material().also { stroke = it }
        bindAtlas(finish, bitmap)
        kotlinx.coroutines.delay(17L)
        fun part(mesh: MeshResource, mat: UnlitMaterial, name: String, x: Float, y: Float, z: Float): ModelEntity {
            meshes.add(mesh)
            return ModelEntity(mesh, mat).apply {
                setName(name)
                components.set(TransformComponent().apply { position = local(x, y, z) })
                body.addChild(this)
            }
        }
        val shell = Layout.shell
        part(PaletteGeometry.shell(), finish, "Tray", shell.x, shell.y, 0f)
        part(PaletteGeometry.stroke(), ink, "InkSample", 65f, 41f, 4f)
        Layout.slots.forEachIndexed { i, slot ->
            // During a low-memory prewarm yield between *individual* meshes
            // and colliders. A user request returns to the normal cadence.
            if (idle()) kotlinx.coroutines.delay(55L)
            else if (i % 2 == 0) kotlinx.coroutines.delay(17L)
            val face = PaletteGeometry.key("pan_$i", PaletteAtlas.cell(i, theme, tone))
            faces.add(face)
            // Match the rendered key itself. Its entity follows the moving
            // palette and its pressed/hover lift. The SDK can now target a
            // system pinch even when raw hand joints weren't authorized.
            keys += part(face.mesh, finish, "PaletteKey_$i", slot.x, slot.y, keyHeight(i)).apply {
                components.set(InteractableComponent())
                components.set(CollisionComponent(
                    collisionShape = listOf(ShapeResource.createStaticMesh(face.mesh)),
                    physicsMaterial = PhysicsMaterialResource(),
                    collisionFilter = CollisionFilter(group = CollisionGroup(2u), mask = CollisionGroup(10u))
                ))
            }
        }
        check = part(PaletteGeometry.badge(),
            finish, "ActiveColour", 0f, 0f, -30f)
        setActiveColor(active)
    }

    private suspend fun bindAtlas(mat: UnlitMaterial, bitmap: android.graphics.Bitmap) {
        val atlas = try { com.blankcanvas.spatial.core.mesh.StudioTexture.create(bitmap,"palette") } finally { bitmap.recycle() }
        texture = atlas
        // StudioTexture uploads a single level. Keep bilinear filtering on both sides of 1:1.
        val sampler = MaterialTextureSampler().apply { minFilter = SamplerMinFilter.LINEAR }
        mat.setBaseColorTextureParameter(MaterialTextureParameter(atlas, sampler, 0))
    }

    private fun refreshFaces() {
        pendingFaces = false
        faces.forEachIndexed { i, face ->
            if (!face.sample(PaletteAtlas.cell(i, theme, tone))) pendingFaces = true
        }
    }

    fun setVisible(show: Boolean, eyeOrigin: Vec3f, eyeForward: Vec3f) {
        if (show) {
            if (!ready) return
            if (!placed || !pin || centre.distanceSquaredTo(eyeOrigin) > 4f) recenter(eyeOrigin, eyeForward)
            if (!isVisible) rootEntity.addChild(requireNotNull(anchor))
        } else if (isVisible) {
            endDrag()
            anchor?.let { rootEntity.removeChild(it) }
            hoveredLabelZh = null
            for (i in lifts.indices) if (lifts[i] != 0f) move(i, 0f)
        }
        isVisible = show
    }

    fun forgetPosition() { placed = false; endDrag() }

    fun recenter(eyeOrigin: Vec3f, eyeForward: Vec3f) {
        yaw = 0f
        endDrag()
        val forward = Vec3f(eyeForward.x, 0f, eyeForward.z).let {
            if (it.lengthSquared() > 1e-4f) it.normalized() else Vec3f(0f, 0f, -1f)
        }
        val side = Vec3f(-forward.z, 0f, forward.x)
        // Bring labels closer while preserving the ~3.7° clearance at the centre of sight.
        val offset = if (leftHanded) .278f else -.278f
        place(eyeOrigin, eyeOrigin + forward * .74f + side * offset + Vec3f(0f, .014f, 0f))
    }

    internal fun placeAtSide(eye: Vec3f, look: Vec3f, right: Boolean) {
        if (!isVisible) return
        endDrag()
        yaw = 0f
        place(eye, Layout.beside(eye, look, right))
    }

    fun followHand(eye: Vec3f, hand: Vec3f) {
        if (dragging || !isVisible || (eye-hand).lengthSquared() < .04f) return
        val target = hand + (hand-eye).normalized()*.18f + Vec3f(0f,.125f,0f)
        val delta = target-eye
        val point = eye + delta.normalized()*delta.length().coerceIn(.48f,1.25f)
        if (point.distanceSquaredTo(centre) > .000025f) place(eye,centre+(point-centre)*.32f)
    }

    /** Drag the title bar. Button hit testing uses this same pose, including manual tilt. */
    fun dragTitle(eye: Vec3f, ray: Vec3f, limit: Float = 4f): Boolean {
        if (!isVisible || limit < .25f) return false
        val offset = dragOffset
        if (offset != null) {
            place(eye,eye+ray*range+offset)
            return true
        }
        val d = ray.dot(normal)
        if (d > -.05f) return false
        val t = ((centre-eye).dot(normal)+.009f)/d
        if (t !in .25f..2.5f || !Layout.withinReach(t, ray.lengthSquared(), limit)) return false
        val hit = eye+ray*t
        val p = hit-centre
        val x = Layout.WIDTH/2+p.dot(right)*1000
        val y = Layout.HEIGHT/2-p.dot(up)*1000
        if (x !in 16f..273f || y !in 13f..65f) return false
        range = t
        dragOffset = centre-hit
        return true
    }

    fun adjustPose(eye: Vec3f, x: Float, y: Float) {
        if (!isVisible || (abs(x)<.25f && abs(y)<.25f)) return
        adjustBy(eye, x*.016f, y*.011f)
    }

    internal fun adjustBy(eye: Vec3f, radians: Float, metres: Float) {
        if (!isVisible || !radians.isFinite() || !metres.isFinite()) return
        val direction = (centre-eye).normalized()
        yaw = (yaw + radians).coerceIn(-.85f,.85f)
        range = ((centre-eye).length() + metres).coerceIn(.45f,1.65f)
        place(eye,eye+direction*range)
    }

    fun endDrag() { dragOffset = null }

    private fun place(eyeOrigin: Vec3f, point: Vec3f) {
        centre = point
        placed = true
        val face = (eyeOrigin - centre + Vec3f(0f, .095f, 0f)).normalized()
        normal = com.blankcanvas.spatial.core.paint.InkPaths.transform(face,Vec3f.ZERO,Vec3f.ZERO,Vec3f.UP,yaw,1f)
        right = Vec3f(0f, 1f, 0f).cross(normal).normalized()
        up = normal.cross(right).normalized()
        anchor?.components?.get(TransformComponent::class.java)?.apply {
            position = Vector3(centre.x, centre.y, centre.z)
            setQuaternion(lookRotationZ(normal))
        }
    }

    fun setActiveColor(swatch: PaletteColor) {
        active = swatch
        stroke?.setBaseColor(if (swatch.isEraser) Color4.WHITE else argbToColor4(swatch.argb))
        val old = selected
        selected = if (swatch.isEraser) Layout.ERASER else swatches.indexOfFirst { it.argb == swatch.argb }
        if (!ready) return
        if (old >= 0 && old != selected) move(old, lifts[old])
        if (selected >= 0) move(selected, lifts[selected])
        else check?.components?.get(TransformComponent::class.java)?.position = Vector3(0f, 0f, -.03f)
    }

    private fun local(x: Float, y: Float, z: Float) =
        Vector3((x - Layout.WIDTH/2) / 1000f, (Layout.HEIGHT/2 - y) / 1000f, z / 1000f)

    private fun keyHeight(i: Int): Float =
        (if (i < Layout.COLORS) 9f else 5f) + (if (i == selected) 5f else 0f) + lifts[i] * 10f

    private fun move(i: Int, lift: Float) {
        lifts[i] = lift
        val key = Layout.slots[i]
        val z = keyHeight(i)
        val scale = 1f + lift * .055f
        keys[i].components[TransformComponent::class.java]?.apply {
            position = local(key.x, key.y, z)
            setScaleVector(Vector3(scale, scale, 1f))
        }
        if (i == selected) {
            check?.components?.get(TransformComponent::class.java)?.position =
                local(key.x + key.w/2 - 8f, key.y - key.h/2 + 8f, z + 4.5f)
        }
    }

    private fun world(i: Int): Vec3f {
        if (i == Layout.BACKING) return centre
        val key = Layout.slots[i]
        val p = local(key.x, key.y, keyHeight(i))
        return centre + right * p.x + up * p.y + normal * p.z
    }

    private fun project(p: Vec3f): Int? {
        val delta = p - centre
        return Layout.hit(Layout.WIDTH/2 + delta.dot(right)*1000f, Layout.HEIGHT/2 - delta.dot(up)*1000f)
    }

    private fun ray(origin: Vec3f, direction: Vec3f, limit: Float): Int? {
        val d = direction.dot(normal)
        if (abs(d) < 1e-5f) return null
        val t = ((centre - origin).dot(normal) + .009f) / d
        if (!Layout.withinReach(t, direction.lengthSquared(), limit)) return null
        return project(origin + direction * t)
    }

    fun update(dt: Float, rayOrigin: Vec3f, rayDirection: Vec3f?, limit: Float = 4f): Vec3f? {
        if (!isVisible) return null
        if (pendingFaces) refreshFaces()
        // A lost pointer still needs one or more animation frames to lower the old key.
        val i = rayDirection?.let { ray(rayOrigin, it, limit) }
        hoveredLabelZh = hoverLabel(i, active, swatches)
        for (n in lifts.indices) {
            val target = if (n == i) 1f else 0f
            if (target == lifts[n]) continue
            val next = lifts[n] + (target - lifts[n]) * (dt * 20f).coerceIn(0f, 1f)
            move(n, if (abs(target - next) < .01f) target else next)
        }
        return i?.let { world(it) }
    }

    internal fun contact(tip: Vec3f?, touch: TrayContact, time: Long): Int? {
        if (tip == null || !isVisible) { touch.clear(); return null }
        val i = project(tip)
        return touch.update(i, (tip - centre).dot(normal) - .009f, time)
    }

    internal fun keyFor(target: Entity?): Int? {
        if (!isVisible || target == null) return null
        return keys.indexOfFirst { it.id == target.id }.takeIf { it >= 0 }
    }

    internal fun pressKey(i: Int): Palette3DSelection? =
        if (isVisible && i in keys.indices) select(i) else null

    fun trySelectAlongRay(rayOrigin: Vec3f, rayDirection: Vec3f, limit: Float = 4f): Palette3DSelection? =
        if (isVisible) ray(rayOrigin, rayDirection, limit)?.let { select(it) } else null

    fun trySelectNearPoint(worldPoint: Vec3f, maxDistance: Float = .055f): Palette3DSelection? {
        if (!isVisible || abs((worldPoint - centre).dot(normal)) > maxDistance) return null
        return project(worldPoint)?.let { select(it) }
    }

    private fun select(i: Int): Palette3DSelection {
        val pos = world(i)
        when (i) {
            Layout.BACKING -> return Palette3DSelection.Backing
            Layout.ERASER -> return Palette3DSelection.ToggleEraser(pos)
            Layout.CLOSE -> {
                setVisible(false, centre, normal)
                return Palette3DSelection.DismissPalette(pos)
            }
            Layout.THEME -> theme = (theme + 1) % BlankCanvasPalette.moodThemes.size
            in Layout.DEEP..Layout.SOFT -> {
                if (tone == i - Layout.DEEP) return Palette3DSelection.SetToneLevel(TONES[tone], pos)
                tone = i - Layout.DEEP
            }
            else -> return Palette3DSelection.PickColor(swatches[i], pos)
        }
        swatches = buildOrbitalPaletteSwatches(theme, tone)
        options.value = swatches
        refreshFaces()
        setActiveColor(active)
        return if (i == Layout.THEME) Palette3DSelection.CycleTheme(BlankCanvasPalette.moodThemes[theme].nameZh, pos)
            else Palette3DSelection.SetToneLevel(TONES[tone], pos)
    }

    fun destroy() {
        setVisible(false, centre, normal)
        anchor?.destroy()
        anchor = null
        keys.clear()
        meshes.forEach { runCatching { it.close() } }
        meshes.clear()
        runCatching { caseMaterial?.close() }
        runCatching { stroke?.close() }
        caseMaterial = null
        texture?.close()
        texture = null
        faces.clear()
        pendingFaces = false
        stroke = null
        check = null
    }

    companion object {
        const val ORBIT_COLOR_COUNT = Layout.COLORS
        private val TONES = listOf("深色", "原色", "柔色")

        internal fun hoverDirection(direction: Vec3f, tracked: Boolean, cursor: Vec3f?, panelOpen: Boolean) =
            direction.takeIf { !panelOpen && (tracked || cursor != null) }

        // The action of a stationary key can change when a finger or the dock picks a colour.
        internal fun hoverLabel(i: Int?, active: PaletteColor, swatches: List<PaletteColor>): String? = when (i) {
            null, Layout.BACKING -> null
            Layout.THEME -> "切换色系"
            Layout.ERASER -> if (active.isEraser) "切回画笔" else "橡皮擦"
            Layout.CLOSE -> "收起色盘"
            Layout.DEEP, Layout.VIVID, Layout.SOFT -> TONES[i - Layout.DEEP]
            else -> swatches[i].nameZh
        }

        fun buildOrbitalPaletteSwatches(themeIndex: Int, toneMode: Int): List<PaletteColor> {
            val themes = BlankCanvasPalette.moodThemes
            val theme = themes[themeIndex.coerceIn(0, themes.lastIndex)]
            val result = ArrayList<PaletteColor>(ORBIT_COLOR_COUNT)
            for (swatch in theme.colors) {
                result.add(applyToneModifier(swatch, toneMode))
            }
            val spectrumHues = floatArrayOf(0f, 48f, 118f, 188f, 245f, 305f)
            val (sat, v) = when (toneMode) {
                0 -> 0.88f to 0.48f
                2 -> 0.36f to 0.99f
                else -> 0.98f to 1.00f
            }
            for (h in spectrumHues) {
                result.add(BlankCanvasPalette.customFromHsv(h, sat, v))
            }
            return result
        }

        private fun applyToneModifier(swatch: PaletteColor, toneMode: Int): PaletteColor {
            if (toneMode == 1 || swatch.isEraser) return swatch
            val (h, s, v) = BlankCanvasPalette.toHsv(swatch.argb)
            return when (toneMode) {
                0 -> BlankCanvasPalette.customFromHsv(h, (s * 1.08f).coerceIn(0.25f, 1f), (v * 0.52f).coerceIn(0.16f, 0.65f))
                else -> BlankCanvasPalette.customFromHsv(h, (s * 0.42f).coerceIn(0.12f, 0.52f), (v * 0.25f + 0.75f).coerceIn(0.85f, 1f))
            }
        }

        private fun argbToColor4(argb: Int): Color4 {
            val c = PaintColor.fromArgb(argb)
            return Color4(c.r, c.g, c.b, 1.0f)
        }

        internal fun lookRotationZ(forwardZ: Vec3f, up: Vec3f = Vec3f.UP): Quat {
            val f = forwardZ.normalized()
            val right = up.cross(f).let { if (it.lengthSquared() > 1e-5f) it.normalized() else Vec3f(1f, 0f, 0f) }
            val trueUp = f.cross(right).normalized()
            val m00 = right.x; val m01 = trueUp.x; val m02 = f.x
            val m10 = right.y; val m11 = trueUp.y; val m12 = f.y
            val m20 = right.z; val m21 = trueUp.z; val m22 = f.z
            val trace = m00 + m11 + m22
            return if (trace > 0f) {
                val s = sqrt(trace + 1.0f) * 2f
                Quat((m21 - m12) / s, (m02 - m20) / s, (m10 - m01) / s, 0.25f * s).normalize()
            } else if (m00 > m11 && m00 > m22) {
                val s = sqrt(1.0f + m00 - m11 - m22) * 2f
                Quat(0.25f * s, (m01 + m10) / s, (m02 + m20) / s, (m21 - m12) / s).normalize()
            } else if (m11 > m22) {
                val s = sqrt(1.0f + m11 - m00 - m22) * 2f
                Quat((m01 + m10) / s, 0.25f * s, (m12 + m21) / s, (m02 - m20) / s).normalize()
            } else {
                val s = sqrt(1.0f + m22 - m00 - m11) * 2f
                Quat((m02 + m20) / s, (m12 + m21) / s, 0.25f * s, (m10 - m01) / s).normalize()
            }
        }
    }
}
