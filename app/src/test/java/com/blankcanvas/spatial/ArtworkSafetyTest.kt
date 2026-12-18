package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.*
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class ArtworkSafetyTest {
    private fun dot(buffer: SurfacePaintBuffer, x: Float, color: Int = 0xff0055aa.toInt()) =
        buffer.addPrecisionStroke(Vec3f(x, 0f, 0f), Vec3f(0f,0f,1f), .01f, PaintColor.fromArgb(color),
            PaintOwner.PLAYER, SemanticCategory.WALL, Vec3f(0f,0f,1f), recordUndo = false).also { buffer.breakStrokeChain() }

    @Test fun slowInkSubmissionDoesNotHoldUpEditingOrAcceptASecondWriter() = runBlocking {
        val scene = Thread.currentThread()
        val transfer = InkTransfer(this)
        val b = SurfacePaintBuffer()
        val page = Any()
        dot(b, .25f)
        b.uploaded(0)
        b.clearDirty()
        val entered = CompletableDeferred<Thread>()
        val release = CountDownLatch(1)
        val returned = CompletableDeferred<Pair<Thread, Boolean>>()
        transfer.submit(page, {
            entered.complete(Thread.currentThread())
            release.await(5L, TimeUnit.SECONDS)
        }) { result, _ -> returned.complete(Thread.currentThread() to result.getOrThrow()) }
        try {
            assertNotSame(scene, withTimeout(5000L) { entered.await() })
            assertTrue(transfer.owns(page))
            assertFalse(transfer.owns(Any()))
            assertTrue(runCatching { transfer.submit(page, { true }) { _, _ -> } }.isFailure)
            dot(b, .75f)
            assertEquals(30, b.firstDirtyVertex(0))
            assertEquals(60, b.endDirtyVertex(0))
        } finally {
            release.countDown()
        }
        assertEquals(scene to true, withTimeout(5000L) { returned.await() })
        assertFalse(transfer.busy)
        assertTrue(b.anyPageDirty())
    }

    @Test fun rejectedOrFailedStreamFallsBackAndRetriesTheEntirePage() = runBlocking {
        for (raises in listOf(false, true)) {
            val b = SurfacePaintBuffer(45)
            dot(b, .2f)
            val transfer = InkTransfer(this)
            b.clearDirty()
            val returned = CompletableDeferred<Boolean>()
            transfer.submit(Any(), {
                if (raises) error("unsupported writer thread")
                false
            }) { result, _ ->
                if (result.getOrNull() != true) b.retryPage(0)
                returned.complete(result.isFailure)
            }
            assertEquals(raises, withTimeout(5000L) { returned.await() })
            assertFalse(transfer.enabled)
            assertFalse(transfer.busy)
            assertTrue(b.isDirty)
            assertTrue(b.pageDirty(0))
            assertEquals(0, b.firstDirtyVertex(0))
            assertEquals(45 * 3, b.endDirtyVertex(0))
        }
    }

    @Test fun replacingCanvasDiscardsAnOutstandingUploadEvenIfTheSamePageIsReused() {
        val b = SurfacePaintBuffer()
        dot(b, .34f)
        val original = b.exportActiveSnapshot()
        val first = b.generation
        b.clearDirty()
        dot(b, .75f)
        assertEquals(first, b.generation)
        b.restoreActiveSnapshot(original)
        assertNotEquals(first, b.generation)
        assertTrue(b.pageDirty(0))
        assertTrue(b.pageVisible(0))
        val second = b.generation
        b.clearAll()
        assertNotEquals(second, b.generation)
        assertFalse(b.pageVisible(0))
    }

    @Test fun idleCanvasAllocatesNoGeometryAndAStrokeTouchesOnlyOnePage() {
        val b = SurfacePaintBuffer()
        assertEquals(0, b.allocatedTriangles)
        assertEquals(10, dot(b, .5f))
        assertEquals(SurfacePaintBuffer.PAGE_TRIANGLES,b.allocatedTriangles)
        val first = b.geometryPage(0)
        assertFalse(b.releaseEmptyPage(0))
        assertTrue(first.positions.any { it != 0f })
        assertSame(first,b.geometryPage(0))
        b.clearAll()
        assertFalse(b.releaseEmptyPage(0))
        b.clearDirty()
        assertTrue(b.releaseEmptyPage(0))
        assertEquals(0,b.allocatedTriangles)
    }

    @Test fun restoringErasingAndUndoAcrossAPageBoundaryPreservesCoordinatesAndColor() {
        val n = SurfacePaintBuffer.PAGE_TRIANGLES
        val b = SurfacePaintBuffer(n+2)
        val coords = FloatArray((n+2)*9)
        val colors = IntArray(n+2) { 0xff001000.toInt() + it }
        val attributes = IntArray(n+2) { if (it<n) 0 else 1 }
        for (i in colors.indices) {
            val x = if (i<n) -1f else 1f
            floatArrayOf(x,0f,0f, x,.01f,0f, x+.01f,0f,0f).copyInto(coords,i*9)
        }
        val original = SurfacePaintSnapshot(coords,colors,attributes=attributes)
        b.restoreActiveSnapshot(original)
        val shared = b.captureHistory()
        assertEquals(n+2,b.allocatedTriangles)
        assertEquals(2,b.geometryPage(1).size)
        assertEquals(1f,b.geometryPage(1).positions[0],0f)
        assertEquals(1f,b.positions[n*9],0f)
        assertEquals(colors[n] and 255,b.colors[n*12+2].toInt() and 255)
        assertEquals(2,b.eraseAt(Vec3f(1f,0f,0f),.07f,layer=1))
        b.commitStrokeGroup()
        b.clearDirty()
        assertTrue(b.releaseEmptyPage(1))
        assertEquals(n,b.allocatedTriangles)
        assertTrue(b.undo())
        val restored = b.exportActiveSnapshot()
        assertArrayEquals(coords,restored.triangleCoords,0f)
        assertArrayEquals(colors,restored.triangleArgb)
        assertArrayEquals(attributes,restored.attributes)
        assertTrue(b.redo())
        assertEquals(n,b.activeTriangleCount)
        assertArrayEquals(coords,shared.asSnapshot().triangleCoords,0f)
        b.restoreActiveSnapshot(shared.asSnapshot())
        assertArrayEquals(colors,b.exportActiveSnapshot().triangleArgb)
    }

    @Test fun fullCanvasReusesOnlyErasedSlotsAndRejectsTruncatedRestore() {
        val b = SurfacePaintBuffer(30)
        for (i in 1..3) assertEquals(10, dot(b, i.toFloat()))
        val before = b.exportActiveSnapshot()
        assertEquals(0, dot(b, 4f))
        assertTrue(b.capacityBlocked)
        assertArrayEquals(before.triangleCoords, b.exportActiveSnapshot().triangleCoords, 0f)
        assertEquals(10, b.eraseAt(Vec3f(2f,0f,0f),.02f,false))
        assertEquals(10, dot(b, 5f, -1))
        val after = b.exportActiveSnapshot()
        assertEquals(10, after.triangleArgb.count { it == -1 })
        assertTrue(after.triangleCoords.sliceArray(0 until 90).contentEquals(before.triangleCoords.sliceArray(0 until 90)))
        assertTrue(runCatching { b.restoreActiveSnapshot(before.copy(triangleCoords = FloatArray(0))) }.isFailure)
        assertArrayEquals(after.triangleCoords,b.exportActiveSnapshot().triangleCoords,0f)
    }

    @Test fun muralWrapsThinReturnsButLeavesSmallObjectsAlone() {
        val mesh=SubdividedMeshBuilder(SemanticCategory.LAMP).apply {
            val p=Vec3f(.2f,1.24f,-2f)
            addSubdividedQuad(p,Vec3f(.80f,0f,0f),Vec3f(0f,.4f,0f),.066f)
            addSubdividedQuad(p,Vec3f(0f,0f,-.026f),Vec3f(0f,.4f,0f),.066f)
            addSubdividedQuad(p+Vec3f(.3f,.17f,.18f),Vec3f(.08f,0f,0f),Vec3f(0f,.08f,0f),.04f)
        }.build("trim","trim")
        val zones=PaintableChunk(mesh).roomZones
        val wall=zones[SurfaceZone.WALL.ordinal]!!
        assertTrue(wall.vertices.any { mesh.positions[3*it+2] < -2.01f })
        for(i in wall.vertices.indices) {
            val uv=wall.geometry[i*RoomZone.STRIDE+8]
            assertEquals(.5f+mesh.positions[wall.vertices[i]*3]/7.2f,uv,.0001f)
        }
        val small=zones[SurfaceZone.ACCENT_CERAMIC_METAL.ordinal]!!
        assertTrue(small.vertices.all { mesh.positions[3*it+2]>-1.90f })
    }

    @Test fun uprightDecorContinuesTheWallMuralButSmallObjectsKeepTheirMaterial() {
        fun panel(size: Float, category: SemanticCategory = SemanticCategory.OTHER): PaintableChunk {
            val mesh = SubdividedMeshBuilder(category).apply {
                addSubdividedQuad(Vec3f(-.2f, 1.2f, -2f), Vec3f(size, 0f, 0f),
                    Vec3f(0f, size * .75f, 0f), .07f)
            }.build("panel", "panel")
            return PaintableChunk(mesh)
        }
        assertNotNull(panel(.48f, SemanticCategory.LAMP).roomZones[SurfaceZone.WALL.ordinal])
        val large = panel(.48f)
        val wall = large.roomZones[SurfaceZone.WALL.ordinal]!!
        assertNull(large.roomZones[SurfaceZone.ACCENT_CERAMIC_METAL.ordinal])
        assertEquals(large.triangleCount * 3, wall.indices.size)
        for (i in wall.vertices.indices) {
            val offset = i * RoomZone.STRIDE
            assertEquals(.5f + wall.geometry[offset] / 7.2f, wall.geometry[offset + 8], .0001f)
            assertEquals(wall.geometry[offset + 1] / 3.6f, wall.geometry[offset + 9], .0001f)
        }
        val small = panel(.16f)
        assertNotNull(small.roomZones[SurfaceZone.ACCENT_CERAMIC_METAL.ordinal])
        assertNull(small.roomZones[SurfaceZone.WALL.ordinal])
    }

    @Test fun inkPreparesOnePageAheadNearTheEndOfTheActivePage() {
        val b = SurfacePaintBuffer()
        assertEquals(0, b.pageToPrepare)
        repeat(152) { dot(b, it / 100f) }
        assertEquals(0, b.pageToPrepare)
        repeat(3) { dot(b, 1.55f) }
        assertEquals(1, b.pageToPrepare)
        b.clearAll()
        assertEquals(0, b.pageToPrepare)
    }

    @Test fun longSessionNoWrapAndBoundedHistory() {
        val buf = SurfacePaintBuffer()
        val graph = CreativeTimelineGraph()
        for (i in 0 until 14000) {
            val n = dot(buf, (i % 2000) / 1000f)
            if (i % 250 == 0) graph.recordCommit("ink", -1, buf.captureHistory())
            assertEquals(if (i < 12800) 10 else 0, n)
        }
        assertEquals(128000, buf.activeTriangleCount)
        assertTrue(graph.snapshotUiState().totalCommitCount <= 51)
        assertEquals(0f,buf.exportActiveSnapshot().triangleCoords[0],.0001f)
    }

    @Test fun memoryBudgetKeepsForkAndBothTipsButReclaimsOldUnsharedPages() {
        val history=CreativeTimelineGraph(historyBudget=6000L)
        val b=SurfacePaintBuffer(60)
        dot(b,1f)
        history.recordCommit("base",-1,b.captureHistory()).first
        repeat(15) { i ->
            b.clearAll()
            dot(b,i.toFloat())
            history.recordCommit("edit",-1,b.captureHistory())
        }
        assertTrue(history.retainedBytes<=6000L)
        val branch=history.snapshotUiState().activeBranch!!
        repeat(3) { history.stepBack() }
        val id=history.snapshotUiState().currentCommitId
        for (i in 1..20) {
            b.clearAll();dot(b,(i+1).toFloat())
            history.recordCommit("second",-1,b.captureHistory())
        }
        assertTrue(history.retainedBytes<=6000L)
        assertNotNull(history.checkoutCommit(id).first)
        assertEquals(branch.headCommitId, history.checkoutBranch(branch.id).first!!.id)
        history.reset()
        assertEquals(0L,history.retainedBytes)
    }

    @Test fun lowerLayersRecoverCoverageAfterErasingTop() {
        val buf=SurfacePaintBuffer(80)
        dot(buf,0f)
        buf.paintAttributes=1
        dot(buf,0f)
        buf.eraseAt(Vec3f.ZERO,.08f,false,1)
        assertTrue(buf.finishLayerErase())
        assertFalse(buf.finishLayerErase())
        assertTrue(buf.playerFineAreaSqm>0f)
        assertEquals(10,buf.activeTriangleCount)
    }

    @Test fun binaryRoundTripHeaderLegacyAndTruncation() {
        val dir = Files.createTempDirectory("paint-store").toFile()
        try {
            val b = SurfacePaintBuffer(200)
            b.paintAttributes = 2
            dot(b, 1f)
            b.setVisibleLayers(3)
            val snap = PaintSnapshot("work", "海 · 一", 7L, 17f, .2f, 0f,
                listOf(ChunkPaintSnapshot("wall", listOf(PaintedVertexRecord(3,1,-1)))),
                b.exportActiveSnapshot(), "myRoom", "test")
            val store = PaintSnapshotStorage(dir)
            store.save(snap)
            val restored = store.load("work")
            assertEquals(snap.card(), restored.card())
            assertEquals(snap.chunks, restored.chunks)
            assertArrayEquals(snap.surfacePaint.triangleCoords, restored.surfacePaint.triangleCoords, 0f)
            assertArrayEquals(snap.surfacePaint.attributes, restored.surfacePaint.attributes)
            assertEquals(3,restored.surfacePaint.visibleLayers)
            assertTrue(runCatching { store.save(snap.copy(surfacePaint = snap.surfacePaint.copy(triangleCoords = FloatArray(2)))) }.isFailure)
            assertEquals(snap.card(),store.load("work").card())
            dir.resolve("legacy.json").writeText(PaintSnapshotCodec.encode(snap.copy(id="legacy")))
            assertEquals(2, store.listCards().size)
            assertTrue(dir.resolve("legacy.meta").isFile)
            val file = dir.resolve("work.bcs")
            file.writeBytes(file.readBytes().dropLast(8).toByteArray())
            assertEquals(2, store.listCards().size)
            assertTrue(runCatching { store.load("work") }.isFailure)
            assertTrue(runCatching { store.load("../work") }.isFailure)
            assertTrue(store.delete("legacy"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
