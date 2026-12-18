package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.*
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

class PigmentLightTest {
    private fun display(code: Int): Int {
        val v = code / 255.0
        return (255 * if (v <= .0031308) v * 12.92 else 1.055 * v.pow(1 / 2.4) - .055).roundToInt()
    }

    private fun upload(src: ByteArray, offset: Int = 0): ByteArray {
        val order = ByteOrder.nativeOrder()
        val raw = ByteBuffer.wrap(src).order(order).getInt(offset)
        return ByteBuffer.allocate(4).order(order).putInt(PigmentLight.packed(raw)).array()
    }

    private fun rgba(argb: Int) = byteArrayOf(
        (argb ushr 16).toByte(), (argb ushr 8).toByte(), argb.toByte(), (argb ushr 24).toByte(),
    )
    private val swatches = listOf(BlankCanvasPalette.ELECTRIC_CYAN, BlankCanvasPalette.CORAL_ORANGE,
        BlankCanvasPalette.ULTRA_VIOLET)

    @Test fun allChannelsAreMonotoneAndCoverageAndOrderSurvivePacking() {
        var last = -1
        for (n in 0..255) {
            val src = byteArrayOf(n.toByte(), (255-n).toByte(), (n xor 71).toByte(), (n xor 137).toByte())
            val out = upload(src)
            for (i in 0..2) assertEquals(PigmentLight.channel(src[i]), out[i])
            assertEquals(src[3], out[3])
            val code = out[0].toInt() and 255
            assertTrue(code >= last)
            assertTrue(abs(display(code) - n) <= 6)
            last = code
        }
    }

    @Test fun measuredSwatchesStayWithinOneDisplayCodeAndOldSavesAreNeverConvertedInPlace() {
        val original = swatches.toIntArray() + intArrayOf(0x42FF5E3A, 0x008A4FFF)
        val xyz = floatArrayOf(0f,0f,0f, 0f,.1f,0f, .1f,0f,0f)
        val buffer = SurfacePaintBuffer(128)
        val snapshot = SurfacePaintSnapshot(FloatArray(original.size * 9) { xyz[it % 9] }, original.copyOf())
        buffer.restoreActiveSnapshot(snapshot)
        val bytes = buffer.geometryPage(0).colors
        original.forEachIndexed { t, color ->
            val target = rgba(color)
            repeat(3) { i ->
                val pos = 12*t + 4*i
                val raw = bytes.copyOfRange(pos, pos+4)
                assertArrayEquals(target, raw)
                val out = upload(bytes, pos)
                repeat(3) { k -> assertTrue(abs(display(out[k].toInt() and 255) - (target[k].toInt() and 255)) <= 1) }
                assertEquals(target[3], out[3])
            }
        }
        assertArrayEquals(original, buffer.exportActiveSnapshot().triangleArgb)
    }

    @Test fun fillAndRibbonAgreeAndUnpaintedBackgroundIsUntouched() {
        val chunk = PaintableChunk(SpatialMeshChunkData("tile","desk",
            floatArrayOf(0f,0f,0f, 0f,0f,.4f, .4f,0f,0f), FloatArray(9){if(it%3==1) 1f else 0f},
            intArrayOf(0,1,2), Array(3){SemanticCategory.TABLE}, SemanticCategory.TABLE))
        fun write(background: Boolean = false) = ByteBuffer.allocate(4).also {
            chunk.writeSingleVertexColor(0,it,backgroundOnly=background)
        }.array()
        val original = write(true)
        for (argb in swatches) {
            chunk.paintIndices(intArrayOf(0,1,2),PaintColor.fromArgb(argb),PaintOwner.PLAYER)
            assertArrayEquals(upload(rgba(argb)),write())
            assertArrayEquals(original,write(true))
            assertEquals(argb,chunk.getVertexColorArgb(0))
        }
    }
}
