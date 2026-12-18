package com.blankcanvas.spatial.core.palette

import com.blankcanvas.spatial.core.palette.PaletteLayout as Layout
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.resource.*
import com.pico.spatial.core.math.Vector3
import java.nio.ByteOrder

/** Local +Z faces the painter. Only the keys retain CPU geometry for UV changes. */
internal object PaletteGeometry {
    class Face(
        val mesh: MeshResource,
        private val shape: PaletteProfiles.Shape,
        private val original: Layout.Slot,
    ) {
        private var current = original
        fun sample(slot: Layout.Slot): Boolean {
            if (current == slot) return true
            val du = (slot.x - original.x) / PaletteAtlas.WIDTH
            val dv = (original.y - slot.y) / PaletteAtlas.HEIGHT
            val ok = mesh.updateRawMeshVertexBuffer(0) { shape.write(it, du, dv) }
            if (ok) current = slot
            return ok
        }
    }

    private fun upload(name: String, shape: PaletteProfiles.Shape, dynamic: Boolean = false): MeshResource {
        val desc = RawMeshDescriptorBuilder().use { b ->
            b.streamLayout(RawMeshStreamLayout(0, 0, 24))
                .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.POSITION,
                    MeshVertexAttributeType.FLOAT3, false, 0, 0))
                .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.UV0,
                    MeshVertexAttributeType.FLOAT2, false, 12, 0))
                .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.COLOR,
                    MeshVertexAttributeType.UBYTE4, true, 20, 0))
                .vertexCount(shape.vertices.size / 5).indexCount(shape.indices.size)
                .indexType(MeshIndexSizeType.UNSIGNED_INT)
                .isDynamic(dynamic)
                .boundingBox(BoundingBox(Vector3(0f, 0f, 0f), Vector3(.25f, .17f, .04f)))
                .addSubMesh(0, shape.indices.size, 0, name, PrimitiveType.TRIANGLES)
                .build()
        }
        val raw = RawMesh.create(desc)
        try {
            check(raw.populateVertexBuffer(0) { shape.write(it, 0f, 0f) })
            check(raw.populateIndicesBuffer { bb ->
                bb.order(ByteOrder.nativeOrder()).asIntBuffer().put(shape.indices)
                bb.position(bb.position() + shape.indices.size * Int.SIZE_BYTES)
                true
            })
            return MeshResource.createWithRawMesh(raw, name)
        } catch (error: Throwable) {
            raw.close()
            throw error
        }
    }

    fun key(name: String, slot: Layout.Slot): Face {
        val shape = PaletteProfiles.rounded(slot)
        return Face(upload(name, shape, dynamic = true), shape, slot)
    }

    fun shell() = upload("case", PaletteProfiles.rounded(Layout.shell))
    fun badge() = upload("check", PaletteProfiles.rounded(PaletteAtlas.badge))
    fun stroke() = upload("palette_ink", PaletteProfiles.stroke())
}
