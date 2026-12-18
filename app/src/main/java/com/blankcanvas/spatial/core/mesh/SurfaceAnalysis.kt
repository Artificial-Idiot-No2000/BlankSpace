package com.blankcanvas.spatial.core.mesh

import kotlin.math.floor

/** Each room tile carries face IDs from its original, unsplit scan. No raw scan is retained. */
class MeshRegions internal constructor(
    internal val source: RegionTable,
    internal val faces: IntArray,
    internal val borders: ByteArray,
    internal val seams: PaintSeams? = null,
    // Former per-side colour addresses can outlive a change to the click target.
    // Keep this only until the colour slots have been built on an affected tile.
    internal val storageRegions: IntArray? = null,
    internal val earlierRegions: IntArray? = null,
) {
    internal fun tile(starts: List<Int>) = MeshRegions(source,
        IntArray(starts.size) { faces[starts[it] / 3] },
        ByteArray(starts.size) { borders[starts[it] / 3] },
        storageRegions = storageRegions?.let { slots -> IntArray(starts.size) { slots[starts[it]/3] } },
        earlierRegions = earlierRegions?.let { slots -> IntArray(starts.size) { slots[starts[it]/3] } })

    internal fun category(t: Int) = source.types[faces[t]]
    internal fun detail(t: Int) = source.details[faces[t]]
}

internal class RegionTable(val types: Array<SemanticCategory>) {
    var anchor: AssemblyAnchor? = null
    val objects = IntArray(types.size) { it }
    val details = arrayOfNulls<PartHint>(types.size)
    val panelAxis = ByteArray(types.size)
}

/**
 * Vertex paint cannot represent two colours on the same vertex. Only split a shared index
 * when the incident faces really belong to different selectable regions. Original geometry
 * still determines room identity. Split slots use their first raw face corner as a stable ID.
 */
internal class PaintSeams(private val originalCount: Int, private val next: IntArray, private val first: IntArray,
                          val history: SeamHistory? = null) {
    fun saveIndex(v: Int) = if (first[v] < 0) v else originalCount + first[v]

    fun resolve(index: Int, indices: IntArray): Int {
        if (index in 0 until originalCount) return index
        if (index < originalCount) return -1
        val corner = index - originalCount
        if (history!=null && corner in indices.indices &&
            (corner in history.earlier || corner in history.recent)) return indices[corner]
        val k = if (corner >= indices.size) corner-indices.size else corner
        if (k !in indices.indices) return -1
        val v = indices[k]
        return if (first[v] == corner) v else -1
    }

    fun earlierOnly(index: Int): Boolean {
        val h = history ?: return false
        if (index<originalCount) return index in h.formerlyUnsplit
        val corner = index-originalCount
        return corner in h.earlier && corner !in h.recent
    }

    fun aliases(index: Int, earlier: Boolean): IntArray? {
        val h = history ?: return null
        if (index<originalCount) return null
        val corner = index-originalCount
        return if (earlier) h.earlier[corner] ?: h.recent[corner] else h.recent[corner] ?: h.earlier[corner]
    }

    // An old save painted a single shared vertex. Restore its value on every incident side.
    fun nextLegacy(index: Int, v: Int) = if (index < originalCount) next[v] else -1
}

internal object SurfaceAnalysis {
    /** Resolve all labels once on the scan worker, before splitting into spatial tiles. */
    fun index(d: SpatialMeshChunkData): MeshRegions = analyze(d, refine = true)

    /** Map the original edge connectivity onto the barycentric grid emitted by
     * SubdividedMeshBuilder. This is limited to generated, non-uniform triangle grids.
     * The SDK's raw meshes still use the regular welded graph. */
    fun inheritRegions(mesh: SpatialMeshChunkData, divisions: List<Int>): SpatialMeshChunkData {
        val coarse = IntArray(divisions.size * 3)
        var start = 0
        for (i in divisions.indices) {
            val n = divisions[i]
            coarse[3*i] = start
            coarse[3*i+1] = start + n
            start += (n+1)*(n+2)/2
            coarse[3*i+2] = start - 1
        }
        if (start != mesh.vertexCount) return mesh
        val original = SpatialMeshChunkData(mesh.id,mesh.displayName,mesh.positions,mesh.normals,
            coarse,mesh.vertexSemantics,mesh.primaryCategory)
        val layout = analyze(original,refine = false)
        val ids = IntArray(mesh.triangleCount)
        val borders = ByteArray(mesh.triangleCount)
        var t = 0
        for (i in divisions.indices) {
            val n = divisions[i]
            val perimeter = layout.borders[i].toInt()
            for (row in 0 until n) {
                val last = n - row - 1
                for (col in 0..last) {
                    var mask = 0
                    if (row == 0) mask = mask or 1
                    if (col == last) mask = mask or 2
                    if (col == 0) mask = mask or 4
                    borders[t] = (mask and perimeter).toByte()
                    ids[t++] = layout.faces[i]
                    if (col < last) ids[t++] = layout.faces[i] // inverted interior triangle
                }
            }
        }
        val regions = MeshRegions(layout.source, ids, borders)
        ObjectParts.refine(mesh,regions)
        return SpatialMeshChunkData(mesh.id,mesh.displayName,mesh.positions,mesh.normals,mesh.indices,
            mesh.vertexSemantics,mesh.primaryCategory,mesh.contourEdges,mesh.hasExtractedContours,
            mesh.sourceGroupId,regions)
    }

