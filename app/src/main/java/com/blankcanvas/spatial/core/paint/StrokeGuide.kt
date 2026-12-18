package com.blankcanvas.spatial.core.paint

import com.blankcanvas.spatial.core.mesh.DynamicColorMesh
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4

/** A single unpickable preview mesh. No temporary marks are ever added to history. */
internal class StrokeGuide(private val capacity: Int = 1024) {
    val root = Entity().apply { setName("InkGuide") }
    private var entity: ModelEntity? = null
    private var data: DynamicColorMesh? = null
    private var paint: UnlitMaterial?=null
    private var showing = false
    private var lastDrawn: InkMesh? = null
    private var count = 0
    private val coords = FloatArray(capacity * 3 * 3)
    private val colors = ByteArray(capacity * 3 * 4)

    fun hide() {
        if (showing) entity?.let { root.removeChild(it) }
        showing = false
    }

    fun show() {
        if (!showing && lastDrawn != null) {
            root.addChild(requireNotNull(entity))
            showing = true
        }
    }

    fun draw(ink: InkMesh?) {
        if (ink == null || ink.faces.isEmpty()) {
            hide()
            lastDrawn = null
            return
        }
        if (prepare(ink)) show()
    }

    /** Prepare a detached mesh without flashing the preview at its default position. */
    fun prepare(ink: InkMesh): Boolean {
        if (ink === lastDrawn) return true
        var cursor = 0
        var color = 0
        fun write(p: Vec3f, f: Facet) {
            coords[cursor++] = p.x
            coords[cursor++] = p.y
            coords[cursor++] = p.z
            colors[color++] = f.color.toRByte()
            colors[color++] = f.color.toGByte()
            colors[color++] = f.color.toBByte()
            colors[color++] = f.color.toAByte()
        }
        val n = minOf(capacity, ink.faces.size)
        for (i in 0 until n) {
            val f = ink.faces[i]
            write(f.a,f); write(f.b,f); write(f.c,f)
        }
        if (n < count) coords.fill(0f, cursor, count*9)
        val previous = data
        if (previous == null) {
            val material = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
                setCullingMode(MaterialCullingMode.NONE)
                setApplyToneMapping(false)
                setBaseColor(Color4.WHITE)
                setDepthWrite(false)
                toGlobal()
            }
            val mesh = DynamicColorMesh("guide", capacity*3, coords,colors, srgbInk = true)
            try {
                entity = ModelEntity(mesh.mesh, material)
            } catch (error: Exception) {
                mesh.mesh.close()
                material.close()
                throw error
            }
            paint=material
            data = mesh
        } else if (!previous.upload(0,maxOf(count,n)*3)) {
            lastDrawn = null
            count = maxOf(n,count)
            return false
        }
        count = n
        lastDrawn = ink
        return true
    }

    fun destroy() {
        draw(null)
        entity?.destroy()
        data?.mesh?.close()
        paint?.close()
        paint=null
        data = null
        entity = null
        count = 0
    }
}
