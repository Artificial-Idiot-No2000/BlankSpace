package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.SemanticCategory
import com.blankcanvas.spatial.core.mesh.SpatialMeshChunkData
import com.blankcanvas.spatial.core.mesh.Vec3f
import org.junit.Assert.*
import org.junit.Test

/** Synthetic triangles only. RoomTargets never sees a capture or a saved room. */
class RoomTargetsTest {
    private val eye = Vec3f(0f, 1.6f, 0f)
    private val now = DepthPose(60_000L, eye, Vec3f(0f, 0f, -1f), Vec3f.UP)
    private val chair = SemanticCategory.CHAIR
    private val wall = SemanticCategory.WALL

    private fun face(x: Float = .51f, y: Float = 1.6f, z: Float = -1.5f,
                     label: SemanticCategory = chair, id: String = "real", group: String = id): SpatialMeshChunkData {
        val p = floatArrayOf(x-.09f,y-.06f,z, x+.09f,y-.06f,z, x,y+.12f,z)
        return SpatialMeshChunkData(id,id,p,FloatArray(9),intArrayOf(0,1,2),Array(3) { label },label,
            sourceGroupId = group)
    }

    private fun choose(vararg room: SpatialMeshChunkData, views: List<DepthFrame> = emptyList()) =
        RoomTargets.missing(room.toList(), views, now, { 0L }) { false }

    private fun frame(z: Float, p: DepthPose = now) = DepthFrame(p, FloatArray(DepthFrame.COUNT) { z })

    @Test fun clockOverrunDiscardsEvenAVisibleCandidate() {
        var time = 0L
        var checked = 0
        val late = RoomTargets.missing(listOf(face()), emptyList(), now, { time }) {
            checked++
            time = 35_000_001L
            false
        }
        assertNull(late)
        assertEquals(1, checked)
        assertNotNull(choose(face()))
    }

    @Test fun actualFurnitureFaceWinsOverWallAndSkipCanChooseAnotherDirection() {
        val back = face(x = -.53f, label = wall)
        val table = face(x = .53f, y = 1.32f, label = SemanticCategory.TABLE)
        val room = listOf(back, table)
        val point = requireNotNull(choose(back, table))
        assertEquals(.53f, point.x, .00001f)
        assertEquals(1.32f, point.y, .00001f)
        assertEquals(-1.5f, point.z, .00001f)
        repeat(3) { assertEquals(point, choose(back, table)) }
        val other = RoomTargets.missing(room, emptyList(), now, { 0L }) { it.distanceSquaredTo(point) < .01f }
        assertEquals(-.53f, requireNotNull(other).x, .00001f)
        assertNull(RoomTargets.missing(room, emptyList(), now) { true })
    }

    @Test fun openingLabelsMixedEdgesAndPlaneRectanglesCannotSupplyTargets() {
        for (tag in listOf(SemanticCategory.OPENING, SemanticCategory.DOOR, SemanticCategory.WINDOW,
            SemanticCategory.STAIRWAY, SemanticCategory.CEILING, SemanticCategory.FLOOR,
            SemanticCategory.BEAM, SemanticCategory.CURTAIN)) assertNull(choose(face(label = tag)))
        assertNull(choose(face(id = "plane_rectangle")))
        assertNull(choose(face(group = "plane_saved")))
        assertNull(choose(face(id = CrossViewDepth.ID)))
        assertNull(choose(face().also { it.vertexSemantics[1] = SemanticCategory.OPENING }))
    }

    @Test fun rejectsLookStraightAheadNearBehindHighAndGrazingSurfaces() {
        for (piece in listOf(face(x = 0f), face(x = .17f), face(x = .12f, z = -.4f),
            face(x = 1.4f), face(y = 2.35f), face(y = .45f), face(z = 1f), face(z = -4f))) {
            assertNull(choose(piece))
        }
        val edge = face(x = .30f)
        edge.positions[0] = .30f
        edge.positions[3] = .30f
        edge.positions[2] -= .12f
        edge.positions[5] += .12f
        assertNull(choose(edge))
        assertNotNull(choose(face(x = .1f, y = 1.12f)))
        assertNotNull(choose(face(x = .12f, y = 1.96f)))
    }

    @Test fun neverSuggestsTheWallBehindAnOpeningOrAnInterveningMeasuredSurface() {
        val target = face()
        for (tag in listOf(SemanticCategory.DOOR, SemanticCategory.OPENING,
            SemanticCategory.WINDOW, SemanticCategory.CEILING)) {
            val blocker = face(x = .255f, z = -.75f, label = tag)
            assertNull(choose(target, blocker))
        }
        assertNull(choose(target, views = listOf(frame(.8f))))
        assertNotNull(choose(target, views = listOf(frame(.8f, now.copy(ms = 10_000)))))
        assertNotNull(choose(target, views = listOf(frame(0f))))
    }

    @Test fun oldRetainedObservationsCountAndEvictedOrReferenceViewsDoNot() {
        val piece = face()
        val point = requireNotNull(choose(piece))
        val otherEye = eye.copy(x = -.3f)
        val delta = point - otherEye
        val old = frame(delta.length(), DepthPose(1_000, otherEye, delta.normalized(), Vec3f.UP))
        assertNull(choose(piece, views = listOf(old)))
        val away = frame(1f, now.copy(forward = Vec3f(0f,0f,1f)))
        val rest = List(DepthBursts.WALK_LIMIT - 1) { away }
        assertNull(choose(piece, views = listOf(old) + rest))
        assertEquals(point, choose(piece, views = listOf(old) + rest + away))
        assertEquals(point, choose(piece, views = listOf(old.copy(referenceOnly = true))))
        assertEquals(point, choose(piece, views = listOf(old.copy(pose = old.pose.copy(ms = 60_001)))))
        assertEquals(point, choose(piece, views = listOf(old.copy(pixels = FloatArray(DepthFrame.COUNT)))))
    }

    @Test fun nearbyValidDepthAndUnrecapturablePoseVetoDuplicatePrompts() {
        val target = face(x = .3f)
        assertNull(choose(target, views = listOf(frame(1.5f))))
        assertNotNull(choose(target, views = listOf(frame(2.3f))))
        val aim = (requireNotNull(choose(target)) - eye).normalized()
        val covered = now.copy(forward = aim)
        assertNull(choose(target, views = listOf(frame(0f, covered))))
    }

    @Test fun malformedOrExcessiveGeometryNeverProducesAPartialSightCheck() {
        assertNull(choose())
        assertNull(choose(face(), face().also { it.indices[2] = 4 }))
        assertNull(choose(face(), face().also { it.positions[0] = Float.NaN }))
        assertNull(choose(face().also { it.indices[2] = 0 }))
        assertNull(RoomTargets.missing(List(513) { face() }, emptyList(), now) { false })
        assertNull(RoomTargets.missing(listOf(face()), emptyList(), now.copy(up = Vec3f.ZERO)) { false })
    }

    @Test fun skipQueriesAreBoundedEvenForManyVisiblePieces() {
        val room = List(96) { k -> face(x = -.9f + (k % 12)*.16f, y = .9f + (k/12)*.17f) }
        var calls = 0
        assertNull(RoomTargets.missing(room, emptyList(), now, { 0L }) { calls++; true })
        assertTrue(calls in 1..24)
    }
}
