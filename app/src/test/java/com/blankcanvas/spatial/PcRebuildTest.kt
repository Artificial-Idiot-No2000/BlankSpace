package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.VertexPaintEngine
import com.blankcanvas.spatial.core.scan.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlin.math.sqrt

/** Analytic test fixture only. Neither a device nor a Python runtime is needed. */
class PcRebuildTest {
    @get:Rule val temp = TemporaryFolder()

    private fun wall(
        id: String = "real_wall", size: Int = 32, depth: Float = 2f,
        slope: Float = 0f, kind: SemanticCategory = SemanticCategory.WALL,
    ): SpatialMeshChunkData {
        val width = size * 2 + 1
        val p = FloatArray(width * width * 3)
        val t = IntArray((width - 1) * (width - 1) * 6)
        var j = 0
        for (y in 0 until width) for (x in 0 until width) {
            val index = y * width + x
            p[index * 3] = (x - size) * .1f
            p[index * 3 + 1] = (y - size) * .1f
            p[index * 3 + 2] = -depth + slope * p[index * 3 + 1]
            if (x == 0 || y == 0) continue
            t[j++] = index - width - 1
            t[j++] = index - width
            t[j++] = index
            t[j++] = index - width - 1
            t[j++] = index
            t[j++] = index - 1
        }
        return SpatialMeshChunkData(id, id, p, RealMeshSource.computeSmoothNormals(p, t), t,
            Array(width * width) { kind }, kind)
    }

    private fun frames(lens: DepthLens = DepthLens(), slope: Float = 0f) = List(5) { k ->
        val pose = DepthPose(k * 180L, Vec3f(.1f * (k - 2), 0f, k * .01f), Vec3f(0f, 0f, -1f), Vec3f.UP)
        DepthFrame(pose, FloatArray(DepthFrame.COUNT) { i ->
            val dx = lens.dx((i % 160).toFloat())
            val dy = lens.dy((i / 160).toFloat())
            val z = (2f + pose.eye.z) / (1f + slope * dy)
            if (lens.radial) z * sqrt(1 + dx * dx + dy * dy) else z
        })
    }

    private fun capture() = PcRebuild.export(temp.root, listOf(wall()), emptyList(), frames(), TransientExclusion())

    /** Dense axial estimates, in the original sensor rows, without camera images. */
    private fun layer(
        frame: DepthFrame, lens: DepthLens, xRange: IntRange = 44..51, yRange: IntRange = 61..66,
        delta: Float = .016f, checkMm: Int = 8,
    ): StereoLayer {
        val data = FloatArray(DepthFrame.COUNT * 16)
        for (y in yRange) for (x in xRange) {
            val raw = frame.pixels[y * 160 + x]
            val z = if (DepthFrame.usable(raw)) lens.axial(x.toFloat(), y.toFloat(), raw) else 2f
            for (v in 0..3) for (u in 0..3) data[(y*4+v)*640+x*4+u] = z + delta
        }
        return StereoLayer(data, xRange.count()*yRange.count()*16, checkMm, 240, 60, 0, lens)
    }

    private fun z(job: PcRebuild.Job, x: Int, row: Int): Int =
        ByteBuffer.wrap(job.input.readBytes()).getShort(40 + 9 * 4 + 2 * (row * 160 + x)).toInt() and 65535

    private fun response(job: PcRebuild.Job, mesh: SpatialMeshChunkData = wall(size = 6, depth = 1.985f)): ByteArray {
        val body = ByteArrayOutputStream()
        val data = DataOutputStream(body)
        data.writeBytes("BMESH001")
        data.write(job.input.readBytes().takeLast(32).toByteArray())
        data.writeInt(25)
        data.writeInt(mesh.vertexCount)
        data.writeInt(mesh.triangleCount)
        mesh.positions.forEach(data::writeFloat)
        mesh.indices.forEach(data::writeInt)
        val raw = body.toByteArray()
        return raw + MessageDigest.getInstance("SHA-256").digest(raw)
    }

    @Test fun reportSeparatesRoomSampleCountFromFusionAndIdentifiesComputerFallback() {
        val job = capture()
        val result = job.apply(ByteArrayInputStream(response(job)))
        assertEquals(5, result.roomSamples)
        val walk = result.copy(views = 180, aligned = 9, roomSamples = 12, constrained = false,
            stereoRequested = true, volume = result.volume.copy(connected = 180, seeds = 3235879, stereoSites = 4704))
        val receipt = ScanReceipt.from(walk, 156056, computer = true)
        assertEquals("电脑重建", receipt.title)
        assertEquals(180, receipt.linked)
        assertEquals("9 / 12", receipt.alignmentValue)
        assertTrue(receipt.verifyAlignment)
        assertTrue(receipt.tip.contains("重影"))
        assertTrue(receipt.aiReport.contains("0.15%"))
        assertFalse(receipt.aiReport.contains("毫米"))
        val local = ScanReceipt.from(walk.copy(constrained = true), 91, fallback = true)
        assertEquals("已改用本机", local.title)
        assertFalse(local.verifyAlignment)
        assertFalse(local.aiReport.contains("%"))
        val noPatch = ScanReceipt.from(walk.copy(patch = null, volume = VolumeResult()), 15, fallback = true)
        assertEquals("电脑未采用", noPatch.title)
        assertFalse(noPatch.verifyAlignment)
        job.clear()
    }

