package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.gun.Digit
import com.blankcanvas.spatial.core.gun.GunHand
import com.blankcanvas.spatial.core.gun.HandBarrel
import com.blankcanvas.spatial.core.gun.HandPainter
import com.blankcanvas.spatial.core.gun.HandTool
import com.blankcanvas.spatial.core.mesh.Vec3f
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.*
import org.junit.Test

/** Deterministic geometry, no dependency on a particular eye pose or tracking camera. */
class HandAimTest {
    private val front = Vec3f(0f, 1.60f, -.29f)
    private fun axis(yaw: Float) = Vec3f(sin(yaw), 0f, -cos(yaw))

    private fun sample(
        painter: HandPainter, now: Long, yaw: Float = 0f, thumbDown: Boolean = false,
        tipOffset: Vec3f = Vec3f.ZERO, origin: Vec3f = front, wristYaw: Float? = yaw,
        tool: HandTool = HandTool.GUN,
    ): HandBarrel? {
        val up = Vec3f.UP
        val forward = axis(yaw)
        val side = up.cross(forward)
        fun p(a: Float, h: Float, s: Float = 0f) = origin + (forward * a + up * h + side * s) * .065f
        fun curl(h: Float) = Digit(p(0f,h), p(.51f,h,.15f), p(.06f,h,.48f))
        val height = if (thumbDown) .18f else .86f
        val hand = GunHand(
            Digit(origin, p(.56f,0f), p(1.16f,0f) + tipOffset),
            curl(-.32f), curl(-.66f), curl(-1f),
            p(.25f,height,.13f), p(.02f,height-.21f,.14f),
        )
        val wrist = wristYaw?.let { p(0f,-.49f) - axis(it) * .095f }
        return painter.track(hand, now, tool, false, false, wrist) { _, _, _ -> null }
    }

    private fun armed(tool: HandTool = HandTool.GUN): HandPainter {
        val p = HandPainter()
        assertNull(sample(p, 0L, tool = tool))
        assertFalse(sample(p, 80L, tool = tool)!!.firing)
        return p
    }

    @Test fun alternatingTipErrorsAndWholeHandReversalsStaySmallAtDifferentFrameRates() {
        for (period in listOf(11L, 16L, 22L, 33L)) {
            for (wholeHand in listOf(true, false)) {
                val p = armed()
                for (frame in 1..32) {
                    val sign = if (frame % 2 == 0) -1f else 1f
                    val pose = sample(p, 80L + frame * period,
                        yaw = if (wholeHand) sign * .085f else 0f,
                        tipOffset = if (wholeHand) Vec3f.ZERO else Vec3f(.007f * sign, .003f * sign, 0f))!!
                    val deflection = (pose.direction - axis(0f)).length()
                    assertTrue("frame=$frame period=$period whole=$wholeHand error=$deflection", deflection < .024f)
                    assertEquals(0f, pose.direction.dot(pose.up), .00001f)
                    assertEquals(1f, pose.direction.length(), .00001f)
                }
            }
        }
    }

    @Test fun aRealTurnQuicklyCatchesUpAndDoesNotOvershoot() {
        for (side in listOf(-1f, 1f)) {
            val p = armed()
            for (frame in 1..9) {
                val yaw = side * .072f * frame
                val pose = sample(p, 80L + 16 * frame, yaw)!!
                assertTrue(abs(pose.direction.x) <= abs(sin(yaw)) + .0001f)
                if (frame >= 2) {
                    val error = (pose.direction - axis(yaw)).length()
                    assertTrue("frame=$frame error=$error", error < .025f)
                }
            }
            val settled = sample(p, 240L, side * .648f)!!
            assertTrue((settled.direction - axis(side * .648f)).length() < .014f)
        }
    }

    @Test fun repeatingATipReconstructionForTwoSamplesDoesNotMakeItAConfirmedTurn() {
        val p = armed()
        for (i in 0..31) {
            val lateral = if ((i / 2) % 2 == 0) .007f else -.007f
            val pose = sample(p, 96L + 16L * i, thumbDown = true, tipOffset = Vec3f(lateral, 0f, 0f))!!
            assertTrue("sample=$i yawX=${pose.direction.x}", abs(pose.direction.x) < .021f)
            assertEquals(i >= 2, pose.firing)
        }
    }

    @Test fun wristOnlyMotionAndMissingOrInvalidWristCannotSteerTheGun() {
        val p = armed()
        for ((i, wrist) in listOf(null, 1.2f, Float.NaN, -.91f).withIndex()) {
            val pose = sample(p, 100L + 20L * i, wristYaw = wrist)!!
            assertEquals(0f, (pose.direction - axis(0f)).length(), .00001f)
            assertEquals(0f, (pose.finger - (front + axis(0f) * .0754f)).length(), .00001f)
        }
        // A sustained turn of just the index finger must still reach its actual angle.
        repeat(5) {
            val pose = sample(p, 180L + it * 16L, .12f, wristYaw = 0f)!!
            if (it == 4) assertTrue((pose.direction - axis(.12f)).length() < .012f)
        }
    }

