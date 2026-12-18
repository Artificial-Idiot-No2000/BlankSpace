package com.blankcanvas.spatial.core.paint

import com.blankcanvas.spatial.core.mesh.Vec3f

/** A cue belongs to a face of the final, ordered preview. Its basis and
 * origin are in the same model space as the art, so zoom and rotation are free. */
internal class ExhibitCue(val triangle: Int, val light: InkLight)

/** Short-lived library-worker data, only for an animated single-work preview.
 * Keep one code per potential ink face, never a copy of the painting or image.
 * Apply the overlay budget after sorting, visibility filtering and thinning. */
internal class ExhibitInk(private val first: Int, count: Int, sheets: List<BoardBackdrop>) {
    private val flags = IntArray(count)
    private val boards = sheets.map { it.board }

    fun remember(t: Int, code: Int) { flags[t-first] = code }
    fun marked(t: Int) = t >= first && flags[t-first] != 0

    fun bind(art: Exhibit, active: InkAnchors, source: (Int) -> Int): List<ExhibitCue> {
        val cues = ArrayList<ExhibitCue>(minOf(active.count, InkAnimation.LIMIT))
        fun vertex(i: Int) = Vec3f(art.coords[i], art.coords[i+1], art.coords[i+2])
        active.select(InkAnimation.LIMIT) { i, order ->
            val code = flags[source(i)-first]
            val id = code ushr 30
            val board = if (id == 0) null else boards.firstOrNull { it.id == id } ?: return@select
            val j = i*9
            // Apply paper-edge clipping in the original board coordinates.
            val light = InkLight.read(vertex(j), vertex(j+3), vertex(j+6), art.rgba[i], code, order, board)
                ?: return@select
            cues.add(ExhibitCue(i, light.relativeTo(art.center)))
        }
        return cues
    }
}
