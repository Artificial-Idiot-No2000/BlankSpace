package com.blankcanvas.spatial.probe

import android.os.Debug
import android.os.SystemClock
import com.blankcanvas.spatial.core.BlankCanvasCoordinator as S
import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.*
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.TransformComponent
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.sin

/** Synthetic rays in the authored room, never the wearer's gaze or physical room.
 * Test-only reflection deliberately fails closed if the debug renderer changes. */
internal class AtelierProbe(private val probe: StudioProbe) {
    private val eye = Vec3f(0f,1.55f,0f)
    private val canvas = Vec3f(1.084f,1.392f,-1.735f)
    private val desk = Vec3f(-1.49f,.788f,-1.88f)
    private val seat = Vec3f(1.611f,.54f,-.831f)
    private val back = Vec3f(1.75f,.80f,-.937f)
    private val brass = PaletteColor("probe_brass","黄铜",0xffdb9856.toInt())
    private val oak = PaletteColor("probe_oak","橡木",0xff965132.toInt())
    private val coral = PaletteColor("probe_coral","珊瑚",0xffed5082.toInt())
    private val live = listOf(InkFinish.GALAXY,InkFinish.BLOOM,InkFinish.AURORA,InkFinish.NEON,InkFinish.FIREFLY)
    private val ink get() = S.surfaceCanvas.buffer

    private fun Any.field(key: String): Any? = javaClass.getDeclaredField(key).apply { isAccessible=true }.get(this)
    private fun expect(name: String, ok: Boolean) {
        probe.verify(name,ok)
        check(ok) { name }
    }
    private fun gesture(name: String, block: () -> Unit) {
        probe.note("step=$name")
        val ok = probe.active {
            if (S.motion.blocked || S.isUiPointerActive()) false
            else {
                check(!S.tracksRealRoom && S.meshSourceMode.value==MeshSourceMode.ATELIER && S.isSpaceLocked.value)
                block()
                true
            }
        }
        if (!ok) expect("foreground_$name",false)
    }

    private fun memory(label: String) {
        val vm = Runtime.getRuntime()
        val mib = 1048576
        probe.note("memory=$label pssMiB=${Debug.getPss()/1024} nativeMiB=${Debug.getNativeHeapAllocatedSize()/mib} " +
            "javaMiB=${(vm.totalMemory()-vm.freeMemory())/mib} javaLimitMiB=${vm.maxMemory()/mib}")
    }

    fun run(stage: String, soak: Int) {
        val start = SystemClock.elapsedRealtime()
        probe.note("atelierStage=$stage soakSeconds=$soak")
        memory("launch")
        var last = -1L
        val ready = probe.until(100_000) {
            check(!S.tracksRealRoom && !S.samplingDepth && S.meshSourceMode.value==MeshSourceMode.ATELIER)
            val elapsed = SystemClock.elapsedRealtime()-start
            if (last<0 || elapsed-last>=5000) {
                last=elapsed
                probe.note("assemblingMs=$elapsed chunks=${S.areaStats.value.chunkCount} progress=${S.assembly.value} active=${S.studioActive}")
            }
            S.isSpaceLocked.value && S.assembly.value==0 && S.studioActive
        }
        expect("atelierLocked",ready)
        probe.note("atelierLoadMs=${SystemClock.elapsedRealtime()-start} simulated=${S.simulatedHardware}")
        probe.ui { S.enterStudio(false) }
        inspectAssembly()
        memory("assembled")
        inspectTargets()
        defaultPaint()
        if (stage!="scene") {
            paintObjects()
            if (stage=="full") for ((i,f) in live.withIndex()) drawEffect(f,i)
            appearance()
            diorama()
            if (stage=="full") {
                saveRestore()
                handTools()
            }
        }
        watchFrames(maxOf(soak,5))
        memory("end")
        expect("atelierStable",probe.ui {
            S.isSpaceLocked.value && S.assembly.value==0 && !S.diorama.value && horizonVisible() &&
                S.meshSourceMode.value==MeshSourceMode.ATELIER && !S.tracksRealRoom
        })
    }

