package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.VertexPaintEngine
import com.blankcanvas.spatial.core.scan.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*
import kotlin.random.Random

/** Analytic rays are test fixtures, never headset measurements. */
class WalkingScanTest {
    private val lens=DepthLens()
    private fun pose(i:Int,long:Boolean=false):DepthPose {
        val eye=if(long) Vec3f(i*.06f,1.2f,0f) else Vec3f((i-8)*.023f,.46f+.0006f*(i-8)*(i-8),.238f)
        val forward=if(long) Vec3f(0f,0f,-1f) else (Vec3f(0f,.032f,0f)-eye).normalized()
        val up=forward.cross(Vec3f(0f,1f,0f)).cross(forward).normalized()
        return DepthPose(120L*i,eye,forward,up)
    }

    // Closed elliptical body measuring 68 x 116 x 36 mm, on a flat desk.
    // Intersect rays analytically with the upper ellipsoid and desk.
    private fun desktop(occupied:Boolean=true,noise:Float=.0018f):List<DepthFrame> {
        val random=Random(12)
        return List(17) { j ->
            val p=pose(j)
            val data=FloatArray(DepthFrame.COUNT) { i ->
                val d=p.forward+p.right*lens.dx((i%160).toFloat())+p.up*lens.dy((i/160).toFloat())
                if(d.y>=-.15f) return@FloatArray 0f
                var depth=-p.eye.y/d.y
                if(occupied) {
                    fun scale(v:Vec3f)=Vec3f(v.x/.034f,v.y/.036f,v.z/.058f)
                    val o=scale(p.eye);val r=scale(d)
                    val b=o.dot(r);val disc=b*b-(o.lengthSquared()-1f)*r.lengthSquared()
                    if(disc>0) depth=min(depth,(-b-sqrt(disc))/r.lengthSquared())
                }
                if(random.nextFloat()<.035f) 0f else depth+noise*(random.nextFloat()*2-1)
            }
            DepthFrame(p,data)
        }
    }
    private fun solve(f:List<DepthFrame>,veto:List<SpatialMeshChunkData> = emptyList(),
                      e:TransientExclusion=TransientExclusion()) =
        DepthDetail.reconstruct(emptyList(),f,true,veto,DetailMode.ITEM,additive=true,
            exclusions=e,report={ if(it.startsWith("itemScan")) println(it) })

    @Test fun measuredItemHasOwnOutlineAndPaintTarget() {
        val samples=desktop()
        val result=solve(samples)
        val m=checkNotNull(result.patch)
        val (lo,hi)=m.computeBounds()
        println("item min=$lo max=$hi")
        assertTrue(hi.x-lo.x in .05f.. .08f)
        assertTrue(hi.z-lo.z in .09f.. .128f)
        assertTrue(hi.y-lo.y in .029f.. .043f)
        assertTrue(result.volume.relative)
        val patch=checkNotNull(ScanSession.prepare(result,emptySet()))
        assertTrue(patch.chunk.id.startsWith(CrossViewDepth.LOCAL_PREFIX))
        val engine=VertexPaintEngine()
        engine.upsertChunk(patch.chunk.data)
        val h=checkNotNull(engine.raycast(Vec3f(0f,.5f,0f),Vec3f(0f,-1f,0f)))
        assertEquals(.036f,h.position.y,.005f)
        assertNull(engine.raycast(Vec3f(.05f,.5f,0f),Vec3f(0f,-1f,0f)))
        assertTrue(m.positions.all { it.isFinite() })
        assertTrue(m.normals.all { it.isFinite() })
        assertTrue(m.indices.all { it in 0 until m.vertexCount })
        assertNull(patch.assemble(listOf(patch.chunk),true))
    }

    @Test fun insufficientDataDoesNotCreateStaticObject() {
        assertNull(solve(desktop(false)).patch)
        val data=desktop()
        assertNull(solve(List(10){data[0]}).patch)
        assertNull(solve(data.take(3)).patch)
        assertNull(solve(desktop(false).toMutableList().also { it[8]=data[8] }).patch)
        val mask=TransientExclusion()
        mask.add(TransientExclusion.Box(Vec3f(-.12f,-.12f,-.12f),Vec3f(.12f,.12f,.12f)))
        assertNull(solve(data,e=mask).patch)
        val p=floatArrayOf(-1f,.14f,-1f,-1f,.14f,1f,1f,.14f,1f,1f,.14f,-1f)
        val t=intArrayOf(0,1,2,2,3,0)
        val window=SpatialMeshChunkData("plane_window","window",p,RealMeshSource.computeSmoothNormals(p,t),
            t,Array(4){SemanticCategory.WINDOW},SemanticCategory.WINDOW)
        assertNull(solve(data,listOf(window)).patch)
    }

