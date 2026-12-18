package com.blankcanvas.spatial.core.mesh

import com.blankcanvas.spatial.core.mesh.ObjectParts.Shape
import com.blankcanvas.spatial.core.mesh.SemanticCategory.*
import kotlin.math.abs

/** Geometry-only fallback for a completely unlabelled scan. Keep the original
 * parts, never join sources, and reject competing fixtures. No per-frame work. */
internal object UnlabelledParts {
    fun recognize(table: RegionTable, shapes: Array<Shape>) {
        if (shapes.size == 2) {
            panelPair(table,shapes)
            return
        }
        if (shapes.size !in 3..512) return
        // A body of revolution alone is ambiguous: it might also be a stool,
        // a vase or a bowl. Require one and only one possible pot or shade.
        val seed = shapes.indices.singleOrNull { i ->
            val body = shapes[i]
            table.types[i] == OTHER && body.solidBody() && body.y0<2.5f
        } ?: return
        val body = shapes[seed]
        if (body.height>=body.span*2.35f) return
        val reach = body.span*1.55f
        ObjectParts.follow(table,shapes,seed,.018f) { part ->
            part.x0<=body.x1+reach && part.x1>=body.x0-reach &&
                part.z0<=body.z1+reach && part.z1>=body.z0-reach &&
                part.y1<=body.y1+minOf(2.4f,6f*body.span) && part.y0>=body.y0-1.2f*body.span &&
                part.span<=body.span*4.7f && part.area<body.area*.8f
        }
        if (canopy(table,shapes,seed)) {
            confirm(table,seed,PLANT)
            return
        }
        reset(table,seed)
        if (shapes.size>24 || body.y0<.95f || body.hasFoot() || body.span<.14f) return
        ObjectParts.follow(table,shapes,seed,.021f) { part ->
            part.area < body.area*.55f && part.span <= 1.5f && part.height <= 2.5f
        }
        if (lamp(table,shapes,seed)) confirm(table,seed,LAMP) else reset(table,seed)
    }

    private fun canopy(table: RegionTable, shapes: Array<Shape>, seed: Int): Boolean {
        val pot=shapes[seed]
        var above=0
        var shoots=0
        var fine=0
        var area=0f
        var top=pot.y1
        for (i in shapes.indices) if (i!=seed && table.objects[i]==seed) {
            val part=shapes[i]
            if (part.y1<=pot.y1+.015f || part.y0<pot.y0-.01f) continue
            above++
            if (pot.near(part,.018f)) shoots++
            if (part.area < .12f*pot.area) fine++
            top=maxOf(top,part.y1)
            area+=part.area
        }
        return above>=3 && shoots>=2 && fine>=2 && top-pot.y1>.4f*pot.height && area>.08f*pot.area
    }

    private fun lamp(table: RegionTable, shapes: Array<Shape>, seed: Int): Boolean {
        val shade=shapes[seed]
        var base=0
        var stand=false
        var cable=false
        var cap=false
        for (i in shapes.indices) if (i!=seed && table.objects[i]==seed) {
            val p=shapes[i]
            if (p.y0<.58f && p.span>.16f && p.short>.65f*p.span && p.height<.065f && p.horizontal>.7f) base++
            if (p.height>.55f && p.y0<shade.y0-.45f && p.area<.12f*p.height) stand=true
            val centered = abs(p.x0+p.x1-shade.x0-shade.x1)<.10f && abs(p.z0+p.z1-shade.z0-shade.z1)<.10f
            if (centered && p.height>.3f && p.span<.05f && p.y1>shade.y1+.20f && p.near(shade,.021f)) cable=true
            if (centered && p.y0>2.15f && p.span in .05f.. .22f && p.height<.06f && p.horizontal>.4f) cap=true
        }
        return (base==1 && stand && !cap) || (base==0 && cap && cable)
    }

    private fun reset(table: RegionTable, seed: Int) {
        for (i in table.objects.indices) if (table.objects[i]==seed) table.objects[i]=i
    }

    private fun confirm(table: RegionTable, seed: Int, type: SemanticCategory) {
        for (i in table.objects.indices) if (table.objects[i]==seed) {
            table.types[i]=type
            table.details[i]=null
        }
    }

    /** A thin image and a registered surrounding frame are one item. Do not
     * infer a display from aspect ratio alone: its backing must be solid. */
    private fun panelPair(table: RegionTable, s: Array<Shape>) {
        val face=if (s[0].short <= s[1].short) 0 else 1
        if (table.types[face]!=WALL_ART || table.types[1-face]!=OTHER && table.types[1-face]!=WALL_ART) return
        val image=s[face]
        val back=s[1-face]
        // Centre in the panel plane. Along the normal the image usually
        // sits on the front of the backing, not through its middle.
        val lateral = if (image.width>image.depth) abs(image.x0+image.x1-back.x0-back.x1)
            else abs(image.z0+image.z1-back.z0-back.z1)
        if ((image.width>image.depth)!=(back.width>back.depth) || lateral>.04f ||
            image.short>.01f || back.short !in .008f.. .11f || !image.near(back,.005f) ||
            back.span !in image.span*.98f..image.span*1.2f ||
            back.height !in image.height*.98f..image.height*1.2f ||
            abs(image.y0+image.y1-back.y0-back.y1)>.04f) return
        val type = when {
            back.area < .75f*image.area && back.triangles>=8 -> WALL_ART
            back.area >= image.area && back.triangles>=16 && back.short>=.025f &&
                image.span/image.height in 1.55f..1.83f -> SCREEN
            else -> return
        }
        table.objects[1-face]=face
        table.types.fill(type)
        table.details.fill(null)
    }
}
