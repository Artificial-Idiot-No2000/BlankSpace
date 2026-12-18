package com.blankcanvas.spatial.core.paint

import org.json.JSONArray
import org.json.JSONObject

data class ChunkPaintSnapshot(
    val chunkId: String,
    val vertices: List<PaintedVertexRecord>,
)

/** File snapshots are contiguous. Timeline entries can share immutable triangle pages. */
interface SurfaceState {
    fun asSnapshot(): SurfacePaintSnapshot
}

data class SurfacePaintSnapshot(
    val triangleCoords: FloatArray = FloatArray(0),
    val triangleArgb: IntArray = IntArray(0),
    val playerFineAreaSqm: Float = 0f,
    val aiFineAreaSqm: Float = 0f,
    // Alternating voxel key and packed semantic group / paint owner. Older saves have no cells.
    val coverageCells: LongArray = LongArray(0),
    // Low two bits select the paint layer. Additional bits describe spatial strokes and their material.
    val attributes: IntArray = IntArray(0),
    val visibleLayers: Int = 7,
) : SurfaceState {
    override fun asSnapshot() = this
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
    val roomKey: String = "",
    val style: String = "",
    val favorite: Boolean = false,
    val setup: WorkSetup = WorkSetup(),
) {
    val paintedVertexCount: Int
        get() = chunks.sumOf { it.vertices.size } + surfacePaint.triangleCount * 3
}

/**
 * Compact JSON codec for saving and reloading BlankCanvas spatial artworks.
 * Schema v3 adds per-cell ownership to the v2 surface strokes. The reader also accepts
 * v1 vertex-only saves and v2 aggregate coverage without a cell map.
 */
object PaintSnapshotCodec {
    private const val SCHEMA_VERSION = 4

    fun encode(snapshot: PaintSnapshot): String {
        val root = JSONObject().apply {
            put("version", SCHEMA_VERSION)
            put("id", snapshot.id)
            put("roomKey", snapshot.roomKey)
            put("style", snapshot.style)
            put("favorite", snapshot.favorite)
            put("setup", snapshot.setup.encoded())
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
        if (snapshot.surfacePaint.triangleCount > 0 || snapshot.surfacePaint.coverageCells.isNotEmpty()) {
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
                    // String keys retain all 63 bits even when read by JSON clients using doubles.
                    put("cells", JSONArray().apply { sp.coverageCells.forEach { put(it.toString()) } })
                    put("layers", sp.visibleLayers)
                    put("attrs", JSONArray().apply { sp.attributes.forEach { put(it) } })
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
        require(root.optInt("version", 1) in 1..SCHEMA_VERSION)
        require(root.has("chunks") || root.has("surfacePaint"))
        val chunksArray = root.optJSONArray("chunks") ?: JSONArray()
        val chunks = ArrayList<ChunkPaintSnapshot>(chunksArray.length())

        for (i in 0 until chunksArray.length()) {
            val cObj = chunksArray.getJSONObject(i)
            val chunkId = cObj.getString("chunkId")
            val triplets = cObj.optJSONArray("triplets") ?: JSONArray()
            require(triplets.length() % 3 == 0)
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
            require(argbArr.length() <= SurfacePaintBuffer.DEFAULT_MAX_TRIANGLES && mmCoords.length() == argbArr.length() * 9)
            val coords = FloatArray(mmCoords.length()) { mmCoords.getInt(it) * 0.001f }
            val argbs = IntArray(argbArr.length()) { argbArr.getInt(it) }
            val cells = spObj.optJSONArray("cells") ?: JSONArray()
            val attrs = spObj.optJSONArray("attrs") ?: JSONArray()
            require(cells.length() % 2 == 0 && (attrs.length() == 0 || attrs.length() == argbs.size))
            SurfacePaintSnapshot(
                attributes = IntArray(attrs.length()) { attrs.getInt(it) },
                visibleLayers = spObj.optInt("layers", 7) and 7,
                coverageCells = LongArray(cells.length()) { cells.getString(it).toLong() },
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
            roomKey = root.optString("roomKey", ""),
            style = root.optString("style", ""),
            favorite = root.optBoolean("favorite", false),
            setup = WorkSetup.decode(root.optString("setup","")),
            chunks = chunks,
            surfacePaint = surfacePaint,
        )
    }
}
