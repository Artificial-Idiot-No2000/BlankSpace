package com.blankcanvas.spatial.core.palette

import com.blankcanvas.spatial.core.mesh.PaintColor
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.paint.BlankCanvasPalette
import com.blankcanvas.spatial.core.paint.PaletteColor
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
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Result of selecting an interactive 3D node on [SpatialPalette3D]. */
sealed class Palette3DSelection {
    data class PickColor(val swatch: PaletteColor, val worldPos: Vec3f) : Palette3DSelection()
    data class ToggleEraser(val worldPos: Vec3f) : Palette3DSelection()
    data class CycleTheme(val themeNameZh: String, val worldPos: Vec3f) : Palette3DSelection()
    data class SetToneLevel(val toneLabelZh: String, val worldPos: Vec3f) : Palette3DSelection()
    data class DismissPalette(val worldPos: Vec3f) : Palette3DSelection()
}

/**
 * Pure-3D Volumetric Orbital Spatial Palette floating directly in the VR room (zero 2D window box!).
 *
 * Layout (curved concave 3D sculpture ~0.32m wide floating ergonomically in front-left of the user):
 * - **Center Hero Orb + Rotating Halo Ring**: live preview of the currently active pigment
 * - **Outer 3D Orbital Ring (12 floating pigment spheres)**: 6 active mood-theme pigments on the
 *   upper arc + 6 full-spectrum HSV pigments on the lower-side arc, curving subtly toward the user
 * - **3 Tone Modifier Orbs** (Deep / Vivid / Pastel) shifting the orbital spectrum continuously
 * - **3D Theme Prism** (cycles the 6 curated studio mood themes live!)
 * - **3D Bleach Eraser Cube** + **Close Orb**
 *
 * Uses pure analytical ray-sphere intersection (< 5µs, zero physics broadphase overhead) so hovering
 * lifts & enlarges the targeted 3D orb smoothly and clicking picks it without ever spraying behind!
 */
class SpatialPalette3D {

    val rootEntity: Entity = Entity().apply {
        setName("SpatialPalette3DRoot")
        components.set(TransformComponent())
    }

    private enum class NodeKind {
        COLOR_ORB,
        TONE_DEEP,
        TONE_VIVID,
        TONE_PASTEL,
        THEME_PRISM,
        ERASER_CUBE,
        CLOSE_ORB,
    }

    private data class OrbitalNode(
        val id: String,
        val kind: NodeKind,
        val localRestPos: Vec3f,
        val hitRadius: Float,
        val entity: ModelEntity,
        val material: UnlitMaterial,
        var swatch: PaletteColor? = null,
        var hoverAnim: Float = 0f,
    )

    private val nodes = ArrayList<OrbitalNode>()
    private val ownedMeshes = ArrayList<MeshResource>()

    private var paletteAnchor: Entity? = null
    private var centerOrbEntity: ModelEntity? = null
    private var centerOrbMat: UnlitMaterial? = null
    private var haloRingEntity: ModelEntity? = null
    private var haloRingMat: UnlitMaterial? = null
    private var outerTrackEntity: ModelEntity? = null

    private var initialized = false
    private var visible = false
    private var attached = false

    private var anchorWorldPos = Vec3f(-0.22f, 1.35f, -0.58f)
    private var anchorWorldRot = Quat.identity()
    private var animPhase = 0f
    private var themeIndex = 0
    // 0 = Deep, 1 = Vivid (default), 2 = Pastel
    private var toneMode = 1
    private var activeColor = BlankCanvasPalette.swatches.first()

    @Volatile
    var hoveredNodeId: String? = null
        private set

    val isVisible: Boolean
        get() = visible

    fun initialize() {
        if (initialized) return

        val anchor = Entity().apply {
            setName("SpatialPalette3DAnchor")
            components.set(TransformComponent())
        }.also { paletteAnchor = it }

        val heroOrbMesh = MeshResource.createSphere(0.042f).also { ownedMeshes += it }
        val pigmentOrbMesh = MeshResource.createSphere(0.023f).also { ownedMeshes += it }
        val miniOrbMesh = MeshResource.createSphere(0.017f).also { ownedMeshes += it }
        val haloMesh = MeshResource.createTorus(0.056f, 0.050f).also { ownedMeshes += it }
        val trackMesh = MeshResource.createTorus(0.142f, 0.139f).also { ownedMeshes += it }
        val cubeMesh = MeshResource.createBox(Vector3(0.034f, 0.034f, 0.034f), 0.006f).also { ownedMeshes += it }
        val prismMesh = MeshResource.createBox(Vector3(0.032f, 0.032f, 0.032f), 0.004f).also { ownedMeshes += it }

        // 1. Center Hero Active Pigment Sphere + Sleek Rotating Halo Ring + Thin Orbital Track
        val heroMat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(argbToColor4(activeColor.argb))
            setApplyToneMapping(false)
        }.also { centerOrbMat = it }

