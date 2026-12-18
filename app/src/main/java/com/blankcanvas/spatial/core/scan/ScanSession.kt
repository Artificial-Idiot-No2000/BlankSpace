package com.blankcanvas.spatial.core.scan

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.blankcanvas.spatial.core.mesh.SpatialMeshChunkData
import com.blankcanvas.spatial.core.mesh.PinnedPlane
import com.blankcanvas.spatial.core.paint.PaintableChunk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal enum class FocusStage { INACTIVE, AIM, CAPTURE, SOLVE, PREVIEW, EMPTY, COMMIT }

internal data class FocusState(val stage:FocusStage=FocusStage.INACTIVE,val message:String="",val canExtend:Boolean=false,val item:Boolean=false,val captureReport:String="",val canSkipStereo:Boolean=false) {
    val active get()=stage!=FocusStage.INACTIVE
}

/** A brief in-memory continuation of one local scan. It never crosses a
 * foreground session and does not store the room itself. */
internal class FocusSeed(val hint:DepthHint,val frames:List<DepthFrame>) {
    fun lifetime(now:Long):Long {
        if(hint.mode!=DetailMode.TARGET || !hint.ready || frames.size !in 2 until DepthBursts.MAX_VIEWS ||
            frames.any { it.pose.ms>now }) return 0L
        return (90000L-(now-frames.last().pose.ms)).coerceIn(0L,90000L)
    }
}

/** Immutable capture boundary for either live observations or in-process
 * instrumented replay. The render thread never waits for an unfinished read. */
internal class FocusInput(
    val hint:DepthHint,val frames:List<DepthFrame>,val room:List<SpatialMeshChunkData>,
    val veto:List<SpatialMeshChunkData>,val excluded:TransientExclusion,
    val revise:Boolean=false
)

internal class FocusPatch(
    val chunk:PaintableChunk,val pins:Map<String,PinnedPlane>,val description:String,val summary:String,
    val receipt:ScanReceipt,private val addition:PaintableChunk?,
    private val replacements:Map<String,PaintableChunk>,private val originals:Map<String,SpatialMeshChunkData>,
    val inspection:String=""
) {
    val revises get()=replacements.isNotEmpty()

    /** The preview may have been open for a while. Re-check identities and
     * authorization to change topology at commit, even for an empty canvas. */
    fun assemble(before:List<PaintableChunk>,pristine:Boolean):List<PaintableChunk>? {
        if(before.any { it.id==chunk.id || it.id==addition?.id }) return null
        if(revises && (!pristine || before.any { !it.pristine } ||
            before.count { originals[it.id]===it.data }!=originals.size)) return null
        return before.map { replacements[it.id] ?: it }+listOfNotNull(addition)
    }
}

/** Heavy reconstruction runs on a worker while the previous room stays frozen.
 * A cancellation cannot publish geometry. The deadline only governs optional
 * depth refinement, so the user can always return to the native room. */
internal object ScanSession {
    private class Limit:Exception()

    suspend fun solve(context:Context?,room:List<SpatialMeshChunkData>,veto:List<SpatialMeshChunkData>,
                      hint:DepthHint,frames:List<DepthFrame>,allow:Boolean,additive:Boolean,excluded:TransientExclusion,
                      skip:()->Boolean,revise:Boolean=false,skipStereo:()->Boolean={false},
                      feedback:(String?)->Unit={},progress:(Int)->Unit):ScanResult {
        val begin=SystemClock.elapsedRealtime()
        val job=currentCoroutineContext()
        val fallback=ScanResult(room,hint.enabled,frames.size,local=additive,mode=hint.mode)
        val outcome=if(!hint.enabled) fallback else try {
            val ai=allow && hint.mode.continuous && hint.stereo && frames.any { it.rgb?.released==false }
            fun checkBudget() {
                job.ensureActive()
                if (skip() || SystemClock.elapsedRealtime()-begin>175000L) throw Limit()
            }
            checkBudget()
            val log:(String)->Unit={ Log.i("StudioHealth",it) }
            val solved=if(ai) {
                WalkScan.reconstruct(room,frames,allow,veto,hint.mode,additive,{ value ->
                    checkBudget()
                    progress(if(value<15) value*5/14 else 65+(value-15)*35/85)
                },excluded,log) { valid,lens ->
                    checkBudget()
                    StereoSolve.prepare(context,valid,lens,hint.mode==DetailMode.ITEM,begin,
                        { skip() || skipStereo() },feedback) {
                        progress(5+it*60/100)
                    }.also { checkBudget() }
                }
            } else DepthDetail.reconstruct(room,frames,allow,veto,hint.mode,additive,{ value ->
                checkBudget()
                progress(value)
            },excluded,revise,log)
            if(hint.mode==DetailMode.ITEM && solved.patch!=null) {
                checkBudget()
                ItemClearance.resolve(solved,revise,log,excluded).also { checkBudget() }
            } else solved
        } catch(cancel:CancellationException) {
            throw cancel
        } catch(_:Limit) {
            fallback.copy(overBudget=true)
        } catch(ex:Exception) {
            Log.w("StudioHealth","depthFallback=${ex.javaClass.simpleName}")
            fallback.copy(failed=true)
        } finally {
            StereoSolve.erase(frames)
        }
        job.ensureActive()
        val elapsed=SystemClock.elapsedRealtime()-begin
        val summary=ScanReport.encode(outcome,hint,elapsed,allow,additive)
        ScanReport.record(context,summary)
        return outcome.copy(summary=summary,durationMs=elapsed,
            stereoRequested=hint.mode.continuous && hint.stereo)
    }

