package com.blankcanvas.spatial.core.mesh

import android.util.Log
import com.blankcanvas.spatial.core.paint.PaintableChunk
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.DirectionalLightComponent
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.Material
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshIndexSizeType
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.MeshVertexAttribute
import com.pico.spatial.core.ecs.resource.MeshVertexAttributeType
import com.pico.spatial.core.ecs.resource.PhysicallyBasedMaterial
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
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import java.nio.ByteOrder
import java.nio.ByteBuffer

enum class CanvasOpacityMode(
    val shortLabelZh: String,
    val labelZh: String,
    val alpha: Float,
) {
    IMMERSIVE("沉浸100%", "沉浸白界 (100%)", 1.0f),
    LIGHT_PASSTHROUGH("轻透视80%", "轻透视 (80%)", 0.80f),
    SAFETY_PASSTHROUGH("透视55%", "画布不透明度 55%", 0.55f),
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

    private data class BakedZoneFill(
        val zone: SurfaceZone,
        val entity: ModelEntity,
        val mesh: MeshResource,
        val chunkIndices: IntArray,
        val localVertexIndices: IntArray,
        var background: ByteArray?=null,
    )

    private data class BakedBatch(
        val containerEntity: Entity,
        val zoneFills: List<BakedZoneFill>,
        val collisionEntity: Entity,
        val outlineEntity: ModelEntity?,
        val outlineMesh: MeshResource?,
        val silhouetteEntity: ModelEntity?,
        val silhouetteMesh: MeshResource?,
        val collisionMesh: MeshResource?,
        val chunks: List<PaintableChunk>,
        val bounds: BoundingBox,
        var outlineAttached: Boolean = true,
        var silhouetteAttached: Boolean = true,
        var styleAccentEntity: ModelEntity? = null,
        var styleAccentMesh: MeshResource? = null,
        var toyStudsEntity: ModelEntity? = null,
        var toyStudsMesh: MeshResource? = null,
    )

    private val previewIndex = ScanPreviewIndex()
    private data class ScanPage(val entity: ModelEntity, val stream: DynamicColorMesh)
    private val previewPages = mutableMapOf<Int, ScanPage>()
    private var previewXyz: FloatArray? = null
    private var previewColors: ByteArray? = null
    private var previewUploads = 0
    private val previewMaterial by lazy {
        UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
            setCullingMode(MaterialCullingMode.NONE)
            setApplyToneMapping(false)
            applyAlphaToMaterial(this, WorldVisualStyle.SCAN_VEIL_ALPHA)
            toGlobal()
        }
    }
    private var nextPreviewRetry = 0L
    private var lastPreviewUpload = 0L

    /** Coalesce repeated tracker changes. Only the temporary, non-interactive view is shared. */
    fun stageScanChunk(chunk: PaintableChunk) {
        if (renderedChunks.containsKey(chunk.id)) removeChunk(chunk.id)
        previewIndex.put(chunk.data)
    }

    fun uploadScanPage() {
        val page = previewIndex.pending ?: return
        if (!scanningPreviewActive) return
        val now = System.nanoTime()
        if (now < nextPreviewRetry) return
        if (page >= previewIndex.pageCount) {
            releaseScanPage(page)
            previewIndex.uploaded(page)
            return
        }

        // Collapse bursts of updates while still showing progress on a long scan.
        if (now - lastPreviewUpload < 45_000_000L) return
        lastPreviewUpload = now
        val size = previewIndex.pageSize
        val xyz = previewXyz ?: FloatArray(size*9).also { previewXyz = it }
        val colors = previewColors ?: ByteArray(size*12).also { previewColors = it }
        try {
            previewIndex.write(page, xyz, colors)
            val old = previewPages[page]
            if (old == null) {
                val stream = DynamicColorMesh("ScanPage_$page",size*3,xyz,colors)
                var model: ModelEntity? = null
                try {
                    model = ModelEntity(stream.mesh, previewMaterial)
                    rootEntity.addChild(model)
                    previewPages[page] = ScanPage(model,stream)
                } catch (failure: Throwable) {
                    runCatching { model?.destroy() }
                    runCatching { stream.mesh.close() }
                    throw failure
                }
            } else {
                // All pages share staging memory, so repack the entire page before each upload.
                if (!old.stream.upload(0,size*3)) return
            }
            previewIndex.uploaded(page)
            previewUploads++
        } catch (failure: Exception) {
            nextPreviewRetry = now + 500_000_000L
            Log.w(TAG,"Scan preview page $page could not be uploaded",failure)
        }
    }

    private fun releaseScanPage(page: Int) {
        val old = previewPages.remove(page) ?: return
        runCatching { rootEntity.removeChild(old.entity) }
        runCatching { old.entity.destroy() }
        runCatching { old.stream.mesh.close() }
    }

    suspend fun retirePreviewBeforeBake() {
        if (previewPages.isEmpty()) return
        clearScanPages()
        // Give the renderer a frame to process the release before allocating zone meshes.
        kotlinx.coroutines.delay(17)
    }

    private fun clearScanPages() {
        if (previewUploads > 0) {
            Log.i(TAG,"Scan preview pages=${previewPages.size} uploads=$previewUploads triangles=${previewIndex.triangles}")
        }
        previewPages.keys.toList().forEach(::releaseScanPage)
        previewIndex.clear()
        previewXyz = null
        previewColors = null
        previewUploads = 0
        nextPreviewRetry = 0L
        lastPreviewUpload = 0L
    }

    private val renderedChunks = LinkedHashMap<String, RenderedChunk>()
    private val entityIdToChunkId = HashMap<Long, String>()
    private var bakedBatch: BakedBatch? = null
    private var contourGroup: DrawOrderGroup? = null

    internal fun setContourGroup(group: DrawOrderGroup?) {
        if (group === contourGroup) return
        val batch = bakedBatch
        check(group == null || batch != null)
        contourGroup = group
        val mode = if (group == null) BlendingMode.OPAQUE else BlendingMode.TRANSPARENT
        applyAlphaToAllFillMaterials(currentRenderedAlpha)
        sharedOutlineMaterial?.setBlendingMode(mode)
        sharedToyStudsMaterial?.setBlendingMode(mode)
        if (batch == null) return
        for (fill in batch.zoneFills) fill.entity.contourOrder(group, 2)
        batch.outlineEntity?.contourOrder(group, 3)
        batch.silhouetteEntity?.contourOrder(group, 3)
        batch.styleAccentEntity?.contourOrder(group, 3)
        batch.toyStudsEntity?.contourOrder(group, 3)
    }
    private var roomHidden = false
    private var collisionSuspended = false

    /** Miniature geometry can occupy the space between the user and the dock.
     * Suppressing paint alone still lets its SDK collider intercept UI rays. */
    internal fun setMiniature(enabled: Boolean) {
        if (enabled == collisionSuspended) return
        val batch = bakedBatch ?: return
        if (enabled) batch.containerEntity.removeChild(batch.collisionEntity)
        else batch.containerEntity.addChild(batch.collisionEntity)
        collisionSuspended = enabled
    }

    /** Reveal the real background and remove the stale collider together, without rebaking. */
    internal fun hideLockedRoom(hide: Boolean) {
        val batch = bakedBatch ?: return
        if (hide == roomHidden) return
        if (hide) rootEntity.removeChild(batch.containerEntity) else rootEntity.addChild(batch.containerEntity)
        roomHidden = hide
    }

    private val styleTextures = ProceduralStyleTextures()
    private val atelierMaterials = AtelierMaterials()

    internal suspend fun prepareAtelier(assets: android.content.res.AssetManager) {
        atelierMaterials.prepare(assets) { applyAlphaToMaterial(it, currentRenderedAlpha) }
    }

    private data class StylePlan(
        val room: BakedBatch?, val style: WorldVisualStyle, val colors: List<ByteArray>, val light: Boolean
    )
    private var queuedPlan: StylePlan? = null

    /** Workers only read immutable positions, normals and labels. A fill made during preparation
     * is composited from the live ownership bytes at the moment the new colours reach the GPU. */
    suspend fun prepareStyle(style:WorldVisualStyle,light:Boolean=false,preview:Boolean=false) {
        val room=bakedBatch
        if(queuedPlan?.let { it.room===room && it.style==style && it.light==light }==true) return
        val begin=System.nanoTime()
        styleTextures.retain(currentWorldStyle,style,light)
        queuedPlan=null
        val buffers=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val lighting=if(style.hasMobile && room!=null) RoomLight().also { light ->
                room.chunks.forEach { light.add(it) }
            } else null
            room?.zoneFills?.map { z ->
                val colors=ByteArray(z.localVertexIndices.size*4)
                val out=ByteBuffer.wrap(colors)
                for(k in z.localVertexIndices.indices) {
                    if(k%2048==0) kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]?.let {
                        if(!it.isActive) throw kotlinx.coroutines.CancellationException()
                    }
                    val chunk=room.chunks[z.chunkIndices[k]]
                    chunk.writeSingleVertexColor(z.localVertexIndices[k],out,style,backgroundOnly=true)
                    lighting?.apply(chunk,z.localVertexIndices[k],z.zone,colors,k*4)
                }
                colors
            }.orEmpty()
        }
        val shaded=System.nanoTime()
        if(!style.usesPbr && zonePbrMaterials.isNotEmpty()) styleTextures.prepareNeutral()
        styleTextures.prepareStyle(style,light,preview)
        if (bakedBatch===room) queuedPlan=StylePlan(room,style,buffers,light)
        Log.i("BlankCanvasPerf","stylePrep name=${style.id} light=$light shadeUs=${(shaded-begin)/1000} textureUs=${(System.nanoTime()-shaded)/1000}")
    }

    private val zoneFillMaterials = HashMap<SurfaceZone, UnlitMaterial>()
    private val zonePbrMaterials = HashMap<SurfaceZone, PhysicallyBasedMaterial>()
    private var studioKeyLightEntity: Entity? = null
    private var studioFillLightEntity: Entity? = null
    private var studioLightsAttached: Boolean = false
    private var showStyleOutlines: Boolean = false
    private var sharedFillMaterial: UnlitMaterial? = null
    private var sharedOutlineMaterial: UnlitMaterial? = null
    private var sharedSilhouetteMaterial: UnlitMaterial? = null
    private var sharedScanGridMaterial: UnlitMaterial? = null
    private var sharedStyleAccentMaterial: UnlitMaterial? = null
    private var sharedToyStudsMaterial: UnlitMaterial? = null
    private var currentOpacityMode: CanvasOpacityMode = CanvasOpacityMode.IMMERSIVE
    private var currentWorldStyle: WorldVisualStyle = WorldVisualStyle.PURE_WHITE_INK
    private var scanningPreviewActive: Boolean = false
    private var currentRenderedAlpha: Float = 1.0f
    private var targetRenderedAlpha: Float = 1.0f

    /**
     * Switches the active [WorldVisualStyle] instantaneously across the entire scanned room
     * (swapping all 8 seamless 512x512 zone textures + Unlit/PBR materials + 2-point studio lights
     * + vertex shading + contours) without losing any paint strokes!
     */
    fun setWorldVisualStyle(style: WorldVisualStyle, chunks: Collection<PaintableChunk>) {
        val plan=queuedPlan?.takeIf { it.style==style && it.room===bakedBatch }
        if (currentWorldStyle == style) {
            if (plan != null && styleTextures.activeLight != plan.light) {
                styleTextures.activeLight = plan.light
                applyActiveTexturesToZoneMaterials()
                queuedPlan=null
            }
            return
        }
        queuedPlan=null
        styleTextures.activeLight = plan?.light ?: false
        val changedShader=currentWorldStyle.usesPbr!=style.usesPbr
        val start=System.nanoTime()
        bakedBatch?.zoneFills?.forEachIndexed { i, zone -> zone.background=plan?.colors?.getOrNull(i) }
        currentWorldStyle = style
        syncStudioLightsForStyle()
        applyActiveTexturesToZoneMaterials()
        if(changedShader || inAtelier) syncBakedBatchZoneMaterials()
        val bound=System.nanoTime()
        applyActiveStyleToLineAndSilhouetteMaterials()
        syncOutlineAndSilhouetteAttachment()
        chunks.forEach { it.markDirty() }
        syncDirtyChunks(chunks)
        val colored=System.nanoTime()
        rebuildStyleOverlaysForBakedBatch()
        Log.i("BlankCanvasPerf","styleApply name=${style.id} bindUs=${(bound-start)/1000} colorUs=${(colored-bound)/1000} overlayUs=${(System.nanoTime()-colored)/1000} prepared=${plan!=null}")
    }

    /**
     * Toggles architectural ink outlines & 360° silhouettes for non-white stylized worlds
     * (`PURE_WHITE_INK` and active scan mode always keep outlines ON).
     */
    fun setShowStyleOutlines(show: Boolean) {
        if (showStyleOutlines == show) return
        showStyleOutlines = show
        syncOutlineAndSilhouetteAttachment()
    }

    /**
     * Switches white-model fill opacity in O(1) across all chunks so users can blend the
     * stylized world with live real-world passthrough (Route A safety mode) while keeping
     * architectural outlines and curved-surface silhouettes razor sharp.
     */
    fun setCanvasOpacityMode(mode: CanvasOpacityMode) {
        currentOpacityMode = mode
        if (inAtelier) AtelierScenery.show(mode == CanvasOpacityMode.IMMERSIVE)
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
        syncStudioLightsForStyle()
        applyActiveStyleToLineAndSilhouetteMaterials()
        syncOutlineAndSilhouetteAttachment()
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
        if (sharedFillMaterial != null || zoneFillMaterials.isNotEmpty() || zonePbrMaterials.isNotEmpty()) {
            val diff = targetRenderedAlpha - currentRenderedAlpha
            if (kotlin.math.abs(diff) < 0.003f) {
                if (currentRenderedAlpha != targetRenderedAlpha) {
                    currentRenderedAlpha = targetRenderedAlpha
                    applyAlphaToAllFillMaterials(currentRenderedAlpha)
                }
            } else {
                val step = (dt * 3.8f).coerceAtMost(1f)
                currentRenderedAlpha += diff * step
                applyAlphaToAllFillMaterials(currentRenderedAlpha)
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
        if (kotlin.math.abs(targetRenderedAlpha - currentRenderedAlpha) < 0.005f) {
            currentRenderedAlpha = targetRenderedAlpha
            applyAlphaToAllFillMaterials(currentRenderedAlpha)
        }
    }

    private fun applyAlphaToAllFillMaterials(alpha: Float) {
        sharedFillMaterial?.let { applyAlphaToMaterial(it, alpha) }
        for (mat in zoneFillMaterials.values) {
            applyAlphaToMaterial(mat, alpha)
        }
        if (inAtelier) atelierMaterials.each { applyAlphaToMaterial(it, alpha) }
        for (mat in zonePbrMaterials.values) {
            applyAlphaToPbrMaterial(mat, alpha)
        }
        sharedSilhouetteMaterial?.let { applyAlphaToSilhouette(it, alpha.coerceIn(0.18f, 1.0f)) }
    }

    private fun applyAlphaToMaterial(mat: UnlitMaterial, alpha: Float) {
        val a = alpha.coerceIn(0.18f, 1.0f)
        if (a >= 0.992f && contourGroup == null) {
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
    }

    private fun applyAlphaToPbrMaterial(mat: PhysicallyBasedMaterial, alpha: Float) {
        val a = alpha.coerceIn(0.18f, 1.0f)
        if (a >= 0.992f && contourGroup == null) {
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
    }

    private fun shouldUsePbrNow(): Boolean = currentWorldStyle.usesPbr && !scanningPreviewActive

    private var inAtelier = false

    internal fun refreshAtelierColors() {
        if (!inAtelier) return
        val batch = bakedBatch ?: return
        queuedPlan = null
        batch.zoneFills.forEach { it.background = null }
        syncBakedBatchZoneMaterials()
        batch.chunks.forEach { it.markDirty() }
        syncDirtyChunks(batch.chunks)
        syncOutlineAndSilhouetteAttachment()
    }

    private fun shouldDisplayOutlinesNow(): Boolean =
        scanningPreviewActive || (currentWorldStyle == WorldVisualStyle.PURE_WHITE_INK && !inAtelier) || showStyleOutlines

    private fun activeMaterialForZone(zone: SurfaceZone, authored: Boolean = inAtelier): Material {
        if (authored && !AtelierRoom.white && currentWorldStyle == WorldVisualStyle.PURE_WHITE_INK) {
            atelierMaterials.get(zone)?.let { return it }
        }
        return if (shouldUsePbrNow()) getOrCreateZonePbrMaterial(zone) else getOrCreateZoneFillMaterial(zone)
    }

    private fun syncBakedBatchZoneMaterials() {
        val batch = bakedBatch ?: return
        for (zf in batch.zoneFills) {
            runCatching {
                zf.entity.components.set(ModelComponent(zf.mesh, activeMaterialForZone(zf.zone)))
            }.onFailure { Log.w(TAG, "Failed to swap material for ${zf.zone}: ${it.message}") }
        }
    }

    private fun applyActiveTexturesToZoneMaterials() {
        for ((zone, mat) in zoneFillMaterials) {
            runCatching {
                mat.setBaseColorTextureParameter(styleTextures.getTextureParameter(currentWorldStyle, zone))
            }.onFailure { Log.w(TAG, "Failed to update unlit texture for $zone: ${it.message}") }
        }
        if (shouldUsePbrNow()) {
            for ((zone, pbrMat) in zonePbrMaterials) {
                syncPbrPropertiesForStyle(zone, pbrMat)
            }
        } else for (mat in zonePbrMaterials.values) {
            mat.setBaseColorTextureParameter(styleTextures.getNeutralWhiteParameter())
        }
    }

    private fun syncPbrPropertiesForStyle(zone: SurfaceZone, mat: PhysicallyBasedMaterial) {
        runCatching {
            mat.setBaseColorTextureParameter(styleTextures.getTextureParameter(currentWorldStyle, zone))
            if (currentWorldStyle == WorldVisualStyle.TOY_BRICK) {
                mat.setRoughness(zone.toyRoughness)
                mat.setMetallic(zone.toyMetallic)
                // Gentle warm ambient lift keeps shadow crevices rich & vibrant without milky washout
                mat.setEmissiveColor(Color4(0.055f, 0.048f, 0.042f, 1.0f))
            } else {
                mat.setRoughness(zone.scifiRoughness)
                mat.setMetallic(zone.scifiMetallic)
                mat.setEmissiveColor(Color4(0.045f, 0.075f, 0.115f, 1.0f))
            }
            applyAlphaToPbrMaterial(mat, currentRenderedAlpha)
        }.onFailure { Log.w(TAG, "Failed to sync PBR properties for $zone: ${it.message}") }
    }

    private fun getOrCreateZoneFillMaterial(zone: SurfaceZone): UnlitMaterial {
        zoneFillMaterials[zone]?.let { return it }
        return UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(Color4.WHITE)
            setPolygonFillMode(PolygonFillMode.FILL)
            setCullingMode(MaterialCullingMode.NONE)
            setApplyToneMapping(false)
            if(currentWorldStyle!=WorldVisualStyle.PURE_WHITE_INK) runCatching {
                setBaseColorTextureParameter(styleTextures.getTextureParameter(currentWorldStyle, zone))
            }.onFailure { Log.w(TAG, "Failed to bind initial unlit texture for $zone: ${it.message}") }
            applyAlphaToMaterial(this, currentRenderedAlpha)
            toGlobal()
        }.also { zoneFillMaterials[zone] = it }
    }

    private fun getOrCreateZonePbrMaterial(zone: SurfaceZone): PhysicallyBasedMaterial {
        zonePbrMaterials[zone]?.let {
            syncPbrPropertiesForStyle(zone, it)
            return it
        }
        return PhysicallyBasedMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(Color4.WHITE)
            setPolygonFillMode(PolygonFillMode.FILL)
            setCullingMode(MaterialCullingMode.NONE)
            toGlobal()
            syncPbrPropertiesForStyle(zone, this)
        }.also { zonePbrMaterials[zone] = it }
    }

    /**
     * Mounts a balanced 2-point studio [DirectionalLightComponent] rig (Key + Soft Fill) whenever
     * a PBR world (`TOY_BRICK` / `SCIFI_DECK`) is active so walls, roofs, wood, ceramic, and alloy
     * surfaces exhibit real dynamic directional shading & moving specular highlights at 60 FPS!
     */
    private fun syncStudioLightsForStyle() {
        val wantLights = shouldUsePbrNow()
        if (!wantLights) {
            if (studioLightsAttached) {
                studioKeyLightEntity?.let { runCatching { rootEntity.removeChild(it) } }
                studioFillLightEntity?.let { runCatching { rootEntity.removeChild(it) } }
                studioLightsAttached = false
            }
            return
        }

        val isToy = currentWorldStyle == WorldVisualStyle.TOY_BRICK
        val keyColor = if (isToy) Color4(1.00f, 0.92f, 0.78f, 1.0f) else Color4(0.86f, 0.96f, 1.00f, 1.0f)
        val keyIntensity = if (isToy) 2.75f else 2.65f
        val fillColor = if (isToy) Color4(0.76f, 0.82f, 0.98f, 1.0f) else Color4(0.44f, 0.86f, 1.00f, 1.0f)
        val fillIntensity = if (isToy) 1.15f else 1.15f

        val keyEnt = studioKeyLightEntity ?: Entity().apply {
            setName("StudioPbrKeyLight")
            // Shines diagonally down-forward-left like a warm playroom desk lamp / orbital starlight
            components.set(
                TransformComponent(
                    Vector3(0f, 3.0f, 0f),
                    quatFromNegZToDir(Vec3f(-0.46f, -0.78f, -0.42f)),
                    Vector3(1f, 1f, 1f),
                ),
            )
            components.set(DirectionalLightComponent(keyColor, keyIntensity, false))
        }.also { studioKeyLightEntity = it }

        val fillEnt = studioFillLightEntity ?: Entity().apply {
            setName("StudioPbrFillLight")
            // Opposing gentle bounce light illuminating back-facing walls & furniture sides
            components.set(
                TransformComponent(
                    Vector3(0f, 2.2f, 0f),
                    quatFromNegZToDir(Vec3f(0.56f, -0.36f, 0.74f)),
                    Vector3(1f, 1f, 1f),
                ),
            )
            components.set(DirectionalLightComponent(fillColor, fillIntensity, false))
        }.also { studioFillLightEntity = it }

        keyEnt.components[DirectionalLightComponent::class.java]?.apply {
            color = keyColor
            intensity = keyIntensity
        }
        fillEnt.components[DirectionalLightComponent::class.java]?.apply {
            color = fillColor
            intensity = fillIntensity
        }

        if (!studioLightsAttached) {
            runCatching { rootEntity.addChild(keyEnt) }
            runCatching { rootEntity.addChild(fillEnt) }
            studioLightsAttached = true
        }
    }

    private fun syncOutlineAndSilhouetteAttachment() {
        val batch = bakedBatch ?: return
        val wantOutlines = shouldDisplayOutlinesNow()
        val wantSilhouette = wantOutlines && currentRenderedAlpha >= 0.992f && !scanningPreviewActive

        batch.outlineEntity?.let { outEnt ->
            if (wantOutlines && !batch.outlineAttached) {
                runCatching { batch.containerEntity.addChild(outEnt) }
                batch.outlineAttached = true
            } else if (!wantOutlines && batch.outlineAttached) {
                runCatching { batch.containerEntity.removeChild(outEnt) }
                batch.outlineAttached = false
            }
        }
        batch.silhouetteEntity?.let { silEnt ->
            if (wantSilhouette && !batch.silhouetteAttached) {
                runCatching { batch.containerEntity.addChild(silEnt) }
                batch.silhouetteAttached = true
            } else if (!wantSilhouette && batch.silhouetteAttached) {
                runCatching { batch.containerEntity.removeChild(silEnt) }
                batch.silhouetteAttached = false
            }
        }
    }

    /**
     * Hides the inverted-hull backface shell whenever the surface is semi-transparent
     * (Holographic Scan Veil or Safety Passthrough) or when style outlines are toggled off.
     */
    private fun applyAlphaToSilhouette(mat: UnlitMaterial, fillAlpha: Float) {
        val opaque = fillAlpha >= 0.992f && !scanningPreviewActive && shouldDisplayOutlinesNow()
        val sr = currentWorldStyle.silhouetteR
        val sg = currentWorldStyle.silhouetteG
        val sb = currentWorldStyle.silhouetteB
        if (opaque) {
            mat.setBlendingMode(if (contourGroup == null) BlendingMode.OPAQUE else BlendingMode.TRANSPARENT)
            mat.setOpacity(1.0f)
            mat.setBaseColor(Color4(sr, sg, sb, 1.0f))
            mat.setDepthWrite(true)
        } else {
            mat.setBlendingMode(BlendingMode.TRANSPARENT)
            mat.setOpacity(0.0f)
            mat.setBaseColor(Color4(sr, sg, sb, 0.0f))
            mat.setDepthWrite(false)
        }
        syncOutlineAndSilhouetteAttachment()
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
        if (batch.containerEntity.id == entity.id || batch.collisionEntity.id == entity.id) return true
        return batch.zoneFills.any { it.entity.id == entity.id }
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
        detail: Boolean = false,
    ) {
        removeChunk(chunk.id)
        if (chunk.vertexCount == 0 || chunk.triangleCount == 0) return

        if (animateReveal) {
            chunk.setScanRevealProgress(0.02f)
        } else {
            chunk.setScanRevealProgress(1.0f)
        }

        try {
            val fillMesh = buildDynamicFillMesh(chunk, detail)
            // A 5 mm grid rendered as black wireframe overwhelms small objects.
            // In preview show the actual normals in cyan, without touching ink data.
            val skipOutline = (detail || chunk.data.hasExtractedContours) && chunk.data.contourEdges.size < 2
            val outlineMesh = if (skipOutline) null else buildOutlineMesh(chunk)
            val fillMat = if (detail) candidateMaterial else getOrCreateFillMaterial()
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
     * Merge the worker-prepared zones into one fill per material, plus shared
     * collision, outline and silhouette geometry.
     */
    suspend fun bakeLockedRoomBatch(chunks: Collection<PaintableChunk>, mouseShell:Boolean=false, progress: (Int) -> Unit): Boolean {
        // All SDK objects stay on Main. Release it between uploads and preserve the old scene
        // until the replacement has a collider, materials and a complete set of meshes.
        val allocated = ArrayList<MeshResource>()
        var pendingContainer: Entity? = null
        var lastYield=System.nanoTime()
        var maxSlice=0L
        var yielded=0
        var worstAt=0
        suspend fun nextFrame(percent: Int, force:Boolean=false) {
            val elapsed=System.nanoTime()-lastYield
            if(elapsed>maxSlice) { maxSlice=elapsed;worstAt=percent }
            // Let several small resources fit within a frame. Bound main-thread work, never
            // deliberately add one refresh per tiny zone when the driver has finished early.
            if(force || elapsed>=4_000_000L) {
                progress(percent)
                yielded++
                kotlinx.coroutines.delay(12L)
                lastYield=System.nanoTime()
            }
        }
        val bakeStarted = System.nanoTime()
        val valid = chunks.filter { it.vertexCount > 0 && it.triangleCount > 0 }
        if (valid.isEmpty()) return false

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
            nextFrame(5,true)
            val partitions = valid.map { it.roomZones }
            val bakedZoneMeshes = ArrayList<Triple<SurfaceZone, MeshResource, Pair<IntArray, IntArray>>>(8)
            for (zone in SurfaceZone.entries) {
                val z = zone.ordinal
                val vertexCount = partitions.sumOf { it[z]?.vertices?.size ?: 0 }
                if (vertexCount == 0) continue
                val zChunks = IntArray(vertexCount)
                val zVerts = IntArray(vertexCount)
                val zIndices = IntArray(partitions.sumOf { it[z]?.indices?.size ?: 0 })
                var offset = 0
                var index = 0
                for (chunk in partitions.indices) {
                    val part = partitions[chunk][z] ?: continue
                    zChunks.fill(chunk, offset, offset + part.vertices.size)
                    part.vertices.copyInto(zVerts, offset)
                    for (v in part.indices) zIndices[index++] = offset + v
                    offset += part.vertices.size
                }
                val zDesc = RawMeshDescriptorBuilder().use { b ->
                    b
                        // Keep both UV sets resident. Theme changes only swap the material.
                        .streamLayout(RawMeshStreamLayout(GEOMETRY_STREAM_SLOT, 0, RoomZone.STRIDE * Float.SIZE_BYTES))
                        // Stream 1: Dynamic per-vertex COLOR RGBA UBYTE4 = 4B stride
                        .streamLayout(RawMeshStreamLayout(COLOR_STREAM_SLOT, 0, 4))
                        .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.POSITION, MeshVertexAttributeType.FLOAT3, false, 0, GEOMETRY_STREAM_SLOT))
                        .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.NORMAL, MeshVertexAttributeType.FLOAT3, false, 12, GEOMETRY_STREAM_SLOT))
                        .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.UV0, MeshVertexAttributeType.FLOAT2, false, 24, GEOMETRY_STREAM_SLOT))
                        .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.UV1, MeshVertexAttributeType.FLOAT2, false, 32, GEOMETRY_STREAM_SLOT))
                        .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.COLOR, MeshVertexAttributeType.UBYTE4, true, 0, COLOR_STREAM_SLOT))
                        .vertexCount(zChunks.size)
                        .indexCount(zIndices.size)
                        .indexType(MeshIndexSizeType.UNSIGNED_INT)
                        .isDynamic(true)
                        .boundingBox(bounds)
                        .addSubMesh(0, zIndices.size, 0, "baked_fill_${zone.name}", PrimitiveType.TRIANGLES)
                        .build()
                }
                val rawZone = RawMesh.create(zDesc)
                rawZone.populateVertexBuffer(GEOMETRY_STREAM_SLOT) { buffer ->
                    buffer.order(ByteOrder.nativeOrder())
                    val view = buffer.asFloatBuffer()
                    for (partition in partitions) partition[z]?.let { view.put(it.geometry) }
                    buffer.position(buffer.position() + view.position() * Float.SIZE_BYTES)
                    true
                }
                rawZone.populateVertexBuffer(COLOR_STREAM_SLOT) { buffer ->
                    buffer.order(ByteOrder.nativeOrder())
                    for (i in partitions.indices) {
                        val part = partitions[i][z] ?: continue
                        val chunk = valid[i]
                        if (currentWorldStyle == WorldVisualStyle.PURE_WHITE_INK && chunk.pristine && chunk.data.atelier == null && part.white != null) {
                            buffer.put(part.white)
                        } else {
                            for (v in part.vertices) chunk.writeSingleVertexColor(v, buffer, currentWorldStyle)
                        }
                    }
                    true
                }
                rawZone.populateIndicesBuffer { buffer ->
                    buffer.order(ByteOrder.nativeOrder())
                    buffer.asIntBuffer().put(zIndices)
                    buffer.position(buffer.position() + zIndices.size * Int.SIZE_BYTES)
                    true
                }
                val meshRes = MeshResource.createWithRawMesh(rawZone, "baked_room_fill_${zone.name}")
                allocated.add(meshRes)
                bakedZoneMeshes.add(Triple(zone, meshRes, zChunks to zVerts))
                nextFrame(10 + 5 * z)
            }

            val zonesReady = System.nanoTime()
            // On the emulator the mouse already supplies a gaze ray. A low-poly inward picking
            // surface avoids asking the physics service to cook the entire scene twice. Resolve
            // the exact hit using the same room BVH as the brush, including historical samples.
            // Device controllers keep their precise surface collision mesh and origin.
            val shell=if(mouseShell) PointerShell.build(Vec3f(minX,minY,minZ),Vec3f(maxX,maxY,maxZ)) else null
            val colSize=shell?.indices?.size ?: (totalFillIndices*2)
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
                    .vertexCount(shell?.let { it.vertices.size/3 } ?: totalFillVerts)
                    .indexCount(colSize)
                    .indexType(MeshIndexSizeType.UNSIGNED_INT)
                    .isDynamic(false)
                    .boundingBox(bounds)
                    .addSubMesh(0, colSize, 0, "baked_col_submesh", PrimitiveType.TRIANGLES)
                    .build()
            }
            val collisionIndices = shell?.indices ?: kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                val packed = IntArray(totalFillIndices * 2)
                var cursor = 0
                var vOff = 0
                for (c in valid) {
                    val idx = c.data.indices
                    var t = 0
                    while (t + 2 < idx.size) {
                        val i0 = idx[t] + vOff
                        val i1 = idx[t + 1] + vOff
                        val i2 = idx[t + 2] + vOff
                        packed[cursor++] = i0; packed[cursor++] = i1; packed[cursor++] = i2
                        packed[cursor++] = i0; packed[cursor++] = i2; packed[cursor++] = i1
                        t += 3
                    }
                    vOff += c.vertexCount
                }
                packed
            }
            val rawCol = RawMesh.create(colDesc)
            rawCol.populateVertexBuffer(0) { buffer ->
                buffer.order(ByteOrder.nativeOrder())
                val view = buffer.asFloatBuffer()
                if(shell!=null) view.put(shell.vertices) else for (c in valid) view.put(c.data.positions)
                buffer.position(buffer.position() + view.position() * Float.SIZE_BYTES)
                true
            }
            rawCol.populateIndicesBuffer { buffer ->
                buffer.order(ByteOrder.nativeOrder())
                buffer.asIntBuffer().put(collisionIndices)
                buffer.position(buffer.position() + collisionIndices.size * Int.SIZE_BYTES)
                true
            }
            val collisionMesh = MeshResource.createWithRawMesh(rawCol, "baked_room_col")
            allocated.add(collisionMesh)
            nextFrame(55, true)

            // 3. Single merged Architectural Ink Outline Mesh (PrimitiveType.LINES)
            // Includes explicit UBYTE4 white COLOR so UnlitMaterial multiplies baseColor * (1,1,1,1)
            // cleanly with zero uninitialized vertex-color RGB rainbow artifacts.
            // All source geometry is immutable for this scan generation. Only prepare the
            // two streams here, leaving SDK calls and the final atomic swap on Main.
            val packStarted = System.nanoTime()
            val (edgeData, shellData) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                val edges = if (totalOutlineIndices >= 2) RoomMeshData.offset(
                    valid.filter { it.data.contourEdges.size >= 2 }, true, NORMAL_OUTLINE_OFFSET
                ) else null
                val shells = if (totalSilIndices > 0) RoomMeshData.offset(
                    valid.filter(::shouldUseSilhouette), false, SILHOUETTE_SHELL_OFFSET
                ) else null
                edges to shells
            }
            val packElapsed = System.nanoTime() - packStarted
            lastYield = System.nanoTime()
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
                val prepared = checkNotNull(edgeData)
                rawOut.populateVertexBuffer(0) { prepared.writeVertices(it) }
                rawOut.populateIndicesBuffer { prepared.writeIndices(it) }
                MeshResource.createWithRawMesh(rawOut, "baked_room_outline")
            } else {
                null
            }

            outlineMesh?.let(allocated::add)
            nextFrame(62)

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
                val prepared = checkNotNull(shellData)
                rawSil.populateVertexBuffer(0) { prepared.writeVertices(it) }
                rawSil.populateIndicesBuffer { prepared.writeIndices(it) }
                MeshResource.createWithRawMesh(rawSil, "baked_room_silhouette")
            } else {
                null
            }

            silhouetteMesh?.let(allocated::add)
            val meshesReady = System.nanoTime()
            nextFrame(70)

            val container = Entity().apply { setName("BakedRoomBatch") }
            pendingContainer = container
            val collisionEntity = Entity().apply {
                setName("BakedRoomCollision")
                components.set(InteractableComponent())
                components.set(buildCanvasCollisionComponent(collisionMesh))
            }
            container.addChild(collisionEntity)
            nextFrame(78)

            val zoneFills = ArrayList<BakedZoneFill>(bakedZoneMeshes.size)
            val atelier = valid.any { it.data.atelier != null }
            if (atelier) atelierMaterials.each { applyAlphaToMaterial(it,currentRenderedAlpha) }
            for ((zone, zMesh, refs) in bakedZoneMeshes) {
                val zMat = activeMaterialForZone(zone,atelier)
                val zEnt = ModelEntity(zMesh, zMat).apply {
                    setName("BakedRoomFill_${zone.name}")
                }
                container.addChild(zEnt)
                zoneFills.add(BakedZoneFill(zone, zEnt, zMesh, refs.first, refs.second))
                nextFrame(80+zoneFills.size)
            }

            val outlineEntity = outlineMesh?.let {
                ModelEntity(it, getOrCreateOutlineMaterial()).apply { setName("BakedRoomOutline") }
            }
            val silhouetteEntity = silhouetteMesh?.let {
                ModelEntity(it, getOrCreateSilhouetteMaterial()).apply { setName("BakedRoomSilhouette") }
            }

            nextFrame(94,true)
            val wantOutlinesNow = if (atelier) showStyleOutlines else shouldDisplayOutlinesNow()
            val silOpaqueNow = wantOutlinesNow && currentRenderedAlpha >= 0.992f && !scanningPreviewActive
            if (outlineEntity != null && wantOutlinesNow) {
                container.addChild(outlineEntity)
            }
            if (silhouetteEntity != null && silOpaqueNow) {
                container.addChild(silhouetteEntity)
            }
            // Atomic swap. No suspension or partial room is exposed during this handoff.
            val swapStart = System.nanoTime()
            clearAll()
            val scanCleared = System.nanoTime()
            rootEntity.addChild(container)

            valid.forEach { it.clearDirty() }
            bakedBatch = BakedBatch(
                containerEntity = container,
                zoneFills = zoneFills,
                collisionEntity = collisionEntity,
                outlineEntity = outlineEntity,
                outlineMesh = outlineMesh,
                silhouetteEntity = silhouetteEntity,
                silhouetteMesh = silhouetteMesh,
                collisionMesh = collisionMesh,
                chunks = valid,
                bounds = bounds,
                outlineAttached = outlineEntity != null && wantOutlinesNow,
                silhouetteAttached = silhouetteEntity != null && silOpaqueNow,
            )
            inAtelier = atelier
            if (inAtelier) runCatching {
                AtelierScenery.attach(container)
                AtelierScenery.show(currentOpacityMode == CanvasOpacityMode.IMMERSIVE)
            }
                .onFailure { Log.w(TAG, "Atelier landscape unavailable", it) }
            pendingContainer = null
            allocated.clear()
            syncStudioLightsForStyle()
            rebuildStyleOverlaysForBakedBatch()
            val attached = System.nanoTime()
            Log.i("BlankCanvasPerf", "batch stagedZonesUs=${(zonesReady-bakeStarted)/1000} stagedOtherUs=${(meshesReady-zonesReady)/1000} clearUs=${(scanCleared-swapStart)/1000} attachUs=${(attached-scanCleared)/1000} yields=$yielded maxStageUs=${maxSlice/1000} worstAt=$worstAt shell=$mouseShell packWorkerUs=${packElapsed/1000}")
            val zoneBreakdown = zoneFills.joinToString(", ") { "${it.zone.name}:${it.chunkIndices.size}v" }
            Log.i(
                TAG,
                "Baked ${valid.size} chunks into ${zoneFills.size}-Zone Hybrid Batch [$zoneBreakdown] (verts=$totalFillVerts, outlineIdx=$totalOutlineIndices, silVerts=$totalSilVerts)",
            )
            return true
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (error: Exception) {
            Log.e(TAG, "Failed to bake locked room batch", error)
            return false
        } finally {
            pendingContainer?.let { runCatching { it.destroy() } }
            allocated.forEach { runCatching { it.close() } }
        }
    }

    /**
     * Pushes modified per-vertex RGBA colors in-place to the GPU vertex buffers (Stream 1)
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
                var allOk = true
                for (zf in batch.zoneFills) {
                    if (zf.chunkIndices.none { batch.chunks[it].isDirty }) continue
                    val ok = runCatching {
                        zf.mesh.updateRawMeshVertexBuffer(COLOR_STREAM_SLOT) { buffer ->
                            buffer.order(ByteOrder.nativeOrder())
                            val cArr = zf.chunkIndices
                            val vArr = zf.localVertexIndices
                            val base=zf.background
                            if(base!=null) {
                                val start=buffer.position()
                                buffer.put(base)
                                if(batch.chunks.any { !it.pristine }) {
                                    for(k in cArr.indices) {
                                        val chunk=batch.chunks[cArr[k]]
                                        val local=vArr[k]
                                        if(chunk.pristine || chunk.getOwner(local)==com.blankcanvas.spatial.core.paint.PaintOwner.UNPAINTED) continue
                                        buffer.position(start+4*k)
                                        chunk.writeSingleVertexColor(local,buffer,currentWorldStyle)
                                    }
                                    buffer.position(start+base.size)
                                }
                            } else for(k in cArr.indices) {
                                batch.chunks[cArr[k]].writeSingleVertexColor(vArr[k],buffer,currentWorldStyle)
                            }
                            true
                        }
                    }.getOrDefault(false)
                    if (!ok) allOk = false
                }
                if (allOk) {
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
        queuedPlan=null
        val batch = bakedBatch ?: return
        bakedBatch = null
        if (collisionSuspended) runCatching { batch.collisionEntity.destroy() }
        collisionSuspended = false
        roomHidden = false
        runCatching { batch.containerEntity.destroy() }
        batch.zoneFills.forEach { runCatching { it.mesh.close() } }
        runCatching { batch.outlineMesh?.close() }
        runCatching { batch.silhouetteMesh?.close() }
        runCatching { batch.styleAccentMesh?.close() }
        runCatching { batch.toyStudsMesh?.close() }
        runCatching { batch.collisionMesh?.close() }
    }

    /**
     * Rebuilds single-Draw-Call style-specific 3D architectural overlays on the locked room batch:
     * - [WorldVisualStyle.TOY_BRICK]: 3D raised LEGO cylindrical studs on horizontal furniture + 0.24m brick seams
     * - [WorldVisualStyle.SCIFI_DECK]: wide 0.85m aerospace bulkhead panel seams
     * - [WorldVisualStyle.PURE_WHITE_INK] / [WorldVisualStyle.GOLDEN_AFTERNOON]: clean zero overlay
     */
    private fun rebuildStyleOverlaysForBakedBatch() {
        val batch = bakedBatch ?: return
        batch.styleAccentEntity?.let { ent ->
            runCatching { batch.containerEntity.removeChild(ent); ent.destroy() }
        }
        batch.styleAccentEntity = null
        batch.styleAccentMesh?.let { runCatching { it.close() } }
        batch.styleAccentMesh = null

        batch.toyStudsEntity?.let { ent ->
            runCatching { batch.containerEntity.removeChild(ent); ent.destroy() }
        }
        batch.toyStudsEntity = null
        batch.toyStudsMesh?.let { runCatching { it.close() } }
        batch.toyStudsMesh = null

        val style = currentWorldStyle
        if (scanningPreviewActive) return

        // 1. Optional style architectural panel / brick seam lines (1 Draw Call)
        if (style.accentGridSpacingMeters > 0.05f && style.accentGridAlpha > 0.01f) {
            runCatching {
                val accentMesh = buildMergedStyleAccentLinesMesh(
                    chunks = batch.chunks,
                    bounds = batch.bounds,
                    spacingMeters = style.accentGridSpacingMeters,
                )
                if (accentMesh != null) {
                    val mat = getOrCreateStyleAccentMaterial().apply {
                        setBaseColor(Color4(style.accentGridR, style.accentGridG, style.accentGridB, style.accentGridAlpha))
                        setOpacity(style.accentGridAlpha)
                    }
                    val ent = ModelEntity(accentMesh, mat).apply { setName("BakedStyleAccentLines") }
                    contourGroup?.let { ent.contourOrder(it, 3) }
                    batch.containerEntity.addChild(ent)
                    batch.styleAccentMesh = accentMesh
                    batch.styleAccentEntity = ent
                }
            }.onFailure { Log.w(TAG, "Failed to build style accent lines: ${it.message}") }
        }

        // 2. Optional 3D raised LEGO cylindrical studs for Toy Brick Studio (1 Draw Call!)
        if (style.enableToyStuds) {
            runCatching {
                val studsMesh = buildToyBrickStudsMesh(batch.chunks, batch.bounds, style)
                if (studsMesh != null) {
                    val mat = getOrCreateToyStudsMaterial()
                    val ent = ModelEntity(studsMesh, mat).apply { setName("BakedToyBrickStuds") }
                    contourGroup?.let {
                        mat.setBlendingMode(BlendingMode.TRANSPARENT)
                        ent.contourOrder(it, 3)
                    }
                    batch.containerEntity.addChild(ent)
                    batch.toyStudsMesh = studsMesh
                    batch.toyStudsEntity = ent
                }
            }.onFailure { Log.w(TAG, "Failed to build 3D Toy Brick studs: ${it.message}") }
        }
    }

    private fun getOrCreateStyleAccentMaterial(): UnlitMaterial {
        val existing = sharedStyleAccentMaterial
        if (existing != null) return existing
        return UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
            setBaseColor(Color4(0.3f, 0.85f, 1.0f, 0.4f))
            setOpacity(0.4f)
            setPolygonFillMode(PolygonFillMode.LINE)
            setCullingMode(MaterialCullingMode.NONE)
            setApplyToneMapping(false)
            setDepthWrite(false)
            toGlobal()
        }.also { sharedStyleAccentMaterial = it }
    }

    private fun getOrCreateToyStudsMaterial(): UnlitMaterial {
        val existing = sharedToyStudsMaterial
        if (existing != null) return existing
        return UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(Color4.WHITE)
            setPolygonFillMode(PolygonFillMode.FILL)
            setCullingMode(MaterialCullingMode.BACK)
            setApplyToneMapping(false)
            toGlobal()
        }.also { sharedToyStudsMaterial = it }
    }

    private fun buildMergedStyleAccentLinesMesh(
        chunks: List<PaintableChunk>,
        bounds: BoundingBox,
        spacingMeters: Float,
    ): MeshResource? {
        val perChunkCap = (2200 / chunks.size.coerceAtLeast(1)).coerceIn(24, 180)
        val collected = ArrayList<FloatArray>(chunks.size)
        var totalFloats = 0
        for (c in chunks) {
            val segs = extractOrthogonalScanGridLines(c.data, spacingMeters = spacingMeters, maxSegments = perChunkCap)
            if (segs.size >= 6) {
                collected.add(segs)
                totalFloats += segs.size
            }
        }
        val vertCount = totalFloats / 3
        if (vertCount < 2) return null

        val desc = RawMeshDescriptorBuilder().use { b ->
            b
                .streamLayout(RawMeshStreamLayout(0, 0, 16))
                .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.POSITION, MeshVertexAttributeType.FLOAT3, false, 0, 0))
                .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.COLOR, MeshVertexAttributeType.UBYTE4, true, 12, 0))
                .vertexCount(vertCount)
                .indexCount(vertCount)
                .indexType(MeshIndexSizeType.UNSIGNED_INT)
                .isDynamic(false)
                .boundingBox(bounds)
                .addSubMesh(0, vertCount, 0, "style_accent_sub", PrimitiveType.LINES)
                .build()
        }
        val raw = RawMesh.create(desc)
        raw.populateVertexBuffer(0) { buffer ->
            buffer.order(ByteOrder.nativeOrder())
            for (segs in collected) {
                var i = 0
                while (i + 2 < segs.size) {
                    buffer.putFloat(segs[i])
                    buffer.putFloat(segs[i + 1])
                    buffer.putFloat(segs[i + 2])
                    buffer.putInt(-1)
                    i += 3
                }
            }
            true
        }
        raw.populateIndicesBuffer { buffer ->
            buffer.order(ByteOrder.nativeOrder())
            for (v in 0 until vertCount) buffer.putInt(v)
            true
        }
        return MeshResource.createWithRawMesh(raw, "baked_style_accent_lines")
    }

    /**
     * Stamps hundreds of studio-shaded 3D raised LEGO cylindrical studs onto scanned horizontal
     * furniture tops (tabletops, window seats, bed platforms, stools, shelves) in ONE Draw Call!
     */
    private fun buildToyBrickStudsMesh(
        chunks: List<PaintableChunk>,
        bounds: BoundingBox,
        style: WorldVisualStyle,
    ): MeshResource? {
        val placements = collectToyStudPlacements(chunks, style)
        if (placements.isEmpty()) return null

        val sides = 8
        // Per stud: 1 top center + 8 top rim + 8 side-top + 8 side-bot = 25 verts; 8 top tris + 16 side tris = 24 tris (72 indices)
        val vertsPerStud = 1 + sides * 3
        val idxPerStud = sides * 9
        val totalVerts = placements.size * vertsPerStud
        val totalIndices = placements.size * idxPerStud

        val desc = RawMeshDescriptorBuilder().use { b ->
            b
                .streamLayout(RawMeshStreamLayout(0, 0, 16))
                .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.POSITION, MeshVertexAttributeType.FLOAT3, false, 0, 0))
                .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.COLOR, MeshVertexAttributeType.UBYTE4, true, 12, 0))
                .vertexCount(totalVerts)
                .indexCount(totalIndices)
                .indexType(MeshIndexSizeType.UNSIGNED_INT)
                .isDynamic(false)
                .boundingBox(bounds)
                .addSubMesh(0, totalIndices, 0, "toy_studs_sub", PrimitiveType.TRIANGLES)
                .build()
        }

        val cosT = FloatArray(sides) { i -> kotlin.math.cos(2.0 * kotlin.math.PI * i / sides).toFloat() }
        val sinT = FloatArray(sides) { i -> kotlin.math.sin(2.0 * kotlin.math.PI * i / sides).toFloat() }
        val studR = 0.028f
        val studH = 0.018f

        val raw = RawMesh.create(desc)
        raw.populateVertexBuffer(0) { buffer ->
            buffer.order(ByteOrder.nativeOrder())
            for (p in placements) {
                // Bright glossy top cap
                val topR = ((p.r * 1.06f).coerceIn(0f, 1f) * 255f).toInt().toByte()
                val topG = ((p.g * 1.06f).coerceIn(0f, 1f) * 255f).toInt().toByte()
                val topB = ((p.b * 1.06f).coerceIn(0f, 1f) * 255f).toInt().toByte()
                buffer.putFloat(p.x); buffer.putFloat(p.y + studH); buffer.putFloat(p.z)
                buffer.put(topR); buffer.put(topG); buffer.put(topB); buffer.put(255.toByte())

                for (s in 0 until sides) {
                    buffer.putFloat(p.x + cosT[s] * studR)
                    buffer.putFloat(p.y + studH)
                    buffer.putFloat(p.z + sinT[s] * studR)
                    buffer.put(topR); buffer.put(topG); buffer.put(topB); buffer.put(255.toByte())
                }
                // Shaded cylindrical sides for crisp 3D toy stud depth
                for (s in 0 until sides) {
                    val sideLight = (0.70f + 0.24f * (cosT[s] * -0.4f + sinT[s] * 0.6f)).coerceIn(0.55f, 1f)
                    val sr = ((p.r * sideLight).coerceIn(0f, 1f) * 255f).toInt().toByte()
                    val sg = ((p.g * sideLight).coerceIn(0f, 1f) * 255f).toInt().toByte()
                    val sb = ((p.b * sideLight).coerceIn(0f, 1f) * 255f).toInt().toByte()

                    buffer.putFloat(p.x + cosT[s] * studR)
                    buffer.putFloat(p.y + studH)
                    buffer.putFloat(p.z + sinT[s] * studR)
                    buffer.put(sr); buffer.put(sg); buffer.put(sb); buffer.put(255.toByte())

                    buffer.putFloat(p.x + cosT[s] * studR)
                    buffer.putFloat(p.y - 0.002f)
                    buffer.putFloat(p.z + sinT[s] * studR)
                    buffer.put((sr.toInt() and 0xFF).let { (it * 0.85f).toInt().toByte() })
                    buffer.put((sg.toInt() and 0xFF).let { (it * 0.85f).toInt().toByte() })
                    buffer.put((sb.toInt() and 0xFF).let { (it * 0.85f).toInt().toByte() })
                    buffer.put(255.toByte())
                }
            }
            true
        }
        raw.populateIndicesBuffer { buffer ->
            buffer.order(ByteOrder.nativeOrder())
            for (idx in placements.indices) {
                val base = idx * vertsPerStud
                val rimBase = base + 1
                val sideBase = base + 1 + sides
                for (s in 0 until sides) {
                    val next = (s + 1) % sides
                    // Top cap fan (CCW looking from +Y)
                    buffer.putInt(base)
                    buffer.putInt(rimBase + next)
                    buffer.putInt(rimBase + s)
                    // Side wall quad
                    val st0 = sideBase + s * 2
                    val sb0 = st0 + 1
                    val st1 = sideBase + next * 2
                    val sb1 = st1 + 1
                    buffer.putInt(st0); buffer.putInt(st1); buffer.putInt(sb0)
                    buffer.putInt(st1); buffer.putInt(sb1); buffer.putInt(sb0)
                }
            }
            true
        }
        return MeshResource.createWithRawMesh(raw, "baked_toy_brick_studs")
    }

    private val candidateMaterial by lazy {
        UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
            setCullingMode(MaterialCullingMode.NONE)
            setApplyToneMapping(false)
            applyAlphaToMaterial(this, .90f)
            toGlobal()
        }
    }
    internal fun previewDetail(chunk:PaintableChunk):Boolean {
        upsertChunk(chunk,enableCollision=false,animateReveal=false,detail=true)
        return renderedChunks[chunk.id]?.chunkRef===chunk
    }

    fun removeChunk(chunkId: String) {
        previewIndex.remove(chunkId)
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
        if (inAtelier) {
            AtelierScenery.detach()
            inAtelier = false
        }
        clearScanPages()
        clearBakedBatch()
        val ids = renderedChunks.keys.toList()
        ids.forEach { removeChunk(it) }
    }

    fun destroy() {
        clearAll()
        studioKeyLightEntity?.let { runCatching { it.destroy() } }
        studioFillLightEntity?.let { runCatching { it.destroy() } }
        studioKeyLightEntity = null
        studioFillLightEntity = null
        studioLightsAttached = false
        styleTextures.destroy()
        atelierMaterials.destroy()
        zoneFillMaterials.clear()
        zonePbrMaterials.clear()
        sharedFillMaterial = null
        sharedOutlineMaterial = null
        sharedSilhouetteMaterial = null
        sharedScanGridMaterial = null
        sharedStyleAccentMaterial = null
        sharedToyStudsMaterial = null
    }

    private fun buildDynamicFillMesh(chunk: PaintableChunk, detail: Boolean): MeshResource {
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
            if (detail && chunk.pristine) {
                val n = data.normals
                for (i in n.indices step 3) {
                    val level = (.41f + .59f * (-.42f*n[i] + .8f*n[i+1] + .42f*n[i+2])).coerceIn(0f, 1f)
                    buffer.put((4 + 35*level).toInt().toByte())
                    buffer.put((64 + 175*level).toInt().toByte())
                    buffer.put((120 + 135*level).toInt().toByte())
                    buffer.put((-1).toByte())
                }
            } else chunk.writeColorBytes(buffer, currentWorldStyle, scanVeilMode = scanningPreviewActive)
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

        /** Computes a quaternion rotating local -Z `(0, 0, -1)` onto [targetDir] for directional lights. */
        private fun quatFromNegZToDir(targetDir: Vec3f): Quat {
            val d = targetDir.normalized()
            val dot = (-d.z).coerceIn(-1f, 1f)
            if (dot > 0.9995f) return Quat.identity()
            if (dot < -0.9995f) return Quat(Vector3(0f, 1f, 0f), kotlin.math.PI.toFloat())
            // cross((0, 0, -1), d) = (d.y, -d.x, 0)
            val ax = d.y
            val ay = -d.x
            val len = kotlin.math.sqrt(ax * ax + ay * ay)
            if (len < 1e-5f) return Quat.identity()
            val angle = kotlin.math.acos(dot)
            return Quat(Vector3(ax / len, ay / len, 0f), angle)
        }

        data class ToyStudPlacement(
            val x: Float,
            val y: Float,
            val z: Float,
            val r: Float,
            val g: Float,
            val b: Float,
        )

        /**
         * Pure-Kotlin placement extractor finding upward-facing horizontal furniture tops (`0.18m..1.55m`)
         * snapped onto a clean `0.14m` LEGO stud grid (deduplicated & capped at `maxStuds`).
         */
        fun collectToyStudPlacements(
            chunks: List<PaintableChunk>,
            style: WorldVisualStyle = WorldVisualStyle.TOY_BRICK,
            spacingMeters: Float = 0.22f,
            maxStuds: Int = 520,
        ): List<ToyStudPlacement> {
            val result = ArrayList<ToyStudPlacement>(256)
            val occupied = HashSet<Long>(512)
            for (chunk in chunks) {
                if (result.size >= maxStuds) break
                val data = chunk.data
                val pos = data.positions
                val idx = data.indices
                val sem = data.vertexSemantics
                val groupHash = (data.sourceGroupId.hashCode() * 31) xor chunk.id.hashCode()
                val triCount = idx.size / 3
                var t = 0
                while (t < triCount && result.size < maxStuds) {
                    val base = t * 3
                    val v0 = idx[base]; val v1 = idx[base + 1]; val v2 = idx[base + 2]
                    val i0 = v0 * 3; val i1 = v1 * 3; val i2 = v2 * 3
                    if (i0 + 2 < pos.size && i1 + 2 < pos.size && i2 + 2 < pos.size) {
                        val ax = pos[i0]; val ay = pos[i0 + 1]; val az = pos[i0 + 2]
                        val bx = pos[i1]; val by = pos[i1 + 1]; val bz = pos[i1 + 2]
                        val cx = pos[i2]; val cy = pos[i2 + 1]; val cz = pos[i2 + 2]
                        val my = (ay + by + cy) / 3f
                        if (my in 0.18f..1.55f) {
                            val ux = bx - ax; val uy = by - ay; val uz = bz - az
                            val vx = cx - ax; val vy = cy - ay; val vz = cz - az
                            val fnx = uy * vz - uz * vy
                            val fny = uz * vx - ux * vz
                            val fnz = ux * vy - uy * vx
                            val len = kotlin.math.sqrt(fnx * fnx + fny * fny + fnz * fnz)
                            // len = 2 * triangleArea: require >= 0.0045f (~22cm^2) so thin plant leaves never sprout pegs!
                            if (len > 0.0045f && (fny / len) > 0.92f) {
                                val mx = (ax + bx + cx) / 3f
                                val mz = (az + bz + cz) / 3f
                                val gx = kotlin.math.floor(mx / spacingMeters).toInt()
                                val gy = kotlin.math.floor(my / 0.12f).toInt()
                                val gz = kotlin.math.floor(mz / spacingMeters).toInt()
                                val key = ((gx.toLong() and 0xFFFFFL) shl 40) or
                                    ((gy.toLong() and 0xFFFFFL) shl 20) or
                                    (gz.toLong() and 0xFFFFFL)
                                if (occupied.add(key)) {
                                    val cat = if (v0 < sem.size) sem[v0] else chunk.primaryCategory
                                    if (cat != SemanticCategory.CEILING && cat != SemanticCategory.WALL) {
                                        val (sr, sg, sb) = style.toyStudColorFor(cat, groupHash)
                                        result.add(ToyStudPlacement(mx, my, mz, sr, sg, sb))
                                    }
                                }
                            }
                        }
                    }
                    t++
                }
            }
            return result
        }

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
