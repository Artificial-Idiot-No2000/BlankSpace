package com.blankcanvas.spatial.core.mesh

import android.graphics.*
import kotlin.math.*
import kotlin.random.Random

/** Room-scale wall landscapes, ceiling and floor charts, and repeating textile details. */
internal class RoomTextiles(private val canvas: Canvas, private val zone: SurfaceZone) {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val rng = Random(497 + zone.ordinal*53)
    private val tau = 2f*PI.toFloat()

    private fun paint(color: Long, width: Float = 0f): Paint = ink.apply {
        this.color = color.toInt()
        style = if (width>0) Paint.Style.STROKE else Paint.Style.FILL
        strokeWidth = width
        shader = null
    }

    private fun wash(top: Long, bottom: Long) {
        val p = paint(top)
        p.shader = LinearGradient(0f,0f,0f,256f,top.toInt(),bottom.toInt(),Shader.TileMode.MIRROR)
        canvas.drawRect(0f,0f,512f,512f,p)
    }

    private fun dot(x: Float,y: Float,r: Float,col: Long) = canvas.drawCircle(x,y,r,paint(col))
    private fun line(x: Float,y: Float,u: Float,v: Float,c: Long,w: Float) = canvas.drawLine(x,y,u,v,paint(c,w))

    private fun grain(n: Int, c: Long) {
        repeat(n) {
            val x = rng.nextFloat()*512
            val y = rng.nextFloat()*512
            line(x,y,x+rng.nextFloat()*3,y+.6f,c,.75f)
        }
    }

    private fun boards(a: Long,b: Long) {
        wash(a,b)
        repeat(8) { j ->
            val y = j*64f
            line(0f,y,512f,y,0x52312332,3f)
            line(0f,y+2f,512f,y+2f,0x45FFFFFF,1.7f)
            val seam = 40f+(j*149%420)
            line(seam,y,seam,y+64f,0x53483321,2f)
            repeat(10) { k ->
                val path = Path()
                val phase = rng.nextFloat()*tau
                val level = y + k*5.6f+6f
                for(i in 0..64) {
                    val h = level + 1.8f*sin(i*tau/32+phase) + sin(i*tau/16+phase*1.7f)
                    if (i==0) path.moveTo(0f,h) else path.lineTo(i*8f,h)
                }
                canvas.drawPath(path,paint(if(k%3==0) 0x34FFF9D6 else 0x19834335,1.6f))
            }
        }
    }

    private fun weave(a: Long,b: Long,c: Long) {
        wash(a,b)
        for (i in -16..16) {
            val x = i*32f
            line(x,0f,x+512f,512f,c,1.5f)
            line(x,0f,x-512f,512f,c,1.5f)
        }
        for (i in 0..128) line(0f,i*4f,512f,i*4f,0x14FFFFFF,1f)
    }

