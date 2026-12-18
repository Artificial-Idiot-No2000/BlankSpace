package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.paint.StudioFiles
import org.junit.Assert.*
import org.junit.Test

class StudioFilesTest {
    @Test fun eachVariantAdvertisesItsOwnExternalDirectory() {
        for (suffix in listOf("", ".studio", ".contour")) {
            val name = "com.blankcanvas.spatial$suffix"
            val path = "Android/data/$name/files/Import"
            assertEquals(path, StudioFiles.inboxPath(name))
            val project = StudioFiles.missingFileHint(name, true, true)
            val image = StudioFiles.missingFileHint(name, true, false)
            assertTrue(project.contains(".bcp") && project.endsWith(path))
            assertTrue(image.contains("图片") && image.endsWith(path))
        }
    }

    @Test fun invalidPickerUriDoesNotTellTheUserToMoveTheFile() {
        for (project in listOf(false, true)) {
            val hint = StudioFiles.missingFileHint("my.app", false, project)
            assertFalse(hint.contains("Import"))
            assertTrue(hint.contains("重新选择"))
        }
    }
}
