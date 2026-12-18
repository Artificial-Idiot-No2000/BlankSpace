package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.DockPlane
import com.blankcanvas.spatial.core.HandFrames
import com.blankcanvas.spatial.core.HandSession
import com.blankcanvas.spatial.core.gun.*
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.ui.stage.gunHand
import com.blankcanvas.spatial.ui.stage.wristPosition
import com.pico.spatial.tracking.DataProvider
import com.pico.spatial.tracking.hand.HandPose
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

/** Deterministic joint sequences, all distances in metres. No headset or gaze simulation. */
@OptIn(ExperimentalCoroutinesApi::class)
class HandDrawingTest {
    private val forward = Vec3f(0f,0f,-1f)

    @Test fun emptyPicoJointListIsLossOfOnlyThatHand() {
        val missing = HandPose(emptyList())
        assertNull(missing.gunHand())
        assertNull(missing.wristPosition())
    }

    private fun hand(
        down: Boolean = false, axis: Vec3f = forward, up: Vec3f = Vec3f.UP,
        origin: Vec3f = Vec3f(.23f,1.24f,-.32f), width: Float = .065f,
    ): GunHand {
        val side = up.cross(axis)
        fun p(a: Float, h: Float, s: Float = 0f) = origin + (axis*a + up*h + side*s)*width
        fun curl(h: Float) = Digit(p(0f,h),p(.51f,h,.15f),p(.06f,h,.48f))
        val height = if (down) .18f else .86f
        return GunHand(Digit(origin,p(.56f,0f),p(1.16f,0f)), curl(-.32f),curl(-.66f),curl(-1f),
            p(.25f,height,.13f), p(.02f,height-.21f,.14f))
    }

    private fun HandPainter.sample(
        hand: GunHand?, now: Long, mode: HandTool = HandTool.GUN, gap: Float? = null,
        air: Boolean = false, hybrid: Boolean = false,
    ) = track(hand, now, mode, air, hybrid) { _, _, limit ->
        assertEquals(mode.reach + NibContact.APPROACH, limit, .0001f)
        gap?.plus(mode.reach)
    }

    @Test fun tinyAndLargeHandsAimThroughTheIndexPadAtContactAndAtDistance() {
        val left = Vec3f(-1f,0f,0f)
        for (w in listOf(.043f,.09f)) {
            val h = hand(axis=left, up=forward, width=w)
            val g = HandPainter()
            assertNull(g.sample(h, 0L))
            val pose = g.sample(h, 85L)!!
            assertEquals(1f, left.dot(pose.direction), .00001f)
            assertEquals(0f, pose.finger.distanceSquaredTo(h.index.tip), .000001f)
            for (d in listOf(-.02f, 0f, .02f, .15f, 3f)) {
                val target = h.index.tip + left*d
                val distance = (target - pose.origin).dot(pose.direction)
                assertTrue(distance > .05f)
                assertEquals(0f, target.distanceSquaredTo(pose.origin + pose.direction*distance), .000001f)
            }
        }
    }

    @Test fun staleFramesSuddenJumpsAndUiDisarmOnlyTheAffectedHand() {
        val a = HandPainter()
        val b = HandPainter()
        val open = hand()
        val shut = hand(true)
        for (p in listOf(a,b)) {
            assertNull(p.sample(open, 0L))
            assertFalse(p.sample(open, 80L)!!.firing)
            assertFalse(p.sample(shut, 102L)!!.firing)
            repeat(10) { assertFalse(p.sample(shut, 102L)!!.firing) }
            assertTrue(p.sample(shut, 130L)!!.firing)
        }
        assertNull(a.sample(hand(true,origin=Vec3f(-.3f,1.2f,-.31f)), 150L))
        assertNull(a.sample(shut, 177L))
        assertTrue(b.sample(shut, 177L)!!.firing)
        b.clear()
        assertNull(b.sample(shut, 198L))
        assertNull(a.sample(open, 200L))
        assertNotNull(a.sample(open, 278L))
        assertNull(a.sample(shut, 396L))
        assertNull(a.sample(shut, 440L))
    }

    @Test fun pinchIsReservedForUiOrOffhandTransform() {
        val h = hand()
        val pinched = h.copy(thumb=h.index.tip + Vec3f(.008f,0f,0f),
            thumbJoint=h.index.tip + Vec3f(.018f,0f,.017f))
        val assist = AssistPinch()
        assertNull(assist.update(pinched,0L))
        assertNull(assist.update(pinched,28L))
        assertNotNull(assist.update(pinched,56L))
        assertNull(assist.update(null,60L))
        assertNull(assist.update(pinched,86L))
        assertNull(assist.update(h,100L))
        HandTool.entries.forEach { mode ->
            val p = HandPainter()
            p.sample(h,0L,mode)
            p.sample(h,80L,mode,.035f)
            assertNull(p.sample(pinched,120L,mode,.006f))
            assertNull(p.sample(pinched,160L,mode,.003f))
        }
    }

    @Test fun fingerAndPenRequireApproachAndLiftWithHysteresis() {
        for (mode in listOf(HandTool.FINGER, HandTool.PEN)) {
            val p = HandPainter()
            val h = hand(true) // A relaxed thumb is allowed for contact.
            assertNull(p.sample(h,0,mode))
            fun sample(time: Long, gap: Float?) = p.sample(h,time,mode,gap)!!
            assertFalse(sample(80,0f).firing)
            assertFalse(sample(120,-.002f).firing)
            assertFalse(sample(145,.04f).firing)
            assertFalse(sample(170,.009f).firing)
            val press = sample(191,.007f)
            assertTrue(press.firing)
            assertEquals(mode,press.tool)
            assertTrue(sample(210,.016f).firing)
            assertFalse(sample(232,.028f).firing)
            assertFalse(sample(250,null).firing)
            assertFalse(sample(285,.001f).firing)
            assertFalse(sample(301,.001f).firing)
            assertNull(p.sample(null,322,mode))
            assertNull(p.sample(h,351,mode,.003f))
            assertFalse(sample(435,.001f).firing)
        }
    }

