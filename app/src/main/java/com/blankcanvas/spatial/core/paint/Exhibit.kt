package com.blankcanvas.spatial.core.paint

import com.blankcanvas.spatial.core.mesh.SpatialMeshChunkData
import com.blankcanvas.spatial.core.mesh.Vec3f
import java.io.BufferedOutputStream
import java.io.OutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** A self-contained set of visible, non-indexed triangles in OpenXR metres. */
internal class Exhibit(
    val coords: FloatArray, val rgba: IntArray, val steps: IntArray,
    val backdrop:Int=0, private val face:Vec3f?=null,
    // In a flat projection a sheet and its own ink form a single paint layer.
    // Only gallery copies with boards need these references. The GLB stays in 3D.
    internal val sheetCenters: Array<Vec3f?>? = null,
) {
    private var ink: ExhibitInk? = null
    var cues: List<ExhibitCue> = emptyList()
        private set
    val size = rgba.size
    val minPoint: Vec3f
    val maxPoint: Vec3f
    val center: Vec3f
    val span: Float
    val viewingAxis: Vec3f

    init {
        require(size>0 && coords.size==size*9 && steps.size==size)
        var x = Float.MAX_VALUE
        var y = x
        var z = x
        var xx = -x
        var yy = xx
        var zz = xx
        var p = 0
        while (p<coords.size) {
            x = min(x,coords[p]); xx = max(xx,coords[p++])
            y = min(y,coords[p]); yy = max(yy,coords[p++])
            z = min(z,coords[p]); zz = max(zz,coords[p++])
        }
        minPoint = Vec3f(x,y,z)
        maxPoint = Vec3f(xx,yy,zz)
        center = (minPoint+maxPoint)*.5f
        span = maxOf(xx-x,yy-y,zz-z,.02f)
        viewingAxis = face ?: chooseViewingAxis(maxPoint - minPoint)
    }

    /**
     * Choose the side exposing the ink itself. Two thin drawings metres apart have a
     * deep bounding box even when both face the same wall. Weight by projected triangle
     * area rather than count so the tiny facets of a 3D brush cannot dominate the view.
     * This runs on the library worker while building the exhibit, never on frame ticks.
     */
    private fun chooseViewingAxis(extent: Vec3f): Vec3f {
        var areaX = 0.0
        var areaY = 0.0
        var areaZ = 0.0
        val p = coords
        var i = 0
        while (i < p.size) {
            val ax = p[i+3] - p[i]
            val ay = p[i+4] - p[i+1]
            val az = p[i+5] - p[i+2]
            val bx = p[i+6] - p[i]
            val by = p[i+7] - p[i+1]
            val bz = p[i+8] - p[i+2]
            val opacity = (rgba[i/9] ushr 24).toDouble()
            areaX += abs(ay*bz - az*by) * opacity
            areaY += abs(az*bx - ax*bz) * opacity
            areaZ += abs(ax*by - ay*bx) * opacity
            i += 9
        }
        // A little yaw or pitch keeps separated, parallel surfaces distinguishable.
        val bias = .08f
        return when {
            areaZ > max(areaX, areaY)*1.18 ->
                if (extent.z > max(extent.x, extent.y)*.28f) Vec3f(0f,bias,1f).normalized()
                else Vec3f(0f,0f,1f)
            areaX > max(areaY, areaZ)*1.18 -> Vec3f(1f,0f,bias).normalized()
            areaY > max(areaX, areaZ)*1.18 -> Vec3f(0f,1f,bias).normalized()
            extent.y < min(extent.x,extent.z)*.28f -> Vec3f(0f,1f,bias).normalized()
            extent.x < min(extent.y,extent.z)*.28f -> Vec3f(1f,0f,bias).normalized()
            extent.z < min(extent.x,extent.y)*.28f -> Vec3f(0f,0f,1f)
            else -> Vec3f(.55f,.36f,1f).normalized()
        }
    }

    /** Sorted by stroke ID. File order is used for legacy snapshots. */
    fun order(): IntArray {
        var ordered = true
        for (i in 1 until size) if (steps[i]<steps[i-1]) { ordered=false;break }
        if (ordered) return IntArray(size) { it }
        val keys = LongArray(size) { (steps[it].toLong() shl 32) or it.toLong() }
        keys.sort()
        return IntArray(size) { keys[it].toInt() }
    }

    fun scaled(limit: Int): Exhibit {
        val take = min(size,limit)
        require(take>0)
        // Removing even one of the two paper triangles cuts the canvas in half.
        val keep = if (take>backdrop || take==size) backdrop else 0
        val indices = order()
        val points = FloatArray(take*9)
        val colors = IntArray(take)
        val ids = IntArray(take)
        val centers = sheetCenters?.let { arrayOfNulls<Vec3f>(take) }
        val marks = ink
        val active = if (marks == null) null else InkAnchors()
        fun source(i: Int) = if(i<keep) i else indices[keep+((i-keep).toLong()*(size-keep)/(take-keep)).toInt()]
        for (i in 0 until take) {
            val src = source(i)
            if (marks?.marked(src) == true) active?.mark(i,true)
            coords.copyInto(points, i*9,src*9,src*9+9)
            colors[i] = rgba[src]
            ids[i] = steps[src]
            if (centers != null) centers[i] = sheetCenters?.get(src)
        }
        val preview = Exhibit(points,colors,ids,keep,face,centers)
        if (marks != null && active != null) preview.cues = marks.bind(preview,active,::source)
        return preview
    }

    companion object {
        fun build(snap: PaintSnapshot, room: Map<String,SpatialMeshChunkData> = emptyMap(),
                  boards: List<BoardBackdrop> = emptyList()): Exhibit? = build(snap,room,boards,false)

        fun build(snap: PaintSnapshot, room: Map<String,SpatialMeshChunkData>,
                  boards: List<BoardBackdrop>, playback: Boolean): Exhibit? {
            val sp = snap.surfacePaint
            val coat = snap.chunks.mapNotNull { c -> room[c.chunkId]?.let { it to c.vertices } }
            val total = sp.triangleCount + coat.sumOf { it.first.indices.size/3 } + boards.sumOf { it.faces }
            if (total == 0) return null
            val coords = FloatArray(total*9)
            val colors = IntArray(total)
            val order = IntArray(total)
            var n = 0
            val centers = if (boards.isEmpty()) null else arrayOfNulls<Vec3f>(total)
            val sheets = if (centers == null) null else arrayOfNulls<Vec3f>(4)
            for (bg in boards) {
                val start = n
                n = bg.write(coords,colors,n)
                centers?.fill(bg.board.center, start, n)
                sheets?.set(bg.board.id, bg.board.center)
            }
            val fixed=n
            for ((chunk,records) in coat) {
                val painted = IntArray(chunk.vertexCount)
                chunk.forSavedColors(records) { vertex, entry -> painted[vertex] = entry.argb }
                val indices = chunk.indices
                for (i in 0..indices.size-3 step 3) {
                    val a = indices[i]
                    val b = indices[i+1]
                    val c = indices[i+2]
                    if (a !in painted.indices || b !in painted.indices || c !in painted.indices) continue
                    val color = when {
                        painted[a]!=0 -> painted[a]
                        painted[b]!=0 -> painted[b]
                        painted[c]!=0 -> painted[c]
                        else -> continue
                    }
                    // Never export unpainted room geometry or tracking metadata.
                    for (k in 0..2) {
                        val p = indices[i+k]*3
                        chunk.positions.copyInto(coords,n*9+k*3,p,p+3)
                    }
                    colors[n++] = color
                }
            }
            val marks = if (playback && sp.attributes.any { it and InkStyle.ANCHOR != 0 })
                ExhibitInk(n,sp.triangleCount,boards) else null
            for (i in sp.triangleArgb.indices) {
                val attr = sp.attributes.getOrElse(i) { 0 }
                if (sp.visibleLayers and (1 shl (attr and 3)) == 0) continue
                sp.triangleCoords.copyInto(coords,n*9,i*9,i*9+9)
                order[n] = (attr ushr 9) and 0x1FFFFF
                if (attr and InkStyle.ANCHOR != 0 && InkStyle.finish(attr).animated && sp.triangleArgb[i] ushr 24 != 0)
                    marks?.remember(n,attr)
                if (centers != null) centers[n] = sheets?.get(attr ushr 30)
                colors[n++] = sp.triangleArgb[i]
            }
            if (n==0) return null
            val front=boards.firstOrNull()?.board?.normal?.takeIf { abs(it.y)<.999f }
            val art = if (total==n) Exhibit(coords,colors,order,fixed,front,centers)
                else Exhibit(coords.copyOf(n*9),colors.copyOf(n),order.copyOf(n),fixed,front,centers?.copyOf(n))
            art.ink = marks
            return art
        }
    }
}

