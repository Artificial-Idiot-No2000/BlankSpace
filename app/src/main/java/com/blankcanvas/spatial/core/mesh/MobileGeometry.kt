package com.blankcanvas.spatial.core.mesh

import kotlin.math.*
import com.blankcanvas.spatial.core.paint.MeshRaycastHit

/** A ceiling mount in tracking space. Local X runs along the room, local Z faces the viewer. */
internal data class MobileMount(
    val center: Vec3f, val right: Vec3f, val view: Vec3f, val scale: Float, val cable: Float,
) {
    fun world(p: Vec3f) = center + (right*p.x + Vec3f.UP*p.y + view*p.z)*scale

    companion object {
        /** Four rim probes must hit the same support height; a shelf edge or gap is not a table. */
        fun locateStand(eye: Vec3f, forward: Vec3f, ray: (Vec3f, Vec3f, Float) -> MeshRaycastHit?): MobileMount? {
            val flat=Vec3f(forward.x,0f,forward.z)
            if (flat.lengthSquared()<.001f) return null
            val f=flat.normalized()
            val right=f.cross(Vec3f.UP)
            var floor: MobileMount?=null
            val down=Vec3f.UP * -1f
            for (side in floatArrayOf(-.52f,.55f,-.77f,.81f,-.36f,.37f))
                for (depth in floatArrayOf(1.45f,1.78f,1.12f,2.1f,.93f)) {
                    val start=eye+(f+right*side)*depth
                    val support=ray(start,down,2.35f) ?: continue
                    val ground=support.semanticCategory==SemanticCategory.FLOOR
                    if (ground && (floor!=null || depth < 1.42f)) continue
                    if (!ground && support.semanticCategory!=SemanticCategory.TABLE &&
                        support.semanticCategory!=SemanticCategory.CABINET) continue
                    if (abs(support.normal.y)<.94f || support.distance < .32f) continue
                    val scale=if (ground) 1.20f else min(.85f,depth*.53f)
                    val gaze=(eye-start).normalized()
                    val tangent=Vec3f.UP.cross(gaze)
                    val base=support.position
                    val rim=.302f*scale
                    val stable=listOf(tangent,gaze,tangent * -1f,gaze * -1f).all {
                        val hit=ray(base+it*rim+Vec3f.UP*.53f*scale,down,.56f*scale)
                        hit!=null && abs(hit.normal.y)>.93f && abs(hit.position.y-base.y)<.019f
                    }
                    if (!stable) continue
                    val v=base+Vec3f.UP*(.21f*scale)-eye
                    if (ray(eye,v.normalized(),sqrt(v.lengthSquared())-.025f)!=null) continue
                    val m=MobileMount(base+Vec3f.UP*.004f,tangent,gaze,scale,0f)
                    if (ground) floor=m else return m
                }
            return floor
        }

        /** Try both sides, prefer an actual ceiling and never place a fixture in front of a near surface. */
        fun locate(eye: Vec3f, forward: Vec3f, ray: (Vec3f, Vec3f, Float) -> Float?): MobileMount? {
            val dir = Vec3f(forward.x,0f,forward.z)
            if (dir.lengthSquared() < .01f) return null
            val f = dir.normalized()
            val right = f.cross(Vec3f.UP)
            // Search from the viewing position. A shelf can hide a deep mount, and a scanned
            // ceiling often has holes at exactly one candidate. Try the nearer bays too.
            for (side in floatArrayOf(.46f,-.46f,.61f,-.61f,.32f,-.32f)) {
                val d = f + right*side
                for (depth in floatArrayOf(1.82f,1.43f,1.19f,1.04f)) {
                    val base = eye + d*depth
                    val headroom = ray(base,Vec3f.UP,4.5f) ?: continue
                    if (!headroom.isFinite() || headroom < .405f) continue
                    val size = minOf(depth*.51f, (headroom-depth*.19f)/.44f)
                    if (size < .32f) continue
                    val rise = minOf(depth*.35f,headroom-.44f*size)
                    val center = base + Vec3f.UP*rise
                    val axis = (eye - base).normalized()
                    val tangent = Vec3f.UP.cross(axis)
                    val mount = MobileMount(center,tangent,axis,size,(headroom-rise)/size)
                    val blocked = listOf(Vec3f.ZERO, Vec3f(.34f,0f,0f), Vec3f(-.34f,0f,0f),
                        Vec3f(0f,-.32f,0f), Vec3f(0f,.32f,0f)).any { tip ->
                        val vector = mount.world(tip) - eye
                        ray(eye,vector.normalized(),sqrt(vector.lengthSquared())+.12f*size) != null
                    }
                    if (!blocked) return mount
                }
            }
            return null
        }
    }
}

