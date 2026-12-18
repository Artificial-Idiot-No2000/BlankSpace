package com.blankcanvas.spatial.core.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.audio.SpatialSoundManager.SoundEffect
import kotlin.math.sqrt

/** Headsets use this pool only for head-relative interface cues. All binder calls stay off the frame thread. */
internal class ShortCuePool(context: Context, emulator: Boolean) {
    private val worker = HandlerThread("CanvasCues").also { it.start() }
    private val handler = Handler(worker.looper)
    private val clips = IntArray(SoundEffect.entries.size)
    private val played = BooleanArray(clips.size)
    private val loaded = HashSet<Int>()
    private val streams = IntArray(16)
    private var cursor = 0
    private var pool: SoundPool? = null
    @Volatile private var closed = false
    @Volatile private var generation = 0
    @Volatile var muted = false
        set(value) {
            if (field == value) return
            field = value
            if (value) {
                generation++
                handler.post { streams.forEach { if (it != 0) pool?.stop(it) } }
            }
        }

    init {
        handler.post {
            if (closed) return@post
            runCatching {
                val audio = SoundPool.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    .setMaxStreams(8).build()
                pool = audio
                val bank = SoundEffect.entries.filter { emulator || it.flat }
                audio.setOnLoadCompleteListener { _, id, status ->
                    if (status == 0 && !closed) {
                        loaded.add(id)
                        if (loaded.size == bank.size) Log.i("CanvasCues", "ready count=" + bank.size)
                    } else if (!closed) Log.w("CanvasCues", "decode failed id=$id status=$status")
                }
                for (cue in bank) {
                    if (closed) break
                    runCatching {
                        context.assets.openFd(cue.assetPath.removePrefix("asset://")).use {
                            clips[cue.ordinal] = audio.load(it, 1)
                            check(clips[cue.ordinal] != 0)
                        }
                    }.onFailure { Log.w("CanvasCues", "Unable to preload " + cue.key, it) }
                }
            }.onFailure { Log.w("CanvasCues", "Audio pool unavailable", it) }
        }
    }

    fun play(cue: SoundEffect, volume: Float, offset: Vec3f, forward: Vec3f, pitch: Float) {
        if (closed || muted) return
        val requested = System.nanoTime()
        val ticket = generation
        val distance = offset.length().coerceAtLeast(.01f)
        val pan = StrokeAudio.pan(offset, forward)
        val gain = (volume / (1f + .12f * distance)).coerceIn(0f, 1f)
        val left = gain * sqrt(1f - .79f * pan.coerceAtLeast(0f))
        val right = gain * sqrt(1f + .79f * pan.coerceAtMost(0f))
        val intro = cue == SoundEffect.OPEN
        handler.post(object: Runnable {
            override fun run() {
                if (closed || muted || ticket != generation) return
                val id = clips[cue.ordinal]
                val age = System.nanoTime() - requested
                if (age > (if (intro) 1_100_000_000L else 230_000_000L)) return
                if (id !in loaded) {
                    if (intro) handler.postDelayed(this, 36)
                    return
                }
                val priority = when (cue) {
                    SoundEffect.HOVER, SoundEffect.SPRAY -> 0
                    SoundEffect.VICTORY, SoundEffect.GO, SoundEffect.SAVE, SoundEffect.END -> 2
                    else -> 1
                }
                val stream = pool?.play(id,left,right,priority,0,pitch.coerceIn(.85f,1.16f)) ?: return
                if (stream != 0) {
                    streams[cursor] = stream
                    cursor = (cursor + 1) % streams.size
                    if (!played[cue.ordinal]) {
                        played[cue.ordinal] = true
                        Log.i("CanvasCues", "played " + cue.key)
                    }
                }
            }
        })
    }

    fun release() {
        if (closed) return
        closed = true
        handler.post {
            pool?.setOnLoadCompleteListener(null)
            pool?.release()
            pool = null
            worker.quitSafely()
        }
    }
}
