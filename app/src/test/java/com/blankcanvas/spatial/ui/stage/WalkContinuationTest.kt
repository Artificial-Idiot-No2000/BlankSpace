package com.blankcanvas.spatial.ui.stage

import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.scan.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

/** Synthetic poses, axial depth and a deliberately full, evenly spaced walk. */
class WalkContinuationTest {
    private var time = 0L

    private fun pose(h: Int = 0, pitch: Int = 0, eye: Vec3f = Vec3f(0f,1.6f,0f)): DepthPose {
        val a = h*PI/4
        val b = pitch*PI/180
        val f = Vec3f((sin(a)*cos(b)).toFloat(),sin(b).toFloat(),(-cos(a)*cos(b)).toFloat())
        time += 160L
        return DepthPose(time,eye,f,f.cross(Vec3f.UP).normalized().cross(f))
    }

    private fun frame(p: DepthPose): DepthFrame {
        val samples = FloatArray(DepthFrame.COUNT){1.6f}
        samples[0] += p.ms*.000001f
        return DepthFrame(p,samples)
    }

    private fun levels() = List(8) { frame(pose(it)) }
    private fun state(c: WalkCoverage, signal: WalkSignal = WalkSignal.COVERED, n: Int = 8) =
        DepthHint(enabled=true,count=n,translated=2,mode=DetailMode.WALK,walkSignal=signal,coverage=c)
    private fun DepthHint.centre(fresh: Boolean = true, cue: ScanCue? = null) =
        checkNotNull(viewfinderHint(true,WalkStep.NONE,fresh,cue))
    private fun DepthHint.banner() = checkNotNull(walkPlan(true,true,null))

    @Test fun bannerStillGivesTheAngleIfTheCentrePanelDidNotMount() {
        for (side in listOf(-1,1)) {
            val coverage = WalkCoverage(seen=1,level=1,heading=0,target=if (side>0) 1 else 7,
                yawDeg=side*35,stage=WalkStage.LEVEL,task=if (side>0) WalkTask.RIGHT else WalkTask.LEFT)
            val hint = state(coverage)
            val heading = if (side > 0) "右" else "左"
            val top = checkNotNull(hint.banner().instruction)
            assertTrue(top.contains("向$heading") && top.contains("35°"))
            assertTrue(hint.centre().action.contains("向$heading") && hint.centre().action.contains("35°"))
            assertFalse(hint.centre(fresh=false).action.contains("35°"))
        }
    }

    @Test fun centreArrowAndTopUseRemainingTiltRatherThanAFixedLowering() {
        val flat = levels()
        for ((pitch,step) in listOf(35 to -30,0 to -25,-13 to -12)) {
            val c = WalkProgress().update(flat,pose(pitch=pitch),WalkSignal.COVERED)
            val s = state(c)
            assertEquals(WalkTask.DOWN,c.task)
            assertEquals(step,c.pitchDeg)
            assertEquals(1,s.centre().dy)
            assertEquals(0,s.centre().target)
            assertTrue(s.centre().action.contains("低头 ${-step}°"))
            assertTrue(s.banner().instruction!!.contains(s.centre().action))
        }
        for (pitch in listOf(22,-21)) {
            val c = WalkProgress().update(flat.drop(1),pose(pitch=pitch),WalkSignal.COVERED)
            val s = state(c)
            assertEquals(WalkTask.LEVEL,c.task)
            assertEquals(-pitch,c.pitchDeg)
            assertEquals(pitch.compareTo(0),s.centre().dy)
            assertTrue(s.centre().action.contains(if (pitch > 0) "低头" else "抬头"))
        }
    }

