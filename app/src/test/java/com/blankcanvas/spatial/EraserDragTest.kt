package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.*
import org.junit.Assert.*
import org.junit.Test

class EraserDragTest {
    private val ink = SurfacePaintBuffer(4096)
    private val engine = VertexPaintEngine()
    private val normal = Vec3f(0f,0f,1f)
    private val category = SemanticCategory.WALL
    private val editor = InkEditor(ink, engine, {}, { _, _ -> }, {})

    private fun wall(x: Float, end: Float, z: Float = -1f) {
        val p = floatArrayOf(x,-1f,z, end,-1f,z, end,1f,z, x,1f,z)
        val tri = intArrayOf(0,1,2,0,2,3)
        engine.upsertChunk(SpatialMeshChunkData("panel$x","wall",p,RealMeshSource.computeSmoothNormals(p,tri),
            tri, Array(4) { category }, category, sourceGroupId = "wall"))
    }
    private fun mark(x: Float, y: Float = 0f, layer: Int = 0, air: Boolean = false, board: Int = 0,
                     z: Float = -1f) {
        val style = ToolOptions(layer = layer, board = board).attributes(air, category, 1)
        val m = InkMesh()
        m.faces.add(Facet(Vec3f(x-.003f,y-.003f,z), Vec3f(x+.003f,y-.003f,z),
            Vec3f(x,y+.003f,z), PaintColor.WHITE, style))
        ink.append(m)
    }
    private fun rub(x: Float, air: Boolean = false, board: Int = 0, z: Float = -1f) {
        val p = Vec3f(x,0f,z)
        val c = if (board > 0) Contact(p,normal,SemanticCategory.OTHER,"board_$board",air,board)
            else Contact(p,normal,category,"wall",air)
        assertNull(editor.sample(c,null,Vec3f.ZERO,p.normalized(),.01f,PaintColor.WHITE,true,BrushType.PRECISION))
    }

    @Test fun aFastStraightPassCatchesInkBetweenSamplesOnTheSameWallOnly() {
        wall(-.4f,.4f)
        repeat(11) { mark((it-5)*.02f) }
        mark(0f,.055f)
        mark(0f,layer=1)
        mark(0f,air=true)
        mark(0f,board=1)
        val before = ink.captureHistory()
        rub(-.15f)
        rub(.15f)
        editor.finish()
        assertTrue(ink.finishLayerErase())
        assertEquals(4, ink.activeTriangleCount)
        assertEquals(1, ink.layerSize(1))
        ink.restoreActiveSnapshot(before.asSnapshot())
        assertEquals(15, ink.activeTriangleCount)
    }

    @Test fun noSweepAcrossAnOpeningOrTwoDifferentPresses() {
        wall(-.4f,-.04f)
        wall(.04f,.4f)
        mark(0f)
        rub(-.15f)
        rub(.15f)
        editor.finish()
        assertEquals(1, ink.activeTriangleCount)
        wall(-.04f,.04f)
        rub(-.15f)
        editor.finish()
        rub(.15f)
        editor.finish()
        assertEquals(1, ink.activeTriangleCount)
        rub(-.15f)
        editor.missSurface()
        rub(.15f)
        editor.finish()
        assertEquals(1, ink.activeTriangleCount)
    }

    @Test fun sparseDragOnVisibleWallCrossesTheMiddleWithoutErasingAdjacentInk() {
        wall(-1f,1f)
        repeat(13) { mark((it-6)*.04f) }
        mark(.04f,.04f)
        mark(.08f,layer=1)
        rub(-.32f)
        rub(.32f)
        editor.finish()
        assertTrue(ink.finishLayerErase())
        assertEquals(2,ink.activeTriangleCount)
        assertEquals(1,ink.layerSize(1))
    }

    @Test fun sparseGalleryPassWorksWithFewerEventsInEitherDirection() {
        val depth = -1.68f
        wall(-1.2f,1.2f,depth)
        // Four crossings. Deliberately omit the middle of the drag in some sequences.
        for (direction in listOf(-1f,1f)) for (steps in listOf(1,2,3,6,7,8,18)) {
            for (x in listOf(-.33f,-.11f,.11f,.33f)) mark(x,z=depth)
            for (i in 0..steps) rub(direction * (.94f*i/steps - .47f),z=depth)
            editor.finish()
            assertTrue(ink.finishLayerErase())
            assertEquals("steps=$steps, direction=$direction",0,ink.activeTriangleCount)
        }
    }

    @Test fun coalescedEraserEventsCannotTurnIntoSprayOrPaintAfterGripChanges() {
        assertFalse(editor.canReplayDrag(true,BrushType.PRECISION))
        rub(-.15f)
        assertTrue(editor.canReplayDrag(true,BrushType.PRECISION))
        assertTrue(editor.canReplayDrag(true,BrushType.SCATTER))
        assertFalse(editor.canReplayDrag(false,BrushType.PRECISION))
        editor.finish()
        assertFalse(editor.canReplayDrag(true,BrushType.PRECISION))
        val p = contact(0f)
        editor.sample(p,null,Vec3f.ZERO,p.pos,.01f,PaintColor.WHITE,false,BrushType.PRECISION)
        assertTrue(editor.canReplayDrag(false,BrushType.PRECISION))
        assertFalse(editor.canReplayDrag(true,BrushType.PRECISION))
        assertFalse(editor.canReplayDrag(false,BrushType.BOMB))
        editor.finish()
    }

