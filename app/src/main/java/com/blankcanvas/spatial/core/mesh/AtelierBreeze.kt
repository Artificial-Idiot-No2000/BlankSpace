package com.blankcanvas.spatial.core.mesh

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Extract a small, independent offshore pass once. The SEA2 room, the full horizon
 * and all paint addresses stay immutable. Coordinates are in metres, Y up.
 */
internal class AtelierBreeze private constructor(
    val staticIndices: IntArray,
    val indices: IntArray,
    val packed: IntArray,
) {
    private val rest = FloatArray(packed.size) { i ->
        if (i % 4 == 3) 0f else Float.fromBits(packed[i])
    }
    private var time = 0.0
    private var pending = 0.0
    private var cadence = 0.0
    private var fade = 0f

    /** No catch-up uploads after a pause or a slow frame. Leave the last good pose in place. */
    fun step(dtSeconds: Float, economy: Boolean): Boolean {
        if (economy || !dtSeconds.isFinite() || dtSeconds <= 0f) return false
        val dt = dtSeconds.coerceAtMost(.1f).toDouble()
        pending += dt
        cadence += dt
        if (cadence < STEP) return false
        cadence %= STEP
        time = (time + pending) % LOOP
        fade = (fade + pending.toFloat()).coerceAtMost(1f)
        pending = 0.0
        val phase = (time * (2 * PI / LOOP)).toFloat()
        val strength = fade * fade * (3f - 2f * fade)
        ripples(phase, strength)
        sailboats(phase, strength)
        gulls(phase, strength)
        return true
    }

    /** Also used for the SDK callback. No new IntBuffer view or arrays on the frame path. */
    fun write(target: ByteBuffer): Boolean {
        if (target.remaining() < packed.size * Int.SIZE_BYTES) return false
        target.order(ByteOrder.nativeOrder())
        for (word in packed) target.putInt(word)
        return true
    }

    private fun position(i: Int, x: Float, y: Float, z: Float) {
        packed[i] = x.toRawBits()
        packed[i + 1] = y.toRawBits()
        packed[i + 2] = z.toRawBits()
    }

    // Short strokes of light broaden at passing wave crests. A second, oblique
    // swell breaks up synchronous pulsing. Keep every streak close to the water.
    private fun ripples(t: Float, strength: Float) {
        var i = 0
        while (i < GLINT_VERTICES * 4) {
            val x = (rest[i] + rest[i + 8]) * .5f
            val z = (rest[i + 2] + rest[i + 10]) * .5f
            val swell = sin(31f * t + z * 1.87f + x * .69f)
            val cross = sin(62f * t + z * 2.03f - x * 3.11f)
            val light = .53f + .29f * swell + .18f * cross
            val width = 1f + (light * 1.22f - .71f) * strength
            val dx = .104f * swell * strength
            val dz = .055f * cross * strength
            val crest = light * light * .037f * strength
            var q = 0
            while (q < 4) {
                val k = i + q * 4
                val rise = if (q == 1) crest else if (q == 3) -.004f * strength else 0f
                position(k, x + dx + (rest[k] - x) * width, rest[k + 1] + rise,
                    z + dz + (rest[k + 2] - z) * width)
                q++
            }
            i += 16
        }
    }

    // Roll about the local waterline, keeping the shadow footprint on the sea.
    private fun sailboats(t: Float, strength: Float) {
        for (boat in 0 until BOAT_COUNT) {
            val first = (GLINT_VERTICES + boat * BOAT_SIZE) * 4
            val pivot = first + 12 * 4 // centre of the twelve-sided shadow
            val x = rest[pivot]
            val y = rest[pivot + 1]
            val z = rest[pivot + 2]
            val d = sqrt(x * x + z * z)
            val rightX = -z / d
            val rightZ = x / d
            val wave = (42 + boat % 3 * 5) * t + 2.31f * boat
            val side = .052f * sin(13f * t + boat) * strength
            val rise = (.017f * sin(wave) + .006f * sin(2f * wave + .4f)) * strength
            val roll = (.031f * cos(wave) + .009f * sin(61f * t + boat)) * strength
            val c = cos(roll)
            val s = sin(roll)
            for (v in 0 until BOAT_SIZE) {
                val k = first + 4 * v
                val u = (rest[k] - x) * rightX + (rest[k + 2] - z) * rightZ
                val h = rest[k + 1] - y
                val shade = v < 13
                val shift = if (shade) side else side + u * (c - 1f) - h * s
                var height = if (shade) h else h * c + u * s + rise
                if (v == BOAT_SIZE - 1) height += .014f * sin(294f * t + boat) * strength
                position(k, rest[k] + shift * rightX, y + height, rest[k + 2] + shift * rightZ)
            }
        }
    }

    // Three birds share the leading thermal. The rest glide above the side bays.
    // Hinge each wing at the body and lag its tip on the occasional recovery beat.
    private fun gulls(t: Float, strength: Float) {
        for (bird in 0 until BIRD_COUNT) {
            val first = (GLINT_VERTICES + BOAT_COUNT * BOAT_SIZE + bird * BIRD_SIZE) * 4
            val x = rest[first]
            val y = rest[first + 1]
            val z = rest[first + 2]
            val d = sqrt(x * x + z * z)
            val rightX = -z / d
            val rightZ = x / d
            val leader = if (bird < 3) 0 else bird
            val drift = (6 + leader % 4) * t + leader * 1.826f
            val beat = 361f * t + bird * 1.461f
            val recovery = ((sin(33f * t + bird * 2.149f) - .61f) / .39f).coerceAtLeast(0f)
            val swing = sin(drift)
            val slide = strength * (2.83f * swing + .12f * sin(15f * t + bird))
            val lift = strength * (.43f * sin(drift * 2f) + .137f * cos(19f * t + bird))
            val approach = .86f * cos(drift) * strength
            val bank = (-.23f * swing + .066f * cos(21f * t + bird)) * strength
            val yaw = .34f * cos(drift) * strength
            val yawCos = cos(yaw)
            val yawSin = sin(yaw)
            val stroke = recovery * strength * .255f
            val flap = stroke * sin(beat)
            val tip = stroke * sin(beat - .65f)
            for (wing in 0..1) {
                val sign = if (wing == 0) -1f else 1f
                val tilt = bank + sign * flap
                val c = cos(tilt)
                val s = sin(tilt)
                for (j in 0..6) {
                    val k = first + 4 * (wing * 7 + j)
                    val dx = rest[k] - x
                    val dy = rest[k + 1] - y
                    val dz = rest[k + 2] - z
                    val u = dx * rightX + dz * rightZ
                    val w = dz * rightX - dx * rightZ
                    val span = u * c - dy * s
                    // Preserve a legible trailing edge on the thin outer flight feather.
                    val bend = if (j == 6) abs(u) * (.4f * (tip - flap) - .092f * strength) else 0f
                    val h = dy * c + u * s + bend
                    val lateral = slide + span * yawCos + w * yawSin
                    val ahead = approach + w * yawCos - span * yawSin
                    position(k, x + rightX * lateral - rightZ * ahead, y + lift + h,
                        z + rightZ * lateral + rightX * ahead)
                }
            }
        }
    }

    companion object {
        private const val STEP = 1.0 / 24.0
        private const val LOOP = 240.0
        // SEA2 offshore layout, audited by motion_tags.py. No colour-key picking.
        private const val GLINT_START = 4972
        private const val GLINT_VERTICES = 147 * 4
        private const val BOAT_START = 24430
        private const val BOAT_COUNT = 7
        private const val BOAT_SIZE = 56
        private const val BIRD_COUNT = 7
        private const val BIRD_SIZE = 14
        private const val MOVING = GLINT_VERTICES + BOAT_COUNT * BOAT_SIZE + BIRD_COUNT * BIRD_SIZE

        private fun local(i: Int): Int = when {
            i in GLINT_START until (GLINT_START + GLINT_VERTICES) -> i - GLINT_START
            i >= BOAT_START -> i - BOAT_START + GLINT_VERTICES
            else -> -1
        }

        // Pigment and display conversion can change independently of the topology.
        private fun positionHash(vertices: IntArray): Int {
            var hash = 1
            for (i in vertices.indices step 4) {
                hash = 31 * hash + vertices[i]
                hash = 31 * hash + vertices[i + 1]
                hash = 31 * hash + vertices[i + 2]
            }
            return hash
        }

        /** Future rebakes with another topology safely retain the complete static horizon. */
        fun split(data: AtelierHorizon): AtelierBreeze? {
            val vertices = data.vertices
            val faces = data.indices
            if (vertices.size != 24920 * 4 || faces.size != 27373 * 3 ||
                positionHash(vertices) != -679421497 || faces.contentHashCode() != 1780809478) return null
            val moving = IntArray(4 * MOVING)
            vertices.copyInto(moving, 0, 4 * GLINT_START, 4 * (GLINT_START + GLINT_VERTICES))
            vertices.copyInto(moving, 4 * GLINT_VERTICES, 4 * BOAT_START)
            val count = faces.count { local(it) >= 0 }
            val still = IntArray(faces.size - count)
            val animated = IntArray(count)
            var fixed = 0
            var output = 0
            for (i in faces.indices step 3) {
                val active = local(faces[i]) >= 0
                for (k in i..i + 2) {
                    val v = local(faces[k])
                    if ((v >= 0) != active || v >= MOVING) return null
                    if (active) animated[output++] = v else still[fixed++] = faces[k]
                }
            }
            return AtelierBreeze(still, animated, moving)
        }
    }
}
