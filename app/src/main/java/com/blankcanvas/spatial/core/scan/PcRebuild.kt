package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.RealMeshSource
import com.blankcanvas.spatial.core.mesh.SemanticCategory
import com.blankcanvas.spatial.core.mesh.SpatialMeshChunkData
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.scan.DepthFrame.Companion.CX
import com.blankcanvas.spatial.core.scan.DepthFrame.Companion.CY
import com.blankcanvas.spatial.core.scan.DepthFrame.Companion.H
import com.blankcanvas.spatial.core.scan.DepthFrame.Companion.W
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.DigestInputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.UUID
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Single frozen-room handoff. Only explicitly selected WALK jobs write a file.
 * Keep masks, native meshes, camera images, project IDs and time on the headset.
 * See scripts/pc_rebuild.py for the other half of the big-endian wire format.
 */
internal object PcRebuild {
    // Fixed messages only. Exceptions may otherwise disclose a path or transfer code.
    internal enum class Issue(val hint: String) {
        PREPARE("未能导出 · 请让墙角和家具同框"),
        TRANSFER("电脑回传中断 · 请检查 USB 和编号"),
        TIMED_OUT("等待电脑超时 · 可提前在电脑选等待一次"),
        CANCELLED("已选择本机计算"),
        FILE("回传文件未通过检查 · 请重新接收"),
        SURFACE("回传面异常 · 已保留本机表面"),
        EVIDENCE("多角度支持不足 · 换个位置看同一处"),
        MASKED("遮挡复核后有效面不足 · 请换个角度"),
        OVERLAP("与房间重合不足 · 请连同墙角一起扫"),
        OTHER("电脑表面未能合入 · 已保留本机结果"),
    }
    internal class Refused(val issue: Issue, val retained: Int = 0, val incoming: Int = 0) :
        IllegalArgumentException(issue.name)

    private const val IN_MAGIC = "BSCAN001"
    private const val OUT_MAGIC = "BMESH001"
    private const val HEADER = 8 + 32 + 3 * 4
    private const val VERTICES = 60_000
    private const val FACES = 90_000
    private const val GRID_MM = 25
    private const val MAX_STEREO_VIEWS = 12
    private const val SCALE = 10_000f

    // Always top-down, positive axial Z, 0.1 mm per unsigned short. Zero is
    // reserved for missing, invalid and intentionally withheld measurements.
    internal class View(val pose: DepthPose, val depth: ShortArray, val blocked: BooleanArray?)

    /** Only these deduplicated exposures and this calibrated lens can be sent
     * to StereoSolve. Keep its RGB and high-resolution depth out of Job. */
    internal class Plan(
        val frames: List<DepthFrame>,
        val lens: DepthLens,
        val guards: List<SpatialMeshChunkData>,
        val excluded: TransientExclusion,
        val rig: CameraCorrection?,
        val budget: Int,
        val base: ScanResult,
    ) {
        fun export(
            folder: File,
            solved: List<DepthFrame> = frames,
            stereoRequested: Boolean = false,
        ): Job = encode(folder, this, solved, stereoRequested)
    }

    fun export(
        folder: File,
        room: List<SpatialMeshChunkData>,
        veto: List<SpatialMeshChunkData>,
        frames: List<DepthFrame>,
        excluded: TransientExclusion,
    ): Job = plan(room, veto, frames, excluded).export(folder)

