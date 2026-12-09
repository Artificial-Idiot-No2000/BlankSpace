package com.blankcanvas.spatial.platform

import android.content.pm.PackageManager
import android.os.Bundle
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.blankcanvas.spatial.core.BlankCanvasCoordinator
import com.pico.spatial.ui.platform.stub.SpatialLaunchActivity

/**
 * Default spatial launch Activity extending [SpatialLaunchActivity].
 *
 * Dynamically checks and requests `com.picovr.permission.SPATIAL_DATA` on physical PICO Space Pro
 * headsets so [com.blankcanvas.spatial.core.mesh.RealMeshSource] can activate `MeshTrackingManager`
 * seamlessly without blocking the PICO Emulator workflow.
 */
class LaunchActivity : SpatialLaunchActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        BlankCanvasCoordinator.attachContext(this)
        checkOrRequestSpatialDataPermission()
    }

    private fun checkOrRequestSpatialDataPermission() {
        val granted = ContextCompat.checkSelfPermission(
            this,
            PERMISSION_SPATIAL_DATA,
        ) == PackageManager.PERMISSION_GRANTED

        BlankCanvasCoordinator.hasSpatialDataPermission = granted

        if (!granted && !BlankCanvasCoordinator.isSpatialEmulator) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(PERMISSION_SPATIAL_DATA),
                REQUEST_CODE_SPATIAL_DATA,
            )
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_CODE_SPATIAL_DATA) {
            val granted = grantResults.isNotEmpty() &&
                grantResults[0] == PackageManager.PERMISSION_GRANTED
            BlankCanvasCoordinator.hasSpatialDataPermission = granted
            if (granted) {
                BlankCanvasCoordinator.startMeshSource()
            }
        }
    }

    companion object {
        const val PERMISSION_SPATIAL_DATA = "com.picovr.permission.SPATIAL_DATA"
        private const val REQUEST_CODE_SPATIAL_DATA = 2026
    }
}
