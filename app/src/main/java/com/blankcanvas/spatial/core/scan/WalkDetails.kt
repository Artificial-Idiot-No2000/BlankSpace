package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.scan.DepthFrame.Companion.H
import com.blankcanvas.spatial.core.scan.DepthFrame.Companion.W
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * WALK eviction veto only. Never adds a depth, changes a pose or qualifies a view.
 * Cache seven image locations per slot, never images or projected coordinates.
 * Decisions, unlike locations, expire on every new offer to the full window.
 */
internal class WalkDetails(capacity: Int) {
    private val slots = Array(capacity) { Marks() }
    private val decision = IntArray(capacity)
    private var budget = 0

    fun begin() {
        decision.fill(0)
        budget = 8192 // At most this many 9x9 patch reads per makeRoom.
    }

    fun remove(index: Int) {
        val empty = slots[index]
        slots.copyInto(slots,index,index+1,slots.size)
        slots[slots.lastIndex] = empty
        empty.ready = false
    }

    fun invalidate(index: Int) { slots[index].ready = false }

    fun last(index: Int, views: List<DepthFrame>, incoming: DepthFrame): Boolean {
        if (decision[index] != 0) return decision[index] > 0
        val source = views[index]
        if (source.referenceOnly || !source.pose.valid() || budget <= 0) return false
        val marks = slots[index]
        if (!marks.ready) marks.read(source.pixels)
        for (k in marks.at.indices) {
            val pixel = marks.at[k]
            if (pixel > 0 && unique(source,pixel,marks.step[k],views,incoming)) {
                decision[index] = 1
                return true
            }
        }
        decision[index] = -1
        return false
    }

    private class Marks {
        val at = IntArray(7)
        val step = IntArray(7)
        var ready = false

        fun read(p: FloatArray) {
            at.fill(0)
            // One strongest disparity jump per region. Sample across every
            // column/row so even a one-pixel-wide, sustained strip can qualify.
            for (y in 5 until H-5 step 4) for (x in 4 until W-5)
                edge(p,y*W+x,1,W)
            for (x in 5 until W-5 step 4) for (y in 4 until H-5)
                edge(p,y*W+x,W,1)
            val i = H/2*W + W/2
            val z = p[i]
            if (z in .35f..4.65f) {
                var stable = 0
                for (dy in -2..2) for (dx in -2..2)
                    if (agrees(p[i+dy*W+dx],z)) stable++
                if (stable >= 22) at[6] = i
            }
            ready = true
        }

        private fun edge(p: FloatArray, i: Int, d: Int, along: Int) {
            val a = p[i]
            val b = p[i+d]
            if (!DepthFrame.usable(a) || !DepthFrame.usable(b)) return
            val near = if (a < b) i else i+d
            val far = if (a < b) i+d else i
            val z = p[near]
            val back = p[far]
            if (z > 3.6f || back-z < .10f+.055f*z) return
            val cell = (near/W)*2/H*3 + (near%W)*3/W
            val old = at[cell]
            if (old > 0 && 1f/z-1f/back <= 1f/p[old]-1f/p[old+step[cell]]) return
            // Require both sides to persist along the edge. A lone spike,
            // a missing return and a smooth sloping patch are not an edge.
            for (k in -2..2) if (!agrees(p[near+k*along],z) ||
                !agrees(p[far+k*along],back)) return
            at[cell] = near
            step[cell] = far-near
        }

        private fun agrees(a: Float, b: Float) =
            DepthFrame.usable(a) && abs(a-b) <= .018f+.018f*b
    }

    private fun unique(f: DepthFrame, i: Int, step: Int,
                       views: List<DepthFrame>, incoming: DepthFrame): Boolean {
        val pose = f.pose
        val x = (i%W).toFloat()
        val y = (i/W).toFloat()
        val z = f.pixels[i]
        val jump = f.pixels[i+step]-z
        var mismatch = false
        // Calibration happens only after capture. A plausible match under
        // ANY convention cancels the veto, including in the incoming view.
        for (lens in lenses) {
            val point = lens.point(pose,x,y,lens.axial(x,y,z))
            for (k in -1 until views.size) {
                val other = if (k < 0) incoming else views[k]
                if (other === f || other.referenceOnly) continue
                val p = other.pose
                val distance = pose.eye.distanceSquaredTo(p.eye)
                val facing = minOf(pose.forward.dot(p.forward),pose.up.dot(p.up))
                if (distance > .45f*.45f || facing < .91f || !p.valid()) continue
                if (budget <= 0) return false // No evidence-based override on exhaustion.
                when (compare(point,lens,step,jump,other)) {
                    MATCH -> return false
                    DIFFERENT -> if (distance <= .22f*.22f && facing >= .976f) mismatch = true
                }
            }
        }
        // No comparable, measured neighbourhood: leave the original policy alone.
        return mismatch
    }

    private fun compare(point: Vec3f, lens: DepthLens, step: Int, jump: Float, f: DepthFrame): Int {
        val p = f.pose
        val ray = point-p.eye
        val axial = ray.dot(p.forward)
        if (axial <= .25f) return 0
        val u = lens.u(ray.dot(p.right),axial).roundToInt()
        val v = lens.v(ray.dot(p.up),axial).roundToInt()
        if (u !in 5 until W-5 || v !in 5 until H-5) return 0
        budget--
        val z = if (lens.radial) ray.length() else axial
        val close = .045f+.035f*z
        val far = .12f+.05f*z
        val data = f.pixels
        var hits = 0
        var different = 0
        for (y in v-4..v+4) for (x in u-4..u+4) {
            val i = y*W+x
            val a = data[i]
            if (!DepthFrame.usable(a)) continue
            if (step == 0) {
                if (abs(a-z) <= close && ++hits >= 12) return MATCH
                if (abs(a-z) >= far) different++
            } else {
                val b = data[i+step]
                if (!DepthFrame.usable(b)) continue
                // A common tabletop can uncover a different surface behind it.
                // Allow modest background variation due to parallax.
                if (abs(a-z) <= close && b-a >= .08f+.04f*a &&
                    abs((b-a)-jump) <= .25f+.22f*maxOf(jump,b-a) && ++hits >= 3) return MATCH
                if (abs(a-z) >= far || abs(b-a) < .04f+.02f*a) different++
            }
        }
        return if (different >= 54) DIFFERENT else 0
    }

    private companion object {
        const val MATCH = 1
        const val DIFFERENT = -1
        val lenses = arrayOf(DepthLens(), DepthLens(invertY=true), DepthLens(radial=true),
            DepthLens(invertY=true,radial=true))
    }
}