/** The entire mobile is one opaque mesh. Baked colour ramps allow rigid motion without re-uploading vertices. */
internal class MobileGeometry private constructor(val mount: MobileMount, private val light: Boolean) {
    private val x = Vec3f(1f,0f,0f)
    private val y = Vec3f.UP
    private val z = Vec3f(0f,0f,1f)
    private val origin = Vec3f.ZERO
    private val brass = 0xf5c37e
    private val bronze = 0x9e5634
    private val dusk = 0x303044
    private val gold = 0xffe2a2
    private val tau = 2f*PI.toFloat()
    private val sun = Vec3f(-.45f,.71f,.54f).normalized()
    private val shine = (sun + z).normalized()
    private var coords = FloatArray(4096 * 9)
    private var tints = ByteArray(4096 * 12)
    private var count = 0

    internal class Buffers(val positions: FloatArray, val colors: ByteArray) {
        val triangles get() = positions.size / 9
        val upload = RoomMeshData.solid(positions, colors)
    }

    private fun vertex(p: Vec3f, color: Int, light: Float) {
        val q = mount.world(p)
        coords[count*3] = q.x
        coords[count*3+1] = q.y
        coords[count*3+2] = q.z
        for (i in 0..2) {
            val value = (color shr (16-i*8)) and 255
            tints[4*count+i] = (light*value + maxOf(0f,light-1f)*90f).toInt().coerceIn(0,255).toByte()
        }
        tints[4*count+3] = -1
        count++
    }

    private fun facet(a: Vec3f,b: Vec3f,c: Vec3f, color: Int, glow: Boolean = false) {
        val cross = (b-a).cross(c-a)
        if (cross.lengthSquared() < 1e-17f) return
        if (count*3+9 > coords.size) {
            coords = coords.copyOf(coords.size*2)
            tints = tints.copyOf(tints.size*2)
        }
        val n = cross.normalized()
        val normal = if (n.z < 0f) n * -1f else n
        val spec = max(0f,normal.dot(shine))
        val curved = if (glow) .91f + normal.z*.18f
            else .55f + .48f * max(0f,normal.dot(sun)) + .29f * spec.pow(12)
        vertex(a,color,curved); vertex(b,color,curved); vertex(c,color,curved)
    }

    private fun quad(a: Vec3f,b: Vec3f,c: Vec3f,d: Vec3f,color: Int, glow: Boolean = false) {
        facet(a,b,c,color,glow)
        facet(a,c,d,color,glow)
    }

    private fun rod(a: Vec3f,b: Vec3f,r: Float,tint: Int,sides: Int = 6) {
        val steps = if (light) min(sides,5) else sides
        val axis = (b-a).normalized()
        val u = axis.cross(if(abs(axis.y) < .86f) y else z).normalized()
        val v = axis.cross(u)
        var prev = u*r
        for (j in 1..steps) {
            val angle = tau*j/steps
            val next = (u*cos(angle)+v*sin(angle))*r
            quad(a+prev,b+prev,b+next,a+next,tint)
            prev = next
        }
    }

    /** Round section hoop with an arbitrary orientation and a continuous rim. */
    private fun hoop(c: Vec3f,u: Vec3f,v: Vec3f,r: Float,width: Float,tint: Int,n: Int = 44) {
        val steps = if (light) min(n,20) else n
        val w = u.cross(v).normalized()
        val sides = if (steps <= 20) 4 else 6
        fun section(i: Int): Array<Vec3f> {
            val a = tau*i/steps
            val radial = u*cos(a)+v*sin(a)
            return Array(sides) { j ->
                val t = tau*j/sides
                c + radial*(r+width*cos(t)) + w*(width*sin(t))
            }
        }
        var prev = section(0)
        for(i in 1..steps) {
            val next = section(i)
            for(k in prev.indices) {
                val j = (k+1)%sides
                quad(prev[k],prev[j],next[j],next[k],tint)
            }
            prev = next
        }
    }

