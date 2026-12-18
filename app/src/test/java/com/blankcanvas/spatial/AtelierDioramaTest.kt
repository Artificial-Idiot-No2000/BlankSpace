package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.AtelierDiorama
import com.blankcanvas.spatial.core.DioramaPose
import com.blankcanvas.spatial.core.mesh.Vec3f
import org.junit.Assert.*
import org.junit.Test

class AtelierDioramaTest {
    private val eye = Vec3f(0f,1.58f,0f)
    private val forward = Vec3f(0f,0f,-1f)
    private val half = Vec3f(.12f,0f,0f)

    @Test fun independentOfHeadAfterEntryAndClosingRemovesTheTransform() {
        val d = AtelierDiorama()
        d.reset(eye, forward)
        val home = d.pose!!
        assertEquals(0f, home.point(DioramaPose.PIVOT).distanceSquaredTo(home.center),.000001f)
        d.adjust(2f,.6f)
        assertEquals(home.center,d.pose!!.center)
        assertEquals(.186f,d.pose!!.size,.00001f)
        d.reset(eye,forward)
        assertEquals(home,d.pose)
        d.reset(eye,Vec3f.UP)
        assertEquals(home,d.pose)
        d.close()
        d.adjust(1f,.5f)
        d.update(eye-half,eye+half,false,126L)
        assertNull(d.pose)
    }

    @Test fun panPinchAndRotatePreserveTheGrabbedPointForHandsAndGrips() {
        for (grips in listOf(false, true)) {
            val d = AtelierDiorama()
            d.reset(eye, forward)
            val point = DioramaPose.PIVOT + Vec3f(.24f,.1f,.3f)
            val mid = d.pose!!.point(point)
            d.update(mid-half,mid+half,grips,100L)
            val moved = mid + Vec3f(.055f,.02f,.04f)
            val newHalf = DioramaPose.turn(half*1.28f,.49f)
            d.update(moved-newHalf,moved+newHalf,grips,128L)
            val pose = d.pose!!
            assertEquals(.093f*1.28f, pose.size,.00001f)
            assertEquals(kotlin.math.PI.toFloat()+.49f, pose.yaw,.00001f)
            assertEquals(0f,moved.distanceSquaredTo(pose.point(point)),.000001f)
            assertEquals(1.28f*.093f,(pose.point(point+Vec3f.UP)-moved).y,.00001f)
        }
    }

    @Test fun lossInvalidFramesSourceChangesAndRegripsCannotJump() {
        val d = AtelierDiorama()
        d.reset(eye, forward)
        val original = d.pose!!
        val c = original.center
        d.update(c-half,c+half,false,10)
        d.update(c-half*2f,c+half*2f,true,25)
        d.update(null,c+half,true,50)
        d.update(c-half,c+half,true,64)
        d.update(c-half*2f,c+half*2f,true,250)
        d.update(c,c,true,275)
        d.update(c-half,c+half,true,295)
        d.update(c.copy(x=Float.NaN),c+half,true,310)
        d.update(c-half,c+half,true,333)
        d.update(c-half+Vec3f.UP,c+half+Vec3f.UP,true,343)
        assertEquals(original,d.pose)
        repeat(30) { d.adjust(.5f,0f) }
        assertEquals(.045f,d.pose!!.size,.00001f)
        repeat(30) { d.adjust(3f,0f) }
        assertEquals(.36f,d.pose!!.size,.00001f)
    }
}
