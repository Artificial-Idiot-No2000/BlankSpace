package com.blankcanvas.spatial.core.paint

import java.io.*
import java.util.zip.*
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Single editable snapshot plus the exact images it references. No absolute path or source URI. */
internal object ProjectBundle {
    private const val MAIN="work.bcs"
    private const val MB=1024L*1024
    private fun images(s:PaintSnapshot)=ArtBoard.decode(s.setup.boards).map { it.image }.filter { it.isNotBlank() }.toSet()
    private fun scratch(cache:File)=Files.createTempDirectory(cache.toPath(),"work-").toFile()

    fun write(snap:PaintSnapshot,assets:File,cache:File,stream:OutputStream) {
        val tmp=scratch(cache)
        try {
            PaintSnapshotStorage(tmp).save(snap.copy(id="work"))
            ZipOutputStream(object:FilterOutputStream(stream) {
                override fun write(bytes:ByteArray,off:Int,len:Int)=out.write(bytes,off,len)
                override fun close()=flush()
            }).use { zip ->
                zip.setLevel(Deflater.NO_COMPRESSION)
                fun file(name:String,from:File) {
                    zip.putNextEntry(ZipEntry(name))
                    from.inputStream().use { it.copyTo(zip,32768) }
                    zip.closeEntry()
                }
                file(MAIN,tmp.resolve(MAIN))
                for(key in images(snap)) file(key,assets.resolve(key))
            }
        } finally { tmp.deleteRecursively() }
    }

    fun read(stream:InputStream,assets:File,cache:File,newId:String):PaintSnapshot {
        val tmp=scratch(cache)
        try {
            val seen=HashSet<String>()
            ZipInputStream(stream.buffered()).use { zip ->
                while(true) {
                    val entry=zip.nextEntry ?: break
                    val key=entry.name
                    require(!entry.isDirectory && (key==MAIN || key.matches(Regex("[0-9a-f]{64}"))))
                    require(seen.add(key) && seen.size<=4)
                    tmp.resolve(key).outputStream().use { StudioFiles.transfer(zip,it,if(key==MAIN) 36*MB else 12*MB) }
                    zip.closeEntry()
                }
            }
            val snap=PaintSnapshotStorage(tmp).load("work")
            val keys=images(snap)
            require(seen==keys+MAIN)
            val boards=ArtBoard.decode(snap.setup.boards).map { it.id }.toSet()
            val ink=snap.surfacePaint
            require(ink.triangleCoords.all { it in -100f..100f })
            require(ink.attributes.all { it and 3 in 0..2 && (it ushr 30==0 || it ushr 30 in boards) })
            require(snap.chunks.all { chunk ->
                chunk.chunkId.length in 1..1024 && chunk.vertices.all { it.vertexIndex in 0..4_000_000 && it.owner.toInt() in 0..2 }
            })
            for(key in keys) require(BoardImages.digest(tmp.resolve(key))==key)
            assets.mkdirs()
            for(key in keys) if(!assets.resolve(key).exists()) {
                Files.move(tmp.resolve(key).toPath(),assets.resolve(key).toPath(),StandardCopyOption.REPLACE_EXISTING)
            }
            return snap.copy(id=newId,setup=snap.setup.copy(family=""),title=snap.title.trim().take(48).ifBlank { "导入的作品" },
                timestampMs=System.currentTimeMillis(),favorite=false)
        } finally { tmp.deleteRecursively() }
    }
}
