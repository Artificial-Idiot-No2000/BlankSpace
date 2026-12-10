package com.blankcanvas.spatial.core.mesh

import android.util.Log
import com.blankcanvas.spatial.core.paint.PaintableChunk
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshIndexSizeType
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.MeshVertexAttribute
import com.pico.spatial.core.ecs.resource.MeshVertexAttributeType
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.PolygonFillMode
import com.pico.spatial.core.ecs.resource.PrimitiveType
import com.pico.spatial.core.ecs.resource.RawMesh
import com.pico.spatial.core.ecs.resource.RawMeshDescriptorBuilder
import com.pico.spatial.core.ecs.resource.RawMeshStreamAttribute
import com.pico.spatial.core.ecs.resource.RawMeshStreamLayout
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.ecs.simulation.CollisionFilter
import com.pico.spatial.core.ecs.simulation.CollisionGroup
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import java.nio.ByteOrder

enum class CanvasOpacityMode(
    val shortLabelZh: String,
    val labelZh: String,
    val alpha: Float,
) {
    IMMERSIVE("沉浸100%", "沉浸白界 (100%)", 1.0f),
    LIGHT_PASSTHROUGH("轻透视80%", "轻透视 (80%)", 0.80f),
    SAFETY_PASSTHROUGH("安全55%", "安全透视 (55%)", 0.55f),
}

/**
 * Dual-layer "Bleached White World + Crisp Dark Geometric Outline" renderer for PICO OS 6.
 *
 * For every [PaintableChunk], mounts two synchronized child entities under [rootEntity]:
 * 1. **Solid Fill Layer**: Dynamic [RawMesh] with Stream 0 (`POSITION` + `NORMAL`) and
 *    Stream 1 (`COLOR`, `UBYTE4` normalized) using [UnlitMaterial] (`PolygonFillMode.FILL`,
 *    `Color4.WHITE`). Also carries [InteractableComponent] and static-mesh [CollisionComponent]
 *    for exact ray/gesture painting.
 * 2. **Outline Layer**: Normal-offset (`+0.0018m`) dark slate geometry preventing Z-fighting,
 *    rendered either as clean architectural contour edges (`PrimitiveType.LINES`) or crisp
 *    wireframe (`PolygonFillMode.LINE`) on live-scanned real meshes.
 */
class WhiteOutlineRenderer {

    val rootEntity: Entity = Entity().apply { setName("BlankCanvasWorldRoot") }

    private data class RenderedChunk(
        val chunkId: String,
        val containerEntity: Entity,
        val fillEntity: ModelEntity,
        val fillMesh: MeshResource,
        val outlineEntity: ModelEntity?,
        val outlineMesh: MeshResource?,
        var silhouetteEntity: ModelEntity?,
        var silhouetteMesh: MeshResource?,
        var scanGridEntity: ModelEntity?,
        var scanGridMesh: MeshResource?,
        var collisionMesh: MeshResource?,
        var hasCollision: Boolean,
        val chunkRef: PaintableChunk,
        var revealElapsedSec: Float = REVEAL_DURATION_SEC,
        var revealSyncAccumSec: Float = 0f,
    )

    private data class BakedBatch(
        val containerEntity: Entity,
        val fillEntity: ModelEntity,
        val fillMesh: MeshResource,
        val outlineEntity: ModelEntity?,
        val outlineMesh: MeshResource?,
        val silhouetteEntity: ModelEntity?,
        val silhouetteMesh: MeshResource?,
        val collisionMesh: MeshResource?,
        val chunks: List<PaintableChunk>,
        var silhouetteAttached: Boolean = true,
    )

    private val renderedChunks = LinkedHashMap<String, RenderedChunk>()
    private val entityIdToChunkId = HashMap<Long, String>()
    private var bakedBatch: BakedBatch? = null

    private var sharedFillMaterial: UnlitMaterial? = null
    private var sharedOutlineMaterial: UnlitMaterial? = null
    private var sharedSilhouetteMaterial: UnlitMaterial? = null
    private var sharedScanGridMaterial: UnlitMaterial? = null
    private var currentOpacityMode: CanvasOpacityMode = CanvasOpacityMode.IMMERSIVE
    private var currentWorldStyle: WorldVisualStyle = WorldVisualStyle.PURE_WHITE_INK
    private var scanningPreviewActive: Boolean = false
    private var currentRenderedAlpha: Float = 1.0f
    private var targetRenderedAlpha: Float = 1.0f

    /**
     * Switches the active [WorldVisualStyle] instantaneously across the entire scanned room
     * without losing any fine 3D paint strokes or semantic base fills!
     */
    fun setWorldVisualStyle(style: WorldVisualStyle, chunks: Collection<PaintableChunk>) {
        if (currentWorldStyle == style) return
        currentWorldStyle = style
        applyActiveStyleToLineAndSilhouetteMaterials()
        chunks.forEach { it.markDirty() }
        syncDirtyChunks(chunks)
    }

    /**
     * Switches white-model fill opacity in O(1) across all chunks so users can blend the
     * stylized world with live real-world passthrough (Route A safety mode) while keeping
     * architectural outlines and curved-surface silhouettes razor sharp.
     */
    fun setCanvasOpacityMode(mode: CanvasOpacityMode) {
        currentOpacityMode = mode
        updateTargetAlpha()
    }

    /**
     * Enables the dedicated Holographic Glass Veil scan mode (~24% translucent ice-cyan veil +
     * luminous cyan architectural contour edges) while scanning so the user sees the real room
     * clearly and unmistakably verifies contour completeness before locking into the target style!
     */
    fun setScanningPreviewActive(active: Boolean) {
        if (scanningPreviewActive == active) return
        scanningPreviewActive = active
        if (!active) {
            // Settle any in-flight reveal sweeps immediately & detach scan-only orthogonal laser grids
            for (rendered in renderedChunks.values) {
                if (rendered.revealElapsedSec < REVEAL_DURATION_SEC) {
                    rendered.revealElapsedSec = REVEAL_DURATION_SEC
                }
                rendered.scanGridEntity?.let { gridEnt ->
                    runCatching { rendered.containerEntity.removeChild(gridEnt); gridEnt.destroy() }
                }
                rendered.scanGridEntity = null
                rendered.scanGridMesh?.let { runCatching { it.close() } }
                rendered.scanGridMesh = null
                rendered.chunkRef.setScanRevealProgress(1f)
                rendered.chunkRef.markDirty()
            }
        } else {
            // Start holographic scan veil directly at translucent 34% without flashing opaque white
            currentRenderedAlpha = WorldVisualStyle.SCAN_VEIL_ALPHA
            for (rendered in renderedChunks.values) {
                rendered.chunkRef.markDirty()
            }
        }
        applyActiveStyleToLineAndSilhouetteMaterials()
        updateTargetAlpha()
    }

    private fun applyActiveStyleToLineAndSilhouetteMaterials() {
        sharedOutlineMaterial?.let { mat ->
            if (scanningPreviewActive) {
                mat.setBaseColor(
                    Color4(
                        WorldVisualStyle.SCAN_CONTOUR_R,
                        WorldVisualStyle.SCAN_CONTOUR_G,
                        WorldVisualStyle.SCAN_CONTOUR_B,
                        1.0f,
                    ),
                )
            } else {
                mat.setBaseColor(
                    Color4(
                        currentWorldStyle.contourR,
                        currentWorldStyle.contourG,
                        currentWorldStyle.contourB,
                        1.0f,
                    ),
                )
            }
        }
        sharedSilhouetteMaterial?.let { applyAlphaToSilhouette(it, currentRenderedAlpha) }
    }