    fun plan(
        room: List<SpatialMeshChunkData>,
        veto: List<SpatialMeshChunkData>,
        frames: List<DepthFrame>,
        excluded: TransientExclusion,
    ): Plan {
        require(excluded.reliable && room.isNotEmpty() && room.none { it.id == CrossViewDepth.ID })
        val reference = room + veto
        val faces = reference.sumOf { it.triangleCount.toLong() }
        require(faces in 1..156_000)
        val budget = min(FACES, 160_000 - faces.toInt())
        val valid = frames.filter { !it.referenceOnly && it.pose.valid() }
            .distinctBy { it.pixels.contentHashCode() }
        require(valid.size in 5..DepthBursts.WALK_LIMIT)
        val sampleCount = min(12, valid.size)
        val sample = List(sampleCount) { valid[it * valid.lastIndex / (sampleCount - 1)] }
        val alignment = RoomAlignment.align(reference, sample, excluded)
        val good = alignment.views.filter { it.usable }
        val lens = requireNotNull(alignment.lens)
        require(good.size >= 2)

        val base = ScanResult(room, requested = true, views = valid.size, aligned = good.size,
            roomSamples = sample.size,
            correctionMm = alignment.correctionMm, rotationMdeg = alignment.milliDegrees,
            checkMm = alignment.checkMm, checkP95Mm = alignment.checkP95Mm, constrained = alignment.constrained,
            fitMm = good.map { it.fit.medianMm }.sorted()[good.size / 2],
            fit75Mm = good.map { it.fit.p75Mm }.sorted()[good.size / 2],
            fitSamples = good.sumOf { it.fit.samples }, mode = DetailMode.WALK)
        return Plan(valid, lens, WalkVolume.guards(reference), excluded,
            alignment.rig.takeIf { alignment.constrained }, budget, base)
    }

    private fun encode(folder: File, plan: Plan, solved: List<DepthFrame>, stereoRequested: Boolean): Job {
        val lens = plan.lens
        val excluded = plan.excluded
        require(excluded.reliable)
        val guards = plan.guards
        val budget = plan.budget
        val views = ArrayList<View>()
        val encoded = ArrayList<ShortArray>()
        var seeds = 0
        var blocked = 0
        var stereoSites = 0
        var stereoViews = 0
        for ((index, frame) in plan.frames.withIndex()) {
            val pose = plan.rig?.apply(frame.pose) ?: frame.pose
            val guard = if (guards.isEmpty()) null else DepthReference(guards, pose, excluded)
            val mask = guard?.let { BooleanArray(W * H) }
            val depth = ShortArray(W * H)
            var usable = 0
            for (y in 0 until H) for (x in 0 until W) {
                val i = y * W + x
                val v = if (lens.invertY) H - 1 - y else y
                val u = x.toFloat()
                val row = v.toFloat()
                if (guard != null && guard.protected(guard.index(lens.dx(u), lens.dy(row)))) {
                    mask!![i] = true
                    blocked++
                    continue
                }
                val range = frame.pixels[v * W + x]
                if (!DepthFrame.usable(range)) continue
                val z = lens.axial(u, row, range)
                if (z !in .35f..5.5f) continue
                if (excluded.count > 0 && excluded.contains(lens.point(pose, u, row, z))) {
                    blocked++
                    continue
                }
                depth[i] = (z * SCALE).roundToInt().toShort()
                usable++
            }
            if (usable >= 360) {
                // The returned mesh is always verified against independent
                // native measurements, including where the export changed.
                views.add(View(pose, depth, mask))
                seeds += usable
                val solvedFrame = if (stereoRequested && stereoViews < MAX_STEREO_VIEWS &&
                    solved.size == plan.frames.size) solved[index] else null
                val layer = solvedFrame?.takeIf {
                    !it.referenceOnly && it.pose == frame.pose && it.pixels === frame.pixels
                }?.layer?.takeIf {
                    it.lens == lens && it.checkMm in 0..24 && it.samples in 480..it.depth.size &&
                        it.anchorCount >= 97 && it.baselineMm in 26..124 && it.offsetMm in -48..48
                }
                if (layer == null) {
                    encoded.add(depth)
                } else {
                    val output = depth.copyOf()
                    val changed = refine(depth, output, pose, layer, guard, excluded)
                    if (changed > 0) stereoViews++
                    stereoSites += changed
                    encoded.add(if (changed == 0) depth else output)
                }
            }
        }
        require(views.size >= 5)
        val linked = views.any { a ->
            views.any { b ->
                val delta = a.pose.eye - b.pose.eye
                abs(a.pose.ms - b.pose.ms) >= 140 && a.pose.forward.dot(b.pose.forward) >= .5f &&
                    delta.lengthSquared() <= 1.21f &&
                    min(delta.cross(a.pose.forward).lengthSquared(), delta.cross(b.pose.forward).lengthSquared()) >= .0049f
            }
        }
        require(linked)
        val base = plan.base.copy(stereoRequested = stereoRequested,
            volume = VolumeResult(connected = views.size, gridMm = GRID_MM, seeds = seeds, blocked = blocked,
                stereoSites = stereoSites))

        require(folder.isDirectory || folder.mkdirs())
        val nonce = UUID.randomUUID()
        val code = nonce.toString().take(8).uppercase()
        val input = File(folder, "$code.bscan")
        val output = File(folder, "$code.bmesh")
        val tmp = File(folder, "$code.partial")
        check(!input.exists() && !output.exists() && tmp.createNewFile())
        val sha = MessageDigest.getInstance("SHA-256")
        try {
            val hash = tmp.outputStream().buffered().use { raw ->
                val writer = DataOutputStream(DigestOutputStream(raw, sha))
                writer.writeBytes(IN_MAGIC)
                writer.writeLong(nonce.mostSignificantBits)
                writer.writeLong(nonce.leastSignificantBits)
                writer.writeInt(views.size)
                writer.writeInt(budget)
                writer.writeFloat(lens.fx)
                writer.writeFloat(lens.fy)
                val pixels = ByteBuffer.allocate(W * H * 2)
                for ((index, view) in views.withIndex()) {
                    for (v in listOf(view.pose.eye, view.pose.forward, view.pose.up)) {
                        writer.writeFloat(v.x)
                        writer.writeFloat(v.y)
                        writer.writeFloat(v.z)
                    }
                    pixels.asShortBuffer().put(encoded[index])
                    writer.write(pixels.array())
                }
                sha.digest().also { raw.write(it) }
            }
            check(tmp.renameTo(input))
            return Job(input, output, code, hash, views, lens, budget, base, excluded, stereoViews)
        } finally {
            tmp.delete()
        }
    }