    // show(false) detaches the whole group. A missing mesh must never satisfy
    // the diorama check just because the visible hierarchy is incomplete.
    private fun horizonVisible(visible: Boolean = true, report: Boolean = false): Boolean {
        val batch = S.renderer.field("bakedBatch") ?: return false
        val parent = AtelierScenery.field("parent") as? Entity ?: return false
        val group = AtelierScenery.field("group") as? Entity ?: return false
        val node = AtelierScenery.field("node") as? Entity ?: return false
        if (batch.field("containerEntity") !== parent || !S.renderer.rootEntity.isChild(parent) ||
            AtelierScenery.field("attached") != visible || parent.isChild(group) != visible ||
            !group.isChild(node) || AtelierScenery.field("mesh")==null ||
            AtelierScenery.field("material")==null) return false
        val moving = AtelierScenery.field("movingNode") as? Entity
        val stream = AtelierScenery.field("movingMesh")
        val flow = AtelierScenery.field("breeze")
        val mode = when {
            // Unsupported streaming keeps all triangles in the static background.
            moving==null && stream==null && flow==null -> "static"
            moving==null || stream==null || moving===node || !group.isChild(moving) -> return false
            // An update refused by the driver leaves the previous pose in place.
            flow==null -> "held"
            else -> "dynamic"
        }
        if (report) probe.note("horizonMode=$mode visible=$visible")
        return true
    }

    private fun inspectAssembly() {
        val chunks = probe.ui { S.paintEngine.snapshotChunks().toList() }
        val vertices = chunks.sumOf { it.vertexCount }
        val faces = chunks.sumOf { it.triangleCount }
        probe.note("atelierRoom chunks=${chunks.size} vertices=$vertices triangles=$faces")
        // SEA2 reference totals include neither the ocean nor the ink overlay.
        expect("atelierComplete",chunks.size==62 && vertices==91_037 && faces==112_721 &&
            chunks.all { it.id.startsWith("atelier_") && it.data.atelier!=null })
        val horizon = checkNotNull(chunks.first().data.atelier).horizon
        probe.note("atelierHorizon vertices=${horizon.vertices.size/4} triangles=${horizon.indices.size/3}")
        expect("horizonComplete",horizon.vertices.size==24_920*4 && horizon.indices.size==27_373*3 &&
            chunks.all { it.data.atelier?.horizon===horizon })
        val (baked,streams) = probe.ui {
            val batch = checkNotNull(S.renderer.field("bakedBatch"))
            val root = batch.field("containerEntity") as Entity
            expect("roomAttached",S.renderer.rootEntity.isChild(root) &&
                root.isChild(batch.field("collisionEntity") as Entity))
            expect("horizonAttached",horizonVisible(report=true))
            val textures = S.renderer.field("atelierMaterials") as AtelierMaterials
            expect("studioTextures", textures.size == 5)
            val zones = batch.field("zoneFills") as List<*>
            val parts = (batch.field("chunks") as List<*>).map { it as PaintableChunk }
            parts to zones.map {
                val zone = checkNotNull(it)
                check(root.isChild(zone.field("entity") as Entity) && zone.field("mesh")!=null)
                (zone.field("chunkIndices") as IntArray) to (zone.field("localVertexIndices") as IntArray)
            }
        }
        // Only read immutable binding arrays off Main. Verify every original
        // vertex has a live destination in at least one uploaded colour stream.
        expect("bakedObjects",baked.size==chunks.size && baked.toSet()==chunks.toSet())
        val linked = baked.map { BooleanArray(it.vertexCount) }
        for ((owner,local) in streams) {
            check(owner.size==local.size)
            for (k in owner.indices) linked[owner[k]][local[k]]=true
        }
        probe.note("bakedZones=${streams.size} uploadedVertices=${streams.sumOf { it.first.size }}")
        expect("bakedCoverage",linked.all { verticesInZone -> verticesInZone.all { it } })
    }

