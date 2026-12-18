package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.math.*

class LivingInkTest {
    @get:Rule val files = TemporaryFolder()
    private val normal = Vec3f(0f,0f,1f)
    private val tint = PaintColor(.12f,.53f,.98f)
    private val live = listOf(InkFinish.GALAXY,InkFinish.BLOOM,InkFinish.AURORA,InkFinish.NEON,InkFinish.FIREFLY)

    private fun contact(x: Float, air: Boolean = true) =
        Contact(Vec3f(x,0f,0f),normal,SemanticCategory.TABLE,"desk",air)

    private fun stroke(finish: InkFinish, steps: Int = 1, air: Boolean = true, radius: Float = .021f): InkMesh {
        val mesh = InkMesh()
        val state = ToolOptions(finish=finish,layer=1,opacity=.81f)
        var last: Contact? = null
        for (i in 0..steps) {
            val x = i*.48f/steps
            val tip = contact(x,air)
            mesh.segment(last,tip,state,radius,tint,x,9)
            last = tip
        }
        return mesh
    }

    @Test fun bitLayoutPreservesLegacyPaintAndAllIds() {
        assertEquals(live.toSet(),InkFinish.entries.filter { it.animated }.toSet())
        for (f in InkFinish.entries) for (s in SemanticCategory.entries) for (board in 0..3) {
            val state = ToolOptions(finish=f,board=board,layer=2)
            val flags = state.attributes(true,s,0x1fffff)
            if (f.ordinal < 4) {
                val old = 6 or (f.ordinal shl 3) or (s.hudGroup.ordinal shl 5) or
                    (0x1fffff shl 9) or (board shl 30)
                assertEquals(old,flags)
            }
            assertEquals(0,flags and InkStyle.ANCHOR)
            val marked = flags or InkStyle.ANCHOR
            assertEquals(s.hudGroup,InkStyle.group(marked))
            assertEquals(f,InkStyle.finish(marked))
            assertEquals(board,marked ushr 30)
            assertEquals(6,marked and 7)
            assertEquals(0x1fffff,(marked ushr 9) and 0x1fffff)
            val moved = InkStyle.withGroup(marked,SemanticCategory.FLOOR)
            assertEquals(SemanticHudGroup.FLOOR,InkStyle.group(moved))
            assertEquals(f,InkStyle.finish(moved))
            assertNotEquals(0,moved and InkStyle.ANCHOR)
        }
    }

    @Test fun tapAndDistanceSamplingAreIndependentOfFrameRate() {
        for (f in live) {
            fun anchors(steps: Int) = stroke(f,steps).faces.filter { it.style and InkStyle.ANCHOR != 0 }.map { it.a }
            val sparse = anchors(1)
            assertTrue(f.title,sparse.size > 3)
            assertEquals(0f,sparse.first().x,.00001f)
            for (steps in listOf(6,18,120)) {
                val dense = anchors(steps)
                assertEquals(f.title,sparse.size,dense.size)
                for (i in sparse.indices) assertTrue(f.title,dense[i].distanceSquaredTo(sparse[i]) < .00001f*.00001f)
            }
        }
    }

    @Test fun smallestAirTapHasDepthAndAStableAnimationFrame() {
        for (f in live) {
            val ink = SurfacePaintBuffer(256)
            val mesh = InkMesh()
            mesh.segment(null,contact(.02f),ToolOptions(finish=f,hardness=.05f),.004f,tint,0f,9)
            val vertices = mesh.faces.flatMap { listOf(it.a,it.b,it.c) }
            assertTrue(f.title,vertices.minOf { it.z } < 0f && vertices.maxOf { it.z } > 0f)
            assertEquals(mesh.faces.size,ink.append(mesh))
            ink.inkAnchors.select(1) { t,order ->
                val light = ink.lightAt(t,order)!!
                assertTrue(f.title,light.n.normalized().dot(normal) > .998f)
            }
            assertTrue(f.title,InkAnimation().frame(ink,.46f)>0)
        }
    }