        val haloMat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(Color4(0.92f, 0.96f, 1.0f, 1.0f))
            setApplyToneMapping(false)
        }.also { haloRingMat = it }

        val trackMat = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
            setBaseColor(Color4(0.55f, 0.78f, 0.96f, 0.32f))
            setApplyToneMapping(false)
        }

        val heroEntity = ModelEntity(heroOrbMesh, heroMat).apply {
            setName("Palette3D_HeroOrb")
            components.set(TransformComponent())
        }.also { centerOrbEntity = it }

        val haloEntity = ModelEntity(haloMesh, haloMat).apply {
            setName("Palette3D_HeroHalo")
            components.set(TransformComponent())
        }.also { haloRingEntity = it }

        val rotX90 = Quat(Vector3(1f, 0f, 0f), (PI / 2.0).toFloat())
        val trackEntity = ModelEntity(trackMesh, trackMat).apply {
            setName("Palette3D_OrbitalTrack")
            components.set(
                TransformComponent().apply {
                    position = Vector3(0f, 0f, -0.006f)
                    setQuaternion(rotX90)
                },
            )
        }.also { outerTrackEntity = it }

        anchor.addChild(heroEntity)
        anchor.addChild(haloEntity)
        anchor.addChild(trackEntity)

        // 2. 12 Floating Orbital Pigment Spheres arranged in a concave 3D ring curving toward the user
        val ringRadius = 0.142f
        for (i in 0 until ORBIT_COLOR_COUNT) {
            val angleDeg = 90f - i * (360f / ORBIT_COLOR_COUNT)
            val rad = Math.toRadians(angleDeg.toDouble())
            val lx = (cos(rad) * ringRadius).toFloat()
            val ly = (sin(rad) * ringRadius).toFloat()
            // Concave 3D curvature: side spheres curve subtly closer (+Z) to embrace the player's view
            val lz = (abs(lx) / ringRadius) * 0.026f
            val mat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
                setBaseColor(Color4.WHITE)
                setApplyToneMapping(false)
            }
            val entity = ModelEntity(pigmentOrbMesh, mat).apply {
                setName("Palette3D_Orb_$i")
                components.set(
                    TransformComponent().apply {
                        position = Vector3(lx, ly, lz)
                    },
                )
            }
            anchor.addChild(entity)
            nodes.add(
                OrbitalNode(
                    id = "orb_$i",
                    kind = NodeKind.COLOR_ORB,
                    localRestPos = Vec3f(lx, ly, lz),
                    hitRadius = 0.032f,
                    entity = entity,
                    material = mat,
                ),
            )
        }

        // 3. Lower-Left 3 Tone Modifier Orbs (Deep Shadow / Pure Vivid / Soft Pastel)
        val toneSpecs = listOf(
            Triple("tone_deep", NodeKind.TONE_DEEP, Color4(0.18f, 0.24f, 0.36f, 1f)),
            Triple("tone_vivid", NodeKind.TONE_VIVID, Color4(0.08f, 0.85f, 1.0f, 1f)),
            Triple("tone_pastel", NodeKind.TONE_PASTEL, Color4(0.95f, 0.92f, 0.98f, 1f)),
        )
        toneSpecs.forEachIndexed { idx, (id, kind, col) ->
            val pos = Vec3f(-0.155f + idx * 0.044f, -0.195f, 0.024f)
            val mat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
                setBaseColor(col)
                setApplyToneMapping(false)
            }
            val entity = ModelEntity(miniOrbMesh, mat).apply {
                setName("Palette3D_$id")
                components.set(TransformComponent().apply { position = Vector3(pos.x, pos.y, pos.z) })
            }
            anchor.addChild(entity)
            nodes.add(OrbitalNode(id, kind, pos, 0.026f, entity, mat))
        }

        // 4. Lower-Right Sculptural Controls: 3D Theme Prism (45° diamond) + 3D Bleach Eraser Cube + Close Orb
        val prismPos = Vec3f(0.045f, -0.195f, 0.024f)
        val prismMat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(Color4(0.55f, 0.36f, 1.0f, 1f))
            setApplyToneMapping(false)
        }
        val prismEntity = ModelEntity(prismMesh, prismMat).apply {
            setName("Palette3D_ThemePrism")
            components.set(
                TransformComponent().apply {
                    position = Vector3(prismPos.x, prismPos.y, prismPos.z)
                    setQuaternion(Quat(Vector3(0.577f, 0.577f, 0.577f), 0.85f))
                },
            )
        }
        anchor.addChild(prismEntity)
        nodes.add(OrbitalNode("theme_prism", NodeKind.THEME_PRISM, prismPos, 0.028f, prismEntity, prismMat))

        val eraserPos = Vec3f(0.105f, -0.195f, 0.026f)
        val eraserMat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(Color4(0.74f, 0.80f, 0.88f, 1f))
            setApplyToneMapping(false)
        }
        val eraserEntity = ModelEntity(cubeMesh, eraserMat).apply {
            setName("Palette3D_EraserCube")
            components.set(
                TransformComponent().apply {
                    position = Vector3(eraserPos.x, eraserPos.y, eraserPos.z)
                    setQuaternion(Quat(Vector3(0f, 1f, 0f), 0.35f))
                },
            )
        }
        anchor.addChild(eraserEntity)
        nodes.add(OrbitalNode("eraser_cube", NodeKind.ERASER_CUBE, eraserPos, 0.028f, eraserEntity, eraserMat))

        val closePos = Vec3f(0.160f, -0.195f, 0.028f)
        val closeMat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(Color4(0.98f, 0.25f, 0.45f, 1f))
            setApplyToneMapping(false)
        }
        val closeEntity = ModelEntity(miniOrbMesh, closeMat).apply {
            setName("Palette3D_CloseOrb")
            components.set(TransformComponent().apply { position = Vector3(closePos.x, closePos.y, closePos.z) })
        }
        anchor.addChild(closeEntity)
        nodes.add(OrbitalNode("close_orb", NodeKind.CLOSE_ORB, closePos, 0.026f, closeEntity, closeMat))

        refreshOrbitalSwatches()
        initialized = true
    }

    /** Shows or hides the 3D Orbital Palette, summoning it ergonomically to the player's front-left. */
    fun setVisible(
        show: Boolean,
        eyeOrigin: Vec3f,
        eyeForward: Vec3f,
    ) {
        if (!initialized) initialize()
        visible = show
        if (show) {
            placeInFrontLeftOfUser(eyeOrigin, eyeForward)
            attachIfNeeded()
        } else {
            hoveredNodeId = null
            detachIfNeeded()
        }
    }

    /** Re-summons the floating 3D palette gracefully in front-left of the user's gaze. */
    fun placeInFrontLeftOfUser(eyeOrigin: Vec3f, eyeForward: Vec3f) {
        val flatFwd = Vec3f(eyeForward.x, 0f, eyeForward.z).let {
            if (it.lengthSquared() > 1e-4f) it.normalized() else Vec3f(0f, 0f, -1f)
        }
        val right = Vec3f(-flatFwd.z, 0f, flatFwd.x).normalized()
        // Ergonomic artist reach: 0.64m ahead, 0.21m left, at eye level (+0.02m) so all 18 3D nodes sit
        // cleanly inside comfortable upper-left FOV with zero bottom-dock or viewport-edge overlap
        anchorWorldPos = eyeOrigin + flatFwd * 0.64f - right * 0.21f + Vec3f(0f, 0.02f, 0f)
        // Orient local +Z back toward the user's eye so the concave 3D ring faces the player
        val toEye = (eyeOrigin - anchorWorldPos).normalized()
        anchorWorldRot = lookRotationZ(toEye)
        syncAnchorTransform()
    }

    fun setActiveColor(swatch: PaletteColor) {
        activeColor = swatch
        centerOrbMat?.setBaseColor(argbToColor4(swatch.argb))
        haloRingMat?.setBaseColor(
            if (swatch.isEraser) Color4(0.08f, 0.12f, 0.20f, 1f) else Color4(0.95f, 0.98f, 1.0f, 1f),
        )
    }

    /**
     * Updates floating animation, rotating hero halo, and smooth ray-hover scale/lift feedback.
     * Returns the hovered node's 3D world center if the ray currently targets an orb.
     */
    fun update(
        dt: Float,
        rayOrigin: Vec3f,
        rayDirection: Vec3f,
    ): Vec3f? {
        if (!visible || !initialized) {
            hoveredNodeId = null
            return null
        }

        animPhase += dt
        val bobY = sin(animPhase * 2.0f) * 0.008f
        paletteAnchor?.components?.get(TransformComponent::class.java)?.apply {
            position = Vector3(anchorWorldPos.x, anchorWorldPos.y + bobY, anchorWorldPos.z)
            setQuaternion(anchorWorldRot)
        }

        // Gentle orbital rotation on center halo ring
        haloRingEntity?.components?.get(TransformComponent::class.java)?.apply {
            val spinY = Quat(Vector3(0f, 1f, 0f), animPhase * 0.95f)
            val tiltX = Quat(Vector3(1f, 0f, 0f), 0.52f + sin(animPhase * 1.4f) * 0.14f)
            setQuaternion((spinY * tiltX).normalize())
        }

        // Analytical ray-sphere hover check across all 18 3D nodes (< 5µs)
        val hit = findClosestNodeHit(rayOrigin, rayDirection)
        hoveredNodeId = hit?.first?.id

        for (node in nodes) {
            val isHovered = node.id == hoveredNodeId
            val target = if (isHovered) 1f else 0f
            node.hoverAnim += (target - node.hoverAnim) * (dt * 14f).coerceAtMost(1f)

            val isSelectedColor = node.kind == NodeKind.COLOR_ORB &&
                !activeColor.isEraser &&
                node.swatch?.argb == activeColor.argb
            val baseScale = if (isSelectedColor) 1.24f else 1.0f
            val scale = baseScale + node.hoverAnim * 0.34f
            val liftZ = node.hoverAnim * 0.024f + if (isSelectedColor) 0.010f else 0f

            node.entity.components[TransformComponent::class.java]?.apply {
                position = Vector3(node.localRestPos.x, node.localRestPos.y, node.localRestPos.z + liftZ)
                setScaleVector(Vector3(scale, scale, scale))
                if (node.kind == NodeKind.THEME_PRISM) {
                    setQuaternion(Quat(Vector3(0.4f, 1f, 0.2f).normalize(), animPhase * 1.2f))
                }
            }
        }

        return hit?.second
    }

    /**
     * Checks if [rayOrigin] along [rayDirection] selects any 3D Palette orb/prism/cube.
     * Returns a [Palette3DSelection] if hit, or `null` if the ray missed the 3D Palette.
     */
    fun trySelectAlongRay(rayOrigin: Vec3f, rayDirection: Vec3f): Palette3DSelection? {
        if (!visible || !initialized) return null
        val hit = findClosestNodeHit(rayOrigin, rayDirection) ?: return null
        return resolveNodeSelection(hit.first, hit.second)
    }

    /** Checks if a 3D world point [worldPoint] (e.g. from SpatialView pointer hit) is near any 3D orb. */
    fun trySelectNearPoint(worldPoint: Vec3f, maxDistance: Float = 0.055f): Palette3DSelection? {
        if (!visible || !initialized) return null
        var bestNode: OrbitalNode? = null
        var bestWorld = Vec3f.ZERO
        var bestDistSq = maxDistance * maxDistance
        for (node in nodes) {
            val wp = localToWorld(node.localRestPos)
            val dSq = wp.distanceSquaredTo(worldPoint)
            if (dSq < bestDistSq) {
                bestDistSq = dSq
                bestNode = node
                bestWorld = wp
            }
        }
        return bestNode?.let { resolveNodeSelection(it, bestWorld) }
    }

    private fun resolveNodeSelection(node: OrbitalNode, worldPos: Vec3f): Palette3DSelection =
        when (node.kind) {
            NodeKind.COLOR_ORB -> {
                val swatch = node.swatch ?: activeColor
                setActiveColor(swatch)
                Palette3DSelection.PickColor(swatch, worldPos)
            }
            NodeKind.TONE_DEEP -> {
                toneMode = 0
                refreshOrbitalSwatches()
                Palette3DSelection.SetToneLevel("深邃暗调", worldPos)
            }
            NodeKind.TONE_VIVID -> {
                toneMode = 1
                refreshOrbitalSwatches()
                Palette3DSelection.SetToneLevel("高饱和原色", worldPos)
            }
            NodeKind.TONE_PASTEL -> {
                toneMode = 2
                refreshOrbitalSwatches()
                Palette3DSelection.SetToneLevel("奶油柔粉", worldPos)
            }
            NodeKind.THEME_PRISM -> {
                themeIndex = (themeIndex + 1) % BlankCanvasPalette.moodThemes.size
                refreshOrbitalSwatches()
                val theme = BlankCanvasPalette.moodThemes[themeIndex]
                Palette3DSelection.CycleTheme(theme.nameZh, worldPos)
            }
            NodeKind.ERASER_CUBE -> Palette3DSelection.ToggleEraser(worldPos)
            NodeKind.CLOSE_ORB -> {
                visible = false
                hoveredNodeId = null
                detachIfNeeded()
                Palette3DSelection.DismissPalette(worldPos)
            }
        }

    private fun refreshOrbitalSwatches() {
        val theme = BlankCanvasPalette.moodThemes[themeIndex % BlankCanvasPalette.moodThemes.size]
        val orbSwatches = buildOrbitalPaletteSwatches(themeIndex, toneMode)
        var colorIdx = 0
        for (node in nodes) {
            if (node.kind == NodeKind.COLOR_ORB && colorIdx < orbSwatches.size) {
                val sw = orbSwatches[colorIdx++]
                node.swatch = sw
                node.material.setBaseColor(argbToColor4(sw.argb))
            } else if (node.kind == NodeKind.THEME_PRISM) {
                node.material.setBaseColor(argbToColor4(theme.accentArgb))
            }
        }
    }

    private fun findClosestNodeHit(rayOrigin: Vec3f, rayDirection: Vec3f): Pair<OrbitalNode, Vec3f>? {
        val dir = rayDirection.normalized()
        var bestDist = 4.0f
        var best: Pair<OrbitalNode, Vec3f>? = null
        for (node in nodes) {
            val center = localToWorld(node.localRestPos)
            val oc = rayOrigin - center
            val b = oc.dot(dir)
            val r = node.hitRadius
            val c = oc.dot(oc) - r * r
            val disc = b * b - c
            if (disc >= 0f) {
                val t = -b - sqrt(disc)
                if (t in 0.05f..bestDist) {
                    bestDist = t
                    best = node to center
                }
            }
        }
        return best
    }

    private fun localToWorld(local: Vec3f): Vec3f {
        val rot = anchorWorldRot.rotateVector(Vector3(local.x, local.y, local.z))
        return Vec3f(
            anchorWorldPos.x + rot.x,
            anchorWorldPos.y + rot.y,
            anchorWorldPos.z + rot.z,
        )
    }

    private fun syncAnchorTransform() {
        paletteAnchor?.components?.get(TransformComponent::class.java)?.apply {
            position = Vector3(anchorWorldPos.x, anchorWorldPos.y, anchorWorldPos.z)
            setQuaternion(anchorWorldRot)
        }
    }

    private fun attachIfNeeded() {
        val anchor = paletteAnchor ?: return
        if (!attached) {
            rootEntity.addChild(anchor)
            attached = true
        }
    }

    private fun detachIfNeeded() {
        val anchor = paletteAnchor ?: return
        if (attached) {
            rootEntity.removeChild(anchor)
            attached = false
        }
    }

    fun destroy() {
        detachIfNeeded()
        runCatching { paletteAnchor?.destroy() }
        ownedMeshes.forEach { runCatching { it.close() } }
        ownedMeshes.clear()
        nodes.clear()
        paletteAnchor = null
        initialized = false
        visible = false
        attached = false
    }

    companion object {
        const val ORBIT_COLOR_COUNT = 12

        /**
         * Pure-Kotlin helper generating the 12 floating orbital pigment swatches for a given
         * mood theme (`0..5`) and tone modifier (`0=Deep, 1=Vivid, 2=Pastel`).
         */
        fun buildOrbitalPaletteSwatches(themeIndex: Int, toneMode: Int): List<PaletteColor> {
            val themes = BlankCanvasPalette.moodThemes
            val theme = themes[themeIndex.coerceIn(0, themes.lastIndex)]
            val result = ArrayList<PaletteColor>(ORBIT_COLOR_COUNT)
            // First 6 orbs: curated theme pigments (modulated if user picked Deep or Pastel)
            for (swatch in theme.colors) {
                result.add(applyToneModifier(swatch, toneMode))
            }
            // Remaining 6 orbs: full-circle 60° spectral anchors shifted by tone modifier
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

        private fun lookRotationZ(forwardZ: Vec3f): Quat {
            val f = forwardZ.normalized()
            val up = Vec3f(0f, 1f, 0f)
            val right = up.cross(f).let { if (it.lengthSquared() > 1e-5f) it.normalized() else Vec3f(1f, 0f, 0f) }
            val trueUp = f.cross(right).normalized()
            // Convert orthonormal basis (right, trueUp, f) to quaternion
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
