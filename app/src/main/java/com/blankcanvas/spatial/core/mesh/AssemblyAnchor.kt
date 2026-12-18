package com.blankcanvas.spatial.core.mesh

import kotlin.math.abs

/**
 * PICO can report upholstery, a bed cover or an enclosed bulb as a separate anchor.
 * Keep only the bounds of the identifying component, never its vertices. These rules
 * are used only in explicit whole-object mode, never to change a raw label or brush hit.
 */
internal class AssemblyAnchor(
    val group: Int,
    val role: Role,
    private val x0: Float, private val y0: Float, private val z0: Float,
    private val x1: Float, private val y1: Float, private val z1: Float,
) {
    enum class Role { BED_LAYER, SHADE, BULB, SOFA_FRAME, CUSHIONS }
    private val w get() = x1 - x0
    private val h get() = y1 - y0
    private val d get() = z1 - z0

    fun fits(other: AssemblyAnchor): Boolean = when (role) {
        Role.SHADE -> other.role == Role.BULB && encloses(other)
        Role.BULB -> other.role == Role.SHADE && other.encloses(this)
        Role.BED_LAYER -> other.role == Role.BED_LAYER && sameBed(other)
        Role.CUSHIONS -> other.role == Role.SOFA_FRAME && other.supports(this)
        Role.SOFA_FRAME -> other.role == Role.CUSHIONS && supports(other)
    }

    private fun supports(b: AssemblyAnchor): Boolean =
        abs(y0-b.y0) < .32f && y0 <= b.y0+.05f && y1 >= b.y0 &&
        abs(x0+x1-b.x0-b.x1) < .28f*w && abs(z0+z1-b.z0-b.z1) < .28f*d &&
        b.w in .69f*w..1.06f*w && b.d in .69f*d..1.06f*d

    private fun encloses(b: AssemblyAnchor): Boolean =
        minOf(w,d) >= .11f && maxOf(w,d) <= 1.2f && h in .08f.. .95f &&
        b.w < .56f*w && b.d < .56f*d &&
        b.x0 >= x0 && b.x1 <= x1 && b.z0 >= z0 && b.z1 <= z1 &&
        b.y0 >= y0-.018f && b.y1 <= y1+.018f &&
        abs((x0+x1)-(b.x0+b.x1)) <= .48f*w && abs((z0+z1)-(b.z0+b.z1)) <= .48f*d

    private fun sameBed(b: AssemblyAnchor): Boolean {
        // Even two beds pushed right together cannot satisfy both overlap and centering.
        if (maxOf(y0,b.y0) > minOf(y1,b.y1)+.055f || abs(y1-b.y1) > .34f) return false
        if (abs((x0+x1)-(b.x0+b.x1)) > .58f*minOf(w,b.w) ||
            abs((z0+z1)-(b.z0+b.z1)) > .58f*minOf(d,b.d)) return false
        val a = minOf(x1,b.x1)-maxOf(x0,b.x0)
        val c = minOf(z1,b.z1)-maxOf(z0,b.z0)
        return a > 0f && c > 0f && a*c >= .78f*minOf(w*d,b.w*b.d) &&
            minOf(w*d,b.w*b.d) >= .44f*maxOf(w*d,b.w*b.d)
    }
}
