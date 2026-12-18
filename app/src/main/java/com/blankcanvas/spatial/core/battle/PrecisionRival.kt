package com.blankcanvas.spatial.core.battle

import kotlin.math.*
import com.blankcanvas.spatial.core.mesh.Vec3f

/** A visible aiming pass, one shot, then recovery. The hit uses the same ring test as the player. */
internal class PrecisionRival {
    private val face=Target(Vec3f(0f,0f,-2f),Vec3f(0f,0f,1f),1f)
    private var start=0f
    private var end=0f
    private var fired=false
    private var pass=0
    private var x=0f
    private var y=0f
    private var previous=Vec3f.ZERO
    private var combo=0
    var points=0
        private set
    var lastShot=-10f
        private set
    var lastRing=0
        private set
    var cursor=Vec3f.ZERO
        private set
    var lastGain=0
        private set
    private fun begin(at:Float,level:BattleDifficulty) {
        previous=Vec3f(x,y,0f)
        start=at
        val pace=when(level) {
            BattleDifficulty.EASY -> 2.36f
            BattleDifficulty.STANDARD -> 1.82f
            BattleDifficulty.INSANE -> 1.21f
        }
        end=start+pace*(1f+.145f*sin(pass*7.46f))
        val reach=when(level) {
            BattleDifficulty.EASY -> 1.28f
            BattleDifficulty.STANDARD -> 1.16f
            BattleDifficulty.INSANE -> .96f
        }
        val distance=reach*(.065f+.935f*abs(sin(4.01f+pass*2.134f)*cos(.31f*pass)))
        x=cos(pass*2.399f+.63f)*distance
        y=sin(pass*2.399f+.63f)*distance
        fired=false
        pass++
    }
    fun step(at:Float,level:BattleDifficulty):Int {
        if(pass==0) begin(0f,level)
        // Consume every scheduled shot exactly once, including after a slow rendering frame.
        while(true) {
            val shot=start+.82f*(end-start)
            if(at>=shot && !fired) {
                lastRing=face.ring(Vec3f.ZERO,Vec3f(x,y,-2f).normalized())
                combo=if(lastRing>0) combo+1 else 0
                lastShot=shot
                lastGain=roundPoints(lastRing,combo)
                points+=lastGain
                fired=true
            }
            if(at<end) break
            begin(end,level)
        }
        val t=((at-start)/(.82f*(end-start))).coerceIn(0f,1f)
        val k=t*t*(3f-2f*t)
        val wobble=sin(t*PI.toFloat())*.45f
        cursor=Vec3f(previous.x*(1-k)+x*k+wobble*sin(pass.toFloat()),
            previous.y*(1-k)+y*k+wobble*cos(pass.toFloat()),0f)
        return points
    }
}

internal fun roundPoints(ring:Int,combo:Int):Int {
    val base=when(ring) { 3->100;2->60;1->30;else->return 0 }
    return base+(combo-1).coerceIn(0,5)*10
}
