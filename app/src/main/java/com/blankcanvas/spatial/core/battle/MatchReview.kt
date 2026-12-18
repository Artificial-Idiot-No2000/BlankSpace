package com.blankcanvas.spatial.core.battle

import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.paint.PaintOwner
import kotlin.math.*

/** Local-only, in-memory match history. No room coordinates are saved or sent to a peer. */
internal data class AimSample(val x:Float,val y:Float,val ring:Int,val reactionMs:Int)
internal data class MapFrame(val elapsed:Float,val team:Float,val rival:Float,val ownership:ByteArray)
internal data class MatchReview(val shots:List<AimSample>,val frames:List<MapFrame>,val previousBest:Int?) {
    val reactionMs:Int? get()=shots.asSequence().filter { it.ring!=0 }.map { it.reactionMs }
        .average().takeIf { it.isFinite() }?.roundToInt()
    companion object { val EMPTY=MatchReview(emptyList(),emptyList(),null) }
}

internal fun interface CellListener {
    fun changed(center:Vec3f,normal:Vec3f,old:Byte,next:Byte)
}

internal class TerritoryMap : CellListener {
    companion object {
        const val SIDE=17
        private const val HALF=SIDE/2
    }
    private var origin=Vec3f.ZERO
    private var right=Vec3f(1f,0f,0f)
    private var forward=Vec3f(0f,0f,-1f)
    private val ours=IntArray(SIDE*SIDE)
    private val theirs=IntArray(SIDE*SIDE)
    private val replay=ArrayList<MapFrame>()
    private var next=0f
    private var tick=0f
    val edges=ArrayDeque<Front>()
    data class Front(val p:Vec3f,val normal:Vec3f,val time:Float,val player:Boolean)

    fun reset(eye:Vec3f,look:Vec3f) {
        origin=eye
        forward=Vec3f(look.x,0f,look.z).let { if(it.lengthSquared()<.01f) Vec3f(0f,0f,-1f) else it.normalized() }
        right=forward.cross(Vec3f.UP)
        ours.fill(0)
        theirs.fill(0)
        replay.clear()
        edges.clear()
        tick=0f
        next=0f
    }

    override fun changed(center:Vec3f,normal:Vec3f,old:Byte,next:Byte) {
        val local=center-origin
        val x=(local.dot(right)*2.6f).roundToInt().coerceIn(-HALF,HALF)
        val y=(-local.dot(forward)*2.6f).roundToInt().coerceIn(-HALF,HALF)
        val key=(HALF+y)*SIDE+HALF+x
        if(old==next) return
        if(old==PaintOwner.PLAYER && ours[key]>0) ours[key]--
        if(old==PaintOwner.AI && theirs[key]>0) theirs[key]--
        if(next==PaintOwner.PLAYER) ours[key]++
        if(next==PaintOwner.AI) theirs[key]++
        if(old==PaintOwner.UNPAINTED && (ours[key]==0 || theirs[key]==0)) return
        if(edges.any { it.p.distanceSquaredTo(center)<.028f && tick-it.time<.30f }) return
        while(edges.size>=6) edges.removeFirst()
        edges.addLast(Front(center,normal,tick,next==PaintOwner.PLAYER))
    }

    /** Sign represents ownership, magnitude holds density. 127 denotes a contested cell. */
    fun frame(elapsed:Float,a:Float,b:Float,final:Boolean=false):MapFrame? {
        tick=elapsed
        while(edges.isNotEmpty() && tick-edges.first().time>.62f) edges.removeFirst()
        if(!final && elapsed<next) return null
        next=elapsed+.24f
        val board=ByteArray(ours.size) { i ->
            val m=ours[i];val n=theirs[i]
            when {
                m==0 && n==0 -> 0
                min(m,n)*3>=max(m,n) -> 127
                else -> ((if(m>n) 1 else -1)*min(110,18+max(m,n)*4)).toByte()
            }
        }
        val now=MapFrame(elapsed,a,b,board)
        if(final || replay.isEmpty() || elapsed-replay.last().elapsed>=.96f) replay.add(now)
        return now
    }
    fun history()=replay.toList()
}

/** Re-evaluate every few seconds, with hysteresis. Never changes the scoring or base difficulty. */
internal class SpiritPace {
    private var next=0f
    private var factor=1f
    fun reset(){ next=7f;factor=1f }
    fun scale(elapsed:Float,player:Float,ai:Float):Float {
        if(elapsed<next) return factor
        next=elapsed+3f
        val lead=(player-ai)/max(.75f,player+ai)
        val target=if(abs(lead)<.095f) 1f else (1f+lead*.43f).coerceIn(.72f,1.22f)
        factor+=(target-factor).coerceIn(-.085f,.085f)
        return factor
    }
}
