package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.*
import com.blankcanvas.spatial.core.scan.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*
import kotlin.random.Random

/** Analytic controls for selection, exposure of a paint target and stale
 * commits. These are not captures or accuracy measurements from a headset. */
class TableItemTest {
    private val lens=DepthLens()
    private val down=Vec3f(0f,-1f,0f)

    // Two disjoint solids, 66 x 108 x 36 mm and 122 x 88 x 42 mm. Generate
    // first intersections of the input rays. No object dimensions or centres
    // are passed to the reconstruction function.
    private fun sweep(two:Boolean=true,aim:Float?=null,invalidFirst:Boolean=false,
                      noise:Float=.002f,gap:Float=.195f,absent:Boolean=false,compact:Boolean=false):List<DepthFrame> {
        val rnd=Random(479)
        return List(if(compact) 4 else 13) { j ->
            val eye=if(compact) Vec3f(if(j%2==0) -.0165f else .0165f,.505f,
                if(j<2) .2015f else .2345f) else Vec3f((j-6)*.028f,.505f+.001f*abs(j-6),.218f)
            val gaze=Vec3f(aim ?: (j-2)*gap/9f,.026f,.003f)
            val forward=(gaze-eye).normalized()
            val up=forward.cross(Vec3f.UP).cross(forward).normalized()
            val pose=DepthPose(j*160L,eye,forward,up)
            val z=FloatArray(DepthFrame.COUNT) { i ->
                val x=i%160;val y=i/160
                if(invalidFirst && j==0 && x in 76..83 && y in 60..67) return@FloatArray 0f
                val ray=forward+pose.right*lens.dx(x.toFloat())+up*lens.dy(y.toFloat())
                if(ray.y>=-.15f || rnd.nextFloat()<.03f) return@FloatArray 0f
                var range=-eye.y/ray.y
                if(!absent) {
                    fun scale(v:Vec3f)=Vec3f(v.x/.033f,v.y/.036f,v.z/.054f)
                    val p=scale(eye);val d=scale(ray)
                    val b=d.dot(p);val disc=b*b-(p.lengthSquared()-1)*d.lengthSquared()
                    if(disc>0f) range=min(range,(-b-sqrt(disc))/d.lengthSquared())
                }
                if(two && !absent) {
                    var near=(.042f-eye.y)/ray.y
                    var far=-eye.y/ray.y
                    fun clip(o:Float,d:Float,size:Float) {
                        if(abs(d)<1e-7f) { if(abs(o)>size) far=-1f;return }
                        val s=(-size-o)/d;val t=(size-o)/d
                        near=max(near,min(s,t));far=min(far,max(s,t))
                    }
                    clip(eye.x-gap,ray.x,.061f);clip(eye.z,ray.z,.044f)
                    if(near<=far) range=min(range,near)
                }
                range+noise*(rnd.nextFloat()*2-1)
            }
            DepthFrame(pose,z)
        }
    }

    private fun run(frames:List<DepthFrame>)=DepthDetail.reconstruct(emptyList(),frames,true,emptyList(),
        DetailMode.ITEM,additive=true,report={ if(it.startsWith("itemScan")) println(it) })

    @Test fun failedTableSupportSkipsTheModelAndAnUnusablePairKeepsTheNativeMesh() {
        val pair=StereoPair(ByteArray(StereoPair.BYTES),ByteArray(StereoPair.BYTES),
            StereoCamera(407f,407f,191.5f,143.5f))
        var runs=0
        fun solve(data:List<DepthFrame>):ScanResult {
            val frames=data.mapIndexed { i,f -> if(i==0) f.copy(rgb=pair) else f }
            return WalkScan.reconstruct(emptyList(),frames,true,emptyList(),DetailMode.ITEM,true,
                {},TransientExclusion(),{}) { valid,_ ->
                runs++
                valid.map { it.copy(rgb=null) }
            }
        }
        val live=sweep(aim=0f)
        val noDesk=live.map { frame -> frame.copy(pixels=FloatArray(DepthFrame.COUNT) {
            if(it%160 in 76..83 && it/160 in 60..67) .55f else 0f
        }) }
        assertTrue(live.count { ItemScan.seesTable(it) } >= 3)
        assertFalse(noDesk.any { ItemScan.seesTable(it) })
        val failed=solve(noDesk)
        assertTrue(failed.volume.focus)
        assertNull(failed.patch)
        assertEquals(0,runs)
        val reference=checkNotNull(run(live).patch)
        val fallback=checkNotNull(solve(live).patch)
        assertEquals(1,runs)
        assertArrayEquals(reference.indices,fallback.indices)
        assertArrayEquals(reference.positions,fallback.positions,0f)
        pair.erase()
    }