    /**
     * Keep one vote per native ray. StereoLayer values are already axial,
     * at 4× resolution in the sensor's original row order. Neither fill a
     * missing native sample nor use an occlusion boundary as an anchor.
     */
    private fun refine(
        native: ShortArray, output: ShortArray, pose: DepthPose, layer: StereoLayer,
        guard: DepthReference?, excluded: TransientExclusion,
    ): Int {
        val lens = layer.lens
        val samples = FloatArray(16)
        val neighbors = intArrayOf(-1, 1, -W, W)
        var changed = 0
        for (y in 1 until H - 1) {
            val v = if (lens.invertY) H - 1 - y else y
            ray@ for (x in 1 until W - 1) {
                val i = y * W + x
                val original = native[i].toInt() and 65535
                val z = original / SCALE
                if (z !in .35f..2.4f) continue
                for (offset in neighbors) {
                    val adjacent = (native[i + offset].toInt() and 65535) / SCALE
                    if (abs(adjacent - z) > .012f + .013f * z) continue@ray
                }
                var count = 0
                for (dy in 0..3) for (dx in 0..3) {
                    val high = layer.depth[(v * 4 + dy) * (W * 4) + (x * 4 + dx)]
                    if (high == 0f) continue
                    if (high !in .35f..2.4f || abs(high - z) > .008f + .007f * z) continue@ray
                    if (guard != null || excluded.count > 0) {
                        val u = x + (dx - 1.5f) * .25f
                        val row = v + (dy - 1.5f) * .25f
                        if (guard != null && guard.protected(guard.index(lens.dx(u), lens.dy(row)))) continue@ray
                        if (excluded.count > 0 && excluded.contains(lens.point(pose, u, row, high))) continue@ray
                    }
                    samples[count++] = high
                }
                if (count < 3) continue
                samples.sort(0, count)
                if (samples[count - 1] - samples[0] > .010f + .005f * z) continue
                val median = (samples[(count - 1) / 2] + samples[count / 2]) * .5f
                val correction = ((median - z) * .45f).coerceIn(-.005f, .005f)
                val code = ((z + correction) * SCALE).roundToInt()
                if (code == original) continue
                if (excluded.count > 0 && excluded.contains(lens.point(pose, x.toFloat(), v.toFloat(), code / SCALE)))
                    continue
                output[i] = code.toShort()
                changed++
            }
        }
        return changed
    }

