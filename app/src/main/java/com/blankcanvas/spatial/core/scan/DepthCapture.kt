package com.blankcanvas.spatial.core.scan

import android.content.Context
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class WalkSignal { ACTIVE, HOLD, LOCATING, COVERED, WAITING, NOT_RETAINED }

// Only a valid read declined by makeRoom may advance the *instructions*.
// A repeat, slow read or empty depth never refreshes a directional cue.
internal fun DepthBursts.walkRejection(before: Int): WalkSignal =
    if (capacityRejected > before) WalkSignal.NOT_RETAINED else WalkSignal.WAITING

internal data class DepthHint(
    val enabled:Boolean=false,val count:Int=0,val help:String="",val pending:Boolean=false,
    val mode:DetailMode=DetailMode.ROOM,val translated:Int=0,val stereo:Boolean=false,
    val unavailable:Boolean=false,val serial:Long=0,val stats:CaptureStats=CaptureStats(),val priorCount:Int=0,
    val stereoEnabledAt:Long=-1L,
    // Accepted depth headings only. No inference about surface completeness.
    val walkHeading:Int=-1,val walkSeen:Int=0,val walkSignal:WalkSignal=WalkSignal.ACTIVE,
    val walkGuide:WalkGuide?=null,
    val waypoint: WalkWaypoint? = null,
    val coverage: WalkCoverage? = null
) {
    val rollingWalk get()=mode==DetailMode.WALK && count>=DepthBursts.WALK_LIMIT
    // A full stationary or local capture stops reading. WALK keeps replacing views.
    val atCapacity get()=enabled && mode!=DetailMode.WALK && count>=DepthBursts.limit(mode)
    val needsRetake get()=atCapacity && !ready
    val ready get()=translated>=2 && when(mode) {
        DetailMode.WALK -> count>=5
        DetailMode.ITEM -> count>=4
        else -> priorCount==0 || count>priorCount || unavailable
    }
}
internal data class CaptureStats(
    val reads:Int=0,val repeated:Int=0,val rejected:Int=0,val motion:Int=0,
    val noPose:Int=0,val late:Int=0,val stereoReads:Int=0,val stereoFrames:Int=0,
    val checkedTables:Int=0,val seenTables:Int=0,
    val replaced:Int=0, val capacityRejected:Int=0
)

/** A full scan owns its reader. Closing or replacing the room detaches that reader
 * before taking the list of immutable bursts. No depth data is persisted. */
