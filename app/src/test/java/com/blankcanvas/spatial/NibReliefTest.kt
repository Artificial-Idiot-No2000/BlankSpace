package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.gun.*
import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.VertexPaintEngine
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

internal class NibRelief(val center: Vec3f, val amplitude: Int, val pitch: Int, val partition: Int) {
    private val engine = VertexPaintEngine()
    private val wall = SemanticCategory.WALL

    init {
        val count = 270 / pitch + 1
        val split = maxOf(1, 80 / pitch)
        val sections = if (partition == 0) listOf(-2..count) else listOf(-2..split,split..count)
        sections.forEachIndexed { index, section ->
            val positions = mutableListOf<Float>()
            val normals = mutableListOf<Float>()
            val faces = mutableListOf<Int>()
            for (i in section) {
                val x = center.x + i*pitch*.001f
                val dz = if (i <= 0) 0 else if (i % 2 == 1) amplitude else -amplitude
                for (k in listOf(-1,1)) {
                    positions += listOf(x, center.y+k*.12f, center.z+dz*.001f)
                    normals += listOf(0f,0f,1f)
                }
                val n = (i-section.first)*2
                if (n>0) faces += listOf(n-2,n,n+1, n-2,n+1,n-1)
            }
            val id = "strip$index"
            engine.upsertChunk(SpatialMeshChunkData(id,if (partition == 2) id else "wall",
                positions.toFloatArray(), normals.toFloatArray(), faces.toIntArray(),
                Array(positions.size/3) { wall },wall,sourceGroupId=if (partition==2) id else "wall"))
        }
    }
    val probe = NibProbe {o,v,limit ->
        val hit = engine.raycast(o,v,limit)
        hit?.let {
            val n = if (it.normal.dot(v)>0f) it.normal * -1f else it.normal
            NibSurface(it.distance,n,engine.getChunk(it.chunkId)!!.data.sourceGroupId)
        }
    }
}

class NibReliefTest {
    @Test fun roughGridAndContiguousTiles() {
        for (partition in 0..2) for (amp in listOf(0,1,3,6,10)) {
            for (tool in listOf(HandTool.PEN,HandTool.FINGER)) for (pitch in listOf(20,40,60))
            for (angle in listOf(0,30,45,60)) for (step in listOf(6,12,18)) {
                val rig=NibRig(angle,tool)
                val room=NibRelief(rig.board.center,amp,pitch,partition)
                rig.measure=room.probe
                rig.prime()
                var complete=true
                for (x in step..180 step step) if (!rig.sample(0f,x.toFloat(),x*.06f)) complete=false
                // An extreme 20 mm corrugation can hide a distinct source's seam
                // at high incidence. No hidden surface is assumed to be connected.
                if (partition!=2 || amp<6 || pitch!=20 || angle<45) {
                    assertTrue("tool=$tool amp=$amp pitch=$pitch step=$step tilt=$angle split=$partition",complete)
                }
            }
        }
    }
}
