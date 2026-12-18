package com.blankcanvas.spatial.core.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import com.blankcanvas.spatial.core.mesh.WorldVisualStyle
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.*
import kotlin.math.*

/** Short stereo sound beds. All oscillators land on an integer number of cycles per loop. */
internal object RoomTones {
    const val RATE=16000
    const val SECONDS=16
    const val FRAMES=SECONDS*RATE
    private const val TAU=2.0*PI
    private fun wave(frequency: Double, t: Double)=sin(TAU*frequency*t)
    private fun bell(t:Double, start:Double, pitch:Double):Double {
        val s=t-start
        if(s<0.0 || s>=3.5) return 0.0
        val envelope=min(1.0,s*70)*exp(-1.6*s)*min(1.0,3.5-s)
        return envelope*(wave(pitch,s)+.21*wave(pitch*2.008,s)+.10*wave(pitch*3.04,s))
    }

    fun make(style:WorldVisualStyle, poll:()->Unit={}):ShortArray {
        require(style.hasMobile)
        val samples=ShortArray(FRAMES*2)
        val random=java.util.Random(7199L+style.ordinal)
        var l=0.0
        var r=0.0
        var undertone=0.0
        for(i in 0 until FRAMES) {
            if(i%4096==0) poll()
            val t=i.toDouble()/RATE
            val swell=wave(.125,t)+.45*wave(.1875,t)
            val breeze=wave(.0625,t)
            // Cross the loop boundary at zero noise amplitude; the tonal layer stays phase continuous.
            val envelope=min(1.0,min(i,FRAMES-1-i)/(RATE*.38))
            val nl=random.nextDouble()-.5
            val nr=random.nextDouble()-.5
            l=l*.77+.23*nl
            r=r*.77+.23*nr
            undertone=undertone*.971+.0145*(nl+nr)
            val wind=envelope*(1.0+.36*swell+.14*breeze)
            val noiseGain:Double
            val wash:Double
            val note:Double
            when(style) {
                WorldVisualStyle.TIDAL_BAY -> {
                    noiseGain=wind*(.33+.18*swell)
                    wash=wind*undertone*2.1+.012*wave(82.5,t)
                    note=.029*bell(t,4.8,329.625)+.016*bell(t,5.15,493.875)
                }
                WorldVisualStyle.MIST_BAMBOO -> {
                    noiseGain=wind*.16
                    wash=wind*undertone*.73
                    note=.065*bell(t,1.94,783.99)+.052*bell(t,2.31,1174.66)+
                        .053*bell(t,9.26,659.25)+.032*bell(t,10.13,987.77)
                }
                else -> {
                    noiseGain=.032*wind
                    wash=(.82+.16*breeze)*(.043*wave(110.0,t)+.035*wave(164.8125,t)+.021*wave(220.0625,t))
                    note=.045*bell(t,2.15,440.0)+.036*bell(t,6.5,659.25)+.041*bell(t,10.6,554.375)
                }
            }
            samples[i*2]=((wash+l*noiseGain+note*(.81+.42*breeze)).coerceIn(-.58,.58)*32767).toInt().toShort()
            samples[i*2+1]=((wash+r*noiseGain+note*(.81-.42*breeze)).coerceIn(-.58,.58)*32767).toInt().toShort()
        }
        return samples
    }
}

/** One pending theme and one track. All audio service calls and PCM synthesis stay off the frame thread. */
internal class RoomSoundscape {
    val level = kotlinx.coroutines.flow.MutableStateFlow(.70f)
    private var requested:WorldVisualStyle?=null
    private var player:Job?=null

    @Synchronized fun select(scope:CoroutineScope, style:WorldVisualStyle?) {
        if(style==requested) return
        requested=style
        val previous=player
        previous?.cancel()
        if(style==null) return
        player=scope.launch(Dispatchers.IO) {
            previous?.join()
            delay(280)
            var track:AudioTrack?=null
            try {
                val ctx=currentCoroutineContext()
                val pcm=RoomTones.make(style) { ctx.ensureActive() }
                ensureActive()
                val source=AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(RoomTones.RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.size*2).build()
                track=source
                check(source.write(pcm,0,pcm.size)==pcm.size)
                check(source.setLoopPoints(0,RoomTones.FRAMES,-1)==AudioTrack.SUCCESS)
                ensureActive()
                source.setVolume(0f)
                source.play()
                for(i in 1..15) {
                    delay(38)
                    source.setVolume(i*.016f*level.value)
                }
                level.collect { value -> source.setVolume(value*.24f) }
            } catch(cancelled:CancellationException) {
                throw cancelled
            } catch(e:Exception) {
                Log.w("RoomSoundscape","Ambient track unavailable",e)
            } finally {
                track?.let {
                    runCatching { it.pause() }
                    runCatching { it.release() }
                }
            }
        }
    }
}