    // Continuous edge-to-edge folds with a wide quilted seam, fine warp and weft and running stitches.
    private fun linen(base: Long,light: Long,edge: Long) {
        wash(base,light)
        for (y in -128..512 step 128) {
            val p=shaderPaint()
            p.shader=LinearGradient(0f,y.toFloat(),0f,y+128f,
                intArrayOf(0x28321B2D,0x09432A36,0x1AFFEDD0,0x05FFF6E4,0x1A473742,0x28321B2D),
                floatArrayOf(0f,.12f,.35f,.66f,.94f,1f),Shader.TileMode.CLAMP)
            canvas.drawRect(0f,y.toFloat(),512f,y+128f,p)
            for(k in 0..3) {
                val cx=k*128f+64f
                val cy=y+64f
                val highlight=shaderPaint()
                highlight.shader=RadialGradient(cx,cy,85f,0x18FFEFCC,0x00F1E8CA,Shader.TileMode.CLAMP)
                canvas.drawCircle(cx,cy,85f,highlight)
                val seam=Path().apply {
                    moveTo(cx-61f,cy)
                    cubicTo(cx-18f,cy-10f,cx-11f,cy-26f,cx,cy-58f)
                    cubicTo(cx+10f,cy-33f,cx+14f,cy-16f,cx+61f,cy)
                    cubicTo(cx+11f,cy+14f,cx+15f,cy+18f,cx,cy+58f)
                    cubicTo(cx-13f,cy+19f,cx-17f,cy+12f,cx-61f,cy)
                }
                canvas.drawPath(seam,paint(0x18493132,2.6f))
                canvas.save()
                canvas.translate(.7f,1.6f)
                canvas.drawPath(seam,paint(0x31FFF1DA,1.4f))
                canvas.restore()
                dot(cx,cy,4f,0x27261735)
                dot(cx,cy+1.8f,2.2f,0x55FFF7E6)
            }
        }
        for(i in 0..11) {
            val x=42.7f*i
            val a=tau*(i%7)/7f
            val p=Path()
            for(j in 0..64) {
                val y=j*8f
                val u=x+6f*sin(y*tau/512f+a)+4f*sin(y*tau/256f+1f)
                if(j==0) p.moveTo(u,y) else p.lineTo(u,y)
            }
            for(j in 0..2) canvas.drawPath(p,paint(0x033B2132,34f-j*8f))
        }
        for (i in 0 until 256) {
            val a=i*2f
            line(a,0f,a,512f,if (i%3==0) 0x0dFFEED6 else 0x04251A24,.86f)
            line(0f,a,512f,a,if (i%5==0) 0x0cFAE1CA else 0x04221330,1f)
        }
        for (i in 0..3) {
            val y = i * 128f + 1f
            line(0f,y,512f,y,edge,1.5f)
            for (k in 0 until 32) line(k*16f,y+4,k*16f+8,y+4,0x45FFF2CC,1.3f)
        }
        grain(2100,0x17FFEAD3)
    }

    private fun glaze(shadow: Long, light: Long) {
        // Four fired finishes, each with a porcelain foot, a fine metal lip and reflected light.
        val colors = arrayOf(shadow to light, 0xff476583L to 0xff8fc3ccL,
            0xffbb916cL to 0xfffff0cbL, 0xff344463L to 0xff67789aL)
        for ((index, pair) in colors.withIndex()) {
            val x = index*128f
            val body = paint(pair.first)
            body.shader = LinearGradient(x,0f,x,512f,
                intArrayOf(pair.first.toInt(),pair.second.toInt(),pair.first.toInt(),pair.second.toInt()),
                floatArrayOf(0f,.22f,.81f,1f),Shader.TileMode.CLAMP)
            canvas.drawRect(x,0f,x+128f,512f,body)
            val glint = paint(0x00FFFFFF)
            glint.shader = LinearGradient(x,0f,x+128f,0f,
                intArrayOf(0x380f1529,0x0affffff,0x52fffce6,0x08ffffff,0x330b182c),
                floatArrayOf(0f,.23f,.33f,.45f,1f),Shader.TileMode.CLAMP)
            canvas.drawRect(x,0f,x+128f,512f,glint)
        }
        for (i in 0..48) {
            val y = (i + .5f)*512/49f
            line(0f,y,512f,y,0x0FFFFFFF,1f)
        }
        grain(2400,0x3024161E)
        for (h in listOf(42f,51f,454f)) {
            line(0f,h,512f,h,0xAB743E2C,3f)
            line(0f,h+2,512f,h+2,0xFDF6CE88,2.7f)
        }
    }

    private fun leaf(x: Float,y: Float,dx: Float,dy: Float,col: Long) {
        canvas.drawPath(Path().apply {
            moveTo(x,y)
            quadTo(x+dx*.32f-dy*.19f,y+dy*.32f+dx*.19f,x+dx,y+dy)
            quadTo(x+dx*.6f+dy*.09f,y+dy*.6f-dx*.09f,x,y)
            close()
        },paint(col))
    }

    // Wall panels are 1024 x 512. Periodic ridges join across pieces of scanned geometry.
    // A shader inherits the paint alpha. Opaque white keeps the gradient's own alpha intact.
    private fun shaderPaint() = paint(0xFFFFFFFF)