    fun prepare(result:ScanResult,occupied:Set<String>,
                original:List<SpatialMeshChunkData> = emptyList()):FocusPatch? {
        if(result.failed || result.overBudget) return null
        val patch=result.volume.patch
        if(result.mode==DetailMode.ITEM && result.refined>0 && original.isEmpty()) return null
        val changes=ArrayList<Pair<SpatialMeshChunkData,SpatialMeshChunkData>>()
        if(original.isNotEmpty()) {
            if(result.room.size!=original.size+(if(patch==null) 0 else 1)) return null
            for((i,old) in original.withIndex()) {
                val current=result.room[i]
                if(old===current) continue
                if(!result.constrained || result.volume.relative || result.volume.connected<2 ||
                    old.id!=current.id || old.id !in occupied ||
                    !(old.id.startsWith("real_") || old.id.startsWith("plane_") ||
                        result.mode==DetailMode.ITEM && old.id==CrossViewDepth.ID)) return null
                changes.add(old to current)
            }
        }
        if(patch==null && changes.isEmpty()) return null
        val unique=patch?.let {
            val id=(1..MAX_PATCHES).map { CrossViewDepth.LOCAL_PREFIX+it }.firstOrNull { it !in occupied } ?: return null
            SpatialMeshChunkData(id,if(result.mode==DetailMode.ITEM) "桌上物件" else "局部精扫",it.positions,it.normals,it.indices,
                it.vertexSemantics,it.primaryCategory,it.contourEdges,it.hasExtractedContours)
        }
        fun ready(m:SpatialMeshChunkData)=PaintableChunk(m).also { it.roomZones; it.geometryFingerprint }
        val addition=unique?.let(::ready)
        val preview=if(result.mode==DetailMode.ITEM && addition!=null) FocusPreview.item(addition)
            else if(changes.isEmpty()) checkNotNull(addition)
            else FocusPreview.compact(changes,unique) ?: return null
        if(preview.id in occupied) return null
        val pins=LinkedHashMap<String,PinnedPlane>()
        if(unique!=null) pins[unique.id]=PinnedPlane(unique,true)
        for((_,updated) in changes) {
            if(updated.id.startsWith("plane_") || updated.id==CrossViewDepth.ID)
                pins[updated.id]=PinnedPlane(updated,true)
        }
        val inspection=if(result.mode!=DetailMode.ITEM) "" else "${result.volume.components} 个轮廓 · "+when {
            result.volume.itemObstructed -> "旧表面可能遮挡，建议换角度补扫"
            result.volume.relative -> "位置待核对，侧看是否贴合桌面"
            changes.isNotEmpty() -> "确认后校正遮挡，底部按桌面估算"
            else -> "底部按桌面估算，请从侧面核对"
        }
        return FocusPatch(preview,pins,result.description(),result.summary,
            ScanReceipt.from(result,result.durationMs),addition,
            changes.associate { it.first.id to ready(it.second) },changes.associate { it.first.id to it.first },inspection)
    }

    fun advice(result:ScanResult)=when {
        result.failed || result.overBudget -> "处理未完成 · 换个角度再试"
        result.mode==DetailMode.ITEM -> when {
            result.views<4 -> "桌上物件 · 侧移至至少四个位置，每次稍停"
            !result.volume.focus -> "斜向下看，距物件约半米，周围留出桌面"
            result.volume.connected<3 -> "桌面参照不足 · 留出物件四周的平整桌面"
            result.volume.seeds==0 -> "请左右平移约十厘米，始终看向同一件静物"
            else -> "轮廓不完整 · 靠近后从左右两侧观察，留出物件边界"
        }
        result.views<2 -> "侧移观察同一处 · 每次停一秒"
        !result.constrained && result.views<3 -> "请从第三个位置对准同一处取景"
        !result.constrained && !result.volume.relative -> "请让墙角和地面一起入镜"
        !result.volume.focus -> "先对准近处的静止物体"
        result.volume.connected<2 -> "角度重合不足 · 保持对准再侧移"
        result.volume.seeds<24 -> "未找到缺口 · 原画布已覆盖或受保护"
        else -> "表面不稳定 · 靠近后重新观察"
    }

    const val MAX_PATCHES=4
}
