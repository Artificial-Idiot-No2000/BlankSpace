package com.blankcanvas.spatial.core.palette

import com.blankcanvas.spatial.core.palette.PaletteAtlas.Edge
import com.blankcanvas.spatial.core.palette.PaletteLayout as Layout
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/** Millimetre profiles. Front UVs move between atlas cells, edge UVs remain fixed. */
internal object PaletteProfiles {
    class Shape(val vertices: FloatArray, val indices: IntArray) {
        fun write(bb: ByteBuffer, du: Float, dv: Float): Boolean {
            bb.order(ByteOrder.nativeOrder())
            for (i in vertices.indices step 5) {
                bb.putFloat(vertices[i]).putFloat(vertices[i + 1]).putFloat(vertices[i + 2])
                val u = vertices[i + 3]
                val v = vertices[i + 4]
                if (u < 0f) bb.putFloat(-u).putFloat(v)
                else bb.putFloat(u + du).putFloat(v + dv)
                bb.putInt(-1)
            }
            return true
        }
    }

    private class Builder {
        private var verts = FloatArray(1024)
        private var indices = IntArray(1024)
        private var size = 0
        private var count = 0
        fun point(x: Float, y: Float, z: Float, u: Float, v: Float): Int {
            val i = size / 5
            if (size + 5 > verts.size) verts = verts.copyOf(verts.size * 2)
            verts[size++] = x * .001f
            verts[size++] = -y * .001f
            verts[size++] = z * .001f
            verts[size++] = u / PaletteAtlas.WIDTH
            verts[size++] = 1f - v / PaletteAtlas.HEIGHT
            return i
        }

        fun triangle(a: Int, b: Int, c: Int) {
            if (count + 3 > indices.size) indices = indices.copyOf(indices.size * 2)
            indices[count++] = a
            indices[count++] = b
            indices[count++] = c
        }

        fun build() = Shape(verts.copyOf(size), indices.copyOf(count))
    }

    fun rounded(slot: Layout.Slot): Shape {
        val b = Builder()
        val shell = slot == Layout.shell
        val badge = slot == PaletteAtlas.badge
        val pan = slot.h == Layout.slots.first().h
        val uvScale = if (shell || badge || pan) 1f else PaletteAtlas.CONTROL_SCALE
        // The skirt remains inside the case at full lift. The contact plane stays at z = 0.
        val depth = when {
            shell -> 20f
            badge -> 4f
            pan -> 25f
            else -> 20f
        }
        val segments = if (shell) 12 else if (pan) 6 else 8
        val dx = slot.w / 2 - slot.radius
        val dy = slot.h / 2 - slot.radius
        val count = 4 * segments + (if (dx > 0) 2 else 0) + (if (dy > 0) 2 else 0)
        val back = b.point(0f, 0f, -depth, -Edge.GRAPHITE.center, PaletteAtlas.EDGE_Y)
        var previous = -1

        fun contour(inset: Float, z: Float, edge: Edge? = null, seam: Boolean = false) {
            var first = -1
            val r = slot.radius - inset
            for (corner in 0..3) {
                val cx = if (corner == 0 || corner == 3) dx else -dx
                val cy = if (corner < 2) dy else -dy
                // Omit coincident vertices at the joins of circles and capsules.
                val join = if (corner % 2 == 0) dx else dy
                val steps = if (join > 0f) segments else segments - 1
                for (step in 0..steps) {
                    val a = (corner + step.toFloat() / segments) * (PI / 2).toFloat()
                    val x = cx + r * cos(a)
                    val y = cy + r * sin(a)
                    val i = if (edge != null) {
                        val light = (-sin(a) - .38f * cos(a)) * 34f
                        b.point(x, y, z, -(edge.center + light), PaletteAtlas.EDGE_Y)
                    } else b.point(x, y, z, slot.x + x * uvScale, slot.y + y * uvScale)
                    if (first == -1) first = i
                }
            }
            if (!seam) for (j in 0 until count) {
                val k = (j + 1) % count
                if (previous < 0) b.triangle(back, first + j, first + k)
                else {
                    b.triangle(previous + j, first + j, previous + k)
                    b.triangle(previous + k, first + j, first + k)
                }
            }
            previous = first
        }
        when {
            shell -> {
                contour(6f, -depth, Edge.GRAPHITE)
                contour(1.8f, -17.5f, Edge.GRAPHITE)
                contour(.55f, -15f, Edge.IVORY)
                contour(.55f, -9f, Edge.IVORY)
                contour(1f, -8f, Edge.SEAL)
                contour(.55f, -6.5f, Edge.BRASS)
                contour(.55f, -4f, Edge.GOLD)
                contour(.55f, -4f, seam = true)
                contour(2f, -1.5f)
                contour(5f, 0f)
            }
            badge -> {
                contour(1.2f, -depth, Edge.SEAL)
                contour(.55f, -1.5f, Edge.BRASS)
                contour(.55f, -1.5f, seam = true)
                contour(1.9f, 0f)
            }
            else -> {
                contour(1.7f, -depth, Edge.SEAL)
                contour(1.7f, -7.5f, Edge.GRAPHITE)
                contour(.6f, -6f, if (pan) Edge.BRASS else Edge.GRAPHITE)
                contour(.6f, -4f, if (pan) Edge.GOLD else Edge.IVORY)
                contour(.6f, -4f, seam = true)
                contour(1.9f, -1.8f)
                contour(4.5f, -.45f)
                contour(8f, 0f)
            }
        }
        val centre = b.point(0f, 0f, 0f, slot.x, slot.y)
        for (j in 0 until count) b.triangle(centre, previous + (j + 1) % count, previous + j)
        return b.build()
    }

    /** A broad brush sample with two dry-brush trails, raised above the header. */
    fun stroke(): Shape {
        val b = Builder()
        for (strand in 0..2) {
            var last = -1
            for (i in 0..32) {
                val t = i / 32f
                val x = (t - .5f) * (76f - strand * 5f)
                val wave = 9f - 18f * t + sin(t * PI.toFloat() * 2) * 4f
                val width = sin(t * PI.toFloat()).coerceAtLeast(.01f).pow(.75f)
                val y = wave + (if (strand == 0) -2f else 6f + strand * 2.7f) * width
                val half = (if (strand == 0) 8f else .85f) * width
                val a = b.point(x, y - half, 2f * width, 0f, 0f)
                val c = b.point(x, y + half, 2f * width, 0f, 0f)
                if (last >= 0) {
                    b.triangle(last, last + 1, a)
                    b.triangle(last + 1, c, a)
                }
                last = a
            }
        }
        return b.build()
    }
}
