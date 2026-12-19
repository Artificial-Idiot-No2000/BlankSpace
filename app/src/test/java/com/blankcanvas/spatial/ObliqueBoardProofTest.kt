package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.gun.*
import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.*
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

/** Replay actual pose → trigger → board → ink → cue, with two simultaneous nib slots. */
class ObliqueBoardProofTest {
    @Test fun twoMeasuredApproachesProduceSeparateInkAndOneLiftDoesNotBreakTheOther() {
        for (angle in listOf(45,60,70)) for (liftMain in listOf(false,true))
            for (finish in listOf(InkFinish.INK,InkFinish.GALAXY)) {
            val buffer=SurfacePaintBuffer(16000)
            val editor=InkEditor(buffer,VertexPaintEngine(),{}, {_,_->}, {})
            val rigs=List(2) { i -> NibRig(angle,HandTool.FINGER,
                ArtBoard(i+1,Vec3f(if (i==0) -.29f else .29f,1f,-.6f),Vec3f(0f,0f,1f),.4f)) }
            editor.boardLookup={ rigs.getOrNull(it-1)?.board }
            editor.set(ToolOptions(finish=finish))
            val writers=listOf(editor,editor.parallelBrush())
            val feedback=List(2) { PenFeedback() }
            val triggers=List(2) { BarrelTrigger() }
            val slope=tan(angle*PI/180).toFloat()
            val cosA=cos(angle*PI/180).toFloat()
            fun ink()=buffer.exportActiveSnapshot().attributes
            val lifted=if (liftMain) 0 else 1
            var remainingCount=0
            var liftedCount=0
            for ((k,z) in listOf(30,24,14,6,2,2,2,2,2,2,2,2,2,2,2,2,2,2,2).withIndex()) {
                for (i in rigs.indices) {
                    val lift=k>=10 && i==lifted
                    val normal=if (lift) 40f else z.toFloat()
                    val r=rigs[i]
                    val b=writers[i]
                    val trg=triggers[i]
                    val f=feedback[i]
                    r.sample(normal/cosA, normal*slope, (k-5).coerceAtLeast(0)*6f)
                    val pose=r.pose
                    val was=trg.down
                    val take=trg.sampleInk(pose,false,k*20L,finish==InkFinish.INK,false)
                    if (was && !trg.down) {
                        buffer.liftNib(i==1)
                        if (i==1) b.cancel() else b.finish()
                    }
                    val reach=HandTool.FINGER.reach + NibContact.LIFT
                    val hit=pose?.let { r.board.intersect(it.origin,it.direction,reach) }
                    if (take) {
                        checkNotNull(pose)
                        checkNotNull(hit)
                        checkNotNull(pose.contactPoint)
                        if (i==1) b.copyBrush(editor)
                        buffer.useOtherNib(i==1)
                        val count=buffer.activeTriangleCount
                        try {
                            b.sample(hit,null,pose.origin,pose.direction,.005f,PaintColor.WHITE,false,BrushType.PRECISION)
                        } finally { buffer.useOtherNib(false) }
                        f.fingerSample(count,buffer.activeTriangleCount,buffer.capacityBlocked)
                    }
                    val distance=if (hit==null) Float.NaN else (hit.pos-pose.origin).length()
                    val cue=f.update(hit!=null,trg.down && b.dragging,distance,reach,.02f,true)
                    assertEquals("a=$angle k=$k i=$i lift=$liftMain finish=$finish", k>=5 && !lift, cue==PenCue.CONTACT)
                }
                if (k<5) assertEquals(0,buffer.activeTriangleCount)
                if (k==9) {
                    val a=ink()
                    liftedCount=a.count { (it ushr 30) == lifted+1 }
                    remainingCount=a.size-liftedCount
                    assertTrue(liftedCount>0 && remainingCount>0)
                }
            }
            val a=ink()
            assertEquals(liftedCount,a.count { (it ushr 30) == lifted+1 })
            assertTrue(a.size-liftedCount>remainingCount)
            val pairs=a.map { (it ushr 30) to ((it ushr 9) and 0x1fffff) }.toSet()
            assertEquals(2,pairs.size)
            assertEquals(2,pairs.map { it.second }.toSet().size)
        }
    }
}