    private fun hit(point: Vec3f) = S.paintEngine.raycast(eye,(point-eye).normalized())
    private fun inspectTargets() = probe.ui {
        val targets = listOf(canvas to "canvas", Vec3f(.034f,1.75f,3.34f) to "wall_canvas",
            desk to "desk",seat to "chair",back to "chair")
        for ((i,target) in targets.withIndex()) {
            val (point,name) = target
            expect("target_${name}_$i",hit(point)?.chunkId=="atelier_$name")
        }
        expect("chairParts",hit(seat)?.partName=="画椅坐垫" && hit(back)?.partName=="画椅靠背")
        expect("skyNotPaintable",hit(Vec3f(0f,1.55f,-3f))==null)
    }

    private fun shoot(point: Vec3f) {
        S.sprayAlongRay(eye,(point-eye).normalized())
        S.breakFineStrokeChain()
    }
    private fun same(a: SurfacePaintSnapshot, b: SurfacePaintSnapshot) =
        a.visibleLayers==b.visibleLayers && a.attributes.contentEquals(b.attributes) &&
            a.triangleCoords.contentEquals(b.triangleCoords) && a.triangleArgb.contentEquals(b.triangleArgb)

    private fun settled() = probe.until(12_000) {
        if (!S.studioActive || ink.isDirty || S.paintEngine.snapshotChunks().any { it.isDirty }) return@until false
        val pages = S.surfaceCanvas.field("pages") as Array<*>
        pages.indices.all { i ->
            if (!ink.pageVisible(i)) true else {
                val page = pages[i] ?: return@until false
                page.field("attached")==true && S.surfaceCanvas.rootEntity.isChild(page.field("entity") as Entity)
            }
        }
    }

    private fun defaultPaint() {
        gesture("defaultBrush") {
            expect("defaultWritable",ink.activeTriangleCount==0 && S.tools.value.writable &&
                S.tools.value.tool==CanvasTool.BRUSH && !S.semanticFillEnabled.value && !S.selectedColor.value.isEraser)
            val contact = checkNotNull(hit(canvas))
            shoot(canvas)
            val snapshot = ink.exportActiveSnapshot()
            val near = snapshot.triangleArgb.indices.any { i ->
                val j=i*9
                val p = Vec3f(snapshot.triangleCoords[j],snapshot.triangleCoords[j+1],snapshot.triangleCoords[j+2])
                p.distanceSquaredTo(contact.position)<.025f*.025f
            }
            expect("defaultSurfaceInk",near && snapshot.attributes.all { it and 4==0 } && S.canUndo.value)
        }
        expect("defaultInkUploaded",settled())
    }

    private fun objectFill(point: Vec3f, whole: Boolean, finish: SurfaceFinish, color: PaletteColor) {
        gesture("fill_${finish.name}") {
            val target = checkNotNull(hit(point))
            S.selectColor(color)
            S.chooseSurfaceFinish(finish)
            S.changeFillScope(whole)
            val preview = S.paintEngine.previewFill(target,color.paintColor,whole,eye)
            expect("preview_${finish.name}",preview!=null && preview.faces.isNotEmpty())
            shoot(point)
        }
        expect("upload_${finish.name}",settled())
    }

    private fun material(id: String, finish: SurfaceFinish, color: PaletteColor): Boolean {
        val chunk = checkNotNull(S.paintEngine.getChunk("atelier_$id"))
        val first = chunk.getVertexColorArgb(0)
        var varies = false
        for (i in 0 until chunk.vertexCount) {
            val actual = chunk.getVertexColorArgb(i)
            if (chunk.getOwner(i)!=PaintOwner.PLAYER ||
                actual!=finish.pigment(chunk.data,i,color.paintColor).toArgbInt()) return false
            if (actual!=first) varies=true
        }
        return varies
    }

    private fun onlySeat(): Boolean {
        val chair = checkNotNull(S.paintEngine.getChunk("atelier_chair"))
        val parts = checkNotNull(chair.data.atelier)
        val mask = BooleanArray(chair.vertexCount)
        chair.data.indices.forEachIndexed { i,v -> if (parts.partName(i/3)=="画椅坐垫") mask[v]=true }
        return mask.any { it } && mask.any { !it } && mask.indices.all { i ->
            if (mask[i]) chair.getOwner(i)==PaintOwner.PLAYER && chair.getVertexColorArgb(i)==coral.argb
            else chair.getOwner(i)==PaintOwner.UNPAINTED
        }
    }

