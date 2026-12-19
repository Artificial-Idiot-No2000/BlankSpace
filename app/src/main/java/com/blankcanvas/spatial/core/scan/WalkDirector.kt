package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.SpatialMeshChunkData
import com.blankcanvas.spatial.core.mesh.Vec3f
import java.lang.ref.WeakReference
import kotlin.math.*

/** Single-reader guidance for this WALK only. Holds a single patch, never
 * copies a sensor image and never adds synthetic samples to reconstruction. */
internal class WalkDirector(private val nanoTime: () -> Long, private val room: () -> List<SpatialMeshChunkData>?) {
    constructor(room: () -> List<SpatialMeshChunkData>?) : this(System::nanoTime,room)
    private class Pin(val patch: ScanPatch, val eye: Vec3f, val goal: Vec3f, val floor: Vec3f?,
                      val born: Long, var checked: Long) {
        var arrived = false
        var accepted = -1L
        var settled = -1L
        var option: Option? = null
    }

    // A compass suggestion is optional, brief and specific to one live
    // snapshot. ScanTail.preview returns new lists of immutable chunks.
    // A replacement (even at unchanged count) can introduce an occluder.
    private class Option(val bearing: WalkCoverage, room: List<SpatialMeshChunkData>) {
        private val chunks = Array(room.size) { WeakReference(room[it]) }
        private var best = -1f

        fun current(scene: List<SpatialMeshChunkData>, p: DepthPose, target: Vec3f): Boolean {
            if (chunks.size != scene.size || chunks.indices.any { chunks[it].get() !== scene[it] }) return false
            val alignment = p.forward.dot((target - p.eye).normalized())
            best = max(best,alignment)
            return alignment >= best - .08f
        }
    }
    private class Visited(val target: Vec3f, val whenMs: Long)
    private val recent = ArrayDeque<Visited>()
    private var pin: Pin? = null
    private var last = -1L
    private var next = 0L
    private var previousEye: Vec3f? = null

    fun reset() {
        last = -1
        pin = null
        recent.clear()
        previousEye = null
        next = 0
    }

    private fun release(now: Long, quiet: Long = 850L): WalkWaypoint? {
        pin?.let { recent.addLast(Visited(it.patch.target, now)) }
        if (recent.size > 16) recent.removeFirst()
        pin = null
        next = max(next,now + quiet)
        return null
    }

    /** Room references are copied on the reader, outside of the render loop.
     * A rejected observation, an old centre pixel or a mere turn never checks
     * off a target. The response must be in the retained frame set. */
    fun update(frames: List<DepthFrame>, p: DepthPose?, signal: WalkSignal, offer: Boolean = true,
               bearing: WalkCoverage? = null): WalkWaypoint? {
        if (p == null || !p.valid() || p.ms < 0 || signal == WalkSignal.LOCATING || frames.isEmpty()) {
            reset()
            return null
        }
        val now = p.ms
        if (last >= 0 && (now - last !in 0..620 || previousEye!!.distanceSquaredTo(p.eye) > .19f*.19f)) reset()
        last = now
        previousEye = p.eye
        val prior = pin
        val requested = prior?.option?.bearing
        if (prior != null && (requested != null || bearing != null)) {
            if (!offer || requested == null || bearing == null ||
                signal != WalkSignal.ACTIVE && signal != WalkSignal.COVERED ||
                now - prior.born !in 0L..4500L || bearing.stage != requested.stage ||
                bearing.target != requested.target) return release(now)
        }
        if (signal == WalkSignal.WAITING || signal == WalkSignal.NOT_RETAINED) return null
        var scene: List<SpatialMeshChunkData>? = null
        if (pin == null) {
            // A quiet stop after a successful read is the time to offer a
            // distinct viewpoint. Never compete with a pending stereo capture.
            if (!offer || now < next || signal != WalkSignal.COVERED) return null
            val heading = WalkCoach.heading(p)
            if (heading < 0 || bearing != null &&
                (bearing.target !in 0..7 || bearing.heading != heading ||
                    abs(bearing.target - heading) in 2..6)) return null
            next = now + if (bearing == null) 750L else 1000L
            val geometry = room() ?: return null
            if (geometry.size !in 1..512) return null
            scene = geometry
            val choices = ScanCoverage.candidates(frames, p)
            while (recent.isNotEmpty() && now - recent.first().whenMs > 14_000) recent.removeFirst()
            // First improve an actual depth observation. Once it has support,
            // a measured furniture face without a corresponding view can be
            // acquired by turning in place. Never invent a spot behind a hole.
            pin = if (choices.isEmpty()) null else choose(choices, p, ScanFooting(geometry),bearing)
            if (pin == null) {
                val point = RoomTargets.missing(geometry,frames,p,nanoTime) { candidate ->
                    !matches(bearing,p.eye,candidate) || recent.any { it.target.distanceSquaredTo(candidate) < .12f }
                } ?: return null
                pin = Pin(ScanPatch(point,p,0),p.eye,p.eye,null,now,now)
            }
            if (bearing != null) pin?.option = Option(bearing,geometry)
        }
        val a = pin ?: return null
        val t = a.patch.target
        if (now - a.born !in 0..14_000 || now - a.patch.source.ms !in 0..30_000 ||
            a.eye.distanceSquaredTo(p.eye) > .55f*.55f ||
            (a.patch.support > 0 && frames.none { !it.referenceOnly && it.pose == a.patch.source }))
            return release(now)
        val option = a.option
        if (option != null) {
            val live = scene ?: room() ?: return release(now)
            if (!option.current(live,p,t)) return release(now)
            scene = live
        }
        if (a.accepted < 0L) {
            if (now - a.checked >= 380L) {
                val geometry = scene ?: room() ?: return release(now)
                val check = ScanFooting(geometry)
                if (a.floor != null) {
                    val goal = Vec3f(a.goal.x, p.eye.y, a.goal.z)
                    val support = check.floor(p.eye,goal) ?: return release(now)
                    if (abs(support.y - a.floor.y) > .025f || !check.sight(goal,t)) return release(now)
                }
                if (!check.sight(p.eye,t)) return release(now)
                a.checked = now
            }
            val gap = hypot(p.eye.x-a.goal.x,p.eye.z-a.goal.z)
            a.arrived = a.floor == null || gap <= if (a.arrived) .125f else .076f
            // A first look needs a new retained depth at the real mesh site.
            // A second look also needs independent parallax to the same site.
            if (frames.asReversed().any { f ->
                    f.pose.ms > a.born && f.pose.ms - a.patch.source.ms >= 140 &&
                    now - f.pose.ms in 0..650 && f.pose.eye.distanceSquaredTo(p.eye) < .0225f &&
                    (a.patch.support == 0 || ScanCoverage.useful(a.patch.source.eye,f.pose.eye,t)) &&
                    ScanCoverage.observes(f,t)
                }) a.accepted = now
        } else if (now - a.accepted > 920) return release(now,1100)
        val waypoint = WalkWaypoint(t,a.floor,a.goal,now,a.arrived,a.accepted >= 0L)
        val live = waypoint.read(p,now) ?: return release(now)
        if (live.phase == CuePhase.HOLD) {
            if (a.settled < 0) a.settled = now
            if (now - a.settled > 1700 && signal == WalkSignal.COVERED) return release(now)
        } else a.settled = -1
        return waypoint
    }

