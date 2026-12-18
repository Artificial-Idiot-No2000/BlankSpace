package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.DockPlane
import com.blankcanvas.spatial.core.InputGuardLogic
import com.blankcanvas.spatial.core.UiHoverState
import com.blankcanvas.spatial.core.gun.*
import com.blankcanvas.spatial.core.mesh.SemanticCategory
import com.blankcanvas.spatial.core.mesh.SpatialMeshChunkData
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.paint.VertexPaintEngine
import com.blankcanvas.spatial.core.palette.PaletteLayout
import com.blankcanvas.spatial.core.palette.TrayContact
import org.junit.Assert.*
import org.junit.Test

/** Direct panel contacts and true hover are separate lifetimes. The
 * coordinator's press/release grace is additional to these observations. */
class PanelTouchTest {
    private val dock = "hud_bottom_dock"
    private val menu = "toolbox_window"

    @Test fun aTapAndPressedMovesDoNotRequireAPassiveExitEvent() {
        val ui = UiHoverState()
        for (panel in listOf(dock,menu,"hand_palette")) {
            ui.press(panel,1000)
            ui.press(panel,1050) // Pressed motion is a continuation of the tap.
            assertTrue(ui.blocks(false,2100))
            ui.release(panel,emulator=false,stillPressed=false)
            assertFalse(ui.blocks(false,3000))
        }
    }

    @Test fun releaseCannotOverrideHoverOrASecondContact() {
        val ui = UiHoverState()
        ui.update(dock,true,1000)
        ui.press(dock,1100)
        ui.release(dock,false,false)
        assertTrue(ui.blocks(false,6000))
        ui.press(menu,6100)
        ui.update(dock,false,6200)
        assertTrue(ui.blocks(false,7000))
        ui.release(menu,false,true)
        assertTrue(ui.blocks(false,8000))
        ui.release(menu,false,false)
        assertFalse(ui.blocks(false,9000))
    }

    @Test fun movingOrDismissingOnePanelLeavesOtherClaimsAndEmulatorGraceIntact() {
        val ui = UiHoverState()
        ui.press(menu,1000)
        ui.press(dock,1100)
        ui.update(dock,false,1120)
        assertTrue(ui.blocks(false,1500))
        ui.clear()
        assertFalse(ui.blocks(false,1550))
        ui.update(dock,true,1800)
        ui.press(dock,1900)
        assertTrue(ui.blocks(true,2220))
        assertFalse(ui.blocks(true,2221))
        assertTrue(ui.blocks(false,2221))
        ui.release(dock,true,false)
        assertFalse(ui.blocks(false,2230))
    }

    @Test fun aHeldControllerCannotShootOnReleaseOrOnTheFarSideOfAPanel() {
        val ui = UiHoverState()
        val gate = ControllerTriggerGate()
        assertFalse(gate.sample(false,false))
        assertTrue(gate.sample(false,true))
        ui.press(dock,2000)
        fun evaluate(held: Boolean, previous: Boolean, suppressed: Boolean) =
            InputGuardLogic.evaluateTriggerSprayAllowed(false,true,held,previous,
                ui.blocks(false,3000),suppressed,120,1000)
        val down = evaluate(true,false,false)
        assertEquals(false to true,down)
        ui.release(dock,false,false)
        assertEquals(false to true,evaluate(true,true,down.second))
        assertFalse(InputGuardLogic.shortTap(true,false,down.second,false,90,1000))
        assertEquals(false to false,evaluate(false,true,down.second))
        assertEquals(false to false,evaluate(true,false,false))
        assertEquals(true to false,evaluate(true,true,false))
        assertFalse(gate.sample(true,true)) // A new controller still needs its own UP.
        assertFalse(gate.sample(true,false))
        assertTrue(gate.sample(true,true))
    }

