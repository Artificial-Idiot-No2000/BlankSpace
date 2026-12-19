package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.gun.*
import org.junit.Assert.*
import org.junit.Test

class FingerFeedbackTest {
    private val reach = HandTool.FINGER.reach
    private val limit = reach + NibContact.LIFT
    private fun PenFeedback.read(held: Boolean = false, gap: Float = 0f, visible: Boolean = true) =
        update(visible,held,reach+gap,limit,.016f,finger=true)

    @Test fun orangeApproachRedOnlyAfterSustainedUnarmedTouch() {
        val p = PenFeedback()
        repeat(30) { assertEquals(PenCue.APPROACH,p.read(gap=.019f)) }
        repeat(8) { assertEquals(PenCue.APPROACH,p.read(gap=.007f)) }
        assertEquals(PenCue.LIFT,p.read(gap=.007f))
        assertEquals(PenCue.NONE,p.read(gap=.024f))
        assertEquals(PenCue.APPROACH,p.read())
    }

    @Test fun draggingWithoutRealInkNeverTurnsGreen() {
        val p = PenFeedback()
        repeat(10) {
            p.fingerSample(80,80,false)
            assertNotEquals(PenCue.CONTACT,p.read(true))
        }
        p.fingerSample(80,75,false)
        assertNotEquals(PenCue.CONTACT,p.read(true))
        p.fingerSample(75,75,true)
        assertNotEquals(PenCue.CONTACT,p.read(true))
    }

    @Test fun aWritePersistsBetweenSamplesAndWhileStillButNotOverALiftOrFailedReserve() {
        val p = PenFeedback()
        p.fingerSample(10,28,false)
        repeat(30) { i ->
            if (i%3==2) p.fingerSample(28,28,false)
            assertEquals(PenCue.CONTACT,p.read(true))
        }
        p.fingerSample(28,28,true)
        assertNotEquals(PenCue.CONTACT,p.read(true))
        p.fingerSample(28,40,false)
        assertEquals(PenCue.CONTACT,p.read(true))
        assertNotEquals(PenCue.CONTACT,p.read(false))
        assertNotEquals(PenCue.CONTACT,p.read(true))
    }

    @Test fun hidingOcclusionLostFocusInvalidDepthAndHandSwapRequireANewWrite() {
        val a = PenFeedback()
        val b = PenFeedback()
        for (gap in listOf(.024f,-.039f,Float.NaN,Float.POSITIVE_INFINITY,0f)) {
            a.fingerSample(4,20,false)
            assertEquals(PenCue.CONTACT,a.read(true))
            assertNotEquals(PenCue.CONTACT,b.read(true))
            assertNotEquals(PenCue.CONTACT,a.read(true,gap,visible=gap!=0f))
            assertNotEquals(PenCue.CONTACT,a.read(true))
        }
        a.fingerSample(4,20,false)
        a.reset()
        assertNotEquals(PenCue.CONTACT,a.read(true))
    }

    @Test fun aPenWriteCannotPrimeTheFingerOrViceVersa() {
        val p = PenFeedback()
        assertEquals(PenCue.CONTACT,p.update(true,true,HandTool.PEN.reach,1f,.02f))
        assertNotEquals(PenCue.CONTACT,p.read(true))
        p.fingerSample(0,20,false)
        assertEquals(PenCue.NONE,p.update(false,true,HandTool.PEN.reach,1f,.02f))
        assertNotEquals(PenCue.CONTACT,p.read(true))
        assertEquals(PenCue.NONE,p.update(true,true,HandTool.PEN.reach,1f,.02f,finger=true))
    }
}
