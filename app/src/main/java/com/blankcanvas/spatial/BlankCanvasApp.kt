package com.blankcanvas.spatial

import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.blankcanvas.spatial.ui.ResultWindowContent
import com.blankcanvas.spatial.ui.ToolboxWindowContent
import com.blankcanvas.spatial.ui.stage.BlankCanvasStage
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.foundation.dsl.DefaultStage
import com.pico.spatial.ui.foundation.dsl.Form
import com.pico.spatial.ui.foundation.dsl.Placement
import com.pico.spatial.ui.foundation.dsl.SpatialAppScope
import com.pico.spatial.ui.foundation.dsl.WindowContainer
import com.pico.spatial.ui.foundation.dsl.WindowContainerSize
import com.pico.spatial.ui.foundation.dsl.WorldScale
import com.pico.spatial.ui.platform.resize.CaptionBarType
import com.pico.spatial.ui.platform.resize.ContainerResizeType

/**
 * The main stage owns the room, artwork, targets and head-anchored controls.
 * Tools and results are optional windows. Keeping the live status in the stage
 * removes the need for a third window while painting or playing.
 */
fun mainApp(scope: SpatialAppScope) =
    with(scope) {
        // 3D Full Space World Stage
        DefaultStage {
            PicoTheme {
                BlankCanvasStage()
            }
        }

        // Use the OS rounded backing surface as well as the Compose clip.
        WindowContainer(
            id = WINDOW_TOOLBOX_ID,
            form = Form.Planar,
            defaultSize = WindowContainerSize(width = 656.dp, height = 532.dp),
            resizeType = ContainerResizeType.ContentSize,
            enableMaterialBackground = true,
            worldScale = WorldScale.Dynamic,
        ) {
            PicoTheme {
                ToolboxWindowContent(
                    modifier = Modifier.windowConstraints(width = 656.dp, height = 532.dp),
                )
            }
        }

        // Window 2: Battle Result & Snapshot Gallery (Opened on demand)
        WindowContainer(
            id = WINDOW_RESULT_ID,
            form = Form.Planar,
            defaultSize = WindowContainerSize(width = 656.dp, height = 532.dp),
            resizeType = ContainerResizeType.ContentSize,
            enableMaterialBackground = true,
            worldScale = WorldScale.Dynamic,
        ) {
            PicoTheme {
                ResultWindowContent(
                    modifier = Modifier.windowConstraints(width = 656.dp, height = 532.dp),
                )
            }
        }
    }

const val WINDOW_TOOLBOX_ID = "blankcanvas_toolbox"
const val WINDOW_TOOLBOX_TAG = "toolbox_primary"

const val WINDOW_RESULT_ID = "blankcanvas_result"
const val WINDOW_RESULT_TAG = "result_primary"
