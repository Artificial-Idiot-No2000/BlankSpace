package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.paint.ExhibitFraming
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class ExhibitFramingTest {
    @Test fun defaultProjectionLeavesTheControlsClearAtEveryCorner() {
        for (e in listOf(Vec3f(.58f,.864f,.332f), Vec3f(.01f,.01f,.01f),
            Vec3f(.2f,2f,0f), Vec3f(2f,0f,1f), Vec3f(2f,2f,2f), Vec3f(.3f,.1f,1.5f))) {
            val span = maxOf(e.x,e.y,e.z,.02f)
            for (yaw in listOf(0f, .35f, -1.5f, .9f)) {
                for (pitch in listOf(0f, atan(.08f), 1.57f, -.9f, -1.55f, 3.1f)) {
                    val width = ExhibitFraming.initialSpan(e,span,yaw,pitch)
                    assertTrue(width in .18f..ExhibitFraming.DEFAULT_SPAN)
                    val scale = width / span
                    for (i in 0..7) {
                        fun delta(side: Float, bit: Int) = side * scale * if ((i and bit) == 0) -.5f else .5f
                        val x = delta(e.x,1)
                        val y = delta(e.y,2)
                        val z = delta(e.z,4)
                        val height = y*cos(pitch) - z*sin(pitch)
                        val front = (z*cos(pitch)+y*sin(pitch))*cos(yaw) - x*sin(yaw)
                        val depth = ExhibitFraming.DEPTH - front
                        assertTrue(depth > .5f)
                        assertTrue((ExhibitFraming.DROP-height)/depth <= .32001f)
                    }
                }
            }
        }
    }

    @Test fun flatLandscapesKeepTheirSizeAndSmallWorksNeverBlowUp() {
        for (v in listOf(Vec3f(1f,.21f,0f), Vec3f.ZERO, Vec3f(.002f,.002f,.002f))) {
            assertEquals(.64f, ExhibitFraming.initialSpan(v,max(.02f,v.x),0f,0f),1e-6f)
        }
    }

    @Test fun portraitWithAirStrokesKeepsMoreDetailThanOneManualZoomOut() {
        val e = Vec3f(.58008444f,.8638575f,.33245456f)
        val width = ExhibitFraming.initialSpan(e,e.y,0f,atan(.08f))
        assertEquals(.5555f,width,.0002f)
        assertTrue(width > .64f*.78f)
    }
}
