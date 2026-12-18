package com.blankcanvas.spatial.core.mesh

import kotlin.math.abs
import kotlin.math.sqrt

/** Descriptive geometry hints. Weak evidence must not change the room-wide fill category. */
internal enum class PartHint(val label: String) {
    POT("花盆"), LEAVES("枝叶"), VESSEL("器皿"), PANEL("竖框"), FACADE("面板"), PILLOW("枕垫"), MAT("平铺面"),
    COVER("地垫")
}

/** Conservative component-level refinements. Only record potential cross-anchor matches here. */
internal object ObjectParts {
    internal open class Bounds {
        var x0 = Float.MAX_VALUE
        var y0 = Float.MAX_VALUE
        var z0 = Float.MAX_VALUE
        var x1 = -Float.MAX_VALUE
        var y1 = -Float.MAX_VALUE
        var z1 = -Float.MAX_VALUE

        fun expand(x: Float,z: Float) {
            x0=minOf(x0,x); x1=maxOf(x1,x)
            z0=minOf(z0,z); z1=maxOf(z1,z)
        }

        fun include(other: Bounds) {
            x0 = minOf(x0,other.x0); y0 = minOf(y0,other.y0); z0 = minOf(z0,other.z0)
            x1 = maxOf(x1,other.x1); y1 = maxOf(y1,other.y1); z1 = maxOf(z1,other.z1)
        }

        fun anchor(group: Int, role: AssemblyAnchor.Role) =
            AssemblyAnchor(group,role,x0,y0,z0,x1,y1,z1)
    }

    internal class Shape : Bounds() {
        // All shapes of an anchor share the same local frame. A different scan
        // may have a different frame, so cross-anchor tests retain world bounds.
        private var source: Bounds? = null
        val world: Bounds get() = source ?: this

        fun startProjection() {
            source = Bounds().also { it.include(this) }
            x0=Float.MAX_VALUE; x1=-Float.MAX_VALUE
            z0=Float.MAX_VALUE; z1=-Float.MAX_VALUE
        }

        private var axialCos = 0f
        private var axialSin = 0f
        var area = 0f
        var ax = 0f
        var ay = 0f
        private var signedY = 0f
        var az = 0f
        var triangles = 0
        private var largest = 0f
        private var nx = 0f
        private var nz = 0f
        private var d0 = Float.MAX_VALUE
        private var d1 = -Float.MAX_VALUE
        private var u0 = Float.MAX_VALUE
        private var u1 = -Float.MAX_VALUE
        val width get() = x1-x0
        val height get() = y1-y0
        val depth get() = z1-z0
        val span get() = maxOf(width,depth)
        val short get() = minOf(width,depth)
        val horizontal get() = ay / area

        private fun point(p: FloatArray,i: Int) {
            expand(p[i],p[i+2])
            y0=minOf(y0,p[i+1]); y1=maxOf(y1,p[i+1])
        }

        fun face(p: FloatArray,a: Int,b: Int,c: Int,axes: FurnitureAxes?) {
            point(p,a); point(p,b); point(p,c)
            val u=p[b]-p[a]; val v=p[b+1]-p[a+1]; val w=p[b+2]-p[a+2]
            val x=p[c]-p[a]; val y=p[c+1]-p[a+1]; val z=p[c+2]-p[a+2]
            val cx=v*z-w*y; val cy=w*x-u*z; val cz=u*y-v*x
            val size=sqrt(cx*cx+cy*cy+cz*cz)*.5f
            ax+=abs(cx)*.5f; ay+=abs(cy)*.5f; az+=abs(cz)*.5f
            area+=size
            signedY+=cy*.5f
            axes?.add(cx,cy,cz,size)
            // A diagonal flat body can have equal X and Z projections. The
            // two components below measure directionality in any orientation.
            if (size > 1e-9f) {
                val scale = .25f/size
                axialCos += (cx*cx-cz*cz)*scale
                axialSin += 2f*cx*cz*scale
            }
            triangles++
            if (size>largest && abs(cy)<.18f*size) {
                val norm=sqrt(cx*cx+cz*cz)
                nx=cx/norm; nz=cz/norm
                planeOffset=p[a]*nx+p[a+2]*nz
                largest=size
            }
        }

