package com.blankcanvas.spatial.core.gun

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Indexed, unlit geometry in gun-local coordinates. Profiles are laid out in millimetres.
 * The cartridge is the sliding part. Everything on the air path, including the actual
 * aperture, stays on the fixed frame even at full recoil.
 */
internal object AirbrushGeometry {
    private const val AXIS = 12f
    private const val TIP = -215f
    private const val CARTRIDGE = 34f

    // Each ramp is a small studio reflection map from underneath to overhead. Keep the
    // soft return on the dark side of the metal so it reads against a white room.
    private val ceramic = intArrayOf(0x8a96a6, 0xa5b2c2, 0xc4cfd9, 0xdde3e9, 0xe9edef,
        0xf6f5ef, 0xfffefa, 0xeaeff3, 0xffffff)
    private val gold = intArrayOf(0x79532c, 0xcc9f63, 0xf8dda8, 0x996334, 0xc3975a,
        0xffedbf, 0xfffbed, 0xcd9959, 0xffe3ad)
    private val graphite = intArrayOf(0x121c28, 0x26323e, 0x1b2530, 0x27323c, 0x374553,
        0x4d5c67, 0x64717b, 0x39485a, 0x566372)
    private val rubber = intArrayOf(0x17222e, 0x24313d, 0x303e4c, 0x222d39, 0x141e2a)
    private val seal = intArrayOf(0x09131b, 0x19232e)
    private val ink = intArrayOf(0x585858, 0x888888, 0xbcbcbc, 0x929292, 0xcfcfcf,
        0xffffff, 0xf7f7f7, 0xffffff, 0xe8e8e8)
    private val clear = intArrayOf(0x79a5c1, 0xecffff, 0xbfd4eb, 0xffffff)

    /** Four words per vertex, XYZ floats followed by RGBA bytes in upload order. */
    internal class Part(val vertices: IntArray, val indices: IntArray)

