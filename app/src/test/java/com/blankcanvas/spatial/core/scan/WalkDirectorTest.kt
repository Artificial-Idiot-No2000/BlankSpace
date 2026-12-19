package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

/** Deliberately synthetic coordinates. No device, permission or room capture. */
class WalkDirectorTest {
    private val eye = Vec3f(0f,1.6f,0f)
    private val forward = Vec3f(0f,0f,-1f)
    private val sample = Vec3f(0f,1.6f,-2f)
    private fun pose(t: Long, from: Vec3f = eye, ray: Vec3f = forward): DepthPose {
        val look = ray.normalized()
        val right = look.cross(Vec3f.UP).normalized()
        return DepthPose(t, from, look, right.cross(look).normalized())
    }
    private val frame = DepthFrame(pose(100),FloatArray(DepthFrame.COUNT){2f})
    private val frames = listOf(frame)
    private val floor = SpatialMeshChunkData("real_floor","test",
        floatArrayOf(-2f,0f,-2f, 2f,0f,-2f, 2f,0f,2f, -2f,0f,2f),
        FloatArray(12),intArrayOf(0,1,2,0,2,3),Array(4){SemanticCategory.FLOOR},SemanticCategory.FLOOR)
    private fun wall(z:Float) = SpatialMeshChunkData("real_wall","wall",
        floatArrayOf(-2f,0f,z, 2f,0f,z, 2f,2.4f,z, -2f,2.4f,z),FloatArray(12),
        intArrayOf(0,1,2,0,2,3),Array(4){SemanticCategory.WALL},SemanticCategory.WALL)
    private val scene = listOf(floor)
    private val director = WalkDirector { scene }
    private fun start(d: WalkDirector=director) =
        checkNotNull(d.update(frames,pose(200),WalkSignal.COVERED))

    @Test fun quietStopPlacesOneReachableWorldStationAndTwoSightRings() {
        val plan = start()
        val station = checkNotNull(plan.station)
        assertEquals(0f, station.y,.001f)
        assertTrue(hypot(station.x,station.z) in .18f.. .35f)
        assertTrue(station.z < 0f)
        assertEquals(sample,plan.target)
        val note = checkNotNull(plan.read(pose(200),220))
        assertTrue(note.hasStation)
        assertEquals(CuePhase.MOVE,note.phase)
        assertTrue(abs(note.lateralCm) in 18..32)
        assertTrue(note.forwardCm > 0)
        val z = plan.desiredEye
        val gold = plan.mark - z
        val cyan = checkNotNull(plan.sightRing) - z
        assertTrue(cyan.length() < gold.length())
        assertTrue(cyan.normalized().dot(gold.normalized()) > .9999f)
        assertTrue((plan.mark-eye).normalized().dot((cyan+z-eye).normalized()) < .999f)
    }

    @Test fun worldReferencesStayFixedDuringMotionAndAcceptanceNeedsRecordedParallax() {
        val a = start()
        val mid = pose(340, eye + (a.desiredEye-eye)*.45f)
        val b = checkNotNull(director.update(frames,mid,WalkSignal.ACTIVE))
        assertEquals(a.target,b.target)
        assertEquals(a.station,b.station)
        assertEquals(a.sightRing,b.sightRing)
        assertEquals(CuePhase.MOVE,b.read(mid,345)?.phase)
        val arrived = pose(490,a.desiredEye)
        val c = checkNotNull(director.update(frames,arrived,WalkSignal.COVERED))
        val aim = checkNotNull(c.read(arrived,493))
        assertEquals(CuePhase.AIM,aim.phase)
        assertEquals(if(a.desiredEye.x < 0) 1 else -1, aim.yawDeg.sign)
        val aligned = pose(590,a.desiredEye,sample-a.desiredEye)
        val hold = checkNotNull(director.update(frames,aligned,WalkSignal.ACTIVE))
        assertEquals(CuePhase.HOLD,hold.read(aligned,600)?.phase)
        val foreground = DepthFrame(aligned,FloatArray(DepthFrame.COUNT){.72f})
        assertFalse(checkNotNull(director.update(frames+foreground,aligned,WalkSignal.ACTIVE)).confirmed)
        val measured = DepthFrame(aligned,FloatArray(DepthFrame.COUNT){(sample-aligned.eye).length()})
        val done = checkNotNull(director.update(frames+measured,aligned,WalkSignal.ACTIVE))
        assertEquals(CuePhase.DONE,done.read(aligned,611)?.phase)
        assertNull(done.sightRing)
        assertNotNull(director.update(frames+measured,aligned.copy(ms=1050),WalkSignal.COVERED))
        assertNull(director.update(frames+measured,aligned.copy(ms=1530),WalkSignal.COVERED))
    }

    @Test fun noFloorOrObstructedViewNeverCreatesAStation() {
        for (pieces in listOf(null,emptyList(),listOf(wall(-1f)),listOf(floor,wall(-1f)))) {
            val plan=WalkDirector { pieces }.update(frames,pose(200),WalkSignal.COVERED)
            assertNull(plan?.station)
        }
    }

