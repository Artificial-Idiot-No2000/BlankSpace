package com.blankcanvas.spatial.ui.stage

import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.scan.CaptureStats
import com.blankcanvas.spatial.core.scan.DepthBursts
import com.blankcanvas.spatial.core.scan.DepthFrame
import com.blankcanvas.spatial.core.scan.DepthPose
import kotlin.math.cos
import kotlin.math.sin
import com.blankcanvas.spatial.core.scan.DepthHint
import com.blankcanvas.spatial.core.scan.DetailMode
import org.junit.Assert.*
import org.junit.Test

class ScanGuidanceTest {
    @Test fun aFullItemBurstOfHeadTurnsNeedsARetakeRatherThanMoreMotion() {
        val burst = DepthBursts(mode = DetailMode.ITEM)
        val eye = Vec3f(0f, 1f, 0f)
        // Distinct headings, one optical centre. All 60 images pass the
        // basic depth checks but cannot create a translated pair.
        repeat(60) { i ->
            val yaw = (i % 10) * .08f - .36f
            val pitch = (i / 10) * .08f + .32f
            val ray = Vec3f(sin(yaw) * cos(pitch), -sin(pitch), -cos(yaw) * cos(pitch))
            val up = ray.cross(Vec3f.UP).cross(ray).normalized()
            val pose = DepthPose(1000L + 200L * i, eye, ray, up)
            val depth = FloatArray(DepthFrame.COUNT) { .6f }
            depth[0] += i * .001f
            assertTrue(burst.push(DepthFrame(pose, depth), pose.copy(ms = pose.ms + 10), 10))
        }
        assertTrue(burst.ready)
        assertEquals(0, burst.translated)
        val hint = DepthHint(true, burst.count, mode = DetailMode.ITEM, translated = burst.translated,
            stats = CaptureStats(checkedTables = 4, seenTables = 0))
        assertFalse(hint.ready)
        assertTrue(hint.needsRetake)
        assertTrue(hint.capturePrompt().contains("重新取景"))
        assertFalse(hint.capturePrompt().contains("试算"))
        assertFalse(hint.cameraNote().contains("开启"))
        assertFalse(hint.copy(count = 59).needsRetake)
        val enough = hint.copy(translated = 2)
        assertTrue(enough.ready)
        assertFalse(enough.needsRetake)
        assertTrue(enough.capturePrompt().contains("桌面"))
    }

    @Test fun fullRoomAndWallCapturesStopButAWalkCanKeepCollecting() {
        for (mode in listOf(DetailMode.ROOM, DetailMode.TARGET)) {
            val hint = DepthHint(true, DepthBursts.MAX_VIEWS, mode = mode)
            assertTrue(hint.needsRetake)
            assertTrue(hint.capturePrompt().contains("重新取景"))
            assertFalse(hint.copy(translated = 2).needsRetake)
            assertFalse(hint.copy(enabled = false).needsRetake)
        }
        val walk = DepthHint(true, DepthBursts.WALK_LIMIT, mode = DetailMode.WALK)
        assertTrue(walk.rollingWalk)
        assertFalse(walk.ready)
        assertFalse(walk.needsRetake)
        assertTrue(walk.copy(translated = 2).ready)
    }

    @Test fun systemDepthAndPcDoNotRequireTheOptionalCameraOrTrialBuild() {
        val feature = com.blankcanvas.spatial.core.scan.ScanCapabilities
        assertTrue(feature.depth(27, true, false, false))
        assertFalse(feature.depth(26, true, false, false))
        assertFalse(feature.depth(34, false, false, false))
        assertFalse(feature.depth(34, true, true, false))
        assertFalse(feature.depth(34, true, false, true))
        assertEquals(com.blankcanvas.spatial.BuildConfig.BUILD_TYPE == "contour", feature.stereo)
        val walk = DepthHint(true,7,translated=3,mode=DetailMode.WALK)
        val ready = checkNotNull(walk.walkPlan(true,true,null,stereoOption=false))
        assertTrue(ready.note.contains("系统深度"))
        assertFalse(ready.note.contains("双目"))
        assertTrue(walk.copy(mode=DetailMode.ITEM).cameraNote(null,false).contains("系统深度"))
        assertTrue(walk.cameraNote(null,true).contains("AI 双目"))
    }

