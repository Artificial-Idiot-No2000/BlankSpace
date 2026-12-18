package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.scan.*
import org.junit.Assert.*
import org.junit.Test

class FocusRetryTest {
    private val hint = DepthHint(enabled = true, count = 5, mode = DetailMode.TARGET,
        translated = 4, stereo = true, stereoEnabledAt = 10)
    private val frames = List(5) {
        val pose = DepthPose(it * 200L, Vec3f(it * .12f, 1.4f, 0f), Vec3f(0f, 0f, -1f), Vec3f.UP)
        DepthFrame(pose, FloatArray(DepthFrame.COUNT))
    }

    @Test fun reusesOnlyForegroundDepthFromLocalMode() {
        val seed = FocusSeed(hint, frames)
        val item = checkNotNull(seed.itemHint(1100))
        assertEquals(DetailMode.ITEM, item.mode)
        assertEquals(5, item.count)
        assertFalse(item.stereo)
        assertEquals(-1L, item.stereoEnabledAt)
        assertTrue(hint.stereo)
        assertNull(seed.itemHint(90800))
        assertNull(seed.itemHint(799))
        assertNull(FocusSeed(hint.copy(mode = DetailMode.WALK), frames).itemHint(900))
    }

    @Test fun requiresFourUsableObservationsAndTranslation() {
        val onlyThree = frames.mapIndexed { i, f -> f.copy(referenceOnly = i < 2) }
        assertNull(FocusSeed(hint, onlyThree).itemHint(900))
        assertNull(FocusSeed(hint.copy(translated = 1), frames).itemHint(900))
        val four = frames.mapIndexed { i, f -> f.copy(referenceOnly = i == 0) }
        assertEquals(4, FocusSeed(hint, four).itemHint(900)?.count)
    }
}
