package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.gun.*
import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.ArtBoard
import com.blankcanvas.spatial.core.paint.VertexPaintEngine
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

/** Millimetres are measured along the ray, independently of motion on the paper. */
internal class NibRig(
    degrees: Int,
    val tool: HandTool = HandTool.PEN,
    val board: ArtBoard = ArtBoard(1, Vec3f(.24f, .34f, -.55f), Vec3f(0f, 0f, 1f), .40f),
) {
    val painter = HandPainter()
    private val angle = degrees * PI / 180
    private val d = Vec3f(sin(angle).toFloat(), 0f, -cos(angle).toFloat())
    var t = 0L
    var dt = 20L
    var pose: HandBarrel? = null
    var sheet: ArtBoard? = board
    var measure = NibProbe { o, v, limit ->
        sheet?.intersect(o,v,limit)?.let { NibSurface((it.pos-o).length(),it.normal,it.group!!,it.board) }
    }

    private fun hand(gap: Float, x: Float, y: Float): GunHand {
        val p = board.center + Vec3f(x,y,0f) * .001f
        val root = p - d * (tool.reach - FINGER_DEPTH + gap * .001f + .065f * 1.16f)
        fun point(a: Float, h: Float, s: Float = 0f) =
            root + (d * a + Vec3f.UP * h + Vec3f.UP.cross(d) * s) * .065f
        fun curl(h: Float) = Digit(point(0f,h),point(.51f,h,.15f),point(.06f,h,.48f))
        return GunHand(Digit(root,point(.56f,0f),point(1.16f,0f)),curl(-.32f),curl(-.66f),
            curl(-1f),point(.25f,.18f,.13f),point(.02f,-.03f,.14f))
    }

    fun sample(gap: Float?, x: Float=0f, y: Float=0f): Boolean {
        pose = painter.track(gap?.let { hand(it,x,y) },t,tool,false,false,measure=measure)
        t += dt
        return pose?.firing == true
    }

    fun prime() {
        repeat(5) { assertFalse(sample(42f)) }
        assertFalse(sample(3f))
        repeat(3) { assertTrue(sample(3f)) }
    }
    fun compress() {
        prime()
        for (gap in listOf(-11f,-23f,-32f,-40f,-43f)) assertTrue("gap=$gap",sample(gap))
    }
    fun useRoom() {
        val z = board.center.z
        val cat = SemanticCategory.WALL
        val wall = VertexPaintEngine().also {
            it.upsertChunk(SpatialMeshChunkData("wall","wall",
                floatArrayOf(0f,0f,z,1f,0f,z,0f,1f,z),
                floatArrayOf(0f,0f,1f,0f,0f,1f,0f,0f,1f),
                intArrayOf(0,1,2), Array(3) { cat }, cat))
        }
        measure = NibProbe { o, v, limit ->
            wall.raycast(o,v,limit)?.let { NibSurface(it.distance,it.normal,it.chunkId) }
        }
    }
}

class NibContinuityTest {
    @Test fun compressedPenCanSweepAcrossAnObliquePlaneWithoutChangingDepth() {
        var held = 0
        var total = 0
        for (room in listOf(false,true)) for (angle in listOf(0,30,45,60,70))
            for (dt in listOf(16L,33L,67L)) for (dx in listOf(16f,-16f,24f,-24f)) {
                val r = NibRig(angle)
                if (room) r.useRoom()
                r.compress()
                r.dt = dt
                var ok = true
                for (i in 1..4) if (!r.sample(-43f, i*dx, i*6f)) ok = false
                if (ok) held++
                total++
            }
        assertEquals(total,held)
    }

    @Test fun oneWrongTargetDuringContactRequiresANewApproach() {
        for (tool in listOf(HandTool.PEN, HandTool.FINGER)) for (angle in listOf(0,45,60))
            for (step in 0..3) {
                val r = NibRig(angle,tool)
                r.prime()
                when (step) {
                    0 -> r.sheet = r.board.copy(id=2)
                    1 -> r.sheet = r.board.copy(center=r.board.center+Vec3f(0f,0f,.009f))
                    2 -> r.sheet = null
                    else -> r.useRoom()
                }
                assertFalse("tool=$tool angle=$angle step=$step",r.sample(3f))
                r.sheet = r.board
                repeat(5) { assertFalse(r.sample(3f)) }
            }
    }

    @Test fun blockedExpiredMissingAndLiftedSamplesCannotResume() {
        for (tool in listOf(HandTool.PEN, HandTool.FINGER)) for (kind in 0..5) {
            val r = NibRig(60,tool)
            r.prime()
            when (kind) {
                0 -> r.painter.clear()
                1 -> assertFalse(r.sample(null))
                2 -> { assertFalse(r.sample(46f)); assertFalse(r.sample(3f)); assertTrue(r.sample(3f)); continue }
                3 -> r.t += 106L
                4 -> assertFalse(r.sample(3f,240f))
                else -> assertFalse(r.sample(-70f))
            }
            repeat(6) { assertFalse("tool=$tool kind=$kind",r.sample(3f)) }
        }
    }

    @Test fun unsupportedMiddleCannotConnectTwoMeasuredEndpoints() {
        for (tool in listOf(HandTool.FINGER,HandTool.PEN)) for (hole in listOf(true,false)) {
            val r = NibRig(45,tool)
            val board = r.measure
            r.measure = NibProbe { o,d,limit ->
                board.hit(o,d,limit)?.let { hit ->
                    val x = (o + d * hit.distance - r.board.center).x
                    when {
                        x !in .009f.. .021f -> hit
                        hole -> null
                        else -> hit.copy(board=2,group="board_2")
                    }
                }
            }
            r.prime()
            assertFalse("hole=$hole tool=$tool", r.sample(3f,32f))
            repeat(4) { assertFalse(r.sample(3f,32f)) }
        }
    }

    @Test fun typedPreparationCannotChangeBoardsOrCarryATapThroughUi() {
        for (tool in listOf(HandTool.FINGER,HandTool.PEN)) for (guard in listOf(true,false)) {
            val r = NibRig(25,tool)
            repeat(2) { assertFalse(r.sample(42f)) }
            if (guard) r.painter.clear() else r.sheet = r.board.copy(id=2)
            repeat(9) { assertFalse(r.sample(3f)) }
        }
    }
}
