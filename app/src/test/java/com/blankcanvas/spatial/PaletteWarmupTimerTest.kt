package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.TourState
import com.blankcanvas.spatial.core.palette.PaletteWarmupTimer
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PaletteWarmupTimerTest {
    @Test fun constrainedRoomWaitsForWelcomeToCloseBeforeCountingDown() = runTest {
        val tour = MutableStateFlow(TourState(opening = true))
        val timer = PaletteWarmupTimer(this, tour)
        var starts = 0
        timer.schedule(true) { starts++ }
        advanceTimeBy(60_000L)
        runCurrent()
        assertEquals(0, starts)
        tour.value = TourState()
        advanceTimeBy(2399L)
        runCurrent()
        assertEquals(0, starts)
        advanceTimeBy(1L)
        runCurrent()
        assertEquals(1, starts)
    }

    @Test fun ordinaryDeviceKeepsItsOriginalDelayEvenDuringWelcome() = runTest {
        val timer = PaletteWarmupTimer(this, MutableStateFlow(TourState(opening = true)))
        var starts = 0
        timer.schedule(false) { starts++ }
        advanceTimeBy(539L)
        runCurrent()
        assertEquals(0, starts)
        advanceTimeBy(1L)
        runCurrent()
        assertEquals(1, starts)
    }

    @Test fun switchingRoomsOrRequestingThePaletteCancelsOnlyThePendingStart() = runTest {
        val tour = MutableStateFlow(TourState(opening = true))
        val timer = PaletteWarmupTimer(this, tour)
        val starts = mutableListOf<String>()
        timer.schedule(true) { starts.add("welcome") }
        runCurrent()
        timer.cancel()
        tour.value = TourState()
        timer.schedule(true) { starts.add("old room") }
        advanceTimeBy(1000L)
        timer.schedule(true) { starts.add("new room") }
        advanceUntilIdle()
        assertEquals(listOf("new room"), starts)
        timer.schedule(true) { starts.add("late prewarm") }
        advanceTimeBy(2399L)
        timer.cancel()
        starts.add("direct")
        advanceUntilIdle()
        assertEquals(listOf("new room", "direct"), starts)
    }

    @Test fun reopenedWelcomeStillBlocksTheTimerAtItsDeadline() = runTest {
        val tour = MutableStateFlow(TourState())
        val timer = PaletteWarmupTimer(this, tour)
        var starts = 0
        timer.schedule(true) { starts++ }
        advanceTimeBy(1000L)
        tour.value = TourState(opening = true)
        advanceTimeBy(10_000L)
        runCurrent()
        assertEquals(0, starts)
        tour.value = TourState()
        advanceUntilIdle()
        assertEquals(1, starts)
    }
}
