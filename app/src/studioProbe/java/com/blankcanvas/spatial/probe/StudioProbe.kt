package com.blankcanvas.spatial.probe

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import com.blankcanvas.spatial.core.BlankCanvasCoordinator as S
import com.blankcanvas.spatial.core.battle.*
import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.scan.*
import com.blankcanvas.spatial.SyntheticScan
import com.blankcanvas.spatial.MeasuredRoom
import com.blankcanvas.spatial.DepthBenchmark
import com.blankcanvas.spatial.core.paint.*
import com.blankcanvas.spatial.platform.LaunchActivity
import com.blankcanvas.spatial.core.gun.HandBarrel
import java.io.File
import java.util.concurrent.FutureTask
import kotlinx.coroutines.flow.MutableStateFlow

/** Opt-in hardware smoke tests. Never export spatial data or read/write the wearer's artwork. */
class StudioProbe : Instrumentation() {
    private var profile = "full"
    private var runKey = ""
    private var stage = "full"
    private var soakSeconds = 0
    private var pcWaitSeconds = 240
    private var pcFixture = "jitter"
    private val synthetic get() = profile == "atelier" || profile == "pc" || profile == "lab"
    private val failures = mutableListOf<String>()
    private lateinit var sandbox:File
    internal fun note(text:String) {
        Log.i("StudioProbe",if (runKey.isEmpty()) text else "run=$runKey $text")
    }
    internal fun verify(name:String, ok:Boolean) {
        note("$name=${if (ok) "ok" else "failed"}")
        if (!ok) failures.add(name)
    }
    internal fun <T> ui(test:()->T):T {
        val task=FutureTask<T> { test() }
        runOnMainSync(task)
        return task.get()
    }
    internal fun until(ms:Long=10000, test:()->Boolean):Boolean {
        val end=SystemClock.elapsedRealtime()+ms
        do {
            if (ui(test)) return true
            Thread.sleep(120)
        } while (SystemClock.elapsedRealtime()<end)
        return false
    }
    // Run short foreground gestures on the main thread as soon as the OS
    // genuinely resumes. Never fake an onResume or advance a suspended clock.
    internal fun active(ms:Long=28000,test:()->Boolean):Boolean {
        val deadline=SystemClock.elapsedRealtime()+ms
        do {
            if (S.studioActive && ui { S.studioActive && test() }) return true
            Thread.sleep(if (S.studioActive) 30 else 12)
        } while(SystemClock.elapsedRealtime()<deadline)
        return false
    }
    override fun onCreate(arguments:Bundle?) {
        super.onCreate(arguments)
        profile=arguments?.getString("profile")?:"full"
        check(targetContext.packageName=="com.blankcanvas.spatial.contour")
        if (arguments?.containsKey("runKey") == true) require(synthetic)
        if (synthetic) {
            runKey=arguments?.getString("runKey").orEmpty()
            require(runKey.isEmpty() || runKey.matches(Regex("[0-9a-f]{12}")))
            if (profile == "lab") require(runKey.isNotEmpty())
            stage=arguments?.getString("stage") ?: "full"
            require(stage in listOf("scene","paint","full"))
            soakSeconds=arguments?.getString("soak")?.toInt()?.coerceIn(0,600) ?: 0
            pcWaitSeconds=arguments?.getString("pcWait")?.toInt()?.coerceIn(30,600) ?: 240
            pcFixture=arguments?.getString("pcFixture") ?: "jitter"
            require(pcFixture in listOf("jitter","exact","standby"))
            // Must precede Application.onCreate and stage mounting. Calling the
            // public selector here would start a second room before SDK setup.
            check(!S.tracksRealRoom && !S.samplingDepth)
            @Suppress("UNCHECKED_CAST")
            val mode = S.javaClass.getDeclaredField("_meshSourceMode").apply { isAccessible=true }
                .get(S) as MutableStateFlow<MeshSourceMode>
            mode.value = if (profile=="atelier") MeshSourceMode.ATELIER else MeshSourceMode.MOCK_ROOM
            check(S.meshSourceMode.value==mode.value && mode.value!=MeshSourceMode.AUTO)
        }
        sandbox=File(targetContext.cacheDir,"studio-probe")
        if (sandbox.exists()) check(sandbox.deleteRecursively())
        check(sandbox.mkdirs())
        val isolated=object:ContextWrapper(targetContext) {
            override fun getFilesDir()=sandbox
            override fun getExternalFilesDir(type:String?):File? =
                if (synthetic) File(sandbox,"external").apply { mkdirs() }
                else super.getExternalFilesDir(type)
            override fun getApplicationContext():Context=this
            override fun getSharedPreferences(name:String,mode:Int)=super.getSharedPreferences("probe_"+name,mode)
        }
        isolated.getSharedPreferences("studio",0).edit().clear().commit()
        S.attachContext(isolated)
        start()
    }

    private class MissingCoverage:Exception()

    override fun onStart() {
        try {
            if (synthetic) {
                check(S.library.storage?.preview("probe")?.parentFile==File(sandbox,"snapshots")) { "isolation" }
                check(!S.tracksRealRoom && !S.samplingDepth)
                note("studio-probe-isolated-v2 profile=$profile isolated=true synthetic=true")
                if (profile=="lab") {
                    // Headless. No Activity, external files, capture or saved-room load.
                    check(S.meshSourceMode.value == MeshSourceMode.MOCK_ROOM && !S.depthHint.value.enabled)
                    note("studio-probe-lab-v1")
                    LabProbe.run(::note)
                    check(S.meshSourceMode.value == MeshSourceMode.MOCK_ROOM && !S.depthHint.value.enabled)
                    note("labComplete=ok")
                } else if (profile=="pc") {
                    // No Activity, real room or device frames are needed for this round trip.
                    val external = checkNotNull(targetContext.getExternalFilesDir(null))
                    PcRoundTrip.run(File(external,"PcRebuild"),pcWaitSeconds,pcFixture,::note)
                } else {
                    check(S.meshSourceMode.value==MeshSourceMode.ATELIER)
                    launchStudio()
                    AtelierProbe(this).run(stage,soakSeconds)
                }
                verify("noRoomCapture",!S.tracksRealRoom && !S.samplingDepth)
            } else runRoomProfile()
        } catch (_:MissingCoverage) {
            note("blocked=noLockableRoom")
        } catch (error:Throwable) {
            failures.add("exception")
            val why=generateSequence(error){ it.cause }.last()
            note("exception=${why.javaClass.name} site=${why.stackTrace.take(5).joinToString()}")
        }
        note("done failures=${failures.joinToString().ifEmpty{"none"}}")
        finish(if(failures.isEmpty()) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply { putString("failures",failures.joinToString()) })
    }

