package com.blankcanvas.spatial.core.mesh

import java.nio.ByteOrder
import kotlin.math.pow
import kotlin.math.roundToInt

/** Palette and saved ink use sRGB. PICO's unlit vertex stream expects linear
 * UNORM. Convert RGB once in the upload copy only. Alpha is coverage. */
internal object PigmentLight {
    private val linear = IntArray(256) { code ->
        val s = code / 255.0
        val v = if (s <= .04045) s / 12.92 else ((s + .055) / 1.055).pow(2.4)
        (v * 255.0).roundToInt()
    }
    private val little = ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN

    fun channel(code: Byte): Byte = linear[code.toInt() and 255].toByte()

    /** Packed RGBA using the same order as DynamicColorMesh's native IntBuffer. */
    fun packed(value: Int): Int {
        val v = if (little) value else Integer.reverseBytes(value)
        val result = (v and -0x1000000) or
            (linear[v ushr 16 and 255] shl 16) or
            (linear[v ushr 8 and 255] shl 8) or linear[v and 255]
        return if (little) result else Integer.reverseBytes(result)
    }
}
