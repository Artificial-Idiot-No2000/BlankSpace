package com.blankcanvas.spatial.core.paint

import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Only the request started on this page may open a newly saved copy.
 * Never hold a window or a content URI across the Android document picker. */
internal class ProjectImports {
    enum class Problem(val message: String) {
        EMPTY("未找到 .bcp 工程，放入后可重试"),
        FOLDER("目录不可用，请改用文件选择"),
        UNREADABLE("文件无法读取，请重新选择"),
        BAD_FILE("请检查工程文件或存储空间"),
        NO_PICKER("系统无文件选择器，请从下方读取"),
        CANCELLED("已取消选择，可重新选择文件"),
        BUSY("作品库正忙，请稍后重试")
    }

    data class Receipt(val request: Long, val added: String? = null, val problem: Problem? = null) {
        fun forRequest(id: Long) = takeIf { id != 0L && request == id }
        val pending get() = request != 0L && added == null && problem == null
    }

    private val result = MutableStateFlow(Receipt(0L))
    val latest = result.asStateFlow()

    // All request transitions and the gallery selection run on the main thread.
    fun begin(): Long {
        val next = result.value.request + 1
        result.value = Receipt(next)
        return next
    }

    fun waiting(request: Long) = result.value.forRequest(request)?.pending == true

    fun finish(request: Long, added: String? = null, problem: Problem? = null): Boolean {
        if (!waiting(request)) return false
        require((added == null) != (problem == null) && (added == null || added.isNotBlank()))
        result.value = Receipt(request, added, problem)
        return true
    }

    companion object {
        class FolderUnavailable : IOException()

        /** The folder advertised in the gallery is external, never a private fallback. */
        fun folder(external: File?): File {
            val dir = File(external ?: throw FolderUnavailable(), "Import")
            if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) throw FolderUnavailable()
            return dir
        }

        fun newest(external: File?): File? {
            val files = folder(external).listFiles() ?: throw FolderUnavailable()
            return files.asSequence().filter { it.isFile && it.extension.equals("bcp", true) }
                .maxWithOrNull(compareBy<File> { it.lastModified() }.thenBy { it.name })
        }

        fun failure(cause: Throwable, fromInbox: Boolean): Problem = when (cause) {
            is FolderUnavailable -> Problem.FOLDER
            is SecurityException -> if (fromInbox) Problem.FOLDER else Problem.UNREADABLE
            is FileNotFoundException -> if (fromInbox) Problem.EMPTY else Problem.UNREADABLE
            else -> Problem.BAD_FILE
        }
    }
}