        fun measurePanel(p: FloatArray,i: Int) {
            // Project along the largest vertical face. A rotated wall need not line up with X or Z.
            val d=p[i]*nx+p[i+2]*nz
            val u=p[i]*nz-p[i+2]*nx
            u0=minOf(u0,u); u1=maxOf(u1,u)
            d0=minOf(d0,d); d1=maxOf(d1,d)
        }

        private val directionality get() = axialCos*axialCos+axialSin*axialSin

        /** Large connected returns between structural planes can survive even when
         * an entire scan arrives without labels. A lone door, picture, floor rug
         * or tall flat screen should not by itself trigger a new partition. */
        fun roomCorner(): Boolean {
            val vertical = area-ay
            return y0<=.85f && height>=2f && vertical>=7f && largest>0f &&
                directionality < .85f*vertical*vertical
        }

        private var planeOffset = 0f
        private var flatArea = 0f
        private var depthFromWall = 0f
        private var parallelArea = 0f
        private var perpendicularArea = 0f

        /** A wavy curtain can be taller than a door. Require substantial
         * upright surfaces in two directions, aligned within about 6° of
         * the largest face or its perpendicular. Winding is irrelevant. */
        fun measureCorner(p: FloatArray, a: Int, b: Int, c: Int) {
            val u=p[b]-p[a]; val v=p[b+1]-p[a+1]; val w=p[b+2]-p[a+2]
            val x=p[c]-p[a]; val y=p[c+1]-p[a+1]; val z=p[c+2]-p[a+2]
            val cx=v*z-w*y; val cy=w*x-u*z; val cz=u*y-v*x
            val length = sqrt(cx*cx+cy*cy+cz*cz)
            if (abs(cy)>.09f*length) return
            val dot = abs(cx*nx+cz*nz)
            if (dot>.995f*length) {
                parallelArea += length*.5f
                if (abs(p[a]*nx+p[a+2]*nz-planeOffset)<.03f &&
                    abs(p[b]*nx+p[b+2]*nz-planeOffset)<.03f &&
                    abs(p[c]*nx+p[c+2]*nz-planeOffset)<.03f) flatArea += length*.5f
            } else if (dot<.1f*length) {
                perpendicularArea += length*.5f
                val far = maxOf(abs(p[a]*nx+p[a+2]*nz-planeOffset),abs(p[b]*nx+p[b+2]*nz-planeOffset),
                    abs(p[c]*nx+p[c+2]*nz-planeOffset))
                depthFromWall = maxOf(depthFromWall,far)
            }
        }

        fun confirmedCorner() = depthFromWall>=1.3f && minOf(flatArea,perpendicularArea)>=2.8f &&
            parallelArea+perpendicularArea >= .72f*(area-ay)

        fun uprightWall() = y0<=.85f && height>=2f && area>=3f && horizontal<.08f &&
            directionality>.9f*area*area

        fun floorPlane() = short>2.5f && horizontal>.985f && area<=1.08f*width*depth &&
            (y0 in -.55f.. .55f && height<.035f && area>16f ||
                y0 in -.75f.. .75f && height<.07f && area>36f)

        fun overhead() = y0>2.05f && height<.09f && horizontal>.965f && area>1.5f && short>.78f

        // Double-sided hanging panels are not solid evidence of a ceiling.
        fun overheadSheet() = overhead() && (height<.016f || abs(signedY)>.55f*ay)

        private var baseRadius2 = 0f
        private var widestRadius2 = 0f

        fun measureFoot(p: FloatArray, i: Int) {
            val b = world
            val x = p[i]-(b.x0+b.x1)*.5f
            val z = p[i+2]-(b.z0+b.z1)*.5f
            val r2 = x*x+z*z
            widestRadius2 = maxOf(widestRadius2,r2)
            if (p[i+1] <= b.y0+height*.15f) baseRadius2 = maxOf(baseRadius2,r2)
        }

        // Broad-bottomed shades and stools are also round. Only give an
        // unknown object a vessel hint when it has a distinct smaller foot.
        fun solidBody() = widestRadius2>0f && area>=1.8f*(4f*widestRadius2)
        fun hasFoot() = baseRadius2>0f && baseRadius2<.8f*widestRadius2

