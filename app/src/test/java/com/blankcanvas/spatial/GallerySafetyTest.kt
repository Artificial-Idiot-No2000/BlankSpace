package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class GallerySafetyTest {
    @get:Rule val temp=TemporaryFolder()
    private fun work(id:String) = PaintSnapshot(id,"蓝色",32L,0f,0f,0f,emptyList(),
        SurfacePaintSnapshot(floatArrayOf(0f,0f,-1f,1f,0f,-1f,1f,1f,-1f),intArrayOf(-123)),
        "room","tidal_bay",false,WorkSetup(2,0,listOf("海","船","天空")))
    @Test fun trashSurvivesRestartAndRestorationAndPurgingAreIndependent()=runTest {
        val folder=temp.newFolder()
        val store=PaintSnapshotStorage(folder)
        val family=WorkLibrary.freshId()
        val one=store.save(work(WorkLibrary.revision(family)))
        val two=store.save(work(WorkLibrary.revision(family)))
        assertNotEquals(one.id,two.id)
        assertEquals(one.family,two.family)
        val a=WorkLibrary(this,this){}
        a.open(store)
        advanceUntilIdle()
        a.delete(one);advanceUntilIdle()
        assertEquals(listOf(two),a.cards.value)
        assertEquals(listOf(one),a.discarded.value)
        val after=WorkLibrary(this,this){}
        after.open(PaintSnapshotStorage(folder));advanceUntilIdle()
        assertEquals(listOf(one),after.discarded.value)
        after.retrieve(one);advanceUntilIdle()
        assertTrue(after.discarded.value.isEmpty())
        assertArrayEquals(work(one.id).surfacePaint.triangleCoords,store.load(one.id).surfacePaint.triangleCoords,0f)
        assertEquals("天空",store.load(one.id).setup.names[2])
        after.delete(two);advanceUntilIdle()
        after.retrieve(two,true);advanceUntilIdle()
        assertTrue(store.trash().isEmpty())
        assertEquals(one,store.listCards().single())
    }

    @Test fun sameTitleFromDifferentWorksHasNoSharedHistory() {
        assertNotEquals(work(WorkLibrary.freshId()).card().family,work(WorkLibrary.freshId()).card().family)
    }
    @Test fun migrationOnlyMovesNewInkAndNeverAddsRoomScore() {
        val ink=SurfacePaintBuffer(44)
        ink.restoreActiveSnapshot(work("a").surfacePaint)
        val tools=InkEditor(ink,VertexPaintEngine(),{},{_,_->},{})
        val art=Exhibit.build(work("b"))!!
        assertTrue(tools.importArt(art,Vec3f.ZERO,Vec3f(0f,0f,-1f)))
        assertEquals(2,ink.activeTriangleCount)
        assertEquals(1,tools.selectionSize.value)
        assertEquals(0f,ink.exportActiveSnapshot().playerFineAreaSqm,.0001f)
        assertTrue(tools.transform(delete=true))
        assertArrayEquals(art.coords,ink.exportActiveSnapshot().triangleCoords,0f)
    }
    @Test fun salonKeepsThreeDistinctSpatialCenters() {
        val art=Exhibit.build(work("b"))!!
        val three=StudioSalon.compose(listOf(art,art,art))
        assertEquals(111,three.size)
        assertTrue(three.span>2f)
        assertTrue(three.coords.all { it.isFinite() })
        assertTrue(three.steps.distinct().size>=3)
    }
}
