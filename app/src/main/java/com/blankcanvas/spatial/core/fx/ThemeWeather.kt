package com.blankcanvas.spatial.core.fx

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.*
import kotlin.math.*

/** World-anchored ambient accents share a single small translucent draw. */
internal class ThemeWeather {
    val stream=StrokeGuide(424)
    private var origin=Vec3f.ZERO
    private var normal=Vec3f.ZERO
    private var right=Vec3f.ZERO
    private var current:WorldVisualStyle?=null
    private var time=0f
    private var interval=0f
    private val y=Vec3f.UP

    fun step(style:WorldVisualStyle?,dt:Float,eye:Vec3f,forward:Vec3f) {
        if(current!=style) {
            stream.draw(null)
            current=style
            time=0f
            interval=1f
            if(style==null) return
            origin=eye
            normal=Vec3f(-forward.x,0f,-forward.z).let {
                if(it.lengthSquared()<.01f) Vec3f(0f,0f,1f) else it.normalized()
            }
            right=y.cross(normal)
        }
        if(style==null) return
        time+=min(.12f,dt)
        interval+=dt
        if(interval<.049f) return
        interval=0f
        val mesh=InkMesh()
        val horizon=origin-normal*1.94f
        when(style) {
            WorldVisualStyle.TIDAL_BAY -> coast(mesh,horizon,time)
            WorldVisualStyle.MIST_BAMBOO -> leaves(mesh,horizon,time)
            WorldVisualStyle.STAR_ATLAS -> comets(mesh,horizon,time)
            else -> return
        }
        stream.draw(mesh)
    }

    private fun coast(mesh:InkMesh,c:Vec3f,t:Float) {
        for(i in 0..15) {
            val a=i*2.311f
            val p=c+right*(1.47f*sin(a)+.032f*sin(t+a))+y*(-.29f+.21f*cos(3*a))+normal*.20f
            val l=.042f+.034f*sin(a*3+t*1.3f)
            val color=PaintColor(.98f,.96f,.72f,.29f+.21f*cos(t+a))
            mesh.strip(p-right*l,p+right*l,normal,.0019f,color,0)
        }
        for(i in 0..4) {
            val flight=(t*.044f)%1f
            val p=c+right*((flight-.5f)*4f-.105f*i)+y*(.49f+.051f*sin(t*.54f)+.016f*(i%3))
            val ink=PaintColor(.08f,.21f,.33f,sin(PI.toFloat()*flight)*.73f)
            for(side in listOf(-1f,1f)) {
                val elbow=p+right*(side*.025f)+y*(.003f+.014f*sin(3.7f*t+i))
                val tip=elbow+right*(side*.021f)+y*(.013f*sin(3.7f*t+i-.7f))
                mesh.strip(p,elbow,normal,.0024f,ink,0)
                mesh.strip(elbow,tip,normal,.0015f,ink,0)
            }
        }
    }

    private fun leaves(mesh:InkMesh,c:Vec3f,t:Float) {
        for(i in 0..16) {
            val a=i*2.39f
            val progress=(.071f*t*(1f+.3f*sin(a))+i*.619f)%1f
            val p=c+right*(1.55f*cos(a)+.17f*sin(a+t*.59f))+normal*(.63f*sin(a*2f))+y*(1f-2.43f*progress)
            val d=right*(.029f*cos(a+t))+y*(.021f*sin(1.41f*t+a))
            val side=normal.cross(d)*.32f+normal*.009f
            val alpha=.74f*sin(PI.toFloat()*progress)
            val ink=if(i%3==0) PaintColor(.94f,.72f,.27f,alpha) else PaintColor(.19f,.54f,.32f,alpha)
            mesh.faces.add(Facet(p-d,p+side,p+d,ink,0))
            mesh.faces.add(Facet(p-d,p-side,p+d,ink.copy(g=ink.g*.74f),0))
            mesh.strip(p-d,p+d,normal,.00078f,PaintColor(1f,.90f,.52f,alpha),0)
        }
        // Faint amber motes drift beside the lanterns.
        for(i in 0..7) {
            val a=i*2.49f
            val p=c+right*(.83f+.22f*cos(t*.42f+a))+y*(.42f+.28f*sin(a+t*.61f))+normal*.19f
            mesh.disc(p,normal,.005f,PaintColor(1f,.79f,.38f,.35f+.29f*cos(t+a)),0,7)
        }
    }

    private fun comets(mesh:InkMesh,c:Vec3f,t:Float) {
        val key=PaintColor(.76f,.94f,1f)
        var prev:Vec3f?=null
        for(i in 0..18) {
            val a=i*2.3999f
            val dir=right*cos(a+.009f*t)+normal*sin(a+.009f*t)
            val p=if(i<=5) c+right*(-1.37f+.16f*i)+y*(.44f+.128f*cos(a)) else
                origin+dir*1.92f+y*(.38f+.46f*sin(a*4f))
            val alpha=.65f+.26f*sin(a+t*1.31f)
            if(i in 1..5) mesh.strip(checkNotNull(prev),p,normal,.0013f,key.copy(a=.20f),0)
            val n=if(i<=5) normal else dir
            mesh.disc(p,n,.005f+.003f*alpha,key.copy(a=alpha),0,6)
            mesh.strip(p-y*.018f,p+y*.018f,n,.00088f,key.copy(a=alpha),0)
            prev=p
        }
        // A luminous head with a tapered, fading trail passes across the ceiling.
        val phase=t%7.8f
        if(phase<1.6f) {
            val d=right*.87f-y*.28f
            val head=c+y*.93f+d*(phase-.83f)*1.81f
            val alpha=sin(PI.toFloat()*phase/1.6f)
            mesh.disc(head,normal,.013f,key.copy(a=alpha),0,8)
            for(i in 0..9) {
                val p=head-d*(.037f*i)
                val k=(10-i)*.10f
                mesh.strip(p,p-d*.038f,normal,.006f*k,key.copy(a=k*alpha),0)
            }
        }
    }
}
