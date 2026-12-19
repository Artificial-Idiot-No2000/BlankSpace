package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.gun.*
import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.*
import java.io.File
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

/** The shipped SEA2 scene, synthetic joints, and ordinary precision ink.
 * A triangle behind the ceramic surface must not count as a visible line. */
class CoastNibCadenceTest {
    internal val scene = VertexPaintEngine().also { engine ->
        val asset = File("src/main/assets", AtelierRoom.ASSET)
        asset.inputStream().use { stream -> AtelierRoom.load(stream).forEach { engine.upsertChunk(it) } }
    }
    private val measure = NibProbe { origin, direction, limit ->
        scene.raycast(origin,direction,limit)?.let { hit ->
            NibSurface(hit.distance,SurfacePaintBuffer.orientNormalTowardView(hit.position,hit.normal,origin),
                scene.getChunk(hit.chunkId)!!.data.sourceGroupId)
        }
    }
    private fun hand(p: Vec3f, d: Vec3f, tool: HandTool, gap: Float): GunHand {
        val helper = if (abs(d.y) < .82f) Vec3f.UP else Vec3f(0f,0f,1f)
        val up = (helper-d*helper.dot(d)).normalized()
        val root = p-d*(tool.reach-FINGER_DEPTH+gap+.065f*1.16f)
        fun at(a: Float, h: Float, s: Float=0f) = root+(d*a+up*h+up.cross(d)*s)*.065f
        fun curl(h: Float) = Digit(at(0f,h),at(.51f,h,.15f),at(.06f,h,.48f))
        return GunHand(Digit(root,at(.56f,0f),at(1.16f,0f)),curl(-.32f),curl(-.66f),curl(-1f),
            at(.25f,.18f,.13f),at(.02f,-.03f,.14f))
    }

    internal inner class Stroke(
        val tool: HandTool,
        val adaptive: Boolean,
        val key: String,
        val radius: Float,
        val ink: SurfacePaintBuffer = SurfacePaintBuffer(2000),
    ) {
        private val painter = HandPainter()
        private val trigger = BarrelTrigger()
        private val editor = InkEditor(ink,scene,{},{_,_->},{})
        private val pigment = PaintColor(.26f,.56f,.89f)
        private val probe = SurfaceProbeFn { o,d,limit ->
            scene.raycast(o,d,limit,.001f)?.takeIf { editor.accepts(it.chunkId,it.position,it.normal) }
                ?.let { SurfaceProbeHit(it.position,it.normal) }
        }
        var emitted = 0
        fun draw(p: Vec3f, d: Vec3f, time: Long) {
            fun pose(t: Long, gap: Float) =
                painter.track(hand(p,d,tool,gap),t,tool,false,false,measure=measure)
            // Prime the pose and validate the initial approach. Start the timed segment at t=200.
            if (time==0L) {
                repeat(5) { pose(20L+it*20L,.042f) }
                repeat(4) { pose(120L+it*20L,.003f) }
            }
            val now = time+200L
            val sample = checkNotNull(pose(now,0f))
            assertTrue("lost $key $tool at $time ms",sample.firing)
            val emit = if (adaptive) trigger.sampleInk(sample, false, now, true, false)
                else trigger.sample(sample, false, now, 38L)
            if (!emit) return
            emitted++
            val o = sample.origin
            val v = sample.direction
            val hit = checkNotNull(scene.raycast(o,v,tool.reach+NibContact.LIFT))
            assertEquals(key,hit.chunkId)
            val normal = SurfacePaintBuffer.orientNormalTowardView(hit.position,hit.normal,o)
            val contact = Contact(hit.position,normal,hit.semanticCategory,hit.chunkId)
            val tip = editor.sample(contact,hit.chunkId,o,v,radius,pigment,false,BrushType.PRECISION) ?: return
            ink.addPrecisionStroke(tip.pos,tip.normal,radius,pigment,PaintOwner.PLAYER,tip.category,
                o,now,probe,recordUndo=false,continuousGesture=true)
            assertFalse(ink.capacityBlocked)
        }
    }

