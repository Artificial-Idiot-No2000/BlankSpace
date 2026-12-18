package com.blankcanvas.spatial.core.battle

import com.blankcanvas.spatial.core.mesh.PaintColor
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.paint.InkMesh
import com.blankcanvas.spatial.core.paint.StrokeGuide
import kotlin.math.*

/** Score glyphs and the rival's miniature lane share one world-space mesh. */
internal class MatchEffects {
    private val stream=StrokeGuide(750)
    val root get()=stream.root
    private val up=Vec3f.UP
    private var normal=Vec3f(0f,0f,1f)
    private var across=Vec3f(1f,0f,0f)
    private var lane=Vec3f.ZERO
    private var size=.078f
    private val gold=PaintColor(1f,.81f,.28f)
    private val ice=PaintColor(.90f,.98f,1f)
    private val dark=PaintColor(.04f,.07f,.17f,.88f)
    private var lastHit:TargetHit?=null
    private var hitAt=-10f
    private var gain=0
    private var lastDraw=-10f
    private val tau=PI.toFloat()*2f

    fun reset() {
        stream.draw(null)
        lastHit=null
        hitAt=-10f
        lastDraw=-10f
    }
    fun start(eye:Vec3f,look:Vec3f,obstacle:(Vec3f,Vec3f)->Float?) {
        reset()
        normal=Vec3f(-look.x,0f,-look.z).let { if(it.lengthSquared()<.001f) Vec3f(0f,0f,1f) else it.normalized() }
        across=up.cross(normal)
        val vector=normal * -1.26f+across*.76f+up*.36f
        val depth=obstacle(eye,vector.normalized()) ?: 2f
        val k=((depth-.11f)/vector.length()).coerceIn(.36f,1f)
        lane=eye+vector*k
        size=.078f*k
    }
    fun flash(event:TargetHit,elapsed:Float,points:Int) {
        lastHit=event
        gain=points
        hitAt=elapsed
        lastDraw=-1f
    }

    fun frame(at:Float,state:BattleUiState,face:Target?,rival:PrecisionRival,combo:Float,
              map:TerritoryMap,low:Boolean) {
        if(!state.playing) { stream.hide();lastDraw=-1f;return }
        if(at-lastDraw<if(low) .079f else .039f) return
        lastDraw=at
        if(!state.precision && map.edges.isEmpty()) { stream.draw(null);return }
        val mesh=InkMesh()
        if(state.precision) {
            if(!state.options.practice && state.options.partnership!=Partnership.DUEL)
                drawRival(mesh,rival,at,state.teamPreset.aiColor,if(state.options.partnership==Partnership.TEAM) 2 else 1)
            if(face!=null && combo>0f) arc(mesh,face.center+normal*.004f,normal,across,
                face.radius*1.145f,combo,face.radius*.029f,PaintColor(.97f,.57f,.12f))
            val hit=lastHit
            val t=(at-hitAt)/.64f
            if(hit!=null && t in 0f..1f) feedback(mesh,hit,t)
        } else for(edge in map.edges) {
            var n=edge.normal
            if(n.lengthSquared()<.0001f) continue
            n=n.normalized()
            val u=n.cross(if(abs(n.y)<.90f) up else normal).normalized()
            val phase=((at-edge.time)/.62f).coerceIn(0f,1f)
            val tint=if(edge.player) state.teamPreset.playerColor else state.teamPreset.aiColor
            arc(mesh,edge.p+n*.012f,n,u,.064f+.129f*phase,1f,.008f*(1f-phase),tint.copy(a=1f-phase),18)
            arc(mesh,edge.p+n*.014f,n,u,.064f+.135f*phase,.29f,.003f,ice.copy(a=1f-phase),18)
        }
        stream.draw(mesh)
    }

    private fun arc(mesh:InkMesh,p:Vec3f,n:Vec3f,x:Vec3f,r:Float,k:Float,w:Float,c:PaintColor,steps:Int=38) {
        val y=n.cross(x)
        var from=p+y*r
        for(i in 1..(steps*k).roundToInt()) {
            val a=tau*i/steps
            val to=p+(y*cos(a)+x*sin(a))*r
            mesh.strip(from,to,n,w,c,0)
            from=to
        }
    }

