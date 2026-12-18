package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.Vec3f
import kotlin.math.*

/** Coarse, temporary no-build regions only. No identity, skeleton, image,
 * person mesh or position is persisted or added to the paint engine. */
internal class TransientExclusion {
    private val regions=ArrayList<Box>()
    var reliable=true
        private set
    val count get()=regions.size

    internal data class Box(val low:Vec3f,val high:Vec3f) {
        fun contains(p:Vec3f)=p.x in low.x..high.x && p.y in low.y..high.y && p.z in low.z..high.z
    }

    class Bounds {
        private var lo=Vec3f(Float.MAX_VALUE,Float.MAX_VALUE,Float.MAX_VALUE)
        private var hi=Vec3f(-Float.MAX_VALUE,-Float.MAX_VALUE,-Float.MAX_VALUE)
        fun include(x:Float,y:Float,z:Float) {
            lo=Vec3f(min(lo.x,x),min(lo.y,y),min(lo.z,z))
            hi=Vec3f(max(hi.x,x),max(hi.y,y),max(hi.z,z))
        }
        fun box():Box? {
            if (!lo.lengthSquared().isFinite() || !hi.lengthSquared().isFinite() ||
                (hi-lo).lengthSquared()>36f) return null
            fun lower(v:Float)=floor((v-.18f)*4f)*.25f
            fun upper(v:Float)=ceil((v+.18f)*4f)*.25f
            return Box(Vec3f(lower(lo.x),lower(lo.y),lower(lo.z)),Vec3f(upper(hi.x),upper(hi.y),upper(hi.z)))
        }
    }

    fun add(box:Box?) {
        if(box==null) { reliable=false;return }
        if(regions.any { it.contains(box.low) && it.contains(box.high) }) return
        regions.removeAll { box.contains(it.low) && box.contains(it.high) }
        if(regions.size>=96) { reliable=false;return }
        regions.add(box)
    }

    fun contains(p:Vec3f)=!reliable || regions.any { it.contains(p) }
    fun copy()=TransientExclusion().also { it.regions.addAll(regions);it.reliable=reliable }
}
