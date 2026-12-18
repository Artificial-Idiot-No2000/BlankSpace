package com.blankcanvas.spatial.core.battle

import com.blankcanvas.spatial.core.mesh.Vec3f
import kotlin.math.*

internal data class Target(
    val center: Vec3f,
    val normal: Vec3f,
    val radius: Float,
    val reward: PaintBonus? = null
) {
    fun impact(origin:Vec3f,dir:Vec3f):Vec3f {
        val denom=normal.dot(dir)
        if(denom>=-.0001f) return center+Vec3f.UP*(radius*2f)
        val t=(center-origin).dot(normal)/denom
        return if(t in 0f..9f) origin+dir*t else center+Vec3f.UP*(radius*2f)
    }

    /** Intersect the same rings and plane that are drawn. Reject rays from behind the panel. */
    fun ring(origin: Vec3f, dir: Vec3f): Int {
        val denom = normal.dot(dir)
        if (denom >= -.0001f) return 0
        val t = (center-origin).dot(normal)/denom
        if (t<0f || t>9f) return 0
        val d = (origin+dir*t).distanceSquaredTo(center)/(radius*radius)
        return when {
            d<=.32f*.32f -> 3
            d<=.66f*.66f -> 2
            d<=1f -> 1
            else -> 0
        }
    }
}

/** Position advances from the round clock. Local occlusion only changes depth, not angular size. */
internal class TargetCourse {
    private var origin = Vec3f.ZERO
    private var forward = Vec3f(0f,0f,-1f)
    private var right = Vec3f(1f,0f,0f)
    private var index = 0
    private var next = 0f
    private var last = -1f
    private var lastClock = 0f
    private var phase = 0f
    private var scale = 1f
    private var taken = -1
    private var depthId = -1
    private var shown=0f
    var target: Target? = null
        private set
    private var heldMask = 0
    val held get() = heldMask != 0

    fun start(eye: Vec3f, look: Vec3f) {
        clear()
        origin = eye
        val dir = Vec3f(look.x,0f,look.z)
        forward = if (dir.lengthSquared()<.001f) Vec3f(0f,0f,-1f) else dir.normalized()
        right = forward.cross(Vec3f.UP)
    }

    fun clear() {
        heldMask = 0
        last = -1f
        taken = -1
        depthId = -1
        index = 0
        next = 0f
        lastClock = 0f
        phase = 0f
        target = null
    }

    fun release() { heldMask = 0 }
    fun lift(other: Boolean) { heldMask = heldMask and (if (other) 1 else 2) }

    fun frame(elapsed: Float, cfg: BattleUiState, obstacle: (Vec3f,Vec3f) -> Float?) {
        if (cfg.phase!=BattlePhase.ACTIVE || cfg.waiting || cfg.paused) { target=null;return }
        val slow = cfg.score.bonus==PaintBonus.DRIFT
        val dt = (elapsed-lastClock).coerceAtLeast(0f)
        lastClock=elapsed
        phase += dt*if(slow) .32f else 1f
        val precision = cfg.precision
        val cycle = ((elapsed-5f)/14f).toInt().coerceAtLeast(0)
        val id: Int
        if (precision) {
            if (elapsed<next) { target=null;return }
            id = index
        } else {
            if (elapsed<5f || (elapsed-5f)%14f>7f || cycle==taken) { target=null;return }
            id = cycle+1
        }

        // Keep the first target still for a new player to find the pointer.
        val speed = when(cfg.difficulty) {
            BattleDifficulty.EASY -> .65f
            BattleDifficulty.STANDARD -> 1.12f
            BattleDifficulty.INSANE -> 1.93f
        }
        val x = if(id==0) 0f else sin(id*2.40f)*.52f
        val y = if(id==0) .015f else sin(id*4.79f)*.224f+.025f
        val driftX = if(id==0) 0f else .105f*sin(phase*speed+id)
        val driftY = if(id==0) 0f else .065f*cos(phase*speed*1.37f+id)
        val anchor = forward*1.45f+right*x+Vec3f.UP*y
        if (depthId!=id) {
            depthId=id
            shown=elapsed
            scale=1f
            // Sample the central ray and the rim to keep the disc in front of scanned furniture.
            fun limit(ray: Vec3f) {
                val obstruction = obstacle(origin,ray.normalized()) ?: return
                if (obstruction>.18f) scale=min(scale,((obstruction-.075f)/ray.length()).coerceIn(.26f,1f))
            }
            limit(anchor)
            limit(anchor+right*.17f);limit(anchor-right*.17f)
            limit(anchor+Vec3f.UP*.17f);limit(anchor-Vec3f.UP*.17f)
        }
        val center = origin+(anchor+right*driftX+Vec3f.UP*driftY)*scale
        val radius = if (!precision) .103f else when(cfg.difficulty) {
            BattleDifficulty.EASY -> .176f
            BattleDifficulty.STANDARD -> .139f
            BattleDifficulty.INSANE -> .111f
        }*if(cfg.score.bonus==PaintBonus.WIDE) 1.35f else 1f
        val bonus = when {
            !precision -> PaintBonus.entries[cycle%3]
            index%5==4 -> PaintBonus.entries[(index/5)%3]
            else -> null
        }
        target = Target(center,forward * -1f,radius*scale,bonus)
    }

    /** Non-null consumes the press. Prevents a held trigger from auto-scoring consecutive shots. */
    fun press(elapsed: Float, precision: Boolean, origin: Vec3f, direction: Vec3f, other: Boolean = false): TargetHit? {
        val key = if (other) 2 else 1
        val current = target
        val ring = current?.ring(origin,direction) ?: 0
        if (!precision && ring==0) return null
        if (heldMask and key != 0 || elapsed-last<.13f || current==null) return TargetHit(-1,null,null)
        last = elapsed
        if (precision) heldMask = heldMask or key
        val impact=current.impact(origin,direction)
        val offset=(impact-current.center)*(1f/current.radius)
        val right=Vec3f.UP.cross(current.normal).normalized()
        val sample=AimSample(offset.dot(right),offset.y,ring,((elapsed-shown)*1000f).roundToInt().coerceAtLeast(0))
        if (ring==0) return TargetHit(0,null,null,sample,impact,current)
        if (precision) {
            next = elapsed+.16f
            index++
        } else taken = ((elapsed-5f)/14f).toInt()
        target = null
        return TargetHit(ring,current.center,current.reward,sample,impact,current)
    }
}

internal data class TargetHit(val ring: Int, val center: Vec3f?, val bonus: PaintBonus?,
    val aim:AimSample?=null,val impact:Vec3f?=null,val face:Target?=null)