    @Test fun animatedPagesChangeWithoutEditingCommittedTrianglesOrCoverage() {
        val animation = InkAnimation()
        val distinct = mutableSetOf<Int>()
        for (f in live) for (air in listOf(false,true)) {
            val ink = SurfacePaintBuffer(10000)
            val mesh = stroke(f,20,air)
            assertEquals(mesh.faces.size,ink.append(mesh))
            ink.clearDirty()
            val history = ink.captureHistory()
            val n = animation.frame(ink,0f)
            assertTrue(n in 1..InkAnimation.CAPACITY)
            val start = animation.positions.copyOf(n*9)
            val colors = animation.colors.copyOf(n*12)
            if (!air) distinct.add(start.contentHashCode())
            assertEquals(n,animation.frame(ink,.83f))
            assertFalse(start.contentEquals(animation.positions.copyOf(n*9)))
            assertTrue(animation.positions.all { it.isFinite() })
            assertTrue(colors.indices.filter { it%4==3 }.all { colors[it].toInt() and 255 <= 207 })
            assertFalse(ink.isDirty)
            assertFalse(ink.anyPageDirty())
            val after = ink.captureHistory()
            for (i in history.pages.indices) assertSame(history.pages[i],after.pages[i])
            assertEquals(if (air) 0f else ink.playerFineAreaSqm,
                ink.getPlayerFineAreaForGroup(SemanticHudGroup.TABLE),.00001f)
            assertEquals(0f,ink.getPlayerFineAreaForGroup(SemanticHudGroup.WALL),0f)
        }
        assertEquals(live.size,distinct.size)
    }

    @Test fun binaryLibraryJsonAndBrushPresetRestoreAnimation() {
        val storage = PaintSnapshotStorage(files.newFolder("works"))
        val ink = SurfacePaintBuffer(16000)
        val frame = InkAnimation()
        for (f in live) {
            ink.clearAll()
            ink.append(stroke(f,18))
            val brush = BrushPreset(BrushType.PRECISION,.021f,tint.toArgbInt(),.81f,1f,.2f,f)
            val snap = PaintSnapshot(f.name,f.title,321L,0f,0f,0f,emptyList(),ink.exportActiveSnapshot(),
                setup=WorkSetup(brush=brush.encoded(),active=1))
            val n = frame.frame(ink,1.3f)
            val pixels = frame.positions.copyOf(n*9)
            val card = storage.save(snap)
            assertTrue(storage.listCards().contains(card))
            val loaded = storage.load(card.id)
            val json = PaintSnapshotCodec.decode(PaintSnapshotCodec.encode(snap))
            for (copy in listOf(loaded,json)) {
                assertEquals(brush,BrushPreset.parse(copy.setup.brush))
                assertArrayEquals(snap.surfacePaint.triangleArgb,copy.surfacePaint.triangleArgb)
                assertArrayEquals(snap.surfacePaint.attributes,copy.surfacePaint.attributes)
                assertArrayEquals(snap.surfacePaint.triangleCoords,copy.surfacePaint.triangleCoords,
                    if (copy === loaded) 0f else .00051f)
                ink.restoreActiveSnapshot(copy.surfacePaint)
                assertEquals(n,frame.frame(ink,1.3f))
                if (copy === loaded) assertArrayEquals(pixels,frame.positions.copyOf(n*9),0f)
            }
        }
        val legacy = PaintSnapshotCodec.decode("""{"version":2,"chunks":[],"surfacePaint":{
            "coordsMm":[0,0,0,10,0,0,0,10,0],"argb":[-1]}}""")
        assertEquals(1,ink.restoreActiveSnapshot(legacy.surfacePaint))
        assertEquals(0,frame.frame(ink,2f))
    }

