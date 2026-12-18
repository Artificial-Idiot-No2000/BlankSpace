package com.blankcanvas.spatial.core.mesh

import java.nio.ByteBuffer
import java.nio.ByteOrder
import com.blankcanvas.spatial.core.paint.PaintableChunk

/** Only plain CPU arrays cross to the scene thread. Index offsets stay local to a pass. */
internal class RoomMeshData private constructor(val packed: IntArray, val indices: IntArray) {
    fun writeVertices(target: ByteBuffer) = write(target, packed)
    fun writeIndices(target: ByteBuffer) = write(target, indices)

    private fun write(target: ByteBuffer, words: IntArray): Boolean {
        target.order(ByteOrder.nativeOrder()).asIntBuffer().put(words)
        target.position(target.position() + words.size * Int.SIZE_BYTES)
        return true
    }

    companion object {
        /** The joined walk mesh is an open field of depth observations.
         * A front-culled inflated copy crosses folded boundaries, rendering
         * spurious ink triangles. Keep its explicit rim and crease strokes. */
        fun usesSilhouette(data: SpatialMeshChunkData): Boolean {
            if (data.sourceGroupId.startsWith("plane_")) return false
            if (data.sourceGroupId == com.blankcanvas.spatial.core.scan.CrossViewDepth.ID &&
                data.hasExtractedContours && data.contourEdges.size >= 2) return false
            return when (data.primaryCategory) {
                SemanticCategory.FLOOR, SemanticCategory.CEILING, SemanticCategory.WALL -> false
                else -> true
            }
        }

        fun solid(positions: FloatArray, colors: ByteArray): RoomMeshData {
            val size = positions.size / 3
            require(positions.size % 9 == 0 && colors.size == size * 4)
            val rgba = ByteBuffer.wrap(colors).order(ByteOrder.nativeOrder()).asIntBuffer()
            val data = IntArray(size * 4)
            for (i in 0 until size) {
                val dest = i * 4
                for (k in 0..2) data[dest+k] = positions[i*3+k].toRawBits()
                data[dest+3] = rgba.get(i)
            }
            return RoomMeshData(data, IntArray(size) { it })
        }

        fun offset(chunks: List<PaintableChunk>, outlined: Boolean, distance: Float): RoomMeshData {
            fun indices(chunk: PaintableChunk) = if (outlined) chunk.data.contourEdges else chunk.data.indices
            val vertices = IntArray(chunks.sumOf { it.vertexCount } * 4)
            val faces = IntArray(chunks.sumOf { indices(it).size })
            var vertex = 0
            var out = 0
            var face = 0
            for (chunk in chunks) {
                val pos = chunk.data.positions
                val normals = chunk.data.normals
                for (i in pos.indices step 3) {
                    for (k in i..i+2) vertices[out++] = (pos[k] + normals[k] * distance).toRawBits()
                    vertices[out++] = -1
                }
                for (idx in indices(chunk)) faces[face++] = idx + vertex
                vertex += chunk.vertexCount
            }
            return RoomMeshData(vertices, faces)
        }
    }
}
