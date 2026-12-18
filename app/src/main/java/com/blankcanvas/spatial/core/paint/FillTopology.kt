package com.blankcanvas.spatial.core.paint

import com.blankcanvas.spatial.core.mesh.*
import java.util.BitSet

/** One cached selection. The expensive connectivity work already ran on the mesh worker. */
internal class FillTopology(val source: String, private val all: Collection<PaintableChunk>,
                            private val acrossAnchors:Boolean=false) {
    companion object {
        /** Only the physical scanner partitions a continuous surface into unrelated UUIDs.
         * Build on the worker. Preserve all source IDs, per-anchor vertex addresses and
         * local part selections. A matching label alone never connects two faces. */
        internal fun measuredRoom(chunks:List<PaintableChunk>):FillTopology? {
            val actual=chunks.filter { it.id.startsWith("real_") && it.data.sourceGroupId==it.id }
            if (actual.size<2 || actual.sumOf { it.triangleCount.toLong() }>40000) return null
            return FillTopology("measured-room",actual,true)
        }
    }

    internal fun connectedAcross(tile:PaintableChunk,label:SemanticCategory,face:Int):Boolean =
        acrossAnchors && face>=0 && label!=SemanticCategory.OTHER && tiles[tile.id]?.chunk===tile &&
            select(tile,label,face,false) && vertices.size>1
    private data class Tile(val chunk: PaintableChunk, val layout: MeshRegions)
    private val tiles: Map<String, Tile>
    private var selected = -1
    private var whole = false
    private var category: SemanticCategory? = null
    private var vertices = emptyMap<PaintableChunk, IntArray>()
    private var faceCount = 0
    private var edgeCount = 0
    private var previousColor: PaintColor? = null
    private var previousNormal = Vec3f.ZERO
    private var preview: InkMesh? = null

    init {
        val parts = if(acrossAnchors) all.toList() else all.filter { it.data.sourceGroupId == source }
        // SpatialTileSplitter preserves the shared table, including parts outside a tile.
        // Independently supplied tiles have no common table. Weld their matching edges once.
        val layouts = if (parts.all { it.regions.source === parts[0].regions.source }) null else join(parts)
        tiles = parts.associate { it.id to Tile(it, layouts?.get(it.id) ?: it.regions) }
    }

    private fun join(parts: List<PaintableChunk>): Map<String, MeshRegions> {
        val count = parts.sumOf { it.vertexCount }
        val p = FloatArray(count*3)
        val indices = IntArray(parts.sumOf { it.triangleCount }*3)
        val labels = Array(count) { SemanticCategory.OTHER }
        var v = 0
        var k = 0
        for (tile in parts) {
            tile.data.positions.copyInto(p,v*3)
            tile.data.vertexSemantics.copyInto(labels,v)
            for (i in 0 until tile.triangleCount*3) indices[k++] = tile.data.indices[i]+v
            v += tile.vertexCount
        }
        val graph = SurfaceAnalysis.index(SpatialMeshChunkData(source,source,p,FloatArray(0),
            indices,labels,SemanticCategory.OTHER))
        var offset = 0
        return parts.associate { part ->
            val end = offset+part.triangleCount
            val slice = MeshRegions(graph.source,graph.faces.copyOfRange(offset,end),graph.borders.copyOfRange(offset,end))
            offset = end
            part.id to slice
        }
    }

    private var linked: Collection<Tile>? = null
    private var selection: Collection<Tile> = emptyList()
    private var selectedTable: RegionTable? = null

    private fun matchingTiles(root: RegionTable): Collection<Tile> {
        if (root.anchor == null) return tiles.values
        linked?.let { return it }

        // Require a unique fit in BOTH directions. A second candidate, a source rebuilt
        // from independent fragments or an unrelated lamp must not become a bridge.
        fun partner(table: RegionTable, from: String): PaintableChunk? {
            val origin = table.anchor ?: return null
            var match: PaintableChunk? = null
            for (chunk in all) {
                val candidate = chunk.regions.source
                if (chunk.data.sourceGroupId == from) {
                    if (candidate !== table) return null
                    continue
                }
                if (match?.regions?.source === candidate) continue
                val part = candidate.anchor ?: continue
                if (!origin.fits(part)) continue
                if (match != null) return null
                match = chunk
            }
            return match
        }

        val other = partner(root,source)
        val active = if (other != null &&
            partner(other.regions.source,other.data.sourceGroupId)?.regions?.source === root) {
            val extra = all.filter { it.regions.source === other.regions.source }
            tiles.values + extra.map { Tile(it,it.regions) }
        } else tiles.values
        linked = active
        return active
    }

    private fun includes(graph: MeshRegions, face: Int): Boolean {
        val id = if (graph.source === selectedTable) selected else graph.source.anchor?.group ?: return false
        return region(graph,face,whole) == id
    }

    private fun region(graph: MeshRegions, face: Int, assembled: Boolean): Int {
        val part = graph.faces[face]
        return if (assembled) graph.source.objects[part] else part
    }

    fun select(tile: PaintableChunk, label: SemanticCategory, face: Int, assembled: Boolean): Boolean {
        val layout = tiles[tile.id]?.layout ?: return false
        val t = if (face == -1) (0 until tile.triangleCount).firstOrNull { tile.faceCategory(it)==label }
            ?: return false else face
        if (t !in 0 until tile.triangleCount || tile.faceCategory(t)!=label) return false
        val current = region(layout,t,assembled)
        if (selected == current && whole == assembled && category == label) return vertices.isNotEmpty()
        category = label
        selected = current
        selectedTable = layout.source
        selection = if (assembled && layout.source.anchor?.group == current) matchingTiles(layout.source) else tiles.values
        whole = assembled
        preview = null
        faceCount = 0
        edgeCount = 0
        val byTile = LinkedHashMap<PaintableChunk, IntArray>()
        for ((part,graph) in selection) {
            var used: BitSet? = null
            for (i in graph.faces.indices) {
                if (!includes(graph,i) || part.faceCategory(i)!=label) continue
                val idx = part.data.indices
                val k = i*3
                val bits = used ?: BitSet(part.vertexCount).also { used=it }
                bits.set(idx[k]); bits.set(idx[k+1]); bits.set(idx[k+2])
                faceCount++
                edgeCount += Integer.bitCount(graph.borders[i].toInt())
            }
            used?.let { bits ->
                var next = -1
                byTile[part] = IntArray(bits.cardinality()) { bits.nextSetBit(next+1).also { next=it } }
            }
        }
        vertices = byTile
        return vertices.isNotEmpty()
    }

    /** Snapshot the selected faces for a read-only object preview. Do not expand to a box. */
    internal fun selectedFaces(): Map<PaintableChunk,BitSet> {
        val result = LinkedHashMap<PaintableChunk,BitSet>()
        for ((tile, graph) in selection) {
            if (tile !in vertices) continue
            val faces = BitSet(graph.faces.size)
            for (t in graph.faces.indices) {
                if (includes(graph,t) && tile.faceCategory(t) == category) faces.set(t)
            }
            if (!faces.isEmpty) result[tile] = faces
        }
        return result
    }

    fun paint(color: PaintColor, owner: Byte, finish: SurfaceFinish = SurfaceFinish.FLAT) = vertices.entries.sumOf { (tile, indices) ->
        tile.paintIndices(indices, color, owner, finish)
    }

    /** Prioritise continuous outside edges. Closed solids also get small interior marks.
     * Each strip uses two triangles. Always stay within the existing 1,024-triangle guide. */
    fun highlight(hit: MeshRaycastHit, color: PaintColor, eye: Vec3f?): InkMesh {
        val nHit = hit.normal
        val back = eye!=null && (eye.x-hit.position.x)*nHit.x + (eye.y-hit.position.y)*nHit.y +
            (eye.z-hit.position.z)*nHit.z < 0f
        val dot = previousNormal.dot(nHit)
        if (previousColor==color && (if (back) dot<=0f else dot>=0f)) preview?.let { return it }
        val facing = if (back) nHit * -1f else nHit
        val ink = InkMesh()
        val light = PaintColor(.24f+.76f*color.r, .36f+.64f*color.g, .30f+.70f*color.b)
        val edgeStep = ((edgeCount+383)/384).coerceAtLeast(1)
        val dots = if (edgeCount==0) 240 else 64
        val faceStep = ((faceCount+dots-1)/dots).coerceAtLeast(1)
        var edge = 0
        var n = 0
        for ((tile,graph) in selection) {
            if (tile !in vertices) continue
            val idx = tile.data.indices
            for (t in graph.faces.indices) {
                if (!includes(graph,t) || tile.faceCategory(t)!=hit.semanticCategory) continue
                val mask = graph.borders[t].toInt()
                val mark = n++ % faceStep == 0 && (mask==0 || faceCount>12)
                if (mask==0 && !mark) continue
                val a = tile.getVertexPosition(idx[t*3])
                val b = tile.getVertexPosition(idx[t*3+1])
                val c = tile.getVertexPosition(idx[t*3+2])
                val raw = (b-a).cross(c-a).normalized()
                val normal = if (raw.dot(facing)<0f) raw * -1f else raw
                val lift = normal*.004f
                if (mask and 1!=0 && edge++%edgeStep==0) ink.strip(a+lift,b+lift,normal,.0032f,light,0)
                if (mask and 2!=0 && edge++%edgeStep==0) ink.strip(b+lift,c+lift,normal,.0032f,light,0)
                if (mask and 4!=0 && edge++%edgeStep==0) ink.strip(c+lift,a+lift,normal,.0032f,light,0)
                if (mark) {
                    val center = (a+b+c)*(1f/3f)+lift
                    val delta = b-a
                    val step = delta*minOf(.16f,.014f/delta.length().coerceAtLeast(.0001f))
                    ink.strip(center-step,center+step,normal,.0026f,light,0)
                }
            }
        }
        previousColor = color
        previousNormal = facing
        preview = ink
        return ink
    }
}
