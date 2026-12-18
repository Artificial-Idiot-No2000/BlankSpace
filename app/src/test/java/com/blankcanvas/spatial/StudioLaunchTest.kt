package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.*
import com.blankcanvas.spatial.core.paint.*
import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.battle.*
import org.junit.Test
import org.junit.Assert.*
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class StudioLaunchTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun emulatedHoverDoesNotLockTheCanvasWhenThePanelMovesWithoutAnExit() {
        val hover = UiHoverState()
        hover.update("dock",true,1000L)
        assertTrue(hover.blocks(true,1250L))
        hover.update("dock",true,1290L)
        assertTrue(hover.blocks(true,1530L))
        assertFalse(hover.blocks(true,1700L))
        assertTrue(hover.blocks(false,1700L))
        hover.update("rail",true,1720L)
        hover.update("dock",false,1750L)
        assertTrue(hover.blocks(true,1790L))
        hover.update("rail",false,1800L)
        assertFalse(hover.blocks(false,1800L))
        hover.update("sheet",true,1810L)
        hover.clear()
        assertFalse(hover.blocks(true,1820L))
    }

    @Test fun panelPlaneBlocksTheDockButDoesNotSwallowNearbyStrokes() {
        val eye = Vec3f(0f,.32f,.86f)
        fun test(end: Vec3f) = DockPlane.covers(eye,end,.24f,.022f)
        assertTrue(test(Vec3f(0f,-.32f,-.86f)))
        assertTrue(test(Vec3f(.43f,-.29f,-.86f)))
        assertFalse(test(Vec3f(.5f,-.32f,-.86f)))
        assertFalse(test(Vec3f(.02f,-.24f,-.86f)))
        assertFalse(test(Vec3f(0f,.16f,.43f))) // the object is in front of the attachment
        assertFalse(test(Vec3f(0f,.12f,.86f)))
        assertFalse(test(Vec3f(Float.NaN,-.32f,-.86f)))
        assertTrue(DockPlane.covers(Vec3f(.01f,.12f,.47f),Vec3f(-.02f,-.24f,-.94f),.22f,.02f))
    }

    @Test fun panelGuardChecksThePreviousRayOnlyAndAllowsNewAimAtAnyDepth() {
        val eye = Vec3f(.12f,1.64f,-.4f)
        val active = Vec3f(0f,0f,-1f)
        val start = eye + Vec3f(-.05f,-.1f,-.8f)
        val panel = PanelContact(start, active)
        val wall = eye + (start-eye)*4f
        val newAim = Vec3f(.2f,0f,-.96f)
        assertTrue(panel.overlaps(eye, wall, start, newAim))
        assertFalse(panel.overlaps(eye, wall+Vec3f(.3f,0f,0f), start, newAim))
        assertTrue(panel.overlaps(eye, wall, null, active))
        assertFalse(panel.overlaps(eye, wall, null, newAim))
        assertFalse(panel.overlaps(eye, wall, Vec3f(Float.NaN,0f,0f), newAim))
    }

    @Test fun panelStartKeepsTapsAndNearbyMotionButRejectsADisplacedFirstDot() {
        val eye = Vec3f.ZERO
        val previous = Vec3f(-.09f,-.13f,-1f)
        val first = Vec3f(-.24f,.04f,-1f)
        assertFalse(PanelContact.confirm(eye,previous,first))
        assertFalse(PanelContact.confirm(eye,previous*4f,first*4f))
        assertTrue(PanelContact.confirm(eye,previous,null))
        assertTrue(PanelContact.confirm(eye,previous,previous))
        assertTrue(PanelContact.confirm(eye,previous,previous*3f))
        assertTrue(PanelContact.confirm(eye,previous,previous+Vec3f(.023f,.024f,0f)))
    }

    @Test fun measuredObjectCursorIsKeptOnlyUntilTheHeadOrHandMoves() {
        val sample = ObjectCursor()
        val eye = Vec3f.ZERO
        val model = Vec3f(.22f,-.2f,-.38f)
        val aim = Vec3f(0f,0f,-1f)
        val lamp = Vec3f(.01f,.1f,-3.6f)
        fun set() = sample.remember(lamp,eye,model,aim)
        set()
        assertEquals(lamp,sample.point(eye,model,aim))
        assertNull(sample.point(eye,model,Vec3f(.0001f,0f,-1f)))
        assertNull(sample.point(eye,model,aim))
        set()
        assertNull(sample.point(Vec3f(.001f,0f,0f),model,aim))
        set()
        assertNull(sample.point(eye,Vec3f(.221f,-.2f,-.38f),aim))
        set()
        sample.clear()
        assertNull(sample.point(eye,model,aim))
    }

    @Test fun resultOwnsTheDockUntilDismissedAndStaleMatchReleasesAreIgnored() {
        val playing = BattlePhase.ACTIVE
        val finished = BattlePhase.FINISHED
        assertTrue(InputGuardLogic.canOpenDockMenu(playing, playing, false))
        assertFalse(InputGuardLogic.canOpenDockMenu(playing, finished, false))
        assertFalse(InputGuardLogic.canOpenDockMenu(finished, finished, true))
        assertFalse(InputGuardLogic.canOpenDockMenu(BattlePhase.IDLE, BattlePhase.IDLE, true))
        assertTrue(InputGuardLogic.canOpenDockMenu(finished, finished, false))
        assertTrue(InputGuardLogic.canOpenDockMenu(BattlePhase.IDLE, BattlePhase.IDLE, false))
    }

    @Test fun tourRequiresActionsAndCanResumeAfterLockingAgain() {
        val t=StudioTour()
        t.launch(false,false,null,0,true)
        assertTrue(t.overlay)
        t.enter(true,false)
        t.event(Lesson.COLOR)
        assertEquals(Lesson.LOCK,t.state.value.lesson)
        t.event(Lesson.LOCK)
        t.event(Lesson.DRAW)
        t.leave()
        assertNull(t.state.value.lesson)
        val again=StudioTour()
        again.launch(true,false,t.state.value.resume?.name,t.state.value.passed,true)
        again.enter(true,false)
        again.event(Lesson.LOCK)
        assertEquals(Lesson.UNDO,again.state.value.lesson)
        Lesson.entries.drop(2).forEach { again.event(it) }
        assertEquals(10,again.state.value.completedCount)
        again.next()
        assertTrue(again.state.value.completed)
    }

    @Test fun enteringFreelyNeverDiscardsPausedLesson() {
        val t=StudioTour()
        t.launch(true,false,"COLOR",15,true)
        t.enter(false,true)
        assertNull(t.state.value.lesson)
        assertEquals(Lesson.COLOR,t.state.value.resume)
        t.enter(true,true)
        assertEquals(Lesson.COLOR,t.state.value.lesson)
        t.event(Lesson.COLOR)
        t.leave()
        assertEquals(Lesson.WIDTH,t.state.value.resume)
        val repeat=StudioTour()
        repeat.launch(true,true,null,1023,true)
        repeat.replay()
        repeat.enter(true,true)
        assertEquals(1,repeat.state.value.passed)
    }

    @Test fun returningHeadsetUsersChooseTheirRoomEvenWithoutTheAnimation() {
        for (motion in listOf(false, true)) for (resume in listOf(null, "COLOR")) {
            val t = StudioTour()
            t.launch(true, true, resume, 1023, motion, chooseRoom = true)
            assertTrue(t.overlay)
            assertFalse(t.state.value.quick)
            assertEquals(resume, t.state.value.resume?.name)
            t.enter(false, false)
            assertFalse(t.overlay)
            assertEquals(resume, t.state.value.resume?.name)
        }
        val desktop = StudioTour()
        desktop.launch(true, false, null, 0, true)
        assertTrue(desktop.state.value.quick)
    }

    @Test fun skippingDoesNotClaimAPracticeResult() {
        val t=StudioTour()
        t.launch(true,false,null,0,false)
        assertFalse(t.overlay)
        t.replay()
        t.enter(true,true,true)
        t.next()
        t.back(true)
        assertEquals(Lesson.DRAW,t.state.value.lesson)
        repeat(11) {t.next()}
        assertFalse(t.state.value.completed)
        assertEquals(1,t.state.value.passed)
    }

    @Test fun isolatedObjectsWithOneSourceStaySeparate() {
        val engine=VertexPaintEngine()
        val part=engine.upsertChunk(SubdividedMeshBuilder(SemanticCategory.TABLE).apply {
            for (x in listOf(0f,2f)) addSubdividedQuad(Vec3f(x,1f,-2f),Vec3f(.25f,0f,0f),Vec3f(0f,.25f,0f),.12f)
        }.build("one","test"))
        val hit=engine.raycast(Vec3f(2.1f,1.1f,0f),Vec3f(0f,0f,-1f))!!
        assertTrue(hit.faceIndex>=0)
        val old=part.getVertexColorArgb(0)
        val red=PaintColor(1f,0f,0f)
        assertNotNull(engine.previewFill(hit,red))
        assertEquals(part.vertexCount/2,engine.paintSemanticAtHit(part.id,hit.semanticCategory,red,PaintOwner.PLAYER,hit.faceIndex))
        assertEquals(old,part.getVertexColorArgb(0))
        assertEquals(red.toArgbInt(),part.getVertexColorArgb(part.vertexCount-1))
        assertEquals(0,engine.paintSemanticAtHit(part.id,hit.semanticCategory,red,PaintOwner.PLAYER,hit.faceIndex))
    }

    @Test fun faceSemanticsAndPickingUseSameVote() {
        val engine=VertexPaintEngine()
        repeat(3) { start ->
            val chair=SemanticCategory.CHAIR
            val desk=SemanticCategory.TABLE
            val part=engine.upsertChunk(SpatialMeshChunkData("test","label",
                floatArrayOf(0f,0f,-2f,1f,0f,-2f,0f,1f,-2f),floatArrayOf(0f,0f,1f,0f,0f,1f,0f,0f,1f),
                IntArray(3) {(start+it)%3},arrayOf(chair,desk,desk),desk,IntArray(0),false,"test"))
            val hit=engine.raycast(Vec3f(.25f,.25f,0f),Vec3f(0f,0f,-1f))!!
            assertEquals(desk,hit.semanticCategory)
            assertEquals(part.faceCategory(0),hit.semanticCategory)
        }
    }

    @Test fun presetsAndWorksKeepLocksAndToolsAcrossBothFormats() {
        val erase=BrushPreset(BrushType.PRECISION,.01f,-1,1f,1f,.2f,InkFinish.INK,true)
        assertTrue(BrushPreset.parse(erase.encoded())!!.eraser)
        assertFalse(BrushPreset.parse(erase.encoded().split("|").take(7).joinToString("|"))!!.eraser)
        val setup=WorkSetup(5,1,listOf("天空","河流","小屋"),erase.encoded())
        val work=PaintSnapshot("test","study",1,0f,0f,0f, emptyList(),setup=setup)
        val store=PaintSnapshotStorage(folder.newFolder())
        store.save(work)
        assertEquals(setup,store.load("test").setup)
        assertEquals(setup,PaintSnapshotCodec.decode(PaintSnapshotCodec.encode(work)).setup)
        store.save(work.copy(id="old",setup=WorkSetup()))
        assertEquals(WorkSetup(),store.load("old").setup)
    }

    @Test fun dailyDoesNotLeakIntoNormalStartAndBestIsPerRules() {
        val game=BattleStateMachine()
        val goal=DailyGoal.current(7)
        game.configure(RoundOptions(goal.kind,challenge=goal.day),90)
        game.startBattle()
        game.stopBattle()
        game.setDifficulty(BattleDifficulty.EASY)
        game.startBattle()
        repeat(goal.count){game.hit(3)}
        val result=game.tick(90f,PaintAreaStats())!!
        assertNull(result.options.challenge)
        assertFalse(goal.met(result.copy(options=RoundOptions(goal.kind,challenge=goal.day))))
        val book=MatchBook().add(result)
        assertEquals(0,book.challenges)
        assertEquals(result.score.points,book.bestFor(game.state.value))
        assertNull(book.bestFor(game.state.value.copy(totalDurationSeconds=180f)))
        assertNull(book.bestFor(game.state.value.copy(difficulty=BattleDifficulty.STANDARD)))
        assertEquals(book,MatchBook.read(book.encode()))
        assertEquals(3,MatchBook.read("v1|3|1|0|1|33|60|0|-1|0|胜负平").games)
    }
}
