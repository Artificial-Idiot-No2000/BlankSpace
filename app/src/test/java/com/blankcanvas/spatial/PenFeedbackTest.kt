package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.gun.HandTool
import com.blankcanvas.spatial.core.gun.NibContact
import com.blankcanvas.spatial.core.gun.PenCue
import com.blankcanvas.spatial.core.gun.PenFeedback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PenFeedbackTest {
    private val reach = HandTool.PEN.reach
    private val limit = reach + NibContact.APPROACH

    @Test fun approachAloneNeverClaimsContactAndAReleaseIsImmediate() {
        val p = PenFeedback()
        repeat(25) {
            assertEquals(PenCue.APPROACH, p.update(true, false, reach + .018f, limit, .016f))
        }
        assertEquals(PenCue.APPROACH, p.update(true, false, reach - .002f, limit, .016f))
        assertEquals(PenCue.CONTACT, p.update(true, true, reach - .002f, limit, .016f))
        // Hysteresis belongs to the recognizer. No flicker between separate ink samples.
        repeat(10) {
            assertEquals(PenCue.CONTACT, p.update(true, true, reach + .012f, limit, .016f))
        }
        assertEquals(PenCue.APPROACH, p.update(true, false, reach + .012f, limit, .016f))
    }

    @Test fun firingAtAnAirPointOcclusionOrInvalidDistanceCannotShowContact() {
        val p = PenFeedback()
        assertEquals(PenCue.CONTACT, p.update(true, true, reach, limit, .016f))
        assertEquals(PenCue.NONE, p.update(false, true, reach, limit, .016f))
        for (d in listOf(0f, -.1f, Float.NaN, Float.POSITIVE_INFINITY, 2f)) {
            assertEquals(PenCue.NONE, p.update(true, true, d, 12f, .016f))
        }
        assertEquals(PenCue.NONE, p.update(true, true, reach + .03f, reach + .01f, .016f))
    }

    @Test fun liftHintNeedsSustainedOverlapAndResetsOnLossOrRetreat() {
        val p = PenFeedback()
        repeat(5) { assertEquals(PenCue.APPROACH, p.update(true, false, reach, limit, .02f)) }
        assertEquals(PenCue.NONE, p.update(false, false, reach, limit, .02f))
        repeat(5) { assertEquals(PenCue.APPROACH, p.update(true, false, reach, limit, .02f)) }
        repeat(5) { p.update(true, false, reach - .012f, limit, .02f) }
        assertEquals(PenCue.LIFT, p.update(true, false, reach, limit, .02f))
        assertEquals(PenCue.APPROACH, p.update(true, false, reach + .02f, limit, .02f))
        assertEquals(PenCue.APPROACH, p.update(true, false, reach, limit, .02f))
    }

    @Test fun twoHandsHaveIndependentHintsAndContactOverridesWaiting() {
        val left = PenFeedback()
        val right = PenFeedback()
        repeat(10) { left.update(true, false, reach, limit, .02f) }
        assertEquals(PenCue.LIFT, left.update(true, false, reach, limit, .02f))
        assertEquals(PenCue.APPROACH, right.update(true, false, reach, limit, .02f))
        assertEquals(PenCue.CONTACT, left.update(true, true, reach, limit, .02f))
        assertEquals(PenCue.APPROACH, left.update(true, false, reach, limit, .02f))
    }

    @Test fun touchingTheVisibleNibEdgeGivesALiftHintButSwitchingHandsClearsIt() {
        val p = PenFeedback()
        val edge = reach + PenFeedback.TIP_RADIUS
        repeat(9) { p.update(true, false, edge, limit, .02f) }
        assertEquals(PenCue.LIFT, p.update(true, false, edge, limit, .02f))
        p.reset()
        assertEquals(PenCue.APPROACH, p.update(true, false, edge, limit, .02f))
        repeat(20) {
            assertEquals(PenCue.APPROACH, p.update(true, false, edge + .001f, limit, .02f))
        }
    }

    @Test fun symbolsAreDistinctEvenWhenHueIsHardToSee() {
        assertTrue(PenCue.APPROACH.radius > PenCue.CONTACT.radius)
        assertTrue(PenCue.APPROACH.dotX < .01f)
        assertTrue(PenCue.CONTACT.dotX >= .5f)
        assertEquals(PenCue.CONTACT.dotY, PenCue.CONTACT.dotX, .00001f)
        assertTrue(PenCue.LIFT.dotX > 4f * PenCue.LIFT.dotY)
    }
}