    /**
     * Recover isolated missing votes from the original one-ring only. A shared
     * position can have several indices on a texture seam. Keep all conflicting
     * neighbours as vetoes, and never let an inferred label vote for another.
     */
    private fun support(d: SpatialMeshChunkData, points: IntArray, first: IntArray,
        next: IntArray, tags: ByteArray): IntArray? {
        val labels=d.vertexSemantics
        val idx=d.indices
        val other = SemanticCategory.OTHER
        if (labels.size != points.size || labels.none { it == other } || SemanticCategory.entries.size > 31) return null
        val votes = IntArray(labels.size)
        // A texture seam can duplicate a labelled vertex as OTHER. Collect
        // ORIGINAL labels at each welded position before reading its one-ring.
        // Never give a dangling index or an unused vertex a vote.
        val raw = IntArray(labels.size)
        var gaps = false
        fun mark(i: Int) {
            val type = labels[i]
            if (type != other) raw[points[i]] = raw[points[i]] or (1 shl type.ordinal)
        }
        for (t in 0 until idx.size / 3) {
            val a = idx[t*3]
            val b = idx[t*3+1]
            val c = idx[t*3+2]
            if (a !in points.indices || b !in points.indices || c !in points.indices) continue
            if (points[a] == points[b] || points[b] == points[c] || points[a] == points[c]) continue
            mark(a)
            mark(b)
            mark(c)
        }
        // A second independent known vertex also counts when it is on a
        // different incident face. Copies on a UV seam still count only once.
        fun add(vertex: Int, mask: Int, source: Int) {
            val prior = first[vertex]
            if (prior < 0) first[vertex] = source
            else if (prior != source) votes[vertex] = votes[vertex] or Int.MIN_VALUE
            votes[vertex] = votes[vertex] or mask
        }
        for (t in 0 until idx.size / 3) {
            val a = idx[t*3]
            val b = idx[t*3+1]
            val c = idx[t*3+2]
            if (a !in points.indices || b !in points.indices || c !in points.indices) continue
            val x = points[a]
            val y = points[b]
            val z = points[c]
            if (x == y || x == z || y == z) continue
            var mask = raw[x] or raw[y] or raw[z]
            if (mask == 0) {
                tags[t]=-1
                gaps=true
                continue
            }
            // Different labels stay in the mask and veto the repair,
            // even when two copies of one position supply both labels.
            if (raw[x] and raw[y] != 0 || raw[y] and raw[z] != 0 || raw[z] and raw[x] != 0)
                mask = mask or Int.MIN_VALUE
            if (mask == (1 shl SemanticCategory.PLANT.ordinal)) {
                tags[t]=-1
                gaps=true
            }
            val source = when {
                raw[x] != 0 -> x
                raw[y] != 0 -> y
                else -> z
            }
            add(x,mask,source)
            add(y,mask,source)
            add(z,mask,source)
        }
        first.fill(-1)
        if (gaps) LabelGaps(d,points,raw,votes,first,next).resolve(tags)
        return votes
    }

    private fun supported(a: Int,b: Int,c: Int): SemanticCategory {
        val tags = (a or b or c) and Int.MAX_VALUE
        // Two corners must touch reliable votes. Touching a known surface
        // with a single corner must not classify an unrelated object.
        if ((a ushr 31) + (b ushr 31) + (c ushr 31) < 2 || tags.countOneBits() != 1)
            return SemanticCategory.OTHER
        return SemanticCategory.entries[tags.countTrailingZeroBits()]
    }

