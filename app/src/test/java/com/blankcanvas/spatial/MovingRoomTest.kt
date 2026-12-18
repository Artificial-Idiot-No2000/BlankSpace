package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class MovingRoomTest {
    private val points = listOf(Vec3f(.1f,.2f,-1f), Vec3f(.5f,.25f,-1.05f), Vec3f(.3f,.6f,-1f),
        Vec3f(.1f,.35f,-1.45f), Vec3f(.3f,.52f,-1.26f), Vec3f(.15f,.41f,-1.22f))
    private val rest = RigidLandmarks(points)

    @Test fun humanCornersAndOrphansCannotGetIntoTheRoom() {
        val mixed = listOf(1,3,5, 2,1,3, 0,2,7, -1,0,1, 1,3)
        val result = ScanSurface.clean(8, mixed, BooleanArray(8) { it == 2 })!!
        assertArrayEquals(intArrayOf(1,3,5),result.original)
        assertArrayEquals(intArrayOf(0,1,2),result.indices)
        assertNull(ScanSurface.clean(8,mixed,BooleanArray(8){true}))
        assertNull(ScanSurface.clean(8,mixed,null)!!.original)
        assertArrayEquals(mixed.take(9).toIntArray(),ScanSurface.clean(8,mixed,null)!!.indices)
    }

    @Test fun offCenterInkFollowsFurnitureWithoutAccumulatingRotationError() {
        val f = FurnitureFollower("a",rest)
        val ink = Vec3f(.18f,.39f,-1.133f)
        var error = 0f
        val start = System.nanoTime()
        for (i in 0..360) {
            val a = i * PI.toFloat() / 360
            val rot = FurniturePose(0f,sin(a),0f,cos(a),Vec3f.ZERO)
            val move = rot.copy(offset = rest.center - rot.rotate(rest.center) + Vec3f(sin(a*2),.4f*sin(a),0f))
            assertTrue(f.observe("a",points.map(move::place),i*80L))
            error=max(error,(f.pose.place(ink)-move.place(ink)).length())
        }
        println("Rigid replay 361 poses, max point error mm=" + error*1000f+" elapsedUs="+(System.nanoTime()-start)/1000)
        assertTrue(error < .0001f)
    }

    @Test fun rigidFitIncludesPitchAndRollAndRejectsBadCorrespondence() {
        val tilt=FurniturePose(.5f,.5f,-.5f,.5f,Vec3f(-.81f,.2f,.4f))
        val moved=points.map(tilt::place)
        val fit=rest.fit(moved)!!
        for (p in points) assertTrue((fit.place(p)-tilt.place(p)).length()<.0001f)
        assertNull(rest.fit(moved.reversed()))
        assertNull(rest.fit(moved.dropLast(1)))
        assertNull(rest.fit(moved.map { it*1.32f }))
        assertNull(rest.fit(moved.map { it.copy(x=Float.NaN) }))
        assertNull(rest.fit(moved.map { it.copy(z=-it.z) }))
        assertFalse(RigidLandmarks(List(8){ Vec3f(0f,it*.04f,0f) }).usable)
    }

    @Test fun smoothingUsesTheFurniturePivotAndStaleSamplesCannotShowInk() {
        val center = Vec3f(9f,1.42f,-5f)
        val spin = FurniturePose(0f,.5f,0f,sqrt(.75f),Vec3f.ZERO)
        val turn = spin.copy(offset = center - spin.rotate(center))
        val halfway = FurniturePose.IDENTITY.toward(turn,.5f,center)
        assertTrue((halfway.place(center)-center).length()<.00001f)
        val f=FurnitureFollower("a",rest)
        assertTrue(f.observe("a",points,10))
        assertFalse(f.expire(1810))
        assertTrue(f.expire(1811))
        assertFalse(f.visible)
        assertFalse(f.observe("a",points,1900))
        assertTrue(f.observe("a",points,1970))
        assertFalse(f.observe("a",null,1970))
        assertFalse(f.visible)
        assertFalse(f.observe("a",points,1970))
    }

    @Test fun disambiguatesTwinsAndWaitsBeforeReacquisition() {
        val f = FurnitureFollower("chairA",rest)
        val nearby = points.map { it + Vec3f(.15f,0f,0f) }
        assertFalse(f.observe("chairB",nearby,1))
        assertTrue(f.observe("chairA",points,2))
        assertFalse(f.observe("chairB",nearby,3))
        assertEquals(FurniturePose.IDENTITY, f.pose)
        assertTrue(f.observe("chairA",nearby,4))
        assertFalse(f.observe("chairA",null,6))
        assertFalse(f.visible)
        assertFalse(f.observe("chairA",points,5))
        assertFalse(f.observe("chairA",points,7))
        assertFalse(f.observe("chairA",nearby,8))
        assertTrue(f.observe("chairA",nearby,9))
        assertFalse(f.observe("chairA",nearby.map { it+Vec3f(1f,0f,0f) },10))
        assertFalse(f.visible)
    }
}
