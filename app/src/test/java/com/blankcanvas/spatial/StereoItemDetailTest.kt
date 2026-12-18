package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.scan.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

/** Synthetic post-calibration observations to exercise the vetoes directly.
 * For end-to-end disparity/registration controls see synthetic.py. */
class StereoItemDetailTest {
    private val lens=DepthLens()
    private fun frames(raised:Boolean=true,stereoTop:Float=.032f,bridge:Boolean=false):List<DepthFrame> = List(7) { j ->
        val eye=Vec3f((j-3)*.032f,.51f,.13f)
        val forward=(Vec3f(0f,.030f,0f)-eye).normalized()
        val pose=DepthPose(180L*j,eye,forward,forward.cross(Vec3f.UP).cross(forward).normalized())
        fun intersect(u:Float,v:Float,item:Boolean,level:Float=.032f):Float {
            val dir=forward+pose.up*lens.dy(v)+pose.right*lens.dx(u)
            if(dir.y>-.20f) return 0f
            val t=(level-eye.y)/dir.y
            val top=eye+dir*t
            val on=abs(top.x)<.055f && abs(top.z)<.040f &&
                (!bridge || abs(top.x)>.006f || abs(top.z)<.009f)
            return if(item && on) t else -eye.y/dir.y
        }
        val native=FloatArray(160*128) { i -> intersect((i%160).toFloat(),(i/160).toFloat(),raised) }
        val dense=FloatArray(640*512)
        for(y in 190..325) for(x in 243..396) dense[y*640+x]=intersect((x+.5f)*.25f-.5f,(y+.5f)*.25f-.5f,true,stereoTop)
        val layer=StereoLayer(dense,136*154,1,1700,64,0,lens)
        DepthFrame(pose,native,layer=layer)
    }

    @Test fun denseReturnCannotInventAnObjectOrManufactureViews() {
        val desk=frames(false)
        assertNull(ItemScan.build(desk,lens,emptyList(),TransientExclusion()).patch)
        val f=frames()
        assertNull(ItemScan.build(List(7){f.first()},lens,emptyList(),TransientExclusion()).patch)
        assertNull(ItemScan.build(f.take(3),lens,emptyList(),TransientExclusion()).patch)
        val result=ItemScan.build(f,lens,emptyList(),TransientExclusion())
        assertNotNull(result.patch)
        assertEquals(7,result.connected)
        assertTrue(result.stereoSites>0)
    }

    @Test fun privacyGuardsAlsoApplyToDenseMeasurements() {
        val f=frames()
        val veto=TransientExclusion().apply { add(TransientExclusion.Box(Vec3f(-.075f,-.02f,-.085f),Vec3f(.075f,.08f,.085f))) }
        assertNull(ItemScan.build(f,lens,emptyList(),veto).patch)
        assertNull(ItemScan.build(f,lens,emptyList(),TransientExclusion().apply { add(null) }).patch)
        val p=floatArrayOf(-1f,.14f,-1f,-1f,.14f,1f,1f,.14f,1f,1f,.14f,-1f)
        val t=intArrayOf(0,1,2,2,3,0)
        val guard=SpatialMeshChunkData("plane_window","window",p,RealMeshSource.computeSmoothNormals(p,t),
            t,Array(4){SemanticCategory.WINDOW},SemanticCategory.WINDOW)
        assertNull(ItemScan.build(f,lens,listOf(guard),TransientExclusion()).patch)
    }

    @Test fun aMeasuredThinHandleIsNotAnAirGap() {
        val f=frames(bridge=true)
        for(view in listOf(f,f.map { it.copy(layer=null) })) {
            val result=ItemScan.build(view,lens,emptyList(),TransientExclusion())
            assertEquals(1,result.components)
            val p=checkNotNull(result.patch).positions
            assertTrue((p.indices step 6).any { abs(p[it])<.004f && abs(p[it+2])<.004f && p[it+1]>.025f })
        }
    }

    @Test fun denseCannotDisplaceACalibratedFlatTopByNineMillimetres() {
        // All seven stereo exposures agree with one another and the desk,
        // but their foreground heights contradict all native rays.
        val result=ItemScan.build(frames(stereoTop=.041f),lens,emptyList(),TransientExclusion())
        val xyz=checkNotNull(result.patch).positions
        var measured=0
        for(i in xyz.indices step 6) if(abs(xyz[i])<.037f && abs(xyz[i+2])<.022f) {
            assertEquals(.032f,xyz[i+1],.0002f)
            measured++
        }
        assertTrue(measured>100)
    }

    @Test fun fringeNeedsMultipleViewsAndNeverOverridesAFixedTarget() {
        fun count(n:Int,steady:Boolean=false,weak:Boolean=false):Int {
            val poses=List(n) { i ->
                val x=if(steady) 0f else .055f*i/(n-1)
                DepthPose(200L*i,Vec3f(x,.5f,.040f*i/(n-1)-.020f),Vec3f(0f,-1f,0f),Vec3f(0f,0f,-1f))
            }
            val side=161
            val selection=ItemSelection(Vec3f(0f,0f,0f),side,.004f,poses)
            val h=FloatArray(side*side)
            fun add(x:Int,low:Boolean) {
                val cells=IntArray(121) { (it/11+75)*side+x+it%11-5 }
                cells.forEachIndexed { j,k -> h[k]=if(low && j>65) .014f else .030f }
                selection.offer(cells,h,0f,0f,0f)
            }
            add(80,false)
            add(if(steady) 113 else 125,weak)
            return selection.choose {}.size
        }
        assertEquals(2,count(10))
        assertEquals(1,count(10,weak=true))
        assertEquals(1,count(7))
        assertEquals(1,count(10,steady=true))
    }

    @Test fun unusableLayerReproducesNativeGeometryExactly() {
        val f=frames()
        fun build(frames:List<DepthFrame>)=ItemScan.build(frames,lens,emptyList(),TransientExclusion())
        val expected=checkNotNull(build(f.map { it.copy(layer=null) }).patch)
        for(i in 0..2) {
            val filtered=if(i==2) f.mapIndexed { j,v -> if(j<2) v else v.copy(layer=null) } else f.map {
                val layer=checkNotNull(it.layer)
                val wrong=if(i==0) DepthLens(81f,74f) else lens
                val pixels=if(i==0) layer.depth else FloatArray(640*512){Float.NaN}
                it.copy(layer=StereoLayer(pixels,layer.samples,layer.checkMm,layer.anchorCount,64,0,wrong))
            }
            val out=build(filtered)
            assertEquals(0,out.stereoSites)
            val mesh=checkNotNull(out.patch)
            assertArrayEquals(expected.positions,mesh.positions,0f)
            assertArrayEquals(expected.indices,mesh.indices)
        }
    }
}