    private fun analyze(d: SpatialMeshChunkData, refine: Boolean, roomFaces: BooleanArray? = null,
                        allowCover: Boolean = true, previousPoints: IntArray? = null): MeshRegions {
        d.regions?.let { return it }
        val p = d.positions
        val idx = d.indices
        val labels = d.vertexSemantics
        val n = d.triangleCount
        val parent = IntArray(n) { -1 }
        val tags = ByteArray(n)
        val borders = ByteArray(n) { 7 }
        val weld = if (previousPoints!=null) Weld(previousPoints) else weld(p,idx)
        val points = weld.points
        val mixed = labels.isNotEmpty() && labels.any { it != labels[0] }
        val uniform = when {
            labels.isEmpty() -> d.primaryCategory
            !mixed && labels.size>=d.vertexCount -> labels[0]
            else -> null
        }
        val heads = weld.scratch.apply { fill(-1) }
        val next = IntArray(idx.size)
        val votes = if (mixed) support(d,points,heads,next,tags) else null
        // Keep the opposite endpoint beside the edge link. Avoid chasing
        // the triangle and the weld table repeatedly on high-valence fans.
        val opposite = IntArray(idx.size)
        val cover = allowCover && refine && roomFaces == null && FloorCover.matches(d)
        var planes: PlanePatches? = null

        fun root(start: Int): Int {
            var i = start
            while (parent[i] >= 0) {
                val j = parent[i]
                if (parent[j] >= 0) parent[i] = parent[j]
                i = j
            }
            return i
        }

        for (t in 0 until n) {
            val k = t * 3
            val a = idx[k]
            val b = idx[k + 1]
            val c = idx[k + 2]
            if (a !in points.indices || b !in points.indices || c !in points.indices) {
                tags[t] = SemanticCategory.OTHER.ordinal.toByte()
                borders[t] = 0
                continue
            }
            var type = uniform ?: RoomObjectProfile.category(labels.getOrElse(a) { d.primaryCategory },
                labels.getOrElse(b) { d.primaryCategory }, labels.getOrElse(c) { d.primaryCategory })
            if (type == SemanticCategory.OTHER && votes != null) {
                type = if (tags[t]>0) SemanticCategory.entries[tags[t]-1]
                    else supported(votes[points[a]],votes[points[b]],votes[points[c]])
            }
            tags[t] = type.ordinal.toByte()
            val plane = type == SemanticCategory.WALL || type == SemanticCategory.CEILING ||
                (type == SemanticCategory.FLOOR && !cover) ||
                roomFaces?.get(t) == true
            if (plane) {
                val patches = planes ?: PlanePatches(d).also { planes = it }
                if (!patches.include(t,a*3,b*3,c*3)) {
                    borders[t] = 0
                    continue
                }
            }
            if (points[a] == points[b] || points[b] == points[c] || points[a] == points[c]) continue
            for (j in 0..2) {
                val e = k + j
                val x = points[idx[e]]
                val y = points[idx[if (j == 2) k else e+1]]
                val lo = minOf(x,y)
                val hi = maxOf(x,y)
                var prior = heads[hi]
                while (prior >= 0) {
                    val face = prior / 3
                    if (opposite[prior]==lo && tags[t]==tags[face] && (!plane || planes!!.connect(e,prior))) {
                        if (plane) break
                        val edge = prior - face*3
                        val i = root(t)
                        val r = root(face)
                        if (i != r) {
                            if (parent[i] < parent[r]) { parent[i] += parent[r]; parent[r] = i }
                            else { parent[r] += parent[i]; parent[i] = r }
                        }
                        borders[t] = (borders[t].toInt() and (1 shl j).inv()).toByte()
                        borders[face] = (borders[face].toInt() and (1 shl edge).inv()).toByte()
                        break
                    }
                    prior = next[prior]
                }
                if (prior < 0) {
                    opposite[e] = lo
                    next[e] = heads[hi]
                    heads[hi] = e
                }
            }
        }
        val earlier = planes?.assign(parent,borders)
        // Compact root IDs so a tile only needs the shared table and one small integer per face.
        var count = 0
        for (t in parent.indices) {
            if (parent[t] >= 0) parent[t] = root(t) else count++
        }
        val types = Array(count) { SemanticCategory.OTHER }
        var r = 0
        for (t in parent.indices) if (parent[t] < 0) {
            types[r] = SemanticCategory.entries[tags[t].toInt()]
            parent[t] = -1 - r++
        }
        for (t in parent.indices) if (parent[t] >= 0) parent[t] = parent[parent[t]]
        for (t in parent.indices) parent[t] = -1 - parent[t]
        val groups = CornerSeams.repair(d,points,parent,borders,types,roomFaces)
        if (cover) {
            // Old drawings could paint different sides of a curled rim separately.
            // Keep their exact slot addresses while exposing one continuous selection.
            // This single non-refining pass cannot enter the cover branch again.
            if (groups.singleOrNull() == SemanticCategory.FLOOR) {
                val original = analyze(d,refine=false)
                val table = RegionTable(groups)
                table.details[0] = PartHint.COVER
                return MeshRegions(table,parent,borders,storageRegions=original.faces,
                    earlierRegions=original.earlierRegions)
            }
            // Several detached sheets or unresolved holes need normal plane boundaries.
            return analyze(d,refine=true,allowCover=false)
        }
        // A short edge used to leave some triangles individually paintable.
        // Recover those boundaries with the original vertex assignment, only
        // on affected meshes. The saved assignment cannot re-enter this pass.
        val history = weld.before?.let {
            val former = analyze(d,false,roomFaces,previousPoints=it)
            val older = former.earlierRegions
            if (older!=null) for (t in older.indices) {
                // Earlier plane IDs and ordinary object IDs are separate spaces.
                if (older[t]>=0) former.faces[t] = n+older[t]
            }
            former.faces
        } ?: earlier
        val regions = MeshRegions(RegionTable(groups), parent, borders,earlierRegions=history)
        if (refine) {
            // A label hole in furniture is not an independent picture or vase.
            val uncertain = if (mixed && SemanticCategory.OTHER in groups) {
                val flags = BooleanArray(groups.size)
                for (t in parent.indices) if (groups[parent[t]] == SemanticCategory.OTHER) {
                    for (j in 0..2) {
                        val v = idx[3*t+j]
                        if (v !in points.indices) continue
                        if (labels.getOrNull(v) != SemanticCategory.OTHER ||
                            votes != null && votes[points[v]] != 0) flags[parent[t]] = true
                    }
                }
                flags
            } else null
            val architectural = roomFaces?.let { mask ->
                val flags = BooleanArray(groups.size)
                for (t in parent.indices) if (mask[t]) flags[parent[t]] = true
                flags
            }
            // At most one retry. Keep unrelated objects in the same anchor
            // connected under the ordinary object rules.
            val unlabelled = roomFaces == null && !mixed && d.primaryCategory == SemanticCategory.OTHER &&
                (labels.firstOrNull() ?: d.primaryCategory) == SemanticCategory.OTHER
            val mask = ObjectParts.refine(d,regions,uncertain,unlabelled,architectural)
            if (mask != null) return analyze(d,refine,mask)
        }
        return regions
    }

