package com.blankcanvas.spatial.core.scan

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import java.io.File
import java.nio.charset.StandardCharsets

/** A UI snapshot contains counts only. Holding a SolveResult here would
 * otherwise retain the geometry of a previous scan after it is replaced. */
internal data class ScanReceipt(
    val title:String,val outcome:String,val views:Int,val linked:Int,val aligned:Int,val faces:Int,
    val refined:Int,val stereo:Int,val durationMs:Long,val tip:String,val usedDepth:Boolean,
    val aiReport:String="", val roomSamples:Int=0, val verifyAlignment:Boolean=false,
    val objectHint: String = "", val replacements: Int = 0, val refusedAtCapacity: Int = 0
) {
    val alignmentValue: String get() = when {
        roomSamples > 0 -> "$aligned / $roomSamples"
        aligned > 0 -> aligned.toString()
        else -> "—"
    }
    val alignmentTitle: String get() = if (roomSamples > 0) "抽检对齐" else "对齐视角"
    companion object {
        fun detail(result: ScanResult, computer: Boolean = false): String {
            val sites = result.volume.stereoSites
            val note = when {
                !result.requested -> "系统网格 · 未用 AI"
                result.mode?.continuous != true -> "系统深度 · 未用 AI"
                !result.stereoRequested -> "仅深度 · 未开启 AI"
                result.failed || result.overBudget -> "AI 融合未完成"
                sites <= 0 -> "AI 未参与 · 仅深度"
                result.patch == null -> "双目校验 $sites 点 · 未生成新表面"
                else -> "AI 双目参与 · $sites 点"
            }
            // PC seeds and stereoSites count the same exported depth samples.
            // Local fusion counts different primitives. Never divide those.
            if (computer && result.patch != null && result.stereoRequested &&
                sites > 0 && sites <= result.volume.seeds && !result.failed && !result.overBudget) {
                val fraction = 100.0 * sites / result.volume.seeds
                val share = if (fraction < .01) "<0.01%" else
                    String.format(java.util.Locale.ROOT, "%.2f%%",fraction)
                return "双目微调 $sites 点 · 占输入深度 $share"
            }
            return note
        }

        fun from(result:ScanResult,ms:Long,computer:Boolean=false,fallback:Boolean=false):ScanReceipt {
            val v=result.volume
            val check = result.mode == DetailMode.WALK && result.patch != null && !result.constrained
            val title=when {
                computer -> "电脑重建"
                fallback -> if (result.volume.patch != null) "已改用本机" else "电脑未采用"
                result.mode==DetailMode.ITEM -> "桌上物件"
                result.mode==DetailMode.WALK -> "本机行走精扫"
                result.local -> "局部精扫"
                result.requested -> "房间精扫"
                else -> "系统扫描"
            }
            val tip=when {
                result.mode==DetailMode.ITEM && result.patch!=null -> "底部按桌面估算 · 请从侧面检查贴合"
                !result.requested -> "局部精扫可单独补上墙前的物体或缺面"
                result.failed || result.overBudget -> "可以在空间页单独补扫想画的地方"
                check -> "房间对齐不稳 · 侧看桌边，若有重影可局部精扫"
                result.volume.relative -> "仅通过视角间校验 · 请从侧面检查贴合"
                result.patch!=null -> "请从侧面检查贴合，再在新表面试画"
                result.views<2 -> "保持对准物体，侧移后再停一秒"
                !result.constrained -> "请让物体和墙角一起入镜，再换个角度"
                result.added>0 || result.refined>0 -> "已校正原有画布，没有额外创建独立表面"
                else -> "没有可靠的新表面，保留了原来的画布"
            }
            // A shared edge split or a face centre adds exactly two triangles
            // per new vertex. Also count changes to an existing surface.
            val count=(result.patch?.triangleCount ?: 0)+
                2*(result.added-(result.patch?.vertexCount ?: 0)).coerceAtLeast(0)
            val summary=when {
                !result.requested -> "已锁定 ${result.room.size} 块表面"
                result.stereoRequested && result.patch!=null && v.stereoSites==0 ->
                    "已融合 ${v.connected} 个视角 · 双目未参与"
                result.volume.relative && result.local -> "已加入手动确认的局部补面"
                result.volume.patch!=null -> "已融合 ${v.connected} 个视角"
                result.patch!=null -> "双视角补面"
                result.added>0 || result.refined>0 -> "已校正原有表面"
                else -> "沿用系统扫描"
            }
            return ScanReceipt(title,summary,result.views,v.connected,result.aligned,count,result.refined,
                v.stereoSites,ms,tip,result.requested,detail(result,computer),result.roomSamples,check)
        }
    }
}