    @Test fun partialCopyIsNotReadyAndTheFinalMeshIsPaintable() {
        val job = capture()
        assertFalse(job.ready())
        val bytes = response(job)
        job.output.writeBytes(bytes.copyOf(bytes.size - 1))
        assertFalse(job.ready())
        job.output.writeBytes(bytes)
        assertTrue(job.ready())
        val result = job.apply()
        val engine = VertexPaintEngine()
        result.room.forEach { engine.upsertChunk(it) }
        assertSame(result.patch, result.volume.patch)
        assertEquals(5, result.volume.connected)
        assertEquals(1.985f, -engine.raycast(Vec3f.ZERO, Vec3f(0f, 0f, -1f))!!.position.z, .001f)
        assertEquals(2f, -engine.raycast(Vec3f(1.2f, 0f, 0f), Vec3f(0f, 0f, -1f))!!.position.z, .001f)
        job.clear()
        assertFalse(job.input.exists())
        assertFalse(job.output.exists())
    }

    @Test fun checksSessionLengthChecksumIndicesAndDepthEvidence() {
        val job = capture()
        val other = capture()
        val valid = response(job)
        val bad = listOf(response(other), valid.copyOf(valid.size - 1), valid + 1.toByte(),
            valid.copyOf().also { it[it.lastIndex]++ },
            valid.copyOf().also { ByteBuffer.wrap(it).putInt(44, Int.MAX_VALUE) },
            response(job, wall(size = 6).also { it.indices[0] = it.vertexCount }),
            response(job, wall(size = 6).also { it.positions[0] = Float.NaN }),
            response(job, wall(size = 6, depth = 1.1f)))
        bad.forEach { packet ->
            assertThrows(Exception::class.java) { job.apply(ByteArrayInputStream(packet)) }
        }
        job.output.writeBytes(response(other).copyOf(52))
        assertThrows(IllegalArgumentException::class.java) { job.ready() }
        job.output.writeBytes(valid + 0.toByte())
        assertThrows(IllegalArgumentException::class.java) { job.ready() }
        job.clear()
        assertTrue(other.input.exists())
        other.clear()
    }

    @Test fun withheldDepthDoesNotLeakOrReappearInReturnedGeometry() {
        val opening = wall("plane_window", 2, 1.95f, kind = SemanticCategory.WINDOW)
        val nobody = TransientExclusion()
        nobody.add(TransientExclusion.Box(Vec3f(.45f, -.2f, -2.1f), Vec3f(.75f, .2f, -1.9f)))
        val job = PcRebuild.export(temp.root, listOf(wall()), listOf(opening), frames(), nobody)
        val bytes = ByteBuffer.wrap(job.input.readBytes())
        val first = 40 + 9 * 4
        fun z(x: Int) = bytes.getShort(first + 2 * (64 * 160 + x)).toInt() and 65535
        assertEquals(0, z(86))
        assertEquals(0, z(102))
        assertEquals(20_000, z(60))
        assertThrows(Exception::class.java) {
            job.apply(ByteArrayInputStream(response(job, wall(size = 3, depth = 1.985f))))
        }
        job.clear()
    }

    @Test fun exportsUprightAxialDepthEvenWhenSensorSuppliesInvertedRadialRange() {
        val lens = DepthLens(64f, 64f, radial = true, invertY = true)
        val job = PcRebuild.export(temp.root, listOf(wall(slope = .22f)), emptyList(),
            frames(lens, .22f), TransientExclusion())
        val bytes = ByteBuffer.wrap(job.input.readBytes())
        assertEquals(64f, bytes.getFloat(32), .01f)
        val first = 40 + 9 * 4
        for (row in listOf(22, 90)) {
            val raw = bytes.getShort(first + 2 * (row * 160 + 45)).toInt() and 65535
            assertEquals(2f / (1f + .22f * (63.5f - row) / 64f), raw * .0001f, .0001f)
        }
        job.clear()
    }

