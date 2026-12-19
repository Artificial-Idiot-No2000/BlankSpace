package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.Vec3f
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/** Transient depth evidence for a look target. A vote says nothing about mesh completion. */
internal data class ScanPatch(val target: Vec3f, val source: DepthPose, val support: Int) {
    override fun toString() = "ScanPatch(support=$support)"
}

internal object ScanCoverage {
    private const val MAX_AGE_MS = 30_000L
    private const val MAX_SITES = 48
    private const val FOCAL = 64f
    private val offsets = intArrayOf(0, -4, 4, -8, 8)
    private class Site(val frame: DepthFrame, val point: Vec3f, val rank: Float, val radius: Float)

    fun candidates(frames: List<DepthFrame>, pose: DepthPose): List<ScanPatch> {
        if (frames.isEmpty() || !pose.valid() || pose.ms < 0) return emptyList()
        val views = ArrayList<DepthFrame>()
        val sites = ArrayList<Site>()
        val scratch = FloatArray(16)
        // Only the live retained window can vote, including replacements at capacity.
        val start = max(0, frames.size - DepthBursts.WALK_LIMIT)
        for (index in frames.lastIndex downTo start) {
            val frame = frames[index]
            val p = frame.pose
            val age = pose.ms - p.ms
            if (age !in 0..MAX_AGE_MS || !eligible(frame)) continue
            views.add(frame)
            // A pitched camera gives us an actual lower/higher target without
            // guessing the image Y convention. Stay on its centre row.
            var central = Float.NaN
            for (offset in offsets) {
                val z = sample(frame.pixels, offset, scratch)
                // The side probes find depth changes, not extra votes or
                // extra prompts for the same flat surface at this stop.
                if (z !in .55f..3.7f || abs(z - central) <= .08f + .06f * z) continue
                val point = p.eye + p.forward * z + p.right * (offset * z / FOCAL)
                val delta = point - pose.eye
                val depth = delta.dot(pose.forward)
                if (depth !in .49f..3.8f) continue
                val x = delta.dot(pose.right) / depth
                val y = delta.dot(pose.up) / depth
                if (abs(x) > .58f || abs(y) > .38f || !observes(frame, point)) continue
                if (offset == 0) central = z
                val angle = sqrt(x * x + y * y)
                val rank = depth + 1.8f * angle + .035f * abs(offset) + age * .00001f
                sites.add(Site(frame, point, rank, .09f + .09f * depth))
            }
        }
        if (sites.isEmpty()) return emptyList()
        sites.sortWith { a, b -> a.rank.compareTo(b.rank) }
        val patches = ArrayList<ScanPatch>()
        val votes = arrayOfNulls<DepthFrame>(views.size)
        for (site in sites) {
            // Collapse nearby samples before voting. An adjacent sample just
            // beyond the aim cone must not displace the same well-seen patch.
            if (patches.any { it.target.distanceSquaredTo(site.point) < site.radius * site.radius }) continue
            votes[0] = site.frame
            var count = 1
            next@ for (view in views) {
                if (view === site.frame || !observes(view, site.point)) continue
                for (i in 0 until count) {
                    val other = votes[i]!!
                    if (other.pixels === view.pixels || abs(other.pose.ms - view.pose.ms) < 140L ||
                        !useful(other.pose.eye, view.pose.eye, site.point)) continue@next
                }
                votes[count++] = view
            }
            patches.add(ScanPatch(site.point, site.frame.pose, count))
            if (patches.size == MAX_SITES) break
        }
        // Stable sort preserves the distance, view-centre and recency ranking.
        patches.sortBy { it.support }
        return patches.take(8)
    }

    private fun eligible(frame: DepthFrame) =
        !frame.referenceOnly && frame.pose.ms >= 0 && frame.pose.valid()

    private fun sample(pixels: FloatArray, offset: Int, scratch: FloatArray): Float {
        var n = 0
        for (y in 62..65) for (x in 78..81) {
            val z = pixels[y * DepthFrame.W + x + offset]
            if (DepthFrame.usable(z)) scratch[n++] = z
        }
        if (n < 12) return Float.NaN
        scratch.sort(0, n)
        return scratch[n / 2]
    }

    /** Spatial check only. Outside candidates(), the caller knows the live clock. */
    fun observes(frame: DepthFrame, target: Vec3f): Boolean {
        if (!eligible(frame)) return false
        val p = frame.pose
        val dx = target.x - p.eye.x
        val dy = target.y - p.eye.y
        val dz = target.z - p.eye.z
        val z = dx * p.forward.x + dy * p.forward.y + dz * p.forward.z
        if (z !in .49f..3.8f) return false
        val x = (dx * p.right.x + dy * p.right.y + dz * p.right.z) / z
        val y = (dx * p.up.x + dy * p.up.y + dz * p.up.z) / z
        if (x * x + y * y !in 0f..0.0196f) return false // ~8 degrees, circular
        val col = (DepthFrame.CX + FOCAL * x).toInt()
        val row = (DepthFrame.CY - FOCAL * abs(y)).toInt()
        val mirror = DepthFrame.H - 2 - row
        // Within this cone radial vs axial depth differs by less than 1%.
        // Require support for either Y convention and veto a nearer centre.
        val tolerance = .025f + .02f * z
        val pixels = frame.pixels
        if (!matches(pixels, col, row, z, tolerance) ||
            (row != mirror && !matches(pixels, col, mirror, z, tolerance))) return false
        // A feature at the edge of this small cone can move by two pixels
        // between the shortest and longest focal lengths in DepthRegistration.
        if (abs(x) > .06f || abs(y) > .06f) {
            if (!core(pixels, x, abs(y), 52f, z, tolerance) ||
                !core(pixels, x, abs(y), 80f, z, tolerance)) return false
        }
        return true
    }

    private fun core(pixels: FloatArray, x: Float, y: Float, focal: Float, z: Float, tolerance: Float): Boolean {
        val col = (DepthFrame.CX + focal * x).toInt()
        val row = (DepthFrame.CY - focal * y).toInt()
        for (j in row..row + 1) for (i in col..col + 1) {
            val a = pixels[j * DepthFrame.W + i]
            val b = pixels[(DepthFrame.H - 1 - j) * DepthFrame.W + i]
            if (!DepthFrame.usable(a) || !DepthFrame.usable(b) ||
                abs(a - z) > tolerance || abs(b - z) > tolerance) return false
        }
        return true
    }

    private fun matches(pixels: FloatArray, col: Int, row: Int, z: Float, tolerance: Float): Boolean {
        var agree = 0
        var centre = 0
        for (j in -1..2) for (i in -1..2) {
            val d = pixels[(row + j) * DepthFrame.W + col + i]
            if (!DepthFrame.usable(d)) continue
            val middle = i in 0..1 && j in 0..1
            if (abs(d - z) <= tolerance) {
                agree++
                if (middle) centre++
            } else if (middle) return false
        }
        return agree >= 12 && centre >= 3
    }

    /** Symmetric test using both rays to the same measured point. */
    fun useful(first: Vec3f, second: Vec3f, target: Vec3f): Boolean {
        if (first.distanceSquaredTo(second) !in .0064f..1.21f) return false
        val a = target - first
        val b = target - second
        val aa = a.lengthSquared()
        val bb = b.lengthSquared()
        if (aa !in .16f..16f || bb !in .16f..16f || a.dot(b) < .5f * sqrt(aa * bb)) return false
        val area = a.cross(b).lengthSquared()
        // At least 8 cm transverse to both rays and about 3 degrees of parallax.
        return area >= .0064f * max(aa, bb) && area >= .00274f * aa * bb
    }
}
