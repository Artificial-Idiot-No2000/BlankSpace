package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.gun.*
import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.*
import java.io.File
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

/** Finger travels perpendicular to the paper, NOT along its pointing ray.
 * All points come from synthetic joints, a virtual board or the public bundled studio. */
class ObliqueFingerTest {
    private class Plane(val p:Vec3f,val n:Vec3f,val probe:NibProbe) {
        val tangent = Vec3f.UP.cross(n).normalized()
        fun hand(angle:Int, mm:Int, x:Float=0f): GunHand {
            val a = angle*PI/180
            val d = tangent*sin(a).toFloat()-n*cos(a).toFloat()
            val tip = p+n*(mm*.001f)+tangent*x
            val root = tip-d*(1.16f*.065f)
            val up = (Vec3f.UP-d*d.y).normalized()
            fun v(z:Float,y:Float,s:Float=0f) = root+(d*z+up*y+up.cross(d)*s)*.065f
            fun rear(y:Float) = Digit(v(0f,y),v(.51f,y,.15f),v(.06f,y,.48f))
            return GunHand(Digit(root,v(.56f,0f),tip),rear(-.32f),rear(-.66f),rear(-1f),
                v(.25f,.18f,.13f),v(.02f,-.03f,.14f))
        }
    }

    private val finger=HandTool.FINGER
    private val page=ArtBoard(1,Vec3f(.2f,1.12f,-.6f),Vec3f(-.404f,.18f,.915f).normalized())
    private val sheet=Plane(page.center,page.normal,NibProbe { o,d,limit ->
        page.intersect(o,d,limit)?.let { NibSurface((it.pos-o).length(),it.normal,it.group!!,it.board) }
    })

    private fun studio():Plane {
        val engine=VertexPaintEngine()
        val file=File("src/main/assets", AtelierRoom.ASSET)
        file.inputStream().use { stream -> AtelierRoom.load(stream).forEach { engine.upsertChunk(it) } }
        val point=Vec3f(1.035f,1.28f,-1.75f)
        val front=Vec3f(-.404f,0f,.915f).normalized()
        val o=point+front*.12f
        val h=requireNotNull(engine.raycast(o,front*(-1f),.19f))
        assertEquals("atelier_canvas",h.chunkId)
        return Plane(h.position,SurfacePaintBuffer.orientNormalTowardView(h.position,h.normal,o),
            NibProbe { start,d,limit -> engine.raycast(start,d,limit)?.let {
                NibSurface(it.distance,SurfacePaintBuffer.orientNormalTowardView(it.position,it.normal,start),
                    engine.getChunk(it.chunkId)!!.data.sourceGroupId)
            } })
    }

    private fun HandPainter.tick(s:Plane,a:Int,t:Long,z:Int,probe:NibProbe=s.probe,x:Float=0f) =
        track(s.hand(a,z,x),t,finger,false,false,measure=probe)?.firing == true

    @Test fun genuineFastNormalApproachWithSlantedFinger() {
        for ((label,s) in listOf("board" to sheet,"studio" to studio())) {
            for (angle in listOf(0,20,30,40,45,50,55,60,65,70)) {
                val p=HandPainter()
                val gaps=listOf(30,24,14,6,2,2,2,2,2,2)
                val fired=gaps.mapIndexed { i,z -> p.tick(s,angle,i*20L,z) }
                val slow=HandPainter()
                repeat(6) { slow.tick(s,angle,it*20L,14) }
                // Arm the slow control at a measured axial clearance of 40 mm.
                val clearance=(cos(angle*PI/180)*40).roundToInt()
                repeat(5) { slow.tick(s,angle,120L+it*20L,clearance) }
                val control=(0..4).map { slow.tick(s,angle,220L+it*20L,2) }.last()
                val tag = "shape=$label angle=$angle"
                assertTrue("slow $tag", control)
                assertFalse("premature $tag", fired.take(5).any { it })
                assertTrue("fast $tag", fired.drop(5).all { it })
            }
        }
    }

    @Test fun touchingBeforeShapeOrAfterControllerAndUiRequiresLiftThenWrites() {
        for (mode in 0..2) for (angle in listOf(0,45,60)) {
            val p=HandPainter()
            when(mode) {
                0 -> {
                    val h=sheet.hand(angle,2)
                    for (ms in 0L..100L step 20L)
                        assertNull(p.track(h.copy(thumb=h.index.tip),ms,finger,false,false,measure=sheet.probe))
                }
                1 -> { p.tick(sheet,angle,0L,30); p.tick(sheet,angle,80L,30);p.clear() }
                else -> for (ms in 0L..100L step 20L) p.prepareReleased(
                    sheet.hand(angle,if (ms<40) 30 else 2),ms,finger,false,false,measure=sheet.probe)
            }
            for (ms in 120L..300L step 20L) assertFalse(p.tick(sheet,angle,ms,2))
            for (ms in 320L..400L step 20L) assertFalse(p.tick(sheet,angle,ms,30))
            assertFalse(p.tick(sheet,angle,420L,2))
            p.tick(sheet,angle,440L,2)
            val confirmed=p.tick(sheet,angle,460L,2)
            assertTrue("mode=$mode angle=$angle",confirmed)
        }
    }

    @Test fun rejectUnseenOrDifferentSurfaceInsideTheApproachPath() {
        for (case in 0..3) {
            val p=HandPainter()
            val probe=NibProbe { o,d,l ->
                val hit=sheet.probe.hit(o,d,l)
                val x = if (hit==null) 0f else (o+d*hit.distance-sheet.p).dot(sheet.tangent)
                if (x !in .009f.. .017f) hit else when (case) {
                    0 -> null
                    1 -> hit?.copy(board=2,group="board_2")
                    2 -> hit?.copy(board=0,group="atelier_chair")
                    else -> hit?.copy(distance=hit.distance-.012f)
                }
            }
            for (t in 0L..180L step 20L)
                assertFalse("case=$case t=$t",p.tick(sheet,55,t,if(t<60) 14 else 2,probe))
        }
    }

    @Test fun almostTouchingAtADeepSlantAndDistanceOnlyCallsGetNoExtraAllowance() {
        for (t in 0..1) {
            val p=HandPainter()
            for (ms in 0L..180L step 20L) {
                val z=if(ms<60) (if(t==0) 10 else 14) else 2
                val h=sheet.hand(70,z)
                val b=if(t==0) p.track(h,ms,finger,false,false,measure=sheet.probe)
                    else p.track(h,ms,finger,false,false) {o,d,l->sheet.probe(o,d,l)}
                assertFalse(b?.firing == true)
            }
        }
    }

    @Test fun noGapBoardSwapFalseRecoveryOrLateralJumpDuringPreparation() {
        for (case in 0..4) {
            val p=HandPainter()
            val angle=55
            val altered=NibProbe { o,d,l ->
                val h=sheet.probe.hit(o,d,l)
                when(case) {
                    0 -> null
                    1 -> h?.copy(board=2,group="board_2")
                    2 -> h?.copy(group="other")
                    else -> h
                }
            }
            assertFalse(p.tick(sheet,angle,0,24))
            if (case==3) p.track(null,20,finger,false,false,measure=sheet.probe)
            else assertFalse(p.tick(sheet,angle,20,4,altered,if (case==4) .085f else 0f))
            for(t in 40L..200L step 20L) assertFalse("case $case at $t",p.tick(sheet,angle,t,2))
        }
    }
}
