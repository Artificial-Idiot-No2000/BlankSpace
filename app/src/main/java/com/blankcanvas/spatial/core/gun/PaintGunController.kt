package com.blankcanvas.spatial.core.gun

import com.blankcanvas.spatial.core.mesh.PaintColor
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
 * - Ceramic airbrush with a fixed jet and a sliding, graduated paint cartridge
 * - Pigment, nozzle band and rear lens follow the active brush or team colour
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

    private val ownedMaterials = ArrayList<UnlitMaterial>()
    private var paintGlowMat: UnlitMaterial? = null
    private var laserMat: UnlitMaterial? = null
    private var reticleRingMat: UnlitMaterial? = null

    private var laserBeamEntity: ModelEntity? = null
    private var nibEntity: ModelEntity? = null
    private var reticleRingEntity: ModelEntity? = null
    private var reticleDotEntity: ModelEntity? = null
    private var penRing: ModelEntity? = null
    private var dotMaterial: UnlitMaterial? = null
    private val penFeedback = PenFeedback()
    private var lastCue = PenCue.NONE

    private val ownedMeshes = ArrayList<MeshResource>()
    private var initialized = false
    private var targetVisible = true
    internal var tracked = true
        set(value) {
            if (!value) penFeedback.reset()
            field = value
        }
    private var visibilityScale = 1f
    private var hiddenLastFrame = false
    private var lastScale = Float.NaN
    private var lastRecoil = Float.NaN
    private var lastBeam = Float.NaN
    // The fixed nozzle and cartridge share the hand tool's visual length and visibility.
    // Only the cartridge receives spring displacement. Scale about the picking axis.
    private val barrelFrame = Entity().apply {
        setName("PaintGunFixedFrame")
        components.set(TransformComponent())
    }
    private var frameScale = 1f
    private var lastBarrelLength = Float.NaN
        set(value) {
            field = value
            val size = if (contactReach > 0f) .001f else value / .215f
            if (size == frameScale) return
            barrelFrame.components[TransformComponent::class.java]?.apply {
                setScaleVector(Vector3(size, size, size))
                position = if (contactReach > 0f) Vector3(0f, -10f, 0f)
                    else Vector3(0f, BARREL_HEIGHT * (1f - size), 0f)
                frameScale = size
            }
        }
    private var lastTool = HandTool.GUN
    private var lastHand = false
    private var handTool = HandTool.GUN
    private var directFinger = false
    internal val usingSurfaceFinger get() = tracked && directFinger && handTool == HandTool.FINGER
    internal fun inkSample(pose: HandBarrel, before: Int, after: Int, blocked: Boolean) =
        penFeedback.fingerSample(before,after,blocked,pose)
    internal val usingPen get() = tracked && handTool == HandTool.PEN
    internal val contactReach get() = handTool.reach
    internal val castLimit get() = if (tracked && contactReach > 0f) contactReach + NibContact.LIFT else 12f
    private var lastRadius = Float.NaN
    private var lastCursor: Vec3f? = null
    private var lastCursorNormal: Vec3f? = null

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

        fun finish(color: Color4, mode: BlendingMode = BlendingMode.OPAQUE) =
            UnlitMaterial.create(mode).also { ownedMaterials += it }.apply {
                setBaseColor(color)
                setApplyToneMapping(false)
            }

        val ceramic = finish(Color4.WHITE)
        val glass = finish(Color4.WHITE, BlendingMode.TRANSPARENT).apply {
            setDepthTest(true)
            setDepthWrite(false)
            setCullingMode(com.pico.spatial.core.ecs.resource.MaterialCullingMode.BACK)
        }
        val pigment = finish(toColor4(activeColor)).also { paintGlowMat = it }
        val holoMat = finish(Color4(0f, .95f, 1f, 1f)).also { dotMaterial = it }
        val beamMat = finish(Color4(activeColor.r, activeColor.g, activeColor.b, .65f),
            BlendingMode.TRANSPARENT).also { laserMat = it }
        val retMat = finish(toColor4(activeColor)).also { reticleRingMat = it }

        fun part(parent: Entity, name: String, data: AirbrushGeometry.Part, material: UnlitMaterial) {
            val mesh = data.upload(name).also { ownedMeshes += it }
            parent.addChild(ModelEntity(mesh, material).apply {
                setName(name)
                components.set(TransformComponent())
            })
        }
        part(barrelFrame, "GunBody", AirbrushGeometry.frame(), ceramic)
        part(barrelFrame, "GunNozzleRing", AirbrushGeometry.accents(), pigment)
        part(gunRecoilNode, "GunCartridgeCaps", AirbrushGeometry.fittings(), ceramic)
        part(gunRecoilNode, "GunPaintTank", AirbrushGeometry.pigment(), pigment)
        part(gunRecoilNode, "GunCartridgeGlass", AirbrushGeometry.glass(), glass)

        val rotX90 = Quat(Vector3(1f, 0f, 0f), (PI / 2.0).toFloat())
        val laserMesh = MeshResource.createCylinder(1.0f, 0.0020f).also { ownedMeshes += it }
        laserBeamEntity = ModelEntity(laserMesh, beamMat).apply {
            setName("GunAimLaserBeam")
            components.set(
                TransformComponent().apply {
                    position = Vector3(0f, 0.012f, -0.715f)
                    setQuaternion(rotX90)
                    setScaleVector(Vector3(1f, 1.0f, 1f))
                },
            )
        }.also { gunRoot.addChild(it) }

        // Surface target stays independent of the mechanical recoil.
        val reticleRingMesh = MeshResource.createTorus(1.0f, 0.88f).also { ownedMeshes += it }
        reticleRingEntity = ModelEntity(reticleRingMesh, retMat).apply {
            setName("SurfaceReticleRing")
            components.set(TransformComponent())
        }.also { reticleRoot.addChild(it) }

        // Reuse the reticle mesh and centre material. The torus starts in XZ, and
        // reticleRoot points local +Z out of the surface. Keep the cue above the brush preview.
        penRing = ModelEntity(reticleRingMesh, holoMat).apply {
            setName("PenContactRing")
            components.set(TransformComponent().apply {
                setQuaternion(rotX90)
                position = Vector3(0f, 0f, .003f)
            })
        }

        val reticleDotMesh = MeshResource.createSphere(0.010f).also { ownedMeshes += it }
        reticleDotEntity = ModelEntity(reticleDotMesh, holoMat).apply {
            setName("SurfaceReticleDot")
            components.set(TransformComponent())
        }.also { reticleRoot.addChild(it) }

        gunRoot.addChild(barrelFrame)
        gunRoot.addChild(gunRecoilNode)
        rootEntity.addChild(gunRoot)
        rootEntity.addChild(reticleRoot)
        initialized = true
    }

    fun setActiveColor(color: PaintColor, isEraser: Boolean = false) {
        val next = if (isEraser) PaintColor.fromArgb(0xFF94A3B8.toInt()) else color
        if (next == activeColor) return
        activeColor = next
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
        directFinger = false
        handTool = HandTool.GUN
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

    /** Use the tracked joint axis before the decorative barrel, including near boards. */
    internal fun updateHandPose(pose: HandBarrel, rotation: Quat, left: Boolean, surfaceFinger: Boolean = false) {
        val source = if (left) GunHoldSource.HAND_LEFT else GunHoldSource.HAND_RIGHT
        val finger = surfaceFinger && pose.tool == HandTool.FINGER
        if (source != holdSource || handTool != pose.tool || directFinger != finger) penFeedback.reset()
        directFinger = finger
        holdSource = source
        handTool = pose.tool
        gunPosition = pose.position
        gunRotation = rotation
        muzzleOrigin = pose.origin
        aimDirection = pose.direction
    }

    private fun showNib() {
        val mat = paintGlowMat ?: return
        val nib = nibEntity ?: ModelEntity(
            MeshResource.createSphere(.004f).also { ownedMeshes += it }, mat
        ).apply {
            setName("HandBrushTip")
            components.set(TransformComponent())
            gunRoot.addChild(this)
            nibEntity = this
        }
        nib.components[TransformComponent::class.java]?.apply {
            position = Vector3(0f, BARREL_HEIGHT, -contactReach)
            val size = if (handTool == HandTool.PEN) PenFeedback.TIP_RADIUS / .004f else 1f
            setScaleVector(Vector3(size, size, size))
        }
    }

    private fun showPenCue(cue: PenCue) {
        if (cue == lastCue) return
        val ring = penRing ?: return
        // A perpendicular brush ring would pass through the contact symbol.
        if (cue == PenCue.NONE || lastCue == PenCue.NONE) {
            reticleRingEntity?.components?.get(TransformComponent::class.java)?.setQuaternion(
                if (cue == PenCue.NONE) Quat.identity() else Quat(Vector3(1f, 0f, 0f), (PI / 2).toFloat())
            )
        }
        if (cue == PenCue.NONE) reticleRoot.removeChild(ring)
        else {
            val r = cue.radius
            ring.components[TransformComponent::class.java]?.setScaleVector(Vector3(r, r, r))
            if (lastCue == PenCue.NONE) reticleRoot.addChild(ring)
        }
        dotMaterial?.setBaseColor(when (cue) {
            PenCue.NONE -> Color4(0f, .95f, 1f, 1f)
            PenCue.APPROACH -> Color4(1f, .52f, .035f, 1f)
            PenCue.CONTACT -> Color4(.02f, .96f, .40f, 1f)
            PenCue.LIFT -> Color4(1f, .10f, .055f, 1f)
        })
        lastCue = cue
        lastRadius = Float.NaN // The centre changes even when the brush radius stays constant.
    }

    /**
     * Advances recoil spring and updates the laser beam length + 3D surface target reticle.
     */
    fun updateVisuals(
        deltaTimeSec: Float,
        hitPoint: Vec3f?,
        hitNormal: Vec3f?,
        brushRadiusMeters: Float,
        panelOpen: Boolean = false,
        penSurface: Boolean = false,
        penHeld: Boolean = false,
        surfacePen: Boolean = false,
    ) {
        if (!initialized) return
        val dt = deltaTimeSec.coerceIn(0.001f, 0.05f)
        recoilAmount = max(0f, recoilAmount - dt * 7.5f)
        val desiredScale = if (targetVisible && tracked) 1f else 0.001f
        visibilityScale += (desiredScale - visibilityScale) * (dt * 11f).coerceAtMost(1f)
        if (kotlin.math.abs(desiredScale - visibilityScale) < .0001f) visibilityScale = desiredScale
        // Loss of tracking must remove the laser immediately. Scaling a tracked gun
        // would displace its muzzle from the world-space ray used for drawing.
        val hand = holdSource == GunHoldSource.HAND_LEFT || holdSource == GunHoldSource.HAND_RIGHT
        if (!tracked || hand) visibilityScale = desiredScale
        // Panels own the system pointer. Hide both the barrel and its separate world reticle
        // immediately, keeping tracking and the requested scan/preview visibility intact.
        val hideGun = panelOpen || !tracked || !targetVisible && visibilityScale < 0.02f
        if (hideGun && hiddenLastFrame) return
        hiddenLastFrame = hideGun

        gunRoot.components[TransformComponent::class.java]?.apply {
            if (hideGun) {
                position = Vector3(0f, -10f, 0f)
                setScaleVector(Vector3(0.001f, 0.001f, 0.001f))
                lastScale = Float.NaN
            } else {
                position = Vector3(gunPosition.x, gunPosition.y, gunPosition.z)
                setQuaternion(gunRotation)
                if (lastScale != visibilityScale) {
                    setScaleVector(Vector3(visibilityScale, visibilityScale, visibilityScale))
                    lastScale = visibilityScale
                }
            }
        }

        val distance = if (hitPoint == null) Float.NaN else sqrt(hitPoint.distanceSquaredTo(muzzleOrigin))
        val cue = penFeedback.update((usingPen || usingSurfaceFinger) && !hideGun && penSurface,
            penHeld, distance, castLimit, dt, finger = usingSurfaceFinger, surfacePen = surfacePen && usingPen)
        showPenCue(cue)
        val direct = contactReach > 0f
        // Shorten a hand-held model as it approaches a wall. The picking axis stays fixed.
        val barrel = when {
            direct -> FINGER_DEPTH
            hand && hitPoint != null -> (distance - .014f).coerceIn(.035f, .215f)
            else -> .215f
        }
        val changed = lastTool != handTool || lastHand != hand || lastBarrelLength != barrel
        if (lastTool != handTool) {
            if (direct) showNib()
            else nibEntity?.components?.get(TransformComponent::class.java)?.position = Vector3(0f, -10f, 0f)
        }
        if (changed || recoilAmount != lastRecoil) {
            lastRecoil = recoilAmount
            lastBarrelLength = barrel
            lastHand = hand
            lastTool = handTool
            gunRecoilNode.components[TransformComponent::class.java]?.apply {
                val size = if (direct) .001f else barrel / .215f
                if (changed) setScaleVector(Vector3(size, size, size))
                position = if (direct) Vector3(0f, -10f, 0f)
                    else Vector3(0f, BARREL_HEIGHT * (1f - size), recoilAmount * .024f * size)
                setQuaternion(Quat(Vector3(1f, 0f, 0f), if (hand) 0f else recoilAmount * .09f))
            }
        }

        val beamDist = when {
            direct -> (contactReach - FINGER_DEPTH).coerceAtLeast(.001f)
            hitPoint == null -> 4.5f
            hand -> (distance - barrel).coerceIn(.001f, 7f)
            else -> distance.coerceIn(.15f, 7f)
        }

        if (changed || beamDist != lastBeam) {
            lastBeam = beamDist
            laserBeamEntity?.components?.get(TransformComponent::class.java)?.apply {
                val thickness = if (handTool == HandTool.PEN) 1.8f else 1f
                position = Vector3(0f, BARREL_HEIGHT, -barrel - beamDist * .5f)
                setScaleVector(Vector3(thickness, beamDist, thickness))
            }
        }

        val reticleT = reticleRoot.components[TransformComponent::class.java]
        if (!hideGun && hitPoint != null && reticleT != null) {
            val rawNorm = (hitNormal ?: (aimDirection * -1f)).normalized()
            val normal = if (rawNorm.dot(muzzleOrigin - hitPoint) < 0f) rawNorm * -1f else rawNorm
            if (lastCursor != hitPoint || lastCursorNormal != normal) {
                val offsetPos = hitPoint + normal * 0.008f
                reticleT.position = Vector3(offsetPos.x, offsetPos.y, offsetPos.z)
                if (lastCursorNormal != normal) reticleT.setQuaternion(quatFromZToNormal(normal))
                lastCursor = hitPoint
                lastCursorNormal = normal
            }

            val ringRadius = brushRadiusMeters.coerceIn(0.005f, 0.24f)
            if (ringRadius == lastRadius) return
            lastRadius = ringRadius
            reticleRingEntity?.components?.get(TransformComponent::class.java)?.apply {
                setScaleVector(Vector3(ringRadius, ringRadius, ringRadius))
            }
            val dotScale = (ringRadius * 0.16f / 0.010f).coerceIn(0.18f, 1.0f)
            reticleDotEntity?.components?.get(TransformComponent::class.java)?.apply {
                setScaleVector(if (cue == PenCue.NONE) Vector3(dotScale, dotScale, dotScale)
                    else Vector3(cue.dotX, cue.dotY, cue.dotY))
            }
        } else if (reticleT != null && (lastCursor != null || lastCursorNormal == null)) {
            reticleT.position = Vector3(0f, -10f, 0f)
            lastCursor = null
            lastCursorNormal = Vec3f.ZERO
        }
    }

    fun destroy() {
        if (lastCue == PenCue.NONE) runCatching { penRing?.destroy() }
        penRing = null
        dotMaterial = null
        runCatching { rootEntity.destroy() }
        ownedMeshes.forEach { runCatching { it.close() } }
        ownedMeshes.clear()
        ownedMaterials.forEach { runCatching { it.close() } }
        ownedMaterials.clear()
        paintGlowMat = null
        laserMat = null
        reticleRingMat = null
        laserBeamEntity = null
        nibEntity = null
        reticleRingEntity = null
        reticleDotEntity = null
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