    fun frame() = Surface().apply {
        // Recessed jet inside a spun brass annulus. The foremost rim is exactly at TIP.
        profile(AXIS) {
            pole(TIP + 3f, seal)
            ring(TIP + 3f, 3f, seal)
            ring(TIP, 3f, graphite)
            ring(TIP, 4.4f, gold)
            ring(-214f, 5.5f, gold)
            ring(-207f, 7f, gold, light = .83f)
            ring(-206.4f, 9f, seal)
            ring(-205f, 10.5f, graphite)
            ring(-200f, 10.5f, graphite)
            ring(-199f, 10f, seal)
            ring(-197.5f, 10f, seal)
            ring(-196.5f, 11.6f, gold)
            ring(-194f, 12f, gold)
            ring(-193f, 11.2f, seal)
            ring(-184f, 11.2f, graphite)
            ring(-183f, 13f, graphite)
            ring(-179f, 13f, graphite)
            ring(-178f, 12.4f, seal)
            // Oval nose flares into a continuous, lower saddle for the cartridge.
            ring(-176f, 13.5f, ceramic, light = .86f)
            ring(-166f, 14.6f, ceramic, 14f, 11.5f)
            ring(-134f, 17f, ceramic, 15f, 9.5f)
            ring(-116f, 18f, ceramic, 15f, 7.5f)
            ring(-113f, 18f, ceramic, 15f, 7f, .78f)
            ring(-112f, 17.6f, graphite, 14.5f, 7f)
            ring(-109f, 17.6f, graphite, 14.5f, 6.6f)
            ring(-107.5f, 18.1f, gold, 15f, 6.4f)
            ring(-104f, 18.2f, gold, 15f, 6f)
            ring(-102.8f, 18.2f, graphite, 15f, 5.8f)
            ring(-101f, 18.5f, ceramic, 15.2f, 5.5f)
            ring(-83f, 19.5f, ceramic, 15f, 3.4f)
            ring(-36f, 21f, ceramic, 16f, 2.5f)
            ring(-9f, 21.5f, ceramic, 18f, .7f)
            ring(20f, 21f, ceramic, 20f, -1.5f)
            ring(39f, 20f, ceramic, 19f, -1.7f)
            ring(46f, 18.7f, ceramic, 17.2f, -1.8f)
            ring(49f, 16.5f, ceramic, 15.2f, -2f, .86f)
            ring(49.5f, 15.4f, seal, 14f, -2f)
            ring(50.8f, 14f, gold, 12.5f, -2f)
            ring(51.4f, 12.2f, gold, 11f, -2f)
            ring(51f, 11.1f, seal, 10f, -2f)
            ring(51.4f, 9.9f, graphite, 9.1f, -2f)
            pole(51.4f, graphite, -2f)
        }
        // A small enamel nib set in the tail, readable when sighting straight ahead.
        nib()
        inlays()
        // Soft grip pitched away from the trigger. A narrow ceramic heel protects its seam.
        profile(23f, vertical = true, squash = .38f) {
            pole(0f, graphite)
            ring(0f, 16f, graphite, 22f)
            ring(16f, 18.5f, ceramic, 24f, 23f)
            ring(25f, 17.5f, ceramic, 22f, 24f)
            ring(28f, 16.8f, ceramic, 21f, 25f, .85f)
            ring(29f, 16.3f, seal, 20f, 25f)
            ring(31f, 16f, gold, 20f, 25.5f)
            ring(32f, 15.8f, seal, 19.8f, 26f)
            ring(40f, 15f, rubber, 18f, 28f)
            ring(52f, 15.6f, rubber, 18.5f, 32.5f)
            for (i in 0..3) {
                val t = 56f + i * 7f
                val z = 33.8f + i * 2.25f
                val r = 16f + i * .16f
                ring(t, r, rubber, r + 3f, z)
                ring(t + 1.2f, r - .45f, seal, r + 2.55f, z + .4f)
                ring(t + 2.4f, r, rubber, r + 3f, z + .8f, 1.22f)
            }
            ring(88f, 16f, rubber, 19f, 44f)
            ring(91f, 15.5f, seal, 18.5f, 45f)
            ring(92f, 16.6f, ceramic, 19.6f, 45.5f)
            ring(97f, 16.6f, ceramic, 19.6f, 47f)
            ring(100f, 15f, ceramic, 18f, 47.5f, .84f)
            ring(101f, 13f, graphite, 16f, 47.5f)
            pole(101f, graphite, 47.5f)
        }
        // Curved pressure paddle and the slim guard that returns into the grip.
        profile(-18f, vertical = true, segments = 16) {
            pole(9f, graphite)
            ring(12f, 8f, graphite, 6f)
            ring(19f, 7.5f, gold, 5f, -15f)
            ring(28f, 7f, gold, 3.2f, -11f)
            ring(36f, 6f, gold, 3f, -13f)
            ring(39f, 5f, gold, 2f, -16f)
            pole(40f, gold, -16f)
        }
        profile(-46f, vertical = true, segments = 16) {
            pole(9f, graphite)
            ring(12f, 7.2f, graphite, 4.6f)
            ring(20f, 5f, graphite, 2.7f, -44f)
            ring(35f, 5f, graphite, 2.6f, -39f)
            ring(42f, 5.2f, graphite, 3.3f, -35f)
            ring(46f, 5.5f, graphite, 4.6f, -31f)
            ring(50f, 5.5f, graphite, 6f, -25f)
            pole(51f, graphite, -24f)
        }
        profile(-48f, segments = 16) {
            pole(-32f, graphite)
            ring(-29f, 5.2f, graphite, 2.6f, -47.5f)
            ring(-19f, 5.5f, graphite, 2.6f, -49f)
            ring(-2f, 5.8f, graphite, 2.7f, -49f)
            ring(9f, 7f, graphite, 3.3f, -47.5f)
            ring(17f, 9f, graphite, 5f, -46f)
            pole(23f, graphite)
        }
        // Saddle rail bridges the moving cylinder and the fixed receiver.
        profile(16f, squash = .42f) {
            pole(-86f, seal)
            ring(-81f, 10f, graphite, 5f)
            ring(-69f, 12f, graphite, 8f)
            ring(27f, 12f, graphite, 7f)
            ring(40f, 10f, graphite, 4f)
            pole(43f, seal)
        }
    }.build()

    fun accents() = Surface().apply {
        profile(AXIS) {
            ring(-192.6f, 11.1f, ink, light = .6f)
            ring(-191.4f, 12.1f, ink)
            ring(-185f, 12.1f, ink)
            ring(-184f, 11.1f, ink, light = .6f)
        }
    }.build()

