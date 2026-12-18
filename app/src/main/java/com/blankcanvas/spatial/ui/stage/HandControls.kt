package com.blankcanvas.spatial.ui.stage

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import com.blankcanvas.spatial.ui.theme.ColorSwatchChip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import com.blankcanvas.spatial.core.BlankCanvasCoordinator as Studio
import com.blankcanvas.spatial.core.HandSession
import com.blankcanvas.spatial.platform.LaunchActivity
import com.blankcanvas.spatial.ui.theme.Ice
import com.blankcanvas.spatial.ui.theme.Label
import com.blankcanvas.spatial.ui.theme.Mist
import com.blankcanvas.spatial.ui.theme.StudioKey
import com.blankcanvas.spatial.ui.theme.StudioGlass
import com.blankcanvas.spatial.ui.theme.registerSpatialUiSurface

/** All buttons use the system UI pointer, independent of app access to joint coordinates. */
@Composable
internal fun HandAccessKeys(explain: Boolean = false, settings: Boolean = true) {
    val session = Studio.handSession
    val access by session.access.collectAsState()
    val allowed by Studio.handsAllowed.collectAsState()
    val status by session.status.collectAsState()
    if (!allowed) {
        if (explain) {
            val note = when (access) {
                HandSession.Access.FIRST -> "捏合点按 · 徒手画画请开启手势"
                HandSession.Access.ASKING -> "请在系统窗口确认"
                HandSession.Access.DENIED -> "仍可点按菜单 · 画画需手部追踪"
                HandSession.Access.SETTINGS -> "请允许零色空间使用手部追踪"
            }
            Label(note, 14, Modifier.padding(start=6.dp), color=Mist)
        }
        StudioKey(access.label, active=true, enabled=access != HandSession.Access.ASKING) {
            LaunchActivity.enableHands()
        }
        if (settings && access == HandSession.Access.DENIED)
            StudioKey("应用权限") { LaunchActivity.handSettings() }
    } else if (status == HandSession.Status.RETRY) {
        if (explain) Label("请确认系统已开启手势", 14, color=Mist)
        StudioKey("重试手势", active=true) { session.retry() }
        if (settings) StudioKey("系统设置") { LaunchActivity.handSettings(system=true) }
    } else if (explain) {
        Label(if (status == HandSession.Status.READY) "手势已开启 · 伸食指，竖拇指" else status.label,
            15, Modifier.padding(horizontal=6.dp), color=Ice)
    }
}

@Composable
internal fun HandPaletteControls(done: () -> Unit) {
    fun position(right: Boolean) {
        Studio.notifyUiInteraction()
        Studio.spatialPalette3D.placeAtSide(Studio.latestEyeOrigin, Studio.latestEyeForward, right)
        done()
    }
    fun shift(radians: Float = 0f, metres: Float = 0f) {
        Studio.notifyUiInteraction()
        Studio.spatialPalette3D.adjustBy(Studio.latestEyeOrigin, radians, metres)
    }
    var placing by remember { mutableStateOf(false) }
    val inks by Studio.spatialPalette3D.available.collectAsState()
    val selected by Studio.selectedColor.collectAsState()
    Row(Modifier.registerSpatialUiSurface("hand_palette")
        .background(StudioGlass, RoundedCornerShape(21.dp)).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        if (placing) {
            StudioKey("放左侧") { position(false) }
            StudioKey("放右侧") { position(true) }
            StudioKey("左转") { shift(radians = -.105f) }
            StudioKey("右转") { shift(radians = .105f) }
            StudioKey("移近") { shift(metres = -.06f) }
            StudioKey("移远") { shift(metres = .06f) }
            StudioKey("归位") { Studio.showPaletteCentered() }
        } else {
            inks.forEach { swatch ->
                ColorSwatchChip(Color(swatch.argb), !selected.isEraser && selected.argb == swatch.argb,
                    chipSize = 35.dp) {
                    Studio.notifyUiInteraction()
                    Studio.selectColor(swatch)
                    done()
                }
            }
            StudioKey(if (selected.isEraser) "画笔" else "橡皮", active=selected.isEraser) {
                Studio.toggleEraser()
                done()
            }
        }
        StudioKey(if (placing) "选色" else "摆放") { placing = !placing }
        StudioKey("返回", active=true, action = done)
    }
}
