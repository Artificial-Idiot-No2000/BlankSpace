package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.paint.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

@OptIn(ExperimentalCoroutinesApi::class)
class WorkLibraryTest {
    private fun work(n:Int,room:String="room"): PendingWork {
        val ink = SurfacePaintSnapshot(
            floatArrayOf(0f,0f,-.6f,.1f,0f,-.6f,0f,.1f,-.6f),
            intArrayOf(0xff112233.toInt()+n),attributes=intArrayOf(n shl 9))
        return PendingWork(PaintSnapshot("snap_$n","第 $n 张",n.toLong(),.4f,.1f,0f,
            emptyList(),roomKey=room,style="tidal_bay"),ink)
    }

    @Test fun viewingASavedDraftDoesNotRotateOrOverwriteTheRecoveryFiles() = runTest {
        val directory = Files.createTempDirectory("draft-open").toFile()
        try {
            val lib = WorkLibrary(this,this) { fail(it) }
            val store = PaintSnapshotStorage(directory)
            lib.open(store)
            lib.enterRoom("room")
            lib.queue(work(1))
            lib.beginLoadedWork()
            advanceUntilIdle()
            val first = lib.cards.value.single()
            repeat(8) { lib.beginLoadedWork() }
            advanceUntilIdle()
            assertEquals(listOf(first),lib.cards.value)
            assertNull(lib.lastDraft.value)
            lib.queue(work(2))
            advanceUntilIdle()
            assertEquals(2,lib.cards.value.size)
            assertEquals(1L,store.load(first.id).timestampMs)
            assertEquals(2L,store.load(lib.cards.value.first().id).timestampMs)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun backgroundBurstRecoversNewestCompleteRevisionAndRetainsThreeDrafts() = runTest {
        val directory=Files.createTempDirectory("draft-recovery").toFile()
        try {
            val events=mutableListOf<String>()
            val store=PaintSnapshotStorage(directory)
            val lib=WorkLibrary(this,this) {events.add(it)}
            lib.open(store)
            lib.enterRoom("room")
            for (i in 1..96) {
                lib.queue(work(i))
                lib.flush()
            }
            advanceUntilIdle()
            assertTrue(events.isEmpty())
            val single=lib.cards.value.single()
            assertEquals(96L,single.timestampMs)
            assertEquals(96 shl 9,store.load(single.id).surfacePaint.attributes.single())
            val next=WorkLibrary(this,this) {events.add(it)}
            next.open(store)
            next.enterRoom("room")
            advanceUntilIdle()
            assertEquals(single,next.lastDraft.value)
            next.revise(single,favorite=true)
            advanceUntilIdle()
            val keeper=next.cards.value.single {it.favorite}
            assertFalse(keeper.draft)
            repeat(6) { i ->
                next.enterRoom("room")
                next.queue(work(100+i))
                advanceUntilIdle()
            }
            assertEquals(3,store.listCards().count {it.draft})
            assertEquals(105L,store.listCards().first {it.draft}.timestampMs)
            assertEquals(keeper,store.load(keeper.id).card())
            next.enterRoom("other")
            assertNull(next.lastDraft.value)
            next.queue(work(110,"other"))
            advanceTimeBy(200)
            assertFalse(next.cards.value.any {it.roomKey=="other"})
            next.flush()
            advanceUntilIdle()
            val other = next.cards.value.single { it.draft && it.roomKey == "other" }
            assertEquals(110L, other.timestampMs)
            assertEquals("other", store.load(other.id).roomKey)
            next.enterRoom("other")
            assertEquals(other, next.lastDraft.value)
            assertEquals(keeper, next.cards.value.first { it.favorite })
            assertEquals(3,next.cards.value.count {it.draft && it.roomKey=="room"})
        } finally {directory.deleteRecursively()}
    }

    @Test fun relockWhilePreviousRevisionIsInFlightRecoversTheRightDraftOnce() = runTest {
        val directory = Files.createTempDirectory("relock-recovery").toFile()
        try {
            val lib = WorkLibrary(this, this) { fail(it) }
            lib.open(PaintSnapshotStorage(directory))
            lib.enterRoom("room")
            lib.queue(work(1))
            lib.enterRoom("")
            lib.enterRoom("room")
            advanceUntilIdle()
            assertEquals(1L, lib.lastDraft.value!!.timestampMs)
            lib.queue(work(2))
            lib.enterRoom("room")
            lib.dismissRecovery()
            advanceUntilIdle()
            assertNull(lib.lastDraft.value)
            lib.enterRoom("other")
            lib.queue(work(3, "room"))
            advanceUntilIdle()
            assertNull(lib.lastDraft.value)
            assertEquals(2, lib.cards.value.size)
            lib.enterRoom("room")
            assertEquals(2L, lib.lastDraft.value!!.timestampMs)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun savedWorkSurvivesBadWriteAndCopyOrDeleteIsIsolated() = runTest {
        val directory=Files.createTempDirectory("saved-work").toFile()
        try {
            val store=PaintSnapshotStorage(directory)
            val lib=WorkLibrary(this,this) {}
            lib.open(store)
            lib.enterRoom("room")
            assertTrue(lib.save(work(2)))
            assertFalse(lib.save(work(2)))
            advanceUntilIdle()
            val original=lib.cards.value.single()
            lib.revise(original,"新名字",true)
            advanceUntilIdle()
            val renamed=store.load(original.id)
            assertEquals("新名字",renamed.title)
            assertTrue(renamed.favorite)
            val invalid=renamed.copy(surfacePaint=renamed.surfacePaint.copy(triangleCoords=floatArrayOf(0f)))
            assertTrue(runCatching {store.save(invalid)}.isFailure)
            assertEquals(renamed.card(),store.load(renamed.id).card())
            lib.revise(renamed.card(),copy=true)
            advanceUntilIdle()
            val copy=lib.cards.value.single {it.id!=original.id}
            assertFalse(copy.favorite)
            assertArrayEquals(renamed.surfacePaint.triangleCoords,store.load(copy.id).surfacePaint.triangleCoords,0f)
            lib.delete(copy)
            advanceUntilIdle()
            assertEquals(renamed.card(),lib.cards.value.single())
            assertFalse(lib.busy.value)
        } finally {directory.deleteRecursively()}
    }

    @Test fun onlyTheNewestVisibleEditCanChangeTheSaveIndicator() = runTest {
        val dir=Files.createTempDirectory("status").toFile()
        try {
            val lib=WorkLibrary(this,this) {}
            lib.open(PaintSnapshotStorage(dir))
            lib.enterRoom("room")
            lib.queue(work(11))
            lib.flush()
            lib.queue(work(12))
            runCurrent()
            assertEquals(SavePhase.QUEUED,lib.saveStatus.value.phase)
            advanceUntilIdle()
            assertEquals(SavePhase.SAVED,lib.saveStatus.value.phase)
            assertTrue(lib.saveStatus.value.whenMs>0)
            lib.save(work(13))
            lib.beginLoadedWork()
            advanceUntilIdle()
            assertEquals(SavePhase.CLEAN,lib.saveStatus.value.phase)
            lib.save(work(14))
            advanceUntilIdle()
            assertFalse(lib.saveStatus.value.draft)
            assertEquals(SavePhase.SAVED,lib.saveStatus.value.phase)
        } finally { dir.deleteRecursively() }
    }

    @Test fun failedDraftCanRetryWithoutOneMoreStroke() = runTest {
        val root=Files.createTempDirectory("retry").toFile()
        try {
            val dir=root.resolve("store")
            val lib=WorkLibrary(this,this) {}
            lib.open(PaintSnapshotStorage(dir))
            lib.enterRoom("room")
            runCurrent()
            if(dir.isDirectory) dir.delete()
            dir.writeText("unavailable")
            lib.queue(work(14))
            advanceUntilIdle()
            assertEquals(SavePhase.FAILED,lib.saveStatus.value.phase)
            assertTrue(lib.cards.value.isEmpty())
            dir.delete()
            dir.mkdirs()
            lib.retrySave()
            advanceUntilIdle()
            assertEquals(SavePhase.SAVED,lib.saveStatus.value.phase)
            assertEquals(14L,lib.cards.value.single().timestampMs)
        } finally { root.deleteRecursively() }
    }

    @Test fun roomChangeWaitsForTheLatestBytesAndConsumesTheRequestOnlyOnce() = runTest {
        val dir = Files.createTempDirectory("change-room").toFile()
        try {
            val store = PaintSnapshotStorage(dir)
            val lib = WorkLibrary(this, this) {}
            lib.open(store)
            lib.enterRoom("room")
            lib.queue(work(1))
            lib.flush()
            lib.queue(work(2))
            var changed = 0
            lib.afterSaved {
                assertFalse(lib.busy.value)
                assertEquals(2L, store.load(lib.cards.value.single().id).timestampMs)
                changed++
                lib.enterRoom("next")
            }
            lib.afterSaved { fail("Double tap must not run a second reset") }
            assertTrue(lib.busy.value)
            assertEquals("room", lib.roomKey)
            assertEquals(0, changed)
            advanceUntilIdle()
            assertEquals(1, changed)
            assertEquals("next", lib.roomKey)
            assertEquals(SavePhase.CLEAN, lib.saveStatus.value.phase)
        } finally { dir.deleteRecursively() }
    }

    @Test fun failedSaveRetainsCanvasAndRetryDoesNotRepeatADestructiveAction() = runTest {
        val root = Files.createTempDirectory("keep-work").toFile()
        try {
            val dir = root.resolve("storage")
            val lib = WorkLibrary(this, this) {}
            lib.open(PaintSnapshotStorage(dir))
            lib.enterRoom("room")
            runCurrent()
            dir.delete()
            dir.writeText("unavailable")
            lib.queue(work(3))
            lib.afterSaved { fail("Must not leave on write failure") }
            advanceUntilIdle()
            assertEquals(SavePhase.FAILED, lib.saveStatus.value.phase)
            assertFalse(lib.busy.value)
            lib.afterSaved { fail("Must not discard the retry") }
            assertEquals("room", lib.roomKey)
            dir.delete()
            dir.mkdirs()
            lib.retrySave()
            advanceUntilIdle()
            assertEquals(3L, lib.cards.value.single().timestampMs)
            assertEquals("room", lib.roomKey)
            lib.afterSaved { lib.enterRoom("next") }
            assertEquals("next", lib.roomKey)
        } finally { root.deleteRecursively() }
    }

    @Test fun laterInputAndBackgroundCancelOnlyNavigationAndNeverCancelTheWrite() = runTest {
        val dir = Files.createTempDirectory("changed-before-save").toFile()
        try {
            val lib = WorkLibrary(this, this) {}
            lib.open(PaintSnapshotStorage(dir))
            lib.enterRoom("room")
            lib.queue(work(1))
            lib.afterSaved { fail("Old action crossed a new edit") }
            lib.queue(work(2))
            assertFalse(lib.busy.value)
            lib.afterSaved { fail("Backgrounded action ran") }
            lib.cancelPendingAction()
            advanceUntilIdle()
            assertFalse(lib.busy.value)
            assertEquals(2L, lib.cards.value.single().timestampMs)
            assertEquals(SavePhase.SAVED, lib.saveStatus.value.phase)
        } finally { dir.deleteRecursively() }
    }

    @Test fun startingOverAfterClearPreservesThePreviousDraftEvenIfStillWriting() = runTest {
        val dir = Files.createTempDirectory("new-drawing").toFile()
        try {
            val store = PaintSnapshotStorage(dir)
            val lib = WorkLibrary(this, this) {}
            lib.open(store)
            lib.enterRoom("room")
            lib.queue(work(5))
            lib.emptyCanvas()
            lib.queue(work(6))
            advanceUntilIdle()
            val older = lib.cards.value.last()
            assertEquals(5L, store.load(older.id).timestampMs)
            assertEquals(6L, lib.cards.value.first().timestampMs)
            lib.emptyCanvas()
            assertEquals(SavePhase.CLEAN, lib.saveStatus.value.phase)
            lib.queue(work(7))
            advanceUntilIdle()
            assertEquals(listOf(7L, 6L, 5L), lib.cards.value.map { it.timestampMs })
        } finally { dir.deleteRecursively() }
    }

    @Test fun recyclingTheCurrentDraftKeepsTheMostRecentEditAndNextDrawingSeparate() = runTest {
        val dir = Files.createTempDirectory("recycle-active").toFile()
        try {
            val lib = WorkLibrary(this, this) {}
            val store = PaintSnapshotStorage(dir)
            lib.open(store)
            lib.enterRoom("room")
            lib.queue(work(1))
            advanceUntilIdle()
            val first = lib.cards.value.single()
            lib.queue(work(2))
            lib.delete(first)
            advanceUntilIdle()
            assertEquals(2L, lib.discarded.value.single().timestampMs)
            assertEquals(2L, store.trash().single().timestampMs)
            assertFalse(lib.busy.value)
            lib.queue(work(3))
            advanceUntilIdle()
            assertNotEquals(first.id, lib.cards.value.single().id)
            lib.retrieve(lib.discarded.value.single())
            advanceUntilIdle()
            assertEquals(listOf(3L, 2L), store.listCards().map { it.timestampMs })
        } finally { dir.deleteRecursively() }
    }

    @Test fun backgroundDuringManualSaveCommitsBytesWithoutChangingRooms() = runTest {
        val dir = Files.createTempDirectory("manual-pause").toFile()
        try {
            val lib = WorkLibrary(this, this) {}
            val store = PaintSnapshotStorage(dir)
            lib.open(store)
            lib.enterRoom("room")
            assertTrue(lib.save(work(4)) { lib.enterRoom("next") })
            lib.cancelPendingAction()
            assertTrue(lib.busy.value)
            advanceUntilIdle()
            assertFalse(lib.busy.value)
            assertEquals(4L, store.load("snap_4").timestampMs)
            assertEquals("room", lib.roomKey)
            assertEquals(SavePhase.SAVED, lib.saveStatus.value.phase)
            assertTrue(lib.save(work(5)) { lib.enterRoom("next") })
            advanceUntilIdle()
            assertEquals("next", lib.roomKey)
        } finally { dir.deleteRecursively() }
    }

    @Test fun backgroundCancelsOpeningArtworkButDoesNotDropACopy() = runTest {
        val dir = Files.createTempDirectory("load-pause").toFile()
        try {
            val lib = WorkLibrary(this, this) {}
            lib.open(PaintSnapshotStorage(dir))
            lib.enterRoom("room")
            lib.save(work(6))
            advanceUntilIdle()
            val saved = lib.cards.value.single()
            var opened = 0
            lib.read(saved) { opened++ }
            lib.cancelPendingAction()
            advanceUntilIdle()
            assertEquals(0, opened)
            assertFalse(lib.busy.value)
            lib.revise(saved, copy = true)
            lib.cancelPendingAction()
            advanceUntilIdle()
            assertEquals(2, lib.cards.value.size)
            lib.read(saved) { opened++ }
            advanceUntilIdle()
            assertEquals(1, opened)
        } finally { dir.deleteRecursively() }
    }

    @Test fun aDraftFinishingInTheSameSessionDoesNotCancelARequestedLoad() = runTest {
        val dir = Files.createTempDirectory("draft-load").toFile()
        try {
            val lib = WorkLibrary(this, this) {}
            lib.open(PaintSnapshotStorage(dir))
            lib.enterRoom("room")
            lib.save(work(7))
            advanceUntilIdle()
            val saved = lib.cards.value.single()
            lib.queue(work(8))
            lib.flush()
            var opened = 0L
            lib.read(saved) { opened = it.timestampMs }
            advanceUntilIdle()
            assertEquals(7L, opened)
            assertEquals(2, lib.cards.value.size)
            assertFalse(lib.busy.value)
        } finally { dir.deleteRecursively() }
    }

    @Test fun aNewEditSupersedesTheActionAttachedToAnOlderSave() = runTest {
        val dir = Files.createTempDirectory("edit-during-save").toFile()
        try {
            val lib = WorkLibrary(this, this) {}
            lib.open(PaintSnapshotStorage(dir))
            lib.enterRoom("room")
            assertTrue(lib.save(work(9)) { fail("Old save changed the current scene") })
            lib.queue(work(10))
            advanceUntilIdle()
            assertEquals(listOf(10L, 9L), lib.cards.value.map { it.timestampMs })
            assertTrue(lib.saveStatus.value.draft)
            assertFalse(lib.busy.value)
        } finally { dir.deleteRecursively() }
    }

    @Test fun aPendingImportDoesNotInsertStrokesAfterTheStudioIsPaused() = runTest {
        val dir = Files.createTempDirectory("import-pause").toFile()
        try {
            val lib = WorkLibrary(this, this) {}
            lib.open(PaintSnapshotStorage(dir))
            lib.enterRoom("room")
            lib.save(work(5))
            advanceUntilIdle()
            val room = RoomSource("room", emptyMap())
            var inserted = 0
            lib.arrange(lib.cards.value, room, move = true) { inserted++ }
            lib.cancelPendingAction()
            advanceUntilIdle()
            assertEquals(0, inserted)
            assertFalse(lib.busy.value)
            lib.arrange(lib.cards.value, room, move = true) { inserted++ }
            advanceUntilIdle()
            assertEquals(1, inserted)
        } finally { dir.deleteRecursively() }
    }

    @Test fun retryOfManualSaveNeverReplaysThePreviousRoomChange() = runTest {
        val root = Files.createTempDirectory("manual-save-retry").toFile()
        try {
            val dir = root.resolve("storage")
            val lib = WorkLibrary(this, this) {}
            lib.open(PaintSnapshotStorage(dir))
            lib.enterRoom("room")
            runCurrent()
            dir.delete()
            dir.writeText("unavailable")
            assertTrue(lib.save(work(4)) { fail("Unexpected room reset") })
            advanceUntilIdle()
            assertEquals(SavePhase.FAILED, lib.saveStatus.value.phase)
            dir.delete()
            dir.mkdirs()
            lib.retrySave()
            advanceUntilIdle()
            assertEquals(SavePhase.SAVED, lib.saveStatus.value.phase)
            assertFalse(lib.saveStatus.value.draft)
            assertEquals("room", lib.roomKey)
        } finally { root.deleteRecursively() }
    }
}
