package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.AtelierBreeze
import com.blankcanvas.spatial.core.mesh.AtelierRoom
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class AtelierBreezeTest {
    private fun horizon() = File("src/main/assets", AtelierRoom.ASSET).inputStream().use { file ->
        requireNotNull(AtelierRoom.load(file).first().atelier).horizon
    }

    @Test fun splitPreservesEveryOffshoreTriangleAndRejectsNewLayouts() {
        val data = horizon()
        val before = data.vertices.copyOf()
        val indices = data.indices.copyOf()
        val model = requireNotNull(AtelierBreeze.split(data))
        assertEquals(1078 * 4, model.packed.size)
        assertEquals(637 * 3, model.indices.size)
        assertEquals(indices.size, model.indices.size + model.staticIndices.size)
        var still = 0
        var animated = 0
        for (vertex in indices) {
            val local = when (vertex) {
                in 4972 until 5560 -> vertex - 4972
                in 24430 until 24920 -> vertex - 24430 + 588
                else -> -1
            }
            if (local < 0) {
                assertEquals(vertex, model.staticIndices[still++])
            } else {
                assertEquals(local, model.indices[animated++])
                for (k in 0..3) assertEquals(before[4 * vertex + k], model.packed[4 * local + k])
            }
        }
        assertTrue(model.step(.05f, false))
        assertArrayEquals(before, data.vertices)
        assertArrayEquals(indices, data.indices)
        data.indices[0] = data.indices[1]
        assertNull(AtelierBreeze.split(data))
    }

    @Test fun economyAndInvalidTimesFreezeClockWhileSlowFramesDoNotQueueUploads() {
        val model = requireNotNull(AtelierBreeze.split(horizon()))
        val initial = model.packed.copyOf()
        for (dt in floatArrayOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertFalse(model.step(dt, false))
        }
        repeat(100) { assertFalse(model.step(.1f, true)) }
        assertFalse(model.step(.01f, false))
        assertArrayEquals(initial, model.packed)
        assertTrue(model.step(12f, false))
        val paused = model.packed.copyOf()
        assertFalse(initial.contentEquals(paused))
        repeat(100) { assertFalse(model.step(.1f, true)) }
        assertArrayEquals(paused, model.packed)
        assertFalse(model.step(.001f, false))
    }

    @Test fun cadenceIsBoundedAndWritesExactlyOneReusableInterleavedStream() {
        val model = requireNotNull(AtelierBreeze.split(horizon()))
        val storage = model.packed
        val rest = storage.copyOf()
        var updates = 0
        repeat(900) { if (model.step(1f / 90f, false)) updates++ }
        assertEquals(240, updates)
        assertSame(storage, model.packed)
        val out = ByteBuffer.allocateDirect(storage.size * 4 + 8).order(ByteOrder.nativeOrder())
        out.putInt(47)
        assertTrue(model.write(out))
        assertEquals(4, out.remaining())
        assertFalse(model.write(out))
        assertEquals(4, out.remaining())
        out.flip()
        assertEquals(47, out.int)
        for (i in storage.indices) {
            assertEquals(storage[i], out.int)
            if (i % 4 == 3) assertEquals(rest[i], storage[i])
            else assertTrue(Float.fromBits(storage[i]).isFinite())
        }
        for (vertices in listOf(0 until 588, 588 until 980, 980 until 1078)) {
            assertTrue(vertices.any { v -> storage[4 * v] != rest[4 * v] })
        }
    }
}
