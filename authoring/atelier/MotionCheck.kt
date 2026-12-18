package com.blankcanvas.spatial.core.mesh

import java.io.File
import java.lang.management.ManagementFactory
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

// Standalone offline harness. This class mirrors the CPU data record and is NOT an Android source.
internal class AtelierHorizon {
    lateinit var vertices: IntArray
    lateinit var indices: IntArray
}

private fun readHorizon(path: String): AtelierHorizon {
    val bytes = File(path).readBytes()
    val src = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    src.position(bytes.size - 24920 * 9 - 27373 * 6 - 8)
    val n = src.int
    val m = src.int
    check(n == 24920 && m == 27373)
    val horizon = AtelierHorizon()
    val vertices = IntArray(n * 4)
    for (i in 0 until n) {
        for (j in 0..2) vertices[4 * i + j] = (src.short / 500f).toRawBits()
    }
    for (i in 0 until n) {
        val red = src.get().toInt() and 255
        val green = src.get().toInt() and 255
        val blue = src.get().toInt() and 255
        vertices[4*i+3] = red or (green shl 8) or (blue shl 16) or -0x1000000
    }
    horizon.vertices = vertices
    horizon.indices = IntArray(m*3) { src.short.toInt() and 65535 }
    println("Fingerprint " + vertices.contentHashCode() + " / " + horizon.indices.contentHashCode())
    return horizon
}

private fun loop(model: AtelierBreeze, buffer: ByteBuffer, frames: Int): Int {
    var count = 0
    repeat(frames) {
        if (model.step(1f / 90f, false)) {
            buffer.clear()
            check(model.write(buffer))
            ++count
        }
    }
    return count
}

fun main(args: Array<String>) {
    val horizon = readHorizon(args.firstOrNull() ?: "coast.bin")
    val model = checkNotNull(AtelierBreeze.split(horizon))
    val rest = model.packed.copyOf()
    val buffer = ByteBuffer.allocateDirect(rest.size*4).order(ByteOrder.LITTLE_ENDIAN)
    println("Moving " + rest.size/4 + " vertices, " + model.indices.size/3 + " tris, static " + model.staticIndices.size/3 + " tris")
    check(!model.step(.2f, true))
    check(!model.step(Float.NaN, false))
    check(!model.step(-1f, false))
    check(model.packed.contentEquals(rest))
    val prior = rest.copyOf()
    val maxDelta = FloatArray(3)
    val maxRange = FloatArray(3)
    var count = 0
    var frame = 0
    while (frame <= 90*241) {
        if (frame > 0 && model.step(1f / 90f, false)) {
            count++
            for (i in rest.indices step 4) {
                val component = if (i < 588*4) 0 else if (i < 980*4) 1 else 2
                var delta = 0f
                var span = 0f
                for (j in 0..2) {
                    val f = Float.fromBits(model.packed[i+j])
                    check(f.isFinite())
                    val d = f - Float.fromBits(prior[i+j])
                    val r = f - Float.fromBits(rest[i+j])
                    delta += d*d
                    span += r*r
                }
                check(model.packed[i+3] == rest[i+3])
                if (component == 0) {
                    val x = Float.fromBits(model.packed[i])
                    val y = Float.fromBits(model.packed[i+1])
                    val z = Float.fromBits(model.packed[i+2])
                    check(y > -1.08f + .065f * sqrt(x*x + z*z) - .001f)
                }
                maxDelta[component] = maxOf(maxDelta[component], sqrt(delta))
                maxRange[component] = maxOf(maxRange[component], sqrt(span))
            }
            model.packed.copyInto(prior)
        }
        if (frame % 90 == 0 && frame <= 90*40) {
            val data = ByteArray(rest.size*4)
            check(model.write(ByteBuffer.wrap(data)))
            File("breeze" + frame/90 + ".bin").writeBytes(data)
        }
        frame++
    }
    println("Uploads over 241 seconds at 90 Hz = " + count)
    println("Max interframe displacement, metres " + maxDelta.contentToString())
    println("Max deviation from rest, metres " + maxRange.contentToString())
    repeat(1000) { check(!model.step(.03f,true)) }
    check(model.packed.contentEquals(prior))
    check(model.indices.size + model.staticIndices.size == horizon.indices.size)
    loop(model, buffer, 45000)
    val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
    val id = Thread.currentThread().id
    val bytes = bean.getThreadAllocatedBytes(id)
    val started = System.nanoTime()
    val updates = loop(model, buffer, 90000)
    val elapsed = System.nanoTime() - started
    val allocation = bean.getThreadAllocatedBytes(id) - bytes
    println("$updates updates over 90000 ticks, " + elapsed/updates + " ns/sample and pack, $allocation bytes allocated in benchmark loop")
}
