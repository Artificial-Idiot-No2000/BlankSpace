package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.mesh.SemanticCategory.*
import com.blankcanvas.spatial.core.paint.PaintAreaStats
import com.blankcanvas.spatial.core.scan.*
import com.blankcanvas.spatial.SyntheticScan.calibrated
import com.blankcanvas.spatial.SyntheticScan.moved
import com.blankcanvas.spatial.SyntheticScan.sampleSurface
import com.blankcanvas.spatial.SyntheticScan.surface
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class PrecisionScanTest {
    private val pose=SyntheticScan.pose
    private fun grid(id:String="real_wall", category:SemanticCategory=WALL, n:Int=5,
                     geometry:(Float,Float)->Vec3f={x,y->Vec3f(x,y,-2f)}):SpatialMeshChunkData {
        val p=FloatArray(n*n*3)
        val t=IntArray((n-1)*(n-1)*6)
        var k=0
        for(y in 0 until n) for(x in 0 until n) {
            val v=y*n+x
            val a=geometry(2f*x/(n-1)-1f,2f*y/(n-1)-1f)
            p[v*3]=a.x;p[v*3+1]=a.y;p[v*3+2]=a.z
            if(x+1<n && y+1<n) {
                t[k++]=v;t[k++]=v+1;t[k++]=v+n
                t[k++]=v+1;t[k++]=v+n+1;t[k++]=v+n
            }
        }
        return SpatialMeshChunkData(id,id,p,RealMeshSource.computeSmoothNormals(p,t),t,
            Array(n*n){category},category)
    }

    @Test fun planePreviewNeverCountsAsACompleteMeshAndTallWallsDoNotCountAsFloors() {
        val g=ScanGuideTracker()
        val stats=PaintAreaStats(chunkCount=5)
        g.reset(100)
        val preview=grid("plane_0"){x,y->Vec3f(x*2,y*2,-1f)}
        g.recordScannedChunk(preview,Vec3f.ZERO)
        val before=g.buildState(stats,true,2000)
        assertTrue(before.planesOnly)
        assertFalse(before.isReadyToLock)
        assertFalse(before.scannedFloor || before.scannedCeiling)
        g.removeSource("plane_0")
        val empty=g.buildState(stats,true,3000)
        assertEquals(0f,empty.progress,0f)
        assertTrue(empty.discoveredCategories.isEmpty())
        g.recordScannedChunk(grid("real_1",FLOOR){x,y->Vec3f(x,-1.5f,y)},Vec3f.ZERO)
        val floor=g.buildState(stats,true)
        assertFalse(floor.planesOnly)
        assertTrue(floor.scannedFloor)
        val wall=grid("real_1")
        g.recordScannedChunk(wall,Vec3f.ZERO)
        val replaced=g.buildState(stats,true)
        assertFalse(replaced.scannedFloor)
        repeat(20) { g.recordScannedChunk(wall,Vec3f.ZERO) }
        assertEquals(replaced.progress,g.buildState(stats,true).progress,0f)
        assertEquals(setOf(WALL),g.buildState(stats,true).discoveredCategories)
    }

    @Test fun rejectMalformedOrNonplanarPlaneAndDoNotCrossItsPolygon() {
        val points=listOf(Vec3f(-1f,-1f,-2f),Vec3f(1f,-1f,-2f),Vec3f(-1f,1f,-2f),Vec3f(1f,1f,-2f))
        assertNull(PlaneEvidence.measured(WALL,points,intArrayOf(0,1,8)))
        assertNull(PlaneEvidence.measured(WALL,points+Vec3f(0f,0f,-1f),intArrayOf(0,1,2,2,1,4)))
        val triangle=PlaneEvidence.measured(WALL,points,intArrayOf(0,1,2))!!
        assertFalse(triangle.contains(Vec3f(.6f,.6f,-2f)))
        assertTrue(triangle.contains(Vec3f(-.25f,0f,-2f)))
    }

    @Test fun measuredWallCorrectsShallowNoiseWithoutChangingTopologyOrOriginal() {
        val m=grid { x,y -> Vec3f(x,y,-1.992f+sin(7f*x)*cos(4f*y)*.007f) }
        val before=m.positions.copyOf()
        val reference=PlaneEvidence.measured(WALL,listOf(
            Vec3f(-1f,-1f,-2f),Vec3f(1f,-1f,-2f),Vec3f(-1f,1f,-2f),Vec3f(1f,1f,-2f)
        ),intArrayOf(0,1,2,1,3,2))!!
        val fitted=StructuralFit.apply(listOf(m), listOf(reference)).single()
        assertArrayEquals(before,m.positions,0f)
        assertSame(m.indices,fitted.indices)
        assertSame(m.vertexSemantics,fitted.vertexSemantics)
        for(i in 2 until before.size step 3) assertTrue(abs(fitted.positions[i]+2f)<.0021f)
        val unknown=grid(category=OTHER){ x,y->Vec3f(x,y,-2f+x*.009f)}
        assertSame(unknown,StructuralFit.apply(listOf(unknown),listOf(reference)).single())
    }

    @Test fun noFlatteningRampsCurtainsDoorSeamsOrSeparateLevels() {
        val slope=grid(category=FLOOR){ x,z -> Vec3f(x,-1f+x*.1f,z) }
        val soft=grid(category=CURTAIN){ x,y -> Vec3f(x,y,-1.5f+sin(x)*.008f) }
        val fitted=StructuralFit.apply(listOf(slope,soft))
        assertSame(slope,fitted[0])
        assertSame(soft,fitted[1])
        val mixed=grid{ x,y->Vec3f(x,y,-2f+cos(x*5f)*.009f) }
        mixed.vertexSemantics[12]=DOOR
        val r=StructuralFit.apply(listOf(mixed)).single()
        for(i in listOf(7,8,11,12,13,16,17)) {
            assertEquals(mixed.positions[i*3+2],r.positions[i*3+2],0f)
        }
        val lower=grid("real_low",TABLE){x,y->Vec3f(x,-.78f,y)}
        val upper=grid("real_high",TABLE){x,y->Vec3f(x,-.75f,y)}
        val tables=StructuralFit.apply(listOf(lower,upper))
        assertSame(lower,tables[0]);assertSame(upper,tables[1])
    }

    private fun rangeImage(offset:Float=0f)=FloatArray(DepthFrame.COUNT){ 1.6f+(it%160)*.002f+offset }

    @Test fun duplicatesMotionAndStaleReadbacksDoNotProduceNewViews() {
        val b=DepthBursts()
        fun sample(ms:Long,off:Float,end:DepthPose=pose.copy(ms=ms+6),duration:Long=5):Boolean =
            b.push(DepthFrame(pose.copy(ms=ms),rangeImage(off)),end,duration)
        repeat(4){ assertFalse(sample(100L*it,0f)) }
        assertEquals(3,b.repeated)
        assertFalse(sample(500,.001f,pose.copy(ms=512,eye=Vec3f(.2f,0f,0f))))
        assertFalse(sample(600,.002f,duration=700))
        assertEquals(0,b.count)
        assertFalse(sample(700,.003f))
        assertFalse(sample(800,.004f))
        assertTrue(sample(900,.005f))
        assertEquals(1,b.count)
        assertEquals(1.604f,b.snapshot()[0].pixels[0],.00001f)
        assertFalse(sample(1100,.006f))
        assertFalse(DepthPose(2,Vec3f.ZERO,Vec3f.UP,Vec3f.UP).valid())
    }

    @Test fun interruptedSensorRequiresSamePoseAndAgreementAcrossTheView() {
        fun resume(delta:Float=0f, moved:Boolean=false, duration:Long=23000):Int {
            val b=DepthBursts()
            val times=longArrayOf(0,11300,duration)
            for ((i,ms) in times.withIndex()) {
                val p=pose.copy(ms=ms,eye=Vec3f(if(i==0) 0f else delta,0f,0f))
                val a=rangeImage(.002f*i)
                if (moved && i==2) a.fill(.81f,0,a.size/3)
                b.push(DepthFrame(p,a),p,5)
                b.pause()
            }
            assertEquals(b.reconciled,b.count)
            return b.count
        }
        assertEquals(1,resume(.002f))
        assertEquals(0,resume(.008f))
        assertEquals(0,resume(moved=true))
        assertEquals(0,resume(duration=33000))
    }

    @Test fun untrackedFramesCanOnlyVetoPixelsAndNeverAddIndependentGeometry() {
        // A stable edge in a wide view, with an inconsistent foreground sample.
        fun pixels(delta:Float)=FloatArray(DepthFrame.COUNT){ (if (it%160<80) 1.2f else 2.1f)+delta }
        val guard=DepthContinuity()
        val current=pixels(.002f)
        guard.read(0,pixels(0f).apply { this[140]=.44f },null)
        guard.read(480,pixels(.004f),null)
        assertNull(guard.pending)
        guard.read(1300,current,pose.copy(ms=1298))
        val candidate=checkNotNull(guard.pending)
        assertTrue(candidate.referenceOnly)
        assertEquals(current[32],candidate.pixels[32],0f)
        assertEquals(0f,candidate.pixels[140],0f)
        assertEquals(1298L,candidate.pose.ms)
        guard.clear()
        guard.read(1400,current,null)
        guard.read(1800,current,null)
        guard.read(2600,current,pose.copy(ms=2599))
        assertNull(guard.pending)
        guard.clear()
        guard.read(0,pixels(0f),null)
        guard.read(240,pixels(.001f),null)
        guard.read(32000,current,pose.copy(ms=31999))
        assertNull(guard.pending)
        guard.clear()
        guard.read(0,pixels(0f),null)
        guard.read(200,pixels(.001f),null)
        guard.read(550,current,pose.copy(ms=100))
        assertNull(guard.pending)
        guard.read(620,pixels(.55f),pose.copy(ms=618))
        assertNull(guard.pending)
    }

    @Test fun stableBurstFiltersMissingReturnsAndEdges() {
        val b=DepthBursts()
        repeat(3){k->
            val f=rangeImage(.001f*k)
            if(k==1) { f[0]=Float.NaN; f[1]=0f; f[2]=4.2f }
            val p=pose.copy(ms=100L*k)
            b.push(DepthFrame(p,f),p,9)
        }
        val combined=b.snapshot().single()
        for (i in 0..2) assertEquals(0f,combined.pixels[i],0f)
        assertTrue(combined.pixels[3]>1f)
    }

    @Test fun rangeProjectionDistinguishesAxialAndRadialAndRejectsFlatMismatchedDepth() {
        val room=listOf(grid {x,y->Vec3f(x*3f,y*2f,-2f)})
        val reference=DepthReference(room,pose)
        val lens=DepthLens(radial=true)
        val raw=FloatArray(DepthFrame.COUNT) {i->
            2f/lens.axial((i%160).toFloat(),(i/160).toFloat(),1f)
        }
        val measured=DepthRegistration.register(DepthFrame(pose,raw),reference)
        assertTrue(measured.summary(),measured.enough)
        assertTrue(measured.lens.radial)
        assertTrue(measured.medianMm<=1)
        val wrong=DepthRegistration.register(DepthFrame(pose,FloatArray(raw.size){.7f}),reference)
        assertFalse(wrong.enough)
        val noGlass=DepthReference(listOf(grid(category=WINDOW)),pose)
        assertFalse(DepthRegistration.register(DepthFrame(pose,raw),noGlass).enough)
    }

    @Test fun directDepthSurfaceWindingAndProjectionPreserveRealOpenings() {
        for(invert in listOf(false,true)) {
            val l=DepthLens(invertY=invert)
            val values=FloatArray(DepthFrame.COUNT){ i->
                val x=i%DepthFrame.W
                when { x in 78..85 -> 0f; x<112 -> 1.3f; else -> 2.7f }
            }
            val s=DepthSurface.build(DepthFrame(pose,values),l)
            assertTrue(s.triangles.size>50000)
            assertEquals(0f,s.sample(81f,60f),0f)
            assertEquals(0f,s.sample(111.5f,65f),0f)
            assertEquals(1.3f,s.sample(12.6f,37.2f),.0001f)
            assertEquals(2.7f,s.sample(115.2f,66.2f),.0001f)
            assertEquals(0f,s.sample(Float.NaN,6f),0f)
            fun vertex(k:Int):Vec3f {
                val i=s.triangles[k]*3
                return Vec3f(s.xyz[i],s.xyz[i+1],s.xyz[i+2])
            }
            for(i in s.triangles.indices step 303) {
                val a=vertex(i);val b=vertex(i+1);val c=vertex(i+2)
                assertTrue((b-a).cross(c-a).dot(pose.eye-a)>0f)
            }
        }
    }


    @Test fun twoMeasuredViewsRecoverPaintableDetailWithNoNativeTrianglesInView() {
        val a=sampleSurface(pose);val b=sampleSurface(moved)
        val behind=grid("plane_outside"){x,y->Vec3f(x,y,3f)}
        val logs=mutableListOf<String>()
        val result=DepthDetail.integrate(listOf(behind),listOf(a,b),true) { logs.add(it) }
        val m=checkNotNull(result.patch) { logs.joinToString() }
        assertSame(behind,result.room.first())
        assertEquals(CrossViewDepth.ID,m.id)
        assertEquals(result.added,m.vertexCount)
        assertTrue(m.triangleCount in 100..11500)
        assertTrue(m.vertexSemantics.all { it==OTHER })
        val p=m.positions
        for(i in p.indices step 3) {
            assertEquals(surface(p[i],p[i+1]),p[i+2],.027f)
        }
        val engine=com.blankcanvas.spatial.core.paint.VertexPaintEngine()
        engine.upsertChunk(m)
        val hit=checkNotNull(engine.raycast(pose.eye,pose.forward))
        assertEquals(surface(0f,0f),hit.position.z,.01f)
        assertNull(DepthDetail.integrate(listOf(behind),listOf(a,b),false).patch)
        val pin=PinnedPlane(m,true)
        val small=grid("new",OTHER,6) { x,y->Vec3f(.18f*x,.18f*y,surface(.18f*x,.18f*y)) }
        assertNull(PinnedPlane.trim(small,listOf(pin)))
        val adjacent=grid("near",OTHER,6) { x,y->Vec3f(.18f*x,.18f*y,surface(.18f*x,.18f*y)+.15f) }
        assertSame(adjacent,PinnedPlane.trim(adjacent,listOf(pin)))
    }

    @Test fun noDirectPatchThroughGlassAcrossOccludersOrFromPureRotation() {
        val a=sampleSurface(pose);val b=sampleSurface(moved)
        fun rebuild(second:DepthFrame,mask:List<SpatialMeshChunkData> = emptyList(), budget:Int=8800)=
            CrossViewDepth.reconstruct(listOf(a,second),
                listOf(DepthReference(mask,pose), DepthReference(mask,second.pose)),calibrated,budget)
        val door=grid("plane_door",DOOR) {x,y->Vec3f(4*x,4*y,-1f)}
        assertNull(rebuild(b,listOf(door)))
        assertNull(rebuild(b,listOf(grid("plane_glass",WINDOW){x,y->Vec3f(4*x,4*y,-2f)})))
        assertNull(rebuild(b,listOf(grid("real_object",BED){x,y->Vec3f(4*x,4*y,-2f)})))
        assertNull(rebuild(b.copy(pixels=a.pixels)))
        assertNull(rebuild(b.copy(referenceOnly=true)))
        assertNull(rebuild(b.copy(pixels=FloatArray(DepthFrame.COUNT){ .88f })))
        assertNull(rebuild(sampleSurface(moved.copy(eye=pose.eye))))
        assertNull(rebuild(b,budget=80))
        assertTrue(checkNotNull(rebuild(b,budget=2000)).vertexCount<=2000)
    }

    @Test fun depthDetailAddsMeasuredPointsAndRetainsBoundaryIdsAndSemanticIdentity() {
        val m=grid(category=BED)
        val f=DepthFrame(pose,FloatArray(DepthFrame.COUNT){ i->1.968f+.01f*sin((i%160)*.16f) })
        val result=DepthDetail.integrate(listOf(m),listOf(f))
        assertEquals(1,result.aligned)
        assertTrue(result.rawFaces>30000)
        assertTrue(result.added in 1..10000)
        val patched=result.room.single()
        assertTrue(patched.triangleCount>m.triangleCount)
        assertEquals(patched.vertexCount,m.vertexCount+result.added)
        assertEquals(m.id,patched.id)
        assertArrayEquals(m.positions,patched.positions.copyOf(m.positions.size),0f)
        assertTrue(patched.indices.all { it in 0 until patched.vertexCount })
        assertTrue(patched.vertexSemantics.all { it==BED })
        val edges=HashMap<Pair<Int,Int>,Int>()
        for(i in patched.indices.indices step 3) {
            for(k in 0..2) {
                val a=patched.indices[i+k];val b=patched.indices[i+(k+1)%3]
                val key=minOf(a,b) to maxOf(a,b)
                edges[key]=(edges[key]?:0)+1
            }
        }
        assertTrue(edges.values.all { it in 1..2 })
        assertEquals(16,edges.values.count {it==1})
        assertTrue(patched.positions.indices.any {it>=m.positions.size && it%3==2 && patched.positions[it]>-1.984f})
        assertTrue(patched.normals.all {it.isFinite()})
    }

    @Test fun incompatibleViewsNeverPaintAGhostSurfaceOrWarpAnUnmeasuredObject() {
        val m=grid(category=BED)
        fun f(depth:Float)=DepthFrame(pose,FloatArray(DepthFrame.COUNT){depth})
        val conflict=DepthDetail.integrate(listOf(m),listOf(f(1.96f),f(2.04f)))
        assertEquals(0,conflict.added)
        assertSame(m,conflict.room.single())
        val missing=DepthDetail.integrate(listOf(m),emptyList())
        assertTrue(missing.description().contains("不足"))
        val far=DepthDetail.integrate(listOf(m),listOf(f(.72f)))
        assertEquals(0,far.aligned)
        assertSame(m,far.room.single())
        assertSame(m,DepthDetail.integrate(listOf(m),listOf(f(0f))).room.single())
        val wall=grid(category=WALL)
        assertSame(wall,DepthDetail.integrate(listOf(wall),listOf(f(1.976f))).room.single())
        val door=grid(category=DOOR)
        assertSame(door,DepthDetail.integrate(listOf(door),listOf(f(1.986f))).room.single())
    }
}
