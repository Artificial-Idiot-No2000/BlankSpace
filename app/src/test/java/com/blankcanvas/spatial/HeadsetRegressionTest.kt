package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.InputGuardLogic
import com.blankcanvas.spatial.core.mesh.SemanticCategory.*
import com.blankcanvas.spatial.core.gun.*
import com.blankcanvas.spatial.core.paint.VertexPaintEngine
import com.blankcanvas.spatial.core.paint.FillTopology
import com.blankcanvas.spatial.core.paint.SurfacePaintBuffer
import com.blankcanvas.spatial.core.paint.SurfaceProbeFn
import com.blankcanvas.spatial.core.paint.PaintOwner
import com.blankcanvas.spatial.core.paint.PaintableChunk
import com.blankcanvas.spatial.core.paint.WindowFrame
import com.blankcanvas.spatial.core.paint.ArtBoard
import com.blankcanvas.spatial.core.paint.MeshRaycastHit
import org.junit.Assert.*
import org.junit.Test

class HeadsetRegressionTest {
    @Test fun previewRestoresOnlyAnExplicitAlertChoiceAndFailureCancelsIt() {
        val alerts = com.blankcanvas.spatial.core.ForegroundAlerts()
        alerts.beginPreview()
        alerts.endPreview()
        assertFalse(alerts.watching.value)
        alerts.select(true)
        alerts.beginPreview()
        assertFalse(alerts.watching.value)
        alerts.endPreview()
        assertTrue(alerts.watching.value)
        alerts.beginPreview()
        alerts.select(false)
        alerts.endPreview()
        assertFalse(alerts.watching.value)
    }

    private val forward=Vec3f(0f,0f,-1f)
    private fun sample(height:Float=0.83f, scale:Float=1f, up:Vec3f=Vec3f.UP,
                       f:Vec3f=forward, handed:Float=1f):GunHand {
        val origin=Vec3f(.25f*handed,1.3f,-.4f)
        val width=.06f*scale
        fun point(depth:Float,h:Float,side:Float=0f)=
            origin+(up*h+f*depth+up.cross(f)*(handed*side))*width
        fun curled(h:Float)=Digit(point(0f,h),point(.52f,h,.10f),point(.04f,h,.44f))
        return GunHand(Digit(origin,point(.63f,0f),point(1.19f,0f)),
            curled(-.32f),curled(-.66f),curled(-1f),
            point(.23f,height,.1f),point(-.04f,height-.21f,.13f))
    }
    @Test fun independentAxesAndTriggersDoNotReadGazeOrWorldUp() {
        val left=HandGun(); val right=HandGun()
        val leftAim=Vec3f(-1f,0f,0f)
        val l=sample(up=forward,f=leftAim,handed=-1f,scale=.8f)
        val r=sample(scale=1.22f)
        assertNull(left.track(l,0));assertNull(right.track(r,0))
        assertNull(left.track(l,55))
        assertFalse(left.track(l,80)!!.firing);assertFalse(right.track(r,80)!!.firing)
        val down=sample(.18f,.8f,forward,leftAim,-1f)
        assertFalse(left.track(down,100)!!.firing)
        val pose=left.track(down,138)!!
        assertTrue(pose.firing)
        assertEquals(1f,pose.direction.dot(leftAim),.0001f)
        val other=right.track(r,140)!!
        assertFalse(other.firing);assertEquals(1f,other.direction.dot(forward),.0001f)
        assertTrue(left.track(down,152)!!.firing)
        assertFalse(left.track(l,162)!!.firing)
        assertNull(left.track(null,166))
        assertNull(left.track(down,272))
        assertNull(left.track(down,380))
    }
    @Test fun closedThumbOpenPalmInvalidBonesAndTrackingGapsNeverArm() {
        val s=sample()
        for (h in listOf(sample(.08f),s.copy(middle=s.index),s.copy(ring=s.index),
            s.copy(little=s.index),s.copy(index=s.middle),s.copy(thumb=Vec3f.ZERO),
            s.copy(index=s.index.copy(tip=Vec3f(Float.NaN,0f,1f))))) {
            val grip=HandGun()
            assertNull(grip.track(h,0));assertNull(grip.track(h,110))
        }
        val grip=HandGun()
        grip.track(s,0)
        assertNotNull(grip.track(s,80))
        assertNull(grip.track(sample(.13f),361))
        assertNull(grip.track(sample(.13f),472))
    }
    @Test fun controllerTapFiresOnlyOnValidUnsuppressedRelease() {
        assertTrue(InputGuardLogic.shortTap(true,false,false,false,26,1000))
        assertFalse(InputGuardLogic.shortTap(true,false,true,false,90,1000))
        assertFalse(InputGuardLogic.shortTap(true,true,false,false,110,1000))
        assertFalse(InputGuardLogic.shortTap(true,false,false,true,40,1000))
        assertFalse(InputGuardLogic.shortTap(false,false,false,false,100,1000))
        assertFalse(InputGuardLogic.shortTap(true,false,false,false,80,90))
        assertFalse(InputGuardLogic.shortTap(true,false,false,false,600,1000))
    }
    @Test fun handCannotResumeHeldAfterCrossingPanel() {
        val trigger=BarrelTrigger()
        assertTrue(trigger.sample(true,false,10,38))
        assertFalse(trigger.sample(true,false,20,38))
        assertFalse(trigger.sample(true,true,55,38))
        assertFalse(trigger.sample(true,false,129,38))
        assertFalse(trigger.sample(false,false,134,38))
        assertTrue(trigger.sample(true,false,159,38))
        trigger.suppress()
        assertFalse(trigger.sample(true,false,212,38))
    }
    @Test fun lockingUsesNewestObservationIncludingRemovedIdsAndLateWorkers() {
        val scan=ScanTail<Int,Any,String>()
        val old=Any();val newer=Any()
        scan.observe(1,old);scan.complete(1,old,"preview")
        scan.observe(1,newer);scan.complete(1,old,"stale")
        scan.observe(2,old);scan.forget(2);scan.complete(2,old,"deleted")
        scan.observe(3,old);scan.complete(3,old,"unchanged")
        scan.observe(4,old);scan.complete(4,old,null)
        val batch=scan.take()
        scan.observe(1,Any());scan.complete(1,newer,"late")
        assertEquals(setOf(1,3),batch.keys)
        assertSame(newer,batch[1]?.pending)
        assertEquals("preview",batch[1]?.ready)
        assertNull(batch[3]?.pending)
        assertEquals("unchanged",batch[3]?.ready)
        assertEquals(setOf(1),scan.take().keys)
    }

