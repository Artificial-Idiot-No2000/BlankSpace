package com.blankcanvas.spatial.core.mesh

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Estimate a local horizontal frame for a collection of parts. For vertical surfaces,
 * angles a, a+PI and a+PI/2 all describe the same pair of axes. Averaging the
 * fourth harmonic makes opposite normals and perpendicular panels reinforce one
 * another. Weight by triangle area so tessellation density does not vote.
 */
internal class FurnitureAxes {
    private var real = 0.0
    private var imaginary = 0.0
    private var weight = 0.0

    fun add(nx: Float, ny: Float, nz: Float, area: Float) {
        // nx, ny and nz are components of the unnormalised cross product (length = 2*area).
        if (area < 1e-9f || abs(ny) > .36f*area) return
        val norm = nx*nx+nz*nz
        val c = (nx*nx-nz*nz)/norm
        val s = 2f*nx*nz/norm
        real += (c*c-s*s)*area
        imaginary += 2f*s*c*area
        weight += area
    }

    fun heading(): Double? {
        // Mixed orientations or a mostly round object provide no shared axes.
        if (weight <= 0 || real*real+imaginary*imaginary < .16*weight*weight) return null
        val yaw = .25*atan2(imaginary,real)
        return if (yaw.isFinite()) yaw else null
    }

    fun project(mesh: SpatialMeshChunkData, layout: MeshRegions, shapes: Array<ObjectParts.Shape>) {
        val yaw = heading() ?: return
        if (abs(yaw)<.0001) return
        val c = cos(yaw).toFloat()
        val s = sin(yaw).toFloat()
        for (shape in shapes) shape.startProjection()
        val p = mesh.positions
        for (t in layout.faces.indices) {
            val shape = shapes[layout.faces[t]]
            for (k in 0..2) {
                val i = mesh.indices[t*3+k]
                if (i !in 0 until mesh.vertexCount) continue
                val x = p[i*3]
                val z = p[i*3+2]
                shape.expand(c*x+s*z,c*z-s*x)
            }
        }
    }
}
