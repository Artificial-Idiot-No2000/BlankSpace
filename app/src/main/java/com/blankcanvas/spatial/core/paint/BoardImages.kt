package com.blankcanvas.spatial.core.paint

import android.content.*
import android.graphics.*
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.blankcanvas.spatial.core.mesh.Vec3f
import java.io.*
import java.security.MessageDigest
import kotlin.math.*

/** Drawings and images are only exposed via explicit import / export actions. */
internal object StudioFiles {
    fun inboxPath(packageName: String) = "Android/data/$packageName/files/Import"

    fun missingFileHint(packageName: String, fromInbox: Boolean, project: Boolean): String {
        if (!fromInbox) return "文件无法读取，请重新选择"
        val format = if (project) ".bcp 工程" else "图片"
        return "请先将$format 放入 · " + inboxPath(packageName)
    }

    fun inbox(context:Context)=File(context.getExternalFilesDir(null) ?: context.filesDir,"Import").apply { mkdirs() }

    fun write(context:Context, name:String, mime:String, output:(OutputStream)->Unit):String {
        val image=mime.startsWith("image/")
        val folder=if(image) Environment.DIRECTORY_PICTURES else Environment.DIRECTORY_DOWNLOADS
        val filename=name.replace(Regex("[^\\p{L}\\p{N}._ -]"),"_").takeLast(100)
        if(Build.VERSION.SDK_INT<29) {
            val dir=checkNotNull(context.getExternalFilesDir(folder))
            val file=File(dir,filename)
            try { file.outputStream().buffered().use(output) } catch(t:Throwable){ file.delete();throw t }
            return dir.path
        }
        val resolver=context.contentResolver
        val values=ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME,filename)
            put(MediaStore.MediaColumns.MIME_TYPE,mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH,"$folder/BlankCanvas")
            put(MediaStore.MediaColumns.IS_PENDING,1)
        }
        val uri=checkNotNull(resolver.insert(if(image) MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            else MediaStore.Downloads.EXTERNAL_CONTENT_URI,values))
        try {
            checkNotNull(resolver.openOutputStream(uri)).buffered().use(output)
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING,0)
            check(resolver.update(uri,values,null,null)>0)
        } catch(t:Throwable) {
            runCatching { resolver.delete(uri,null,null) }
            throw t
        }
        return "$folder/BlankCanvas"
    }

    fun transfer(input:InputStream,out:OutputStream,maxBytes:Long) {
        val bytes=ByteArray(32768)
        var size=0L
        while(true) {
            val n=input.read(bytes)
            if(n<0) break
            size+=n
            require(size<=maxBytes && n>0)
            out.write(bytes,0,n)
        }
        require(size>0L)
    }
}