        fun smallFrame() = largest>0f && y0>.62f && height in .22f.. .82f &&
            u1-u0 in .16f.. .72f && d1-d0 < minOf(.16f,.4f*(u1-u0)) &&
            directionality>.44f*area*area

        fun picture(): Boolean {
            val length=u1-u0
            return largest>0f && sqrt(ax*ax+az*az) >= area*.86f && length in .43f..3.2f && height in .28f..2.4f &&
                d1-d0 <= minOf(.082f,minOf(length,height)*.18f) && area/(length*height) in .62f..2.65f
        }

        /** A door or front panel attached to a case of the same height should not
         * be interpreted as a picture. Compare the entire body, not just the front. */
        fun backedBy(case: Shape): Boolean = case !== this && case.short > .13f && case.area > .20f &&
            abs(y0-case.y0) < .065f && abs(y1-case.y1) < .065f && near(case,.028f) &&
            case.span >= span*.72f && case.span <= span*1.45f

        fun roundBody() = height in .075f.. .68f && span in .074f.. .78f &&
            short > span*.80f && height/span in .42f..2.65f && horizontal in .08f.. .65f &&
            directionality < .0256f*area*area && area>.024f && area/(span*height) in 1.05f..6.6f

        fun near(b: Shape, gap: Float) = x1+gap>=b.x0 && b.x1+gap>=x0 &&
            y1+gap>=b.y0 && b.y1+gap>=y0 && z1+gap>=b.z0 && b.z1+gap>=z0

        fun onBed(b: Shape): Boolean {
            if (!near(b,.085f)) return false
            val x=minOf(x1,b.x1)-maxOf(x0,b.x0)
            val z=minOf(z1,b.z1)-maxOf(z0,b.z0)
            return x>0f && z>0f && x*z>=minOf(b.width*b.depth,width*depth)*.64f
        }
    }

