package com.blankcanvas.spatial.core.fx

import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.mesh.WorldVisualStyle
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Featherweight pooled 3D ambient atmosphere system giving each [WorldVisualStyle] living spatial mood:
 * - [WorldVisualStyle.GOLDEN_AFTERNOON]: warm golden sun-dust sparkles drifting gently in 4:30 PM light
 * - [WorldVisualStyle.SCIFI_DECK]: glowing cyan/ice-blue holographic data motes rising in the cabin
 * - [WorldVisualStyle.TOY_BRICK]: playful pastel toy micro-cubes bobbing softly in the upper playroom
 * - [WorldVisualStyle.PURE_WHITE_INK]: detached cleanly (0 draw calls, pure gallery zen)
 */
class WorldAtmosphereFx {

    val rootEntity: Entity = Entity().apply {
        setName("WorldAtmosphereFxRoot")
        components.set(TransformComponent())
    }

    private data class Mote(
        val entity: ModelEntity,
        val material: UnlitMaterial,
        val baseAngle: Float,
        val radius: Float,
        val baseHeight: Float,
        val speed: Float,
        val phase: Float,
        val baseScale: Float,
        val colorSlot: Int,
    )

    private val weather = ThemeWeather().also { rootEntity.addChild(it.stream.root) }
    private var container: Entity? = null
    private var cubeMesh: MeshResource? = null
    private val motes = ArrayList<Mote>(MOTE_COUNT)

    private var initialized = false
    private var attached = false
    private var activeStyle: WorldVisualStyle = WorldVisualStyle.PURE_WHITE_INK
    private var clockSec: Float = 0f

    private var rng = Random(2026)

