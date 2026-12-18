package com.blankcanvas.spatial.core.audio

import com.blankcanvas.spatial.core.mesh.Vec3f
import kotlin.math.sqrt

/** A drag is a series of overlapping brush textures, paced by actual hand travel. */
internal class StrokeAudio {
    private var last: Vec3f? = null
    private var time = 0L
    var gain = .76f
        private set
    var rate = 1f
        private set

    fun reset() { last = null }
    fun sample(point: Vec3f, now: Long): Boolean {
        val from = last
        val ms = now - time
        val start = from == null || ms !in 0..380
        val distance = if (start) 0f else sqrt(point.distanceSquaredTo(checkNotNull(from)))
        if (!distance.isFinite() || !point.lengthSquared().isFinite()) return false
        if (!start && (ms < 105L || (distance < .003f && ms < 230L))) return false
        val speed = if (start) .42f else (distance * 740f / ms).coerceIn(0f,1f)
        gain = .49f + speed * .49f
        rate = .925f + speed * .15f
        last = point
        time = now
        return true
    }

    companion object {
        fun pan(offset: Vec3f, forward: Vec3f): Float {
            val planar = sqrt(forward.x * forward.x + forward.z * forward.z)
            val d = planar * offset.length()
            return if (!d.isFinite() || d < .0001f) 0f
                else ((offset.z * forward.x - offset.x * forward.z) / d).coerceIn(-1f,1f)
        }
    }
}
