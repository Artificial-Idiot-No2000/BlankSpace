package com.blankcanvas.spatial.platform

import android.app.Application
import com.blankcanvas.spatial.core.BlankCanvasCoordinator
import com.blankcanvas.spatial.mainApp
import com.pico.spatial.ui.foundation.dsl.launch

/**
 * Spatial Application entry point for BlankCanvas on PICO OS 6 / PICO Space Pro.
 * Attaches the application context to [BlankCanvasCoordinator] and launches the
 * multi-window SpatialAppScope graph (`DefaultStage` + 3 `WindowContainer`s).
 */
class SpatialApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        BlankCanvasCoordinator.attachContext(this)
        launch(::mainApp)
    }
}