    /** Returns a per-face mask only if previously unlabelled architecture
     * needs a second pass with the same corner rules as SDK-labelled walls. */
    fun refine(d: SpatialMeshChunkData, layout: MeshRegions, uncertain: BooleanArray? = null,
        unlabelled: Boolean = false, architectural: BooleanArray? = null): BooleanArray? {
        val table=layout.source
        val types=table.types
        // Bound attachment searches on noisy scans. Ordinary tables, chairs etc. need no shape work.
        if (types.size>1024 || types.none { it == SemanticCategory.WALL || it == SemanticCategory.OTHER ||
                it == SemanticCategory.LAMP || it == SemanticCategory.PLANT || it == SemanticCategory.BED ||
                it == SemanticCategory.WALL_ART || (types.size > 1 && FurnitureParts.eligible(it)) }) return null
        if (types.size==1 && types[0]==SemanticCategory.WALL &&
            d.indices.any { it in 0 until d.vertexCount && d.positions[it*3+1] <= 2.05f }) return null
        val shapes=Array(types.size) { Shape() }
        val axes = if (types.size in 2..FurnitureParts.MAX_PARTS && types.any { FurnitureParts.eligible(it) ||
            it==SemanticCategory.OTHER || it==SemanticCategory.BED }) FurnitureAxes() else null
        val p=d.positions
        val idx=d.indices
        for (t in layout.faces.indices) {
            val k=t*3
            val a=idx[k]; val b=idx[k+1]; val c=idx[k+2]
            if (a !in 0 until d.vertexCount || b !in 0 until d.vertexCount || c !in 0 until d.vertexCount) continue
            shapes[layout.faces[t]].face(p,a*3,b*3,c*3,axes)
        }
        if (unlabelled && shapes.indices.any { types[it]==SemanticCategory.OTHER && shapes[it].roomCorner() }) {
            val corners = BooleanArray(shapes.size) { types[it]==SemanticCategory.OTHER && shapes[it].roomCorner() }
            for (t in layout.faces.indices) {
                val component = layout.faces[t]
                if (!corners[component]) continue
                val k = t*3
                val a = idx[k]
                val b = idx[k+1]
                val c = idx[k+2]
                if (a !in 0 until d.vertexCount || b !in 0 until d.vertexCount || c !in 0 until d.vertexCount) continue
                shapes[component].measureCorner(p,a*3,b*3,c*3)
            }
            for (i in corners.indices) corners[i] = corners[i] && shapes[i].confirmedCorner()
            if (corners.any { it }) return BooleanArray(layout.faces.size) { corners[layout.faces[it]] }
        }
        axes?.project(d,layout,shapes)
        val room = architectural != null || unlabelled && shapes.any { it.area>8f && it.overheadSheet() } &&
            shapes.any { it.uprightWall() }
        val upright = BooleanArray(types.size)
        var hasPanel=false
        var hasVessel=false
        for (i in types.indices) {
            val s=shapes[i]
            if (s.area<1e-6f || uncertain?.get(i) == true) continue
            val type=types[i]
            if (type==SemanticCategory.WALL && s.overhead() ||
                type==SemanticCategory.OTHER && s.overheadSheet()) {
                types[i]=SemanticCategory.CEILING
            } else if (type==SemanticCategory.OTHER && s.floorPlane()) {
                types[i]=SemanticCategory.FLOOR
            } else if (room && type==SemanticCategory.OTHER && s.uprightWall()) {
                types[i]=SemanticCategory.WALL
            } else if (architectural?.get(i)==true) {
                continue
            } else if ((type==SemanticCategory.LAMP || type==SemanticCategory.OTHER) &&
                s.y0 in .62f..3.05f && s.horizontal<.3f && s.height>=.22f && s.span>.11f) {
                upright[i]=true
                hasPanel=true
            }
            if (types[i]==SemanticCategory.OTHER) {
                table.details[i]=when {
                    (s.triangles>=84 || unlabelled && s.triangles>=24) && s.roundBody() -> { hasVessel=true; PartHint.VESSEL }
                    s.height<.035f && s.short>.72f && s.horizontal>.96f && s.y0<.55f -> PartHint.MAT
                    else -> null
                }
            } else if (type==SemanticCategory.BED && s.height in .13f.. .53f &&
                s.span in .30f..1.15f && s.short in .22f.. .82f && s.horizontal>.42f) {
                table.details[i]=PartHint.PILLOW
            }
        }
        if (hasPanel || hasVessel) {
            for (t in layout.faces.indices) {
                val r=layout.faces[t]
                val vessel = table.details[r] == PartHint.VESSEL
                if (upright[r] || vessel) for (j in 0..2) {
                    val v=idx[t*3+j]
                    if (v !in 0 until d.vertexCount) continue
                    if (upright[r]) shapes[r].measurePanel(p,v*3)
                    if (vessel) shapes[r].measureFoot(p,v*3)
                }
            }
            if (hasVessel) for (i in types.indices) {
                if (table.details[i]==PartHint.VESSEL && (shapes[i].triangles<84 ||
                    !shapes[i].hasFoot() || !shapes[i].solidBody())) table.details[i]=null
            }
            for (i in types.indices) if (upright[i]) {
                val s=shapes[i]
                if (types[i]==SemanticCategory.OTHER && s.smallFrame()) table.details[i]=PartHint.PANEL
                if (s.y0<.78f || s.horizontal>=.14f || s.area<=.30f || !s.picture()) continue
                if (types[i] == SemanticCategory.OTHER && shapes.any { shapes[i].backedBy(it) }) {
                    table.details[i] = PartHint.FACADE
                } else if (types[i]==SemanticCategory.OTHER && (room ||
                    shapes.size>2 && shapes.any { it!==s && it.area>.08f && it.near(s,.06f) })) {
                    // Furniture backs, cabinet fronts and wall panels can
                    // resemble a print. Keep the original unknown category.
                    continue
                } else {
                    types[i] = SemanticCategory.WALL_ART
                    table.details[i] = null
                }
            }
        }
        if (unlabelled) UnlabelledParts.recognize(table,shapes)
        for (i in types.indices) if (types[i]==SemanticCategory.WALL_ART) {
            table.panelAxis[i] = if (shapes[i].ax>shapes[i].az) 2 else 1
        }
        if (SemanticCategory.PLANT in types) groupPlant(table,shapes)
        if (!unlabelled && SemanticCategory.LAMP in types && types.size<=64) groupLamp(table,shapes)
        if (SemanticCategory.BED in types && types.size<=64) groupBedding(table,shapes)
        // Inferred pairs were already checked for exact registration.
        // A looser furniture pass could reconnect two rejected panels.
        if (!unlabelled) FurnitureParts.group(table,shapes)
        return null
    }

