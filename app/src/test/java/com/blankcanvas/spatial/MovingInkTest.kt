package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class MovingInkTest {
    private val orange = PaintColor.fromArgb(0xffff8123.toInt())
    private val blue = PaintColor.fromArgb(0xff2266ff.toInt())
    private val eye = Vec3f(.18f,.81f,0f)
    private val back = Vec3f(0f,0f,1f)
    private val front = back * -1f

    @Test fun aDotAtTheEdgeBelongsToOneSupportEvenWhenTheRimTouchesTheNextObject() {
        val room = VertexPaintEngine()
        fun panel(name: String, x: Float) {
            val xyz = floatArrayOf(x,0f,-1f, x+.3f,0f,-1f, x+.3f,.6f,-1f, x,.6f,-1f)
            room.upsertChunk(SpatialMeshChunkData(name,name,xyz,FloatArray(12),
                intArrayOf(0,1,2,0,2,3),Array(4){SemanticCategory.CHAIR},SemanticCategory.CHAIR))
        }
        panel("left",-.3f)
        panel("right",.001f)
        val brush = SurfacePaintBuffer(256)
        for (x in listOf(-.003f,.004f)) {
            val color = if (x<0f) orange else blue
            val p = Vec3f(x,.23f,-1f)
            brush.breakStrokeChain()
            brush.addPrecisionStroke(p,back,.024f,color,PaintOwner.PLAYER,
                SemanticCategory.CHAIR,p+back,recordUndo=false)
        }
        assertEquals(20,brush.activeTriangleCount)
        for (x in listOf(-.1f,.1f)) {
            val hit = checkNotNull(room.raycast(Vec3f(x,.32f,0f),front))
            val item = checkNotNull(MovingArtwork.bind(hit,room.snapshotChunks(),brush.captureHistory(),emptyList(),false))
            assertEquals(10,item.lines)
            val color = if (x<0f) orange else blue
            assertTrue(item.art.rgba.all { it==color.toArgbInt() })
        }
    }

    @Test fun traceChairAndRealBrushPagesInTheStudio() {
        val room = VertexPaintEngine()
        val data = MockRoomMeshSource.buildDefaultStudioRoom()
        data.forEach { room.upsertChunk(it) }
        val hit = checkNotNull(room.raycast(eye,front))
        assertEquals(SemanticCategory.CHAIR,hit.semanticCategory)
        assertTrue(room.paintSemanticAtHit(hit.chunkId,hit.semanticCategory,blue,PaintOwner.PLAYER,hit.faceIndex,true)>0)
        val brush = SurfacePaintBuffer(4096)
        fun dot(point: Vec3f, color: PaintColor, attr: Int) {
            brush.paintAttributes=attr
            brush.breakStrokeChain()
            assertTrue(brush.addPrecisionStroke(point,back,.019f,color,PaintOwner.PLAYER,
                SemanticCategory.CHAIR,eye,recordUndo=false)>0)
        }
        dot(hit.position,orange,1 shl 9)
        val expected = brush.activeTriangleCount
        dot(hit.position,blue,4)
        dot(hit.position,blue,1 shl 30)
        dot(hit.position,blue,1)
        dot(hit.position.copy(z=-1.68f),blue,0)
        brush.setVisibleLayers(1)
        val before = brush.exportActiveSnapshot()
        val coat = room.exportBaseCoat()
        val attached = checkNotNull(MovingArtwork.bind(hit,room.snapshotChunks(),brush.captureHistory(),coat,false))
        assertTrue(attached.filled>0)
        assertEquals(expected,attached.lines)
        assertEquals(0,attached.art.rgba.drop(attached.art.backdrop).count { it != orange.toArgbInt() })
        val simulation = checkNotNull(MovingArtwork.bind(hit,room.snapshotChunks(),brush.captureHistory(),coat,true))
        assertEquals(expected,simulation.lines)
        val tracker=FurnitureFollower(attached.source,attached.reference)
        val start = System.nanoTime()
        var error = 0f
        for(i in 0..60) {
            val angle = i * Math.PI.toFloat()/240
            val heading = FurniturePose(0f,sin(angle),0f,cos(angle),Vec3f.ZERO)
            val origin = attached.reference.center
            val pose = heading.copy(offset = origin-heading.rotate(origin)+Vec3f(i/60f,0f,0f))
            assertTrue(tracker.observe(attached.source,attached.reference.points.map(pose::place),i*80L))
            val xyz = attached.art.coords
            for(j in attached.art.backdrop*9 until xyz.size step 3) {
                val point = Vec3f(xyz[j],xyz[j+1],xyz[j+2])
                error = max(error,(pose.place(point)-tracker.pose.place(point)).length())
            }
        }
        val us=(System.nanoTime()-start)/1000
        assertTrue(error < .0001f)
        println("Studio chair | fill="+attached.filled+" ink="+attached.lines+" reference="+attached.reference.points.size+
            " turn=90 shift=1m maxInkErrorMm="+error*1000+" elapsedUs="+us)
        val after = brush.exportActiveSnapshot()
        assertArrayEquals(before.triangleCoords,after.triangleCoords,0f)
        assertArrayEquals(before.attributes,after.attributes)
        assertArrayEquals(before.triangleArgb,after.triangleArgb)
        assertEquals(coat,room.exportBaseCoat())
        assertNull(MovingArtwork.bind(hit.copy(semanticCategory=SemanticCategory.WALL),room.snapshotChunks(),brush.captureHistory(),coat,true))
    }
}