    // A 0.1 mm radius, not a rounded coordinate match. Search adjacent cells only near a
    // cell boundary. Coincident UV seams connect. Sheets 0.4 mm apart never share an edge.
    private const val EPS = .0001f
    private class Weld(val points: IntArray, val scratch: IntArray = IntArray(points.size), val before: IntArray? = null)
    private fun weld(p: FloatArray, idx: IntArray): Weld {
        val count = p.size/3
        var size = 16
        while (size < count) size = size shl 1
        val heads = IntArray(size) { -1 }
        val next = IntArray(count)
        val result = IntArray(count)
        fun hash(x: Int,y: Int,z: Int) = ((x*73856093) xor (y*19349663) xor (z*83492791)) and (size-1)
        fun cell(x: Float) = floor(x*1024f + .5f).toInt()
        var approximate = false
        for (v in result.indices) {
            val k = v*3
            val x = p[k]; val y = p[k+1]; val z = p[k+2]
            var nearest = -1
            search@ for (a in cell(x-EPS)..cell(x+EPS))
                for (b in cell(y-EPS)..cell(y+EPS))
                    for (c in cell(z-EPS)..cell(z+EPS)) {
                        var u = heads[hash(a,b,c)]
                        while (u >= 0) {
                            val i = u*3
                            val dx = x-p[i]; val dy = y-p[i+1]; val dz = z-p[i+2]
                            val distance = dx*dx + dy*dy + dz*dz
                            if (distance <= EPS*EPS) {
                                if (distance>0f) approximate = true
                                nearest = u
                                break@search
                            }
                            u = next[u]
                        }
                    }
            if (nearest < 0) {
                val h = hash(cell(x),cell(y),cell(z))
                next[v] = heads[h]
                heads[h] = v
                nearest = v
            }
            result[v] = nearest
        }
        return if (approximate) preserveShortEdges(p,idx,result,next) else Weld(result,next)
    }