    internal data class Counts(var covered: Int=0, var visible: Int=0, var sides: Int=0,
        var triangles: Int=0, var writes: Int=0, var total: Int=0)
    private fun pitcher(adaptive: Boolean, times: List<Long>, radius: Float = .004f): Counts {
        val count = Counts()
        val n = times.size-1
        fun out(t: Float) = Vec3f(sin(-.8f+1.6f*t),0f,cos(-.8f+1.6f*t))
        val points = (0..n).map { i ->
            val t = i.toFloat()/n
            val normal = out(t)
            val axis = Vec3f(-2.106f,.962f+t*.076f,-1.808f)
            val hit = checkNotNull(scene.raycast(axis+normal*.28f,normal * -1f,.19f))
            assertEquals("atelier_pitcher",hit.chunkId)
            hit.position
        }
        for (tool in listOf(HandTool.PEN, HandTool.FINGER)) for (angle in listOf(0,40,55,65)) {
            val stroke = Stroke(tool,adaptive,"atelier_pitcher",radius)
            val rad = angle*PI/180
            for (i in 0..n) {
                val normal = out(i.toFloat()/n)
                val travel = points[min(i+1,n)]-points[max(0,i-1)]
                val tangent = (travel-normal*travel.dot(normal)).normalized()
                val d = (tangent*sin(rad).toFloat()-normal*cos(rad).toFloat()).normalized()
                stroke.draw(points[i],d,times[i])
            }
            count.triangles += stroke.ink.activeTriangleCount
            count.writes += stroke.emitted
            for (i in 1..n) {
                val normal = out((i-.5f)/n)
                val eye = (points[i-1]+points[i])*.5f+normal*.12f
                val d = normal * -1f
                val limit = checkNotNull(scene.raycast(eye,d,.21f)).distance
                if (stroke.ink.sample(eye,d)!=null) count.covered++
                if (stroke.ink.sample(eye,d,limit)!=null) count.visible++
                val side = normal.cross(points[i]-points[i-1]).normalized()
                for (sign in listOf(-1f,1f)) {
                    val o = eye+side*(sign*radius*.60f)
                    val depth = checkNotNull(scene.raycast(o,d,.21f)).distance
                    if (stroke.ink.sample(o,d,depth)!=null) count.sides++
                }
                count.total++
            }
        }
        return count
    }

    @Test fun movingOverThePitcherKeepsInkInFrontOfTheCeramic() {
        val times = (0..12).map { it * 16L }
        val sparse = pitcher(false, times)
        val tracking = pitcher(true, times)
        assertEquals(96, tracking.total)
        assertEquals(sparse.total, sparse.covered)
        assertEquals(tracking.total, tracking.visible)
        assertTrue(tracking.visible >= sparse.visible)
        assertTrue(tracking.sides >= sparse.sides)
    }

    @Test fun twentySecondsOfDeskLoopsRemainBelowTheCanvasLimit() {
        val ink = SurfacePaintBuffer()
        val stroke = Stroke(HandTool.PEN, true,"atelier_desk",BrushSizeRange.DEFAULT_RADIUS_METERS,ink)
        for (frame in 0 until 72 * 20) {
            val now = (frame * 1000.0 / 72).roundToLong()
            val a = now * PI / 500
            val center = Vec3f(-.853f + .048f * cos(a).toFloat(), .781f, -2.202f + .087f * sin(a).toFloat())
            val dir = Vec3f.UP * -1f
            val hit = checkNotNull(scene.raycast(center + Vec3f.UP * .20f,dir,.24f))
            assertEquals("atelier_desk", hit.chunkId)
            stroke.draw(hit.position, dir, now)
        }
        assertTrue(stroke.emitted in 1 until 72 * 20)
        assertTrue(ink.activeTriangleCount in 1 until ink.maxTriangles)
        assertFalse(ink.capacityBlocked)
    }
}
