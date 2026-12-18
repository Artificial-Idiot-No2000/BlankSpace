package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.PaintableChunk
import org.junit.Assert.*
import org.junit.Test

class ForegroundSurfaceTest {
    private val eye = Vec3f(0f, 1.4f, 0f)
    private val forward = Vec3f(0f, 0f, -1f)
    private val indices = listOf(0,1,2,2,1,3)
    private fun square(x: Float = 0f, z: Float = -1f) = listOf(
        Vec3f(x-.1f, 1.3f, z), Vec3f(x+.1f, 1.3f, z),
        Vec3f(x-.1f, 1.5f, z), Vec3f(x+.1f, 1.5f, z))
    private val room by lazy {
        MockRoomMeshSource.buildDefaultStudioRoom()
            .filter { it.primaryCategory == SemanticCategory.WALL }.map(::PaintableChunk)
    }
    private fun read(points: List<Vec3f>, human: Int = 0, triangles: List<Int> = indices,
                     walls: List<PaintableChunk> = room) =
        ForegroundExtractor(walls).extract(eye, forward, points.size, triangles, human > 0,
            { it < human }, points::get)
    private fun surface(x: Float = 0f) = read(square(x), 4, walls = emptyList()) as ForegroundResult.Surface

    @Test fun humanIsCutFromAMixedTileWithoutBorrowingAWallOrJoiningTheGap() {
        val samples = square(-.28f) + square(.28f) + square(0f,-2.6f)
        val faces = indices + indices.map { it+4 } + indices.map { it+8 } + listOf(1,3,8)
        val patch = (read(samples, 8, faces) as ForegroundResult.Surface).patch
        assertEquals(4, patch.faces)
        assertTrue(patch.human)
        assertEquals(8f, patch.nearest(eye, forward, 8f), 0f)
        val side = Vec3f(.28f,0f,-1f).normalized()
        assertTrue(patch.nearest(eye, side, 8f) < 1.1f)
        assertEquals(.8f, patch.nearest(eye, side, .8f), 0f)
    }

    @Test fun anUnlabelledObjectRequiresObservedFreeSpaceAndRealConnectivity() {
        val patch = (read(square()) as ForegroundResult.Surface).patch
        assertFalse(patch.human)
        assertEquals(2, patch.faces)
        assertEquals(ForegroundResult.Clear, read(square(), walls = emptyList()))
        assertEquals(ForegroundResult.Clear, read(square(z = -2.6f)))
        assertEquals(ForegroundResult.Clear, read(square(z = -2.50f)))
        assertEquals(ForegroundResult.Clear, read(square(z = -2.8f)))
        assertEquals(ForegroundResult.Clear, read(square(z = .7f)))
        val speckles = square(-.25f).take(3) + square(.25f).take(3)
        assertEquals(ForegroundResult.Clear, read(speckles, triangles = listOf(0,1,2,3,4,5)))
        val mixed = (read(square(-.2f) + square(.28f).take(3),
            triangles = indices + listOf(4,5,6)) as ForegroundResult.Surface).patch
        assertEquals(2, mixed.faces)
    }

    @Test fun unrevealedScanTilesAreStaticButCannotSupplyASyntheticReceiver() {
        fun source(points: List<Vec3f>) = points.flatMap { listOf(it.x, it.y, it.z) }.toFloatArray()
        val partial = ForegroundExtractor(room, listOf(source(square())))
        val jitter = square().map { it + Vec3f(.003f, -.003f, .003f) }
        assertEquals(ForegroundResult.Clear,
            partial.extract(eye, forward, 4, indices, false, { false }, jitter::get))
        val empty = ForegroundExtractor(emptyList(), listOf(source(square(z = -2.6f))))
        assertEquals(ForegroundResult.Clear,
            empty.extract(eye, forward, 4, indices, false, { false }, jitter::get))
        assertTrue(partial.extract(eye, forward, 4, indices, true, { true }, jitter::get)
            is ForegroundResult.Surface)
        assertTrue(partial.extract(eye, forward, 4, indices, false, { false }, square(z = -.75f)::get)
            is ForegroundResult.Surface)
    }