    fun fittings() = Surface().apply {
        profile(CARTRIDGE) {
            pole(-82f, graphite)
            ring(-82f, 9f, graphite)
            ring(-81f, 13f, graphite)
            ring(-79f, 16f, ceramic, light = .8f)
            ring(-75f, 17.6f, ceramic)
            ring(-68f, 17.6f, ceramic)
            ring(-67f, 17f, seal)
            ring(-66f, 17.5f, gold)
            ring(-62.5f, 17.5f, gold)
            ring(-61.5f, 16.2f, seal)
            pole(-61.5f, seal)
        }
        profile(CARTRIDGE) {
            pole(7f, seal)
            ring(7f, 16.2f, seal)
            ring(8f, 17.5f, gold)
            ring(11.5f, 17.5f, gold)
            ring(12.5f, 17f, seal)
            ring(13.5f, 17.6f, ceramic)
            ring(20f, 17.6f, ceramic)
            ring(23f, 16.5f, ceramic)
            ring(25f, 14f, ceramic, light = .86f)
            ring(25f, 12f, graphite)
            ring(26f, 10.4f, gold)
            ring(26f, 9.2f, gold)
            ring(25f, 8.3f, seal)
            pole(25f, seal)
        }
        // Graduations hug the glass. No floating text or separate decal entities.
        for (i in -3..3) {
            val half = if (i % 3 == 0) .34f else .17f
            val z = -27f + 8f * i
            band(CARTRIDGE, 16.7f, z - .65f, z + .65f, -half, half, 0xfffcf1, 255)
        }
    }.build()

    fun pigment() = Surface().apply {
        profile(CARTRIDGE) {
            ring(-62f, 13f, ink, light = .54f)
            ring(-58f, 14.5f, ink)
            ring(-54f, 14.5f, ink)
            ring(-2f, 14.5f, ink)
            ring(2f, 14.5f, ink, light = .78f)
            ring(3f, 13f, ink)
            pole(3f, ink)
        }
        profile(CARTRIDGE) {
            ring(24.5f, 8.5f, ink, light = .6f)
            ring(26.4f, 8f, ink)
            pole(27.8f, ink)
        }
    }.build()

    fun glass() = Surface().apply {
        profile(CARTRIDGE, alpha = 40) {
            ring(-62f, 16.5f, clear)
            ring(7.5f, 16.5f, clear)
        }
        // Long glints and the narrow secondary reflection on the far edge.
        for (side in listOf(-1, 1)) {
            val a = side * .79f
            band(CARTRIDGE, 16.6f, -60f, 5f, a - .08f, a + .08f, 0xffffff, 140)
            val b = side * 1.03f
            band(CARTRIDGE, 16.6f, -58f, -6f, b - .027f, b + .027f, 0xffffff, 195)
        }
    }.build()

    private class Surface {
        private var vertices = IntArray(512)
        private var indices = IntArray(768)
        private var words = 0
        private var count = 0
        fun build() = Part(vertices.copyOf(words), indices.copyOf(count))

        private fun point(x: Float, y: Float, z: Float, rgb: Int, alpha: Int): Int {
            if (words + 4 > vertices.size) vertices = vertices.copyOf(vertices.size * 2)
            val id = words / 4
            vertices[words++] = (x * .001f).toRawBits()
            vertices[words++] = (y * .001f).toRawBits()
            vertices[words++] = (z * .001f).toRawBits()
            vertices[words++] = Integer.reverseBytes((rgb shl 8) or alpha)
            return id
        }

        private fun triangle(i: Int, j: Int, k: Int) {
            if (count + 3 > indices.size) indices = indices.copyOf(indices.size * 2)
            indices[count++] = i
            indices[count++] = j
            indices[count++] = k
        }

        // Two tapered facets make an angled nib. The opening is engraved into its base.
        fun nib() {
            fun p(x: Float, y: Float, color: Int) = point(x, y - 2f, 51.8f, color, 255)
            val tip = p(3.5f, 6.4f, 0xfff1c2)
            val left = p(-5.8f, -1.3f, 0xd0a061)
            val right = p(4.2f, -6.8f, 0xffebbc)
            val base = p(-2.7f, -5.1f, 0xc08845)
            val center = p(.2f, -.5f, 0xfff6dc)
            triangle(left, base, center)
            triangle(center, base, right)
            triangle(left, center, tip)
            triangle(center, right, tip)
            val slit = 0x273442
            val a = point(-1.2f, -2.7f, 52f, slit, 255)
            val b = point(-.2f, -3.3f, 52f, slit, 255)
            val c = point(3.5f, 4.4f, 52f, slit, 255)
            triangle(a, b, c)
        }