    @Test fun onlyChangedNativeRaysCountOnceInThePcReceipt() {
        val input = frames()
        val plan = PcRebuild.plan(listOf(wall()), emptyList(), input + input.first(), TransientExclusion())
        assertEquals(5, plan.frames.size)
        val solved = plan.frames.toMutableList()
        val first = solved.first()
        solved[0] = first.copy(layer = layer(first, plan.lens))
        val job = plan.export(temp.root, solved, stereoRequested = true)
        assertEquals(40L + 5L * (9 * 4 + 2 * DepthFrame.COUNT) + 32, job.input.length())
        assertEquals(1, job.stereoViews)
        assertEquals(48, job.stereoSites)
        assertEquals(20_050, z(job, 44, 61))
        assertEquals(20_000, z(job, 43, 61))
        assertTrue(input.first().pixels.all { it == 2f })
        val result = job.apply(ByteArrayInputStream(response(job)))
        assertTrue(result.stereoRequested)
        assertEquals(48, result.volume.stereoSites)
        assertEquals(48, ScanReceipt.from(result, 91).stereo)
        assertEquals(25, job.gridMm)
        assertEquals(job.gridMm, result.volume.gridMm)
        val report = ScanReport.encode(result, DepthHint(enabled = true, count = 5, mode = DetailMode.WALK), 91, true)
        assertTrue(report.contains(" verifiedSites=48 "))
        assertTrue(report.contains(" gridMm=25 "))
        job.clear()
    }

    @Test fun calibratedDisparityCanReduceASmallNearDepthBiasWithoutAddingViews() {
        val input = frames()
        val first = input.first()
        for (v in 60..68) for (u in 75..85) first.pixels[v*160 + u] = 2.01f
        val plan = PcRebuild.plan(listOf(wall()), emptyList(), input, TransientExclusion())
        val rotation = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
        val camera = StereoCamera(320f, 320f, 191.5f, 143.5f, rotation)
        // A perfect 60 mm pair views the same wall from two metres away.
        val disparity = FloatArray(StereoPair.WIDTH * StereoPair.HEIGHT) { 320f * .060f / 2f }
        val layer = checkNotNull(StereoGeometry.align(first, plan.lens, camera, disparity))
        val job = plan.export(temp.root, listOf(first.copy(layer = layer)) + input.drop(1), true)
        assertEquals(1, job.stereoViews)
        assertTrue(job.stereoSites > 0)
        assertTrue(z(job, 80, 64) in 20_001..20_099)
        assertEquals(5, job.apply(ByteArrayInputStream(response(job))).volume.connected)
        job.clear()
    }

    @Test fun anExportedCorrectionCannotValidateItsOwnReturnedMesh() {
        val plan = PcRebuild.plan(listOf(wall()), emptyList(), frames(), TransientExclusion())
        val solved = plan.frames.map { it.copy(layer = layer(it, plan.lens, 42..118, 40..88)) }
        val job = plan.export(temp.root, solved, true)
        assertEquals(5, job.stereoViews)
        // At this depth 71 mm is outside the raw support envelope. Testing
        // against the shifted export instead would accept the remaining 66 mm.
        val outside = response(job, wall(size = 6, depth = 2.071f))
        assertThrows(IllegalArgumentException::class.java) { job.apply(ByteArrayInputStream(outside)) }
        job.clear()
    }

    @Test fun disabledStaleMismatchedUnchangedAndWeakStereoLeaveIdenticalNativeDepth() {
        val plan = PcRebuild.plan(listOf(wall()), emptyList(), frames(), TransientExclusion())
        val first = plan.frames.first()
        val high = layer(first, plan.lens)
        val active = first.copy(layer = high)
        fun payload(job: PcRebuild.Job) = job.input.readBytes().let { it.copyOfRange(24, it.size - 32) }
        val plain = plan.export(temp.root)
        val expected = payload(plain)
        plain.clear()
        fun checkNative(frame: DepthFrame, enabled: Boolean = true) {
            val solved = listOf(frame) + plan.frames.drop(1)
            val job = plan.export(temp.root, solved, stereoRequested = enabled)
            assertEquals(0, job.stereoSites)
            assertEquals(0, job.stereoViews)
            assertArrayEquals(expected, payload(job))
            job.clear()
        }
        checkNative(active, enabled = false)
        checkNative(active.copy(pixels = first.pixels.copyOf()))
        checkNative(active.copy(pose = first.pose.copy(ms = 1L)))
        checkNative(active.copy(layer = layer(first, plan.lens.copy(invertY = !plan.lens.invertY))))
        checkNative(active.copy(layer = layer(first, plan.lens, checkMm = 28)))
        checkNative(active.copy(layer = layer(first, plan.lens, delta = .1f)))
        checkNative(active.copy(layer = layer(first, plan.lens, delta = .00001f)))
        checkNative(active.copy(layer = layer(first, plan.lens, delta = Float.NaN)))
        val sparse = layer(first, plan.lens)
        for (i in sparse.depth.indices) if (i % 4 != 0 || (i / 640) % 4 != 0) sparse.depth[i] = 0f
        checkNative(active.copy(layer = sparse))
    }