    @Test fun lostTrackingStaleUpdatesAndRemovedSourceCannotComplete() {
        val a = start()
        assertNull(a.read(pose(200),321))
        assertNull(a.read(pose(820),820))
        assertNull(a.read(pose(199),210))
        assertNull(a.read(null,201))
        assertNull(a.read(pose(210,ray=forward * -1f),216))
        assertNull(director.update(frames,pose(245),WalkSignal.WAITING))
        assertNull(director.update(frames,null,WalkSignal.LOCATING))
        assertNull(director.update(frames,pose(460),WalkSignal.ACTIVE))
        val active=WalkDirector { scene }
        start(active)
        val other=DepthFrame(pose(320),frame.pixels.copyOf())
        assertNull(active.update(listOf(other),pose(360),WalkSignal.COVERED))
    }

    @Test fun pureTurnOrRefreshAtTheSameEyeIsNotASecondView() {
        start()
        val refreshed=DepthFrame(pose(364),frame.pixels.copyOf())
        val active=checkNotNull(director.update(frames+refreshed,pose(380),WalkSignal.ACTIVE))
        assertFalse(active.confirmed)
        assertEquals(CuePhase.MOVE,active.read(pose(386),390)?.phase)
    }

    @Test fun turnOnlyWhenAnotherViewExistsButNoFootprintIsKnown() {
        val reader = WalkDirector { listOf(wall(-2.1f)) }
        val moved=pose(320,Vec3f(.28f,1.6f,0f))
        val plan=checkNotNull(reader.update(frames,moved,WalkSignal.COVERED))
        val cue=checkNotNull(plan.read(moved,325))
        assertEquals(CuePhase.AIM,cue.phase)
        assertFalse(cue.hasStation)
        assertTrue(cue.yawDeg < 0)
        assertNull(plan.station)
        assertNull(plan.sightRing)
    }

    @Test fun recheckDropsStandingSuggestionWhenAnObstacleAppears() {
        var live: List<SpatialMeshChunkData>? = scene
        val d=WalkDirector { live }
        start(d)
        live=scene+wall(-.16f)
        assertNull(d.update(frames,pose(610),WalkSignal.COVERED))
        live=null
        assertNull(d.update(frames,pose(800),WalkSignal.COVERED))
    }

    @Test fun headRelativeAnglesAndHeightRemainConsistentInAllDirections() {
        for (k in 0 until 8) {
            val a=k*PI/4
            val f=Vec3f(sin(a).toFloat(),0f,-cos(a).toFloat())
            val pose=pose(125,ray=f)
            for (sign in listOf(-1f,1f)) {
                val r=pose.right*sign
                val t=eye+f*1.5f+r*.3f+Vec3f.UP*(sign*.4f)
                val live=checkNotNull(WalkWaypoint(t,null,eye,120,true,false).read(pose,130))
                assertEquals((11*sign).toInt(),live.yawDeg)
                assertEquals((15*sign).toInt(),live.pitchDeg)
                assertFalse(live.hasStation)
            }
        }
    }

    @Test fun aGoalBehindTheUserNeverBecomesAnInstructionToWalkBackwards() {
        val behind=eye+Vec3f(.12f,0f,.13f)
        val current=WalkWaypoint(sample,Vec3f(.12f,0f,.13f),behind,120,false,false)
        assertNull(current.read(pose(130),142))
    }

    @Test fun noUsefulDepthAtAnActualSideFaceRequestsATurnAndVerifiesTheNewReading() {
        val a=Vec3f(.55f,1.45f,-1.48f)
        val vertices=floatArrayOf(a.x-.1f,a.y-.1f,a.z, a.x+.1f,a.y-.1f,a.z, a.x,a.y+.2f,a.z)
        val face=SpatialMeshChunkData("real_seat","chair",vertices,FloatArray(9),intArrayOf(0,1,2),
            Array(3){SemanticCategory.CHAIR},SemanticCategory.CHAIR)
        val frames=listOf(DepthFrame(pose(100),FloatArray(DepthFrame.COUNT)))
        val d=WalkDirector({ 0L }) { listOf(face) }
        val turn=checkNotNull(d.update(frames,pose(240),WalkSignal.COVERED))
        assertNull(turn.station)
        assertTrue(turn.target.distanceSquaredTo(a) < 1e-7f)
        val bearing=checkNotNull(turn.read(pose(260),270))
        assertEquals(CuePhase.AIM,bearing.phase)
        assertTrue(bearing.yawDeg > 0 && bearing.pitchDeg < 0)
        val looked=pose(540,eye,a-eye)
        val stale=DepthFrame(looked.copy(ms=130),FloatArray(DepthFrame.COUNT){(a-eye).length()})
        val hold=checkNotNull(d.update(frames+stale,looked,WalkSignal.ACTIVE))
        assertFalse(hold.confirmed)
        val fresh=stale.copy(pose=looked)
        val good=checkNotNull(d.update(frames+fresh,looked,WalkSignal.ACTIVE))
        assertTrue(good.confirmed)
    }

    @Test fun aScanResetNeverCarriesTheLastStationIntoAnotherRoom() {
        start()
        director.reset()
        assertNull(director.update(frames,pose(310),WalkSignal.ACTIVE))
        assertNull(director.update(emptyList(),pose(410),WalkSignal.COVERED))
    }
}
