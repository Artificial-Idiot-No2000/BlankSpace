package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.*
import kotlin.math.*

/** Post-capture solve shared by the device and the replay harness. Estimate
 * a single camera model from distributed views before sampling the volume. */
internal object WalkScan {
    inline fun reconstruct(room:List<SpatialMeshChunkData>,frames:List<DepthFrame>,allow:Boolean,
                    veto:List<SpatialMeshChunkData>,mode:DetailMode,additive:Boolean,noinline progress:(Int)->Unit,
                    exclude:TransientExclusion,noinline report:(String)->Unit,
                    prepare:(List<DepthFrame>,DepthLens)->List<DepthFrame> = { input,_-> input }):ScanResult {
        val item=mode==DetailMode.ITEM
        val valid=frames.asSequence().filter { it.pose.valid() && !it.referenceOnly }
            .take(if(item) 60 else DepthBursts.WALK_LIMIT).toList()
        val original=ScanResult(room,true,valid.size,local=item,mode=mode)
        if(!allow || !exclude.reliable || valid.size<(if(item) 4 else 5) || item!=additive ||
            (!item && (room.isEmpty() || room.any { it.id==CrossViewDepth.ID }))) return original
        val reference=room+veto
        val faces=reference.sumOf { it.triangleCount.toLong() }
        if(faces>156000) return original.copy(overBudget=true)
        val count=min(if(item) 6 else 12,valid.size)
        val sample=List(count) { valid[it*(valid.size-1)/(count-1)] }
        var ticks=0
        val alignment=RoomAlignment.align(reference,sample,exclude,{
            progress(min(14,++ticks*14/count))
        },report)
        val good=alignment.views.filter { it.usable }
        val result=original.copy(aligned=good.size,roomSamples=sample.size,constrained=alignment.constrained,
            correctionMm=alignment.correctionMm,rotationMdeg=alignment.milliDegrees,
            checkMm=alignment.checkMm,checkP95Mm=alignment.checkP95Mm,
            fitMm=good.map { it.fit.medianMm }.sorted().getOrNull(good.size/2) ?: -1,
            fit75Mm=good.map { it.fit.p75Mm }.sorted().getOrNull(good.size/2) ?: -1,
            fitSamples=good.sumOf { it.fit.samples })
        if(!item && (good.size<2 || alignment.lens==null)) return result
        val lens=alignment.lens ?: DepthLens()
        // Calibrate once, before invoking the optional suspendable on-device
        // inference. Precomputed layers from a different projection stay out.
        val guards=WalkVolume.guards(reference)
        val base=valid.map { f ->
            val pose=if(alignment.constrained) alignment.rig.apply(f.pose) else f.pose
            f.copy(pose=pose,rgb=null,layer=f.layer?.takeIf { it.lens==lens })
        }
        // Aim, table support and independent camera positions come entirely
        // from depth. No disparity map can rescue a missing table. Check this
        // *before* starting a multi-second inference, using the same corrected
        // poses and exclusions as the final pass. Reuse the mesh on fallback.
        val native=if(item && valid.any { it.rgb?.released==false }) {
            val pre=ItemScan.build(base,lens,guards,exclude,{ progress(14) },report)
            report("itemPreflight focus=${if(pre.focus) 1 else 0} planes=${pre.connected} seeds=${pre.seeds}")
            if(pre.patch==null && pre.connected<3) {
                progress(99)
                return result.copy(volume=pre.copy(relative=!alignment.constrained))
            }
            pre
        } else null
        val prepared=prepare(valid,lens)
        val observations=prepared.mapIndexed { i,f ->
            base[i].copy(layer=f.layer?.takeIf { it.lens==lens })
        }
        report("walkLens fx=${lens.fx} fy=${lens.fy} radial=${lens.radial} inverted=${lens.invertY} " +
            "prepared=${prepared.count { it.layer!=null }} retained=${observations.count { it.layer!=null }}")
        val tick={ value:Int -> progress(15+value*75/100) }
        val volume=if(item) {
            val current=if(native!=null && observations.indices.all { observations[it].layer===base[it].layer })
                native else ItemScan.build(observations,lens,guards,exclude,tick,report)
            // AI is an enhancement. Never discard an already usable depth patch.
            (if(current.patch==null && native?.patch!=null) native else current)
                .copy(relative=!alignment.constrained)
        } else {
            WalkVolume.build(observations,lens,guards,exclude,tick,report,((160000-faces)/2).toInt())
        }
        progress(91)
        val estimate=result.copy(volume=volume)
        val patch=volume.patch ?: return estimate
        if(faces+patch.triangleCount>160000) return result.copy(overBudget=true)
        val merged=if(item) room+patch else {
            val join=WalkJoin(patch,volume.gridMm)
            var part=0
            val output=join.merge(room) { progress(91+8*part++/room.size) }
            report("walkJoin replaced=${join.replaced} added=${patch.triangleCount}")
            if(join.replaced==0 && !alignment.constrained) return result
            output
        }
        progress(99)
        val surface=merged.last()
        return estimate.copy(room=merged,patch=surface,volume=volume.copy(patch=surface),added=surface.vertexCount)
    }
}
