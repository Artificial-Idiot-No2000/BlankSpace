package com.blankcanvas.spatial.core.battle

import com.blankcanvas.spatial.core.mesh.SemanticCategory
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.paint.PaintOwner
import com.blankcanvas.spatial.core.paint.SurfacePaintBuffer

/**
 * A short, shared memory of visible territory changes. Spirits never inspect the creative canvas or
 * track a controller. One spirit can challenge a location while the other keeps exploring the room.
 * All times are in unpaused match seconds.
 */
internal class TerritoryTactics {
    internal data class Spot(val point: Vec3f, val normal: Vec3f, val category: SemanticCategory, val seen: Float)

    private val recent = ArrayDeque<Spot>(12)
    private var reserved: Spot? = null
    private var lastClaim = -100f

    fun reset() {
        recent.clear()
        reserved = null
        lastClaim = -100f
    }

    fun observe(point: Vec3f, normal: Vec3f, category: SemanticCategory, now: Float) {
        val last = recent.lastOrNull()
        if (last != null && now - last.seen < .32f) return
        if (recent.any { (it.point - point).length() < .22f && now - it.seen < 4f }) return
        if (recent.size >= 12) recent.removeFirst()
        recent.addLast(Spot(point, normal, category, now))
    }

    /** Pick an older patch so the player gets time to see their own colour and intercept us. */
    fun plan(now: Float, difficulty: BattleDifficulty, behind: Boolean, secondsLeft: Int,
             paint: SurfacePaintBuffer): Vec3f? {
        if (difficulty == BattleDifficulty.EASY) return null
        val hard = difficulty == BattleDifficulty.INSANE
        val interval = when {
            hard && (behind || secondsLeft <= 10) -> 2.5f
            hard -> 3.5f
            behind || secondsLeft <= 10 -> 4.5f
            else -> 6f
        }
        if (now - lastClaim < interval) return null
        while (recent.isNotEmpty()) {
            val candidate = recent.first()
            val age = now - candidate.seen
            if (age < if (hard) .9f else 1.65f) return null
            recent.removeFirst()
            if (age > 7f || paint.ownerAt(candidate.point) != PaintOwner.PLAYER) continue
            reserved = candidate
            lastClaim = now
            return candidate.point
        }
        return null
    }

    fun land(point: Vec3f, now: Float, paint: SurfacePaintBuffer): Spot? {
        val plan = reserved ?: return null
        if (plan.point != point) return null
        reserved = null
        return plan.takeIf { now - lastClaim in 0f..3f && paint.ownerAt(point) == PaintOwner.PLAYER }
    }
}
