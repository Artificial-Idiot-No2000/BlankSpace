package com.blankcanvas.spatial.core.paint

import java.io.*
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Small catalog record. No vertex lists are retained by the gallery. */
data class WorkCard(
    val id: String,
    val title: String,
    val timestampMs: Long,
    val coveragePercent: Float,
    val roomKey: String,
    val style: String,
    val color: Int,
    val favorite: Boolean,
    val triangles: Int,
) {
    val draft: Boolean get() = id.startsWith("auto_")
    val family: String get()=id.substringBefore("__")
}

fun PaintSnapshot.card() = WorkCard(id, title, timestampMs, coveragePercent, roomKey, style,
    surfacePaint.triangleArgb.lastOrNull() ?: chunks.lastOrNull()?.vertices?.lastOrNull()?.argb ?: 0xFF88D7EA.toInt(),
    favorite, surfacePaint.triangleCount)

/** A stable geometry identity. Reordered scan events are fine, changed geometry is never applied silently. */
object RoomIdentity {
    fun key(chunks: Collection<PaintableChunk>): String {
        if (chunks.isEmpty()) return ""
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        chunks.map { it.geometryFingerprint }.sorted().forEach {
            digest.update(it.toByteArray(Charsets.UTF_8))
            digest.update(0.toByte())
        }
        return digest.digest().take(12).joinToString("") { (it.toInt() and 255).toString(16).padStart(2,'0') }
    }

    fun compatible(snapshot: PaintSnapshot, chunks: Collection<PaintableChunk>, key: String): Boolean {
        if (key.isBlank() || snapshot.roomKey.isNotEmpty() && snapshot.roomKey != key) return false
        val byId = chunks.associateBy { it.id }
        return snapshot.chunks.all { saved ->
            val chunk = byId[saved.chunkId] ?: return@all false
            saved.vertices.all { chunk.data.canRestore(it.vertexIndex) }
        }
    }
}

/**
 * The header and payload are independently readable. The payload repeats the header inside
 * the gzip CRC so corrupt metadata, truncation and unsupported versions fail before painting.
 * Old JSON files remain readable. An indexed copy of their header is generated once.
 */
class PaintSnapshotStorage(private val directory: File) {
    private fun file(id: String, ext: String): File {
        require(id.matches(Regex("[a-zA-Z0-9_-]{1,160}")))
        return File(directory, "$id.$ext")
    }

    // v1 inferred the camera from the bounding box and could cache an edge-on image.
    fun preview(id: String) = file(id, "view4.png")

    private fun DataOutputStream.header(c: WorkCard) {
        writeInt(MAGIC)
        writeUTF(c.id)
        writeUTF(c.title)
        writeLong(c.timestampMs)
        writeFloat(c.coveragePercent)
        writeUTF(c.roomKey)
        writeUTF(c.style)
        writeInt(c.color)
        writeBoolean(c.favorite)
        writeInt(c.triangles)
    }

    private fun DataInputStream.header(): WorkCard {
        require(readInt() == MAGIC)
        return WorkCard(readUTF(), readUTF(), readLong(), readFloat(), readUTF(), readUTF(), readInt(),
            readBoolean(), readInt()).also {
            require(it.coveragePercent.isFinite() && it.triangles in 0..SurfacePaintBuffer.DEFAULT_MAX_TRIANGLES)
        }
    }

    private fun atomic(target: File, body: (DataOutputStream) -> Unit) {
        check(directory.isDirectory || directory.mkdirs())
        val tmp = File.createTempFile("painting-", ".tmp", directory)
        try {
            FileOutputStream(tmp).use { fs ->
                val out = DataOutputStream(BufferedOutputStream(fs))
                body(out)
                out.flush()
                fs.fd.sync()
            }
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            tmp.delete()
        }
    }

    fun save(snapshot: PaintSnapshot): WorkCard {
        val card = snapshot.card()
        val sp = snapshot.surfacePaint
        require(sp.triangleCount <= SurfacePaintBuffer.DEFAULT_MAX_TRIANGLES)
        require(sp.triangleCoords.size == sp.triangleCount * 9)
        require(sp.attributes.isEmpty() || sp.attributes.size == sp.triangleCount)
        require(sp.coverageCells.size % 2 == 0 && sp.coverageCells.size <= MAX_CELL_WORDS)
        require(snapshot.chunks.size <= MAX_CHUNKS && snapshot.chunks.sumOf { it.vertices.size.toLong() } <= MAX_VERTICES)
        atomic(file(card.id, "bcs")) { raw ->
            raw.header(card)
            // Keep raw open for fsync, while still releasing the compressor's native resources.
            val sink = object : FilterOutputStream(raw) {
                override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
                override fun close() = flush()
            }
            DataOutputStream(BufferedOutputStream(GZIPOutputStream(sink, 32768), 32768)).use { out ->
                out.header(card)
                out.writeFloat(snapshot.playerAreaSqm)
                out.writeFloat(snapshot.aiAreaSqm)
                out.writeInt(snapshot.chunks.size)
                for (chunk in snapshot.chunks) {
                    out.writeUTF(chunk.chunkId)
                    out.writeInt(chunk.vertices.size)
                    for (v in chunk.vertices) {
                        out.writeInt(v.vertexIndex)
                        out.writeByte(v.owner.toInt())
                        out.writeInt(v.argb)
                    }
                }
                out.writeFloat(sp.playerFineAreaSqm)
                out.writeFloat(sp.aiFineAreaSqm)
                out.writeInt(sp.visibleLayers)
                out.writeInt(sp.coverageCells.size)
                for (cell in sp.coverageCells) out.writeLong(cell)
                for (coord in sp.triangleCoords) out.writeFloat(coord)
                for (argb in sp.triangleArgb) out.writeInt(argb)
                for (i in sp.triangleArgb.indices) out.writeInt(sp.attributes.getOrElse(i) { 0 })
                if (snapshot.setup != WorkSetup()) {
                    out.writeByte(1)
                    out.writeUTF(snapshot.setup.encoded())
                }
            }
        }
        if (card.draft) preview(card.id).delete()
        return card
    }