    private fun launchStudio() {
            val intent=Intent(targetContext,LaunchActivity::class.java).apply {
                action=Intent.ACTION_MAIN
                addCategory(Intent.CATEGORY_LAUNCHER)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            targetContext.startActivity(intent)
    }

    private fun runRoomProfile() {
            launchStudio()
            verify("started",until(24000) { S.isScanning.value || S.isSpaceLocked.value })
            note("sim=${S.simulatedHardware} permission=${S.hasSpatialDataPermission} realSource=${S.tracksRealRoom}")
            check(S.tracksRealRoom)
            check(S.library.storage?.preview("probe")?.parentFile==File(sandbox,"snapshots")) { "isolation" }
            ui { S.enterStudio(false) }
            note("handAccess=${S.handsAllowed.value}")
            verify("mesh",until(32000){ S.areaStats.value.chunkCount>0 })
            if(profile=="density" && android.os.Build.VERSION.SDK_INT>=27) {
                check(!S.simulatedHardware)
                verify("densityForeground",active { true })
                verify("densityRead",DepthScaleProbe.run(targetContext,{ S.studioActive },::note))
            } else if(profile=="volume") {
            controlledVolume()
        } else if (profile=="precision") {
                verify("canUseDepth",ui { S.canUseDepth })
                ui { S.toggleDepth() }
                verify("depthEnabled",ui { S.depthHint.value.enabled })
                val collected=until(69000) { S.depthHint.value.count>=1 }
                note("captured=$collected count="+S.depthHint.value.count+" pending="+S.depthHint.value.pending)
                until(7200) { S.studioActive && S.paintEngine.snapshotChunks().any { it.id.startsWith("real_") } }
            } else if (profile=="depth") probeDepth()
            else Thread.sleep(if (profile=="quick") 1200 else 7400)
            if (profile=="depth") {
                note("nativeReady="+until(16000){ S.studioActive && S.paintEngine.snapshotChunks().any { it.id.startsWith("real_") } })
            }
            summary("preview")
            // A plane can be retracted while the unworn device is suspended.
            // Validate the live canvas and issue the lock on the same UI tick.
            val waiting=SystemClock.elapsedRealtime()
            val sent=until(46000) {
                if(S.areaStats.value.chunkCount==0 || S.paintEngine.snapshotChunks().isEmpty()) false
                else {
                    S.lockCurrentSpace()
                    S.assembly.value!=0 || S.isSpaceLocked.value
                }
            }
            note("lockRequest=$sent waitMs=${SystemClock.elapsedRealtime()-waiting}")
            val locked=sent && until(26000) { S.isSpaceLocked.value && S.assembly.value==0 }
            verify("locked",locked)
            if(!locked) throw MissingCoverage()
            summary("lock")
            Thread.sleep(5200)
            if (profile=="standby") standby()
            else if (profile=="rounds") rounds()
            else if (profile=="contour") contours()
            else if(profile=="precision") {
                verify("depthEnded",!S.depthHint.value.enabled && !S.samplingDepth && S.depthPose==null)
                verify("depthOutcome",S.lastDepthResult.isNotEmpty())
                note("depthFused=${S.lastDepthResult.contains("已融合")}")
                checkInkOnLockedSurface()
                controlledPair()
            } else if (profile=="volume") {
            checkInkOnLockedSurface()
            val before=ui { S.paintEngine.snapshotChunks().toList() }
            val ink=ui { S.surfaceCanvas.buffer.activeTriangleCount }
            if (ui { S.supportsFocus }) {
                val began=ui { S.beginFocus();S.focus.value.stage==FocusStage.AIM }
                verify("focusBegins",began)
                if(began) {
                    ui { S.startFocusCapture() }
                    verify("focusCapture",ui { S.depthHint.value.enabled && S.depthHint.value.mode==DetailMode.TARGET })
                    Thread.sleep(3000)
                    ui { S.cancelFocus() }
                    verify("focusRollback",ui { S.isSpaceLocked.value && !S.focus.value.active &&
                        S.paintEngine.snapshotChunks().toList()==before && !S.samplingDepth &&
                        S.surfaceCanvas.buffer.activeTriangleCount==ink })
                    replayFocus(before,ink)
                }
            }
        } else if (profile!="scan" && profile!="depth" && profile!="density") exercise()
    }

    private fun visibleRay():Pair<Vec3f,Vec3f>? = ui {
            val o=S.latestEyeOrigin
            val f=S.latestEyeForward
            val right=f.cross(Vec3f.UP).normalized()
            val up=right.cross(f)
            val samples=(-6..6).flatMap { a -> (-4..4).map { b ->
                (f + right*(a*.16f) + up*(b*.2f)).normalized()
            }}.sortedByDescending { it.dot(f) }
            val hits=samples.filter { S.paintEngine.raycast(o,it)!=null }
            note("lockVisible=${hits.size}/${samples.size}")
            hits.firstOrNull()?.let { o to it }
    }

    private fun checkInkOnLockedSurface() {
        val ray=visibleRay()
        if(ray==null) {
            note("inkBlocked=noVisibleSurface")
            return
        }
        ui {
            S.chooseTool(CanvasTool.BRUSH)
            S.sprayAlongRay(ray.first,ray.second)
            S.breakFineStrokeChain()
        }
        val before=ui { S.surfaceCanvas.buffer.activeTriangleCount }
        note("inkFaces=$before")
        verify("surfaceInk",before>0)
        if(before>0) {
            verify("surfaceUndo",ui { S.undoLastStroke() && S.surfaceCanvas.buffer.activeTriangleCount<before })
            verify("surfaceRedo",ui { S.redoLastStroke() && S.surfaceCanvas.buffer.activeTriangleCount==before })
        }
    }

    /** Known motion and geometry. Always logged separately from real sensor evidence. */
    private fun controlledPair() {
        val a=SyntheticScan.pose; val b=SyntheticScan.moved
        val frames=listOf(SyntheticScan.sampleSurface(a),SyntheticScan.sampleSurface(b))
        val positions=floatArrayOf(-1f,-1f,2f, 1f,-1f,2f, 1f,1f,2f)
        val indices=intArrayOf(0,1,2)
        val other=SemanticCategory.OTHER
        val behind=SpatialMeshChunkData("lab","lab",positions,RealMeshSource.computeSmoothNormals(positions,indices),
            indices,Array(3){other},other)
        val started=SystemClock.elapsedRealtime()
        val out=DepthDetail.integrate(listOf(behind),frames,true) { note("synthetic $it") }
        val patch=out.patch
        verify("syntheticPairGenerated",patch!=null && out.room.first()===behind)
        if(patch==null) return
        val t=SystemClock.elapsedRealtime()-started
        val engine=VertexPaintEngine()
        engine.upsertChunk(patch)
        val deviations=ArrayList<Float>()
        for(x in -8..8) for(y in -7..7) {
            val dir=Vec3f(.05f*x,.05f*y,-1f).normalized()
            val point=engine.raycast(a.eye,dir)?.position ?: continue
            deviations.add(kotlin.math.abs(point.z-SyntheticScan.surface(point.x,point.y))*1000)
        }
        deviations.sort()
        note("syntheticPair faces=${patch.triangleCount} hits=${deviations.size}/255 " +
            "medianMm=${deviations.getOrNull(deviations.size/2)} p95Mm=${deviations.getOrNull(deviations.size*95/100)} buildMs=$t")
        verify("syntheticPairAccuracy",deviations.size>=200 && deviations[deviations.size*95/100]<12f)
        val rotated=frames[1].copy(pose=b.copy(eye=a.eye))
        verify("syntheticRotationRejected",DepthDetail.integrate(listOf(behind),listOf(frames[0],rotated),true).patch==null)
    }

    /** Inject only the scan request into the isolated activity, never the app's
     * storage. Render, validation, collision bake, history, and rollback are live. */
    private fun replayFocus(before:List<PaintableChunk>,ink:Int) {
        val frames=MeasuredRoom.views(noise=.0025f)
        fun preview() {
            ui {
                S.beginFocus()
                S.startFocusCapture()
                val hint=S.depthHint.value.copy(count=frames.size,translated=frames.size)
                S.buildFocus(FocusInput(hint,frames,MeasuredRoom.native,emptyList(),TransientExclusion()))
            }
        }
        fun pending()=until(32000) {
            S.assembly.value==0 && S.focus.value.stage in setOf(FocusStage.EMPTY,FocusStage.PREVIEW)
        } && ui { S.focus.value.stage==FocusStage.PREVIEW }
        preview()
        verify("fixturePreview",pending())
        verify("previewIsolated",ui {
            S.paintEngine.snapshotChunks().toList()==before && S.surfaceCanvas.buffer.activeTriangleCount==ink
        })
        ui { S.cancelFocus() }
        verify("previewDiscard",ui { !S.focus.value.active && S.isSpaceLocked.value &&
            S.paintEngine.snapshotChunks().toList()==before && S.surfaceCanvas.buffer.activeTriangleCount==ink })
        preview()
        if(!pending()) {
            verify("fixturePreviewAgain",false)
            ui { S.cancelFocus() }
            return
        }
        ui { S.applyFocus() }
        val applied=until(34000){ S.assembly.value==0 && !S.focus.value.active && S.isSpaceLocked.value }
        verify("fixtureApplied",applied)
        if(!applied) return
        val after=ui { S.paintEngine.snapshotChunks().toList() }
        verify("fixtureKeptOriginal",after.size==before.size+1 && after.containsAll(before) &&
            ui { S.surfaceCanvas.buffer.activeTriangleCount==ink })
        val added=after.singleOrNull { it.id.startsWith(CrossViewDepth.LOCAL_PREFIX) }
        verify("fixtureNewPatch",added!=null)
        if(added!=null) {
            val ray=Vec3f(0f,0f,-1f)
            val single=VertexPaintEngine()
            single.upsertPreparedChunk(added)
            val aligned=single.raycast(Vec3f.ZERO,ray)
            verify("fixtureAddedRay",aligned!=null &&
                kotlin.math.abs(aligned.position.z+MeasuredRoom.RANGE)<.01f)
        }
        if(ink>0) {
            verify("fixtureOriginalUndo",ui { S.undoLastStroke() && S.surfaceCanvas.buffer.activeTriangleCount<ink })
            verify("fixtureOriginalRedo",ui { S.redoLastStroke() && S.surfaceCanvas.buffer.activeTriangleCount==ink })
        }
        checkInkOnLockedSurface()
        val saved=File(sandbox,"scan-stats-v3.txt")
        verify("fixturePrivateSummary",until(6000) { saved.exists() } &&
            saved.readLines().any { "mode=3 " in it && "applied=1" in it })
    }

    private fun controlledVolume() {
        // Generated camera poses only. This exercises the production CPU path
        // on the headset without claiming physical-room alignment.
        val frames=MeasuredRoom.views(5,Vec3f(.012f,-.016f,.047f),noise=.003f)
        val start=SystemClock.elapsedRealtime()
        val result=DepthDetail.reconstruct(MeasuredRoom.native,frames,true,emptyList(),DetailMode.TARGET,
            additive=true,report={ note("fixture $it") })
        val patch=ScanSession.prepare(result,emptySet())
        val ms=SystemClock.elapsedRealtime()-start
        verify("fixtureMesh",patch!=null && result.constrained && result.correctionMm in 42..57)
        if(patch==null) return
        val engine=VertexPaintEngine()
        MeasuredRoom.native.forEach { engine.upsertChunk(it) }
        engine.upsertPreparedChunk(patch.chunk)
        val errors=ArrayList<Float>()
        for(y in -5..5) for(x in -7..7) {
            val ray=Vec3f(.045f*x,.044f*y,-MeasuredRoom.RANGE).normalized()
            val hit=engine.raycast(Vec3f.ZERO,ray) ?: continue
            if(hit.chunkId==patch.chunk.id) errors.add(kotlin.math.abs(hit.position.z+MeasuredRoom.RANGE)*1000)
        }
        errors.sort()
        note("fixtureVolume faces=${patch.chunk.triangleCount} hits=${errors.size}/165 " +
            "medianMm=${errors.getOrNull(errors.size/2)} p95Mm=${errors.getOrNull(errors.size*95/100)} buildMs=$ms")
        verify("fixtureAccuracy",errors.size>=155 && errors[errors.size*95/100]<12f)
        val back=engine.raycast(Vec3f.ZERO,Vec3f(.65f,0f,-MeasuredRoom.RANGE).normalized())
        verify("fixtureWallOutside",back?.semanticCategory==SemanticCategory.WALL)
        val blocked=DepthDetail.reconstruct(MeasuredRoom.native,frames,true,
            listOf(MeasuredRoom.back(3.43f,SemanticCategory.WINDOW,"guard")),DetailMode.TARGET)
        verify("fixtureWindow",blocked.patch==null)
        val moving=DepthDetail.reconstruct(MeasuredRoom.native,MeasuredRoom.views(motion=true),true,
            emptyList(),DetailMode.ROOM)
        verify("fixtureMotion",moving.patch==null)
        val narrow=DepthDetail.reconstruct(MeasuredRoom.native,MeasuredRoom.views(7,half=.023f),
            true,emptyList(),DetailMode.TARGET)
        note("fixtureStrip faces=${narrow.patch?.triangleCount ?: 0}")
        verify("fixtureStrip",(narrow.patch?.triangleCount ?: 0)>=18)
        val coarse=VertexPaintEngine()
        (MeasuredRoom.native+MeasuredRoom.coarseTarget()).forEach { coarse.upsertChunk(it) }
        val old=coarse.snapshotChunks()
        val room=old.map { it.data }
        fun miss()=kotlin.math.abs((coarse.raycast(Vec3f.ZERO,Vec3f(0f,0f,-1f))?.position?.z ?: 0f)+MeasuredRoom.RANGE)*1000
        val updated=DepthDetail.reconstruct(room,frames,true,emptyList(),DetailMode.TARGET,
            additive=true,reviseLocal=true)
        val preview=ScanSession.prepare(updated,old.map { it.id }.toSet(),room)
        val before=miss()
        val after=preview?.assemble(old,true)
        if(after!=null) coarse.commitScan(after)
        note("fixtureExisting beforeMm=$before afterMm=${miss()} added=${updated.added}")
        verify("fixtureExistingSurface",before>38f && preview?.revises==true && updated.patch==null &&
            preview.assemble(old,false)==null && miss()<9f)
        for(cylinder in listOf(true,false)) {
            val begin=SystemClock.elapsedRealtime()
            val model=DepthDetail.reconstruct(MeasuredRoom.native,DepthBenchmark.frames(cylinder),true,
                emptyList(),DetailMode.TARGET,additive=true)
            val metrics=model.patch?.let { DepthBenchmark.measure(it,cylinder) }
            val name=if(cylinder) "Curve" else "Opening"
            note("fixture$name hits=${metrics?.hits}/${metrics?.tested} p95Mm=${metrics?.p95Mm} "+
                "blocked=${metrics?.blocked} apertures=${metrics?.opening} ms=${SystemClock.elapsedRealtime()-begin}")
            verify("accept$name",metrics?.pass()==true)
        }
        val trial=MeasuredRoom.jitter(MeasuredRoom.views(7,noise=.002f))
        val initial=RoomAlignment.align(MeasuredRoom.native,trial)
        val polished=RoomAlignment.refine(MeasuredRoom.native,initial,TransientExclusion(),{},{ note(it) })
        note("fixturePose before95Mm=${initial.checkP95Mm} after95Mm=${polished.checkP95Mm}")
        verify("fixturePolish",polished!==initial && polished.checkP95Mm<initial.checkP95Mm)
        val stress=DepthBenchmark.frames(false,DepthBursts.MAX_VIEWS)
        val clock=SystemClock.elapsedRealtime()
        val memory=Runtime.getRuntime()
        fun liveMiB()=(memory.totalMemory()-memory.freeMemory())/(1024L*1024)
        val beginHeap=liveMiB()
        var sampled=beginHeap
        val maximum=DepthDetail.reconstruct(MeasuredRoom.native,stress,true,emptyList(),DetailMode.ROOM,
            progress={sampled=maxOf(sampled,liveMiB())})
        val quality=maximum.patch?.let { DepthBenchmark.measure(it,false) }
        note("fixtureLoad views=${maximum.views} linked=${maximum.volume.connected} hits=${quality?.hits}/${quality?.tested} "+
            "blocked=${quality?.blocked} ms=${SystemClock.elapsedRealtime()-clock} "+
            "heapStartMiB=$beginHeap heapSampleMiB=$sampled maxMiB=${memory.maxMemory()/1048576L}")
        verify("fixtureCapacity",maximum.views==40 && maximum.volume.connected>32 &&
            quality!=null && quality.blocked==0 && quality.hits*100>=quality.tested*90 && quality.p95Mm<15f)
    }

    private fun probeDepth() {
        if (S.simulatedHardware) return
        S.samplingDepth=true
        val bursts=DepthBursts()
        var candidate:DepthFrame?=null
        var sensorFrame:FloatArray?=null
        val distinctShots=ArrayList<DepthFrame>()
        var nonzero=0
        var distinct=0
        var last=0
        var samples=0
        val times=ArrayList<Long>()
        kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) {
            val deadline=SystemClock.elapsedRealtime()+72000L
            while (samples<24 && SystemClock.elapsedRealtime()<deadline) {
                if (!S.studioActive) { kotlinx.coroutines.delay(55);continue }
                val frame=samples
                val first=S.depthPose
                val start=SystemClock.elapsedRealtime()
                val pixels=PicoDepth.read(targetContext)
                val ms=SystemClock.elapsedRealtime()-start
                val after=S.depthPose
                val good=pixels.filter { it.isFinite() && it in .15f..8f }
                val levels=good.mapTo(HashSet<Int>()){(it*100).toInt()}.size
                val hash=pixels.contentHashCode()
                if (good.size>pixels.size/16 && levels>=10) {
                    nonzero++
                    if(hash!=last) distinct++
                    if(hash!=last && ms<126) sensorFrame=pixels.copyOf()
                    if(first!=null && after!=null && S.studioActive && start-first.ms in 0..145 &&
                        first.valid() && after.valid() && first.near(after) && ms<126) {
                        val shot=DepthFrame(first,pixels.copyOf())
                        if(hash!=last || candidate==null) {
                            if(distinctShots.size<24 && distinctShots.none { it.pixels.contentEquals(shot.pixels) }) distinctShots+=shot
                            candidate=shot
                        }
                        bursts.push(shot,after,ms)
                    }
                }
                if (samples<2 || samples%8==0) {
                    note("depth frame=$frame total=${pixels.size} valid=${good.size} " +
                        "levels=$levels positive=${pixels.count{it>0 && it.isFinite()}} changed=${hash!=last} readMs=$ms")
                }
                last=hash
                if(samples++>0) times.add(ms)
                pixels.fill(0f)
                kotlinx.coroutines.delay(138)
            }
        }
        times.sort()
        note("depth accepted=$nonzero unique=$distinct reads=$samples medianMs=${times.getOrNull(times.size/2)}")
        verify("depthValid",nonzero>=3 && distinct>=2)
        S.samplingDepth=false
        S.depthPose=null
        val tracked=bursts.snapshot().lastOrNull() ?: candidate
        note("depth stable=${bursts.count} candidate=${tracked!=null} repeated=${bursts.repeated} rejected=${bursts.rejected}")
        // When no pose is available, only test a local sensor-space surface.
        // It cannot participate in world calibration or change the visible room.
        val frame=tracked ?: sensorFrame?.let {
            DepthFrame(DepthPose(0L,Vec3f.ZERO,Vec3f(0f,0f,-1f),Vec3f.UP),it)
        }
        note("depthCoordinates="+if(tracked==null) "localOnly" else "tracked")
        if(frame!=null) {
            val chunks=if (tracked==null) emptyList() else ui {
                S.paintEngine.snapshotChunks().map { it.sourceObservation.get() ?: it.data }
            }
            val reference=DepthReference(chunks,frame.pose)
            val fit=DepthRegistration.register(frame,reference) { note("depth $it") }
            note("depth fit "+fit.summary())
            // A one-frame reconstruction and an offline cross-check are diagnostics.
            // Only the normal capture path may actually change the locked room.
            val start=SystemClock.elapsedRealtime()
            val mesh=DepthSurface.build(frame,if(fit.enough) fit.lens else DepthLens())
            note("depth rawFaces=${mesh.triangles.size/3} ms=${SystemClock.elapsedRealtime()-start}")
            verify("depthGeometry",mesh.triangles.size>960)
            if (mesh.triangles.isNotEmpty()) depthInk(mesh)
            if(tracked==null) {
                note("depthAlignment=blockedNoPose")
                return
            }
            sensorMetrics(frame,distinctShots,reference,fit.lens)
        TemporalProbe.measure(distinctShots,reference,frame,::note)
                // Compare the same sensor image with the same native anchors
                // before and after calibration, never mix different runs.
                val sample=distinctShots.takeLast(5)
                val alignment=RoomAlignment.align(chunks,sample)
                val lens=alignment.lens
                val measured=alignment.views.lastOrNull()
                if(measured!=null && lens!=null) {
                    val prior=sample.last()
                    sensorMetrics(prior,emptyList(),DepthReference(chunks,prior.pose),lens,"before")
                    sensorMetrics(measured.frame,emptyList(),measured.mask,lens,"after")
                }
        val out=DepthDetail.integrate(chunks,distinctShots.takeLast(5)) { note(it) }
            note("depth diagnostic views=${out.views} faces=${out.rawFaces} aligned=${out.aligned} " +
                "added=${out.added} ms=${SystemClock.elapsedRealtime()-start}")
        } else {
            verify("depthGeometry",false)
        }
    }

