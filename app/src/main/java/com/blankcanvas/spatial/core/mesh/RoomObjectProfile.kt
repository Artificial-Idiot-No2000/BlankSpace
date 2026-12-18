package com.blankcanvas.spatial.core.mesh

import com.blankcanvas.spatial.core.paint.PaintableChunk
import kotlin.math.abs

/** Local material hints. No modification to anchors, geometry fingerprints or saved vertex indices. */
internal class RoomObjectProfile private constructor() {
    private var bottom = Float.POSITIVE_INFINITY
    private var top = Float.NEGATIVE_INFINITY
    private var left = Float.POSITIVE_INFINITY
    private var right = Float.NEGATIVE_INFINITY
    private var near = Float.POSITIVE_INFINITY
    private var far = Float.NEGATIVE_INFINITY
    private var horizontal = 0f
    private var area = 0f
    private var faces = 0
    private val span get() = maxOf(right - left, far - near)
    private val height get() = top - bottom
    private val widths = FloatArray(12)
    private val density = IntArray(12)
    private var neck = Float.POSITIVE_INFINITY

    fun glazeU(x: Float, z: Float): Float {
        val index = (kotlin.math.floor((left+right)*1.84f + (near+far)*.94f).toInt() and 3)
        val u = ((x-left) + .36f*(z-near)) / (1.36f*span.coerceAtLeast(.01f))
        return (index + .07f + .86f*u.coerceIn(0f,1f)) * .25f
    }

    fun glazeV(y: Float) = .025f + .95f*((y-bottom)/height.coerceAtLeast(.01f)).coerceIn(0f,1f)

    private fun include(p: FloatArray, i: Int) {
        val x = p[i]; val y = p[i+1]; val z = p[i+2]
        left = minOf(left,x); right = maxOf(right,x)
        near = minOf(near,z); far = maxOf(far,z)
        bottom = minOf(bottom,y); top = maxOf(top,y)
    }

    private fun measure(p: FloatArray, i: Int) {
        if (height < .001f) return
        val band = ((p[i+1]-bottom) * widths.size / height).toInt().coerceIn(widths.indices)
        val radius = maxOf(abs(p[i]-(left+right)*.5f),abs(p[i+2]-(near+far)*.5f))
        widths[band] = maxOf(widths[band],radius)
        density[band]++
    }

    fun face(triArea: Float, normalY: Float, y: Float) {
        area += triArea
        faces++
        if (abs(normalY) > .85f && y-bottom in .26f.. .69f) horizontal += triArea
    }

    private fun finish() {
        // A horizontal seat, high planar back or dense mesh alone is not evidence of leaves.
        if (height !in .40f..2.4f || span !in .11f..1.45f || horizontal > .059f ||
            faces < 42 || area / faces > .0055f) return
        val foot = maxOf(widths[0],widths[1],widths[2])
        val crown = (7..11).maxOf { widths[it] }
        if (foot < .033f || crown < .075f || crown < foot * .85f) return
        val narrow = (2..7).minBy { widths[it] }
        if (widths[narrow] > minOf(foot,crown)*.72f || (narrow+1..11).sumOf { density[it] } < 20) return
        // Preserve the foot, belly and lip as a glazed vessel, including the underside.
        neck = bottom + height * (narrow+1) / widths.size
    }

    fun material(y: Float, ny: Float): SurfaceZone? {
        if (horizontal >= .059f && height in .57f..1.43f && span in .29f..1.24f) {
            return if (y-bottom in .29f.. .68f && ny > .57f) SurfaceZone.SOFT_FABRIC else SurfaceZone.WOOD_HARD
        }
        if (neck.isFinite()) return if (y > neck) SurfaceZone.FOLIAGE else SurfaceZone.ACCENT_CERAMIC_METAL
        if (height < .62f && span < .58f || span < .32f && height < 1.32f) return SurfaceZone.ACCENT_CERAMIC_METAL
        return null
    }

    companion object {
        /** Use the same welded components as the picker. A shared point must not merge props. */
        fun collect(c: PaintableChunk): Array<RoomObjectProfile?>? {
            val d = c.data
            val regions = c.regions
            fun needsProfile(cat: SemanticCategory) = cat == SemanticCategory.OTHER ||
                cat == SemanticCategory.LAMP || cat == SemanticCategory.PLANT
            if (regions.source.types.none { needsProfile(it) }) return null
            val local = arrayOfNulls<RoomObjectProfile>(regions.source.types.size)
            val profiles = arrayOfNulls<RoomObjectProfile>(c.vertexCount)
            for (t in regions.faces.indices) {
                val component = regions.faces[t]
                if (!needsProfile(regions.source.types[component])) continue
                val obj = local[component] ?: RoomObjectProfile().also { local[component]=it }
                for (k in 0..2) {
                    val v = d.indices[3*t+k]
                    if (v !in profiles.indices || profiles[v] != null) continue
                    profiles[v] = obj
                    obj.include(d.positions,3*v)
                }
            }
            for (i in profiles.indices) profiles[i]?.measure(d.positions,3*i)
            return profiles
        }

        fun resolve(profiles: Array<RoomObjectProfile?>) {
            for (item in profiles.toSet()) item?.finish()
        }

        fun category(a: SemanticCategory, b: SemanticCategory, c: SemanticCategory): SemanticCategory = when {
            a == b || a == c -> a
            b == c -> b
            else -> SemanticCategory.OTHER
        }
    }
}