    @Test fun sparseDragRejectsHolesOcclusionAndLostTracking() {
        mark(0f)
        fun checkPreserved() {
            rub(-.32f)
            rub(.32f)
            editor.finish()
            assertEquals(1,ink.activeTriangleCount)
        }
        wall(-1f,-.035f)
        wall(.035f,1f)
        checkPreserved()
        wall(-.035f,.035f)
        rub(-.32f)
        editor.missSurface()
        rub(.32f)
        editor.finish()
        assertEquals(1,ink.activeTriangleCount)
        editor.boardLookup = { id ->
            if (id == 2) ArtBoard(2,Vec3f(0f,0f,-.5f),normal,.2f,reference=true) else null
        }
        checkPreserved()
        editor.boardLookup = null
        wall(-.08f,.08f,-.5f)
        checkPreserved()
    }

    @Test fun aShortDragCannotReachThroughAForegroundPropOrReferenceImage() {
        wall(-1f,1f)
        mark(0f)
        fun cross() {
            rub(-.21f)
            rub(.21f)
            editor.finish()
            assertEquals(1,ink.activeTriangleCount)
        }
        val guide = ArtBoard(2,Vec3f(0f,0f,-.6f),normal,.18f,reference=true)
        editor.boardLookup = { id -> guide.takeIf { id == it.id } }
        cross()
        editor.boardLookup = null
        wall(-.04f,.04f,-.8f)
        cross()
    }

    @Test fun sparseDragIsBoundedAndDoesNotBridgeAir() {
        wall(-1f,1f)
        mark(0f)
        mark(0f,air=true)
        rub(-.78f)
        rub(.78f)
        editor.finish()
        rub(-.32f,air=true)
        rub(.32f,air=true)
        editor.finish()
        assertEquals(2,ink.activeTriangleCount)
    }

    @Test fun sparseDragOnABoardRequiresAnUninterruptedPressOnThatSheet() {
        val sheet = ArtBoard(1,Vec3f(0f,0f,-1f),normal)
        editor.boardLookup = { id -> sheet.takeIf { id == it.id } }
        mark(0f,board=1)
        mark(0f,board=2)
        rub(-.12f,board=1)
        rub(0f,board=2)
        rub(.12f,board=1)
        editor.finish()
        assertEquals(2,ink.activeTriangleCount)
        rub(-.32f,board=1)
        rub(.32f,board=1)
        editor.finish()
        assertEquals(2, ink.exportActiveSnapshot().attributes.single() ushr 30)
    }

    @Test fun airAndSurfaceErasersDoNotEatEachOthersInk() {
        mark(0f)
        mark(0f,air=true)
        rub(0f,air=true)
        editor.finish()
        assertEquals(1, ink.activeTriangleCount)
        assertEquals(0, ink.exportActiveSnapshot().attributes.single() and 4)
        mark(0f,air=true)
        rub(0f)
        editor.finish()
        assertEquals(4, ink.exportActiveSnapshot().attributes.single() and 4)
    }

    @Test fun boardSweepStaysOnItsOwnSheetAndRespectsLocks() {
        mark(0f,board=1)
        mark(0f,board=2)
        editor.set(ToolOptions(locked=1))
        rub(-.12f,board=1)
        rub(.12f,board=1)
        editor.finish()
        assertEquals(2,ink.activeTriangleCount)
        editor.set(ToolOptions())
        rub(-.12f,board=1)
        rub(.12f,board=1)
        editor.finish()
        assertEquals(2, ink.exportActiveSnapshot().attributes.single() ushr 30)
    }

    private fun contact(x: Float, y: Float = 0f) =
        Contact(Vec3f(x,y,-1f),normal,category,"wall",false,0)

    private val tint = PaintColor(.16f, .45f, .87f, .63f)
    private val style = ToolOptions(layer=1).attributes(false,category,42)
    private fun band(buffer: SurfacePaintBuffer, width: Float = .01f, z: Float = -1f) {
        val a = Vec3f(-width,-.15f,z)
        val b = Vec3f(width,-.15f,z)
        val c = Vec3f(width,.15f,z)
        val d = Vec3f(-width,.15f,z)
        val m = InkMesh()
        m.faces.add(Facet(a,b,c,tint,style))
        m.faces.add(Facet(a,c,d,tint,style))
        assertEquals(2,buffer.append(m))
    }

    private fun area(surface: SurfacePaintSnapshot): Float {
        val p = surface.triangleCoords
        var sum = 0f
        for (i in p.indices step 9) {
            val twice = (p[i+3]-p[i])*(p[i+7]-p[i+1]) - (p[i+4]-p[i+1])*(p[i+6]-p[i])
            assertTrue("keep winding and reject degenerate pieces",twice>0f)
            sum += twice*.5f
        }
        return sum
    }