    private fun sky(vararg palette: Long) {
        val p = shaderPaint()
        p.shader = LinearGradient(0f, 0f, 0f, 512f, palette.map { it.toInt() }.toIntArray(), null, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, 1024f, 512f, p)
    }

    private fun glow(x: Float, y: Float, r: Float, core: Long) {
        val p = shaderPaint()
        p.shader = RadialGradient(x, y, r, core.toInt(), (core and 0xffffff).toInt(), Shader.TileMode.CLAMP)
        canvas.drawCircle(x, y, r, p)
    }

    private fun ridge(j: Int, base: Float, height: Float, top: Long, bottom: Long, limit: Float) {
        val path = Path()
        for (i in 0..512) {
            val a = i * tau / 512
            val wave = .57f*sin(a*2+j*1.65f) + .33f*cos(a*3+j*4f) + .18f*cos(a*9-j*3f) +
                .06f*sin(a*19+j*.42f) + .03f*sin(a*49+j*2f) + .014f*sin(a*101+j)
            val y = base - height * wave
            if (i == 0) path.moveTo(0f, y) else path.lineTo(2f*i, y)
        }
        path.lineTo(1024f,limit)
        path.lineTo(0f,limit)
        path.close()
        val p = shaderPaint()
        p.shader = LinearGradient(0f,base-height,0f,limit,top.toInt(),bottom.toInt(),Shader.TileMode.CLAMP)
        canvas.drawPath(path,p)
    }

    private fun flock(x: Float, y: Float, count: Int, color: Long) {
        repeat(count) { i ->
            val l = 4f + rng.nextFloat() * 6f
            val u = x + i * 22f
            val v = y + sin(i * 1.76f) * 12f + i*3f
            val bird = Path().apply {
                moveTo(u-l, v-2f)
                quadTo(u-2f, v-3f, u, v+2f)
                quadTo(u+4f, v-4f, u+l, v-5f)
                quadTo(u+4f, v-1f, u, v+4f)
                close()
            }
            canvas.drawPath(bird,paint(color))
        }
    }

    private fun coast() {
        sky(0xFF1E7296,0xFF7FC9CE,0xFFFFDBB0,0xFF14798F,0xFF1E7296)
        glow(238f,181f,155f,0x9BFFE8A7)
        dot(238f,181f,35f,0xFFFFF3C0)
        for (j in 0..12) {
            val x = 30 + rng.nextFloat() * 840
            val y = 83 + rng.nextFloat() * 110
            line(x,y,x+18+rng.nextFloat()*116,y,0x36FFF4DE,1f+rng.nextFloat()*3)
        }
        flock(645f,159f,4,0xCC175872)
        ridge(2,235f,43f,0xAA45859C,0xFFBDCCBC,267f)
        ridge(3,252f,32f,0xFF29728B,0xFF4398A3,268f)
        val water = shaderPaint()
        water.shader = LinearGradient(0f,265f,0f,512f, intArrayOf(
            0xFF73D7D2.toInt(), 0xFF238EA0.toInt(), 0xFF13536F.toInt(), 0xFF1E7296.toInt()
        ), floatArrayOf(0f,.29f,.86f,1f), Shader.TileMode.CLAMP)
        canvas.drawRect(0f,265f,1024f,512f,water)
        for (j in 0..145) {
            val v = rng.nextFloat()
            val width = 3f + rng.nextFloat()*24f
            val x = if (j < 68) 238f + (rng.nextFloat()-.5f)*(44f+v*127f)
                else 32 + rng.nextFloat()*947
            val y = 267f + v*v*164f
            line(x,y,x+width,y,if (j<68) 0xA8FFDE9D else 0x5FB8F5E7, .7f + 1.7f*v)
        }
        // Broken bands of light: thinner at the horizon, broader in the foreground.
        repeat(640) {
            val h = rng.nextFloat()
            val a = 16f + rng.nextFloat()*972f
            val b = 269f + h*h*239f
            line(a,b,a+1f+rng.nextFloat()*17f*h,b,0x45FCF1CB,.43f+h*.61f)
        }
        // Two small triangular sails on the opposite side of the sun.
        val sail = Path().apply {
            moveTo(795f,282f); lineTo(815f,236f); lineTo(815f,282f); close()
            moveTo(819f,282f); lineTo(819f,248f); lineTo(834f,282f); close()
        }
        canvas.drawPath(sail,paint(0xFAFFF1CC))
        line(794f,286f,833f,286f,0xEB104967,4f)
        for (j in 0..8) {
            val path = Path()
            for (i in 0..128) {
                val a = i*tau/128
                val y = 360f + j*14f + 18*sin(a*3+j*.46f) + 6*cos(a*5+j*.32f)
                if (i == 0) path.moveTo(0f,y) else path.lineTo(i*8f,y)
            }
            canvas.drawPath(path,paint(if(j%3==0) 0x57FBE2A9 else 0x596AE2E0,if(j%3==0) 2.1f else 1.2f))
        }
    }

