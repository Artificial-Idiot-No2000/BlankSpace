package com.blankcanvas.spatial.ui.stage

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.blankcanvas.spatial.core.BlankCanvasCoordinator
import com.blankcanvas.spatial.core.QuickAction
import com.blankcanvas.spatial.ui.theme.*
import kotlin.math.*

@Composable
internal fun ShortcutWheel() {
    val choice by BlankCanvasCoordinator.wheelChoice.collectAsState()
    Box(Modifier.size(334.dp).background(StudioGlass, CircleShape),contentAlignment=Alignment.Center) {
        Column(horizontalAlignment=Alignment.CenterHorizontally) {
            Label(choice?.title ?: "快捷工具", 20, color = Ice, bold = true)
            Label(if (choice==null) "拨动摇杆" else "松开选用", 14, color = Mist)
        }
        QuickAction.entries.forEach { action ->
            val angle = action.ordinal*PI/4
            Box(Modifier.offset((sin(angle)*116).dp,(-cos(angle)*116).dp).size(66.dp)
                .background(if (choice==action) Ice else Pearl.copy(.12f),CircleShape),contentAlignment=Alignment.Center) {
                Label(action.title, 16, color = if (choice==action) Ink else Pearl, bold = true)
            }
        }
    }
}