internal class DepthCapture(
    private val context:()->Context?,
    private val foreground:()->Boolean,
    private val pose:()->DepthPose?,
    private val track:(Boolean)->Unit
) {
    private val hint=MutableStateFlow(DepthHint())
    val state=hint.asStateFlow()
    private var job: Job?=null
    private var current:DepthBursts?=null
    private val gate=Any()

    val history=PoseHistory()
    private var serial=0L
    fun stereo(id:Long,on:Boolean) {
        synchronized(gate) {
            val h=hint.value
            if(h.enabled && h.serial==id && (!on || !h.atCapacity)) {
                if(!on && h.mode.continuous) StereoSolve.erase(completed)
                hint.value=h.copy(stereo=on,unavailable=false,
                    stereoEnabledAt=when {
                        !on -> -1L
                        h.stereo -> h.stereoEnabledAt
                        else -> SystemClock.elapsedRealtime()
                    },
                    stats=if(!on && h.mode.continuous) h.stats.copy(stereoFrames=0) else h.stats)
            }
        }
    }

    fun start(scope:CoroutineScope,mode:DetailMode=DetailMode.ROOM,seed:List<DepthFrame> = emptyList(),
              prior:DepthHint?=null,
              guidanceRoom: (() -> List<com.blankcanvas.spatial.core.mesh.SpatialMeshChunkData>?)? = null) {
        if(current!=null) return
        val app=context() ?: return
        val moving=mode.continuous
        val item=mode==DetailMode.ITEM
        val scan=DepthBursts(seed,target=mode==DetailMode.TARGET,mode=mode)
        val priorStats=prior?.stats ?: CaptureStats()
        synchronized(gate) {
            current=scan
            completed=seed
            val message=when {
                seed.isNotEmpty() -> "保持对准原物体 · 换个角度停一秒"
                item -> "俯看静止物件 · 距离约半米，四周留出桌面"
                moving -> "缓慢走动 · 靠近家具，从不同方向观察"
                mode==DetailMode.TARGET -> "对准物体中央 · 稍停片刻"
                else -> "准备深度传感器"
            }
            hint.value=DepthHint(true,scan.count,message,mode=mode,serial=++serial,
                stereo=prior?.stereo==true,stats=priorStats,translated=scan.translated,priorCount=seed.size)
        }
        track(true)
        job=scope.launch(Dispatchers.IO) {
            val continuity=DepthContinuity()
            var nextSurvey=0L
            var waitingSince=0L
            var reads=priorStats.reads
            var noPose=priorStats.noPose
            var motion=priorStats.motion
            var late=priorStats.late
            var stereoReads=priorStats.stereoReads
            var stereoFrames=priorStats.stereoFrames
            var stereoErrors=0
            var checkedTables=0
            var seenTables=0
            var retryAfter=0L
            val aimAfter=SystemClock.elapsedRealtime()+if(mode.local) 1600L else 0L
            val walking=mode==DetailMode.WALK
            val coach = if (walking) WalkCoach() else null
            val progress = if (walking) WalkProgress() else null
            val director = if (walking && guidanceRoom != null) WalkDirector(guidanceRoom) else null
            var observed: DepthPose? = null
            fun show(msg:String,unavailable:Boolean=false,signal:WalkSignal=WalkSignal.ACTIVE) {
                val views = if (walking && !unavailable) scan.snapshot() else emptyList()
                val coverage = if (unavailable) null else progress?.update(views, observed, signal)
                val touring = coverage != null && scan.count >= 5 && scan.translated >= 2
                // Only a measured target consistent with the next requested
                // bearing may replace the compass during LEVEL or DOWN.
                val bearing = coverage?.takeIf { touring &&
                    (it.stage == WalkStage.LEVEL || it.stage == WalkStage.DOWN) }
                val guide = when {
                    unavailable -> null
                    touring -> WalkGuide(observed?.ms ?: -1L, coverage.heading,
                        coverage.seen, levelSeen = coverage.level, downSeen = coverage.down)
                    else -> coach?.update(views, observed, signal, scan.translated)
                }
                val waypoint = if (unavailable || coverage?.stage == WalkStage.DONE) null else
                    director?.update(views, observed, signal,
                        offer = !touring || bearing != null || coverage?.task == WalkTask.PAIR,
                        bearing = bearing)
                synchronized(gate) {
                    if (current===scan) {
                        val pending=scan.count==0 && continuity.pending!=null
                        hint.value=hint.value.copy(count=scan.count,help=msg,pending=pending,
                            translated=scan.translated,unavailable=unavailable,
                            walkHeading=guide?.heading ?: -1,walkSeen=guide?.seen ?: 0,walkGuide=guide,
                            waypoint=waypoint, coverage=coverage, walkSignal=if(walking) signal else WalkSignal.ACTIVE,
                            stats=CaptureStats(reads,scan.repeated+priorStats.repeated,
                                scan.rejected+priorStats.rejected,motion,noPose,late,stereoReads,stereoFrames,checkedTables,seenTables,
                                scan.replaced,scan.capacityRejected))
                    }
                }
            }
            var previous:DepthPose?=null
            var inactive=0
            var primed=false
            var bad=0
            var nextLog=0L
            while (isActive && !scan.ready) {
                delay(if (previous==null) 48L else 95L)
                if (!foreground()) {
                    if(moving && hint.value.stereo && inactive==0) {
                        synchronized(gate) {
                            if(current===scan) {
                                StereoSolve.erase(completed)
                                stereoFrames=0
                                hint.value=hint.value.copy(stereo=false,stats=hint.value.stats.copy(stereoFrames=0))
                            }
                        }
                    }
                    if (inactive == 0) {
                        director?.reset()
                        synchronized(gate) {
                            if (current === scan) hint.value = hint.value.copy(waypoint=null, walkGuide=null)
                        }
                    }
                    inactive++
                    waitingSince=0L
                    previous=null
                    scan.pause()
                    continuity.pause()
                    continue
                }
                val start=SystemClock.elapsedRealtime()
                val first=pose()?.takeIf { start-it.ms in 0..120 && it.valid() }
                if(walking) observed=first
                if (!primed) {
                    primed=true
                    // The first service call can take seconds. Never register that result
                    // against a later pose. The service is warmed only on explicit opt-in.
                    try {
                        withTimeout(6200) { PicoDepth.read(app).fill(0f) }
                        Log.i("StudioHealth","depthReady ms=${SystemClock.elapsedRealtime()-start}")
                    } catch (timeout:TimeoutCancellationException) {
                        show("深度暂不可用 · 可退出精扫",true)
                        break
                    } catch (cancel:CancellationException) { throw cancel }
                    catch (failure:Exception) {
                        Log.i("StudioHealth","depthInit=${failure.javaClass.simpleName}")
                    } catch (_:LinkageError) {
                        show("当前系统不支持深度 · 可退出精扫",true)
                        break
                    }
                    continue
                }
                if(start<aimAfter) continue
                if (first==null) {
                    noPose++
                    previous=null
                    scan.pause()
                    continuity.pause()
                    show("等待稳定定位",signal=WalkSignal.LOCATING)
                    if (noPose%16==1) Log.i("StudioHealth","depthWait inactive=$inactive noPose=$noPose motion=$motion")
                    // A sparse foreground mask only. Stop once we have a candidate,
                    // a full burst, or no tracking for several seconds.
                    if(moving) continue
                    if (waitingSince==0L) waitingSince=start
                    if (scan.count>0 || continuity.pending!=null || start<nextSurvey || start-waitingSince>3500) continue
                    nextSurvey=start+260
                } else {
                    waitingSince=0L
                    val prev=previous
                    previous=first
                    if (prev!=null && prev.ms==first.ms) continue
                    if (prev!=null && (first.ms-prev.ms !in 1..300 || !first.near(prev,if(moving) .145f else .026f,if(moving) .980f else .9994f))) {
                        motion++
                        scan.resetPose()
                        if (continuity.pending==null) continuity.clear()
                        show("放慢转头 · 对准细节停一秒",signal=WalkSignal.HOLD)
                        continue
                    }
                    val state=hint.value
                    if (scan.covered(first) && !(moving && state.stereo && start>=retryAfter &&
                            scan.canRefresh(first,state.stereoEnabledAt) && history.still(start,start,first))) {
                        scan.resetPose()
                        show(when {
                            moving && state.stereo && stereoFrames==0 && !scan.nearForStereo() ->
                                if(item) "双目需要近景 · 请在约半米处对准物件"
                                else "双目需要近景 · 靠近到约一米再侧移"
                            item -> "保持物件在准星内 · 从左右和斜上方观察"
                            moving && scan.translated>=2 -> "这个角度已记录 · 请绕到另一侧"
                            scan.translated<2 -> "保持对准 · 向侧面移约 20 厘米"
                            mode==DetailMode.TARGET && scan.count<=seed.size -> "请换到新的位置 · 对准同一个物体"
                            mode==DetailMode.TARGET -> "已取景 · 换一侧或开始重建"
                            else -> "换个角度停一秒 · 或融合锁定"
                        },signal=WalkSignal.COVERED)
                        continue
                    }
                }
                val pixels=try {
                    withTimeout(5800) { PicoDepth.read(app) }
                } catch (timeout:TimeoutCancellationException) {
                    show("深度暂不可用 · 可退出精扫",true)
                    break
                } catch (cancel:CancellationException) { throw cancel }
                catch (failure:Exception) {
                    Log.i("StudioHealth","depthUnavailable=${failure.javaClass.simpleName}")
                    if (++bad>=2 || failure is SecurityException) {
                        show("深度暂不可用 · 可退出精扫",true)
                        break
                    }
                    if(walking) show("等待深度更新 · 请停稳",signal=WalkSignal.WAITING)
                    delay(320)
                    continue
                } catch (_:LinkageError) {
                    show("当前系统不支持深度 · 可退出精扫",true)
                    break
                }
                ensureActive()
                val now=SystemClock.elapsedRealtime()
                val after=pose()
                if (!foreground() || now-start !in 0..105) {
                    late++
                    if(walking || late%5==0) show("等待传感器更新 · 请保持不动",signal=WalkSignal.WAITING)
                    previous=null
                    scan.pause()
                    continuity.pause()
                    continue
                }
                bad=0
                if(first==null) {
                    continuity.read(now,pixels,null)
                    continue
                }
                if(after==null || now-after.ms !in 0..120 || after.ms-first.ms !in 0..160 ||
                    !after.valid() || (if(moving) !first.near(after,if(item) .013f else .035f,
                        if(item) .9997f else .9988f) else !first.near(after) || !history.still(start,now,first))) {
                    motion++
                    previous=null
                    scan.resetPose()
                    if(walking) show("对准同一处停一秒",signal=WalkSignal.HOLD)
                    continue
                }
                reads++
                val previousSettling=scan.settling
                val missed=scan.missedTarget
                val input=DepthFrame(first,pixels)
                val stereoState=hint.value
                val retry=moving && stereoState.stereo && scan.canRefresh(first,stereoState.stereoEnabledAt) && now-start<=80 &&
                    pixels.count(DepthFrame::usable)>=DepthFrame.COUNT/10 && scan.freshForPair(pixels)
                val priorCapacityRejected=scan.capacityRejected
                val accepted=retry || scan.push(input,after,now-start)
                if(!moving && scan.count==0 && continuity.pending==null) {
                    continuity.read(now,pixels,first)
                    continuity.pending?.let { candidate ->
                        synchronized(gate) {
                            if(current===scan) completed=listOf(candidate)
                        }
                        Log.i("StudioHealth","depthCandidate agreement=${continuity.peakAgreement} referenceOnly=true")
                    }
                }
                if (accepted) {
                    continuity.clear()
                    synchronized(gate) {
                        // Publish only complete, immutable bursts. Locking never waits
                        // for a service result or pixel filtering.
                        if (current===scan) completed=scan.snapshot()
                    }
                    if (scan.ready && scan.translated < 2) {
                        show("取景已满 · 请重新取景")
                        break
                    }
                    val advice=when {
                        scan.ready -> "采样已满 · 可以重建"
                        item && scan.count<4 -> "至少 4 个视角 · 侧移时对准物件"
                        item && scan.translated<2 -> "保持对准 · 向侧面移约 10 厘米"
                        item -> "可预览 · 再补两个侧面有助于识别边缘"
                        moving && scan.count>=5 && scan.translated>=2 -> "继续走动补齐遮挡处 · 可随时融合"
                        moving -> "缓步侧移，避免只在原地转头"
                        scan.translated<2 -> "保持对准 · 向侧面移约 20 厘米"
                        else -> "可开始重建 · 多看几个角度更稳"
                    }
                    val last=if(retry) input else scan.snapshot().last()
                    show(advice)
                    if(moving && !hint.value.stereo) stereoFrames=0
                    if(moving && stereoState.stereo && foreground() && scan.wantPair(now,if(retry) input else null)) {
                        retryAfter=now+450
                        stereoReads++
                        val before=SystemClock.elapsedRealtime()
                        var pair:StereoPair?=null
                        try {
                            pair=withTimeoutOrNull(4000L) { PicoStereoInput.read(app) }
                            ensureActive()
                            val end=SystemClock.elapsedRealtime()
                            val latest=pose()
                            val sample=pair
                            if(sample==null) stereoErrors++
                            else if(latest!=null && end-latest.ms in 0..100 && end-before in 0..160 &&
                                last.pose.near(latest,.014f,.9998f) && history.still(before,end,after)) {
                                synchronized(gate) {
                                    if(current===scan && hint.value.stereo && foreground() &&
                                        hint.value.stereoEnabledAt==stereoState.stereoEnabledAt) {
                                        scan.attachPair(sample,if(retry) input else null,stereoState.stereoEnabledAt)
                                        pair=null
                                        stereoFrames++
                                        stereoErrors=0
                                        completed=scan.snapshot()
                                    }
                                }
                            } else show("近景双目需要短暂停稳 · 深度仍在采集",signal=WalkSignal.HOLD)
                        } catch(cancel:CancellationException) {
                            throw cancel
                        } catch(ex:Exception) {
                            stereoErrors++
                            Log.i("StudioHealth","pairUnavailable=${ex.javaClass.simpleName}")
                        } catch(_:LinkageError) { stereoErrors++ }
                        finally { pair?.erase() }
                        Log.i("StudioHealth","pairRead attempts=$stereoReads frames=$stereoFrames " +
                            "durationMs=${SystemClock.elapsedRealtime()-before} errors=$stereoErrors")
                        if(stereoErrors>=2) {
                            synchronized(gate) {
                                if(current===scan) {
                                    StereoSolve.erase(completed)
                                    stereoFrames=0
                                    hint.value=hint.value.copy(stereo=false)
                                }
                            }
                            show("双目暂不可用 · 继续采集深度")
                            stereoErrors=0
                        } else if(pair==null) show(advice)
                    } else if(!moving && hint.value.stereo && !last.referenceOnly && foreground()) {
                        stereoReads++
                        val before=SystemClock.elapsedRealtime()
                        val sample=try {
                            withTimeoutOrNull(3900L) { StereoService.read(app) }
                        } catch(cancel:CancellationException) { throw cancel }
                        catch(failure:Exception) {
                            Log.i("StudioHealth","stereoUnavailable=${failure.javaClass.simpleName}")
                            null
                        } catch(_:LinkageError) { null }
                        ensureActive()
                        val end=SystemClock.elapsedRealtime()
                        val latest=pose()
                        if(sample==null) {
                            if(++stereoErrors>=2) {
                                synchronized(gate) {
                                    if(current===scan) hint.value=hint.value.copy(stereo=false)
                                }
                                show("双目不可用 · 继续深度精扫")
                            }
                        } else if (foreground() && hint.value.stereo && latest!=null && end-latest.ms in 0..100 &&
                            end-before in 0..150 && last.pose.near(latest,.012f,.9999f) &&
                            history.still(before,end,after) && scan.attachStereo(sample)) {
                            stereoFrames++
                            synchronized(gate) { if(current===scan) completed=scan.snapshot() }
                            show(advice)
                        }
                        Log.i("StudioHealth","stereo attempts=$stereoReads frames=$stereoFrames " +
                            "valid=${sample?.valid ?: 0} readMs=${end-before}")
                    }
                    // Run after the time-critical stereo read. Never count a
                    // repeat at the same position as another support view.
                    if(item && !retry && seenTables<3) {
                        checkedTables++
                        if(ItemScan.seesTable(last)) seenTables++
                        show(hint.value.help)
                    }
                } else if(walking) {
                    val signal=scan.walkRejection(priorCapacityRejected)
                    show(if (signal == WalkSignal.NOT_RETAINED) "保留原有视角 · 换个角度补看"
                        else "等待深度更新 · 请停稳",signal=signal)
                } else if(scan.missedTarget!=missed) {
                    show(if(item) "请俯视桌上物件，保持约半米距离" else "未看清目标 · 对准近处物体中央")
                } else if(scan.count==0 && scan.missedTarget>0 && scan.settling==previousSettling) {
                    show("重新对准物体中央 · 停一秒")
                } else if(scan.settling!=previousSettling) {
                    show("等待深度稳定 · 保持对准",signal=WalkSignal.HOLD)
                } else if(scan.count==0 && scan.repeated>18 && scan.repeated>(reads-priorStats.reads)*3/4) {
                    show("深度更新较慢 · 换个角度停一秒")
                } else show("请保持不动 · 正在采样")
                if (accepted || now>=nextLog) {
                    Log.i("StudioHealth","depthCapture reads=$reads changed=${scan.unique} repeated=${scan.repeated} " +
                        "rejected=${scan.rejected} views=${scan.count} reconciled=${scan.reconciled} settling=${scan.settling} " +
                        "agreement=${continuity.peakAgreement} ms=${now-start}")
                    nextLog=now+3500L
                }
            }
        }.also { reader ->
            reader.invokeOnCompletion {
                synchronized(gate) { if(current===scan) track(false) }
            }
        }
    }

    private var completed:List<DepthFrame> = emptyList()
    fun snapshot()=synchronized(gate) { completed }

    fun finish(forSolve:Boolean=false):List<DepthFrame> {
        history.record(null)
        job?.cancel()
        job=null
        track(false)
        return synchronized(gate) {
            current=null
            hint.value=DepthHint()
            completed.also { if(!forSolve) StereoSolve.erase(it);completed=emptyList() }
        }
    }
}
