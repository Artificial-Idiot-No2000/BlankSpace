package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.AtelierRoom
import com.blankcanvas.spatial.core.paint.*
import java.io.File
import java.util.zip.ZipFile
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class SailboatExampleTest {
    @get:Rule val temp = TemporaryFolder()
    private val source = File("src/main/assets", WorkLibrary.SAILBOAT)

    @Test fun bundledExampleContainsNoPhotosAndBelongsToTheOfflineRoom() {
        ZipFile(source).use { z -> assertEquals(listOf("work.bcs"),z.entries().asSequence().map { it.name }.toList()) }
        assertTrue(File("src/main/assets", WorkLibrary.SAILBOAT_IMAGE).length() > 0)
        val s = source.inputStream().use { ProjectBundle.read(it,temp.root,temp.root,"example") }
        val room = File("src/main/assets",AtelierRoom.ASSET).inputStream().use(AtelierRoom::load)
        val chunks = room.map { PaintableChunk(it) }
        assertTrue(s.chunks.isEmpty())
        assertTrue(ArtBoard.decode(s.setup.boards).all { it.image.isBlank() })
        assertEquals(10455,s.surfacePaint.triangleCount)
        assertEquals(RoomIdentity.key(chunks),s.roomKey)
        assertTrue(RoomIdentity.compatible(s,chunks,s.roomKey))
        // WorkLibrary prepares ordered, bounded pages before the viewer is given the exhibit.
        // Animation anchors bind to those new triangle indices, not the import order.
        val art = checkNotNull(Exhibit.build(s, emptyMap(), emptyList(), true)).scaled(131072)
        assertEquals(s.surfacePaint.triangleCount, art.size)
        assertTrue(art.cues.size > InkAnimation.LIMIT / 2)
        for (economy in listOf(false, true)) {
            val frame = InkAnimation()
            val count = frame.preview(art.cues,art.size,0f,economy)
            assertTrue(count > 0)
            val start = frame.positions.copyOfRange(0,count*9)
            frame.preview(art.cues,art.size,.93f,economy)
            assertFalse(start.contentEquals(frame.positions.copyOfRange(0,frame.triangles*9)))
        }
    }

    @Test fun onlyAnExplicitActionCreatesAnIndependentEditableCopy() = runTest {
        val storage = PaintSnapshotStorage(temp.newFolder())
        val cache = temp.newFolder()
        val original = storage.save(PaintSnapshot("auto_preserved","已有草稿",1L,0f,0f,0f,emptyList(),roomKey="other"))
        val library = WorkLibrary(this,this) {}
        library.open(storage)
        advanceUntilIdle()
        library.enterRoom("other")
        val added = mutableListOf<String>()
        fun request() = library.addSailboat(cache,source::inputStream) { added.add(it) }
        assertEquals(listOf(original),library.cards.value)
        request()
        assertTrue(library.busy.value)
        request()
        advanceUntilIdle()
        assertEquals(1, added.size)
        request()
        advanceUntilIdle()
        assertEquals(2,added.toSet().size)
        assertEquals(3,storage.listCards().size)
        val cards = library.cards.value.filterNot { it.draft }
        assertEquals(2,cards.map { it.family }.toSet().size)
        assertTrue(cards.all { it.title == "星河帆船" && !it.draft && !it.favorite })
        assertEquals(original,storage.listCards().single { it.draft })
        assertEquals("other",library.roomKey)
        assertNotEquals("other",storage.load(added.first()).roomKey)
        assertFalse(library.busy.value)
        assertTrue(cache.list().orEmpty().isEmpty())
    }

    @Test fun failedReadReleasesLibraryWithoutSelectingOrSavingAnything() = runTest {
        val storage = PaintSnapshotStorage(temp.newFolder())
        val library = WorkLibrary(this,this) {}
        library.open(storage)
        advanceUntilIdle()
        library.addSailboat(temp.newFolder(),{ byteArrayOf(1,2).inputStream() }) { fail("Selected incomplete work") }
        advanceUntilIdle()
        assertTrue(storage.listCards().isEmpty())
        assertFalse(library.busy.value)
    }
}
