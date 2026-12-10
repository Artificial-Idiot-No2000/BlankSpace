package com.blankcanvas.spatial.core.palette

import com.blankcanvas.spatial.core.mesh.PaintColor
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.paint.BlankCanvasPalette
import com.blankcanvas.spatial.core.paint.PaletteColor
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshIndexSizeType
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.MeshVertexAttribute
import com.pico.spatial.core.ecs.resource.MeshVertexAttributeType
import com.pico.spatial.core.ecs.resource.RawMesh
import com.pico.spatial.core.ecs.resource.RawMeshDescriptorBuilder
import com.pico.spatial.core.ecs.resource.RawMeshStreamAttribute
import com.pico.spatial.core.ecs.resource.RawMeshStreamLayout
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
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
 * Luxury Sculpted 3D Studio Astrolabe Spatial Palette floating freely in VR space:
 * - **Procedural Studio-Shaded Glossy Glass Gems**: baked top-left studio specular gleam,
 *   Fresnel rim glow, and lower ambient occlusion in vertex colors -> rich 3D lacquered pearl
 *   volume at locked 60 FPS with ZERO PBR shader cost!
 * - **Concave Obsidian-Glass Astrolabe Ring Chassis**: translucent dark glass halo framed by
 *   twin glowing cyan-silver metallic bezels and radial jewel accents.
 * - **Dual Counter-Rotating Astrolabe Gyroscope Core**: twin inclined gimbal rings orbiting the
 *   glossy Center Hero Gem + floating luminous selection halo that locks onto the active orb.
 * - **Integrated Sculpted Obsidian Tool Dock** with instantly recognizable 3D icons:
 *   - 3 glossy Tone Gems (Deep / Vivid / Pastel) on a chrome rail with active glow collar
 *   - Faceted 3D Diamond/Octahedron Mood Theme Crystal with rotating equatorial halo
 *   - Classic Dual-Tone White + Coral-Pink Sculpted Artist Eraser
 *   - 3D Sculpted Crimson `×` Close Medallion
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
        ERASER_TOOL,
        CLOSE_MEDALLION,
    }

    private data class OrbitalNode(
        val id: String,
        val kind: NodeKind,
        val localRestPos: Vec3f,
        val hitRadius: Float,
        val entity: Entity,
        val primaryMaterial: UnlitMaterial?,
        var swatch: PaletteColor? = null,
        var hoverAnim: Float = 0f,
    )

    private val nodes = ArrayList<OrbitalNode>()
    private val ownedMeshes = ArrayList<MeshResource>()

    private var paletteAnchor: Entity? = null
    private var centerOrbEntity: ModelEntity? = null
    private var centerOrbMat: UnlitMaterial? = null
    private var outerGyroEntity: ModelEntity? = null
    private var outerGyroMat: UnlitMaterial? = null
    private var innerGyroEntity: ModelEntity? = null
    private var selectionHaloEntity: ModelEntity? = null
    private var toneCollarEntity: ModelEntity? = null
    private var prismHaloEntity: ModelEntity? = null

    private var initialized = false
    private var visible = false
    private var attached = false

    private var anchorWorldPos = Vec3f(-0.21f, 1.50f, -0.64f)
    private var anchorWorldRot = Quat.identity()
    private var animPhase = 0f
    private var themeIndex = 0
    // 0 = Deep, 1 = Vivid (default), 2 = Pastel
    private var toneMode = 1
    private var activeColor = BlankCanvasPalette.swatches.first()

    @Volatile
    var hoveredNodeId: String? = null
        private set

    @Volatile
    var hoveredLabelZh: String? = null
        private set

    val isVisible: Boolean
        get() = visible

    fun initialize() {
        if (initialized) return

        val anchor = Entity().apply {
            setName("SpatialPalette3DAnchor")
            components.set(TransformComponent())
        }.also { paletteAnchor = it }

        // Procedural studio-shaded glossy 3D meshes (60 FPS UnlitMaterial with baked studio highlights!)
        val heroGemMesh = createStudioShadedSphereMesh(radius = 0.044f, stacks = 18, slices = 24, name = "pal3d_hero_gem").also { ownedMeshes += it }
        val pigmentGemMesh = createStudioShadedSphereMesh(radius = 0.024f, stacks = 14, slices = 20, name = "pal3d_orb_gem").also { ownedMeshes += it }
        val toneGemMesh = createStudioShadedSphereMesh(radius = 0.0155f, stacks = 12, slices = 16, name = "pal3d_tone_gem").also { ownedMeshes += it }
        val chassisRingMesh = createConcaveAnnularChassisMesh(innerR = 0.098f, outerR = 0.184f, segments = 48).also { ownedMeshes += it }
        val crystalMesh = createFacetedDiamondMesh(radius = 0.023f, height = 0.032f).also { ownedMeshes += it }

        val outerBezelMesh = MeshResource.createTorus(0.185f, 0.181f).also { ownedMeshes += it }
        val innerBezelMesh = MeshResource.createTorus(0.098f, 0.095f).also { ownedMeshes += it }
        val outerGyroMesh = MeshResource.createTorus(0.063f, 0.059f).also { ownedMeshes += it }
        val innerGyroMesh = MeshResource.createTorus(0.052f, 0.049f).also { ownedMeshes += it }
        val selHaloMesh = MeshResource.createTorus(0.033f, 0.0295f).also { ownedMeshes += it }
        val toneCollarMesh = MeshResource.createTorus(0.0215f, 0.0185f).also { ownedMeshes += it }
        val prismHaloMesh = MeshResource.createTorus(0.029f, 0.0265f).also { ownedMeshes += it }
        val dockPlateMesh = MeshResource.createBox(Vector3(0.355f, 0.054f, 0.012f), 0.014f).also { ownedMeshes += it }
        val dockTrimMesh = MeshResource.createBox(Vector3(0.330f, 0.0045f, 0.014f), 0.002f).also { ownedMeshes += it }
        val toneRailMesh = MeshResource.createBox(Vector3(0.098f, 0.005f, 0.005f), 0.002f).also { ownedMeshes += it }
        val eraserTipMesh = MeshResource.createBox(Vector3(0.022f, 0.018f, 0.014f), 0.003f).also { ownedMeshes += it }
        val eraserSleeveMesh = MeshResource.createBox(Vector3(0.023f, 0.017f, 0.015f), 0.003f).also { ownedMeshes += it }
        val closeDiscMesh = MeshResource.createTorus(0.020f, 0.016f).also { ownedMeshes += it }
        val closeBarMesh = MeshResource.createBox(Vector3(0.022f, 0.0045f, 0.005f), 0.0015f).also { ownedMeshes += it }

        val rotX90 = Quat(Vector3(1f, 0f, 0f), (PI / 2.0).toFloat())

        // 1. Sculpted Translucent Obsidian-Glass Concave Astrolabe Chassis + Twin Metallic Bezels
        val chassisMat = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
            setBaseColor(Color4(0.055f, 0.088f, 0.155f, 0.78f))
            setOpacity(0.78f)
            setCullingMode(MaterialCullingMode.NONE)
            setApplyToneMapping(false)
            setDepthWrite(false)
        }
        val outerBezelMat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(Color4(0.24f, 0.88f, 1.00f, 1.0f))
            setApplyToneMapping(false)
        }
        val innerBezelMat = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
            setBaseColor(Color4(0.78f, 0.90f, 1.00f, 0.65f))
            setOpacity(0.65f)
            setApplyToneMapping(false)
            setDepthWrite(false)
        }

        anchor.addChild(
            ModelEntity(chassisRingMesh, chassisMat).apply {
                setName("Palette3D_ObsidianChassis")
                components.set(TransformComponent().apply { position = Vector3(0f, 0f, -0.018f) })
            },
        )
        anchor.addChild(
            ModelEntity(outerBezelMesh, outerBezelMat).apply {
                setName("Palette3D_OuterBezel")
                components.set(
                    TransformComponent().apply {
                        position = Vector3(0f, 0f, -0.010f)
                        setQuaternion(rotX90)
                    },
                )
            },
        )
        anchor.addChild(
            ModelEntity(innerBezelMesh, innerBezelMat).apply {
                setName("Palette3D_InnerBezel")
                components.set(
                    TransformComponent().apply {
                        position = Vector3(0f, 0f, -0.016f)
                        setQuaternion(rotX90)
                    },
                )
            },
        )

        // 2. Center Glossy Hero Pigment Gem + Dual Counter-Rotating Astrolabe Gyroscope Rings
        val heroMat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(argbToColor4(activeColor.argb))
            setApplyToneMapping(false)
        }.also { centerOrbMat = it }

        val outerGyroMaterial = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(Color4(0.32f, 0.92f, 1.0f, 1.0f))
            setApplyToneMapping(false)
        }.also { outerGyroMat = it }

        val innerGyroMat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(Color4(0.98f, 0.94f, 0.82f, 1.0f))
            setApplyToneMapping(false)
        }

        anchor.addChild(
            ModelEntity(heroGemMesh, heroMat).apply {
                setName("Palette3D_HeroGem")
                components.set(TransformComponent().apply { position = Vector3(0f, 0f, 0.010f) })
            }.also { centerOrbEntity = it },
        )
        anchor.addChild(
            ModelEntity(outerGyroMesh, outerGyroMaterial).apply {
                setName("Palette3D_OuterGyro")
                components.set(TransformComponent().apply { position = Vector3(0f, 0f, 0.010f) })
            }.also { outerGyroEntity = it },
        )
        anchor.addChild(
            ModelEntity(innerGyroMesh, innerGyroMat).apply {
                setName("Palette3D_InnerGyro")
                components.set(TransformComponent().apply { position = Vector3(0f, 0f, 0.010f) })
            }.also { innerGyroEntity = it },
        )

        // Active orb luminous selection halo (glides onto whichever of the 12 orbs matches activeColor)
        val selHaloMat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(Color4(1.0f, 1.0f, 1.0f, 1.0f))
            setApplyToneMapping(false)
        }
        anchor.addChild(
            ModelEntity(selHaloMesh, selHaloMat).apply {
                setName("Palette3D_SelectionHalo")
                components.set(
                    TransformComponent().apply {
                        position = Vector3(0f, -10f, 0f)
                        setQuaternion(rotX90)
                    },
                )
            }.also { selectionHaloEntity = it },
        )

        // 3. 12 Glossy Studio-Shaded Orbital Pigment Gems mounted cleanly around the Obsidian Ring
        val ringRadius = 0.141f
        for (i in 0 until ORBIT_COLOR_COUNT) {
            val angleDeg = 90f - i * (360f / ORBIT_COLOR_COUNT)
            val rad = Math.toRadians(angleDeg.toDouble())
            val lx = (cos(rad) * ringRadius).toFloat()
            val ly = (sin(rad) * ringRadius).toFloat()
            val lz = (abs(lx) / ringRadius) * 0.018f + 0.008f
            val mat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
                setBaseColor(Color4.WHITE)
                setApplyToneMapping(false)
            }
            val entity = ModelEntity(pigmentGemMesh, mat).apply {
                setName("Palette3D_Gem_$i")
                components.set(TransformComponent().apply { position = Vector3(lx, ly, lz) })
            }
            anchor.addChild(entity)
            nodes.add(
                OrbitalNode(
                    id = "orb_$i",
                    kind = NodeKind.COLOR_ORB,
                    localRestPos = Vec3f(lx, ly, lz),
                    hitRadius = 0.032f,
                    entity = entity,
                    primaryMaterial = mat,
                ),
            )
        }

        // 4. Integrated Sculpted Obsidian Tool Dock underneath the Astrolabe Ring
        val dockY = -0.222f
        val dockZ = 0.014f
        val dockPlateMat = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
            setBaseColor(Color4(0.055f, 0.088f, 0.155f, 0.84f))
            setOpacity(0.84f)
            setApplyToneMapping(false)
            setDepthWrite(false)
        }
        val dockTrimMat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(Color4(0.18f, 0.84f, 1.00f, 1.0f))
            setApplyToneMapping(false)
        }
        anchor.addChild(
            ModelEntity(dockPlateMesh, dockPlateMat).apply {
                setName("Palette3D_DockPlate")
                components.set(TransformComponent().apply { position = Vector3(0f, dockY, dockZ - 0.014f) })
            },
        )
        anchor.addChild(
            ModelEntity(dockTrimMesh, dockTrimMat).apply {
                setName("Palette3D_DockTopTrim")
                components.set(TransformComponent().apply { position = Vector3(0f, dockY + 0.026f, dockZ - 0.010f) })
            },
        )

        // 4a. Left Dock Group: 3 Glossy Tone Gems (Deep / Vivid / Pastel) + Chrome Rail + Active Collar
        val railMat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(Color4(0.45f, 0.56f, 0.72f, 1.0f))
            setApplyToneMapping(false)
        }
        anchor.addChild(
            ModelEntity(toneRailMesh, railMat).apply {
                setName("Palette3D_ToneRail")
                components.set(TransformComponent().apply { position = Vector3(-0.106f, dockY, dockZ - 0.004f) })
            },
        )
        val toneCollarMat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(Color4(0.15f, 0.94f, 1.0f, 1.0f))
            setApplyToneMapping(false)
        }
        anchor.addChild(
            ModelEntity(toneCollarMesh, toneCollarMat).apply {
                setName("Palette3D_ToneCollar")
                components.set(
                    TransformComponent().apply {
                        position = Vector3(-0.106f, dockY, dockZ + 0.006f)
                        setQuaternion(rotX90)
                    },
                )
            }.also { toneCollarEntity = it },
        )

        val toneSpecs = listOf(
            Triple("tone_deep", NodeKind.TONE_DEEP, Color4(0.14f, 0.22f, 0.42f, 1f)),
            Triple("tone_vivid", NodeKind.TONE_VIVID, Color4(0.06f, 0.86f, 1.0f, 1f)),
            Triple("tone_pastel", NodeKind.TONE_PASTEL, Color4(0.98f, 0.88f, 0.96f, 1f)),
        )
        toneSpecs.forEachIndexed { idx, (id, kind, col) ->
            val pos = Vec3f(-0.148f + idx * 0.042f, dockY, dockZ + 0.006f)
            val mat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
                setBaseColor(col)
                setApplyToneMapping(false)
            }
            val entity = ModelEntity(toneGemMesh, mat).apply {
                setName("Palette3D_$id")
                components.set(TransformComponent().apply { position = Vector3(pos.x, pos.y, pos.z) })
            }
            anchor.addChild(entity)
            nodes.add(OrbitalNode(id, kind, pos, 0.025f, entity, mat))
        }

        // 4b. Center-Right: Faceted 3D Diamond Mood-Theme Crystal + Rotating Halo
        val prismPos = Vec3f(0.020f, dockY, dockZ + 0.008f)
        val prismRoot = Entity().apply {
            setName("Palette3D_ThemeCrystalRoot")
            components.set(TransformComponent().apply { position = Vector3(prismPos.x, prismPos.y, prismPos.z) })
        }
        val prismMat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(Color4(0.55f, 0.36f, 1.0f, 1f))
            setApplyToneMapping(false)
        }
        prismRoot.addChild(
            ModelEntity(crystalMesh, prismMat).apply {
                setName("Palette3D_ThemeCrystal")
                components.set(TransformComponent())
            },
        )
        val prismHaloMat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(Color4(0.85f, 0.95f, 1.0f, 1.0f))
            setApplyToneMapping(false)
        }
        prismRoot.addChild(
            ModelEntity(prismHaloMesh, prismHaloMat).apply {
                setName("Palette3D_ThemeCrystalHalo")
                components.set(TransformComponent().apply { setQuaternion(Quat(Vector3(1f, 0f, 0f), 1.15f)) })
            }.also { prismHaloEntity = it },
        )
        anchor.addChild(prismRoot)
        nodes.add(OrbitalNode("theme_prism", NodeKind.THEME_PRISM, prismPos, 0.030f, prismRoot, prismMat))

        // 4c. Right: Classic Sculpted Dual-Tone Artist Eraser (Pearl-White Tip + Coral-Pink Sleeve!)
        val eraserPos = Vec3f(0.088f, dockY, dockZ + 0.008f)
        val eraserRoot = Entity().apply {
            setName("Palette3D_EraserRoot")
            components.set(
                TransformComponent().apply {
                    position = Vector3(eraserPos.x, eraserPos.y, eraserPos.z)
                    setQuaternion(Quat(Vector3(0f, 0f, 1f), -0.42f))
                },
            )
        }
        val eraserTipMat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(Color4(0.95f, 0.97f, 1.0f, 1f))
            setApplyToneMapping(false)
        }
        val eraserSleeveMat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(Color4(1.0f, 0.34f, 0.56f, 1f))
            setApplyToneMapping(false)
        }
        eraserRoot.addChild(
            ModelEntity(eraserTipMesh, eraserTipMat).apply {
                setName("Palette3D_EraserTip")
                components.set(TransformComponent().apply { position = Vector3(0f, 0.0085f, 0f) })
            },
        )
        eraserRoot.addChild(
            ModelEntity(eraserSleeveMesh, eraserSleeveMat).apply {
                setName("Palette3D_EraserSleeve")
                components.set(TransformComponent().apply { position = Vector3(0f, -0.0085f, 0f) })
            },
        )
        anchor.addChild(eraserRoot)
        nodes.add(OrbitalNode("eraser_tool", NodeKind.ERASER_TOOL, eraserPos, 0.029f, eraserRoot, eraserSleeveMat))

        // 4d. Far-Right: Sculpted 3D Crimson 'X' Close Medallion
        val closePos = Vec3f(0.148f, dockY, dockZ + 0.008f)
        val closeRoot = Entity().apply {
            setName("Palette3D_CloseMedallion")
            components.set(TransformComponent().apply { position = Vector3(closePos.x, closePos.y, closePos.z) })
        }
        val closeRingMat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(Color4(0.98f, 0.24f, 0.44f, 1f))
            setApplyToneMapping(false)
        }
        val closeXMat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(Color4(1.0f, 0.95f, 0.97f, 1f))
            setApplyToneMapping(false)
        }
        closeRoot.addChild(
            ModelEntity(closeDiscMesh, closeRingMat).apply {
                setName("Palette3D_CloseRing")
                components.set(TransformComponent().apply { setQuaternion(rotX90) })
            },
        )
        closeRoot.addChild(
            ModelEntity(closeBarMesh, closeXMat).apply {
                setName("Palette3D_CloseBarA")
                components.set(TransformComponent().apply { setQuaternion(Quat(Vector3(0f, 0f, 1f), (PI / 4.0).toFloat())) })
            },
        )
        closeRoot.addChild(
            ModelEntity(closeBarMesh, closeXMat).apply {
                setName("Palette3D_CloseBarB")
                components.set(TransformComponent().apply { setQuaternion(Quat(Vector3(0f, 0f, 1f), (-PI / 4.0).toFloat())) })
            },
        )
        anchor.addChild(closeRoot)
        nodes.add(OrbitalNode("close_medallion", NodeKind.CLOSE_MEDALLION, closePos, 0.027f, closeRoot, closeRingMat))

        refreshOrbitalSwatches()
        initialized = true
    }

    /** Shows or hides the 3D Astrolabe Palette, summoning it ergonomically to the player's front-left. */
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
            hoveredLabelZh = null
            detachIfNeeded()
        }
    }

    /** Re-summons the floating 3D palette gracefully in comfortable upper-left VR reach. */
    fun placeInFrontLeftOfUser(eyeOrigin: Vec3f, eyeForward: Vec3f) {
        val flatFwd = Vec3f(eyeForward.x, 0f, eyeForward.z).let {
            if (it.lengthSquared() > 1e-4f) it.normalized() else Vec3f(0f, 0f, -1f)
        }
        val right = Vec3f(-flatFwd.z, 0f, flatFwd.x).normalized()
        // 0.65m ahead, 0.21m left, +0.03m at eye height -> zero dock overlap and zero edge clipping
        anchorWorldPos = eyeOrigin + flatFwd * 0.65f - right * 0.21f + Vec3f(0f, 0.03f, 0f)
        val toEye = (eyeOrigin - anchorWorldPos).normalized()
        anchorWorldRot = lookRotationZ(toEye)
        syncAnchorTransform()
    }

    fun setActiveColor(swatch: PaletteColor) {
        activeColor = swatch
        centerOrbMat?.setBaseColor(argbToColor4(swatch.argb))
        outerGyroMat?.setBaseColor(
            if (swatch.isEraser) Color4(1.0f, 0.34f, 0.56f, 1.0f) else Color4(0.28f, 0.92f, 1.0f, 1.0f),
        )
    }

    /**
     * Updates floating animation, dual counter-rotating astrolabe gyroscopes, active selection halo,
     * and smooth ray-hover scale/lift feedback.
     */
    fun update(
        dt: Float,
        rayOrigin: Vec3f,
        rayDirection: Vec3f,
    ): Vec3f? {
        if (!visible || !initialized) {
            hoveredNodeId = null
            hoveredLabelZh = null
            return null
        }

        animPhase += dt
        val bobY = sin(animPhase * 1.9f) * 0.007f
        paletteAnchor?.components?.get(TransformComponent::class.java)?.apply {
            position = Vector3(anchorWorldPos.x, anchorWorldPos.y + bobY, anchorWorldPos.z)
            setQuaternion(anchorWorldRot)
        }

        // Dual counter-rotating inclined astrolabe gyroscopes around the Center Hero Gem
        outerGyroEntity?.components?.get(TransformComponent::class.java)?.apply {
            val spinY = Quat(Vector3(0f, 1f, 0f), animPhase * 0.95f)
            val tiltX = Quat(Vector3(1f, 0f, 0f), 0.56f + sin(animPhase * 1.3f) * 0.14f)
            setQuaternion((spinY * tiltX).normalize())
        }
        innerGyroEntity?.components?.get(TransformComponent::class.java)?.apply {
            val spinY = Quat(Vector3(0f, 1f, 0f), -animPhase * 1.35f)
            val tiltZ = Quat(Vector3(0f, 0f, 1f), 0.65f)
            val tiltX = Quat(Vector3(1f, 0f, 0f), 1.10f + cos(animPhase * 1.1f) * 0.15f)
            setQuaternion((spinY * tiltZ * tiltX).normalize())
        }

        // Analytical ray-sphere hover check across all 18 3D nodes (< 5µs)
        val hit = findClosestNodeHit(rayOrigin, rayDirection)
        hoveredNodeId = hit?.first?.id
        hoveredLabelZh = hit?.first?.let { describeNode(it) }

        var selectedOrbPos: Vec3f? = null
        var activeTonePos: Vec3f? = null

        for (node in nodes) {
            val isHovered = node.id == hoveredNodeId
            val target = if (isHovered) 1f else 0f
            node.hoverAnim += (target - node.hoverAnim) * (dt * 14f).coerceAtMost(1f)

            val isSelectedColor = node.kind == NodeKind.COLOR_ORB &&
                !activeColor.isEraser &&
                node.swatch?.argb == activeColor.argb
            val isSelectedTone = (node.kind == NodeKind.TONE_DEEP && toneMode == 0) ||
                (node.kind == NodeKind.TONE_VIVID && toneMode == 1) ||
                (node.kind == NodeKind.TONE_PASTEL && toneMode == 2)
            val isActiveEraser = node.kind == NodeKind.ERASER_TOOL && activeColor.isEraser

            val baseScale = when {
                isSelectedColor || isActiveEraser -> 1.24f
                isSelectedTone -> 1.16f
                else -> 1.0f
            }
            val scale = baseScale + node.hoverAnim * 0.34f
            val liftZ = node.hoverAnim * 0.026f + if (isSelectedColor || isActiveEraser) 0.012f else 0f
            val curZ = node.localRestPos.z + liftZ

            if (isSelectedColor) {
                selectedOrbPos = Vec3f(node.localRestPos.x, node.localRestPos.y, curZ)
            }
            if (isSelectedTone) {
                activeTonePos = Vec3f(node.localRestPos.x, node.localRestPos.y, curZ)
            }

            node.entity.components[TransformComponent::class.java]?.apply {
                position = Vector3(node.localRestPos.x, node.localRestPos.y, curZ)
                setScaleVector(Vector3(scale, scale, scale))
                when (node.kind) {
                    NodeKind.THEME_PRISM -> {
                        setQuaternion(Quat(Vector3(0f, 1f, 0f), animPhase * 1.15f))
                    }
                    NodeKind.ERASER_TOOL -> {
                        val wobble = sin(animPhase * 2.2f) * 0.06f
                        setQuaternion(Quat(Vector3(0f, 0f, 1f), -0.42f + wobble))
                    }
                    else -> Unit
                }
            }
        }

        // Spin diamond theme halo
        prismHaloEntity?.components?.get(TransformComponent::class.java)?.apply {
            val tilt = Quat(Vector3(1f, 0f, 0f), 1.05f + sin(animPhase * 1.8f) * 0.2f)
            val spin = Quat(Vector3(0f, 0f, 1f), -animPhase * 1.6f)
            setQuaternion((tilt * spin).normalize())
        }

        // Snap luminous selection halo cleanly around the active pigment gem
        selectionHaloEntity?.components?.get(TransformComponent::class.java)?.apply {
            if (selectedOrbPos != null) {
                position = Vector3(selectedOrbPos.x, selectedOrbPos.y, selectedOrbPos.z)
                val pulse = 1.0f + sin(animPhase * 4.5f) * 0.06f
                setScaleVector(Vector3(pulse, pulse, pulse))
            } else {
                position = Vector3(0f, -10f, 0f)
            }
        }

        // Snap tone collar ring around active Deep/Vivid/Pastel gem
        toneCollarEntity?.components?.get(TransformComponent::class.java)?.apply {
            if (activeTonePos != null) {
                position = Vector3(activeTonePos.x, activeTonePos.y, activeTonePos.z)
            }
        }

        return hit?.second
    }

    fun trySelectAlongRay(rayOrigin: Vec3f, rayDirection: Vec3f): Palette3DSelection? {
        if (!visible || !initialized) return null
        val hit = findClosestNodeHit(rayOrigin, rayDirection) ?: return null
        return resolveNodeSelection(hit.first, hit.second)
    }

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

    private fun describeNode(node: OrbitalNode): String = when (node.kind) {
        NodeKind.COLOR_ORB -> node.swatch?.nameZh ?: "颜料色球"
        NodeKind.TONE_DEEP -> "深邃暗调模式"
        NodeKind.TONE_VIVID -> "高饱和原色模式"
        NodeKind.TONE_PASTEL -> "奶油柔粉模式"
        NodeKind.THEME_PRISM -> "主题棱镜（点按切换色系：${BlankCanvasPalette.moodThemes[themeIndex].nameZh}）"
        NodeKind.ERASER_TOOL -> if (activeColor.isEraser) "漂白橡皮擦（点按切回画笔）" else "漂白橡皮擦"
        NodeKind.CLOSE_MEDALLION -> "收起 3D 悬浮色盘"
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
            NodeKind.ERASER_TOOL -> Palette3DSelection.ToggleEraser(worldPos)
            NodeKind.CLOSE_MEDALLION -> {
                visible = false
                hoveredNodeId = null
                hoveredLabelZh = null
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
                node.primaryMaterial?.setBaseColor(argbToColor4(sw.argb))
            } else if (node.kind == NodeKind.THEME_PRISM) {
                node.primaryMaterial?.setBaseColor(argbToColor4(theme.accentArgb))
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
         * Generates a glossy studio-shaded 3D glass/ceramic sphere [MeshResource] with baked
         * key-light gradient, specular gleam spot, and Fresnel edge highlight in `COLOR` (`UBYTE4`).
         * Pairing with `UnlitMaterial` yields luxury 3D jewel volume at 60 FPS with zero PBR cost!
         */
        private fun createStudioShadedSphereMesh(
            radius: Float,
            stacks: Int,
            slices: Int,
            name: String,
        ): MeshResource {
            val vertCount = (stacks + 1) * (slices + 1)
            val idxCount = stacks * slices * 6
            val bounds = BoundingBox(Vector3(0f, 0f, 0f), Vector3(radius, radius, radius))

            val desc = RawMeshDescriptorBuilder().use { b ->
                b
                    .streamLayout(RawMeshStreamLayout(0, 0, 16))
                    .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.POSITION, MeshVertexAttributeType.FLOAT3, false, 0, 0))
                    .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.COLOR, MeshVertexAttributeType.UBYTE4, true, 12, 0))
                    .vertexCount(vertCount)
                    .indexCount(idxCount)
                    .indexType(MeshIndexSizeType.UNSIGNED_INT)
                    .isDynamic(false)
                    .boundingBox(bounds)
                    .addSubMesh(0, idxCount, 0, "${name}_sub", com.pico.spatial.core.ecs.resource.PrimitiveType.TRIANGLES)
                    .build()
            }

            // Studio top-left key light & half-vector toward viewer (+Z)
            val lx = -0.40f; val ly = 0.68f; val lz = 0.61f
            val hLen = sqrt(lx * lx + ly * ly + (lz + 1f) * (lz + 1f))
            val hx = lx / hLen; val hy = ly / hLen; val hz = (lz + 1f) / hLen

            val raw = RawMesh.create(desc)
            raw.populateVertexBuffer(0) { buffer ->
                buffer.order(ByteOrder.nativeOrder())
                for (st in 0..stacks) {
                    val v = st.toFloat() / stacks
                    val phi = v * PI.toFloat()
                    val sinPhi = sin(phi)
                    val cosPhi = cos(phi)
                    for (sl in 0..slices) {
                        val u = sl.toFloat() / slices
                        val theta = u * (2.0 * PI).toFloat()
                        val nx = sinPhi * cos(theta)
                        val ny = cosPhi
                        val nz = sinPhi * sin(theta)

                        buffer.putFloat(nx * radius)
                        buffer.putFloat(ny * radius)
                        buffer.putFloat(nz * radius)

                        val ndotl = (nx * lx + ny * ly + nz * lz).coerceAtLeast(0f)
                        val diffuse = 0.56f + 0.44f * ndotl
                        val ndoth = (nx * hx + ny * hy + nz * hz).coerceAtLeast(0f)
                        val spec = ndoth.pow(16f) * 0.48f
                        val fresnel = (1f - nz.coerceIn(0f, 1f)).pow(2.4f) * 0.24f
                        val lum = (diffuse + spec + fresnel).coerceIn(0.42f, 1.0f)
                        val rByte = (lum * 255f).toInt().coerceIn(0, 255)
                        val gByte = ((lum * 0.99f + fresnel * 0.06f).coerceIn(0f, 1f) * 255f).toInt().coerceIn(0, 255)
                        val bByte = ((lum * 1.00f + fresnel * 0.10f).coerceIn(0f, 1f) * 255f).toInt().coerceIn(0, 255)
                        buffer.put(rByte.toByte())
                        buffer.put(gByte.toByte())
                        buffer.put(bByte.toByte())
                        buffer.put(255.toByte())
                    }
                }
                true
            }
            raw.populateIndicesBuffer { buffer ->
                buffer.order(ByteOrder.nativeOrder())
                val row = slices + 1
                for (st in 0 until stacks) {
                    for (sl in 0 until slices) {
                        val a = st * row + sl
                        val b = a + 1
                        val c = (st + 1) * row + sl
                        val d = c + 1
                        buffer.putInt(a); buffer.putInt(c); buffer.putInt(b)
                        buffer.putInt(b); buffer.putInt(c); buffer.putInt(d)
                    }
                }
                true
            }
            return MeshResource.createWithRawMesh(raw, name)
        }

        /**
         * Builds the sculpted concave Obsidian-Glass annular astrolabe ring plate behind the 12 gems.
         */
        private fun createConcaveAnnularChassisMesh(
            innerR: Float,
            outerR: Float,
            segments: Int,
        ): MeshResource {
            val vertCount = (segments + 1) * 2
            val idxCount = segments * 6
            val bounds = BoundingBox(Vector3(0f, 0f, 0f), Vector3(outerR, outerR, 0.04f))

            val desc = RawMeshDescriptorBuilder().use { b ->
                b
                    .streamLayout(RawMeshStreamLayout(0, 0, 16))
                    .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.POSITION, MeshVertexAttributeType.FLOAT3, false, 0, 0))
                    .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.COLOR, MeshVertexAttributeType.UBYTE4, true, 12, 0))
                    .vertexCount(vertCount)
                    .indexCount(idxCount)
                    .indexType(MeshIndexSizeType.UNSIGNED_INT)
                    .isDynamic(false)
                    .boundingBox(bounds)
                    .addSubMesh(0, idxCount, 0, "chassis_sub", com.pico.spatial.core.ecs.resource.PrimitiveType.TRIANGLES)
                    .build()
            }

            val raw = RawMesh.create(desc)
            raw.populateVertexBuffer(0) { buffer ->
                buffer.order(ByteOrder.nativeOrder())
                for (i in 0..segments) {
                    val ang = (2.0 * PI * i / segments).toFloat()
                    val ca = cos(ang)
                    val sa = sin(ang)
                    val ix = ca * innerR; val iy = sa * innerR
                    val ox = ca * outerR; val oy = sa * outerR
                    val iz = abs(ca) * 0.012f
                    val oz = abs(ca) * 0.020f
                    // Subtle top-to-bottom glass sheen gradient
                    val sheen = (0.78f + 0.22f * ((sa + 1f) * 0.5f))
                    val cInner = (sheen * 210f).toInt().coerceIn(0, 255).toByte()
                    val cOuter = (sheen * 255f).toInt().coerceIn(0, 255).toByte()

                    buffer.putFloat(ix); buffer.putFloat(iy); buffer.putFloat(iz)
                    buffer.put(cInner); buffer.put(cInner); buffer.put(cOuter); buffer.put(255.toByte())

                    buffer.putFloat(ox); buffer.putFloat(oy); buffer.putFloat(oz)
                    buffer.put(cOuter); buffer.put(cOuter); buffer.put(255.toByte()); buffer.put(255.toByte())
                }
                true
            }
            raw.populateIndicesBuffer { buffer ->
                buffer.order(ByteOrder.nativeOrder())
                for (i in 0 until segments) {
                    val v0 = i * 2
                    val v1 = v0 + 1
                    val v2 = v0 + 2
                    val v3 = v0 + 3
                    buffer.putInt(v0); buffer.putInt(v1); buffer.putInt(v2)
                    buffer.putInt(v1); buffer.putInt(v3); buffer.putInt(v2)
                }
                true
            }
            return MeshResource.createWithRawMesh(raw, "pal3d_chassis")
        }

        /**
         * Builds a crisp 8-faceted 3D diamond/octahedron crystal for the Mood Theme switcher!
         */
        private fun createFacetedDiamondMesh(radius: Float, height: Float): MeshResource {
            // 8 triangular facets * 3 unique vertices = 24 vertices (flat-shaded jewel facets!)
            val top = Vec3f(0f, height, 0f)
            val bot = Vec3f(0f, -height, 0f)
            val ring = arrayOf(
                Vec3f(radius, 0f, 0f),
                Vec3f(0f, 0f, radius),
                Vec3f(-radius, 0f, 0f),
                Vec3f(0f, 0f, -radius),
            )
            val tris = ArrayList<Triple<Vec3f, Vec3f, Vec3f>>(8)
            for (i in 0 until 4) {
                val a = ring[i]
                val b = ring[(i + 1) % 4]
                tris.add(Triple(top, b, a))
                tris.add(Triple(bot, a, b))
            }
            val bounds = BoundingBox(Vector3(0f, 0f, 0f), Vector3(radius, height, radius))
            val desc = RawMeshDescriptorBuilder().use { b ->
                b
                    .streamLayout(RawMeshStreamLayout(0, 0, 16))
                    .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.POSITION, MeshVertexAttributeType.FLOAT3, false, 0, 0))
                    .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.COLOR, MeshVertexAttributeType.UBYTE4, true, 12, 0))
                    .vertexCount(24)
                    .indexCount(24)
                    .indexType(MeshIndexSizeType.UNSIGNED_INT)
                    .isDynamic(false)
                    .boundingBox(bounds)
                    .addSubMesh(0, 24, 0, "crystal_sub", com.pico.spatial.core.ecs.resource.PrimitiveType.TRIANGLES)
                    .build()
            }
            val lightDir = Vec3f(-0.35f, 0.72f, 0.60f).normalized()
            val raw = RawMesh.create(desc)
            raw.populateVertexBuffer(0) { buffer ->
                buffer.order(ByteOrder.nativeOrder())
                for ((a, b, c) in tris) {
                    val n = (b - a).cross(c - a).normalized()
                    val lum = (0.52f + 0.48f * n.dot(lightDir).coerceAtLeast(0f)).coerceIn(0.45f, 1.0f)
                    val ch = (lum * 255f).toInt().coerceIn(0, 255).toByte()
                    for (p in listOf(a, b, c)) {
                        buffer.putFloat(p.x); buffer.putFloat(p.y); buffer.putFloat(p.z)
                        buffer.put(ch); buffer.put(ch); buffer.put(255.toByte()); buffer.put(255.toByte())
                    }
                }
                true
            }
            raw.populateIndicesBuffer { buffer ->
                buffer.order(ByteOrder.nativeOrder())
                for (i in 0 until 24) buffer.putInt(i)
                true
            }
            return MeshResource.createWithRawMesh(raw, "pal3d_diamond_crystal")
        }

        /**
         * Pure-Kotlin helper generating the 12 floating orbital pigment swatches for a given
         * mood theme (`0..5`) and tone modifier (`0=Deep, 1=Vivid, 2=Pastel`).
         */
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

        private fun lookRotationZ(forwardZ: Vec3f): Quat {
            val f = forwardZ.normalized()
            val up = Vec3f(0f, 1f, 0f)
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