    private fun globe(c: Vec3f,r: Float,tint: Int,stretch: Vec3f = Vec3f(1f,1f,1f),
                      n: Int = 12, glow: Boolean = false) {
        val steps = if (light) min(n,10) else n
        val bands = steps/2
        fun ring(i: Int): Array<Vec3f> {
            val t = PI.toFloat()*(i.toFloat()/bands-.5f)
            return Array(steps) { j ->
                val a = tau*j/steps
                c + Vec3f(cos(t)*cos(a)*stretch.x,sin(t)*stretch.y,cos(t)*sin(a)*stretch.z)*r
            }
        }
        var prev = ring(0)
        for(i in 1..bands) {
            val next = ring(i)
            for(k in 0 until steps) {
                val j = (k+1)%steps
                quad(prev[k],next[k],next[j],prev[j],tint,glow)
            }
            prev = next
        }
    }

    private fun cable(at: Vec3f, to: Vec3f) {
        rod(at,to,.0026f,brass)
        globe(to,.009f,gold,n=8)
    }

    private fun hang() {
        val top = y * mount.cable
        rod(top,top-y*.017f,.039f,bronze,14)
        rod(top-y*.017f,top-y*.025f,.024f,brass,12)
        cable(top,y*.34f)
        hoop(y*.32f,x,y,.022f,.004f,brass,16)
    }

    /** Pear-wood hull, curved cloth panels, rigging, pennant and brass portholes. */
    private fun schooner() {
        hoop(origin,x,y,.297f,.007f,brass)
        val bow = Vec3f(.246f,-.074f,0f)
        val stern = Vec3f(-.216f,-.098f,0f)
        cable(Vec3f(-.21f,.21f,0f),stern)
        cable(Vec3f(.246f,.165f,0f),bow)
        fun rib(t: Float, s: Float): Array<Vec3f> {
            val side = sin(t*PI.toFloat()).coerceAtLeast(0f)
            val p = stern + (bow-stern)*t - y*(.014f*side)
            return arrayOf(p+z*(.067f*s*side),p+z*(.068f*s*side)-y*(.014f*side),
                p+z*(.047f*s*side)-y*(.071f*side),p-y*(.108f*side))
        }
        for (s in listOf(-1f,1f)) {
            var prev = rib(0f,s)
            for (i in 1..18) {
                val next = rib(i/18f,s)
                for (k in 0..2) {
                    quad(prev[k],prev[k+1],next[k+1],next[k],intArrayOf(brass,0x155177,0xb74c38)[k])
                }
                quad(prev[0],next[0],next[0].copy(z=0f),prev[0].copy(z=0f),0xc58a50)
                prev = next
            }
            for (i in 0..4) {
                val t = .27f+i*.11f
                val p = rib(t,s)[1] + Vec3f(0f,-.017f,.002f*s)
                globe(p,.009f,0xffcc78,n=8,glow=true)
            }
        }
        val mast = Vec3f(-.034f,.221f,0f)
        rod(mast,mast-y*.334f,.006f,bronze)
        rod(mast,stern,.002f,gold)
        rod(mast,bow,.002f,gold)
        facet(mast,mast+Vec3f(-.103f,-.021f,.019f),mast-y*.047f,0xff5f37,true)
        // Sail camber and a narrow stitched edge, viewed from either side of the boat.
        fun sail(root: Vec3f,rise: Float,width: Float,s: Float) {
            fun panel(i: Int,j: Int): Vec3f {
                val u = i/9f
                val v = j/10f
                return root + Vec3f(width*u*(1f-v), rise*v + .014f*u*(1-v),
                    s * sin(u*PI.toFloat())*(1f-v)*.061f + .024f*sin(v*PI.toFloat()))
            }
            for (i in 0..8) for (j in 0..9) {
                val color = when {
                    j==1 || j==2 -> if (s > 0) 0xff7752 else 0x3cd6ca
                    i==8 -> 0xe1a264
                    else -> if (s>0) 0xfff6da else 0xc7f7f4
                }
                quad(panel(i,j),panel(i+1,j),panel(i+1,j+1),panel(i,j+1),color,true)
            }
        }
        sail(Vec3f(-.045f,-.073f,0f),.236f,-.158f,-1f)
        sail(Vec3f(-.022f,-.067f,0f),.265f,.219f,1f)
        for (i in -1..1) {
            val p = Vec3f(i*.105f,-sqrt(.297f*.297f-i*i*.105f*.105f),0f)
            val q = p-y*(if (i==0) .084f else .048f)
            cable(p,q)
            globe(q,.019f,if (i==0) 0xfa9166 else 0x48ded7,Vec3f(.80f,1.34f,.8f),10)
        }
    }

