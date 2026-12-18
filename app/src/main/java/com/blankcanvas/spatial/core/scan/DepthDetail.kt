package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.mesh.SemanticCategory.*
import kotlin.math.*

internal data class ScanResult(
    val room: List<SpatialMeshChunkData>,
    val requested:Boolean=false,
    val views:Int=0,
    val aligned:Int=0,
    val rawFaces:Int=0,
    val added:Int=0,
    val patch:SpatialMeshChunkData?=null,
    val overBudget:Boolean=false,
    val volume:VolumeResult=VolumeResult(),
    val correctionMm:Int=0,
    val rotationMdeg:Int=0,
    val checkMm:Int=-1,
    val checkP95Mm:Int=-1,
    val constrained:Boolean=false,
    val refined:Int=0,
    val local:Boolean=false,
    val failed:Boolean=false,
    val fitMm:Int=-1,
    val fit75Mm:Int=-1,
    val fitSamples:Int=0,
    val summary:String="",
    val durationMs:Long=0L,
    val mode:DetailMode?=null,
    val stereoRequested:Boolean=false,
    val roomSamples:Int=0
) {
    fun description():String = when {
        !requested -> ""
        failed -> "处理未完成 · 已保留系统扫描"
        overBudget -> "已跳过融合 · 保留系统扫描"
        views==0 -> "深度样本不足 · 已保留系统扫描"
        volume.patch!=null && mode==DetailMode.ITEM -> "桌上物件 · 已融合 ${volume.connected} 个视角"
        volume.patch!=null && mode==DetailMode.WALK -> "行走精扫 · 已融合 ${volume.connected} 个视角"
        volume.patch!=null && volume.relative -> "已确认局部补面 · ${volume.connected} 个视角"
        volume.patch!=null -> (if(local) "局部精扫" else "房间精扫")+" · 已融合 ${volume.connected} 个视角"
        patch!=null -> "已融合双视角 · 请检查贴合"
        local && (refined>0 || added>0) -> "已校正局部表面 · ${volume.connected} 个视角"
        refined>0 -> "精扫完成 · 已校正 $refined 个点"
        views==1 && added==0 -> "仅一个视角 · 请侧移后补扫"
        aligned==0 -> "深度未对齐 · 已保留系统扫描"
        added==0 && !constrained -> "缺少对齐参照 · 可对准墙角补扫"
        added==0 -> "未发现可靠细节 · 已保留系统扫描"
        else -> "深度精扫 · 已融合 ${aligned} 个视角"
    }
}

/** Project raw depth surfaces into the existing room once. Replacing the render
 * mesh and the raycast mesh together prevents ink hovering over the old collider.
 * Stitching is deliberately local to a shared semantic patch. Never append two
 * layers of overlapping triangles, or let an observation close a door or window. */
internal object DepthDetail {
    private const val MAX_ADDITIONS=10000
    private val protected=setOf(WINDOW,DOOR,OPENING,STAIRWAY,SCREEN,WALL_ART)
    private val rigid=setOf(FLOOR,CEILING,WALL,TABLE)
    fun integrate(room:List<SpatialMeshChunkData>, frames:List<DepthFrame>,
                  allowPair:Boolean=false, veto:List<SpatialMeshChunkData> = emptyList(),
                  report:(String)->Unit={}):ScanResult =
        reconstruct(room,frames,allowPair,veto,DetailMode.ROOM,report=report)

