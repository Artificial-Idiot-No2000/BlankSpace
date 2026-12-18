package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.paint.ProgressGif
import java.io.ByteArrayOutputStream
import org.junit.Test
import org.junit.Assert.*

class TimelapseTest {
    @Test fun lzwFramesDecodeIndependentlyAtDictionaryBoundaries() {
        val out=ByteArrayOutputStream()
        val w=288;val h=190
        val animation=ProgressGif(out,w,h)
        val random=kotlin.random.Random(42)
        val frames=listOf(IntArray(w*h){-1},IntArray(w*h){random.nextInt()},IntArray(w*h){(it%256)*65536})
        for(frame in frames) animation.frame(frame,12)
        animation.finish()
        // The Android compile classpath omits java.desktop. Only the test JVM needs the decoder.
        val io=Class.forName("javax.imageio.ImageIO")
        val api=Class.forName("javax.imageio.ImageReader")
        val reader=(io.getMethod("getImageReadersByFormatName",String::class.java)
            .invoke(null,"gif") as Iterator<*>).next()
        val imageStream=io.getMethod("createImageInputStream",Any::class.java)
            .invoke(null,out.toByteArray().inputStream()) as java.io.Closeable
        imageStream.use {
            api.getMethod("setInput",Any::class.java).invoke(reader,imageStream)
            assertEquals(3,api.getMethod("getNumImages",Boolean::class.javaPrimitiveType).invoke(reader,true))
            frames.forEachIndexed { n, pixels ->
                val picture=api.getMethod("read",Integer.TYPE).invoke(reader,n)
                val rgb=picture.javaClass.getMethod("getRGB",Integer.TYPE,Integer.TYPE)
                for(i in pixels.indices step 41) {
                    val p=pixels[i]
                    val r=((p ushr 21) and 7)*255/7
                    val g=((p ushr 13) and 7)*255/7
                    val b=((p ushr 6) and 3)*85
                    assertEquals((r shl 16) or (g shl 8) or b,(rgb.invoke(picture,i%w,i/w) as Int) and 0xffffff)
                }
            }
        }
        api.getMethod("dispose").invoke(reader)
    }
}
