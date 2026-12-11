package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.InputGuardLogic
import com.blankcanvas.spatial.core.battle.AiSpiritAgent
import com.blankcanvas.spatial.core.battle.BattleDifficulty
import com.blankcanvas.spatial.core.battle.BattlePhase
import com.blankcanvas.spatial.core.battle.BattleRank
import com.blankcanvas.spatial.core.battle.BattleStateMachine
import com.blankcanvas.spatial.core.battle.BattleWinner
import com.blankcanvas.spatial.core.mesh.CustomRoomLoader
import com.blankcanvas.spatial.core.mesh.GazeScanSimulator
import com.blankcanvas.spatial.core.mesh.MockRoomMeshSource
import com.blankcanvas.spatial.core.mesh.PaintColor
import com.blankcanvas.spatial.core.mesh.ProceduralStyleTextures
import com.blankcanvas.spatial.core.mesh.ScanGuideTracker
import com.blankcanvas.spatial.core.mesh.ScanPhase
import com.blankcanvas.spatial.core.mesh.SemanticCategory
import com.blankcanvas.spatial.core.mesh.SemanticHudGroup
import com.blankcanvas.spatial.core.mesh.SpatialTileSplitter
import com.blankcanvas.spatial.core.mesh.SubdividedMeshBuilder
import com.blankcanvas.spatial.core.mesh.SurfaceZone
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.mesh.WhiteOutlineRenderer
import com.blankcanvas.spatial.core.mesh.WorldVisualStyle
import com.blankcanvas.spatial.core.paint.BlankCanvasPalette
import com.blankcanvas.spatial.core.paint.BrushRule
import com.blankcanvas.spatial.core.paint.BrushSize
import com.blankcanvas.spatial.core.paint.BrushSizeRange
import com.blankcanvas.spatial.core.paint.BrushType
import com.blankcanvas.spatial.core.paint.CreativeTimelineGraph
import com.blankcanvas.spatial.core.paint.PaintAreaStats
import com.blankcanvas.spatial.core.paint.PaintOwner
import com.blankcanvas.spatial.core.paint.PaintSnapshotCodec
import com.blankcanvas.spatial.core.paint.PaintableChunk
import com.blankcanvas.spatial.core.paint.SpatialHashGrid
import com.blankcanvas.spatial.core.paint.SurfacePaintBuffer
import com.blankcanvas.spatial.core.paint.SurfacePaintSnapshot
import com.blankcanvas.spatial.core.paint.SurfaceProbeFn
import com.blankcanvas.spatial.core.paint.SurfaceProbeHit
import com.blankcanvas.spatial.core.paint.VertexPaintEngine
import com.blankcanvas.spatial.core.palette.SpatialPalette3D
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

    @Test
    fun surfacePaintBufferPrecisionRibbonOrganicSplatCeilingFlipAndEraser() {
        val buf = SurfacePaintBuffer(maxTriangles = 1024, random = Random(42))
        val cyan = PaintColor.fromArgb(BlankCanvasPalette.ELECTRIC_CYAN)
        val eye = Vec3f(0f, 1.5f, 0f)

        // 1. Ceiling stroke with upward raw normal (+Y) must flip downward toward eye (-Y)
        val ceilingHit1 = Vec3f(0f, 2.8f, -1.0f)
        val ceilingHit2 = Vec3f(0.08f, 2.8f, -1.0f)
        val tris1 = buf.addPrecisionStroke(
            hitPos = ceilingHit1,
            rawNormal = Vec3f(0f, 1f, 0f),
            radiusMeters = BrushSize.SMALL.fineStrokeRadiusMeters,
            color = cyan,
            owner = PaintOwner.PLAYER,
            semanticCategory = SemanticCategory.CEILING,
            viewOrigin = eye,
            nowMs = 1000L,
        )
        assertEquals(10, tris1) // 10-gon cap
        // First triangle center vertex Y should be slightly BELOW 2.8f (lifted toward eye at y=1.5f)
        assertTrue("Ceiling paint should offset toward viewer (< 2.8f), got ${buf.positions[1]}", buf.positions[1] < 2.8f)

        // Continuous drag within 180ms should connect a ribbon quad (+2 tris) + 10-gon cap = 12 tris
        val tris2 = buf.addPrecisionStroke(
            hitPos = ceilingHit2,
            rawNormal = Vec3f(0f, 1f, 0f),
            radiusMeters = BrushSize.SMALL.fineStrokeRadiusMeters,
            color = cyan,
            owner = PaintOwner.PLAYER,
            semanticCategory = SemanticCategory.CEILING,
            viewOrigin = eye,
            nowMs = 1050L,
        )
        assertEquals(12, tris2)
        assertTrue(buf.playerFineAreaSqm > 0f)

        // 2. Splatoon organic splat adds 14 main lobes + 3*7 satellite drop triangles = 35 tris
        val splatTris = buf.addOrganicSplat(
            hitPos = Vec3f(0f, 1.4f, -2.0f),
            rawNormal = Vec3f(0f, 0f, 1f),
            radiusMeters = BrushSize.MEDIUM.fineStrokeRadiusMeters,
            color = cyan,
            owner = PaintOwner.PLAYER,
            semanticCategory = SemanticCategory.WALL,
            viewOrigin = eye,
            includeSatelliteDrops = true,
        )
        assertEquals(35, splatTris)
        assertEquals(10 + 12 + 35, buf.activeTriangleCount)

        // 3. Sync fine coverage into VertexPaintEngine and verify stats reflect fine strokes
        val engine = VertexPaintEngine(Random(7))
        MockRoomMeshSource.buildDefaultStudioRoom().forEach { engine.upsertChunk(it) }
        engine.syncFineSurfaceCoverage(buf)
        assertTrue(engine.areaStats.value.playerAreaSqm > 0f)

        // 4. Erase at ceiling stroke collapses those triangles offscreen & reduces active count
        val erased = buf.eraseAt(ceilingHit1, 0.15f)
        assertTrue("Expected ceiling stroke triangles to be erased", erased >= 10)
        assertTrue(buf.activeTriangleCount < 10 + 12 + 35)

        // 5. Clear resets everything back to zero
        buf.clearAll()
        assertEquals(0, buf.activeTriangleCount)
        assertEquals(0f, buf.playerFineAreaSqm, 1e-5f)
    }

    @Test
    fun continuousBrushSliderRangeAndRichPaletteMixerWork() {
        // 1. Quadratic perceptual slider round-trip across 4mm .. 12cm
        assertEquals(BrushSizeRange.MIN_RADIUS_METERS, BrushSizeRange.sliderToRadius(0f), 1e-5f)
        assertEquals(BrushSizeRange.MAX_RADIUS_METERS, BrushSizeRange.sliderToRadius(1f), 1e-5f)
        assertEquals("4mm", BrushSizeRange.formatLabel(0.004f))
        assertEquals("2.5cm", BrushSizeRange.formatLabel(0.025f))

        for (t in listOf(0f, 0.2f, 0.5f, 0.8f, 1f)) {
            val r = BrushSizeRange.sliderToRadius(t)
            assertEquals(t, BrushSizeRange.radiusToSlider(r), 1e-4f)
        }
        // Perceptual curve gives more slider travel to fine strokes (midpoint t=0.5 < linear midpoint)
        assertTrue(BrushSizeRange.sliderToRadius(0.5f) < 0.040f)

        // 2. 24 curated studio swatches (23 colors + 1 eraser)
        assertEquals(24, BlankCanvasPalette.swatches.size)
        assertEquals(1, BlankCanvasPalette.swatches.count { it.isEraser })

        // 3. HSV Hue + Tone mixer produces vivid pure red at hue=0, tone=0.5 and dark/pastel extremes
        val vividRed = BlankCanvasPalette.customFromHueAndTone(0f, 0.5f)
        assertEquals(0xFFFF0000.toInt(), vividRed.argb)
        val darkRed = BlankCanvasPalette.customFromHueAndTone(0f, 0.0f)
        val pastelRed = BlankCanvasPalette.customFromHueAndTone(0f, 1.0f)
        assertTrue((darkRed.argb and 0xFF0000) < (vividRed.argb and 0xFF0000))
        assertTrue((pastelRed.argb and 0xFF) > (vividRed.argb and 0xFF))
    }

    @Test
    fun surfaceConformingEdgeClampingPreventsOverhangAndWallPenetration() {
        val engine = VertexPaintEngine(Random(11))
        // Floating tabletop: x in [0.0, 1.0], z in [-1.0, 0.0], y = 0.8m
        val table = SubdividedMeshBuilder(SemanticCategory.TABLE).apply {
            addSubdividedQuad(
                origin = Vec3f(0f, 0.8f, 0f),
                uAxis = Vec3f(1f, 0f, 0f),
                vAxis = Vec3f(0f, 0f, -1f),
                stepMeters = 0.25f,
            )
        }.build("floating_table", "Table")
        // Perpendicular wall rising at x = 0.0 (concave corner with the tabletop)
        val wall = SubdividedMeshBuilder(SemanticCategory.WALL).apply {
            addSubdividedQuad(
                origin = Vec3f(0f, 0.8f, 0f),
                uAxis = Vec3f(0f, 0f, -1f),
                vAxis = Vec3f(0f, 1.0f, 0f),
                stepMeters = 0.25f,
            )
        }.build("corner_wall", "Wall")
        engine.upsertChunk(table)
        engine.upsertChunk(wall)

        val probe = SurfaceProbeFn { origin, dir, maxDist ->
            engine.raycast(origin, dir, maxDistance = maxDist, minDistance = 0.001f)?.let {
                SurfaceProbeHit(it.position, it.normal)
            }
        }
        val buf = SurfacePaintBuffer(maxTriangles = 512, random = Random(3))
        val cyan = PaintColor.fromArgb(BlankCanvasPalette.ELECTRIC_CYAN)
        val eye = Vec3f(0.5f, 1.6f, 0.5f)

        // 1. Stamp a huge 10cm brush only 2cm from the OPEN right table edge (x = 0.98m)
        val trisEdge = buf.addPrecisionStroke(
            hitPos = Vec3f(0.98f, 0.8f, -0.5f),
            rawNormal = Vec3f(0f, 1f, 0f),
            radiusMeters = 0.10f,
            color = cyan,
            owner = PaintOwner.PLAYER,
            semanticCategory = SemanticCategory.TABLE,
            viewOrigin = eye,
            nowMs = 1000L,
            probe = probe,
        )
        // 2-ring curved-surface conforming disc: 10 segments * 3 tris = 30 tris
        assertEquals(30, trisEdge)

        // Every vertex of that 10cm disc MUST be clamped <= 1.005m (zero 8cm overhang off the edge!)
        for (v in 0 until trisEdge * 3) {
            val vx = buf.positions[v * 3]
            assertTrue("Overhang detected past open table edge x=1.0! Got vx=$vx", vx <= 1.005f)
        }

        // 2. Stamp a huge 10cm brush only 2cm from the CONCAVE perpendicular wall at x = 0.0m
        val startTri = buf.activeTriangleCount
        val trisCorner = buf.addPrecisionStroke(
            hitPos = Vec3f(0.02f, 0.8f, -0.5f),
            rawNormal = Vec3f(0f, 1f, 0f),
            radiusMeters = 0.10f,
            color = cyan,
            owner = PaintOwner.PLAYER,
            semanticCategory = SemanticCategory.TABLE,
            viewOrigin = eye,
            nowMs = 2000L,
            probe = probe,
        )
        assertEquals(30, trisCorner)
        for (v in (startTri * 3) until ((startTri + trisCorner) * 3)) {
            val vx = buf.positions[v * 3]
            assertTrue("Stroke penetrated behind concave corner wall x=0.0! Got vx=$vx", vx >= -0.005f)
        }
    }

    @Test
    fun scanGuideTrackerComputes360SectorsFallbackAndReadiness() {
        val tracker = ScanGuideTracker()
        tracker.reset(nowMs = 1_000L)

        // Sector mapping: Front (-Z) = 0, Right (+X) = 2, Back (+Z) = 4, Left (-X) = 6
        assertEquals(0, ScanGuideTracker.directionToSector(0f, -1f))
        assertEquals(2, ScanGuideTracker.directionToSector(1f, 0f))
        assertEquals(4, ScanGuideTracker.directionToSector(0f, 1f))
        assertEquals(6, ScanGuideTracker.directionToSector(-1f, 0f))

        val engine = VertexPaintEngine(Random(5))
        // Before any chunks arrive: INITIALIZING, and after 8s shows fallback hint
        val early = tracker.buildState(engine.areaStats.value, isScanning = true, nowMs = 2_000L)
        assertEquals(ScanPhase.INITIALIZING, early.phase)
        assertFalse(early.showFallbackHint)

        val delayed = tracker.buildState(engine.areaStats.value, isScanning = true, nowMs = 9_500L)
        assertTrue(delayed.showFallbackHint)

        // Feed full mock room chunks -> covers all 8 sectors and triggers READY_TO_LOCK
        val chunks = MockRoomMeshSource.buildDefaultStudioRoom()
        val eye = Vec3f(0f, 1.5f, 0f)
        chunks.forEach {
            engine.upsertChunk(it)
            tracker.recordScannedChunk(it, eye)
        }
        val ready = tracker.buildState(engine.areaStats.value, isScanning = true, nowMs = 4_000L)
        assertEquals(ScanPhase.READY_TO_LOCK, ready.phase)
        assertTrue(ready.isReadyToLock)
        assertTrue(ready.coveredSectorCount >= 6)
        assertTrue("Expected honest 36-zone coverage >= 18 cells, got ${ready.coveredSphericalCells}", ready.coveredSphericalCells >= 18)
        assertTrue(ready.progress >= 0.60f)

        // Verify gaze alone NEVER fakes coverage on an empty tracker
        val emptyTracker = ScanGuideTracker()
        emptyTracker.reset(nowMs = 1_000L)
        emptyTracker.updateUserGaze(Vec3f(1f, 0f, 0f), hasChunks = true)
        val afterGaze = emptyTracker.buildState(PaintAreaStats(chunkCount = 1, totalAreaSqm = 0.1f), isScanning = true, nowMs = 2_000L)
        assertEquals(0, afterGaze.coveredSectorCount)
        assertEquals(0, afterGaze.coveredSphericalCells)

        // Locking transitions cleanly to LOCKED
        tracker.markLocked()
        val locked = tracker.buildState(engine.areaStats.value, isScanning = false, nowMs = 5_000L)
        assertEquals(ScanPhase.LOCKED, locked.phase)
        assertEquals(1f, locked.progress, 1e-4f)
    }

    @Test
    fun chunkRayBvhAndInkWashRevealSweepWorkCorrectly() {
        val wallData = SubdividedMeshBuilder(SemanticCategory.WALL).apply {
            addSubdividedQuad(
                origin = Vec3f(-2f, 0f, -2f),
                uAxis = Vec3f(4f, 0f, 0f),
                vAxis = Vec3f(0f, 2.5f, 0f),
                stepMeters = 0.08f,
            )
        }.build("dense_wall", "Dense Wall")

        val engine = VertexPaintEngine(Random(3))
        val chunk = engine.upsertChunk(wallData)
        assertTrue("Expected > 2000 triangles for BVH test, got ${chunk.triangleCount}", chunk.triangleCount > 2000)

        // Multi-ray BVH hit accuracy across the wall
        val testPoints = listOf(Vec3f(-1.5f, 0.5f, -2f), Vec3f(0f, 1.25f, -2f), Vec3f(1.6f, 2.1f, -2f))
        val origin = Vec3f(0f, 1.2f, 0.5f)
        for (target in testPoints) {
            val dir = (target - origin).normalized()
            val hit = engine.raycast(origin, dir)
            assertNotNull("Expected BVH ray hit at $target", hit)
            assertEquals(target.x, hit!!.position.x, 1e-3f)
            assertEquals(target.y, hit.position.y, 1e-3f)
            assertEquals(target.z, hit.position.z, 1e-3f)
        }

        // Ink-wash reveal sweep: at progress=0.0, bottom vertices glow cyan (B >> R); at 1.0, pure white
        val buf = java.nio.ByteBuffer.allocate(chunk.vertexCount * 4)
        chunk.setScanRevealProgress(0.05f)
        chunk.writeColorBytes(buf)
        val rEarly = buf.get(0).toInt() and 0xFF
        val bEarly = buf.get(2).toInt() and 0xFF
        assertTrue("Expected cyan tint at scan sweep frontier (b=$bEarly > r=$rEarly + 50)", bEarly > rEarly + 50)

        buf.clear()
        chunk.setScanRevealProgress(1.0f)
        chunk.writeColorBytes(buf)
        val rFinal = buf.get(0).toInt() and 0xFF
        val bFinal = buf.get(2).toInt() and 0xFF
        assertTrue("Expected settled paper white (r=$rFinal, b=$bFinal)", kotlin.math.abs(bFinal - rFinal) <= 10)
    }

    @Test
    fun spatialTileSplitterAndGazeScanSimulatorRevealProgressivelyByGaze() {
        // 4m x 4m room floor -> must split into multiple spatial tiles preserving total triangle count
        val bigFloor = SubdividedMeshBuilder(SemanticCategory.FLOOR).apply {
            addSubdividedQuad(
                origin = Vec3f(-2f, 0f, 2f),
                uAxis = Vec3f(4f, 0f, 0f),
                vAxis = Vec3f(0f, 0f, -4f),
                stepMeters = 0.4f,
            )
        }.build("big_floor", "Floor")
        val tiles = SpatialTileSplitter.splitLargeChunkIfNeeded(bigFloor, tileSizeMeters = 1.45f)
        assertTrue("Expected >= 4 spatial tiles, got ${tiles.size}", tiles.size >= 4)
        assertEquals(bigFloor.triangleCount, tiles.sumOf { it.triangleCount })

        // Stage two distinct objects: one in front (-Z), one to the right (+X)
        val frontWall = SubdividedMeshBuilder(SemanticCategory.WALL).apply {
            addSubdividedQuad(Vec3f(-0.4f, 0.5f, -2.2f), Vec3f(0.8f, 0f, 0f), Vec3f(0f, 0.8f, 0f), 0.2f)
        }.build("front_obj", "Front")
        val rightWall = SubdividedMeshBuilder(SemanticCategory.WALL).apply {
            addSubdividedQuad(Vec3f(2.2f, 0.5f, -0.4f), Vec3f(0f, 0f, 0.8f), Vec3f(0f, 0.8f, 0f), 0.2f)
        }.build("right_obj", "Right")

        val sim = GazeScanSimulator(paceIntervalMs = 50L)
        sim.stageChunk(frontWall)
        sim.stageChunk(rightWall)
        assertEquals(2, sim.pendingCount)

        // Looking straight ahead (-Z) reveals ONLY front_obj; right_obj stays staged!
        val eye = Vec3f(0f, 1.4f, 0f)
        val frontBatch = sim.pollVisibleTiles(eye, Vec3f(0f, 0f, -1f), nowMs = 1000L, maxPerCall = 4)
        assertEquals(1, frontBatch.size)
        assertEquals("front_obj", frontBatch.first().id)
        assertEquals(1, sim.pendingCount)

        // Turning head right (+X) now reveals right_obj!
        val rightBatch = sim.pollVisibleTiles(eye, Vec3f(1f, 0f, 0f), nowMs = 1100L, maxPerCall = 4)
        assertEquals(1, rightBatch.size)
        assertEquals("right_obj", rightBatch.first().id)
        assertEquals(0, sim.pendingCount)
    }

    @Test
    fun undoRedoFullSurfaceSnapshotGroupedTileFillAndDynamicAiBoundsWork() {
        // 1. Undo / Redo on SurfacePaintBuffer (precision stroke -> undo -> redo)
        val buf = SurfacePaintBuffer(maxTriangles = 1024, random = Random(17))
        val cyan = PaintColor.fromArgb(BlankCanvasPalette.ELECTRIC_CYAN)
        val eye = Vec3f(0f, 1.5f, 0f)
        assertFalse(buf.canUndo)
        assertFalse(buf.canRedo)

        buf.addPrecisionStroke(Vec3f(0f, 1.4f, -2f), Vec3f(0f, 0f, 1f), 0.04f, cyan, PaintOwner.PLAYER, SemanticCategory.WALL, eye, 1000L)
        buf.breakStrokeChain()
        val afterFirst = buf.activeTriangleCount
        val areaAfterFirst = buf.playerFineAreaSqm
        assertTrue(afterFirst > 0)
        assertTrue(areaAfterFirst > 0f)
        assertTrue(buf.canUndo)

        buf.addOrganicSplat(Vec3f(0.5f, 1.4f, -2f), Vec3f(0f, 0f, 1f), 0.06f, cyan, PaintOwner.PLAYER, SemanticCategory.WALL, eye)
        buf.breakStrokeChain()
        val afterSecond = buf.activeTriangleCount
        assertTrue(afterSecond > afterFirst)

        // Undo 2nd stroke -> returns exactly to 1st stroke state
        assertTrue(buf.undo())
        assertEquals(afterFirst, buf.activeTriangleCount)
        assertEquals(areaAfterFirst, buf.playerFineAreaSqm, 1e-4f)
        assertTrue(buf.canRedo)

        // Redo 2nd stroke -> returns to afterSecond
        assertTrue(buf.redo())
        assertEquals(afterSecond, buf.activeTriangleCount)

        // 2. Full v2 JSON Snapshot Round-Trip preserving fine surface triangles
        val engine = VertexPaintEngine(Random(21))
        val bigWall = SubdividedMeshBuilder(SemanticCategory.WALL).apply {
            addSubdividedQuad(Vec3f(-2f, 0f, -2f), Vec3f(4f, 0f, 0f), Vec3f(0f, 2.4f, 0f), 0.4f)
        }.build("big_wall", "Main Wall")
        val splitTiles = SpatialTileSplitter.splitLargeChunkIfNeeded(bigWall, tileSizeMeters = 1.45f)
        assertTrue(splitTiles.size >= 4)
        splitTiles.forEach { engine.upsertChunk(it) }

        // 3. Grouped semantic one-click fill: tapping ONE tile fills ALL tiles of the same source wall!
        val filledVerts = engine.paintSemanticAtHit(splitTiles.first().id, SemanticCategory.WALL, cyan, PaintOwner.PLAYER)
        assertTrue("Expected whole wall vertices filled across all tiles, got $filledVerts", filledVerts >= bigWall.vertexCount)

        engine.syncFineSurfaceCoverage(buf)
        val snap = engine.exportSnapshot("snap_v2", "V2 Full Test", 1700000000000L, surfaceBuffer = buf)
        assertEquals(afterSecond, snap.surfacePaint.triangleCount)

        val decoded = PaintSnapshotCodec.decode(PaintSnapshotCodec.encode(snap))
        assertEquals(afterSecond, decoded.surfacePaint.triangleCount)

        buf.clearAll()
        assertEquals(0, buf.activeTriangleCount)
        engine.restoreSnapshot(decoded, surfaceBuffer = buf)
        assertEquals(afterSecond, buf.activeTriangleCount)

        // 4. Dynamic room bounds allow AI Spirit to patrol large rooms beyond legacy 2.25m limit
        val spirit = AiSpiritAgent("spirit_big", "精灵", Vec3f(2.0f, 1.0f, 0f))
        // First tick picks the far target (3.6, 1.0, 0); subsequent ticks travel past legacy 2.25m wall
        repeat(4) {
            spirit.update(
                dt = 0.25f,
                difficulty = BattleDifficulty.INSANE,
                pickNextTarget = { Vec3f(3.6f, 1.0f, 0f) },
                random = Random(1),
                roomMin = Vec3f(-4.0f, 0.35f, -4.0f),
                roomMax = Vec3f(4.0f, 2.2f, 4.0f),
            )
        }
        assertTrue("AI spirit should patrol past 2.25m in a large room, got x=${spirit.position.x}", spirit.position.x > 2.35f)

        // 5. Stale PlaneAnchor removal cleans ALL split tiles from both GazeScanSimulator & VertexPaintEngine
        val sim = GazeScanSimulator(paceIntervalMs = 0L)
        val stalePlane = SubdividedMeshBuilder(SemanticCategory.WALL).apply {
            addSubdividedQuad(Vec3f(-2f, 0f, -2f), Vec3f(4f, 0f, 0f), Vec3f(0f, 2.4f, 0f), 0.4f)
        }.build("plane_dead", "Stale Plane")
        sim.stageChunk(stalePlane)
        assertTrue(sim.pendingCount >= 4)
        sim.removeSourceChunk("plane_dead")
        assertEquals(0, sim.pendingCount)
        // Re-staging a removed source chunk (race condition) must be ignored until markSourceActive
        sim.stageChunk(stalePlane)
        assertEquals(0, sim.pendingCount)

        val removedIds = engine.removeChunksBySourceGroup("big_wall")
        assertEquals(splitTiles.size, removedIds.size)
        assertEquals(0, engine.snapshotChunks().size)
    }

    @Test
    fun uiPointerIsolationDoubleDrawDedupToolboxResummonAndVrPaletteWork() {
        // 1. BUG-017: Trigger press while hovering UI (e.g. Undo pill) MUST be suppressed until release
        val (allowOnUi, supOnUi) = InputGuardLogic.evaluateTriggerSprayAllowed(
            isEmulator = false,
            isSpaceLocked = true,
            isTriggerHeld = true,
            wasTriggerHeld = false,
            isUiActive = true,
            alreadySuppressed = false,
            triggerHeldDurationMs = 200L,
            msSinceSpatialPointer = 500L,
        )
        assertFalse(allowOnUi)
        assertTrue(supOnUi)

        // Even if hand drifts off UI while still holding trigger, suppression stays latched until release
        val (allowStillHeld, supStillHeld) = InputGuardLogic.evaluateTriggerSprayAllowed(
            isEmulator = false,
            isSpaceLocked = true,
            isTriggerHeld = true,
            wasTriggerHeld = true,
            isUiActive = false,
            alreadySuppressed = supOnUi,
            triggerHeldDurationMs = 300L,
            msSinceSpatialPointer = 500L,
        )
        assertFalse(allowStillHeld)
        assertTrue(supStillHeld)

        // 2. BUG-018: Emulator raw trigger MUST NEVER double-fire at offset gun muzzle (even on slow 350ms click!)
        val (allowEmu, supEmu) = InputGuardLogic.evaluateTriggerSprayAllowed(
            isEmulator = true,
            isSpaceLocked = true,
            isTriggerHeld = true,
            wasTriggerHeld = true,
            isUiActive = false,
            alreadySuppressed = false,
            triggerHeldDurationMs = 350L,
            msSinceSpatialPointer = 5000L,
        )
        assertFalse(allowEmu)
        assertTrue(supEmu)

        // Real headset: once SpatialView claims a press, suppression latches until release even > 300ms
        val (allowDup, supDup) = InputGuardLogic.evaluateTriggerSprayAllowed(
            isEmulator = false,
            isSpaceLocked = true,
            isTriggerHeld = true,
            wasTriggerHeld = true,
            isUiActive = false,
            alreadySuppressed = false,
            triggerHeldDurationMs = 220L,
            msSinceSpatialPointer = 30L,
        )
        assertFalse(allowDup)
        assertTrue(supDup)

        // 3. Normal real-controller trigger hold on locked room fires cleanly after guard window
        val (allowHold, supHold) = InputGuardLogic.evaluateTriggerSprayAllowed(
            isEmulator = false,
            isSpaceLocked = true,
            isTriggerHeld = true,
            wasTriggerHeld = true,
            isUiActive = false,
            alreadySuppressed = false,
            triggerHeldDurationMs = 200L,
            msSinceSpatialPointer = 600L,
        )
        assertTrue(allowHold)
        assertFalse(supHold)

        // 4. BUG-019: Toolbox off-FOV center re-summon check
        val anchorInFront = Vec3f(0f, 1.5f, -1.15f)
        assertFalse(InputGuardLogic.shouldResummonToolboxToCenter(true, anchorInFront, Vec3f(0f, 1.5f, 0f), Vec3f(0f, 0f, -1f)))
        // Turned 90° right -> outside center FOV -> must re-summon!
        assertTrue(InputGuardLogic.shouldResummonToolboxToCenter(true, anchorInFront, Vec3f(0f, 1.5f, 0f), Vec3f(1f, 0f, 0f)))
        // Walked 2.5m back -> too far -> must re-summon!
        assertTrue(InputGuardLogic.shouldResummonToolboxToCenter(true, anchorInFront, Vec3f(0f, 1.5f, 2.5f), Vec3f(0f, 0f, -1f)))
        // Not mounted -> no need to close+reopen
        assertFalse(InputGuardLogic.shouldResummonToolboxToCenter(false, anchorInFront, Vec3f(0f, 1.5f, 0f), Vec3f(1f, 0f, 0f)))

        // 5. VR Spatial Color Wheel HSV round-trip & 6 curated mood themes (36 pigments)
        assertEquals(6, BlankCanvasPalette.moodThemes.size)
        assertEquals(36, BlankCanvasPalette.moodThemes.sumOf { it.colors.size })
        val wheelColor = BlankCanvasPalette.customFromHsv(210f, 0.85f, 0.92f)
        val (h, s, v) = BlankCanvasPalette.toHsv(wheelColor.argb)
        assertEquals(210f, h, 2.0f)
        assertEquals(0.85f, s, 0.02f)
        assertEquals(0.92f, v, 0.02f)
    }

    @Test
    fun unifiedWorldVisualStylesAndHolographicScanVeilWork() {
        // 1. Exactly 4 radically distinct built-in worlds sharing the unified scanned scene representation
        assertEquals(4, WorldVisualStyle.entries.size)
        val distinctContours = WorldVisualStyle.entries.map { Triple(it.contourR, it.contourG, it.contourB) }.toSet()
        assertEquals(4, distinctContours.size)
        assertFalse(WorldVisualStyle.PURE_WHITE_INK.usesPbr)
        assertFalse(WorldVisualStyle.GOLDEN_AFTERNOON.usesPbr)
        assertTrue(WorldVisualStyle.TOY_BRICK.usesPbr)
        assertTrue(WorldVisualStyle.SCIFI_DECK.usesPbr)

        // 8-zone fine architectural material classification
        assertEquals(8, SurfaceZone.entries.size)
        assertEquals(SurfaceZone.WALL, ProceduralStyleTextures.classifyTriangleZone(SemanticCategory.WALL, 0.2f, 0f, 1.2f, 0.2f, 2.5f, 3.0f))
        assertEquals(SurfaceZone.FLOOR, ProceduralStyleTextures.classifyTriangleZone(SemanticCategory.FLOOR, 0.2f, 1f, 0.0f, 0.2f, 0.02f, 4.0f))
        assertEquals(SurfaceZone.CEILING, ProceduralStyleTextures.classifyTriangleZone(SemanticCategory.CEILING, 0.2f, -1f, 2.6f, 0.2f, 0.02f, 4.0f))
        assertEquals(SurfaceZone.CEILING, ProceduralStyleTextures.classifyTriangleZone(SemanticCategory.WALL, 0.2f, -0.95f, 2.55f, 0.2f, 0.02f, 4.0f))
        assertEquals(SurfaceZone.FLAT_ROOF_TOP, ProceduralStyleTextures.classifyTriangleZone(SemanticCategory.TABLE, 0.08f, 0.98f, 0.78f, 0.04f, 0.8f, 1.4f))
        assertEquals(SurfaceZone.WOOD_HARD, ProceduralStyleTextures.classifyTriangleZone(SemanticCategory.CABINET, 0.05f, 0.0f, 0.55f, 0.04f, 1.0f, 1.2f))
        assertEquals(SurfaceZone.SOFT_FABRIC, ProceduralStyleTextures.classifyTriangleZone(SemanticCategory.OTHER, 0.01f, 0.1f, 1.2f, 0.012f, 2.2f, 1.8f))
        assertEquals(SurfaceZone.ACCENT_CERAMIC_METAL, ProceduralStyleTextures.classifyTriangleZone(SemanticCategory.OTHER, 0.0008f, 0.3f, 1.4f, 0.0008f, 0.35f, 0.30f))
        assertEquals(SurfaceZone.FOLIAGE, ProceduralStyleTextures.classifyTriangleZone(SemanticCategory.OTHER, 0.001f, 0.95f, 0.85f, 0.0012f, 0.95f, 0.75f))

        // 2. Holographic glass veil scan mode is translucent and cyan-tinted
        assertTrue(WorldVisualStyle.SCAN_VEIL_ALPHA in 0.20f..0.42f)
        assertTrue("Scan veil must be cool cyan-tinted (b >= r)", WorldVisualStyle.SCAN_VEIL_B >= WorldVisualStyle.SCAN_VEIL_R)
        assertTrue("Scan veil must be bright enough to read geometry", WorldVisualStyle.SCAN_VEIL_G > 0.65f)

        // 3. PaintableChunk color byte output + 8-zone procedural textures differentiate all 4 worlds cleanly
        val mockChunks = MockRoomMeshSource.buildDefaultStudioRoom().map { PaintableChunk(it) }
        val chunk = mockChunks.first()
        val whiteBuf = java.nio.ByteBuffer.allocate(chunk.vertexCount * 4)
        val veilBuf = java.nio.ByteBuffer.allocate(chunk.vertexCount * 4)
        chunk.writeColorBytes(whiteBuf, WorldVisualStyle.PURE_WHITE_INK, scanVeilMode = false)
        chunk.writeColorBytes(veilBuf, WorldVisualStyle.PURE_WHITE_INK, scanVeilMode = true)
        assertTrue("Pure White Ink must stay bright white", (whiteBuf.get(0).toInt() and 0xFF) > 220)
        assertTrue(
            "Holographic scan veil should be cyan-dominant (B > R)",
            (veilBuf.get(2).toInt() and 0xFF) > (veilBuf.get(0).toInt() and 0xFF),
        )

        // PBR worlds (Toy Town & Sci-Fi Deck) emit bright neutral multipliers (>220) so real PBR lights + 8 textures never double-darken
        val toyWallMul = WorldVisualStyle.TOY_BRICK.shadeUnpaintedVertex(0f, 1.0f, -1f, 0f, 0f, 1f, SemanticCategory.WALL, 0)
        val scifiWallMul = WorldVisualStyle.SCIFI_DECK.shadeUnpaintedVertex(0f, 1.0f, -1f, 0f, 0f, 1f, SemanticCategory.WALL, 0)
        assertTrue("Toy PBR vertex multiplier must stay bright neutral (>220), got $toyWallMul", toyWallMul.first > 220 && toyWallMul.second > 220)
        assertTrue("Sci-Fi PBR vertex multiplier must stay bright neutral (>215), got $scifiWallMul", scifiWallMul.first > 215 && scifiWallMul.third > 220)

        // Golden Afternoon produces warm sunlit vs cool sky-shadow contrast depending on surface orientation
        val sunLit = WorldVisualStyle.GOLDEN_AFTERNOON.shadeUnpaintedVertex(0f, 1f, 0f, 0.7f, 0.5f, -0.5f, SemanticCategory.WALL)
        val skyShadow = WorldVisualStyle.GOLDEN_AFTERNOON.shadeUnpaintedVertex(0f, 1f, 0f, -0.7f, -0.3f, 0.6f, SemanticCategory.WALL)
        assertTrue("Sunlit golden wall must be warmer (R > B) than sky-shadow wall", (sunLit.first - sunLit.third) > (skyShadow.first - skyShadow.third) + 25)

        // 4. Orthogonal Holo-LiDAR 0.5m scan grid slicer emits pure horizontal/vertical segments (zero diagonal noise)
        val flatWall = SubdividedMeshBuilder(SemanticCategory.WALL).apply {
            addSubdividedQuad(
                origin = Vec3f(-1.2f, 0f, -2.0f),
                uAxis = Vec3f(2.4f, 0f, 0f),
                vAxis = Vec3f(0f, 2.2f, 0f),
                stepMeters = 1.2f,
            )
        }.build("flat_wall", "Wall")
        val gridLines = WhiteOutlineRenderer.extractOrthogonalScanGridLines(flatWall, spacingMeters = 0.50f)
        val segCount = gridLines.size / 6
        assertTrue("Expected crisp 0.5m orthogonal grid segments on 2.4x2.2m wall, got $segCount", segCount >= 16)
        // Every segment on a Z=-2 wall must be strictly horizontal (dy==0) OR strictly vertical (dx==0)
        for (s in 0 until segCount) {
            val b = s * 6
            val dx = kotlin.math.abs(gridLines[b + 3] - gridLines[b])
            val dy = kotlin.math.abs(gridLines[b + 4] - gridLines[b + 1])
            assertTrue("Grid line must be strictly orthogonal (horizontal or vertical), got dx=$dx dy=$dy", dx < 1e-3f || dy < 1e-3f)
        }
    }

    @Test
    fun creativeTimelineGraphSupportsMultiStepScrubAutoBranchAndSwitching() {
        val graph = CreativeTimelineGraph()
        val init = graph.snapshotUiState()
        assertEquals(1, init.branches.size)
        assertEquals(CreativeTimelineGraph.MAIN_BRANCH_ID, init.activeBranchId)
        assertFalse(init.canUndo)
        assertFalse(init.canRedo)

        fun fakeSnap(triCount: Int) = SurfacePaintSnapshot(
            triangleCoords = FloatArray(triCount * 9) { it.toFloat() * 0.01f },
            triangleArgb = IntArray(triCount) { 0xFF00D2FF.toInt() },
            playerFineAreaSqm = triCount * 0.02f,
        )

        // Commit 3 strokes on main
        val (c1, _) = graph.recordCommit("电光青 笔迹", 0xFF00D2FF.toInt(), fakeSnap(10))
        val (c2, _) = graph.recordCommit("洋红 笔迹", 0xFFFF2E93.toInt(), fakeSnap(20))
        val (c3, s3) = graph.recordCommit("金色 笔迹", 0xFFFFD600.toInt(), fakeSnap(30))
        assertEquals(4, s3.activeBranchHistory.size) // root #0 + c1 + c2 + c3
        assertEquals(c3.id, s3.currentCommitId)
        assertTrue(s3.canUndo)
        assertFalse(s3.canRedo)

        // Step back 2 commits to c1 (simulating rapid long-press undo)
        val (back1, _) = graph.stepBack()
        val (back2, sBack) = graph.stepBack()
        assertEquals(c2.id, back1?.id)
        assertEquals(c1.id, back2?.id)
        assertTrue(sBack.isDetachedFromTip)
        assertTrue(sBack.canRedo)

        // Paint from historical commit c1 -> MUST non-destructively auto-fork a new branch!
        val (c4, sForked) = graph.recordCommit("翡翠绿 笔迹", 0xFF00E5A3.toInt(), fakeSnap(15))
        assertEquals(2, sForked.branches.size)
        assertTrue(sForked.activeBranchId != CreativeTimelineGraph.MAIN_BRANCH_ID)
        assertEquals(c1.id, c4.parentId)
        assertEquals(15, c4.surfaceSnapshot.triangleCount)

        // Switch back to main -> original c3 (30 triangles) is 100% intact!
        val (mainHead, sMain) = graph.checkoutBranch(CreativeTimelineGraph.MAIN_BRANCH_ID)
        assertEquals(c3.id, mainHead?.id)
        assertEquals(30, mainHead?.surfaceSnapshot?.triangleCount)
        assertEquals(CreativeTimelineGraph.MAIN_BRANCH_ID, sMain.activeBranchId)

        // Explicit branch creation + deletion
        val (customBranch, sCustom) = graph.createBranchFromCurrent("暖色方案")
        assertEquals(3, sCustom.branches.size)
        assertEquals("暖色方案", customBranch.nameZh)
        val (_, sAfterDel) = graph.deleteBranch(customBranch.id)
        assertEquals(2, sAfterDel.branches.size)
        assertEquals(CreativeTimelineGraph.MAIN_BRANCH_ID, sAfterDel.activeBranchId)
    }

    @Test
    fun spatialPalette3DBuilds12OrbitalSwatchesAcrossThemesAndTones() {
        for (themeIdx in BlankCanvasPalette.moodThemes.indices) {
            val deep = SpatialPalette3D.buildOrbitalPaletteSwatches(themeIdx, toneMode = 0)
            val vivid = SpatialPalette3D.buildOrbitalPaletteSwatches(themeIdx, toneMode = 1)
            val pastel = SpatialPalette3D.buildOrbitalPaletteSwatches(themeIdx, toneMode = 2)
            assertEquals(SpatialPalette3D.ORBIT_COLOR_COUNT, deep.size)
            assertEquals(SpatialPalette3D.ORBIT_COLOR_COUNT, vivid.size)
            assertEquals(SpatialPalette3D.ORBIT_COLOR_COUNT, pastel.size)
            assertTrue(deep.none { it.isEraser })
            assertTrue(vivid.none { it.isEraser })
            assertTrue(pastel.none { it.isEraser })
        }
    }
}
