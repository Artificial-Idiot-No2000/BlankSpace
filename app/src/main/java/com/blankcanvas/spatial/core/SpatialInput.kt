package com.blankcanvas.spatial.core

import com.blankcanvas.spatial.core.mesh.Vec3f
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * A PICO desktop pointer can leave an attachment without an Exit when that attachment
 * moves or is removed. Physical hands still own a hovered panel until they leave it.
 * A direct tap can have a press, dragged moves and a release with no
 * hover lifecycle at all. Keep it separate from a genuine panel hover.
 * The coordinator applies its normal grace before relinquishing a press.
 */
internal class UiHoverState {
    private val surfaces = ConcurrentHashMap.newKeySet<String>()
    private val presses = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var lastContact = 0L

    fun update(id: String, inside: Boolean, now: Long) {
        if (inside) {
            lastContact = now
            surfaces.add(id)
        } else {
            // Exit, disposal and an explicit panel relocation all invalidate
            // the old hit area. Other panels keep their own claims.
            surfaces.remove(id)
            presses.remove(id)
        }
    }

    fun press(id: String, now: Long) {
        lastContact = now
        presses.add(id)
    }

    fun release(id: String, emulator: Boolean, stillPressed: Boolean) {
        if (stillPressed) presses.add(id) else presses.remove(id)
        if (emulator) surfaces.remove(id)
    }

    fun blocks(emulator: Boolean, now: Long): Boolean =
        (surfaces.isNotEmpty() || presses.isNotEmpty()) && (!emulator || now - lastContact in 0L..320L)

    fun clear() {
        surfaces.clear()
        presses.clear()
    }
}

/** Coordinates are local to the actual dock attachment, after any pose/pitch changes. */
internal object DockPlane {
    fun covers(eye: Vec3f, end: Vec3f, halfWidth: Float, halfHeight: Float): Boolean =
        fraction(eye, end, halfWidth, halfHeight) > 0f

    /** Parameter along the segment, preserved by the attachment's transform and scale. */
    fun fraction(eye: Vec3f, end: Vec3f, halfWidth: Float, halfHeight: Float): Float {
        val dz = end.z - eye.z
        if (abs(dz) < 1e-6f) return 0f
        val t = -eye.z / dz
        if (!(t > 0f && t <= 1f)) return 0f
        val x = eye.x + (end.x-eye.x)*t
        val y = eye.y + (end.y-eye.y)*t
        return if (abs(x) <= halfWidth && abs(y) <= halfHeight) t else 0f
    }
}

/**
 * An emulator may deliver a new DOWN on the last UI ray before moving to the new aim.
 * Compare directions, not depth. The UI panel and the wall behind it are metres apart.
 * Only a first sample that still coincides with the old cursor needs confirmation.
 */
internal class PanelContact(val viewPoint: Vec3f?, private val modelAim: Vec3f) {
    fun overlaps(eye: Vec3f, down: Vec3f, panel: Vec3f?, aim: Vec3f): Boolean =
        (panel != null && alignment(eye, panel, down) >= .99985f) ||
            (aim == modelAim && aim.lengthSquared() > .9f)

    companion object {
        private fun alignment(eye: Vec3f, from: Vec3f, to: Vec3f): Float {
            val a = from-eye
            val b = to-eye
            if (a.lengthSquared() < .0001f || b.lengthSquared() < .0001f) return -1f
            return a.normalized().dot(b.normalized())
        }

        // Retain taps, local motion and a change of depth at an object edge.
        // Discard a lone old-panel hit only on a distinct jump of over 5 degrees.
        fun confirm(eye: Vec3f, down: Vec3f, next: Vec3f?): Boolean =
            next == null || alignment(eye, down, next) >= .9961947f
    }
}

/** Keep the measured cursor at rest. Never freeze an old selection across tracking changes. */
internal class ObjectCursor {
    private var at: Vec3f? = null
    private var eye = Vec3f.ZERO
    private var gun = Vec3f.ZERO
    private var aim = Vec3f.ZERO

    fun remember(point: Vec3f, origin: Vec3f, controller: Vec3f, direction: Vec3f) {
        eye = origin
        gun = controller
        aim = direction
        at = point
    }

    fun point(origin: Vec3f, controller: Vec3f, direction: Vec3f): Vec3f? {
        val p = at ?: return null
        if (origin == eye && controller == gun && direction == aim) return p
        clear()
        return null
    }

    fun clear() { at = null }
}
