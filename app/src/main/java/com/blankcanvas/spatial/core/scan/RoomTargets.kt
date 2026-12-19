package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.SemanticCategory
import com.blankcanvas.spatial.core.mesh.SpatialMeshChunkData
import com.blankcanvas.spatial.core.mesh.Vec3f
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Look suggestions on live, person-vetoed RealMeshSource.guidanceRoom() only.
 * A missing depth observation is not evidence of a gap in the reconstructed mesh.
 * No session state, geometry cache, invented plane extents or coordinates in logs.
 */
internal object RoomTargets {
    private const val TIME_NS = 35_000_000L
    private const val MAX_TESTS = 24
    private const val MAX_SIGHT = 3
    private class Pick(val point: Vec3f, val score: Float)

    fun missing(room: List<SpatialMeshChunkData>, frames: List<DepthFrame>, pose: DepthPose,
                skip: (Vec3f) -> Boolean): Vec3f? =
        missing(room, frames, pose, System::nanoTime, skip)

    internal fun missing(room: List<SpatialMeshChunkData>, frames: List<DepthFrame>, pose: DepthPose,
                         nanoTime: () -> Long, skip: (Vec3f) -> Boolean): Vec3f? {
        if (!pose.valid() || pose.ms < 0 || room.size !in 1..512) return null
        val start = nanoTime()
        fun expired(since: Long) = nanoTime() - since > TIME_NS
        var vertices = 0
        var faces = 0
        for (m in room) {
            if (m.vertexCount !in 3..128_000 - vertices || m.triangleCount !in 1..160_000 - faces ||
                m.vertexSemantics.size != m.vertexCount || m.positions.size % 3 != 0 ||
                m.indices.size % 3 != 0 || m.normals.size != m.positions.size) return null
            vertices += m.vertexCount
            faces += m.triangleCount
        }
        // At most 1,024 proportional samples plus one per chunk. A fixed
        // stratum midpoint makes repeated calls on an unchanged room stable.
        val cells = arrayOfNulls<Pick>(10 * 7)
        for (m in room) {
            if (expired(start)) return null
            if (m.id.startsWith("plane_") || m.sourceGroupId.startsWith("plane_") ||
                CrossViewDepth.isDepth(m.id) || CrossViewDepth.isDepth(m.sourceGroupId) ||
                m.atelier != null) continue
            val n = min(m.triangleCount, 1 + 1024 * m.triangleCount / faces)
            for (k in 0 until n) {
                if (k % 64 == 0 && expired(start)) return null
                val face = (k * m.triangleCount + m.triangleCount / 2) / n
                offer(m, face * 3, pose, cells)
            }
        }
        if (cells.all { it == null }) return null
        // Eligibility is based on the entire retained window, even when the
        // best observation is older than a short-lived depth guidance pin.
        val views = frames.takeLast(DepthBursts.WALK_LIMIT).filter {
            !it.referenceOnly && it.pose.ms in 0..pose.ms && it.pose.valid()
        }
        var footing: ScanFooting? = null
        var rays = 0
        for (attempt in 0 until MAX_TESTS) {
            if (expired(start)) return null
            var best = -1
            for (i in cells.indices) {
                val entry = cells[i] ?: continue
                if (best < 0 || entry.score < cells[best]!!.score) best = i
            }
            if (best < 0) return null
            val target = cells[best]!!.point
            cells[best] = null
            if (skip(target) || seenOrBlocked(views, pose, target)) continue
            if (expired(start)) return null
            // The sampling cap applies to suggestions only. Occluders are
            // always checked against every mesh, including forbidden labels.
            if (footing == null) footing = ScanFooting(room)
            if (expired(start)) return null
            if (footing.sight(pose.eye, target)) return target.takeUnless { expired(start) }
            if (++rays == MAX_SIGHT) return null
        }
        return null
    }


    private fun priority(label: SemanticCategory): Int = when (label) {
        SemanticCategory.TABLE, SemanticCategory.CABINET, SemanticCategory.CHAIR, SemanticCategory.SOFA,
        SemanticCategory.BED, SemanticCategory.REFRIGERATOR, SemanticCategory.WASHING_MACHINE -> 0
        SemanticCategory.SCREEN, SemanticCategory.PLANT, SemanticCategory.LAMP,
        SemanticCategory.OTHER -> 1
        SemanticCategory.WALL, SemanticCategory.COLUMN, SemanticCategory.WALL_ART -> 2
        else -> -1
    }

