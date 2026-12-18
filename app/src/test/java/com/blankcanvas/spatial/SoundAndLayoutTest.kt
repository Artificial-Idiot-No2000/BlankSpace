package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.audio.StrokeAudio
import com.blankcanvas.spatial.core.mesh.LayoutWatch
import com.blankcanvas.spatial.core.mesh.Vec3f
import org.junit.Assert.*
import org.junit.Test

class SoundAndLayoutTest {
    @Test fun sideDependsOnListenerDirection() {
        val forward=Vec3f(0f,0f,-1f)
        val right=Vec3f(1f,0f,0f)
        assertEquals(1f,StrokeAudio.pan(right,forward),.001f)
        assertEquals(-1f,StrokeAudio.pan(right,forward*(-1f)),.001f)
        assertEquals(0f,StrokeAudio.pan(right,Vec3f.UP),.001f)
        assertEquals(0f,StrokeAudio.pan(Vec3f.ZERO,forward),.001f)
    }
    @Test fun strokeRateAndGainFollowTravel() {
        val audio=StrokeAudio()
        assertTrue(audio.sample(Vec3f.ZERO,0))
        assertFalse(audio.sample(Vec3f.ZERO,120))
        assertTrue(audio.sample(Vec3f.ZERO,240))
        val level=audio.gain
        val rate=audio.rate
        assertTrue(audio.sample(Vec3f(.3f,0f,0f),352))
        assertTrue(audio.gain>level && audio.gain<=1f && audio.rate>rate)
        assertFalse(audio.sample(Vec3f(Float.NaN,0f,0f),999))
    }
    private fun sample(x: Float)=FloatArray(72){ if (it%3==0) x else it*.01f }
    @Test fun knownMeshNeedsTwoStableObservations() {
        val w=LayoutWatch()
        w.remember("chair",sample(0f))
        w.begin(false)
        assertTrue(w.due("chair",0))
        assertFalse(w.due("chair",210))
        w.observe("chair",sample(.4f),1)
        w.observe("chair",sample(.41f),481)
        assertFalse(w.changed)
        w.observe("chair",sample(.405f),971)
        assertTrue(w.changed)
        w.begin(true)
        assertFalse(w.due("chair",2000))
        assertFalse(w.changed)
    }
    @Test fun shuffledOrUnusableVerticesDoNotAnnounceAMove() {
        val w = LayoutWatch()
        val original = sample(0f)
        w.remember("table", original)
        val shuffled = FloatArray(original.size) { original[(it + 36) % original.size] }
        w.observe("table", shuffled, 0)
        w.observe("table", shuffled, 1000)
        assertFalse(w.changed)
        w.observe("table", sample(.4f), 1900)
        w.observe("table", sample(.4f).apply { this[4] = Float.NaN }, 2900)
        w.observe("table", sample(.4f), 3900)
        w.forget("table")
        w.remember("table", original)
        w.observe("table", sample(.4f), 4900)
        assertFalse(w.changed)
    }
    @Test fun isolatedChangesNewAnchorsAndSubThresholdJitterAreInconclusive() {
        val w = LayoutWatch()
        val original = sample(0f)
        w.remember("chair", original)
        w.begin(false)
        assertFalse(w.due("new-anchor", 0))
        for (now in listOf(10L, 950L, 1900L)) {
            w.observe("new-anchor", sample(.8f), now)
            w.observe("chair", sample(.119f), now)
        }
        assertFalse(w.changed)
        val local = original.copyOf()
        for (i in 0 until 15) local[i * 3] += .45f
        w.observe("chair", local, 2900)
        w.observe("chair", local, 3900)
        assertFalse(w.changed)
    }

    @Test fun movedFurnitureCanBeReportedAfterMeshResamplingButOnlyOncePerScan() {
        val w = LayoutWatch()
        // Synthetic chair with 96 vertices. Each horizontal row contains four corners.
        val base = FloatArray(96 * 3) { i ->
            when (i % 3) {
                0 -> if ((i / 3) % 4 < 2) -.2f else .2f
                1 -> .035f * (i / 12)
                else -> if ((i / 3) % 2 == 0) -.2f else .2f
            }
        }
        w.remember("chair", base)
        w.begin(false)
        val shift = FloatArray(72) { i ->
            base[((i / 3) * 95 / 23) * 3 + i % 3] + if (i % 3 == 0) .74f else 0f
        }
        w.observe("chair", shift, 400)
        assertFalse(w.changed)
        val shuffled = FloatArray(shift.size) { shift[(it + 24) % shift.size] }
        w.observe("chair", shuffled, 1310)
        assertTrue(w.changed)
        assertFalse(w.due("chair", 3000))
        w.begin(false)
        assertTrue(w.due("chair", 4000))
        assertFalse(w.changed)
    }

    @Test fun ignoreTransientMovementNoiseAndTrackingLoss() {
        val w=LayoutWatch()
        w.remember("desk",sample(0f))
        w.observe("desk",sample(.2f),0)
        w.observe("desk",sample(.02f),810)
        w.observe("desk",sample(.2f),1650)
        w.observe("desk",null,2480)
        w.observe("desk",sample(.2f),3360)
        w.observe("desk",sample(.4f),4430)
        w.observe("desk",sample(.4f),16000)
        assertFalse(w.changed)
    }
}
