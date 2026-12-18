package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.HandSession
import com.blankcanvas.spatial.core.HandSession.Status
import com.pico.spatial.tracking.DataProvider
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HandSessionTest {
    private class Provider : DataProvider<Any> {
        override var state = DataProvider.State.PENDING
        override var supportState = DataProvider.SupportState.SUPPORTED
        override val latestData = Any()
        override val dataFlow = MutableSharedFlow<Any>()
        var failed = false
        var stops = 0
        override fun start(): DataProvider.StartResult {
            if (failed) error("Tracking service unavailable")
            return if (state == DataProvider.State.STARTED) DataProvider.StartResult.SUCCESS
                else DataProvider.StartResult.PENDING
        }
        override fun stop() { stops++ }
        override fun addListener(listener: DataProvider.DataListener<Any>) = Unit
        override fun removeListener(listener: DataProvider.DataListener<Any>) = Unit
    }

    @Test fun permissionAloneDoesNotMeanReadyAndPendingCanRecover() = runTest {
        val provider = Provider()
        val hands = HandSession()
        val tracking = launch { hands.track(provider) }
        runCurrent()
        assertEquals(Status.STARTING, hands.status.value)
        assertFalse(hands.ready)
        advanceTimeBy(4100)
        assertEquals(Status.RETRY, hands.status.value)
        provider.state = DataProvider.State.STARTED
        advanceTimeBy(550)
        assertTrue(hands.ready)
        provider.state = DataProvider.State.STOPPED
        advanceTimeBy(1600)
        assertEquals(Status.RETRY, hands.status.value)
        tracking.cancelAndJoin()
        assertEquals(1, provider.stops)
        assertEquals(Status.IDLE, hands.status.value)
    }

    @Test fun startErrorOffersOneRetryAndAnUnsupportedDeviceDoesNotLoop() = runTest {
        val provider = Provider().apply { failed = true }
        val hands = HandSession()
        val first = launch { hands.track(provider) }
        runCurrent()
        assertEquals(Status.RETRY, hands.status.value)
        hands.retry()
        hands.retry()
        assertEquals(1, hands.restart.value)
        first.cancelAndJoin()
        assertEquals(0, provider.stops)
        provider.failed = false
        provider.state = DataProvider.State.STARTED
        val second = launch { hands.track(provider) }
        runCurrent()
        assertTrue(hands.ready)
        second.cancelAndJoin()
        assertEquals(1, provider.stops)
        provider.supportState = DataProvider.SupportState.DEVICE_NOT_SUPPORTED
        val third = launch { hands.track(provider) }
        runCurrent()
        assertEquals(Status.UNSUPPORTED, hands.status.value)
        hands.retry()
        assertEquals(1, hands.restart.value)
        third.cancelAndJoin()
    }
}
