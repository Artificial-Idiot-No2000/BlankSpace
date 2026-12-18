package com.blankcanvas.spatial.core.mesh

import com.pico.spatial.core.ecs.*
import com.pico.spatial.core.ecs.resource.*
import com.pico.spatial.core.math.Color4

/** A single shared group is required: opaque draws bypass the transparent depth mask. */
internal fun ModelEntity.contourOrder(group: DrawOrderGroup?, order: Int) {
    if (group == null) components.remove(DrawOrderGroupComponent::class.java)
    else components.set(DrawOrderGroupComponent(group, order))
}

/** The mixed stage already composites passthrough. Write depth only, directly in world space,
 * before the room and ink. Nothing from the live stream is stored in the document. */
internal class ContourRenderer(private val parent: Entity) {
    val group = DrawOrderGroup.create()
    private val material = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
        setCullingMode(MaterialCullingMode.NONE)
        setDepthTest(true)
        setDepthWrite(true)
        setBaseColor(Color4(1f, 1f, 1f, 0f))
        setOpacity(0f)
        setApplyToneMapping(false)
        toGlobal()
    }
    private var data: DynamicColorMesh? = null
    private var node: ModelEntity? = null
    private var positions = FloatArray(0)
    private var attached = false

    fun sync(surface: ForegroundSet) {
        if (!surface.present) {
            if (attached) parent.removeChild(checkNotNull(node))
            attached = false
            return
        }
        val size = surface.faces * 9
        if (positions.size < size) {
            releaseMesh()
            var capacity = 128
            while (capacity < surface.faces) capacity *= 2
            positions = FloatArray(capacity * 9)
            surface.copyInto(positions)
            val stream = DynamicColorMesh("LiveDepth", capacity * 3, positions, ByteArray(capacity * 12) { -1 })
            data = stream
            val entity = ModelEntity(stream.mesh, material)
            node = entity
            entity.setName("LocalPassthrough")
            entity.components.set(TransformComponent())
            entity.contourOrder(group, 1)
        } else {
            surface.copyInto(positions)
            // Collapse unused triangles including any left by a previous, larger observation.
            positions.fill(0f, size)
            check(checkNotNull(data).upload(0, positions.size / 3))
        }
        if (!attached) {
            parent.addChild(checkNotNull(node))
            attached = true
        }
    }

    private fun releaseMesh() {
        node?.let {
            if (attached) runCatching { parent.removeChild(it) }
            runCatching { it.destroy() }
        }
        attached = false
        node = null
        data?.let { runCatching { it.mesh.close() } }
        data = null
    }

    fun close() {
        releaseMesh()
        runCatching { material.close() }
    }
}
