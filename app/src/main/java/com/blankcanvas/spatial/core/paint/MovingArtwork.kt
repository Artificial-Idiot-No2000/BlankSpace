package com.blankcanvas.spatial.core.paint

import com.blankcanvas.spatial.core.mesh.*
import kotlin.math.*

/** Immutable preview. The same selection as whole-object fill, with an independent pose.
 * Work history and the permanently locked room never receive observation data. */
internal class MovingArtwork(
    val source: String,
    val label: SemanticCategory,
    val reference: RigidLandmarks,
    val parts: Map<String, RigidLandmarks>,
    val art: Exhibit,
    val lines: Int,
    val filled: Int,
) {
    companion object {
        fun supported(label: SemanticCategory) = when(label) {
            SemanticCategory.CHAIR, SemanticCategory.TABLE, SemanticCategory.SOFA,
            SemanticCategory.LAMP, SemanticCategory.PLANT, SemanticCategory.CABINET,
            SemanticCategory.BED, SemanticCategory.SCREEN -> true
            else -> false
        }

        private const val LIMIT = 48_000
        private const val CONTACT = .027f

        /** Called on a worker, using the frozen geometry and immutable brush pages. */
        fun bind(hit: MeshRaycastHit, room: List<PaintableChunk>, ink: InkHistory,
                 coats: List<ChunkPaintSnapshot>, demo: Boolean): MovingArtwork? {
            if (!supported(hit.semanticCategory) || hit.faceIndex < 0) return null
            val selected = room.firstOrNull { it.id == hit.chunkId } ?: return null
            val id = selected.data.sourceGroupId
            val topology = FillTopology(id,room)
            if (!topology.select(selected, hit.semanticCategory, hit.faceIndex, true)) return null
            val masks = topology.selectedFaces()
            // Whole-object fill may already have verified one unique, reciprocal partner.
            // Bind each source separately and require a single rigid fit across both.
            val counts = LinkedHashMap<String,Int>()
            for ((tile, faces) in masks) {
                val group = tile.data.sourceGroupId
                counts[group] = (counts[group] ?: 0) + faces.cardinality()
            }
            if (id !in counts || counts.size > 2) return null
            val surfaceCount = masks.values.sumOf { it.cardinality() }
            if (surfaceCount !in 2..LIMIT) return null
            val maxSize = min(LIMIT,surfaceCount + ink.pages.sumOf { it.argbs.size })
            val coords = FloatArray(9*maxSize)
            val colors = IntArray(maxSize)
            val order = IntArray(maxSize)
            var n = 0
            var painted = 0
            val capacity = if (counts.size == 1) 36 else 28
            val landmarks = counts.mapValues { ArrayList<Vec3f>(capacity) }
            val visited = HashMap<String,Int>()
            val light = Vec3f(-.34f,.83f,.42f)
            var minX = Float.MAX_VALUE; var maxX = -minX
            var minY = minX; var maxY = maxX
            var minZ = minX; var maxZ = maxX
            for ((tile, faces) in masks) {
                val group = tile.data.sourceGroupId
                val samples = landmarks.getValue(group)
                val total = counts.getValue(group)
                var visit = visited[group] ?: 0
                val base = IntArray(tile.vertexCount)
                coats.firstOrNull { it.chunkId == tile.id }?.let { coat ->
                    tile.data.forSavedColors(coat.vertices) { v, entry -> base[v] = entry.argb }
                }
                val idx = tile.data.indices
                var t = faces.nextSetBit(0)
                while (t >= 0) {
                    val k = t*3
                    var argb = 0
                    // Spread the selection over the entire object, including its last tiles.
                    var sampleFace = samples.size * total <= visit++ * capacity
                    for (j in 0..2) {
                        val v = idx[k+j]
                        if (base[v]!=0) argb = base[v]
                        val p = tile.getVertexPosition(v)
                        minX=min(minX,p.x); minY=min(minY,p.y); minZ=min(minZ,p.z)
                        maxX=max(maxX,p.x); maxY=max(maxY,p.y); maxZ=max(maxZ,p.z)
                        if (sampleFace && samples.size < capacity && samples.none { it.distanceSquaredTo(p) < .0004f }) {
                            samples.add(p)
                            if (total >= capacity) sampleFace = false
                        }
                    }
                    if (argb != 0) painted++
                    if (demo || argb != 0) {
                        if (argb == 0) {
                            val a=tile.getVertexPosition(idx[k])
                            val b=tile.getVertexPosition(idx[k+1])
                            val c=tile.getVertexPosition(idx[k+2])
                            val shade=(163 + 65*light.dot((b-a).cross(c-a).normalized())).roundToInt()
                            argb = (255 shl 24) or (shade shl 16) or ((shade+10) shl 8) or (shade+20)
                        }
                        for (j in 0..2) {
                            val p=idx[k+j]*3
                            tile.data.positions.copyInto(coords,n*9+j*3,p,p+3)
                        }
                        colors[n++] = argb
                    }
                    t=faces.nextSetBit(t+1)
                }
                visited[group] = visit
            }
            val parts = landmarks.mapValues { RigidLandmarks(it.value) }
            // A small companion (e.g. the lamp foot) can corroborate its larger partner.
            // It may never determine a pose by itself.
            if (parts.values.none { it.usable } || parts.values.any { it.points.size < 4 }) return null
            val reference = if (parts.size == 1) parts.getValue(id) else RigidLandmarks(landmarks.values.flatten())
            if (!reference.usable) return null
            val backdrop = n
            val nearby = room.filter {
                it.boundsMax.x >= minX-.06f && it.boundsMin.x <= maxX+.06f &&
                it.boundsMax.y >= minY-.06f && it.boundsMin.y <= maxY+.06f &&
                it.boundsMax.z >= minZ-.06f && it.boundsMin.z <= maxZ+.06f
            }
            // Determine the nearest actual supporting face on either side of the ink.
            // A nearby wall or second chair wins ties, so their strokes cannot travel.
            val stack = IntArray(64)
            fun belongs(p: Vec3f, normal: Vec3f): Boolean {
                var own = Float.MAX_VALUE
                var other = Float.MAX_VALUE
                val receiver = object : ChunkRayBvh.Hit {
                    lateinit var tile: PaintableChunk
                    override fun record(distance: Float, nx: Float, ny: Float, nz: Float, face: Int) {
                        if (masks[tile]?.get(face) == true) own = min(own,distance)
                        else other = min(other,distance)
                    }
                }
                val back = normal * -1f
                for (tile in nearby) {
                    receiver.tile = tile
                    tile.rayBvh.traceWithStack(p,normal,-.0001f,CONTACT,receiver,stack)
                    tile.rayBvh.traceWithStack(p,back,-.0001f,CONTACT,receiver,stack)
                }
                return own <= CONTACT && own+.001f < other
            }
            for (page in ink.pages) for (i in page.argbs.indices) {
                val flags = page.attributes.getOrElse(i){0}
                if (flags and 4 != 0 || flags ushr 30 != 0 || ink.visibleLayers and (1 shl (flags and 3)) == 0) continue
                val k = i * 9
                val xyz = page.coords
                // SurfacePaintBuffer.writeFanDisc emits consecutive sectors sharing the
                // actual brush contact. Test the common centre, not separate centroids
                // that can hang over the edge of a leaf or land on a neighbouring chair.
                fun sharesFan(j: Int, rim: Int, shared: Int): Boolean {
                    if (j !in page.argbs.indices || flags != page.attributes.getOrElse(j){0} ||
                        page.argbs[i] != page.argbs[j]) return false
                    for (d in 0..2) if (xyz[k+d] != xyz[j*9+d] ||
                        xyz[k+rim+d] != xyz[j*9+shared+d]) return false
                    return true
                }
                val fan = sharesFan(i-1,3,6) || sharesFan(i+1,6,3)
                val p = if (fan) Vec3f(xyz[k],xyz[k+1],xyz[k+2]) else
                    Vec3f((xyz[k]+xyz[k+3]+xyz[k+6])/3,(xyz[k+1]+xyz[k+4]+xyz[k+7])/3,
                        (xyz[k+2]+xyz[k+5]+xyz[k+8])/3)
                if (p.x < minX-CONTACT || p.x > maxX+CONTACT || p.y < minY-CONTACT ||
                    p.y > maxY+CONTACT || p.z < minZ-CONTACT || p.z > maxZ+CONTACT) continue
                val a = Vec3f(xyz[k],xyz[k+1],xyz[k+2])
                val b = Vec3f(xyz[k+3],xyz[k+4],xyz[k+5])
                val c = Vec3f(xyz[k+6],xyz[k+7],xyz[k+8])
                val axis = (b-a).cross(c-a)
                if (axis.lengthSquared()<1e-18f || !belongs(p,axis.normalized())) continue
                if (n >= maxSize) return null
                xyz.copyInto(coords,n*9,k,k+9)
                order[n]=(flags ushr 9) and 0x1fffff
                colors[n++]=page.argbs[i]
            }
            if (n == 0) return null
            val art = Exhibit(coords.copyOf(n*9),colors.copyOf(n),order.copyOf(n),backdrop,Vec3f(0f,0f,1f))
            return MovingArtwork(id, hit.semanticCategory, reference, parts, art, n-backdrop, painted)
        }
    }
}
