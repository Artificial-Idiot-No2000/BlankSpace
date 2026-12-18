package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.gun.*
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.mesh.SemanticCategory
import com.blankcanvas.spatial.core.mesh.SpatialMeshChunkData
import com.blankcanvas.spatial.core.paint.ArtBoard
import com.blankcanvas.spatial.core.paint.VertexPaintEngine
import org.junit.Assert.*
import org.junit.Test

internal class PenRig(val tool: HandTool = HandTool.PEN) {
    val painter = HandPainter()
    val board = ArtBoard(1, Vec3f(.24f, .34f, -.55f), Vec3f(0f, 0f, 1f), .40f)
    val axis = Vec3f(0f, 0f, -1f)
    fun hand(mm: Float = 0f, x: Float = 0f): GunHand {
        val origin = board.center + Vec3f(x, 0f, mm / 1000f + tool.reach - FINGER_DEPTH + 1.16f * .065f)
        fun point(a: Float, h: Float, s: Float = 0f) =
            origin + (axis * a + Vec3f.UP * h + Vec3f.UP.cross(axis) * s) * .065f
        fun curl(h: Float) = Digit(point(0f,h),point(.51f,h,.15f),point(.06f,h,.48f))
        return GunHand(Digit(origin,point(.56f,0f),point(1.16f,0f)),curl(-.32f),curl(-.66f),
            curl(-1f),point(.25f,.18f,.13f),point(.02f,-.03f,.14f))
    }
    fun read(t: Long, gapMm: Float?, pose: GunHand? = hand()): Boolean =
        painter.track(pose, t, tool, false, false) { _, _, limit ->
            gapMm?.let { tool.reach + it / 1000f }?.takeIf { it <= limit }
        }?.firing == true

    fun onBoard(t: Long, gapMm: Float, x: Float = 0f): Boolean {
        val pose = painter.track(hand(gapMm, x), t, tool, false, false) { o, d, max ->
            board.intersect(o,d,max)?.pos?.let { (it-o).length() }
        } ?: return false
        if (pose.firing) assertNotNull(board.intersect(pose.origin,pose.direction,tool.reach + NibContact.LIFT))
        return pose.firing
    }
}

class PenContactTest {
    private fun armed(tool: HandTool = HandTool.PEN) = PenRig(tool).also {
        it.read(0L, 40f)
        it.read(80L, 40f)
    }

    @Test fun observedApproachDuringPoseValidationIsNeverAnEarlyPress() {
        val r = PenRig()
        assertFalse(r.onBoard(0L, 45f))
        assertFalse(r.onBoard(20L, 34f))
        assertFalse(r.onBoard(40L, 16f))
        assertFalse(r.onBoard(60L, 6f))
        assertFalse(r.onBoard(74L, 6f))
        assertFalse(r.onBoard(75L, 6f))
        assertFalse(r.onBoard(88L, 6f))
        assertTrue(r.onBoard(89L, 6f))
    }

    @Test fun aRealRoomTriangleAndARealBoardUseTheSameTapTiming() {
        val r = PenRig()
        val cat = SemanticCategory.WALL
        val z = r.board.center.z
        val wall = VertexPaintEngine().also {
            it.upsertChunk(SpatialMeshChunkData("wall", "wall",
                floatArrayOf(0f,0f,z, 1f,0f,z, 0f,1f,z),
                floatArrayOf(0f,0f,1f, 0f,0f,1f, 0f,0f,1f),
                intArrayOf(0,1,2), Array(3) { cat }, cat))
        }
        val board = PenRig()
        for (t in 0L..200L step 20L) {
            val gap = if (t == 0L) 40f else if (t < 40L) 28f else 4f
            val pose = r.painter.track(r.hand(gap), t, HandTool.PEN, false, false) { o,d,max ->
                wall.raycast(o,d,max)?.distance
            }
            assertEquals(board.onBoard(t, gap), pose?.firing == true)
            assertEquals(t >= 100L, pose?.firing == true)
            if (pose != null && pose.firing)
                assertNotNull(wall.raycast(pose.origin, pose.direction, r.tool.reach + NibContact.LIFT))
        }
    }

    @Test fun theWarmApproachCannotCrossAnEdgeOrAnOccluder() {
        for (case in 0..5) {
            val r = PenRig()
            assertFalse(r.onBoard(0L, 40f))
            when (case) {
                0 -> assertFalse(r.onBoard(30L, 5f, x = .24f)) // Outside the board.
                1 -> assertFalse(r.onBoard(30L, 5f, x = .09f)) // A different part of the board.
                2 -> assertFalse(r.read(30L, 4f, r.hand(40f))) // Stationary hand, plane moved by 36 mm.
                3 -> assertFalse(r.read(30L, 4f, null))
                4 -> assertFalse(r.read(30L, 4f, r.hand().copy(thumb = r.hand().index.tip)))
                else -> assertFalse(r.onBoard(30L, -42f))
            }
            for (t in 50L..210L step 20L) assertFalse("case=$case t=$t", r.onBoard(t, 4f))
        }
    }

