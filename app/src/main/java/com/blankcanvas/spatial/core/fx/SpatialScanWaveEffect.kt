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
import kotlin.math.PI
import kotlin.math.sin

/**
 * Refined 3D MR spatial scanning radar effect:
 * - Ultra-thin laser filament rings (`outer=1.0, inner=0.992`) with Ease-Out Cubic expansion
 *   and smooth sine-bell alpha fade-in/fade-out (zero harsh popping).
 * - Continuously centers on the user's live standing position.
 * - Plays an emerald-gold celebratory completion sweep when the user locks the scanned room.
 */
class SpatialScanWaveEffect {

    val rootEntity: Entity = Entity().apply { setName("SpatialScanWaveRoot") }

    private var ringEntity: ModelEntity? = null
    private var secondaryRingEntity: ModelEntity? = null
    private var lockRingEntity: ModelEntity? = null
    private var ringMesh: MeshResource? = null
    private var primaryMaterial: UnlitMaterial? = null
    private var secondaryMaterial: UnlitMaterial? = null
    private var lockMaterial: UnlitMaterial? = null

    private var initialized = false
    private var sweepPhase = 0f
    private var lockWaveProgress = -1f
    private var origin = Vec3f(0f, 0.12f, 0f)

    fun initialize() {
        if (initialized) return
        // Ultra-sleek laser ring filament (thickness ~8mm at 1m radius)
        val mesh = MeshResource.createTorus(1.0f, 0.992f).also { ringMesh = it }
        val mat1 = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
            setBaseColor(Color4(0.0f, 0.86f, 1.0f, 0.0f))
            setApplyToneMapping(false)
            setDepthWrite(false)
            toGlobal()
        }.also { primaryMaterial = it }
        val mat2 = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
            setBaseColor(Color4(0.15f, 0.95f, 0.80f, 0.0f))
            setApplyToneMapping(false)
            setDepthWrite(false)
            toGlobal()
        }.also { secondaryMaterial = it }
        val matLock = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
            setBaseColor(Color4(0.0f, 0.96f, 0.68f, 0.0f))
            setApplyToneMapping(false)
            setDepthWrite(false)
            toGlobal()
        }.also { lockMaterial = it }

        val flatRotation = Quat(Vector3(1f, 0f, 0f), (PI / 2.0).toFloat())

        ringEntity = createRingEntity("ScanWavePrimaryRing", mesh, mat1, flatRotation)
        secondaryRingEntity = createRingEntity("ScanWaveSecondaryRing", mesh, mat2, flatRotation)
        lockRingEntity = createRingEntity("ScanLockCompletionRing", mesh, matLock, flatRotation)

        initialized = true
    }

    private fun createRingEntity(
        name: String,
        mesh: MeshResource,
        material: UnlitMaterial,
        rotation: Quat,
    ): ModelEntity = ModelEntity(mesh, material).apply {
        setName(name)
        components.set(
            TransformComponent().apply {
                position = Vector3(0f, -10f, 0f)
                setQuaternion(rotation)
                setScaleVector(Vector3(0.001f, 0.001f, 0.001f))
            },
        )
    }.also { rootEntity.addChild(it) }

    fun triggerPulse(userOrigin: Vec3f) {
        origin = Vec3f(userOrigin.x, 0.12f, userOrigin.z)
        sweepPhase = 0f
    }

    /** Triggers a celebratory emerald-cyan completion wave sweeping out when space is locked. */
    fun triggerLockCompleteWave(userOrigin: Vec3f) {
        origin = Vec3f(userOrigin.x, 0.18f, userOrigin.z)
        lockWaveProgress = 0f
    }

    fun update(deltaTimeSec: Float, isScanning: Boolean, userOrigin: Vec3f? = null) {
        if (!initialized) return
        val dt = deltaTimeSec.coerceIn(0.001f, 0.05f)
        if (userOrigin != null) {
            origin = Vec3f(
                origin.x + (userOrigin.x - origin.x) * (dt * 4f).coerceAtMost(1f),
                0.12f,
                origin.z + (userOrigin.z - origin.z) * (dt * 4f).coerceAtMost(1f),
            )
        }

        // Update celebratory lock completion wave (plays once over 0.85s)
        if (lockWaveProgress >= 0f) {
            lockWaveProgress += dt / 0.85f
            if (lockWaveProgress >= 1f) {
                lockWaveProgress = -1f
                hideRing(lockRingEntity)
            } else {
                val eased = easeOutCubic(lockWaveProgress)
                val alpha = sin(lockWaveProgress * PI).toFloat().coerceIn(0f, 1f) * 0.88f
                val radius = 0.35f + eased * 5.2f
                val y = 0.18f + eased * 1.85f
                lockMaterial?.setBaseColor(Color4(0.0f, 0.96f, 0.68f, alpha))
                lockRingEntity?.components?.get(TransformComponent::class.java)?.apply {
                    position = Vector3(origin.x, y, origin.z)
                    setScaleVector(Vector3(radius, radius, 1f))
                }
            }
        } else {
            hideRing(lockRingEntity)
        }

        if (!isScanning) {
            hideRing(ringEntity)
            hideRing(secondaryRingEntity)
            return
        }

        sweepPhase = (sweepPhase + dt * 0.42f) % 1.0f
        updateScanRing(ringEntity, primaryMaterial, sweepPhase, 0.58f, r = 0.0f, g = 0.86f, b = 1.0f)
        updateScanRing(secondaryRingEntity, secondaryMaterial, (sweepPhase + 0.5f) % 1.0f, 0.38f, r = 0.10f, g = 0.94f, b = 0.78f)
    }

    private fun updateScanRing(
        entity: ModelEntity?,
        material: UnlitMaterial?,
        phase: Float,
        peakAlpha: Float,
        r: Float,
        g: Float,
        b: Float,
    ) {
        val target = entity ?: return
        val eased = easeOutCubic(phase)
        val radius = 0.35f + eased * 4.2f
        val y = 0.06f + eased * 1.75f
        // Smooth sine-bell fade in & fade out so rings never pop abruptly
        val alpha = sin(phase * PI).toFloat().coerceIn(0f, 1f) * peakAlpha
        material?.setBaseColor(Color4(r, g, b, alpha))
        target.components[TransformComponent::class.java]?.apply {
            position = Vector3(origin.x, y, origin.z)
            setScaleVector(Vector3(radius, radius, 1f))
        }
    }

    private fun easeOutCubic(t: Float): Float {
        val inv = 1f - t.coerceIn(0f, 1f)
        return 1f - inv * inv * inv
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
        runCatching { lockRingEntity?.destroy() }
        runCatching { ringMesh?.close() }
        ringEntity = null
        secondaryRingEntity = null
        lockRingEntity = null
        ringMesh = null
        primaryMaterial = null
        secondaryMaterial = null
        lockMaterial = null
        initialized = false
    }
}
