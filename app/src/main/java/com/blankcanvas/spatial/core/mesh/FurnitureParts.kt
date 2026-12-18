package com.blankcanvas.spatial.core.mesh

import com.blankcanvas.spatial.core.mesh.SemanticCategory.*
import kotlin.math.abs

/**
 * Attached parts of furniture frequently have their own unwelded surface. Nearby items
 * can also share a single SDK anchor. Use local contact, then require a plausible structure.
 * If a component could belong to two pieces, leave it individually selectable.
 */
internal object FurnitureParts {
    const val MAX_PARTS = 128

    fun eligible(type: SemanticCategory) = when (type) {
        CHAIR, TABLE, CABINET, SOFA, DOOR, WALL_ART, SCREEN, WINDOW -> true
        else -> false
    }

    fun group(table: RegionTable, shapes: Array<ObjectParts.Shape>) {
        if (shapes.size !in 2..MAX_PARTS || table.types.none(::eligible)) return
        val seen = BooleanArray(shapes.size)
        val queue = IntArray(shapes.size)
        var sofaGroups = 0
        var candidate: AssemblyAnchor? = null
        for (start in shapes.indices) {
            val category = table.types[start]
            if (seen[start] || !eligible(category) || shapes[start].area <= 0f) continue
            seen[start] = true
            queue[0] = start
            var n = 1
            var head = 0
            val gap = when (category) {
                SOFA, WINDOW, WALL_ART, SCREEN -> .005f
                else -> .012f
            }
            val bounds = ObjectParts.Shape()
            while (head < n) {
                val part = shapes[queue[head++]]
                bounds.include(part)
                for (i in shapes.indices) {
                    if (seen[i] || table.types[i] != category || shapes[i].area <= 0f) continue
                    if (!part.near(shapes[i],gap)) continue
                    seen[i] = true
                    queue[n++] = i
                }
            }
            if (category == SOFA) sofaGroups++
            if (n < 2) continue

            // A frame should surround the same panel. A door may also have small
            // attached fittings. Two leaves alongside each other are still two doors.
            fun centered(part: ObjectParts.Shape, depth: Float): Boolean {
                val tolerance = if (bounds.width > bounds.depth) depth else .16f*bounds.span
                val lateral = if (bounds.width > bounds.depth) .16f*bounds.span else depth
                return abs(part.x1+part.x0-bounds.x0-bounds.x1) <= 2*lateral &&
                    abs(part.z1+part.z0-bounds.z0-bounds.z1) <= 2*tolerance &&
                    abs(part.y1+part.y0-bounds.y0-bounds.y1) <= .34f*bounds.height
            }
            var cores = 0
            var seats = 0
            var rails = 0
            var ambiguous = false
            for (i in 0 until n) {
                val s = shapes[queue[i]]
                when (category) {
                    TABLE, CHAIR -> if (s.short >= .20f && s.span >= .24f && s.horizontal > .54f &&
                        s.height <= .47f*s.span) {
                        cores++
                        if (s.width < .52f*bounds.width || s.depth < .52f*bounds.depth) ambiguous = true
                    }
                    CABINET -> if (s.height > .30f && s.short > .15f) {
                        cores++
                        if (s.width < .60f*bounds.width || s.depth < .60f*bounds.depth) ambiguous = true
                    }
                    DOOR -> if (s.height > .9f && s.span > .40f) {
                        cores++
                        if (!centered(s,.19f) || s.span < .68f*bounds.span) ambiguous = true
                    }
                    WALL_ART, SCREEN, WINDOW -> {
                        if (s.span < .69f*bounds.span || s.height < .69f*bounds.height ||
                            !centered(s,.055f)) ambiguous = true
                        cores++
                    }
                    SOFA -> {
                        if (s.horizontal > .52f && s.short > .35f && s.area > .32f) seats++
                        if (s.short < .135f && s.span > .62f*bounds.span && s.height > .035f) rails++
                    }
                    else -> Unit
                }
            }
            if (ambiguous) continue
            val valid = when (category) {
                CHAIR -> cores == 1 && bounds.span < 1.5f && bounds.height < 1.8f
                TABLE -> cores == 1 && bounds.span < 4.8f && bounds.height < 1.75f
                CABINET -> cores > 0 && bounds.span < 3.6f && bounds.height < 3.3f
                DOOR -> cores > 0 && bounds.span < 2.3f && bounds.height < 3.3f
                WALL_ART, SCREEN, WINDOW -> cores >= 2 && bounds.span > .16f && bounds.height > .12f
                SOFA -> n >= 3 && bounds.height < 1.8f && bounds.span < 5.5f &&
                    (seats > 0 || rails >= 2) && seats != n
                else -> false
            }
            if (!valid) continue
            for (i in 0 until n) table.objects[queue[i]] = start
            if (category == SOFA && bounds.span > 1.2f && bounds.short > .48f) {
                val role = if (seats > 0) AssemblyAnchor.Role.CUSHIONS else AssemblyAnchor.Role.SOFA_FRAME
                val world = ObjectParts.Bounds()
                for (i in 0 until n) world.include(shapes[queue[i]].world)
                candidate = world.anchor(start,role)
            }
        }
        if (sofaGroups == 1 && table.anchor == null) table.anchor = candidate
    }
}