        // A swept graphite recess on each side carries a champagne inlay. Each
        // station follows the ellipse of the receiver directly underneath.
        fun inlays() {
            for (side in listOf(-1, 1)) {
                var previous = -1
                fun station(z: Float, rx: Float, ry: Float, axis: Float, y: Float, half: Float) {
                    val first = words / 4
                    fun edge(dy: Float, color: Int) {
                        val v = (y + dy * half - axis) / ry
                        point((rx * kotlin.math.sqrt(1 - v * v) + .32f) * side, y + dy * half, z, color, 255)
                    }
                    edge(-1f, 0xb9c1cc)
                    edge(-.86f, 0x26313d)
                    edge(-.1f, 0x24313e)
                    edge(.04f, 0xc69355)
                    edge(.32f, 0xffedc0)
                    edge(.43f, 0x182535)
                    edge(1f, 0x53606e)
                    if (previous >= 0) repeat(6) { j ->
                        val a = if (side > 0) previous + j else first + j
                        val b = if (side > 0) first + j else previous + j
                        triangle(a, a + 1, b)
                        triangle(a + 1, b + 1, b)
                    }
                    previous = first
                }
                station(-89f, 19.1f, 15f, 4.1f, 4.9f, .14f)
                station(-83f, 19.5f, 15f, 3.4f, 4.2f, .86f)
                station(-62f, 20.2f, 15.5f, 3f, 3f, 1.9f)
                station(-36f, 21f, 16f, 2.5f, 2.3f, 2.6f)
                station(-9f, 21.5f, 18f, .7f, 1.4f, 3.5f)
                station(12f, 21.15f, 19.45f, -.9f, .8f, 4.7f)
                station(20f, 21f, 20f, -1.5f, 1f, 4.5f)
                station(26f, 20.7f, 19.7f, -1.56f, 2f, 3.1f)
                station(30f, 20.48f, 19.45f, -1.6f, 3.8f, .2f)
            }
        }

        // Angle measured from the crown, positive toward the right.
        fun band(y: Float, r: Float, z0: Float, z1: Float, a0: Float, a1: Float, rgb: Int, alpha: Int) {
            val steps = 1 + ((a1 - a0) * 8).toInt()
            repeat(steps + 1) {
                val a = a0 + (a1 - a0) * it / steps
                val x = sin(a) * r
                val h = y + cos(a) * r
                val i = point(x, h, z0, rgb, alpha)
                point(x, h, z1, rgb, alpha)
                if (it > 0) {
                    triangle(i - 2, i - 1, i)
                    triangle(i, i - 1, i + 1)
                }
            }
        }

        fun profile(
            center: Float, vertical: Boolean = false, segments: Int = 32, squash: Float = 0f,
            alpha: Int = 255, draw: Profile.() -> Unit,
        ) = Profile(center, vertical, segments, squash, alpha).draw()

        inner class Profile(
            val center: Float, val vertical: Boolean, val n: Int, val squash: Float, val alpha: Int,
        ) {
            private var last = -1
            private var wasPole = false
            fun pole(t: Float, finish: IntArray, offset: Float = center) =
                ring(t, 0f, finish, 0f, offset)

            // Extrude in +Z, or -Y for the grip. A gently squared ellipse blends palm and barrel.
            fun ring(t: Float, width: Float, finish: IntArray, height: Float = width,
                     offset: Float = center, light: Float = 1f) {
                val pole = width == 0f
                val first = words / 4
                repeat(if (pole) 1 else n) { j ->
                    val a = j * (2f * PI.toFloat() / n)
                    val c = cos(a)
                    val s = sin(a)
                    val x = width * c * (1f + squash * s * s)
                    val h = offset + height * s * (1f + squash * c * c)
                    val face = if (pole) .3f else if (vertical) abs(c) * 1.6f - .8f else s
                    val rgb = shade(finish, face, light)
                    if (vertical) point(x, -t, h, rgb, alpha) else point(x, h, t, rgb, alpha)
                }
                if (last != -1) repeat(n) { j ->
                    val k = (j + 1) % n
                    if (!wasPole) triangle(last + j, last + k, if (pole) first else first + j)
                    if (!pole) triangle(if (wasPole) last else last + k, first + k, first + j)
                }
                last = first
                wasPole = pole
            }
        }

        private fun shade(ramp: IntArray, elevation: Float, light: Float): Int {
            val t = (elevation + 1f) * .5f * ramp.lastIndex
            val i = t.toInt().coerceIn(0, ramp.lastIndex - 1)
            fun channel(shift: Int): Int {
                val a = (ramp[i] shr shift) and 255
                val b = (ramp[i + 1] shr shift) and 255
                return ((a + (b - a) * (t - i)) * light + .5f).toInt()
            }
            return (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
        }
    }
}
