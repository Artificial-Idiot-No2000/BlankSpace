package com.blankcanvas.spatial.core.mesh

import kotlin.math.*

/** Bounded, lock-time reconstruction for *measured* vertical surfaces only.
 * Do not turn a room outline or an anchor's bounding box into a wall. A window
 * is independently paintable even when it is coplanar with the surrounding wall. */
internal object WindowSurface {
    private const val STEP=.035f
    private const val SOLID=1
    private const val GLASS=2
    private const val PROTECTED=4
    private const val POLYGON=8
    private const val SEEN=16
    private const val MAX_CELLS=52000

    private class Patch(val seed:Vec3f, val n:Vec3f, val measured:Boolean) {
        val u=Vec3f(n.z,0f,-n.x)
        var l=0f; var r=0f; var b=0f; var t=0f
        var area=0f
        var glass=0f
        fun include(p:Vec3f) {
            val x=(p-seed).dot(u)
            val y=p.y-seed.y
            l=min(l,x); r=max(r,x); b=min(b,y); t=max(t,y)
        }
    }
    private fun SpatialMeshChunkData.point(i:Int)=Vec3f(positions[3*i],positions[3*i+1],positions[3*i+2])
    private fun SemanticCategory.structural()=this==SemanticCategory.WALL || this==SemanticCategory.WINDOW
    private fun SemanticCategory.opening()=this==SemanticCategory.OPENING || this==SemanticCategory.DOOR

    private fun planes(room:List<SpatialMeshChunkData>, measured:List<SpatialMeshChunkData>):List<Patch> {
        val candidates=ArrayList<Patch>()
        for (source in listOf(measured,room)) for (m in source) {
            val tags=m.vertexSemantics
            val polygon=source===measured
            for(i in m.indices.indices step 3) {
                if (i+2>=m.indices.size) break
                val ia=m.indices[i]; val ib=m.indices[i+1]; val ic=m.indices[i+2]
                val ca=tags[ia]; val cb=tags[ib]; val cc=tags[ic]
                if (!ca.structural() || !cb.structural() || !cc.structural()) continue
                val a=m.point(ia); val b=m.point(ib); val c=m.point(ic)
                val cross=(b-a).cross(c-a)
                val area=cross.length()*.5f
                if (area !in .0002f..25f || abs(cross.y)>.36f*area) continue
                val n=Vec3f(cross.x,0f,cross.z).normalized()
                val center=(a+b+c)*(1f/3f)
                val patch=candidates.firstOrNull { p ->
                    abs(p.n.dot(n))>.982f && abs((center-p.seed).dot(p.n))<.045f
                } ?: run {
                    if (candidates.size<48) Patch(center,n,polygon).also(candidates::add) else null
                } ?: continue
                patch.include(a); patch.include(b); patch.include(c)
                patch.area+=area
                if (ca==SemanticCategory.WINDOW || cb==SemanticCategory.WINDOW || cc==SemanticCategory.WINDOW)
                    patch.glass+=area
            }
        }
        return candidates.filter { it.area>.105f && it.r-it.l>.15f && it.t-it.b>.15f }
            .sortedByDescending { (if(it.measured) 100f else 0f) + min(it.glass,3f)*8f + min(it.area,6f) }
            .take(10)
    }

    private class Grid(val p:Patch, val w:Int, val h:Int) {
        private val cells=IntArray(w*h)
        private val base=p.seed+p.u*(p.l-STEP*2)+Vec3f.UP*(p.b-STEP*2)

