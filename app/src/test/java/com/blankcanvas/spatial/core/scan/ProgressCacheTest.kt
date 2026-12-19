package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.Vec3f
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.roundToInt

/** Synthesized depth only. Slots can be replaced even if size and timestamps are unchanged. */
class ProgressCacheTest {
    private val tracker = WalkProgress()
    private fun frame(ms: Long, dx: Float = 0f, z: Float = 1f) = DepthFrame(
        DepthPose(ms, Vec3f(dx,1.6f,0f), Vec3f(0f,0f,-1f), Vec3f.UP),
        FloatArray(DepthFrame.COUNT) { z })

    private fun read(frames: List<DepthFrame>, ms: Long = 5_000) =
        tracker.update(frames, frames.last().pose.copy(ms=ms), WalkSignal.COVERED)

    @Test fun sameTimeAndSizeCannotHideNewPixelsReferenceOrOrder() {
        val a = frame(100)
        val b = frame(300,.12f)
        val rows = mutableListOf(a,b)
        assertEquals(1,read(rows).pairCount)
        rows[1] = frame(300,.12f,2.4f)
        assertEquals(0,read(rows).pairCount)
        rows[1] = b.copy(referenceOnly=true)
        assertEquals(0,read(rows).pairCount)
        rows[1] = b
        assertEquals(1,read(rows).pairCount)
        rows.reverse()
        assertEquals(0,read(rows).pairCount)
        rows.reverse()
        assertEquals(1,read(rows).pairCount)
        rows[0] = a.copy(pixels=b.pixels)
        assertEquals(0,read(rows).pairCount)
    }

    @Test fun clockCanAdvanceOrRewindAcrossUnchangedFrames() {
        val rows = listOf(frame(1000),frame(1200,.16f))
        assertEquals(0,read(rows,999).levelCount)
        assertEquals(1,read(rows,1000).levelCount)
        assertEquals(0,read(rows,1199).pairCount)
        assertEquals(1,read(rows,1200).pairCount)
        assertEquals(0,read(rows,1000).pairCount)
        assertEquals(WalkTask.WAIT,tracker.update(rows,null,WalkSignal.LOCATING).task)
        assertEquals(0,read(rows,999).levelCount)
        assertEquals(1,read(rows,1200).pairCount)
    }

    @Test fun appendedPrefixAndLaterShrinkCannotPreserveAReleasedVote() {
        val a = frame(100)
        val b = frame(300,.12f)
        val rows = mutableListOf(a)
        assertEquals(0,read(rows).pairCount)
        rows.add(b)
        assertEquals(1,read(rows).pairCount)
        val blank = frame(500,z=0f)
        repeat(178) { rows.add(blank) }
        assertEquals(1,read(rows).pairCount)
        rows.add(blank)
        assertEquals(0,read(rows).pairCount)
        rows.removeAt(rows.lastIndex)
        assertEquals(1,read(rows).pairCount)
        rows.subList(1,rows.size).clear()
        assertEquals(0,read(rows).pairCount)
        assertEquals(0,tracker.update(emptyList(),a.pose,WalkSignal.ACTIVE).seen)
        assertEquals(0,read(listOf(blank,b)).pairCount)
    }

    @Test fun halfPixelVotingPreservesTheOriginalWorldSpaceArithmetic() {
        val lens = DepthLens()
        var accepted = 0
        var refused = 0
        for (origin in listOf(-31.25f, 0f, 9.75f)) {
            val a = frame(100,origin)
            for (step in -12..12) {
                val b = frame(300,origin + 4.5f/lens.fx + step*.0000004f)
                // The projected centre falls either on the missing column or
                // just beside it with exactly six remaining agreeing samples.
                for (u in 72..88 step 8) for (v in 63..65)
                    b.pixels[v*DepthFrame.W+u-5] = 0f
                var matches = 0
                for (u in 72..88 step 8) {
                    val ray = lens.point(a.pose,u.toFloat(),64f,1f) - b.pose.eye
                    val z = ray.dot(b.pose.forward)
                    val x = lens.u(ray.dot(b.pose.right),z).roundToInt()
                    val y = lens.v(ray.dot(b.pose.up),z).roundToInt()
                    if (b.pixels[y*DepthFrame.W+x] > 0f) matches++
                }
                if (matches >= 2) accepted++ else refused++
                assertEquals(matches >= 2,read(listOf(a,b)).pairCount == 1)
            }
        }
        assertTrue(accepted > 0 && refused > 0)
    }
}
