package com.blankcanvas.spatial.core.mesh

import android.util.Log
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import kotlin.math.sin
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4

/** Detached during passthrough, matches and gallery viewing. Not part of picking, saves or export. */
internal class RoomMobile {
    private var root: Entity? = null
    private var node: ModelEntity? = null
    private var data: com.pico.spatial.core.ecs.resource.MeshResource? = null
    private var material: UnlitMaterial? = null
    private var attached = false
    private var elapsed = 0f
    private var tick = 0f
    private var mount: MobileMount? = null

    fun install(parent: Entity, placement: MobileMount, buffers: MobileGeometry.Buffers) {
        clear()
        val fill = material ?: UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setCullingMode(MaterialCullingMode.NONE)
            setApplyToneMapping(false)
            setBaseColor(Color4.WHITE)
            toGlobal()
        }.also { material = it }
        val mesh = staticRoomMesh(if (placement.cable > 0) "ceiling_art" else "shelf_art", buffers.upload)
        data = mesh
        root = parent
        mount = placement
        node = ModelEntity(mesh,fill).apply { setName("RoomMobile") }
    }

    fun show(enabled: Boolean, eye: Vec3f) {
        val part = node ?: return
        val here = mount ?: return
        val distance = (if (attached) .92f else 1.08f) * (if(here.cable==0f) .75f else 1f)
        val visible = enabled && eye.distanceSquaredTo(here.center) > distance * distance
        if (visible == attached) return
        try {
            if (visible) root?.addChild(part) else root?.removeChild(part)
            attached = visible
        } catch (e: Exception) {
            Log.w("RoomMobile","Dropping unavailable decoration",e)
            clear()
        }
    }

    /** Keep the cable fixed to its anchor while the entire installation sways as one. */
    fun animate(dt: Float, style: WorldVisualStyle, motion: Boolean) {
        val m=mount ?: return
        if(!attached || (elapsed==0f && !motion)) return
        tick += dt
        if (motion && tick<.036f) return
        elapsed = if(motion) elapsed+tick.coerceAtMost(.12f) else 0f
        tick = 0f
        val sky=style==WorldVisualStyle.STAR_ATLAS
        val pivot=m.center+Vec3f.UP*m.cable*m.scale
        val axis=if(sky) Vec3f.UP else m.view
        val angle=if(sky) elapsed*.105f else .036f*sin(elapsed*.88f)+.011f*sin(elapsed*1.67f)
        val turn=Quat(Vector3(axis.x,axis.y,axis.z),angle)
        val part=turn.rotateVector(Vector3(pivot.x,pivot.y,pivot.z))
        node?.components?.get(TransformComponent::class.java)?.apply {
            position=Vector3(pivot.x-part.x,pivot.y-part.y,pivot.z-part.z)
            setQuaternion(turn)
        }
    }

    fun clear() {
        elapsed=0f
        tick=0f
        node?.let {
            if (attached) runCatching { root?.removeChild(it) }
            runCatching { it.destroy() }
        }
        data?.let { runCatching { it.close() } }
        root = null
        mount = null
        node = null
        data = null
        attached = false
    }

    fun destroy() {
        clear()
        material?.let { runCatching { it.close() } }
        material = null
    }
}
