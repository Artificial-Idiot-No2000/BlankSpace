package com.blankcanvas.spatial.ui.stage

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.blankcanvas.spatial.core.scan.CuePhase
import com.blankcanvas.spatial.core.scan.ScanCue
import com.blankcanvas.spatial.ui.theme.Ice
import com.blankcanvas.spatial.ui.theme.Mist
import com.blankcanvas.spatial.ui.theme.Pearl

// Positive pitch and forward both point up on a canvas. Negate before
// converting to Float so an aligned target is exactly Offset.Zero.
internal fun ScanCue.aimOffset(): Offset =
    if (phase == CuePhase.AIM) Offset(yawDeg.toFloat(), (-pitchDeg).toFloat()) else Offset.Zero

internal fun ScanCue.stationOffset(): Offset =
    if (showStationMap) Offset(lateralCm.toFloat(), (-forwardCm).toFloat()) else Offset.Zero

/** Head-relative bearing only. The text carries the actual centimetres.
 * Keep the two symbols separate even for a very small adjustment. */
@Composable
internal fun StationMap(cue: ScanCue) {
    val offset = cue.stationOffset()
    if (offset == Offset.Zero) return
    Canvas(Modifier.size(40.dp)) {
        val s = size.minDimension / 40f
        val here = Offset(20f, 25f) * s
        val radius = 14f * s
        val ring = here + offset * (radius / offset.getDistance())
        val grid = Mist.copy(alpha = .36f)
        drawArc(grid, 180f, 180f, false, here - Offset(radius, radius),
            Size(radius * 2, radius * 2), style = Stroke(s))
        drawLine(grid, here - Offset(18f*s, 0f), here + Offset(18f*s, 0f), s)
        drawLine(grid, here - Offset(0f, 19f*s), here + Offset(0f, 8f*s), s)
        drawCircle(Pearl.copy(alpha = .14f), 6f*s, here)
        drawCircle(Pearl, 3.5f*s, here)
        drawCircle(Ice.copy(alpha = .22f), 5.5f*s, ring)
        drawCircle(Ice, 4.5f*s, ring, style = Stroke(2f*s))
    }
}