    private fun lantern(center: Vec3f,r: Float,paper: Int) {
        val tint = 0x6a3024
        val spokes=if (light) 12 else 20
        val rows=if (light) 8 else 12
        val band=if (light) 12 else 20
        fun point(i: Int, j: Int): Vec3f {
            val t = i.toFloat()/rows
            val a = tau*j/spokes
            val width = r*(.54f+.46f*sin(t*PI.toFloat()))
            return center + Vec3f(width*cos(a),r*(t-.5f)*2.48f,width*sin(a))
        }
        for (j in 0 until spokes) for (i in 0 until rows) {
            quad(point(i,j),point(i,j+1),point(i+1,j+1),point(i+1,j),
                when (i) { 0,rows-1 -> bronze; 1,rows-2 -> 0xfca144; else -> paper },true)
            if (j%4==0) rod(point(i,j),point(i+1,j),.00165f,tint,4)
        }
        for (i in 1 until rows/2) {
            val p = point(2*i,0)
            hoop(center.copy(y=p.y),x,z,p.x-center.x,.0018f,bronze,band)
        }
        for (s in listOf(1f,-1f)) {
            val p = center + y*(s*r*1.22f)
            rod(p,p+y*(.019f*s),.56f*r,tint,16)
            hoop(p,x,z,.56f*r,.003f,brass,band)
        }
        val bead = center-y*(1.24f*r+.045f)
        cable(center,bead)
        globe(bead,.012f,0x91d4ad,n=if(light) 6 else 10)
        for (i in -2..2) rod(bead,bead+Vec3f(.006f*i,-.058f,.004f*abs(i)),.0034f,0xc03523,4)
    }

    /** A bamboo rail held in two slings. Three ribbed paper lights hang at different heights. */
    private fun garden() {
        for (side in listOf(-1f,1f)) {
            val base = Vec3f(.225f*side,.166f,.01f*side)
            cable(y*.30f,base)
            for (j in 0..4) {
                val a = base + Vec3f(.022f*side*j,.009f*j,0f)
                val b = a + Vec3f(.121f*side, if (j%2==0) -.09f else .066f,.034f*j-.053f)
                val k = (a+b)*.5f + y*.024f
                val mid = k+z*.014f
                val leaf = if (j%2==0) 0x328576 else 0x96c775
                quad(a,k-y*.013f,b,mid,leaf)
                quad(a,mid,b,k+y*.013f,0x337360)
            }
        }
        rod(Vec3f(-.335f,.166f,-.013f),Vec3f(.335f,.166f,.013f),.014f,0x745734,10)
        for (i in -2..2) {
            val p = Vec3f(.145f*i,.166f,.0058f*i)
            hoop(p,y,z,.015f,.0035f,brass,12)
        }
        for (i in -1..1) {
            val r = if (i==0) .107f else .067f
            val p = Vec3f(i*.213f,when(i){-1 -> -.036f; 0 -> -.106f;else -> .008f},i*.013f)
            cable(Vec3f(p.x,.166f,0f),p+y*(r*1.22f+.018f))
            lantern(p,r,if (i==0) 0xff6327 else 0xffde83)
        }
    }

    private fun orrery() {
        hoop(origin,x,y,.296f,.0065f,brass,56)
        val u = Vec3f(.91f,.414f,0f).normalized()
        val v = Vec3f(-.414f,.91f,0f).normalized()
        hoop(origin,v,z,.259f,.0055f,0x7cd8df)
        hoop(origin,u,(v*.32f+z*.95f).normalized(),.326f,.005f,brass,60)
        hoop(origin,v,(u*.70f-z*.71f).normalized(),.202f,.003f,bronze)
        for (i in 0 until 36) {
            val a = i*tau/36
            val p = x*cos(a)+y*sin(a)
            rod(p*.295f,p*(if (i%3==0) .272f else .285f),.0025f,gold,4)
        }
        rod(v*-.29f,v*.29f,.004f,brass)
        globe(origin,.114f,0xffc14c,n=22,glow=true)
        for (j in 0..11) {
            val a = tau*j/12
            val p = x*cos(a)+y*sin(a)
            val t = x*(-sin(a))+y*cos(a)
            facet(p*.109f-t*.017f,p*.109f+t*.017f,p*(if (j%2==0) .156f else .136f),gold,true)
        }
        globe(u*.324f,.052f,0x4fcbd8,n=16)
        globe(u*-.325f,.032f,0xf68252,n=14)
        globe(v*.255f,.024f,0xe7ebff)
        val planet = v*-.206f
        globe(planet,.046f,0xa687f3,n=14)
        hoop(planet,x,(y*.27f+z).normalized(),.075f,.004f,0xffdfa4,28)
        cable(y*-.296f,y*-.362f)
        globe(y*-.375f,.023f,0x82e2ef,n=12,glow=true)
    }

