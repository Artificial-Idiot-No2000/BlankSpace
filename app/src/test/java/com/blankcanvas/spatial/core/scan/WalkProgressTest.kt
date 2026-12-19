package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.Vec3f
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

/** Synthetic planes, no room data. Positive yaw is a right turn. */
class WalkProgressTest {
    private var tick = 0L
    private val tracker = WalkProgress()
    private fun pose(deg:Int, pitch:Int=0, shift:Float=0f): DepthPose {
        val a = Math.toRadians(deg.toDouble())
        val b = Math.toRadians(pitch.toDouble())
        val f = Vec3f((sin(a)*cos(b)).toFloat(), sin(b).toFloat(), (-cos(a)*cos(b)).toFloat())
        val r = f.cross(Vec3f.UP).normalized()
        tick += 160L
        return DepthPose(tick,Vec3f(0f,1.6f,0f)+r*shift,f,r.cross(f))
    }
    private fun frame(h:Int, low:Boolean=false, side:Float=0f, z:Float=1.2f) =
        DepthFrame(pose(h*45,if(low) -25 else 0,side),FloatArray(DepthFrame.COUNT){z})
    private fun levels() = List(8) { frame(it) }
    private fun all() = levels()+List(4){ frame(it*2,true) }
    private fun look(f:List<DepthFrame>, angle:Int=0, pitch:Int=0) =
        tracker.update(f,pose(angle,pitch),WalkSignal.COVERED)

    @Test fun eightAcceptedHeadingsAreOnlyTheFirstStage() {
        val flat = levels()
        val task = look(flat)
        assertEquals(8,task.levelCount)
        assertEquals(WalkStage.DOWN,task.stage)
        assertEquals(WalkTask.DOWN,task.task)
        assertEquals(0,task.target)
        assertFalse(task.complete)
        val clustered = flat+List(4) { frame(it,true) }
        assertEquals(2,look(clustered).downCount)
    }

    @Test fun repeatsTurnsAndPitchAtOneLocationDoNotSupplyParallax() {
        val current = all()+List(64) { frame(it%8) }
        val state = look(current)
        assertEquals(0,state.pairCount)
        assertEquals(WalkStage.PAIR,state.stage)
        assertEquals(WalkTask.PAIR,state.task)
        assertFalse(state.complete)
    }

    @Test fun pairRequiresRealLateralBaselineTimeAndLocalDepthAgreement() {
        val a = frame(0)
        val b = frame(0,side=.12f)
        val wrong = listOf(b.copy(pose=b.pose.copy(ms=a.pose.ms+100)),
            b.copy(pose=b.pose.copy(eye=a.pose.eye+Vec3f(0f,0f,-.12f))),
            b.copy(pixels=a.pixels), b.copy(referenceOnly=true), frame(0,side=.12f,z=2.1f),
            frame(0,side=.04f))
        for (other in wrong) assertEquals(0,look(listOf(a,other)).pairCount)
        assertEquals(1,look(listOf(a,b)).pairCount)
    }

    @Test fun genuineOverlappingViewsReachGoalButReplacementsMayReopenItAtCapacity() {
        val f = (all()+List(165){frame(0)}+List(3){frame(it*2,side=.12f)}).toMutableList()
        assertEquals(180,f.size)
        val done = look(f)
        assertTrue(done.complete)
        assertEquals(3,done.pairCount)
        assertEquals(WalkTask.DONE,done.task)
        f[f.lastIndex] = frame(0)
        val resumed = look(f)
        assertEquals(2,resumed.pairCount)
        assertEquals(WalkStage.PAIR,resumed.stage)
        assertFalse(resumed.complete)
        f[6] = frame(0)
        assertEquals(WalkStage.LEVEL,look(f).stage)
    }

    @Test fun rightIsPositiveLeftIsNegativeAndBackTurnsAreBrokenUp() {
        val flat = levels()
        val right = look(flat.filterIndexed { i,_ -> i!=1 })
        assertEquals(45,right.yawDeg)
        assertEquals(WalkTask.RIGHT,right.task)
        val left = look(flat.filterIndexed { i,_ -> i!=7 })
        assertEquals(-45,left.yawDeg)
        assertEquals(WalkTask.LEFT,left.task)
        val behind = flat.filterIndexed { i,_ -> i!=4 }
        val sign = look(behind,-1).yawDeg
        assertEquals(45,abs(sign))
        assertEquals(sign,look(behind,1).yawDeg)
        assertEquals(4,look(behind,5).target)
        assertEquals(WalkTask.LEVEL,look(behind,180,-24).task)
        assertEquals(WalkTask.HOLD,look(behind,180).task)
    }

    @Test fun invalidBlankReferenceAndFutureViewsCannotAdvanceTheCounter() {
        val f = listOf(frame(0,z=Float.NaN),frame(1,z=0f),frame(2).copy(referenceOnly=true),
            frame(3).also { it.pixels.fill(0f);it.pixels[64*160+80] = 1.2f })
        val p = pose(0)
        assertEquals(0,tracker.update(f+frame(4),p,WalkSignal.ACTIVE).seen)
        assertEquals(WalkTask.WAIT,tracker.update(f,null,WalkSignal.ACTIVE).task)
        assertEquals(WalkTask.WAIT,tracker.update(f,p,WalkSignal.LOCATING).task)
        assertEquals(WalkTask.WAIT,tracker.update(f,p,WalkSignal.HOLD).task)
        assertEquals(WalkTask.WAIT,tracker.update(f,p,WalkSignal.WAITING).task)
    }

    @Test fun aCoveredPoseWithASparseCentreGetsAnotherRayWithinTheSameSector() {
        val sparse = frame(0).also { f ->
            for (y in 40..88) for (x in 49..111) f.pixels[y*DepthFrame.W+x] = 0f
        }
        val frames = listOf(sparse)
        repeat(5) { assertEquals(WalkTask.HOLD,look(frames).task) }
        val alternate = look(frames)
        assertEquals(WalkTask.RIGHT,alternate.task)
        assertEquals(10,alternate.yawDeg)
        assertEquals(0,alternate.levelCount)
        assertEquals(0,alternate.target)
        assertEquals(WalkTask.HOLD,look(frames,10).task)
        val better = DepthFrame(pose(10),FloatArray(DepthFrame.COUNT){1.2f})
        val next = look(frames+better,10)
        assertEquals(1,next.levelCount)
        assertNotEquals(0,next.target)
    }

    @Test fun chooseActualNearestGapAndShortestTurnEvenAt170Degrees() {
        val flat = levels()
        val near = flat.filterIndexed { i,_ -> i != 1 && i != 7 }
        assertEquals(WalkTask.LEFT,look(near,-19).task)
        val behind = flat.drop(1)
        assertEquals(WalkTask.LEFT,look(behind,170).task)
        val other = WalkProgress().update(behind,pose(-170),WalkSignal.COVERED)
        assertEquals(WalkTask.RIGHT,other.task)
    }

    @Test fun farWallsCountForCoverageWithoutInventingAMoveOrPairTarget() {
        val f = all().map { it.copy(pixels=FloatArray(DepthFrame.COUNT){3.8f}) }
        val task = look(f)
        assertEquals(WalkStage.PAIR,task.stage)
        assertEquals(0,task.yawDeg)
        assertEquals(-1,task.target)
        assertEquals(0,task.pairCount)
    }
}