    @Test fun measuredSweepIncludesTwoDistinctSurfacesAndTheGapRemainsEmpty() {
        val data=sweep(invalidFirst=true)
        assertNull(DepthVolume.target(data.first(),lens))
        val result=run(data)
        assertEquals(2,result.volume.components)
        val patch=checkNotNull(ScanSession.prepare(result,emptySet()))
        val engine=VertexPaintEngine()
        val confirmed=checkNotNull(patch.assemble(emptyList(),true))
        engine.commitScan(confirmed)
        fun at(x:Float)=engine.raycast(Vec3f(x,.5f,0f),down)
        assertEquals(.036f,checkNotNull(at(0f)).position.y,.005f)
        assertEquals(.042f,checkNotNull(at(.195f)).position.y,.005f)
        assertNull(at(.085f))
        assertTrue(patch.inspection.contains("2 个轮廓"))
        // Both disconnected regions stay independently fillable.
        val chunk=confirmed.single()
        val tags=chunk.data.contourEdges
        assertTrue(tags.size>80 && tags.size%2==0)
        assertTrue(tags.all { it in 0 until chunk.vertexCount })
        assertTrue(tags.any { chunk.getVertexPosition(it).x<0f })
        assertTrue(tags.any { chunk.getVertexPosition(it).x>.17f })
        assertNotSame(patch.chunk,chunk)
        assertTrue(chunk.pristine)
        assertTrue((0 until patch.chunk.vertexCount).map { patch.chunk.getVertexColorArgb(it) }.distinct().size>=8)
        assertTrue(patch.chunk.data.positions.contentEquals(chunk.data.positions))
        assertTrue(patch.chunk.data.indices.contentEquals(chunk.data.indices))
        val first=checkNotNull(at(0f))
        val red=PaintColor(.96f,.13f,.08f)
        engine.useMeasuredConnections(FillTopology.measuredRoom(confirmed))
        assertTrue(engine.paintSemanticAtHit(first.chunkId,first.semanticCategory,red,
            PaintOwner.PLAYER,first.faceIndex,true)>0)
        assertTrue((0 until chunk.vertexCount).any { chunk.getVertexColorArgb(it)==red.toArgbInt() })
        assertFalse((0 until chunk.vertexCount).any {
            chunk.getVertexPosition(it).x>.10f && chunk.getVertexColorArgb(it)==red.toArgbInt()
        })
    }

    @Test fun stableAimDoesNotCollectItsNeighboursAndAnEmptyDeskStaysEmpty() {
        val result=run(sweep(aim=0f))
        assertEquals(1,result.volume.components)
        assertTrue(checkNotNull(result.patch).computeBounds().second.x<.052f)
        assertNull(run(sweep(absent=true,noise=.007f)).patch)
        assertNull(run(sweep().take(3)).patch)
        val f=sweep().first()
        assertNull(run(List(7){ f }).patch)
    }

    @Test fun repeatedOffCentreAimCanRecoverANearbyItemAndRejectADistantOne() {
        val result=run(sweep(two=false,aim=.115f))
        assertEquals(1,result.volume.components)
        val bounds=checkNotNull(result.patch).computeBounds()
        assertEquals(0f,(bounds.first.x+bounds.second.x)/2,.009f)
        assertNull(run(sweep(two=false,aim=.30f)).patch)
    }