    @Test fun routeCanOutliveTheFrameBudgetAndRotationsDoNotUnlockFusion() {
        val scan=DepthBursts(mode=DetailMode.WALK)
        for(i in 0 until 340) {
            val f=DepthFrame(pose(i,true),FloatArray(DepthFrame.COUNT){ 1f+.0001f*i })
            scan.push(f,f.pose,0)
        }
        assertEquals(DepthBursts.WALK_LIMIT,scan.count)
        assertTrue(scan.snapshot().last().pose.eye.x>19f)
        assertFalse(scan.ready)
        assertTrue(scan.translated>=2)
        val onlyRotate=DepthBursts(mode=DetailMode.WALK)
        for(i in 0..10) {
            val p=pose(i).copy(eye=Vec3f.ZERO)
            onlyRotate.push(DepthFrame(p,FloatArray(DepthFrame.COUNT){ 1f+i*.001f }),p,0)
        }
        assertEquals(0,onlyRotate.translated)
        assertFalse(DepthHint(count=onlyRotate.count,mode=DetailMode.WALK,translated=onlyRotate.translated).ready)
    }

    @Test fun opticalChecksRejectBadScaleAndNeverDuplicateAView() {
        val frame=DepthFrame(pose(1),FloatArray(DepthFrame.COUNT){1.2f})
        val camera=StereoCamera(320f,320f,191.5f,143.5f)
        fun fit(d:Float)=StereoGeometry.align(frame,lens,camera,FloatArray(384*288){d})
        assertNull(fit(Float.NaN))
        assertNull(fit(2f))
        val ok=checkNotNull(fit(16f))
        assertEquals(60,ok.baselineMm)
        assertEquals(1.2f,ok.at(79.5f,63.5f),.001f)
        val single=frame.copy(layer=ok)
        assertNull(WalkVolume.build(listOf(single,single,single),lens,emptyList(),TransientExclusion()).patch)
        val pair=StereoPair(ByteArray(StereoPair.BYTES){1},ByteArray(StereoPair.BYTES){2},camera)
        StereoSolve.erase(listOf(frame.copy(rgb=pair)))
        assertTrue(pair.released && pair.left.all { it.toInt()==0 } && pair.right.all { it.toInt()==0 })
    }

    @Test fun pausingForTheCameraRefreshesTheLastPoseWithoutAnotherVote() {
        val scan=DepthBursts(mode=DetailMode.ITEM)
        val f=desktop().first()
        assertTrue(scan.push(f,f.pose,0))
        val stable=f.pose.copy(ms=f.pose.ms+320)
        assertFalse(scan.canRefresh(f.pose))
        assertFalse(scan.canRefresh(stable.copy(eye=stable.eye+Vec3f(.04f,0f,0f))))
        assertFalse(scan.canRefresh(stable.copy(ms=9000)))
        assertTrue(scan.canRefresh(stable))
        val pair=StereoPair(ByteArray(StereoPair.BYTES){1},ByteArray(StereoPair.BYTES){2},
            StereoCamera(320f,320f,191.5f,143.5f))
        scan.attachPair(pair,f.copy(pose=stable))
        assertEquals(1,scan.count)
        assertEquals(0,scan.translated)
        assertFalse(scan.canRefresh(stable.copy(ms=700)))
        assertSame(pair,scan.snapshot().single().rgb)
        StereoSolve.erase(scan.snapshot())
        assertTrue(scan.canRefresh(stable.copy(ms=700)))
    }

    @Test fun latePermissionAllowsFreshDepthButNeverAddsAStationaryVote() {
        val old=desktop().first()
        val scan=DepthBursts(mode=DetailMode.WALK)
        assertTrue(scan.push(old,old.pose,0))
        val fresh=old.copy(pose=old.pose.copy(ms=14_000L),pixels=old.pixels.copyOf())
        val enabled=13_500L
        assertFalse(scan.canRefresh(fresh.pose))
        assertTrue(scan.canRefresh(fresh.pose,enabled))
        assertFalse(scan.canRefresh(fresh.pose.copy(ms=enabled-1),enabled))
        assertFalse(scan.canRefresh(fresh.pose.copy(ms=enabled+8001),enabled))
        assertFalse(scan.canRefresh(fresh.pose.copy(eye=fresh.pose.eye+Vec3f(.02f,0f,0f)),enabled))
        val pair=StereoPair(ByteArray(StereoPair.BYTES){1},ByteArray(StereoPair.BYTES){2},
            StereoCamera(320f,320f,191.5f,143.5f))
        val far=fresh.copy(pixels=FloatArray(DepthFrame.COUNT){3f})
        assertFalse(scan.wantPair(fresh.pose.ms,far))
        assertTrue(runCatching { scan.attachPair(pair,far,enabled) }.isFailure)
        assertNull(scan.snapshot().single().rgb)
        scan.attachPair(pair,fresh,enabled)
        assertSame(fresh.pixels,scan.snapshot().single().pixels)
        assertSame(pair,scan.snapshot().single().rgb)
        assertEquals(0,scan.translated)
        StereoSolve.erase(scan.snapshot())
    }

