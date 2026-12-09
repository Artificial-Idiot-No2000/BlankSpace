package com.blankcanvas.spatial.core.paint

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class ChunkPaintSnapshot(
    val chunkId: String,
    val vertices: List<PaintedVertexRecord>,
)

data class PaintSnapshot(
    val id: String,
    val title: String,
    val timestampMs: Long,
    val coveragePercent: Float,
    val playerAreaSqm: Float,
    val aiAreaSqm: Float,
    val chunks: List<ChunkPaintSnapshot>,
) {
    val paintedVertexCount: Int
        get() = chunks.sumOf { it.vertices.size }
}

/**
 * Compact JSON codec for saving and reloading BlankCanvas spatial artworks.
 * Uses flat integer triplets `[vertexIndex, ownerByte, argbInt, ...]` per chunk to keep
 * snapshot files lightweight and fast to parse.
 */
object PaintSnapshotCodec {
    private const val SCHEMA_VERSION = 1

    fun encode(snapshot: PaintSnapshot): String {
        val root = JSONObject().apply {
            put("version", SCHEMA_VERSION)
            put("id", snapshot.id)
            put("title", snapshot.title)
            put("timestampMs", snapshot.timestampMs)
            put("coveragePercent", snapshot.coveragePercent.toDouble())
            put("playerAreaSqm", snapshot.playerAreaSqm.toDouble())
            put("aiAreaSqm", snapshot.aiAreaSqm.toDouble())
        }
        val chunksArray = JSONArray()
        for (chunk in snapshot.chunks) {
            val dataArray = JSONArray()
            for (v in chunk.vertices) {
                dataArray.put(v.vertexIndex)
                dataArray.put(v.owner.toInt())
                dataArray.put(v.argb)
            }
            chunksArray.put(
                JSONObject().apply {
                    put("chunkId", chunk.chunkId)
                    put("triplets", dataArray)
                },
            )
        }
        root.put("chunks", chunksArray)
        return root.toString()
    }

    fun decode(jsonText: String): PaintSnapshot {
        val root = JSONObject(jsonText)
        val chunksArray = root.optJSONArray("chunks") ?: JSONArray()
        val chunks = ArrayList<ChunkPaintSnapshot>(chunksArray.length())

        for (i in 0 until chunksArray.length()) {
            val cObj = chunksArray.getJSONObject(i)
            val chunkId = cObj.getString("chunkId")
            val triplets = cObj.optJSONArray("triplets") ?: JSONArray()
            val records = ArrayList<PaintedVertexRecord>(triplets.length() / 3)
            var k = 0
            while (k + 2 < triplets.length()) {
                records.add(
                    PaintedVertexRecord(
                        vertexIndex = triplets.getInt(k),
                        owner = triplets.getInt(k + 1).toByte(),
                        argb = triplets.getInt(k + 2),
                    ),
                )
                k += 3
            }
            chunks.add(ChunkPaintSnapshot(chunkId, records))
        }

        return PaintSnapshot(
            id = root.optString("id", "snap_${System.currentTimeMillis()}"),
            title = root.optString("title", "未命名空间作品"),
            timestampMs = root.optLong("timestampMs", System.currentTimeMillis()),
            coveragePercent = root.optDouble("coveragePercent", 0.0).toFloat(),
            playerAreaSqm = root.optDouble("playerAreaSqm", 0.0).toFloat(),
            aiAreaSqm = root.optDouble("aiAreaSqm", 0.0).toFloat(),
            chunks = chunks,
        )
    }
}

/**
 * Local JSON file store for snapshots under `app/files/snapshots/`.
 */
class PaintSnapshotStorage(private val directory: File) {

    init {
        if (!directory.exists()) {
            directory.mkdirs()
        }
    }

    fun save(snapshot: PaintSnapshot): File {
        if (!directory.exists()) directory.mkdirs()
        val safeName = snapshot.id.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        val file = File(directory, "$safeName.json")
        file.writeText(PaintSnapshotCodec.encode(snapshot), Charsets.UTF_8)
        return file
    }

    fun listAll(): List<PaintSnapshot> {
        if (!directory.exists()) return emptyList()
        return directory.listFiles { f -> f.isFile && f.extension.equals("json", ignoreCase = true) }
            ?.mapNotNull { file ->
                runCatching { PaintSnapshotCodec.decode(file.readText(Charsets.UTF_8)) }.getOrNull()
            }
            ?.sortedByDescending { it.timestampMs }
            ?: emptyList()
    }

    fun delete(snapshotId: String): Boolean {
        val safeName = snapshotId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        val file = File(directory, "$safeName.json")
        return file.exists() && file.delete()
    }
}
