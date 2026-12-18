package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.mesh.SemanticCategory.*
import com.blankcanvas.spatial.core.paint.*
import com.pico.spatial.sense.base.SemanticLabelType
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SurfaceAnalysisTest {
    @get:Rule val temp = TemporaryFolder()
    private val red = PaintColor(1f,0f,.2f)
    private val blue = PaintColor(0f,.1f,1f)
    private val player = PaintOwner.PLAYER
    private val normal = Vec3f(0f,0f,1f)
    private val wall = floatArrayOf(0f,0f,0f, 1f,0f,0f, 0f,1f,0f, 1f,1f,0f)
    private val quad = intArrayOf(0,1,2, 2,1,3)

    private fun data(p: FloatArray = wall, idx: IntArray = quad, type: SemanticCategory = TABLE,
        labels: Array<SemanticCategory> = Array(p.size/3) { type }, id: String="one", source: String="group") =
        SpatialMeshChunkData(id,id,p,FloatArray(p.size) { if (it%3==2) 1f else 0f },idx,
            labels,type,sourceGroupId=source)

    private fun mixed() = data(labels=arrayOf(TABLE,TABLE,CHAIR,CHAIR))

    private fun PaintableChunk.faces(vararg expected: Byte) {
        assertEquals(expected.size,triangleCount)
        for (t in expected.indices) for (j in 0..2)
            assertEquals("face $t corner $j",expected[t],getOwner(data.indices[t*3+j]))
    }

    @Test fun missingLabelsNeverDrawDiagonalsButNamedSeamsAndCreasesStayVisible() {
        fun edges(p: FloatArray, idx: IntArray, labels: Array<SemanticCategory>? = null): Set<Pair<Int,Int>> =
            RealMeshSource.extractFeatureContourEdges(p,idx,labels).asList().chunked(2)
                .map { minOf(it[0],it[1]) to maxOf(it[0],it[1]) }.toSet()
        val outer = setOf(0 to 1,1 to 3,2 to 3,0 to 2)
        val diagonal = 1 to 2
        for (bits in 0..15) {
            val raw = Array(4) { if (bits and (1 shl it)==0) WALL else OTHER }
            assertEquals(outer,edges(wall,quad,raw))
        }
        assertEquals(outer+diagonal,edges(wall,quad,arrayOf(WALL,WALL,WINDOW,WINDOW)))
        val folded=wall.copyOf().also { it[11]=2f }
        assertEquals(outer+diagonal,edges(folded,quad,arrayOf(OTHER,WALL,OTHER,OTHER)))

        // The same physical edge, separate texture vertices on each side.
        val p=wall+floatArrayOf(0f,1f,0f,1f,0f,0f)
        val idx=intArrayOf(0,1,2, 4,5,3)
        fun seam(a: SemanticCategory, b: SemanticCategory) {
            val labels=arrayOf(a,a,a,b,b,b)
            assertEquals(a!=b && a!=OTHER && b!=OTHER,diagonal in edges(p,idx,labels))
        }
        seam(WALL,WALL)
        seam(WALL,OTHER)
        seam(WALL,WINDOW)
        seam(WINDOW,WALL)
    }

    @Test fun localMissingVotesAreFilledFromOriginalNeighboursOnly() {
        val grid = wall+floatArrayOf(0f,2f,0f, 1f,2f,0f)
        val mesh = quad+intArrayOf(2,3,4,4,3,5)
        fun labels(vararg values: SemanticCategory): PaintableChunk {
            val e = VertexPaintEngine()
            val original = arrayOf(*values)
            val c = e.upsertChunk(data(grid,mesh,BED,original))
            assertArrayEquals(values, original)
            e.paintSemanticAtHit(c.id,BED,red,player,0)
            return c
        }
        labels(BED,BED,OTHER,OTHER,BED,BED).faces(player,player,player,player)
        val short = labels(BED,BED,OTHER,OTHER,OTHER,OTHER)
        short.faces(player,player,0,0)
        assertEquals(OTHER, short.faceCategory(2))
        val conflict = labels(BED,BED,OTHER,OTHER,CHAIR,CHAIR)
        conflict.faces(player,0,0,0)
        assertEquals(OTHER, conflict.faceCategory(1))
        assertEquals(CHAIR, conflict.faceCategory(3))
        labels(OTHER,OTHER,OTHER,OTHER,OTHER,OTHER).faces(0,0,0,0)
    }

    @Test fun unsupportedTriangleCannotBorrowAClassificationAtASharedCorner() {
        val e = VertexPaintEngine()
        val points = wall+floatArrayOf(-.3f,0f,0f, 0f,-.3f,0f)
        val c = e.upsertChunk(data(points,quad+intArrayOf(0,4,5),CHAIR,
            arrayOf(CHAIR,CHAIR,CHAIR,OTHER,OTHER,OTHER)))
        assertEquals(OTHER,c.faceCategory(2))
        e.paintSemanticAtHit(c.id,CHAIR,red,player,0,true)
        c.faces(player,player,0)
    }

    @Test fun aSecondSampleConfirmsAShallowStepButAnIsolatedSpikeDoesNot() {
        val panel=floatArrayOf(0f,0f,0f, 3f,0f,0f, 0f,2f,0f, 3f,2f,0f)
        fun fill(z: Float): PaintableChunk {
            val p=panel+floatArrayOf(3.48f,0f,.00095f, 3.48f,2f,z)
            val e=VertexPaintEngine()
            val c=e.upsertChunk(data(p,quad+intArrayOf(1,4,3,3,4,5),WALL))
            e.paintSemanticAtHit(c.id,WALL,red,player,0)
            return c
        }
        fill(.00091f).faces(player,player,0,0)
        fill(.00006f).faces(player,player,player,player)
    }

    @Test fun aShallowReturnAcrossAUvSeamNeedsIndependentEdgeEvidence() {
        val p = floatArrayOf(0f,0f,0f, 3f,0f,0f, 0f,2f,0f, 3f,2f,0f,
            3f,0f,0f, 3f,2f,0f, 3.5f,2f,.0007f, 3.5f,0f,.0007f,
            3.5f,-.004f,.00085f, 3.6f,0f,.0107f)
        fun fill(trim: Boolean): PaintableChunk {
            val ids = quad+intArrayOf(4,6,5, 4,7,6, 7,9,6)
            val e = VertexPaintEngine()
            val c = e.upsertChunk(data(p,if (trim) ids+intArrayOf(4,8,7) else ids,WALL))
            e.paintSemanticAtHit(c.id,WALL,red,player,0)
            return c
        }
        fill(false).faces(player,player,player,player,0)
        fill(true).faces(player,player,0,0,0,0)
    }

    @Test fun aLongThinWallEdgeRequiresARealCreaseToActAsABevel() {
        val p=floatArrayOf(0f,0f,0f, 3f,0f,0f, 0f,2f,0f, 3f,2f,0f,
            3.003f,0f,.00005f, 3.003f,2f,.00005f, 3.005f,0f,-.003f, 3.005f,2f,-.003f)
        val edge=quad+intArrayOf(1,4,3,3,4,5)
        fun fill(indices: IntArray): PaintableChunk {
            val e=VertexPaintEngine()
            val c=e.upsertChunk(data(p,indices,WALL))
            e.paintSemanticAtHit(c.id,WALL,red,player,0)
            return c
        }
        fill(edge).faces(player,player,player,player)
        fill(edge+intArrayOf(4,6,5,5,6,7)).faces(player,player,0,0,0,0)
    }

    @Test fun almostAlignedEdgeNeedsEvidenceOfTheNextBend() {
        fun fill(first: Float, second: Float): PaintableChunk {
            val p = floatArrayOf(0f,0f,0f, 3f,0f,0f, 0f,2f,0f, 3f,2f,0f,
                3.003f,0f,first, 3.003f,2f,second, 3.005f,0f,.003f, 3.005f,2f,.0042f)
            val e = VertexPaintEngine()
            val c = e.upsertChunk(data(p,quad+intArrayOf(1,4,3, 3,4,5, 4,6,5, 5,6,7),WALL))
            e.paintSemanticAtHit(c.id,WALL,red,player,0)
            return c
        }
        // One flat strip ending at a single sharp corner belongs to the wall.
        fill(0f,0f).faces(player,player,player,player,0,0)
        // The opposite end of this thin quad and the next facet turn twice.
        fill(.000002f,.0012f).faces(player,player,0,0,0,0)
    }

    @Test fun tiltedSeedDoesNotLoseTheFarEndOrIncludeTheEdgeReturn() {
        // The two large triangles meet on the diagonal. The outer edge of
        // the wall is 3 m from that pair. A short return stays inside the
        // distance band but has the wrong direction.
        val p = floatArrayOf(
            0f,0f,-.00045f,  4f,0f,.00045f,  0f,3f,-.00045f, 4f,3f,-.00045f,
            7f,0f,-.00045f,  7f,3f,-.00045f, -.004f,0f,.00025f, -.004f,3f,.00025f)
        val mesh = quad+intArrayOf(1,4,3, 3,4,5, 0,2,6, 6,2,7)
        for (target in listOf(0,3)) {
            val e = VertexPaintEngine()
            val c = e.upsertChunk(data(p,mesh,WALL))
            e.paintSemanticAtHit(c.id,WALL,red,player,target)
            c.faces(player,player,player,player,0,0)
        }
    }

    @Test fun twoUnlabelledTrianglesCannotCertifyEachOtherAtAPlantCorner() {
        val p = wall+floatArrayOf(-.01f,0f,0f, -.01f,-.01f,0f, 0f,-.01f,0f)
        val c = VertexPaintEngine().upsertChunk(data(p,quad+intArrayOf(0,4,5, 0,5,6),PLANT,
            arrayOf(PLANT,PLANT,PLANT,PLANT,OTHER,OTHER,OTHER)))
        assertEquals(OTHER,c.faceCategory(2))
        assertEquals(OTHER,c.faceCategory(3))
    }

    @Test fun tinyUnlabelledStripsNeedIndependentLabelsAtBothEnds() {
        // Two triangles with four consecutive missing vertices between
        // areas with original, agreeing evidence. No vote is propagated.
        val points=FloatArray(24) { i -> when (i%3) {
            0 -> .014f*((i/3)%2)
            1 -> .022f*((i/3)/2)
            else -> 0f
        } }
        val idx=quad+intArrayOf(2,3,4, 4,3,5, 4,5,6, 6,5,7)
        fun strip(end: SemanticCategory, scale: Float=1f): PaintableChunk {
            val p=FloatArray(points.size) { points[it]*scale }
            return VertexPaintEngine().upsertChunk(data(p,idx,PLANT,
                arrayOf(PLANT,PLANT,OTHER,OTHER,OTHER,OTHER,end,end)))
        }
        val fixed=strip(PLANT)
        for (i in 0..5) assertEquals(PLANT,fixed.faceCategory(i))
        for (i in 2..3) {
            assertEquals(OTHER,strip(OTHER).faceCategory(i))
            assertEquals(OTHER,strip(CHAIR).faceCategory(i))
            assertEquals(OTHER,strip(PLANT,8f).faceCategory(i))
        }
    }

    @Test fun sharedLeafEdgeCanHaveAnUnlabelledButWellObservedOppositeCorner() {
        // The middle triangle has lost all three labels. The edge on
        // the right sees one sample, the left facet sees two others.
        val p=floatArrayOf(0f,.01f,0f, .02f,.01f,0f, .01f,.02f,0f, 0f,.02f,0f,
            .02f,.02f,0f, -.01f,.01f,0f, .01f,.03f,0f)
        val idx=intArrayOf(0,1,2, 3,0,2, 1,4,2, 3,5,0, 2,6,3, 4,6,2)
        fun middle(label: SemanticCategory) = VertexPaintEngine().upsertChunk(
            data(p,idx,PLANT,arrayOf(OTHER,OTHER,OTHER,OTHER,PLANT,label,PLANT))).faceCategory(0)
        assertEquals(PLANT,middle(PLANT))
        assertEquals(OTHER,middle(CHAIR))
        assertEquals(OTHER,middle(OTHER))
    }

    @Test fun oneMissingUpholsteryFaceNeedsTwoEdgesNotPointContacts() {
        val p=floatArrayOf(0f,0f,0f, .02f,0f,0f, 0f,.03f,0f,
            .02f,-.01f,0f, -.02f,.02f,0f, -.01f,.04f,0f, .03f,-.01f,0f)
        val raw=arrayOf(OTHER,OTHER,OTHER,SOFA,SOFA,OTHER,OTHER)
        fun query(vararg edges: Int) = VertexPaintEngine().upsertChunk(
            data(p,intArrayOf(0,1,2)+edges,SOFA,raw)).faceCategory(0)
        assertEquals(SOFA,query(1,0,3, 0,2,4))
        assertEquals(OTHER,query(1,0,3, 0,2,3)) // same point seen twice
        assertEquals(OTHER,query(1,0,3, 0,5,4, 2,4,5)) // only one edge
        assertEquals(OTHER,query(1,0,3, 0,2,4, 0,1,6)) // ambiguous third face
    }

    @Test fun rawLabelAtATextureSeamCanSupportTheOtherSideOnlyOnce() {
        // The side shares its inner edge with the picture, using different UV indices.
        val p = wall+floatArrayOf(1f,0f,.12f, 1f,1f,.12f, 1f,1f,0f, 1f,0f,0f)
        val edges = quad+intArrayOf(4,6,5, 4,7,6)
        fun side(near: SemanticCategory, far: SemanticCategory, copy: SemanticCategory): PaintableChunk {
            val e = VertexPaintEngine()
            val c = e.upsertChunk(data(p,edges,WALL_ART,
                arrayOf(OTHER,near,OTHER,far,OTHER,OTHER,OTHER,copy)))
            e.paintSemanticAtHit(c.id,WALL_ART,red,player,1)
            return c
        }
        side(WALL_ART,WALL_ART,WALL_ART).faces(player,player,player,player)
        val one = side(WALL_ART,OTHER,WALL_ART)
        assertEquals(OTHER,one.faceCategory(2))
        assertEquals(OTHER,one.faceCategory(3))
        assertEquals(OTHER,side(WALL_ART,WALL_ART,CHAIR).faceCategory(2))
    }

    @Test fun leafEndsNeedASupportedRootAndCannotCrossAFoldOrGrowIndefinitely() {
        val base=floatArrayOf(0f,0f,0f, .02f,0f,0f, 0f,.018f,0f, .02f,.018f,0f,
            .01f,.038f,0f, .022f,.057f,0f)
        val edges=quad+intArrayOf(2,3,4,4,3,5)
        fun test(p: FloatArray, idx: IntArray=edges, end: SemanticCategory=OTHER): PaintableChunk {
            val labels=Array(p.size/3) { if (it<2) PLANT else OTHER }
            labels[5]=end
            return VertexPaintEngine().upsertChunk(data(p,idx,PLANT,labels))
        }
        // At the tip we need a narrower common edge than at the base.
        val taper=base.copyOf().also { it[12]=.014f; it[13]=.033f }
        val normal=test(taper)
        assertEquals(PLANT,normal.faceCategory(2))
        assertEquals(PLANT,normal.faceCategory(3))
        assertEquals(PLANT,test(taper,end=PLANT).faceCategory(3))
        val reverse=test(taper,intArrayOf(4,3,5, 2,3,4, 2,1,3, 0,1,2))
        assertEquals(PLANT,reverse.faceCategory(0))
        assertEquals(PLANT,reverse.faceCategory(1))
        assertEquals(OTHER,test(base).faceCategory(3))
        assertEquals(PLANT,test(base,end=PLANT).faceCategory(3))
        // A measured vertex can lie on the shared edge. The next triangle
        // still needs two independent observations, even across UV copies.
        val side=data(taper,edges,PLANT,arrayOf(PLANT,OTHER,PLANT,OTHER,PLANT,OTHER))
        assertEquals(PLANT,VertexPaintEngine().upsertChunk(side).faceCategory(3))
        assertEquals(OTHER,test(taper,end=WINDOW).faceCategory(3))
        val fold=taper.copyOf().also { it[15]=.01f; it[16]=.005f }
        assertEquals(OTHER,test(fold).faceCategory(3))
        val longer=test(taper+floatArrayOf(.033f,.056f,0f),edges+intArrayOf(4,5,6))
        assertEquals(OTHER,longer.faceCategory(4))
    }

    @Test fun onlyThinTipsWithDirectSupportCanTolerateAnUncertainNormal() {
        fun tip(y: Float,z: Float, sample: SemanticCategory = PLANT): SemanticCategory {
            val p = FloatArray(wall.size) { wall[it]*.02f }+floatArrayOf(.01f,.02f+y,z)
            val labels = arrayOf(PLANT,sample,OTHER,OTHER,OTHER)
            val c = VertexPaintEngine().upsertChunk(data(p,quad+intArrayOf(2,3,4),PLANT,labels))
            return c.faceCategory(2)
        }
        assertEquals(PLANT,tip(.0011f,.0012f))
        assertEquals(OTHER,tip(.0011f,.0012f,OTHER))
        assertEquals(OTHER,tip(-.0011f,.0012f))
        assertEquals(OTHER,tip(.0004f,.0012f))
        assertEquals(OTHER,tip(.011f,.012f))
    }

    @Test fun tinyLeafEndNeedsOriginalPlantEvidenceAcrossTheEdge() {
        val strip = quad+intArrayOf(2,3,4, 0,5,6)
        fun leaf(height: Float, tip: SemanticCategory = OTHER): PaintableChunk {
            val p = FloatArray(wall.size) { wall[it]*.02f }+
                floatArrayOf(.01f,height,0f, -.01f,0f,0f, 0f,-.01f,0f)
            val labels = arrayOf(PLANT,PLANT,OTHER,OTHER,tip,OTHER,OTHER)
            val e = VertexPaintEngine()
            val c = e.upsertChunk(data(p,strip,PLANT,labels))
            e.paintSemanticAtHit(c.id,PLANT,red,player,0)
            assertEquals(OTHER,c.faceCategory(3)) // contact at one labelled corner
            return c
        }
        leaf(.04f).faces(player,player,player,0)
        leaf(.12f).faces(player,player,0,0)
        leaf(.04f,WINDOW).faces(player,0,0,0)
    }

    @Test fun shallowContinuousLeanOnATallPanelIsNotASecondWall() {
        // The small slope is consistent over the entire wall. A separate
        // connected bevel forces the full plane check instead of the flat path.
        val p = floatArrayOf(
            0f,0f,0f, 4f,0f,0f, 0f,3f,.0009f, 4f,3f,.0009f,
            0f,6f,.0018f, 4f,6f,.0018f, 0f,9f,.0027f, 4f,9f,.0027f,
            -.1f,0f,.015f)
        val e = VertexPaintEngine()
        val c = e.upsertChunk(data(p,quad+intArrayOf(2,3,4, 4,3,5, 4,5,6, 6,5,7, 0,2,8),WALL))
        e.paintSemanticAtHit(c.id,WALL,red,player,0)
        c.faces(player,player,player,player,player,player,0)
    }

    @Test fun broadAlmostFlatWallDoesNotPickUpTheAdjacentBevel() {
        val p = wall.copyOf().also { it[11]=.0005f }+floatArrayOf(1.20f,0f,.009f,1.20f,1f,.009f)
        val e = VertexPaintEngine()
        val c = e.upsertChunk(data(p,quad+intArrayOf(1,4,3,3,4,5),WALL))
        e.paintSemanticAtHit(c.id,WALL,red,player,0)
        c.faces(player,player,0,0)
    }

    @Test fun missingVotesRequireTwoDistinctSourcesAndDoNotPropagate() {
        fun type(end: SemanticCategory) = VertexPaintEngine().upsertChunk(
            data(labels=arrayOf(TABLE,OTHER,OTHER,end))).faceCategory(0)
        assertEquals(TABLE,type(TABLE))
        assertEquals(OTHER,type(CHAIR))
        assertEquals(OTHER,type(OTHER))
        val coincident = wall.copyOf().also { it[9]=0f; it[10]=0f }
        val c = VertexPaintEngine().upsertChunk(data(coincident,labels=arrayOf(TABLE,OTHER,OTHER,TABLE)))
        assertEquals(OTHER,c.faceCategory(0))
    }

    @Test fun floorSliverCanCloseAnEdgeButCannotReachAnotherLevel() {
        val p = floatArrayOf(0f,0f,0f, 1f,0f,0f, 0f,0f,-1f,
            .40f,.00055f,.00002f, 0f,.04f,0f, 1f,.04f,0f)
        val e = VertexPaintEngine()
        val c = e.upsertChunk(data(p,intArrayOf(0,1,2, 0,1,3, 0,3,4, 3,4,5),FLOOR))
        e.paintSemanticAtHit(c.id,FLOOR,red,player,0)
        c.faces(player,player,0,0)
    }

    @Test fun longNarrowLampSupportIsNotACompetingShade() {
        val mesh = SubdividedMeshBuilder(LAMP).apply {
            addBox(Vec3f(0f,1.32f,0f),Vec3f(.42f,.24f,.36f),.15f)
            addSubdividedQuad(Vec3f(0f,1.2f,0f),Vec3f(.9f,-1.15f,0f),Vec3f(0f,0f,.1f),.09f)
        }.build("lamp","lamp")
        val e = VertexPaintEngine()
        val c = e.upsertChunk(mesh)
        assertEquals(c.vertexCount,e.paintSemanticAtHit(c.id,LAMP,red,player,0,true))
    }

    @Test fun crackedCornerRequiresTwoDistinctEdgesAndAUniquePartner() {
        // A square panel and a matching L shaped surround, with separate UV coordinates.
        fun result(z: Float, stacked: Boolean=false, third: Boolean=false, oneSide: Boolean=false): PaintableChunk {
            val rim = floatArrayOf(1f,0f,z, 2f,0f,z, 1f,1f,z, 2f,1f,z,
                0f,1f,z, 0f,2f,z, 2f,2f,z)
            val outer = if (oneSide) quad else quad+intArrayOf(4,2,5,5,2,3,5,3,6)
            val other = if (stacked) wall.mapIndexed { i,v -> if (i%3==2) z else v }.toFloatArray() else rim
            fun offset(by: Int) = (if (stacked) quad else outer).map { it+by }.toIntArray()
            val p = wall+other+(if (third) rim.mapIndexed { i,v -> if(i%3==2) -z else v }.toFloatArray() else floatArrayOf())
            val idx = quad+offset(4)+(if (third) offset(11) else intArrayOf())
            val e = VertexPaintEngine()
            val c = e.upsertChunk(data(p,idx,DOOR))
            e.paintSemanticAtHit(c.id,DOOR,red,player,0)
            return c
        }
        result(.0006f).faces(player,player,player,player,player,player,player)
        result(.0006f,stacked=true).faces(player,player,0,0)
        result(.0006f,oneSide=true).faces(player,player,0,0)
        result(.0006f,third=true).faces(player,player,0,0,0,0,0,0,0,0,0,0)
        result(.003f).faces(player,player,0,0,0,0,0)
    }

    @Test fun picoLabelsStayDistinctWhileHudAndOldOrdinalsRemainStable() {
        assertEquals(listOf(WALL,FLOOR,CEILING,TABLE,SOFA,CHAIR,LAMP,CABINET,OTHER,BED),
            SemanticCategory.entries.take(10))
        for (label in SemanticLabelType.entries) {
            val expected = when (label.name) {
                "UNKNOWN", "HUMAN" -> OTHER
                "VIRTUAL_WALL" -> WALL
                else -> SemanticCategory.valueOf(label.name)
            }
            assertEquals(label.name,expected,SemanticCategory.fromPicoSemanticLabel(label))
        }
        assertEquals(OTHER,SemanticCategory.fromPicoSemanticLabel(null))
        assertEquals(WALL.hudGroup,WINDOW.hudGroup)
        assertEquals(FLOOR.hudGroup,STAIRWAY.hudGroup)
        assertEquals(CHAIR.hudGroup,SCREEN.hudGroup)
    }

    @Test fun importedNamesRespectNounBoundariesAndChinese() {
        mapOf("WallLamp.022" to LAMP,"ground_floor_Light" to LAMP,"desk-lamp" to LAMP,
            "wall.art" to WALL_ART,"bedside table" to TABLE,"Bedroom.Room" to OTHER,
            "TABLET" to SCREEN,"lightweight" to OTHER,"bookcase" to CABINET,
            "oak bookshelf_2" to CABINET,"床头柜" to CABINET,"書櫃" to CABINET,"茶几" to TABLE,
            "窗簾" to CURTAIN,"床头灯" to LAMP,"玄关门" to DOOR,"悬挂画框" to WALL_ART,
            "空调" to AIR_CONDITIONER, "辦公椅" to CHAIR, "花盆" to PLANT,
            "床铺" to BED,"天花板" to CEILING,"墙面" to WALL,"窗户" to WINDOW
        ).forEach { (tag,expected) -> assertEquals(tag,expected,SemanticCategory.fromTagString(tag)) }
    }

    @Test fun subdividedTriangleConnectionsComeFromOriginalEdgesAndRespectCorners() {
        fun build(type: SemanticCategory, turn: Boolean): PaintableChunk {
            val builder=SubdividedMeshBuilder(type)
            val a=Vec3f.ZERO
            val b=Vec3f(.2f,0f,0f)
            builder.addSubdividedTriangle(a,b,Vec3f(0f,.1f,0f),.14f)
            builder.addSubdividedTriangle(b,a,if (turn) Vec3f(0f,0f,.51f) else Vec3f(0f,-.51f,0f),.14f)
            val e=VertexPaintEngine()
            val c=e.upsertChunk(builder.build("group","group"))
            assertEquals(21,c.vertexCount)
            assertEquals(20,c.triangleCount)
            e.paintSemanticAtHit(c.id,type,red,player,0)
            return c
        }
        for (c in listOf(build(TABLE,false),build(TABLE,true),build(WALL,false))) {
            assertEquals(21,c.exportSparseSnapshot().size)
            assertEquals(12,c.regions.borders.sumOf { Integer.bitCount(it.toInt()) })
        }
        val split=build(WALL,true)
        assertEquals(6,split.exportSparseSnapshot().size)
        assertEquals(18,split.regions.borders.sumOf { Integer.bitCount(it.toInt()) })
    }

    @Test fun roomLabelsSurviveNestedObjMaterialGroupsAndJsonImports() {
        val obj=CustomRoomLoader.parseObjMesh("""
            v 0 0 0
            v .2 0 0
            v 0 .1 0
            v 0 0 .1
            o TV Stand
            g wood
            f 1 2 3
            o 床头灯
            g wood
            f -2 -3 -1 # wall
        """.trimIndent())
        assertEquals(listOf(CABINET,LAMP),obj.map { it.primaryCategory })
        assertEquals(listOf("obj_wood","obj_wood_2"),obj.map { it.id })
        val boxes = CustomRoomLoader.parseRoomJson("""
            {"boxes":[
                {"id":"电视柜","center":[0,0,0],"size":[1,1,1]},
                {"id":"電視櫃","label":"屏幕","center":[0,1,0],"size":[1,1,0.04]}
            ]}
        """.trimIndent())
        assertEquals(listOf(CABINET,SCREEN),boxes.map { it.primaryCategory })
        assertEquals(CABINET,SemanticCategory.fromTagString("客厅电视机柜"))
        assertEquals(CABINET,SemanticCategory.fromTagString("TVStand.Low.011"))
    }

    @Test fun incompleteTrianglesCannotCrashNormalsOrBecomeVisibleOutlines() {
        val invalid = quad+intArrayOf(-1,0,1,2,3,12,1,2)
        assertArrayEquals(RealMeshSource.computeSmoothNormals(wall,quad),
            RealMeshSource.computeSmoothNormals(wall,invalid),0f)
        assertArrayEquals(RealMeshSource.extractFeatureContourEdges(wall,quad),
            RealMeshSource.extractFeatureContourEdges(wall,invalid))
    }

    @Test fun mixedEdgeSeparatesBothSidesAndKeepsExactArea() {
        val e=VertexPaintEngine()
        val original=mixed()
        val c=e.upsertChunk(original)
        assertEquals(4,original.vertexCount)
        assertArrayEquals(quad,original.indices)
        assertEquals(6,c.vertexCount)
        assertEquals(1f,c.totalArea,1e-6f)
        assertEquals(.5f,c.getTotalAreaForGroup(SemanticHudGroup.TABLE),1e-6f)
        assertEquals(3,e.paintSemanticAtHit(c.id,TABLE,red,player,0))
        c.faces(player,0)
        assertEquals(.5f,c.playerArea,1e-6f)
        assertEquals(0,e.paintSemanticAtHit(c.id,TABLE,red,player,0))
        assertEquals(3,e.paintAllBySemantic(CHAIR,blue,PaintOwner.AI))
        c.faces(player,PaintOwner.AI)
        assertEquals(.5f,c.aiArea,1e-6f)
        assertEquals(3,e.paintAllBySemantic(TABLE,PaintColor.WHITE,PaintOwner.UNPAINTED))
        c.faces(0,PaintOwner.AI)
        assertEquals(0f,c.playerArea,1e-6f)
    }

    @Test fun ambiguousFaceCannotTintANeighbour() {
        val e=VertexPaintEngine()
        val c=e.upsertChunk(data(labels=arrayOf(FLOOR,TABLE,CHAIR,TABLE)))
        assertEquals(OTHER,c.faceCategory(0))
        assertEquals(TABLE,c.faceCategory(1))
        assertEquals(3,e.paintSemanticAtHit(c.id,OTHER,red,player,0))
        c.faces(player,0)
        assertEquals(0,e.paintSemanticAtHit(c.id,OTHER,red,player,1))
        assertEquals(0,e.paintSemanticAtHit(c.id,TABLE,red,player,512))
        assertEquals(0,e.paintSemanticAtHit(c.id,OTHER,red,player,-5))
    }

    @Test fun oneCornerNeverJoinsThreeComponents() {
        val e=VertexPaintEngine()
        val c=e.upsertChunk(data(floatArrayOf(0f,0f,0f, 1f,0f,0f, 0f,1f,0f,
            -1f,0f,0f, 0f,-1f,0f, 0f,0f,1f, 1f,0f,1f),
            intArrayOf(0,1,2,0,3,4,0,5,6)))
        assertEquals(9,c.vertexCount)
        assertEquals(3,e.paintSemanticAtHit(c.id,TABLE,red,player,1,true))
        c.faces(0,player,0)
        val saved=c.snapshotBaseCoat()
        c.resetToWhite()
        c.restoreBaseCoat(saved)
        c.faces(0,player,0)
        c.applySparseSnapshot(listOf(PaintedVertexRecord(0,player,red.toArgbInt())))
        assertEquals(3,(0 until c.vertexCount).count { c.getOwner(it)==player })
    }

    @Test fun roomIdentityUsesRawGeometryAndOldColorsExpandOnlyAtSeams() {
        val e=VertexPaintEngine()
        val c=e.upsertChunk(mixed())
        val key=RoomIdentity.key(e.snapshotChunks())
        assertEquals(RoomIdentity.key(listOf(PaintableChunk(data()))),key)
        val legacy=PaintSnapshot("work","legacy",1,0f,0f,0f,
            listOf(ChunkPaintSnapshot("one",listOf(PaintedVertexRecord(2,player,red.toArgbInt())))),roomKey=key)
        assertTrue(RoomIdentity.compatible(legacy,listOf(c),key))
        e.restoreSnapshot(legacy)
        assertEquals(2,(0 until c.vertexCount).count { c.getOwner(it)==player })
        assertEquals(2,Exhibit.build(legacy,mapOf(c.id to c.data))!!.size)
        val bad=legacy.copy(chunks=listOf(ChunkPaintSnapshot(c.id,
            listOf(PaintedVertexRecord(9999,player,-1)))))
        assertFalse(RoomIdentity.compatible(bad,listOf(c),key))
        assertFalse(RoomSource(key,mapOf(c.id to c.data)).matches(bad))
    }

    @Test fun currentSplitColorsRoundTripInBothFormatsAndGlbHasNoOppositeFace() {
        val e=VertexPaintEngine()
        val c=e.upsertChunk(mixed())
        val key=RoomIdentity.key(e.snapshotChunks())
        e.paintSemanticAtHit(c.id,TABLE,red,player,0)
        val first=e.exportSnapshot("first","first",42L).copy(roomKey=key)
        val firstCoat=c.snapshotBaseCoat()
        e.paintSemanticAtHit(c.id,CHAIR,blue,player,1)
        val second=e.exportSnapshot("second","second",43L).copy(roomKey=key)
        val secondCoat=c.snapshotBaseCoat()
        c.restoreBaseCoat(firstCoat)
        c.faces(player,0)
        c.restoreBaseCoat(secondCoat)
        c.faces(player,player)
        val disk=PaintSnapshotStorage(temp.newFolder())
        disk.save(first)
        for (snap in listOf(disk.load("first"),PaintSnapshotCodec.decode(PaintSnapshotCodec.encode(first)))) {
            assertTrue(RoomIdentity.compatible(snap,listOf(c),key))
            assertEquals(1,e.restoreSnapshot(snap))
            c.faces(player,0)
            val art=Exhibit.build(snap,mapOf(c.id to c.data))!!
            assertEquals(1,art.size)
            assertEquals(red.toArgbInt(),art.rgba.single())
        }
        e.restoreSnapshot(second)
        assertEquals(listOf(red.toArgbInt(),blue.toArgbInt()),
            Exhibit.build(second,mapOf(c.id to c.data))!!.rgba.toList())
        assertFalse(RoomIdentity.compatible(first,listOf(PaintableChunk(data())),key))
    }

    @Test fun architecturalCornersBlockOnlyComponentFillAndOppositeWindingStillConnects() {
        val e=VertexPaintEngine()
        val idx=intArrayOf(0,1,2, 0,2,3)
        val corner=floatArrayOf(0f,0f,0f, 1f,0f,0f, 0f,1f,0f, 0f,0f,1f)
        val first=e.upsertChunk(data(corner,idx,WALL))
        assertEquals(3,e.paintSemanticAtHit(first.id,WALL,red,player,0,true))
        first.faces(player,0)
        assertEquals(3,e.paintAllBySemantic(WALL,red,player))
        first.faces(player,player)
        val cabinet=e.upsertChunk(data(corner,idx,CABINET))
        assertEquals(4,e.paintSemanticAtHit(cabinet.id,CABINET,red,player,0))
        cabinet.faces(player,player)
        val flip=e.upsertChunk(data(idx=intArrayOf(0,1,2, 3,1,2),type=WALL))
        assertEquals(4,e.paintSemanticAtHit(flip.id,WALL,red,player,1))
        assertEquals(4,flip.vertexCount)
        flip.faces(player,player)
    }

    @Test fun uvSeamsWeldAcrossRoundingCellsButThinLayersStaySeparate() {
        fun run(z: Float, source: String) : Int {
            val e=VertexPaintEngine()
            e.upsertChunk(data(floatArrayOf(0f,0f,.00049f,1f,0f,.00049f,0f,1f,.00049f),intArrayOf(0,1,2)))
            e.upsertChunk(data(floatArrayOf(1f,0f,z,0f,1f,z,1f,1f,z),intArrayOf(0,1,2),id="two",source=source))
            return e.paintSemanticAtHit("one",TABLE,red,player,0)
        }
        assertEquals(6,run(.00051f,"group"))
        assertEquals(3,run(.00049f,"independent"))
        assertEquals(3,run(.00085f,"group"))
    }

    @Test fun narrowSolidStripsSurviveWeldingAndCoincidentUvCopies() {
        val h = .00008f
        val p = floatArrayOf(0f,0f,0f, .12f,0f,0f, 0f,h,0f, .12f,h,0f,
            0f,h,0f, .12f,h,0f, 0f,.05f,0f, .12f,.05f,0f,
            0f,.05f,.00002f, .12f,.05f,.00002f, .06f,.09f,0f)
        for (reversed in listOf(false,true)) {
            val idx = quad+intArrayOf(4,5,6, 6,5,7, 8,9,10)
            val e = VertexPaintEngine()
            val c = e.upsertChunk(data(p,if (reversed) idx.reversedArray() else idx,LAMP))
            e.paintSemanticAtHit(c.id,LAMP,red,player,0)
            c.faces(player,player,player,player,player)
        }
    }

    @Test fun narrowEdgeColoursFromSeparateFacesRemainEditable() {
        val p = floatArrayOf(0f,0f,0f, .12f,0f,0f, 0f,.00008f,0f, .12f,.00008f,0f)
        val e = VertexPaintEngine()
        val c = e.upsertChunk(data(p,quad,LAMP))
        val old = listOf(PaintedVertexRecord(4+2,player,red.toArgbInt()),
            PaintedVertexRecord(4+3,player,blue.toArgbInt()))
        c.applySparseSnapshot(old)
        val a = c.data.indices[2]
        val b = c.data.indices[3]
        assertEquals(red.toArgbInt(),c.getVertexColorArgb(a))
        assertEquals(blue.toArgbInt(),c.getVertexColorArgb(b))
        e.paintSemanticAtHit(c.id,LAMP,red,player,0)
        c.faces(player,player)
        assertEquals(red.toArgbInt(),c.getVertexColorArgb(b))
    }

    @Test fun meaningfulLabelsAreDistinctEvenInTheSameHudGroup() {
        val e=VertexPaintEngine()
        for ((i,cat) in listOf(WALL,WINDOW,DOOR,CURTAIN,WALL_ART,BEAM,COLUMN,CEILING).withIndex())
            e.upsertChunk(data(type=cat,id="wall$i"))
        assertEquals(4,e.paintAllBySemantic(WALL,red,player))
        assertEquals(1,e.snapshotChunks().count { it.playerArea>0f })
        assertEquals(4,e.paintSemanticAtHit("wall2",DOOR,red,player,0,true))
        assertEquals(2,e.snapshotChunks().count { it.playerArea>0f })
    }

    @Test fun unlabelledRoomStopsAtCornerWithoutSplittingAnObjectFromTheSameScan() {
        val corner = floatArrayOf(0f,0f,0f, 3f,0f,0f, 0f,2.5f,0f, 3f,2.5f,0f,
            3f,0f,-3f, 3f,2.5f,-3f)
        val panel = quad+intArrayOf(1,4,3, 3,4,5)
        val small = FloatArray(corner.size) { i -> corner[i]*.15f+if (i%3==0) 5f else 0f }
        val mesh = panel+IntArray(panel.size) { panel[it]+6 }
        for (type in listOf(OTHER,CABINET)) {
            val e = VertexPaintEngine()
            val c = e.upsertChunk(data(corner+small,mesh,type))
            val expected = if (type == OTHER) WALL else CABINET
            assertEquals(expected,c.faceCategory(0))
            e.paintSemanticAtHit(c.id,expected,red,player,0)
            val side = if (type == OTHER) 0.toByte() else player
            c.faces(player,player,side,side,0,0,0,0)
            assertEquals(type,c.faceCategory(4))
            e.paintSemanticAtHit(c.id,type,red,player,4)
            c.faces(player,player,side,side,player,player,player,player)
        }
    }

    @Test fun floorInferenceExcludesSmallMatsRaisedTablesAndKnownFurniture() {
        fun panel(extent: Float, height: Float, type: SemanticCategory): SemanticCategory {
            val p = floatArrayOf(0f,height,0f, extent,height,0f, 0f,height,-extent, extent,height,-extent)
            return VertexPaintEngine().upsertChunk(data(p,quad,type)).faceCategory(0)
        }
        assertEquals(FLOOR,panel(5f,.15f,OTHER))
        assertEquals(OTHER,panel(2.5f,.15f,OTHER))
        assertEquals(OTHER,panel(5f,.78f,OTHER))
        assertEquals(TABLE,panel(5f,.15f,TABLE))
    }

    @Test fun tallPleatedSurfaceIsNotARoomCorner() {
        val p = FloatArray(17*6)
        val triangles = IntArray(16*6)
        for (i in 0..16) {
            val z = if (i%2==0) 0f else .2f
            floatArrayOf(i*.22f,.2f,z, i*.22f,3.2f,z).copyInto(p,i*6)
            if (i<16) {
                val b = i*2
                intArrayOf(b,b+2,b+1, b+1,b+2,b+3).copyInto(triangles,i*6)
            }
        }
        val e = VertexPaintEngine()
        val c = e.upsertChunk(data(p,triangles,OTHER))
        assertEquals(OTHER,c.faceCategory(0))
        assertEquals(c.vertexCount,e.paintSemanticAtHit(c.id,OTHER,red,player,0))
    }

    @Test fun largeOverheadPlaneGetsACeilingButSmallShelvesAndDesksDoNot() {
        fun plan(w: Float, y: Float, type: SemanticCategory,reverse: Boolean=false): PaintableChunk {
            val p=floatArrayOf(0f,y,0f, w,y,0f, 0f,y,w, w,y,w)
            return PaintableChunk(data(p,if(reverse)quad.reversedArray() else quad,type))
        }
        assertEquals(CEILING,plan(2f,2.6f,WALL).faceCategory(0))
        assertEquals(CEILING,plan(2f,2.6f,WALL,true).faceCategory(1))
        assertEquals(WALL,plan(.5f,2.6f,WALL).faceCategory(0))
        assertEquals(TABLE,plan(2f,2.6f,TABLE).faceCategory(0))
        assertEquals(OTHER,plan(2f,.086f,OTHER).faceCategory(0))
    }

    @Test fun pictureOrientationIsIndependentOfRoomRotation() {
        fun panel(degrees: Double, kind: SemanticCategory): PaintableChunk {
            val t=Math.toRadians(degrees)
            val x=kotlin.math.cos(t).toFloat();val z=kotlin.math.sin(t).toFloat()
            val p=floatArrayOf(0f,1f,0f,x,1f,z,0f,1.6f,0f,x,1.6f,z)
            return PaintableChunk(data(p,quad,kind))
        }
        for (deg in listOf(0.0,17.0,90.0,135.0)) {
            assertEquals(WALL_ART,panel(deg,LAMP).faceCategory(0))
            assertEquals(SCREEN,panel(deg,SCREEN).faceCategory(0))
            assertEquals(WINDOW,panel(deg,WINDOW).faceCategory(0))
        }
    }

    @Test fun tipHighlightIsCachedBoundedAndFacesTheViewer() {
        val e=VertexPaintEngine()
        val c=e.upsertChunk(data(type=WALL))
        val hit=MeshRaycastHit(c.id,Vec3f(.2f,.2f,0f),normal,1f,WALL,0)
        val visible=e.previewFill(hit,red,false,normal)!!
        assertEquals(8,visible.faces.size)
        assertTrue(visible.faces.all { it.a.z>0f })
        assertSame(visible,e.previewFill(hit.copy(faceIndex=1),red,false,normal))
        val back=e.previewFill(hit,red,false,normal * -1f)!!
        assertTrue(back.faces.all { it.a.z<0f })
        assertNotSame(visible,back)
        assertTrue(c.exportSparseSnapshot().isEmpty())
        e.removeChunk(c.id)
        assertNull(e.previewFill(hit,red))
        e.upsertChunk(data(type=BED))
        assertNull(e.previewFill(hit,red))
        val big=SubdividedMeshBuilder(WALL).apply {
            addSubdividedQuad(Vec3f.ZERO,Vec3f(3f,0f,0f),Vec3f(0f,2f,0f),.04f)
        }.build("wide","wide")
        SpatialTileSplitter.splitLargeChunkIfNeeded(big).forEach { e.upsertChunk(it) }
        val a=e.snapshotChunks().first { it.primaryCategory==WALL }
        val wide=e.previewFill(hit.copy(chunkId=a.id),red)!!
        assertTrue(wide.faces.size in 1..1024)
        assertTrue(wide.faces.any { it.b.x>2.9f })
        assertTrue(wide.faces.any { it.b.x<.1f })
    }

    private fun lamp(second: Boolean): SpatialMeshChunkData = SubdividedMeshBuilder(LAMP).apply {
        addBox(Vec3f(0f,1.32f,0f),Vec3f(.42f,.24f,.36f),.15f)
        addBox(Vec3f(0f,.60f,0f),Vec3f(.014f,1.20f,.014f),.075f)
        addBox(Vec3f(0f,.01f,0f),Vec3f(.24f,.02f,.24f),.04f)
        if (second) addBox(Vec3f(.43f,1.32f,0f),Vec3f(.42f,.24f,.36f),.15f)
    }.build("lamp","lamp")

    @Test fun assembledLampIncludesItsStandButAmbiguousLampsRemainSeparate() {
        for (ambiguous in listOf(false,true)) {
            val e=VertexPaintEngine()
            val c=e.upsertChunk(lamp(ambiguous))
            val h=e.raycast(Vec3f(0f,1.3f,1f),Vec3f(0f,0f,-1f))!!
            assertEquals(LAMP,h.semanticCategory)
            val part=e.paintSemanticAtHit(c.id,LAMP,red,player,h.faceIndex)
            assertTrue(part in 1 until c.vertexCount)
            e.resetAllToWhite()
            val full=e.paintSemanticAtHit(c.id,LAMP,red,player,h.faceIndex,true)
            if (ambiguous) assertEquals(part,full) else assertEquals(c.vertexCount,full)
        }
    }

    @Test fun separateStoolsAndPictureFramesKeepTheirOwnParts() {
        for (kind in listOf(CHAIR,TABLE,WALL_ART,SCREEN)) {
            val panel = kind==SCREEN || kind==WALL_ART
            val mesh = SubdividedMeshBuilder(kind).apply {
                for (x in listOf(0f,.74f)) {
                    if (panel) {
                        addBox(Vec3f(x,1.6f,0f),Vec3f(.65f,.52f,.024f),.12f)
                        addSubdividedQuad(Vec3f(x-.29f,1.38f,.012f),Vec3f(.58f,0f,0f),Vec3f(0f,.44f,0f),.08f)
                    } else {
                        addBox(Vec3f(x,.58f,0f),Vec3f(.62f,.065f,.52f),.14f)
                        for (i in listOf(-.2f,.2f)) addBox(Vec3f(x+i,.275f,0f),Vec3f(.06f,.55f,.12f),.08f)
                    }
                }
            }.build("both","both")
            val e=VertexPaintEngine()
            val c=e.upsertChunk(mesh)
            assertEquals(c.vertexCount/2,e.paintSemanticAtHit(c.id,kind,red,player,0,true))
            for (i in 0 until c.vertexCount)
                assertEquals(c.getVertexPosition(i).x<.34f,c.getOwner(i)==player)
            assertEquals(c.vertexCount/2,e.paintAllBySemantic(kind,red,player))
        }
    }

    private fun turn(mesh: SpatialMeshChunkData, category: SemanticCategory, yaw: Double): SpatialMeshChunkData {
        val cos = kotlin.math.cos(Math.toRadians(yaw)).toFloat()
        val sin = kotlin.math.sin(Math.toRadians(yaw)).toFloat()
        val p = mesh.positions.copyOf()
        for (i in p.indices step 3) {
            val x = p[i]
            val z = p[i+2]
            p[i] = 2.08f + x*cos - z*sin
            p[i+2] = -1.92f + x*sin + z*cos
        }
        return data(p,mesh.indices,category,id=mesh.id,source=mesh.id)
    }

    @Test fun turnedCabinetsKeepTheirOwnFrontsAndExcludeTheirNeighbour() {
        val cabinets = SubdividedMeshBuilder(CABINET).apply {
            for (x in listOf(0f,1.025f)) {
                addBox(Vec3f(x,.98f,0f),Vec3f(1f,1.5f,.46f),.22f)
                addBox(Vec3f(x,.98f,.245f),Vec3f(.98f,1.44f,.024f),.13f)
            }
        }.build("cases","cases")
        for (yaw in listOf(0.0,15.0,45.0,90.0,-137.0)) {
            val e = VertexPaintEngine()
            val c = e.upsertChunk(turn(cabinets,CABINET,yaw))
            val part = e.paintSemanticAtHit(c.id,CABINET,red,player,0,false)
            e.resetAllToWhite()
            val whole = e.paintSemanticAtHit(c.id,CABINET,red,player,0,true)
            assertTrue("front missing at $yaw",whole>part)
            assertEquals(c.vertexCount/2,whole)
            for (i in 0 until c.vertexCount) {
                assertEquals("incorrect cabinet at $yaw",cabinets.positions[i*3]<.51f,c.getOwner(i)==player)
            }
        }
    }

    @Test fun slimDecorRemainsAFrameAtAnyHeading() {
        val decor = SubdividedMeshBuilder(OTHER).apply {
            addBox(Vec3f(0f,1.1f,0f),Vec3f(.33f,.41f,.034f),.045f)
        }.build("decor","decor")
        for (yaw in listOf(0.0,15.0,45.0,90.0,-137.0)) {
            val c=PaintableChunk(turn(decor,OTHER,yaw))
            assertEquals(OTHER,c.faceCategory(0))
            assertEquals("frame at $yaw",PartHint.PANEL,c.regions.detail(0))
        }
    }

    /** A capped, tapered body, with regularly sampled rings around the vertical axis. */
    private fun SubdividedMeshBuilder.taper(x: Float,y: Float,r0: Float,r1: Float,h: Float) {
        val base = Vec3f(x,y,0f)
        val end = Vec3f(x,y+h,0f)
        fun point(at: Vec3f,r: Float,i: Int): Vec3f {
            val theta = i*Math.PI/12
            return at+Vec3f(kotlin.math.cos(theta).toFloat()*r,0f,kotlin.math.sin(theta).toFloat()*r)
        }
        for (i in 0 until 24) {
            val a=point(base,r0,i)
            val b=point(base,r0,i+1)
            val c=point(end,r1,i)
            val d=point(end,r1,i+1)
            addSubdividedTriangle(a,b,c,1f)
            addSubdividedTriangle(c,b,d,1f)
            addSubdividedTriangle(base,b,a,1f)
            addSubdividedTriangle(end,c,d,1f)
        }
    }

    @Test fun aRoundBodyAloneDoesNotConfirmALampOrPlant() {
        val single = SubdividedMeshBuilder(OTHER).apply {
            taper(0f,1.2f,.16f,.08f,.20f)
        }.build("round","round")
        val vessel = SubdividedMeshBuilder(OTHER).apply {
            taper(0f,1.2f,.08f,.16f,.20f)
        }.build("cup","cup")
        for (angle in listOf(0.0,38.0,103.0)) {
            val s = PaintableChunk(turn(single,OTHER,angle))
            assertEquals(OTHER,s.faceCategory(0))
            assertNull(s.regions.detail(0))
            assertEquals(PartHint.VESSEL,PaintableChunk(turn(vessel,OTHER,angle)).regions.detail(0))
        }
    }

    @Test fun wideImageAndSolidBackingMustBeCentredToFormADisplay() {
        fun imagePair(offset: Float): SpatialMeshChunkData {
            val backing=SubdividedMeshBuilder(OTHER).apply {
                addBox(Vec3f(offset,1.45f,-.035f),Vec3f(1.25f,.72f,.07f),.085f)
            }.build("case","case")
            val image=floatArrayOf(-.615f,1.10f,.001f, .615f,1.10f,.001f, -.615f,1.8f,.001f, .615f,1.8f,.001f)
            return data(image+backing.positions,quad+IntArray(backing.indices.size) { backing.indices[it]+4 },OTHER)
        }
        for (angle in listOf(0.0,45.0,119.0)) {
            val e = VertexPaintEngine()
            val screen = e.upsertChunk(turn(imagePair(0f),OTHER,angle))
            assertEquals("heading=$angle groups=${screen.regions.source.types.toList()}",SCREEN,screen.faceCategory(0))
            assertEquals(screen.vertexCount,e.paintSemanticAtHit(screen.id,SCREEN,red,player,0,true))
            val apart = PaintableChunk(turn(imagePair(.28f),OTHER,angle))
            assertNotEquals(SCREEN,apart.faceCategory(0))
            assertTrue(apart.regions.source.objects.toSet().size>1)
        }
    }

    @Test fun hangingLightNeedsBothSuspensionAndCeilingMount() {
        fun fixture(cable: Boolean, cap: Boolean): SpatialMeshChunkData = SubdividedMeshBuilder(OTHER).apply {
            taper(0f,1.62f,.16f,.08f,.20f)
            if (cable) addBox(Vec3f(0f,2.12f,0f),Vec3f(.008f,.61f,.008f),.14f)
            if (cap) addBox(Vec3f(0f,2.43f,0f),Vec3f(.08f,.015f,.08f),.03f)
            addBox(Vec3f(.60f,2.45f,0f),Vec3f(.1f,.03f,.1f),.05f)
        }.build("hang","hang")
        for (cable in listOf(false,true)) for (cap in listOf(false,true)) {
            val e=VertexPaintEngine()
            val c=e.upsertChunk(turn(fixture(cable,cap),OTHER,37.0))
            val kind=if (cable && cap) LAMP else OTHER
            assertEquals(kind,c.faceCategory(0))
            val count=e.paintSemanticAtHit(c.id,kind,red,player,0,true)
            assertTrue(count>0 && count<c.vertexCount)
            assertEquals(OTHER,c.faceCategory(c.triangleCount-1))
            assertEquals(0,c.getOwner(c.data.indices.last()).toInt())
            if (cable && cap) assertTrue(count>50)
        }
    }

    @Test fun unlabelledPlantMustHaveConnectedGrowthAndOnlyOnePlausiblePot() {
        fun pot(second: Boolean) = SubdividedMeshBuilder(OTHER).apply {
            taper(0f,.25f,.12f,.16f,.25f)
            for (i in -1..1) addBox(Vec3f(i*.065f,.67f,0f),Vec3f(.015f,.36f,.019f),.07f)
            if (second) taper(.49f,.25f,.12f,.16f,.25f)
            addBox(Vec3f(.43f,.91f,0f),Vec3f(.08f,.15f,.03f),.06f)
        }.build("pot","pot")
        for (second in listOf(false,true)) {
            val e=VertexPaintEngine()
            val c=e.upsertChunk(turn(pot(second),OTHER,-19.0))
            val kind=if (second) OTHER else PLANT
            assertEquals(kind,c.faceCategory(0))
            e.paintSemanticAtHit(c.id,kind,red,player,0,true)
            assertEquals(!second,(0 until c.vertexCount).any { c.getVertexPosition(it).y>.59f && c.getOwner(it)==player })
            assertEquals(OTHER,c.faceCategory(c.triangleCount-1))
            assertEquals(0,c.getOwner(c.data.indices.last()).toInt())
        }
    }

    @Test fun closedOverheadLightPanelsAndWideStorageAreNotArchitecture() {
        val light = SubdividedMeshBuilder(OTHER).apply {
            addBox(Vec3f(0f,3.5f,0f),Vec3f(2.6f,.045f,2f),.4f)
        }.build("light","light")
        val shelf = SubdividedMeshBuilder(OTHER).apply {
            addBox(Vec3f(0f,1.25f,0f),Vec3f(3.2f,2.5f,.66f),.4f)
        }.build("case","case")
        for (angle in listOf(0.0,45.0,128.0)) for (piece in listOf(light,shelf)) {
            val c=PaintableChunk(turn(piece,OTHER,angle))
            assertTrue((0 until c.triangleCount).all { c.faceCategory(it)==OTHER })
            assertEquals(1,c.regions.faces.toSet().size)
        }
    }

    @Test fun diagonalElongatedSculptureNeverClaimsToBeAVessel() {
        val piece = SubdividedMeshBuilder(OTHER).apply {
            addBox(Vec3f(0f,1.1f,0f),Vec3f(.43f,.40f,.18f),.04f)
        }.build("statue","statue")
        for (yaw in listOf(0.0,15.0,45.0,90.0,-137.0)) {
            val c = PaintableChunk(turn(piece,OTHER,yaw))
            assertEquals(OTHER,c.faceCategory(0))
            assertNull(c.regions.detail(0))
        }
    }

    @Test fun closeSeatsDoNotMergeThroughAConnectingRail() {
        val mesh=SubdividedMeshBuilder(CHAIR).apply {
            for (x in listOf(0f,.52f)) addBox(Vec3f(x,.51f,0f),Vec3f(.51f,.07f,.46f),.1f)
            addBox(Vec3f(.26f,.45f,0f),Vec3f(.92f,.054f,.06f),.11f)
        }.build("near","near")
        val e=VertexPaintEngine()
        val c=e.upsertChunk(mesh)
        val n=e.paintSemanticAtHit(c.id,CHAIR,red,player,0,true)
        assertTrue(n>0)
        assertTrue((0 until c.vertexCount).none { c.getOwner(it)==player && c.getVertexPosition(it).x>.26f })
    }

    @Test fun highLightingAndCaseFrontsDoNotTurnIntoPictures() {
        val lights=SubdividedMeshBuilder(LAMP).apply {
            addBox(Vec3f(0f,4.2f,0f),Vec3f(.8f,.42f,.018f),.16f)
        }.build("lights","lights")
        val c=PaintableChunk(lights)
        assertTrue((0 until c.triangleCount).all { c.faceCategory(it)==LAMP })
        val equipment=SubdividedMeshBuilder(OTHER).apply {
            addBox(Vec3f(0f,1.31f,0f),Vec3f(.66f,.45f,.44f),.12f)
            addBox(Vec3f(0f,1.31f,.239f),Vec3f(.64f,.44f,.031f),.11f)
        }.build("case","case")
        val block=PaintableChunk(equipment)
        assertTrue((0 until block.triangleCount).all { block.faceCategory(it)==OTHER })
        assertTrue(block.regions.source.details.contains(PartHint.FACADE))
    }

    @Test fun physicalBedRunsAcrossSourcesButASecondMatchDisablesTheBridge() {
        fun layer(name: String, x: Float, y: Float, z: Float, w: Float, d: Float) =
            SubdividedMeshBuilder(BED).apply {
                addBox(Vec3f(x,y,z),Vec3f(w,.13f,d),.29f)
            }.build(name,name)
        val engine = VertexPaintEngine()
        val bed = engine.upsertChunk(layer("mattress",0f,.41f,0f,1.56f,2.05f))
        val quilt = engine.upsertChunk(layer("cover",.02f,.55f,.28f,1.59f,1.53f))
        val next = engine.upsertChunk(layer("beside",1.6f,.41f,0f,1.56f,2.05f))
        val bunk = engine.upsertChunk(layer("above",0f,1.67f,0f,1.56f,2.05f))
        assertEquals(bed.vertexCount,engine.paintSemanticAtHit(bed.id,BED,red,player,0,false))
        assertEquals(0f,quilt.playerArea,0f)
        engine.resetAllToWhite()
        val n = bed.vertexCount + quilt.vertexCount
        assertEquals(n,engine.paintSemanticAtHit(bed.id,BED,red,player,0,true))
        assertEquals(0f,next.playerArea,0f)
        assertEquals(0f,bunk.playerArea,0f)
        engine.resetAllToWhite()
        assertEquals(n,engine.paintSemanticAtHit(quilt.id,BED,red,player,0,true))
        engine.resetAllToWhite()
        val other = engine.upsertChunk(layer("unknown",.04f,.52f,-.03f,1.56f,1.96f))
        assertEquals(bed.vertexCount,engine.paintSemanticAtHit(bed.id,BED,red,player,0,true))
        assertEquals(0f,other.playerArea,0f)
        assertEquals(0f,quilt.playerArea,0f)
        engine.removeChunk(other.id)
        engine.resetAllToWhite()
        assertEquals(n,engine.paintSemanticAtHit(bed.id,BED,red,player,0,true))
    }

    @Test fun onlyASingleEnclosedBulbCanJoinTheShadeInBothDirections() {
        fun bulb(id: String,x: Float) = SubdividedMeshBuilder(LAMP).apply {
            addBox(Vec3f(x,1.30f,0f),Vec3f(.061f,.08f,.061f),.02f)
        }.build(id,id)
        val e=VertexPaintEngine()
        val fixture=e.upsertChunk(lamp(false))
        val light=e.upsertChunk(bulb("inside",0f))
        val outside=e.upsertChunk(bulb("beside",.28f))
        val expected=light.vertexCount + fixture.vertexCount
        val hit=MeshRaycastHit(fixture.id,Vec3f.ZERO,normal,1f,LAMP,0)
        val part=e.previewFill(hit,red,false)!!
        val whole=e.previewFill(hit,red,true)!!
        assertNotSame(part,whole)
        assertTrue(whole.faces.any { it.a.y<.1f })
        assertEquals(expected,e.paintSemanticAtHit(fixture.id,LAMP,red,player,0,true))
        assertEquals(0f,outside.playerArea,0f)
        e.resetAllToWhite()
        assertEquals(expected,e.paintSemanticAtHit(light.id,LAMP,red,player,0,true))
        e.resetAllToWhite()
        e.upsertChunk(bulb("extra",.05f))
        assertEquals(light.vertexCount,e.paintSemanticAtHit(light.id,LAMP,red,player,0,true))
        assertEquals(0f,fixture.playerArea,0f)
    }

    @Test fun tallPlantsFollowStemsButDoNotCollectNearbyDetachedLeavesOrPots() {
        fun plant(two: Boolean) = SubdividedMeshBuilder(PLANT).apply {
            addBox(Vec3f(0f,.12f,0f),Vec3f(.24f,.24f,.24f),.065f)
            addBox(Vec3f(0f,.64f,0f),Vec3f(.014f,.82f,.014f),.14f)
            addBox(Vec3f(.04f,1.08f,0f),Vec3f(.11f,.09f,.054f),.04f)
            addBox(Vec3f(.31f,.74f,0f),Vec3f(.09f,.05f,.04f),.04f)
            if (two) addBox(Vec3f(.26f,.12f,0f),Vec3f(.24f,.24f,.24f),.065f)
        }.build("p","p")
        val e=VertexPaintEngine()
        for (two in listOf(false,true)) {
            val c=e.upsertChunk(plant(two))
            val hit=e.raycast(Vec3f(0f,.12f,1f),Vec3f(0f,0f,-1f))!!
            assertEquals("花盆",hit.partName)
            assertTrue(e.paintSemanticAtHit(c.id,PLANT,red,player,hit.faceIndex,true)>0)
            val colored=(0 until c.vertexCount).filter { c.getOwner(it)==player }.map(c::getVertexPosition)
            assertEquals(!two,colored.any { it.y>1f })
            assertFalse(colored.any { it.x>.13f })
        }
    }

    @Test fun littleSurfaceNoiseStaysConnectedButASequenceOfSmallTurnsStops() {
        fun ribbon(bend: Boolean): SpatialMeshChunkData {
            val n=12
            val pos=FloatArray((n+1)*6)
            val indices=IntArray(n*6)
            var x=0.0
            var z=0.0
            for (i in 0..n) {
                val k=6*i
                pos[k]=x.toFloat();pos[k+2]=z.toFloat()
                pos[k+3]=x.toFloat();pos[k+4]=.12f;pos[k+5]=z.toFloat()
                if (i==n) break
                val a=i*2
                intArrayOf(a,a+2,a+1, a+1,a+2,a+3).copyInto(indices,k)
                val angle=if (bend) Math.toRadians(i*7.5) else if(i%2==0) .006 else -.006
                x+=.11*kotlin.math.cos(angle);z+=.11*kotlin.math.sin(angle)
            }
            return data(pos,indices,WALL)
        }
        val e=VertexPaintEngine()
        val rough=e.upsertChunk(ribbon(false))
        assertEquals(rough.vertexCount,e.paintSemanticAtHit(rough.id,WALL,red,player,0))
        val turn=e.upsertChunk(ribbon(true))
        val amount=e.paintSemanticAtHit(turn.id,WALL,red,player,0,true)
        assertTrue(amount in 4 until turn.vertexCount)
        assertEquals(0,turn.getOwner(turn.data.indices.last()).toInt())
    }

    @Test fun unusedVerticesAreNotRecordedAsSemanticCoverage() {
        val e=VertexPaintEngine()
        val p=wall+floatArrayOf(5f,1f,4f)
        val c=e.upsertChunk(data(p,quad,TABLE))
        assertEquals(4,e.paintAllBySemantic(TABLE,red,player))
        assertEquals(0,c.getOwner(4).toInt())
        assertEquals(4,c.exportSparseSnapshot().size)
    }

    @Test fun packedBvhReturnsTheNearestVisibleSurfaceAgainstAnAnalyticReference() {
        val random=kotlin.random.Random(440391)
        val n=317
        val x=FloatArray(n) { random.nextFloat()*3f-1.5f }
        val y=FloatArray(n) { random.nextFloat()*3f-1.5f }
        val z=FloatArray(n) { -0.02f-it*.012f }
        val p=FloatArray(n*12)
        val indices=IntArray(n*6)
        for (i in 0 until n) {
            for (j in 0..3) {
                val dst=i*12+3*j
                p[dst]=x[i]+(j%2)*.36f
                p[dst+1]=y[i]+(j/2)*.36f
                p[dst+2]=z[i]
            }
            for (j in 0..5) indices[i*6+j]=quad[j]+4*i
        }
        val bvh=ChunkRayBvh(p,indices)
        repeat(720) { sample ->
            val o=Vec3f(random.nextFloat()*4f-2f,random.nextFloat()*4f-2f,0f)
            val d=when (sample%5) {
                0 -> Vec3f(0f,0f,-1f)
                1 -> Vec3f(.37f,0f,-1f).normalized()
                2 -> Vec3f(0f,-.14f,-1f).normalized()
                else -> Vec3f(random.nextFloat()-.5f,random.nextFloat()-.5f,-1f).normalized()
            }
            var wanted=-1
            var best=3.1f
            for (i in 0 until n) {
                val t=z[i]/d.z
                if (t<.05f || t>best) continue
                if (o.x+d.x*t in x[i]..x[i]+.36f && o.y+d.y*t in y[i]..y[i]+.36f) {
                    wanted=i
                    best=t
                }
            }
            var id=-1
            val actual=bvh.raycast(o,d,.05f,3.1f) { _,_,_,_,face -> id=face/2 }
            assertEquals("ray $sample",wanted,id)
            assertEquals(best,actual,1e-5f)
        }
    }

    // Two adjacent top panels with four turned down sides. A true step
    // connects at the centre via a short vertical face.
    private fun sheet(step: Boolean = false, height: Float = .016f): SpatialMeshChunkData {
        val x = if (step) floatArrayOf(0f,1f,1f,2f) else floatArrayOf(0f,1f,2f)
        val n = x.size
        val p = FloatArray(n*12)
        for (v in 0 until n*4) {
            p[v*3] = x[v%n]
            if (v<2*n) p[v*3+1] = if (step && v%n>=2) height/2 else height
            p[v*3+2] = (v/n%2).toFloat()
        }
        val faces = ArrayList<Int>()
        fun panel(a: Int,b: Int,c: Int,d: Int) { faces.addAll(listOf(a,b,c,c,b,d)) }
        fun rim(a: Int,b: Int) = panel(a,b,a+2*n,b+2*n)
        for (i in 0 until n-1) {
            panel(i,i+n,i+1,i+n+1)
            if (x[i]!=x[i+1]) { rim(i,i+1); rim(i+n+1,i+n) }
        }
        rim(n,0)
        rim(n-1,2*n-1)
        return data(p,faces.toIntArray(),FLOOR)
    }

    private fun leaves(copies: Int = 14, labels: Set<Int> = setOf(0,4), fold: Boolean = false,
                       conflict: Boolean = false, scale: Float = 1f): SpatialMeshChunkData {
        val shape = floatArrayOf(0f,0f,0f, -10f,-8f,0f, -6f,-10f,0f,
            -39f,-37f,0f, -27f,-22f,0f, -24f,-26f,0f)
        val faces = intArrayOf(0,2,1, 1,2,3, 1,3,4, 2,5,3)
        val p = FloatArray(copies*shape.size) {
            val leaf = it/shape.size
            shape[it%shape.size]*.001f*(if (leaf==0) scale else 1f) +
                if (it%3==0) leaf*.1f else 0f
        }
        if (fold) p[16] = -.019f
        val idx = IntArray(copies*faces.size) { faces[it%faces.size]+it/faces.size*6 }
        val types = Array(copies*6) { if (it>=6 || it in labels) PLANT else OTHER }
        if (conflict) types[5]=TABLE
        return data(p,idx,PLANT,types)
    }

    @Test fun anOpenBladeInAFoliageClusterCanUseTwoIndependentSamples() {
        val e = VertexPaintEngine()
        val c = e.upsertChunk(leaves())
        e.paintSemanticAtHit(c.id,PLANT,red,player,1)
        for (t in 0 until c.triangleCount) {
            assertEquals("face $t",PLANT,c.faceCategory(t))
            for (j in 0..2) assertEquals(if (t<4) player else 0.toByte(),c.getOwner(c.data.indices[t*3+j]))
        }
    }

    @Test fun aLeafCannotBorrowFromACrowdOrReachAcrossAFold() {
        for ((name,mesh) in listOf(
            "no evidence" to leaves(labels=emptySet()),
            "one point" to leaves(labels=setOf(0)),
            "single blade" to leaves(copies=1),
            "other label" to leaves(conflict=true),
            "too large" to leaves(scale=3f),
            "fold" to leaves(fold=true))) {
            val c = VertexPaintEngine().upsertChunk(mesh)
            assertTrue(name, (0..3).any { c.faceCategory(it)!=PLANT })
        }
    }

    @Test fun thinFloorCoverKeepsItsOuterLipAtAnyHeading() {
        for (yaw in listOf(0.0,45.0,109.0,-24.0)) {
            val d = turn(sheet(),FLOOR,yaw)
            val layout = SurfaceAnalysis.index(d)
            assertTrue(FloorCover.matches(d))
            assertEquals(PartHint.COVER,layout.detail(0))
            val e = VertexPaintEngine()
            val c = e.upsertChunk(d)
            e.paintSemanticAtHit(c.id,FLOOR,red,player,d.triangleCount-1)
            c.faces(*ByteArray(d.triangleCount) { player })
        }
    }

    @Test fun savedLipAndTopKeepTheirIndividualColoursUntilTheCoverIsRepainted() {
        val d = sheet()
        val former = VertexPaintEngine()
        // The same plane algorithm, without the floor-cover selection rule.
        val old = former.upsertChunk(data(d.positions,d.indices,WALL))
        former.paintSemanticAtHit(old.id,WALL,red,player,0)
        former.paintSemanticAtHit(old.id,WALL,blue,player,4)
        val saved = old.exportSparseSnapshot()
        assertTrue(saved.any { it.vertexIndex>=d.vertexCount })
        val now = VertexPaintEngine()
        val c = now.upsertChunk(d)
        assertTrue(saved.all { c.data.canRestore(it.vertexIndex) })
        c.applySparseSnapshot(saved)
        val undo = c.snapshotBaseCoat()
        fun checkSides() {
            for (i in d.indices.indices)
                assertEquals(old.getVertexColorArgb(old.data.indices[i]),c.getVertexColorArgb(c.data.indices[i]))
        }
        checkSides()
        now.paintSemanticAtHit(c.id,FLOOR,blue,player,4,true)
        c.faces(*ByteArray(c.triangleCount) { player })
        c.restoreBaseCoat(undo)
        checkSides()
    }

    @Test fun aRetiredFloorSeamRestoresBothSidesAndDoesNotChangeClickScope() {
        // Earlier flat patches stopped at 1 mm. This short extension is
        // part of the same floor, with two separately saved sides at v2.
        val p = floatArrayOf(0f,0f,0f, 1f,0f,0f, 0f,0f,1f, 1f,0f,1f, .52f,.0014f,1.45f)
        val mesh = data(p,quad+intArrayOf(2,3,4),FLOOR)
        val e = VertexPaintEngine()
        val c = e.upsertChunk(mesh)
        fun record(corner: Int, color: PaintColor) =
            PaintedVertexRecord(mesh.vertexCount+corner,player,color.toArgbInt())
        val earlier = listOf(record(2,red),record(6,blue))
        assertTrue(earlier.all { c.data.canRestore(it.vertexIndex) })
        assertFalse(c.data.canRestore(mesh.vertexCount+3))
        c.applySparseSnapshot(earlier)
        fun check() {
            for (k in listOf(2,3,6)) {
                val v = c.data.indices[k]
                assertEquals((if (k==6) blue else red).toArgbInt(),c.getVertexColorArgb(v))
            }
        }
        check()
        val saved = c.exportSparseSnapshot()
        assertEquals(3,saved.size)
        assertTrue(saved.all { it.vertexIndex>=mesh.vertexCount+mesh.indices.size })
        c.applySparseSnapshot(saved)
        check()
        c.applySparseSnapshot(listOf(PaintedVertexRecord(2,player,red.toArgbInt())))
        assertEquals(3,c.exportSparseSnapshot().size)
        e.paintSemanticAtHit(c.id,FLOOR,blue,player,0)
        c.faces(player,player,player)
    }

    @Test fun aRiserInTheMiddleStillSplitsTheUpperAndLowerFloor() {
        val d = sheet(step=true)
        assertFalse(FloorCover.matches(d))
        val e = VertexPaintEngine()
        val c = e.upsertChunk(d)
        e.paintSemanticAtHit(c.id,FLOOR,blue,player,0,true)
        assertEquals(0,c.getOwner(c.data.indices[4*3+2]).toInt())
        assertEquals(player,c.getOwner(c.data.indices[0]))
    }

    @Test fun missingLipClosedSlabConflictingLabelsAndUpturnedEdgesAreNotCovers() {
        val d = sheet()
        val noSide = d.indices.copyOf(d.indices.size-6)
        assertFalse(FloorCover.matches(data(d.positions,noSide,FLOOR)))
        assertFalse(FloorCover.matches(sheet(height=.05f)))
        assertFalse(FloorCover.matches(sheet(height=-.016f)))
        val bottom = d.indices.take(12).map { it+6 }.reversed().toIntArray()
        assertFalse(FloorCover.matches(data(d.positions,d.indices+bottom,FLOOR)))
        d.vertexSemantics[2] = WALL
        assertFalse(FloorCover.matches(d))
        d.vertexSemantics.fill(OTHER)
        assertFalse(FloorCover.matches(d))
    }

    @Test fun unrelatedBedsAndTheirCushionsNeverBridgeOneAnother() {
        val e=VertexPaintEngine()
        val c=e.upsertChunk(SubdividedMeshBuilder(BED).apply {
            for (x in listOf(0f,1.53f)) {
                addBox(Vec3f(x,.5f,0f),Vec3f(1.5f,.18f,2f),.20f)
                addBox(Vec3f(x,.70f,-.52f),Vec3f(.70f,.21f,.38f),.13f)
            }
        }.build("beds","beds"))
        val h=e.raycast(Vec3f(0f,1.8f,0f),Vec3f(0f,-1f,0f))!!
        assertTrue(e.paintSemanticAtHit(c.id,BED,red,player,h.faceIndex,true)>0)
        assertTrue((0 until c.vertexCount).none { c.getVertexPosition(it).x>.76f && c.getOwner(it)==player })
    }
}
