package com.blankcanvas.spatial.core.paint

/**
 * PICO can issue a different session UUID for the same mesh. The room key already
 * checks the unordered set of geometry fingerprints. Use the unique fingerprint of
 * each real scan inside that room for persistent colours. Live history keeps live IDs.
 */
internal class ScanAddresses private constructor(
    private val toFile: Map<String, String>,
    private val fromFile: Map<String, String>,
    private val previousSimulator: Map<String, String>,
) {
    fun save(coats: List<ChunkPaintSnapshot>): List<ChunkPaintSnapshot> {
        if (coats.isEmpty() || toFile.isEmpty()) return coats
        return coats.map { coat ->
            toFile[coat.chunkId]?.let { coat.copy(chunkId = it) } ?: coat
        }
    }

    /** Only call after validating the room key. Never match by list order or proximity. */
    fun live(id: String): String? {
        fromFile[id]?.let { return it }
        if (previousSimulator.isEmpty()) return null
        return simulatedSlot(id)?.let(previousSimulator::get)
    }

    companion object {
        val EMPTY = ScanAddresses(emptyMap(), emptyMap(), emptyMap())

        // Legacy PICO emulator captures use a session-specific prefix and a numbered
        // anchor with optional split tile. This format is never inferred on headsets.
        private val emulatorId = Regex("""real_[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-8000-(00000000[0-9a-f]{4}(?:_t[0-9]+)?)""")
        private fun simulatedSlot(id: String) = emulatorId.matchEntire(id)?.groupValues?.get(1)

        fun build(chunks: Collection<PaintableChunk>, simulator: Boolean): ScanAddresses {
            val real = chunks.filter { it.id.startsWith("real_") ||
                com.blankcanvas.spatial.core.scan.CrossViewDepth.isDepth(it.id) }
            if (real.isEmpty()) return EMPTY
            val byGeometry = HashMap<String, String>()
            val bySlot = HashMap<String, String>()
            val ids = chunks.mapTo(HashSet()) { it.id }
            fun unique(map: MutableMap<String, String>, key: String, id: String) {
                if (map.put(key, id) != null) map[key] = ""
            }
            for (chunk in real) {
                val address = "geometry:v1:${chunk.geometryFingerprint}"
                if (address !in ids) unique(byGeometry, address, chunk.id)
                if (simulator) simulatedSlot(chunk.id)?.let { unique(bySlot, it, chunk.id) }
            }
            val unambiguous = byGeometry.filterValues { it.isNotEmpty() }
            return ScanAddresses(unambiguous.entries.associate { it.value to it.key },
                unambiguous, bySlot.filterValues { it.isNotEmpty() })
        }
    }
}
