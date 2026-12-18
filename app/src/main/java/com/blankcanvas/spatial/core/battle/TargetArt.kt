package com.blankcanvas.spatial.core.battle

import com.blankcanvas.spatial.core.mesh.PaintColor
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.paint.InkMesh
import com.blankcanvas.spatial.core.paint.StrokeGuide
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import kotlin.math.*

/** A reusable bevelled disc. Only the transform changes while it travels. */
internal class TargetArt {
    private val guide = StrokeGuide(TargetFace.MAX_FACES)
    val root = guide.root.apply { setName("ColorChallenge"); components.set(TransformComponent()) }
    private var uploaded: TargetFace? = null
    private var previous: Target? = null

    fun ready(face: TargetFace) = uploaded == face

    /** Keep the last disc in its native buffer between shots and through pauses. */
    fun prepare(face: TargetFace): Boolean {
        if (ready(face)) return true
        if (!guide.prepare(face.make())) {
            // The SDK may reject an upload while the old buffer is still in use.
            // Hide stale rings and retry on the next frame.
            uploaded = null
            guide.hide()
            return false
        }
        uploaded = face
        return true
    }

    fun draw(target: Target?, precision: Boolean, team: Int) {
        if (target == null) {
            if (previous != null) guide.hide()
            previous = null
            return
        }
        val face = uploaded
        if (face == null || !face.matches(target.reward, precision, team)) {
            if (!prepare(TargetFace.of(target.reward, precision, team))) return
        }
        guide.show()
        val prev = previous
        if (prev == target) return
        val transform = root.components[TransformComponent::class.java] ?: return
        // A moving disc usually changes position only. Avoid two extra IPC writes per frame.
        if (target.center != prev?.center) {
            val p = target.center
            transform.position = Vector3(p.x, p.y, p.z)
        }
        if (target.radius != prev?.radius) {
            val r = target.radius
            transform.setScaleVector(Vector3(r, r, r))
        }
        if (target.normal != prev?.normal) {
            val a = atan2(target.normal.x, target.normal.z) * .5f
            transform.setQuaternion(Quat(0f, sin(a), 0f, cos(a)))
        }
        previous = target
    }

    fun destroy() { uploaded = null; previous = null; guide.destroy() }
}

internal data class TargetFace(val argb: Int, val precision: Boolean, val special: Boolean) {
    companion object {
        // Eight 48-sided discs plus sixteen two-triangle rim marks.
        const val MAX_FACES = 8 * 48 + 16 * 2

        fun of(reward: PaintBonus?, precision: Boolean, team: Int) =
            TargetFace(reward?.color ?: team, precision, reward != null)

        fun first(config: BattleUiState) = of(
            if (config.precision) null else PaintBonus.entries.first(),
            config.precision, config.teamPreset.playerArgb,
        )
    }

    fun matches(reward: PaintBonus?, rings: Boolean, team: Int) =
        rings == precision && special == (reward != null) && argb == (reward?.color ?: team)

    fun make(): InkMesh {
        val art = InkMesh()
        val normal = Vec3f(0f,0f,1f)
        val accent = PaintColor.fromArgb(argb)
        val dark = PaintColor.fromArgb(0xff151c3d.toInt())
        val pearl = PaintColor.fromArgb(0xfff1faff.toInt())
        val yellow = PaintColor.fromArgb(0xffffca61.toInt())
        fun disc(z: Float,r: Float,c: PaintColor) = art.disc(Vec3f(0f,0f,z),normal,r,c,0,48)
        fun edge(t: Float, r: Float, z: Float) = Vec3f(cos(t)*r,sin(t)*r,z)
        disc(-.08f,1.05f,dark)
        disc(-.05f,1.02f,pearl)
        disc(-.03f,1f,accent)
        if (precision) {
            disc(-.022f,.695f,dark)
            disc(-.014f,.66f,pearl)
            disc(-.006f,.363f,dark)
            disc(0f,.32f,if (special) yellow else PaintColor.fromArgb(0xffff627d.toInt()))
            disc(.009f,.09f,pearl)
        } else {
            disc(-.018f,.86f,dark)
            disc(-.008f,.74f,accent)
            for (i in 0..1) {
                val angle = i*PI.toFloat()*.5f
                art.strip(edge(angle,.52f,0f),edge(angle,-.52f,0f),normal,.115f,pearl,0)
            }
        }
        repeat(if(special) 16 else 4) { i ->
            val phase = 2*PI.toFloat()*i/(if(special)16 else 4)
            art.strip(edge(phase,1.09f,-.025f),edge(phase,if(i%4==0) 1.31f else 1.19f,-.025f),
                normal,.035f,if(special) yellow else pearl,0)
        }
        return art
    }

}