    // Check from the suggested eye, not from the centre of the current
    // camera. Leave a little room for the four-degree reticle tolerance.
    private fun matches(bearing: WalkCoverage?, eye: Vec3f, target: Vec3f): Boolean {
        if (bearing == null) return true
        val d = (target - eye).normalized()
        when (bearing.stage) {
            WalkStage.LEVEL -> if (d.y !in -.13f.. .19f) return false
            WalkStage.DOWN -> if (d.y !in -.76f..-.39f) return false
            else -> return false
        }
        val yaw = Math.toDegrees(atan2(d.x.toDouble(), -d.z.toDouble()))
        return abs((yaw - 45.0*bearing.target + 540.0)%360.0 - 180.0) <= 18.0
    }

    private fun choose(patches: List<ScanPatch>, p: DepthPose, footing: ScanFooting,
                       bearing: WalkCoverage?): Pin? {
        val side = WalkWaypoint.lateral(p)
        val forward = Vec3f(side.z,0f,-side.x)
        var checks = 0
        for (patch in patches) {
            if (patch.support >= 2) break
            val target = patch.target
            val d = target - p.eye
            val r = d.length()
            if (r !in .60f..3.8f || d.dot(p.forward) < r * .86f ||
                recent.any { it.target.distanceSquaredTo(target) < (.13f + .12f*r).pow(2) }) continue
            if (++checks > 3) break
            if (!footing.sight(p.eye,target)) continue
            val origin = patch.source.eye
            if (ScanCoverage.useful(origin,p.eye,target)) {
                // Already at another viewpoint. Only a turn is needed.
                if (d.dot(p.forward) < .995f*r && matches(bearing,p.eye,target))
                    return Pin(patch,p.eye,p.eye,null,p.ms,p.ms)
                continue
            }
            // Try both sides before giving up. Never put the goal behind the
            // user or ask them to move farther than one short adjustment.
            val first = if ((p.eye - origin).dot(side) + .15f*d.dot(side) > .01f) 1f else -1f
            val stride = (.14f + .09f*r).coerceIn(.20f,.30f)
            for (i in 0..1) {
                val sign = if (i == 0) first else -first
                val goal = p.eye + side*(sign*stride) + forward * .09f
                if (!matches(bearing,goal,target) || !ScanCoverage.useful(origin,goal,target) ||
                    (target-goal).length() < .53f || !footing.sight(goal,target)) continue
                val floor = footing.floor(p.eye,goal) ?: continue
                return Pin(patch,p.eye,goal,floor,p.ms,p.ms)
            }
        }
        return null
    }
}
