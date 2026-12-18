package com.blankcanvas.spatial.core.mesh

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.pico.spatial.core.ecs.resource.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Authored face groups use the same eight geometry streams as a scanned room.
 * The pigment/white pair, undo history and raycasts retain the original indices. */
internal object AtelierMapping {
    private val wood = SurfaceZone.WOOD_HARD
    private val cloth = SurfaceZone.SOFT_FABRIC
    private val stone = SurfaceZone.FLOOR
    private val limewash = SurfaceZone.WALL
    private val porcelain = SurfaceZone.ACCENT_CERAMIC_METAL
    private val plain = SurfaceZone.FLAT_ROOF_TOP

    fun partition(data: SpatialMeshChunkData, tags: ByteArray, counts: IntArray) {
        val material = AtelierTiles.coverage(data.id, data.vertexCount)
        val indices = data.indices
        counts.fill(0)
        for (i in tags.indices) {
            val a = material[indices[3*i]]
            val z = if (a >= 0 && material[indices[3*i+1]] == a && material[indices[3*i+2]] == a) {
                a.toInt()
            } else when (val original = tags[i].toInt()) {
                SurfaceZone.CEILING.ordinal, SurfaceZone.FOLIAGE.ordinal -> original
                else -> plain.ordinal
            }
            tags[i] = z.toByte()
            counts[z] += 3
        }
    }

    fun file(zone: SurfaceZone): String? = when(zone) {
        wood -> "oak"
        cloth -> "linen"
        stone -> "lime"
        limewash -> "plaster"
        porcelain -> "glaze"
        else -> null
    }
}

/** Small tile textures, uploaded once on demand. A missing tile leaves that
 * group on its original baked colours. No new draw calls or per-frame work. */
internal class AtelierMaterials {
    private class Tile(val texture: TextureResource, val material: UnlitMaterial)
    private val tiles = HashMap<SurfaceZone, Tile>()
    val size get() = tiles.size
    fun get(zone: SurfaceZone): UnlitMaterial? = tiles[zone]?.material

    fun each(action: (UnlitMaterial) -> Unit) {
        tiles.values.forEach { action(it.material) }
    }

    suspend fun prepare(assets: AssetManager, setup: (UnlitMaterial) -> Unit) {
        for (zone in SurfaceZone.entries) {
            val tag = AtelierMapping.file(zone) ?: continue
            if (zone in tiles) continue
            var bmp: Bitmap? = null
            var tex: TextureResource? = null
            var mat: UnlitMaterial? = null
            try {
                withContext(Dispatchers.IO) {
                    bmp = assets.open("atelier/materials/$tag.png").use { BitmapFactory.decodeStream(it) }
                }
                val uploaded = StudioTexture.create(checkNotNull(bmp), "atelier_$tag", mipmap=true)
                tex = uploaded
                val sampler = MaterialTextureSampler().apply {
                    sWrapMode = SamplerWrapMode.REPEAT
                    tWrapMode = SamplerWrapMode.REPEAT
                }
                val pigment = UnlitMaterial.create(BlendingMode.OPAQUE)
                mat = pigment
                pigment.setPolygonFillMode(PolygonFillMode.FILL)
                pigment.setCullingMode(MaterialCullingMode.NONE)
                pigment.setApplyToneMapping(false)
                pigment.setBaseColorTextureParameter(MaterialTextureParameter(uploaded,sampler,0))
                setup(pigment)
                pigment.toGlobal()
                tiles[zone] = Tile(uploaded, pigment)
                tex = null
                mat = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("StudioTexture","Atelier material unavailable: $tag",e)
            } finally {
                bmp?.recycle()
                mat?.let { runCatching { it.close() } }
                tex?.let { runCatching { it.close() } }
            }
            delay(12L)
        }
    }
    fun destroy() {
        tiles.values.forEach {
            runCatching { it.material.close() }
            runCatching { it.texture.close() }
        }
        tiles.clear()
    }
}
