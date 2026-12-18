package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.*
import kotlin.math.*

/** A coarse room scan can put an old mound in front of a measured top.
 * Test vertical visibility at the measured vertices (not at mesh centroids).
 * Only an anchored, pristine room can be adjusted. Never cut holes or change
 * triangle/vertex addresses. The preview and the published surface remain
 * separate until FocusPatch re-checks the original objects at commit. */
internal object ItemClearance {
    private const val STEP=.004f
    private const val PAD=8
    private const val MAX_LIFT=.075f

    fun resolve(result:ScanResult,revise:Boolean,report:(String)->Unit={},
                excluded:TransientExclusion=TransientExclusion()):ScanResult {
        val item=result.volume.patch ?: return result
        if(result.mode!=DetailMode.ITEM || result.volume.gridMm!=4 || result.room.lastOrNull()!==item ||
            result.room.size<2 || item.vertexCount<6 || item.vertexCount%2!=0 ||
            item.indices.size<3 || (0..2).any { item.indices[it] !in 0 until item.vertexCount || item.indices[it]%2!=0 }) return result
        val xyz=item.positions
        for(k in xyz.indices step 6) {
            if(xyz[k]!=xyz[k+3] || xyz[k+2]!=xyz[k+5] || xyz[k+1]<=xyz[k+4]) return result
        }
        val (lo,hi)=item.computeBounds()
        if(hi.x-lo.x>.68f || hi.z-lo.z>.68f || !lo.lengthSquared().isFinite() ||
            !hi.lengthSquared().isFinite()) return result
        val field=Field(item,lo,hi)
        val canMove=revise && result.constrained && !result.volume.relative &&
            result.volume.connected>=3 && excluded.reliable
        val output=result.room.toMutableList()
        var changed=0
        var before=0
        var after=0
        for(i in 0 until output.lastIndex) {
            val old=output[i]
            val blocked=field.coverage(old)
            if(field.exhausted) return result.copy(volume=result.volume.copy(itemObstructed=true))
            if(blocked==0) continue
            before+=blocked
            val eligible=canMove && (old.id==CrossViewDepth.ID || old.id.startsWith("real_") ||
                old.id.startsWith("plane_"))
            val replacement=if(eligible && !field.tall) field.lower(old,excluded) else null
            if(replacement!=null) {
                val left=field.coverage(replacement.first)
                if(field.exhausted) return result.copy(volume=result.volume.copy(itemObstructed=true))
                if(left*2<blocked) {
                    output[i]=replacement.first
                    changed+=replacement.second
                    after+=left
                    continue
                }
            }
            after+=blocked
        }
        report("itemClearance above=$before remaining=$after moved=$changed")
        return result.copy(room=if(changed==0) result.room else output,refined=result.refined+changed,
            volume=result.volume.copy(itemObstructed=after>=4))
    }

    private class Field(private val item:SpatialMeshChunkData,val lo:Vec3f,hi:Vec3f) {
        val w=ceil((hi.x-lo.x)/STEP).toInt()+2*PAD+1
        val h=ceil((hi.z-lo.z)/STEP).toInt()+2*PAD+1
        val p=item.positions
        // All contact vertices lie on the fitted desk. Use their plane,
        // including tilt, for the taper rather than snapping to grid steps.
        private fun foot(corner:Int):Vec3f {
            val k=item.indices[corner]*3+3
            return Vec3f(p[k],p[k+1],p[k+2])
        }
        private val pivot=foot(0)
        private val normal=(foot(1)-pivot).cross(foot(2)-pivot).normalized()
        private fun contact(x:Float,z:Float)=pivot.y-
            ((x-pivot.x)*normal.x+(z-pivot.z)*normal.z)/normal.y
        val nearest=IntArray(w*h) { -1 }
        val samples=IntArray(w*h) { -1 }
        val dist=FloatArray(w*h) { Float.MAX_VALUE }
        val mask=BooleanArray(w*h)
        var budget=1_500_000
        var tall=false
        val exhausted get()=budget<0
        private fun x(v:Float)=((v-lo.x)/STEP).roundToInt()+PAD
        private fun z(v:Float)=((v-lo.z)/STEP).roundToInt()+PAD

        init {
            // ItemScan emits one measured top / inferred contact pair per
            // corner. Restrict tapering to a 28 mm band around those pairs.
            for(k in p.indices step 6) {
                val u=x(p[k]);val v=z(p[k+2])
                samples[v*w+u]=k
                for(b in -7..7) for(a in -7..7) {
                    val j=(v+b)*w+u+a
                    val d=(a*a+b*b).toFloat()
                    if(d<=49f && d<dist[j]) { dist[j]=d;nearest[j]=k }
                }
            }
        }