    internal class Job(
        val input: File,
        val output: File,
        val code: String,
        private val hash: ByteArray,
        private val views: List<View>,
        private val lens: DepthLens,
        private val budget: Int,
        private val base: ScanResult,
        private val excluded: TransientExclusion,
        val stereoViews: Int,
    ) {
        fun announce(to: PcStandby?): Boolean = to?.offer(code, hash) == true
        val stereoSites get() = base.volume.stereoSites
        val gridMm get() = base.volume.gridMm

        private fun header(reader: DataInputStream): Pair<Int, Int> {
            val magic = ByteArray(8)
            reader.readFully(magic)
            require(magic.contentEquals(OUT_MAGIC.toByteArray()))
            val digest = ByteArray(32)
            reader.readFully(digest)
            require(MessageDigest.isEqual(hash, digest))
            require(reader.readInt() == GRID_MM)
            val n = reader.readInt()
            val count = reader.readInt()
            if (n !in 3..VERTICES || count !in 1..budget) throw Refused(Issue.FILE)
            return n to count
        }

        /** A manual file copy can expose a partial result for several polls.
         * Reject stale or oversized headers before waiting for the payload. */
        fun ready(): Boolean {
            val size = output.length()
            if (size < HEADER) return false
            val (n, t) = DataInputStream(output.inputStream().buffered()).use(::header)
            val expected = HEADER + 12L * (n + t) + 32
            require(size <= expected)
            return size == expected
        }

        fun clear() {
            input.delete()
            output.delete()
        }

        fun apply(): ScanResult = output.inputStream().use { apply(it) }

        /** Checks digests for session mixups and transfer errors. Never trust
         * imported geometry, even if the sender supplied a matching checksum. */
        fun apply(stream: InputStream): ScanResult {
            val sha = MessageDigest.getInstance("SHA-256")
            val buffered = stream.buffered()
            val reader = DataInputStream(DigestInputStream(buffered, sha))
            fun bytes(n: Int) = ByteArray(n).also { reader.readFully(it) }
            val (n, count) = header(reader)
            val positions = FloatArray(n * 3)
            ByteBuffer.wrap(bytes(n * 12)).asFloatBuffer().get(positions)
            val indices = IntArray(count * 3)
            ByteBuffer.wrap(bytes(count * 12)).asIntBuffer().get(indices)
            require(MessageDigest.isEqual(sha.digest(), bytes(32)) && reader.read() == -1)
            require(positions.all { it.isFinite() } && indices.all { it in 0 until n })
            return merge(positions, indices)
        }

        private fun supported(p: Vec3f): Boolean {
            if (excluded.contains(p)) return false
            var observed = 0
            for (view in views) {
                val pose = view.pose
                val dx = p.x - pose.eye.x
                val dy = p.y - pose.eye.y
                val dz = p.z - pose.eye.z
                val f = pose.forward
                val z = f.x * dx + f.y * dy + f.z * dz
                if (z !in .28f..5.65f) continue
                val r = pose.right
                val x = CX + lens.fx * (r.x * dx + r.y * dy + r.z * dz) / z
                if (x !in -.5f..W - .51f) continue
                val up = pose.up
                val y = CY - lens.fy * (up.x * dx + up.y * dy + up.z * dz) / z
                if (y !in -.5f..H - .51f) continue
                val i = y.roundToInt() * W + x.roundToInt()
                if (view.blocked?.get(i) == true) return false
                val depth = (view.depth[i].toInt() and 65535) / SCALE
                if (abs(depth - z) <= .05f + .009f * z) {
                    if (++observed >= 2 && view.blocked == null) return true
                }
            }
            return observed >= 2
        }

        private fun merge(p: FloatArray, t: IntArray): ScanResult {
            fun point(i: Int) = Vec3f(p[i * 3], p[i * 3 + 1], p[i * 3 + 2])
            val seen = BooleanArray(p.size / 3) { supported(point(it)) }
            val remap = IntArray(seen.size) { -1 }
            var vertices = 0
            var used = 0
            val sizes = IntArray(66)
            val xyz = FloatArray(p.size)
            fun add(i: Int) {
                if (remap[i] == -1) {
                    p.copyInto(xyz, vertices * 3, i * 3, i * 3 + 3)
                    remap[i] = vertices++
                }
                t[used++] = remap[i]
            }
            for (i in t.indices step 3) {
                val a = t[i]
                val b = t[i + 1]
                val c = t[i + 2]
                if (!seen[a] || !seen[b] || !seen[c]) continue
                val x = point(a)
                val y = point(b)
                val z = point(c)
                val longest = maxOf(x.distanceSquaredTo(y), x.distanceSquaredTo(z), y.distanceSquaredTo(z))
                if (longest > .09f || (y - x).cross(z - x).lengthSquared() <= 1e-14f)
                    throw Refused(Issue.SURFACE)
                if ((excluded.count > 0 || views.first().blocked != null) &&
                    !supported((x + y + z) * (1f / 3f))) continue
                sizes[(1000 * sqrt(longest)).roundToInt().coerceIn(GRID_MM, sizes.lastIndex)]++
                add(a)
                add(b)
                add(c)
            }
            if (used < 3 * 48 || used * 2 < t.size) {
                val masked = excluded.count > 0 || views.any { it.blocked?.any { blocked -> blocked } == true }
                throw Refused(if (masked) Issue.MASKED else Issue.EVIDENCE, used / 3, t.size / 3)
            }
            val accepted = PcFragments.Surface(xyz.copyOf(vertices * 3), t.copyOf(used))
            val cleaned = PcFragments.clean(accepted, t.size / 3)
            // After quadric simplification, vertex spacing is often much
            // larger than the TSDF voxel. Match the native triangles to the
            // median longest validated edge (bounded by WalkVolume's 65 mm).
            // The fusion grid in the receipt remains unchanged.
            var cumulative = 0
            val spacing = sizes.indices.first { mm ->
                cumulative += sizes[mm]
                cumulative * 6 >= used
            }
            fun join(data: PcFragments.Surface): ScanResult? {
                val (coords, triangles) = data
                val count = coords.size / 3
                val patch = SpatialMeshChunkData(CrossViewDepth.ID, "电脑重建", coords,
                    RealMeshSource.computeSmoothNormals(coords, triangles), triangles,
                    Array(count) { SemanticCategory.OTHER }, SemanticCategory.OTHER)
                val join = WalkJoin(patch, spacing)
                val merged = join.merge(base.room)
                if (join.replaced == 0 && !base.constrained) return null
                val surface = merged.last()
                return base.copy(room = merged, patch = surface, added = count,
                    volume = base.volume.copy(patch = surface, rejected = (t.size - triangles.size) / 3))
            }
            // A lost overlap must never prevent a previously valid import.
            return join(cleaned) ?: (if (cleaned !== accepted) join(accepted) else null)
                ?: throw Refused(Issue.OVERLAP, used / 3, t.size / 3)
        }
    }
}
