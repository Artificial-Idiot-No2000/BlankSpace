package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

/** Deterministic view-space measurements on known surfaces, not an HMD frame-rate test. */
class ClothStrokeTest {
    private val cloth = SemanticCategory.CURTAIN
    private val color = PaintColor(.25f, .75f, 1f)
    private val origin = Vec3f.ZERO

    private fun panel(id: Int, x: Float, end: Float, z: Float, back: Float = z): PaintableChunk {
        val p = floatArrayOf(x,-.25f,z, end,-.25f,back, end,.25f,back, x,.25f,z)
        val t = intArrayOf(0,1,2,0,2,3)
        return PaintableChunk(SpatialMeshChunkData("c$id", "cloth", p,
            RealMeshSource.computeSmoothNormals(p, t), t, Array(4) { cloth }, cloth))
    }

    private inner class Stroke(panels: List<PaintableChunk>) {
        val ink = SurfacePaintBuffer(8000)
        val engine = VertexPaintEngine().apply { commitScan(panels) }
        var rays = 0
        var rim = 0
        val probe = SurfaceProbeFn { o, d, limit ->
            rim++
            engine.raycast(o,d,limit,.001f)?.let { SurfaceProbeHit(it.position, it.normal) }
        }
        fun at(x: Float, radius: Float = .012f) {
            val hit = checkNotNull(engine.raycast(origin, Vec3f(x,0f,-2f)))
            ink.traceCloth(hit.position, origin, radius, color, PaintOwner.PLAYER, probe, hit.normal) { d, limit ->
                rays++
                engine.raycast(origin, d, limit)
            }
            ink.addPrecisionStroke(hit.position, hit.normal, radius, color, PaintOwner.PLAYER,
                cloth, origin, probe = probe, recordUndo = false, continuousGesture = true)
        }
        // Intersect each ink triangle with the horizontal stroke, then project to a plane 2 m away.
        fun blankMillimeters(): Int {
            val covered = BooleanArray(481)
            val points = ink.exportActiveSnapshot().triangleCoords
            for (base in points.indices step 9) {
                var lo = Float.POSITIVE_INFINITY
                var hi = Float.NEGATIVE_INFINITY
                for (i in 0..2) {
                    val a = base + i*3
                    val b = base + (i+1)%3*3
                    val y = points[a+1]
                    val next = points[b+1]
                    if (y*next > 0f) continue
                    val f = if (next == y) 0f else y / (y-next)
                    val depth = -(points[a+2] + f*(points[b+2]-points[a+2]))
                    val x = (points[a]+f*(points[b]-points[a]))*2/depth
                    lo = minOf(lo, x)
                    hi = maxOf(hi, x)
                }
                if (lo <= hi) for (k in covered.indices) {
                    if ((k - 240) * .001f in lo..hi) covered[k] = true
                }
            }
            return covered.count { !it }
        }
    }

    @Test fun rapidSweepAcrossSlopingFoldsKeepsTheProjectedCenterline() {
        val panels = List(12) { i ->
            val left = (i-6)*.05f
            val sign = if (i%2 == 0) 1 else -1
            panel(i, left, left+.05f, -2f+sign*.032f, -2f-sign*.032f)
        }
        for (parts in listOf(2,3,5,8)) {
            val line = Stroke(panels)
            for (i in 0..parts) {
                line.ink.beginFrame()
                line.at(-.24f + .48f*i/parts)
            }
            val gap = line.blankMillimeters()
            println("fold parts=$parts blankMm=$gap center=${line.rays} rim=${line.rim} tris=${line.ink.activeTriangleCount}")
            assertTrue("parts=$parts, missing $gap mm", gap <= 12)
        }
    }

    @Test fun parallelSurfacesAtDifferentDepthsNeverGetAFloatingBridge() {
        val line = Stroke(listOf(panel(0,-.3f,0f,-2f), panel(1,0f,.3f,-2.05f)))
        line.at(-.07f)
        line.at(.07f)
        val xyz = line.ink.exportActiveSnapshot().triangleCoords
        for (i in xyz.indices step 9) {
            val a = xyz[i+2]
            assertTrue("ribbon spans 5 cm into empty space", abs(a-xyz[i+5]) < .018f && abs(a-xyz[i+8]) < .018f)
        }
    }

    @Test fun flatClothReusesContinuousRibbonsInsteadOfStampingEveryProbe() {
        val line = Stroke(listOf(panel(0,-.4f,.4f,-2f)))
        line.at(-.24f)
        for (i in 1..4) line.at(-.24f + i*.12f)
        println("plain blankMm=${line.blankMillimeters()} center=${line.rays} rim=${line.rim} tris=${line.ink.activeTriangleCount}")
        assertEquals(0, line.blankMillimeters())
        assertTrue("flat stroke made ${line.rim} rim probes", line.rim <= 360)
        assertTrue("input coalescing must stay bounded", line.rays <= 64)
    }
}
