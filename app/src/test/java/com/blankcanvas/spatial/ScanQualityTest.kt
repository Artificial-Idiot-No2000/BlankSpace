package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.*
import com.blankcanvas.spatial.core.scan.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class ScanQualityTest {
    @Test fun convergenceAfterWakeDoesNotPinAnEarlyDepthMap() {
        val capture=DepthBursts()
        val initial=MeasuredRoom.views(1).first()
        val drift=floatArrayOf(.045f,.023f,.015f,.009f,.004f,.002f,.001f)
        for ((index,delta) in drift.withIndex()) {
            val p=initial.pose.copy(ms=initial.pose.ms+index*140L)
            val pixels=FloatArray(initial.pixels.size) { initial.pixels[it]+delta }
            capture.push(DepthFrame(p,pixels),p,6)
            if(index<4) assertEquals(0,capture.count)
        }
        val view=capture.snapshot().single()
        assertTrue(capture.settling>=2)
        assertTrue(view.pixels.count { it>0f }>19000)
        assertEquals(MeasuredRoom.RANGE,view.pixels[64*160+80],.006f)
    }

    @Test fun outAndBackMotionDuringReadIsRejectedAndClearedOnSuspend() {
        val history=PoseHistory()
        val base=SyntheticScan.pose.copy(ms=120)
        val end=base.copy(ms=170)
        history.record(base)
        history.record(base.copy(ms=150,eye=Vec3f(.056f,0f,0f)))
        history.record(end)
        assertFalse(history.still(124,171,base))
        history.record(null)
        history.record(end)
        assertTrue(history.still(174,199,end))
        assertFalse(history.still(311,360,end))
        assertFalse(history.still(175,485,end))
        assertFalse(DepthHint(enabled=true,count=3).ready)
        assertTrue(DepthHint(enabled=true,count=3,translated=2).ready)
    }

    @Test fun turnInPlaceDoesNotUnlockMultiViewOrDuplicateAReading() {
        val b=DepthBursts()
        val frames=MeasuredRoom.views()
        fun take(p:DepthPose,source:DepthFrame) {
            repeat(3) { i ->
                val shot=p.copy(ms=p.ms+110*i)
                val data=source.pixels.copyOf()
                data[20]=1.125f+p.ms*.0001f+i*.001f
                b.push(DepthFrame(shot,data),shot.copy(ms=shot.ms+4),5)
            }
        }
        val a=frames[0]
        take(a.pose,a)
        take(a.pose.copy(ms=1200,forward=Vec3f(.35f,0f,-1f).normalized()),a)
        assertEquals(2,b.count)
        assertEquals(0,b.translated)
        take(frames[1].pose.copy(ms=3200),frames[1])
        assertTrue(b.translated>=2)
    }

    @Test fun invalidAimAndVeryLongBaselineCannotMakePreviewReady() {
        val b=DepthBursts(target=true)
        val f=MeasuredRoom.views()
        fun observe(frame:DepthFrame,blank:Boolean) {
            repeat(3) { i ->
                val pose=frame.pose.copy(ms=frame.pose.ms+i*110L)
                val pixels=frame.pixels.copyOf()
                pixels[0]=frame.pose.ms*.00001f+i*.001f+.98f
                if(blank) for(y in 62..65) for(x in 78..81) pixels[y*160+x]=0f
                b.push(DepthFrame(pose,pixels),pose.copy(ms=pose.ms+8),8)
            }
        }
        observe(f[0],true)
        assertEquals(0,b.count)
        assertEquals(1,b.missedTarget)
        observe(f[1],false)
        observe(f[2].copy(pose=f[2].pose.copy(eye=Vec3f(-2f,0f,0f))),false)
        assertEquals(2,b.count)
        assertEquals(0,b.translated)
        observe(f[3],false)
        assertEquals(2,b.translated)
    }

    @Test fun extendingAScanKeepsItsFirstTargetAndRequiresANewViewBeforePreview() {
        val frames=MeasuredRoom.views()
        val prior=frames.take(2)
        val hint=DepthHint(true,2,mode=DetailMode.TARGET,translated=2)
        val seed=FocusSeed(hint,prior)
        val time=prior.last().pose.ms
        assertEquals(90000L,seed.lifetime(time))
        assertEquals(0L,seed.lifetime(time+90000L))
        assertEquals(0L,seed.lifetime(time-1))
        assertEquals(0L,FocusSeed(hint.copy(mode=DetailMode.ROOM),prior).lifetime(time))
        assertEquals(0L,FocusSeed(hint,List(DepthBursts.MAX_VIEWS){ frames[0] }).lifetime(time))
        val b=DepthBursts(prior,target=true)
        assertEquals(2,b.translated)
        assertTrue(b.covered(frames[0].pose))
        assertFalse(b.push(frames.first(),frames.first().pose,5))
        assertEquals(1,b.repeated)
        assertFalse(hint.copy(priorCount=2).ready)
        val next=frames[2]
        repeat(3) { i ->
            val pose=next.pose.copy(ms=next.pose.ms+i*110L)
            val pixels=next.pixels.copyOf()
            pixels[0]=1f+.002f*i
            b.push(DepthFrame(pose,pixels),pose.copy(ms=pose.ms+5),5)
        }
        assertTrue(hint.copy(priorCount=2,count=b.count).ready)
        assertSame(prior.first(),b.snapshot().first())
        assertEquals(3,b.translated)
    }

    @Test fun stereoCannotInventHolesCrossLayersOrOverrideCalibration() {
        val fx=265f;val fy=270f
        val matrix=floatArrayOf(fx,0f,320f,0f,fy,240f,0f,0f,1f)
        val uv=StereoPoints.sites()
        val points=FloatArray(StereoPoints.COUNT*3)
        for(i in 0 until StereoPoints.COUNT) {
            val dx=(uv[2*i]-320f)/fx
            val dy=(240f-uv[2*i+1])/fy
            val depth=if(dx<0f) 1.65f else 2.6f
            points[i*3]=dx*depth
            points[i*3+1]=-dy*depth
            points[i*3+2]=depth
        }
        val stereo=checkNotNull(StereoPoints.decode(matrix,points))
        assertEquals(StereoPoints.COUNT,stereo.valid)
        assertNull(StereoPoints.decode(FloatArray(9),points))
        assertNull(StereoPoints.decode(matrix,FloatArray(points.size){Float.NaN}))
        val layer=FloatArray(DepthFrame.COUNT) { i ->
            if (i%DepthFrame.W<80) 1.662f else 2.6f
        }
        layer[80*160+70]=0f
        layer[80*160+86]=-1.5f
        val before=layer.copyOf()
        assertTrue(stereo.corroborate(layer,DepthLens())>135)
        for(i in layer.indices) assertTrue(abs(layer[i]-before[i])<.0041f)
        assertEquals(0f,layer[80*160+70],0f)
        assertEquals(-1.5f,layer[80*160+86],0f)
        val mismatch=FloatArray(layer.size){1.0f}
        assertEquals(0,stereo.corroborate(mismatch,DepthLens()))
        assertTrue(mismatch.all { it==1f })
    }

    @Test fun privateJournalIsNumericBoundedAndRejectsUnstructuredFields() {
        val s=ScanReport.encode(ScanResult(MeasuredRoom.native,true,3),
            DepthHint(true,3,"private",stats=CaptureStats(reads=32)),532,true)
        assertTrue(s.contains("buildMs=532"))
        assertTrue(s.contains("reads=32"))
        assertFalse(s.contains("private") || s.contains("plane_back") || s.contains("Vec3f"))
        var result="invalid line\n"
        repeat(14) { result=ScanReport.append(result,s+" idTest="+it) }
        assertEquals(8,result.trim().lines().size)
        assertTrue(result.trim().lines().first().endsWith("idTest=6"))
        assertTrue(runCatching { ScanReport.append(result,"unknown=value") }.isFailure)
        val first=ScanReport.publish("",s,false)
        val second=ScanReport.publish(first,"$s trial=2",false)
        val saved=ScanReport.publish(second,s,true)
        assertTrue(saved.lines()[0].endsWith("applied=1"))
        assertTrue(saved.lines()[1].endsWith("applied=0"))
        assertEquals(saved,ScanReport.publish(saved,s,true))
    }

    @Test fun beforeDrawingRefineAnOccupiedSurfaceWithoutCreatingASecondLayer() {
        val engine=VertexPaintEngine()
        (MeasuredRoom.native+MeasuredRoom.coarseTarget()).forEach { engine.upsertChunk(it) }
        val before=engine.snapshotChunks()
        val room=before.map { it.data }
        val ids=before.map { it.id }.toSet()
        fun centre()=checkNotNull(engine.raycast(Vec3f.ZERO,Vec3f(0f,0f,-1f))).position.z
        val original=centre()
        val frames=MeasuredRoom.views()
        val result=DepthDetail.reconstruct(room,frames,true,emptyList(),DetailMode.TARGET,
            additive=true,reviseLocal=true)
        assertTrue("linked=${result.volume.connected} anchored=${result.constrained}",result.added>0)
        assertNull(result.patch)
        val preview=checkNotNull(ScanSession.prepare(result,ids,room))
        assertEquals("focus_preview",preview.chunk.id)
        assertTrue(preview.revises)
        assertEquals(result.room.sumOf { it.triangleCount }-room.sumOf { it.triangleCount },preview.receipt.faces)
        assertEquals(original,centre(),0f)
        assertNull(preview.assemble(before,false))
        val stale=before.map { if(it.id=="real_target") PaintableChunk(MeasuredRoom.coarseTarget()) else it }
        assertNull(preview.assemble(stale,true))
        val after=checkNotNull(preview.assemble(before,true))
        assertEquals(before.size,after.size)
        assertTrue(after.none { it.id==preview.chunk.id })
        for(i in before.indices) if(before[i].id!="real_target") assertSame(before[i],after[i])
        engine.commitScan(after)
        assertEquals(-MeasuredRoom.RANGE,centre(),.006f)
        assertEquals(-MeasuredRoom.RANGE-.04f,original,.001f)
        val protected=DepthDetail.reconstruct(room,frames,true,emptyList(),DetailMode.TARGET,additive=true)
        assertNull(ScanSession.prepare(protected,ids,room))
        assertEquals(room,protected.room)
        assertNull(ScanSession.prepare(result.copy(constrained=false),ids,room))
        assertNull(ScanSession.prepare(result.copy(volume=result.volume.copy(relative=true)),ids,room))
    }

    @Test fun independentPaintIslandsAndPreviewRetainTheOriginalRoom() {
        val result=DepthDetail.integrate(MeasuredRoom.native,MeasuredRoom.views(other=true),true)
        val engine=VertexPaintEngine()
        val wall=engine.upsertChunk(MeasuredRoom.native.first())
        val islands=engine.upsertChunk(checkNotNull(result.patch))
        val hit=checkNotNull(engine.raycast(Vec3f.ZERO,Vec3f(0f,0f,-1f)))
        assertEquals(islands.id,hit.chunkId)
        val changed=engine.paintSemanticAtHit(hit.chunkId,hit.semanticCategory,PaintColor(.3f,.84f,.57f),
            PaintOwner.PLAYER,hit.faceIndex,true)
        assertTrue(changed>25)
        assertTrue(wall.pristine)
        var unpainted=0
        for(i in 0 until islands.vertexCount) if(islands.data.positions[i*3]>.72f) {
            assertEquals(PaintOwner.UNPAINTED,islands.getOwner(i))
            unpainted++
        }
        assertTrue(unpainted>=30)
        val ray=Vec3f(.65f,0f,-MeasuredRoom.RANGE).normalized()
        assertEquals(wall.id,engine.raycast(Vec3f.ZERO,ray)?.chunkId)
        val more=DepthDetail.reconstruct(MeasuredRoom.native,MeasuredRoom.views(),true,emptyList(),
            DetailMode.TARGET,additive=true)
        val original=engine.snapshotChunks()
        val preview=checkNotNull(ScanSession.prepare(more,original.map { it.id }.toSet()))
        assertTrue(CrossViewDepth.isDepth(preview.chunk.id))
        assertEquals(original,engine.snapshotChunks())
        assertNull(ScanSession.prepare(more,(1..ScanSession.MAX_PATCHES).map { CrossViewDepth.LOCAL_PREFIX+it }.toSet()))
        val previous=RoomIdentity.key(original)
        engine.upsertPreparedChunk(preview.chunk)
        assertNotEquals(previous,RoomIdentity.key(engine.snapshotChunks()))
        assertTrue(engine.snapshotChunks().containsAll(original))
        assertEquals(changed, (0 until islands.vertexCount).count { islands.getOwner(it)==PaintOwner.PLAYER })
    }
}
