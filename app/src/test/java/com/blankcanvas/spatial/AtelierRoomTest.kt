package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.AtelierRoom
import com.blankcanvas.spatial.core.mesh.AtelierLight
import com.blankcanvas.spatial.core.mesh.AtelierMapping
import com.blankcanvas.spatial.core.mesh.AtelierTiles
import com.blankcanvas.spatial.core.mesh.SurfaceZone
import com.blankcanvas.spatial.core.paint.PaintableChunk
import com.blankcanvas.spatial.core.mesh.PaintColor
import com.blankcanvas.spatial.core.mesh.SemanticCategory
import com.blankcanvas.spatial.core.mesh.SurfaceAnalysis
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.paint.PaintOwner
import com.blankcanvas.spatial.core.paint.VertexPaintEngine
import java.io.File
import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class AtelierRoomTest {
    private fun load() = File("src/main/assets", AtelierRoom.ASSET).inputStream().use(AtelierRoom::load)

    @Test fun bakedPigmentsAndPaintReachTheLinearStreamWithoutMutatingSavedInk() {
        fun light(n: Int) = AtelierLight.decode(n.toByte())
        assertEquals(0, light(0))
        assertEquals(255, light(255))
        assertEquals(55, light(128))
        for (i in 1..255) assertTrue(light(i) in maxOf(1, light(i - 1))..255)
        val room = load()
        assertEquals(307, room.sumOf { requireNotNull(it.atelier).partCount })
        // First sail, sRGB #f4ad64, packed little-endian as linear RGBA.
        val far = requireNotNull(room.first().atelier).horizon
        val sail = far.vertices[(24430 + 50) * 4 + 3]
        assertEquals(0xff216be7.toInt(), sail)
        val engine = VertexPaintEngine()
        val canvas = engine.upsertChunk(room.single { it.id == "atelier_canvas" })
        val middle = PaintColor(.5f, .5f, .5f)
        engine.paintSemanticAtHit(canvas.id, canvas.primaryCategory, middle, PaintOwner.PLAYER, 0)
        val bytes = ByteBuffer.allocate(4)
        canvas.writeSingleVertexColor(canvas.data.indices[0], bytes)
        // Half-grey in a saved painting stays sRGB 128. Its GPU copy must
        // be linear 55 or the headset displays 188 when it encodes the frame.
        assertEquals(0xff808080.toInt(), canvas.getVertexColorArgb(canvas.data.indices[0]))
        assertEquals(0x373737ff, bytes.getInt(0))
    }

    @Test fun geometryAndMaterialSlotsStayAlignedThroughSurfaceAnalysis() {
        val room = load()
        assertEquals(room.size, room.map { it.id }.toSet().size)
        val horizon = requireNotNull(room.first().atelier).horizon
        assertTrue(horizon.indices.isNotEmpty())
        assertTrue(horizon.indices.all { it in 0 until horizon.vertices.size / 4 })
        for (mesh in room) {
            assertSame(mesh.id, mesh, SurfaceAnalysis.prepare(mesh))
            assertSame(horizon, requireNotNull(mesh.atelier).horizon)
            val graph = requireNotNull(mesh.regions)
            assertTrue(graph.source.objects.all { it == 0 })
            val part = IntArray(mesh.vertexCount) { -1 }
            mesh.indices.forEachIndexed { corner, vertex ->
                val id = graph.faces[corner / 3]
                assertTrue(mesh.id, part[vertex] == -1 || part[vertex] == id)
                part[vertex] = id
            }
            assertTrue(mesh.id, part.all { it >= 0 })
            assertTrue(mesh.contourEdges.all { it in part.indices })
        }
    }

    @Test fun originalMaterialsCoverTheAuthoredPartsWithoutChangingThePaintMesh() {
        val room = load()
        assertEquals(5,SurfaceZone.entries.mapNotNull(AtelierMapping::file).distinct().size)
        val chair = room.first { it.id == "atelier_chair" }
        val cover = AtelierTiles.coverage(chair.id, chair.vertexCount)
        assertTrue(cover.any { it.toInt() == SurfaceZone.WOOD_HARD.ordinal })
        assertTrue(cover.any { it.toInt() == SurfaceZone.SOFT_FABRIC.ordinal })
        assertTrue(cover.any { it < 0 }) // Brass ring on the wooden frame
        assertTrue(AtelierTiles.coverage(chair.id,chair.vertexCount+1).all { it < 0 })
        val used = mutableSetOf<SurfaceZone>()
        for (data in room) {
            val chunk = PaintableChunk(data)
            val regions = AtelierTiles.coverage(data.id,data.vertexCount)
            for (j in data.indices.indices step 3) {
                val v = regions[data.indices[j]]
                assertEquals(v,regions[data.indices[j+1]])
                assertEquals(v,regions[data.indices[j+2]])
            }
            val parts = chunk.roomZones
            assertEquals(data.indices.size,parts.sumOf { it?.indices?.size ?: 0 })
            parts.forEachIndexed { i, group ->
                if (group != null) {
                    val zone = SurfaceZone.entries[i]
                    used.add(zone)
                    assertTrue(group.geometry.all { it.isFinite() })
                    assertTrue(group.indices.all { it in group.vertices.indices })
                    assertTrue(group.vertices.all { it in 0 until data.vertexCount })
                }
            }
        }
        val tiles = used.mapNotNull(AtelierMapping::file)
        assertEquals(5, tiles.size)
        for (name in tiles) {
            val tile = File("src/main/assets/atelier/materials/$name.png")
            val bytes = tile.readBytes()
            assertEquals(512,ByteBuffer.wrap(bytes).getInt(16))
            assertEquals(512,ByteBuffer.wrap(bytes).getInt(20))
        }
    }

    @Test fun raysReachBothBlankCanvasesAndSkyRemainsOutsideThePaintGraph() {
        val engine = VertexPaintEngine()
        load().forEach { engine.upsertChunk(it) }
        val eye = Vec3f(0f, 1.55f, 0f)
        fun target(x: Float, y: Float, z: Float) = engine.raycast(eye, Vec3f(x, y, z) - eye)
        assertEquals("atelier_canvas", target(1.084f, 1.392f, -1.735f)?.chunkId)
        assertEquals("atelier_wall_canvas", target(.034f, 1.75f, 3.34f)?.chunkId)
        assertEquals("atelier_desk", target(-1.49f, .788f, -1.88f)?.chunkId)
        assertNull(target(0f, 1.55f, -3f))
    }

    @Test fun seatAndBackCanBePaintedSeparatelyOrTogetherInEitherView() {
        val engine = VertexPaintEngine()
        val chair = engine.upsertChunk(load().single { it.primaryCategory == SemanticCategory.CHAIR })
        val eye = Vec3f(0f, 1.55f, 0f)
        val seat = requireNotNull(engine.raycast(eye, Vec3f(1.611f, .54f, -.831f) - eye))
        val back = requireNotNull(engine.raycast(eye, Vec3f(1.75f, .8f, -.937f) - eye))
        assertEquals("画椅坐垫", seat.partName)
        assertEquals("画椅靠背", back.partName)
        val seatVertex = chair.data.indices[3 * seat.faceIndex]
        val backVertex = chair.data.indices[3 * back.faceIndex]
        fun rgba(v: Int): Int = ByteBuffer.allocate(4).apply {
            chair.writeSingleVertexColor(v, this)
        }.getInt(0)
        val saved = AtelierRoom.white
        try {
            AtelierRoom.white = false
            val original = rgba(seatVertex)
            AtelierRoom.white = true
            val plaster = rgba(seatVertex)
            assertNotEquals(original, plaster)
            assertEquals((plaster ushr 24), (plaster ushr 16) and 255)
            val red = PaintColor(1f, 0f, 0f)
            val changed = engine.paintSemanticAtHit(
                chair.id, chair.primaryCategory, red, PaintOwner.PLAYER, seat.faceIndex,
            )
            assertTrue(changed in 1 until chair.vertexCount)
            assertEquals(PaintOwner.UNPAINTED, chair.getOwner(backVertex))
            assertEquals(0xff0000ff.toInt(), rgba(seatVertex))
            AtelierRoom.white = false
            assertEquals(0xff0000ff.toInt(), rgba(seatVertex))
            val green = PaintColor(0f, 1f, 0f)
            val whole = engine.paintSemanticAtHit(
                chair.id, chair.primaryCategory, green, PaintOwner.PLAYER, back.faceIndex, whole = true,
            )
            assertEquals(chair.vertexCount, whole)
            assertEquals(green.toArgbInt(), chair.getVertexColorArgb(seatVertex))
            assertEquals(green.toArgbInt(), chair.getVertexColorArgb(backVertex))
            chair.resetToWhite()
            assertEquals(original, rgba(seatVertex))
        } finally {
            AtelierRoom.white = saved
        }
    }
}
