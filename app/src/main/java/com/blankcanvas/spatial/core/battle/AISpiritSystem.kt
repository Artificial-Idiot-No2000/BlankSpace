package com.blankcanvas.spatial.core.battle

import com.blankcanvas.spatial.core.mesh.PaintColor
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.paint.BrushSize
import com.blankcanvas.spatial.core.paint.BrushType
import com.blankcanvas.spatial.core.paint.PaintOwner
import com.blankcanvas.spatial.core.paint.VertexPaintEngine
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Pure Kotlin AI Spirit simulation unit so patrol, painting, 3-hit Paint Burst stun,
 * and recovery logic are 100% unit-testable without native 3D entities.
 */
class AiSpiritAgent(
    val id: String,
    val label: String,
    initialPosition: Vec3f,
) {
    var position: Vec3f = initialPosition
        private set
    var target: Vec3f = initialPosition
        private set
    var hitCount: Int = 0
        private set
    var stunRemainingSec: Float = 0f
        private set
    var paintCooldownSec: Float = 0.6f
        private set
    var flashRemainingSec: Float = 0f
        private set
    var bobPhase: Float = 0f
        private set

    val isStunned: Boolean
        get() = stunRemainingSec > 0f

    fun toHudState(): AiSpiritHudState = AiSpiritHudState(
        id = id,
        label = label,
        hitCount = hitCount,
        maxHitsToBurst = HITS_TO_BURST,
        isStunned = isStunned,
        stunRemainingSec = stunRemainingSec,
        position = position,
    )

    /**
     * Registers a direct player paint hit on this spirit.
     * Returns `true` when the 3rd hit triggers **Paint Burst (颜料爆裂)**!
     */
    fun registerPlayerHit(): Boolean {
        if (isStunned) return false
        hitCount++
        flashRemainingSec = 0.16f
        if (hitCount >= HITS_TO_BURST) {
            hitCount = 0
            stunRemainingSec = STUN_DURATION_SEC
            return true
        }
        return false
    }

    /**
     * Advances movement, bouncing, stun countdown, and paint attack cadence.
     * Returns a paint impact position whenever the spirit sprays enemy paint this frame.
     */
    fun update(
        dt: Float,
        difficulty: BattleDifficulty,
        pickNextTarget: () -> Vec3f?,
        random: Random,
        roomMin: Vec3f = Vec3f(-2.25f, 0.32f, -2.25f),
        roomMax: Vec3f = Vec3f(2.25f, 2.15f, 2.25f),
    ): Vec3f? {
        bobPhase += dt * 4.5f
        if (flashRemainingSec > 0f) {
            flashRemainingSec = (flashRemainingSec - dt).coerceAtLeast(0f)
        }
        if (stunRemainingSec > 0f) {
            stunRemainingSec = (stunRemainingSec - dt).coerceAtLeast(0f)
            return null
        }

        // Move smoothly toward current surface target constrained inside actual scanned room bounds
        val minX = roomMin.x.coerceAtMost(roomMax.x - 0.2f)
        val maxX = roomMax.x
        val minY = roomMin.y.coerceIn(0.32f, 1.50f)
        val maxY = roomMax.y.coerceIn(minY + 0.3f, 2.25f)
        val minZ = roomMin.z.coerceAtMost(roomMax.z - 0.2f)
        val maxZ = roomMax.z
        val desired = Vec3f(
            target.x.coerceIn(minX, maxX),
            target.y.coerceIn(minY, maxY),
            target.z.coerceIn(minZ, maxZ),
        )
        val delta = desired - position
        val dist = delta.length()
        if (dist < 0.25f) {
            pickNextTarget()?.let { target = it }
        } else {
            val step = (difficulty.moveSpeedMps * dt).coerceAtMost(dist)
            position = position + delta.normalized() * step
        }

        paintCooldownSec -= dt
        if (paintCooldownSec <= 0f) {
            val jitter = 0.85f + random.nextFloat() * 0.30f
            paintCooldownSec = difficulty.paintIntervalSec * jitter
            val sprayTarget = target
            pickNextTarget()?.let { target = it }
            return sprayTarget
        }
        return null
    }

    companion object {
        const val HITS_TO_BURST = 3
        const val STUN_DURATION_SEC = 3.0f
        const val HIT_RADIUS_METERS = 0.28f
        const val BURST_PAINT_RADIUS_METERS = 0.88f
    }
}

