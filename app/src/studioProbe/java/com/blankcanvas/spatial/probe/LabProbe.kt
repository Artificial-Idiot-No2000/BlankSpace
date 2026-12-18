package com.blankcanvas.spatial.probe

import com.blankcanvas.spatial.MeasuredRoom
import com.blankcanvas.spatial.core.mesh.RoomMeshData
import com.blankcanvas.spatial.core.mesh.SpatialMeshChunkData
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.paint.PaintableChunk
import com.blankcanvas.spatial.core.paint.VertexPaintEngine
import com.blankcanvas.spatial.core.scan.*
import kotlin.math.abs

/** CPU-only fixtures. No Context, coordinator, sensor, files or model runner.
 * The heap values are samples at progress callbacks, not a process peak. */
internal object LabProbe {
    fun run(note: (String) -> Unit) {
        val runtime = Runtime.getRuntime()
        fun heapKiB() = (runtime.totalMemory() - runtime.freeMemory()) / 1024
        fun measure(name: String, trial: ((Int) -> Unit) -> Unit) {
            val start = System.nanoTime()
            val before = heapKiB()
            var high = before
            var passed = false
            note("labStart=$name heapKiB=$before")
            try {
                trial { high = maxOf(high, heapKiB()) }
                passed = true
            } finally {
                val end = heapKiB()
                note("labTime=$name ms=${(System.nanoTime()-start)/1_000_000} " +
                    "heapSampleMaxKiB=${maxOf(high,end)} heapEndKiB=$end maxKiB=${runtime.maxMemory()/1024}")
                note("lab$name=" + if (passed) "ok" else "failed")
            }
        }
        measure("Panel") { panel(it, note) }
        measure("Walk") { walk(it, note) }
        measure("Item") { items(it, note) }
        measure("NoDesk") { noDesk(it, note) }
    }

    private fun lines(mesh: SpatialMeshChunkData): Int {
        val edges = mesh.contourEdges
        check(mesh.hasExtractedContours && edges.isNotEmpty() && edges.size % 2 == 0)
        check(edges.all { it in 0 until mesh.vertexCount })
        check(mesh.indices.all { it in 0 until mesh.vertexCount } && mesh.positions.all { it.isFinite() })
        return edges.size / 2
    }

    // This long plane crosses the brick budget twice before the interior-edge
    // pass. A shorter or coarser wall must not masquerade as a successful fit.
    private fun panel(tick: (Int) -> Unit, note: (String) -> Unit) {
        val frames = List(46) { i ->
            val pose = DepthPose(100L*i, Vec3f(.4f*i,1f,0f), Vec3f(0f,0f,-1f), Vec3f.UP)
            DepthFrame(pose, FloatArray(DepthFrame.COUNT) { 3.57f })
        }
        var reduced = false
        val volume = WalkVolume.build(frames, DepthLens(), emptyList(), TransientExclusion(), tick, { row ->
            if (row.startsWith("surfaceFit ")) {
                note("lab $row")
                reduced = "kept=61000 " in row
            }
        })
        val mesh = checkNotNull(volume.patch)
        note("labPlane vertices=${mesh.vertexCount} faces=${mesh.triangleCount} lines=${lines(mesh)} gridMm=${volume.gridMm}")
        check(reduced && mesh.vertexCount == 61_000 && mesh.triangleCount in 1..122_000)
        check(volume.gridMm in 24..50)
        val x = mesh.contourEdges.map { mesh.positions[3*it] }
        check(x.min() < -4f && x.max() > 21f)
        check((0 until mesh.vertexCount).all { abs(mesh.positions[it*3+2]+3.57f) <= .002f })
    }

