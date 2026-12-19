package com.blankcanvas.spatial.core.fx

import com.blankcanvas.spatial.core.mesh.ScanGuideTracker
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.palette.SpatialPalette3D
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

/**
 * Refined 3D MR spatial scanning & frontier guidance effect:
 * 1. Ultra-thin laser filament rings sweeping smoothly across the room (`Ease-Out Cubic` + sine bell fade).
 * 2. **8 Floating 3D Spatial Unscanned-Region Beacons** placed 360° around the user:
 *    - Any direction NOT yet scanned displays a gently hovering luminous Amber-Cyan hollow ring
 *      inviting the user's gaze directly in 3D space;
 *    - The instant real white-model meshes materialize in that sector, the beacon flashes bright
 *      Emerald Green, expands cleanly into a confirmation halo, and dissolves away to reveal the
 *      pure BlankCanvas white-model artwork behind it!
 * 3. Emerald-cyan celebratory completion wave sweeping outward when the user locks the room.
 */
class SpatialScanWaveEffect {

    val rootEntity: Entity = Entity().apply { setName("SpatialScanWaveRoot") }

    private data class SectorBeacon(
        val index: Int,
        val angleRad: Float,
        val root: Entity,
        val ringEntity: ModelEntity,
        val coreEntity: ModelEntity,
        val ringMat: UnlitMaterial,
        val coreMat: UnlitMaterial,
        var wasCovered: Boolean = false,
        var confirmProgress: Float = -1f, // 0..1 while playing emerald completion burst
    )

    private var ringEntity: ModelEntity? = null
    private var secondaryRingEntity: ModelEntity? = null
    private var lockRingEntity: ModelEntity? = null
    private var ringMesh: MeshResource? = null
    private var beaconRingMesh: MeshResource? = null
    private var beaconCoreMesh: MeshResource? = null
    private var primaryMaterial: UnlitMaterial? = null
    private var secondaryMaterial: UnlitMaterial? = null
    private var lockMaterial: UnlitMaterial? = null

    private val beacons = ArrayList<SectorBeacon>(ScanGuideTracker.SECTOR_COUNT)

    private var initialized = false
    private var scanVisible = false
    private var walkVisible = false
    private val scanner = Entity()
    private var sweepPhase = 0f
    private var clockSec = 0f
    private var lockWaveProgress = -1f
    private var origin = Vec3f(0f, 0.12f, 0f)

    fun initialize() {
        if (initialized) return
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

        // MeshResource.createTorus lies flat in the horizontal XZ plane (normal = +Y) by default!
        // Keep radar sweep waves horizontal (Quat.identity) and only stand the 8 frontier beacons upright.
        val horizontalRotation = Quat.identity()
        val uprightRotation = Quat(Vector3(1f, 0f, 0f), (PI / 2.0).toFloat())
        ringEntity = createRingEntity("ScanWavePrimaryRing", mesh, mat1, horizontalRotation)
        secondaryRingEntity = createRingEntity("ScanWaveSecondaryRing", mesh, mat2, horizontalRotation)
        lockRingEntity = createRingEntity("ScanLockCompletionRing", mesh, matLock, horizontalRotation)

        // 8 floating 3D frontier beacons around the user (sector 0 = Front -Z, clockwise every 45°)
        val bRingMesh = MeshResource.createTorus(0.115f, 0.094f).also { beaconRingMesh = it }
        val bCoreMesh = MeshResource.createSphere(0.022f).also { beaconCoreMesh = it }
        beacons.clear()
        for (i in 0 until ScanGuideTracker.SECTOR_COUNT) {
            val angleRad = (i * PI / 4.0).toFloat()
            val bRingMat = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
                setBaseColor(Color4(1.0f, 0.78f, 0.18f, 0f))
                setApplyToneMapping(false)
                setDepthWrite(false)
                toGlobal()
            }
            val bCoreMat = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
                setBaseColor(Color4(0.0f, 0.88f, 1.0f, 0f))
                setApplyToneMapping(false)
                setDepthWrite(false)
                toGlobal()
            }
            val bRoot = Entity().apply {
                setName("ScanFrontierBeacon_$i")
                components.set(
                    TransformComponent().apply {
                        position = Vector3(0f, -10f, 0f)
                        // Face inward toward the user (torus normal is +Z)
                        setQuaternion(Quat(Vector3(0f, 1f, 0f), -angleRad))
                    },
                )
            }
            val bRing = ModelEntity(bRingMesh, bRingMat).apply {
                setName("ScanBeaconRing_$i")
                components.set(
                    TransformComponent().apply {
                        // Stand torus upright in XY plane so the hollow ring faces straight at the user
                        setQuaternion(uprightRotation)
                    },
                )
            }.also { bRoot.addChild(it) }
            val bCore = ModelEntity(bCoreMesh, bCoreMat).apply {
                setName("ScanBeaconCore_$i")
                components.set(TransformComponent())
            }.also { bRoot.addChild(it) }