/**
 * 3D ECS controller managing glowing AI Paint Spirits inside BlankCanvas's Full Space Stage:
 * - Spawns 1–2 neon slime/orb spirits with emissive bodies + floating halo rings + `ObjectAudioComponent`
 * - Patrols & bounces across room meshes, painting enemy turf
 * - Detects direct player hits (by entity ID OR ray-sphere hit test) and triggers the
 *   3-hit **Paint Burst** stun + massive player-color splat!
 */
class AISpiritSystem(
    private val paintEngine: VertexPaintEngine,
    private val random: Random = Random.Default,
) {
    val rootEntity: Entity = Entity().apply { setName("AiSpiritRoot") }

    private data class SpiritVisual(
        val agent: AiSpiritAgent,
        val container: Entity,
        val bodyEntity: ModelEntity,
        val haloEntity: ModelEntity,
        val bodyMaterial: UnlitMaterial,
        val haloMaterial: UnlitMaterial,
        var lastTintMode: Int = -1,
    )

    private val spirits = ArrayList<SpiritVisual>()
    private val entityIdToSpiritId = HashMap<Long, String>()

    private var sharedOrbMesh: MeshResource? = null
    private var sharedHaloMesh: MeshResource? = null
    private var cachedRoomMin: Vec3f = Vec3f(-2.25f, 0.32f, -2.25f)
    private var cachedRoomMax: Vec3f = Vec3f(2.25f, 2.15f, 2.25f)

    private var currentAiColor: PaintColor = PaintColor.fromArgb(0xFFFF2E93.toInt())
    private var currentPlayerColor: PaintColor = PaintColor.fromArgb(0xFF00D2FF.toInt())

    fun spawnSpirits(
        count: Int,
        aiColor: PaintColor,
        playerColor: PaintColor,
        userOrigin: Vec3f = Vec3f(0f, 1.45f, 0f),
        userForward: Vec3f = Vec3f(0f, 0f, -1f),
    ) {
        clearSpirits()
        currentAiColor = aiColor
        currentPlayerColor = playerColor

        val orbMesh = sharedOrbMesh ?: MeshResource.createSphere(0.16f).also { sharedOrbMesh = it }
        val haloMesh = sharedHaloMesh ?: MeshResource.createTorus(0.24f, 0.21f).also { sharedHaloMesh = it }

        val worldBounds = paintEngine.computeWorldBounds()
        cachedRoomMin = if (worldBounds != null) {
            Vec3f(
                (worldBounds.first.x + 0.35f).coerceIn(-4.2f, -0.5f),
                (worldBounds.first.y + 0.35f).coerceIn(0.32f, 1.2f),
                (worldBounds.first.z + 0.35f).coerceIn(-4.2f, -0.5f),
            )
        } else {
            Vec3f(-2.25f, 0.32f, -2.25f)
        }
        cachedRoomMax = if (worldBounds != null) {
            Vec3f(
                (worldBounds.second.x - 0.35f).coerceIn(0.5f, 4.2f),
                (worldBounds.second.y - 0.35f).coerceIn(1.5f, 2.25f),
                (worldBounds.second.z - 0.35f).coerceIn(0.5f, 4.2f),
            )
        } else {
            Vec3f(2.25f, 2.15f, 2.25f)
        }

        val spawnPoints = computeSafeSpawnPoints(userOrigin, userForward)

        val actualCount = count.coerceIn(1, 2)
        for (i in 0 until actualCount) {
            val id = "spirit_${i + 1}"
            val label = "颜料精灵 #${i + 1}"
            val startPos = spawnPoints[i % spawnPoints.size]
            val agent = AiSpiritAgent(id, label, startPos)

            // Unlit neon material eliminates heavy PBR IBL shader stalls while popping cleanly on white canvas
            val bodyMat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
                setBaseColor(aiColor.toColor4())
                setApplyToneMapping(false)
            }
            val haloMat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
                setBaseColor(Color4.WHITE)
                setApplyToneMapping(false)
            }

            // Pure visual ECS entities — analytical raycastSpirit() handles 100% of hits in <1µs
            // without incurring per-frame native physics broadphase overhead on moving colliders.
            val container = Entity().apply {
                setName("SpiritContainer_$id")
                components.set(
                    TransformComponent().apply {
                        position = Vector3(startPos.x, startPos.y, startPos.z)
                    },
                )
            }

            val bodyEntity = ModelEntity(orbMesh, bodyMat).apply {
                setName("SpiritOrb_$id")
                components.set(TransformComponent())
            }

            val haloEntity = ModelEntity(haloMesh, haloMat).apply {
                setName("SpiritHalo_$id")
            }

            container.addChild(bodyEntity)
            container.addChild(haloEntity)
            rootEntity.addChild(container)

            entityIdToSpiritId[bodyEntity.id] = id
            entityIdToSpiritId[container.id] = id
            spirits.add(SpiritVisual(agent, container, bodyEntity, haloEntity, bodyMat, haloMat))
        }
    }

    fun clearSpirits() {
        for (visual in spirits) {
            runCatching { visual.container.destroy() }
        }
        spirits.clear()
        entityIdToSpiritId.clear()
    }

    fun resolveSpiritId(entity: Entity?): String? {
        if (entity == null) return null
        return entityIdToSpiritId[entity.id]
    }

    /**
     * Checks if a world-space ray `(origin, dir)` hits any active AI Spirit sphere.
     * Returns the hit spirit's ID and world center if hit.
     */
    fun raycastSpirit(origin: Vec3f, direction: Vec3f, maxDistance: Float = 10f): Pair<String, Vec3f>? {
        val dir = direction.normalized()
        var bestDist = maxDistance
        var best: Pair<String, Vec3f>? = null

        for (visual in spirits) {
            val center = visual.agent.position
            val oc = origin - center
            val b = oc.dot(dir)
            val r = AiSpiritAgent.HIT_RADIUS_METERS + 0.06f
            val c = oc.dot(oc) - r * r
            val disc = b * b - c
            if (disc >= 0f) {
                val t = -b - sqrt(disc)
                if (t in 0.05f..bestDist) {
                    bestDist = t
                    best = visual.agent.id to center
                }
            }
        }
        return best
    }

    /**
     * Applies a direct hit to spirit [spiritId].
     * Returns `Pair(worldPos, didTriggerBurst)`.
     */
    fun hitSpirit(spiritId: String, paintLegacyVertexBurst: Boolean = false): Pair<Vec3f, Boolean>? {
        val visual = spirits.firstOrNull { it.agent.id == spiritId } ?: return null
        val burst = visual.agent.registerPlayerHit()
        val pos = visual.agent.position
        if (burst && paintLegacyVertexBurst) {
            paintEngine.paintBurst(
                center = pos,
                radiusMeters = AiSpiritAgent.BURST_PAINT_RADIUS_METERS,
                color = currentPlayerColor,
                owner = PaintOwner.PLAYER,
            )
        }
        return pos to burst
    }

    /**
     * Advances all active AI spirits inside the real scanned room bounds and invokes
     * [onEnemyPaintSplash] whenever a spirit splatters enemy turf.
     */
    fun update(
        dt: Float,
        difficulty: BattleDifficulty,
        useFineSurfaceCanvas: Boolean = true,
        onEnemyPaintSplash: (Vec3f, PaintColor) -> Unit,
    ): List<AiSpiritHudState> {
        val hudStates = ArrayList<AiSpiritHudState>(spirits.size)
        val roomMin = cachedRoomMin
        val roomMax = cachedRoomMax

        for (visual in spirits) {
            val agent = visual.agent
            val sprayPos = agent.update(
                dt = dt,
                difficulty = difficulty,
                pickNextTarget = { paintEngine.pickAiPaintTarget() },
                random = random,
                roomMin = roomMin,
                roomMax = roomMax,
            )

            if (sprayPos != null) {
                if (!useFineSurfaceCanvas) {
                    paintEngine.paintAtPoint(
                        impactPos = sprayPos,
                        brushSize = BrushSize.MEDIUM,
                        brushType = BrushType.SCATTER,
                        color = currentAiColor,
                        owner = PaintOwner.AI,
                        radiusMultiplier = difficulty.paintRadiusMeters / BrushSize.MEDIUM.radiusMeters,
                    )
                }
                onEnemyPaintSplash(sprayPos, currentAiColor)
            }

            // Animate bouncing slime/orb + wobble when stunned + flash on hit
            val pos = agent.position
            val bounceY = if (agent.isStunned) {
                sin(agent.bobPhase * 3.5f) * 0.03f
            } else {
                abs(sin(agent.bobPhase)) * 0.14f
            }
            val squashScale = if (agent.isStunned) {
                0.76f + 0.08f * sin(agent.bobPhase * 4f)
            } else {
                1.0f + 0.08f * cos(agent.bobPhase * 2f)
            }
            val wobbleX = if (agent.isStunned) sin(agent.bobPhase * 6f) * 0.05f else 0f

            visual.container.components[TransformComponent::class.java]?.apply {
                position = Vector3(pos.x + wobbleX, pos.y + bounceY, pos.z)
            }
            visual.bodyEntity.components[TransformComponent::class.java]?.apply {
                setScaleVector(Vector3(squashScale, 2.0f - squashScale, squashScale))
            }

            // Update visual tint only on state transitions (avoids redundant 60Hz JNI material updates)
            val tintMode = when {
                agent.flashRemainingSec > 0f -> 1
                agent.isStunned -> 2
                else -> 0
            }
            if (tintMode != visual.lastTintMode) {
                visual.lastTintMode = tintMode
                val activeTint = when (tintMode) {
                    1 -> Color4.WHITE
                    2 -> currentPlayerColor.toColor4(0.9f)
                    else -> currentAiColor.toColor4()
                }
                visual.bodyMaterial.setBaseColor(activeTint)
                visual.haloMaterial.setBaseColor(
                    if (tintMode == 2) currentPlayerColor.toColor4() else Color4.WHITE,
                )
            }

            hudStates.add(agent.toHudState())
        }

        return hudStates
    }

    fun destroy() {
        clearSpirits()
        runCatching { sharedOrbMesh?.close() }
        runCatching { sharedHaloMesh?.close() }
        sharedOrbMesh = null
        sharedHaloMesh = null
    }

    /**
     * Computes room-safe spawn points dynamically in front of the user using actual scanned mesh
     * raycasts so AI Spirits never spawn behind walls or outside small physical rooms.
     */
    private fun computeSafeSpawnPoints(userOrigin: Vec3f, userForward: Vec3f): List<Vec3f> {
        val horizFwd = Vec3f(userForward.x, 0f, userForward.z).let {
            if (it.lengthSquared() > 1e-4f) it.normalized() else Vec3f(0f, 0f, -1f)
        }
        val spawnY = (userOrigin.y - 0.12f).coerceIn(0.95f, 1.50f)
        val yawAnglesRad = listOf(-0.38f, 0.38f)

        return yawAnglesRad.map { yaw ->
            val cosY = cos(yaw)
            val sinY = sin(yaw)
            val dir = Vec3f(
                horizFwd.x * cosY - horizFwd.z * sinY,
                0f,
                horizFwd.x * sinY + horizFwd.z * cosY,
            ).normalized()

            val hit = paintEngine.raycast(
                origin = Vec3f(userOrigin.x, spawnY, userOrigin.z),
                direction = dir,
                maxDistance = 4.5f,
            )
            val safeDist = if (hit != null) {
                (hit.distance * 0.58f).coerceIn(0.75f, 1.85f)
            } else {
                1.45f
            }
            Vec3f(
                userOrigin.x + dir.x * safeDist,
                spawnY,
                userOrigin.z + dir.z * safeDist,
            )
        }
    }

    private fun PaintColor.toColor4(intensity: Float = 1f): Color4 =
        Color4(
            (r * intensity).coerceIn(0f, 1f),
            (g * intensity).coerceIn(0f, 1f),
            (b * intensity).coerceIn(0f, 1f),
            a,
        )
}
