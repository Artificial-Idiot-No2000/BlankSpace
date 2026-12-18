package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.VertexPaintEngine
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class RoomMeshDataTest {
    private val pos = floatArrayOf(0f,0f,-2f,1f,0f,-2f,0f,1f,-2f)
    private val normals = floatArrayOf(0f,0f,1f,0f,0f,1f,0f,0f,1f)

    @Test fun switchingDetailKeepsSharedZonesAndReplacesTheLowResolutionPreview() {
        for (style in WorldVisualStyle.entries) for (zone in SurfaceZone.entries) {
            val low = RoomTextureKey.forZone(style, zone, true)
            val rich = RoomTextureKey.forZone(style, zone, false)
            assertEquals(1, low.scale)
            val larger = style.hasMobile && (zone == SurfaceZone.WALL || zone == SurfaceZone.SOFT_FABRIC ||
                style == WorldVisualStyle.STAR_ATLAS && (zone == SurfaceZone.CEILING || zone == SurfaceZone.FLOOR))
            assertEquals(if (larger) 2 else 1, rich.scale)
            assertEquals(!larger, low == rich)
        }
    }

    @Test fun packedPropsPreserveUnormAlphaAndSdkBufferOffset() {
        val colors = byteArrayOf(1,15,30,64,35,90,20,-1,0,1,0,-128)
        val data = RoomMeshData.solid(pos,colors)
        val buf = ByteBuffer.allocateDirect(56).order(ByteOrder.nativeOrder())
        buf.position(4)
        assertTrue(data.writeVertices(buf))
        assertEquals(52,buf.position())
        buf.position(4)
        for(i in 0..2) {
            for (j in 0..2) assertEquals(pos[i*3+j].toRawBits(),buf.int)
            for (c in 0..3) assertEquals(colors[i*4+c],buf.get())
        }
        assertArrayEquals(intArrayOf(0,1,2),data.indices)
    }

    @Test fun joinedWalkSurfaceKeepsInkWithoutInflatingTheSheet() {
        fun sample(source: String, lines: Boolean, tag: SemanticCategory = SemanticCategory.OTHER) =
            SpatialMeshChunkData("tile", "paint",pos,normals,intArrayOf(0,1,2),Array(3) { tag },tag,
                if (lines) intArrayOf(1,2) else intArrayOf(),true,source)
        val depth = sample("depth_pair",true)
        assertFalse(RoomMeshData.usesSilhouette(depth))
        val layer = RoomMeshData.offset(listOf(VertexPaintEngine().upsertChunk(depth)),true,.0024f)
        assertArrayEquals(intArrayOf(1,2),layer.indices)
        assertTrue(RoomMeshData.usesSilhouette(sample("depth_pair",false)))
        assertTrue(RoomMeshData.usesSilhouette(sample("depth_focus_2",true)))
        assertTrue(RoomMeshData.usesSilhouette(sample("table",true,SemanticCategory.TABLE)))
        assertFalse(RoomMeshData.usesSilhouette(sample("plane_wall",false)))
        assertFalse(RoomMeshData.usesSilhouette(sample("real_wall",true,SemanticCategory.WALL)))
    }

    @Test fun outlinesAndShellsOffsetLocalIndicesAcrossChunks() {
        val engine = VertexPaintEngine()
        val tag = SemanticCategory.TABLE
        val pieces = listOf("a","b").map { name ->
            engine.upsertChunk(SpatialMeshChunkData(name,name,pos,normals,
                intArrayOf(0,1,2),Array(3) { tag },tag,intArrayOf(2,0),false,name))
        }
        val lines = RoomMeshData.offset(pieces,true,.01f)
        val shells = RoomMeshData.offset(pieces,false,-.02f)
        assertArrayEquals(intArrayOf(2,0,5,3),lines.indices)
        assertArrayEquals(intArrayOf(0,1,2,3,4,5),shells.indices)
        val dst = ByteBuffer.allocateDirect(24)
        assertTrue(shells.writeIndices(dst))
        assertEquals(24,dst.position())
        assertEquals(5,dst.getInt(20))
        repeat(6) {
            assertEquals(-1.99f,Float.fromBits(lines.packed[it*4+2]),.00001f)
            assertEquals(-2.02f,Float.fromBits(shells.packed[it*4+2]),.00001f)
            assertEquals(-1,lines.packed[it*4+3])
        }
    }
}