    @Test fun regularLocalAndTabletopLogsCannotBeConfused() {
        val result=run(sweep(two=false,aim=0f))
        fun stats(mode:DetailMode)=ScanReport.encode(result,DepthHint(mode=mode),1000L,true,true)
        assertTrue(stats(DetailMode.TARGET).contains(" mode=3 "))
        assertTrue(stats(DetailMode.ITEM).contains(" mode=5 "))
        assertTrue(stats(DetailMode.ITEM).contains(" gridMm=4 "))
        assertTrue(ScanSession.advice(result.copy(views=2)).contains("至少四个"))
    }

    @Test fun aReadyFourCentimetreSweepUsesTheSameGateInTheSolver() {
        val frames=sweep(two=false,aim=0f,compact=true)
        val burst=DepthBursts(mode=DetailMode.ITEM)
        frames.forEach { assertTrue(burst.push(it,it.pose,0)) }
        assertTrue(DepthHint(mode=DetailMode.ITEM,count=burst.count,translated=burst.translated).ready)
        assertTrue(frames.all { a -> frames.all { a.pose.eye.distanceSquaredTo(it.pose.eye)<.0025f } })
        assertNotNull(run(burst.snapshot()).patch)
    }

    // Synthetic locked room at the 55 mm spacing of the prior walk. The
    // smooth mound is deliberately higher than the foreground at its apex.
    private fun coarse(id:String=CrossViewDepth.ID,tag:SemanticCategory=SemanticCategory.TABLE,
                       high:Float=.052f,step:Float=.055f,offset:Float=0f,flat:Boolean=false):PaintableChunk {
        val n=11
        val p=FloatArray(n*n*3)
        val t=ArrayList<Int>()
        for(j in 0 until n*n) {
            val x=(j%n-5+offset)*step;val z=(j/n-5+offset)*step
            p[3*j]=x;p[3*j+1]=if(flat) high else high*exp(-(x*x+z*z)/.004f);p[3*j+2]=z
            if(j%n<n-1 && j/n<n-1) t.addAll(listOf(j,j+n,j+1,j+1,j+n,j+n+1))
        }
        val tri=t.toIntArray()
        return PaintableChunk(SpatialMeshChunkData(id,id,p,RealMeshSource.computeSmoothNormals(p,tri),tri,
            Array(n*n){tag},tag))
    }
    private fun anchored(item:ScanResult,room:PaintableChunk)=item.copy(
        room=listOf(room.data,checkNotNull(item.patch)),constrained=true,volume=item.volume.copy(relative=false))

    @Test fun guardedCorrectionExposesTheActualPaintMeshWithoutChangingAddresses() {
        val desk=coarse()
        val before=desk.data.positions.copyOf()
        val raw=anchored(run(sweep(two=false,aim=0f)),desk)
        val updated=ItemClearance.resolve(raw,true,::println)
        assertTrue(updated.refined>0)
        assertArrayEquals(before,desk.data.positions,0f)
        val focus=checkNotNull(ScanSession.prepare(updated,setOf(desk.id),listOf(desk.data)))
        assertTrue(focus.revises)
        assertTrue(focus.pins.containsKey(CrossViewDepth.ID))
        assertTrue(focus.pins.containsKey(focus.chunk.id))
        assertNull(focus.assemble(listOf(desk),false))
        assertNull(focus.assemble(listOf(coarse()),true))
        val next=checkNotNull(focus.assemble(listOf(desk),true))
        assertTrue(desk.data.indices.contentEquals(next.first().data.indices))
        val engine=VertexPaintEngine()
        val rays=ArrayList<Vec3f>()
        for(i in -4..4) for(j in -7..7) {
            if((i/4f).pow(2)+(j/7f).pow(2)<=1f) rays.add(Vec3f(i*.006f,.45f,j*.006f))
        }
        fun hits(data:List<PaintableChunk>):Int {
            engine.commitScan(data)
            return rays.count { engine.raycast(it,down)?.chunkId==next.last().id }
        }
        val pre=hits(listOf(desk,next.last()))
        val post=hits(next)
        println("analytic firstHits=$pre->$post rays=${rays.size} changed=${updated.refined}")
        assertTrue(pre<post)
        assertEquals(rays.size,post)
        assertEquals(desk.id,engine.raycast(Vec3f(.16f,.5f,0f),down)?.chunkId)
        desk.paintWholeChunk(PaintColor(.8f,.4f,.2f),PaintOwner.PLAYER)
        assertNull(focus.assemble(listOf(desk),true))
    }