/** A rolling numeric log in app-private storage. Intentionally no free-form
 * fields, identifiers, positions, matrices, image data, strokes or timestamps. */
internal object ScanReport {
    private const val NAME="scan-stats-v3.txt"
    private const val KEEP=8
    private val line=Regex("""[a-zA-Z0-9]+=-?\d+( [a-zA-Z0-9]+=-?\d+)*""")

    fun encode(result:ScanResult,hint:DepthHint,durationMs:Long,allow:Boolean,localAttempt:Boolean=false):String {
        val stats=hint.stats
        val v=result.volume
        val mode=when { hint.mode==DetailMode.WALK -> 4;hint.mode==DetailMode.ITEM -> 5;localAttempt -> 3;result.local -> 2;result.requested -> 1;else -> 0 }
        val method=when {
            v.patch!=null -> 3
            result.patch!=null -> 2
            result.added>0 || result.refined>0 -> 1
            else -> 0
        }
        val geometry=result.room
        val retained = if (hint.mode == DetailMode.WALK)
            "swaps=${stats.replaced} fullSkips=${stats.capacityRejected} " else ""
        return "v=3 mode=$mode method=$method " + retained +
            "meshes=${geometry.count { it.id.startsWith("real_") }} planes=${geometry.count { it.id.startsWith("plane_") }} " +
            "roomSamples=${result.roomSamples} faces=${geometry.sumOf { it.triangleCount }} reads=${stats.reads} repeats=${stats.repeated} " +
            "reject=${stats.rejected} motion=${stats.motion} missingPose=${stats.noPose} late=${stats.late} " +
            "views=${result.views} translated=${hint.translated} aligned=${result.aligned} " +
            "fitMm=${result.fitMm} fit75Mm=${result.fit75Mm} fitSamples=${result.fitSamples} " +
            "anchored=${if(result.constrained) 1 else 0} shiftMm=${result.correctionMm} rotationMdeg=${result.rotationMdeg} " +
            "checkMm=${result.checkMm} check95Mm=${result.checkP95Mm} canAdd=${if(allow) 1 else 0} " +
            "relative=${if(v.relative) 1 else 0} linked=${v.connected} seeds=${v.seeds} blocked=${v.blocked} conflicts=${v.rejected} " +
            "gridMm=${v.gridMm} pieces=${v.components} flat=${v.flat} adjusted=${result.refined} " +
            "added=${result.added} patchFaces=${result.patch?.triangleCount ?: 0} " +
            "stereoReads=${stats.stereoReads} stereoFrames=${stats.stereoFrames} verifiedSites=${v.stereoSites} " +
            "failed=${if(result.failed) 1 else 0} overBudget=${if(result.overBudget) 1 else 0} buildMs=$durationMs"
    }

    internal fun append(previous:String,next:String):String {
        require(line.matches(next) && next.length<=1024)
        val valid=previous.lineSequence().filter { it.length<=1024 && line.matches(it) }.toList()
        return (valid.takeLast(KEEP-1)+next).joinToString("\n",postfix="\n")
    }

    internal fun publish(
        previous: String, summary: String, confirmed: Boolean, review: WalkReview.Report? = null,
    ): String {
        if(!confirmed) return append(previous,"$summary applied=0")
        // A preview is not a committed surface. Update exactly its own last
        // matching entry. Never mark a more recent scan as applied.
        val rows=previous.trimEnd().lines().toMutableList()
        val index=rows.indexOfLast { it=="$summary applied=0" }
        if(index<0) return previous
        val counts = review?.let { " " + it.counts }.orEmpty()
        val detail = "$summary$counts applied=1"
        // Preserve the original row and commit bit if an older, long record has no spare room.
        rows[index] = if (detail.length <= 1024) detail else "$summary applied=1"
        return rows.joinToString("\n",postfix="\n")
    }

    @Synchronized fun record(
        context: Context?, summary: String, confirmed: Boolean = false, review: WalkReview.Report? = null,
    ) {
        if(context==null || summary.isBlank()) return
        try {
            val file=AtomicFile(File(context.filesDir,NAME))
            val previous=if(file.baseFile.length() in 1..16384L)
                String(file.readFully(),StandardCharsets.US_ASCII) else ""
            val content=publish(previous,summary,confirmed,review).toByteArray(StandardCharsets.US_ASCII)
            val output=file.startWrite()
            try {
                output.write(content)
                file.finishWrite(output)
            } catch(ex:Exception) {
                file.failWrite(output)
                throw ex
            }
            Log.i("StudioHealth","scanStats $summary applied=${if(confirmed) 1 else 0}")
        } catch(ex:Exception) {
            Log.w("StudioHealth","scanStatsSkipped=${ex.javaClass.simpleName}")
        }
    }
}
