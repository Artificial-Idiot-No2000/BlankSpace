package com.blankcanvas.spatial.core.palette

import com.blankcanvas.spatial.core.TourState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Scene thread only. A practice room can lock behind the welcome card.
 * Cancel just the timer when changing rooms or opening the palette directly.
 * The running atlas upload belongs to the coordinator and can serve a direct request. */
internal class PaletteWarmupTimer(
    private val scope: CoroutineScope,
    private val tour: StateFlow<TourState>,
) {
    private var pending: Job? = null

    fun cancel() {
        pending?.cancel()
        pending = null
    }

    fun schedule(constrained: Boolean, prepare: () -> Unit) {
        cancel()
        pending = scope.launch {
            if (constrained) {
                do {
                    tour.first { !it.opening }
                    delay(2400L)
                } while (tour.value.opening)
            } else delay(540L)
            pending = null
            prepare()
        }
    }
}