internal object BoardImages {
    fun folder(context:Context)=File(context.filesDir,"board-images").apply { mkdirs() }
    fun digest(file:File):String {
        val sha=MessageDigest.getInstance("SHA-256")
        val buffer=ByteArray(32768)
        file.inputStream().use { input ->
            while(true) {
                val n=input.read(buffer)
                if(n<0) break
                sha.update(buffer,0,n)
            }
        }
        return sha.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    fun store(context:Context,input:InputStream):Pair<String,Float> {
        val raw=File.createTempFile("pending",".image",context.cacheDir)
        try {
            raw.outputStream().use { StudioFiles.transfer(input,it,32L*1024*1024) }
            val bitmap=read(raw,1536) ?: error("Cannot read image")
            try {
                val ratio=(bitmap.width.toFloat()/bitmap.height).coerceIn(.42f,2.4f)
                return save(context,bitmap) to ratio
            } finally { bitmap.recycle() }
        } finally { raw.delete() }
    }

    fun save(context:Context,bmp:Bitmap):String {
        val dir=folder(context)
        val tmp=File.createTempFile("paper",".tmp",dir)
        try {
            tmp.outputStream().buffered().use { check(bmp.compress(Bitmap.CompressFormat.PNG,100,it)) }
            val key=digest(tmp)
            val dest=File(dir,key)
            check(dest.exists() || tmp.renameTo(dest))
            return key
        } finally { tmp.delete() }
    }

    private fun read(file:File,size:Int):Bitmap? {
        if(!file.isFile) return null
        val opts=BitmapFactory.Options().apply { inJustDecodeBounds=true }
        BitmapFactory.decodeFile(file.path,opts)
        if(opts.outWidth !in 1..16000 || opts.outHeight !in 1..16000) return null
        var sample=1
        while(max(opts.outWidth,opts.outHeight)/sample>size) sample*=2
        return BitmapFactory.decodeFile(file.path,BitmapFactory.Options().apply { inSampleSize=sample })
    }

    private fun background(directory:File,b:ArtBoard,canvas:Canvas,limit:Int=2048) {
        if(b.ground==Ground.GLASS) return
        canvas.drawColor(if(b.ground==Ground.TINT) b.tint else 0xFFFFFEFA.toInt())
        if(b.ground==Ground.PHOTO) {
            val bmp=read(File(directory,b.image),limit) ?: error("画板图片缺失")
            try {
                val w=canvas.width.toFloat();val h=canvas.height.toFloat()
                val scale=min(w/bmp.width,h/bmp.height)
                val x=(w-bmp.width*scale)*.5f;val y=(h-bmp.height*scale)*.5f
                canvas.drawBitmap(bmp,null,RectF(x,y,w-x,h-y),Paint(Paint.FILTER_BITMAP_FLAG))
            } finally { bmp.recycle() }
        }
    }

    fun texture(context:Context,b:ArtBoard):Bitmap {
        val w=if(b.ground==Ground.PHOTO) 1280 else 320
        val img=Bitmap.createBitmap(min(w,(w*b.ratio).roundToInt()),min(w,(w/b.ratio).roundToInt()),Bitmap.Config.ARGB_8888)
        val c=Canvas(img)
        // The document can still be edited if the external image was removed. Never
        // silently create a replacement PNG for a missing asset on explicit export.
        try { background(folder(context),b,c) } catch (_: IllegalStateException) { c.drawColor(0xffe3e8ed.toInt()) }
        if (b.pane) return img
        val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color=if(b.reference) 0xFFFDC47B.toInt() else 0xFF48637B.toInt()
            style=Paint.Style.STROKE
            strokeWidth=w*.010f
        }
        c.drawRect(0f,0f,img.width.toFloat(),img.height.toFloat(),paint)
        paint.color=if(b.reference) 0xFFFDC47B.toInt() else 0xFF37E7C3.toInt()
        paint.strokeWidth=w*.014f
        c.drawLine(.33f*img.width,0f,.67f*img.width,0f,paint)
        return img
    }

    fun backdrop(directory:File,b:ArtBoard,count:Int):BoardBackdrop {
        if(b.ground!=Ground.PHOTO) return BoardBackdrop(b)
        val edge=when(count) { 1->104; 2->76; else->60 }
        val w=min(edge,(edge*b.ratio).roundToInt())
        val h=min(edge,(edge/b.ratio).roundToInt())
        val bitmap=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
        try {
            background(directory,b,Canvas(bitmap),512)
            val colors=IntArray(w*h)
            bitmap.getPixels(colors,0,w,0,0,w,h)
            return BoardBackdrop(b,w,h,colors)
        } finally { bitmap.recycle() }
    }

    /** Both the gallery thumbnail and the single-board PNG use the actual canvas coordinates. */
    fun render(directory:File,b:ArtBoard,ink:SurfacePaintSnapshot,edge:Int):Bitmap {
        val w=min(edge,(edge*b.ratio).roundToInt())
        val h=min(edge,(edge/b.ratio).roundToInt())
        val bitmap=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
        try {
            val c=Canvas(bitmap)
            background(directory,b,c,max(512,edge))
            val path=Path()
            val paint=Paint(Paint.ANTI_ALIAS_FLAG)
            for(layer in 0..2) {
                if(ink.visibleLayers and (1 shl layer)==0) continue
                for(i in ink.triangleArgb.indices) {
                    val code=ink.attributes.getOrElse(i) { 0 }
                    if(code ushr 30!=b.id || code and 3!=layer) continue
                    path.rewind()
                    for(j in 0..2) {
                        val at=i*9+j*3
                        val v=ink.triangleCoords
                        val p=Vec3f(v[at],v[at+1],v[at+2])
                        val x=b.u(p)*w;val y=b.v(p)*h
                        if(j==0) path.moveTo(x,y) else path.lineTo(x,y)
                    }
                    path.close()
                    paint.color=ink.triangleArgb[i]
                    c.drawPath(path,paint)
                }
            }
            return bitmap
        } catch(e: Throwable) { bitmap.recycle(); throw e }
    }

    fun export(context:Context,b:ArtBoard,ink:SurfacePaintSnapshot):String {
        val bitmap=render(folder(context),b,ink,3072)
        try {
            return StudioFiles.write(context,"画板${b.id}-${System.currentTimeMillis()}.png","image/png") {
                check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))
            }
        } finally { bitmap.recycle() }
    }
}