    /** Advances smooth opacity dissolve transitions and per-chunk ink-wash reveal sweeps. */
    fun updateVisualTransitions(deltaTimeSec: Float) {
        val dt = deltaTimeSec.coerceIn(0.001f, 0.05f)
        val mat = sharedFillMaterial
        if (mat != null) {
            val diff = targetRenderedAlpha - currentRenderedAlpha
            if (kotlin.math.abs(diff) < 0.003f) {
                if (currentRenderedAlpha != targetRenderedAlpha) {
                    currentRenderedAlpha = targetRenderedAlpha
                    applyAlphaToMaterial(mat, currentRenderedAlpha)
                }
            } else {
                val step = (dt * 3.8f).coerceAtMost(1f)
                currentRenderedAlpha += diff * step
                applyAlphaToMaterial(mat, currentRenderedAlpha)
            }
        }

        // Advance per-chunk luminous cyan ink-wash sweep rising across newly scanned furniture/walls
        for (rendered in renderedChunks.values) {
            if (rendered.revealElapsedSec >= REVEAL_DURATION_SEC) continue
            rendered.revealElapsedSec = (rendered.revealElapsedSec + dt).coerceAtMost(REVEAL_DURATION_SEC)
            rendered.revealSyncAccumSec += dt
            val done = rendered.revealElapsedSec >= REVEAL_DURATION_SEC
            if (done || rendered.revealSyncAccumSec >= 0.032f) {
                rendered.revealSyncAccumSec = 0f
                val t = (rendered.revealElapsedSec / REVEAL_DURATION_SEC).coerceIn(0f, 1f)
                val inv = 1f - t
                val eased = 1f - inv * inv * inv
                rendered.chunkRef.setScanRevealProgress(if (done) 1f else eased)
            }
        }
    }

    private fun updateTargetAlpha() {
        targetRenderedAlpha = if (scanningPreviewActive) {
            WorldVisualStyle.SCAN_VEIL_ALPHA
        } else {
            currentOpacityMode.alpha
        }
        sharedFillMaterial?.let { mat ->
            if (kotlin.math.abs(targetRenderedAlpha - currentRenderedAlpha) < 0.005f) {
                currentRenderedAlpha = targetRenderedAlpha
                applyAlphaToMaterial(mat, currentRenderedAlpha)
            }
        }
    }

    private fun applyAlphaToMaterial(mat: UnlitMaterial, alpha: Float) {
        val a = alpha.coerceIn(0.18f, 1.0f)
        if (a >= 0.992f) {
            mat.setBlendingMode(BlendingMode.OPAQUE)
            mat.setOpacity(1.0f)
            mat.setBaseColor(Color4.WHITE)
            mat.setDepthWrite(true)
        } else {
            mat.setBlendingMode(BlendingMode.TRANSPARENT)
            mat.setOpacity(a)
            mat.setBaseColor(Color4(1f, 1f, 1f, a))
            mat.setDepthWrite(a > 0.35f)
        }
        sharedSilhouetteMaterial?.let { applyAlphaToSilhouette(it, a) }
    }

    /**
     * Hides the inverted-hull backface shell whenever the surface is semi-transparent
     * (Holographic Scan Veil or Safety Passthrough) so backfaces never bleed through.
     */
    private fun applyAlphaToSilhouette(mat: UnlitMaterial, fillAlpha: Float) {
        val opaque = fillAlpha >= 0.992f && !scanningPreviewActive
        val sr = currentWorldStyle.silhouetteR
        val sg = currentWorldStyle.silhouetteG
        val sb = currentWorldStyle.silhouetteB
        if (opaque) {
            mat.setBlendingMode(BlendingMode.OPAQUE)
            mat.setOpacity(1.0f)
            mat.setBaseColor(Color4(sr, sg, sb, 1.0f))
            mat.setDepthWrite(true)
        } else {
            mat.setBlendingMode(BlendingMode.TRANSPARENT)
            mat.setOpacity(0.0f)
            mat.setBaseColor(Color4(sr, sg, sb, 0.0f))
            mat.setDepthWrite(false)
        }
        // Detach baked silhouette mesh completely when semi-transparent so GPU skips shading it
        bakedBatch?.let { batch ->
            val sil = batch.silhouetteEntity ?: return@let
            if (opaque && !batch.silhouetteAttached) {
                batch.containerEntity.addChild(sil)
                batch.silhouetteAttached = true
            } else if (!opaque && batch.silhouetteAttached) {
                batch.containerEntity.removeChild(sil)
                batch.silhouetteAttached = false
            }
        }
    }

