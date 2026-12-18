package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.*
import java.io.*
import java.util.zip.*
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder

class BoardTest {
    @get:Rule val folder=TemporaryFolder()
    private val normal=Vec3f(0f,0f,1f)
    private val b=ArtBoard(1,Vec3f.ZERO,normal)
    private val red=PaintColor(1f,0f,0f)
    private val flags=(1 shl 30) or 4

    @Test fun tiltedBoardsRoundTripUvAndNearestVisibleOneWins() {
        val near=b.copy(id=2,center=Vec3f(0f,0f,.4f),normal=Vec3f(.65f,.3f,.4f).normalized(),roll=.4f)
        assertEquals(2,ArtBoard.hit(listOf(b,near),normal,normal * -1f,2f)!!.board)
        assertNull(ArtBoard.hit(listOf(b,near),normal,normal * -1f,.49f))
        for(p in listOf(0f,.1f,.85f,1f)) {
            val v=near.point(p,1f-p)
            assertEquals(p,near.u(v),.0001f)
            assertEquals(1f-p,near.v(v),.0001f)
        }
        val arr=listOf(b,near,b.copy(id=3,ground=Ground.GLASS))
        assertEquals(arr,ArtBoard.decode(ArtBoard.encode(arr)))
        assertTrue(runCatching { ArtBoard.decode(ArtBoard.encode(arr+b)) }.isFailure)
    }

    @Test fun rectangleCutsAnOverlappingBrushAndRejectsStrayFaces() {
        val mesh=InkMesh()
        mesh.disc(b.point(1f,.5f),normal,.25f,red,flags)
        mesh.disc(b.point(3f,.5f),normal,.02f,red,flags)
        val clipped=b.clip(mesh)
        assertTrue(clipped.faces.isNotEmpty())
        assertTrue(clipped.faces.flatMap { listOf(it.a,it.b,it.c) }.all { b.contact(it)!=null })
    }

    @Test fun movingAPanelCannotMoveOrEraseWallStrokesAtTheSamePosition() {
        val ink=SurfacePaintBuffer(1024)
        val dots=InkMesh()
        dots.disc(Vec3f.ZERO,normal,.02f,red,0)
        dots.disc(Vec3f.ZERO,normal,.02f,red,flags)
        val total=ink.append(dots)
        val target=b.copy(center=Vec3f(1f,0f,0f),width=1.9f,roll=.7f)
        val selected=ink.onBoard(1)
        assertEquals(total/2,selected.cardinality())
        assertTrue(ink.touchesLocked(selected,1))
        assertEquals(total/2,ink.placeSelection(selected,b.placeLike(target),false,0))
        assertEquals(0,ink.eraseAt(target.center,.12f,false,0))
        assertEquals(total/2,ink.eraseAt(target.center,.12f,false,0,1))
        assertEquals(total/2,ink.activeTriangleCount)
        assertTrue(ink.onBoard(1).isEmpty)
    }

    @Test fun portableWorkRestoresBoardInkAndEmbeddedImageWithFreshIdentity() {
        val assets=folder.newFolder()
        val bytes=ByteArray(113) { (it*43).toByte() }
        val image=folder.newFile().apply { writeBytes(bytes) }
        val key=BoardImages.digest(image)
        image.copyTo(assets.resolve(key))
        val setup=WorkSetup(locked=2,boards=ArtBoard.encode(listOf(b.copy(ground=Ground.PHOTO,image=key))))
        val ink=SurfacePaintSnapshot(FloatArray(9),intArrayOf(-1),attributes=intArrayOf(flags))
        val s=PaintSnapshot("original","作品",2,0f,0f,0f,emptyList(),ink,"room","tidal_bay",true,setup)
        val out=ByteArrayOutputStream()
        ProjectBundle.write(s,assets,folder.root,out)
        val dir=folder.newFolder()
        fun import(id:String)=ProjectBundle.read(ByteArrayInputStream(out.toByteArray()),dir,folder.root,id)
        val restored=import("second")
        assertEquals("second",restored.id)
        assertEquals("third",import("third").id)
        assertEquals(s.setup,restored.setup)
        assertArrayEquals(ink.attributes,restored.surfacePaint.attributes)
        assertArrayEquals(bytes,dir.resolve(key).readBytes())
        assertFalse(restored.favorite)
    }

    @Test fun malformedBundleDoesNotPublishAnyAssets() {
        val dir=folder.newFolder()
        val out=ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("absent"))
            zip.write(byteArrayOf(1,2,3));zip.closeEntry()
        }
        assertTrue(runCatching { ProjectBundle.read(out.toByteArray().inputStream(),dir,folder.root,"copy") }.isFailure)
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }
}
