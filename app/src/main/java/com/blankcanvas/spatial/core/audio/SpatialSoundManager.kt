package com.blankcanvas.spatial.core.audio

import android.util.Log
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.paint.InkFinish
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ObjectAudioComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.audio.AudioPlayerController
import com.pico.spatial.core.ecs.audio.Directivity
import com.pico.spatial.core.ecs.audio.DistanceAttenuationMode
import com.pico.spatial.core.ecs.resource.AudioResource
import com.pico.spatial.core.math.Vector3
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/**
 * 3D spatial sound effects manager backed by PICO Spatial SDK's [ObjectAudioComponent]
 * and a pre-warmed emitter pool for stutter-free directional spray, splat, semantic fill,
 * AI spirit hit, Paint Burst, and victory chime playback.
 */
class SpatialSoundManager(
    private val emulator: Boolean = false,
    private val played: (Long) -> Unit = {},
) {
    private var cues: ShortCuePool? = null
    private val brush = StrokeAudio()
    private val times = LongArray(SoundEffect.entries.size) { -10_000L }
    @Volatile var effectsLevel = .80f
    @Volatile var active = true
        set(value) {
            field = value
            updateSilence()
        }
    var listener = Vec3f.ZERO
    var forward = Vec3f(0f, 0f, -1f)

    enum class SoundEffect(val key: String, val assetPath: String, val defaultVolume: Float, val flat: Boolean = false,
                           val spacing: Long = 75L) {
        OPEN("first_light", "asset://audio/first_light.wav", .84f, true, 1800),
        HOVER("ui_hover", "asset://audio/ui_hover.wav", .32f, true, 150),
        CLICK("ui_click", "asset://audio/ui_click.wav", .52f, true, 82),
        UNDO("ui_undo", "asset://audio/ui_undo.wav", .65f, true),
        REDO("ui_redo", "asset://audio/ui_redo.wav", .65f, true),
        SAVE("ui_save", "asset://audio/ui_save.wav", .73f, true, 380),
        LOCK("lock", "asset://audio/lock.wav", .69f, true, 500),
        TICK("ready", "asset://audio/ready.wav", .68f, true, 270),
        GO("go", "asset://audio/go.wav", .80f, true, 420),
        END("round_end", "asset://audio/round_end.wav", .77f, true, 700),
        NEON("ink_neon", "asset://audio/ink_neon.wav", .71f),
        PRISM("ink_prism", "asset://audio/ink_prism.wav", .71f),
        STARS("ink_stardust", "asset://audio/ink_stardust.wav", .68f),
        ERASE("ink_erase", "asset://audio/ink_erase.wav", .51f),
        SPRAY("paint_spray", "asset://audio/paint_spray.wav", .68f, spacing = 101),
        POP("paint_pop", "asset://audio/paint_pop.wav", 0.72f),
        SEMANTIC_FILL("semantic_fill", "asset://audio/semantic_fill.wav", 0.90f),
        PAINT_BOMB("paint_bomb", "asset://audio/paint_bomb.wav", 0.95f),
        SPIRIT_HIT("spirit_hit", "asset://audio/spirit_hit.wav", 0.85f),
        SPIRIT_BURST("spirit_burst", "asset://audio/spirit_burst.wav", 1.0f),
        VICTORY("victory_chime", "asset://audio/victory_chime.wav", 0.95f),
    }

    val rootEntity: Entity = Entity().apply { setName("BlankCanvasAudioRoot") }

    private val emitters = ArrayList<Entity>()
    private val resources = HashMap<SoundEffect, AudioResource>()
    private data class Voice(val emitter: Entity, val player: AudioPlayerController)
    private val voices = Array(SoundEffect.entries.size) { ArrayList<Voice>() }
    private val nextVoice = IntArray(SoundEffect.entries.size)
    private fun count(sfx: SoundEffect) = when (sfx) {
        SoundEffect.SPRAY -> 3
        SoundEffect.NEON, SoundEffect.PRISM, SoundEffect.STARS, SoundEffect.ERASE -> 2
        SoundEffect.POP, SoundEffect.SPIRIT_HIT -> 2
        else -> if (sfx.flat) 0 else 1
    }


    @Volatile
    var isMuted: Boolean = false
        set(value) {
            field = value
            updateSilence()
        }

    private fun updateSilence() {
        val silent = isMuted || !active
        cues?.muted = silent
        if (silent && isReady) voices.forEach { bank -> bank.forEach { runCatching { it.player.stop() } } }
    }

    @Volatile
    private var isReady: Boolean = false

    init {
        val total = if (emulator) 0 else SoundEffect.entries.sumOf(::count)
        for (i in 0 until total) {
            val emitter = Entity().apply {
                setName("SpatialSfxEmitter_$i")
                components.set(TransformComponent())
                components.set(
                    ObjectAudioComponent(
                        volume = 1.0f,
                        directivity = Directivity(0.45f, 1.5f),
                        distanceAttenuationMode = DistanceAttenuationMode.INVERSE_SQUARED,
                        reverbVolume = 0.55f,
                    ),
                )
            }
            emitters.add(emitter)
            rootEntity.addChild(emitter)
        }
    }

    suspend fun loadAndPrepare(context: android.content.Context?) {
        if (isReady) return
        if (context != null) {
            cues = ShortCuePool(context.applicationContext, emulator).also { it.muted = isMuted || !active }
        }
        if (emulator) {
            isReady = true
            return
        }
        try {
            withContext(Dispatchers.IO) {
                coroutineScope {
                    SoundEffect.entries.filterNot { it.flat }.map { sfx ->
                        sfx to async {
                            runCatching { AudioResource.load(name = sfx.key, path = sfx.assetPath) }
                                .onFailure { Log.w(TAG, "Failed to load ${sfx.assetPath}: ${it.message}") }
                                .getOrNull()
                        }
                    }.forEach { (sfx, deferred) ->
                        deferred.await()?.let { resources[sfx] = it }
                    }
                }
            }

            withContext(Dispatchers.Main) {
                var emitterIndex = 0
                // A dedicated pool per sound avoids creating every controller for every
                // emitter, and a new spray can no longer move a still-playing victory sound.
                for (sfx in SoundEffect.entries) {
                    val bank = voices[sfx.ordinal]
                    val resource = resources[sfx] ?: continue
                    repeat(count(sfx)) {
                        val emitter = emitters[emitterIndex++]
                        runCatching { bank.add(Voice(emitter, emitter.prepareAudio(resource))) }
                            .onFailure { Log.w(TAG, "Failed to prepare audio ${sfx.key}: ${it.message}") }
                    }
                }
                isReady = true
            }
        } catch (t: Throwable) {
            Log.w(TAG, "SpatialSoundManager init warning: ${t.message}")
        }
    }

    fun accent(cue: SoundEffect) = playAt(cue, listener)

    fun ink(point: Vec3f, material: InkFinish, erase: Boolean) {
        if (!isReady || !active || isMuted || effectsLevel <= 0f) return
        if (!brush.sample(point, android.os.SystemClock.uptimeMillis())) return
        val cue = if (erase) SoundEffect.ERASE else when (material) {
            InkFinish.NEON -> SoundEffect.NEON
            InkFinish.PRISM, InkFinish.AURORA -> SoundEffect.PRISM
            InkFinish.STARDUST, InkFinish.GALAXY, InkFinish.FIREFLY -> SoundEffect.STARS
            InkFinish.BLOOM -> SoundEffect.POP
            InkFinish.INK -> SoundEffect.SPRAY
        }
        playAt(cue, point, brush.gain, brush.rate)
    }

    fun playAt(sfx: SoundEffect, position: Vec3f, volumeScale: Float = 1f, pitch: Float = 1f) {
        if (isMuted || !active || !isReady || effectsLevel <= 0f || !volumeScale.isFinite()) return
        val now = android.os.SystemClock.uptimeMillis()
        val slot = sfx.ordinal
        if (now - times[slot] < sfx.spacing) return
        if (sfx == SoundEffect.HOVER && now - times[SoundEffect.CLICK.ordinal] < 180) return
        times[slot] = now
        val volume = (sfx.defaultVolume * volumeScale * effectsLevel).coerceIn(0f, 1f)
        if (emulator || sfx.flat) {
            val start = System.nanoTime()
            cues?.play(sfx, volume, if (sfx.flat) Vec3f.ZERO else position - listener, forward, pitch)
            played(System.nanoTime() - start)
            return
        }
        val bank = voices[slot]
        if (bank.isEmpty()) return
        val index = nextVoice[slot]
        nextVoice[slot] = (index + 1) % bank.size
        val voice = bank[index]
        val started = System.nanoTime()
        runCatching {
            voice.emitter.components[TransformComponent::class.java]?.position =
                Vector3(position.x, position.y, position.z)
            voice.player.apply {
                setVolume(volume)
                stop()
                play()
            }
        }
        played(System.nanoTime() - started)
    }

    fun release() {
        isReady = false
        cues?.release()
        cues = null
        for (bank in voices) {
            bank.forEach { runCatching { it.player.stop() } }
            bank.clear()
        }
        nextVoice.fill(0)
        times.fill(-10_000L)
        brush.reset()
        resources.clear()
    }

    companion object {
        private const val TAG = "SpatialSoundManager"
    }
}
