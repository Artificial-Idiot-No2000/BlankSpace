package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.*
import kotlin.math.*

/** A measured polygon, already transformed into the mesh tracking coordinate frame.
 * An SDK bounding rectangle is never admitted as evidence. */
internal class PlaneEvidence private constructor(
    val label: SemanticCategory, val origin: Vec3f, val normal: Vec3f,
    private val points: List<Vec3f>, private val ids: IntArray
) {
    fun contains(p: Vec3f): Boolean {
        var i = 0
        while (i+2 < ids.size) {
            val a=points[ids[i++]]; val b=points[ids[i++]]; val c=points[ids[i++]]
            val ab=b-a; val ac=c-a; val q=p-a
            val u=ab.dot(ab); val v=ab.dot(ac); val w=ac.dot(ac)
            val det=u*w-v*v
            if (det < 1e-10f) continue
            val s=ab.dot(q); val t=ac.dot(q)
            val x=s*w-t*v; val y=t*u-s*v
            if (x >= -det*.001f && y >= -det*.001f && x+y <= det*1.001f) return true
        }
        return false
    }

    companion object {
        fun measured(label:SemanticCategory, points:List<Vec3f>, ids:IntArray):PlaneEvidence? {
            if (points.size !in 3..2048 || ids.size !in 3..3072 || ids.size%3!=0 ||
                ids.any { it !in points.indices } || points.any { !it.lengthSquared().isFinite() }) return null
            var axis=Vec3f.ZERO
            var origin=points.first()
            for (i in ids.indices step 3) {
                val a=points[ids[i]]
                val n=(points[ids[i+1]]-a).cross(points[ids[i+2]]-a)
                if (n.lengthSquared()>axis.lengthSquared()) { axis=n; origin=a }
            }
            if (axis.lengthSquared()<1e-7f) return null
            val normal=axis.normalized()
            if (points.any { abs((it-origin).dot(normal))>.009f }) return null
            return PlaneEvidence(label,origin,normal,points,ids)
        }
    }
}

internal fun SpatialMeshChunkData.rebuilt(p:FloatArray, triangles:IntArray=indices,
    labels:Array<SemanticCategory> = vertexSemantics):SpatialMeshChunkData =
    SpatialMeshChunkData(id,displayName,p,RealMeshSource.computeSmoothNormals(p,triangles),
        triangles,labels,primaryCategory,FeatureContours.extract(p,triangles,labels),true,sourceGroupId)

/** Applied once when locking an unpainted scan. The topology, object identity, and
 * every mixed or sharply folded seam are preserved. No geometric hole filling here. */
internal object StructuralFit {
    private val eligible=setOf(SemanticCategory.FLOOR,SemanticCategory.CEILING,
        SemanticCategory.TABLE,SemanticCategory.WALL)
    private class Node(val pos:Vec3f,val category:SemanticCategory) {
        var fixed=false
        var group=-1
        var next=pos
    }
    private class Face(val a:Int,val b:Int,val c:Int,val n:Vec3f,val area:Float)
    private data class Key(val x:Int,val y:Int,val z:Int)

