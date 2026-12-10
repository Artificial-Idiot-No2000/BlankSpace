package com.blankcanvas.spatial.core.gun

import com.blankcanvas.spatial.core.mesh.PaintColor
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicallyBasedMaterial
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.max
import kotlin.math.sqrt

enum class GunHoldSource(val labelZh: String) {
    CONTROLLER_RIGHT("右手手柄持枪"),
    CONTROLLER_LEFT("左手手柄持枪"),
    HAND_RIGHT("右手手势持枪"),
    HAND_LEFT("左手手势持枪"),
    HMD_ASSIST("视角持枪瞄准"),
}

/**
 * 3D handheld Paint Blaster held in the player's hand / controller (or right-hand HMD assist in
 * emulator when no controller/hand is tracked), featuring:
 * - Matte obsidian blaster body, ergonomic grip, front nozzle barrel
 * - Glowing top paint tank & nozzle ring tinted dynamically with the active paint/team color
 * - Integrated holographic gun sight (ring + dot) mounted on the barrel rail
 * - Live aiming laser beam + 3D surface-aligned target reticle scaled to the current brush radius
 * - Smooth recoil spring animation on every spray pulse
 */
class PaintGunController {

    val rootEntity: Entity = Entity().apply { setName("PaintGunSystemRoot") }

    private val gunRoot: Entity = Entity().apply {
        setName("PaintGunRoot")
        components.set(TransformComponent())
    }
    private val gunRecoilNode: Entity = Entity().apply {
        setName("PaintGunRecoilNode")
        components.set(TransformComponent())
    }
    private val reticleRoot: Entity = Entity().apply {
        setName("PaintGunSurfaceReticle")
        components.set(TransformComponent())
    }

    private var bodyMat: PhysicallyBasedMaterial? = null
    private var trimMat: PhysicallyBasedMaterial? = null
    private var paintGlowMat: UnlitMaterial? = null
    private var sightMat: UnlitMaterial? = null
    private var laserMat: UnlitMaterial? = null
    private var reticleRingMat: UnlitMaterial? = null

    private var laserBeamEntity: ModelEntity? = null
    private var reticleRingEntity: ModelEntity? = null
    private var reticleDotEntity: ModelEntity? = null

    private val ownedMeshes = ArrayList<MeshResource>()
    private var initialized = false
    private var targetVisible = true
    private var visibilityScale = 1f

    @Volatile
    var holdSource: GunHoldSource = GunHoldSource.HMD_ASSIST
        private set

    @Volatile
    var muzzleOrigin: Vec3f = Vec3f(0.20f, 1.32f, -0.35f)
        private set

    @Volatile
    var aimDirection: Vec3f = Vec3f(0f, -0.10f, -1f).normalized()
        private set

    private var gunPosition: Vec3f = Vec3f(0.22f, 1.28f, -0.25f)
    private var gunRotation: Quat = Quat.identity()
    private var recoilAmount: Float = 0f
    private var activeColor: PaintColor = PaintColor.fromArgb(0xFF00D2FF.toInt())

    fun initialize() {
        if (initialized) return

        val obsidianMat = PhysicallyBasedMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(Color4(0.11f, 0.14f, 0.20f, 1.0f))
            setRoughness(0.32f)
            setMetallic(0.45f)
        }.also { bodyMat = it }

