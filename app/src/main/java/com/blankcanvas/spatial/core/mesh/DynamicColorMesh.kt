package com.blankcanvas.spatial.core.mesh

import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.resource.MeshIndexSizeType
import com.pico.spatial.core.ecs.resource.MeshVertexAttribute
import com.pico.spatial.core.ecs.resource.MeshVertexAttributeType
import com.pico.spatial.core.ecs.resource.PrimitiveType
import com.pico.spatial.core.ecs.resource.RawMesh
import com.pico.spatial.core.ecs.resource.RawMeshDescriptorBuilder
import com.pico.spatial.core.ecs.resource.RawMeshStreamAttribute
import com.pico.spatial.core.ecs.resource.RawMeshStreamLayout
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.math.Vector3
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal fun interface TriangleVisibility { fun visible(index: Int): Boolean }

/** Static props arrive ready for one bulk upload. No retained CPU copy or dynamic slots. */
internal fun staticRoomMesh(name: String, data: RoomMeshData): MeshResource {
    val vertexCount = data.packed.size / 4
    val descriptor = colorDescriptor(name, vertexCount, false)
    val raw = RawMesh.create(descriptor)
    raw.populateVertexBuffer(0) { data.writeVertices(it) }
    raw.populateIndicesBuffer { data.writeIndices(it) }
    return MeshResource.createWithRawMesh(raw, name)
}

private fun colorDescriptor(name: String, vertexCount: Int, dynamic: Boolean) =
    RawMeshDescriptorBuilder().use { b ->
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
            .vertexCount(vertexCount)
            .indexCount(vertexCount)
            .indexType(MeshIndexSizeType.UNSIGNED_INT)
            .isDynamic(dynamic)
            // Generous room bounds so frustum culling never clips strokes on ceilings/walls
            .boundingBox(BoundingBox(Vector3(0f, 1.5f, 0f), Vector3(12f, 8f, 12f)))
            .addSubMesh(0, vertexCount, 0, name, PrimitiveType.TRIANGLES)
            .build()
    }

/** PICO replaces an entire stream on upload. Keep these buffers small and independently writable. */
internal class DynamicColorMesh(
    name: String,
    private val vertexCount: Int,
    private val positions: FloatArray,
    colors: ByteArray,
    private val first: Int = 0,
    private val srgbInk: Boolean = false,
    private val visibility: TriangleVisibility? = null,
) {
    val mesh: MeshResource
    private val rgba = ByteBuffer.wrap(colors).order(ByteOrder.nativeOrder()).asIntBuffer()
    private val packed = IntArray(vertexCount * 4)

    init {
        val rawMesh = RawMesh.create(colorDescriptor(name, vertexCount, true))
        packVertices(0, vertexCount)
        rawMesh.populateVertexBuffer(STREAM) { writeVertices(it) }
        rawMesh.populateIndicesBuffer { bb ->
            bb.order(ByteOrder.nativeOrder())
            for (i in 0 until vertexCount) bb.putInt(i)
            true
        }
        mesh = MeshResource.createWithRawMesh(rawMesh, name)
    }

    // Position and RGBA must land in the same SDK submission. Two writes per frame can
    // exhaust the writable mesh slots and block the render thread for 500 ms.
    fun upload(startVertex: Int, endVertex: Int): Boolean {
        packVertices(startVertex, endVertex)
        return submitPacked()
    }

    // The SDK takes the full stream. Repack only changed vertices in the retained CPU buffer.
    fun packVertices(start: Int, end: Int) {
        var p = (first + start) * 3
        var out = start * 4
        for (i in first + start until first + end) {
            if (visibility != null && !visibility.visible(i / 3)) {
                // Three identical positions make an invisible primitive without losing editable data.
                p += 3
                packed[out++] = 0
                packed[out++] = 0
                packed[out++] = 0
                packed[out++] = 0
                continue
            }
            packed[out++] = positions[p++].toRawBits()
            packed[out++] = positions[p++].toRawBits()
            packed[out++] = positions[p++].toRawBits()
            val value = rgba[i]
            packed[out++] = if (srgbInk) PigmentLight.packed(value) else value
        }
    }

    /** Do not repack or close this mesh until the SDK returns. No access to scene data. */
    fun submitPacked(): Boolean = mesh.updateRawMeshVertexBuffer(STREAM) { writeVertices(it) }

    private fun writeVertices(bb: ByteBuffer): Boolean {
        bb.order(ByteOrder.nativeOrder()).asIntBuffer().put(packed)
        bb.position(bb.position() + packed.size * 4)
        return true
    }

    private companion object {
        const val STREAM = 0
    }
}
