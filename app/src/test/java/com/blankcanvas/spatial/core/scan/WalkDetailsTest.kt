package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.Vec3f
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.roundToInt

/** Analytic depth images only. The first two poses, 56 mm apart, would
 * otherwise always lose the first view to a new, distant angle. */
class WalkDetailsTest {
    private fun view(i: Int, x: Float, z: Float = 2.4f) = DepthFrame(
        DepthPose(i*160L,Vec3f(x,1.6f,0f),Vec3f(0f,0f,-1f),Vec3f.UP),
        FloatArray(DepthFrame.COUNT) { z }.also { it[0] = .65f+.001f*i })

    private fun bar(f: DepthFrame, x: Int = 80, z: Float = .90f): DepthFrame {
        for (y in 29..98) f.pixels[y*DepthFrame.W+x] = z
        return f
    }

    private fun table(f: DepthFrame, y: Int): DepthFrame {
        for (row in y until 122) for (x in 37..119) f.pixels[row*DepthFrame.W+x] = 1.1f
        return f
    }

    private fun DepthBursts.add(f: DepthFrame) = push(f,f.pose,0L)

    private fun window(a: DepthFrame, b: DepthFrame = view(1,.056f), third: DepthFrame? = null): DepthBursts {
        val scan = DepthBursts(mode=DetailMode.WALK)
        assertTrue(scan.add(a))
        assertTrue(scan.add(b))
        if (third != null) assertTrue(scan.add(third))
        for (i in scan.count until 180) assertTrue(scan.add(view(i,3f+i*.13f)))
        return scan
    }

    @Test fun thinColumnMustNotBeTradedForTheBackgroundAtTheNextPose() {
        val first = bar(view(0,0f),x=48)
        val other = view(1,.056f)
        val scan = window(first,other)
        for (i in 180..200) assertTrue(scan.add(view(i,28f+(i-180)*.24f)))
        assertTrue(scan.snapshot().first() === first)
        assertFalse(scan.snapshot().any { it === other })
        assertEquals(180,scan.count)
    }

    @Test fun sameRangeDifferentTableEdgesForceAnotherPair() {
        val a = table(view(0,0f),78)
        val b = table(view(1,.056f),102)
        val scan = window(a,b)
        assertTrue(scan.add(view(180,32f)))
        assertTrue(scan.snapshot()[0] === a)
        assertTrue(scan.snapshot()[1] === b)
    }

    @Test fun differentSolidDepthsAtSimilarPosesAreNotDuplicates() {
        val a = view(0,0f,.85f)
        val b = view(1,.056f,2.6f)
        val scan = window(a,b)
        assertTrue(scan.add(view(180,32f)))
        assertTrue(scan.snapshot()[0] === a)
        assertTrue(scan.snapshot()[1] === b)
    }

    @Test fun aDifferentThinObjectAtTheSameDistanceIsNotLocalSupport() {
        val a = bar(view(0,0f))
        val c = bar(view(2,.15f),x=116)
        val scan = window(a,third=c)
        assertTrue(scan.add(view(180,32f)))
        assertTrue(scan.snapshot().first() === a)
    }

    @Test fun parallaxShiftedEvidenceAndAnIncomingObservationCanEachFreeTheOldSlot() {
        for (arriving in listOf(false,true)) {
            val x = if (arriving) -.18f else .15f
            val u = (80f-DepthLens().fx*x/.90f).roundToInt()
            assertTrue(kotlin.math.abs(u-80)>6)
            val backup = bar(view(if (arriving) 180 else 2,x),u)
            val a = bar(view(0,0f))
            val scan = window(a,third=if (arriving) null else backup)
            assertTrue(scan.add(if (arriving) backup else view(180,32f)))
            assertFalse(scan.snapshot().any { it === a })
            assertTrue(scan.snapshot().any { it === backup })
        }
    }

    @Test fun aSingleSpikeOrUnobservedPatchCannotVetoAnExchange() {
        for (hole in listOf(false,true)) {
            val a = view(0,0f)
            val b = view(1,.056f)
            if (hole) {
                bar(a,x=49)
                for (y in 15..117) for (x in 18..66) b.pixels[y*DepthFrame.W+x] = Float.NaN
            } else a.pixels[64*DepthFrame.W+80] = .6f
            val scan = window(a,b)
            assertTrue(scan.add(view(180,32f)))
            assertTrue(scan.snapshot().first() === b)
        }
    }

    @Test fun sameForegroundEdgeDoesNotHideASecondDepthLayer() {
        val a = table(view(0,0f,1.65f),48)
        val b = table(view(1,.056f,3.25f),48)
        val scan = window(a,b)
        assertTrue(scan.add(view(180,32f)))
        val kept = scan.snapshot()
        assertTrue(kept[0] === a && kept[1] === b)
    }

    @Test fun repeatedViewsOfOneTableLeaveRoomForAnotherHundredAngles() {
        val scan = DepthBursts(mode=DetailMode.WALK)
        for (i in 0 until 280) {
            val x = if (i < 180) .08f*i else 15f+.24f*(i-180)
            val f = view(i,x)
            // An extended tabletop at a fixed height running along the route.
            f.pixels.fill(1.05f,77*DepthFrame.W)
            assertTrue("new view $i",scan.add(f))
        }
        assertEquals(180,scan.count)
        assertEquals(279*160L,scan.snapshot().last().pose.ms)
    }

    @Test fun countOnlyCompletedExchangesAndQualifiedOffersAtCapacity() {
        val a = view(0,0f,.8f)
        val b = view(1,.056f)
        val scan = window(a,b)
        val last = scan.snapshot().last().pose.eye.x
        assertEquals(0,scan.replaced)
        assertEquals(0,scan.capacityRejected)
        assertFalse(scan.add(a)) // repeated buffer
        assertFalse(scan.add(view(180,last))) // pose already covered
        assertFalse(scan.add(view(181,32f,Float.NaN))) // bad depth
        assertEquals(0,scan.capacityRejected)
        // Only the first pair could fit. Neither can stand in for the other.
        assertFalse(scan.add(view(182,last+.08f)))
        assertEquals(1,scan.capacityRejected)
        assertEquals(0,scan.replaced)
        assertEquals(3,scan.rejected)
        assertEquals(1,scan.repeated)
        assertTrue(scan.add(view(183,32f)))
        assertEquals(1,scan.replaced)
        assertEquals(1,scan.capacityRejected)
        assertEquals(180,scan.count)
    }
}