    private fun sensorMetrics(shot:DepthFrame,samples:List<DepthFrame>,ref:DepthReference,lens:DepthLens,prefix:String="") {
        val same=samples.filter { it.pose.near(shot.pose,.008f,.99994f) }
        val spread=ArrayList<Int>()
        val error=ArrayList<Int>()
        val planar=ArrayList<Int>()
        val edge=ArrayList<Int>()
        val w=DepthFrame.W
        fun row(tag:String,list:ArrayList<Int>) {
            if(list.isEmpty()) return
            list.sort()
            note("sensorCompare region=$prefix$tag n=${list.size} medMm=${list[list.size/2]} p75Mm=${list[list.size*3/4]} " +
                "p95Mm=${list[list.size*95/100]} within20=${list.count { it<=20 }}")
        }
        var observed=0;var protected=0;var holes=0;var potential=0;var near=0
        for(v in 6 until DepthFrame.H-6) for(u in 6 until w-6) {
            val i=v*w+u
            val d=shot.pixels[i]
            if(!DepthFrame.usable(d)) continue
            observed++
            val x=lens.dx(u.toFloat());val y=lens.dy(v.toFloat())
            val z=lens.axial(u.toFloat(),v.toFloat(),d)
            val j=ref.index(x,y)
            val pixels=shot.pixels
            val border=maxOf(kotlin.math.abs(pixels[i-1]-d),kotlin.math.abs(pixels[i+1]-d),
                kotlin.math.abs(pixels[i-w]-d),kotlin.math.abs(pixels[i+w]-d))>.045f+d*.045f
            if (same.size>=3 && !border) {
                var lo=10f;var hi=0f;var valid=0
                for(f in same) {
                    val t=f.pixels[i]
                    if(DepthFrame.usable(t)) {
                        lo=minOf(lo,t);hi=maxOf(hi,t);valid++
                    }
                }
                if(valid>=3) spread+=((hi-lo)*1000f).toInt()
            }
            if(ref.protected(j)) { protected++;continue }
            if (!ref.z(j).isFinite()) { holes++;continue }
            if(ref.admits(x,y,z,true)) potential++
            if(z>ref.z(j)+.15f) near++
            val n=ref.normal(j)
            val projected=ref.rayDepth(j,x,y,n)
            if(!projected.isFinite()) continue
            val diff=(kotlin.math.abs(z-projected)*1000).toInt()
            error+=diff
            if(border) edge+=diff
            else if(ref.label(j) in listOf(SemanticCategory.WALL,SemanticCategory.FLOOR,
                    SemanticCategory.TABLE,SemanticCategory.CEILING)) {
                planar+=(diff*kotlin.math.abs(n.x*x+n.y*y+n.z)).toInt()
            }
        }
        if(prefix.isEmpty()) note("sensorQuality steadyFrames=${same.size} observed=$observed protected=$protected " +
            "holes=$holes potentialFront=$potential nearerMesh=$near")
        row("stationaryRange",spread);row("rawVsRoom",error);row("structureNormal",planar);row("edges",edge)
    }

