package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

/** Synthetic drawings only. Compare the actual renderer inputs in the two
 * coordinate systems. No screenshots, room scans or headset poses are needed. */
class ExhibitInkTest {
    private val finishes = InkFinish.entries.filter { it.animated }
    private val front = Vec3f(0f,0f,1f)
    private val tint = PaintColor(.12f,.53f,.98f)
    private fun saved(sp: SurfacePaintSnapshot) =
        PaintSnapshot("local","test",91L,0f,0f,0f,emptyList(),sp)

    private fun view(sp: SurfacePaintSnapshot, limit: Int = 131072, boards: List<BoardBackdrop> = emptyList()) =
        requireNotNull(Exhibit.build(saved(sp),emptyMap(),boards,playback=true)).scaled(limit)

    private fun stroke(f: InkFinish, air: Boolean): SurfacePaintBuffer {
        val mesh = InkMesh()
        val state = ToolOptions(finish=f,layer=1,opacity=.81f)
        var last: Contact? = null
        for (i in 0..16) {
            val next = Contact(Vec3f(.9f+i*.03f,.24f,-.45f),front,SemanticCategory.TABLE,"desk",air)
            mesh.segment(last,next,state,.021f,tint,i*.03f,9)
            last = next
        }
        return SurfacePaintBuffer(4096).also { assertEquals(mesh.faces.size,it.append(mesh)) }
    }

    @Test fun allFiveFinishesMatchTheEditorInAirAndOnSurfacesAfterGalleryRecentering() {
        assertEquals(5,finishes.size)
        for (f in finishes) for (air in listOf(false,true)) {
            val ink = stroke(f,air)
            val snap = ink.exportActiveSnapshot()
            // The interchange JSON rounds coordinates to millimetres. Compare
            // against the editor reopening that very same decoded work.
            val loaded = PaintSnapshotCodec.decode(PaintSnapshotCodec.encode(saved(snap))).surfacePaint
            val reopened = SurfacePaintBuffer(4096).also { it.restoreActiveSnapshot(loaded) }
            val art = view(loaded)
            val live = InkAnimation()
            val preview = InkAnimation()
            val origin = floatArrayOf(art.center.x,art.center.y,art.center.z)
            var previous: FloatArray? = null
            assertTrue(art.cues.isNotEmpty())
            assertTrue(art.cues.all { it.light.finish==f && it.light.air==air })
            for (sec in listOf(0f,.46f,1.37f)) {
                val n = live.frame(reopened,sec)
                assertEquals(n,preview.preview(art.cues,art.size,sec,false))
                assertTrue(n in 1..InkAnimation.CAPACITY)
                for (i in 0 until n*9)
                    assertTrue(abs(preview.positions[i]+origin[i%3]-live.positions[i])<.00001f)
                assertArrayEquals(live.colors.copyOf(n*12),preview.colors.copyOf(n*12))
                previous?.let { assertFalse(it.contentEquals(preview.positions)) }
                previous = preview.positions.copyOf()
            }
            assertArrayEquals(loaded.triangleCoords,reopened.exportActiveSnapshot().triangleCoords,0f)
            assertArrayEquals(loaded.triangleArgb,reopened.exportActiveSnapshot().triangleArgb)
            assertArrayEquals(snap.triangleCoords,ink.exportActiveSnapshot().triangleCoords,0f)
            assertArrayEquals(snap.triangleArgb,ink.exportActiveSnapshot().triangleArgb)
            assertArrayEquals(snap.attributes,ink.exportActiveSnapshot().attributes)
        }
    }

    private fun marks(n: Int, withAnchor: Boolean = true): SurfacePaintSnapshot {
        val coords = FloatArray(n*9)
        val flags = IntArray(n)
        for (i in 0 until n) {
            val x = .002f*i
            floatArrayOf(x,0f,0f, x+.005f,0f,0f, x,.005f,0f).copyInto(coords,9*i)
            val style = ToolOptions(finish=InkFinish.BLOOM).attributes(false,SemanticCategory.TABLE,n-i)
            flags[i] = if (withAnchor) style or InkStyle.ANCHOR else style
        }
        return SurfacePaintSnapshot(coords,IntArray(n){tint.toArgbInt()},attributes=flags)
    }

    @Test fun sortedRevealNeverShowsALaterStrokeAndRestartRemovesAllOldLights() {
        val snap = marks(7)
        snap.attributes[2] = snap.attributes[2] or 1
        snap.triangleArgb[3] = 0
        val art = view(snap.copy(visibleLayers=1))
        assertArrayEquals(intArrayOf(1,2,3,4,6,7),art.steps)
        assertEquals(listOf(0,1,2,4,5),art.cues.map { it.triangle })
        val overlay = InkAnimation()
        for (n in 0..art.size) {
            val visible = art.cues.count { it.triangle<n }
            assertEquals(visible*16,overlay.preview(art.cues,n,.48f,false))
        }
        assertEquals(0,overlay.preview(art.cues,0,.8f,false))
        assertTrue(overlay.positions.all { it==0f })
        assertEquals(16,overlay.preview(art.cues,1,1f,false))
        assertTrue(overlay.positions.drop(16*9).all { it==0f })
    }