    @Test fun movingDownDoesNotUnlockAngularNoiseAndTheThumbNeverHasAFilterTail() {
        for (tool in listOf(HandTool.GUN, HandTool.MIXED)) {
            val p = armed(tool)
            for (i in 1..12) {
                val press = i <= 8
                val origin = front - Vec3f.UP * (.025f * i)
                val pose = sample(p, 80L + i * 16L, thumbDown = press,
                    tipOffset = Vec3f(if (i % 2 == 0) .006f else -.006f, 0f, 0f),
                    origin = origin, tool = tool)!!
                assertEquals(i in 3..8, pose.firing)
                assertTrue(abs(pose.direction.x) < .018f)
                assertEquals(origin.y, pose.finger.y, .004f)
            }
        }
    }

    @Test fun repeatingTwoWholeHandPosesAcrossSeveralSamplesSettlesWithoutDroppingThePress() {
        for (period in listOf(11L, 16L, 22L, 33L)) for (wrist in listOf(true, false)) {
            for (dwell in listOf(2, 3, 4, 6)) {
                if (dwell * period > 70L) continue
                val p = armed()
                for (i in 0 until 12 * dwell) {
                    val yaw = if ((i / dwell) % 2 == 0) .085f else -.085f
                    val frame = sample(p, 80L + (i + 1) * period, yaw, thumbDown = true,
                        wristYaw = yaw.takeIf { wrist })!!
                    assertEquals(i * period >= 25L, frame.firing)
                    if (i >= 4 * dwell) assertTrue("period=$period dwell=$dwell frame=$i",
                        abs(frame.direction.x) < .024f)
                }
                val end = 80L + 12 * dwell * period
                val up = sample(p, end + period)!!
                assertFalse(up.firing)
                assertTrue(abs(up.direction.x) < .024f)
                for (j in 1..5) {
                    val yaw = j * .055f
                    val frame = sample(p, end + (j + 1) * period, yaw,
                        wristYaw = yaw.takeIf { wrist })!!
                    if (j >= 3) assertTrue("period=$period dwell=$dwell frame=$j",
                        (frame.direction - axis(yaw)).length() < .034f)
                }
            }
        }
    }

    @Test fun aSmallRealCornerAndAStopDoNotBecomeAnOscillation() {
        val p = armed()
        for (i in 1..32) {
            val yaw = if (i <= 8) i * .015f else if (i <= 16) .12f - (i - 8) * .015f else 0f
            val frame = sample(p, 80L + i * 16L, yaw, thumbDown = true)!!
            if (i == 8) assertTrue(frame.direction.x > .080f)
            if (i >= 28) assertTrue(abs(frame.direction.x) < .008f)
            assertEquals(i >= 3, frame.firing)
        }
    }

    @Test fun noisyMirroredWristTurnsDoNotSurviveTrackingLoss() {
        val p = armed()
        for (i in 0 until 30) {
            val yaw = if ((i / 3) % 2 == 0) .085f else -.085f
            val origin = front + (axis(yaw) - axis(0f)) * .095f
            val dx = if (i % 2 == 0) .0012f else -.0012f
            val pose = sample(p, 96L + i * 16L, yaw, true, Vec3f(dx, 0f, 0f), origin)!!
            if (i >= 12) assertTrue(abs(pose.direction.x) < .024f && pose.firing)
        }
        assertNull(p.track(null, 576L, HandTool.GUN, false, false) { _, _, _ -> null })
        assertNull(sample(p, 592L, thumbDown = true))
        assertNull(sample(p, 680L, -.31f))
        val resumed = sample(p, 760L, -.31f)!!
        assertFalse(resumed.firing)
        assertTrue((resumed.direction - axis(-.31f)).length() < .0001f)
    }

    @Test fun impossibleShorteningStrayTipAndTrackingLossEndTheStrokeUntilNewArming() {
        for (badTip in listOf(Vec3f(0f,0f,.024f), Vec3f(.022f,0f,0f), null)) {
            val p = armed()
            assertFalse(sample(p, 96L, thumbDown = true)!!.firing)
            assertTrue(sample(p, 124L, thumbDown = true)!!.firing)
            assertNull(if (badTip == null) p.track(null, 142L, HandTool.GUN, false, false) { _, _, _ -> null }
                else sample(p, 142L, thumbDown = true, tipOffset = badTip))
            assertNull(sample(p, 160L, thumbDown = true))
            assertNull(sample(p, 241L, thumbDown = true))
            assertNull(sample(p, 261L, yaw = -.53f))
            val newPose = sample(p, 341L, yaw = -.53f)!!
            assertFalse(newPose.firing)
            assertTrue((newPose.direction - axis(-.53f)).length() < .00001f)
        }
    }
}
