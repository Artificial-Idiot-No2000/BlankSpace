package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.scan.ScanReport
import com.blankcanvas.spatial.core.scan.WalkReview
import com.blankcanvas.spatial.core.scan.WalkReview.Reason
import org.junit.Assert.*
import org.junit.Test

class WalkReviewTest {
    @Test fun everyStageProvidesASpecificRecoveryPath() {
        val s = WalkReview()
        assertEquals(Reason.LOOK_DOWN, s.noMatch())
        s.down = 4
        assertEquals(Reason.PLANE, s.noMatch())
        s.planes = 4
        assertEquals(Reason.TRACK, s.noMatch())
        s.tracks = 1
        assertEquals(Reason.BASELINE, s.noMatch())
        s.attempts = 1
        assertEquals(Reason.SHAPE, s.noMatch())
        s.found = 1
        s.overLimit = 1
        assertEquals(Reason.LIMIT, s.noMatch())
        s.found = 2
        s.blocked = 1
        assertEquals(Reason.COVERED, s.noMatch())
        val reasons = Reason.entries
        assertEquals(reasons.size, reasons.distinctBy { it.code }.size)
        assertTrue(reasons.all { it.hint.isNotBlank() && it.hint.length <= 29 })
    }

    @Test fun publishOnlyEnrichesTheCorrectCommittedRow() {
        val s = WalkReview().apply {
            down = 6
            planes = 4
            reason = Reason.TRACK
        }
        val frozen = s.snapshot()
        s.ready = 2
        s.reason = Reason.READY
        val row = "v=3 mode=4 views=9"
        val other = "$row fitSamples=6"
        val initial = ScanReport.publish("", row, false, frozen)
        assertEquals("$row applied=0\n", initial)
        val waiting = ScanReport.publish(initial, other, false)
        val result = ScanReport.publish(waiting, row, true, frozen)
        assertEquals("$row ${frozen.counts} applied=1\n$other applied=0\n", result)
        assertTrue(result.contains("wo=${Reason.TRACK.code} down=6 planesOk=4"))
        assertTrue(result.contains("proposals=0"))
        assertEquals(result, ScanReport.publish(result, row, true, s.snapshot()))
        assertEquals(result, ScanReport.publish(result, "v=3 views=99", true, frozen))
        assertTrue(ScanReport.append(result, "v=3 mode=1").startsWith(result))
        assertTrue(frozen.counts.split(" ").all { it.matches(Regex("[a-zA-Z0-9]+=[0-9]+")) })
    }

    @Test fun maximumSizeOldReportStillMarksTheScanApplied() {
        val short = "v=3 mode=4"
        val row = short + " x=0".repeat(250)
        val pending = ScanReport.publish("", row, false)
        val committed = ScanReport.publish(pending, row, true, WalkReview().snapshot())
        assertEquals("$row applied=1\n", committed)
        assertTrue(ScanReport.append(committed, short).startsWith(committed))
    }
}