    private fun grove() {
        sky(0xFFE5EBDB,0xFFFFF6DC,0xFFF7ECD3,0xFFF4F4E8,0xFFE5EBDB)
        glow(306f,180f,130f,0x99FFE9BE)
        dot(306f,180f,36f,0xFFE18455)
        ridge(4,219f,55f,0xA58D9D95,0x00EBF0DE,298f)
        ridge(0,260f,61f,0xBC5B807F,0x00F2EBCF,347f)
        ridge(1,317f,64f,0xBF436E6F,0x00FFF8E0,416f)
        ridge(2,383f,72f,0xE837635C,0x00EDF1DF,512f)
        flock(442f,173f,5,0xC5375E58)
        for (j in 0..98) {
            val x = 15 + rng.nextFloat()*938
            val y = 252+rng.nextFloat()*169
            line(x,y,x+15+rng.nextFloat()*53,y,0x2CFFFEE0,.9f)
        }
        // Ink-wash foreground at the margins keeps the middle of the wall free to draw on.
        val stems = listOf(110f to .14f,187f to -.09f,803f to -.15f,850f to .12f,
            88f to -.015f,864f to -.07f,919f to -.12f)
        stems.forEachIndexed { index, (base, lean) ->
            val near = index >= 4
            val body = if (near) 0xEE1C4844 else 0x66698979
            val density = if (near) 0xDF1F5852 else 0x55477564
            val w = if (near) 10f else 6f
            val gap = 87f + index * 4.5f
            for (i in 0..7) {
                val y = i * gap - (index*17 % 80)
                val x = base + y*lean
                val tipX = x + lean*(gap-9)
                line(x,y+7,tipX,y+gap-5,body,w)
                line(x-2,y+8,tipX-2,y+gap-5,0x57AAC995,w*.21f)
                line(x-w*.58f,y+1,x+w*.64f,y,body,3f)
                if (y !in 60f..448f || i%2 != index%2 && !near) continue
                val side = if (base < 250) 1f else -1f
                val length = side*(35+55*rng.nextFloat())
                val up = -25f-rng.nextFloat()*50
                line(x,y,x+length,y+up,density,1.6f)
                for (k in 0..5) {
                    val f = .22f + k*.14f
                    leaf(x+length*f,y+up*f,side*(10f+rng.nextFloat()*45),
                        if (k%2==0) 10f+rng.nextFloat()*35 else -14f-rng.nextFloat()*32,density)
                }
            }
        }
        repeat(14500) { dot(rng.nextFloat()*1024,rng.nextFloat()*512,.45f,0x23847647) }
    }

