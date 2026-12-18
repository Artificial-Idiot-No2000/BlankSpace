package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.PaintableChunk
import com.blankcanvas.spatial.core.paint.MeshRaycastHit
import com.blankcanvas.spatial.core.audio.RoomTones
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class RoomDecorationTest {
    private val eye = Vec3f(0f,1.55f,0f)
    private val forward = Vec3f(0f,0f,-1f)
    private val room: (Vec3f,Vec3f,Float) -> Float? = { _, direction, _ ->
        if (direction == Vec3f.UP) 1.13f else null
    }

    @Test fun lowDetailLanternsKeepTheirSilhouetteAtLessThanTwoThirdsOfTheCost() {
        val mount=MobileMount.locate(eye,forward,room)!!
        val detailed=MobileGeometry.build(WorldVisualStyle.MIST_BAMBOO,mount)!!
        val light=MobileGeometry.build(WorldVisualStyle.MIST_BAMBOO,mount,true)!!
        assertTrue(light.triangles in 1000 until detailed.triangles*2/3)
        for(axis in 0..2) {
            fun range(buf:MobileGeometry.Buffers):Float {
                val indices=(axis until buf.positions.size step 3)
                return indices.maxOf { buf.positions[it] }-indices.minOf { buf.positions[it] }
            }
            assertEquals(range(detailed),range(light),.012f)
        }
    }

    @Test fun shadingIsLocalAndCoplanarSamplesDoNotDimTheCanvas() {
        val sampler=RoomLight()
        for(i in -2..2) for(j in -2..2) sampler.include(i*.08f,0f,j*.08f)
        assertEquals(1f,sampler.shade(0f,0f,0f,0f,1f,0f),.0001f)
        sampler.include(0f,.115f,0f)
        assertTrue(sampler.shade(0f,0f,0f,0f,1f,0f)<.93f)
        assertEquals(1f,sampler.shade(-1f,0f,0f,0f,1f,0f),.0001f)
    }

    @Test fun emulatorPickingHasBothWindingsOnEverySide() {
        val shell=PointerShell.build(Vec3f(-2f,0f,-3f),Vec3f(1f,2.7f,3f))
        assertEquals(24,shell.vertices.size)
        assertEquals(72,shell.indices.size)
        val triangles=shell.indices.asList().chunked(3)
        assertTrue(triangles.all { it.reversed() in triangles })
        assertTrue(shell.vertices.all { it.isFinite() })
    }

    @Test fun fixturesRequireHeadroomAndAnOpenSightline() {
        assertNull(MobileMount.locate(eye,forward) { _,_,_ -> null })
        assertNull(MobileMount.locate(eye,forward) { _,_,_ -> .33f })
        assertNull(MobileMount.locate(eye,forward) { _,dir,_ -> if (dir == Vec3f.UP) 1f else .55f })
        val opposite = MobileMount.locate(eye,forward) { o,dir,_ ->
            if (o.x>0f) .18f else room(o,dir,4f)
        }
        assertTrue(opposite!!.center.x < 0f)
    }

    @Test fun shallowRoomAllowsACloserMountAwayFromShelves() {
        val fixture = MobileMount.locate(eye,forward) { base,dir,limit ->
            when {
                dir == Vec3f.UP -> if (base.z < -1.3f) null else .51f
                -dir.z * limit >= 1.36f -> 1.36f / -dir.z
                else -> null
            }
        }
        requireNotNull(fixture)
        assertTrue(fixture.center.y > eye.y)
        assertTrue(fixture.center.z > -1.3f)
        assertTrue(fixture.world(Vec3f(0f,.34f,0f)).y < eye.y+.51f)
    }

    @Test fun themedModelsHaveRealDepthAndBoundedGeometry() {
        val mount = MobileMount.locate(eye, forward, room)!!
        val seen = hashSetOf<Int>()
        for (theme in WorldVisualStyle.entries) {
            val mesh = MobileGeometry.build(theme,mount)
            if (!theme.hasMobile) {
                assertNull(mesh)
                continue
            }
            requireNotNull(mesh)
            assertTrue("$theme ${mesh.triangles} triangles", mesh.triangles in 500..9000)
            assertEquals(mesh.triangles*12,mesh.colors.size)
            assertTrue(mesh.positions.all { it.isFinite() })
            val depth = ArrayList<Float>()
            for (i in mesh.positions.indices step 3) {
                val v = Vec3f(mesh.positions[i],mesh.positions[i+1],mesh.positions[i+2])
                assertTrue(v.y <= eye.y+1.131f)
                assertTrue(v.distanceSquaredTo(eye) > 1.2f)
                depth.add((v-mount.center).dot(mount.view))
            }
            assertTrue(depth.max() - depth.min() > .11f)
            seen.add(mesh.positions.contentHashCode())
        }
        assertEquals(3,seen.size)
    }

    @Test fun shelfNeedsRimClearanceAndSupportsAllThreeThemesAtBothLevelsOfDetail() {
        fun table(o:Vec3f,d:Vec3f,max:Float):MeshRaycastHit? {
            if(d.y>-.99f || o.y-.82f>max) return null
            return MeshRaycastHit("desk",o.copy(y=.82f),Vec3f.UP,o.y-.82f,SemanticCategory.TABLE)
        }
        assertNull(MobileMount.locateStand(eye,forward) { o,d,range ->
            if(o.y<1.45f) null else table(o,d,range)
        })
        val m=MobileMount.locateStand(eye,forward,::table)!!
        assertTrue(m.center.y in .82f.. .84f)
        for(theme in WorldVisualStyle.entries.filter { it.hasMobile }) {
            val mesh=MobileGeometry.ornament(theme,m)!!
            val economical=MobileGeometry.ornament(theme,m,true)!!
            assertTrue(mesh.positions.all { it.isFinite() })
            assertTrue(mesh.triangles in 600..6500)
            assertTrue(economical.triangles in 350 until mesh.triangles)
            assertTrue(MobileGeometry.build(theme,m,true)!!.triangles < MobileGeometry.build(theme,m)!!.triangles)
        }
    }

    @Test fun quietStereoLoopsHaveADistinctWaveformAndNoSeamPop() {
        val distinct=hashSetOf<Int>()
        for(theme in WorldVisualStyle.entries.filter { it.hasMobile }) {
            val pcm=RoomTones.make(theme)
            assertEquals(RoomTones.FRAMES*2,pcm.size)
            var energy=0.0
            var stereo=0
            for(i in pcm.indices step 2) {
                if(pcm[i]!=pcm[i+1]) stereo++
                energy+=pcm[i].toDouble()*pcm[i]
            }
            assertTrue(stereo>pcm.size/4)
            assertTrue(sqrt(energy/RoomTones.FRAMES) in 250.0..4500.0)
            assertTrue(abs(pcm.first()-pcm[pcm.size-2]) < 160)
            assertTrue(pcm.max().toInt()<20000)
            distinct.add(pcm.contentHashCode())
        }
        assertEquals(3,distinct.size)
    }

    @Test fun majorityLabelDoesNotDependOnFirstCorner() {
        val chair = SemanticCategory.CHAIR
        val other = SemanticCategory.OTHER
        assertEquals(chair,RoomObjectProfile.category(other,chair,chair))
        assertEquals(chair,RoomObjectProfile.category(chair,chair,other))
        assertEquals(other,RoomObjectProfile.category(other,chair,other))
    }

    private fun model(radii: List<Float>, label: SemanticCategory): PaintableChunk {
        val n = 32
        val coords = FloatArray(radii.size*n*3)
        val norm = FloatArray(coords.size)
        val idx = ArrayList<Int>()
        for ((j,r) in radii.withIndex()) for (k in 0 until n) {
            val a = k*PI.toFloat()*2/n
            val i = j*n+k
            coords[i*3] = cos(a)*r
            coords[i*3+1] = j*.078f
            coords[i*3+2] = sin(a)*r
            norm[3*i] = cos(a)
            norm[3*i+2] = sin(a)
            if (j > 0) {
                val next = j*n+(k+1)%n
                idx.addAll(listOf(i-n,i,next,next,next-n,i-n))
            }
        }
        return PaintableChunk(SpatialMeshChunkData("body","body",coords,norm,idx.toIntArray(),
            Array(radii.size*n) { label },label))
    }

    @Test fun denseSeatAndTallGlazeNeverBecomeFoliage() {
        val radii = List(12) { .22f }
        val chair = model(radii,SemanticCategory.CHAIR)
        assertNull(chair.roomZones[SurfaceZone.FOLIAGE.ordinal])
        assertNotNull(chair.roomZones[SurfaceZone.WOOD_HARD.ordinal])
        val vase = model(List(12) { .12f }, SemanticCategory.OTHER)
        assertNull(vase.roomZones[SurfaceZone.FOLIAGE.ordinal])
        assertNotNull(vase.roomZones[SurfaceZone.ACCENT_CERAMIC_METAL.ordinal])
        val unlabelled = model(radii,SemanticCategory.OTHER)
        assertNull(unlabelled.roomZones[SurfaceZone.FOLIAGE.ordinal])
    }

    @Test fun planterRetainsACeramicBodyAndSeparateCrown() {
        val c = model(listOf(.11f,.13f,.15f,.13f,.035f,.018f,.058f,.11f,.19f,.20f,.17f,.095f),SemanticCategory.OTHER)
        val zones = c.roomZones
        val base = zones[SurfaceZone.ACCENT_CERAMIC_METAL.ordinal]!!
        val leaves = zones[SurfaceZone.FOLIAGE.ordinal]!!
        assertTrue(base.vertices.any { it < 32 })
        assertTrue(leaves.vertices.none { it < 32*4 })
        assertEquals(c.data.indices.size,zones.filterNotNull().sumOf { it.indices.size })
    }
}