    // Pure geometry diagnostic. No SDK anchors or visible canvas in this engine.
    private fun depthInk(surface:DepthSurface) {
        val start=SystemClock.elapsedRealtime()
        val engine=VertexPaintEngine()
        val part=engine.upsertChunk(surface.patch("depth_probe"))
        val pose=surface.eye
        val hits=ArrayList<MeshRaycastHit>()
        for (a in -5..5) for (b in -4..4) {
            val dir=(pose.forward+pose.right*(a*.14f)+pose.up*(b*.14f)).normalized()
            engine.raycast(pose.eye,dir)?.let { hits.add(it) }
        }
        note("depthOnly vertices=${part.data.vertexCount} hits=${hits.size}/99 buildTraceMs=${SystemClock.elapsedRealtime()-start}")
        verify("depthRay",hits.isNotEmpty())
        val hit=hits.maxByOrNull { (it.position-pose.eye).normalized().dot(pose.forward) } ?: return
        val ink=SurfacePaintBuffer(2048)
        val probe=SurfaceProbeFn { o,d,t ->
            engine.raycast(o,d,t,0f)?.let { SurfaceProbeHit(it.position,it.normal) }
        }
        val n=ink.addPrecisionStroke(hit.position,hit.normal,.031f,PaintColor(.2f,.86f,.96f),
            PaintOwner.PLAYER,hit.semanticCategory,pose.eye,probe=probe)
        note("depthInk faces=$n")
        verify("depthInk",n>0 && ink.activeTriangleCount>0)
        verify("depthInkUndo",ink.undo() && ink.activeTriangleCount==0)
        verify("depthInkRedo",ink.redo() && ink.activeTriangleCount==n)
    }

