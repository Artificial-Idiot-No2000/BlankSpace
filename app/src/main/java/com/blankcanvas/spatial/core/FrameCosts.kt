package com.blankcanvas.spatial.core

/** Per-window peaks in microseconds, including input callbacks delivered outside onFrameUpdate. */
internal class FrameCosts {
    enum class Stage { INPUT, POSE, FX, ROOM, AIM, MATCH, FILL, INK, SOUND, SPIRIT, PATCH, TARGET, HISTORY }
    private val peaks = LongArray(Stage.entries.size)
    private val calls = IntArray(Stage.entries.size)
    private var start = 0L

    fun begin(now: Long) { start = now }

    fun end(stage: Stage) {
        val now = System.nanoTime()
        note(stage, now - start)
        start = now
    }

    fun note(stage: Stage, ns: Long) {
        val i = stage.ordinal
        peaks[i] = maxOf(peaks[i], ns)
        calls[i]++
    }

    fun consume(): String = buildString {
        for (s in Stage.entries) {
            val i = s.ordinal
            if (calls[i] != 0) {
                append(' ').append(s.name.lowercase()).append("MaxUs=").append(peaks[i] / 1000)
                if (s == Stage.INPUT || s == Stage.SOUND || s == Stage.HISTORY) append(" n").append(s.name).append('=').append(calls[i])
            }
            calls[i] = 0
            peaks[i] = 0
        }
    }
}
