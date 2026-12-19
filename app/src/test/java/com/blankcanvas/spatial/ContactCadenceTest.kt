package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.gun.*
import com.blankcanvas.spatial.core.mesh.Vec3f
import org.junit.Assert.*
import org.junit.Test

class ContactCadenceTest {
    private fun tip(x: Float, tool: HandTool = HandTool.PEN) =
        HandBarrel(Vec3f.ZERO, Vec3f(0f,0f,-1f), Vec3f.UP, true, tool, contactPoint = Vec3f(x,0f,0f))

    @Test fun movementMayShortenTheIntervalButHoldingStillDoesNot() {
        val t = BarrelTrigger()
        assertTrue(t.sampleInk(tip(0f),false,0,true,false))
        assertFalse(t.sampleInk(tip(.02f),false,9,true,false))
        assertTrue(t.sampleInk(tip(.02f),false,10,true,false))
        assertFalse(t.sampleInk(tip(.021f),false,46,true,false))
        assertTrue(t.sampleInk(tip(.021f),false,48,true,false))
    }

    @Test fun aBlockedHandStaysInhibitedUntilReleaseAndTheOtherHandContinues() {
        val left = BarrelTrigger()
        val right = BarrelTrigger()
        assertTrue(left.sampleInk(tip(0f),false,0,true,false))
        assertTrue(right.sampleInk(tip(0f,HandTool.FINGER),false,0,true,false))
        assertFalse(left.sampleInk(tip(.02f),true,16,true,false))
        assertTrue(right.sampleInk(tip(.02f,HandTool.FINGER),false,16,true,false))
        assertFalse(left.sampleInk(tip(.04f),false,60,true,false))
        assertFalse(left.sampleInk(null,false,71,true,false))
        assertTrue(left.sampleInk(tip(.04f),false,85,true,false))
    }

    @Test fun remoteSprayBombAndUnmeasuredPosesKeepTheirOwnRates() {
        for (tool in HandTool.entries) for (bomb in listOf(false,true)) for (fine in listOf(false,true)) {
            for (surface in listOf(false,true)) {
                val gate = BarrelTrigger()
                fun shot(x: Float, ms: Long): Boolean {
                    val pose = tip(x,tool)
                    return gate.sampleInk(if (surface) pose else pose.copy(contactPoint=null), false, ms, fine, bomb)
                }
                val direct = surface && fine && !bomb && (tool == HandTool.PEN || tool == HandTool.FINGER)
                assertTrue(shot(0f,0))
                assertEquals(direct,shot(.02f,16))
                if (!direct) {
                    val due = if (bomb) 220L else 38L
                    assertFalse(shot(.04f,due-1))
                    assertTrue(shot(.05f,due))
                }
            }
        }
    }
}