    private fun materialsIntact() = material("chair",SurfaceFinish.BRASS,brass) && material("desk",SurfaceFinish.OAK,oak)

    private fun paintObjects() {
        objectFill(seat,false,SurfaceFinish.FLAT,coral)
        expect("seatOnly",probe.ui { onlySeat() })
        objectFill(back,true,SurfaceFinish.BRASS,brass)
        expect("wholeChair",probe.ui { material("chair",SurfaceFinish.BRASS,brass) })
        gesture("wholeHistory") {
            expect("wholeUndo",S.undoLastStroke() && onlySeat())
            expect("wholeRedo",S.redoLastStroke() && material("chair",SurfaceFinish.BRASS,brass))
        }
        objectFill(desk,true,SurfaceFinish.OAK,oak)
        probe.ui {
            expect("oakAndBrass",materialsIntact())
            expect("otherObjectsClean",S.paintEngine.snapshotChunks().all { part ->
                part.id=="atelier_chair" || part.id=="atelier_desk" ||
                    (0 until part.vertexCount).none { part.getOwner(it)==PaintOwner.PLAYER }
            })
            S.setSemanticFillEnabled(false)
            S.changeFillScope(false)
        }
    }

    /** Read the actual renderer's CPU stream after the SDK entity has been attached.
     * Never call frame() or syncIfDirty() from the probe to manufacture progress. */
    private fun lightSample(finish: InkFinish): Int? {
        val lights = S.surfaceCanvas.field("lights") ?: return null
        val node = lights.field("node") as? Entity ?: return null
        if (lights.field("visible")!=true || !S.surfaceCanvas.rootEntity.isChild(node)) return null
        val frame = lights.field("frames") as InkAnimation
        if (frame.triangles !in 8..InkAnimation.CAPACITY || frame.field("revision") != ink.inkAnchors.revision) return null
        val last = (frame.field("lights") as List<*>).lastOrNull() as? InkLight ?: return null
        if (last.finish!=finish) return null
        // All five effects have at least eight faces per light. Sample just the
        // newest tail so motion from a previous stroke cannot pass this case.
        var hash=1
        for (i in (frame.triangles-8)*9 until frame.triangles*9)
            hash=31*hash+frame.positions[i].toRawBits()
        for (i in (frame.triangles-8)*12 until frame.triangles*12)
            hash=31*hash+frame.colors[i]
        return hash
    }
    private fun moving(finish: InkFinish): Boolean {
        var first: Int? = null
        return probe.until(8000) {
            val sample = lightSample(finish) ?: return@until false
            if (first==null) first=sample
            first!=sample
        }
    }

    private fun drawEffect(f: InkFinish, row: Int) {
        val before = probe.ui { ink.exportActiveSnapshot() }
        gesture("ink_${f.name}") {
            S.selectBrushType(BrushType.PRECISION)
            S.setBrushRadiusMeters(.016f)
            S.changeTools(S.tools.value.copy(tool=CanvasTool.BRUSH,finish=f,space=PaintSpace.AIR,gradient=null))
            for (i in 0..8) {
                val dir = Vec3f((i-4)*.052f,.12f*(2-row)+.041f*sin(i*.80f),-1f)
                S.sprayAlongRay(eye,dir.normalized())
            }
            S.breakFineStrokeChain()
        }
        val after = probe.ui { ink.exportActiveSnapshot() }
        val added = after.attributes.drop(before.triangleCount)
        val anchors = added.count { it and InkStyle.ANCHOR!=0 }
        probe.note("effect=${f.name} newTriangles=${added.size} anchors=$anchors")
        expect("path_${f.name}",anchors>=2 && added.all { InkStyle.finish(it)==f && it and 4!=0 } && settled())
        expect("motion_${f.name}",moving(f))
        gesture("undo_${f.name}") {
            expect("undo_${f.name}",S.undoLastStroke() && same(before,ink.exportActiveSnapshot()))
        }
        expect("undoUpload_${f.name}",settled())
        gesture("redo_${f.name}") {
            expect("redo_${f.name}",S.redoLastStroke() && same(after,ink.exportActiveSnapshot()))
        }
        expect("redoUpload_${f.name}",settled() && moving(f))
    }

