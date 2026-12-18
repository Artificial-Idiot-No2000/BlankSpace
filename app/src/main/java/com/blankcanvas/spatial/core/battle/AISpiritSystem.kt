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
    private var needsTarget = true
    var hitCount: Int = 0
        private set
    var stunRemainingSec: Float = 0f
        private set
    var paintCooldownSec: Float = 0.6f
        private set
    var flashRemainingSec: Float = 0f
        private set
    var fleeing=0f
        private set
    val visiblePosition:Vec3f get() {
        val bob=when {
            isStunned -> sin(bobPhase*3.1f)*.027f-.064f
            flashRemainingSec>0f -> .075f+.085f*sin(PI.toFloat()*flashRemainingSec/.16f)
            fleeing>0f -> .125f+.037f*sin(bobPhase*2f)
            else -> abs(sin(bobPhase))*.105f
        }
        return position+Vec3f(if(isStunned) sin(bobPhase*4f)*.041f else 0f,bob,0f)
    }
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
        if(hitCount==2) { fleeing=.54f; needsTarget=true }
        if (hitCount >= HITS_TO_BURST) {
            fleeing=0f
            hitCount = 0
            stunRemainingSec = STUN_DURATION_SEC
            needsTarget = true
            paintCooldownSec = paintCooldownSec.coerceAtLeast(.55f)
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
        elapsedSec: Float = dt,
        pace:Float=1f,
    ): Vec3f? {
        bobPhase += dt * 4.5f
        if (flashRemainingSec > 0f) {
            flashRemainingSec = (flashRemainingSec - dt).coerceAtLeast(0f)
        }
        if (stunRemainingSec > 0f) {
            stunRemainingSec = (stunRemainingSec - elapsedSec).coerceAtLeast(0f)
            if(stunRemainingSec==0f) fleeing=.58f
            return null
        }

        fleeing=(fleeing-dt).coerceAtLeast(0f)
        if (needsTarget) {
            target = pickNextTarget() ?: return null
            needsTarget = false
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
        // Stay by the chosen patch until the next splash. Do not retarget every frame on arrival.
        if (dist >= 0.25f) {
            val step = (difficulty.moveSpeedMps * dt * pace * (if(fleeing>0f) 1.58f else 1f)).coerceAtMost(dist)
            position = position + delta.normalized() * step
        }

        paintCooldownSec -= elapsedSec*pace
        if (paintCooldownSec <= 0f) {
            val jitter = 0.85f + random.nextFloat() * 0.30f
            paintCooldownSec = difficulty.paintIntervalSec * jitter
            needsTarget = true
            return target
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
        var squash: Float = 1f,
        var hidden: Boolean = false,
    )

    private val spirits = ArrayList<SpiritVisual>()
    private val entityIdToSpiritId = HashMap<Long, String>()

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

        // The SDK can release a local mesh when its last entity is destroyed.
        // Share within one match only, never retain a handle across clearSpirits().
        val orbMesh = MeshResource.createSphere(0.16f)
        val haloMesh = MeshResource.createTorus(0.24f, 0.21f)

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
            val center = visual.agent.visiblePosition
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
        if(visual.agent.isStunned) return null
        val burst = visual.agent.registerPlayerHit()
        val pos = visual.agent.visiblePosition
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
        eye: Vec3f,
        forward: Vec3f,
        elapsedSec: Float = dt,
        economy: Boolean = false,
        pace:Float=1f,
        challenge: () -> Vec3f? = { null },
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
                elapsedSec = elapsedSec,
                pace = pace,
                pickNextTarget = {
                    challenge() ?: run {
                        var target = paintEngine.pickAiPaintTarget()
                        // Allow one retry if both spirits were going to the same patch.
                        if (target != null && spirits.size > 1) {
                            val other = if (visual === spirits.first()) spirits.last() else spirits.first()
                            if ((other.agent.target - target).length() < .60f) {
                                target = paintEngine.pickAiPaintTarget() ?: target
                            }
                        }
                        target
                    }
                },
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
            val pos = agent.visiblePosition
            // Keep simulation, painting and hit detection live. Hide only when the entire
            // spirit is well behind the eye plane, including a margin for head movement.
            val behind = (pos - eye).dot(forward) < if (visual.hidden) -0.5f else -0.75f
            if (behind != visual.hidden) {
                if (behind) rootEntity.removeChild(visual.container) else rootEntity.addChild(visual.container)
                visual.hidden = behind
            }
            hudStates.add(agent.toHudState())
            if (behind) continue
            val squashScale=when {
                agent.isStunned -> if(economy) 1.24f else 1.23f+.047f*sin(agent.bobPhase*3.1f)
                agent.flashRemainingSec>0f -> 1f+.26f*agent.flashRemainingSec/.16f
                agent.fleeing>0f -> .82f
                economy -> 1f
                else -> 1f+.08f*cos(agent.bobPhase*2f)
            }
            visual.container.components[TransformComponent::class.java]?.apply {
                position=Vector3(pos.x,pos.y,pos.z)
            }
            if (squashScale != visual.squash) {
                visual.bodyEntity.components[TransformComponent::class.java]?.apply {
                    setScaleVector(Vector3(squashScale, 2.0f - squashScale, squashScale))
                    visual.squash = squashScale
                }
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

        }

        return hudStates
    }

    fun destroy() {
        clearSpirits()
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