        // Hit-test the actual x,z of each corner, including the perimeter
        // smoothing. The bounding grid is only a broad phase.
        fun coverage(mesh:SpatialMeshChunkData):Int {
            val v=mesh.positions;val t=mesh.indices
            mask.fill(false)
            tall=false
            var count=0
            for(j in t.indices step 3) {
                val a=3*t[j];val b=3*t[j+1];val c=3*t[j+2]
                if(maxOf(v[a+1],v[b+1],v[c+1])<lo.y) continue
                val left=max(PAD,x(minOf(v[a],v[b],v[c])))
                val right=min(w-PAD-1,x(maxOf(v[a],v[b],v[c])))
                if(right<left) continue
                val low=max(PAD,z(minOf(v[a+2],v[b+2],v[c+2])))
                val high=min(h-PAD-1,z(maxOf(v[a+2],v[b+2],v[c+2])))
                if(high<low) continue
                val bx=v[b]-v[a];val bz=v[b+2]-v[a+2]
                val cx=v[c]-v[a];val cz=v[c+2]-v[a+2]
                val det=bx*cz-cx*bz
                if(abs(det)<1e-9f) continue
                budget-=(high-low+1)*(right-left+1)
                if(exhausted) return count
                for(r in low..high) for(s in left..right) {
                    val i=r*w+s
                    val k=samples[i]
                    if(k<0) continue
                    val dx=p[k]-v[a];val dz=p[k+2]-v[a+2]
                    val u=(dx*cz-dz*cx)/det
                    val q=(dz*bx-dx*bz)/det
                    if(u<-.0001f || q<-.0001f || u+q>1.0001f) continue
                    val y=v[a+1]+(v[b+1]-v[a+1])*u+(v[c+1]-v[a+1])*q
                    if(y-p[k+1] in -.001f.. .12f) {
                        if(y-p[k+4]>MAX_LIFT) tall=true
                        if(!mask[i]) { mask[i]=true;count++ }
                    }
                }
            }
            return count
        }

        fun lower(mesh:SpatialMeshChunkData,excluded:TransientExclusion):Pair<SpatialMeshChunkData,Int>? {
            if(abs(normal.y)<.94f) return null
            val v=mesh.positions;val t=mesh.indices
            val proposed=v.copyOf()
            var changed=0;var contacts=0
            fun safe(i:Int):Boolean {
                val tag=mesh.vertexSemantics[i]
                return tag==SemanticCategory.TABLE || tag==SemanticCategory.OTHER
            }
            for(i in 0 until mesh.vertexCount) {
                val j=3*i;val u=x(v[j]);val r=z(v[j+2])
                if(u !in -24..w+24 || r !in -24..h+24) continue
                val lift=v[j+1]-contact(v[j],v[j+2])
                if(abs(lift)<.017f && safe(i)) contacts++
                if(u !in 0 until w || r !in 0 until h) continue
                val cell=r*w+u;val k=nearest[cell]
                if(k<0) continue
                if(lift !in .001f..MAX_LIFT) continue
                val weight=((7f-sqrt(dist[cell]))/4f).coerceIn(0f,1f)
                if(weight<=0f) continue
                // An obstructed object never authorises lowering a different
                // unobstructed one in the same sweep.
                if(!mask[cell] && !nearBlock(u,r)) continue
                proposed[j+1]=v[j+1]-weight*(lift+.0005f)
                if(excluded.count>0 && (excluded.contains(Vec3f(v[j],v[j+1],v[j+2])) ||
                    excluded.contains(Vec3f(v[j],proposed[j+1],v[j+2])))) return null
                changed++
            }
            // A whole desk offset from the measured plane calls for better
            // registration. A local depression would make that error worse.
            if(changed==0 || contacts<3) return null
            fun point(p:FloatArray,i:Int)=Vec3f(p[i*3],p[i*3+1],p[i*3+2])
            // Roll back a proposal as a unit at a protected seam, large
            // spanning triangle, steep fold or winding reversal.
            for(j in t.indices step 3) {
                val a=t[j];val b=t[j+1];val c=t[j+2]
                if(v[a*3+1]==proposed[a*3+1] && v[b*3+1]==proposed[b*3+1] &&
                    v[c*3+1]==proposed[c*3+1]) continue
                if(!safe(a) || !safe(b) || !safe(c)) return null
                val pa=point(v,a);val pb=point(v,b);val pc=point(v,c)
                if(maxOf(pa.distanceSquaredTo(pb),pb.distanceSquaredTo(pc),pc.distanceSquaredTo(pa))>.017f) return null
                val n=(pb-pa).cross(pc-pa)
                val q=point(proposed,a)
                val m=(point(proposed,b)-q).cross(point(proposed,c)-q)
                val area=n.lengthSquared()
                if(area<1e-13f || n.y*n.y<.20f*area || m.dot(n)<.16f*area ||
                    m.lengthSquared()>4f*area) return null
            }
            // Position-only edits must not regenerate outlines on every
            // unrelated surface of a large merged walk mesh.
            return SpatialMeshChunkData(mesh.id,mesh.displayName,proposed,
                RealMeshSource.computeSmoothNormals(proposed,t),t,mesh.vertexSemantics,
                mesh.primaryCategory,mesh.contourEdges,mesh.hasExtractedContours,mesh.sourceGroupId) to changed
        }

        private fun nearBlock(u:Int,v:Int):Boolean {
            for(r in max(0,v-8)..min(h-1,v+8)) for(s in max(0,u-8)..min(w-1,u+8)) {
                if(mask[r*w+s]) return true
            }
            return false
        }
    }
}