        val gunmetalMat = PhysicallyBasedMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(Color4(0.24f, 0.28f, 0.36f, 1.0f))
            setRoughness(0.25f)
            setMetallic(0.70f)
        }.also { trimMat = it }

        val glowMat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(toColor4(activeColor))
            setApplyToneMapping(false)
        }.also { paintGlowMat = it }

        val holoMat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(Color4(0.0f, 0.95f, 1.0f, 1.0f))
            setApplyToneMapping(false)
        }.also { sightMat = it }

        val beamMat = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
            setBaseColor(Color4(activeColor.r, activeColor.g, activeColor.b, 0.62f))
            setApplyToneMapping(false)
        }.also { laserMat = it }

        val retMat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(toColor4(activeColor))
            setApplyToneMapping(false)
        }.also { reticleRingMat = it }

        val rotX90 = Quat(Vector3(1f, 0f, 0f), (PI / 2.0).toFloat())
        val gripTilt = Quat(Vector3(1f, 0f, 0f), 0.28f)

        // 1. Gun receiver body
        val bodyMesh = MeshResource.createBox(Vector3(0.048f, 0.054f, 0.19f), 0.008f).also { ownedMeshes += it }
        gunRecoilNode.addChild(
            ModelEntity(bodyMesh, obsidianMat).apply {
                setName("GunBody")
                components.set(TransformComponent().apply { position = Vector3(0f, 0.01f, -0.02f) })
            },
        )

        // 2. Ergonomic grip
        val gripMesh = MeshResource.createBox(Vector3(0.036f, 0.105f, 0.044f), 0.006f).also { ownedMeshes += it }
        gunRecoilNode.addChild(
            ModelEntity(gripMesh, obsidianMat).apply {
                setName("GunGrip")
                components.set(
                    TransformComponent().apply {
                        position = Vector3(0f, -0.055f, 0.045f)
                        setQuaternion(gripTilt)
                    },
                )
            },
        )

        // 3. Front barrel extending along -Z (createCylinder takes height, radius)
        val barrelMesh = MeshResource.createCylinder(0.11f, 0.015f).also { ownedMeshes += it }
        gunRecoilNode.addChild(
            ModelEntity(barrelMesh, gunmetalMat).apply {
                setName("GunBarrel")
                components.set(
                    TransformComponent().apply {
                        position = Vector3(0f, 0.012f, -0.155f)
                        setQuaternion(rotX90)
                    },
                )
            },
        )

        // 4. Glowing paint canister tank on top of receiver (height=0.088m, radius=0.028m)
        val tankMesh = MeshResource.createCylinder(0.088f, 0.028f).also { ownedMeshes += it }
        gunRecoilNode.addChild(
            ModelEntity(tankMesh, glowMat).apply {
                setName("GunPaintTank")
                components.set(
                    TransformComponent().apply {
                        position = Vector3(0f, 0.056f, 0.015f)
                        setQuaternion(rotX90)
                    },
                )
            },
        )

        // 5. Glowing muzzle ring (createTorus takes outerRingRadius, innerHoleRadius)
        val nozzleRingMesh = MeshResource.createTorus(0.020f, 0.015f).also { ownedMeshes += it }
        gunRecoilNode.addChild(
            ModelEntity(nozzleRingMesh, glowMat).apply {
                setName("GunNozzleRing")
                components.set(
                    TransformComponent().apply {
                        position = Vector3(0f, 0.012f, -0.21f)
                    },
                )
            },
        )

        // 6. Integrated holographic gun sight (ring + glowing center dot mounted on front rail)
        val sightMountMesh = MeshResource.createBox(Vector3(0.022f, 0.018f, 0.022f), 0.003f).also { ownedMeshes += it }
        gunRecoilNode.addChild(
            ModelEntity(sightMountMesh, gunmetalMat).apply {
                setName("GunSightMount")
                components.set(TransformComponent().apply { position = Vector3(0f, 0.042f, -0.095f) })
            },
        )

        val holoRingMesh = MeshResource.createTorus(0.024f, 0.020f).also { ownedMeshes += it }
        gunRecoilNode.addChild(
            ModelEntity(holoRingMesh, holoMat).apply {
                setName("GunHoloSightRing")
                components.set(TransformComponent().apply { position = Vector3(0f, 0.068f, -0.095f) })
            },
        )

        val holoDotMesh = MeshResource.createSphere(0.0038f).also { ownedMeshes += it }
        gunRecoilNode.addChild(
            ModelEntity(holoDotMesh, glowMat).apply {
                setName("GunHoloSightDot")
                components.set(TransformComponent().apply { position = Vector3(0f, 0.068f, -0.095f) })
            },
        )

        // 7. Aiming laser beam (unit height=1.0m, slender radius=2mm cylinder, scaled along Y to hit distance)
        val laserMesh = MeshResource.createCylinder(1.0f, 0.0020f).also { ownedMeshes += it }
        laserBeamEntity = ModelEntity(laserMesh, beamMat).apply {
            setName("GunAimLaserBeam")
            components.set(
                TransformComponent().apply {
                    position = Vector3(0f, 0.012f, -0.71f)
                    setQuaternion(rotX90)
                    setScaleVector(Vector3(1f, 1.0f, 1f))
                },
            )
        }.also { gunRecoilNode.addChild(it) }

        // 8. 3D Surface Target Reticle (hollow ring: outer=1.0, innerHole=0.88 + center impact dot)
        val reticleRingMesh = MeshResource.createTorus(1.0f, 0.88f).also { ownedMeshes += it }
        reticleRingEntity = ModelEntity(reticleRingMesh, retMat).apply {
            setName("SurfaceReticleRing")
            components.set(TransformComponent())
        }.also { reticleRoot.addChild(it) }

        val reticleDotMesh = MeshResource.createSphere(0.010f).also { ownedMeshes += it }
        reticleDotEntity = ModelEntity(reticleDotMesh, holoMat).apply {
            setName("SurfaceReticleDot")
            components.set(TransformComponent())
        }.also { reticleRoot.addChild(it) }

        gunRoot.addChild(gunRecoilNode)
        rootEntity.addChild(gunRoot)
        rootEntity.addChild(reticleRoot)
        initialized = true
    }

    fun setActiveColor(color: PaintColor, isEraser: Boolean = false) {
        activeColor = if (isEraser) PaintColor.fromArgb(0xFF94A3B8.toInt()) else color
        val c4 = toColor4(activeColor)
        paintGlowMat?.setBaseColor(c4)
        reticleRingMat?.setBaseColor(c4)
        laserMat?.setBaseColor(Color4(activeColor.r, activeColor.g, activeColor.b, 0.65f))
    }

    private fun toColor4(c: PaintColor): Color4 = Color4(c.r, c.g, c.b, 1.0f)

    fun triggerRecoil() {
        recoilAmount = 1.0f
    }

    /** Smoothly tucks the 3D paint gun away during room scanning and reveals it when locked. */
    fun setVisible(visible: Boolean) {
        targetVisible = visible
    }

    /**
     * Updates the gun's world pose from controller tracking, hand tracking, or HMD right-hand assist.
     * Applies anti-face-clip ergonomics when an emulator virtual controller reports a pose too close
     * to the HMD camera so the rear of the gun never blocks the user's view.
     */
    fun updatePose(
        position: Vec3f,
        rotation: Quat,
        source: GunHoldSource,
        eyeOrigin: Vec3f? = null,
    ) {
        holdSource = source
        val fwdVec = rotation.rotateVector(Vector3(0f, 0f, -1f))
        val aim = Vec3f(fwdVec.x, fwdVec.y, fwdVec.z).normalized()

        var visualPos = position
        if (eyeOrigin != null &&
            (source == GunHoldSource.CONTROLLER_RIGHT || source == GunHoldSource.CONTROLLER_LEFT)
        ) {
            val eyeDist = (position - eyeOrigin).length()
            if (eyeDist < 0.34f) {
                // Virtual emulator controller is hovering near the camera lens -> shift down & forward cleanly
                val rightVec = rotation.rotateVector(Vector3(1f, 0f, 0f))
                val upVec = rotation.rotateVector(Vector3(0f, 1f, 0f))
                val sideSign = if (source == GunHoldSource.CONTROLLER_LEFT) -1f else 1f
                visualPos = Vec3f(
                    eyeOrigin.x + rightVec.x * (0.22f * sideSign) - upVec.x * 0.20f + aim.x * 0.38f,
                    eyeOrigin.y + rightVec.y * (0.22f * sideSign) - upVec.y * 0.20f + aim.y * 0.38f,
                    eyeOrigin.z + rightVec.z * (0.22f * sideSign) - upVec.z * 0.20f + aim.z * 0.38f,
                )
            }
        }

        gunPosition = visualPos
        gunRotation = rotation

        val muzzleLocal = rotation.rotateVector(Vector3(0f, 0.012f, -0.215f))
        muzzleOrigin = Vec3f(
            visualPos.x + muzzleLocal.x,
            visualPos.y + muzzleLocal.y,
            visualPos.z + muzzleLocal.z,
        )
        aimDirection = aim
    }

    /**
     * Advances recoil spring and updates the laser beam length + 3D surface target reticle.
     */
    fun updateVisuals(
        deltaTimeSec: Float,
        hitPoint: Vec3f?,
        hitNormal: Vec3f?,
        brushRadiusMeters: Float,
    ) {
        if (!initialized) return
        val dt = deltaTimeSec.coerceIn(0.001f, 0.05f)
        recoilAmount = max(0f, recoilAmount - dt * 7.5f)
        val desiredScale = if (targetVisible) 1f else 0.001f
        visibilityScale += (desiredScale - visibilityScale) * (dt * 11f).coerceAtMost(1f)
        val hideGun = !targetVisible && visibilityScale < 0.02f

        gunRoot.components[TransformComponent::class.java]?.apply {
            if (hideGun) {
                position = Vector3(0f, -10f, 0f)
                setScaleVector(Vector3(0.001f, 0.001f, 0.001f))
            } else {
                position = Vector3(gunPosition.x, gunPosition.y, gunPosition.z)
                setQuaternion(gunRotation)
                setScaleVector(Vector3(visibilityScale, visibilityScale, visibilityScale))
            }
        }

        // Subtle kickback + upward muzzle kick when spraying
        val kickZ = recoilAmount * 0.024f
        val kickPitch = recoilAmount * 0.09f
        gunRecoilNode.components[TransformComponent::class.java]?.apply {
            position = Vector3(0f, 0f, kickZ)
            setQuaternion(Quat(Vector3(1f, 0f, 0f), kickPitch))
        }

        val beamDist = if (hitPoint != null) {
            (hitPoint - muzzleOrigin).length().coerceIn(0.15f, 7.0f)
        } else {
            4.5f
        }

        laserBeamEntity?.components?.get(TransformComponent::class.java)?.apply {
            position = Vector3(0f, 0.012f, -0.21f - beamDist * 0.5f)
            setScaleVector(Vector3(1f, beamDist, 1f))
        }

        val reticleT = reticleRoot.components[TransformComponent::class.java]
        if (!hideGun && hitPoint != null && reticleT != null) {
            val rawNorm = (hitNormal ?: (aimDirection * -1f)).normalized()
            val normal = if (rawNorm.dot(muzzleOrigin - hitPoint) < 0f) rawNorm * -1f else rawNorm
            val offsetPos = hitPoint + normal * 0.008f
            reticleT.position = Vector3(offsetPos.x, offsetPos.y, offsetPos.z)
            reticleT.setQuaternion(quatFromZToNormal(normal))

            val ringRadius = brushRadiusMeters.coerceIn(0.005f, 0.24f)
            reticleRingEntity?.components?.get(TransformComponent::class.java)?.apply {
                setScaleVector(Vector3(ringRadius, ringRadius, ringRadius))
            }
            val dotScale = (ringRadius * 0.16f / 0.010f).coerceIn(0.18f, 1.0f)
            reticleDotEntity?.components?.get(TransformComponent::class.java)?.apply {
                setScaleVector(Vector3(dotScale, dotScale, dotScale))
            }
        } else if (reticleT != null) {
            reticleT.position = Vector3(0f, -10f, 0f)
        }
    }

    fun destroy() {
        runCatching { rootEntity.destroy() }
        ownedMeshes.forEach { runCatching { it.close() } }
        ownedMeshes.clear()
        initialized = false
    }

    companion object {
        /** Computes a quaternion rotating local +Z `(0, 0, 1)` onto [targetNormal]. */
        fun quatFromZToNormal(targetNormal: Vec3f): Quat {
            val n = targetNormal.normalized()
            val dot = n.z.coerceIn(-1f, 1f)
            if (dot > 0.9995f) return Quat.identity()
            if (dot < -0.9995f) return Quat(Vector3(0f, 1f, 0f), PI.toFloat())
            // cross((0,0,1), n) = (-n.y, n.x, 0)
            val ax = -n.y
            val ay = n.x
            val len = sqrt(ax * ax + ay * ay)
            if (len < 1e-5f) return Quat.identity()
            val angle = acos(dot)
            return Quat(Vector3(ax / len, ay / len, 0f), angle)
        }
    }
}
