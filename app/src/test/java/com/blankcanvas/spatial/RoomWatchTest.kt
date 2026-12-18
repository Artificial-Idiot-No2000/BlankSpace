package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.*
import org.junit.Assert.*
import org.junit.Test

class RoomWatchTest {
    private val eye = Vec3f(0f,1.4f,0f)
    private val forward = Vec3f(0f,0f,-1f)
    private val points = listOf(Vec3f(-.2f,1f,-.6f),Vec3f(-.3f,1.42f,-.6f),
        Vec3f(.18f,1.3f,-.64f),Vec3f(.12f,1.66f,-.74f))

    @Test fun humanOrNewForegroundPausesButIsolatedNoiseAndWallDoNot() {
        val room = MockRoomMeshSource.buildDefaultStudioRoom().filter { it.primaryCategory in setOf(SemanticCategory.WALL, SemanticCategory.FLOOR, SemanticCategory.CEILING) }.map(::PaintableChunk)
        val check=ForegroundCheck(room)
        assertEquals(Interruption.PERSON,check.inspect(true,eye,forward,emptyList()))
        assertEquals(Interruption.NEW_SURFACE,check.inspect(false,eye,forward,points))
        assertNull(check.inspect(false,eye,forward,points.map { it.copy(z=-2.6f) }))
        assertNull(check.inspect(false,eye,forward,points.map { it.copy(z=.5f) }))
        assertNull(check.inspect(false,eye,forward,List(12) { points.first() }))
        assertNull(ForegroundCheck(emptyList()).inspect(false,eye,forward,points))
    }

    @Test fun onlyBoundSamplesMayMoveEvenWithNewObjectsInTheSameAnchor() {
        val ref = RigidLandmarks(points)
        val binding = LandmarkBinding("chair",ref)
        val other = points.map { it + Vec3f(2f,0f,0f) }
        val raw = (other + points).reversed()
        assertNull(binding.read("chair2",raw.size) {raw[it]})
        assertNull(binding.read("chair",other.size) {other[it]})
        assertEquals(points,binding.read("chair",raw.size) {raw[it]})
        val shift = Vec3f(.16f,.07f,-.03f)
        val moved = binding.read("chair",raw.size) {raw[it]+shift}!!
        assertTrue((ref.fit(moved)!!.offset-shift).length() < .0001f)
        assertNull(binding.read("chair",raw.size+1) {raw[it]})
        assertNull(binding.read("chair",raw.size) {null})
    }

    @Test fun splitFurnitureRequiresTwoFreshMatchingObservations() {
        val right = points.map { it + Vec3f(.9f,0f,0f) }
        val combined = RigidLandmarks(points + right)
        val pair = FurnitureObservations(linkedMapOf("a" to RigidLandmarks(points),"b" to RigidLandmarks(right)))
        val tracker = FurnitureFollower("a",combined)
        val results = ArrayList<Boolean>()
        fun feed(id: String, time: Long, vertices: List<Vec3f>) {
            pair.read(id,vertices.size,time,{ vertices[it] }) { results.add(tracker.observe("a",it,time)) }
        }
        feed("b",1,right)
        feed("different",2,points)
        assertTrue(results.isEmpty())
        feed("a",3,points)
        val movement = Vec3f(.12f,0f,.01f)
        val p = points.map { it+movement }
        val q = right.map { it+movement }
        feed("a",100,p)
        feed("b",120,q)
        assertEquals(listOf(true,true),results)
        assertTrue((tracker.pose.offset-movement).length()<.0001f)
        feed("a",210,points)
        feed("b",230,q)
        assertFalse(tracker.visible) // different poses
        feed("a",330,p)
        feed("b",630,q)
        assertFalse(results.last()) // too far apart in time
        pair.remove("b",650) { results.add(tracker.observe("a",it,650)) }
        feed("a",700,p)
        assertEquals(5,results.size)
        feed("b",710,q)
        assertFalse(tracker.visible)
        feed("a",810,p)
        feed("b",820,q)
        assertTrue(tracker.visible)
    }

    @Test fun aTinyLampFootCanOnlyCorroborateALargerPart() {
        val foot = points.map { it*.045f }
        val small = RigidLandmarks(foot)
        assertFalse(small.usable)
        assertNull(small.fit(foot))
        val observations = FurnitureObservations(linkedMapOf("foot" to small, "lamp" to RigidLandmarks(points)))
        val combined = RigidLandmarks(foot + points)
        var pose: FurniturePose? = null
        observations.read("foot",foot.size,1,{foot[it]}) { fail("foot alone") }
        observations.read("lamp",points.size,2,{points[it]}) { pose = combined.fit(checkNotNull(it)) }
        assertNotNull(pose)
        observations.read("lamp",points.size,3,{points[it]}) { fail("stale foot") }
        observations.read("foot",foot.size,4,{foot[it]+Vec3f(.18f,0f,0f)}) {
            assertNull(combined.fit(checkNotNull(it)))
        }
    }

    @Test fun liveAndEmulatorRehearsalUseTheSameTracker() {
        val piece = checkNotNull(MotionRehearsal.chair())
        assertTrue(piece.lines > 0 && piece.filled > 0)
        val prop = MockRoomMeshSource.studioChair()
        assertEquals(prop.triangleCount,piece.filled)
        assertEquals(prop.triangleCount,piece.art.backdrop)
        assertTrue(piece.art.minPoint.y < .001f && piece.art.maxPoint.y > .95f)
        assertTrue(piece.art.maxPoint.z - piece.art.minPoint.z > .45f)
        assertTrue(piece.art.rgba.take(piece.art.backdrop).distinct().size >= 4)
        val f = FurnitureFollower(piece.source,piece.reference)
        for (i in 0..300) {
            val observed = MotionRehearsal.pose(piece.reference.center,i*.075f)
            assertTrue(f.observe(piece.source,piece.reference.points.map(observed::place),i*75L))
            assertTrue((f.pose.place(piece.art.center)-observed.place(piece.art.center)).length()<.005f)
        }
        println("Chair preview | "+piece.lines+" line triangles, "+piece.filled+" filled, 301 observations OK")
    }
}
