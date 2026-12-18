package com.blankcanvas.spatial.core.paint

import com.blankcanvas.spatial.core.mesh.Vec3f
import org.junit.Assert.*
import org.junit.Test

class BoardExhibitTest {
    private val paper=ArtBoard(3,Vec3f.ZERO,Vec3f(0f,0f,-1f),ground=Ground.TINT,tint=0xff305867.toInt())
    private fun snap(ink:SurfacePaintSnapshot=SurfacePaintSnapshot())=PaintSnapshot("x","画板",1L,0f,0f,0f, emptyList(),
        surfacePaint=ink,setup=WorkSetup(boards=ArtBoard.encode(listOf(paper))))

    @Test fun paperAloneHasTwoFacesViewedFromPaintedSide() {
        assertEquals(paper.id,BoardBackdrop.single(snap())?.id)
        val picture=Exhibit.build(snap(),boards=listOf(BoardBackdrop(paper)))!!
        assertEquals(2,picture.size)
        assertEquals(paper.normal,picture.viewingAxis)
        assertTrue(picture.rgba.all{ it==paper.tint })
        assertNull(Exhibit.build(snap())) // no synthetic paint in cross-room migration
    }

    @Test fun tiltedSecondSheetCannotCoverEitherArmOfItsStroke() {
        val glass = paper.copy(ground = Ground.GLASS)
        val tilted = ArtBoard(2, Vec3f(1f,0f,0f), Vec3f(.6f,0f,-.8f))
        val vertices = FloatArray(18)
        for ((i,u) in listOf(.06f,.94f).withIndex()) {
            for ((j,p) in listOf(tilted.point(u,.23f), tilted.point(u+.01f,.23f),
                tilted.point(u,.32f)).withIndex()) {
                val k = 9*i + 3*j
                vertices[k] = p.x
                vertices[k+1] = p.y
                vertices[k+2] = p.z
            }
        }
        val ink = SurfacePaintSnapshot(vertices,intArrayOf(-2,-2),attributes=IntArray(2) { 2 shl 30 })
        val art = Exhibit.build(snap(ink),boards=listOf(BoardBackdrop(glass),BoardBackdrop(tilted)))!!
        for (picture in listOf(art, art.scaled(5))) {
            val order = ExhibitProjection(picture).backToFront.map { it.toInt() }
            assertTrue(order.indexOf(2) < order.indexOf(4))
            assertTrue(order.indexOf(3) < order.indexOf(4))
            if (picture === art) assertTrue(order.indexOf(3) < order.indexOf(5))
        }
        assertArrayEquals(vertices,art.coords.copyOfRange(36,54),0f)
    }

    @Test fun sheetGroupingRespectsOtherBoardsAndLeavesFreeInkInDepthOrder() {
        val near = paper.copy(center=Vec3f(0f,0f,-1f))
        val far = paper.copy(id=1,center=Vec3f(0f,0f,1f))
        val points = FloatArray(27) { if (it in 9..17 && it%3==2) 1f else 0f }
        val ink = SurfacePaintSnapshot(points,intArrayOf(-1,-2,-3),attributes=intArrayOf(0,1 shl 30,3 shl 30))
        val art = Exhibit.build(snap(ink),boards=listOf(BoardBackdrop(near),BoardBackdrop(far)))!!
        assertEquals(listOf(2,3,5,4,0,1,6),ExhibitProjection(art).backToFront.map { it.toInt() })
        assertNull(Exhibit.build(snap(ink))!!.sheetCenters)
    }

    @Test fun noHolesOnScaledCanvasAndNoFrontToBackMirroring() {
        val ink=SurfacePaintSnapshot(FloatArray(90),IntArray(10){-1},attributes=IntArray(10) { (3 shl 30) or (it shl 9) })
        assertNull(BoardBackdrop.single(snap(ink.copy(attributes=IntArray(10)))))
        val grid=BoardBackdrop(paper,2,1,intArrayOf(-1,-2))
        val exhibit=Exhibit.build(snap(ink),boards=listOf(grid))!!.scaled(7)
        assertEquals(7,exhibit.size)
        assertEquals(4,exhibit.backdrop)
        assertArrayEquals(intArrayOf(-1,-1,-2,-2),exhibit.rgba.copyOf(4))
        val view=ExhibitProjection(exhibit)
        assertTrue(view.x[0]<view.x[6])
        assertTrue(view.backToFront.take(4).all { it.toInt() in 0..3 })
    }
}
