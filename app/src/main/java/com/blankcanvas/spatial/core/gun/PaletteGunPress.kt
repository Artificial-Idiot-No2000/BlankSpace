package com.blankcanvas.spatial.core.gun

/** A palette press belongs to one physical hand until that hand lifts. */
internal class PaletteGunPress {
    private var ownerLeft: Boolean? = null
    private var ignoredLeft: Boolean? = null
    var pose: HandBarrel? = null
        private set

    fun clear() {
        ownerLeft = null
        ignoredLeft = null
        pose = null
    }

    fun selectLeft(left: HandBarrel?, right: HandBarrel?, preferredLeft: Boolean): Boolean {
        // A second press that overlapped the winner must never be replayed on a
        // hand swap. Missing joints do not count as a trigger-up observation.
        if (ignoredLeft == true && left?.firing == false ||
            ignoredLeft == false && right?.firing == false) ignoredLeft = null
        if (left?.firing == true && right?.firing == true && ignoredLeft == null)
            ignoredLeft = !(ownerLeft ?: preferredLeft)

        val useLeft = when {
            left == null -> false
            right == null -> true
            left.firing && ignoredLeft != true -> true
            right.firing && ignoredLeft != false -> false
            else -> preferredLeft
        }
        val selected = if (useLeft) left else right
        // Keep the remaining gun tracked while it waits for release.
        pose = if (ignoredLeft == useLeft && selected?.firing == true)
            selected.copy(firing = false) else selected
        ownerLeft = if (pose?.firing == true) useLeft else null
        return useLeft
    }
}