    @Test fun nearHintAndCaptureUseTheSameCentralSupportThreshold() {
        val walk=DepthBursts(mode=DetailMode.WALK)
        val item=DepthBursts(mode=DetailMode.ITEM)
        val pixels=FloatArray(DepthFrame.COUNT){3.1f}
        val frame=DepthFrame(pose(0),pixels)
        for(i in 0 until 54) pixels[(42+i/29*2)*160+51+i%29*2]=1.3f
        assertFalse(walk.nearForStereo(frame))
        pixels[44*160+101]=1.3f
        assertTrue(walk.nearForStereo(frame))
        assertFalse(item.nearForStereo(frame))
        assertTrue(item.nearForStereo(frame.copy(pixels=FloatArray(DepthFrame.COUNT){.6f})))
    }

    @Test fun roomCalibrationRunsBeforeStereoAndTheFinalVolumeReadsItsSamples() {
        // The Space Pro room picked 57/57 instead of the default 57.05/64.
        // This generated fixture only checks the wiring, not camera accuracy.
        val calibrated=DepthLens(57f,57f)
        val frames=MeasuredRoom.views(count=7,half=.48f,lens=calibrated,noise=0f)
        val cam=StereoCamera(407f,407f,191.5f,143.5f)
        val log=mutableListOf<String>()
        var prepared=0
        val result=WalkScan.reconstruct(MeasuredRoom.native,frames,true,emptyList(),DetailMode.WALK,
            false,{},TransientExclusion(),{ log.add(it) }) { input,selected ->
            assertEquals(calibrated,selected)
            prepared++
            input.mapIndexed { index,f ->
                if(index>0) f else {
                    val disp=FloatArray(384*288) { i ->
                        val x=(DepthFrame.CX+(i%384-cam.cx)*calibrated.fx/cam.fx).roundToInt()
                        val y=(DepthFrame.CY+(i/384-cam.cy)*calibrated.fy/cam.fy).roundToInt()
                        cam.fx*.064f/f.pixels[y*160+x]
                    }
                    val layer=checkNotNull(StereoGeometry.align(f,selected,cam,disp))
                    assertEquals(calibrated,layer.lens)
                    f.copy(layer=layer)
                }
            }
        }
        assertEquals(1,prepared)
        assertNotNull(log.joinToString(),result.patch)
        assertTrue(log.joinToString(),result.volume.stereoSites>0)
        assertTrue(log.last { it.startsWith("walkVolume") }.substringAfter("stereoReads=").toInt()>0)
        val wrong=checkNotNull(StereoGeometry.align(
            DepthFrame(pose(0),FloatArray(DepthFrame.COUNT){1.2f}),lens,cam,FloatArray(384*288){20f}))
        val mismatch=WalkVolume.build(frames.map { it.copy(layer=wrong) },calibrated,
            emptyList(),TransientExclusion())
        assertNotNull(mismatch.patch)
        assertEquals(0,mismatch.stereoSites)
    }

    @Test fun aDeskEdgeAloneAndUnreliableExclusionsMustNotGenerateAnItem() {
        val data=desktop(false)
        val raised=data.map { f ->
            val p=f.pose
            val z=f.pixels.copyOf()
            for(i in z.indices) {
                val ray=p.forward+p.right*lens.dx((i%160).toFloat())+p.up*lens.dy((i/160).toFloat())
                if(ray.y>=-.16f || z[i]==0f) continue
                val range=(.035f-p.eye.y)/ray.y
                val at=p.eye+ray*range
                if(abs(at.x)<.045f) z[i]=range
            }
            f.copy(pixels=z)
        }
        assertNull(solve(raised).patch)
        val invalid=TransientExclusion().apply { add(null) }
        assertNull(solve(desktop(),e=invalid).patch)
    }

    @Test fun aWalkingRoomNeedsAReferenceAndNeverSuppressesProtectedOpenings() {
        val f=desktop()
        assertNull(DepthDetail.reconstruct(emptyList(),f,true,emptyList(),DetailMode.WALK).patch)
        val p=floatArrayOf(-1f,.14f,-1f,-1f,.14f,1f,1f,.14f,1f,1f,.14f,-1f)
        val t=intArrayOf(0,1,2,2,3,0)
        val glass=SpatialMeshChunkData("plane_window","window",p,RealMeshSource.computeSmoothNormals(p,t),
            t,Array(4){SemanticCategory.WINDOW},SemanticCategory.WINDOW)
        val result=DepthDetail.reconstruct(listOf(glass),f,true,listOf(glass),DetailMode.WALK)
        assertNull(result.patch)
        assertSame(glass,result.room.single())
    }
}