    @Test fun sampleTheCoarseGridAtMultipleOffsetsAndObliqueAngles() {
        val item=run(sweep(two=false,aim=0f))
        val own=PaintableChunk(checkNotNull(item.patch).let {
            SpatialMeshChunkData("depth_focus_1","item",it.positions,it.normals,it.indices,it.vertexSemantics,it.primaryCategory)
        })
        val reference=VertexPaintEngine().also { it.commitScan(listOf(own)) }
        val rays=ArrayList<Pair<Vec3f,Vec3f>>()
        for(i in -4..4) for(j in -7..7) for(slope in listOf(-.42f,0f,.42f)) {
            val dir=Vec3f(slope,-1f,slope*.6f).normalized()
            val eye=Vec3f(i*.006f,.026f,j*.006f)-dir*.46f
            if(reference.raycast(eye,dir)!=null) rays.add(eye to dir)
        }
        val engine=VertexPaintEngine()
        var before=0;var after=0
        for(step in listOf(.04f,.055f,.07f)) for(offset in listOf(0f,.25f,.5f)) {
            val original=coarse(step=step,offset=offset)
            val adjusted=ItemClearance.resolve(anchored(item,original),true)
            fun hits(desk:PaintableChunk):Int {
                engine.commitScan(listOf(desk,own))
                return rays.count { (eye,dir) -> engine.raycast(eye,dir)?.chunkId==own.id }
            }
            val a=hits(original)
            val b=hits(PaintableChunk(adjusted.room.first()))
            println("analytic step=$step phase=$offset rays=${rays.size} hit=$a->$b moved=${adjusted.refined}")
            assertTrue(b>=a)
            before+=a;after+=b
        }
        println("analytic allAngles=$before->$after tested=${9*rays.size}")
        assertTrue(after>before)
    }

    @Test fun noRewritingProtectedPaintedUnanchoredOrUnrelatedSurfaces() {
        val item=run(sweep(two=false,aim=0f))
        for(desk in listOf(coarse("repair_1"),coarse("depth_focus_3"),coarse("plane_window",SemanticCategory.WINDOW),
            coarse("real_screen",SemanticCategory.SCREEN),coarse(high=.12f),coarse(step=.18f),coarse(flat=true))) {
            val result=ItemClearance.resolve(anchored(item,desk),true)
            assertSame(desk.data,result.room.first())
            assertTrue(result.volume.itemObstructed)
        }
        val desk=coarse()
        val raw=anchored(item,desk)
        val mask=TransientExclusion().apply {
            add(TransientExclusion.Box(Vec3f(-.01f,0f,-.01f),Vec3f(.01f,.065f,.01f)))
        }
        for(result in listOf(ItemClearance.resolve(raw,false),
            ItemClearance.resolve(raw,true,excluded=mask),
            ItemClearance.resolve(raw.copy(constrained=false),true),ItemClearance.resolve(raw.copy(volume=item.volume),true))) {
            assertSame(desk.data,result.room.first())
            assertTrue(result.volume.itemObstructed)
            assertTrue(checkNotNull(ScanSession.prepare(result,setOf(desk.id))).inspection.contains("遮挡"))
        }
        val flat=coarse(high=0f)
        val unchanged=ItemClearance.resolve(anchored(item,flat),true)
        assertSame(flat.data,unchanged.room.first())
        assertFalse(unchanged.volume.itemObstructed)
    }
}
