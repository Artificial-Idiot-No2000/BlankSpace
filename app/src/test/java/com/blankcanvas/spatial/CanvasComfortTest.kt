package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.*
import com.pico.spatial.sense.base.SemanticLabelType
import org.junit.Test
import org.junit.Assert.*

class CanvasComfortTest {
    @Test fun bedAndSofaHaveIndependentLabelsButSameStatisticsGroup() {
        val bed=SemanticCategory.BED
        assertEquals(bed,SemanticCategory.fromPicoSemanticLabel(SemanticLabelType.BED))
        assertEquals(bed,SemanticCategory.fromTagString("bed_mattress"))
        assertNotEquals(bed,SemanticCategory.fromTagString("bedside_table"))
        assertNotEquals(bed,SemanticCategory.fromPicoSemanticLabel(SemanticLabelType.SOFA))
        assertEquals(bed.hudGroup,SemanticCategory.SOFA.hudGroup)
    }

    @Test fun lineupKeepsThreeAspectRatiosReachableWithoutTouchingTheirContents() {
        val eye=Vec3f(0f,1.68f,0f)
        val look=Vec3f(0f,0f,-1f)
        val source=listOf(.42f,1f,2.4f).mapIndexed { i,r ->
            ArtBoard.face(i+1,eye,look,r).copy(tint=100+i,roll=.9f)
        }
        val arranged=ArtBoard.lineup(source,eye,look)
        var edge=-1f
        for(i in source.indices) {
            val b=arranged[i]
            assertEquals(source[i].tint,b.tint)
            assertEquals(source[i].ratio,b.ratio,.0001f)
            val ray=(b.center-eye).normalized()
            assertEquals(b.id,ArtBoard.hit(arranged,eye,ray,4f)?.board)
            assertNull(ArtBoard.hit(arranged,eye,ray,.7f))
            val bounds=b.frame.corners().map { val p=it-eye; p.x/(-p.z) }
            assertTrue(bounds.min()>edge)
            edge=bounds.max()
            assertTrue(kotlin.math.abs(edge)<.714f)
        }
    }
}
