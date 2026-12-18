package com.blankcanvas.spatial.core.scan

import android.content.Context

internal object StereoBackend {
    const val available=false
    @Suppress("UNUSED_PARAMETER") fun open(context:Context):StereoEstimator?=null
}