    fun apply(room: List<SpatialMeshChunkData>, planes: List<PlaneEvidence> = emptyList(),
              report:(String)->Unit={}):List<SpatialMeshChunkData> {
        if (room.sumOf { it.triangleCount.toLong() }>60000 ||
            room.sumOf { it.vertexCount.toLong() }>50000 || room.any { it.regions!=null }) return room
        val nodes=ArrayList<Node>()
        val lookup=HashMap<Key,Int>()
        val faces=ArrayList<Face>()
        val ids=room.map { chunk ->
            IntArray(chunk.vertexCount) { v ->
                val p=Vec3f(chunk.positions[v*3],chunk.positions[v*3+1],chunk.positions[v*3+2])
                if (!p.lengthSquared().isFinite()) return room
                val key=Key((p.x*5000).roundToInt(),(p.y*5000).roundToInt(),(p.z*5000).roundToInt())
                val category=chunk.vertexSemantics[v]
                val idx=lookup.getOrPut(key) { nodes.add(Node(p,category)); nodes.lastIndex }
                if (category!=nodes[idx].category) nodes[idx].fixed=true
                idx
            }
        }
        for ((k,m) in room.withIndex()) {
            val vs=ids[k]
            if(m.indices.size%3!=0 || m.indices.any { it !in vs.indices }) return room
            for (t in m.indices.indices step 3) {
                val a=vs[m.indices[t]]; val b=vs[m.indices[t+1]]; val c=vs[m.indices[t+2]]
                val u=nodes[a]; val v=nodes[b]; val w=nodes[c]
                val cat=u.category
                val cross=(v.pos-u.pos).cross(w.pos-u.pos)
                val len=cross.length()
                if (cat !in eligible || cat!=v.category || cat!=w.category || len<1e-6f ||
                    (if (cat==SemanticCategory.WALL) abs(cross.y)>.23f*len else abs(cross.y)<.97f*len)) {
                    u.fixed=true; v.fixed=true; w.fixed=true
                    continue
                }
                faces.add(Face(a,b,c,cross*(1f/len),len*.5f))
            }
        }
        if (faces.isEmpty()) return room
        val parent=IntArray(faces.size){it}
        fun find(k:Int):Int {
            var r=k
            while (parent[r]!=r) { parent[r]=parent[parent[r]]; r=parent[r] }
            return r
        }
        val edges=HashMap<Long,Int>()
        fun link(i:Int,a:Int,b:Int) {
            val key=(minOf(a,b).toLong() shl 32) or maxOf(a,b).toLong()
            val peer=edges.put(key,i) ?: return
            if (abs(faces[i].n.dot(faces[peer].n))<.968f) {
                nodes[a].fixed=true; nodes[b].fixed=true
            } else {
                parent[find(i)]=find(peer)
            }
        }
        for ((i,f) in faces.withIndex()) { link(i,f.a,f.b); link(i,f.b,f.c); link(i,f.c,f.a) }
        val members=HashMap<Int,ArrayList<Node>>()
        val areas=FloatArray(faces.size)
        fun assign(i:Int,group:Int) {
            val v=nodes[i]
            if(v.group==-1) {
                v.group=group
                members.getOrPut(group){ArrayList()}.add(v)
            } else if(v.group!=group) v.fixed=true
        }
        for ((i,f) in faces.withIndex()) {
            val group=find(i)
            areas[group]+=f.area
            assign(f.a,group); assign(f.b,group); assign(f.c,group)
        }
        var accepted=0; var moved=0; var referenceCount=0
        var maxShift=0f
        var checks=0
        for ((g,points) in members) {
            val category=points.first().category
            if(points.size<7 || areas[g]<(if(category==SemanticCategory.TABLE) .12f else .32f)) continue
            var mean=Vec3f.ZERO
            for (p in points) mean+=p.pos
            mean*=1f/points.size
            val n=if(category==SemanticCategory.WALL) {
                // Least squares in the horizontal plane, with gravity as the other axis.
                var xx=0f; var xz=0f; var zz=0f
                for (p in points) {
                    val d=p.pos-mean; xx+=d.x*d.x; xz+=d.x*d.z; zz+=d.z*d.z
                }
                if ((xx+zz)/points.size<.012f) continue
                val theta=.5f*atan2(2*xz,xx-zz)
                Vec3f(-sin(theta),0f,cos(theta))
            } else Vec3f.UP
            val offsets=FloatArray(points.size) { (points[it].pos-mean).dot(n) }
            offsets.sort()
            val offset=offsets[offsets.size/2]
            val deviations=FloatArray(points.size) { abs(offsets[it]-offset) }
            deviations.sort()
            val limit=if(category==SemanticCategory.TABLE) .013f else .022f
            // Slopes, shallow steps, bowed screens and adjacent parallel faces must not be flattened.
            if (deviations[deviations.size*9/10]>limit || deviations.last()>limit*2f) continue
            val center=mean+n*offset
            val reference=planes.singleOrNull { plane ->
                if (plane.label!=category || abs(plane.normal.dot(n))<.999f ||
                    abs(plane.normal.dot(center-plane.origin))>limit || ++checks>1500) false
                else {
                    val stride=maxOf(1,points.size/12)
                    var yes=0; var seen=0
                    for (i in points.indices step stride) {
                        if (plane.contains(points[i].pos)) yes++
                        seen++
                    }
                    yes*4>=seen*3
                }
            }
            if (reference!=null) referenceCount++
            accepted++
            for (v in points) {
                if(v.fixed) continue
                val dir=reference?.normal ?: n
                val distance=dir.dot(v.pos-(reference?.origin ?: center))
                if (abs(distance)>limit || abs(distance)<.0003f) continue
                if(reference!=null && (++checks>12000 || !reference.contains(v.pos))) continue
                v.next=v.pos-dir*(distance*if(reference!=null) .90f else .72f)
                moved++
                maxShift=max(maxShift,abs(distance))
            }
        }
        report("nativeFit patches=$accepted supported=$referenceCount adjusted=$moved maxResidualMm=${(maxShift*1000f).roundToInt()}")
        if (moved==0) return room
        return room.mapIndexed { k,m ->
            val vs=ids[k]
            if (vs.none { nodes[it].next!==nodes[it].pos }) return@mapIndexed m
            val p=m.positions.copyOf()
            for (i in vs.indices) {
                val node=nodes[vs[i]]
                if(node.next===node.pos) continue
                p[i*3]=node.next.x; p[i*3+1]=node.next.y; p[i*3+2]=node.next.z
            }
            m.rebuilt(p)
        }
    }
}
