package com.blankcanvas.spatial.core.gun

import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.resource.MeshIndexSizeType
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.MeshVertexAttribute
import com.pico.spatial.core.ecs.resource.MeshVertexAttributeType
import com.pico.spatial.core.ecs.resource.PrimitiveType
import com.pico.spatial.core.ecs.resource.RawMesh
import com.pico.spatial.core.ecs.resource.RawMeshDescriptorBuilder
import com.pico.spatial.core.ecs.resource.RawMeshStreamAttribute
import com.pico.spatial.core.ecs.resource.RawMeshStreamLayout
import com.pico.spatial.core.math.Vector3
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Static position/colour stream. Paint selection only changes the material multiplier. */
internal fun AirbrushGeometry.Part.upload(name: String): MeshResource {
    val desc = RawMeshDescriptorBuilder().use {
        it.streamLayout(RawMeshStreamLayout(0, 0, 16))
            .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.POSITION,
                MeshVertexAttributeType.FLOAT3, false, 0, 0))
            .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.COLOR,
                MeshVertexAttributeType.UBYTE4, true, 12, 0))
            .vertexCount(vertices.size / 4).indexCount(indices.size)
            .indexType(MeshIndexSizeType.UNSIGNED_INT)
            .isDynamic(false)
            .boundingBox(BoundingBox(Vector3(0f, -.025f, -.075f), Vector3(.025f, .082f, .145f)))
            .addSubMesh(0, indices.size, 0, name, PrimitiveType.TRIANGLES)
            .build()
    }
    fun write(buffer: ByteBuffer, words: IntArray): Boolean {
        buffer.order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().put(words)
        buffer.position(buffer.position() + words.size * Int.SIZE_BYTES)
        return true
    }
    val raw = RawMesh.create(desc)
    try {
        check(raw.populateVertexBuffer(0) { write(it, vertices) })
        check(raw.populateIndicesBuffer { write(it, indices) })
        return MeshResource.createWithRawMesh(raw, name)
    } catch (error: Throwable) {
        raw.close()
        throw error
    }
}
