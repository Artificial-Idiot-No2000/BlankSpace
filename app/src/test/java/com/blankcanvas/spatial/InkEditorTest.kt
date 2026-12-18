package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class InkEditorTest {
    @Test fun changingBackToBrushAfterObjectFillConsumesTheRestOfThePress() {
        assertTrue(tools.claimObjectFill())
        tools.set(ToolOptions(tool = CanvasTool.BRUSH))
        repeat(75) { sample ->
            assertFalse(tools.claimObjectFill())
            assertNull(tools.sample(at(.002f * sample,0f,false),null,origin,normal * -1f,
                .018f,pink,false,BrushType.PRECISION))
        }
        tools.finish()
        assertFalse(tools.active)
        assertEquals(0, edits)
        assertEquals(0, ink.activeTriangleCount)
        assertNotNull(tools.sample(at(.1f,.2f,false),null,origin,normal * -1f,.018f,pink,
            false,BrushType.PRECISION))
        tools.finish()
        assertTrue(tools.claimObjectFill())
        tools.cancel()
        assertTrue(tools.claimObjectFill())
    }

    @Test fun aSimulatedPointerNeverInvokesHardwareVibration() {
        val settings = com.blankcanvas.spatial.core.StudioControls(haptics = true)
        assertTrue(settings.canVibrate(simulated = false))
        assertFalse(settings.canVibrate(simulated = true))
        assertFalse(settings.copy(haptics = false).canVibrate(simulated = false))
    }

    @Test fun batchedInputRemainsOrderedBoundedAndDoesNotRepeatAnEndpoint() {
        for (count in listOf(1, 3, 11, 12, 13, 28, 300, 4000)) {
            val samples = (0 until minOf(count, MotionSamples.LIMIT)).map { MotionSamples.index(it, count) }
            assertTrue(samples.size <= 12)
            assertTrue(samples.all { it in 0 until count })
            assertTrue(samples.zipWithNext().all { it.first < it.second })
            if (count <= 12) assertEquals((0 until count).toList(), samples)
        }
        assertTrue(MotionSamples.fresh(0, 75, 500))
        assertFalse(MotionSamples.fresh(12, 12, 99))
        assertFalse(MotionSamples.fresh(12, 9, 99))
        assertFalse(MotionSamples.fresh(12, 99, 99))
        assertFalse(MotionSamples.fresh(12, 21, 1100))
    }

    @Test fun motionUsesMeasuredBendsButNeverGuessesAControllerDepth() {
        val start = Vec3f(-1f, 0f, -4f)
        val end = Vec3f(1f, 0f, -4f)
        val bend = Vec3f(0f, .5f, -4f)
        assertEquals(bend, MotionSamples.location(start, end, bend, 0f, 0f, false))
        assertEquals(bend, MotionSamples.location(start, end, null, -1f, .5f, true))
        assertNull(MotionSamples.location(start, end, null, -1f, .5f, false))
        assertNull(MotionSamples.location(start, Vec3f(1f, 0f, -2f), null, -1f, .5f, true))
        assertNull(MotionSamples.location(start, end, Vec3f.ZERO, Float.NaN, 0f, true))
        assertNull(MotionSamples.location(start, end, Vec3f(Float.NaN, 0f, -1f), 0f, 0f, false))
    }

    @Test fun aNearAirStrokeStaysOnTheCursorRayWithoutMovingPhysicalControllers() {
        val input = com.blankcanvas.spatial.core.InputGuardLogic
        val eye = Vec3f(0f, 1.6f, 0f)
        val hand = Vec3f(.26f, 1.32f, -.37f)
        val wall = Vec3f(.4f, 1.8f, -4.25f)
        val cursor = input.pointerOrigin(true, false, eye, hand)
        val tip = cursor + (wall - cursor).normalized() * 1f
        assertTrue((tip-eye).normalized().dot((wall-eye).normalized()) > .9999f)
        assertEquals(hand,input.pointerOrigin(false, false, eye, hand))
        assertEquals(eye,input.pointerOrigin(false, true, eye, hand))
    }

    @Test fun releaseOnlyExtendsARealDragWithAValidFinalPosition() {
        val input = com.blankcanvas.spatial.core.InputGuardLogic
        val eye = Vec3f(0f, 1.6f, 0f)
        val previous = Vec3f(.2f, 1.9f, -4.25f)
        val endpoint = Vec3f(.7f, 1.65f, -4.25f)
        assertTrue(input.acceptsReleaseSample(previous, endpoint, eye))
        assertFalse(input.acceptsReleaseSample(null, endpoint, eye))
        assertFalse(input.acceptsReleaseSample(previous, previous, eye))
        assertFalse(input.acceptsReleaseSample(previous, Vec3f.ZERO, eye))
        assertFalse(input.acceptsReleaseSample(previous, Vec3f(.1f, 2f, -2.6f), eye))
        assertFalse(input.acceptsReleaseSample(previous, Vec3f(Float.NaN, 1.6f, -4f), eye))
    }

    private val ink = SurfacePaintBuffer(12000)
    private val engine = VertexPaintEngine()
    private var sampled: PaletteColor? = null
    private var edits = 0
    private val tools = InkEditor(ink,engine,{}, {_,_->edits++}, {sampled=it})
    private val pink = PaintColor(.95f,.22f,.65f,1f)
    private val normal = Vec3f(0f,0f,1f)
    private val origin = Vec3f(0f,0f,1f)
    private fun at(x:Float,y:Float,air:Boolean = true) = Contact(Vec3f(x,y,0f),normal,SemanticCategory.WALL,"wall",air)
    private fun tip(x:Float=0f,y:Float=0f) =
        tools.sample(at(x,y),null,origin,normal * -1f,.018f,pink,false,BrushType.PRECISION)

    @Test fun closedOutlinesAndShapePreviewAreNonDestructive() {
        for (tool in CanvasTool.entries.filter { it.shape }) {
            val path = InkPaths.outline(tool,at(0f,0f),Vec3f(.33f,.24f,0f),.018f)
            if (tool !in listOf(CanvasTool.LINE,CanvasTool.CURVE,CanvasTool.ARC)) assertTrue(path.first().distanceSquaredTo(path.last()) < .000001f)
            assertTrue(path.all { it.x.isFinite() && it.y.isFinite() && it.z==0f })
            tools.set(ToolOptions(tool=tool,space=PaintSpace.AIR))
            ink.clearAll()
            tip();tip(.33f,.24f)
            assertTrue(tools.guide(null,.018f)!!.faces.isNotEmpty())
            assertEquals(0,ink.activeTriangleCount)
            tools.finish()
            assertTrue(ink.activeTriangleCount>0)
        }
        assertEquals(8,edits)
    }

    @Test fun longAirLinesAllowLocalErasingAndReuseStationaryPreviews() {
        tools.set(ToolOptions(tool = CanvasTool.LINE, space = PaintSpace.AIR))
        tip(-.6f, 0f)
        tip(.6f, 0f)
        val preview = tools.guide(null, .018f)
        assertNotNull(preview)
        assertSame(preview, tools.guide(null, .018f))
        tip(.7f, 0f)
        assertNotSame(preview, tools.guide(null, .018f))
        tools.finish()
        val count = ink.activeTriangleCount
        assertTrue(ink.eraseAt(Vec3f.ZERO,.04f,false,0) in 1 until count / 3)
        assertNull(ink.sample(origin,normal * -1f))
        assertNotNull(ink.sample(Vec3f(.48f,0f,1f),normal * -1f))
    }

    @Test fun hybridBrushDoesNotJoinThroughAnInterveningSurface() {
        tools.set(ToolOptions(space=PaintSpace.HYBRID))
        tip(-.25f, 0f)
        val firstDot = ink.activeTriangleCount
        tools.sample(at(0f,0f,false),null,origin,normal * -1f,.018f,pink,false,BrushType.PRECISION)
        tip(.25f, 0f)
        tools.finish()
        assertTrue(firstDot > 0)
        assertEquals(firstDot * 2, ink.activeTriangleCount)
        assertNull(ink.sample(origin,normal * -1f))
    }

    @Test fun layeredSelectionCopyRotateDeleteRestoreAndSample() {
        tools.set(ToolOptions(space=PaintSpace.AIR,layer=1, opacity=.54f))
        tip();tools.finish()
        val original = ink.captureHistory().asSnapshot()
        assertTrue(original.attributes.all { it and 7 == 5 })
        assertTrue(original.triangleArgb.all { it ushr 24 in 136..139 })
        assertTrue(ink.hasTransparency)
        val initial = ink.activeTriangleCount
        tools.set(tools.options.value.copy(tool=CanvasTool.PICK))
        tip();tools.finish()
        assertEquals(pink.toArgbInt(),sampled!!.argb)
        tools.set(tools.options.value.copy(tool=CanvasTool.SELECT))
        tip(-.10f,-.10f);tip(.10f,.10f);tools.finish()
        assertEquals(initial,tools.selectionSize.value)
        assertTrue(tools.transform(Vec3f(.38f,0f,0f),copy=true))
        assertEquals(2*initial,ink.activeTriangleCount)
        assertTrue(tools.transform(angle=.56f,scale=1.10f))
        assertTrue(tools.transform(delete=true))
        assertEquals(initial,ink.activeTriangleCount)
        tools.set(tools.options.value.copy(visible=5))
        assertNull(ink.sample(origin,normal * -1f))
        assertEquals(0,ink.eraseAt(Vec3f.ZERO,.4f,false,0))
        ink.restoreActiveSnapshot(original)
        tools.restored()
        assertEquals(7,tools.options.value.visible)
        assertEquals(initial,ink.layerSize(1))
        assertArrayEquals(original.triangleCoords,ink.exportActiveSnapshot().triangleCoords,0f)
        assertEquals(0f,ink.playerFineAreaSqm,0f)
        tools.set(tools.options.value.copy(locked=2))
        tip(.8f,.8f);tools.finish()
        assertEquals(initial,ink.activeTriangleCount)
    }

    @Test fun overlappingCopyKeepsOnlyNewGeometrySelectedAndLayerSwitchReleasesIt() {
        tools.set(ToolOptions(space=PaintSpace.AIR))
        tip();tools.finish()
        val n=ink.activeTriangleCount
        val before=ink.captureHistory().asSnapshot()
        tools.set(tools.options.value.copy(tool=CanvasTool.SELECT))
        tip(-.12f,-.12f);tip(.12f,.12f);tools.finish()
        assertTrue(tools.transform(Vec3f(.01f,0f,0f),copy=true))
        assertEquals(2*n,ink.activeTriangleCount)
        assertEquals(n,tools.selectionSize.value)
        assertTrue(tools.transform(angle=.52f))
        assertTrue(tools.transform(delete=true))
        assertEquals(n,ink.activeTriangleCount)
        assertArrayEquals(before.triangleCoords,ink.exportActiveSnapshot().triangleCoords,0f)
        tools.set(tools.options.value.copy(tool=CanvasTool.SELECT))
        tip(-.12f,-.12f);tip(.12f,.12f);tools.finish()
        assertEquals(CanvasTool.MOVE,tools.options.value.tool)
        tools.set(tools.options.value.copy(layer=1))
        assertEquals(CanvasTool.BRUSH,tools.options.value.tool)
        assertEquals(0,tools.selectionSize.value)
        assertFalse(tools.transform(delete=true))
        ink.restoreActiveSnapshot(before)
        tools.restored()
        assertEquals(n,ink.activeTriangleCount)
    }

    @Test fun airAndMaterialStrokesHaveDistinctGeometry() {
        val counts = mutableSetOf<Int>()
        for (finish in InkFinish.entries) {
            val mesh = InkMesh()
            val s = ToolOptions(finish=finish,opacity=.8f)
            mesh.segment(at(-.2f,.1f,false),at(.2f,.1f,false),s,.02f,pink,.1f,1)
            counts.add(mesh.faces.size)
            assertTrue(mesh.faces.all { it.color.a in .001f..1f })
            if (finish==InkFinish.PRISM) assertNotEquals(mesh.faces.first().color, InkPaths.rainbow(.3f,.8f))
        }
        assertTrue(counts.size >= 3)
        val tape = InkMesh()
        tape.segment(at(.1f,.1f),at(.2f,.1f),ToolOptions(space=PaintSpace.AIR),.025f,pink,.1f,4)
        assertTrue(tape.faces.any { abs(it.a.z)>.015f })
        val soft = InkMesh()
        soft.segment(null,at(.1f,.1f,false),ToolOptions(hardness=.2f),.02f,pink,0f,1)
        assertTrue(soft.faces.map { it.color.a }.distinct().size>=4)
    }

    @Test fun prismInterpolatesSparseInputAndStardustSpacingIgnoresFrameRate() {
        tools.set(ToolOptions(finish=InkFinish.PRISM, space=PaintSpace.AIR))
        tip(-.32f,0f)
        tip(.32f,0f)
        tools.finish()
        val painted = ink.exportActiveSnapshot()
        assertTrue(painted.triangleArgb.distinct().size > 40)
        for (i in painted.triangleArgb.indices) {
            val x = i * 9
            assertTrue(abs(painted.triangleCoords[x]-painted.triangleCoords[x+3]) < .042f)
        }
        val opts = ToolOptions(finish=InkFinish.STARDUST)
        fun count(a: Float,b: Float): Int {
            val mesh=InkMesh()
            mesh.segment(at(a,0f,false),at(b,0f,false),opts,.02f,pink,b,1)
            return mesh.faces.size
        }
        assertTrue(count(.055f,.065f) > count(.02f,.03f))
    }

    @Test fun tipFilterSymmetrySurfaceLockAndPreset() {
        val filter = TipFilter()
        filter.next(at(0f,0f),1f)
        assertTrue(filter.next(at(.01f,0f),1f).pos.x < .01f)
        val p = at(.3f,.3f,false)
        val plane = MirrorPlane(Vec3f.ZERO,Vec3f(1f,0f,0f))
        assertEquals(-.3f,plane.reflect(p).pos.x,.0001f)
        assertEquals(p,plane.reflect(plane.reflect(p)))
        assertFalse(p.matches(p.copy(group="other")))
        assertFalse(p.matches(p.copy(pos=Vec3f(.3f,.3f,.3f))))
        assertTrue(ToolOptions(space=PaintSpace.HYBRID).inAir(2f))
        assertFalse(ToolOptions(space=PaintSpace.HYBRID).inAir(.9f))
        val pen = BrushPreset(BrushType.BOMB,.04f,-1,.72f,.9f,.3f,InkFinish.STARDUST)
        assertEquals(pen,BrushPreset.parse(pen.encoded()))
        assertNull(BrushPreset.parse("bad preset"))
    }
}