    @Test fun earlyUiContactCannotCarryOverEvenIfTheGuardEndsBeforePoseValidation() {
        val r = PenRig()
        for (t in 0L..60L step 20L) {
            val gap = if (t < 40L) 40f else 4f
            r.painter.prepareReleased(r.hand(gap),t,r.tool,false,false) { o,d,max ->
                r.board.intersect(o,d,max)?.pos?.let { (it-o).length() }
            }
        }
        for (t in 80L..240L step 20L) assertFalse(r.onBoard(t, 4f))
        assertFalse(r.onBoard(260L, 40f))
        assertFalse(r.onBoard(280L, 4f))
        assertTrue(r.onBoard(300L, 4f))
    }

    @Test fun confirmationRequiresTwoMeasuredTouchesNotAHoverOrAReplay() {
        val r = armed()
        assertFalse(r.read(100L, 9f))
        assertFalse(r.read(120L, 12f))
        assertTrue(r.read(140L, 9f))
        val s = armed()
        assertFalse(s.read(100L, 9f))
        for (t in 120L..200L step 20L) assertFalse(s.read(t, 12f))
        assertFalse(s.read(220L, 9f))
        assertTrue(s.read(240L, 9f))
        val finger = armed(HandTool.FINGER)
        assertFalse(finger.read(100L, 9f))
        assertFalse(finger.read(120L, 12f))
        assertFalse(finger.read(140L, 9f))
        assertTrue(finger.read(160L, 9f))
    }

    @Test fun onlyGradualPenCompressionMaintainsAnExistingStroke() {
        val r = armed()
        assertFalse(r.read(100L, 4f))
        assertTrue(r.read(120L, 4f))
        for ((i, mm) in listOf(-15f,-29f,-36f,-43f,-49f,-42f,-27f,0f,22f).withIndex())
            assertTrue("mm=$mm", r.read(140L+i*20, mm))
        assertFalse(r.read(320L, 24f))
        for (gap in listOf(-39f, -55f, null, Float.NaN)) {
            val abrupt = armed()
            abrupt.read(100L, 3f)
            assertTrue(abrupt.read(120L, 4f))
            assertFalse(abrupt.read(140L, gap))
            for (t in 160L..240L step 20L) assertFalse(abrupt.read(t, 4f))
        }
        val finger = armed(HandTool.FINGER)
        finger.read(100L, 4f)
        assertTrue(finger.read(120L, 4f))
        assertTrue(finger.read(140L, -30f))
        assertFalse(finger.read(160L, -36f))
    }

    @Test fun crossingTheEdgeLiftsImmediatelyAndNeedsANewApproach() {
        val r = PenRig()
        for (t in 0L..80L step 20L) assertFalse(r.onBoard(t, 40f, .16f))
        assertFalse(r.onBoard(100L, 4f, .16f))
        assertTrue(r.onBoard(120L, 4f, .16f))
        assertFalse(r.onBoard(140L, 4f, .23f))
        for (t in 160L..240L step 20L) assertFalse(r.onBoard(t, 4f, .16f))
        assertFalse(r.onBoard(260L, 40f, .16f))
        assertFalse(r.onBoard(280L, 4f, .16f))
        assertTrue(r.onBoard(300L, 4f, .16f))
    }

    @Test fun extraCompressionCannotStartOnANewTargetOrContinueBeyondTheLimit() {
        for (case in 0..2) {
            val r = armed()
            r.read(100L, 4f)
            assertTrue(r.read(120L, 4f))
            assertTrue(r.read(140L, -30f))
            when (case) {
                0 -> assertFalse(r.read(160L, -38f, r.hand(x = .09f)))
                1 -> assertFalse(r.read(160L, -45f)) // New depth on a stationary hand.
                else -> {
                    assertTrue(r.read(160L, -40f))
                    assertTrue(r.read(180L, -49f))
                    assertFalse(r.read(200L, -51f))
                }
            }
            for (t in 220L..300L step 20L) assertFalse(r.read(t, 4f))
        }
    }

    @Test fun hoveringStartingInsideOrRepeatedSamplesDoNotWrite() {
        for (gap in listOf(40f, 24f, 20f, 11f, 0f, -20f, -40f)) {
            val rig = PenRig()
            for (t in 0L..200L step 10L) assertFalse(rig.read(t, gap))
        }
        val rig = PenRig()
        rig.read(0L, 40f)
        rig.read(80L, 40f)
        repeat(12) { assertFalse(rig.read(100L, 5f)) }
        assertFalse(rig.read(113L, 5f))
        assertTrue(rig.read(114L, 5f))
        assertTrue(rig.read(140L, 22f))
        assertFalse(rig.read(170L, 24f))
    }
}
