package com.blankcanvas.spatial.core.fx

import com.blankcanvas.spatial.core.mesh.PaintColor
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.paint.BlankCanvasPalette
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Zero-allocation pooled 3D paint droplet & celebration confetti particle system.
 * Uses pre-created lightweight sphere entities updated smoothly at 60+ FPS with parabolic gravity.
 */
class PaintSplashSystem(
    private val poolSize: Int = 72,
    private val random: Random = Random.Default,
) {
    val rootEntity: Entity = Entity().apply { setName("PaintSplashFxRoot") }

    private class Droplet(
        val entity: ModelEntity,
        val material: UnlitMaterial,
        var active: Boolean = false,
        var pos: Vec3f = Vec3f.ZERO,
        var vel: Vec3f = Vec3f.ZERO,
        var age: Float = 0f,
        var lifetime: Float = 0.5f,
        var baseScale: Float = 1f,
    )

    private val pool = ArrayList<Droplet>(poolSize)
    private var cursor = 0
    private var sharedMesh: MeshResource? = null
    private var initialized = false

    fun initialize() {
        if (initialized) return
        val mesh = MeshResource.createSphere(0.026f).also { sharedMesh = it }
        for (i in 0 until poolSize) {
            val mat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
                setBaseColor(Color4.WHITE)
            }
            val entity = ModelEntity(mesh, mat).apply {
                setName("PaintDrop_$i")
                components.set(
                    TransformComponent().apply {
                        position = Vector3(0f, -10f, 0f)
                        setScaleVector(Vector3(0.001f, 0.001f, 0.001f))
                    },
                )
            }
            rootEntity.addChild(entity)
            pool.add(Droplet(entity, mat))
        }
        initialized = true
    }

    /** Emits a crisp spray/splash droplet burst off a painted surface. */
    fun emitSplash(
        origin: Vec3f,
        normal: Vec3f,
        color: PaintColor,
        count: Int = 8,
    ) {
        if (!initialized) return
        val n = normal.normalized()
        repeat(count.coerceAtMost(20)) {
            val drop = pool[cursor]
            cursor = (cursor + 1) % pool.size

            val jitter = Vec3f(
                (random.nextFloat() - 0.5f) * 1.4f,
                random.nextFloat() * 1.1f + 0.25f,
                (random.nextFloat() - 0.5f) * 1.4f,
            )
            drop.active = true
            drop.pos = origin + n * 0.03f
            drop.vel = n * (0.9f + random.nextFloat() * 1.2f) + jitter
            drop.age = 0f
            drop.lifetime = 0.35f + random.nextFloat() * 0.35f
            drop.baseScale = 0.65f + random.nextFloat() * 0.85f
            drop.material.setBaseColor(Color4(color.r, color.g, color.b, 1f))
            applyTransform(drop, drop.baseScale)
        }
    }

    /** Emits an explosive radial paint burst (Paint Bomb or 3-hit AI Spirit Burst). */
    fun emitBombBurst(center: Vec3f, color: PaintColor, count: Int = 26) {
        if (!initialized) return
        repeat(count.coerceAtMost(pool.size / 2)) {
            val drop = pool[cursor]
            cursor = (cursor + 1) % pool.size

            val theta = random.nextFloat() * (2f * PI.toFloat())
            val phi = (random.nextFloat() - 0.25f) * PI.toFloat() * 0.65f
            val speed = 1.6f + random.nextFloat() * 2.4f
            val dir = Vec3f(
                cos(theta) * cos(phi),
                sin(phi) + 0.55f,
                sin(theta) * cos(phi),
            ).normalized()

            drop.active = true
            drop.pos = center
            drop.vel = dir * speed
            drop.age = 0f
            drop.lifetime = 0.55f + random.nextFloat() * 0.45f
            drop.baseScale = 1.0f + random.nextFloat() * 1.1f
            drop.material.setBaseColor(Color4(color.r, color.g, color.b, 1f))
            applyTransform(drop, drop.baseScale)
        }
    }

    /** Emits multi-color spatial celebration confetti fireworks when a match finishes. */
    fun emitVictoryConfetti(center: Vec3f = Vec3f(0f, 1.55f, -1.35f)) {
        if (!initialized) return
        val palette = BlankCanvasPalette.swatches.filter { !it.isEraser }
        repeat(48.coerceAtMost(pool.size)) { idx ->
            val drop = pool[cursor]
            cursor = (cursor + 1) % pool.size
            val c = palette[idx % palette.size].paintColor

            val angle = random.nextFloat() * (2f * PI.toFloat())
            val spread = 0.8f + random.nextFloat() * 2.2f
            drop.active = true
            drop.pos = center + Vec3f(
                (random.nextFloat() - 0.5f) * 0.8f,
                (random.nextFloat() - 0.2f) * 0.4f,
                (random.nextFloat() - 0.5f) * 0.8f,
            )
            drop.vel = Vec3f(
                cos(angle) * spread,
                1.8f + random.nextFloat() * 2.2f,
                sin(angle) * spread,
            )
            drop.age = 0f
            drop.lifetime = 1.2f + random.nextFloat() * 0.9f
            drop.baseScale = 1.1f + random.nextFloat() * 0.9f
            drop.material.setBaseColor(Color4(c.r, c.g, c.b, 1f))
            applyTransform(drop, drop.baseScale)
        }
    }

    fun update(dt: Float) {
        if (!initialized) return
        val gravity = -5.8f
        for (drop in pool) {
            if (!drop.active) continue
            drop.age += dt
            if (drop.age >= drop.lifetime) {
                drop.active = false
                drop.entity.components[TransformComponent::class.java]?.apply {
                    position = Vector3(0f, -10f, 0f)
                    setScaleVector(Vector3(0.001f, 0.001f, 0.001f))
                }
                continue
            }
            drop.vel = Vec3f(drop.vel.x * 0.98f, drop.vel.y + gravity * dt, drop.vel.z * 0.98f)
            drop.pos = drop.pos + drop.vel * dt
            val progress = (drop.age / drop.lifetime).coerceIn(0f, 1f)
            val s = (drop.baseScale * (1f - progress * 0.85f)).coerceAtLeast(0.05f)
            applyTransform(drop, s)
        }
    }

    private fun applyTransform(drop: Droplet, scaleVal: Float) {
        drop.entity.components[TransformComponent::class.java]?.apply {
            position = Vector3(drop.pos.x, drop.pos.y, drop.pos.z)
            setScaleVector(Vector3(scaleVal, scaleVal, scaleVal))
        }
    }

    fun destroy() {
        for (drop in pool) {
            runCatching { drop.entity.destroy() }
        }
        pool.clear()
        runCatching { sharedMesh?.close() }
        sharedMesh = null
        initialized = false
    }
}
