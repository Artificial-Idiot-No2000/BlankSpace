package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.gun.BarrelTrigger
import com.blankcanvas.spatial.core.gun.HandBarrel
import com.blankcanvas.spatial.core.gun.PaletteGunPress
import com.blankcanvas.spatial.core.mesh.Vec3f
import org.junit.Assert.*
import org.junit.Test

class PaletteGunPressTest {
    private val left = HandBarrel(Vec3f(-.2f, 1f, 0f), Vec3f(0f, 0f, -1f), Vec3f.UP, false)
    private val right = left.copy(position = Vec3f(.2f, 1f, 0f))

    @Test fun aSingleTrackedGunKeepsItsOriginalPoseAndTrigger() {
        for (useLeft in listOf(false, true)) {
            val gate = PaletteGunPress()
            for (down in listOf(false, true, true, false, true)) {
                val pose = (if (useLeft) left else right).copy(firing = down)
                assertEquals(useLeft, gate.selectLeft(pose.takeIf { useLeft }, pose.takeUnless { useLeft }, !useLeft))
                assertSame(pose, gate.pose)
            }
            gate.selectLeft(null, null, useLeft)
            assertNull(gate.pose)
        }
    }

    @Test fun idleAimYieldsToAFreshPressInEitherDirection() {
        val gate = PaletteGunPress()
        val l = left.copy(firing = true)
        val r = right.copy(firing = true)
        assertFalse(gate.selectLeft(left, right, false))
        assertTrue(gate.selectLeft(l, right, false))
        assertSame(l, gate.pose)
        assertTrue(gate.selectLeft(left, right, true))
        assertFalse(gate.selectLeft(left, r, true))
        assertSame(r, gate.pose)
    }

    @Test fun aLaterPressCannotDisplaceAnActiveGunEvenWithAStalePreference() {
        val gate = PaletteGunPress()
        val l = left.copy(firing = true)
        val r = right.copy(firing = true)
        assertTrue(gate.selectLeft(l, right, false))
        assertTrue(gate.selectLeft(l, r, false))
        assertSame(l, gate.pose)
        assertFalse(gate.selectLeft(null, r, false))
        assertFalse(gate.pose!!.firing)
    }

    @Test fun overlappingTriggerCannotStartOnTheWallWhenTheOwnerLiftsOrDisappears() {
        for (ownerLeft in listOf(false, true)) {
            val gate = PaletteGunPress()
            val owner = (if (ownerLeft) left else right).copy(firing = true)
            val other = if (ownerLeft) right else left
            val held = other.copy(firing = true)
            fun frame(a: HandBarrel?, b: HandBarrel?) =
                if (ownerLeft) gate.selectLeft(a, b, true) else gate.selectLeft(b, a, false)

            assertEquals(ownerLeft, frame(owner, other))
            assertEquals(ownerLeft, frame(owner, held))
            assertSame(owner, gate.pose)
            frame(owner.copy(firing = false), held)
            assertFalse(gate.pose!!.firing)
            assertEquals(!ownerLeft, frame(null, held))
            assertEquals(other, gate.pose)
            assertTrue(held.firing)
            frame(null, held)
            assertFalse(gate.pose!!.firing)
            frame(null, other)
            assertEquals(!ownerLeft, frame(null, held))
            assertSame(held, gate.pose)
        }
    }

    @Test fun simultaneousPressKeepsThePreferredGunAndLossIsNotAnUpSample() {
        val gate = PaletteGunPress()
        val l = left.copy(firing = true)
        val r = right.copy(firing = true)
        assertFalse(gate.selectLeft(l, r, false))
        assertSame(r, gate.pose)
        gate.selectLeft(null, r, false)
        assertFalse(gate.selectLeft(l, r, true))
        assertSame(r, gate.pose)
        gate.selectLeft(l, null, true)
        assertFalse(gate.pose!!.firing)
        gate.selectLeft(left, null, true)
        gate.selectLeft(l, null, true)
        assertSame(l, gate.pose)
    }

    @Test fun anIgnoredPressStaysMutedEvenWhenTheCoordinatorResetsItsTriggerOnSwap() {
        val gate = PaletteGunPress()
        val trigger = BarrelTrigger()
        val l = left.copy(firing = true)
        val r = right.copy(firing = true)
        fun shoot(t: Long) = trigger.sample(gate.pose?.firing == true, false, t, 38L)
        gate.selectLeft(l, r, false)
        assertTrue(shoot(0))
        trigger.suppress()
        gate.selectLeft(l, r, false)
        assertFalse(shoot(50))
        trigger.reset()
        gate.selectLeft(l, null, true)
        assertFalse(shoot(500))
        gate.selectLeft(left, null, true)
        assertFalse(shoot(550))
        gate.selectLeft(l, null, true)
        assertTrue(shoot(600))
    }

    @Test fun sessionResetDropsTheOldSelectionAlongWithBothRecognizers() {
        val gate = PaletteGunPress()
        gate.selectLeft(left.copy(firing = true), right.copy(firing = true), false)
        gate.clear()
        assertNull(gate.pose)
        assertTrue(gate.selectLeft(left, null, true))
        assertFalse(gate.pose!!.firing)
        gate.selectLeft(left.copy(firing = true), null, true)
        assertTrue(gate.pose!!.firing)
    }
}
