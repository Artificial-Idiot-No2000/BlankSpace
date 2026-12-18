package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.mesh.SemanticCategory.*
import kotlin.math.*

/** Correct the interior of an existing surface along its measured normal.
 * Borders, seams, changing labels and folds stay fixed. Require independent
 * views and check all incident faces before committing any displacement. */
internal object MeasuredSkin {
    private val fixed=setOf(WINDOW,DOOR,OPENING,SCREEN,STAIRWAY,WALL_ART,CURTAIN)
    fun correct(mesh:SpatialMeshChunkData,views:List<SurfaceEvidence>,focus:Vec3f?,count:(Int)->Unit):SpatialMeshChunkData {
        val size=mesh.vertexCount
        val f=mesh.indices
        if(size<5 || f.size%3!=0 || f.any { it !in 0 until size }) return mesh
        val labels=mesh.vertexSemantics
        val points=Array(size){ i -> Vec3f(mesh.positions[3*i],mesh.positions[3*i+1],mesh.positions[3*i+2]) }
        val lock=BooleanArray(size)
        val direction=Array(size){ Vec3f.ZERO }
        val shortest=FloatArray(size){Float.POSITIVE_INFINITY}
        val sides=HashMap<Long,Int>()
        fun edge(a:Int,b:Int,n:Vec3f) {
            val key=(min(a,b).toLong() shl 32) or max(a,b).toLong()
            sides[key]=(sides[key] ?: 0)+1
            val length=points[a].distanceSquaredTo(points[b])
            shortest[a]=min(shortest[a],length)
            shortest[b]=min(shortest[b],length)
            if (n.lengthSquared()<1e-10f || labels[a]!=labels[b]) { lock[a]=true;lock[b]=true;return }
            val unit=n.normalized()
            if(direction[a]==Vec3f.ZERO) direction[a]=unit
            else if (direction[a].dot(unit)<.94f) lock[a]=true
        }
        for(i in f.indices step 3) {
            val a=f[i];val b=f[i+1];val c=f[i+2]
            val n=(points[b]-points[a]).cross(points[c]-points[a])
            edge(a,b,n);edge(b,c,n);edge(c,a,n)
        }
        for((key,k) in sides) if(k!=2) { lock[(key ushr 32).toInt()]=true;lock[key.toInt()]=true }
        val proposed=points.copyOf()
        val measurements=FloatArray(views.size)
        for(i in points.indices) {
            val p=points[i]
            if(lock[i] || labels[i] in fixed || direction[i]==Vec3f.ZERO ||
                (focus!=null && p.distanceSquaredTo(focus)>.62f*.62f)) continue
            val rigid=labels[i]==WALL || labels[i]==FLOOR || labels[i]==CEILING || labels[i]==TABLE
            val cap=min(if (rigid) .032f else .068f,sqrt(shortest[i])*.38f)
            if(cap<.005f) continue
            var n=0
            var origin:Vec3f?=null
            var independent=false
            for(view in views) {
                if(view.referenceOnly) continue
                val offset=view.offsetAt(p,direction[i],cap+.012f) ?: continue
                val eye=view.surface.eye.eye
                if(origin==null) origin=eye
                else if(origin.distanceSquaredTo(eye)>.01f) independent=true
                measurements[n++]=offset
            }
            if(!independent || n<2) continue
            measurements.sort(0,n)
            if(measurements[n-1]-measurements[0]>.018f) continue
            val shift=(measurements[(n-1)/2]+measurements[n/2])*.5f
            if(abs(shift) !in .004f..cap) continue
            proposed[i]=p+direction[i]*shift
        }
        // Reject a bad update as a unit so partial rollbacks cannot flip neighbors.
        for(i in f.indices step 3) {
            val a=f[i];val b=f[i+1];val c=f[i+2]
            if(proposed[a]===points[a] && proposed[b]===points[b] && proposed[c]===points[c]) continue
            val old=(points[b]-points[a]).cross(points[c]-points[a])
            val next=(proposed[b]-proposed[a]).cross(proposed[c]-proposed[a])
            if(old.dot(next)<old.lengthSquared()*.65f || next.lengthSquared()>old.lengthSquared()*1.85f) return mesh
        }
        val changed=points.indices.count { proposed[it]!==points[it] }
        if(changed==0) return mesh
        val output=mesh.positions.copyOf()
        for(i in proposed.indices) {
            val p=proposed[i]
            output[i*3]=p.x;output[i*3+1]=p.y;output[i*3+2]=p.z
        }
        count(changed)
        return mesh.rebuilt(output)
    }
}
