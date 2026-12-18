package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.scan.DepthFrame.Companion.H
import com.blankcanvas.spatial.core.scan.DepthFrame.Companion.W
import kotlin.math.*

/**
 * One damped projective ICP step between measured depth images, after the
 * common rig calibration. All proposals are simultaneous, never chained.
 * Require two independent neighbours, validation away from training pixels
 * and a second check against the original room before accepting the group.
 */
internal object DepthBundle {
    private class Edge(val a:Int,val b:Int,val base:CrossViewDepth.Match)

    private fun train(a:ScanView,b:ScanView,lens:DepthLens,fit:CameraCorrection.Fit):Int {
        val src=a.frame.pose
        val dst=b.frame.pose
        val image=b.frame.pixels
        var n=0
        for(v in 10 until H-9 step 5) for(u in 10 until W-9 step 5) {
            val d=a.frame.pixels[v*W+u]
            if(!DepthFrame.usable(d)) continue
            val dx=lens.dx(u.toFloat())
            val dy=lens.dy(v.toFloat())
            val z=lens.axial(u.toFloat(),v.toFloat(),d)
            if(z !in .45f..4.4f || a.mask.protected(a.mask.index(dx,dy)) || a.mask.transient(dx,dy,z)) continue
            val q=lens.point(src,u.toFloat(),v.toFloat(),z)-dst.eye
            val h=dst.forward.dot(q)
            if(h !in .45f..4.4f) continue
            val x=dst.right.dot(q)/h
            val y=dst.up.dot(q)/h
            if(b.mask.protected(b.mask.index(x,y)) || b.mask.transient(x,y,h)) continue
            val px=lens.u(x,1f);val py=lens.v(y,1f)
            if(px !in 5f..W-6f || py !in 5f..H-6f) continue
            val i=py.toInt()*W+px.toInt()
            val tl=image[i];val tr=image[i+1];val bl=image[i+W];val br=image[i+W+1]
            if(!DepthFrame.usable(tl) || !DepthFrame.usable(tr) ||
                !DepthFrame.usable(bl) || !DepthFrame.usable(br) ||
                maxOf(tl,tr,bl,br)-minOf(tl,tr,bl,br)>.018f+.042f*h) continue
            val sx=px-px.toInt();val sy=py-py.toInt()
            val measured=lens.axial(px,py,((1f-sx)*tl+sx*tr)*(1f-sy)+((1f-sx)*bl+sx*br)*sy)
            if(abs(measured-h)>.055f) continue

            // Average both diagonals to estimate the tangent plane. Work in
            // the local coordinates of A so the lever arm is camera-relative.
            val x0=px-sx;val y0=py-sy
            fun vertex(r:Float,s:Float,m:Float)=lens.point(dst,r,s,lens.axial(r,s,m))
            val normal=(vertex(x0+1,y0+1,br)-vertex(x0,y0,tl))
                .cross(vertex(x0,y0+1,bl)-vertex(x0+1,y0,tr))
            if(normal.lengthSquared()<1e-9f) continue
            val world=normal.normalized()
            val axis=world.dot(q)/h
            if(abs(axis)<.62f) continue
            val unit=Vec3f(world.dot(src.right),world.dot(src.up),world.dot(src.forward))
            fit.add(unit,Vec3f(dx*z,dy*z,z),(measured-h)*axis)
            n++
        }
        return n
    }

    /** Null means leave all poses exactly as received. */
    fun propose(views:List<ScanView>,lens:DepthLens,tick:()->Unit,
                report:(String)->Unit):List<DepthFrame>? {
        val valid=views.indices.filter { views[it].usable && !views[it].frame.referenceOnly }
        if(valid.size<3) return null
        val pairs=ArrayList<Edge>()
        val graph=Array(views.size){ArrayList<Int>()}
        val raw=views.map { it.frame }
        for(i in valid) {
            tick()
            val pose=raw[i].pose
            val options=valid.filter { j ->
                val b=raw[j].pose
                val dir=b.eye-pose.eye
                abs(pose.ms-b.ms)>=420L && pose.forward.dot(b.forward)>.74f &&
                    dir.lengthSquared() in .012f..0.81f && dir.cross(pose.forward).lengthSquared()>.0081f
            }.sortedBy { j -> abs(raw[j].pose.eye.distanceSquaredTo(pose.eye)-.08f) }
            for(j in options.take(6)) {
                if(graph[i].size>=4) break
                if(i>j || graph[j].size>=5 || raw[i].pixels.contentEquals(raw[j].pixels)) continue
                val base=CrossViewDepth.measure(raw[i],raw[j],lens,2)
                if(base.count<235 || base.cells<9 || base.median>42 || base.upper>78 ||
                    base.good*100<base.count*48) continue
                pairs.add(Edge(i,j,base))
                graph[i].add(j);graph[j].add(i)
            }
        }
        if(pairs.size<2 || pairs.count { it.base.median>=6 }<2) return null
        val updated=raw.toMutableList()
        var changed=0
        for(i in valid) {
            val targets=graph[i]
            if(targets.size<2) continue
            tick()
            val fit=CameraCorrection.Fit(targets.size*700)
            if(targets.count { j -> train(views[i],views[j],lens,fit)>=132 }<2) continue
            val model=fit.solve(translationOnlyAllowed=true) ?: continue
            val t=model.origin*.67f
            val r=model.angle*.67f
            if(t.length()>.024f || r.length()>.013f || t.length()+2f*r.length()<.003f) continue
            updated[i]=raw[i].copy(pose=CameraCorrection(t,r).apply(raw[i].pose))
            changed++
        }
        if(changed==0) return null
        var before=0;var after=0;var better=0
        for(edge in pairs) {
            val a=edge.a;val b=edge.b
            val old=edge.base
            val check=CrossViewDepth.measure(updated[a],updated[b],lens,2)
            if(check.count*100<old.count*94 || check.cells+1<old.cells ||
                (old.reliable && !check.reliable) ||
                check.median>old.median+3 || check.upper>old.upper+5) return null
            if(check.median+2<=old.median && check.upper<=old.upper) better++
            before+=2*old.median+old.upper
            after+=2*check.median+check.upper
        }
        if(better<2 || after*100>before*84 || before-after<6*pairs.size) return null
        report("depthPairFit proposals=$changed edges=${pairs.size} improved=$better prior=$before next=$after")
        return updated
    }
}
