package com.blankcanvas.spatial.core

import android.content.SharedPreferences
import kotlin.math.*
import com.blankcanvas.spatial.core.mesh.Vec3f

enum class RenderLevel(val title: String) { AUTO("自动"), LIGHT("流畅"), RICH("精细") }

data class StudioControls(
    val left: Boolean = false,
    val wrist: Boolean = true,
    val haptics: Boolean = true,
    val dockLow: Boolean = false,
    val pinned: Boolean = true,
    val quality: RenderLevel = RenderLevel.AUTO,
    val hideDock: Boolean = false,
    val dockHeight:Float=0f,
    val dockDepth:Float=0f,
    val dockPitch:Float=0f,
    val railRight:Boolean=false,
    val focus:Boolean=false,
    val ambience:Boolean=true,
    val motion:Boolean=true,
) {
    internal fun canVibrate(simulated: Boolean) = haptics && !simulated

    fun save(prefs: SharedPreferences?) {
        prefs?.edit()?.putBoolean("left",left)?.putBoolean("wrist",wrist)?.putBoolean("haptics",haptics)
            ?.putBoolean("low",dockLow)?.putBoolean("pinned",pinned)?.putString("quality",quality.name)
            ?.putFloat("height",dockHeight)?.putFloat("depth",dockDepth)?.putFloat("pitch",dockPitch)
            ?.putBoolean("rightRail",railRight)?.putBoolean("focus",focus)?.putBoolean("ambience",ambience)
            ?.putBoolean("motion",motion)?.apply()
    }
    companion object {
        fun read(p: SharedPreferences) = StudioControls(p.getBoolean("left",false),p.getBoolean("wrist",true),
            p.getBoolean("haptics",true),p.getBoolean("low",false),p.getBoolean("pinned",true),
            RenderLevel.entries.firstOrNull { it.name == p.getString("quality","") } ?: RenderLevel.AUTO,
            dockHeight=p.getFloat("height",0f).coerceIn(-.045f,.11f),
            dockDepth=p.getFloat("depth",0f).coerceIn(-.17f,.05f),
            dockPitch=p.getFloat("pitch",0f).coerceIn(-.30f,.40f),
            railRight=p.getBoolean("rightRail",false),focus=p.getBoolean("focus",false),
            ambience=p.getBoolean("ambience",true),motion=p.getBoolean("motion",true))
    }
}

/** The off hand rotates and scales in the artist's view plane. Regripping keeps the last pose. */
internal class Bimanual {
    private var baseline:Vec3f?=null
    private var baseAngle=0f
    private var baseScale=1f
    var angle=0f
        private set
    var scale=1f
        private set
    fun update(hand:Vec3f?,primary:Vec3f?,normal:Vec3f):Boolean {
        if(hand==null || primary==null) { baseline=null;return false }
        val span=primary-hand
        val planar=span-normal*span.dot(normal)
        if(planar.lengthSquared()<.007f) return false
        val start=baseline
        if(start==null) { baseline=planar;baseAngle=angle;baseScale=scale;return true }
        angle=baseAngle+atan2(normal.dot(start.cross(planar)),start.dot(planar))
        scale=(baseScale*planar.length()/start.length()).coerceIn(.15f,5f)
        return true
    }
    fun clear(){ baseline=null;angle=0f;scale=1f }
}

enum class QuickAction(val title: String) {
    PALETTE("色盘"), BRUSH("画笔"), PICK("取色"), ERASER("橡皮"), UNDO("撤销"), REDO("重做"), SAVE("保存"), TOOLS("菜单");

    companion object {
        fun fromStick(x: Float, y: Float): QuickAction? {
            if (x*x + y*y < .23f) return null
            val step = 2.0*PI/entries.size
            val index = (atan2(x,y)/step).roundToInt()
            return entries[(index+entries.size)%entries.size]
        }
    }
}

/**
 * One edit goes through on press. Display the time until the next edit on the
 * button. Start each repeat from the end of the previous restore, so a slow
 * frame can never cause multiple steps to run back-to-back.
 */
internal class HistoryHold(startMs: Long, private val emulator: Boolean = false) {
    private var sinceMs = startMs
    private var intervalMs = if (emulator) 1_000L else 800L
    private var lastPoll = startMs
    private var sawTrigger = false

    // A queued UP may arrive after a stalled emulator's timer. Never credit a
    // long stall, and honour an earlier release from a mirrored controller.
    // Mouse-only and hand inputs may have no controller signal at all.
    fun stillHeld(nowMs: Long, trigger: Boolean): Boolean {
        if (!emulator) return true
        if (sawTrigger && !trigger) return false
        sawTrigger = trigger
        sinceMs += (nowMs - lastPoll - 56L).coerceAtLeast(0L)
        lastPoll = nowMs
        return true
    }

    fun remaining(nowMs: Long) = (intervalMs - (nowMs - sinceMs)).coerceIn(0L, intervalMs)

    fun progress(nowMs: Long): Float = 1f - remaining(nowMs).toFloat() / intervalMs

    fun finishedStep(nowMs: Long) {
        intervalMs = 250L
        sinceMs = nowMs
        lastPoll = nowMs
    }
}

/** Use hysteresis so a single missed frame or a boundary crossing does not flicker the HUD. */
internal class RenderBudget {
    private var slow = 0
    private var healthy = 0
    var light = false
        private set
    private var delayedFrames = 0
    private var pressure = 0

    /** Do not wait for two complete reporting windows if frames are already over 100 ms. */
    fun observeGap(gapNs: Long) {
        delayedFrames = if (gapNs >= 100_000_000L) (delayedFrames + 1).coerceAtMost(3)
            else (delayedFrames - 1).coerceAtLeast(0)
        // A sustained 20–40 fps run never reaches 100 ms, but waiting for two 4 s
        // telemetry windows makes the first part of a short match particularly sluggish.
        val weight = when {
            gapNs >= 33_333_333L -> 2
            gapNs >= 25_000_000L -> 1
            else -> -2
        }
        pressure = (pressure + weight).coerceIn(0,12)
        if (delayedFrames == 3 || pressure == 12) {
            healthy = 0
            light = true
        }
    }

    fun interrupt() {
        pressure = 0
        delayedFrames = 0
        healthy = 0
        slow = 0
    }

    fun sample(fps: Float) {
        slow = if (fps < 52f) slow+1 else 0
        healthy = if (fps >= 58f) healthy+1 else 0
        if (slow>=2) light = true
        if (healthy>=3) {
            light = false
            interrupt()
        }
    }
}
