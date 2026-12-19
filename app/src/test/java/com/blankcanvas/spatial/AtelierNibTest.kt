package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.gun.*
import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.math.*

/** Uses only the shipped SEA2 studio and synthetic hand joints. No room captures or SDK. */
class AtelierNibTest {
    private val engine=VertexPaintEngine().also { scene ->
        val coast = File("src/main/assets", AtelierRoom.ASSET)
        coast.inputStream().use { stream ->
            AtelierRoom.load(stream).forEach { scene.upsertChunk(it) }
        }
    }
    private val measure = NibProbe { o, v, limit ->
        engine.raycast(o,v,limit)?.let {
            NibSurface(it.distance,SurfacePaintBuffer.orientNormalTowardView(it.position,it.normal,o),
                engine.getChunk(it.chunkId)!!.data.sourceGroupId)
        }
    }
    private class Route(val name:String, val key:String, val at:(Float)->Pair<Vec3f,Vec3f>)
    private fun flat(name:String, key:String, a:Vec3f, b:Vec3f, out:Vec3f) =
        Route(name,key) { t -> (a+(b-a)*t) to out.normalized() }
    private val front=Vec3f(-.404f,0f,.915f)
    private val routes = listOf(
        flat("desk","desk",Vec3f(-.90f,.78f,-2.31f),Vec3f(-.802f,.78f,-2.088f),Vec3f.UP),
        flat("rim","desk",Vec3f(-1.34f,.78f,-1.571f),Vec3f(-1.09f,.78f,-1.701f),Vec3f.UP),
        flat("seat","chair",Vec3f(1.51f,.54f,-.765f),Vec3f(1.71f,.54f,-.90f),Vec3f.UP),
        flat("back","chair",Vec3f(1.657f,.782f,-.993f),Vec3f(1.784f,.837f,-.818f),Vec3f(-.81f,.14f,.565f)),
        flat("leg","easel",Vec3f(.883f,.411f,-1.836f),Vec3f(1.025f,.461f,-1.775f),front),
        flat("easel","easel",Vec3f(.825f,.416f,-1.861f),Vec3f(1.01f,.468f,-1.78f),front),
        flat("rod","easel",Vec3f(1.068f,.51f,-1.70f),Vec3f(1.078f,.69f,-1.722f),Vec3f(-.397f,.132f,.908f)),
        flat("cloth","canvas",Vec3f(.91f,1.21f,-1.8f),Vec3f(1.16f,1.35f,-1.7f),front),
        Route("vase","pitcher") { t ->
            val a = -1.60 + t*1.40
            val out = Vec3f(sin(a).toFloat(),0f,cos(a).toFloat())
            Vec3f(-2.106f,.86f+t*.044f,-1.808f)+out*.15f to out
        },
        Route("curve","pitcher") { t ->
            val a = -.80 + t*1.60
            val out = Vec3f(sin(a).toFloat(),0f,cos(a).toFloat())
            Vec3f(-2.106f,.962f+t*.076f,-1.808f)+out*.16f to out
        },
    )
    private fun hand(p:Vec3f,d:Vec3f, tool:HandTool, gap:Float):GunHand {
        val helper = if (abs(d.y) < .82f) Vec3f.UP else Vec3f(0f,0f,1f)
        val up=(helper-d*helper.dot(d)).normalized()
        val root=p-d*(tool.reach-FINGER_DEPTH+gap*.001f+.065f*1.16f)
        fun at(a: Float, h: Float, s: Float=0f) = root+(d*a+up*h+up.cross(d)*s)*.065f
        fun curl(h:Float) = Digit(at(0f,h),at(.51f,h,.15f),at(.06f,h,.48f))
        return GunHand(Digit(root,at(.56f,0f),at(1.16f,0f)),curl(-.32f),curl(-.66f),curl(-1f),
            at(.25f,.18f,.13f),at(.02f,-.03f,.14f))
    }
    @Test fun contactStaysOnTheVisibleSideOfStudioProps() {
        for (dt in listOf(16L,20L)) for (route in routes) {
            val n=12
            val positions=(0..n).map { i ->
                val (base,out)=route.at(i.toFloat()/n)
                engine.raycast(base+out*.12f,out * -1f,.19f)
            }
            assertTrue(route.name, positions.all { it?.chunkId=="atelier_"+route.key })
            val points=positions.map { it!!.position }
            for (depth in listOf(0,-43)) {
                var paths=0
                var held=0
                var visible=0
                var wrong=0
                for (tool in if (depth==0) listOf(HandTool.PEN,HandTool.FINGER) else listOf(HandTool.PEN))
                    for (degrees in listOf(0,40,55,65)) {
                    val painter=HandPainter()
                    val ink=SurfacePaintBuffer(3000)
                    val editor=InkEditor(ink,engine,{},{_,_->},{})
                    val pigment=PaintColor(.26f,.56f,.89f)
                    val radius=.004f
                    val probe=SurfaceProbeFn { o,d,max ->
                        engine.raycast(o,d,max,.001f)?.takeIf { editor.accepts(it.chunkId,it.position,it.normal) }
                            ?.let { SurfaceProbeHit(it.position,it.normal) }
                    }
                    var time=0L
                    val trigger = BarrelTrigger()
                    fun fire(i:Int, gap:Int, write:Boolean):Boolean {
                        val p=points[i]
                        val out=route.at(i.toFloat()/n).second
                        val bearing=points[min(i+1,n)]-points[max(0,i-1)]
                        val along=(bearing-out*bearing.dot(out)).normalized()
                        val rad=degrees*PI/180
                        val d=(along*sin(rad).toFloat()-out*cos(rad).toFloat()).normalized()
                        time+=if (write) dt else 20L
                        val pose=painter.track(hand(p,d,tool,gap.toFloat()),time,tool,false,false,measure=measure)
                        if (!write) return pose?.firing==true
                        val shoot=trigger.sampleInk(pose,false,time,precision=true,bomb=false)
                        if (pose==null || !pose.firing) {
                            editor.finish()
                            ink.liftNib(false)
                            return false
                        }
                        if (!shoot) return true
                        val o=pose.origin
                        val v=pose.direction
                        val hit=engine.raycast(o,v,tool.reach+NibContact.LIFT)
                        if (hit?.chunkId!="atelier_"+route.key) { wrong++; return false }
                        val normal=SurfacePaintBuffer.orientNormalTowardView(hit.position,hit.normal,o)
                        val contact=Contact(hit.position,normal,hit.semanticCategory,hit.chunkId)
                        val tip=editor.sample(contact,hit.chunkId,o,v,radius,pigment,false,BrushType.PRECISION)
                        if (tip!=null) {
                            ink.addPrecisionStroke(tip.pos,tip.normal,radius,pigment,PaintOwner.PLAYER,
                                tip.category,o,time,probe,false,true)
                        }
                        return true
                    }
                    repeat(5) { fire(0,42,false) }
                    repeat(4) { fire(0,3,false) }
                    if (depth<0) for (g in listOf(-11,-23,-32,-40)) fire(0,g,false)
                    var ok=fire(0,depth,true)
                    for (i in 1..n) if (!fire(i,depth,true)) ok=false
                    editor.finish()
                    paths++
                    if(ok) held++
                    for(i in 1..n) {
                        val mid=(points[i-1]+points[i])*.5f
                        val out=route.at((i-.5f)/n).second
                        val surface=engine.raycast(mid+out*.12f,out * -1f,.21f)
                        if(surface!=null && ink.sample(mid+out*.12f,out * -1f,surface.distance)!=null) visible++
                    }
                }
                val tag="route=${route.name} depth=$depth dt=$dt"
                assertEquals(tag,0,wrong)
                if (route.name in setOf("desk","rim","seat","back","leg","cloth","vase")) {
                    assertEquals(tag,paths,held)
                    assertEquals(tag,paths*n,visible)
                }
                if (route.name=="curve" && depth==0) {
                    assertEquals(tag,paths,held)
                    assertEquals(tag,paths*n,visible)
                }
                if (route.name=="easel" && depth<0) assertEquals(tag,0,visible)

            }
        }
    }
}
