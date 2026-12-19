package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.SemanticCategory
import com.blankcanvas.spatial.core.mesh.SpatialMeshChunkData
import com.blankcanvas.spatial.core.mesh.Vec3f
import org.junit.Assert.*
import org.junit.Test

/** Synthetic, tiled and independently indexed floors. No sensor or room file. */
class FootingDenseTest {
    private val eye = Vec3f(0f, 1.6f, 0f)
    private val goal = Vec3f(.28f, 1.6f, -.09f)
    private val floor = SemanticCategory.FLOOR

    private fun grid(nx: Int = 40, nz: Int = nx, left: Float = -.8f, right: Float = .8f,
                     reverse: Boolean = false, hole: Boolean = false): SpatialMeshChunkData {
        val row = nx + 1
        val points = FloatArray(3 * row * (nz + 1))
        val triangles = IntArray(nx * nz * 6)
        var i = 0
        for (z in 0..nz) for (x in 0..nx) {
            val k = z * row + x
            points[3*k] = left + (right-left) * x / nx
            points[3*k+2] = -.8f + 1.6f * z / nz
            if (x == nx || z == nz || (hole && x == nx/2-2 && z == nz/2+1)) continue
            intArrayOf(k,k+1,k+row+1,k,k+row+1,k+row).copyInto(triangles,i)
            i += 6
        }
        val indices = triangles.copyOf(i)
        if (reverse) indices.reverse()
        return SpatialMeshChunkData("real_floor","grid",points,FloatArray(points.size),indices,
            Array(points.size/3) { floor },floor)
    }

    private fun floorOf(vararg meshes: SpatialMeshChunkData) = ScanFooting(meshes.toList()).floor(eye,goal)

    @Test fun denseFlatGridsPermitBothDirectionsAndRechecksDuringTheMove() {
        for (n in listOf(23, 32, 40)) {
            val scene = ScanFooting(listOf(grid(n)))
            for (target in listOf(goal,goal.copy(x = -.28f))) {
                for (i in 0..5) {
                    val from = eye + (target-eye) * (i*.2f)
                    assertEquals(target.copy(y = 0f),scene.floor(from,target))
                }
            }
        }
    }

    @Test fun oppositeWindingAndSplitSeamsAreCoveredButOneMillimetreGapIsNot() {
        val left = grid(20,40,right = 0f)
        assertNotNull(floorOf(left,grid(20,40,left = 0f,reverse = true)))
        assertNotNull(floorOf(left,grid(20,32,left = 0f,reverse = true)))
        assertNull(floorOf(left,grid(20,40,left = .001f,reverse = true)))
    }

    @Test fun tinyInteriorHoleSurvivesSameSideDuplicatesAndDifferentWinding() {
        assertNull(floorOf(grid(hole = true)))
        assertNull(floorOf(grid(28,hole = true),grid(28,reverse = true,hole = true)))
    }

    @Test fun outerClearanceStillRejectsObstaclesAndAmbiguousFloorBeyondSupportBox() {
        val ground = grid()
        // Outside the 24 cm support box, inside the original 32 cm clearance.
        fun piece(y: Float, label: SemanticCategory): SpatialMeshChunkData {
            val p = floatArrayOf(-.30f,y,0f, -.28f,y,0f, -.29f,y,.01f)
            return SpatialMeshChunkData("real_edge","edge",p,FloatArray(9),intArrayOf(0,1,2),
                Array(3) { label },label)
        }
        assertNull(floorOf(ground,piece(.65f,SemanticCategory.TABLE)))
        assertNull(floorOf(ground,piece(.02f,SemanticCategory.OPENING)))
        assertNull(floorOf(ground,piece(.04f,floor)))
        assertNotNull(floorOf(ground,piece(0f,floor)))
    }

    @Test fun excessiveDensityStillFailsClosed() {
        assertNull(floorOf(grid(80)))
    }
}