    private fun appearance() {
        val before = probe.ui { ink.exportActiveSnapshot() }
        val part = probe.ui { checkNotNull(S.paintEngine.getChunk("atelier_carpet")) }
        fun color() = ByteBuffer.allocate(4).also { part.writeSingleVertexColor(0,it) }.getInt(0)
        val original = probe.ui { color() }
        for (white in listOf(true,false)) {
            gesture("white_$white") { S.changeAtelierFinish(white) }
            expect("finishUpload_$white",settled())
            probe.ui {
                val c = color()
                val gray = c ushr 24 == (c ushr 16 and 255) && c ushr 24 == (c ushr 8 and 255)
                expect("appearance_$white",S.atelierWhite.value==white && AtelierRoom.white==white &&
                    (if (white) c!=original && gray else c==original) &&
                    same(before,ink.exportActiveSnapshot()) && materialsIntact())
            }
        }
    }

    private fun diorama() {
        val before = probe.ui { ink.exportActiveSnapshot() }
        fun scale(entity: Entity) = entity.components[TransformComponent::class.java]?.scaleVector?.x ?: 1f
        fun roomCollider(): Boolean {
            val batch = checkNotNull(S.renderer.field("bakedBatch"))
            val root = batch.field("containerEntity") as Entity
            return root.isChild(batch.field("collisionEntity") as Entity)
        }
        gesture("diorama") { S.enterDiorama() }
        try {
            expect("dioramaEntered",probe.until {
                val size=scale(S.renderer.rootEntity)
                S.diorama.value && !roomCollider() && horizonVisible(visible=false) && size > .001f && size < .8f &&
                    abs(size-scale(S.surfaceCanvas.rootEntity))<.0001f
            })
            probe.ui {
                val id=S.timelineState.value.currentCommitId
                shoot(canvas)
                expect("dioramaReadOnly",!S.undoLastStroke() && id==S.timelineState.value.currentCommitId &&
                    same(before,ink.exportActiveSnapshot()))
            }
        } finally {
            probe.ui { S.exitDiorama() }
        }
        expect("dioramaExit",probe.until {
            !S.diorama.value && roomCollider() && horizonVisible() && abs(scale(S.renderer.rootEntity)-1f)<.0001f &&
                abs(scale(S.surfaceCanvas.rootEntity)-1f)<.0001f
        })
        expect("dioramaPreserved",probe.ui { same(before,ink.exportActiveSnapshot()) && materialsIntact() })
    }

    private fun saveRestore() {
        val snapshot = probe.ui { ink.exportActiveSnapshot() }
        val title="atelier-isolated"
        expect("saveRequested",probe.ui { S.saveCurrentSnapshot(title) })
        expect("saved",probe.until(30_000) { !S.libraryBusy.value && S.snapshots.value.any { it.title==title && !it.draft } })
        val card = S.snapshots.value.first { it.title==title && !it.draft }
        val saved = checkNotNull(S.library.storage).load(card.id)
        expect("binaryMatches",same(snapshot,saved.surfacePaint) && BrushPreset.parse(saved.setup.brush)?.finish==live.last())
        gesture("mutateBeforeReload") {
            expect("differentBeforeLoad",S.undoLastStroke() && !same(snapshot,ink.exportActiveSnapshot()))
            S.changeTools(S.tools.value.copy(finish=InkFinish.INK))
            S.loadWork(card)
        }
        expect("reloaded",probe.until(35_000) {
            !S.libraryBusy.value && S.tools.value.finish==live.last() &&
                ink.activeTriangleCount==snapshot.triangleCount
        })
        expect("restoredGeometry",settled() && probe.ui { same(snapshot,ink.exportActiveSnapshot()) && materialsIntact() })
        expect("restoredLights",moving(live.last()))
    }