    /** Thrown ceramics and glass by rotating a radius profile. A rolled lip catches the key light. */
    private fun vessel(o:Vec3f,profile:List<Pair<Float,Float>>,tints:IntArray,segments:Int=20) {
        val n=if(light) 12 else segments
        fun at(i:Int,j:Int):Vec3f {
            val (height,r)=profile[i]
            return o+y*height+(x*cos(tau*j/n)+z*sin(tau*j/n))*r
        }
        for(i in 1..profile.lastIndex) for(j in 0 until n) {
            val hue=if(j==n/5 && i<profile.lastIndex) 0xd8e4d4 else tints[(i-1)%tints.size]
            quad(at(i-1,j),at(i,j),at(i,j+1),at(i-1,j+1),hue)
        }
    }

    /** A spiralling chamber shell with fluted ribs. */
    private fun conch(o:Vec3f,sz:Float) {
        val n=if(light) 30 else 68
        val sides=if(light) 7 else 12
        fun p(i:Int,j:Int):Vec3f {
            val t=i.toFloat()/n
            val a=t*tau*2.5f
            val q=tau*j/sides
            val r=(.052f+.23f*t*t)*(1+.065f*cos(a*11))
            val radial=x*cos(a)+y*sin(a)
            return o+(radial*(.036f+.44f*t*t+r*cos(q))+z*(.18f*(1-t)+r*sin(q)))*sz
        }
        for(i in 0 until n) for(j in 0 until sides) {
            val tint=when { i==n-1 -> 0xfaf4d5; i%5==0 -> 0xd47f53; j%3==0 -> 0xf8bd92; else -> 0xffe4b9 }
            quad(p(i,j),p(i,j+1),p(i+1,j+1),p(i+1,j),tint)
        }
    }
    private fun tidepool() {
        val o=x*.11f
        vessel(o,listOf(0f to .067f,.013f to .081f,.195f to .077f,.22f to .043f,.23f to .029f,
            .287f to .029f,.29f to .036f,.305f to .035f,.305f to .025f,.291f to .022f),
            intArrayOf(0x194e61,0x2b8994,0x7bc8bf,0x287983,0x70bfbc,0x82dcca,0x4f9ea5,0xdff9d6,0x12363b))
        rod(o+y*.284f,o+y*.332f,.024f,0xad7047,12)
        hoop(o+y*.246f,x,z,.033f,.005f,brass,18)
        for(i in 0..3) hoop(o+y*(.06f+i*.026f),x,z,.078f,.002f,0xebc591,18)
        // Hanging tag, rolled letter and two shells rest at the base.
        cable(o+y*.242f,o+Vec3f(-.025f,.156f,.085f))
        val tag=o+Vec3f(-.025f,.151f,.086f)
        quad(tag-y*.03f,tag+x*.021f,tag+y*.03f,tag-x*.021f,0xea9659)
        conch(Vec3f(-.098f,.105f,.06f),.17f)
        val p=Vec3f(-.128f,.04f,-.062f)
        rod(p-x*.104f,p+x*.104f,.033f,0xefdcad,14)
        hoop(p,y,z,.035f,.004f,0xb83d39,18)
        for(side in listOf(-1f,1f)) {
            val s=x*(.205f*side)+y*.055f+z*.088f
            val colors=intArrayOf(0xdda16e,0xffcb99,0xf8d09e)
            for(i in 0..13) {
                fun rib(j:Int):Vec3f {
                    val a=(j-7)*.156f
                    return s+x*(.071f*sin(a))+y*(.063f*cos(a))+z*(.017f*sin(a*7))
                }
                facet(s-y*.032f,rib(i),rib(i+1),colors[i%3])
            }
        }
    }
    private fun sprig() {
        val pot=Vec3f(-.038f,0f,0f)
        vessel(pot,listOf(0f to .076f,.025f to .083f,.122f to .126f,.165f to .113f,.18f to .12f,.18f to .105f,.16f to .096f),
            intArrayOf(0x8d4837,0xd9754b,0xe09e69,0xf5c895,0xf4d5a0,0x693927))
        globe(pot+y*.166f,.105f,0x482c26,Vec3f(1f,.14f,1f),10)
        for(j in -1..1) {
            val root=pot+x*(j*.045f)+y*.157f
            val dir=(y+x*(.235f*j)+z*(.13f*(1-abs(j)))).normalized()
            val tip=root+dir*(if(j==0) .62f else .424f)
            rod(root,tip,.014f,0x619860,8)
            for(k in 1..4) {
                val q=root+(tip-root)*(k*.19f)
                rod(q,q+dir*.012f,.017f,0xa5ba64)
                val side=if((j+k)%2==0) 1f else -1f
                val branch=q+x*(.079f*side)+y*.082f+z*(j*.025f)
                rod(q,branch,.005f,0x69955b,4)
                for(s in -1..1) {
                    val start=q+(branch-q)*(.94f-.23f*abs(s))
                    val end=branch+x*(.105f*side)+y*(.104f*s-.032f)+z*(s*.066f)
                    val p=(start+end)*.5f+y*.039f
                    val vein=p+z*.009f
                    val leaf=if((j+k+s)%2==0) 0xaac873 else 0x469d75
                    quad(start,p+y*.016f,end,vein,leaf)
                    quad(start,vein,end,p-y*.016f,0x25745c)
                }
            }
        }
        val bell=pot+x*.184f+y*.205f
        rod(pot+x*.169f+y*.014f,bell,.008f,bronze)
        rod(bell,bell+x*.095f,.008f,brass)
        val center=bell+x*.07f-y*.056f
        globe(center,.05f,0xffbf64,Vec3f(1f,1.13f,1f),12,true)
        hoop(center-y*.04f,x,z,.039f,.004f,brass,18)
        rod(center-y*.05f,center-y*.131f,.002f,brass)
        globe(center-y*.117f,.011f,0xd15245,n=8)
    }