    private fun summary(label:String)=ui {
        val parts=S.paintEngine.snapshotChunks()
        val counts=IntArray(SemanticCategory.entries.size)
        for (part in parts) for (s in part.data.vertexSemantics) counts[s.ordinal]++
        val labels=SemanticCategory.entries.filter{ counts[it.ordinal]>0 }.joinToString(",") { "${it.name}=${counts[it.ordinal]}" }
        note("$label chunks=${parts.size} verts=${counts.sum()} triangles=${parts.sumOf{it.data.triangleCount}} $labels")
    }
    private fun playing(mode:MatchKind):Boolean {
        var resumes=0
        val ok=active(if(S.simulatedHardware) 42000 else 70000) {
            val s=S.battleState.value
            if (s.phase==BattlePhase.ACTIVE && s.paused && S.studioActive && S.motion.interrupted.value==null) {
                S.pauseMatch(false)
                resumes++
            }
            S.battleState.value.playing && S.studioActive && S.battleState.value.options.kind==mode
        }
        if(resumes>0) note("explicitResume=$mode count=$resumes")
        return ok
    }
    private fun exercise(){
        ui { S.openToolboxWindow() }
        verify("openMenu",until(4500){ S.toolboxShown.value })
        ui { S.setToolboxPageIndex(1); S.cycleCanvasOpacityMode() }
        Thread.sleep(600)
        ui { S.closeToolboxWindow() }
        verify("closeMenu",until(4500){ !S.toolboxShown.value })
        Thread.sleep(1000)
        val rays=ui {
            val o=S.latestEyeOrigin
            val f=S.latestEyeForward
            (-4..4).flatMap { a -> (-2..2).map { b ->
                val side=f.cross(Vec3f.UP).normalized()
                (f+side*(a*.17f)+side.cross(f)*(b*.25f)).normalized()
            }}.filter { S.paintEngine.raycast(o,it,8f,.24f)!=null }.map { o to it }
        }
        note("viewHits=${rays.size}/45")
        verify("aim",rays.isNotEmpty())
        if(rays.isNotEmpty()) {
            ui {
                S.chooseTool(CanvasTool.BRUSH)
                for ((o,d) in rays.take(3)) S.sprayAlongRay(o,d)
                S.breakFineStrokeChain()
            }
            Thread.sleep(750)
            verify("ink",ui { S.canUndo.value && S.surfaceCanvas.buffer.activeTriangleCount>0 })
            val triangles=ui { S.surfaceCanvas.buffer.activeTriangleCount }
            verify("undo",ui { S.undoLastStroke() && S.surfaceCanvas.buffer.activeTriangleCount<triangles })
            verify("redo",ui { S.redoLastStroke() && S.surfaceCanvas.buffer.activeTriangleCount==triangles })
            val saved=ui { S.saveCurrentSnapshot("probe") } && until { S.snapshots.value.isNotEmpty() && !S.libraryBusy.value }
            verify("save",saved)
            if (saved) {
                ui { S.undoLastStroke(); S.loadWork(S.snapshots.value.first()) }
                verify("reload",until { S.surfaceCanvas.buffer.activeTriangleCount==triangles && S.statusBanner.value.startsWith("已载入") })
            }
            Thread.sleep(500)
            if (rays.size>1) verify("dualReady",active {
                if(S.isUiPointerActive()) return@active false
                val (o,a)=rays.first()
                val b=rays.last().second
                fun barrel(d:Vec3f):HandBarrel {
                    val up=(Vec3f.UP-d*d.y).normalized()
                    return HandBarrel(o-up*.012f,d,up,true)
                }
                val l=barrel(a)
                val r=barrel(b)
                val before=S.surfaceCanvas.buffer.activeTriangleCount
                S.trackHandGuns(l,r,false)
                verify("rightAxis",S.latestAimDirection.dot(b)>.999f)
                S.endHandGuns()
                val first=S.surfaceCanvas.buffer.activeTriangleCount
                S.trackHandGuns(l,r,true)
                verify("leftAxis",S.latestAimDirection.dot(a)>.999f)
                S.endHandGuns()
                val ink=S.surfaceCanvas.buffer.exportActiveSnapshot()
                var hitsA=0; var hitsB=0; var elsewhere=0
                for (i in before until ink.triangleArgb.size) {
                    val p=ink.triangleCoords
                    val d=(Vec3f(p[9*i],p[9*i+1],p[9*i+2])-o).normalized()
                    when { d.dot(a)>.977f -> hitsA++; d.dot(b)>.977f -> hitsB++; else -> elsewhere++ }
                }
                note("syntheticPair first=${first-before} second=${ink.triangleArgb.size-first} left=$hitsA right=$hitsB stray=$elsewhere")
                verify("twoLandings", hitsA>0 && hitsB>0 && elsewhere==0 && first>before && first<ink.triangleArgb.size)
                S.notifyUiInteraction()
                S.trackHandGuns(l,r,true)
                S.endHandGuns()
                verify("uiBlocksInk",S.surfaceCanvas.buffer.activeTriangleCount==ink.triangleArgb.size)
                true
            })
        }
        if(profile=="full") {
            if (rays.isNotEmpty()) moreTools(rays)
            for (style in listOf(WorldVisualStyle.TIDAL_BAY,WorldVisualStyle.MIST_BAMBOO,WorldVisualStyle.STAR_ATLAS,WorldVisualStyle.PURE_WHITE_INK)) {
                val at=SystemClock.elapsedRealtime()
                ui { S.selectWorldVisualStyle(style) }
                val applied=until(12500) { S.worldVisualStyle.value==style }
                note("style name=$style readyMs=${SystemClock.elapsedRealtime()-at}")
                verify(style.name,applied)
                Thread.sleep(1600)
            }
        }
        val before=ui { S.surfaceCanvas.buffer.activeTriangleCount }
        for (mode in MatchKind.entries) {
            ui { S.setAppMode(AppMode.BATTLE); S.chooseRules(mode,30)
                verify("configured_$mode", S.battleState.value.options.kind==mode && S.battleState.value.totalDurationSeconds==30f)
                S.startTerritoryBattle() }
            val started=playing(mode)
            verify("start_$mode",started)
            if(!started) {
                note("roundBlocked=$mode paused="+S.battleState.value.paused+" foreground="+S.studioActive)
                ui { S.closeResultWindow(); S.stopTerritoryBattle() }
                Thread.sleep(700)
                continue
            }
            ui { S.pauseMatch(true) }
            verify("pause_$mode",ui { S.battleState.value.paused })
            // A headset removed during play must pause. Resume explicitly after the
            // platform has restored focus, never by suppressing a real lifecycle event.
            verify("play_$mode",playing(mode))
            // Count only actual input on a foreground frame. Do not tick the
            // game manually on a device that has suspended the compositor.
            val course=S.javaClass.getDeclaredField("course").apply { isAccessible=true }.get(S) as TargetCourse
            var resumedFrames=0
            var attempts=0
            val goal=if(mode==MatchKind.PRECISION) "precisionScore" else "territoryInk"
            val scored=active(if(S.simulatedHardware) 10000 else 46000) {
                if(S.battleState.value.paused && S.motion.interrupted.value==null) S.pauseMatch(false)
                if(!S.battleState.value.playing || S.motion.blocked) return@active false
                resumedFrames++
                if(mode==MatchKind.PRECISION) {
                    val center=course.target?.center ?: return@active false
                    val o=S.latestEyeOrigin
                    attempts++
                    S.sprayAlongRay(o,(center-o).normalized())
                    S.breakFineStrokeChain()
                    S.battleState.value.score.hits>0 && S.battleState.value.score.points>0
                } else {
                    if(rays.isEmpty()) return@active false
                    // A bonus disc or a spirit can consume the first press. Try
                    // a different verified surface for each subsequent press.
                    val (o,d)=rays[attempts++ % rays.size]
                    S.sprayAlongRay(o,d)
                    S.breakFineStrokeChain()
                    S.areaStats.value.playerAreaSqm>0f
                }
            }
            note("scoreCheck mode=$mode foregroundChecks=$resumedFrames presses=$attempts ink="+
                S.surfaceCanvas.buffer.activeTriangleCount+" hits="+S.battleState.value.score.hits)
            verify(goal,scored)
            Thread.sleep(1600)
            if (ui { S.battleState.value.paused }) {
                note("systemPause=$mode")
                verify("resume_$mode",playing(mode))
            }
            ui { S.finishBattleEarly() }
            verify("finish_$mode",until { S.battleState.value.phase==BattlePhase.FINISHED })
            ui { S.closeResultWindow(); S.stopTerritoryBattle() }
            Thread.sleep(650)
            verify("restore_$mode",ui { S.appMode.value==AppMode.CREATIVE && S.surfaceCanvas.buffer.activeTriangleCount==before })
        }
        if(profile=="full") {
            val old=ui { S.paintEngine.snapshotChunks().associate { it.id to it.geometryFingerprint } }
            ui { S.resumeIncrementalScan() }
            verify("rescanStarted",until { S.isScanning.value })
            Thread.sleep(4000)
            ui { S.lockCurrentSpace() }
            verify("rescanLocked",until(20000){ S.isSpaceLocked.value })
            verify("rescanKept",ui { S.surfaceCanvas.buffer.activeTriangleCount==before &&
                old.all { (key,fingerprint) -> S.paintEngine.getChunk(key)?.geometryFingerprint==fingerprint } })
            contours()
        }
    }

