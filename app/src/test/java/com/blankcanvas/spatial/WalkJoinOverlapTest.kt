package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.scan.*
import org.junit.Assert.*
import org.junit.Test

/** All analytic fixtures. Coarse corners intentionally lie between retained fine vertices. */
class WalkJoinOverlapTest {
    private fun make(id:String,p:FloatArray,t:IntArray,kind:SemanticCategory=SemanticCategory.OTHER,
                     tags:Array<SemanticCategory> = Array(p.size/3) {kind}) =
        SpatialMeshChunkData(id,id,p,RealMeshSource.computeSmoothNormals(p,t),t,tags,kind)
    private fun wide(id:String="real_tile",kind:SemanticCategory=SemanticCategory.WALL,
                     single:SemanticCategory=kind,offset:Float=0f):SpatialMeshChunkData {
        val p=floatArrayOf(.04f+offset,.04f,0f, .24f+offset,.04f,0f, .04f+offset,.24f,0f)
        return make(id,p,intArrayOf(0,1,2),kind,arrayOf(kind,kind,single))
    }
    private fun surface(z:Float=.008f,hole:Boolean=false,reverse:Boolean=false,
                        overlap:Boolean=false,fold:Boolean=false,duplicate:Boolean=false):SpatialMeshChunkData {
        val w=9
        val p=FloatArray(3*w*w)
        val t=ArrayList<Int>()
        for(y in 0 until w) for(x in 0 until w) {
            val i=y*w+x
            p[3*i]=(x-2)*.08f
            p[3*i+1]=(y-2)*.08f
            p[3*i+2]=z+(if(fold && x==4 && y==3) .16f else 0f)
            if(x==w-1 || y==w-1 || (hole && x==4 && y==2)) continue
            val face=listOf(i,i+1,i+w, i+w,i+1,i+w+1)
            t.addAll(if(reverse) face.reversed() else face)
            if(duplicate && x==3 && y==3)t.addAll(face)
        }
        val id=CrossViewDepth.ID
        if(!overlap)return make(id,p,t.toIntArray())
        val other=p.copyOf()
        for(i in 0 until w*w)other[3*i+2]+=.009f
        return make(id,p+other,t.toIntArray()+IntArray(t.size){t[it]+w*w})
    }
    @Test fun uninterruptedRefinedPlaneRemovesOversizedNativeFace() {
        val patch=surface()
        val native=wide()
        val input=native.positions.copyOf()
        val join=WalkJoin(patch,25)
        val room=join.merge(listOf(native))
        assertEquals(1,join.replaced)
        assertSame(patch.positions,room.single().positions)
        assertSame(patch.indices,room.single().indices)
        assertArrayEquals(input,native.positions,0f)
        assertTrue(room.single().vertexSemantics.any {it==SemanticCategory.WALL})
    }
    @Test fun openEdgeAndOffCenterGapKeepOriginalFace() {
        for((patch,native) in listOf(surface(hole=true) to wide(),surface() to wide(offset=.32f))) {
            val join=WalkJoin(patch,25)
            assertSame(native,join.merge(listOf(native)).first())
            assertEquals(0,join.replaced)
        }
    }
    @Test fun doubleLayersBackfacesFoldsAndExcessDistanceAreRejected() {
        for(patch in listOf(surface(overlap=true),surface(reverse=true),surface(fold=true),
            surface(z=.032f),surface(duplicate=true))) {
            val join=WalkJoin(patch,25)
            val native=wide()
            assertSame(native,join.merge(listOf(native)).first())
            assertEquals(0,join.replaced)
        }
    }
    @Test fun neverReplaceRepairsOpeningsMixedGuardVerticesOrDepthTiles() {
        val list=mutableListOf(wide("repair_2"),wide(CrossViewDepth.ID))
        for(kind in listOf(SemanticCategory.OPENING,SemanticCategory.DOOR,SemanticCategory.WINDOW)) {
            list+=wide(kind=kind)
            list+=wide(single=kind)
        }
        val join=WalkJoin(surface(),25)
        val result=join.merge(list)
        assertEquals(0,join.replaced)
        for(i in list.indices)assertSame(list[i],result[i])
    }
    @Test fun keepBridgesAndNeverStrandTinyNativeScraps() {
        // Seven triangles form a strip. The middle triangle bridges two sides.
        val strip = intArrayOf(0,1,2, 2,1,3, 2,3,4, 4,3,5, 4,5,6, 6,5,7, 6,7,8)
        fun left(t:IntArray,vararg indices:Int):IntArray {
            val bits=java.util.BitSet()
            for(i in indices)bits.set(i)
            val kept=t.copyOf()
            return kept.copyOf(trimCovered(kept,t.size,9,bits))
        }
        assertArrayEquals(strip,left(strip,3))
        assertArrayEquals(strip.copyOfRange(3,strip.size),left(strip,0))
        val four=strip.copyOf(12)
        assertArrayEquals(four,left(four,0))
        val branched=strip+intArrayOf(2,1,8)
        assertArrayEquals(branched,left(branched,0))
    }
}