    fun reconstruct(room:List<SpatialMeshChunkData>,frames:List<DepthFrame>,
                    allowPair:Boolean,veto:List<SpatialMeshChunkData>,mode:DetailMode,
                    additive:Boolean=false,progress:(Int)->Unit={},
                    exclusions:TransientExclusion=TransientExclusion(),reviseLocal:Boolean=false,
                    report:(String)->Unit={}):ScanResult {
        if(mode.continuous) return WalkScan.reconstruct(room,frames,allowPair,veto,mode,additive,progress,exclusions,report)
        val local=mode==DetailMode.TARGET
        val valid=frames.asSequence().filter { it.pose.valid() }.take(DepthBursts.MAX_VIEWS).toList()
        if (room.isEmpty() && !(additive && local) || valid.isEmpty()) return ScanResult(room,true,local=local)
        val faces=room.sumOf { it.triangleCount.toLong() }+veto.sumOf { it.triangleCount.toLong() }
        if (faces>160000) return ScanResult(room,true,valid.size,overBudget=true,local=local)
        var ticks=0
        val reference=if(veto.isEmpty()) room else room+veto
        val seed=RoomAlignment.align(reference,valid,exclusions,{
            progress(min(18,++ticks*18/valid.size))
        },report)
        val alignment=RoomAlignment.refine(reference,seed,exclusions,{ progress(20) },report)
        val ranked=alignment.views
        val optical=alignment.lens
        val calibrated=ranked.filter { it.usable }
        val cap=if(faces>90000) 8000 else 14600
        progress(22)
        val relative=if(allowPair && additive && local && !alignment.constrained && exclusions.reliable)
            CrossViewDepth.localLens(valid,{ progress(22) },report) else null
        val projected=if(relative==null) alignment else alignment.copy(lens=relative,previewOnly=true)
        val volume=if(allowPair && (calibrated.size>=2 || projected.previewOnly))
            DepthVolume.build(projected,mode,cap,{ progress(22+it*46/82) },report)
            else VolumeResult()
        progress(69)
        // The original gap-only stereo fallback cannot establish foreground
        // order. Never let it bypass a multi-view conflict or a local selection.
        val patch=volume.patch ?: if (allowPair && !local && !additive && ranked.size==2 &&
                optical==null && ranked.all { it.fit.samples==0 } && exclusions.reliable)
            CrossViewDepth.reconstruct(ranked.map { it.frame },ranked.map { it.mask },optical,MAX_ADDITIONS,report)
            else null
        val evidence=ArrayList<SurfaceEvidence>()
        val start=ranked.firstOrNull { !it.frame.referenceOnly }
        val target=if(local && start!=null && optical!=null) DepthVolume.target(start.frame,optical) else null
        var raw=0
        // Retain a spatially distributed subset of triangulated surfaces for
        // refining the existing model. The volume above uses every linked view.
        val revise=local && reviseLocal && allowPair && alignment.constrained && volume.connected>=2 &&
            !volume.relative && target!=null
        if(!additive && !local || revise) {
            val stride=max(1,(calibrated.size+11)/12)
            for ((i,view) in calibrated.withIndex()) {
                if(i%stride!=0) continue
                val surface=DepthSurface.build(view.frame,view.fit.lens)
                val count=surface.triangles.size/3
                raw+=count
                if(count>=320) evidence.add(SurfaceEvidence(surface,view.mask,view.frame.referenceOnly))
            }
        }
        var budget=MAX_ADDITIONS
        var refined=0
        val output=if(evidence.isEmpty()) room else room.mapIndexed { index,base ->
            progress(70+index*29/room.size)
            if (revise && (!base.id.startsWith("real_") && !base.id.startsWith("plane_") ||
                    !inFocus(base,checkNotNull(target)))) return@mapIndexed base
            if (budget<4 || base.id.startsWith("repair_") || base.regions!=null && !revise ||
                base.triangleCount>24000 || base.vertexCount>26000) return@mapIndexed base
            var part=base
            if (allowPair && alignment.constrained && evidence.size>=2) {
                part=MeasuredSkin.correct(base,evidence,target) { refined+=it }
            }
            repeat(if(revise) 4 else 2) {
                if (budget>=4) {
                    val new=refine(part,evidence,minOf(budget,30000-part.vertexCount),target)
                    budget-=new.vertexCount-part.vertexCount
                    if(new===part) return@mapIndexed part
                    part=new
                }
            }
            part
        }
        val added=MAX_ADDITIONS-budget+(patch?.vertexCount ?: 0)
        progress(100)
        report("depthModel frames=${valid.size} faces=$raw aligned=${calibrated.size} additions=$added " +
            "pairFaces=${patch?.triangleCount ?: 0} refined=$refined")
        val overlap=ranked.map { it.fit }.filter { it.samples>0 }.sortedBy { it.medianMm }
        val representative=overlap.getOrNull(overlap.size/2)
        return ScanResult(if(patch!=null) output+patch else output,true,valid.size,calibrated.size,raw,added,
            patch,volume=volume,correctionMm=alignment.correctionMm,rotationMdeg=alignment.milliDegrees,checkMm=alignment.checkMm,
            checkP95Mm=alignment.checkP95Mm,constrained=alignment.constrained,refined=refined,local=local,
            fitMm=representative?.medianMm ?: -1,fit75Mm=representative?.p75Mm ?: -1,
            fitSamples=representative?.samples ?: 0)
    }