    private fun drawRival(mesh:InkMesh,rival:PrecisionRival,at:Float,color:PaintColor,multiplier:Int) {
        val r=size
        val p=lane
        mesh.disc(p,normal,r*1.16f,dark,0,24)
        arc(mesh,p+normal*.001f,normal,across,r,1f,r*.036f,color,22)
        arc(mesh,p+normal*.002f,normal,across,r*.66f,1f,r*.017f,ice,19)
        mesh.disc(p+normal*.003f,normal,r*.32f,color,0,15)
        val aim=p+normal*.011f+(across*rival.cursor.x+up*rival.cursor.y)*r
        val start=p-across*(r*1.11f)-up*(r*.97f)+normal*.01f
        val flash=at-rival.lastShot
        mesh.disc(start,normal,r*.305f,color,0,13)
        for(s in listOf(-1f,1f)) mesh.disc(start+normal*.004f+across*(r*.105f*s),normal,.041f*r,dark,0,6)
        mesh.strip(start,aim,normal,r*(if(flash<.11f) .045f else .012f),color.copy(a=.73f),0)
        arc(mesh,aim,normal,across,r*.143f,1f,r*.036f,ice,12)
        if(flash in 0f.. .36f && rival.lastGain>0) {
            digits(mesh,p+up*(r*(1.39f+flash))+normal*.02f,r*.33f,rival.lastGain*multiplier,color)
        }
    }

    private fun feedback(mesh:InkMesh,h:TargetHit,t:Float) {
        val face=h.face ?: return
        val impact=h.impact ?: return
        val k=face.radius
        val alpha=(1f-t*t).coerceIn(0f,1f)
        val col=(if(h.ring==3) gold else ice).copy(a=alpha)
        val p=impact+normal*.019f
        if(h.ring==0) {
            val delta=impact-face.center
            val q=face.center+delta.normalized()*(min(k*1.4f,delta.length()))+normal*.024f
            for(s in listOf(-1f,1f)) {
                val d=(across+up*s)*(k*.121f)
                mesh.strip(q-d,q+d,normal,k*.019f,PaintColor(1f,.38f,.42f,alpha),0)
            }
            return
        }
        mesh.disc(p,normal,k*.054f,col,0,10)
        arc(mesh,p,normal,across,k*(.13f+.36f*t),1f,k*.02f,col,20)
        if(h.ring==3) for(i in 0..11) {
            val a=tau*i/12f+.28f*t
            val d=across*cos(a)+up*sin(a)
            val r=k*(.30f+t*.82f)
            mesh.strip(p+d*r,p+d*(r+k*if(i%2==0) .31f else .12f),normal,k*.024f,col,0)
        }
        val label=face.center+normal*.03f+up*(k*(1.1f+.58f*t))
        digits(mesh,label,k*.41f,gain,col)
    }

    private val segments=intArrayOf(63,6,91,79,102,109,125,7,127,111)
    private val a=intArrayOf(0,1,3,4,2,0,2)
    private val b=intArrayOf(1,3,5,5,4,2,3)
    private fun digits(mesh:InkMesh,p:Vec3f,height:Float,number:Int,c:PaintColor) {
        val label=number.toString()
        // A small dark capsule keeps the score legible against both a white room and a bright target.
        val plate=p-normal*.003f
        val half=height*label.length*.39f
        val tip=across*half
        val shade=dark.copy(a=.87f*c.a)
        mesh.strip(plate-tip,plate+tip,normal,height*.765f,shade,0)
        for(s in listOf(-1f,1f)) {
            val center=plate+tip*s
            fun edge(i:Int):Vec3f {
                val a=tau*(i/16f-.25f)
                return center+(across*(s*cos(a))+up*sin(a))*(height*.765f)
            }
            for(i in 0..7) mesh.faces.add(com.blankcanvas.spatial.core.paint.Facet(center,edge(i),edge(i+1),shade,0))
        }
        val left=p-across*(height*(label.length*.39f-.26f))
        val plus=left-across*(height*.095f)
        mesh.strip(plus-across*(height*.2f),plus+across*(height*.2f),normal,height*.069f,c,0)
        mesh.strip(plus-up*(height*.2f),plus+up*(height*.2f),normal,height*.069f,c,0)
        for((i,ch) in label.withIndex()) {
            val bits=segments[ch-'0']
            fun point(v:Int)=left+across*(height*(.31f+i*.78f+(v%2)*.52f))+up*(height*(.5f-v/2*.50f))
            for(j in 0..6) if(bits and (1 shl j)!=0) mesh.strip(point(a[j]),point(b[j]),normal,height*.071f,c,0)
        }
    }
    fun destroy()=stream.destroy()
}
