package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.PaintableChunk
import com.blankcanvas.spatial.core.paint.PaintOwner
import kotlin.math.roundToInt

/** Render just the triangles that will change, without publishing a collider,
 * modifying a locked surface or showing the rest of each SDK tile in passthrough.
 * Refinement keeps all original vertex indices and appends any new vertices. */
internal object FocusPreview {
    private const val LIMIT=40000
    private const val FACE_LIMIT=65000

    /** Keep lighting out of the committed vertex colours. The renderer uses
     * the same positions and explicit top rims as the paint/collision mesh,
     * with a separate disposable colour buffer for the inspection step. */
    fun item(addition:PaintableChunk):PaintableChunk {
        val preview=PaintableChunk(addition.data)
        val normals=preview.data.normals
        val vertex=IntArray(1)
        val ramp=Array(48) { i ->
            val l=i/47f
            PaintColor(.045f+.48f*l*l,.27f+.66f*l,.42f+.54f*l)
        }
        for(i in 0 until preview.vertexCount) {
            val n=i*3
            val light=-.42f*normals[n]+.81f*normals[n+1]+.40f*normals[n+2]
            val level=(.17f+.80f*light).coerceIn(0f,1f)
            vertex[0]=i
            preview.paintIndices(vertex,ramp[(level*ramp.lastIndex).roundToInt()],PaintOwner.PLAYER)
        }
        return preview
    }

    fun compact(changes:List<Pair<SpatialMeshChunkData,SpatialMeshChunkData>>,
                addition:SpatialMeshChunkData?):PaintableChunk? {
        require(changes.isNotEmpty())
        val positions=FloatArray(LIMIT*3)
        val indices=IntArray(FACE_LIMIT*3)
        var vertices=0
        var used=0
        fun include(mesh:SpatialMeshChunkData,previous:SpatialMeshChunkData?):Boolean {
            val p=mesh.positions
            val t=mesh.indices
            val old=previous?.positions
            val moved=BooleanArray(mesh.vertexCount) { i ->
                val k=3*i
                old==null || k>=old.size || p[k]!=old[k] || p[k+1]!=old[k+1] || p[k+2]!=old[k+2]
            }
            val local=IntArray(moved.size){-1}
            for(i in t.indices step 3) {
                if(!moved[t[i]] && !moved[t[i+1]] && !moved[t[i+2]]) continue
                if(used>=indices.size) return false
                for(j in i..i+2) {
                    val v=t[j]
                    if(local[v]<0) {
                        if(vertices>=LIMIT) return false
                        p.copyInto(positions,vertices*3,v*3,v*3+3)
                        local[v]=vertices++
                    }
                    indices[used++]=local[v]
                }
            }
            return true
        }
        for((before,after) in changes) if(!include(after,before)) return null
        if(addition!=null && !include(addition,null)) return null
        if(used==0) return null
        val p=positions.copyOf(vertices*3)
        val f=indices.copyOf(used)
        return PaintableChunk(SpatialMeshChunkData("focus_preview","校正预览",p,
            RealMeshSource.computeSmoothNormals(p,f),f,Array(vertices){SemanticCategory.OTHER},SemanticCategory.OTHER))
    }
}