    @Test fun invalidSparseDistantOrStretchedPersonSamplesCannotProduceAHole() {
        val unsafe = ForegroundResult.Uncertain(Interruption.PERSON)
        assertEquals(unsafe, read(square(), 1))
        assertEquals(unsafe, read(square(), 4, listOf(0,1,2)))
        assertEquals(unsafe, read(square(), 4, indices + listOf(3,2,8)))
        assertEquals(unsafe, read(square(), 4, indices.dropLast(1)))
        assertEquals(unsafe, read(square(z = Float.NaN), 4))
        assertEquals(unsafe, read(square(z = -.1f), 4))
        assertEquals(unsafe, read(square(z = -6f), 4))
        assertEquals(unsafe, read(square().map { it.copy(x = it.x*4f) }, 4))
        assertEquals(unsafe, read(square(), 4, List(8194*3) { indices[it%6] }))
    }

    @Test fun loneRearLabelDoesNotOccludeButAnyNearbyOrForwardEvidenceStillPauses() {
        val rear=square(z=1.5f)
        val unsafe=ForegroundResult.Uncertain(Interruption.PERSON)
        assertEquals(ForegroundResult.Clear,read(rear,1))
        assertEquals(unsafe,read(rear,2))
        assertEquals(unsafe,read(square(z=.21f),1))
        assertEquals(unsafe,read(rear.mapIndexed { i,p-> if(i==2) p.copy(z=-.1f) else p },1))
        assertEquals(unsafe,read(square(z=-1.2f),1))
    }

    @Test fun replacementRemovalAndTimeoutHaveIndependentLifetimesAndNoGhostRay() {
        val state = ForegroundSet()
        assertNull(state.replace("a", surface(), 20, 25))
        assertTrue(state.dirty)
        state.uploaded()
        assertTrue(state.blocks(eye, forward, 2.6f))
        assertFalse(state.blocks(eye, forward, .6f))
        assertNull(state.replace("a", ForegroundResult.Clear, 19, 28))
        assertFalse(state.dirty)
        assertNull(state.replace("b", surface(.45f), 90, 90))
        assertEquals(4, state.faces)
        assertNull(state.replace("a", surface(-.4f), 100, 100))
        assertFalse(state.blocks(eye, forward, 2.6f))
        assertNull(state.replace("a", ForegroundResult.Clear, 105, 105))
        val out = FloatArray(18)
        state.copyInto(out)
        assertArrayEquals(surface(.45f).patch.xyz, out, 0f)
        assertFalse(state.overdue(990))
        assertTrue(state.overdue(991))
        state.clear()
        assertFalse(state.present)
        assertFalse(state.overdue(2000))
        assertEquals(Interruption.FEED_LOST, state.replace("c", surface(), 100, 1001))
        assertFalse(state.present)
    }

    @Test fun limitedResourcesCauseAnExplicitFallback() {
        val state = ForegroundSet()
        val entry = surface()
        repeat(24) { assertNull(state.replace("id-$it", entry, 100, 100)) }
        assertEquals(Interruption.FEED_LOST, state.replace("extra", entry, 100, 100))
        assertEquals(Interruption.PERSON, state.replace("id-1",
            ForegroundResult.Uncertain(Interruption.PERSON), 101, 101))
    }

    @Test fun rehearsalActuallyMovesAwayAndRevealsTheOriginalReceiver() {
        val demo = ContourRehearsal(eye, forward)
        val state = ForegroundSet()
        for (i in 0..100) {
            val t = .1f*i
            val result = demo.sample(eye, forward, t)
            assertNull("sample $i", state.replace("demo", result, i*100L, i*100L))
            assertEquals(t < 8.5f || i == 100, state.present)
            if (i == 0 || i == 100) assertTrue(state.blocks(eye, forward, 3f))
            if (i == 11 || i == 90) assertFalse(state.blocks(eye, forward, 3f))
        }
    }
}
