package com.blankcanvas.spatial.core.mesh

import com.blankcanvas.spatial.core.paint.PaintableChunk
import kotlin.math.abs
import kotlin.math.roundToInt

/** Immutable geometry prepared with the scan chunk. No PICO resource calls on the worker. */
internal class RoomZone(val vertices: IntArray, val indices: IntArray, val geometry: FloatArray, val white: ByteArray?) {
    companion object {
        const val STRIDE = 10 // XYZ, normal, repeating UV and architectural UV in metres.
    }
}

internal object RoomPartition {
    /** A panel can have a bevel and a shallow return along each edge. Only a narrow strip
     * touching the perimeter is eligible, never arbitrary furniture inside the wall bounds. */
    private class Panel(val side:Boolean,val plane:Float) {
        var u0=Float.MAX_VALUE
        var u1=-Float.MAX_VALUE
        var v0=Float.MAX_VALUE
        var v1=-Float.MAX_VALUE
        fun include(p:FloatArray,k:Int) {
            val u=p[k+if(side) 2 else 0]
            val v=p[k+1]
            u0=minOf(u0,u); u1=maxOf(u1,u); v0=minOf(v0,v); v1=maxOf(v1,v)
        }
        fun border(p:FloatArray,k:Int):Boolean {
            if(abs(p[k+if(side) 0 else 2]-plane)>.052f) return false
            val u=p[k+if(side) 2 else 0]
            val v=p[k+1]
            val rim=minOf(minOf(u-u0,u1-u),minOf(v-v0,v1-v))
            return rim in -.022f.. .026f
        }
    }
    fun prepare(c: PaintableChunk): Array<RoomZone?> {
        val regions = arrayOfNulls<RoomZone>(SurfaceZone.entries.size)
        if (c.triangleCount == 0) return regions
        val tags = ByteArray(c.triangleCount) { -1 }
        val counts = IntArray(regions.size)
        val idx = c.data.indices
        val charts = c.regions.source.panelAxis
        val artwork = if (charts.any { it.toInt()!=0 }) ByteArray(c.vertexCount) else null
        val pos = c.data.positions
        val profiles = RoomObjectProfile.collect(c)
        val unresolved = if (profiles == null) null else BooleanArray(c.triangleCount)
        val chunkAvgTriArea = c.totalArea / c.triangleCount.coerceAtLeast(1)
        val chunkSpanY = (c.boundsMax.y - c.boundsMin.y).coerceAtLeast(0f)
        val chunkSpanXZ = maxOf(c.boundsMax.x - c.boundsMin.x, c.boundsMax.z - c.boundsMin.z).coerceAtLeast(0f)
        // A framed panel can arrive as many little triangles tagged as generic décor.
        // Group upright, coplanar faces on this worker. Pots and lamp shades keep their glaze.
        val flatArea = HashMap<Long, Float>()
        var facets: LongArray? = null
        // For a uniform floor, ceiling, textile or a strictly upright wall there is no
        // per-face material decision. Mixed or sloping walls still need overhead tests.
        val fixed = when (c.regions.source.types.singleOrNull()) {
            SemanticCategory.WALL -> if (c.boundsMax.x == c.boundsMin.x || c.boundsMax.z == c.boundsMin.z)
                SurfaceZone.WALL else null
            SemanticCategory.CEILING -> SurfaceZone.CEILING
            SemanticCategory.FLOOR, SemanticCategory.STAIRWAY -> SurfaceZone.FLOOR
            SemanticCategory.CURTAIN, SemanticCategory.SOFA, SemanticCategory.BED -> SurfaceZone.SOFT_FABRIC
            else -> null
        }
        if (fixed != null) {
            tags.fill(fixed.ordinal.toByte())
            counts[fixed.ordinal] = tags.size * 3
        }
        var t = if (fixed == null) 0 else idx.size
        while (t + 2 < idx.size) {
            val v0 = idx[t]
            val v1 = idx[t + 1]
            val v2 = idx[t + 2]
            if (v0 in 0 until c.vertexCount && v1 in 0 until c.vertexCount && v2 in 0 until c.vertexCount) {
                val p0 = v0 * 3
                val p1 = v1 * 3
                val p2 = v2 * 3
                val ax = pos[p0]; val ay = pos[p0 + 1]; val az = pos[p0 + 2]
                val ux = pos[p1] - ax; val uy = pos[p1 + 1] - ay; val uz = pos[p1 + 2] - az
                val vx = pos[p2] - ax; val vy = pos[p2 + 1] - ay; val vz = pos[p2 + 2] - az
                val cx = uy * vz - uz * vy
                val cy = uz * vx - ux * vz
                val cz = ux * vy - uy * vx
                val crossLen = kotlin.math.sqrt(cx * cx + cy * cy + cz * cz)
                val triArea = 0.5f * crossLen
                val faceNy = if (crossLen > 1e-6f) cy / crossLen else 0f
                val centerY = (ay + pos[p1 + 1] + pos[p2 + 1]) / 3f

                val cat = c.faceCategory(t / 3)
                if (profiles != null && cat == SemanticCategory.OTHER) {
                    profiles[v0]?.face(triArea, faceNy, centerY)
                    unresolved!![t / 3] = true
                }
                if (artwork!=null && cat==SemanticCategory.WALL_ART) {
                    val axis=charts[c.regions.faces[t/3]]
                    artwork[v0]=axis; artwork[v1]=axis; artwork[v2]=axis
                }
                val detail = c.regions.detail(t/3)
                val zone = if (detail==PartHint.LEAVES) SurfaceZone.FOLIAGE else ProceduralStyleTextures.classifyTriangleZone(
                    category = cat,
                    triArea = triArea,
                    faceNy = faceNy,
                    centerY = centerY,
                    chunkAvgTriArea = chunkAvgTriArea,
                    chunkSpanY = chunkSpanY,
                    chunkSpanXZ = chunkSpanXZ,
                )
                // The runtime can label a framed picture as LAMP. Collect candidate planes
                // before reassignment and let the final material determine eligibility.
                if ((cat == SemanticCategory.LAMP || cat == SemanticCategory.OTHER) &&
                    detail != PartHint.FACADE && centerY in .85f..2.95f &&
                    abs(faceNy) < .04f && crossLen > .00001f) {
                    val sign = if ((if (abs(cx) > abs(cz)) cx else cz) < 0f) -1f else 1f
                    val nx = cx * sign / crossLen
                    val nz = cz * sign / crossLen
                    val depth = ((nx * ax + nz * az) * 50f).roundToInt()
                    val key = (((nx * 48f).roundToInt() + 50L) shl 40) or
                        (((nz * 48f).roundToInt() + 50L) shl 32) or (depth.toLong() and 0xffffffffL)
                    if (facets == null) facets = LongArray(tags.size)
                    facets[t / 3] = key
                    flatArea[key] = (flatArea[key] ?: 0f) + triArea
                }
                tags[t / 3] = zone.ordinal.toByte()
                counts[zone.ordinal] += 3
            }
            t += 3
        }
        if (profiles != null && unresolved != null) {
            RoomObjectProfile.resolve(profiles)
            for (i in tags.indices) {
                if (!unresolved[i]) continue
                val old = tags[i].toInt()
                if (old == SurfaceZone.CEILING.ordinal) continue
                val a = idx[3*i]; val b = idx[3*i+1]; val v = idx[3*i+2]
                val y = (pos[a*3+1] + pos[b*3+1] + pos[v*3+1])/3f
                val n = c.data.normals
                val ny = (n[a*3+1] + n[b*3+1] + n[v*3+1])/3f
                val next = if (c.regions.detail(i)==PartHint.VESSEL) SurfaceZone.ACCENT_CERAMIC_METAL.ordinal
                    else profiles[a]?.material(y,ny)?.ordinal ?: continue
                if (old != next) {
                    tags[i] = next.toByte()
                    counts[old] -= 3
                    counts[next] += 3
                }
            }
        }
        var panelUv:ByteArray?=null
        facets?.let { planes ->
            val accent = SurfaceZone.ACCENT_CERAMIC_METAL.ordinal
            val mural = SurfaceZone.WALL.ordinal
            val panels=HashMap<Long,Panel>()
            fun promote(i:Int) {
                tags[i] = mural.toByte()
                counts[accent] -= 3
                counts[mural] += 3
            }
            for (i in planes.indices) {
                val key=planes[i]
                if (tags[i].toInt()!=accent || key==0L || (flatArea[key] ?: 0f)<.06f) continue
                promote(i)
                // For nearly axis-aligned panels keep the UV axis fixed even on a 90° edge.
                val nx=(key ushr 40).toInt()-50
                val nz=((key ushr 32).toInt() and 255)-50
                if (minOf(abs(nx),abs(nz))>2) continue
                val side=abs(nx)>abs(nz)
                val panel=panels.getOrPut(key) { Panel(side,pos[3*idx[3*i]+if(side) 0 else 2]) }
                for(k in 0..2) panel.include(pos,3*idx[3*i+k])
            }
            if(panels.isNotEmpty()) {
                val lookup=ByteArray(c.vertexCount)
                panelUv=lookup
                val bounds=panels.values.filter { it.u1-it.u0>=.29f && it.v1-it.v0>=.16f }.take(16)
                for(i in planes.indices) {
                    val a=idx[3*i]; val b=idx[3*i+1]; val d=idx[3*i+2]
                    val panel=when(tags[i].toInt()) {
                        mural -> panels[planes[i]]
                        accent -> bounds.firstOrNull { it.border(pos,3*a) && it.border(pos,3*b) && it.border(pos,3*d) }
                        else -> null
                    } ?: continue
                    if(tags[i].toInt()==accent) promote(i)
                    val code:Byte=if(panel.side) 2 else 1
                    lookup[a]=code; lookup[b]=code; lookup[d]=code
                }
            }
        }
        // Keep authored bindings out of scanned and imported rooms.
        if (c.data.atelier != null) AtelierMapping.partition(c.data, tags, counts)
        val verticalGrain = c.data.atelier != null && (c.id == "atelier_easel" || c.id == "atelier_door")
        // A vertex can occur in several zones. Reuse the remap table for each non-empty zone.
        val remap = IntArray(c.vertexCount)
        for (zone in SurfaceZone.entries) {
            val z = zone.ordinal
            if (counts[z] == 0) continue
            remap.fill(-1)
            val indices = IntArray(counts[z])
            val refs = IntArray(minOf(counts[z], c.vertexCount))
            var used = 0
            var out = 0
            for (triangle in tags.indices) {
                if (tags[triangle].toInt() != z) continue
                for (k in 0..2) {
                    val v = idx[triangle * 3 + k]
                    if (remap[v] < 0) {
                        refs[used] = v
                        remap[v] = used++
                    }
                    indices[out++] = remap[v]
                }
            }
            val geometry = FloatArray(used * RoomZone.STRIDE)
            val normals = c.data.normals
            for (i in 0 until used) {
                val p = refs[i] * 3
                val dest = i * RoomZone.STRIDE
                val horizontal = abs(normals[p+1]) > .65f
                val side = !horizontal && abs(normals[p]) > abs(normals[p+2])
                pos.copyInto(geometry, dest, p, p+3)
                normals.copyInto(geometry, dest+3, p, p+3)
                val x = if (side) pos[p+2] else pos[p]
                val y = if (horizontal) pos[p+2] else -pos[p+1]
                // A fixed projection on curved textiles and pottery avoids interpolating between
                // unrelated UV axes at a cushion edge or across the belly of a vase.
                if (verticalGrain && zone == SurfaceZone.WOOD_HARD && !horizontal) {
                    geometry[dest+6] = y * zone.uvScale
                    geometry[dest+7] = x * zone.uvScale
                } else if (zone == SurfaceZone.SOFT_FABRIC || zone == SurfaceZone.ACCENT_CERAMIC_METAL) {
                    geometry[dest+6] = (pos[p] + .37f*pos[p+2]) * zone.uvScale
                    geometry[dest+7] = (pos[p+1] + if (zone == SurfaceZone.SOFT_FABRIC) .78f*pos[p+2] else 0f) * zone.uvScale
                } else {
                    geometry[dest+6] = x * zone.uvScale
                    geometry[dest+7] = y * zone.uvScale
                }
                // Use world space across scan chunks. A wall panel covers 7.2 x 3.6 m.
                // Roof and floor charts are square and centred on the tracking origin.
                if (zone == SurfaceZone.WALL) {
                    val axis=artwork?.get(refs[i])?.toInt() ?: 0
                    val projected=when(if (axis!=0) axis else panelUv?.get(refs[i])?.toInt()) {
                        1 -> pos[p]
                        2 -> pos[p+2]
                        else -> x
                    }
                    geometry[dest+8] = .5f + projected / 7.2f
                    // TextureResource.create(Bitmap) maps V=0 to the bottom of the bitmap.
                    geometry[dest+9] = pos[p+1] / 3.6f
                } else if (zone == SurfaceZone.ACCENT_CERAMIC_METAL) {
                    // One atlas column per connected vessel. Keep the band away from the
                    // neighbouring glaze even with bilinear sampling on a curved silhouette.
                    val obj = profiles?.get(refs[i])
                    geometry[dest+8] = obj?.glazeU(pos[p],pos[p+2]) ?: .125f
                    geometry[dest+9] = obj?.glazeV(pos[p+1]) ?: geometry[dest+7]
                } else {
                    geometry[dest+8] = .5f + pos[p] / 10f
                    geometry[dest+9] = .5f - pos[p+2] / 10f
                }
            }
            // Cache the initial locked white shading before the scan reveal modifies the chunk.
            val white = if (c.pristine && c.scanRevealProgress == 1f) {
                val bytes = java.nio.ByteBuffer.allocate(used * 4)
                for (i in 0 until used) c.writeSingleVertexColor(refs[i], bytes)
                bytes.array()
            } else null
            regions[z] = RoomZone(refs.copyOf(used), indices, geometry, white)
        }
        return regions
    }
}
