package com.blankcanvas.spatial.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.blankcanvas.spatial.core.mesh.PaintColor
import com.blankcanvas.spatial.core.paint.SurfaceFinish
import com.blankcanvas.spatial.ui.theme.*
import kotlin.math.sqrt

/** Preview the same surface function as the mesh, on a small rounded sample tile. */
@Composable
internal fun ColumnScope.MaterialSamples(active: SurfaceFinish, ink: PaintColor,
                                         enabled: Boolean, select: (SurfaceFinish) -> Unit) {
    val key = ink.toArgbInt() and 0xfff0f0f0.toInt()
    val shape = RoundedCornerShape(14.dp)
    SurfaceFinish.entries.chunked(3).forEach { row ->
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            row.forEach { finish ->
                val sample=remember(finish,key) {
                    val w=92
                    val h=48
                    val pixels=IntArray(w*h) { index ->
                        val x = (index%w+.5f)/w
                        val y = (index/w+.5f)/h
                        val nx=(x-.5f)*.78f
                        val ny=(.5f-y)*.92f
                        val nz=sqrt(1f-nx*nx-ny*ny)
                        finish.sample(x,1f-y*.54f,.32f*nz,nx,ny,nz,ink).toArgbInt()
                    }
                    android.graphics.Bitmap.createBitmap(pixels,w,h,android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
                }
                Column(Modifier.weight(1f).fillMaxHeight().clip(shape)
                    .background(Color.White.copy(.06f))
                    .border(if(active==finish) 2.dp else 1.dp,if(active==finish) Ice else Color.White.copy(.15f),shape)
                    .clickable(enabled=enabled){ select(finish) },
                    horizontalAlignment=Alignment.CenterHorizontally) {
                    Image(sample,null,Modifier.weight(1f).fillMaxWidth(),contentScale=ContentScale.Crop)
                    Label(finish.title,15,color=if(active==finish) Ice else Pearl,bold=active==finish)
                }
            }
        }
    }
    Label("选择材质，确认高亮后点选物件。用橡皮擦恢复底色。",13,color=Mist)
}