    @Test fun hiddenMovedErasedAndRewoundLightsMatchTimeline() {
        val ink = SurfacePaintBuffer(10000)
        val graph = CreativeTimelineGraph()
        val frame = InkAnimation()
        ink.append(stroke(InkFinish.BLOOM,18))
        val count = frame.frame(ink,.5f)
        val lights = ink.inkAnchors.count
        val start = frame.positions.copyOf(count*9)
        graph.recordCommit("花开",0,ink.captureHistory())
        ink.setVisibleLayers(5)
        assertEquals(0,frame.frame(ink,.5f))
        assertTrue(frame.positions.all { it==0f })
        ink.setVisibleLayers(7)
        assertEquals(count,frame.frame(ink,.5f))
        assertArrayEquals(start,frame.positions.copyOf(count*9),0f)
        assertTrue(ink.editLayer(1,offset=Vec3f(.28f,0f,0f)) > 0)
        assertEquals(count,frame.frame(ink,.5f))
        assertEquals(start[0]+.28f,frame.positions[0],.00001f)
        assertTrue(ink.editLayer(1,copy=true,strokeId=22) > 0)
        assertEquals(lights*2,ink.inkAnchors.count)
        assertTrue(ink.editLayer(1,delete=true) > 0)
        assertEquals(0,frame.frame(ink,.5f))
        graph.recordCommit("擦除",0,ink.captureHistory())
        ink.restoreActiveSnapshot(graph.stepBack().first!!.surfaceSnapshot)
        assertEquals(count,frame.frame(ink,.5f))
        assertArrayEquals(start,frame.positions.copyOf(count*9),0f)
        ink.restoreActiveSnapshot(graph.stepForward().first!!.surfaceSnapshot)
        assertEquals(0,frame.frame(ink,.5f))
    }

    @Test fun manyStrokesRespectSingleOverlayCapacityAndReleaseClearedSlots() {
        val ink = SurfacePaintBuffer(32000)
        val frame = InkAnimation()
        repeat(36) { ink.append(stroke(live[it%live.size],6,radius=.005f)) }
        assertTrue(ink.inkAnchors.count > InkAnimation.LIMIT)
        repeat(100) { tick ->
            val eco = tick%2==0
            val count = frame.frame(ink,.065f*tick,economy=eco)
            assertTrue(count in 1..if (eco) InkAnimation.CAPACITY/2 else InkAnimation.CAPACITY)
        }
        ink.clearAll()
        assertEquals(0,frame.frame(ink,9f))
        assertTrue(frame.positions.all { it==0f })
    }

    @Test fun curvedEditorPathAndRepeatedStationaryContactsBoundGrowth() {
        for (f in live) for (type in BrushType.entries) {
            val ink = SurfacePaintBuffer(14000)
            val editor = InkEditor(ink,VertexPaintEngine(),{}, {_,_->}, {})
            editor.set(ToolOptions(space=PaintSpace.AIR,finish=f,smoothing=0f))
            fun touch(x: Float, y: Float) = editor.sample(contact(x).copy(pos=Vec3f(x,y,0f)),
                null,normal,normal * -1f,.017f,tint,false,type)
            touch(0f,0f)
            val first = ink.activeTriangleCount
            assertEquals(1,ink.inkAnchors.count)
            repeat(80) { touch(0f,0f) }
            assertEquals(first,ink.activeTriangleCount)
            touch(.23f,0f)
            touch(.23f,.23f)
            editor.finish()
            assertTrue(ink.inkAnchors.count >= 3)
            ink.inkAnchors.select(48) { i,order ->
                val p = ink.lightAt(i,order)!!.p
                assertTrue(min(abs(p.x-.23f),abs(p.y)) < .027f)
            }
        }
    }

    @Test fun boardGlowRespectsEdgesAndErasingDoesNotSpawnFragmentLights() {
        val board = ArtBoard(2,Vec3f.ZERO,normal,.52f,1.0f)
        val ink = SurfacePaintBuffer(18000)
        ink.inkBoardLookup = { board }
        val frame = InkAnimation()
        for (f in live) {
            ink.clearAll()
            val mesh = InkMesh()
            val state = ToolOptions(finish=f,board=2)
            val a = board.contact(board.point(.01f,.5f))!!
            val b = board.contact(board.point(.995f,.5f))!!
            mesh.segment(null,a,state,.019f,tint,0f,17)
            mesh.segment(a,b,state,.019f,tint,(b.pos-a.pos).length(),17)
            ink.append(board.clip(mesh))
            val n = frame.frame(ink,.53f)
            assertTrue(n>0)
            for (j in 0 until n*9 step 3) {
                val p = Vec3f(frame.positions[j],frame.positions[j+1],frame.positions[j+2])
                assertNotNull(f.title,board.contact(p))
            }
            val before = ink.inkAnchors.count
            ink.eraseStroke(null,board.contact(board.center)!!,.092f,0)
            assertTrue(ink.inkAnchors.count < before)
            ink.inkAnchors.select(48) { i,order ->
                ink.lightAt(i,order)?.let { assertTrue(it.p.length() > .085f) }
            }
        }
    }
}
