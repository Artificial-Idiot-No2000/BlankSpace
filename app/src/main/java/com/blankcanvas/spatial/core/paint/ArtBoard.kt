package com.blankcanvas.spatial.core.paint

import com.blankcanvas.spatial.core.mesh.*
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.*

internal enum class Ground(val label:String) { PAPER("白纸"), GLASS("透明"), PHOTO("图片"), TINT("当前色") }

/** Normal points at the painter. width and aspect, not the raster size, govern the work's real size. */
internal data class ArtBoard(
    val id:Int, val center:Vec3f, val normal:Vec3f, val width:Float=.96f, val ratio:Float=1.5f,
    val roll:Float=0f, val ground:Ground=Ground.PAPER, val image:String="",val reference:Boolean=false, val tint:Int=-1, val pane:Boolean=false,
) {
    init {
        require(id in 1..3 && width in .16f..3.7f && ratio in .42f..2.41f && roll.isFinite())
        require(center.lengthSquared()<10_000f && normal.lengthSquared() in .998f..1.002f)
        require(image.isEmpty() || image.matches(Regex("[a-f0-9]{64}")))
        require(ground!=Ground.PHOTO || image.isNotEmpty())
    }
    val height get() = width/ratio
    private val flat=Vec3f.UP.cross(normal).let { if(it.lengthSquared()>1e-5f) it.normalized() else Vec3f(1f,0f,0f) }
    val right=flat*cos(roll)+normal.cross(flat)*sin(roll)
    val up=normal.cross(right).normalized()
    val frame get()=InkRegion(center,normal,right,up,width*.5f,height*.5f,.05f,board=id)
    fun point(x:Float,y:Float) = center+right*((x-.5f)*width)+up*((.5f-y)*height)
    fun u(p:Vec3f)=(p-center).dot(right)/width+.5f
    fun v(p:Vec3f)=.5f-(p-center).dot(up)/height
    fun contact(p:Vec3f):Contact? {
        val d=p-center
        if(abs(d.dot(right))>width*.5f+.0001f || abs(d.dot(up))>height*.5f+.0001f) return null
        return Contact(p-normal*d.dot(normal),normal,SemanticCategory.OTHER,"board_$id",board=id)
    }

    fun intersect(origin:Vec3f,direction:Vec3f,limit:Float):Contact? {
        val den=direction.dot(normal)
        if(den>=-.02f) return null
        val distance=(center-origin).dot(normal)/den
        return if(distance in .05f..limit) contact(origin+direction*distance) else null
    }

    /** Clip boundary triangles, including spray, discs and soft strokes. Never spill onto the room. */
    fun clip(mesh:InkMesh):InkMesh {
        val out=InkMesh()
        for(f in mesh.faces) {
            if(contact(f.a)!=null && contact(f.b)!=null && contact(f.c)!=null) { out.faces.add(f); continue }
            var polygon=listOf(f.a,f.b,f.c)
            for(k in 0..3) {
                if(polygon.size<3) break
                fun inside(p:Vec3f)=when(k) {0->u(p);1->1-u(p);2->v(p);else->1-v(p)}
                val clipped=ArrayList<Vec3f>()
                var a=polygon.last()
                var da=inside(a)
                for(b in polygon) {
                    val db=inside(b)
                    if((da<0)!=(db<0)) clipped.add(a+(b-a)*(da/(da-db)))
                    if(db>=0) clipped.add(b)
                    da=db; a=b
                }
                polygon=clipped
            }
            for(k in 2 until polygon.size) out.faces.add(Facet(polygon[0],polygon[k-1],polygon[k],f.color,f.style))
        }
        return out
    }

    fun placeLike(other:ArtBoard)=InkPlacement(frame,other.frame,other.width/width)

    companion object {
        fun face(id:Int,eye:Vec3f,forward:Vec3f,ratio:Float=1.5f,offset:Float=0f):ArtBoard {
            val n=Vec3f(-forward.x,-forward.y.coerceIn(-.35f,.35f),-forward.z).let {
                if(it.lengthSquared()<.01f) Vec3f(0f,0f,1f) else it.normalized()
            }
            val right=Vec3f.UP.cross(n).normalized()
            val pos=eye-n*1.13f+right*offset-Vec3f.UP*.06f
            return ArtBoard(id,pos,(eye-pos).normalized(),.98f*min(1f,ratio),ratio)
        }
        /** Keep a clear gap between neighbouring boards. All corners stay in front of the
         * observer and inside a 72 degree horizontal cone for the full range of aspect ratios. */
        fun lineup(boards:List<ArtBoard>,eye:Vec3f,forward:Vec3f):List<ArtBoard> {
            require(boards.size in 1..3)
            val flat=Vec3f(forward.x,0f,forward.z)
            val look=if(flat.lengthSquared()<.0001f) Vec3f(0f,0f,-1f) else flat.normalized()
            val cross=look.cross(Vec3f.UP)
            val spacing=when(boards.size) { 3->.545f;2->.79f;else->1.04f }
            return boards.mapIndexed { i,b ->
                val x=(i-(boards.size-1)*.5f)*spacing
                val center=eye+look*1.32f+cross*x-Vec3f.UP*.072f
                b.copy(center=center,normal=(eye-center).normalized(),width=(spacing-.072f)*min(1f,b.ratio),roll=0f)
            }
        }
        fun hit(boards:List<ArtBoard>,o:Vec3f,d:Vec3f,limit:Float):Contact? {
            var best:Contact?=null
            var distance=limit
            for(b in boards) {
                val candidate=b.intersect(o,d,distance) ?: continue
                best=candidate
                distance=(candidate.pos-o).length()
            }
            return best
        }
        fun encode(boards:List<ArtBoard>):String {
            if(boards.isEmpty()) return ""
            fun vec(p:Vec3f)=JSONArray().put(p.x.toDouble()).put(p.y.toDouble()).put(p.z.toDouble())
            val array=JSONArray()
            for(b in boards) array.put(JSONObject().put("i",b.id).put("c",vec(b.center)).put("n",vec(b.normal))
                .put("w",b.width.toDouble()).put("a",b.ratio.toDouble()).put("r",b.roll.toDouble())
                .put("g",b.ground.name).put("im",b.image).put("ref",b.reference).put("tint",b.tint).put("pane",b.pane))
            return array.toString()
        }
        fun decode(s:String):List<ArtBoard> {
            if(s.isEmpty()) return emptyList()
            require(s.length<=8192)
            fun vec(a:JSONArray)=Vec3f(a.getDouble(0).toFloat(),a.getDouble(1).toFloat(),a.getDouble(2).toFloat())
            val a=JSONArray(s)
            require(a.length()<=3)
            return List(a.length()){ index ->
                val b=a.getJSONObject(index)
                ArtBoard(b.getInt("i"),vec(b.getJSONArray("c")),vec(b.getJSONArray("n")),b.getDouble("w").toFloat(),
                    b.getDouble("a").toFloat(),b.getDouble("r").toFloat(),Ground.valueOf(b.getString("g")),
                    b.optString("im",""),b.optBoolean("ref",false),b.optInt("tint",-1),b.optBoolean("pane",false))
            }.also { require(it.distinctBy { b->b.id }.size==it.size) }
        }
    }
}
