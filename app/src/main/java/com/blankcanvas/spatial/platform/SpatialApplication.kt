package com.blankcanvas.spatial.platform

import android.app.Application
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.blankcanvas.spatial.mainApp
import com.pico.spatial.ui.foundation.dsl.launch

/**
 * Spatial Application entry point for BlankCanvas on PICO OS 6 / PICO Space Pro.
 * The system creates this process before the activity. Start the spatial session first.
 * LaunchActivity and the mounted stage attach the studio context once the SDK is ready.
 */
class SpatialApplication : Application() {
    private var initialized = false

    override fun onCreate() {
        super.onCreate()
        if (isEmulatorBuild) {
            // Binding a process has its own deadline. On a memory-constrained emulator
            // libspatial_client alone can take 20s to page in. Let Android finish binding,
            // then register the scene on Main before the first Activity is created.
            Handler(Looper.getMainLooper()).postAtFrontOfQueue { startSpatialSession() }
        } else {
            startSpatialSession()
        }
    }

    internal fun startSpatialSession() {
        if (initialized) return
        initialized = true
        val start = SystemClock.elapsedRealtime()
        launch(::mainApp)
        Log.i("BlankCanvasPerf", "startup spatialMs=${SystemClock.elapsedRealtime() - start}")
    }

    companion object {
        internal val isEmulatorBuild by lazy {
            Build.FINGERPRINT.contains("emulator", ignoreCase = true) ||
                Build.PRODUCT.contains("emulator", ignoreCase = true) ||
                Build.MODEL.contains("emulator", ignoreCase = true)
        }
    }
}