    @Test fun limitsApplyAfterThinningAndEachCueStillBelongsToItsOwnDisplayedFace() {
        val art = view(marks(1024),217)
        assertEquals(217,art.size)
        assertTrue(art.cues.size in 25..InkAnimation.LIMIT)
        for (cue in art.cues) {
            assertEquals(art.coords[cue.triangle*9],cue.light.p.x+art.center.x,.000001f)
        }
        val frame = InkAnimation()
        assertEquals(art.cues.size*16,frame.preview(art.cues,art.size,0f,false))
        assertEquals(InkAnimation.CAPACITY/2,frame.preview(art.cues,art.size,.2f,true))
        assertTrue(frame.positions.drop(InkAnimation.CAPACITY/2*9).all { it==0f })
    }

    @Test fun economyKeepsSparseFinalFlowersThroughRevealReplayAndQualityChanges() {
        // A mixed work with 63 marks. In the preview's second sampling pass
        // a uniform stride used to retain only the middle flower.
        val snap = marks(63)
        for (i in snap.attributes.indices) {
            val finish = when {
                i < 29 -> InkFinish.GALAXY
                i < 45 -> InkFinish.AURORA
                i < 55 -> InkFinish.NEON
                i < 60 -> InkFinish.FIREFLY
                else -> InkFinish.BLOOM
            }
            snap.attributes[i] = ToolOptions(finish=finish)
                .attributes(false,SemanticCategory.TABLE,i+1) or InkStyle.ANCHOR
        }
        val art = view(snap)
        assertTrue(art.cues.size > InkAnimation.LIMIT/2)
        val frame = InkAnimation()
        for (economy in listOf(true,false,true)) {
            val before = frame.preview(art.cues,60,0f,economy)
            for (flowers in 1..3) {
                val n = frame.preview(art.cues,60+flowers,0f,economy)
                assertEquals(before+16*flowers,n)
                assertTrue(n <= if (economy) InkAnimation.CAPACITY/2 else InkAnimation.CAPACITY)
            }
            val start = frame.positions.copyOfRange(before*9,frame.triangles*9)
            frame.preview(art.cues,art.size,.93f,economy)
            assertFalse(start.contentEquals(frame.positions.copyOfRange(before*9,frame.triangles*9)))
            assertEquals(0,frame.preview(art.cues,0,1f,economy))
            assertTrue(frame.positions.all { it == 0f })
        }
    }

    @Test fun boardEdgesAndFixedPaperAreRespectedAndMissingBoardNeverFallsBackToAir() {
        val sheet = ArtBoard(2,Vec3f(.07f,.32f,-.6f),front,.52f,1f,roll=.31f)
        val backdrop = BoardBackdrop(sheet)
        for (f in finishes) {
            val mesh = InkMesh()
            val state = ToolOptions(finish=f,board=2)
            val a = sheet.contact(sheet.point(.01f,.5f))!!
            val b = sheet.contact(sheet.point(.995f,.5f))!!
            mesh.segment(null,a,state,.019f,tint,0f,17)
            mesh.segment(a,b,state,.019f,tint,(b.pos-a.pos).length(),17)
            val ink = SurfacePaintBuffer(18000)
            ink.append(sheet.clip(mesh))
            val snap = ink.exportActiveSnapshot()
            val art = view(snap,boards=listOf(backdrop))
            val frame = InkAnimation()
            assertEquals(0,frame.preview(art.cues,art.backdrop,0f,false))
            assertTrue(view(snap).cues.isEmpty())
            val n = frame.preview(art.cues,art.size,.53f,false)
            assertTrue(n>0)
            for (i in 0 until n*9 step 3) {
                val v = Vec3f(frame.positions[i],frame.positions[i+1],frame.positions[i+2])
                assertNotNull(f.title,sheet.contact(v+art.center))
            }
        }
    }

    @Test fun exportLegacyAndOrdinaryPaintKeepTheirOriginalStaticGeometry() {
        val snap = marks(12)
        val static = requireNotNull(Exhibit.build(saved(snap))).scaled(131072)
        val animated = view(snap)
        assertTrue(static.cues.isEmpty())
        assertEquals(12,animated.cues.size)
        fun bytes(art: Exhibit) = java.io.ByteArrayOutputStream().also { ExhibitGlb.write(art,it) }.toByteArray()
        assertArrayEquals(bytes(static),bytes(animated))
        assertTrue(view(snap.copy(attributes=IntArray(0))).cues.isEmpty())
        assertTrue(view(marks(12,false)).cues.isEmpty())
        for (f in SurfaceFinish.entries) {
            val pigment = f.sample(.17f,.52f,.2f,0f,1f,0f,tint)
            val flat = marks(4,false).copy(triangleArgb = IntArray(4){pigment.toArgbInt()},attributes=IntArray(4))
            val out = view(flat)
            assertTrue(out.cues.isEmpty())
            assertArrayEquals(flat.triangleArgb,out.rgba)
        }
    }
}
