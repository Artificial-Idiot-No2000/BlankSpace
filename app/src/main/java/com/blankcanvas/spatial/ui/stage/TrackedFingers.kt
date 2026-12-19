package com.blankcanvas.spatial.ui.stage

import com.blankcanvas.spatial.core.gun.Digit
import com.blankcanvas.spatial.core.gun.GunHand
import com.blankcanvas.spatial.core.gun.HandBarrel
import com.blankcanvas.spatial.core.gun.HandPainter
import com.blankcanvas.spatial.core.gun.NibProbe
import com.blankcanvas.spatial.core.gun.PaletteGunPress
import com.blankcanvas.spatial.core.gun.WristShortcuts
import com.blankcanvas.spatial.core.gun.HandTool
import com.blankcanvas.spatial.core.gun.AssistPinch
import com.blankcanvas.spatial.core.gun.GunHoldSource
import com.blankcanvas.spatial.core.BlankCanvasCoordinator as Studio
import com.blankcanvas.spatial.core.HandFrames
import com.blankcanvas.spatial.core.battle.AppMode
import com.blankcanvas.spatial.core.paint.BoardTask
import com.blankcanvas.spatial.core.paint.CanvasTool
import com.blankcanvas.spatial.core.paint.InkFinish
import com.blankcanvas.spatial.core.paint.PaintSpace
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.pico.spatial.tracking.hand.HandJoint.Index
import com.pico.spatial.tracking.hand.HandPose
import com.pico.spatial.tracking.hand.HandTrackingData

// SDK 6.3.4 implements HandPose[index] with first(), which throws on a partial hand.
// Prefer its ordered list, checking the actual identifier even for discarded joints.
private fun HandPose.point(index: Index): Vec3f? {
    val joints = handJoints
    val joint = joints.getOrNull(index.ordinal)?.takeIf { it.index == index }
        ?: joints.firstOrNull { it.index == index } ?: return null
    val p = joint.position
    if (!(p.x.isFinite() && p.y.isFinite() && p.z.isFinite()) ||
        p.x*p.x+p.y*p.y+p.z*p.z < .000001f) return null
    return Vec3f(p.x,p.y,p.z)
}

/** Missing joints are loss of tracking. Do not substitute gaze, wrist or a zero position. */
internal fun HandPose?.gunHand(): GunHand? {
    val hand = this ?: return null
    fun digit(a: Index,b: Index,c: Index): Digit? =
        hand.point(a)?.let { Digit(it,hand.point(b) ?: return null,hand.point(c) ?: return null) }
    return GunHand(
        digit(Index.INDEX_PROXIMAL, Index.INDEX_INTERMEDIATE, Index.INDEX_TIP) ?: return null,
        digit(Index.MIDDLE_PROXIMAL, Index.MIDDLE_INTERMEDIATE, Index.MIDDLE_TIP) ?: return null,
        digit(Index.RING_PROXIMAL, Index.RING_INTERMEDIATE, Index.RING_TIP) ?: return null,
        digit(Index.LITTLE_PROXIMAL, Index.LITTLE_INTERMEDIATE, Index.LITTLE_TIP) ?: return null,
        hand.point(Index.THUMB_TIP) ?: return null, hand.point(Index.THUMB_DISTAL) ?: return null,
    )
}

internal fun HandPose?.wristPosition(): Vec3f? = this?.point(Index.WRIST)

/** Scene-thread owner for both hands. Only a free off hand can supply a transform pinch. */
internal class TrackedFingers {
    private val left = HandPainter()
    private val right = HandPainter()
    private val trayPress = PaletteGunPress()
    private var preparingUntil = 0L
    private var surfaceFinger = false
    private val leftAssist = AssistPinch()
    private val rightAssist = AssistPinch()
    private val shortcuts = WristShortcuts()
    private val touchL = com.blankcanvas.spatial.core.palette.TrayContact()
    private val touchR = com.blankcanvas.spatial.core.palette.TrayContact()
    private val measure = NibProbe(Studio::handSurface)
    private var leftHand: GunHand? = null
    private var rightHand: GunHand? = null
    private var leftWrist: Vec3f? = null
    private var rightWrist: Vec3f? = null
    private var last: HandTrackingData? = null
    private var primary: Vec3f? = null
    private var assist: Vec3f? = null
    private var l: HandBarrel? = null
    private var r: HandBarrel? = null
    val active get() = l != null || r != null
    private val menuOpen get() = shortcuts.menu != null

    fun clear() {
        shortcuts.clear()
        clearStrokes()
    }

    private fun clearStrokes() {
        preparingUntil = 0L
        surfaceFinger = false
        trayPress.clear()
        touchL.clear()
        touchR.clear()
        left.clear()
        right.clear()
        leftAssist.update(null, 0L)
        rightAssist.update(null, 0L)
        leftHand = null
        rightHand = null
        leftWrist = null
        rightWrist = null
        last = null
        primary = null
        assist = null
        l = null
        r = null
    }

