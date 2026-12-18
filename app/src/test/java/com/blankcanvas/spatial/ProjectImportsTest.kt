package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.paint.ProjectImports
import com.blankcanvas.spatial.core.paint.ProjectImports.Problem
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProjectImportsTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun emptyFolderRetainsTheHintUntilARetryCanOpenAnIndependentCopy() {
        val ui = ProjectImports()
        val initial = ui.begin()
        assertTrue(ui.waiting(initial))
        assertNull(ProjectImports.newest(temp.root))
        val directory = File(temp.root, "Import")
        assertTrue(directory.isDirectory)
        assertTrue(ui.finish(initial, problem=ProjectImports.failure(FileNotFoundException(), true)))
        val feedback = ui.latest.value.forRequest(initial)!!
        assertEquals(Problem.EMPTY,feedback.problem)
        assertNull(feedback.added)
        assertFalse(feedback.pending)
        val again = ui.begin()
        assertNull(ui.latest.value.problem)
        assertNull(ui.latest.value.forRequest(initial))
        val item = File(directory, "boat.BCP").apply { writeText("ok") }
        assertEquals(item, ProjectImports.newest(temp.root))
        assertTrue(ui.finish(again, added="copy3"))
        assertEquals("copy3",ui.latest.value.forRequest(again)?.added)
        assertNull(ui.latest.value.forRequest(0))
    }

    @Test fun chooserCancellationOrLatePickerMustNotReplaceANewerSelection() {
        val ui = ProjectImports()
        val old = ui.begin()
        assertTrue(ui.finish(old,problem=Problem.CANCELLED))
        assertFalse(ui.finish(old, added="late"))
        val latest = ui.begin()
        assertFalse(ui.finish(old,problem=Problem.NO_PICKER))
        assertTrue(ui.waiting(latest))
        assertTrue(ui.finish(latest,added="current"))
        assertFalse(ui.finish(latest,problem=Problem.BAD_FILE))
        assertEquals("current",ui.latest.value.added)
        assertNull(ui.latest.value.problem)
    }

    @Test fun emptyAndInaccessibleFoldersAreDifferentFromMalformedFilesAndPickerFailures() {
        assertEquals(Problem.UNREADABLE, ProjectImports.failure(FileNotFoundException(),false))
        assertEquals(Problem.UNREADABLE, ProjectImports.failure(SecurityException(),false))
        assertEquals(Problem.FOLDER, ProjectImports.failure(SecurityException(),true))
        assertEquals(Problem.BAD_FILE, ProjectImports.failure(IOException(),true))
        assertEquals(Problem.BAD_FILE, ProjectImports.failure(IllegalArgumentException(),false))
        for (dir in listOf(null, temp.newFile("not_a_directory"))) {
            val error = runCatching { ProjectImports.newest(dir) }.exceptionOrNull()
            assertNotNull(error)
            assertEquals(Problem.FOLDER,ProjectImports.failure(error!!,true))
        }
        assertTrue(Problem.values().all { it.message.length <= 21 })
    }

    @Test fun latestProjectReadSkipsDirectoriesPicturesAndPartiallyCopiedFiles() {
        val inbox=ProjectImports.folder(temp.root)
        File(inbox,"folder.bcp").mkdirs()
        File(inbox,"view.png").writeText("png")
        File(inbox,"other.bcp.partial").writeText("partial")
        assertNull(ProjectImports.newest(temp.root))
        val a=File(inbox,"a.bcp").apply { writeText("a") }
        val b=File(inbox,"b.bcp").apply { writeText("b") }
        assertTrue(b.setLastModified(a.lastModified()))
        assertEquals(b,ProjectImports.newest(temp.root))
        assertTrue(a.setLastModified(b.lastModified()+9000))
        assertEquals(a,ProjectImports.newest(temp.root))
    }
}