    private fun atlas(roof: Boolean) {
        val w = if (roof) 512f else 1024f
        if (roof) wash(0xFF10183D,0xFF30265F)
        else sky(0xFF141939,0xFF1E2850,0xFF304777,0xFF4A5288,0xFF141939)
        glow(w*.31f,226f,156f,0x97563D9A)
        glow(w*.74f,296f,136f,0x573EBFC8)
        repeat(if (roof) 730 else 1020) {
            val x = 2+rng.nextFloat()*(w-4)
            val y = 2+rng.nextFloat()*508
            dot(x,y,.38f+rng.nextFloat().pow(5)*1.36f,if(it%4==0) 0xC0FFDAA6 else 0xCBA5D3FF)
        }
        fun chart(vararg nodes: Pair<Int,Int>) {
            nodes.asList().zipWithNext().forEach { (a,b) ->
                line(a.first.toFloat(),a.second.toFloat(),b.first.toFloat(),b.second.toFloat(),0x93A3BAEB,.95f)
            }
            nodes.distinct().forEachIndexed { i, (ix,iy) ->
                val x=ix.toFloat(); val y=iy.toFloat()
                val r=if(i%3==0) 8f else 4.5f
                glow(x,y,2.7f*r,0x8A70B7FF)
                line(x-r,y,x+r,y,0xFFFDDCA1,1f)
                line(x,y-r*1.6f,x,y+r*1.6f,0xFFFDDCA1,1f)
                dot(x,y,.37f*r,0xFFFFF6CF)
            }
        }
        if (roof) {
            chart(298 to 89,327 to 103,306 to 139,337 to 178,402 to 149,435 to 191)
            chart(92 to 266,165 to 274,214 to 338,193 to 405,142 to 432)
            glow(200f,132f,66f,0xACF1C078)
            dot(200f,132f,16f,0xFFFFDF9C)
            dot(206f,127f,14f,0xFF33295F)
            canvas.drawCircle(256f,256f,194f,paint(0x78FFDB97,1f))
            canvas.drawCircle(256f,256f,199f,paint(0x3CFFE7AC,1f))
        } else {
            chart(109 to 228,148 to 181,229 to 160,264 to 215,197 to 265,148 to 181)
            chart(643 to 168,689 to 215,729 to 194,794 to 215,810 to 263,898 to 232)
            chart(368 to 98,424 to 119,465 to 151,483 to 99,552 to 87)
            canvas.save()
            glow(742f,144f,53f,0x5CEC9649)
            canvas.rotate(-21f,742f,144f)
            dot(742f,144f,15f,0xFFCF7E4F)
            glow(737f,139f,17f,0xFFFFEDAF)
            canvas.drawOval(710f,137f,774f,151f,paint(0x9CFFDE8D,.7f))
            canvas.drawOval(711f,139f,773f,149f,paint(0xFFFFE2A6,1.8f))
            canvas.restore()
            ridge(1,397f,52f,0xFF352E62,0xFF151B43,512f)
            ridge(0,456f,59f,0xFF161B40,0xFF141939,512f)
        }
    }

    private fun compass() {
        wash(0xFF11192E,0xFF283857)
        glow(256f,256f,228f,0x7E374E77)
        for (r in listOf(50f,108f,145f,157f,204f,207f)) {
            canvas.drawCircle(256f,256f,r,paint(if (r==157f) 0xAAF9DFA7 else 0x6B94B3D6,.85f))
        }
        repeat(120) { k ->
            val a=k*tau/120
            val r = if (k%5==0) 145f else 152f
            line(256f+r*cos(a),256f+r*sin(a),256f+157f*cos(a),256f+157f*sin(a),0xDEDEAE74,1.1f)
        }
        repeat(16) { k ->
            val a=k*tau/16
            val r=if(k%4==0) 141f else if(k%2==0) 98f else 58f
            leaf(256f,256f,r*cos(a),r*sin(a),if(k%4==0) 0x7DE8C48C else 0x4FB1BDEA)
            dot(256f+181f*cos(a),256f+181f*sin(a),if(k%4==0) 3f else 1.4f,0xEDEBC684)
        }
        dot(256f,256f,4f,0xFFFFDF9B)
    }

