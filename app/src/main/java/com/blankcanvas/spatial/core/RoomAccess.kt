package com.blankcanvas.spatial.core

import com.blankcanvas.spatial.core.mesh.MeshSourceMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A permission check is never a request. Only the scan buttons start one. */
internal class RoomAccess {
    enum class State { ASK, GRANTED, RETRY, SETTINGS }
    private val access = MutableStateFlow(State.ASK)
    val state = access.asStateFlow()
    val granted get() = access.value == State.GRANTED

    // A welcome button can be pressed before the room source is ready.
    // The on-screen scan controls consume this exactly once. A permission
    // callback, a foreground resume or a quick tour never arms it on its own.
    private val guide = MutableStateFlow(false)
    val pendingGuide = guide.asStateFlow()
    fun requestGuide() { guide.value = granted }
    fun cancelGuide() { guide.value = false }
    fun takeGuide(canBegin: Boolean): Boolean =
        granted && canBegin && guide.compareAndSet(true, false)

    fun refresh(allowed: Boolean) {
        if (!allowed) cancelGuide()
        if (allowed) access.value = State.GRANTED
        else if (granted) access.value = State.ASK
    }

    fun result(allowed: Boolean, canAskAgain: Boolean) {
        if (!allowed) cancelGuide()
        access.value = when {
            allowed -> State.GRANTED
            canAskAgain -> State.RETRY
            else -> State.SETTINGS
        }
    }

    companion object {
        // A practice room can already be locked while the welcome panel is visible.
        // Never let a late permission response discard an edit or replace the atelier.
        fun canStartFromWelcome(open: Boolean, mode: MeshSourceMode, fresh: Boolean) =
            open && mode == MeshSourceMode.AUTO && fresh
    }
}
