package com.blankcanvas.spatial.core.audio

import android.util.Log
import com.blankcanvas.spatial.core.mesh.Vec3f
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
class SpatialSoundManager {

    enum class SoundEffect(val key: String, val assetPath: String, val defaultVolume: Float) {
        SPRAY("paint_spray", "asset://audio/paint_spray.wav", 0.55f),
        POP("paint_pop", "asset://audio/paint_pop.wav", 0.72f),
        SEMANTIC_FILL("semantic_fill", "asset://audio/semantic_fill.wav", 0.90f),
        PAINT_BOMB("paint_bomb", "asset://audio/paint_bomb.wav", 0.95f),
        SPIRIT_HIT("spirit_hit", "asset://audio/spirit_hit.wav", 0.85f),
        SPIRIT_BURST("spirit_burst", "asset://audio/spirit_burst.wav", 1.0f),
        VICTORY("victory_chime", "asset://audio/victory_chime.wav", 0.95f),
    }

    val rootEntity: Entity = Entity().apply { setName("BlankCanvasAudioRoot") }

    private val emitters = ArrayList<Entity>(EMITTER_POOL_SIZE)
    private val resources = HashMap<SoundEffect, AudioResource>()
    private val controllers = HashMap<Pair<Int, SoundEffect>, AudioPlayerController>()
    private var nextEmitterIdx = 0
    private var lastSprayMs = 0L

    @Volatile
    var isMuted: Boolean = false

    @Volatile
    private var isReady: Boolean = false

    init {
        for (i in 0 until EMITTER_POOL_SIZE) {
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

    suspend fun loadAndPrepare() {
        if (isReady) return
        try {
            withContext(Dispatchers.IO) {
                coroutineScope {
                    SoundEffect.entries.map { sfx ->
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
                emitters.forEachIndexed { idx, entity ->
                    for (sfx in SoundEffect.entries) {
                        val res = resources[sfx] ?: continue
                        runCatching {
                            controllers[idx to sfx] = entity.prepareAudio(res)
                        }.onFailure {
                            Log.w(TAG, "Failed to prepare audio ${sfx.key}: ${it.message}")
                        }
                    }
                }
                isReady = true
            }
        } catch (t: Throwable) {
            Log.w(TAG, "SpatialSoundManager init warning: ${t.message}")
        }
    }

    fun playAt(sfx: SoundEffect, position: Vec3f, volumeScale: Float = 1.0f) {
        if (isMuted || !isReady) return

        // Throttle rapid continuous spray strokes so audio stays silky smooth
        if (sfx == SoundEffect.SPRAY) {
            val now = System.currentTimeMillis()
            if (now - lastSprayMs < 130L) return
            lastSprayMs = now
        }

        val idx = nextEmitterIdx
        nextEmitterIdx = (nextEmitterIdx + 1) % emitters.size
        val emitter = emitters[idx]

        runCatching {
            emitter.components[TransformComponent::class.java]?.position =
                Vector3(position.x, position.y, position.z)
            controllers[idx to sfx]?.apply {
                setVolume((sfx.defaultVolume * volumeScale).coerceIn(0f, 1f))
                stop()
                play()
            }
        }
    }

    fun release() {
        isReady = false
        controllers.values.forEach { runCatching { it.stop() } }
        controllers.clear()
        resources.clear()
    }

    companion object {
        private const val TAG = "SpatialSoundManager"
        private const val EMITTER_POOL_SIZE = 8
    }
}