    @Test fun steepLookRecoversHorizonWithoutInventingABearing() {
        val flat = levels()
        val progress = WalkProgress()
        for (pitch in listOf(70,-70)) {
            val p = pose(pitch=pitch)
            val s = state(progress.update(flat,p,WalkSignal.ACTIVE),WalkSignal.ACTIVE)
            val mark = s.centre()
            assertTrue(mark.action.contains(if (pitch > 0) "低头" else "抬头"))
            assertEquals(pitch.compareTo(0),mark.dy)
            assertEquals(-1,mark.target)
            assertEquals(0,mark.directions)
            assertEquals(0,mark.dx)
            assertEquals(0,s.centre(false).dy)
            for (signal in listOf(WalkSignal.LOCATING,WalkSignal.WAITING,WalkSignal.HOLD)) {
                assertEquals(0,s.copy(walkSignal=signal).centre().dy)
                assertEquals(0,progress.update(flat,p,signal).pitchDeg)
            }
        }
        val rolled = pose().let { it.copy(up=it.right) }
        val level = state(progress.update(flat,rolled,WalkSignal.COVERED)).centre()
        assertEquals(0,level.dy)
        assertEquals(-1,level.target)
        assertFalse(level.action.contains("抬头"))
        assertEquals(0,progress.update(flat,null,WalkSignal.LOCATING).pitchDeg)
    }

    @Test fun menuExplainsTheNextPhaseWithoutPointingAtHiddenTargets() {
        val flat = levels()
        val down = flat + List(4){frame(pose(it*2,-25))}
        for ((frames,step) in listOf(flat.drop(1) to "平视", flat to "斜下", down to "换角度")) {
            val c = WalkProgress().update(frames,pose(),WalkSignal.COVERED)
            for (n in listOf(8,40,180)) {
                val s = state(c,n=n)
                val menu = s.roomToolPrompt(true)
                assertTrue(menu,menu.contains(step))
                assertTrue(menu,menu.contains("本机") && menu.contains("电脑重建"))
                assertTrue(menu,menu.length*14 <= 324)
                assertFalse(menu.contains("金环"))
                assertFalse(menu.contains("°") || menu.contains("青圈"))
                assertTrue(s.copy(walkSignal=WalkSignal.LOCATING).roomToolPrompt(true).contains("定位"))
                assertFalse(s.copy(unavailable=true).roomToolPrompt(true).contains(step))
                assertFalse(s.roomToolPrompt(false).contains("重建"))
                assertTrue(s.roomToolPrompt(false).contains("网格"))
            }
        }
    }

    @Test fun validButRedundantDepthAtCapacityKeepsTheNextAngleAndNoPin() {
        val scan = DepthBursts(mode=DetailMode.WALK)
        for (i in 0 until DepthBursts.WALK_LIMIT) {
            val row = i/8
            val p = pose(i%8,eye=Vec3f((row%5-2)*.075f,1.6f,(row/5-2)*.075f))
            assertTrue(scan.push(frame(p),p,10))
        }
        val kept = scan.snapshot()
        val progress = WalkProgress()
        repeat(12) {
            // 55.5 mm is outside the 54 mm near check but adds less separation
            // than the closest pair (75 mm). No observation may be evicted.
            val p = pose(eye=Vec3f(0f,1.6555f,0f))
            assertFalse(scan.covered(p))
            val before = scan.capacityRejected
            assertFalse(scan.push(frame(p),p,10))
            val signal = scan.walkRejection(before)
            assertEquals(WalkSignal.NOT_RETAINED,signal)
            val c = progress.update(scan.snapshot(),p,signal)
            val s = state(c,signal,scan.count)
            assertEquals(WalkTask.DOWN,c.task)
            assertEquals(1,s.centre().dy)
            assertEquals(0,s.centre().target)
            assertNull(s.centre(cue=ScanCue(CuePhase.MOVE,hasStation=true)).cue)
            assertTrue(s.banner().instruction!!.contains("低头"))
            assertFalse(s.recommended(true))
            assertEquals(0,c.downCount)
        }
        assertEquals(0,scan.replaced)
        assertEquals(kept,scan.snapshot())
        val before = scan.capacityRejected
        val p = pose(0,-25)
        for ((f,latency) in listOf(kept.last().copy(pose=p) to 10L,
            DepthFrame(p,FloatArray(DepthFrame.COUNT)) to 10L, frame(p) to 90L)) {
            assertFalse(scan.push(f,p,latency))
            assertEquals(WalkSignal.WAITING,scan.walkRejection(before))
        }
        val next = pose(0,-25)
        assertTrue(scan.push(frame(next),next,10))
        assertEquals(1,scan.replaced)
        assertEquals(1,progress.update(scan.snapshot(),next,WalkSignal.ACTIVE).downCount)
    }
}
