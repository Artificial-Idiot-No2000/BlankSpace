package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.Bimanual
import com.blankcanvas.spatial.core.mesh.Vec3f
import org.junit.Assert.*
import org.junit.Test

class TwoHandTest {
    @Test fun projectedSeparationRotatesScalesAndRegripsWithoutJump() {
        val n=Vec3f(0f,0f,1f)
        val pair=Bimanual()
        assertFalse(pair.update(Vec3f.ZERO,Vec3f.ZERO,n))
        pair.update(Vec3f.ZERO,Vec3f(.2f,0f,.3f),n)
        pair.update(Vec3f.ZERO,Vec3f(0f,.4f,.8f),n)
        assertEquals(2f,pair.scale,.0001f)
        assertEquals(Math.PI/2,pair.angle.toDouble(),.0001)
        pair.update(null,null,n)
        pair.update(Vec3f.ZERO,Vec3f(.2f,0f,0f),n)
        assertEquals(2f,pair.scale,.0001f)
        pair.update(Vec3f.ZERO,Vec3f(.1f,0f,0f),n)
        assertEquals(1f,pair.scale,.0001f)
        assertEquals(Math.PI/2,pair.angle.toDouble(),.0001)
        pair.clear()
        assertEquals(0f,pair.angle,.0001f)
    }
}
