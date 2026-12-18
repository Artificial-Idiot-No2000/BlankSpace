package com.blankcanvas.spatial.core.paint

import android.content.Context
import android.graphics.*
import com.blankcanvas.spatial.core.palette.SpatialPalette3D
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.Entity
import com.blankcanvas.spatial.core.mesh.contourOrder
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.*
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import kotlinx.coroutines.*
import java.nio.ByteOrder

/** One static XY quad. All boards and gallery prints share this geometry, with no room collider. */
internal class BoardRenderer(private val scope:CoroutineScope) {
    private class Mounted(val node:ModelEntity, val material:UnlitMaterial, val root:Entity,
                          val glass:Boolean, val pane:Boolean) {
        var key=""
        var job:Job?=null
        var texture:TextureResource?=null
        fun release() {
            job?.cancel()
            root.removeChild(node)
            node.destroy()
            texture?.close()
            material.close()
        }
    }
    private val mounted=HashMap<Int,Mounted>()
    private var mesh:MeshResource?=null
    private var contourGroup: DrawOrderGroup? = null
    private var opacity=1f

    fun paneOpacity(value:Float) {
        opacity=value
        for (sheet in mounted.values) if(sheet.pane) sheet.material.setBaseColor(Color4(1f,1f,1f,opacity))
    }

    fun setContourGroup(group: DrawOrderGroup?) {
        if (contourGroup === group) return
        contourGroup = group
        for (sheet in mounted.values) {
            sheet.node.contourOrder(group, 4)
            if (!sheet.glass && !sheet.pane) sheet.material.setBlendingMode(
                if (group == null) BlendingMode.OPAQUE else BlendingMode.TRANSPARENT)
        }
    }

    fun update(parent:Entity,context:Context,boards:List<ArtBoard>) {
        mounted.keys.filter { id -> boards.none { it.id==id } }.forEach { mounted.remove(it)?.release() }
        for(b in boards) {
            val glass=b.ground==Ground.GLASS
            mounted[b.id]?.takeIf { it.glass!=glass || it.pane!=b.pane }?.let { mounted.remove(b.id);it.release() }
            val item=mounted.getOrPut(b.id) {
                val sheet=mesh ?: quad().also { mesh=it }
                val material=UnlitMaterial.create(if(glass || b.pane || contourGroup != null) BlendingMode.TRANSPARENT else BlendingMode.OPAQUE).apply {
                    setCullingMode(MaterialCullingMode.NONE)
                    setBaseColor(if(b.pane) Color4(1f,1f,1f,opacity) else Color4.WHITE)
                    setDepthWrite(!glass)
                    setApplyToneMapping(false)
                    toGlobal()
                }
                val node=try { ModelEntity(sheet,material) }
                catch(e:Exception) { material.close();throw e }
                try {
                    node.setName("ArtBoard_${b.id}")
                    node.components.set(TransformComponent())
                    contourGroup?.let { node.contourOrder(it, 4) }
                    parent.addChild(node)
                } catch(e:Exception) {
                    node.destroy()
                    material.close()
                    throw e
                }
                Mounted(node,material,parent,glass,b.pane)
            }
            item.node.components[TransformComponent::class.java]?.apply {
                position=Vector3(b.center.x,b.center.y,b.center.z)
                setQuaternion((SpatialPalette3D.lookRotationZ(b.normal)*Quat(Vector3(0f,0f,1f),b.roll)).normalize())
                setScaleVector(Vector3(b.width,b.height,1f))
            }
            val key="${b.ground}/${b.image}/${b.reference}/${b.tint}/${b.ratio}"
            if(item.key!=key) {
                item.key=key
                item.job?.cancel()
                item.job=scope.launch {
                    var pending:Bitmap?=null
                    try {
                        withContext(Dispatchers.IO) { pending=BoardImages.texture(context,b) }
                        if(mounted[b.id]!==item || item.key!=key) return@launch
                        val next=com.blankcanvas.spatial.core.mesh.StudioTexture.create(checkNotNull(pending),"board-${b.id}")
                        try {
                            item.material.setBaseColorTextureParameter(MaterialTextureParameter(next,MaterialTextureSampler(),0))
                        } catch(e:Exception) { next.close();throw e }
                        item.texture?.close()
                        item.texture=next
                    } catch(e:CancellationException) { throw e }
                    catch(e:Exception) { android.util.Log.w("Board","Failed to show background",e); item.key="" }
                    finally { pending?.recycle() }
                }
            }
        }
    }

    fun hide() {
        for(item in mounted.values) runCatching { item.release() }
        mounted.clear()
    }
    fun destroy() { hide();mesh?.close();mesh=null }

    private fun quad():MeshResource {
        val desc=RawMeshDescriptorBuilder().use { b ->
            b.streamLayout(RawMeshStreamLayout(0,0,24))
                .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.POSITION,MeshVertexAttributeType.FLOAT3,false,0,0))
                .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.UV0,MeshVertexAttributeType.FLOAT2,false,12,0))
                .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.COLOR,MeshVertexAttributeType.UBYTE4,true,20,0))
                .vertexCount(4).indexCount(6).indexType(MeshIndexSizeType.UNSIGNED_INT)
                .boundingBox(BoundingBox(Vector3(0f,0f,0f),Vector3(.51f,.51f,.02f)))
                .addSubMesh(0,6,0,"art",PrimitiveType.TRIANGLES).build()
        }
        val raw=RawMesh.create(desc)
        raw.populateVertexBuffer(0) { bb ->
            bb.order(ByteOrder.nativeOrder())
            // PICO multiplies each sampled texel by vertex RGBA, with V=1 at the top.
            fun corner(x:Float,y:Float,u:Float,v:Float) {
                bb.putFloat(x).putFloat(y).putFloat(0f).putFloat(u).putFloat(v).putInt(-1)
            }
            corner(-.5f,.5f,0f,1f)
            corner(-.5f,-.5f,0f,0f)
            corner(.5f,-.5f,1f,0f)
            corner(.5f,.5f,1f,1f)
            true
        }
        raw.populateIndicesBuffer { bb ->
            bb.order(ByteOrder.nativeOrder())
            for(n in intArrayOf(0,1,2,0,2,3)) bb.putInt(n)
            true
        }
        // The last ModelEntity can disappear on undo, hide or a paper/glass switch.
        // Own the shared quad until destroy(), across all of those scene changes.
        return MeshResource.createWithRawMesh(raw,"floating_art").apply { toGlobal() }
    }
}