    private fun standby() {
        val ray=visibleRay()
        val before=ui {
            val eye=ray?.first ?: S.latestEyeOrigin
            val aim=ray?.second ?: S.latestEyeForward
            S.chooseTool(CanvasTool.BRUSH)
            S.sprayAlongRay(eye,aim)
            S.breakFineStrokeChain()
            S.checkpoint()
            S.surfaceCanvas.buffer.activeTriangleCount
        }
        val from=SystemClock.elapsedRealtime()
        note("standbyBegin triangles=$before")
        verify("inkBeforeSleep",before>0)
        verify("background",until(48000) { !S.studioActive })
        // Require one uninterrupted standby interval. The host stops sending wake events.
        var start=SystemClock.elapsedRealtime()
        while (SystemClock.elapsedRealtime()-from<393000) {
            Thread.sleep(50)
            if(S.studioActive) {
                if(SystemClock.elapsedRealtime()-start>=300000) break
                start=SystemClock.elapsedRealtime()
            }
        }
        val slept=SystemClock.elapsedRealtime()-start
        note("standbyMs=$slept")
        // An unworn headset can pause again in under 40 ms. Verify the
        // original canvas in the next real foreground interval, not on pause.
        verify("resumed",slept>=300000 && active(36000) {
            val remaining=S.surfaceCanvas.buffer.activeTriangleCount
            val locked=S.isSpaceLocked.value
            note("resumeCheck locked=$locked ink=$remaining expected=$before")
            locked && remaining==before
        })
        verify("postSleepUndo",ui { S.undoLastStroke() && S.surfaceCanvas.buffer.activeTriangleCount<before })
        verify("postSleepRedo",ui { S.redoLastStroke() && S.surfaceCanvas.buffer.activeTriangleCount==before })
    }

