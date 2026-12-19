package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.SemanticCategory
import com.blankcanvas.spatial.core.mesh.SpatialMeshChunkData
import com.blankcanvas.spatial.core.mesh.Vec3f
import org.junit.Assert.*
import org.junit.Test

/** Synthetic room coordinates only. No tracking data or device required. */
class ScanFootingTest {
    private val eye = Vec3f(0f,1.6f,0f)
    private val next = Vec3f(.2f,1.6f,0f)
    private val target = Vec3f(0f,1.6f,-2f)
    private var id = 0

    private fun mesh(p: FloatArray, label: SemanticCategory,
                     t: IntArray = intArrayOf(0,1,2,0,2,3), key: String = "real_${id++}") =
        SpatialMeshChunkData(key,key,p,FloatArray(p.size),t,Array(p.size/3) { label },label)

    private fun tile(left: Float = -1f, right: Float = 1f, near: Float = -1f, far: Float = 1f,
                     y: Float = 0f, label: SemanticCategory = SemanticCategory.FLOOR) =
        mesh(floatArrayOf(left,y,near, right,y,near, right,y,far, left,y,far),label)

    private fun wall(z: Float, x: Float = 0f, label: SemanticCategory = SemanticCategory.WALL) =
        mesh(floatArrayOf(x-1f,.6f,z, x+1f,.6f,z, x+1f,2.6f,z, x-1f,2.6f,z),label)

    private fun stand(vararg pieces: SpatialMeshChunkData) = ScanFooting(pieces.toList()).floor(eye,next)

    @Test fun sharedDiagonalSplitSeamsAndReversedWindingAreSupported() {
        val room = ScanFooting(listOf(tile()))
        assertEquals(Vec3f.ZERO, room.floor(eye,eye))
        assertEquals(Vec3f(.2f,0f,0f), stand(tile(right=.2f),tile(left=.2f,far=0f),
            tile(left=1f,right=.2f,near=0f)))
        val ramp = mesh(floatArrayOf(-1f,-.01f,-1f, 1f,.01f,-1f, 1f,.01f,1f, -1f,-.01f,1f),
            SemanticCategory.FLOOR)
        val foot = requireNotNull(stand(ramp))
        assertEquals(next.x,foot.x,0f)
        assertEquals(next.z,foot.z,0f)
        assertEquals(.002f,foot.y,.00001f)
    }

    @Test fun oneSmallInteriorHoleFailsEvenWithDuplicateFacesAndBothCentresCovered() {
        val left = tile(right=.083f)
        val right = tile(left=.092f)
        val below = tile(left=.083f,right=.092f,far=.087f)
        val above = tile(left=.083f,right=.092f,near=.094f)
        assertNull(stand(left,right,below,above,left,right))
        assertNotNull(stand(left,right,below,above,tile(.083f,.092f,.087f,.094f)))
        assertNull(stand(tile(right=.09f),tile(left=.11f)))
        assertNull(stand(tile(near=-.10f,far=.10f)))
        assertNull(stand(tile(left=.01f)))
        assertNull(stand(tile(right=.19f)))
    }

    @Test fun vetoSweptObstaclesFromAnklesToAboveTheEyes() {
        val ground = tile()
        for (label in listOf(SemanticCategory.CHAIR,SemanticCategory.TABLE,SemanticCategory.OTHER,
                SemanticCategory.STAIRWAY,SemanticCategory.OPENING)) {
            assertNull(stand(ground,tile(.089f,.096f,.17f,.19f,.012f,label)))
        }
        assertNull(stand(ground,wall(.29f)))
        assertNull(stand(ground,wall(.08f,label=SemanticCategory.FLOOR)))
        assertNull(stand(ground,tile(y=1.82f,label=SemanticCategory.BEAM)))
        assertNotNull(stand(ground,wall(.8f),tile(y=2.5f,label=SemanticCategory.CEILING)))
    }

    @Test fun noStepShelfStairAmbiguousLabelOrUnmeasuredRectangle() {
        assertNull(stand(tile(right=.1f),tile(left=.1f,y=.06f)))
        assertNull(stand(tile(),tile(y=.15f)))
        assertNull(stand(tile(y=.68f)))
        assertNull(stand(tile(y=-1f)))
        assertNull(stand(tile(label=SemanticCategory.STAIRWAY)))
        assertNull(stand(tile().also { it.vertexSemantics[1] = SemanticCategory.OTHER }))
        assertNull(stand(mesh(tile().positions,SemanticCategory.FLOOR,key="plane_extent")))
        assertNull(stand(tile(),tile(.04f,.05f).also { it.positions[1] = .015f }))
    }

    @Test fun onlyShortNearlyLevelShiftsAndValidCoordinates() {
        val room = ScanFooting(listOf(tile()))
        assertNotNull(room.floor(eye,next.copy(z=.2f)))
        assertNull(room.floor(eye,next.copy(z=.32f)))
        assertNull(room.floor(eye,next.copy(y=1.68f)))
        assertNull(room.floor(eye.copy(y=Float.NaN),next))
        assertNull(room.floor(eye,next.copy(z=Float.POSITIVE_INFINITY)))
        assertFalse(room.sight(eye,target.copy(z=Float.NaN)))
        assertFalse(room.sight(eye,eye))
    }

    @Test fun sightRejectsEdgesAndEarlierHitsButLeavesTheTargetSurfaceAlone() {
        fun visible(vararg pieces: SpatialMeshChunkData) = ScanFooting(pieces.toList()).sight(eye,target)
        assertTrue(visible(tile()))
        assertTrue(visible(wall(-1.98f),wall(-2.1f),wall(1f),wall(-.5f,x=2f)))
        assertFalse(visible(wall(-1.95f)))
        assertFalse(visible(wall(-2f),wall(-1f)))
        assertFalse(visible(wall(-1f,x=1f)))
        assertFalse(visible(wall(-1f,label=SemanticCategory.OTHER)))
        val offAxis = mesh(floatArrayOf(-1f,0f,-1f, 1f,0f,-1f, 1f,2f,-1f),
            SemanticCategory.CHAIR,intArrayOf(0,1,2))
        assertTrue(visible(offAxis))
        assertFalse(ScanFooting(listOf(wall(-1f))).sight(target,eye))
    }

    @Test fun noPartialAnswersWithMalformedMissingOrOverBudgetGeometry() {
        val floor = tile()
        val tooManyLocal = mesh(floor.positions,SemanticCategory.FLOOR,IntArray(6*129) { floor.indices[it%6] })
        assertNull(stand(tooManyLocal))
        val rooms = listOf(emptyList(), List(513) { floor },
            listOf(floor,wall(-1f).also { it.indices[0] = 4 }),
            listOf(floor,wall(-1f).also { it.positions[1] = Float.NaN }),
            listOf(floor,mesh(floor.positions,SemanticCategory.FLOOR,intArrayOf(0,1,2,3))))
        for (room in rooms) {
            val scan = ScanFooting(room)
            assertNull(scan.floor(eye,next))
            assertFalse(scan.sight(eye,target))
        }
    }
}
