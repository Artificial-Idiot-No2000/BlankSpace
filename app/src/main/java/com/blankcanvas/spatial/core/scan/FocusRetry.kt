package com.blankcanvas.spatial.core.scan

/** Retry with the tabletop solver using the local depth burst while it is
 * still eligible for continuation. Do not revive stereo images or request
 * any additional capture permission. */
internal fun FocusSeed.itemHint(now: Long): DepthHint? {
    if (lifetime(now) == 0L) return null
    val n = frames.count { !it.referenceOnly && it.pose.valid() }
    val next = hint.copy(mode = DetailMode.ITEM, count = n, priorCount = 0,
        stereo = false, stereoEnabledAt = -1L, pending = false)
    return next.takeIf { it.ready }
}