    // A real mesh edge can be shorter than the seam tolerance. Rebuild only
    // those welds by exact position, retaining their coincident UV copies.
    // The hash chains are dead here, so use -2 to mark affected representatives.
    private fun preserveShortEdges(p: FloatArray, idx: IntArray, points: IntArray, next: IntArray): Weld {
        var split = false
        for (t in 0 until idx.size/3) {
            val k = t*3
            var a = idx[k+2]
            for (j in k..k+2) {
                val b = idx[j]
                if (a in points.indices && b in points.indices && points[a]==points[b] && a!=b &&
                    (p[a*3]!=p[b*3] || p[a*3+1]!=p[b*3+1] || p[a*3+2]!=p[b*3+2])) {
                    next[points[a]] = -2
                    split = true
                }
                a = b
            }
        }
        if (!split) return Weld(points,next)
        val before = points.copyOf()
        val exact = HashMap<Vec3f,Int>()
        for (v in points.indices) if (next[points[v]] == -2) {
            val k = v*3
            val pos = Vec3f(p[k],p[k+1],p[k+2])
            points[v] = exact.getOrPut(pos) { v }
        }
        return Weld(points,next,before)
    }

    fun prepare(d: SpatialMeshChunkData): SpatialMeshChunkData {
        val layout = index(d)
        if (layout.seams != null) return d
        val onlyType = layout.source.types.singleOrNull()
        val ids = layout.storageRegions ?: layout.faces
        val former = layout.earlierRegions?.let { SeamHistory.find(d,ids,it) }
        if (layout.storageRegions == null && former == null && onlyType != null &&
            d.vertexSemantics.size == d.vertexCount && d.vertexSemantics.all { it == onlyType }) {
            // A single connected patch with consistent labels cannot have a paint seam.
            if (d.regions === layout) return d
            return SpatialMeshChunkData(d.id,d.displayName,d.positions,d.normals,d.indices,
                d.vertexSemantics,d.primaryCategory,d.contourEdges,d.hasExtractedContours,d.sourceGroupId,layout)
        }
        val original = d.indices
        val slots = IntArray(d.vertexCount) { -1 }
        var changed = false
        var duplicates: HashMap<Long, Int>? = null
        var indices = original
        var size = d.vertexCount
        for (t in ids.indices) {
            val resolved = layout.category(t)
            for (j in 0..2) {
                val k = t*3+j
                val v = original[k]
                if (v !in slots.indices) continue
                val region = if (former?.separate?.get(v)==true) Int.MAX_VALUE-k else ids[t]
                val slot = slots[v]
                if (slot < 0) {
                    slots[v] = region
                    if (resolved != d.vertexSemantics.getOrNull(v)) changed = true
                } else if (slot != region) {
                    val extra = duplicates ?: HashMap<Long, Int>().also {
                        duplicates = it
                        indices = original.copyOf()
                    }
                    val key = (v.toLong() shl 32) or region.toLong()
                    indices[k] = extra.getOrPut(key) { size++ }
                }
            }
        }
        if (!changed && size == d.vertexCount && layout === d.regions) return d
        fun category(id: Int): SemanticCategory = onlyType ?: if (id<layout.source.types.size)
            layout.source.types[id] else layout.category((Int.MAX_VALUE-id)/3)
        val semantics = if (!changed && size == d.vertexCount) d.vertexSemantics else
            Array(size) { v ->
                if (v >= slots.size) d.primaryCategory
                else if (slots[v] >= 0) category(slots[v])
                else d.vertexSemantics.getOrElse(v) { d.primaryCategory }
            }
        val positions = if (size == d.vertexCount) d.positions else d.positions.copyOf(size*3)
        val normals = if (size == d.vertexCount) d.normals else d.normals.copyOf(size*3)
        val remapped = duplicates?.let { extra ->
            val next = IntArray(size) { -1 }
            val first = IntArray(size) { -1 }
            for ((key, copy) in extra) {
                val src = (key ushr 32).toInt()
                semantics[copy] = category(key.toInt())
                d.positions.copyInto(positions,copy*3,src*3,src*3+3)
                if (src*3+2 < d.normals.size) d.normals.copyInto(normals,copy*3,src*3,src*3+3)
                next[copy] = next[src]
                next[src] = copy
            }
            for (k in indices.indices) {
                val v = indices[k]
                if (v in first.indices && (v >= slots.size || next[v] >= 0) && first[v] < 0)
                    first[v] = if (former?.separate?.get(original[k])==true) indices.size+k else k
            }
            MeshRegions(layout.source, layout.faces, layout.borders, PaintSeams(slots.size, next, first,former?.history))
        } ?: layout
        return SpatialMeshChunkData(d.id,d.displayName,positions,normals,indices,semantics,d.primaryCategory,
            d.contourEdges,d.hasExtractedContours,d.sourceGroupId,remapped)
    }
}