    private fun offer(m: SpatialMeshChunkData, i: Int, pose: DepthPose, cells: Array<Pick?>) {
        val a = m.indices[i]
        val b = m.indices[i + 1]
        val c = m.indices[i + 2]
        if (a !in 0 until m.vertexCount || b !in 0 until m.vertexCount || c !in 0 until m.vertexCount) return
        val label = m.vertexSemantics[a]
        val tier = priority(label)
        if (tier < 0 || m.vertexSemantics[b] != label || m.vertexSemantics[c] != label) return
        fun vertex(v: Int) = Vec3f(m.positions[3*v], m.positions[3*v+1], m.positions[3*v+2])
        val p = vertex(a)
        val q = vertex(b)
        val r = vertex(c)
        val point = (p + q + r) * (1f / 3f)
        val d = point - pose.eye
        val z = d.dot(pose.forward)
        val distance2 = d.lengthSquared()
        if (z !in .52f..3.45f || distance2 !in .4225f..11.9025f || d.y !in -1.25f..0.72f) return
        val x = d.dot(pose.right) / z
        val y = d.dot(pose.up) / z
        val slope = x*x + y*y
        // Leave a real turn beyond DepthBursts.covered. Never request a
        // far turn, a look straight down or travel to an unexplored point.
        if (abs(x) > .66f || y !in -.5f..0.36f || slope !in .0256f..0.49f) return
        val n = (q-p).cross(r-p)
        val nn = n.lengthSquared()
        if (nn < 1e-8f) return
        val vertical = abs(n.y) / sqrt(nn)
        if (tier != 0 && vertical > .78f) return
        val incidence = abs(n.dot(d)) / sqrt(nn * distance2)
        if (incidence < .26f) return
        val distance = sqrt(distance2)
        val score = tier * 1.25f + .30f * distance + .42f * vertical +
            (distance - 2.6f).coerceAtLeast(0f) * 2f + .55f * (1f - incidence) +
            abs(sqrt(slope) - .32f) + .25f * abs(y)
        val cell = ((x + .7f) / .14f).toInt() + 10 * ((y + .52f) / .13f).toInt()
        if (score < (cells[cell]?.score ?: Float.MAX_VALUE)) cells[cell] = Pick(point, score)
    }

    private fun seenOrBlocked(views: List<DepthFrame>, pose: DepthPose, point: Vec3f): Boolean {
        for (view in views) {
            val v = view.pose
            val d = point - v.eye
            val z = d.dot(v.forward)
            if (z !in .49f..3.8f) continue
            val x = d.dot(v.right) / z
            val y = abs(d.dot(v.up) / z)
            val slope = x*x + y*y
            val near = v.eye.distanceSquaredTo(pose.eye) <= .054f * .054f
            if (near && slope < .009f) return true // Re-aiming would be a duplicate pose.
            if (ScanCoverage.observes(view, point)) return true
            val fresh = near && pose.ms - v.ms <= 1_000L
            if (slope > .0625f && !fresh || abs(x) > .80f || y > .64f) continue
            // Unknown vertical orientation and focal length. Either plausible
            // nearby match suppresses a suggestion. A recent nearer reading
            // on the same sightline also vetoes aiming behind that obstacle.
            val tolerance = .04f + .02f * z
            val far = d.length() + tolerance
            for (focal in 52..80 step 14) {
                val col = (DepthFrame.CX + focal*x).toInt()
                val row = (DepthFrame.CY - focal*y).toInt()
                for (side in 0..1) {
                    val top = if (side == 0) row else DepthFrame.H - 2 - row
                    var nearHits = 0
                    var matches = 0
                    for (j in top..top+1) for (k in col..col+1) {
                        val value = view.pixels[j * DepthFrame.W + k]
                        if (!DepthFrame.usable(value)) continue
                        if (value < z - tolerance) nearHits++
                        else if (value <= far) matches++
                    }
                    if (fresh && nearHits >= 3 || slope <= .0625f && matches >= 3) return true
                }
            }
        }
        return false
    }
}