/** glTF 2.0 binary, unlit, double sided and with per-vertex alpha. */
internal object ExhibitGlb {
    fun write(art: Exhibit, stream: OutputStream) {
        val out = BufferedOutputStream(stream,65536)
        fun le(value: Int) {
            out.write(value)
            out.write(value ushr 8)
            out.write(value ushr 16)
            out.write(value ushr 24)
        }
        fun vector(v: Vec3f) = "[${v.x},${v.y},${v.z}]"
        val count = art.size*3
        val length = count*16
        val alpha = if (art.rgba.any { it ushr 24 < 255 }) "BLEND" else "OPAQUE"
        val json = """
            {"asset":{"version":"2.0","generator":"BlankCanvas"},"extensionsUsed":["KHR_materials_unlit"],
             "scene":0,"scenes":[{"nodes":[0]}],"nodes":[{"mesh":0}],
             "meshes":[{"primitives":[{"attributes":{"POSITION":0,"COLOR_0":1},"material":0,"mode":4}]}],
             "materials":[{"doubleSided":true,"alphaMode":"$alpha","extensions":{"KHR_materials_unlit":{}}}],
             "accessors":[{"bufferView":0,"componentType":5126,"count":$count,"type":"VEC3",
             "min":${vector(art.minPoint)},"max":${vector(art.maxPoint)}},
             {"bufferView":0,"byteOffset":12,"componentType":5121,"count":$count,"normalized":true,"type":"VEC4"}],
             "bufferViews":[{"buffer":0,"byteLength":$length,"byteStride":16,"target":34962}],
             "buffers":[{"byteLength":$length}]}
        """.trimIndent().toByteArray()
        val pad = (4-json.size%4)%4
        le(0x46546c67); le(2); le(28+json.size+pad+length)
        le(json.size+pad); le(0x4e4f534a)
        out.write(json)
        repeat(pad) { out.write(32) }
        le(length); le(0x004e4942)
        for (i in 0 until count) {
            for (j in 0..2) le(art.coords[i*3+j].toRawBits())
            val c = art.rgba[i/3]
            out.write(c ushr 16); out.write(c ushr 8); out.write(c); out.write(c ushr 24)
        }
        out.flush()
    }
}