    private fun rect(id:String,x:Float,y:Float,w:Float,h:Float,cat:SemanticCategory,
                     z:Float=-2f):SpatialMeshChunkData {
        val p=floatArrayOf(x,y,z,x+w,y,z,x+w,y+h,z,x,y+h,z)
        val tri=intArrayOf(0,1,2,0,2,3)
        return SpatialMeshChunkData(id,id,p,RealMeshSource.computeSmoothNormals(p,tri),tri,Array(4){cat},cat)
    }
    private fun rim(cat:SemanticCategory=WINDOW,r:Float=.099f)=listOf(
        rect("l",-1f,-1f,1-r,2f,cat),rect("r",r,-1f,1-r,2f,cat),
        rect("b",-r,-1f,2*r,1-r,cat),rect("t",-r,r,2*r,1-r,cat))
    @Test fun physicalAnchorSeamNeedsAnActualSharedEdgeAndOnlyInWholeMode() {
        val one=rect("real_1",-1f,-1f,1f,1f,BED)
        val two=rect("real_2",0f,-1f,1f,1f,BED)
        val other=rect("real_3",1.05f,-1f,1f,1f,BED)
        val corner=rect("real_4",1f,0f,1f,1f,BED)
        val table=rect("real_5",-1f,0f,1f,1f,TABLE)
        val parts=listOf(one,two,other,corner,table).map(::PaintableChunk)
        val engine=VertexPaintEngine()
        engine.commitScan(parts)
        engine.useMeasuredConnections(FillTopology.measuredRoom(parts))
        fun fill(whole:Boolean,color:PaintColor)=engine.paintSemanticAtHit("real_1",BED,color,PaintOwner.PLAYER,0,whole)
        assertEquals(4,fill(false,PaintColor(1f,0f,0f)))
        assertEquals(8,fill(true,PaintColor(0f,1f,0f)))
        for (part in parts.drop(2)) for(i in 0 until part.vertexCount)
            assertEquals(PaintOwner.UNPAINTED,part.getOwner(i))
        engine.removeChunk("real_2")
        assertEquals(4,fill(true,PaintColor(0f,0f,1f)))
    }

