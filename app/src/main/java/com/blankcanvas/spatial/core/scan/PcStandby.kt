package com.blankcanvas.spatial.core.scan

import java.io.File
import java.io.IOException

/** Transport state, independent of the copy displayed by the waiting panel.
 * A successful notice only announces the task. It does not acknowledge USB receipt. */
internal class PcNotice private constructor(
    val message: String,
    val code: String?,
    val announced: Boolean,
    val checking: Boolean,
) {
    companion object {
        fun preparing(message: String) = PcNotice(message, null, false, false)
        fun waiting(code: String, announced: Boolean): PcNotice {
            require(code.matches(Regex("[0-9A-Fa-f]{8}")))
            return PcNotice("", code.uppercase(), announced, false)
        }
        fun checking() = PcNotice("已收到模型 · 正在核对房间和深度", null, false, true)
    }
}

/** One local USB request, explicitly armed on a trusted PC. No directory
 * search, listener, or input path supplied by another process. Manual
 * transfer remains available if no fresh request can be claimed. */
internal class PcStandby private constructor(private val dir: File, private val token: String) {
    private fun live() = readToken(dir) == token && !File(dir, "cancel").exists()

    fun offer(code: String, digest: ByteArray): Boolean = safe(false) {
        if (!live() || !code.matches(Regex("[A-F0-9]{8}")) || digest.size != 32) return@safe false
        val temp = File(dir, "ready.tmp")
        val ready = File(dir, "ready")
        if (ready.exists() || !temp.createNewFile()) return@safe false
        val hex = digest.joinToString("") { "%02X".format(it.toInt() and 255) }
        temp.writeText("BREADY01 $token $code $hex", Charsets.US_ASCII)
        live() && !ready.exists() && temp.renameTo(ready)
    }

    /** An old coroutine must never end a later reservation. */
    fun end() {
        safe(false) { live() && File(dir, "cancel").createNewFile() }
    }

    companion object {
        private const val WINDOW_MS = 600_000L
        private val format = Regex("BWAIT001 ([0-9A-F]{32})")
        private fun readToken(dir: File): String? {
            val file = File(dir, "request")
            if (!file.isFile || file.length()!=41L || file.canonicalFile != file.absoluteFile) return null
            val data = ByteArray(42)
            var size = 0
            file.inputStream().use { stream ->
                while (size<data.size) {
                    val n = stream.read(data, size, data.size-size)
                    if (n <= 0) break
                    size += n
                }
            }
            if (size!=41) return null
            return format.matchEntire(String(data, 0, size, Charsets.US_ASCII))?.groupValues?.get(1)
        }

        private inline fun <T> safe(fallback: T, action: () -> T): T = try {
            action()
        } catch (_: IOException) { fallback }
          catch (_: SecurityException) { fallback }

        // External storage can be unavailable before a standby request can
        // even be read. A missing folder selects the ordinary on-device solve.
        fun folder(externalRoot: () -> File?): File? = try {
            externalRoot()?.let { File(it, "PcRebuild") }
        } catch (cancel: java.util.concurrent.CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }

        fun claim(folder: File, clickedAt: Long = System.currentTimeMillis()): PcStandby? = safe<PcStandby?>(null) {
            val dir=File(folder.canonicalFile, "standby-v1")
            if (!dir.isDirectory || dir.canonicalFile != dir.absoluteFile) return@safe null
            val token=readToken(dir) ?: return@safe null
            val age=clickedAt - File(dir, "request").lastModified()
            if (age !in 0L..WINDOW_MS) return@safe null
            val pending=PcStandby(dir,token)
            if (!pending.live()) return@safe null
            if (!File(dir, "claimed").createNewFile() || File(dir, "ready").exists() ||
                File(dir, "ready.tmp").exists() || !pending.live()) {
                pending.end()
                return@safe null
            }
            pending
        }
    }
}
