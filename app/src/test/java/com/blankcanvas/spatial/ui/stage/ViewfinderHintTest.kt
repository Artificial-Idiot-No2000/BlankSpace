package com.blankcanvas.spatial.ui.stage

import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.scan.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class ViewfinderHintTest {
    private fun pose(time: Long, yaw: Int = 0, tilt: Int = 0): DepthPose {
        val a = Math.toRadians(yaw.toDouble())
        val t = Math.toRadians(tilt.toDouble())
        val n = Vec3f((sin(a)*cos(t)).toFloat(), sin(t).toFloat(),(-cos(a)*cos(t)).toFloat())
        return DepthPose(time,Vec3f(0f,1.5f,0f),n,n.cross(Vec3f.UP).normalized().cross(n))
    }

    private fun frame(yaw: Int, tilt: Int) =
        DepthFrame(pose(100L,yaw,tilt),FloatArray(DepthFrame.COUNT){1.2f})

    private fun scan(list: List<DepthFrame>, yaw: Int = 0) =
        WalkCoach().update(list,pose(900L,yaw),WalkSignal.ACTIVE,2)

    private val base = DepthHint(enabled=true,count=10,translated=2,mode=DetailMode.WALK)
    private fun DepthHint.label(live: WalkStep = WalkStep.NONE, fresh: Boolean = true) =
        viewfinderHint(true,live,fresh)!!

    @Test fun tiltIsRecordedForEachHeadingOnlyFromRetainedRealDepth() {
        val a = frame(0,0)
        val b = frame(90,-32)
        val g = scan(listOf(a,b,frame(0,-32).copy(referenceOnly=true),frame(180,-15)))
        assertEquals(1,g.levelSeen)
        assertEquals(4,g.downSeen)
        assertEquals(0,scan(listOf(b)).levelSeen)
        assertEquals(0,scan(listOf(a)).downSeen)
        assertFalse(g.toString().contains("Vec3f"))
    }

    @Test fun hintsAdaptToWhatWasActuallyRecordedEvenAtCapacity() {
        val a = frame(0,0)
        val b = frame(0,-32)
        val h = base.copy(count=DepthBursts.WALK_LIMIT,walkGuide=scan(listOf(a)))
        assertTrue(h.label().action.contains("斜下"))
        assertTrue(h.label().detail.contains("可重建"))
        assertTrue(h.copy(walkGuide=scan(listOf(b))).label().action.contains("平视"))
        assertTrue(h.copy(walkGuide=scan(listOf(a,b))).label().action.contains("暗格"))
        assertTrue(h.copy(walkGuide=scan(listOf(a,b),90)).label().action.contains("停一秒"))
        val circle = (0..7).flatMap { listOf(frame(it*45,0),frame(it*45,-32)) }
        assertTrue(h.copy(walkGuide=scan(circle)).label().action.contains("侧面"))
    }

    @Test fun staleTargetsAndWarningsCannotTellSomeoneToTurnTowardAnOldPin() {
        val h = base.copy(walkGuide=WalkGuide(500L,0,1,WalkStep.RIGHT,Vec3f(0f,0f,-1f)))
        assertTrue(h.label(WalkStep.RIGHT).action.contains("右"))
        assertFalse(h.label(WalkStep.RIGHT,false).action.contains("右"))
        assertFalse(h.label(WalkStep.LEFT).action.contains("右"))
        assertFalse(h.copy(walkSignal=WalkSignal.HOLD).label(WalkStep.RIGHT).action.contains("右"))
        assertTrue(h.copy(walkSignal=WalkSignal.LOCATING).label().detail.contains("重建"))
        assertNull(h.copy(unavailable=true).viewfinderHint(true,WalkStep.RIGHT,true))
    }

    @Test fun dialKeepsTheCurrentHeadingAtTheTopAndNeverClaimsCoverageForAStalePose() {
        for (h in 0..7) for (i in 0..7) {
            val state = base.copy(walkGuide=WalkGuide(512,h,1 shl i))
            assertEquals(1 shl ((i-h+8)%8),state.label().directions)
            assertEquals(0,state.label(fresh=false).directions)
            assertEquals(0,state.copy(walkSignal=WalkSignal.LOCATING).label().directions)
        }
        assertEquals(0,base.copy(walkGuide=WalkGuide(512,-1,255)).label().directions)
    }

    @Test fun bannerAndReticleOnlyExplainVisibleSectors() {
        for (count in listOf(8, DepthBursts.WALK_LIMIT)) {
            val h = base.copy(count=count, walkHeading=0, walkSeen=3, walkGuide=WalkGuide(512,0,3))
            assertEquals(3, h.walkDirections(true))
            assertEquals(h.label().directions, h.walkDirections(true))
            assertEquals(0, h.walkDirections(false))
            assertFalse(h.label(fresh=false).action.contains("暗格"))
            for (signal in listOf(WalkSignal.WAITING, WalkSignal.LOCATING)) {
                val paused = h.copy(walkSignal=signal)
                assertEquals(0, paused.walkDirections(true))
                assertEquals(0, paused.label().directions)
            }
            assertEquals(0, h.copy(walkGuide=null).walkDirections(true))
            assertEquals(0, h.copy(unavailable=true).walkDirections(true))
        }
    }

    @Test fun theFirstStepIsConcreteAndTheFinishRequiresBothInputs() {
        for (mode in DetailMode.entries.filter { it != DetailMode.WALK })
            assertNull(base.copy(mode=mode).viewfinderHint(true,WalkStep.NONE,true))
        assertNull(base.copy(enabled=false).viewfinderHint(true,WalkStep.NONE,true))
        val start = base.copy(count=0,translated=0).label()
        assertTrue(start.action.contains("桌沿"))
        assertFalse(start.mayFinish)
        assertFalse(base.copy(translated=1).label().mayFinish)
        val pending = base.viewfinderHint(false,WalkStep.NONE,true)!!
        assertFalse(pending.mayFinish)
        assertTrue(pending.action.contains("墙脚"))
        assertTrue(base.label().mayFinish)
    }
}
