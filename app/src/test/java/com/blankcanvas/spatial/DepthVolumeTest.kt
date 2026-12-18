package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.mesh.SemanticCategory.*
import com.blankcanvas.spatial.core.scan.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class DepthVolumeTest {
    private val native=MeasuredRoom.native
    private val camera=MeasuredRoom.camera
    private fun run(frames:List<DepthFrame>,mode:DetailMode=DetailMode.ROOM,
                    veto:List<SpatialMeshChunkData> = emptyList(),allow:Boolean=true,
                    room:List<SpatialMeshChunkData> = native,additive:Boolean=false):ScanResult =
        DepthDetail.reconstruct(room,frames,allow,veto,mode,additive,report={println(it)})

    @Test fun aFullCaptureHasNoWraparoundAndKeepsFreeSpace() {
        val input=DepthBenchmark.frames(false,DepthBursts.MAX_VIEWS)
        val result=run(input)
        assertEquals(40,result.views)
        assertTrue(result.volume.connected>32)
        val mesh=checkNotNull(result.patch)
        val q=DepthBenchmark.measure(mesh,false)
        println("trial maximum=${result.views} $q")
        assertTrue(q.blocked==0 && q.hits*100>=q.tested*90 && q.p95Mm<15f)
    }

    @Test fun curvedFurnitureAndAnOpeningStayPaintableWithoutBecomingAFlatBoard() {
        for(cylinder in listOf(false,true)) {
            val result=run(DepthBenchmark.frames(cylinder),DetailMode.TARGET,additive=true)
            val patch=checkNotNull(result.patch)
            val metrics=DepthBenchmark.measure(patch,cylinder)
            println("trial cylinder=$cylinder $metrics")
            if(!cylinder) assertTrue(metrics.opening>=12)
            assertTrue(metrics.toString(),metrics.pass())
        }
    }

    @Test fun pairwiseDepthAlignmentReducesJitterButDoesNotMoveStableViews() {
        val frames=MeasuredRoom.views(7,noise=.002f)
        val stable=RoomAlignment.align(native,frames)
        assertSame(stable,RoomAlignment.refine(native,stable,TransientExclusion(),{},{println(it)}))
        val noisy=MeasuredRoom.jitter(frames)
        val start=RoomAlignment.align(native,noisy)
        assertTrue(start.constrained)
        val end=RoomAlignment.refine(native,start,TransientExclusion(),{},{println(it)})
        fun rms(r:AlignedRoom):Float {
            var total=0f
            for(i in frames.indices) {
                val a=frames[i].pose
                val b=r.views[i].frame.pose
                total+=a.eye.distanceSquaredTo(b.eye)+a.forward.distanceSquaredTo(b.forward)*4
            }
            return sqrt(total/frames.size)*1000
        }
        println("trial initialMm=${rms(start)} finalMm=${rms(end)}")
        assertTrue(rms(end)<rms(start)*.64f)
        assertTrue(end.checkP95Mm<=start.checkP95Mm)
        val patch=checkNotNull(run(noisy,DetailMode.TARGET,additive=true).patch)
        assertTrue(patch.vertexCount>=2100)
        assertSame(start.views.first().frame.pixels,end.views.first().frame.pixels)
        val unsupported=start.copy(constrained=false)
        assertSame(unsupported,RoomAlignment.refine(native,unsupported,TransientExclusion(),{},{}))
        val pair=start.copy(views=start.views.take(2))
        assertSame(pair,RoomAlignment.refine(native,pair,TransientExclusion(),{},{}))
    }

    @Test fun clipsFloorAndKeepsOccludedOpeningMask() {
        val ref=DepthReference(native,camera)
        val floor=ref.index(0f,-.8f)
        assertEquals(FLOOR,ref.label(floor))
        assertEquals(1.5f,ref.z(floor),.001f)
        assertTrue(ref.admits(0f,0f,1.65f,true))
        assertFalse(ref.admits(0f,0f,1.65f,false))
        assertFalse(ref.admits(0f,0f,3.30f,true))
        for(label in listOf(DOOR,WINDOW,OPENING)) {
            val covered=DepthReference(native+MeasuredRoom.back(3.45f,label,"plane_guard"),camera)
            assertEquals(WALL,covered.label(covered.index(0f,0f)))
            assertFalse(covered.admits(0f,0f,1.65f,true))
        }
    }

    @Test fun reconstructsMeasuredForegroundFromFiveViewsAndKeepsBoundaries() {
        val inputs=MeasuredRoom.views(noise=.004f)
        val original=inputs.map { it.pixels.clone() }
        val result=run(inputs)
        assertTrue(result.constrained)
        val mesh=checkNotNull(result.volume.patch)
        assertTrue(result.volume.connected>=4)
        assertTrue(mesh.vertexCount in 350..14600)
        assertTrue(mesh.triangleCount>750)
        val bounds=mesh.computeBounds()
        assertEquals(-.38f,bounds.first.x,.056f)
        assertEquals(.38f,bounds.second.x,.056f)
        assertEquals(-.29f,bounds.first.y,.055f)
        assertEquals(.29f,bounds.second.y,.055f)
        for(i in 0 until mesh.vertexCount) {
            assertEquals(-MeasuredRoom.RANGE,mesh.positions[i*3+2],.010f)
            assertTrue(mesh.normals[i*3+2]>.87f)
        }
        assertTrue(mesh.indices.all { it in 0 until mesh.vertexCount })
        assertTrue(mesh.vertexSemantics.all { it==OTHER })
        assertEquals(1,result.volume.components)
        inputs.forEachIndexed { i,it -> assertArrayEquals(original[i],it.pixels,0f) }
    }

    @Test fun correctsKnownWorldTranslationOnlyWithIndependentPlaneSupport() {
        val offset=Vec3f(.012f,-.016f,.047f)
        val frames=MeasuredRoom.views(offset=offset)
        val out=run(frames)
        assertTrue(out.constrained)
        assertTrue("correction ${out.correctionMm}",out.correctionMm in 44..56)
        assertTrue(out.checkMm in 0..5)
        val mesh=checkNotNull(out.patch)
        assertEquals(-MeasuredRoom.RANGE,mesh.computeBounds().first.z,.012f)
        val incomplete=run(frames,room=listOf(native.first()))
        assertFalse(incomplete.constrained)
        assertEquals(0,incomplete.correctionMm)
        assertNull(incomplete.patch)
    }

    @Test fun conflictsProtectedObjectsAndRepeatedViewsCannotMakeNewGeometry() {
        val views=MeasuredRoom.views()
        assertNull(run(views,allow=false).patch)
        assertNull(run(views.map { it.copy(referenceOnly=true) }).patch)
        assertNull(run(views.map { views.first().copy(pose=views.first().pose.copy(ms=it.pose.ms)) }).patch)
        assertNull(run(views,veto=listOf(MeasuredRoom.back(3.43f,WINDOW,"guard"))).patch)
        assertNull(run(views,room=native+MeasuredRoom.back(1.64f,BED)).patch)
        assertNull(run(MeasuredRoom.views(motion=true)).patch)
    }

    @Test fun localVolumeStopsAtSubjectAndNeverReplacesExistingInk() {
        val frames=MeasuredRoom.views(other=true)
        val all=run(frames)
        assertTrue(checkNotNull(all.patch).computeBounds().second.x>.94f)
        assertEquals(2,all.volume.components)
        val local=run(frames,DetailMode.TARGET,additive=true)
        assertTrue(local.volume.focus)
        assertTrue(local.volume.gridMm in 9..16)
        assertTrue(checkNotNull(local.patch).computeBounds().second.x<.43f)
        assertEquals(1,local.volume.components)
        native.indices.forEach { assertSame(native[it],local.room[it]) }
        assertNull(run(frames,DetailMode.TARGET,room=local.room,additive=true).patch)
    }

    @Test fun measuredNarrowStripAndNoSubject() {
        val result=run(MeasuredRoom.views(7,half=.023f),DetailMode.TARGET)
        val mesh=checkNotNull(result.patch)
        assertTrue(mesh.triangleCount>=18)
        val bounds=mesh.computeBounds()
        assertTrue(bounds.first.x>=-.043f && bounds.second.x<=.043f)
        assertTrue(bounds.second.y-bounds.first.y>.38f)
        assertNull(run(MeasuredRoom.views(5,half=-1f),DetailMode.TARGET).patch)
    }

    @Test fun radialAndFlippedProjectionAndNoFalseForegroundOnClearWalls() {
        val lens=DepthLens(64f,64f,radial=true,invertY=true)
        val frames=MeasuredRoom.views(lens=lens)
        val result=run(frames)
        val mesh=checkNotNull(result.patch)
        assertEquals(-MeasuredRoom.RANGE,mesh.computeBounds().first.z,.009f)
        assertNull(run(MeasuredRoom.views(half=-1f)).patch)
    }

    @Test fun independentConstraintsCanRecoverSmallBoresightRotation() {
        val offset=CameraCorrection(Vec3f(.016f,-.007f,.022f),Vec3f(.012f,-.013f,.006f))
        val frames=MeasuredRoom.views().map { it.copy(pose=offset.apply(it.pose)) }
        val result=run(frames)
        assertTrue(result.constrained)
        assertTrue("rotation ${result.rotationMdeg}",result.rotationMdeg in 750..1380)
        assertTrue(result.checkMm<=6)
        val mesh=checkNotNull(result.patch)
        assertEquals(-MeasuredRoom.RANGE,mesh.computeBounds().first.z,.012f)
        assertEquals(-MeasuredRoom.RANGE,mesh.computeBounds().second.z,.012f)
    }

    @Test fun temporaryExclusionsBlockThePersonAndKeepTheOtherSubject() {
        val frames=MeasuredRoom.views(other=true)
        val exclusion=TransientExclusion()
        val region=TransientExclusion.Bounds()
        region.include(-.39f,-.30f,-1.65f)
        region.include(.39f,.30f,-1.65f)
        repeat(3) { exclusion.add(region.box()) }
        assertEquals(1,exclusion.count)
        fun measure()=DepthDetail.reconstruct(native,frames,true,emptyList(),DetailMode.ROOM,
            exclusions=exclusion)
        val result=measure()
        assertTrue(result.constrained)
        val only=checkNotNull(result.patch)
        assertTrue(only.computeBounds().first.x>.72f)
        exclusion.add(null)
        assertFalse(exclusion.reliable)
        assertNull(measure().patch)
    }

    @Test fun threeIndependentDepthViewsCanOnlyMakeALocalPreviewWithoutWorldAnchors() {
        val v=SyntheticScan.pose.copy(ms=3340,eye=Vec3f(-.32f,-.07f,-.04f),
            forward=Vec3f(.21f,0f,-1f).normalized())
        val frames=listOf(SyntheticScan.pose,SyntheticScan.moved,v).map { SyntheticScan.sampleSurface(it) }
        val background=listOf(MeasuredRoom.back())
        val preview=run(frames,DetailMode.TARGET,room=background,additive=true)
        assertNotNull(preview.patch)
        assertTrue(preview.volume.relative)
        assertFalse(preview.constrained)
        assertTrue(checkNotNull(preview.patch).vertexCount in 600..14600)
        assertNull(run(frames,room=background).patch)
        assertNull(run(frames.take(2),DetailMode.TARGET,room=background,additive=true).patch)
        assertNull(run(frames,DetailMode.TARGET,room=background,additive=true,
            veto=listOf(MeasuredRoom.back(3.5f,WINDOW,"guard"))).patch)
        val invalid=frames.map { it.copy(pixels=frames.first().pixels) }
        assertNull(run(invalid,DetailMode.TARGET,room=background,additive=true).patch)
    }
}
