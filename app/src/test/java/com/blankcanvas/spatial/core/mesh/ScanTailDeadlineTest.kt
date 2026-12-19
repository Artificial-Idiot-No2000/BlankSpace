package com.blankcanvas.spatial.core.mesh

import org.junit.Assert.*
import org.junit.Test

/** Synthetic SDK callback order and elapsed clock. Real ScanTail + ScanSessionGate. */
class ScanTailDeadlineTest {
    private val tail = ScanTail<Int,Any,String>()
    private fun observe() = Any().also { tail.observe(1,it) }
    private fun prime() { tail.complete(1,observe(),"original",0L) }

    @Test fun throttledFinalUpdateBecomesReadyAtTheOriginalDeadline() {
        prime()
        val latest = observe()
        assertNull(tail.preview(200L)) // worker has not ruled out a person yet
        val ticket = requireNotNull(tail.defer(1,latest))
        assertEquals(listOf("original"),tail.preview(949L))
        val work = requireNotNull(tail.due(1,ticket))
        assertSame(latest,work)
        assertNull(tail.preview(950L))
        tail.complete(1,work,"new",955L)
        assertEquals(listOf("new"),tail.preview(60000L))
        assertNull(tail.due(1,ticket))
        assertNull(tail.take()[1]?.pending)
    }

    @Test fun onlyOneTicketForABurstAndAlwaysConvertTheLatestCheckedRaw() {
        prime()
        val ticket = requireNotNull(tail.defer(1,observe()))
        var last = Any()
        repeat(100) {
            last = observe()
            assertNull(tail.defer(1,last))
        }
        assertSame(last,tail.due(1,ticket))
        tail.complete(1,last,"last",950L)
        assertEquals(listOf("last"),tail.preview(5000L))
    }

    @Test fun aCallbackBehindTheTimerOwnsItsOwnWorkAndCanVetoForHuman() {
        prime()
        val ticket = requireNotNull(tail.defer(1,observe()))
        val uninspected = observe()
        assertNull(tail.due(1,ticket))
        assertNull(tail.preview(951L))
        // HUMAN bypasses defer, the source veto is set before a conversion.
        assertSame(uninspected,tail.take()[1]?.pending)
    }

    @Test fun noReadyForUnsettledRapidUpdatesAndNeverLoseTheFinalRaw() {
        var old = observe()
        repeat(100) {
            val fresh = observe()
            tail.complete(1,old,"older",it*100L)
            assertNull(tail.preview(it*100L))
            old = fresh
        }
        val ticket = requireNotNull(tail.defer(1,old))
        val final = tail.take()
        assertNull(tail.due(1,ticket))
        assertSame(old,final[1]?.pending)
        assertNull(final[1]?.ready)
    }

    @Test fun supersededOrFailedWorkCannotRenewReadyAge() {
        prime()
        val old = observe()
        val next = observe()
        tail.complete(1,old,"stale",1100L)
        val ticket = requireNotNull(tail.defer(1,next))
        assertEquals(listOf("original"),tail.preview(1250L))
        assertNull(tail.preview(1251L))
        assertSame(next,tail.due(1,ticket))
        // Failed non-human conversions never call complete.
        assertNull(tail.preview(1252L))
        val slot = tail.take()[1]!!
        assertSame(next,slot.pending)
        assertEquals("original",slot.ready)
    }

    @Test fun removalReuseAndLateSessionCannotClaimANewAnchor() {
        val gate = ScanSessionGate()
        val token = gate.begin()
        prime()
        val ticket = requireNotNull(tail.defer(1,observe()))
        tail.forget(1)
        val replacement = observe()
        val replacementTicket = requireNotNull(tail.defer(1,replacement))
        assertNull(tail.due(1,ticket))
        gate.invalidate()
        val frozen = tail.take()
        gate.begin()
        val newest = observe()
        val active = requireNotNull(tail.defer(1,newest))
        assertFalse(gate.publish(token) { fail("old timer ran") })
        assertNull(tail.due(1,replacementTicket))
        assertSame(newest,tail.due(1,active))
        assertSame(replacement,frozen[1]?.pending)
    }

    @Test fun aNewerCallbackDuringConversionIsNotAcknowledgedByTheTimer() {
        prime()
        val old = observe()
        val ticket = requireNotNull(tail.defer(1,old))
        val work = requireNotNull(tail.due(1,ticket))
        val current = observe()
        tail.complete(1,work,"intermediate",950L)
        assertNull(tail.preview(951L))
        val nextTicket = requireNotNull(tail.defer(1,current))
        assertNull(tail.preview(1600L))
        assertSame(current,tail.due(1,nextTicket))
        tail.complete(1,current,"newest",1900L)
        assertEquals(listOf("newest"),tail.preview(60000L))
    }
}