    private fun lagoon() {
        when (zone) {
            SurfaceZone.WALL -> coast()
            SurfaceZone.FLOOR, SurfaceZone.CEILING -> {
                if(zone==SurfaceZone.FLOOR) wash(0xFF0C3A59,0xFF11627B) else wash(0xFF7ACECA,0xFF2C96B0)
                fun point(i:Int,j:Int):PointF {
                    val x=i*64f; val y=j*64f
                    return PointF(x+21f*sin((i+j*3)*tau/8),y+16f*cos((j+i*2)*tau/8))
                }
                for(j in -1..9) for(i in -1..9) {
                    val v=point(i,j)
                    val cr = if ((j+i)%2==0) 8f else -6f
                    for (e in listOf(point(i+1,j),point(i,j+1))) {
                        val path=Path().apply {
                            moveTo(v.x,v.y)
                            quadTo((v.x+e.x)/2+cr,(v.y+e.y)/2-cr,e.x,e.y)
                        }
                        canvas.drawPath(path,paint(0x1234DFF1,13f))
                        canvas.drawPath(path,paint(0x435DE8FF,4f))
                        canvas.drawPath(path,paint(0x44E7FFED,1.2f))
                    }
                }
            }
            SurfaceZone.FLAT_ROOF_TOP -> weave(0xFFFECD9F,0xFFF6B490,0x44FFF8DE)
            SurfaceZone.WOOD_HARD -> boards(0xFFC48560,0xFFEAB985)
            SurfaceZone.SOFT_FABRIC -> linen(0xFFE9B29B,0xFFFFD9B7,0x70B16C53)
            SurfaceZone.ACCENT_CERAMIC_METAL -> glaze(0xFFA04A36,0xFFE8895E)
            SurfaceZone.FOLIAGE -> weave(0xFF28877E,0xFF81D5AB,0x70FEFFE4)
        }
    }

    private fun bamboo() {
        when (zone) {
            SurfaceZone.WALL -> grove()
            SurfaceZone.CEILING -> weave(0xFFF2EBCE,0xFFFEF9ED,0x14A77B42)
            SurfaceZone.FLOOR -> boards(0xFF7D5840,0xFFAA7850)
            SurfaceZone.WOOD_HARD -> boards(0xFF987552,0xFFCEA774)
            SurfaceZone.SOFT_FABRIC -> linen(0xFFC1A886,0xFFE8D9B5,0x607C562F)
            SurfaceZone.ACCENT_CERAMIC_METAL -> glaze(0xFF834735,0xFFC87947)
            SurfaceZone.FLAT_ROOF_TOP -> boards(0xFFC39661,0xFFE3CFA0)
            SurfaceZone.FOLIAGE -> weave(0xFF2A5743,0xFF70975E,0x444C7761)
        }
        if (zone != SurfaceZone.WALL) grain(3200,0x25473324)
    }


    private fun night() {
        when (zone) {
            SurfaceZone.WALL -> atlas(false)
            SurfaceZone.CEILING -> atlas(true)
            SurfaceZone.FLOOR -> compass()
            SurfaceZone.FLAT_ROOF_TOP -> weave(0xFF1E2D4B,0xFF2B4963,0x48D9E7FF)
            SurfaceZone.WOOD_HARD -> boards(0xFF342334,0xFF764F52)
            SurfaceZone.SOFT_FABRIC -> linen(0xFF39315F,0xFF685484,0x738D81AF)
            SurfaceZone.ACCENT_CERAMIC_METAL -> glaze(0xFF994451,0xFFDF9765)
            SurfaceZone.FOLIAGE -> weave(0xFF17414B,0xFF4CA298,0x64ABEDF8)
        }
        if (zone != SurfaceZone.WALL) grain(2100,0x1E96C2FF)
    }

    companion object {
        private val previews=java.util.EnumMap<WorldVisualStyle,Bitmap>(WorldVisualStyle::class.java)
        /** Bounded to the three room themes. The full mural and the card use identical vectors. */
        @Synchronized fun preview(theme:WorldVisualStyle):Bitmap = previews.getOrPut(theme) {
            require(theme.hasMobile)
            val image=Bitmap.createBitmap(384,192,Bitmap.Config.ARGB_8888)
            val c=Canvas(image)
            c.scale(.375f,.375f)
            RoomTextiles(c,SurfaceZone.WALL).draw(theme)
            image
        }
    }

    fun draw(style: WorldVisualStyle) {
        when (style) {
            WorldVisualStyle.TIDAL_BAY -> lagoon()
            WorldVisualStyle.MIST_BAMBOO -> bamboo()
            WorldVisualStyle.STAR_ATLAS -> night()
            else -> error("Unsupported textile")
        }
    }
}
