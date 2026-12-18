package com.blankcanvas.spatial.core.scan

/** System depth depends on the room permission and the physical device.
 * Only camera-based matching needs the optional contour source set. */
internal object ScanCapabilities {
    val stereo: Boolean get() = StereoBackend.available

    fun depth(api: Int, spatial: Boolean, simulated: Boolean, gazeDemo: Boolean) =
        api >= 27 && spatial && !simulated && !gazeDemo
}