    @Test fun correctedDepthCannotFillHolesCrossBoundariesOrOverrideVetoes() {
        val input = frames()
        input.first().pixels[64*160 + 50] = 0f
        input.first().pixels[64*160 + 52] = 3f
        val opening = wall("plane_window", 2, 1.95f, kind = SemanticCategory.WINDOW)
        val excluded = TransientExclusion()
        excluded.add(TransientExclusion.Box(Vec3f(.45f, -.2f, -2.1f), Vec3f(.75f, .2f, -1.9f)))
        // The proposed correction would enter this exclusion though neither
        // the native nor the high-resolution input itself lies inside it.
        excluded.add(TransientExclusion.Box(Vec3f(-1.15f, -.2f, -2.006f), Vec3f(-.76f, .2f, -2.004f)))
        val plan = PcRebuild.plan(listOf(wall()), listOf(opening), input, excluded)
        val high = layer(input.first(), plan.lens, 40..110)
        val job = plan.export(temp.root, listOf(input.first().copy(layer = high)) + input.drop(1), true)
        assertTrue(job.stereoSites > 0)
        assertEquals(20_050, z(job, 43, 64))
        assertEquals(0, z(job, 50, 64))
        assertEquals(30_000, z(job, 52, 64))
        assertEquals(20_000, z(job, 53, 64))
        assertEquals(20_000, z(job, 60, 64))
        assertEquals(0, z(job, 86, 64))
        assertEquals(0, z(job, 102, 64))
        job.clear()
    }

    @Test fun invertedRadialDepthUsesTheOriginalRowAndAlreadyAxialStereo() {
        val lens = DepthLens(64f, 64f, radial = true, invertY = true)
        val input = frames(lens, .22f)
        val plan = PcRebuild.plan(listOf(wall(slope = .22f)), emptyList(), input, TransientExclusion())
        assertEquals(lens, plan.lens)
        val high = layer(input.first(), lens, yRange = 100..105)
        val solved = listOf(input.first().copy(layer = high)) + input.drop(1)
        val plain = plan.export(temp.root)
        val job = plan.export(temp.root, solved, true)
        assertEquals(z(plain, 45, 22) + 50, z(job, 45, 22))
        assertEquals(z(plain, 45, 105), z(job, 45, 105))
        job.clear()
        plain.clear()
    }

    @Test fun refusesUnderconstrainedScansBeforeWritingFiles() {
        val samples = frames()
        val room = listOf(wall())
        val invalid = TransientExclusion().apply { add(null) }
        assertThrows(Exception::class.java) {
            PcRebuild.export(temp.root, room, emptyList(), samples, invalid)
        }
        val rotatedOnly = samples.map { it.copy(pose = it.pose.copy(eye = Vec3f.ZERO)) }
        val repeatedDepth = samples.map { it.copy(pixels = samples.first().pixels.copyOf()) }
        val missing = samples.mapIndexed { i, f -> f.copy(pixels = FloatArray(DepthFrame.COUNT) { i * .01f }) }
        for (views in listOf(samples.take(4), rotatedOnly, repeatedDepth, missing)) {
            assertThrows(Exception::class.java) {
                PcRebuild.export(temp.root, room, emptyList(), views, TransientExclusion())
            }
        }
        assertTrue(temp.root.listFiles()!!.isEmpty())
    }

    @Test fun rejectionLeavesOriginalCaptureAndNativePaintFallbackIntact() {
        val native = wall()
        val room = listOf(native)
        val samples = frames()
        val positions = native.positions.copyOf()
        val depths = samples.map { it.pixels.copyOf() }
        val job = PcRebuild.export(temp.root, room, emptyList(), samples, TransientExclusion())
        try {
            val unrelated = response(job, wall(size = 6, depth = 1.2f))
            job.output.writeBytes(unrelated)
            assertTrue(job.ready())
            assertThrows(IllegalArgumentException::class.java) { job.apply() }
        } finally {
            job.clear()
        }
        assertTrue(positions.contentEquals(native.positions))
        samples.indices.forEach { assertTrue(depths[it].contentEquals(samples[it].pixels)) }
        val fallback = DepthDetail.reconstruct(room, samples.take(2), true, emptyList(), DetailMode.WALK)
        assertNull(fallback.patch)
        assertSame(native, fallback.room.single())
        val engine = VertexPaintEngine()
        fallback.room.forEach { engine.upsertChunk(it) }
        val hit = engine.raycast(Vec3f.ZERO, Vec3f(0f, 0f, -1f))
        assertEquals(-2f, checkNotNull(hit).position.z, .001f)
    }
}