    @Test fun curtainFollowsOnlyObservedClothNotTheWallOrAirBehindIt() {
        val eye=Vec3f.ZERO
        val p=Vec3f(0f,0f,-1f)
        val q=Vec3f(.094f,0f,-1f)
        val n=forward * -1f
        val color=PaintColor(.2f,.6f,.8f)
        val radius=.02f
        val probe=SurfaceProbeFn { _,_,_ -> null }
        fun draw(category:SemanticCategory?):Pair<Int,Int> {
            val ink=SurfacePaintBuffer(500)
            fun sample(x:Vec3f) = ink.addPrecisionStroke(x,n,radius,color,PaintOwner.PLAYER,CURTAIN,eye,
                probe=probe,recordUndo=false,continuousGesture=true)
            var queries=0
            sample(p)
            ink.traceCloth(q,eye,radius,color,PaintOwner.PLAYER,probe) { dir,_ ->
                queries++
                category?.let { MeshRaycastHit("cloth",dir,n,1f,it) }
            }
            sample(q)
            return ink.activeTriangleCount to queries
        }
        val measured=draw(CURTAIN)
        assertTrue(measured.first>20 && measured.second in 1..16)
        assertEquals(20,draw(WALL).first)
        assertEquals(20,draw(null).first)
    }
    @Test fun repairsOnlySupportedWindowAndPreservesPaintSemantics() {
        val frame=rim()
        val fixed=WindowSurface.repair(frame,emptyList())
        assertEquals(5,fixed.size)
        frame.forEachIndexed { i,part->assertSame(part,fixed[i]) }
        val engine=VertexPaintEngine()
        engine.commitScan(frame.map(::PaintableChunk))
        assertNull(engine.raycast(Vec3f.ZERO,forward))
        engine.commitScan(fixed.map(::PaintableChunk))
        val hit=engine.raycast(Vec3f.ZERO,forward)!!
        assertEquals(WINDOW,hit.semanticCategory)
        assertEquals(2f,hit.distance,.009f)
        assertEquals(fixed.size,WindowSurface.repair(fixed,emptyList()).size)
    }
    @Test fun noGuessedWallsBehindDoorsCurtainsOrUnboundedGaps() {
        val frame=rim()
        val measured=listOf(rect("polygon",-1f,-1f,2f,2f,WINDOW))
        val cases=listOf(frame.dropLast(1),rim(WALL,.11f),rim(OTHER),rim(WINDOW,.6f))+
            listOf(DOOR,OPENING,CURTAIN,OTHER).map { frame+rect("stop",-.02f,-.25f,.04f,.5f,it) }
        for (room in cases) assertEquals(room.size,WindowSurface.repair(room,emptyList()).size)
        for (room in cases.drop(4)) assertEquals(room.size,WindowSurface.repair(room,measured).size)
        assertTrue(WindowSurface.repair(emptyList(),measured).isEmpty())
        val large=rim(WINDOW,.33f)
        assertEquals(large.size,WindowSurface.repair(large,emptyList()).size)
        assertEquals(large.size+1,WindowSurface.repair(large,measured).size)
        assertEquals(large.size,WindowSurface.repair(large,listOf(rect("far",-1f,-1f,2f,2f,WINDOW,-2.3f))).size)
    }
    @Test fun incompleteGlassNeedsBothMeasuredPolygonAndIndependentGlassSupport() {
        val incomplete=rim().dropLast(1)
        val polygon=rect("measured",-1f,-1f,2f,2f,WINDOW)
        val repaired=WindowSurface.repair(incomplete,listOf(polygon))
        assertTrue(repaired.size>incomplete.size)
        val wall=rim(WALL).dropLast(1)
        assertEquals(wall.size,WindowSurface.repair(wall,listOf(polygon)).size)
        val blocked=incomplete+rect("door",-.02f,.08f,.08f,.8f,DOOR)
        assertEquals(blocked.size,WindowSurface.repair(blocked,listOf(polygon)).size)
    }
    @Test fun manualPaneRequiresTwoValidCornersAndIsReversible() {
        val a=MeshRaycastHit("a",Vec3f(-.57f,-.38f,-2f),forward,2.1f,WALL)
        val b=a.copy(position=Vec3f(.57f,.38f,-2f),normal=forward * -1f,semanticCategory=WINDOW)
        val sheet=WindowFrame.fit(1,a,b,Vec3f.ZERO)!!
        assertEquals(1.14f,sheet.width,.0001f)
        assertEquals(.76f,sheet.height,.0001f)
        assertEquals(sheet,WindowFrame.fit(1,b,a,Vec3f.ZERO))
        assertNotNull(sheet.intersect(Vec3f.ZERO,forward,2f))
        assertTrue(sheet.pane)
        assertEquals(sheet, ArtBoard.decode(ArtBoard.encode(listOf(sheet))).single())
        assertFalse(WindowFrame.crossesOpening(sheet) { _,_->null })
        assertTrue(WindowFrame.crossesOpening(sheet) { o,_-> if(kotlin.math.abs(o.x)<.01f) b.copy(semanticCategory=DOOR) else null })
        assertNull(WindowFrame.fit(1,a,a,Vec3f.ZERO))
        assertNull(WindowFrame.fit(1,a,b.copy(position=b.position+forward*.4f),Vec3f.ZERO))
        assertNull(WindowFrame.fit(1,a,b.copy(semanticCategory=DOOR),Vec3f.ZERO))
        assertNull(WindowFrame.fit(1,a,b.copy(semanticCategory=OPENING),Vec3f.ZERO))
        assertNull(WindowFrame.fit(1,a,b.copy(normal=Vec3f.UP),Vec3f.ZERO))
    }
    @Test fun wallPinholesOnlyAndNoDuplicateEntirePlane() {
        val plane=rect("wall",-1f,-1f,2f,2f,WALL)
        assertEquals(1,WindowSurface.repair(listOf(plane),emptyList()).size)
        val pinhole=rim(WALL,.045f)
        assertEquals(WALL,WindowSurface.repair(pinhole,emptyList()).last().primaryCategory)
        assertEquals(pinhole.size+1,WindowSurface.repair(pinhole,emptyList()).size)
        assertEquals(4,WindowSurface.repair(rim(WALL,.38f),emptyList()).size)
    }
}