/** Chooses a readable viewpoint even when the art lies flat on a side wall or floor. */
internal class ExhibitProjection(art: Exhibit) {
    val x = FloatArray(art.size*3)
    val y = FloatArray(art.size*3)
    val backToFront = LongArray(art.size)
    val width: Float
    val height: Float
    val centerX: Float
    val centerY: Float

    init {
        val eye = art.viewingAxis
        val right = Vec3f.UP.cross(eye).normalized()
        val up = eye.cross(right).normalized()
        val p = art.coords
        var l = Float.MAX_VALUE
        var r = -l
        var top = r
        var bottom = l
        var depth = 0f
        for (v in x.indices) {
            val a = p[v*3]-art.center.x
            val b = p[v*3+1]-art.center.y
            val c = p[v*3+2]-art.center.z
            x[v] = a*right.x+b*right.y+c*right.z
            y[v] = a*up.x+b*up.y+c*up.z
            l = min(l,x[v]); r = max(r,x[v])
            top = max(top,y[v]); bottom = min(bottom,y[v])
            depth += a*eye.x+b*eye.y+c*eye.z
            if (v%3==2) {
                // A tilted board's large background triangles can have nearer centroids
                // than ink on the far edge. Give all faces of the sheet one sort key.
                // Ties use the existing index, so paper precedes the strokes on it.
                val sheet = art.sheetCenters?.get(v/3)
                val sortDepth = if (sheet == null) depth else 3f * (
                    (sheet.x - art.center.x) * eye.x + (sheet.y - art.center.y) * eye.y +
                        (sheet.z - art.center.z) * eye.z)
                val bits = sortDepth.toRawBits()
                val ordered = bits xor ((bits shr 31) and Int.MAX_VALUE)
                backToFront[v/3] = (ordered.toLong() shl 32) or (v/3).toLong()
                depth = 0f
            }
        }
        backToFront.sort()
        centerX = (l+r)*.5f
        centerY = (top+bottom)*.5f
        width = max(.001f,r-l)
        height = max(.001f,top-bottom)
    }
}

internal class RoomSource(val key: String, val chunks: Map<String,SpatialMeshChunkData>,
                          private val addresses: ScanAddresses = ScanAddresses.EMPTY) {
    fun matches(snap: PaintSnapshot) = resolve(snap) != null

    /** Resolve the entire coat before allowing a load. A failed guess must not clear the canvas. */
    fun resolve(snap: PaintSnapshot, allowLegacy: Boolean = false): PaintSnapshot? {
        if (key.isBlank() || (snap.roomKey != key && !(allowLegacy && snap.roomKey.isEmpty()))) return null
        if (snap.chunks.isEmpty()) return snap
        val seen = HashSet<String>()
        val resolved = snap.chunks.map { saved ->
            val id = if (saved.chunkId in chunks) saved.chunkId
                else if (snap.roomKey == key) addresses.live(saved.chunkId) ?: return null
                else return null
            val data = chunks[id] ?: return null
            if (!seen.add(id) || saved.vertices.any { !data.canRestore(it.vertexIndex) }) return null
            if (saved.chunkId == id) saved else saved.copy(chunkId = id)
        }
        return snap.copy(chunks = resolved)
    }
}
