package com.blankcanvas.spatial.core.mesh

import android.util.Log
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshIndexSizeType
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.MeshVertexAttribute
import com.pico.spatial.core.ecs.resource.MeshVertexAttributeType
import com.pico.spatial.core.ecs.resource.PrimitiveType
import com.pico.spatial.core.ecs.resource.RawMesh
import com.pico.spatial.core.ecs.resource.RawMeshBufferWriter
import com.pico.spatial.core.ecs.resource.RawMeshDescriptorBuilder
import com.pico.spatial.core.ecs.resource.RawMeshStreamAttribute
import com.pico.spatial.core.ecs.resource.RawMeshStreamLayout
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Offshore geometry has parallax, but no hit targets, area or paint ownership. */
object AtelierScenery {
    private var parent: Entity? = null
    private var group: Entity? = null
    private var node: ModelEntity? = null
    private var mesh: MeshResource? = null
    private var material: UnlitMaterial? = null
    private var attached = false
    private var breeze: AtelierBreeze? = null
    private var movingMesh: MeshResource? = null
    private var movingNode: ModelEntity? = null
    private val writer = RawMeshBufferWriter { buffer -> breeze?.write(buffer) == true }

    /** Scene thread, after loading and room assembly. Parent is the room's removable container. */
    fun attach(root: Entity) {
        detach()
        val data = AtelierRoom.panorama.get() ?: return
        try {
            val fill = UnlitMaterial.create(BlendingMode.OPAQUE)
            material = fill
            fill.setCullingMode(MaterialCullingMode.NONE)
            fill.setApplyToneMapping(false)
            fill.setBaseColor(Color4.WHITE)
            fill.toGlobal()
            val container = Entity()
            group = container
            // Install the optional pass first. If unsupported, keep every triangle
            // in the original static mesh, including the birds and boats.
            try {
                val flow = AtelierBreeze.split(data)
                if (flow != null) {
                    val stream = upload("coastal_breeze", flow.packed, flow.indices, true)
                    movingMesh = stream
                    val moving = ModelEntity(stream, fill)
                    movingNode = moving
                    container.addChild(moving)
                    breeze = flow
                }
            } catch (failure: Exception) {
                releaseMoving()
                Log.w("AtelierScenery", "Using a static horizon", failure)
            }
            val resource = upload("coastal_horizon", data.vertices, breeze?.staticIndices ?: data.indices, false)
            mesh = resource
            val background = ModelEntity(resource, fill)
            node = background
            background.setName("CoastalHorizon")
            container.addChild(background)
            parent = root
            show(true)
        } catch (error: Exception) {
            detach()
            throw error
        }
    }

    /** A paused, hidden or economy scene never writes the stream, even to reset it. */
    fun tick(dtSeconds: Float, economy: Boolean) {
        if (!attached || economy) return
        val flow = breeze ?: return
        val stream = movingMesh ?: return
        try {
            if (flow.step(dtSeconds, economy) && !stream.updateRawMeshVertexBuffer(0, writer)) {
                // Leave the last accepted pose on screen. Do not keep retrying a busy driver.
                breeze = null
            }
        } catch (failure: Exception) {
            breeze = null
            Log.w("AtelierScenery", "Holding the last offshore pose", failure)
        }
    }

    fun show(visible: Boolean) {
        if (visible == attached) return
        val root = parent ?: return
        val entity = group ?: return
        if (visible) root.addChild(entity) else root.removeChild(entity)
        attached = visible
    }

    private fun releaseMoving() {
        breeze = null
        movingNode?.let { entity ->
            runCatching { group?.removeChild(entity) }
            runCatching { entity.destroy() }
        }
        movingMesh?.let { runCatching { it.close() } }
        movingNode = null
        movingMesh = null
    }

    fun detach() {
        runCatching { show(false) }
        attached = false
        releaseMoving()
        node?.let { entity ->
            runCatching { group?.removeChild(entity) }
            runCatching { entity.destroy() }
        }
        group?.let { runCatching { it.destroy() } }
        mesh?.let { runCatching { it.close() } }
        material?.let { runCatching { it.close() } }
        parent = null
        group = null
        node = null
        mesh = null
        material = null
    }

    private fun upload(name: String, vertices: IntArray, indices: IntArray, dynamic: Boolean): MeshResource {
        val descriptor = RawMeshDescriptorBuilder().use { builder ->
            builder.streamLayout(RawMeshStreamLayout(0, 0, 16))
                .streamAttribute(RawMeshStreamAttribute(
                    MeshVertexAttribute.POSITION, MeshVertexAttributeType.FLOAT3, false, 0, 0,
                ))
                .streamAttribute(RawMeshStreamAttribute(
                    MeshVertexAttribute.COLOR, MeshVertexAttributeType.UBYTE4, true, 12, 0,
                ))
                .vertexCount(vertices.size / 4)
                .indexCount(indices.size)
                .indexType(MeshIndexSizeType.UNSIGNED_INT)
                .isDynamic(dynamic)
                .boundingBox(BoundingBox(Vector3(0f, 0f, 0f), Vector3(66f, 66f, 66f)))
                .addSubMesh(0, indices.size, 0, name, PrimitiveType.TRIANGLES)
                .build()
        }
        val raw = RawMesh.create(descriptor)
        raw.populateVertexBuffer(0) { it.words(vertices) }
        raw.populateIndicesBuffer { it.words(indices) }
        return MeshResource.createWithRawMesh(raw, name)
    }

    private fun ByteBuffer.words(values: IntArray): Boolean {
        order(ByteOrder.nativeOrder()).asIntBuffer().put(values)
        position(position() + values.size * Int.SIZE_BYTES)
        return true
    }
}
