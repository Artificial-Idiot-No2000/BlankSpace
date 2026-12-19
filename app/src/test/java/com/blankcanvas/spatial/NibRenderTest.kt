package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.paint.*
import org.junit.Assert.*
import org.junit.Test

class NibRenderTest {
    @Test fun anInterruptedStrokeLeavesTheSpaceBetweenMeasuredDabsBlank() {
        for (finish in listOf(InkFinish.INK,InkFinish.GALAXY)) for (event in 0..2) {
            val page=ArtBoard(1,Vec3f(0f,0f,-.17f),Vec3f(0f,0f,1f),.42f)
            val ink=SurfacePaintBuffer(4000)
            val editor=InkEditor(ink,VertexPaintEngine(),{},{_,_->},{})
            editor.boardLookup={ if (it==1) page else null }
            editor.set(ToolOptions(finish=finish,smoothing=0f))
            val color=PaintColor(.54f,.29f,.86f)
            fun write(x:Float) {
                val p=page.center+page.right*x
                editor.sample(page.contact(p)!!,null,Vec3f.ZERO,p.normalized(),
                    .004f,color,false,BrushType.PRECISION)
            }
            write(-.033f)
            when (event) {
                1 -> editor.finish()
                2 -> { editor.missSurface(); ink.liftNib(false) }
            }
            write(.033f)
            editor.finish()
            assertEquals("finish=$finish event=$event",event==0,ink.sample(Vec3f.ZERO,Vec3f(0f,0f,-1f))!=null)
        }
    }
}