    private fun planetarium() {
        val c=y*.26f
        vessel(origin,listOf(0f to .145f,.025f to .145f,.032f to .116f,.06f to .1f,.068f to .02f),
            intArrayOf(0x6f4154,0xd99555,0x365676,0xeab56e))
        rod(y*.06f,c,.012f,brass)
        globe(c,.116f,0x6799ea,n=if(light) 10 else 20)
        val mid=(y*.38f+z).normalized()
        hoop(c,x,mid,.158f,.012f,0xd8a4ff,32)
        hoop(c,x,mid,.183f,.004f,0xffc889,32)
        val jewels=intArrayOf(0x89eedd,0xff9d63,0xe4b7ff,0xffd886)
        var last:Vec3f?=null
        for(i in 0..6) {
            val a=tau*(i/11f+.02f)
            val p=c+x*(.232f*cos(a))+y*(.208f*sin(a))+z*(.061f*sin(a*4))
            globe(p,if(i==2) .036f else .016f,jewels[i%4],n=10,glow=true)
            last?.let { rod(it,p,.0028f,0x91c2f3,4) }
            last=p
        }
    }

    private fun decor(style:WorldVisualStyle):Buffers? {
        // Faceted plinth with a dark contact ring and a thin brass edge.
        vessel(origin,listOf(.002f to .296f,.009f to .312f,.023f to .309f,.026f to .297f,.026f to 0f),
            intArrayOf(0x3f323d,0xa66548,0xeabc84,0x85543e),28)
        when(style) {
            WorldVisualStyle.TIDAL_BAY -> tidepool()
            WorldVisualStyle.MIST_BAMBOO -> sprig()
            WorldVisualStyle.STAR_ATLAS -> planetarium()
            else -> return null
        }
        return Buffers(coords.copyOf(count*3),tints.copyOf(count*4))
    }

    companion object {
        fun ornament(style:WorldVisualStyle, mount:MobileMount, light:Boolean=false):Buffers? =
            MobileGeometry(mount,light).decor(style)

        fun build(style: WorldVisualStyle, mount: MobileMount,light:Boolean=false): Buffers? = with(MobileGeometry(mount,light)) {
            hang()
            when (style) {
                WorldVisualStyle.TIDAL_BAY -> schooner()
                WorldVisualStyle.MIST_BAMBOO -> garden()
                WorldVisualStyle.STAR_ATLAS -> orrery()
                else -> return null
            }
            Buffers(coords.copyOf(count*3), tints.copyOf(count*4))
        }
    }
}
