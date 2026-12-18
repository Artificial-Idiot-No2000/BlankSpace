package com.blankcanvas.spatial.probe

import com.blankcanvas.spatial.MeasuredRoom
import com.blankcanvas.spatial.core.mesh.PaintColor
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.paint.*
import com.blankcanvas.spatial.core.scan.PcRebuild
import com.blankcanvas.spatial.core.scan.PcStandby
import com.blankcanvas.spatial.core.scan.TransientExclusion
import java.io.File
import kotlin.math.abs

/** Intentionally has no access to the coordinator, sensors, native room, or saved works.
 * Only the caller chooses the app's external PcRebuild directory. */
internal object PcRoundTrip {
    fun run(folder: File, waitSeconds: Int, fixture: String, note: (String) -> Unit) {
        require(waitSeconds in 30..600)
        val noise = when (fixture) {
            "jitter", "standby" -> .003f
            "exact" -> 0f
            else -> error("Unknown synthetic fixture")
        }
        note("pcFixture=$fixture synthetic=true noiseMm=${(noise*1000).toInt()}")
        val standby = if(fixture=="standby") checkNotNull(PcStandby.claim(folder)) else null
        val frames = MeasuredRoom.views(count = 9, noise = noise)
        val job = PcRebuild.export(folder, MeasuredRoom.native, emptyList(), frames, TransientExclusion())
        var phase = "export"
        try {
            check(job.input.isFile && job.input.length() == 40L + frames.size * (36L + 160*128*2) + 32L)
            if(standby!=null) {
                check(job.announce(standby))
                note("pcStandby=published")
            }
            val start = System.nanoTime()
            note("pcReady=${job.code} frames=${frames.size} bytes=${job.input.length()} waitSec=$waitSeconds")
            phase = "wait"
            val timeout = waitSeconds * 1_000_000_000L
            var nextReport = 15_000_000_000L
            while (!job.ready()) {
                val elapsed = System.nanoTime() - start
                if (elapsed >= timeout) {
                    note("pcTimeout=true")
                    error("No complete synthetic result")
                }
                if (elapsed >= nextReport) {
                    note("pcWaitingSec=${elapsed/1_000_000_000} bytes=${job.output.length()}")
                    nextReport += 15_000_000_000L
                }
                Thread.sleep(300)
            }
            val received = System.nanoTime()
            note("pcReceivedBytes=${job.output.length()} waitMs=${(received-start)/1_000_000}")
            phase = "validate"
            val result = job.apply()
            val patch = checkNotNull(result.patch)
            check(result.volume.patch === patch && result.volume.connected == frames.size)
            check(patch.vertexCount in 3..60_000 && patch.triangleCount in 48..90_000)
            check(result.room.sumOf { it.triangleCount } <= 160_000)
            note("pcValidate=ok vertices=${patch.vertexCount} faces=${patch.triangleCount} rejected=${result.volume.rejected}")
            phase = "import"
            val engine = VertexPaintEngine()
            engine.commitScan(result.room.map { mesh ->
                PaintableChunk(mesh).also { it.roomZones; it.geometryFingerprint }
            })
            // There is no native target at 1.65 m. A fallback to the synthetic back
            // wall at 3.4 m must never pass, even when that wall is paintable.
            val eye = Vec3f.ZERO
            val hits = (-2..2).flatMap { x ->
                (-1..1).mapNotNull { y ->
                    engine.raycast(eye,Vec3f(x*.09f,y*.08f,-MeasuredRoom.RANGE))
                        ?.takeIf { it.chunkId == patch.id && abs(it.position.z+MeasuredRoom.RANGE)<.05f }
                }
            }
            note("pcPatchHits=${hits.size}/15 importMs=${(System.nanoTime()-received)/1_000_000}")
            check(hits.isNotEmpty())
            phase = "paint"
            val ink = SurfacePaintBuffer(1024)
            val probe = SurfaceProbeFn { o,d,t ->
                engine.raycast(o,d,t,0f)?.let { SurfaceProbeHit(it.position,it.normal) }
            }
            val tip = hits.minBy { it.position.lengthSquared() }
            val count = ink.addPrecisionStroke(tip.position,tip.normal,.03f,PaintColor(.12f,.7f,.89f),
                PaintOwner.PLAYER,tip.semanticCategory,eye,probe=probe)
            check(count>0 && ink.activeTriangleCount==count)
            val original = ink.exportActiveSnapshot()
            check(ink.undo() && ink.activeTriangleCount==0)
            check(ink.redo() && ink.activeTriangleCount==count)
            val restored = ink.exportActiveSnapshot()
            check(original.triangleCoords.contentEquals(restored.triangleCoords) &&
                original.triangleArgb.contentEquals(restored.triangleArgb))
            note("pcPatchPaint=ok ink=$count undo=ok redo=ok")
            phase = "coverage"
            check(hits.size>=12)
            note("pcPatchCoverage=ok")
        } catch (failure: Exception) {
            note("pcFailedAt=$phase")
            throw failure
        } finally {
            // No wildcard cleanup and no directory enumeration. Only this random job belongs to us.
            standby?.end()
            job.clear()
            val cleared = !job.input.exists() && !job.output.exists()
            note("pcCleared=$cleared")
            check(cleared)
        }
    }
}