    @Test fun trimOnlyTheContactBandEvenWhenNoOriginalVertexTouchesTheEraser() {
        band(ink)
        val before = ink.captureHistory()
        assertTrue(ink.eraseStroke(contact(-.12f), contact(.12f), .02f, 1)>0)
        val after = ink.exportActiveSnapshot()
        assertEquals(.02f*(.30f-.04f),area(after),.000001f)
        for (i in after.triangleCoords.indices step 3) {
            assertTrue(kotlin.math.abs(after.triangleCoords[i+1])>=.01999f)
            assertEquals(-1f,after.triangleCoords[i+2],.000001f)
        }
        assertTrue(after.attributes.all { it==style })
        assertTrue(after.triangleArgb.all { it==tint.toArgbInt() })
        repeat(20) { assertEquals(0,ink.eraseStroke(contact(-.12f),contact(.12f),.02f,1)) }
        assertEquals(after.triangleCount,ink.activeTriangleCount)
        ink.restoreActiveSnapshot(before.asSnapshot())
        assertEquals(.006f,area(ink.exportActiveSnapshot()),.000001f)
        ink.restoreActiveSnapshot(after)
        assertEquals(0,ink.eraseStroke(contact(.12f),contact(-.12f),.02f,1))
    }

    @Test fun aDabCutsASmallHoleAndLeavesAnotherPlaneUntouched() {
        band(ink,.15f)
        band(ink,.15f,-1.08f)
        assertTrue(ink.eraseStroke(null,contact(0f),.03f,1)>0)
        val after = ink.exportActiveSnapshot()
        assertEquals(.18f - kotlin.math.PI.toFloat()*.03f*.03f,area(after),.00009f)
        assertEquals(6,after.triangleCoords.filterIndexed { i,_ -> i%3==2 }.count { it == -1.08f })
        assertEquals(0,ink.eraseStroke(null,contact(0f),.03f,1))
        assertTrue(ink.activeTriangleCount<70)
    }

    @Test fun aFullPageNeverLosesTheRemainderOfACutItCannotStore() {
        val full=SurfacePaintBuffer(2)
        band(full)
        assertEquals(0,full.eraseStroke(contact(-.12f),contact(.12f),.02f,1))
        assertTrue(full.capacityBlocked)
        assertEquals(.006f,area(full.exportActiveSnapshot()),.000001f)
        assertEquals(2,full.eraseStroke(null,contact(0f),.25f,1))
        assertEquals(0,full.activeTriangleCount)
        assertFalse(full.capacityBlocked)
    }

    @Test fun theFinestTipStillReachesInkRaisedAboveTheThirdLayer() {
        val center = contact(0f)
        ink.paintAttributes = ToolOptions(layer=2).attributes(false,category,2)
        ink.addPrecisionStroke(center.pos,normal,.004f,tint,PaintOwner.PLAYER,category,Vec3f.ZERO)
        val tipRadius = BrushSizeRange.MIN_RADIUS_METERS*1.65f
        assertTrue(ink.eraseStroke(null,center,tipRadius,2)>0)
        assertEquals(0,ink.activeTriangleCount)
        // A real gap behind the surface is not a paint layer offset.
        band(ink,.01f,-1.03f)
        assertEquals(0,ink.eraseStroke(null,center,tipRadius,1))
        assertEquals(2,ink.activeTriangleCount)
    }

    @Test fun badTrackingAndInvalidRadiusDoNotModifyOrAllocateAnUndoStep() {
        band(ink)
        val before = ink.exportActiveSnapshot()
        val lost = contact(Float.NaN)
        val valid = contact(0f)
        assertEquals(0,ink.eraseStroke(null,lost,.01f,1))
        assertEquals(0,ink.eraseStroke(lost,valid,.01f,1))
        assertEquals(0,ink.eraseStroke(null,valid,Float.NaN,1))
        assertEquals(0,ink.eraseAt(lost.pos,.01f))
        assertFalse(ink.canUndo)
        assertArrayEquals(before.triangleCoords,ink.exportActiveSnapshot().triangleCoords,0f)
    }

    @Test fun drawingOverAnExistingCutDoesNotChangeItAgainOrFillTheCanvas() {
        band(ink, .15f)
        fun sweep() {
            var previous: Contact? = null
            for (i in -20..20) {
                val next = contact(i * .006f)
                ink.eraseStroke(previous,next,.03f,1)
                previous = next
            }
        }
        sweep()
        val size = ink.activeTriangleCount
        assertTrue(size in 2..350)
        val expected = .09f - .24f * .06f - kotlin.math.PI.toFloat() * .03f * .03f
        assertEquals(expected,area(ink.exportActiveSnapshot()),.00018f)
        repeat(4) { sweep() }
        assertEquals(size,ink.activeTriangleCount)
        assertFalse(ink.capacityBlocked)
    }
}