    @Test fun mixedSwitchesBetweenTouchAndAimedFireWithoutPaintingFromAnOpenHand() {
        val p = HandPainter()
        val h = hand()
        val mode = HandTool.MIXED
        p.sample(h,0L,mode)
        assertFalse(p.sample(h,80L,mode,.042f)!!.firing)
        assertFalse(p.sample(h,100L,mode,.005f)!!.firing)
        val touch = p.sample(h,119L,mode,.003f)!!
        assertTrue(touch.firing)
        assertEquals(HandTool.FINGER,touch.tool)
        assertFalse(p.sample(h,141L,mode)!!.firing)
        assertFalse(p.sample(hand(true),163L,mode)!!.firing)
        val far = p.sample(hand(true),194L,mode)!!
        assertTrue(far.firing)
        assertEquals(HandTool.GUN,far.tool)
    }

    @Test fun inAirRequiresThumbAndChangingModesWhileHeldDisarms() {
        for (mode in listOf(HandTool.FINGER, HandTool.PEN)) {
            val p = HandPainter()
            val h = hand()
            p.sample(h,0L,mode,air=true)
            assertFalse(p.sample(h,80L,mode,air=true)!!.firing)
            assertFalse(p.sample(hand(true),102L,mode,air=true)!!.firing)
            val air = p.sample(hand(true),138L,mode,air=true)!!
            assertTrue(air.firing)
            assertEquals(mode.reach,air.tool.reach,.0001f)
            assertNull(p.sample(hand(true),159L,HandTool.GUN))
            assertNull(p.sample(hand(true),251L,HandTool.GUN))
        }
    }

    @Test fun closingThumbDuringContactDoesNotFireThroughTheEdgeOfTheBoard() {
        val p = HandPainter()
        val m = HandTool.MIXED
        p.sample(hand(),0,m)
        p.sample(hand(),80,m,.04f)
        p.sample(hand(),108,m,.004f)
        assertTrue(p.sample(hand(),132,m,.004f)!!.firing)
        assertTrue(p.sample(hand(true),156,m,.002f)!!.firing)
        assertFalse(p.sample(hand(true),189,m)!!.firing)
        assertFalse(p.sample(hand(true),219,m)!!.firing)
        assertFalse(p.sample(hand(),249,m)!!.firing)
        p.sample(hand(true),282,m)
        assertTrue(p.sample(hand(true),313,m)!!.firing)
    }

    @Test fun reconnectOrHandSwapCannotInheritControllerTrigger() {
        val gate = ControllerTriggerGate()
        assertFalse(gate.sample(false,true))
        assertFalse(gate.sample(false,false))
        assertTrue(gate.sample(false,true))
        assertFalse(gate.sample(true,true))
        assertFalse(gate.sample(true,false))
        assertTrue(gate.sample(true,true))
        assertFalse(gate.sample(null,null))
        assertFalse(gate.sample(true,true))
        assertFalse(gate.sample(true,false))
        assertTrue(gate.sample(true,true))
        assertFalse(gate.sample(true,null))
        assertFalse(gate.sample(true,true))
    }

    @Test fun tiltedPanelAllowsOnlyAnEarlierHit() {
        val from = Vec3f(.05f,.09f,.3f)
        val to = Vec3f(-.08f,-.27f,-.9f)
        assertEquals(.25f,DockPlane.fraction(from,to,.25f,.025f), .0001f)
        assertFalse(DockPlane.covers(from,from+(to-from)*.2f,.25f,.025f))
        assertTrue(DockPlane.covers(from,from+(to-from)*.35f,.25f,.025f))
        assertFalse(DockPlane.covers(from,to.copy(y=.01f),.25f,.025f))
    }

    private class Source : DataProvider<Any> {
        override val state = DataProvider.State.STARTED
        override val supportState = DataProvider.SupportState.SUPPORTED
        override val latestData = Any()
        override val dataFlow = MutableSharedFlow<Any>()
        var listener: DataProvider.DataListener<Any>? = null
        override fun start() = DataProvider.StartResult.SUCCESS
        override fun stop() = Unit
        override fun addListener(listener: DataProvider.DataListener<Any>) { this.listener = listener }
        override fun removeListener(listener: DataProvider.DataListener<Any>) { this.listener = null }
    }

    @Test fun staleProviderCacheAndLateCallbacksCannotArmTheNextSession() = runTest {
        val source = Source()
        val frames = HandFrames<Any> { currentTime }
        val service = HandSession()
        val tracking = launch { service.track(source, frames) }
        runCurrent()
        assertNull(frames.fresh())
        advanceTimeBy(4100)
        assertEquals(HandSession.Status.RETRY, service.status.value)
        val callback = source.listener!!
        val old = Any()
        callback.onProvideData(old)
        assertSame(old,frames.fresh()!!.value)
        advanceTimeBy(110)
        callback.onProvideData(old)
        assertNull(frames.fresh())
        advanceTimeBy(350)
        assertTrue(service.ready)
        tracking.cancelAndJoin()
        assertNull(source.listener)
        assertNull(frames.fresh())
        val next = launch { service.track(source, frames) }
        runCurrent()
        callback.onProvideData(Any())
        assertNull(frames.fresh())
        val fresh = Any()
        source.listener!!.onProvideData(fresh)
        assertSame(fresh, frames.fresh()!!.value)
        next.cancelAndJoin()
    }
}
