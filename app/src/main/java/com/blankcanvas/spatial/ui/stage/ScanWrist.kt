package com.blankcanvas.spatial.ui.stage

import com.blankcanvas.spatial.core.gun.GunHand
import com.blankcanvas.spatial.core.gun.WristShortcuts
import com.blankcanvas.spatial.core.mesh.Vec3f

/** The room shortcut is a target for a separate, explicit UI click. Raising the
 * free hand alone never opens a window, pauses the scan, or presents a palette. */
internal class ScanWrist {
    private val gesture = WristShortcuts()
    @Volatile private var shownAt = -1L

    fun clear() {
        gesture.clear()
        shownAt = -1L
    }

    fun update(hand: GunHand?, wrist: Vec3f?, left: Boolean, eye: Vec3f, time: Long,
               canStart: Boolean): Vec3f? {
        // Deliberately ignore the palm-up tray event in scan mode.
        gesture.update(hand, wrist, left, eye, time, canStart, paletteOpen = false)
        val menu = gesture.menu?.takeIf { it.y > eye.y - .39f }
        shownAt = if (menu != null) time else -1L
        return menu
    }

    /** A late click cannot outlive a lost hand. Same time base as HandFrames. */
    fun acceptsTap(now: Long): Boolean {
        val stamp = shownAt
        return stamp >= 0L && now - stamp in 0L..105L
    }
}