    fun load(id: String): PaintSnapshot {
        val target = file(id, "bcs")
        if (!target.exists()) {
            val json = file(id, "json")
            require(json.length() in 1..48_000_000L)
            return PaintSnapshotCodec.decode(json.readText()).copy(id = id)
        }
        return DataInputStream(target.inputStream().buffered()).use { raw ->
            val c = raw.header()
            require(c.id == id)
            DataInputStream(GZIPInputStream(raw, 32768).buffered(32768)).use { input ->
                require(input.header() == c)
                fun area() = input.readFloat().also { require(it.isFinite() && it >= 0f) }
                val player = area()
                val ai = area()
                var budget = MAX_VERTICES
                val chunks = List(input.readInt().also { require(it in 0..MAX_CHUNKS) }) {
                    val key = input.readUTF()
                    val count = input.readInt().also { require(it in 0..budget) }
                    budget -= count
                    ChunkPaintSnapshot(key, List(count) {
                        PaintedVertexRecord(input.readInt(), input.readByte(), input.readInt())
                    })
                }
                val playerFine = area()
                val aiFine = area()
                val visible = input.readInt().also { require(it in 0..7) }
                val cells = LongArray(input.readInt().also { require(it in 0..MAX_CELL_WORDS && it % 2 == 0) }) { input.readLong() }
                val surface = SurfacePaintSnapshot(
                    FloatArray(c.triangles * 9) { input.readFloat().also { require(it.isFinite()) } },
                    IntArray(c.triangles) { input.readInt() }, playerFine, aiFine, cells,
                    IntArray(c.triangles) { input.readInt() }, visible,
                )
                val setup = when (input.read()) {
                    -1 -> WorkSetup()
                    1 -> WorkSetup.decode(input.readUTF()).also { require(input.read() == -1) }
                    else -> error("Unsupported work extension")
                }
                PaintSnapshot(c.id, c.title, c.timestampMs, c.coveragePercent, player, ai, chunks, surface,
                    c.roomKey, c.style, c.favorite,setup)
            }
        }
    }

    fun listCards(): List<WorkCard> {
        val files = directory.listFiles().orEmpty()
        val cards = LinkedHashMap<String, WorkCard>()
        for (f in files.filter { it.extension == "bcs" }) {
            runCatching { DataInputStream(f.inputStream().buffered()).use { it.header() } }.getOrNull()
                ?.takeIf { it.id == f.nameWithoutExtension }?.let { cards[it.id] = it }
        }
        for (f in files.filter { it.extension == "json" && it.nameWithoutExtension !in cards }) {
            val id = f.nameWithoutExtension
            runCatching {
                val meta = file(id, "meta")
                val cached = if (meta.exists() && meta.lastModified() >= f.lastModified()) {
                    runCatching { DataInputStream(meta.inputStream()).use { it.header() } }.getOrNull()
                } else null
                cards[id] = cached ?: load(id).card().also { c -> runCatching { atomic(meta) { it.header(c) } } }
            }
        }
        return cards.values.sortedByDescending { it.timestampMs }
    }

    private val recycleFolder get()=directory.resolve("recycled")
    fun trash():List<WorkCard> = PaintSnapshotStorage(recycleFolder).listCards()
    fun purge(id:String)=PaintSnapshotStorage(recycleFolder).delete(id)
    fun recycle(id:String):WorkCard {
        val snapshot=load(id)
        val bin=PaintSnapshotStorage(recycleFolder)
        // Migrate older JSON works on the way in, never discard an unreadable original.
        val card=bin.save(snapshot)
        check(bin.load(id).card()==card)
        check(delete(id))
        return card
    }
    fun recover(id:String):WorkCard {
        val bin=PaintSnapshotStorage(recycleFolder)
        val snapshot=bin.load(id)
        val restore=if(file(id,"bcs").exists() || file(id,"json").exists())
            snapshot.copy(id=WorkLibrary.freshId()) else snapshot
        val card=save(restore)
        check(load(card.id).card()==card)
        bin.delete(id)
        return card
    }

    fun delete(id: String): Boolean {
        val targets = listOf("json", "bcs", "meta", "png", "view2.png", "view3.png", "view4.png").map { file(id, it) }
        if (targets.take(2).none { it.exists() }) return false
        return targets.all { !it.exists() || it.delete() }
    }

    companion object {
        private const val MAGIC = 0x42435334
        private const val MAX_CHUNKS = 32_768
        private const val MAX_VERTICES = 1_000_000
        private const val MAX_CELL_WORDS = 1_000_000
    }
}