    @Test fun earlyTableWarningIsAdviceOnlyAndClearsOnMeasuredSupport() {
        val h=DepthHint(true,5,translated=3,mode=DetailMode.ITEM,
            stats=CaptureStats(checkedTables=5,seenTables=1))
        assertTrue(h.ready)
        assertTrue(h.capturePrompt().contains("桌面"))
        assertTrue(h.copy(stats=h.stats.copy(seenTables=3)).capturePrompt().contains("预览"))
    }

    @Test fun codeAppearsOnlyWhenThePcFileIsReady() {
        assertNull(pcRebuildCode("头显 AI 双目 · 82%"))
        assertNull(pcRebuildCode("等待 8 位编号"))
        assertNull(pcRebuildCode("编号 012345678"))
        assertNull(pcRebuildCode("编号 0123456Z"))
        assertEquals("00A4B5CF", pcRebuildCode("电脑运行 pc_rebuild.cmd · 编号 00A4B5CF"))
    }

    @Test fun walkRequiresSidewaysMovementAndARoomBeforeOfferingReconstruction() {
        val walk = DepthHint(enabled = true, count = 4, mode = DetailMode.WALK)
        assertTrue(walk.captureTitle().contains("4 / 5"))
        val still = walk.copy(count = 5)
        assertFalse(still.ready)
        assertTrue(still.capturePrompt().contains("向一侧"))
        val moved = still.copy(translated = 2)
        assertTrue(moved.ready)
        assertTrue(moved.capturePrompt(hasRoom = false).contains("房间网格"))
        assertTrue(moved.capturePrompt().contains("本机重建"))
    }

    @Test fun capturedPairsAreNeverPresentedAsVerified() {
        val item = DepthHint(enabled = true, mode = DetailMode.ITEM, count = 3, translated = 2)
        assertTrue(item.captureTitle().contains("3 / 4"))
        assertTrue(item.cameraNote().contains("头显内存"))
        val stereo = item.copy(stereo = true)
        assertTrue(stereo.cameraNote().contains("还没有双目图"))
        val captured = stereo.copy(count = 4, stats = CaptureStats(stereoFrames = 7))
        assertTrue(captured.capturePrompt().contains("预览"))
        assertTrue(captured.cameraNote().contains("已采 7 对"))
        assertTrue(captured.cameraNote().contains("通过校验才"))
        assertFalse(captured.cameraNote().contains("已参与"))
        assertFalse(captured.copy(stereo = false).cameraNote().contains("已采"))
    }

    @Test fun permissionDenialIsVisibleWhileTheScanCoversTheNormalToast() {
        val walk = DepthHint(enabled = true, mode = DetailMode.WALK)
        val denial = "相机未授权 · 继续深度精扫"
        assertTrue(walk.cameraNote(denial).contains("相机未授权"))
        assertFalse(walk.copy(stereo = true).cameraNote(denial).contains("未授权"))
        assertEquals(walk.cameraNote(), walk.cameraNote("其他提示"))
    }

    @Test fun extensionNeedsANewViewButAnInterruptedScanMayStillBeUsable() {
        val target = DepthHint(enabled = true, mode = DetailMode.TARGET, count = 3, priorCount = 3, translated = 2)
        assertTrue(target.captureTitle().contains("3 / 4"))
        assertFalse(target.ready)
        val stopped = target.copy(unavailable = true)
        assertTrue(stopped.ready)
        assertTrue(stopped.capturePrompt().contains("已有的视角"))
        assertTrue(stopped.copy(translated = 0).capturePrompt().contains("重试"))
    }
}
