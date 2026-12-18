package com.blankcanvas.spatial.core.mesh

import com.blankcanvas.spatial.core.paint.ChunkRayBvh
import com.blankcanvas.spatial.core.paint.PaintableChunk

/** No camera images, persistent IDs or mesh copies. Bind a small set of points at rest,
 * then read only their indices. A replaced anchor must be explicitly selected again. */
internal class LandmarkBinding(val id: String, val reference: RigidLandmarks) {
    private var slots: IntArray? = null
    private var count = -1

    fun read(source: String, size: Int, at: (Int) -> Vec3f?): List<Vec3f>? {
        if (source != id || size !in 4..120_000 || reference.points.size !in 4..64) return null
        var indices = slots
        if (indices == null) {
            val matches = IntArray(reference.points.size) { -1 }
            val best = FloatArray(matches.size) { .009f * .009f }
            for (i in 0 until size) {
                val p = at(i) ?: continue
                for (j in matches.indices) {
                    val d = p.distanceSquaredTo(reference.points[j])
                    if (d < best[j]) {
                        best[j] = d
                        matches[j] = i
                    }
                }
            }
            if (matches.any { it < 0 } || matches.toSet().size != matches.size) return null
            count = size
            indices = matches
            slots = matches
        }
        if (count != size) return null
        val out = ArrayList<Vec3f>(indices.size)
        for (index in indices) out.add(at(index) ?: return null)
        return out
    }
}

/** The order matches MovingArtwork.reference. Never reuse an old half of a split object.
 * Report missing geometry immediately. Withhold a pose until both halves have fresh samples. */
internal class FurnitureObservations(parts: Map<String, RigidLandmarks>) {
    private class Part(val binding: LandmarkBinding) {
        var points: List<Vec3f>? = null
        var timestamp = -1L
    }
    private val sources = parts.mapValues { Part(LandmarkBinding(it.key, it.value)) }
    init { require(sources.size in 1..2 && parts.values.any { it.usable }) }

    fun contains(id: String) = id in sources

    fun remove(id: String, ms: Long, publish: (List<Vec3f>?) -> Unit) {
        val part = sources[id] ?: return
        if (ms < part.timestamp) return
        part.timestamp = ms
        for (source in sources.values) source.points = null
        publish(null)
    }

    fun read(id: String, size: Int, ms: Long, at: (Int) -> Vec3f?, publish: (List<Vec3f>?) -> Unit) {
        val part = sources[id] ?: return
        if (ms <= part.timestamp) return
        val points = part.binding.read(id,size,at) ?: return remove(id,ms,publish)
        part.timestamp = ms
        if (sources.size == 1) return publish(points)
        part.points = points
        if (sources.values.any { it.points == null }) return
        val oldest = sources.values.minBy { it.timestamp }
        if (sources.values.maxOf { it.timestamp } - oldest.timestamp > 160L) {
            oldest.points = null
            publish(null)
            return
        }
        val combined = sources.values.flatMap { checkNotNull(it.points) }
        for (source in sources.values) source.points = null
        publish(combined)
    }
}

internal enum class Interruption(val message: String) {
    SIMULATED("模拟遮挡"),
    PERSON("检测到人体网格"),
    NEW_SURFACE("前方出现新表面"),
    FEED_LOST("网格更新中断"),
}

/** A conservative whole-scene pause. This is not per-pixel depth occlusion.
 * Require several distinct foreground samples before an unlabelled object can interrupt. */
internal class ForegroundCheck(private val room: List<PaintableChunk>) {
    private val stack = IntArray(64)
    private val hit = ChunkRayBvh.Hit { _,_,_,_,_ -> }
    fun inspect(human: Boolean, eye: Vec3f, forward: Vec3f, points: List<Vec3f>): Interruption? {
        if (human) return Interruption.PERSON
        val found = ArrayList<Vec3f>(4)
        for (p in points) {
            val delta = p - eye
            val distance = delta.length()
            if (distance !in .16f..2.4f || delta.dot(forward) < .62f*distance) continue
            if (found.any { it.distanceSquaredTo(p) < .0064f }) continue
            val ray = delta * (1f/distance)
            var old = 9f
            for (part in room) {
                old = part.rayBvh.traceWithStack(eye, ray, .03f, old, hit, stack)
                if (old < distance+.16f) break
            }
            // Outside mapped surfaces there is no reliable depth to compare.
            if (old >= distance+.16f && old < 9f) {
                found.add(p)
                if (found.size == 4) return Interruption.NEW_SURFACE
            }
        }
        return null
    }
}
