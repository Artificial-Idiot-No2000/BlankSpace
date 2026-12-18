package com.blankcanvas.spatial.core.paint

internal object WorkVersions {
    /** Use the saved revision, never a prefix of its display title, to choose a file. */
    fun of(item: WorkCard, works: List<WorkCard>): List<WorkCard> =
        works.filter { it.family == item.family && !it.draft }
            .sortedWith(compareByDescending<WorkCard> { it.timestampMs }.thenByDescending { it.id })

    fun number(size: Int, index: Int) = size - index
}