    private fun inFocus(m:SpatialMeshChunkData,p:Vec3f):Boolean {
        val (a,b)=m.computeBounds()
        return p.x>=a.x-.62f && p.x<=b.x+.62f && p.y>=a.y-.62f && p.y<=b.y+.62f &&
            p.z>=a.z-.62f && p.z<=b.z+.62f
    }

    private class Edge(val first:Int) {
        var second=-1
        var vertex=-1
    }
    private fun pair(a:Int,b:Int)=(min(a,b).toLong() shl 32) or max(a,b).toLong()

    private fun refine(m:SpatialMeshChunkData, views:List<SurfaceEvidence>, limit:Int, target:Vec3f?):SpatialMeshChunkData {
        if(limit<4 || m.indices.size%3!=0 || m.indices.any{ it !in m.vertexSemantics.indices }) return m
        val original=m.vertexCount
        val vertices=ArrayList<Vec3f>(original)
        val labels=m.vertexSemantics.toMutableList()
        val p=m.positions
        for(i in 0 until original) vertices.add(Vec3f(p[i*3],p[i*3+1],p[i*3+2]))
        val t=m.indices
        val normals=arrayOfNulls<Vec3f>(m.triangleCount)
        val edges=LinkedHashMap<Long,Edge>()
        fun connect(a:Int,b:Int,face:Int) {
            val key=pair(a,b)
            val edge=edges[key]
            if(edge==null) edges[key]=Edge(face)
            else edge.second=if(edge.second==-1) face else -2
        }
        for(i in normals.indices) {
            val a=t[i*3];val b=t[i*3+1];val c=t[i*3+2]
            if (labels[a] in protected || labels[a]!=labels[b] || labels[a]!=labels[c]) continue
            val cross=(vertices[b]-vertices[a]).cross(vertices[c]-vertices[a])
            if(cross.lengthSquared()<.000012f) continue
            normals[i]=cross.normalized()
            connect(a,b,i); connect(b,c,i); connect(c,a,i)
        }
        fun add(q:Vec3f,cat:SemanticCategory):Int {
            labels.add(cat)
            vertices.add(q)
            return vertices.lastIndex
        }

        fun recover(q:Vec3f,n:Vec3f,cat:SemanticCategory,cap:Float):Vec3f? {
            if (target!=null && q.distanceSquaredTo(target)>.62f*.62f) return null
            val boundary=if (cat in rigid) .045f else .115f
            var min=Float.POSITIVE_INFINITY;var max=Float.NEGATIVE_INFINITY
            var first:Vec3f?=null
            var translated=false
            var sum=0f;var weight=0f
            for (view in views) {
                if (target!=null && view.referenceOnly) continue
                val shift=view.offsetAt(q,n,boundary) ?: continue
                if(target!=null) {
                    val eye=view.surface.eye.eye
                    if(first==null) first=eye
                    else if(first.distanceSquaredTo(eye)>.0081f) translated=true
                }
                min=minOf(shift,min);max=maxOf(shift,max)
                if(max-min>.03f) return null
                val diff=q-view.surface.eye.eye
                val w=abs(n.dot(diff))/maxOf(.35f,diff.lengthSquared())
                sum+=shift*w;weight+=w
            }
            if(weight==0f || target!=null && !translated) return null
            val delta=sum/weight
            if(abs(delta)<.004f || abs(delta)>cap) return null
            // Do not introduce dimples into a flat wall from a camera bias.
            if (cat in rigid) {
                val tangent=if(abs(n.y)>.85f) Vec3f(1f,0f,0f) else n.cross(Vec3f.UP).normalized()
                val bitangent=n.cross(tangent).normalized()
                var coherent=false
                for (view in views) {
                    val center=view.offsetAt(q,n,boundary) ?: continue
                    val step=.085f
                    val u=view.offsetAt(q+tangent*step,n,boundary)
                    val v=view.offsetAt(q-tangent*step,n,boundary)
                    val s=view.offsetAt(q+bitangent*step,n,boundary)
                    val r=view.offsetAt(q-bitangent*step,n,boundary)
                    if (u==null || v==null || s==null || r==null) continue
                    val residual=center-(u+v+s+r)*.25f
                    if (abs(residual)>.008f && residual*delta>0f) { coherent=true; break }
                }
                if (!coherent) return null
            }
            return q+n*delta
        }

        // Every split edge is shared by exactly two eligible visible faces. Keep
        // enough room for both center vertices even if the room is near its cap.
        for ((key,e) in edges) {
            if(vertices.size-original>=limit/3) break
            if(e.second<0) continue
            val n=normals[e.first] ?: continue
            val n2=normals[e.second] ?: continue
            if (n.dot(n2)<.94f) continue
            val a=(key ushr 32).toInt();val b=key.toInt()
            val len=(vertices[b]-vertices[a]).length()
            if(len>1.55f || len<(if(target==null) .105f else .055f)) continue
            val mid=(vertices[a]+vertices[b])*.5f
            val result=recover(mid,(n+n2).normalized(),labels[a],len*.26f) ?: continue
            e.vertex=add(result,labels[a])
        }
        val splitCount=vertices.size-original
        val tris=IntArray(t.size+limit*6)
        var size=0
        fun emit(a:Int,b:Int,c:Int) {
            tris[size++]=a;tris[size++]=b;tris[size++]=c
        }
        fun fan(a:Int,b:Int,mid:Int,center:Int) {
            if (mid>=0) { emit(a,mid,center);emit(mid,b,center) }
            else emit(a,b,center)
        }
        var discretionary=limit-splitCount*3
        for (i in normals.indices) {
            val a=t[i*3];val b=t[i*3+1];val c=t[i*3+2]
            val n=normals[i]
            if (n==null) { emit(a,b,c);continue }
            val ab=edges[pair(a,b)]?.vertex ?: -1
            val bc=edges[pair(b,c)]?.vertex ?: -1
            val ca=edges[pair(c,a)]?.vertex ?: -1
            val split=ab>=0 || bc>=0 || ca>=0
            if(!split && discretionary<=0) { emit(a,b,c);continue }
            val center=(vertices[a]+vertices[b]+vertices[c])*(1f/3f)
            val minEdge=sqrt(minOf(vertices[a].distanceSquaredTo(vertices[b]),
                vertices[b].distanceSquaredTo(vertices[c]),vertices[c].distanceSquaredTo(vertices[a])))
            val measured=if (minEdge>(if(target==null) .072f else .037f)) recover(center,n,labels[a],minEdge*.29f) else null
            if (!split && measured==null) { emit(a,b,c); continue }
            if (!split) discretionary--
            val k=add(measured ?: center,labels[a])
            fan(a,b,ab,k);fan(b,c,bc,k);fan(c,a,ca,k)
        }
        if(vertices.size==original) return m
        val positions=m.positions.copyOf(vertices.size*3)
        for(i in original until vertices.size) {
            val v=vertices[i]
            positions[3*i]=v.x; positions[3*i+1]=v.y; positions[3*i+2]=v.z
        }
        return m.rebuilt(positions,tris.copyOf(size),labels.toTypedArray())
    }
}
