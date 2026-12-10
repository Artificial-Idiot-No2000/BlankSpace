package com.blankcanvas.spatial.core.paint

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class ChunkPaintSnapshot(
    val chunkId: String,
    val vertices: List<PaintedVertexRecord>,
)

data class SurfacePaintSnapshot(
    val triangleCoords: FloatArray = FloatArray(0),
    val triangleArgb: IntArray = IntArray(0),
    val playerFineAreaSqm: Float = 0f,
    val aiFineAreaSqm: Float = 0f,
) {
    val triangleCount: Int
        get() = triangleArgb.size
}

data class PaintSnapshot(
    val id: String,
    val title: String,
    val timestampMs: Long,
    val coveragePercent: Float,
    val playerAreaSqm: Float,
    val aiAreaSqm: Float,
    val chunks: List<ChunkPaintSnapshot>,
    val surfacePaint: SurfacePaintSnapshot = SurfacePaintSnapshot(),
) {
    val paintedVertexCount: Int
        get() = chunks.sumOf { it.vertices.size } + surfacePaint.triangleCount * 3
}

/**
 * Compact JSON codec for saving and reloading BlankCanvas spatial artworks.
 * Schema v2 stores both underlying semantic base-coat vertex colors AND exact 3D fine surface
 * strokes (`surfacePaint`) while staying 100% backward-compatible with v1 snapshots.
 */
object PaintSnapshotCodec {
    private const val SCHEMA_VERSION = 2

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
        if (snapshot.surfacePaint.triangleCount > 0) {
            val sp = snapshot.surfacePaint
            // Quantize coordinates to integer millimeters for ultra-compact, fast JSON serialization
            val mmCoords = JSONArray()
            for (v in sp.triangleCoords) {
                mmCoords.put(kotlin.math.round(v * 1000f).toInt())
            }
            val argbArr = JSONArray()
            for (c in sp.triangleArgb) {
                argbArr.put(c)
            }
            root.put(
                "surfacePaint",
                JSONObject().apply {
                    put("coordsMm", mmCoords)
                    put("argb", argbArr)
                    put("playerFineAreaSqm", sp.playerFineAreaSqm.toDouble())
                    put("aiFineAreaSqm", sp.aiFineAreaSqm.toDouble())
                },
            )
        }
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

        val spObj = root.optJSONObject("surfacePaint")
        val surfacePaint = if (spObj != null) {
            val mmCoords = spObj.optJSONArray("coordsMm") ?: JSONArray()
            val argbArr = spObj.optJSONArray("argb") ?: JSONArray()
            val coords = FloatArray(mmCoords.length()) { mmCoords.getInt(it) * 0.001f }
            val argbs = IntArray(argbArr.length()) { argbArr.getInt(it) }
            SurfacePaintSnapshot(
                triangleCoords = coords,
                triangleArgb = argbs,
                playerFineAreaSqm = spObj.optDouble("playerFineAreaSqm", 0.0).toFloat(),
                aiFineAreaSqm = spObj.optDouble("aiFineAreaSqm", 0.0).toFloat(),
            )
        } else {
            SurfacePaintSnapshot()
        }

        return PaintSnapshot(
            id = root.optString("id", "snap_${System.currentTimeMillis()}"),
            title = root.optString("title", "未命名空间作品"),
            timestampMs = root.optLong("timestampMs", System.currentTimeMillis()),
            coveragePercent = root.optDouble("coveragePercent", 0.0).toFloat(),
            playerAreaSqm = root.optDouble("playerAreaSqm", 0.0).toFloat(),
            aiAreaSqm = root.optDouble("aiAreaSqm", 0.0).toFloat(),
            chunks = chunks,
            surfacePaint = surfacePaint,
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