    /** Only follow short connections to the seed. A tall crown may be nowhere near
     * the pot, but each branch should touch a stem. A disconnected leaf stays separate. */
    internal inline fun follow(table: RegionTable, shapes: Array<Shape>, seed: Int, gap: Float,
                              eligible: (Shape) -> Boolean) {
        val queue = IntArray(shapes.size)
        var head = 0
        var n = 1
        queue[0] = seed
        val category = table.types[seed]
        while (head < n) {
            val parent = shapes[queue[head++]]
            for (i in shapes.indices) {
                if (table.objects[i] == seed || table.types[i] != category) continue
                val part = shapes[i]
                if (part.near(parent,gap) && eligible(part)) {
                    queue[n++] = i
                    table.objects[i] = seed
                }
            }
        }
    }

    private fun groupPlant(table: RegionTable, s: Array<Shape>) {
        var seed = -1
        var count = 0
        for (i in s.indices) if (table.types[i] == SemanticCategory.PLANT && s[i].roundBody() &&
            s[i].triangles >= 24 && s[i].height < s[i].span*2.35f) {
            table.details[i] = PartHint.POT
            count++
            seed = i
        }
        if (count != 1) return
        val pot = s[seed]
        val reach = pot.span*1.55f
        follow(table,s,seed,.018f) { part ->
            part.x0 <= pot.x1+reach && part.x1 >= pot.x0-reach &&
            part.z0 <= pot.z1+reach && part.z1 >= pot.z0-reach &&
            part.y1 <= pot.y1+minOf(2.4f,6f*pot.span) && part.y0 >= pot.y0-1.2f*pot.span &&
            part.span <= pot.span*4.7f
        }
        for (i in s.indices) if (i != seed && table.objects[i] == seed &&
            s[i].y1 > pot.y1+.015f && s[i].y0 >= pot.y0-.01f) table.details[i] = PartHint.LEAVES
    }

    private fun groupLamp(table: RegionTable, s: Array<Shape>) {
        val lamp = s.indices.filter { table.types[it] == SemanticCategory.LAMP }
        // A shade is a unique anchor. Multiple sizable shades could be neighbouring lamps.
        // A long, bent support can have a shade's surface area but covers only
        // a small fraction of its span by height.
        val seed = lamp.singleOrNull {
            val part = s[it]
            part.span >= .12f && part.height >= .08f && part.area > .13f &&
                part.area >= .16f * part.span * part.height
        }
        if (seed != null) {
            follow(table,s,seed,.021f) { it.span <= 1.5f && it.height <= 2.5f }
            table.anchor = s[seed].world.anchor(seed,AssemblyAnchor.Role.SHADE)
        } else if (lamp.isNotEmpty() && lamp.size == s.size) {
            // A small independent light source is eligible only if a unique shade contains it.
            val core = lamp.maxBy { s[it].area }
            val bulb = s[core]
            if (bulb.span !in .016f.. .13f || bulb.short < .45f*bulb.span ||
                bulb.height !in .016f.. .17f || bulb.triangles < 20 ||
                lamp.any { s[it].span > bulb.span || s[it].height > bulb.height || !s[it].near(bulb,.009f) }) return
            for (i in lamp) table.objects[i] = core
            table.anchor = bulb.world.anchor(core,AssemblyAnchor.Role.BULB)
        }
    }

    private fun groupBedding(table: RegionTable, s: Array<Shape>) {
        val layers=s.indices.filter { table.types[it]==SemanticCategory.BED && s[it].short>.65f &&
            s[it].span>1.12f && s[it].height<.65f && s[it].horizontal>.50f }
        val bed=layers.maxByOrNull { s[it].area } ?: return
        if (layers.any { !s[it].onBed(s[bed]) }) return
        if (table.anchor == null) table.anchor = s[bed].world.anchor(bed,AssemblyAnchor.Role.BED_LAYER)
        for (i in s.indices) if (table.types[i]==SemanticCategory.BED && layers.any { s[it].onBed(s[i]) })
            table.objects[i]=bed
    }
}