        fun project(m:SpatialMeshChunkData, measured:Boolean) {
            val tags=m.vertexSemantics
            val x=FloatArray(tags.size)
            val y=FloatArray(tags.size)
            val depth=FloatArray(tags.size)
            var any=false
            for (i in tags.indices) {
                val d=m.point(i)-base
                depth[i]=d.dot(p.n)
                x[i]=d.dot(p.u)/STEP-.5f
                y[i]=d.y/STEP-.5f
                if (abs(depth[i])<.20f) any=true
            }
            if (!any) return
            for (i in m.indices.indices step 3) {
                if (i+2>=m.indices.size) break
                val a=m.indices[i]; val b=m.indices[i+1]; val c=m.indices[i+2]
                val near=minOf(depth[a],depth[b],depth[c])
                val far=maxOf(depth[a],depth[b],depth[c])
                if (near>.2f || far<-.2f) continue
                val ca=tags[a]; val cb=tags[b]; val cc=tags[c]
                val opening=ca.opening() || cb.opening() || cc.opening()
                val coplanar=near>=-.060f && far<=.060f
                val bits=when {
                    opening -> PROTECTED
                    measured -> if (coplanar && ca==SemanticCategory.WINDOW &&
                        cb==ca && cc==ca) POLYGON else continue
                    !coplanar || !ca.structural() || !cb.structural() || !cc.structural() -> PROTECTED
                    ca==SemanticCategory.WINDOW && (cb==ca || cc==ca) ||
                        cb==SemanticCategory.WINDOW && cb==cc -> SOLID or GLASS
                    else -> SOLID
                }
                val left=max(0,ceil(minOf(x[a],x[b],x[c])).toInt())
                val right=min(w-1,floor(maxOf(x[a],x[b],x[c])).toInt())
                val bottom=max(0,ceil(minOf(y[a],y[b],y[c])).toInt())
                val top=min(h-1,floor(maxOf(y[a],y[b],y[c])).toInt())
                if (left>right || bottom>top) continue
                val dx=x[b]-x[a]; val dy=y[b]-y[a]
                val ex=x[c]-x[a]; val ey=y[c]-y[a]
                val det=dx*ey-dy*ex
                if (abs(det)<1e-5f) continue
                for(v in bottom..top) for(u in left..right) {
                    val sx=u-x[a]; val sy=v-y[a]
                    val s=(sx*ey-sy*ex)/det
                    val t=(sy*dx-sx*dy)/det
                    if(s>=-.0001f && t>=-.0001f && s+t<=1.0001f)
                        cells[v*w+u]=cells[v*w+u] or bits
                }
            }
        }

