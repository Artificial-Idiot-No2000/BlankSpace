package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.scan.PcStandby
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PcStandbyTest {
    @get:Rule val temp=TemporaryFolder()
    private val token="01A001B000C023D4".repeat(2)
    private val hash=ByteArray(32) { if(it%2==0) 0 else -1 }
    private val folder get()=temp.root
    private val dir get()=File(folder,"standby-v1")
    private fun request(value:String=token):File {
        assertTrue(dir.mkdir() || dir.isDirectory)
        return File(dir,"request").apply { writeText("BWAIT001 $value") }
    }
    @Test fun missingOrUnavailableStorageNeverFallsBackToAnotherPath() {
        assertNull(PcStandby.folder { null })
        assertNull(PcStandby.folder { throw SecurityException() })
        assertNull(PcStandby.folder { throw java.io.IOException() })
        assertNull(PcStandby.folder { throw IllegalStateException() })
        val expected = File(folder, "PcRebuild")
        assertEquals(expected, PcStandby.folder { folder })
        assertFalse(expected.exists())
    }

    @Test(expected = java.util.concurrent.CancellationException::class)
    fun cancelledFolderLookupDoesNotStartAnotherSolve() {
        PcStandby.folder { throw java.util.concurrent.CancellationException() }
    }

    @Test fun neverArmsItselfOrAcceptsAnExpiredOrMalformedRequest() {
        assertNull(PcStandby.claim(folder))
        assertFalse(dir.exists())
        request(token+"X")
        assertNull(PcStandby.claim(folder))
        request(token.lowercase())
        assertNull(PcStandby.claim(folder))
        val start=request().lastModified()
        assertNull(PcStandby.claim(folder,start-1))
        assertNull(PcStandby.claim(folder,start+600001))
        assertFalse(File(dir,"claimed").exists())
    }
    @Test fun publishesOneBoundOfferAfterClaimAndNeverUsesAPathProvidedByDesktop() {
        val at=request().lastModified()
        val hold=checkNotNull(PcStandby.claim(folder,at))
        assertTrue(File(dir,"claimed").isFile)
        assertFalse(hold.offer("../AB123",hash))
        assertFalse(hold.offer("00000FFF",hash.copyOf(31)))
        assertTrue(hold.offer("00000FFF",hash))
        assertFalse(hold.offer("FA12ACBD",hash))
        assertEquals("BREADY01 $token 00000FFF "+"00FF".repeat(16), File(dir,"ready").readText())
        assertFalse(File(dir,"ready.tmp").exists())
        hold.end()
        assertTrue(File(dir,"cancel").isFile)
        assertNull(PcStandby.claim(folder,at))
    }
    @Test fun anotherClaimCancelsBothAndAReplacedRequestCannotBeEndedByTheOldJob() {
        val at=request().lastModified()
        val hold=checkNotNull(PcStandby.claim(folder,at))
        assertNull(PcStandby.claim(folder,at))
        val cancel=File(dir,"cancel")
        assertTrue(cancel.exists())
        assertFalse(hold.offer("000000AB",hash))
        assertTrue(cancel.delete())
        request("A".repeat(32))
        assertFalse(hold.offer("000000AB",hash))
        hold.end()
        assertFalse(cancel.exists())
    }
}
