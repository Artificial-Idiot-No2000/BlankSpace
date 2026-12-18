package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.Vec3f
import kotlin.math.abs
import com.blankcanvas.spatial.core.scan.*
import org.junit.Assert.*
import org.junit.Test

/** Independent random seeds. Values describe residual error in a depth image
 * after acquisition, not an estimate of the physical sensor's accuracy. */
class DepthRobustnessTest {
    @Test fun noisyFramesCannotFillAnInvalidRayOrEditGuardedSamples() {
        val plane=FloatArray(DepthFrame.COUNT){ 1.55f }
        assertFalse(DepthDenoise.noisy(plane))
        val rng=java.util.Random(1929)
        val noisy=FloatArray(DepthFrame.COUNT){ i ->
            when {
                i%19==0 -> 0f
                i%13==0 -> -1.45f
                else -> 1.55f+(rng.nextFloat()-.5f)*.054f
            }
        }
        val original=noisy.copyOf()
        assertTrue(DepthDenoise.noisy(noisy))
        DepthDenoise.filter(noisy)
        var before=0f;var after=0f
        for(i in noisy.indices) {
            if(original[i]<=0f) assertEquals(original[i],noisy[i],0f)
            else {
                before+=abs(original[i]-1.55f)
                after+=abs(noisy[i]-1.55f)
            }
        }
        assertTrue(after<before*.72f)
    }

    @Test fun secondSetOfViewsAndRandomSeedsDoesNotCloseTheSlot() {
        val rig=CameraCorrection(Vec3f(-.018f,.011f,-.022f),Vec3f(.006f,-.005f,.003f))
        var hits=0;var total=0
        for(seed in longArrayOf(263101,376315,931607)) {
            for(d in floatArrayOf(1.20f,2.00f)) for(round in listOf(false,true)) {
                val frames=DepthBenchmark.frames(round,8,d,.17f,.022f,seed).map {
                    it.copy(pose=rig.apply(it.pose))
                }
                val result=DepthDetail.reconstruct(MeasuredRoom.native,frames,true,emptyList(),
                    DetailMode.TARGET,additive=true)
                val m=DepthBenchmark.measure(checkNotNull(result.patch),round,d)
                println("extra seed=$seed mm=${(d*1000).toInt()} round=$round hits=${m.hits} tested=${m.tested} "+
                    "p95Mm=${m.p95Mm} blocked=${m.blocked} opening=${m.opening}")
                assertEquals(0,m.blocked)
                assertTrue(m.p95Mm<26f)
                hits+=m.hits
                total+=m.tested
            }
        }
        println("extraAll hits=$hits tested=$total")
        assertTrue(hits*100>=total*80)
    }

    @Test fun noisyDisappearingForegroundStillLeavesFreeSpace() {
        val moving=DepthBenchmark.frames(false,8,1.55f,.18f,.025f,66794)
        val static=MeasuredRoom.views(8,half=-1f,noise=.01f)
        val frames=moving.take(5)+static.drop(5)
        val result=DepthDetail.reconstruct(MeasuredRoom.native,frames,true,emptyList(),
            DetailMode.TARGET,additive=true)
        assertTrue(result.volume.connected>=6)
        assertNull(result.patch)
    }

    @Test fun analyticSurfacesAcrossRangesAndDegradedInputs() {
        val bias=CameraCorrection(Vec3f(.014f,-.008f,.027f),Vec3f(-.004f,.0065f,.0015f))
        for(level in 0..2) {
            val missing=floatArrayOf(.035f,.095f,.21f)[level]
            val noise=floatArrayOf(.006f,.013f,.026f)[level]
            for(front in floatArrayOf(.95f,1.55f,2.45f)) for(cylinder in listOf(false,true)) {
                val name=if(cylinder) "round" else "slot"
                val seed=3887L+level*901L+(front*100).toLong()+(if(cylinder) 1L else 0L)
                val frames=DepthBenchmark.frames(cylinder,6,front,missing,noise,seed).map {
                    it.copy(pose=bias.apply(it.pose))
                }
                val result=DepthDetail.reconstruct(MeasuredRoom.native,frames,true,emptyList(),
                    DetailMode.TARGET,additive=true)
                val m=result.patch?.let { DepthBenchmark.measure(it,cylinder,front) }
                println("range level=$level mm=${(front*1000).toInt()} shape=$name "+
                    "linked=${result.volume.connected} anchored=${result.constrained} shift=${result.correctionMm} "+
                    "hits=${m?.hits ?: 0} tested=${m?.tested ?: if(cylinder) 187 else 142} "+
                    "p95Mm=${m?.p95Mm ?: -1f} blocked=${m?.blocked ?: 0} opening=${m?.opening ?: 0}")
                if(m!=null) {
                    assertEquals("No invented canvas across the opening",0,m.blocked)
                    assertTrue(m.p95Mm<50f)
                }
                val minCoverage=intArrayOf(85,85,60)[level]
                assertNotNull(m)
                assertTrue(checkNotNull(m).hits*100>=m.tested*minCoverage && m.p95Mm<20f)
            }
        }
    }
}
