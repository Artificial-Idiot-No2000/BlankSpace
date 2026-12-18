package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.*
import org.junit.Assert.*
import org.junit.Test

class EffectStrokeTest {
    private val eye = Vec3f(0f,0f,0f)
    private val sheet = ArtBoard(1,Vec3f(0f,0f,-1f),Vec3f(0f,0f,1f))
    private val pigment = PaintColor(.22f,.7f,.94f)
    private val effects = InkFinish.entries.filter { it != InkFinish.INK }

    @Test fun anEffectCardAlwaysPicksTheContinuousPreviewEvenWhenReselected() {
        for (finish in effects) for (prior in BrushType.entries) {
            assertEquals(finish.title, BrushType.PRECISION, finish.brushOnPick(prior))
            assertEquals(BrushType.PRECISION,finish.brushOnPick(finish.brushOnPick(prior)))
        }
        for (type in BrushType.entries) assertEquals(type, InkFinish.INK.brushOnPick(type))
    }

    @Test fun theDockDistinguishesIntentionalSprayAndSavedPresetsRetainTheirMode() {
        for (finish in effects) {
            assertEquals(listOf("连画","喷雾","飞溅"),
                BrushType.entries.map { finish.strokeLabel(it).substringAfter(" · ") })
            for (type in BrushType.entries) {
                val custom = BrushPreset(type,.012f,pigment.toArgbInt(),.4f,.82f,.71f,finish)
                assertEquals(custom, BrushPreset.parse(custom.encoded()))
            }
        }
    }

    private fun draw(finish: InkFinish, mode: BrushType, lift: Boolean = false,
                     radius: Float = .005f, hardness: Float = 1f): SurfacePaintBuffer {
        val ink = SurfacePaintBuffer(5000)
        val editor = InkEditor(ink,VertexPaintEngine(),{},{_,_->},{})
        editor.boardLookup = { if (it == sheet.id) sheet else null }
        editor.set(ToolOptions(finish=finish,hardness=hardness))
        for (i in -3..3) {
            val point = sheet.center + sheet.right * (i*.08f)
            editor.sample(sheet.contact(point)!!,null,eye,(point-eye).normalized(),
                radius,pigment,false,mode)
            if (lift) editor.finish()
        }
        editor.finish()
        return ink
    }

    private fun between(ink: SurfacePaintBuffer, offset: Float = 0f) =
        (-3..2).count {
            val point = sheet.center + sheet.right*((it+.5f)*.08f) + sheet.up*offset
            ink.sample(eye,(point-eye).normalized()) != null
        }

    @Test fun pressingOverSevenSparseHitsConnectsAllSixIntervalsInOneStroke() {
        for (finish in effects) for (previous in listOf(BrushType.SCATTER,BrushType.BOMB)) {
            val ink = draw(finish,finish.brushOnPick(previous))
            assertEquals(finish.title,6,between(ink))
            assertEquals(1,ink.exportActiveSnapshot().attributes.map { (it ushr 9) and 0x1fffff }.distinct().size)
        }
    }

    @Test fun aDeliberateLiftOrAnExplicitSprayDoesNotConnectSeparateDots() {
        for (finish in effects) {
            assertEquals(finish.title,0,between(draw(finish,BrushType.PRECISION,lift=true)))
            for (type in listOf(BrushType.BOMB,BrushType.SCATTER))
                assertEquals(finish.title,0,between(draw(finish,type)))
        }
    }

    @Test fun fineFireflyTrailsAndFlowerStemsHaveACoreOnBothSidesOfTheCentreLine() {
        for (finish in listOf(InkFinish.FIREFLY,InkFinish.BLOOM)) {
            val ink = draw(finish,BrushType.PRECISION,radius=.004f,hardness=.05f)
            assertEquals(finish.title,6,between(ink, .0008f))
            assertEquals(finish.title,6,between(ink,-.0008f))
        }
    }
}
