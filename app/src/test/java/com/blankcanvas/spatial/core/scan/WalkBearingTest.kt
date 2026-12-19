package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.SemanticCategory
import com.blankcanvas.spatial.core.mesh.SpatialMeshChunkData
import com.blankcanvas.spatial.core.mesh.Vec3f
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

/** Measured triangles and depth patches in a synthetic room. */
class WalkBearingTest {
    private fun pose(ms: Long, yaw: Int = 0, pitch: Int = 0): DepthPose {
        val a = yaw*PI/180
        val b = pitch*PI/180
        val f = Vec3f((sin(a)*cos(b)).toFloat(),sin(b).toFloat(),(-cos(a)*cos(b)).toFloat())
        return DepthPose(ms,Vec3f(0f,1.6f,0f),f,f.cross(Vec3f.UP).normalized().cross(f))
    }

    private fun frame(p: DepthPose) = DepthFrame(p,FloatArray(DepthFrame.COUNT){1.6f})
    private val level = List(8) { frame(pose(160L*it,it*45)) }
    private val head = pose(1500)
    private val down = WalkProgress().update(level,head,WalkSignal.COVERED)

    private val floor = SpatialMeshChunkData("floor","room",
        floatArrayOf(-2f,0f,-2f, -2f,0f,2f, 2f,0f,2f, 2f,0f,-2f),
        FloatArray(12),intArrayOf(0,1,2,0,2,3),Array(4){SemanticCategory.FLOOR},SemanticCategory.FLOOR)

    private fun face(x: Float = 0f, y: Float = .95f, z: Float = -1.4f,
                     label: SemanticCategory = SemanticCategory.CHAIR) =
        SpatialMeshChunkData("measured","room",
            floatArrayOf(x-.12f,y-.1f,z, x+.12f,y-.1f,z, x,y+.2f,z),
            FloatArray(9),intArrayOf(0,1,2),Array(3){label},label)

    private fun sparse(p: DepthPose) = frame(p).also {
        // A measured 4x4 centre but insufficient support for the whole sector.
        for (y in 45..83) for (x in 49..111) if (y !in 62..65 || x !in 78..81)
            it.pixels[y*DepthFrame.W+x] = 0f
    }

    @Test fun measuredMissingViewsGiveRealAnglesEvenWithoutAConfirmedFloor() {
        val chair = face()
        val side = face(.69f,1.6f,-1.2f)
        val room = listOf(side,chair)
        val d = WalkDirector({0L}) {room}
        val low = checkNotNull(d.update(level,head,WalkSignal.COVERED,bearing=down))
        assertNull(low.station)
        assertTrue(low.target.distanceSquaredTo(Vec3f(0f,.95f,-1.4f)) < 1e-6f)
        val cue = checkNotNull(low.read(head,head.ms))
        assertEquals(CuePhase.AIM,cue.phase)
        assertEquals(-25,cue.pitchDeg)
        val frames = level.filterIndexed { i,_ -> i != 1 }
        val right = WalkProgress().update(frames,head,WalkSignal.COVERED)
        assertEquals(1,right.target)
        val other = WalkDirector({0L}) {room}
        val turn = checkNotNull(other.update(frames,head,WalkSignal.COVERED,bearing=right))
        assertNull(turn.station)
        assertTrue(turn.target.distanceSquaredTo(Vec3f(.69f,1.6f,-1.2f)) < 1e-6f)
        assertEquals(30,turn.read(head,head.ms)!!.yawDeg)
    }

    @Test fun aWeakButRealPatchRequiresMatchingSectorAndClearFloorToOfferAMove() {
        for (pitch in listOf(0,-25)) {
            val p = pose(1500,pitch=pitch)
            val frames = (if (pitch == 0) level.drop(1) else level) + sparse(pose(1300,pitch=pitch))
            val requested = WalkProgress().update(frames,p,WalkSignal.COVERED)
            assertEquals(if (pitch == 0) WalkStage.LEVEL else WalkStage.DOWN,requested.stage)
            assertEquals(0,requested.target)
            val d = WalkDirector({0L}) {listOf(floor)}
            val pin = checkNotNull(d.update(frames,p,WalkSignal.COVERED,bearing=requested))
            assertNotNull(pin.station)
            assertEquals(CuePhase.MOVE,pin.read(p,p.ms)!!.phase)
            assertFalse(pin.confirmed)
            val wrong = WalkDirector({0L}) {listOf(floor)}
            assertNull(wrong.update(frames,p,WalkSignal.COVERED,bearing=requested.copy(target=1)))
            val empty = WalkDirector({0L}) {null}
            assertNull(empty.update(frames,p,WalkSignal.COVERED,bearing=requested))
        }
    }

    @Test fun noMatchNoInventionAndNoRepeatedSearchWithinASecond() {
        var checks = 0
        val unsuitable = listOf(face(.69f,1.6f,-1.2f),face(label=SemanticCategory.WINDOW))
        val d = WalkDirector({0L}) { checks++;unsuitable }
        for (k in 0..9) {
            val p = pose(1500L+100*k)
            assertNull(d.update(level,p,WalkSignal.COVERED,bearing=down))
        }
        assertEquals(1,checks)
        assertNull(d.update(level,pose(2500),WalkSignal.COVERED,bearing=down.copy(target=4)))
        assertEquals(1,checks)
        assertNull(d.update(level,pose(2600),WalkSignal.COVERED,bearing=down))
        assertEquals(2,checks)
    }

    @Test fun pendingGeometryLostPoseAndTurningAwayDismissAnOptionalTarget() {
        var room: List<SpatialMeshChunkData>? = listOf(face())
        fun start(): WalkDirector {
            val d = WalkDirector({0L}) {room}
            assertNotNull(d.update(level,head,WalkSignal.COVERED,bearing=down))
            return d
        }
        for (signal in listOf(WalkSignal.WAITING,WalkSignal.NOT_RETAINED,WalkSignal.HOLD,WalkSignal.LOCATING)) {
            val d = start()
            assertNull(d.update(level,pose(1600),signal,bearing=down))
        }
        assertNull(start().update(level,null,WalkSignal.LOCATING,bearing=down))
        assertNull(start().update(level,pose(1600),WalkSignal.COVERED,bearing=down.copy(target=2)))
        assertNull(start().update(level,pose(1600,18,10),WalkSignal.COVERED,bearing=down))
        val changed = start()
        room = listOf(face(0f,1.28f,-.7f))
        assertNull(changed.update(level,pose(1600),WalkSignal.COVERED,bearing=down))
        room = listOf(face())
        val pending = start()
        room = null
        assertNull(pending.update(level,pose(1600),WalkSignal.COVERED,bearing=down))
    }

    @Test fun skipOrTimeoutRestoresTheCompassWithoutAFalseConfirmation() {
        val room = listOf(face())
        val d = WalkDirector({0L}) {room}
        for (t in 1500L..5900L step 400L) {
            val w = checkNotNull(d.update(level,pose(t),WalkSignal.COVERED,bearing=down))
            assertFalse(w.confirmed)
        }
        assertNull(d.update(level,pose(6100),WalkSignal.COVERED,bearing=down))
    }
}
