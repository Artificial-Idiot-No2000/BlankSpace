package com.blankcanvas.spatial.core.paint

import com.blankcanvas.spatial.core.mesh.*
import kotlin.math.*

/** Controlled observations for the emulator, using a genuine painted studio chair.
 * The demo only supplies landmarks. Pose fitting and ink rendering use the live code path. */
internal object MotionRehearsal {
    fun chair(): MovingArtwork? {
        val engine = VertexPaintEngine()
        engine.upsertChunk(MockRoomMeshSource.studioChair())
        val eye = Vec3f(.18f,.76f,0f)
        val hit = engine.raycast(eye,Vec3f(0f,0f,-1f)) ?: return null
        engine.paintSemanticAtHit(hit.chunkId,hit.semanticCategory,
            PaintColor.fromArgb(0xff265582.toInt()),PaintOwner.PLAYER,hit.faceIndex,true)
        val ink = SurfacePaintBuffer(4096)
        // A small looping signature on the chair back. Kept entirely outside the user's canvas.
        for (i in 0..32) {
            val t = i / 32f
            val p = hit.position + Vec3f(.33f*(t-.5f),.082f*sin(2f*PI.toFloat()*t),0f)
            ink.addPrecisionStroke(p, Vec3f(0f,0f,1f), .014f,
                PaintColor.fromArgb(0xff6cffe3.toInt()),PaintOwner.PLAYER,hit.semanticCategory,
                eye,nowMs=1000L+i*22,recordUndo=false)
        }
        val chair = MovingArtwork.bind(hit,engine.snapshotChunks(),ink.captureHistory(),engine.exportBaseCoat(),true)
            ?: return null
        // The unlit gallery needs baked shading. Only shade this built-in prop before
        // publishing it. Keep the bright stroke and all user artwork unchanged.
        val xyz = chair.art.coords
        fun point(k: Int) = Vec3f(xyz[k],xyz[k+1],xyz[k+2])
        for (face in 0 until chair.art.backdrop) {
            val a = point(face*9)
            val b = point(face*9+3)
            val c = point(face*9+6)
            val n = (b-a).cross(c-a).normalized()
            val h = (a.y+b.y+c.y)/3f
            val light = .68f + .27f*abs(n.z) + .60f*abs(n.y) + .14f*h
            val color = when {
                h < .419f -> 0x436079
                h <= .481f -> 0x307798
                else -> 0x3268a4
            }
            fun channel(shift: Int) = (((color ushr shift) and 255)*light).roundToInt().coerceIn(0,255)
            chair.art.rgba[face] = (255 shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
        }
        return chair
    }

    fun pose(center: Vec3f, seconds: Float): FurniturePose {
        val a=sin(seconds*.93f)
        val yaw = a*.56f
        val rotation = FurniturePose(0f,sin(yaw),0f,cos(yaw),Vec3f.ZERO)
        return rotation.copy(offset=center-rotation.rotate(center)+Vec3f(.39f*a,.032f*sin(seconds*1.86f),0f))
    }
}
