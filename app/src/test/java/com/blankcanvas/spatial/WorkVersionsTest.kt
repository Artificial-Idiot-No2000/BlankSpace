package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.paint.WorkCard
import com.blankcanvas.spatial.core.paint.WorkVersions
import org.junit.Assert.*
import org.junit.Test

class WorkVersionsTest {
    private fun card(id: String, title: String, whenSaved: Long) =
        WorkCard(id, title, whenSaved, 0f, "studio", "white", 0, false, 6)

    @Test fun samePrefixAndSameMinuteRetainBothTitlesAndTargets() {
        val first = card("work__a", "画作 03:45:17", 17_000L)
        val last = card("work__b", "画作 03:45:18", 18_000L)
        val versions = WorkVersions.of(first, listOf(first, last, card("another", "画作 03:45:18", 19_000L)))
        assertEquals(listOf(last, first), versions)
        assertEquals("画作 03:45:18", versions[0].title)
        assertEquals("work__a", versions[1].id)
        assertEquals(2, WorkVersions.number(versions.size, 0))
        assertEquals(1, WorkVersions.number(versions.size, 1))
    }

    @Test fun equalNamesAndTimesAreStableWhenCardsAreReordered() {
        val entries = listOf("a","b","c").map { card("day__$it", "海的颜色", 20_000L) }
        val sorted = WorkVersions.of(entries[0], entries)
        assertEquals(sorted, WorkVersions.of(entries[2], entries.reversed()))
        assertEquals(3, sorted.map { it.id }.distinct().size)
        assertEquals(listOf(3,2,1), sorted.indices.map { WorkVersions.number(sorted.size, it) })
    }

    @Test fun draftsAndOtherFamiliesDoNotAppearAsOlderManualVersions() {
        val draft = card("auto_day__a", "自动保存", 50L)
        val version = card("day__c", "版本", 35L)
        val items = listOf(draft, version, card("daylight__b", "版本", 55L))
        assertTrue(WorkVersions.of(draft, items).isEmpty())
        assertEquals(listOf(version), WorkVersions.of(version, items))
        assertSame(draft, items.first())
    }
}