    private fun prepareBatch() {
        if (initialized) return
        val holder = container ?: Entity().apply {
            setName("AtmosphereMotesHolder")
            components.set(TransformComponent())
        }.also { container = it }

        val mesh = cubeMesh ?: MeshResource.createBox(Vector3(0.018f, 0.018f, 0.018f), 0.004f).also { cubeMesh = it }
        for (i in motes.size until minOf(motes.size + 2, MOTE_COUNT)) {
            val mat = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
                setBaseColor(Color4(1f, 0.9f, 0.5f, 0.65f))
                setOpacity(0.65f)
                setApplyToneMapping(false)
                setDepthWrite(false)
            }
            val ent = ModelEntity(mesh, mat).apply {
                setName("AtmosphereMote_$i")
                components.set(TransformComponent())
            }
            holder.addChild(ent)
            motes.add(
                Mote(
                    entity = ent,
                    material = mat,
                    baseAngle = rng.nextFloat() * (2.0 * PI).toFloat(),
                    radius = 0.85f + rng.nextFloat() * 2.35f,
                    baseHeight = 0.35f + rng.nextFloat() * 1.95f,
                    speed = 0.14f + rng.nextFloat() * 0.24f,
                    phase = rng.nextFloat() * (2.0 * PI).toFloat(),
                    baseScale = 0.55f + rng.nextFloat() * 0.85f,
                    colorSlot = i % 4,
                ),
            )
        }
        initialized = motes.size == MOTE_COUNT
        if (initialized) applyStylePalette(activeStyle)
    }

    fun setStyle(style: WorldVisualStyle, enabled: Boolean) {
        activeStyle = style
        if (!initialized) return
        val shouldAttach = enabled && !style.hasMobile && style != WorldVisualStyle.PURE_WHITE_INK
        if (shouldAttach) {
            applyStylePalette(style)
            attachIfNeeded()
        } else {
            detachIfNeeded()
        }
    }

    fun update(dt: Float, userOrigin: Vec3f, enabled: Boolean, forward:Vec3f=Vec3f(0f,0f,-1f)) {
        weather.step(activeStyle.takeIf { enabled && it.hasMobile },dt,userOrigin,forward)
        if(activeStyle.hasMobile) { detachIfNeeded();return }
        val shouldAttach = enabled && activeStyle != WorldVisualStyle.PURE_WHITE_INK
        if (!initialized) {
            if (shouldAttach) prepareBatch()
            return
        }
        if (!shouldAttach) {
            detachIfNeeded()
            return
        }
        attachIfNeeded()
        clockSec += dt

        for (m in motes) {
            val t = clockSec * m.speed + m.phase
            val (px, py, pz, scaleVec, rot) = when (activeStyle) {
                WorldVisualStyle.TIDAL_BAY,WorldVisualStyle.MIST_BAMBOO,WorldVisualStyle.STAR_ATLAS -> continue
                WorldVisualStyle.GOLDEN_AFTERNOON -> {
                    // Peaceful diagonal drift along the 4:30 PM sunbeam with gentle golden shimmer
                    val drift = ((clockSec * m.speed * 0.45f + m.phase) % 1.0f)
                    val x = userOrigin.x + cos(m.baseAngle + sin(t * 0.5f) * 0.2f) * m.radius - drift * 0.35f
                    val y = 2.25f - drift * 1.85f + sin(t * 1.3f) * 0.08f
                    val z = userOrigin.z + sin(m.baseAngle + cos(t * 0.4f) * 0.2f) * m.radius + drift * 0.25f
                    val twinkle = m.baseScale * (0.85f + 0.55f * sin(clockSec * 2.2f + m.phase))
                    MotePose(x, y, z, Vector3(twinkle, twinkle, twinkle), Quat(Vector3(0.4f, 1f, 0.3f).normalize(), t))
                }
                WorldVisualStyle.SCIFI_DECK -> {
                    // Sleek rising holographic cyan light filaments around the observation deck
                    val rise = ((clockSec * m.speed * 0.60f + m.phase) % 1.0f)
                    val x = userOrigin.x + cos(m.baseAngle + clockSec * 0.05f) * m.radius
                    val y = 0.20f + rise * 2.30f
                    val z = userOrigin.z + sin(m.baseAngle + clockSec * 0.05f) * m.radius
                    val w = m.baseScale * 0.45f
                    val h = m.baseScale * 2.20f
                    MotePose(x, y, z, Vector3(w, h, w), Quat(Vector3(0f, 1f, 0f), t * 1.6f))
                }
                WorldVisualStyle.TOY_BRICK -> {
                    // Cheerful pastel toy micro-cubes bobbing gently in the upper room air
                    val x = userOrigin.x + cos(m.baseAngle + sin(t * 0.35f) * 0.12f) * m.radius
                    val y = (1.45f + (m.baseHeight - 0.35f) * 0.55f) + sin(t * 1.8f) * 0.12f
                    val z = userOrigin.z + sin(m.baseAngle + cos(t * 0.35f) * 0.12f) * m.radius
                    val s = m.baseScale * 1.15f
                    MotePose(x, y, z, Vector3(s, s, s), Quat(Vector3(0.6f, 0.8f, 0.2f).normalize(), t * 1.1f))
                }
                WorldVisualStyle.PURE_WHITE_INK -> continue
            }

            m.entity.components[TransformComponent::class.java]?.apply {
                position = Vector3(px, py, pz)
                setScaleVector(scaleVec)
                setQuaternion(rot)
            }
        }
    }

    private data class MotePose(
        val x: Float,
        val y: Float,
        val z: Float,
        val scale: Vector3,
        val rot: Quat,
    )

    private fun applyStylePalette(style: WorldVisualStyle) {
        for (m in motes) {
            val col = when (style) {
                WorldVisualStyle.TIDAL_BAY -> Color4(.54f,.97f,1f,.48f)
                WorldVisualStyle.MIST_BAMBOO -> if (m.colorSlot==0) Color4(1f,.72f,.34f,.86f)
                    else Color4(.46f,.78f,.43f,.78f)
                WorldVisualStyle.STAR_ATLAS -> if (m.colorSlot%2==0) Color4(.89f,.78f,1f,.94f)
                    else Color4(1f,.86f,.48f,.97f)
                WorldVisualStyle.GOLDEN_AFTERNOON -> when (m.colorSlot) {
                    0 -> Color4(1.00f, 0.88f, 0.46f, 0.72f)
                    1 -> Color4(1.00f, 0.94f, 0.68f, 0.65f)
                    2 -> Color4(1.00f, 0.78f, 0.36f, 0.60f)
                    else -> Color4(0.99f, 0.97f, 0.82f, 0.75f)
                }
                WorldVisualStyle.SCIFI_DECK -> when (m.colorSlot) {
                    0 -> Color4(0.10f, 0.92f, 1.00f, 0.68f)
                    1 -> Color4(0.38f, 0.78f, 1.00f, 0.60f)
                    2 -> Color4(0.62f, 0.96f, 1.00f, 0.72f)
                    else -> Color4(0.45f, 0.58f, 1.00f, 0.55f)
                }
                WorldVisualStyle.TOY_BRICK -> when (m.colorSlot) {
                    0 -> Color4(0.86f, 0.22f, 0.20f, 0.80f) // Painted Train-Station Red wooden star
                    1 -> Color4(0.95f, 0.78f, 0.30f, 0.80f) // Warm Honey-Gold nursery mobile
                    2 -> Color4(0.92f, 0.82f, 0.62f, 0.76f) // Natural Birch wood ornament
                    else -> Color4(0.45f, 0.68f, 0.88f, 0.76f) // Storybook sky-blue wooden charm
                }
                WorldVisualStyle.PURE_WHITE_INK -> Color4(1f, 1f, 1f, 0f)
            }
            m.material.setBaseColor(col)
            m.material.setOpacity(col.alpha)
        }
    }

    private fun attachIfNeeded() {
        val h = container ?: return
        if (!attached) {
            rootEntity.addChild(h)
            attached = true
        }
    }

    private fun detachIfNeeded() {
        val h = container ?: return
        if (attached) {
            rootEntity.removeChild(h)
            attached = false
        }
    }

    fun destroy() {
        weather.stream.destroy()
        detachIfNeeded()
        runCatching { container?.destroy() }
        runCatching { cubeMesh?.close() }
        motes.clear()
        container = null
        cubeMesh = null
        initialized = false
        rng = Random(2026)
        attached = false
    }

    companion object {
        private const val MOTE_COUNT = 26
    }
}
