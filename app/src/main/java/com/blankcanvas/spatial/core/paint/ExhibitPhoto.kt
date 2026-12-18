package com.blankcanvas.spatial.core.paint

import android.content.ContentValues
import android.content.Context
import android.graphics.*
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.OutputStream
import kotlin.math.min

/** An orthographic studio shot. No Android window, UI, passthrough feed or camera is captured. */
internal object ExhibitPhoto {
    fun render(art: Exhibit, width: Int, height: Int, transparent: Boolean): Bitmap {
        val view = ExhibitProjection(art)
        val scale = min(width*.86f/view.width, height*.84f/view.height)
        val picture = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(picture)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        if (!transparent) {
            paint.shader = LinearGradient(0f,0f,width.toFloat(),height.toFloat(),
                0xff324661.toInt(),0xff101729.toInt(),Shader.TileMode.CLAMP)
            canvas.drawPaint(paint)
            paint.shader = null
        }
        // Left in pixel coordinates so shared edges don't introduce white antialiasing seams.
        val x = view.x
        val y = view.y
        for (i in x.indices) {
            x[i] = (x[i]-view.centerX)*scale+width*.5f
            y[i] = (view.centerY-y[i])*scale+height*.5f
        }
        paint.strokeWidth = if (width>600) .72f else .49f
        paint.strokeJoin = Paint.Join.ROUND
        val path = Path()
        for (key in view.backToFront) {
            val triangle = key.toInt()
            val i = triangle*3
            paint.color = art.rgba[triangle]
            paint.style = if (paint.alpha>=248) Paint.Style.FILL_AND_STROKE else Paint.Style.FILL
            path.rewind()
            path.moveTo(x[i],y[i])
            path.lineTo(x[i+1],y[i+1])
            path.lineTo(x[i+2],y[i+2])
            path.close()
            canvas.drawPath(path,paint)
        }
        return picture
    }

    /** Reconstruct stroke order without capturing passthrough, voice, UI or the user's room feed. */
    fun timelapse(context: Context, source: Exhibit, name: String):String {
        val art=if(source.size>90000) source.scaled(90000) else source
        val w=720;val h=480
        val projection=ExhibitProjection(art)
        val scale=min(w*.86f/projection.width,h*.84f/projection.height)
        val x=projection.x;val y=projection.y
        for(i in x.indices) {
            x[i]=(x[i]-projection.centerX)*scale+w*.5f
            y[i]=(projection.centerY-y[i])*scale+h*.5f
        }
        val frame=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
        try {
            val canvas=Canvas(frame)
            val stroke=Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth=.68f;strokeJoin=Paint.Join.ROUND }
            val path=Path()
            val order=art.order()
            val pixels=IntArray(w*h)
            val frames=(art.size-art.backdrop).coerceIn(1,45)
            return StudioFiles.write(context,"${name.take(36)}-${System.currentTimeMillis()}.gif","image/gif") { stream ->
                val gif=ProgressGif(stream,w,h)
                canvas.drawColor(0xff102033.toInt())
                var drawn=0
                for(t in 1..frames) {
                    val end=art.backdrop+(art.size-art.backdrop)*t/frames
                    while(drawn<end) {
                        val tri=order[drawn++]
                        val i=tri*3
                        stroke.color=art.rgba[tri]
                        stroke.style=if(stroke.alpha>=248) Paint.Style.FILL_AND_STROKE else Paint.Style.FILL
                        path.rewind()
                        path.moveTo(x[i],y[i]);path.lineTo(x[i+1],y[i+1]);path.lineTo(x[i+2],y[i+2]);path.close()
                        canvas.drawPath(path,stroke)
                    }
                    frame.getPixels(pixels,0,w,0,0,w,h)
                    gif.frame(pixels,if(t==frames) 160 else 12)
                }
                gif.finish()
            }
        } finally { frame.recycle() }
    }

    fun preview(art: Exhibit, path: File): Bitmap = cache(render(art,336,224,false),path)

    fun cache(result: Bitmap, path: File): Bitmap {
        val temp = File(path.parentFile, path.name+".tmp")
        runCatching {
            temp.outputStream().buffered().use { check(result.compress(Bitmap.CompressFormat.PNG,100,it)) }
            check(temp.renameTo(path))
        }.onFailure { temp.delete() }
        return result
    }

    fun export(context: Context, art: Exhibit, title: String, model: Boolean, flat:(()->Bitmap)?=null): String {
        val stem = title.filter { it.isLetterOrDigit() || it in " -_" }.trim().take(28).ifEmpty { "Ink" }
        val filename = "${stem}_${System.currentTimeMillis()}." + if (model) "glb" else "png"
        val folder = if (model) Environment.DIRECTORY_DOWNLOADS else Environment.DIRECTORY_PICTURES
        fun save(stream: OutputStream) {
            if (model) {
                ExhibitGlb.write(art, stream)
            } else {
                val bmp = flat?.invoke() ?: render(art,1920,1440,true)
                try { check(bmp.compress(Bitmap.CompressFormat.PNG, 100, stream)) } finally { bmp.recycle() }
            }
        }
        if (Build.VERSION.SDK_INT >= 29) {
            val resolver = context.contentResolver
            val collection = if (model) MediaStore.Downloads.EXTERNAL_CONTENT_URI
                else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME,filename)
                put(MediaStore.MediaColumns.MIME_TYPE,if(model) "model/gltf-binary" else "image/png")
                put(MediaStore.MediaColumns.RELATIVE_PATH,"$folder/BlankCanvas")
                put(MediaStore.MediaColumns.IS_PENDING,1)
            }
            val item = checkNotNull(resolver.insert(collection, values))
            try {
                checkNotNull(resolver.openOutputStream(item)).use(::save)
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING,0)
                check(resolver.update(item,values,null,null)>0)
            } catch (failure: Throwable) {
                runCatching { resolver.delete(item,null,null) }
                throw failure
            }
            return "$folder/BlankCanvas"
        }
        val dir = checkNotNull(context.getExternalFilesDir(folder))
        val file = File(dir, filename)
        try { file.outputStream().use(::save) } catch (failure: Throwable) {
            file.delete()
            throw failure
        }
        return dir.path
    }
}
