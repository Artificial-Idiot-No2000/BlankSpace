package com.blankcanvas.spatial.core.paint

import com.blankcanvas.spatial.core.mesh.SemanticCategory
import com.blankcanvas.spatial.core.mesh.Vec3f
import kotlin.math.abs

/** Deliberately selected corners of a real frame, never a rectangle inferred
 * solely from missing depth. The result is a removable drawing surface. */
internal object WindowFrame {
    private val surfaces=setOf(SemanticCategory.WINDOW,SemanticCategory.WALL,SemanticCategory.OTHER,
        SemanticCategory.COLUMN,SemanticCategory.BEAM)
    fun anchor(hit: MeshRaycastHit?): Boolean = hit!=null && hit.distance in .18f..8f &&
        abs(hit.normal.y)<.38f && hit.semanticCategory in surfaces

    fun fit(id:Int, first:MeshRaycastHit, opposite:MeshRaycastHit, eye:Vec3f):ArtBoard? {
        if (!anchor(first) || !anchor(opposite)) return null
        val delta=opposite.position-first.position
        val span=Vec3f(delta.x,0f,delta.z)
        val w=span.length()
        val h=abs(delta.y)
        if (w !in .20f..3.6f || h !in .20f..3.6f || w/h !in .42f..2.4f) return null
        val center=(first.position+opposite.position)*.5f
        if (center.lengthSquared()>9700f) return null
        var n=span.cross(Vec3f.UP).normalized()
        if (n.dot(eye-center)<0f) n=n * -1f
        if ((eye-center).dot(n)<.15f) return null
        if (abs(n.dot(first.normal))<.87f || abs(n.dot(opposite.normal))<.87f) return null
        // Two corners from different depths on parallel walls are not a frame.
        val a=Vec3f(first.normal.x,0f,first.normal.z).normalized()
        val b=Vec3f(opposite.normal.x,0f,opposite.normal.z).normalized()
        val normal=(a+b*(if(a.dot(b)<0f) -1f else 1f)).normalized()
        if (abs(normal.dot(span))>.085f+w*.055f) return null
        // Normalise signed zero so reversing the corner order and JSON restoration
        // produce the same board identity.
        n=Vec3f(n.x+0f,0f,n.z+0f)
        return ArtBoard(id,center+n*.023f,n,w,w/h,pane=true)
    }

    /** Refuse an explicit scan label for a door or opening, even inside the selected rectangle. */
    fun crossesOpening(b:ArtBoard, cast:(Vec3f,Vec3f)->MeshRaycastHit?):Boolean {
        for (row in 0..6) for(col in 0..6) {
            val origin=b.point((col+.5f)/7f,(row+.5f)/7f)+b.normal*.125f
            val label=cast(origin,b.normal * -1f)?.semanticCategory
            if (label==SemanticCategory.DOOR || label==SemanticCategory.OPENING) return true
        }
        return false
    }
}
