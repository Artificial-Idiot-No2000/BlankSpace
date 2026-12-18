package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.scan.*
import kotlin.math.*
import org.junit.Test
import org.junit.Assert.*

class StereoAlignmentTest {
    private val pose=DepthPose(0,Vec3f.ZERO,Vec3f(0f,0f,-1f),Vec3f(0f,1f,0f))
    private val lens=DepthLens(57f,57f)
    private val camera=StereoCamera(407f,407f,191.5f,143.5f)
    private fun surface(x:Float,y:Float,mixed:Boolean):Float {
        if(mixed && abs(y-.35f*x)>7f) return 3.06f+.001f*x
        return .68f+.056f*sin(.47f*x)+.059f*sin(.47f*y)
    }
    private fun scene(mixed:Boolean,dx:Float=0f,dy:Float=0f,optics:DepthLens=lens,
                      wallNoise:Float=.64f):Pair<DepthFrame,FloatArray> {
        val pixels=FloatArray(DepthFrame.COUNT) { i ->
            surface(i%160-79.5f,i/160-63.5f,mixed)
        }
        val random=kotlin.random.Random(618)
        val d=FloatArray(384*288) { i ->
            val x=(i%384-camera.cx)/camera.fx
            val y=(i/384-camera.cy)/camera.fy
            var z=.68f
            repeat(8) { z=surface((x+dx/z)*optics.fx,(y+dy/z)*optics.fy,mixed) }
            camera.fx*.066f/z+(2f*random.nextFloat()-1f)*(if(z>2.4f)wallNoise else .03f)
        }
        return DepthFrame(pose,pixels) to d
    }

    @Test fun jointOffsetsRequireTheCorrectLensAndMeasuredSupport() {
        val (frame,d)=scene(false,-.032f,.016f)
        val log=mutableListOf<String>()
        val fit=checkNotNull(StereoGeometry.diagnose(frame,lens,camera,d){log.add(it)})
        assertEquals(-32,fit.offsetMm)
        assertEquals(66,fit.baselineMm)
        assertTrue(fit.checkMm<=2 && fit.samples>20_000)
        assertTrue(log.last().contains("dyMm=16"))
        assertTrue(log.last().contains("result=ok"))
        assertTrue(fit.depth.contentEquals(StereoGeometry.align(frame,lens,camera,d)?.depth))
        assertNull(StereoGeometry.align(frame,lens.copy(invertY=true),camera,d))
        assertNull(StereoGeometry.align(frame,DepthLens(),camera,d))
        for(i in fit.depth.indices) {
            val z=fit.depth[i]
            if(z==0f) continue
            val u=(i%640+.5f)/4f-80f
            val v=(i/640+.5f)/4f-64f
            assertEquals(surface(u,v,false),z,.012f)
        }
    }

    @Test fun aNoisyWallDoesNotOutvoteVerifiedForeground() {
        val (frame,d)=scene(true)
        val log=mutableListOf<String>()
        val fit=checkNotNull(StereoGeometry.diagnose(frame,lens,camera,d){log.add(it)})
        assertTrue(log.first().contains("result=inliers"))
        assertEquals(1,log.count { it.contains("focus=true") })
        assertTrue(log.any { it.contains("focus=true") && it.contains("result=ok") })
        assertTrue(fit.samples>8_000 && fit.anchorCount>=97 && fit.checkMm<=2)
        assertTrue(fit.depth.all { it==0f || it in .55f.. .81f })
        assertNull(StereoGeometry.align(frame,DepthLens(),camera,d))
        assertNull(StereoGeometry.align(frame,lens.copy(invertY=true),camera,d))
        // A wholly contradictory remote disparity must not be ignored.
        for(i in d.indices) if(d[i]<15f) d[i]*=1.8f
        assertNull(StereoGeometry.align(frame,lens,camera,d))
    }

    @Test fun conflictingRoomCalibrationIsRejectedWithoutSwappingLenses() {
        for(actual in listOf(lens,DepthLens())) for(noise in listOf(.055f,.64f)) {
            val (frame,d)=scene(true,optics=actual,wallNoise=noise)
            val other=if(actual==lens) DepthLens() else lens
            val fit=checkNotNull(StereoGeometry.align(frame,actual,camera,d))
            assertEquals(actual,fit.lens)
            val log=mutableListOf<String>()
            assertNull(StereoGeometry.diagnose(frame,other,camera,d){log.add(it)})
            assertTrue(log.last().contains("result=lensConflict") || log.last().contains("result=noFit"))
        }
    }

    @Test fun sparseAndInvalidDepthNeverContributeAnchors() {
        val frame=DepthFrame(pose,FloatArray(160*128) { i -> if(i%2==0) 1f else Float.NaN })
        val d=FloatArray(384*288){camera.fx*.066f}
        val log=mutableListOf<String>()
        assertNull(StereoGeometry.diagnose(frame,lens,camera,d){log.add(it)})
        assertTrue(log.first().contains("smooth=0"))
        assertTrue(log.last().contains("result=noFit"))
        assertNull(StereoGeometry.align(frame,lens,camera,FloatArray(1)))
        val close=frame.copy(pixels=FloatArray(160*128){1f})
        assertNull(StereoGeometry.align(close,lens,camera,FloatArray(d.size){-d[it]}))
        assertNull(StereoGeometry.align(close,lens,camera,FloatArray(d.size){Float.NaN}))
        assertNull(StereoGeometry.align(close,lens.copy(fx=Float.NaN),camera,d))
        val mirror=StereoCamera(407f,407f,191.5f,143.5f,floatArrayOf(-1f,0f,0f,0f,1f,0f,0f,0f,1f))
        assertNull(StereoGeometry.diagnose(close,lens,mirror,d){log.add(it)})
        assertTrue(log.last().contains("result=rotation"))
    }

    @Test fun aPerfectButRemoteWallStillCreatesNoLayer() {
        val frame=DepthFrame(pose,FloatArray(160*128){3.08f})
        val d=FloatArray(384*288){camera.fx*.066f/3.08f}
        val log=mutableListOf<String>()
        assertNull(StereoGeometry.diagnose(frame,lens,camera,d){log.add(it)})
        assertTrue(log.first().contains("near2400=0"))
        assertTrue(log.last().contains("sites=0 result=sites"))
    }
}
