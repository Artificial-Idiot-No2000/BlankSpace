package com.blankcanvas.spatial.platform

import android.content.pm.PackageManager
import android.os.Bundle
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.blankcanvas.spatial.core.BlankCanvasCoordinator
import com.blankcanvas.spatial.core.HandSession
import com.blankcanvas.spatial.core.RoomAccess
import com.blankcanvas.spatial.core.mesh.MeshSourceMode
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
        // Guard a synchronous activity launch on platform variants that bypass the main queue.
        (application as SpatialApplication).startSpatialSession()
        super.onCreate(savedInstanceState)
        current = java.lang.ref.WeakReference(this)
        BlankCanvasCoordinator.attachContext(this)
        requestingHands = savedInstanceState?.getBoolean("hands_pending") == true
        requestingSpatial = savedInstanceState?.getBoolean("spatial_pending") == true
        scanAfterGrant = savedInstanceState?.getBoolean("start_room") == true
        showSystemPanel()
        // Do not put a system dialog on top of the welcome card. Virtual rooms,
        // the tutorial and the portfolio work without access to spatial data.
        BlankCanvasCoordinator.roomAccess.refresh(roomAllowed())
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("hands_pending", requestingHands)
        outState.putBoolean("spatial_pending", requestingSpatial)
        outState.putBoolean("start_room", scanAfterGrant)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        current = java.lang.ref.WeakReference(this)
        refreshHands()
        refreshSpatialPermission()
        if (!requestingSpatial && queuedHands) requestHands()
    }

    override fun onDestroy() {
        if (current.get() === this) {
            current.clear()
            BlankCanvasCoordinator.permissionPanelOpen.value = false
        }
        super.onDestroy()
    }

    private fun refreshHands() {
        val allowed = ContextCompat.checkSelfPermission(
            this, HANDS
        ) == PackageManager.PERMISSION_GRANTED
        BlankCanvasCoordinator.handsAllowed.value = allowed
        BlankCanvasCoordinator.handSession.refreshPermission(allowed)
    }

    private fun refreshSpatialPermission() {
        val granted = roomAllowed()
        val newlyGranted = granted && !BlankCanvasCoordinator.hasSpatialDataPermission
        BlankCanvasCoordinator.roomAccess.refresh(granted)
        val source = BlankCanvasCoordinator.meshSourceMode.value
        if (newlyGranted && !requestingSpatial && !BlankCanvasCoordinator.tour.overlay &&
            !BlankCanvasCoordinator.isSpaceLocked.value &&
            (source == MeshSourceMode.AUTO || source == MeshSourceMode.REAL_DEVICE)) {
            BlankCanvasCoordinator.startMeshSource()
        }
    }

    private fun openSettings(system: Boolean) {
        if (isFinishing || isDestroyed) return
        val app = android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            android.net.Uri.fromParts("package", packageName, null))
        val general = android.content.Intent(android.provider.Settings.ACTION_SETTINGS)
        if (runCatching { startActivity(if (system) general else app) }.isSuccess) return
        if (!system && runCatching { startActivity(general) }.isSuccess) return
        BlankCanvasCoordinator.showWelcomeToast("请在系统设置中允许零色空间使用手部追踪或空间数据")
    }

    // The user can choose a controller without ever granting hand tracking.
    private fun requestHands() {
        if (isFinishing || isDestroyed || BlankCanvasCoordinator.simulatedHardware) return
        if (requestingSpatial || stereoTicket != null) {
            queuedHands = true
            return
        }
        queuedHands = false
        refreshHands()
        if (BlankCanvasCoordinator.handsAllowed.value) {
            BlankCanvasCoordinator.handSession.retry()
            return
        }
        if (requestingHands) return
        val session = BlankCanvasCoordinator.handSession
        if (session.access.value == HandSession.Access.SETTINGS) return openSettings(system = false)
        requestingHands = true
        showSystemPanel()
        session.requestingPermission()
        runCatching { ActivityCompat.requestPermissions(this, arrayOf(HANDS), REQUEST_HANDS) }
            .onFailure {
                requestingHands = false
                showSystemPanel()
                session.permissionResult(granted = false, canAskAgain = false)
                BlankCanvasCoordinator.handAccessNotice()
            }
    }

    override fun onStop() {
        BlankCanvasCoordinator.backgrounded()
        super.onStop()
    }

    private var scanAfterGrant = false

    private fun roomAllowed() = ContextCompat.checkSelfPermission(
        this, PERMISSION_SPATIAL_DATA
    ) == PackageManager.PERMISSION_GRANTED

    private fun showSystemPanel() {
        BlankCanvasCoordinator.permissionPanelOpen.value = requestingSpatial || requestingHands
    }

    private fun requestSpatial(fromWelcome: Boolean) {
        if (isFinishing || isDestroyed || requestingSpatial || requestingHands || stereoTicket != null) return
        val access = BlankCanvasCoordinator.roomAccess
        access.refresh(roomAllowed())
        if (access.granted) {
            if (fromWelcome) BlankCanvasCoordinator.enterAuthorizedScan()
            return
        }
        if (access.state.value == RoomAccess.State.SETTINGS) return openSettings(system = false)
        scanAfterGrant = fromWelcome
        requestingSpatial = true
        showSystemPanel()
        runCatching {
            ActivityCompat.requestPermissions(this, arrayOf(PERMISSION_SPATIAL_DATA), REQUEST_CODE_SPATIAL_DATA)
        }.onFailure {
            askingFinished(false, false)
        }
    }

    private fun askingFinished(granted: Boolean, retry: Boolean) {
        val start = scanAfterGrant
        requestingSpatial = false
        scanAfterGrant = false
        BlankCanvasCoordinator.roomAccess.result(granted, retry)
        showSystemPanel()
        if (granted && start) BlankCanvasCoordinator.enterAuthorizedScan()
        else if (granted) BlankCanvasCoordinator.showWelcomeToast("已允许空间数据 · 可选择真机扫描")
        else if (!start) BlankCanvasCoordinator.showWelcomeToast("未开启扫描 · 已保留当前空间")
        if (queuedHands) requestHands()
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if(requestCode==REQUEST_STEREO) {
            val ticket=stereoTicket
            stereoTicket=null
            if(ticket!=null) BlankCanvasCoordinator.stereoPermission(ticket,
                grantResults.firstOrNull()==PackageManager.PERMISSION_GRANTED)
            if (queuedHands) requestHands()
            return
        }
        if (requestCode == REQUEST_HANDS) {
            requestingHands = false
            showSystemPanel()
            refreshHands()
            BlankCanvasCoordinator.handSession.permissionResult(BlankCanvasCoordinator.handsAllowed.value,
                grantResults.isEmpty() || ActivityCompat.shouldShowRequestPermissionRationale(this, HANDS))
            BlankCanvasCoordinator.handAccessNotice()
            return
        }
        if (requestCode == REQUEST_CODE_SPATIAL_DATA) {
            askingFinished(roomAllowed(), grantResults.isEmpty() ||
                ActivityCompat.shouldShowRequestPermissionRationale(this, PERMISSION_SPATIAL_DATA))
        }
    }

    private var requestingHands = false
    private var requestingSpatial = false
    private var queuedHands = false
    private var stereoTicket:Long?=null

    private fun askForStereo(ticket:Long) {
        if(isFinishing || isDestroyed || !BlankCanvasCoordinator.hasStereoOption ||
            BlankCanvasCoordinator.simulatedHardware || stereoTicket!=null) return
        if (requestingHands || requestingSpatial) {
            BlankCanvasCoordinator.stereoPermission(ticket, false)
            return
        }
        if(ContextCompat.checkSelfPermission(this,android.Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED) {
            BlankCanvasCoordinator.stereoPermission(ticket,true)
        } else {
            stereoTicket=ticket
            ActivityCompat.requestPermissions(this,arrayOf(android.Manifest.permission.CAMERA),REQUEST_STEREO)
        }
    }

    companion object {
        private const val HANDS = "com.picovr.permission.HAND_TRACKING"
        private const val REQUEST_HANDS = 2027
        private const val REQUEST_STEREO=2028
        internal fun enableStereo(ticket:Long) {
            val activity=current.get() ?: return
            activity.runOnUiThread { activity.askForStereo(ticket) }
        }
        private var current = java.lang.ref.WeakReference<LaunchActivity>(null)

        internal fun exitStudio() {
            val activity = current.get() ?: return
            activity.runOnUiThread {
                if (!activity.isFinishing && !activity.isDestroyed) activity.finishAndRemoveTask()
            }
        }

        internal fun enableRoom(fromWelcome: Boolean = false) {
            val activity = current.get() ?: return
            activity.runOnUiThread { activity.requestSpatial(fromWelcome) }
        }

        internal fun enableHands() {
            val activity = current.get() ?: return
            activity.runOnUiThread { activity.requestHands() }
        }

        internal fun handSettings(system: Boolean = false) {
            val activity = current.get() ?: return
            activity.runOnUiThread { activity.openSettings(system) }
        }

        const val PERMISSION_SPATIAL_DATA = "com.picovr.permission.SPATIAL_DATA"
        private const val REQUEST_CODE_SPATIAL_DATA = 2026
    }
}
