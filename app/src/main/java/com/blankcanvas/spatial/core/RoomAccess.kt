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

    // AUTO is allowed to open a practice room on first launch. A rescan of a
    // real room must not silently replace its canvas if access was revoked.
    fun permitsChange(mode: MeshSourceMode, fromReal: Boolean) = granted ||
        (mode != MeshSourceMode.REAL_DEVICE && (mode != MeshSourceMode.AUTO || !fromReal))

    enum class Start { NEW, RESUME }
    private val failed = MutableStateFlow<Start?>(null)
    val failedStart = failed.asStateFlow()

    // Only a synchronous failure to start tracking is actionable here. An
    // empty room while tracking, a lock, and a capture in progress are distinct.
    fun tryStart(kind: Start, locked: Boolean, start: () -> Boolean): Boolean {
        val started = granted && start()
        failed.value = if (started || locked) null else kind
        return started
    }

    fun retryKind(locked: Boolean, busy: Boolean): Start? =
        if (granted && !locked && !busy) failed.value else null

    fun resetSource() {
        failed.value = null
        cancelGuide()
    }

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