    private fun walk(tick: (Int) -> Unit, note: (String) -> Unit) {
        val views = MeasuredRoom.views(7, noise = .002f)
        val result = DepthDetail.reconstruct(MeasuredRoom.native, views, true, emptyList(), DetailMode.WALK,
            progress = tick)
        val patch = checkNotNull(result.patch)
        val edges = lines(patch)
        val faces = result.room.sumOf { it.triangleCount }
        note("labRoom faces=$faces patchFaces=${patch.triangleCount} lines=$edges linked=${result.volume.connected}")
        check(patch === result.room.last() && patch === result.volume.patch && faces <= 160_000)
        check(edges > 50 && edges < patch.triangleCount/3)
        check(patch.contourEdges.any { abs(patch.positions[it*3+2]+MeasuredRoom.RANGE) < .03f })
        val chunks = result.room.map { PaintableChunk(it) }
        check(RoomMeshData.offset(listOf(chunks.last()), true, .002f).indices.contentEquals(patch.contourEdges))
        val engine = VertexPaintEngine()
        engine.commitScan(chunks)
        var hits = 0
        for (x in -2..2) for (y in -1..1) {
            val ray = Vec3f(.09f*x,.08f*y,-MeasuredRoom.RANGE).normalized()
            val hit = engine.raycast(Vec3f.ZERO,ray) ?: continue
            if (hit.chunkId == patch.id && abs(hit.position.z+MeasuredRoom.RANGE)<.03f) hits++
        }
        note("labForegroundHits=$hits/15")
        check(hits == 15)
    }

    // Two independent raised tops over a horizontal support. Only depth and
    // camera poses go into the solver. NoDesk retains a central target alone.
    private fun desk(support: Boolean): List<DepthFrame> {
        val lens = DepthLens()
        return List(13) { j ->
            val eye = Vec3f((j-6)*.028f, .505f+.001f*abs(j-6), .218f)
            val gaze = Vec3f(if (support) (j-2)*.195f/9 else 0f, .026f, .003f)
            val f = (gaze-eye).normalized()
            val pose = DepthPose(160L*j, eye, f, f.cross(Vec3f.UP).cross(f).normalized())
            DepthFrame(pose, FloatArray(DepthFrame.COUNT) { i ->
                val u = i%DepthFrame.W
                val v = i/DepthFrame.W
                if (!support) return@FloatArray if (u in 76..83 && v in 60..67) .55f else 0f
                val ray = lens.point(pose,u.toFloat(),v.toFloat(),1f) - eye
                if (ray.y >= -.15f) return@FloatArray 0f
                fun top(x: Float, h: Float, w: Float, d: Float): Float? {
                    val range = (h-eye.y)/ray.y
                    val p = eye + ray*range
                    return range.takeIf { abs(p.x-x) < w && abs(p.z) < d }
                }
                top(0f,.036f,.033f,.054f) ?: top(.195f,.042f,.061f,.044f) ?: -eye.y/ray.y
            })
        }
    }

    private fun items(tick: (Int) -> Unit, note: (String) -> Unit) {
        val result = DepthDetail.reconstruct(emptyList(), desk(true), true, emptyList(), DetailMode.ITEM,
            additive = true, progress = tick)
        val patch = checkNotNull(result.patch)
        note("labObjects parts=${result.volume.components} faces=${patch.triangleCount} lines=${lines(patch)}")
        check(result.volume.components == 2)
        val preview = checkNotNull(ScanSession.prepare(result, emptySet()))
        val engine = VertexPaintEngine()
        engine.commitScan(checkNotNull(preview.assemble(emptyList(), true)))
        fun at(x: Float) = engine.raycast(Vec3f(x,.5f,0f),Vec3f(0f,-1f,0f))
        check(abs(checkNotNull(at(0f)).position.y-.036f)<.005f)
        check(abs(checkNotNull(at(.195f)).position.y-.042f)<.005f)
        check(at(.085f) == null)
        note("labItemHits=2/2 gapClear=true")
    }

    private fun noDesk(tick: (Int) -> Unit, note: (String) -> Unit) {
        val pair = StereoPair(ByteArray(StereoPair.BYTES),ByteArray(StereoPair.BYTES),
            StereoCamera(407f,407f,191.5f,143.5f))
        try {
            val frames = desk(false).mapIndexed { i,f -> if (i == 0) f.copy(rgb = pair) else f }
            val result = WalkScan.reconstruct(emptyList(), frames, true, emptyList(), DetailMode.ITEM,
                true, tick, TransientExclusion(), {}) { _,_ -> error("unexpected model invocation") }
            check(result.volume.focus && result.volume.connected < 3 && result.patch == null)
            note("labPreflight modelCalls=0 patch=false")
        } finally {
            pair.erase()
        }
    }
}