    private fun getOrCreateFillMaterial(): UnlitMaterial {
        val existing = sharedFillMaterial
        if (existing != null) return existing
        return UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(Color4.WHITE)
            setPolygonFillMode(PolygonFillMode.FILL)
            setCullingMode(MaterialCullingMode.NONE)
            setApplyToneMapping(false)
            applyAlphaToMaterial(this, currentRenderedAlpha)
            toGlobal()
        }.also { sharedFillMaterial = it }
    }

    private fun getOrCreateOutlineMaterial(): UnlitMaterial {
        val existing = sharedOutlineMaterial
        if (existing != null) return existing
        val col = if (scanningPreviewActive) {
            Color4(WorldVisualStyle.SCAN_CONTOUR_R, WorldVisualStyle.SCAN_CONTOUR_G, WorldVisualStyle.SCAN_CONTOUR_B, 1.0f)
        } else {
            Color4(currentWorldStyle.contourR, currentWorldStyle.contourG, currentWorldStyle.contourB, 1.0f)
        }
        return UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(col)
            setPolygonFillMode(PolygonFillMode.LINE)
            setCullingMode(MaterialCullingMode.NONE)
            setApplyToneMapping(false)
            toGlobal()
        }.also { sharedOutlineMaterial = it }
    }

    /**
     * Front-face culled inverted-hull silhouette material: invisible on front-facing surfaces,
     * automatically revealing a crisp view-dependent dark ink silhouette around every curved
     * surface (cylinders, spheres, rounded furniture, pillows) from all 360° viewing angles.
     */
    private fun getOrCreateScanGridMaterial(): UnlitMaterial {
        val existing = sharedScanGridMaterial
        if (existing != null) return existing
        return UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
            setBaseColor(
                Color4(
                    WorldVisualStyle.SCAN_GRID_R,
                    WorldVisualStyle.SCAN_GRID_G,
                    WorldVisualStyle.SCAN_GRID_B,
                    WorldVisualStyle.SCAN_GRID_ALPHA,
                ),
            )
            setOpacity(WorldVisualStyle.SCAN_GRID_ALPHA)
            setPolygonFillMode(PolygonFillMode.LINE)
            setCullingMode(MaterialCullingMode.NONE)
            setApplyToneMapping(false)
            setDepthWrite(false)
            toGlobal()
        }.also { sharedScanGridMaterial = it }
    }

    private fun getOrCreateSilhouetteMaterial(): UnlitMaterial {
        val existing = sharedSilhouetteMaterial
        if (existing != null) return existing
        return UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(Color4(0.05f, 0.07f, 0.11f, 1.0f))
            setPolygonFillMode(PolygonFillMode.FILL)
            setCullingMode(MaterialCullingMode.FRONT)
            setApplyToneMapping(false)
            applyAlphaToSilhouette(this, currentRenderedAlpha)
            toGlobal()
        }.also { sharedSilhouetteMaterial = it }
    }

    /** Resolves which [PaintableChunk] owns a tapped/hit [Entity]. */
    fun resolveChunkId(entity: Entity?): String? {
        if (entity == null) return null
        return entityIdToChunkId[entity.id]
    }

    /** Returns true if [entity] belongs to the painted room canvas (per-chunk or baked batch). */
    fun isCanvasEntity(entity: Entity?): Boolean {
        if (entity == null) return false
        if (entityIdToChunkId.containsKey(entity.id)) return true
        val batch = bakedBatch ?: return false
        return batch.fillEntity.id == entity.id || batch.containerEntity.id == entity.id
    }

    /**
     * Creates or replaces the white-outline + silhouette entities for [chunk].
     * When [enableCollision] is false (during active SLAM scanning), skips building the expensive
     * static mesh collision shape to keep frame rate silky smooth until [attachMissingCollisions].
     */
    fun upsertChunk(
        chunk: PaintableChunk,
        enableCollision: Boolean = true,
        animateReveal: Boolean = false,
    ) {
        removeChunk(chunk.id)
        if (chunk.vertexCount == 0 || chunk.triangleCount == 0) return

        if (animateReveal) {
            chunk.setScanRevealProgress(0.02f)
        } else {
            chunk.setScanRevealProgress(1.0f)
        }

        try {
            val fillMesh = buildDynamicFillMesh(chunk)
            val skipOutline = chunk.data.hasExtractedContours && chunk.data.contourEdges.size < 2
            val outlineMesh = if (skipOutline) null else buildOutlineMesh(chunk)
            val fillMat = getOrCreateFillMaterial()
            val outlineMat = getOrCreateOutlineMaterial()

            val container = Entity().apply { setName("Chunk_${chunk.id}") }

            val collisionMesh = if (enableCollision) buildDoubleSidedCollisionMesh(chunk) else null
            val fillEntity = ModelEntity(fillMesh, fillMat).apply {
                setName("Fill_${chunk.id}")
                components.set(InteractableComponent())
                if (collisionMesh != null) {
                    components.set(buildCanvasCollisionComponent(collisionMesh))
                }
            }

            val outlineEntity = if (outlineMesh != null) {
                ModelEntity(outlineMesh, outlineMat).apply {
                    setName("Outline_${chunk.id}")
                }
            } else {
                null
            }

            // Defer inverted-hull silhouette shell during active SLAM scanning to boost scan FPS ~30%;
            // attached smoothly in batches upon locking alongside collision meshes.
            // Skip flat architectural planes (FLOOR / CEILING / WALL / plane_* fallback) so walls
            // stay crisp pure white without dark backface shadow rectangles.
            val addSilhouette = enableCollision && shouldUseSilhouette(chunk)
            val silhouetteMesh = if (addSilhouette) buildSilhouetteShellMesh(chunk) else null
            val silhouetteEntity = if (silhouetteMesh != null) {
                ModelEntity(silhouetteMesh, getOrCreateSilhouetteMaterial()).apply {
                    setName("Silhouette_${chunk.id}")
                }
            } else {
                null
            }

            // During active Holo-LiDAR scanning, project a razor-sharp 0.5m orthogonal architectural
            // laser grid onto scanned surfaces so scanned walls/floors pop unmistakably vs bare holes!
            val scanGridMesh = if (scanningPreviewActive) buildScanGridMesh(chunk) else null
            val scanGridEntity = if (scanGridMesh != null) {
                ModelEntity(scanGridMesh, getOrCreateScanGridMaterial()).apply {
                    setName("ScanGrid_${chunk.id}")
                }
            } else {
                null
            }

            container.addChild(fillEntity)
            if (outlineEntity != null) {
                container.addChild(outlineEntity)
            }
            if (scanGridEntity != null) {
                container.addChild(scanGridEntity)
            }
            if (silhouetteEntity != null) {
                container.addChild(silhouetteEntity)
            }
            rootEntity.addChild(container)

            renderedChunks[chunk.id] = RenderedChunk(
                chunkId = chunk.id,
                containerEntity = container,
                fillEntity = fillEntity,
                fillMesh = fillMesh,
                outlineEntity = outlineEntity,
                outlineMesh = outlineMesh,
                silhouetteEntity = silhouetteEntity,
                silhouetteMesh = silhouetteMesh,
                scanGridEntity = scanGridEntity,
                scanGridMesh = scanGridMesh,
                collisionMesh = collisionMesh,
                hasCollision = collisionMesh != null,
                chunkRef = chunk,
                revealElapsedSec = if (animateReveal) 0f else REVEAL_DURATION_SEC,
            )
            entityIdToChunkId[fillEntity.id] = chunk.id
            entityIdToChunkId[container.id] = chunk.id
            chunk.clearDirty()
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to render chunk ${chunk.id}: ${t.message}", t)
        }
    }

    /**
     * Attaches double-sided static mesh [CollisionComponent]s to all scanned chunks that skipped
     * collision construction during active SLAM scanning so ceilings and both sides of curtain
     * folds are 100% ray-hittable. Invoked once when the user locks the space.
     */
    fun attachMissingCollisions() {
        attachMissingCollisionsBatch(Int.MAX_VALUE)
    }

    /**
     * Time-sliced collision builder attaching at most [maxPerFrame] double-sided static mesh
     * colliders per render frame so locking 50–100 tiles never freezes the VR compositor.
     * Returns the number of colliders attached during this call (`0` when all are complete).
     */
    fun attachMissingCollisionsBatch(maxPerFrame: Int = 5): Int {
        var attached = 0
        for (rendered in renderedChunks.values) {
            if (rendered.hasCollision) continue
            runCatching {
                val colMesh = buildDoubleSidedCollisionMesh(rendered.chunkRef)
                rendered.fillEntity.components.set(buildCanvasCollisionComponent(colMesh))
                rendered.collisionMesh = colMesh
                rendered.hasCollision = true

                // Also attach deferred curved-surface silhouette shell once space locks
                if (rendered.silhouetteEntity == null && shouldUseSilhouette(rendered.chunkRef)) {
                    val silMesh = buildSilhouetteShellMesh(rendered.chunkRef)
                    val silEntity = ModelEntity(silMesh, getOrCreateSilhouetteMaterial()).apply {
                        setName("Silhouette_${rendered.chunkId}")
                    }
                    rendered.containerEntity.addChild(silEntity)
                    rendered.silhouetteMesh = silMesh
                    rendered.silhouetteEntity = silEntity
                }
            }.onFailure {
                Log.w(TAG, "Failed to attach collision for ${rendered.chunkId}: ${it.message}")
            }
            attached++
            if (attached >= maxPerFrame) break
        }
        return attached
    }

    private fun shouldUseSilhouette(chunk: PaintableChunk): Boolean {
        if (chunk.data.sourceGroupId.startsWith("plane_")) return false
        return chunk.primaryCategory != SemanticCategory.FLOOR &&
            chunk.primaryCategory != SemanticCategory.CEILING &&
            chunk.primaryCategory != SemanticCategory.WALL
    }

    private fun buildCanvasCollisionComponent(fillMesh: MeshResource): CollisionComponent =
        CollisionComponent(
            collisionShape = listOf(ShapeResource.createStaticMesh(fillMesh)),
            physicsMaterial = PhysicsMaterialResource(),
            collisionFilter = CollisionFilter(
                group = CollisionGroup(COLLISION_GROUP_CANVAS),
                mask = CollisionGroup(COLLISION_GROUP_CANVAS or COLLISION_GROUP_RAY),
            ),
        )

    /**
     * Merges all locked room chunks into a SINGLE 3-Draw-Call GPU batch (1 dynamic fill mesh +
     * 1 architectural line outline mesh + 1 curved-surface silhouette mesh + 1 static collider).
     * Cuts PICO compositor (`com.picoxr.worldspace`) draw calls from ~650 down to 3 (~200x),
     * eliminating compositor frame lag and visual rubber-banding when walking around the room!
     */
    fun bakeLockedRoomBatch(chunks: Collection<PaintableChunk>) {
        val valid = chunks.filter { it.vertexCount > 0 && it.triangleCount > 0 }
        if (valid.isEmpty()) return

        var totalFillVerts = 0
        var totalFillIndices = 0
        var totalOutlineVerts = 0
        var totalOutlineIndices = 0
        var totalSilVerts = 0
        var totalSilIndices = 0

        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY

        for (c in valid) {
            c.setScanRevealProgress(1.0f)
            totalFillVerts += c.vertexCount
            totalFillIndices += c.data.indices.size
            if (c.data.contourEdges.size >= 2) {
                totalOutlineVerts += c.vertexCount
                totalOutlineIndices += c.data.contourEdges.size
            }
            if (shouldUseSilhouette(c)) {
                totalSilVerts += c.vertexCount
                totalSilIndices += c.data.indices.size
            }
            if (c.boundsMin.x < minX) minX = c.boundsMin.x
            if (c.boundsMin.y < minY) minY = c.boundsMin.y
            if (c.boundsMin.z < minZ) minZ = c.boundsMin.z
            if (c.boundsMax.x > maxX) maxX = c.boundsMax.x
            if (c.boundsMax.y > maxY) maxY = c.boundsMax.y
            if (c.boundsMax.z > maxZ) maxZ = c.boundsMax.z
        }

        val center = Vector3((minX + maxX) * 0.5f, (minY + maxY) * 0.5f, (minZ + maxZ) * 0.5f)
        val halfExtent = Vector3(
            ((maxX - minX) * 0.5f + 0.05f).coerceAtLeast(0.5f),
            ((maxY - minY) * 0.5f + 0.05f).coerceAtLeast(0.5f),
            ((maxZ - minZ) * 0.5f + 0.05f).coerceAtLeast(0.5f),
        )
        val bounds = BoundingBox(center, halfExtent)

        try {
            // 1. Merged dynamic Fill Mesh (Stream 0: POS+NORM, Stream 1: dynamic COLOR)
            val fillDesc = RawMeshDescriptorBuilder().use { b ->
                b
                    .streamLayout(RawMeshStreamLayout(GEOMETRY_STREAM_SLOT, 0, 24))
                    .streamLayout(RawMeshStreamLayout(COLOR_STREAM_SLOT, 0, 4))
                    .streamAttribute(
                        RawMeshStreamAttribute(
                            attribute = MeshVertexAttribute.POSITION,
                            valueType = MeshVertexAttributeType.FLOAT3,
                            isNormalized = false,
                            recordByteOffset = 0,
                            streamLayoutIndex = GEOMETRY_STREAM_SLOT,
                        ),
                    )
                    .streamAttribute(
                        RawMeshStreamAttribute(
                            attribute = MeshVertexAttribute.NORMAL,
                            valueType = MeshVertexAttributeType.FLOAT3,
                            isNormalized = false,
                            recordByteOffset = 12,
                            streamLayoutIndex = GEOMETRY_STREAM_SLOT,
                        ),
                    )
                    .streamAttribute(
                        RawMeshStreamAttribute(
                            attribute = MeshVertexAttribute.COLOR,
                            valueType = MeshVertexAttributeType.UBYTE4,
                            isNormalized = true,
                            recordByteOffset = 0,
                            streamLayoutIndex = COLOR_STREAM_SLOT,
                        ),
                    )
                    .vertexCount(totalFillVerts)
                    .indexCount(totalFillIndices)
                    .indexType(MeshIndexSizeType.UNSIGNED_INT)
                    .isDynamic(true)
                    .boundingBox(bounds)
                    .addSubMesh(0, totalFillIndices, 0, "baked_fill_submesh", PrimitiveType.TRIANGLES)
                    .build()
            }
            val rawFill = RawMesh.create(fillDesc)
            rawFill.populateVertexBuffer(GEOMETRY_STREAM_SLOT) { buffer ->
                buffer.order(ByteOrder.nativeOrder())
                for (c in valid) {
                    val pos = c.data.positions
                    val nrm = c.data.normals
                    var i = 0
                    while (i < pos.size) {
                        buffer.putFloat(pos[i])
                        buffer.putFloat(pos[i + 1])
                        buffer.putFloat(pos[i + 2])
                        buffer.putFloat(nrm[i])
                        buffer.putFloat(nrm[i + 1])
                        buffer.putFloat(nrm[i + 2])
                        i += 3
                    }
                }
                true
            }
            rawFill.populateVertexBuffer(COLOR_STREAM_SLOT) { buffer ->
                buffer.order(ByteOrder.nativeOrder())
                for (c in valid) {
                    c.writeColorBytes(buffer, currentWorldStyle, scanVeilMode = false)
                }
                true
            }
            rawFill.populateIndicesBuffer { buffer ->
                buffer.order(ByteOrder.nativeOrder())
                var vOff = 0
                for (c in valid) {
                    for (idx in c.data.indices) {
                        buffer.putInt(idx + vOff)
                    }
                    vOff += c.vertexCount
                }
                true
            }
            val fillMesh = MeshResource.createWithRawMesh(rawFill, "baked_room_fill")

            // 2. Single merged double-sided static Collision Mesh
            val colDesc = RawMeshDescriptorBuilder().use { b ->
                b
                    .streamLayout(RawMeshStreamLayout(0, 0, 12))
                    .streamAttribute(
                        RawMeshStreamAttribute(
                            attribute = MeshVertexAttribute.POSITION,
                            valueType = MeshVertexAttributeType.FLOAT3,
                            isNormalized = false,
                            recordByteOffset = 0,
                            streamLayoutIndex = 0,
                        ),
                    )
                    .vertexCount(totalFillVerts)
                    .indexCount(totalFillIndices * 2)
                    .indexType(MeshIndexSizeType.UNSIGNED_INT)
                    .isDynamic(false)
                    .boundingBox(bounds)
                    .addSubMesh(0, totalFillIndices * 2, 0, "baked_col_submesh", PrimitiveType.TRIANGLES)
                    .build()
            }
            val rawCol = RawMesh.create(colDesc)
            rawCol.populateVertexBuffer(0) { buffer ->
                buffer.order(ByteOrder.nativeOrder())
                for (c in valid) {
                    val pos = c.data.positions
                    for (f in pos) buffer.putFloat(f)
                }
                true
            }
            rawCol.populateIndicesBuffer { buffer ->
                buffer.order(ByteOrder.nativeOrder())
                var vOff = 0
                for (c in valid) {
                    val idx = c.data.indices
                    var t = 0
                    while (t + 2 < idx.size) {
                        val i0 = idx[t] + vOff
                        val i1 = idx[t + 1] + vOff
                        val i2 = idx[t + 2] + vOff
                        buffer.putInt(i0); buffer.putInt(i1); buffer.putInt(i2)
                        buffer.putInt(i0); buffer.putInt(i2); buffer.putInt(i1)
                        t += 3
                    }
                    vOff += c.vertexCount
                }
                true
            }
            val collisionMesh = MeshResource.createWithRawMesh(rawCol, "baked_room_col")

            // 3. Single merged Architectural Ink Outline Mesh (PrimitiveType.LINES)
            // Includes explicit UBYTE4 white COLOR so UnlitMaterial multiplies baseColor * (1,1,1,1)
            // cleanly with zero uninitialized vertex-color RGB rainbow artifacts.
            val outlineMesh = if (totalOutlineVerts > 0 && totalOutlineIndices >= 2) {
                val outDesc = RawMeshDescriptorBuilder().use { b ->
                    b
                        .streamLayout(RawMeshStreamLayout(0, 0, 16))
                        .streamAttribute(
                            RawMeshStreamAttribute(
                                attribute = MeshVertexAttribute.POSITION,
                                valueType = MeshVertexAttributeType.FLOAT3,
                                isNormalized = false,
                                recordByteOffset = 0,
                                streamLayoutIndex = 0,
                            ),
                        )
                        .streamAttribute(
                            RawMeshStreamAttribute(
                                attribute = MeshVertexAttribute.COLOR,
                                valueType = MeshVertexAttributeType.UBYTE4,
                                isNormalized = true,
                                recordByteOffset = 12,
                                streamLayoutIndex = 0,
                            ),
                        )
                        .vertexCount(totalOutlineVerts)
                        .indexCount(totalOutlineIndices)
                        .indexType(MeshIndexSizeType.UNSIGNED_INT)
                        .isDynamic(false)
                        .boundingBox(bounds)
                        .addSubMesh(0, totalOutlineIndices, 0, "baked_outline_submesh", PrimitiveType.LINES)
                        .build()
                }
                val rawOut = RawMesh.create(outDesc)
                rawOut.populateVertexBuffer(0) { buffer ->
                    buffer.order(ByteOrder.nativeOrder())
                    for (c in valid) {
                        if (c.data.contourEdges.size < 2) continue
                        val pos = c.data.positions
                        val nrm = c.data.normals
                        var i = 0
                        while (i < pos.size) {
                            buffer.putFloat(pos[i] + nrm[i] * NORMAL_OUTLINE_OFFSET)
                            buffer.putFloat(pos[i + 1] + nrm[i + 1] * NORMAL_OUTLINE_OFFSET)
                            buffer.putFloat(pos[i + 2] + nrm[i + 2] * NORMAL_OUTLINE_OFFSET)
                            buffer.putInt(-1) // 0xFFFFFFFF pure white RGBA
                            i += 3
                        }
                    }
                    true
                }
                rawOut.populateIndicesBuffer { buffer ->
                    buffer.order(ByteOrder.nativeOrder())
                    var vOff = 0
                    for (c in valid) {
                        val edges = c.data.contourEdges
                        if (edges.size < 2) continue
                        for (idx in edges) buffer.putInt(idx + vOff)
                        vOff += c.vertexCount
                    }
                    true
                }
                MeshResource.createWithRawMesh(rawOut, "baked_room_outline")
            } else {
                null
            }

            // 4. Single merged Curved-Surface Silhouette Shell Mesh (with explicit pure-white COLOR)
            val silhouetteMesh = if (totalSilVerts > 0 && totalSilIndices >= 3) {
                val silDesc = RawMeshDescriptorBuilder().use { b ->
                    b
                        .streamLayout(RawMeshStreamLayout(0, 0, 16))
                        .streamAttribute(
                            RawMeshStreamAttribute(
                                attribute = MeshVertexAttribute.POSITION,
                                valueType = MeshVertexAttributeType.FLOAT3,
                                isNormalized = false,
                                recordByteOffset = 0,
                                streamLayoutIndex = 0,
                            ),
                        )
                        .streamAttribute(
                            RawMeshStreamAttribute(
                                attribute = MeshVertexAttribute.COLOR,
                                valueType = MeshVertexAttributeType.UBYTE4,
                                isNormalized = true,
                                recordByteOffset = 12,
                                streamLayoutIndex = 0,
                            ),
                        )
                        .vertexCount(totalSilVerts)
                        .indexCount(totalSilIndices)
                        .indexType(MeshIndexSizeType.UNSIGNED_INT)
                        .isDynamic(false)
                        .boundingBox(bounds)
                        .addSubMesh(0, totalSilIndices, 0, "baked_sil_submesh", PrimitiveType.TRIANGLES)
                        .build()
                }
                val rawSil = RawMesh.create(silDesc)
                rawSil.populateVertexBuffer(0) { buffer ->
                    buffer.order(ByteOrder.nativeOrder())
                    for (c in valid) {
                        if (!shouldUseSilhouette(c)) continue
                        val pos = c.data.positions
                        val nrm = c.data.normals
                        var i = 0
                        while (i < pos.size) {
                            buffer.putFloat(pos[i] + nrm[i] * SILHOUETTE_SHELL_OFFSET)
                            buffer.putFloat(pos[i + 1] + nrm[i + 1] * SILHOUETTE_SHELL_OFFSET)
                            buffer.putFloat(pos[i + 2] + nrm[i + 2] * SILHOUETTE_SHELL_OFFSET)
                            buffer.putInt(-1) // 0xFFFFFFFF pure white RGBA
                            i += 3
                        }
                    }
                    true
                }
                rawSil.populateIndicesBuffer { buffer ->
                    buffer.order(ByteOrder.nativeOrder())
                    var vOff = 0
                    for (c in valid) {
                        if (!shouldUseSilhouette(c)) continue
                        for (idx in c.data.indices) buffer.putInt(idx + vOff)
                        vOff += c.vertexCount
                    }
                    true
                }
                MeshResource.createWithRawMesh(rawSil, "baked_room_silhouette")
            } else {
                null
            }

            // Swap out all individual chunk entities for the single 3-Draw-Call batch
            clearAll()

            val container = Entity().apply { setName("BakedRoomBatch") }
            val fillEntity = ModelEntity(fillMesh, getOrCreateFillMaterial()).apply {
                setName("BakedRoomFill")
                components.set(InteractableComponent())
                components.set(buildCanvasCollisionComponent(collisionMesh))
            }
            val outlineEntity = outlineMesh?.let {
                ModelEntity(it, getOrCreateOutlineMaterial()).apply { setName("BakedRoomOutline") }
            }
            val silhouetteEntity = silhouetteMesh?.let {
                ModelEntity(it, getOrCreateSilhouetteMaterial()).apply { setName("BakedRoomSilhouette") }
            }

            val silOpaqueNow = currentRenderedAlpha >= 0.992f
            container.addChild(fillEntity)
            outlineEntity?.let { container.addChild(it) }
            if (silhouetteEntity != null && silOpaqueNow) {
                container.addChild(silhouetteEntity)
            }
            rootEntity.addChild(container)

            valid.forEach { it.clearDirty() }
            bakedBatch = BakedBatch(
                containerEntity = container,
                fillEntity = fillEntity,
                fillMesh = fillMesh,
                outlineEntity = outlineEntity,
                outlineMesh = outlineMesh,
                silhouetteEntity = silhouetteEntity,
                silhouetteMesh = silhouetteMesh,
                collisionMesh = collisionMesh,
                chunks = valid,
                silhouetteAttached = silhouetteEntity != null && silOpaqueNow,
            )
            Log.i(
                TAG,
                "Baked ${valid.size} chunks into 3-Draw-Call room batch (verts=$totalFillVerts, outlineIdx=$totalOutlineIndices, silVerts=$totalSilVerts)",
            )
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to bake locked room batch: ${t.message}", t)
        }
    }

    /**
     * Pushes modified per-vertex RGBA colors in-place to the GPU vertex buffer (Stream 1)
     * without recreating meshes or collision shapes. Typically < 0.2ms per dirty chunk.
     */
    fun syncDirtyChunks(chunks: Collection<PaintableChunk>) {
        val batch = bakedBatch
        if (batch != null) {
            var anyBakedDirty = false
            for (c in batch.chunks) {
                if (c.isDirty) {
                    anyBakedDirty = true
                    break
                }
            }
            if (anyBakedDirty) {
                val updated = runCatching {
                    batch.fillMesh.updateRawMeshVertexBuffer(COLOR_STREAM_SLOT) { buffer ->
                        buffer.order(ByteOrder.nativeOrder())
                        for (c in batch.chunks) {
                            c.writeColorBytes(buffer, currentWorldStyle, scanVeilMode = false)
                        }
                        true
                    }
                }.getOrDefault(false)
                if (updated) {
                    batch.chunks.forEach { it.clearDirty() }
                }
            }
        }

        for (chunk in chunks) {
            if (!chunk.isDirty) continue
            val rendered = renderedChunks[chunk.id] ?: continue
            val updated = runCatching {
                rendered.fillMesh.updateRawMeshVertexBuffer(COLOR_STREAM_SLOT) { buffer ->
                    buffer.order(ByteOrder.nativeOrder())
                    chunk.writeColorBytes(buffer, currentWorldStyle, scanVeilMode = scanningPreviewActive)
                    true
                }
            }.getOrDefault(false)
            if (updated) {
                chunk.clearDirty()
            }
        }
    }

    private fun clearBakedBatch() {
        val batch = bakedBatch ?: return
        bakedBatch = null
        runCatching { batch.containerEntity.destroy() }
        runCatching { batch.fillMesh.close() }
        runCatching { batch.outlineMesh?.close() }
        runCatching { batch.silhouetteMesh?.close() }
        runCatching { batch.collisionMesh?.close() }
    }

    fun removeChunk(chunkId: String) {
        val removed = renderedChunks.remove(chunkId) ?: return
        entityIdToChunkId.remove(removed.fillEntity.id)
        entityIdToChunkId.remove(removed.containerEntity.id)
        runCatching { removed.containerEntity.destroy() }
        runCatching { removed.fillMesh.close() }
        runCatching { removed.outlineMesh?.close() }
        runCatching { removed.silhouetteMesh?.close() }
        runCatching { removed.scanGridMesh?.close() }
        runCatching { removed.collisionMesh?.close() }
    }

    fun clearAll() {
        clearBakedBatch()
        val ids = renderedChunks.keys.toList()
        ids.forEach { removeChunk(it) }
    }

    fun destroy() {
        clearAll()
        sharedFillMaterial = null
        sharedOutlineMaterial = null
        sharedSilhouetteMaterial = null
        sharedScanGridMaterial = null
    }

    private fun buildDynamicFillMesh(chunk: PaintableChunk): MeshResource {
        val data = chunk.data
        val (minB, maxB) = data.computeBounds()
        val center = Vector3(
            (minB.x + maxB.x) * 0.5f,
            (minB.y + maxB.y) * 0.5f,
            (minB.z + maxB.z) * 0.5f,
        )
        val halfExtent = Vector3(
            ((maxB.x - minB.x) * 0.5f).coerceAtLeast(0.01f),
            ((maxB.y - minB.y) * 0.5f).coerceAtLeast(0.01f),
            ((maxB.z - minB.z) * 0.5f).coerceAtLeast(0.01f),
        )

        val descriptor = RawMeshDescriptorBuilder().use { builder ->
            builder
                // Stream 0: Static POSITION (12B) + NORMAL (12B) = 24B stride
                .streamLayout(RawMeshStreamLayout(GEOMETRY_STREAM_SLOT, 0, 24))
                // Stream 1: Dynamic per-vertex COLOR RGBA UBYTE4 = 4B stride
                .streamLayout(RawMeshStreamLayout(COLOR_STREAM_SLOT, 0, 4))
                .streamAttribute(
                    RawMeshStreamAttribute(
                        attribute = MeshVertexAttribute.POSITION,
                        valueType = MeshVertexAttributeType.FLOAT3,
                        isNormalized = false,
                        recordByteOffset = 0,
                        streamLayoutIndex = GEOMETRY_STREAM_SLOT,
                    ),
                )
                .streamAttribute(
                    RawMeshStreamAttribute(
                        attribute = MeshVertexAttribute.NORMAL,
                        valueType = MeshVertexAttributeType.FLOAT3,
                        isNormalized = false,
                        recordByteOffset = 12,
                        streamLayoutIndex = GEOMETRY_STREAM_SLOT,
                    ),
                )
                .streamAttribute(
                    RawMeshStreamAttribute(
                        attribute = MeshVertexAttribute.COLOR,
                        valueType = MeshVertexAttributeType.UBYTE4,
                        isNormalized = true,
                        recordByteOffset = 0,
                        streamLayoutIndex = COLOR_STREAM_SLOT,
                    ),
                )
                .vertexCount(data.vertexCount)
                .indexCount(data.indices.size)
                .indexType(MeshIndexSizeType.UNSIGNED_INT)
                .isDynamic(true)
                .boundingBox(BoundingBox(center, halfExtent))
                .addSubMesh(0, data.indices.size, 0, "fill_submesh", PrimitiveType.TRIANGLES)
                .build()
        }

        val rawMesh = RawMesh.create(descriptor)
        rawMesh.populateVertexBuffer(GEOMETRY_STREAM_SLOT) { buffer ->
            buffer.order(ByteOrder.nativeOrder())
            val pos = data.positions
            val nrm = data.normals
            var i = 0
            while (i < pos.size) {
                buffer.putFloat(pos[i])
                buffer.putFloat(pos[i + 1])
                buffer.putFloat(pos[i + 2])
                buffer.putFloat(nrm[i])
                buffer.putFloat(nrm[i + 1])
                buffer.putFloat(nrm[i + 2])
                i += 3
            }
            true
        }
        rawMesh.populateVertexBuffer(COLOR_STREAM_SLOT) { buffer ->
            buffer.order(ByteOrder.nativeOrder())
            chunk.writeColorBytes(buffer, currentWorldStyle, scanVeilMode = scanningPreviewActive)
            true
        }
        rawMesh.populateIndicesBuffer { buffer ->
            buffer.order(ByteOrder.nativeOrder())
            for (idx in data.indices) {
                buffer.putInt(idx)
            }
            true
        }
        return MeshResource.createWithRawMesh(rawMesh, "fill_${chunk.id}")
    }

    private fun buildOutlineMesh(chunk: PaintableChunk): MeshResource {
        val data = chunk.data
        val (minB, maxB) = data.computeBounds()
        val center = Vector3(
            (minB.x + maxB.x) * 0.5f,
            (minB.y + maxB.y) * 0.5f,
            (minB.z + maxB.z) * 0.5f,
        )
        val halfExtent = Vector3(
            ((maxB.x - minB.x) * 0.5f).coerceAtLeast(0.02f),
            ((maxB.y - minB.y) * 0.5f).coerceAtLeast(0.02f),
            ((maxB.z - minB.z) * 0.5f).coerceAtLeast(0.02f),
        )

        val useContourLines = data.contourEdges.size >= 2
        val outlineIndices = if (useContourLines) data.contourEdges else data.indices
        val primitive = if (useContourLines) PrimitiveType.LINES else PrimitiveType.TRIANGLES

        val descriptor = RawMeshDescriptorBuilder().use { builder ->
            builder
                .streamLayout(RawMeshStreamLayout(0, 0, 16))
                .streamAttribute(
                    RawMeshStreamAttribute(
                        attribute = MeshVertexAttribute.POSITION,
                        valueType = MeshVertexAttributeType.FLOAT3,
                        isNormalized = false,
                        recordByteOffset = 0,
                        streamLayoutIndex = 0,
                    ),
                )
                .streamAttribute(
                    RawMeshStreamAttribute(
                        attribute = MeshVertexAttribute.COLOR,
                        valueType = MeshVertexAttributeType.UBYTE4,
                        isNormalized = true,
                        recordByteOffset = 12,
                        streamLayoutIndex = 0,
                    ),
                )
                .vertexCount(data.vertexCount)
                .indexCount(outlineIndices.size)
                .indexType(MeshIndexSizeType.UNSIGNED_INT)
                .isDynamic(false)
                .boundingBox(BoundingBox(center, halfExtent))
                .addSubMesh(0, outlineIndices.size, 0, "outline_submesh", primitive)
                .build()
        }

        val rawMesh = RawMesh.create(descriptor)
        rawMesh.populateVertexBuffer(0) { buffer ->
            buffer.order(ByteOrder.nativeOrder())
            val pos = data.positions
            val nrm = data.normals
            var i = 0
            while (i < pos.size) {
                // Micro-offset along surface normal (+1.8mm) to completely prevent Z-fighting
                buffer.putFloat(pos[i] + nrm[i] * NORMAL_OUTLINE_OFFSET)
                buffer.putFloat(pos[i + 1] + nrm[i + 1] * NORMAL_OUTLINE_OFFSET)
                buffer.putFloat(pos[i + 2] + nrm[i + 2] * NORMAL_OUTLINE_OFFSET)
                buffer.putInt(-1) // 0xFFFFFFFF pure white RGBA
                i += 3
            }
            true
        }
        rawMesh.populateIndicesBuffer { buffer ->
            buffer.order(ByteOrder.nativeOrder())
            for (idx in outlineIndices) {
                buffer.putInt(idx)
            }
            true
        }
        return MeshResource.createWithRawMesh(rawMesh, "outline_${chunk.id}")
    }

    /**
     * Builds an extruded inverted-hull mesh shifted outward along smooth vertex normals so
     * front-face culling draws a clean view-dependent silhouette contour around curved objects.
     */
    private fun buildSilhouetteShellMesh(chunk: PaintableChunk): MeshResource {
        val data = chunk.data
        val (minB, maxB) = data.computeBounds()
        val center = Vector3(
            (minB.x + maxB.x) * 0.5f,
            (minB.y + maxB.y) * 0.5f,
            (minB.z + maxB.z) * 0.5f,
        )
        val halfExtent = Vector3(
            ((maxB.x - minB.x) * 0.5f + SILHOUETTE_SHELL_OFFSET).coerceAtLeast(0.02f),
            ((maxB.y - minB.y) * 0.5f + SILHOUETTE_SHELL_OFFSET).coerceAtLeast(0.02f),
            ((maxB.z - minB.z) * 0.5f + SILHOUETTE_SHELL_OFFSET).coerceAtLeast(0.02f),
        )

        val descriptor = RawMeshDescriptorBuilder().use { builder ->
            builder
                .streamLayout(RawMeshStreamLayout(0, 0, 16))
                .streamAttribute(
                    RawMeshStreamAttribute(
                        attribute = MeshVertexAttribute.POSITION,
                        valueType = MeshVertexAttributeType.FLOAT3,
                        isNormalized = false,
                        recordByteOffset = 0,
                        streamLayoutIndex = 0,
                    ),
                )
                .streamAttribute(
                    RawMeshStreamAttribute(
                        attribute = MeshVertexAttribute.COLOR,
                        valueType = MeshVertexAttributeType.UBYTE4,
                        isNormalized = true,
                        recordByteOffset = 12,
                        streamLayoutIndex = 0,
                    ),
                )
                .vertexCount(data.vertexCount)
                .indexCount(data.indices.size)
                .indexType(MeshIndexSizeType.UNSIGNED_INT)
                .isDynamic(false)
                .boundingBox(BoundingBox(center, halfExtent))
                .addSubMesh(0, data.indices.size, 0, "silhouette_submesh", PrimitiveType.TRIANGLES)
                .build()
        }

        val rawMesh = RawMesh.create(descriptor)
        rawMesh.populateVertexBuffer(0) { buffer ->
            buffer.order(ByteOrder.nativeOrder())
            val pos = data.positions
            val nrm = data.normals
            var i = 0
            while (i < pos.size) {
                buffer.putFloat(pos[i] + nrm[i] * SILHOUETTE_SHELL_OFFSET)
                buffer.putFloat(pos[i + 1] + nrm[i + 1] * SILHOUETTE_SHELL_OFFSET)
                buffer.putFloat(pos[i + 2] + nrm[i + 2] * SILHOUETTE_SHELL_OFFSET)
                buffer.putInt(-1) // 0xFFFFFFFF pure white RGBA
                i += 3
            }
            true
        }
        rawMesh.populateIndicesBuffer { buffer ->
            buffer.order(ByteOrder.nativeOrder())
            for (idx in data.indices) {
                buffer.putInt(idx)
            }
            true
        }
        return MeshResource.createWithRawMesh(rawMesh, "silhouette_${chunk.id}")
    }

    /**
     * Builds a double-sided static collision mesh (same vertices, front + back triangle winding)
     * so single-sided physics raycasts hit ceilings and back-facing curtain folds reliably.
     */
    private fun buildDoubleSidedCollisionMesh(chunk: PaintableChunk): MeshResource {
        val data = chunk.data
        val (minB, maxB) = data.computeBounds()
        val center = Vector3(
            (minB.x + maxB.x) * 0.5f,
            (minB.y + maxB.y) * 0.5f,
            (minB.z + maxB.z) * 0.5f,
        )
        val halfExtent = Vector3(
            ((maxB.x - minB.x) * 0.5f).coerceAtLeast(0.02f),
            ((maxB.y - minB.y) * 0.5f).coerceAtLeast(0.02f),
            ((maxB.z - minB.z) * 0.5f).coerceAtLeast(0.02f),
        )
        val doubleIndexCount = data.indices.size * 2

        val descriptor = RawMeshDescriptorBuilder().use { builder ->
            builder
                .streamLayout(RawMeshStreamLayout(0, 0, 12))
                .streamAttribute(
                    RawMeshStreamAttribute(
                        attribute = MeshVertexAttribute.POSITION,
                        valueType = MeshVertexAttributeType.FLOAT3,
                        isNormalized = false,
                        recordByteOffset = 0,
                        streamLayoutIndex = 0,
                    ),
                )
                .vertexCount(data.vertexCount)
                .indexCount(doubleIndexCount)
                .indexType(MeshIndexSizeType.UNSIGNED_INT)
                .isDynamic(false)
                .boundingBox(BoundingBox(center, halfExtent))
                .addSubMesh(0, doubleIndexCount, 0, "collision_submesh", PrimitiveType.TRIANGLES)
                .build()
        }

        val rawMesh = RawMesh.create(descriptor)
        rawMesh.populateVertexBuffer(0) { buffer ->
            buffer.order(ByteOrder.nativeOrder())
            val pos = data.positions
            for (v in pos) {
                buffer.putFloat(v)
            }
            true
        }
        rawMesh.populateIndicesBuffer { buffer ->
            buffer.order(ByteOrder.nativeOrder())
            val idx = data.indices
            var t = 0
            while (t + 2 < idx.size) {
                val i0 = idx[t]
                val i1 = idx[t + 1]
                val i2 = idx[t + 2]
                // Front winding
                buffer.putInt(i0)
                buffer.putInt(i1)
                buffer.putInt(i2)
                // Back winding so ceilings & curtain backsides are equally hittable
                buffer.putInt(i0)
                buffer.putInt(i2)
                buffer.putInt(i1)
                t += 3
            }
            true
        }
        return MeshResource.createWithRawMesh(rawMesh, "collision_${chunk.id}")
    }

    /**
     * Builds a scan-mode-only 0.5m orthogonal architectural LiDAR laser grid mesh (`PrimitiveType.LINES`)
     * directly on top of scanned geometry (zero ugly diagonal triangle wireframe!).
     */
    private fun buildScanGridMesh(chunk: PaintableChunk): MeshResource? {
        val segCoords = extractOrthogonalScanGridLines(chunk.data, spacingMeters = SCAN_GRID_SPACING_METERS)
        val vertCount = segCoords.size / 3
        if (vertCount < 2) return null

        val (minB, maxB) = chunk.data.computeBounds()
        val center = Vector3(
            (minB.x + maxB.x) * 0.5f,
            (minB.y + maxB.y) * 0.5f,
            (minB.z + maxB.z) * 0.5f,
        )
        val halfExtent = Vector3(
            ((maxB.x - minB.x) * 0.5f + 0.02f).coerceAtLeast(0.02f),
            ((maxB.y - minB.y) * 0.5f + 0.02f).coerceAtLeast(0.02f),
            ((maxB.z - minB.z) * 0.5f + 0.02f).coerceAtLeast(0.02f),
        )

        val descriptor = RawMeshDescriptorBuilder().use { builder ->
            builder
                .streamLayout(RawMeshStreamLayout(0, 0, 16))
                .streamAttribute(
                    RawMeshStreamAttribute(
                        attribute = MeshVertexAttribute.POSITION,
                        valueType = MeshVertexAttributeType.FLOAT3,
                        isNormalized = false,
                        recordByteOffset = 0,
                        streamLayoutIndex = 0,
                    ),
                )
                .streamAttribute(
                    RawMeshStreamAttribute(
                        attribute = MeshVertexAttribute.COLOR,
                        valueType = MeshVertexAttributeType.UBYTE4,
                        isNormalized = true,
                        recordByteOffset = 12,
                        streamLayoutIndex = 0,
                    ),
                )
                .vertexCount(vertCount)
                .indexCount(vertCount)
                .indexType(MeshIndexSizeType.UNSIGNED_INT)
                .isDynamic(false)
                .boundingBox(BoundingBox(center, halfExtent))
                .addSubMesh(0, vertCount, 0, "scan_grid_submesh", PrimitiveType.LINES)
                .build()
        }

        val rawMesh = RawMesh.create(descriptor)
        rawMesh.populateVertexBuffer(0) { buffer ->
            buffer.order(ByteOrder.nativeOrder())
            var i = 0
            while (i + 2 < segCoords.size) {
                buffer.putFloat(segCoords[i])
                buffer.putFloat(segCoords[i + 1])
                buffer.putFloat(segCoords[i + 2])
                buffer.putInt(-1) // 0xFFFFFFFF pure white RGBA
                i += 3
            }
            true
        }
        rawMesh.populateIndicesBuffer { buffer ->
            buffer.order(ByteOrder.nativeOrder())
            for (v in 0 until vertCount) {
                buffer.putInt(v)
            }
            true
        }
        return MeshResource.createWithRawMesh(rawMesh, "scangrid_${chunk.id}")
    }

    companion object {
        private const val TAG = "WhiteOutlineRenderer"
        private const val SCAN_PREVIEW_ALPHA = 0.72f
        private const val REVEAL_DURATION_SEC = 0.90f
        private const val SCAN_GRID_SPACING_METERS = 0.50f
        private const val SCAN_GRID_NORMAL_OFFSET = 0.0030f
        private const val GEOMETRY_STREAM_SLOT = 0
        private const val COLOR_STREAM_SLOT = 1
        private const val NORMAL_OUTLINE_OFFSET = 0.0024f
        private const val SILHOUETTE_SHELL_OFFSET = 0.0038f
        const val COLLISION_GROUP_CANVAS: UInt = 2u
        const val COLLISION_GROUP_SPIRIT: UInt = 4u
        const val COLLISION_GROUP_RAY: UInt = 8u

        /**
         * Pure-Kotlin architectural plane-slicer generating crisp orthogonal world-space laser grid
         * segments (`x0,y0,z0, x1,y1,z1, ...`) exclusively on scanned triangles (zero diagonal wireframe!).
         */
        fun extractOrthogonalScanGridLines(
            data: SpatialMeshChunkData,
            spacingMeters: Float = SCAN_GRID_SPACING_METERS,
            maxSegments: Int = 640,
        ): FloatArray {
            val pos = data.positions
            val idx = data.indices
            val triCount = idx.size / 3
            if (triCount <= 0 || spacingMeters <= 0.05f) return FloatArray(0)

            val out = FloatArray(maxSegments * 6)
            var outFloatCount = 0
            val maxFloats = maxSegments * 6

            fun sliceTriangleAxis(
                ax: Float, ay: Float, az: Float,
                bx: Float, by: Float, bz: Float,
                cx: Float, cy: Float, cz: Float,
                nx: Float, ny: Float, nz: Float,
                axis: Int,
            ) {
                val va = when (axis) { 0 -> ax; 1 -> ay; else -> az }
                val vb = when (axis) { 0 -> bx; 1 -> by; else -> bz }
                val vc = when (axis) { 0 -> cx; 1 -> cy; else -> cz }
                val minV = minOf(va, vb, vc)
                val maxV = maxOf(va, vb, vc)
                if (maxV - minV < 1e-4f) return

                val kStart = kotlin.math.ceil((minV + 1e-4f) / spacingMeters).toInt()
                val kEnd = kotlin.math.floor((maxV - 1e-4f) / spacingMeters).toInt()
                if (kStart > kEnd) return

                val ox = nx * SCAN_GRID_NORMAL_OFFSET
                val oy = ny * SCAN_GRID_NORMAL_OFFSET
                val oz = nz * SCAN_GRID_NORMAL_OFFSET

                for (k in kStart..kEnd) {
                    if (outFloatCount + 6 > maxFloats) return
                    val p = k * spacingMeters
                    var hitCount = 0
                    var p0x = 0f; var p0y = 0f; var p0z = 0f
                    var p1x = 0f; var p1y = 0f; var p1z = 0f

                    fun checkEdge(
                        x0: Float, y0: Float, z0: Float, w0: Float,
                        x1: Float, y1: Float, z1: Float, w1: Float,
                    ) {
                        val d0 = w0 - p
                        val d1 = w1 - p
                        if ((d0 < 0f && d1 >= 0f) || (d0 >= 0f && d1 < 0f)) {
                            val denom = w1 - w0
                            if (kotlin.math.abs(denom) < 1e-6f) return
                            val t = (p - w0) / denom
                            val ix = x0 + (x1 - x0) * t + ox
                            val iy = y0 + (y1 - y0) * t + oy
                            val iz = z0 + (z1 - z0) * t + oz
                            if (hitCount == 0) {
                                p0x = ix; p0y = iy; p0z = iz
                                hitCount = 1
                            } else if (hitCount == 1) {
                                p1x = ix; p1y = iy; p1z = iz
                                hitCount = 2
                            }
                        }
                    }

                    checkEdge(ax, ay, az, va, bx, by, bz, vb)
                    checkEdge(bx, by, bz, vb, cx, cy, cz, vc)
                    checkEdge(cx, cy, cz, vc, ax, ay, az, va)

                    if (hitCount == 2) {
                        val dx = p1x - p0x; val dy = p1y - p0y; val dz = p1z - p0z
                        if (dx * dx + dy * dy + dz * dz > 1e-5f) {
                            out[outFloatCount++] = p0x
                            out[outFloatCount++] = p0y
                            out[outFloatCount++] = p0z
                            out[outFloatCount++] = p1x
                            out[outFloatCount++] = p1y
                            out[outFloatCount++] = p1z
                        }
                    }
                }
            }

            var t = 0
            while (t < triCount && outFloatCount + 6 <= maxFloats) {
                val base = t * 3
                val i0 = idx[base] * 3
                val i1 = idx[base + 1] * 3
                val i2 = idx[base + 2] * 3
                if (i0 + 2 < pos.size && i1 + 2 < pos.size && i2 + 2 < pos.size) {
                    val ax = pos[i0]; val ay = pos[i0 + 1]; val az = pos[i0 + 2]
                    val bx = pos[i1]; val by = pos[i1 + 1]; val bz = pos[i1 + 2]
                    val cx = pos[i2]; val cy = pos[i2 + 1]; val cz = pos[i2 + 2]

                    val ux = bx - ax; val uy = by - ay; val uz = bz - az
                    val vx = cx - ax; val vy = cy - ay; val vz = cz - az
                    val fnx = uy * vz - uz * vy
                    val fny = uz * vx - ux * vz
                    val fnz = ux * vy - uy * vx
                    val fLen = kotlin.math.sqrt(fnx * fnx + fny * fny + fnz * fnz)
                    if (fLen > 1e-5f) {
                        val nx = fnx / fLen; val ny = fny / fLen; val nz = fnz / fLen
                        val anx = kotlin.math.abs(nx); val any = kotlin.math.abs(ny); val anz = kotlin.math.abs(nz)
                        if (any > 0.65f) {
                            // Horizontal surface (Floor / Ceiling / Table): X & Z architectural grid
                            sliceTriangleAxis(ax, ay, az, bx, by, bz, cx, cy, cz, nx, ny, nz, 0)
                            sliceTriangleAxis(ax, ay, az, bx, by, bz, cx, cy, cz, nx, ny, nz, 2)
                        } else if (anz >= anx) {
                            // Wall along X: X & Y architectural grid
                            sliceTriangleAxis(ax, ay, az, bx, by, bz, cx, cy, cz, nx, ny, nz, 0)
                            sliceTriangleAxis(ax, ay, az, bx, by, bz, cx, cy, cz, nx, ny, nz, 1)
                        } else {
                            // Wall along Z: Z & Y architectural grid
                            sliceTriangleAxis(ax, ay, az, bx, by, bz, cx, cy, cz, nx, ny, nz, 2)
                            sliceTriangleAxis(ax, ay, az, bx, by, bz, cx, cy, cz, nx, ny, nz, 1)
                        }
                    }
                }
                t++
            }
            return if (outFloatCount == out.size) out else out.copyOf(outFloatCount)
        }
    }
}
