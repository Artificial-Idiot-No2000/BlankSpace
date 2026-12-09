package com.blankcanvas.spatial

import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.blankcanvas.spatial.ui.HudWindowContent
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
import com.pico.spatial.ui.platform.resize.ContainerResizeType

/**
 * Multi-window spatial container declaration for BlankCanvas:
 *
 * - **DefaultStage (`BlankCanvasStage`)**: Full Space MR 3D white-outline room canvas,
 *   dynamic vertex-painted meshes, splash particle FX, AI Paint Spirits, and 3D spatial audio.
 * - **WindowContainer 1 (`WINDOW_TOOLBOX_ID`)**: Floating Cloud Crystal Studio Toolbox
 *   (mode switch, 10-color palette, brush size/type, semantic one-click fill, bleach reset,
 *   mesh source switcher, and emulator quick-spray controls).
 * - **WindowContainer 2 (`WINDOW_HUD_ID`)**: Floating Battle & Semantic Area Dashboard
 *   (90s countdown, live tug-of-war territory bar, AI spirit hit/stun tracker, and exact m²
 *   semantic breakdown for Walls / Floor / Desk / Furniture).
 * - **WindowContainer 3 (`WINDOW_RESULT_ID`)**: On-demand Match Settlement & Snapshot Gallery
 *   (S/A/B/C rank summary, rematch trigger, and JSON artwork snapshot save/load/delete).
 */
fun mainApp(scope: SpatialAppScope) =
    with(scope) {
        // 3D Full Space World Stage
        DefaultStage {
            PicoTheme {
                BlankCanvasStage()
            }
        }

        // Window 1: Studio Toolbox (Left-Front, Cloud Crystal glass)
        WindowContainer(
            id = WINDOW_TOOLBOX_ID,
            form = Form.Planar,
            defaultSize = WindowContainerSize(width = 470.dp, height = 740.dp),
            resizeType = ContainerResizeType.ContentSize,
            enableMaterialBackground = true,
            worldScale = WorldScale.Dynamic,
        ) {
            PicoTheme {
                ToolboxWindowContent(
                    modifier = Modifier.windowConstraints(width = 470.dp, height = 740.dp),
                )
            }
        }

        // Window 2: Live Battle & Semantic HUD Dashboard (Upper-Right, Cloud Crystal glass)
        WindowContainer(
            id = WINDOW_HUD_ID,
            form = Form.Planar,
            defaultSize = WindowContainerSize(width = 440.dp, height = 560.dp),
            resizeType = ContainerResizeType.ContentSize,
            enableMaterialBackground = true,
            worldScale = WorldScale.Dynamic,
            placement = {
                containers.firstOrNull { it.id == WINDOW_TOOLBOX_ID }
                    ?.let { Placement.right(it, 56.dp) }
                    ?: Placement.none()
            },
        ) {
            PicoTheme {
                HudWindowContent(
                    modifier = Modifier.windowConstraints(width = 440.dp, height = 560.dp),
                )
            }
        }

        // Window 3: Battle Result & Snapshot Gallery (Opened on demand, Cloud Crystal glass)
        WindowContainer(
            id = WINDOW_RESULT_ID,
            form = Form.Planar,
            defaultSize = WindowContainerSize(width = 620.dp, height = 660.dp),
            resizeType = ContainerResizeType.ContentSize,
            enableMaterialBackground = true,
            worldScale = WorldScale.Dynamic,
        ) {
            PicoTheme {
                ResultWindowContent(
                    modifier = Modifier.windowConstraints(width = 620.dp, height = 660.dp),
                )
            }
        }
    }

const val WINDOW_TOOLBOX_ID = "blankcanvas_toolbox"
const val WINDOW_TOOLBOX_TAG = "toolbox_primary"

const val WINDOW_HUD_ID = "blankcanvas_hud"
const val WINDOW_HUD_TAG = "hud_primary"

const val WINDOW_RESULT_ID = "blankcanvas_result"
const val WINDOW_RESULT_TAG = "result_primary"
