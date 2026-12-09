package com.blankcanvas.spatial.core.fx

import com.blankcanvas.spatial.core.mesh.Vec3f
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3

/**
 * Expanding 3D cyan radar ring sweeping across the room whenever spatial scanning is active,
 * visually communicating how the real/simulated environment is scanned and converted into
 * white-outline meshes.
 */
class SpatialScanWaveEffect {

    val rootEntity: Entity = Entity().apply { setName("SpatialScanWaveRoot") }

    private var ringEntity: ModelEntity? = null
    private var secondaryRingEntity: ModelEntity? = null
    private var ringMesh: MeshResource? = null
    private var primaryMaterial: UnlitMaterial? = null
    private var secondaryMaterial: UnlitMaterial? = null

    private var initialized = false
    private var sweepPhase = 0f
    private var origin = Vec3f(0f, 0.12f, 0f)

    fun initialize() {
        if (initialized) return
        val mesh = MeshResource.createTorus(1.0f, 0.012f).also { ringMesh = it }
        val mat1 = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
            setBaseColor(Color4(0.0f, 0.85f, 1.0f, 0.85f))
            setApplyToneMapping(false)
        }.also { primaryMaterial = it }
        val mat2 = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
            setBaseColor(Color4(0.0f, 0.95f, 0.75f, 0.55f))
            setApplyToneMapping(false)
        }.also { secondaryMaterial = it }

        val flatRotation = Quat(Vector3(1f, 0f, 0f), (Math.PI / 2.0).toFloat())

        ringEntity = ModelEntity(mesh, mat1).apply {
            setName("ScanWavePrimaryRing")
            components.set(
                TransformComponent().apply {
                    position = Vector3(0f, -10f, 0f)
                    setQuaternion(flatRotation)
                    setScaleVector(Vector3(0.001f, 0.001f, 0.001f))
                },
            )
        }.also { rootEntity.addChild(it) }

        secondaryRingEntity = ModelEntity(mesh, mat2).apply {
            setName("ScanWaveSecondaryRing")
            components.set(
                TransformComponent().apply {
                    position = Vector3(0f, -10f, 0f)
                    setQuaternion(flatRotation)
                    setScaleVector(Vector3(0.001f, 0.001f, 0.001f))
                },
            )
        }.also { rootEntity.addChild(it) }

        initialized = true
    }

    fun triggerPulse(userOrigin: Vec3f) {
        origin = Vec3f(userOrigin.x, 0.15f, userOrigin.z)
        sweepPhase = 0f
    }

    fun update(deltaTimeSec: Float, isScanning: Boolean) {
        if (!initialized) return
        if (!isScanning) {
            hideRing(ringEntity)
            hideRing(secondaryRingEntity)
            return
        }

        val dt = deltaTimeSec.coerceIn(0.001f, 0.05f)
        sweepPhase = (sweepPhase + dt * 0.72f) % 1.0f

        updateRing(ringEntity, primaryMaterial, sweepPhase, 0.85f)
        updateRing(secondaryRingEntity, secondaryMaterial, (sweepPhase + 0.5f) % 1.0f, 0.55f)
    }

    private fun updateRing(
        entity: ModelEntity?,
        material: UnlitMaterial?,
        phase: Float,
        peakAlpha: Float,
    ) {
        val target = entity ?: return
        val radius = 0.25f + phase * 3.8f
        val y = 0.08f + phase * 1.45f
        val alpha = (1f - phase).coerceIn(0f, 1f) * peakAlpha
        material?.setBaseColor(Color4(0.0f, 0.85f, 1.0f, alpha))
        target.components[TransformComponent::class.java]?.apply {
            position = Vector3(origin.x, y, origin.z)
            setScaleVector(Vector3(radius, radius, 1f))
        }
    }

    private fun hideRing(entity: ModelEntity?) {
        entity?.components?.get(TransformComponent::class.java)?.apply {
            position = Vector3(0f, -10f, 0f)
            setScaleVector(Vector3(0.001f, 0.001f, 0.001f))
        }
    }

    fun destroy() {
        runCatching { ringEntity?.destroy() }
        runCatching { secondaryRingEntity?.destroy() }
        runCatching { ringMesh?.close() }
        ringEntity = null
        secondaryRingEntity = null
        ringMesh = null
        primaryMaterial = null
        secondaryMaterial = null
        initialized = false
    }
}
