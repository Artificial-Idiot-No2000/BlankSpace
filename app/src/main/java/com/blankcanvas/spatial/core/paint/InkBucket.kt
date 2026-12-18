package com.blankcanvas.spatial.core.paint

import com.blankcanvas.spatial.core.mesh.*
import kotlin.math.*

/** Flood only the component under the tip. Reaching the edge always means an open outline.
 * The grid is temporary. The result is ordinary recolourable and erasable geometry. */
internal object InkBucket {
    private const val SIDE=321
    private const val M=SIDE/2
    private const val PIXEL=.006f

    fun fill(canvas: SurfacePaintBuffer, start: Contact, options:ToolOptions, color: PaintColor,
             stroke:Int, project:(Vec3f)->Contact?): InkMesh? {
        val cells=ByteArray(SIDE*SIDE)
        val (u,v)=SurfacePaintBuffer.buildTangentBasis(start.normal)
        fun x(p:Vec3f)=M+(p-start.pos).dot(u)/PIXEL
        fun y(p:Vec3f)=M+(p-start.pos).dot(v)/PIXEL
        fun wall(i:Int,j:Int) {
            if(i in 0 until SIDE && j in 0 until SIDE) cells[j*SIDE+i]=1
        }
        fun edge(a:Vec3f,b:Vec3f) {
            val ax=x(a); val ay=y(a)
            val dx=x(b)-ax; val dy=y(b)-ay
            val steps=ceil(max(abs(dx),abs(dy))*1.5f).toInt().coerceIn(1,2048)
            for(k in 0..steps) {
                val t=k.toFloat()/steps
                wall((ax+t*dx).roundToInt(),(ay+t*dy).roundToInt())
            }
        }
        var budget=3_200_000
        canvas.eachNearbyFace(start.pos,1.6f,start.board) { a,b,c ->
            if(budget<=0) return@eachNearbyFace
            if (abs((a-start.pos).dot(start.normal))>.042f ||
                abs((b-start.pos).dot(start.normal))>.042f || abs((c-start.pos).dot(start.normal))>.042f) return@eachNearbyFace
            val ax=x(a); val ay=y(a)
            val bx=x(b); val by=y(b)
            val cx=x(c); val cy=y(c)
            val l=floor(minOf(ax,bx,cx)).toInt().coerceAtLeast(0)
            val r=ceil(maxOf(ax,bx,cx)).toInt().coerceAtMost(SIDE-1)
            val t=floor(minOf(ay,by,cy)).toInt().coerceAtLeast(0)
            val bottom=ceil(maxOf(ay,by,cy)).toInt().coerceAtMost(SIDE-1)
            if(l>r || t>bottom) return@eachNearbyFace
            budget-=(r-l+1)*(bottom-t+1)
            if (budget<0) return@eachNearbyFace
            edge(a,b);edge(b,c);edge(c,a)
            for(j in t..bottom) for(i in l..r) {
                val d1=(i-bx)*(ay-by)-(j-by)*(ax-bx)
                val d2=(i-cx)*(by-cy)-(j-cy)*(bx-cx)
                val d3=(i-ax)*(cy-ay)-(j-ay)*(cx-ax)
                if((d1>=0 && d2>=0 && d3>=0)||(d1<=0 && d2<=0 && d3<=0)) wall(i,j)
            }
        }
        if(budget<=0 || cells[M*SIDE+M].toInt()!=0) return null
        val queue=IntArray(SIDE*SIDE)
        var head=0;var tail=0
        fun offer(i:Int){
            if(cells[i].toInt()==0) { cells[i]=2;queue[tail++]=i }
        }
        offer(M*SIDE+M)
        while(head<tail) {
            val p=queue[head++]
            if (p%SIDE==0 || p%SIDE==SIDE-1 || p<SIDE || p>=SIDE*(SIDE-1)) return null
            offer(p-1);offer(p+1);offer(p-SIDE);offer(p+SIDE)
        }
        if(tail<3) return null
        val mesh=InkMesh()
        val style=options.attributes(start.air || start.board!=0,start.category,stroke)
        val pigment=color.copy(a=options.opacity)
        val lift=.00255f+options.layer*SurfacePaintBuffer.LAYER_GAP
        fun point(i:Float,j:Float):Vec3f? {
            val p=start.pos+u*((i-M)*PIXEL)+v*((j-M)*PIXEL)
            val tip=project(p) ?: return null
            return tip.pos+tip.normal*lift
        }
        // Greedy small tiles keep the fill editable after moves and erasure.
        for(j in 1 until SIDE-1) for(i in 1 until SIDE-1) {
            if(cells[j*SIDE+i].toInt()!=2) continue
            var width=1;var height=1
            while(width<9 && cells[j*SIDE+i+width].toInt()==2) width++
            while(height<9 && (0 until width).all { cells[(j+height)*SIDE+i+it].toInt()==2 }) height++
            for(vv in j until j+height) for(uu in i until i+width) cells[vv*SIDE+uu]=3
            val a=point(i-.5f,j-.5f) ?: return null
            val b=point(i+width-.5f,j-.5f) ?: return null
            val c=point(i+width-.5f,j+height-.5f) ?: return null
            val d=point(i-.5f,j+height-.5f) ?: return null
            if(point(i+(width-1)*.5f,j+(height-1)*.5f)==null) return null
            mesh.faces.add(Facet(a,b,c,pigment,style))
            mesh.faces.add(Facet(a,c,d,pigment,style))
        }
        return mesh
    }
}