    private val axis = Vec3f(0f,0f,-1f)
    private fun hand(z: Float, closed: Boolean): GunHand {
        val origin = Vec3f(.21f,.34f,z)
        val width = .065f
        val side = Vec3f.UP.cross(axis)
        fun p(a: Float,h: Float,s: Float=0f) = origin+(axis*a+Vec3f.UP*h+side*s)*width
        fun curled(h: Float) = Digit(p(0f,h),p(.51f,h,.15f),p(.06f,h,.48f))
        val height = if (closed) .18f else .86f
        return GunHand(Digit(origin,p(.56f,0f),p(1.16f,0f)),curled(-.32f),curled(-.66f),
            curled(-1f),p(.25f,height,.13f),p(.02f,height-.21f,.14f))
    }
    private fun wall(z: Float): VertexPaintEngine {
        val category = SemanticCategory.WALL
        val triangle = SpatialMeshChunkData("wall","wall",floatArrayOf(0f,0f,z,1f,0f,z,0f,1f,z),
            floatArrayOf(0f,0f,1f,0f,0f,1f,0f,0f,1f),intArrayOf(0,1,2),Array(3) { category },category)
        return VertexPaintEngine().also { it.upsertChunk(triangle) }
    }

    @Test fun aFingerOrPenNeedsAFreshApproachAfterThePanelAndCanThenPaint() {
        val target = -.55f
        val room = wall(target)
        for (tool in listOf(HandTool.FINGER, HandTool.PEN)) {
            val ui = UiHoverState()
            val painter = HandPainter()
            fun sample(ms: Long, gap: Float): HandBarrel? {
                if (ui.blocks(false,ms)) { painter.clear(); return null }
                val z = target + gap + (tool.reach - FINGER_DEPTH) + 1.16f*.065f
                return painter.track(hand(z,true),ms,tool,false,false) { o,d,max ->
                    room.raycast(o,d,max)?.distance
                }
            }
            assertNull(sample(1000,.04f))
            assertFalse(sample(1080,.04f)!!.firing)
            assertFalse(sample(1110,.005f)!!.firing)
            assertTrue(sample(1140,.005f)!!.firing)
            ui.press(dock,1150)
            assertNull(sample(1160,.005f))
            ui.release(dock,false,false)
            // Wait past both the 320 ms press and 260 ms release grace.
            assertNull(sample(1700,.005f))
            assertFalse(sample(1780,.005f)!!.firing)
            assertFalse(sample(1810,.005f)!!.firing)
            assertFalse(sample(1840,.04f)!!.firing)
            assertFalse(sample(1870,.005f)!!.firing)
            assertTrue(sample(1900,.005f)!!.firing)
        }
    }

    @Test fun theFingerDoesNotReachADistantWallAndTheAimedGunStillCan() {
        val room = wall(-2f)
        val painter = HandPainter()
        fun sample(ms: Long, tool: HandTool, closed: Boolean) =
            painter.track(hand(-.35f,closed),ms,tool,false,false) { o,d,max ->
                room.raycast(o,d,max)?.distance
            }
        assertNull(sample(1000,HandTool.FINGER,false))
        assertFalse(sample(1080,HandTool.FINGER,false)!!.firing)
        assertFalse(sample(1110,HandTool.FINGER,true)!!.firing)
        assertFalse(sample(1140,HandTool.FINGER,true)!!.firing)
        painter.clear()
        assertNull(sample(1700,HandTool.GUN,false))
        assertFalse(sample(1780,HandTool.GUN,false)!!.firing)
        assertFalse(sample(1810,HandTool.GUN,true)!!.firing)
        val pose = sample(1840,HandTool.GUN,true)!!
        assertTrue(pose.firing)
        assertNotNull(room.raycast(pose.origin,pose.direction))
    }

    @Test fun directPaletteContactAndDockOcclusionStillTakePriority() {
        val tray = TrayContact()
        assertNull(tray.update(1,.04f,1000))
        assertNull(tray.update(1,.008f,1020))
        assertEquals(1,tray.update(1,.008f,1040))
        assertNull(tray.update(1,.008f,1070))
        tray.clear()
        assertNull(tray.update(1,.008f,1100))
        assertNull(tray.update(PaletteLayout.BACKING,.04f,1130))
        assertNull(tray.update(PaletteLayout.BACKING,.008f,1160))
        val origin = Vec3f(0f,0f,.11f)
        assertTrue(DockPlane.covers(origin,Vec3f(0f,0f,-.002f),.27f,.025f))
        assertFalse(DockPlane.covers(origin,Vec3f(0f,0f,.009f),.27f,.025f))
        assertFalse(DockPlane.covers(origin,Vec3f(.30f,0f,-.002f),.27f,.025f))
    }
}
