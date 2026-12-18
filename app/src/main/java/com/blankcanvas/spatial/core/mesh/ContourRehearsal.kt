package com.blankcanvas.spatial.core.mesh

import kotlin.math.*

/** Explicit emulator-only input. A small articulated mesh in one fixed world frame exercises
 * source replacement, two-eye depth, gaps between limbs, and removal without a camera. */
internal class ContourRehearsal(eye: Vec3f, look: Vec3f) {
    private val forward = Vec3f(look.x, 0f, look.z).let {
        if (it.lengthSquared() < .01f) Vec3f(0f,0f,-1f) else it.normalized()
    }
    private val right = forward.cross(Vec3f.UP)
    private val origin = eye + forward * 1.33f
    private val extractor = ForegroundExtractor(emptyList())
    private val indices = ArrayList<Int>()
    private val vertices = ArrayList<Vec3f>()

    private fun point(x: Float, y: Float, z: Float = 0f) =
        origin + right*x + Vec3f.UP*y + forward*z

    private fun part(a: Vec3f, b: Vec3f, radius: Float, thickness: Float = radius) {
        val start = vertices.size
        val axis = (b - a).normalized()
        val width = forward.cross(axis).normalized()
        val depth = axis.cross(width)
        val mid = (a + b)*.5f
        val half = (b - a)*.5f
        for (i in 0..6) {
            val t = PI.toFloat() * i / 6
            val ring = mid + half*cos(t)
            for (k in 0 until 12) {
                val angle = PI.toFloat()*k/6
                vertices.add(ring + (width*(cos(angle)*radius) + depth*(sin(angle)*thickness))*sin(t))
                if (i == 0) continue
                val p = start + (i-1)*12 + k
                val q = if (k == 11) p-11 else p+1
                if (i > 1) { indices.add(p); indices.add(q); indices.add(p+12) }
                if (i < 6) { indices.add(p+12); indices.add(q); indices.add(q+12) }
            }
        }
    }

    fun sample(eye: Vec3f, look: Vec3f, seconds: Float): ForegroundResult {
        val t = seconds % 10f
        if (t >= 8.5f) return ForegroundResult.Clear
        vertices.clear()
        indices.clear()
        val x = .46f*sin(t*1.35f)
        val bob = .017f*cos(t*6f)
        fun p(dx: Float, dy: Float, dz: Float = 0f) = point(x+dx, bob+dy, dz)
        part(p(0f,-.11f), p(0f,.18f), .113f, .125f)
        part(p(0f,-.24f), p(0f,-.04f), .075f)
        part(p(0f,-.77f), p(0f,-.125f), .219f, .155f)
        part(p(0f,-.91f), p(0f,-.52f), .191f, .144f)
        for (s in listOf(-1f, 1f)) {
            val shift = s*.10f*sin(t*3f)
            val elbow = p(.304f*s, -.493f, shift)
            val hand = p(.366f*s, -.742f, shift-.10f)
            part(p(.16f*s, -.178f), elbow, .072f)
            part(elbow + Vec3f.UP*.046f, hand, .055f)
            part(hand + Vec3f.UP*.046f, hand - Vec3f.UP*.115f, .045f)
            val knee = p(.119f*s, -1.218f, -shift)
            part(p(.095f*s, -.746f), knee, .091f)
            part(knee + Vec3f.UP*.061f, p(.142f*s,-1.61f), .069f)
        }
        return extractor.extract(eye, look, vertices.size, indices, true, { true }, vertices::get)
    }
}
