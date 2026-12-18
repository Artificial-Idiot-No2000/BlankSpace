package com.blankcanvas.spatial.ui.stage

import com.blankcanvas.spatial.core.AtelierDiorama
import com.blankcanvas.spatial.core.BlankCanvasCoordinator as Studio
import com.blankcanvas.spatial.core.DioramaPose
import com.blankcanvas.spatial.core.HandFrames
import com.blankcanvas.spatial.core.battle.AppMode
import com.blankcanvas.spatial.core.gun.AssistPinch
import com.blankcanvas.spatial.core.mesh.AtelierScenery
import com.blankcanvas.spatial.core.mesh.CanvasOpacityMode
import com.blankcanvas.spatial.core.mesh.MeshSourceMode
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.hand.HandTrackingData
import java.util.concurrent.ConcurrentLinkedQueue

/** Only the two authored identity roots move. The stage, camera, HUD and tracked hands stay in metres. */
internal class DioramaPreview {
    enum class Step { RESET, LEFT, RIGHT, PLUS, MINUS }
    private val model = AtelierDiorama()
    private val commands = ConcurrentLinkedQueue<Step>()
    private val left = AssistPinch()
    private val right = AssistPinch()
    private var applied: DioramaPose? = null

    fun adjust(step: Step) {
        if (Studio.diorama.value) commands.add(step)
    }

    fun release() {
        model.release()
        left.update(null, 0L)
        right.update(null, 0L)
    }

    fun restore() {
        if (model.pose == null) return
        try {
            try { apply(null) } finally { Studio.renderer.setMiniature(false) }
        } finally {
            model.close()
            release()
            applied = null
            commands.clear()
            if (Studio.meshSourceMode.value == MeshSourceMode.ATELIER && Studio.isSpaceLocked.value)
                AtelierScenery.show(Studio.canvasOpacityMode.value == CanvasOpacityMode.IMMERSIVE)
        }
    }

    private fun apply(pose: DioramaPose?) {
        val point = pose?.translation ?: Vec3f.ZERO
        val size = pose?.size ?: 1f
        val rotation = if (pose == null) Quat.identity() else Quat(Vector3(0f,1f,0f),pose.yaw)
        fun move(root: Entity) {
            if (root.components[TransformComponent::class.java] == null) {
                if (pose == null) return
                root.components.set(TransformComponent())
            }
            val transform = checkNotNull(root.components[TransformComponent::class.java])
            transform.position = Vector3(point.x, point.y, point.z)
            transform.setQuaternion(rotation)
            transform.setScaleVector(Vector3(size, size, size))
        }
        // Art boards are children of the room renderer. The paint pages and lights share
        // the second root. Neither their anchors nor serialized geometry are rewritten.
        if (pose == null) {
            try { move(Studio.renderer.rootEntity) } finally { move(Studio.surfaceCanvas.rootEntity) }
        } else {
            move(Studio.renderer.rootEntity)
            move(Studio.surfaceCanvas.rootEntity)
        }
    }

    fun frame(sample: HandFrames.Sample<HandTrackingData>?, gripL: Vec3f?, gripR: Vec3f?) {
        if (Studio.meshSourceMode.value != MeshSourceMode.ATELIER || !Studio.isSpaceLocked.value ||
            Studio.appMode.value != AppMode.CREATIVE || Studio.motion.blocked || Studio.viewer.open) {
            Studio.exitDiorama()
            restore()
            return
        }
        if (model.pose == null) model.reset(Studio.latestEyeOrigin, Studio.latestEyeForward)
        while (true) {
            when (commands.poll() ?: break) {
                Step.RESET -> model.reset(Studio.latestEyeOrigin, Studio.latestEyeForward)
                Step.LEFT -> model.adjust(1f, -.2617994f)
                Step.RIGHT -> model.adjust(1f, .2617994f)
                Step.PLUS -> model.adjust(1.2f, 0f)
                Step.MINUS -> model.adjust(1f/1.2f, 0f)
            }
        }
        when {
            Studio.isUiPointerActive() || Studio.isToolboxMounted -> release()
            gripL != null && gripR != null ->
                model.update(gripL, gripR, true, android.os.SystemClock.uptimeMillis())
            sample != null -> {
                val l = left.update(sample.value.left.gunHand(), sample.time)
                val r = right.update(sample.value.right.gunHand(), sample.time)
                model.update(l, r, false, sample.time)
            }
            else -> release()
        }
        val pose = checkNotNull(model.pose)
        AtelierScenery.show(false)
        if (applied != pose) {
            Studio.renderer.setMiniature(true)
            apply(pose)
            applied = pose
        }
    }
}