    fun track(
        sample: HandFrames.Sample<HandTrackingData>?, tool: HandTool,
        dockBlocks: (HandBarrel) -> Boolean,
    ) {
        val guard = Studio.handReleaseGuard()
        if (sample == null || menuOpen || !Studio.isSpaceLocked.value || Studio.motion.blocked || Studio.viewer.open ||
            Studio.blocksStudioTools() || Studio.isResultMounted || Studio.console.value || Studio.tour.overlay ||
            Studio.focus.value.active || Studio.assembly.value != 0 || guard < 0L) {
            if (last != null) clearStrokes()
            return
        }
        if (guard > 0 && guard != preparingUntil) clearStrokes()
        preparingUntil = guard
        if (last !== sample.value) {
            last = sample.value
            leftHand = sample.value.left.gunHand()
            rightHand = sample.value.right.gunHand()
            leftWrist = sample.value.left.wristPosition()
            rightWrist = sample.value.right.wristPosition()
        }
        val now = sample.time
        val options = Studio.tools.value
        val board = Studio.boards.task.value
        val drawing = Studio.appMode.value == AppMode.CREATIVE && options.tool == CanvasTool.BRUSH &&
            !Studio.semanticFillEnabled.value &&
            !Studio.contextArmed.value && Studio.contextHit.value == null && board == null
        val mode = if (drawing) tool else HandTool.GUN
        val air = options.space == PaintSpace.AIR
        val hybrid = options.space == PaintSpace.HYBRID
        // MIXED may also produce a FINGER barrel. Keep the original selection.
        surfaceFinger = mode == HandTool.FINGER && options.space == PaintSpace.SURFACE
        if (guard > 0L) {
            if (drawing) {
                left.prepareReleased(leftHand, now, mode, air, hybrid, leftWrist, measure)
                right.prepareReleased(rightHand, now, mode, air, hybrid, rightWrist, measure)
            } else {
                left.clear()
                right.clear()
            }
            return
        }
        if (Studio.isPalette3DVisible.value) {
            fun tip(hand: GunHand?) = hand?.let {
                it.index.tip.takeIf { _ -> it.index.valid(it.width) && it.index.straightness() > .65f &&
                    it.index.tip.distanceSquaredTo(it.thumb) > .00056f }
            }
            val tray = Studio.spatialPalette3D
            val a = tray.contact(tip(leftHand), touchL, now)
            val b = tray.contact(tip(rightHand), touchR, now)
            val key = if (Studio.controls.value.left) a ?: b else b ?: a
            if (key != null) {
                Studio.selectPaletteKey(key)
                clearStrokes()
                return
            }
        } else {
            touchL.clear()
            touchR.clear()
        }
        val guardRelease = drawing && mode == HandTool.GUN && options.finish != InkFinish.INK &&
            !Studio.selectedColor.value.isEraser && !Studio.isPalette3DVisible.value
        l = left.track(leftHand, now, mode, air, hybrid, leftWrist, guardRelease, measure)?.takeUnless {
            if ((it.firing || it.releaseCheckUntil != 0L) && dockBlocks(it)) { left.clear(); true } else false
        }
        r = right.track(rightHand, now, mode, air, hybrid, rightWrist, guardRelease, measure)?.takeUnless {
            if ((it.firing || it.releaseCheckUntil != 0L) && dockBlocks(it)) { right.clear(); true } else false
        }
        val preferredLeft = when {
            l == null -> false
            r == null -> true
            Studio.gunHoldSource.value == GunHoldSource.HAND_LEFT -> true
            Studio.gunHoldSource.value == GunHoldSource.HAND_RIGHT -> false
            else -> Studio.controls.value.left
        }
        // The open tray accepts one gun. Keep observing both skeletons above.
        val leftPrimary = if (drawing && mode == HandTool.GUN && Studio.isPalette3DVisible.value) {
            val useLeft = trayPress.selectLeft(l, r, preferredLeft)
            l = if (useLeft) trayPress.pose else null
            r = if (useLeft) null else trayPress.pose
            useLeft
        } else {
            trayPress.clear()
            preferredLeft
        }
        val main = if (leftPrimary) l else r
        val canAdjust = main?.firing == true &&
            (options.tool.transform || board == BoardTask.MOVE || board == BoardTask.STAMP)
        primary = main?.finger
        val pinchL = leftAssist.update(leftHand.takeIf { canAdjust && !leftPrimary && l == null }, now)
        val pinchR = rightAssist.update(rightHand.takeIf { canAdjust && leftPrimary && r == null }, now)
        assist = pinchL ?: pinchR
    }

    fun wrist(sample: HandFrames.Sample<HandTrackingData>?, freeLeft: Boolean, enabled: Boolean): Vec3f? {
        if (sample == null || !enabled || active || !Studio.isSpaceLocked.value || Studio.wasTriggerHeld ||
            Studio.appMode.value != AppMode.CREATIVE || Studio.motion.blocked || Studio.viewer.open ||
            Studio.tour.overlay || Studio.focus.value.active || Studio.assembly.value != 0 || Studio.console.value ||
            Studio.contextArmed.value || Studio.contextHit.value != null || Studio.boards.task.value != null ||
            Studio.focusing.value || Studio.wheelOpen.value) {
            shortcuts.clear()
            return null
        }
        val pose = if (freeLeft) sample.value.left else sample.value.right
        val hand = if (last !== sample.value) pose.gunHand()
            else if (freeLeft) leftHand else rightHand
        val opened = shortcuts.update(hand, pose.wristPosition(), freeLeft, Studio.latestEyeOrigin,
            sample.time, !Studio.isUiPointerActive(), Studio.isPalette3DVisible.value)
        if (opened) Studio.setSpatialPalette3DVisible(true)
        if (Studio.isPalette3DVisible.value) {
            shortcuts.tray?.let { Studio.spatialPalette3D.followHand(Studio.latestEyeOrigin, it) }
            return null
        }
        return shortcuts.menu
    }

    fun draw() {
        Studio.secondHand(assist != null, primary, assist)
        Studio.trackHandGuns(l, r, Studio.controls.value.left, surfaceFinger)
    }
}
