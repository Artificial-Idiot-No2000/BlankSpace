package com.blankcanvas.spatial.core.paint

import android.util.Log
import com.blankcanvas.spatial.core.mesh.DynamicColorMesh
import com.blankcanvas.spatial.core.mesh.contourOrder
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4

/** Secondary, unpickable and depth-tested. A skipped or rejected update must
 * never delay a stroke, change a history page or bring a previous artwork back. */
internal class InkLightRenderer private constructor(
    private val root: Entity,
    private val buffer: SurfacePaintBuffer?,
    private val cues: List<ExhibitCue>,
    backgroundUploads: Boolean,
) {
    constructor(root: Entity, buffer: SurfacePaintBuffer, backgroundUploads: Boolean) :
        this(root,buffer,emptyList(),backgroundUploads)
    constructor(root: Entity, cues: List<ExhibitCue>, backgroundUploads: Boolean) :
        this(root,null,cues,backgroundUploads)

    private val frames = InkAnimation()
    private val transfer = if (backgroundUploads) InkTransfer() else null
    private var material: UnlitMaterial? = null
    private var data: DynamicColorMesh? = null
    private var node: ModelEntity? = null
    private var visible = false
    private var failed = false
    private var invalidation = -1L
    private var view = 0L
    private var group: DrawOrderGroup? = null
    private var next = 0L
    private var start = 0L
    private var previous = 0

    fun setGroup(value: DrawOrderGroup?) {
        group = value
        node?.contourOrder(value,6)
    }

    fun hide() {
        view++
        if (visible) node?.let { root.removeChild(it) }
        visible = false
        next = 0L
    }

    private fun show() {
        if (visible) return
        root.addChild(checkNotNull(node))
        visible = true
    }

    private fun create() {
        val mat = UnlitMaterial.create(BlendingMode.TRANSPARENT)
        material = mat
        mat.apply {
            setCullingMode(MaterialCullingMode.NONE)
            setApplyToneMapping(false)
            setDepthTest(true)
            setDepthWrite(false)
            setBaseColor(Color4.WHITE)
            toGlobal()
        }
        val mesh = DynamicColorMesh("ink_lights",InkAnimation.CAPACITY*3,frames.positions,frames.colors)
        data = mesh
        node = ModelEntity(mesh.mesh,mat)
        group?.let { node?.contourOrder(it,6) }
    }

    fun tick(alpha: Float, economy: Boolean, painting: Boolean) = update(alpha,economy,painting,Int.MAX_VALUE)
    fun preview(economy: Boolean, revealed: Int) = update(1f,economy,false,revealed)

    private fun update(alpha: Float, economy: Boolean, painting: Boolean, revealed: Int) {
        if (failed) return
        try {
            val index = buffer?.inkAnchors
            val generation = index?.invalidation ?: 0L
            if (invalidation != generation) {
                hide()
                invalidation = generation
            }
            // The SDK takes a complete stream even for one changed vertex. Give
            // actual drawing, erase, undo and loading exclusive use of those frames.
            if ((index?.count ?: cues.size) == 0 || painting || transfer?.busy == true) return
            val now = System.nanoTime()
            if (next != 0L && now < next) return
            if (start == 0L) start = now
            next = now + if (economy || transfer != null) 112_000_000L else 55_000_000L
            val time = (now-start)*1e-9f
            val count = if (buffer != null) frames.frame(buffer,time,alpha,economy)
                else frames.preview(cues,revealed,time,economy)
            if (count == 0) {
                if (visible) hide()
                return
            }
            val mesh = data
            val end = maxOf(count,previous)*3
            previous = count
            if (mesh == null) {
                create()
                show()
            } else if (transfer != null) {
                mesh.packVertices(0,end)
                // Attach on the scene thread. Removal during the write is final
                // until another tick sees a current, visible canvas.
                val expectedView = view
                val expectedInk = invalidation
                transfer.submit(mesh,mesh::submitPacked) { result,_ ->
                    if (data !== mesh) runCatching { mesh.mesh.close() }
                    else if (result.getOrNull() != true) disable(result.exceptionOrNull())
                    else if (expectedView == view && expectedInk == (buffer?.inkAnchors?.invalidation ?: 0L)) {
                        runCatching { show() }.onFailure { disable(it) }
                    }
                }
            } else if (mesh.upload(0,end)) show()
        } catch (e: Exception) {
            disable(e)
        }
    }

    private fun disable(cause: Throwable?) {
        failed = true
        runCatching { hide() }
        Log.w("InkLightRenderer","Keeping the static artwork after a rejected light update",cause)
    }

    fun destroy() {
        runCatching { hide() }
        runCatching { node?.destroy() }
        data?.let { mesh -> if (transfer?.owns(mesh) != true) runCatching { mesh.mesh.close() } }
        runCatching { material?.close() }
        data = null
        node = null
        material = null
    }
}
