package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class ScanSeamTest {
    private val wall=SemanticCategory.WALL
    private val forward=Vec3f(0f,0f,-1f)
    private val color=PaintColor(.15f,.65f,.90f)
    private val magic=InkFinish.entries.filter { it.animated }

    private fun panel(id:Int,group:String,left:Float,right:Float,z:Float=-1f,
                      category:SemanticCategory=wall, end:Float=z):PaintableChunk {
        val xyz=floatArrayOf(left,-.25f,z,right,-.25f,end,right,.25f,end,left,.25f,z)
        val t=intArrayOf(0,1,2,0,2,3)
        return PaintableChunk(SpatialMeshChunkData("p"+id,"flat",xyz,
            RealMeshSource.computeSmoothNormals(xyz,t),t,Array(4){category},category,sourceGroupId=group))
    }

    private data class Result(val covered:Int,val middle:Boolean,val depthSpan:Float)

    private fun trace(panels:List<PaintableChunk>,xs:List<Float>,finish:InkFinish,
                      radius:Float=.008f,smoothing:Float=0f,lock:Boolean=false,board:ArtBoard?=null):Result {
        val ink=SurfacePaintBuffer(8000)
        val engine=VertexPaintEngine().apply { commitScan(panels) }
        val editor=InkEditor(ink,engine,{}, {_,_->}, {})
        if(board!=null) editor.boardLookup={ if(it==1) board else null }
        editor.set(ToolOptions(finish=finish,smoothing=smoothing,constrain=lock))
        for(x in xs) {
            val o=Vec3f(x,0f,-.81f)
            val hit=checkNotNull(engine.raycast(o,forward))
            val group=engine.getChunk(hit.chunkId)!!.data.sourceGroupId
            val c=Contact(hit.position,SurfacePaintBuffer.orientNormalTowardView(hit.position,hit.normal,o),hit.semanticCategory,group)
            editor.sample(c,hit.chunkId,o,forward,radius,color,false,BrushType.PRECISION)
        }
        editor.finish()
        val coords=ink.exportActiveSnapshot().triangleCoords
        val covered=BooleanArray(((xs.last()-xs.first())*1000).roundToInt())
        var span=0f
        for(t in coords.indices step 9) {
            var lo=Float.POSITIVE_INFINITY
            var hi=Float.NEGATIVE_INFINITY
            for (j in 0..2) {
                val a=t+3*j
                val b=t+3*((j+1)%3)
                span=max(span,abs(coords[a+2]-coords[b+2]))
                val y=coords[a+1]
                val y1=coords[b+1]
                if(y*y1>0f) continue
                val x=coords[a]+(coords[b]-coords[a])*if(y==y1)0f else y/(y-y1)
                lo=min(lo,x)
                hi=max(hi,x)
            }
            for(k in covered.indices) if(xs.first()+.001f*(k+.5f) in lo..hi) covered[k]=true
        }
        val result=Result(covered.count{it},covered[covered.size/2],span)
        return result
    }

    @Test fun coplanarSourceChangesKeepTheRibbonEvenWhenOnlyAnIntermediateProbeSeesANewGroup() {
        val xs=List(9){(it-4)*.04f}
        for (split in listOf(false,true)) {
            val parts=xs.mapIndexed { i,x -> panel(i,if(split)"g"+i else "g",x-.02f,x+.02f) }
            for (f in magic + InkFinish.STARDUST) {
                val r=trace(parts,xs,f)
                assertEquals(f.title,320,r.covered)
                val defaults = trace(parts,xs,f,.022f,.22f)
                assertTrue(f.title,defaults.covered >= 318)
            }
        }
        val x2=listOf(-.045f,.045f)
        val l=panel(0,"a",-.08f,-.02f)
        val r=panel(2,"a",.02f,.08f)
        val middle=panel(1,"b",-.02f,.02f)
        for (f in magic) {
            assertEquals(f.title,90,trace(listOf(l,middle,r),x2,f).covered)
            assertEquals(f.title,90,trace(listOf(l,panel(1,"a",-.02f,.02f),r),x2,f).covered)
        }
    }

    @Test fun crossingADifferentSurfaceOrAnOpeningNeverJoinsTheTwoDabs() {
        val x2=listOf(-.045f,.045f)
        val a=panel(0,"a",-.08f,0f)
        val b=panel(1,"b",0f,.08f)
        val reference=ArtBoard(1,Vec3f(0f,0f,-.92f),forward*-1f,.16f,2.4f,(PI/2).toFloat(),reference=true)
        for(f in magic) {
            fun blocked(name:String,parts:List<PaintableChunk>,lock:Boolean=false,board:ArtBoard?=null) {
                val result=trace(parts,x2,f,lock=lock,board=board)
                assertFalse(name,result.middle)
                // On an inclined target the dab itself spans depth. The bound
                // checks only parallel steps. Every case must leave its centre empty.
                if (name == "step" || name == "stepSmall") assertTrue(name,result.depthSpan<.003f)
            }
            blocked("hole",listOf(panel(0,"a",-.08f,-.004f),panel(1,"b",.004f,.08f)))
            blocked("step",listOf(a,panel(1,"b",0f,.08f,-1.05f)))
            blocked("category",listOf(a,panel(1,"b",0f,.08f,category=SemanticCategory.DOOR)))
            blocked("front",listOf(a,b,panel(2,"c",-.005f,.025f,-.92f,SemanticCategory.CHAIR)))
            blocked("locked",listOf(a,b),lock=true)
            blocked("paper",listOf(a,b),board=reference)
            blocked("tinyHole",listOf(panel(0,"a",-.08f,.001f),panel(1,"b",.002f,.08f)))
            blocked("angle",listOf(a,panel(1,"b",0f,.08f,-1f,end=-1.025f)))
            blocked("stepSmall",listOf(a,panel(1,"b",0f,.08f,-1.004f)))
            blocked("doorBoth",listOf(panel(0,"a",-.08f,0f,category=SemanticCategory.DOOR),
                panel(1,"b",0f,.08f,category=SemanticCategory.DOOR)))
        }
    }
}
