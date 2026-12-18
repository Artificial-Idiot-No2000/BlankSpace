package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.*
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ExhibitTest {
    private val wall = floatArrayOf(-1f,0f,-1f, 1f,0f,-1f, 1f,1f,-1f)
    private fun item(left: Float, id: String = "wall") = PaintableChunk(SpatialMeshChunkData(
        id,id,wall.copyOf().apply {this[0]=left},FloatArray(9) {if(it%3==2) 1f else 0f},
        intArrayOf(0,1,2), Array(3) {SemanticCategory.WALL},SemanticCategory.WALL))
    private val ink = SurfacePaintSnapshot(wall+wall+wall,intArrayOf(0x809932ca.toInt(),-1,-2),
        attributes=intArrayOf(3 shl 9,1, (2 shl 9) or 2),visibleLayers=5)
    private val snapshot = PaintSnapshot("first","night",9L,4f,.1f,0f,emptyList(),ink)

    private fun room(items: List<PaintableChunk>, simulation: Boolean = false) =
        RoomSource(RoomIdentity.key(items), items.associate { it.id to it.data }, ScanAddresses.build(items, simulation))

    private fun coat(id:String) = ChunkPaintSnapshot(id,
        List(3) { PaintedVertexRecord(it, 1, 0xff4477ee.toInt()) })

    @Test fun savedRealColoursFollowUniqueGeometryAcrossSessionsAndExport() {
        val first = listOf(item(-1f, "real_one"), item(-2f, "real_two"))
        val palette = listOf(coat(first[0].id))
        val addresses = ScanAddresses.build(first, false)
        val saved = snapshot.copy(roomKey=RoomIdentity.key(first),chunks=addresses.save(palette))
        assertNotEquals(palette, saved.chunks)
        assertEquals("real_one",palette.single().chunkId)
        val current = room(listOf(item(-2f, "real_one"), item(-1f, "real_new")))
        val live = requireNotNull(current.resolve(saved))
        assertEquals("real_new",live.chunks.single().chunkId)
        assertSame(saved.surfacePaint, live.surfacePaint)
        assertEquals(3, Exhibit.build(live, current.chunks)!!.size)
        assertNull(current.resolve(saved.copy(roomKey=""), true))
        assertNull(current.resolve(saved.copy(roomKey="another")))
        assertNull(current.resolve(saved.copy(chunks=live.chunks+saved.chunks)))
        val bad = saved.chunks.single().copy(vertices=listOf(PaintedVertexRecord(9,1,-1)))
        assertNull(current.resolve(saved.copy(chunks=listOf(bad))))
    }

    @Test fun indistinguishableScansKeepExactIdsAndRejectUnrelatedReplacements() {
        val items=listOf(item(-1f,"real_left"),item(-1f,"real_right"))
        val palette=listOf(coat("real_left"))
        assertEquals(palette,ScanAddresses.build(items,false).save(palette))
        val saved=snapshot.copy(roomKey=RoomIdentity.key(items),chunks=palette)
        assertTrue(room(items).matches(saved))
        assertFalse(room(listOf(item(-1f,"real_a"),item(-1f,"real_b"))).matches(saved))
        val custom=listOf(item(-1f,"wall"))
        val wall=listOf(coat("wall"))
        assertSame(wall,ScanAddresses.build(custom,true).save(wall))
        assertFalse(room(custom).matches(saved))
    }

    @Test fun onlySimulatorCanResolveUniqueLegacyAnchorAndTileInSameRoom() {
        val prefix="real_01234567-1234-4bbb-8000-000000000023"
        val other="real_fedcba98-0000-4aaa-8000-000000000023"
        val items=listOf(item(-1f,other+"_t0"),item(-2f,other+"_t1"))
        val legacy=snapshot.copy(roomKey=RoomIdentity.key(items),chunks=listOf(coat(prefix+"_t0")))
        val sim=room(items,true)
        assertFalse(room(items,false).matches(legacy))
        assertEquals(other+"_t0",sim.resolve(legacy)!!.chunks.single().chunkId)
        assertFalse(sim.matches(legacy.copy(chunks=listOf(coat(prefix+"_t2")))))
        assertFalse(sim.matches(legacy.copy(roomKey="changed")))
        assertFalse(sim.matches(legacy.copy(chunks=listOf(coat(prefix.replace("8000","8001")+"_t0")))))
        val duplicate=room(listOf(items[0],item(-2f,other.replace("fedcba98","12345678")+"_t0")),true)
        assertFalse(duplicate.matches(legacy))
    }

    @Test fun roomKeyIsOrderIndependentAndRefusesNewSurfaces() {
        val a = item(-1f)
        val b = item(-2f,"other")
        val key = RoomIdentity.key(listOf(a,b))
        val work = snapshot.copy(roomKey=key,
            chunks=listOf(ChunkPaintSnapshot("wall",listOf(PaintedVertexRecord(0,1,-1)))))
        assertEquals(key,RoomIdentity.key(listOf(b,a)))
        assertTrue(RoomIdentity.compatible(work,listOf(a,b),key))
        val replacement = listOf(item(-.5f),b)
        assertFalse(RoomIdentity.compatible(work,replacement,RoomIdentity.key(replacement)))
        assertFalse(RoomIdentity.compatible(work,listOf(b),key))
        assertFalse(RoomIdentity.compatible(work.copy(chunks=listOf(ChunkPaintSnapshot("wall",
            listOf(PaintedVertexRecord(3,1,-1))))),listOf(a,b),key))
        assertEquals(2,Exhibit.build(work)!!.size)
        assertEquals(3,Exhibit.build(work,mapOf(a.id to a.data,b.id to b.data))!!.size)
    }

    @Test fun visibilityStrokeOrderingAndProjectionOnEveryAxis() {
        val art = Exhibit.build(snapshot)!!
        assertEquals(2,art.size)
        assertArrayEquals(intArrayOf(2,3),art.scaled(2).steps)
        assertArrayEquals(intArrayOf(-2,0x809932ca.toInt()),art.scaled(2).rgba)
        assertNull(Exhibit.build(snapshot.copy(surfacePaint=ink.copy(visibleLayers=0))))
        for (j in 0..2) {
            val coords = FloatArray(9) { wall[it/3*3+(it+j)%3] }
            val v = ExhibitProjection(Exhibit(coords,intArrayOf(-1),intArrayOf(1)))
            assertTrue(v.width>.95f)
            assertTrue(v.height>.95f)
        }
    }

    @Test fun frontWallAndNearStampStayReadableDespiteLargeDepth() {
        val distant = floatArrayOf(-.39f,1.78f,-4.25f, .44f,1.93f,-4.25f, .2f,2f,-4.25f)
        val stamp = floatArrayOf(-.08f,1.62f,-1f, .13f,1.62f,-1f, 0f,1.84f,-1f)
        val mixed = Exhibit(distant + stamp, intArrayOf(-1,-1), intArrayOf(1,2))
        val view = ExhibitProjection(mixed)
        assertTrue(mixed.viewingAxis.z > .98f)
        assertTrue(view.width in .80f..1.0f)
        assertTrue(view.height > .45f)
        assertTrue(kotlin.math.abs(view.x[3] - view.x[4]) > .2f)
        // Work on the side wall must remain legible when the drawing has the same depth.
        fun rotate(p: FloatArray) = FloatArray(p.size) { j -> p[j/3*3 + 2 - j%3] }
        val side = Exhibit(rotate(distant + stamp), intArrayOf(-1,-1), intArrayOf(1,2))
        assertTrue(side.viewingAxis.x > .98f)
        assertTrue(ExhibitProjection(side).height > .33f)
    }

    @Test fun thinWallArtWinsOverManyTinyTubeFacets() {
        val facet = floatArrayOf(0f,0f,-4f, 0f,.001f,-4f, 0f,0f,-3.999f)
        val dots = FloatArray(9 * 2000) { facet[it % 9] }
        val art = Exhibit(wall + dots, IntArray(2001) { -1 }, IntArray(2001))
        assertTrue(art.viewingAxis.z > .98f)
    }

    @Test fun readGlbChunksIndependently() {
        val output = ByteArrayOutputStream()
        ExhibitGlb.write(Exhibit.build(snapshot)!!,output)
        val reader = ByteBuffer.wrap(output.toByteArray()).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0x46546c67,reader.int)
        assertEquals(2,reader.int)
        assertEquals(output.size(),reader.int)
        val n = reader.int
        assertEquals(0,n%4)
        assertEquals(0x4E4F534A,reader.int)
        val header = JSONObject(String(ByteArray(n).also {reader.get(it)}))
        assertEquals("BLEND",header.getJSONArray("materials").getJSONObject(0).getString("alphaMode"))
        assertEquals(6,header.getJSONArray("accessors").getJSONObject(0).getInt("count"))
        assertEquals(16,header.getJSONArray("bufferViews").getJSONObject(0).getInt("byteStride"))
        assertEquals(96,reader.int)
        assertEquals(0x004E4942,reader.int)
        assertEquals(96,reader.remaining())
        repeat(6) { v ->
            for (k in 0..2) assertEquals(wall[(v%3)*3+k],reader.float,0f)
            val c = if(v<3) 0x809932ca.toInt() else -2
            for(k in listOf(16,8,0,24)) assertEquals((c ushr k).toByte(),reader.get())
        }
        assertFalse(reader.hasRemaining())
    }
}
