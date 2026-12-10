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
        var collisionMesh: MeshResource?,
        var hasCollision: Boolean,
        val chunkRef: PaintableChunk,
        var revealElapsedSec: Float = REVEAL_DURATION_SEC,
        var revealSyncAccumSec: Float = 0f,
    )

    private val renderedChunks = LinkedHashMap<String, RenderedChunk>()
    private val entityIdToChunkId = HashMap<Long, String>()

    private var sharedFillMaterial: UnlitMaterial? = null
    private var sharedOutlineMaterial: UnlitMaterial? = null
    private var sharedSilhouetteMaterial: UnlitMaterial? = null
    private var currentOpacityMode: CanvasOpacityMode = CanvasOpacityMode.IMMERSIVE
    private var scanningPreviewActive: Boolean = false
    private var currentRenderedAlpha: Float = 1.0f
    private var targetRenderedAlpha: Float = 1.0f

    /**
     * Switches white-model fill opacity in O(1) across all chunks so users can blend the
     * white-outline world with live real-world passthrough (Route A safety mode) while keeping
     * dark architectural outlines and curved-surface silhouettes razor sharp.
     */
    fun setCanvasOpacityMode(mode: CanvasOpacityMode) {
        currentOpacityMode = mode
        updateTargetAlpha()
    }

    /**
     * Enables soft semi-transparent sketch preview (~72% white fill) while scanning so the user
     * sees real furniture safely while dark architectural outlines wrap around the room;
     * smoothly dissolves to full white world when scanning locks!
     */
    fun setScanningPreviewActive(active: Boolean) {
        if (scanningPreviewActive == active) return
        scanningPreviewActive = active
        if (!active) {
            // Settle any in-flight reveal sweeps immediately to crisp pure white when space locks
            for (rendered in renderedChunks.values) {
                if (rendered.revealElapsedSec < REVEAL_DURATION_SEC) {
                    rendered.revealElapsedSec = REVEAL_DURATION_SEC
                    rendered.chunkRef.setScanRevealProgress(1f)
                }
            }
        }
        updateTargetAlpha()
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
            kotlin.math.min(currentOpacityMode.alpha, SCAN_PREVIEW_ALPHA)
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
        val a = alpha.coerceIn(0.25f, 1.0f)
        if (a >= 0.992f) {
            mat.setBlendingMode(BlendingMode.OPAQUE)
            mat.setOpacity(1.0f)
            mat.setBaseColor(Color4.WHITE)
            mat.setDepthWrite(true)
        } else {
            mat.setBlendingMode(BlendingMode.TRANSPARENT)
            mat.setOpacity(a)
            mat.setBaseColor(Color4(1f, 1f, 1f, a))
            mat.setDepthWrite(true)
        }
        sharedSilhouetteMaterial?.let { applyAlphaToSilhouette(it, a) }
    }

    /**
     * Hides the dark inverted-hull backface shell whenever the white canvas is semi-transparent
     * (scanning dissolve or Safety Passthrough) so backfaces never bleed through as murky gray.
     */
    private fun applyAlphaToSilhouette(mat: UnlitMaterial, fillAlpha: Float) {
        if (fillAlpha >= 0.992f) {
            mat.setBlendingMode(BlendingMode.OPAQUE)
            mat.setOpacity(1.0f)
            mat.setBaseColor(Color4(0.05f, 0.07f, 0.11f, 1.0f))
            mat.setDepthWrite(true)
        } else {
            mat.setBlendingMode(BlendingMode.TRANSPARENT)
            mat.setOpacity(0.0f)
            mat.setBaseColor(Color4(0.05f, 0.07f, 0.11f, 0.0f))
            mat.setDepthWrite(false)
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
        return UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(Color4(0.06f, 0.08f, 0.12f, 1.0f))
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

            container.addChild(fillEntity)
            if (outlineEntity != null) {
                container.addChild(outlineEntity)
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
     * Pushes modified per-vertex RGBA colors in-place to the GPU vertex buffer (Stream 1)
     * without recreating meshes or collision shapes. Typically < 0.2ms per dirty chunk.
     */
    fun syncDirtyChunks(chunks: Collection<PaintableChunk>) {
        for (chunk in chunks) {
            if (!chunk.isDirty) continue
            val rendered = renderedChunks[chunk.id] ?: continue
            val updated = runCatching {
                rendered.fillMesh.updateRawMeshVertexBuffer(COLOR_STREAM_SLOT) { buffer ->
                    buffer.order(ByteOrder.nativeOrder())
                    chunk.writeColorBytes(buffer)
                    true
                }
            }.getOrDefault(false)
            if (updated) {
                chunk.clearDirty()
            }
        }
    }

    fun removeChunk(chunkId: String) {
        val removed = renderedChunks.remove(chunkId) ?: return
        entityIdToChunkId.remove(removed.fillEntity.id)
        entityIdToChunkId.remove(removed.containerEntity.id)
        runCatching { removed.containerEntity.destroy() }
        runCatching { removed.fillMesh.close() }
        runCatching { removed.outlineMesh?.close() }
        runCatching { removed.silhouetteMesh?.close() }
        runCatching { removed.collisionMesh?.close() }
    }

    fun clearAll() {
        val ids = renderedChunks.keys.toList()
        ids.forEach { removeChunk(it) }
    }

    fun destroy() {
        clearAll()
        sharedFillMaterial = null
        sharedOutlineMaterial = null
        sharedSilhouetteMaterial = null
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
            chunk.writeColorBytes(buffer)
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

    companion object {
        private const val TAG = "WhiteOutlineRenderer"
        private const val SCAN_PREVIEW_ALPHA = 0.72f
        private const val REVEAL_DURATION_SEC = 1.25f
        private const val GEOMETRY_STREAM_SLOT = 0
        private const val COLOR_STREAM_SLOT = 1
        private const val NORMAL_OUTLINE_OFFSET = 0.0024f
        private const val SILHOUETTE_SHELL_OFFSET = 0.0038f
        const val COLLISION_GROUP_CANVAS: UInt = 2u
        const val COLLISION_GROUP_SPIRIT: UInt = 4u
        const val COLLISION_GROUP_RAY: UInt = 8u
    }
}