    private fun rounds() {
        val fallback=visibleRay()
        for(mode in MatchKind.entries) {
            val duration=30
            ui { S.setAppMode(AppMode.BATTLE); S.chooseRules(mode,duration); S.startTerritoryBattle() }
            verify("playing_$mode",playing(mode))
            val untilTime=SystemClock.elapsedRealtime()+68000
            var count=0
            var resumed=0
            var last=duration.toFloat()
            var monotone=true
            val course=ui { S.javaClass.getDeclaredField("course").apply { isAccessible=true }.get(S) as TargetCourse }
            while(SystemClock.elapsedRealtime()<untilTime) {
                val finished=ui {
                    val state=S.battleState.value
                    if(state.phase==BattlePhase.FINISHED) return@ui true
                    if(state.remainingSeconds>last+.05f) monotone=false
                    last=state.remainingSeconds
                    if(state.paused && S.studioActive && S.motion.interrupted.value==null) {
                        S.pauseMatch(false)
                        resumed++
                    } else if(state.playing && S.studioActive) {
                        val o=S.latestEyeOrigin
                        val target=course.target?.center
                        val d=if (target!=null) (target-o).normalized() else {
                            val a=count*.19f
                            val sweep=(S.latestEyeForward+Vec3f(kotlin.math.cos(a)*.38f,kotlin.math.sin(a)*.21f,0f)).normalized()
                            if (S.paintEngine.raycast(o,sweep)!=null) sweep else fallback?.second ?: sweep
                        }
                        S.sprayAlongRay(o,d)
                        S.breakFineStrokeChain()
                        count++
                    }
                    false
                }
                if (finished) break
                Thread.sleep(180)
            }
            ui {
                val state=S.battleState.value
                note("round mode=${state.options.kind} inputs=$count resumes=$resumed hits=${state.score.hits} remaining=${state.remainingSeconds} phase=${state.phase}")
                verify("clock_$mode",monotone && state.phase==BattlePhase.FINISHED && state.remainingSeconds==0f)
                verify("score_$mode",state.options.kind==mode && count>=30 && if(state.precision) state.score.hits>=5 else S.areaStats.value.playerAreaSqm>0)
            }
            Thread.sleep(1900)
            ui { S.closeResultWindow(); S.stopTerritoryBattle() }
            Thread.sleep(800)
            verify("restored_$mode",ui { S.appMode.value==AppMode.CREATIVE && S.surfaceCanvas.buffer.activeTriangleCount==0 })
        }
    }

