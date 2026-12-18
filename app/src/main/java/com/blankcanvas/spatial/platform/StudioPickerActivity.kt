package com.blankcanvas.spatial.platform

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.blankcanvas.spatial.core.BlankCanvasCoordinator as Studio

/** Deliberately opened by the artist. No storage permission and no permanent URI grant. */
class StudioPickerActivity: Activity() {
    private val request get()=intent.getLongExtra("request",0L)
    private val kind get()=intent.getIntExtra("kind",0)
    private val board get()=intent.getIntExtra("slot",0)
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        if(savedInstanceState!=null) return
        val pick=Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type=if(kind==1) "*/*" else "image/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(pick,71)
        } catch(e:Exception) {
            Studio.pickerUnavailable(request)
            finish()
        }
    }
    @Suppress("DEPRECATION","OVERRIDE_DEPRECATION")
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        val source=data?.data
        if(requestCode==71 && resultCode==RESULT_OK && source?.scheme=="content") {
            Studio.receiveDocument(kind,board,{ contentResolver.openInputStream(source) },request=request) { finish() }
        } else {
            if (kind==1) Studio.projectImports.finish(request,
                problem=com.blankcanvas.spatial.core.paint.ProjectImports.Problem.CANCELLED)
            finish()
        }
    }
}