    /** Inject tracked poses only. A physical pinch or a live finger is
     * still required to verify recognition by the OS and skeleton tracker. */
    private fun handTools() {
        fun fire(point: Vec3f) {
            val d = (point-eye).normalized()
            val up = (Vec3f.UP-d*d.y).normalized()
            val pose = com.blankcanvas.spatial.core.gun.HandBarrel(eye-up*.012f, d, up, true)
            S.trackHandGuns(null,pose,false)
            S.endHandGuns()
        }
        gesture("paletteOpen") {
            S.changeTools(S.tools.value.copy(finish=InkFinish.INK))
            S.setSemanticFillEnabled(false)
            S.setSpatialPalette3DVisible(true)
        }
        val tray = S.spatialPalette3D
        expect("paletteReady",probe.until(12_000) { S.isPalette3DVisible.value && tray.ready })
        gesture("paletteTap") {
            tray.recenter(eye,Vec3f(0f,0f,-1f))
            val keys=tray.field("keys") as List<*>
            val colours=tray.available.value
            expect("keyCollisions", keys.size == 18 && keys.withIndex().all { (i,node) ->
                val e = node as Entity
                tray.keyFor(e) == i &&
                    e.components[com.pico.spatial.core.ecs.InteractableComponent::class.java] != null &&
                    e.components[com.pico.spatial.core.ecs.CollisionComponent::class.java] != null
            })
            val i = colours.indices.first { colours[it].argb != S.selectedColor.value.argb }
            val before = ink.activeTriangleCount
            S.selectPaletteKey(i)
            expect("targetKeyOnly",S.selectedColor.value.argb == colours[i].argb && before == ink.activeTriangleCount)
        }
        gesture("paletteGun") {
            val colours=tray.available.value
            val i = colours.indices.last { colours[it].argb != S.selectedColor.value.argb }
            val point=tray.javaClass.getDeclaredMethod("world",Int::class.javaPrimitiveType).apply {
                isAccessible=true
            }.invoke(tray,i) as Vec3f
            val before=ink.activeTriangleCount
            fire(point)
            expect("gunSelectsOnly",S.selectedColor.value.argb == colours[i].argb && before == ink.activeTriangleCount)
            fire(canvas)
            expect("noInkOnKeyGrace",before == ink.activeTriangleCount)
        }
        gesture("paletteOutside") {
            val before = ink.activeTriangleCount
            fire(canvas+Vec3f(.06f,.025f,0f))
            expect("drawWithTray",ink.activeTriangleCount>before && S.isPalette3DVisible.value)
            S.setSpatialPalette3DVisible(false)
        }
        gesture("openTools") { S.openToolboxWindow() }
        expect("toolsMounted",probe.until { S.isToolboxMounted })
        try {
            gesture("withFloatingWindow") {
                val before = ink.activeTriangleCount
                fire(canvas+Vec3f(.04f,.095f,0f))
                expect("drawWithWindow",ink.activeTriangleCount>before && S.isToolboxMounted)
                val next = ink.activeTriangleCount
                S.setUiSurfaceHovered("toolbox_window",true)
                try {
                    fire(canvas)
                    expect("noInkOnWindow", ink.activeTriangleCount == next)
                } finally { S.setUiSurfaceHovered("toolbox_window",false) }
            }
        } finally { probe.ui { S.closeToolboxWindow() } }
        expect("toolsClosed",probe.until { !S.isToolboxMounted })
    }

    /** Observe the app's own frame timestamp. This is a liveness check, not an FPS estimate. */
    private fun watchFrames(seconds: Int) {
        val field = S.javaClass.getDeclaredField("lastFrameStart").apply { isAccessible=true }
        val start = SystemClock.elapsedRealtime()
        var observed = 0
        var previous = 0L
        var last = start
        var heartbeat = start
        var gap = 0L
        while (SystemClock.elapsedRealtime()-start < seconds*1000L) {
            Thread.sleep(250)
            val tick = probe.ui { if (S.studioActive && S.isSpaceLocked.value) field.getLong(S) else 0L }
            val now = SystemClock.elapsedRealtime()
            gap = maxOf(gap,now-last)
            if (tick>previous) {
                observed++
                previous=tick
                last=now
            }
            if (now-heartbeat>=15_000) {
                memory("soak")
                probe.note("progressSec=${(now-start)/1000} frameSamples=$observed")
                heartbeat=now
            }
        }
        probe.note("observeSec=$seconds advancingSamples=$observed worstSampleGapMs=$gap")
        expect("frameProgress",observed>=3 && gap<5000)
    }
}