    private fun contours() {
        val original=ui { S.surfaceCanvas.buffer.activeTriangleCount }
        verify("contourStart",active {
            S.motion.setContours(true)
            S.motion.contours.enabled.value
        })
        // An uncertain foreground must pause with the room hidden, never auto-confirm
        // a safety prompt. A fallback is explicitly reported, not a successful cutout.
        until(8300) { S.motion.interrupted.value!=null || !S.motion.contours.enabled.value }
        ui {
            val reason=S.motion.interrupted.value
            if (reason!=null) {
                note("contourUnavailable reason=$reason")
                S.sprayAlongRay()
                verify("safetyPause",S.motion.blocked && !S.motion.contours.enabled.value &&
                    original==S.surfaceCanvas.buffer.activeTriangleCount)
            } else if(S.motion.contours.enabled.value) {
                S.motion.setContours(false)
                verify("contourStop",!S.motion.contours.enabled.value && S.motion.interrupted.value==null)
            } else note("contourSuspended foreground=${S.studioActive}")
        }
    }

    private fun moreTools(rays:List<Pair<Vec3f,Vec3f>>) {
        active { S.setSpatialPalette3DVisible(true); true }
        verify("palette",until { S.isPalette3DVisible.value })
        ui { S.setSpatialPalette3DVisible(false) }
        Thread.sleep(500)
        ui {
            val (o,d)=rays[rays.size/2]
            val hit=checkNotNull(S.paintEngine.raycast(o,d,8f,.24f))
            val parts=S.paintEngine.snapshotChunks()
            fun owners()=parts.sumOf { m -> (0 until m.vertexCount).count { m.getOwner(it)==PaintOwner.PLAYER } }
            val orig=owners()
            for (whole in listOf(false,true)) {
                val preview=S.paintEngine.previewFill(hit,PaintColor.WHITE,whole,o)
                verify("preview_$whole",preview?.faces?.isNotEmpty()==true)
                S.setSemanticFillEnabled(true)
                S.changeFillScope(whole)
                S.sprayAlongRay(o,d)
                S.breakFineStrokeChain()
                val changed=owners()-orig
                note("filled=$changed total=${parts.sumOf { it.vertexCount }} whole=$whole category=${hit.semanticCategory}")
                verify("fill_$whole",changed>0 && changed<parts.sumOf { it.vertexCount })
                if(changed>0) verify("fillUndo_$whole",S.undoLastStroke() && owners()==orig)
                S.setSemanticFillEnabled(false)
            }
            S.changeFillScope(false)
        }
        val desk=S.boards
        ui {
            desk.beginPane()
            val center=S.latestEyeOrigin+Vec3f(0f,0f,-.69f)
            fun mark(k:Float) {
                val point=center+Vec3f(.25f*k,.19f*k,0f)
                val h=MeshRaycastHit("probe",point,Vec3f(0f,0f,1f),.76f,SemanticCategory.WINDOW)
                desk.capture(S.latestEyeOrigin,(point-S.latestEyeOrigin).normalized(),h)
                S.breakFineStrokeChain()
            }
            mark(1f)
            verify("firstCorner",desk.paneStep.value==1 && desk.items.value.isEmpty())
            mark(-1f)
            verify("panePreview",desk.paneStep.value==2 && desk.guide()!=null && desk.items.value.isEmpty())
            desk.confirmPane()
            verify("paneCommit",desk.items.value.singleOrNull()?.pane==true)
        }
        Thread.sleep(650)
        ui {
            if(desk.items.value.isNotEmpty()) {
                verify("paneUndo", S.undoLastStroke() && desk.items.value.isEmpty())
                verify("paneRedo", S.redoLastStroke() && desk.items.value.singleOrNull()?.pane==true)
                desk.remove()
            }
            desk.cancel()
            verify("board",desk.add())
            val old=desk.items.value.firstOrNull()
            if (old!=null) {
                desk.adjust(right=.1f)
                verify("boardMoved",desk.find(old.id)?.center!=old.center)
                verify("boardUndo",S.undoLastStroke() && desk.find(old.id)==old)
                desk.remove()
            }
            verify("boardRemoved",desk.items.value.isEmpty())
        }
    }
}