        /** Flood the negative space. A region touching the outside, a door, an
         * unclassified object, or a conflicting plane is never a candidate. */
        fun additions(index:Int, report:(String)->Unit):List<SpatialMeshChunkData> {
            // A measured window polygon may extend to the outer boundary of the
            // mesh (missing glass returns). Require independent coplanar WINDOW
            // hits before completing the measured portion. Grow only across
            // polygon cells, with one cell of clearance from conflicting labels.
            val observed=cells.count { it and POLYGON!=0 }
            val support=cells.count { it and (POLYGON or GLASS)==(POLYGON or GLASS) }
            val uncovered=cells.count { it and (POLYGON or SOLID or PROTECTED)==POLYGON }
            val permit=observed>=60 && support>=max(14,observed/18) && uncovered in 1..2400
            if (p.measured) report("window polygonCells=$observed shared=$support empty=$uncovered supported=$permit")
            val queue=IntArray(cells.size)
            val bins=Array(2) { ArrayList<Int>() }
            for (seed in cells.indices) {
                if (cells[seed] and (SOLID or PROTECTED or SEEN)!=0) continue
                var head=0; var tail=1
                queue[0]=seed; cells[seed]=cells[seed] or SEEN
                var minX=w; var maxX=0; var minY=h; var maxY=0
                val measuredOnly=permit && cells[seed] and POLYGON!=0
                var safe=true; var inside=true
                var sides=0; var glassSides=0
                while (head<tail) {
                    val j=queue[head++]
                    val x=j%w; val y=j/w
                    minX=min(x,minX); maxX=max(x,maxX); minY=min(y,minY); maxY=max(y,maxY)
                    if(cells[j] and POLYGON==0) inside=false
                    for (k in 0..3) {
                        val offset=when(k) { 0 -> if(x>0) -1 else 0
                            1 -> if(x<w-1) 1 else 0
                            2 -> if(y>0) -w else 0
                            else -> if(y<h-1) w else 0 }
                        if (offset==0) { safe=false; continue }
                        val z=j+offset
                        val flags=cells[z]
                        if(flags and PROTECTED!=0) safe=false
                        if(flags and SOLID!=0) {
                            sides++
                            if(flags and GLASS!=0) glassSides++
                        } else if(flags and (PROTECTED or SEEN)==0 &&
                            (!permit || (flags and POLYGON!=0)==measuredOnly)) {
                            cells[z]=flags or SEEN
                            queue[tail++]=z
                        }
                    }
                }
                if (!safe || sides<4) continue
                if (measuredOnly && (glassSides<3 || !inside)) continue
                if (permit && !measuredOnly) continue
                val window=glassSides*3>=sides || inside && glassSides>=2
                val width=maxX-minX+1; val height=maxY-minY+1
                val small=if(window) max(width,height)<=17 && min(width,height)<=8 && tail<=80
                    else max(width,height)<=6 && min(width,height)<=3 && tail<=12
                if (!small && !(inside && window && max(width,height)<=78 && tail<=2400)) continue
                if (glassSides>0 && !window) continue
                val dest=bins[if(window) 1 else 0]
                if (dest.size+tail<=2400) for(i in 0 until tail) dest.add(queue[i])
            }
            return bins.mapIndexedNotNull { bin,ids ->
                if (ids.isEmpty()) return@mapIndexedNotNull null
                val label=if(bin==1) SemanticCategory.WINDOW else SemanticCategory.WALL
                val verts=mutableMapOf<Int,Int>()
                val tris=IntArray(ids.size*6)
                fun vertex(x:Int,y:Int)=verts.getOrPut(y*(w+1)+x){ verts.size }
                for ((i,cell) in ids.withIndex()) {
                    val x=cell%w; val y=cell/w
                    val a=vertex(x,y); val b=vertex(x+1,y); val c=vertex(x+1,y+1); val d=vertex(x,y+1)
                    val n=i*6
                    tris[n]=a; tris[n+1]=b; tris[n+2]=c; tris[n+3]=a; tris[n+4]=c; tris[n+5]=d
                }
                val coords=FloatArray(verts.size*3)
                for ((k,v) in verts) {
                    val q=base+p.u*((k%(w+1))*STEP)+Vec3f.UP*((k/(w+1))*STEP)-p.n*.004f
                    coords[3*v]=q.x; coords[3*v+1]=q.y; coords[3*v+2]=q.z
                }
                SpatialMeshChunkData("repair_${index}_$bin",label.displayNameZh,coords,
                    RealMeshSource.computeSmoothNormals(coords,tris),tris,Array(verts.size) { label },
                    label, hasExtractedContours=true)
            }
        }
    }

    fun repair(room:List<SpatialMeshChunkData>, measured:List<SpatialMeshChunkData>, report:(String)->Unit={}):List<SpatialMeshChunkData> {
        if (room.sumOf { it.triangleCount.toLong() } > 120000) return room
        val locked=room.toMutableList()
        var cells=0
        for ((i,p) in planes(room,measured).withIndex()) {
            val w=ceil((p.r-p.l)/STEP).toInt()+5
            val h=ceil((p.t-p.b)/STEP).toInt()+5
            if (w !in 5..512 || h !in 5..512 || w*h>MAX_CELLS || cells+w*h>MAX_CELLS*4) continue
            cells+=w*h
            val grid=Grid(p,w,h)
            for (m in measured) grid.project(m,true)
            for (m in locked) grid.project(m,false)
            locked.addAll(grid.additions(i,report))
        }
        return locked
    }
}
