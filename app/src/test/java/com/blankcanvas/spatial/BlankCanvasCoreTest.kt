package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.battle.AiSpiritAgent
import com.blankcanvas.spatial.core.battle.BattleDifficulty
import com.blankcanvas.spatial.core.battle.BattlePhase
import com.blankcanvas.spatial.core.battle.BattleRank
import com.blankcanvas.spatial.core.battle.BattleStateMachine
import com.blankcanvas.spatial.core.battle.BattleWinner
import com.blankcanvas.spatial.core.mesh.CustomRoomLoader
import com.blankcanvas.spatial.core.mesh.MockRoomMeshSource
import com.blankcanvas.spatial.core.mesh.PaintColor
import com.blankcanvas.spatial.core.mesh.SemanticCategory
import com.blankcanvas.spatial.core.mesh.SemanticHudGroup
import com.blankcanvas.spatial.core.mesh.SubdividedMeshBuilder
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.paint.BlankCanvasPalette
import com.blankcanvas.spatial.core.paint.BrushRule
import com.blankcanvas.spatial.core.paint.BrushSize
import com.blankcanvas.spatial.core.paint.BrushType
import com.blankcanvas.spatial.core.paint.PaintOwner
import com.blankcanvas.spatial.core.paint.PaintSnapshotCodec
import com.blankcanvas.spatial.core.paint.PaintableChunk
import com.blankcanvas.spatial.core.paint.SpatialHashGrid
import com.blankcanvas.spatial.core.paint.VertexPaintEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class BlankCanvasCoreTest {

    @Test
    fun mockStudioRoomHasRichSemanticChunksAndExactBounds() {
        val chunks = MockRoomMeshSource.buildDefaultStudioRoom()
        assertEquals(11, chunks.size)

        val categories = chunks.map { it.primaryCategory }.toSet()
        assertTrue(SemanticCategory.FLOOR in categories)
        assertTrue(SemanticCategory.WALL in categories)
        assertTrue(SemanticCategory.TABLE in categories)
        assertTrue(SemanticCategory.SOFA in categories)
        assertTrue(SemanticCategory.CHAIR in categories)
        assertTrue(SemanticCategory.LAMP in categories)
        assertTrue(SemanticCategory.CABINET in categories)

        val totalVertices = chunks.sumOf { it.vertexCount }
        assertTrue("Expected high-density subdivided mesh (> 5000 vertices), got $totalVertices", totalVertices > 5000)
    }

    @Test
    fun exactTriangleAreaAndIncrementalOwnershipTransfer() {
        // 2.0m x 3.0m rectangular panel => exact area = 6.0 m²
        val data = SubdividedMeshBuilder(SemanticCategory.TABLE).apply {
            addSubdividedQuad(
                origin = Vec3f(0f, 0f, 0f),
                uAxis = Vec3f(2f, 0f, 0f),
                vAxis = Vec3f(0f, 3f, 0f),
                stepMeters = 0.25f,
            )
        }.build("test_table", "Test Table")

        val chunk = PaintableChunk(data)
        assertEquals(6.0f, chunk.totalArea, 1e-3f)
        assertEquals(0f, chunk.playerArea, 1e-4f)
        assertEquals(0f, chunk.aiArea, 1e-4f)

        // Paint whole chunk for Player
        chunk.paintWholeChunk(PaintColor.fromArgb(BlankCanvasPalette.ELECTRIC_CYAN), PaintOwner.PLAYER)
        assertEquals(6.0f, chunk.playerArea, 1e-3f)
        assertEquals(0f, chunk.aiArea, 1e-4f)
        assertEquals(6.0f, chunk.getPlayerAreaForGroup(SemanticHudGroup.TABLE), 1e-3f)

        // Overwrite whole chunk for AI -> Player area must drop back to 0
        chunk.paintWholeChunk(PaintColor.fromArgb(BlankCanvasPalette.NEON_MAGENTA), PaintOwner.AI)
        assertEquals(0f, chunk.playerArea, 1e-3f)
        assertEquals(6.0f, chunk.aiArea, 1e-3f)

        // Bleach reset restores zero painted area
        chunk.resetToWhite()
        assertEquals(0f, chunk.playerArea, 1e-4f)
        assertEquals(0f, chunk.aiArea, 1e-4f)
    }

    @Test
    fun spatialHashGridMatchesBruteForceRadiusQuery() {
        val data = SubdividedMeshBuilder(SemanticCategory.WALL).apply {
            addSubdividedQuad(
                origin = Vec3f(-2f, 0f, -2f),
                uAxis = Vec3f(4f, 0f, 0f),
                vAxis = Vec3f(0f, 2.5f, 0f),
                stepMeters = 0.10f,
            )
        }.build("wall", "Wall")

        val grid = SpatialHashGrid(0.20f).apply { buildFromPositions(data.positions) }
        val center = Vec3f(0.35f, 1.15f, -2.0f)
        val radius = 0.33f

        val hashHits = mutableListOf<Int>()
        grid.queryRadius(center, radius, data.positions, hashHits)

        val bruteHits = mutableSetOf<Int>()
        for (v in 0 until data.vertexCount) {
            val base = v * 3
            val p = Vec3f(data.positions[base], data.positions[base + 1], data.positions[base + 2])
            if (p.distanceSquaredTo(center) <= radius * radius) {
                bruteHits.add(v)
            }
        }

        assertEquals(bruteHits, hashHits.toSet())
        assertTrue(hashHits.isNotEmpty())
    }

    @Test
    fun semanticOneClickFillAndRaycastAndSnapshotRoundTrip() {
        val engine = VertexPaintEngine(Random(7))
        MockRoomMeshSource.buildDefaultStudioRoom().forEach { engine.upsertChunk(it) }

        // Raycast straight ahead from eye height should hit the front desk or front wall
        val hit = engine.raycast(Vec3f(0f, 1.4f, 0f), Vec3f(0f, -0.35f, -1f))
        assertNotNull(hit)
        assertEquals(SemanticCategory.TABLE, hit!!.semanticCategory)

        // Semantic one-click fill paints all TABLE vertices and leaves FLOOR at 0%
        val yellow = PaintColor.fromArgb(BlankCanvasPalette.CANARY_YELLOW)
        val filled = engine.paintAllBySemantic(SemanticCategory.TABLE, yellow, PaintOwner.PLAYER)
        assertTrue(filled > 100)

        val stats = engine.areaStats.value
        val tableStat = stats.semanticStats.first { it.group == SemanticHudGroup.TABLE }
        val floorStat = stats.semanticStats.first { it.group == SemanticHudGroup.FLOOR }
        assertEquals(100f, tableStat.playerPercent, 0.5f)
        assertEquals(0f, floorStat.playerPercent, 0.01f)

        // Export JSON snapshot, bleach room, decode JSON, and verify exact restoration
        val snap = engine.exportSnapshot("snap_unit", "Desk Yellow Test", 1700000000000L)
        val encodedJson = PaintSnapshotCodec.encode(snap)
        val decoded = PaintSnapshotCodec.decode(encodedJson)

        engine.resetAllToWhite()
        assertEquals(0f, engine.areaStats.value.playerAreaSqm, 1e-4f)

        val restoredChunks = engine.restoreSnapshot(decoded)
        assertEquals(1, restoredChunks)
        val restoredTable = engine.areaStats.value.semanticStats.first { it.group == SemanticHudGroup.TABLE }
        assertEquals(100f, restoredTable.playerPercent, 0.5f)
    }

    @Test
    fun customBrushRuleExtensionWorks() {
        val engine = VertexPaintEngine(Random(12))
        val data = SubdividedMeshBuilder(SemanticCategory.FLOOR).apply {
            addSubdividedQuad(Vec3f(-1f, 0f, 1f), Vec3f(2f, 0f, 0f), Vec3f(0f, 0f, -2f), 0.10f)
        }.build("floor", "Floor")
        engine.upsertChunk(data)

        // Register a custom ring-stamp BrushRule (only paints vertices in outer ring 50%..100%)
        val ringRule = BrushRule { impact, vertex, radius, _ ->
            val d = (vertex - impact).length()
            if (d in (radius * 0.5f)..radius) 1.0f else 0f
        }
        engine.registerBrushRule(BrushType.PRECISION, ringRule)

        val modified = engine.paintAtPoint(
            impactPos = Vec3f(0f, 0f, 0f),
            brushSize = BrushSize.LARGE,
            brushType = BrushType.PRECISION,
            color = PaintColor.fromArgb(BlankCanvasPalette.MINT_EMERALD),
            owner = PaintOwner.PLAYER,
        )
        assertTrue(modified > 0)
        assertTrue(engine.areaStats.value.playerAreaSqm > 0f)
    }

    @Test
    fun customRoomLoaderParsesJsonAndObjWithSemanticGroups() {
        val json = """
            {
              "roomName": "Test",
              "subdivisionStep": 0.2,
              "boxes": [
                { "id": "desk1", "label": "TABLE", "center": [0, 0.5, -1], "size": [1.0, 0.1, 0.6] }
              ]
            }
        """.trimIndent()
        val jsonChunks = CustomRoomLoader.parseRoomJson(json)
        assertEquals(1, jsonChunks.size)
        assertEquals(SemanticCategory.TABLE, jsonChunks.first().primaryCategory)

        val obj = """
            o studio_wall
            v 0 0 0
            v 2 0 0
            v 2 2 0
            v 0 2 0
            f 1 2 3 4
        """.trimIndent()
        val objChunks = CustomRoomLoader.parseObjMesh(obj, maxEdgeLength = 0.5f)
        assertEquals(1, objChunks.size)
        assertEquals(SemanticCategory.WALL, objChunks.first().primaryCategory)
        // Automatic triangle subdivision should produce many more than 4 vertices
        assertTrue(objChunks.first().vertexCount > 16)
    }

    @Test
    fun battleStateMachineAndAiSpiritThreeHitBurst() {
        val engine = VertexPaintEngine(Random(99))
        MockRoomMeshSource.buildDefaultStudioRoom().forEach { engine.upsertChunk(it) }

        val sm = BattleStateMachine(durationSeconds = 90f)
        sm.setDifficulty(BattleDifficulty.STANDARD)
        sm.startBattle()
        assertEquals(BattlePhase.ACTIVE, sm.state.value.phase)

        // Test 3-hit Paint Burst on AI Spirit
        val spirit = AiSpiritAgent("spirit_1", "精灵 #1", Vec3f(0f, 1.0f, -1.5f))
        assertFalse(spirit.registerPlayerHit())
        assertEquals(1, spirit.hitCount)
        assertFalse(spirit.registerPlayerHit())
        assertEquals(2, spirit.hitCount)
        assertTrue(spirit.registerPlayerHit()) // 3rd hit triggers burst!
        assertTrue(spirit.isStunned)
        assertEquals(AiSpiritAgent.STUN_DURATION_SEC, spirit.stunRemainingSec, 1e-4f)
        sm.recordSpiritBurst()

        // While stunned, spirit cannot paint
        assertEquals(null, spirit.update(1.0f, BattleDifficulty.INSANE, { Vec3f.ZERO }, Random(1)))
        assertTrue(spirit.isStunned)
        // After 3 seconds total, spirit recovers
        spirit.update(2.2f, BattleDifficulty.INSANE, { Vec3f.ZERO }, Random(1))
        assertFalse(spirit.isStunned)

        // Give player strong territory advantage & finish 90s timer
        engine.paintAllBySemantic(
            SemanticCategory.WALL,
            PaintColor.fromArgb(BlankCanvasPalette.ELECTRIC_CYAN),
            PaintOwner.PLAYER,
        )
        val result = sm.tick(90.5f, engine.areaStats.value)
        assertNotNull(result)
        assertEquals(BattlePhase.FINISHED, sm.state.value.phase)
        assertEquals(BattleWinner.PLAYER, result!!.winner)
        assertEquals(BattleRank.S, result.rank)
        assertEquals(1, result.spiritBurstsTriggered)
    }
}