            scanner.addChild(bRoot)
            beacons.add(SectorBeacon(i, angleRad, bRoot, bRing, bCore, bRingMat, bCoreMat))
        }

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
    }.also { scanner.addChild(it) }

    fun triggerPulse(userOrigin: Vec3f) {
        origin = Vec3f(userOrigin.x, 0.12f, userOrigin.z)
        sweepPhase = 0f
        for (b in beacons) {
            b.wasCovered = false
            b.confirmProgress = -1f
        }
    }

    /** Triggers a celebratory emerald-cyan completion wave sweeping out when space is locked. */
    fun triggerLockCompleteWave(userOrigin: Vec3f) {
        origin = Vec3f(userOrigin.x, 0.18f, userOrigin.z)
        lockWaveProgress = 0f
        hideEntity(ringEntity)
        hideEntity(secondaryRingEntity)
        for (b in beacons) {
            b.confirmProgress = -1f
            hideEntity(b.root)
        }
    }

    fun update(
        deltaTimeSec: Float,
        isScanning: Boolean,
        userOrigin: Vec3f? = null,
        sectorCoverage: List<Boolean> = emptyList(),
        walkMode: Boolean = false,
        walkTarget: Vec3f? = null,
        walkFloor: Vec3f? = null,
        walkSight: Vec3f? = null,
        walkAccepted: Boolean = false,
        walkAligned: Boolean = false,
    ) {
        if (!initialized || (!isScanning && !scanVisible && lockWaveProgress < 0f)) return
        val dt = deltaTimeSec.coerceIn(0.001f, 0.05f)
        clockSec += dt
        if (!scanVisible) {
            rootEntity.addChild(scanner)
            scanVisible = true
        }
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
                hideEntity(lockRingEntity)
            } else {
                val eased = easeOutCubic(lockWaveProgress)
                val alpha = sin(lockWaveProgress * PI).toFloat().coerceIn(0f, 1f) * 0.88f
                val radius = 0.35f + eased * 5.2f
                val y = 0.18f + eased * 1.85f
                lockMaterial?.setBaseColor(Color4(0.0f, 0.96f, 0.68f, alpha))
                lockRingEntity?.components?.get(TransformComponent::class.java)?.apply {
                    position = Vector3(origin.x, y, origin.z)
                    setScaleVector(Vector3(radius, 1f, radius))
                }
            }
        }

        if (!isScanning) {
            if (lockWaveProgress < 0f) {
                rootEntity.removeChild(scanner)
                scanVisible = false
            }
            return
        }

        sweepPhase = (sweepPhase + dt * 0.42f) % 1.0f
        updateScanRing(ringEntity, primaryMaterial, sweepPhase, if (walkTarget == null) .56f else .12f, r = 0.0f, g = 0.86f, b = 1.0f)
        updateScanRing(secondaryRingEntity, secondaryMaterial, (sweepPhase + 0.5f) % 1.0f, if (walkTarget == null) .36f else .07f, r = 0.10f, g = 0.94f, b = 0.78f)

        if (walkMode) {
            renderWalk(userOrigin, walkTarget, walkFloor, walkSight, walkAccepted, walkAligned)
            return
        }
        if (walkVisible) {
            for (b in beacons) {
                b.root.components[TransformComponent::class.java]?.setQuaternion(
                    Quat(Vector3(0f, 1f, 0f), -b.angleRad))
                b.wasCovered = sectorCoverage.getOrElse(b.index) { false }
                b.confirmProgress = -1f
            }
            walkVisible = false
        }
        // Update 8 floating 3D unscanned-region beacons
        val eyeY = (userOrigin?.y ?: 1.48f) - 0.18f
        for (b in beacons) {
            val covered = sectorCoverage.getOrElse(b.index) { false }
            if (covered && !b.wasCovered) {
                b.wasCovered = true
                b.confirmProgress = 0f
            } else if (!covered) {
                b.wasCovered = false
                b.confirmProgress = -1f
            }

            val bx = origin.x + sin(b.angleRad) * BEACON_RADIUS_M
            val bz = origin.z - cos(b.angleRad) * BEACON_RADIUS_M

            if (!covered) {
                // Unscanned sector: gentle breathing amber-cyan beacon inviting user's gaze
                val bob = sin(clockSec * 2.6f + b.index * 0.8f) * 0.06f
                val pulse = 0.5f + 0.5f * sin(clockSec * 3.4f + b.index * 0.9f)
                val ringScale = 0.92f + pulse * 0.18f
                b.ringMat.setBaseColor(Color4(1.0f, 0.78f, 0.15f, 0.45f + pulse * 0.42f))
                b.coreMat.setBaseColor(Color4(0.0f, 0.88f, 1.0f, 0.65f + pulse * 0.35f))
                b.root.components[TransformComponent::class.java]?.apply {
                    position = Vector3(bx, eyeY + bob, bz)
                    setScaleVector(Vector3(ringScale, ringScale, ringScale))
                }
            } else if (b.confirmProgress in 0f..0.999f) {
                // Newly scanned sector: crisp emerald confirmation halo expanding & dissolving away!
                b.confirmProgress = (b.confirmProgress + dt / 0.65f).coerceAtMost(1f)
                val eased = easeOutCubic(b.confirmProgress)
                val alpha = (1f - eased).coerceIn(0f, 1f) * 0.92f
                val scale = 1.0f + eased * 1.45f
                b.ringMat.setBaseColor(Color4(0.0f, 0.96f, 0.65f, alpha))
                b.coreMat.setBaseColor(Color4(0.0f, 0.96f, 0.65f, alpha * 0.7f))
                b.root.components[TransformComponent::class.java]?.apply {
                    position = Vector3(bx, eyeY, bz)
                    setScaleVector(Vector3(scale, scale, scale))
                }
            } else {
                hideEntity(b.root)
            }
        }
    }

    /** The WALK markers borrow the eight frontier models. They have neither
     * colliders nor interaction targets. Keep the centre of the sight clear. */
    private fun renderWalk(
        eye: Vec3f?, target: Vec3f?, floor: Vec3f?, sight: Vec3f?,
        accepted: Boolean, aligned: Boolean,
    ) {
        if (!walkVisible) {
            for (b in beacons) hideEntity(b.root)
            walkVisible = true
        }
        if (target == null || eye == null || target.distanceSquaredTo(eye) < .14f) {
            for (b in beacons) hideEntity(b.root)
            return
        }
        val pulse = .5f + .5f * sin(3.5f * clockSec)
        val face = eye - target
        val tint = when {
            accepted -> Color4(.12f, 1f, .54f, 1f)
            aligned -> Color4(1f, .88f, .33f, 1f)
            else -> Color4(1f, .65f, .075f, .98f)
        }
        place(beacons[0], target, SpatialPalette3D.lookRotationZ(face),
            face.length() * (if (accepted) .28f else .215f), tint)
        if (sight != null && !accepted && sight.distanceSquaredTo(eye) >= .25f) {
            // From the intended eye position the cyan and gold circles nest.
            // Translation gives natural parallax without a line across the view.
            place(beacons[1], sight, SpatialPalette3D.lookRotationZ(sight-target),
                (sight-eye).length() * .355f, Color4(.06f, .90f, 1f, if (aligned) .53f else .80f))
        } else hideEntity(beacons[1].root)
        if (floor == null || accepted) {
            for (i in 2..6) hideEntity(beacons[i].root)
            return
        }
        // Lift just off the measured floor. Two concentric rings and three
        // raised beads carry the intended facing even on a textured floor.
        val base = floor + Vec3f.UP * .034f
        val dir = Vec3f(target.x - floor.x, 0f, target.z - floor.z).normalized()
        val across = Vec3f(-dir.z, 0f, dir.x)
        val horizontal = SpatialPalette3D.lookRotationZ(Vec3f.UP, dir)
        place(beacons[2], base, horizontal, 1.48f, Color4(.01f,.85f,1f,.88f))
        place(beacons[3], base + Vec3f.UP * .002f, horizontal, .91f + pulse * .05f,
            Color4(.36f,1f,.94f,.46f + pulse * .2f))
        val tip = base + dir * .213f
        for (i in 4..6) {
            val point = if (i == 4) tip else tip - dir * .029f + across * (if (i == 5) -.032f else .032f)
            place(beacons[i], point, horizontal, if (i == 4) .67f else .51f,
                Color4(.54f,1f,.99f,.96f), dot = true)
        }
    }

    private fun place(b: SectorBeacon, p: Vec3f, rotation: Quat, size: Float,
                      tint: Color4, dot: Boolean = false) {
        b.root.components[TransformComponent::class.java]?.apply {
            position = Vector3(p.x,p.y,p.z)
            setQuaternion(rotation)
            setScaleVector(Vector3(size,size,size))
        }
        b.ringMat.setBaseColor(if (dot) clearTint else tint)
        b.coreMat.setBaseColor(if (dot) tint else clearTint)
    }

    private val clearTint = Color4(0f,0f,0f,0f)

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
        val alpha = sin(phase * PI).toFloat().coerceIn(0f, 1f) * peakAlpha
        material?.setBaseColor(Color4(r, g, b, alpha))
        target.components[TransformComponent::class.java]?.apply {
            position = Vector3(origin.x, y, origin.z)
            setScaleVector(Vector3(radius, 1f, radius))
        }
    }

    private fun easeOutCubic(t: Float): Float {
        val inv = 1f - t.coerceIn(0f, 1f)
        return 1f - inv * inv * inv
    }

    private fun hideEntity(entity: Entity?) {
        entity?.components?.get(TransformComponent::class.java)?.apply {
            position = Vector3(0f, -10f, 0f)
            setScaleVector(Vector3(0.001f, 0.001f, 0.001f))
        }
    }

    fun destroy() {
        runCatching { ringEntity?.destroy() }
        runCatching { secondaryRingEntity?.destroy() }
        runCatching { lockRingEntity?.destroy() }
        beacons.forEach { runCatching { it.root.destroy() } }
        beacons.clear()
        runCatching { ringMesh?.close() }
        runCatching { beaconRingMesh?.close() }
        runCatching { beaconCoreMesh?.close() }
        ringEntity = null
        secondaryRingEntity = null
        lockRingEntity = null
        ringMesh = null
        beaconRingMesh = null
        beaconCoreMesh = null
        primaryMaterial = null
        secondaryMaterial = null
        lockMaterial = null
        if (scanVisible) rootEntity.removeChild(scanner)
        scanVisible = false
        walkVisible = false
        lockWaveProgress = -1f
        initialized = false
    }

    companion object {
        private const val BEACON_RADIUS_M = 2.05f
    }
}
