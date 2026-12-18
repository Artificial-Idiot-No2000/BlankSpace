package com.blankcanvas.spatial.core.paint

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.UUID

/** Captured on the scene thread. Shared ink pages become contiguous only on the IO worker. */
internal class PendingWork(val header: PaintSnapshot, val ink: SurfaceState) {
    fun resolve() = header.copy(surfacePaint = ink.asSnapshot())
}

internal enum class SavePhase { CLEAN, QUEUED, WRITING, SAVED, FAILED }

internal data class SaveStatus(
    val phase: SavePhase = SavePhase.CLEAN, val whenMs: Long = 0L, val draft: Boolean = true,
) {
    val writing get() = phase == SavePhase.QUEUED || phase == SavePhase.WRITING

    fun label(): String {
        val time = if (whenMs == 0L) "" else " " + java.text.SimpleDateFormat("HH:mm:ss",
            java.util.Locale.getDefault()).format(java.util.Date(whenMs))
        return when (phase) {
            SavePhase.CLEAN -> ""
            SavePhase.QUEUED -> "等待自动保存"
            SavePhase.WRITING -> if (draft) "草稿写入中…" else "作品写入中…"
            SavePhase.SAVED -> (if (draft) "草稿已保存" else "作品已保存")+time
            SavePhase.FAILED -> "保存失败 · 点此重试"
        }
    }
}

internal class WorkLibrary(
    private val scope: CoroutineScope, // serial IO dispatcher
    private val main: CoroutineScope,
    private val notify: (String) -> Unit,
) {
    var storage: PaintSnapshotStorage? = null
        private set
    val discarded=MutableStateFlow<List<WorkCard>>(emptyList())
    val cards = MutableStateFlow<List<WorkCard>>(emptyList())
    val busy = MutableStateFlow(false)
    val lastDraft = MutableStateFlow<WorkCard?>(null)
    var roomKey = ""
        private set
    private data class Revision(val number: Long, val work: PendingWork)
    private var sequence = 0L
    private var pending: Revision? = null
    private var retry: (() -> Unit)? = null
    private var afterWrite: (() -> Unit)? = null
    // Read and compare on the scene thread. Disk operations outlive a pause, scene changes do not.
    private var sceneGeneration = 0L
    val saveStatus = MutableStateFlow(SaveStatus())

    fun retrySave() {
        if (!busy.value && saveStatus.value.phase==SavePhase.FAILED) retry?.invoke()
    }

    /**
     * Main thread only. A room change or replacement must not invalidate a write in flight.
     * A later edit cancels the request. Retrying a failed write only saves, never navigates.
     */
    fun afterSaved(action: () -> Unit) {
        if (busy.value) {
            notify("正在处理作品，请稍后再试")
            return
        }
        flush()
        when (saveStatus.value.phase) {
            SavePhase.CLEAN, SavePhase.SAVED -> action()
            SavePhase.FAILED -> notify("已保留画布，请在历史页重试保存")
            SavePhase.QUEUED, SavePhase.WRITING -> {
                busy.value = true
                afterWrite = action
                notify("正在保存，完成后继续…")
            }
        }
    }

    fun cancelPendingAction() {
        sceneGeneration++
        takePendingAction()
    }

    private fun takePendingAction(): (() -> Unit)? {
        val action = afterWrite ?: return null
        afterWrite = null
        busy.value = false
        return action
    }

    private fun clearStatus() {
        cancelPendingAction()
        sequence++
        retry = null
        saveStatus.value = SaveStatus()
    }
    private var timer: Job? = null
    private var draftId = freshId("auto")
    private var recoveryOffered = true
    private val waiting = java.util.concurrent.ConcurrentHashMap<String, Revision>()

    private var images:java.io.File?=null

    fun open(store: PaintSnapshotStorage,context:android.content.Context?=null) {
        images=context?.let { java.io.File(it.filesDir,"board-images") }
        storage = store
        scope.launch {
            val visible = runCatching { store.listCards() }.getOrDefault(emptyList())
            cards.value = visible
            discarded.value=runCatching { store.trash() }.getOrDefault(emptyList())
            main.launch { refreshRecovery() }
        }
    }

    private fun refreshRecovery() {
        if (recoveryOffered && roomKey.isNotEmpty()) {
            lastDraft.value = cards.value.firstOrNull { it.draft && it.roomKey == roomKey && it.id != draftId }
        }
    }

    fun dismissRecovery() {
        recoveryOffered = false
        lastDraft.value = null
    }

    fun enterRoom(key: String) {
        flush()
        clearStatus()
        roomKey = key
        draftId = freshId("auto")
        recoveryOffered = key.isNotBlank()
        lastDraft.value = null
        refreshRecovery()
    }

    /** Opening a saved revision is not an edit. Start a new draft only on the next change. */
    fun beginLoadedWork() {
        flush()
        clearStatus()
        draftId = freshId("auto")
        dismissRecovery()
    }

    /** A blank canvas has no autosave of its own. Keep the last non-empty draft recoverable. */
    fun emptyCanvas() {
        flush()
        if (afterWrite != null) {
            cancelPendingAction()
            notify("画布已变化，操作已取消")
        }
        if (saveStatus.value.phase == SavePhase.SAVED) clearStatus()
        draftId = freshId("auto")
    }

    fun queue(work: PendingWork) {
        if (roomKey.isEmpty() || work.header.roomKey != roomKey) return
        if (afterWrite != null) {
            cancelPendingAction()
            notify("画布已变化，操作已取消")
        }
        dismissRecovery()
        retry = null
        pending = Revision(++sequence,work)
        saveStatus.value = saveStatus.value.copy(phase=SavePhase.QUEUED,draft=true)
        // Deadline starts with the first edit, so continuous painting cannot starve autosave.
        if (timer == null) timer = main.launch {
            delay(900L)
            timer = null
            flush()
        }
    }

    fun flush() {
        timer?.cancel()
        timer = null
        val work = pending ?: return
        pending = null
        writeDraft(draftId, work)
    }

    private fun writeDraft(id: String, work: Revision) {
        // Keep at most one waiting revision per room, including on a slow or nearly full disk.
        if (waiting.put(id,work) != null) return
        scope.launch {
            val next = waiting.remove(id) ?: return@launch
            main.launch {
                if (next.number == sequence) saveStatus.value = saveStatus.value.copy(phase=SavePhase.WRITING)
            }
            runCatching {
                val saved = next.work.resolve().copy(id = id)
                val store = checkNotNull(storage)
                val card = store.save(saved)
                publish(card)
                val written = System.currentTimeMillis()
                main.launch {
                    if (next.number == sequence) {
                        saveStatus.value = if (id == draftId) SaveStatus(SavePhase.SAVED, written) else SaveStatus()
                        takePendingAction()?.invoke()
                    }
                }
                val old = cards.value.filter { it.draft && it.roomKey == card.roomKey && !it.favorite }.drop(3)
                for (c in old) {
                    if (runCatching { store.delete(c.id) }.getOrDefault(false)) cards.value = cards.value.filterNot { it.id == c.id }
                }
                // A preceding visit can finish writing after the same room was reopened.
                main.launch {
                    if (id != draftId && roomKey == card.roomKey) refreshRecovery()
                }
            }.onFailure {
                main.launch {
                    if (next.number == sequence) {
                        cancelPendingAction()
                        saveStatus.value = saveStatus.value.copy(phase=SavePhase.FAILED)
                        retry = {
                            retry = null
                            saveStatus.value = SaveStatus(SavePhase.WRITING)
                            writeDraft(id, Revision(++sequence, next.work))
                        }
                        notify("自动保存失败，已保留画布。请检查存储空间后重试")
                    }
                }
            }
        }
    }

    fun save(work: PendingWork, current: Boolean = true, onSaved: () -> Unit = {}): Boolean {
        if (storage == null || busy.value) return false
        busy.value = true
        val scene = sceneGeneration
        val ticket = if(current) ++sequence else -1L
        if (current) {
            retry=null
            saveStatus.value=saveStatus.value.copy(phase=SavePhase.WRITING,draft=false)
        }
        notify("正在保存作品…")
        scope.launch {
            val result = runCatching { checkNotNull(storage).save(work.resolve()).also(::publish) }
            main.launch {
                busy.value = false
                result.onSuccess {
                    if (ticket == sequence) saveStatus.value=SaveStatus(SavePhase.SAVED,System.currentTimeMillis(),false)
                    notify("作品已保存 · ${it.title}")
                    if (scene == sceneGeneration && (!current || ticket == sequence)) onSaved()
                }.onFailure {
                    if (ticket==sequence) {
                        saveStatus.value=saveStatus.value.copy(phase=SavePhase.FAILED)
                        retry={ save(work, true); Unit }
                    }
                    notify("保存失败，请检查可用空间")
                }
            }
        }
        return true
    }

    fun read(card: WorkCard, forCanvas: Boolean = true, done: (PaintSnapshot) -> Unit) {
        if (busy.value) return
        busy.value = true
        val scene = sceneGeneration
        scope.launch {
            val result = runCatching { checkNotNull(storage).load(card.id) }
            main.launch {
                busy.value = false
                if (!forCanvas || scene == sceneGeneration) {
                    result.onSuccess(done).onFailure { notify("作品读取失败，已保留当前画布") }
                }
            }
        }
    }

    fun delete(card: WorkCard) {
        if (busy.value) return
        // Never move the on-disk predecessor to the bin and drop the latest edits in memory.
        if (draftId == card.id) afterSaved { recycle(card) } else recycle(card)
    }

    private fun recycle(card: WorkCard) {
        busy.value = true
        val current = draftId == card.id
        val before = sequence
        if (current) draftId = freshId("auto")
        scope.launch {
            val moved = runCatching { checkNotNull(storage).recycle(card.id) }.getOrNull()
            if (moved != null) {
                cards.value = cards.value.filterNot { it.id == card.id }
                discarded.value = listOf(moved) + discarded.value.filterNot { it.id == moved.id }
            }
            main.launch {
                busy.value = false
                if (current && before == sequence) {
                    if (moved != null) clearStatus() else draftId = card.id
                }
                if (lastDraft.value?.id == card.id && moved != null) lastDraft.value = null
                notify(if (moved != null) "已移入回收站" else "删除失败，请重试")
            }
        }
    }

    fun retrieve(card: WorkCard, permanent:Boolean=false) {
        if(busy.value || discarded.value.none { it.id==card.id }) return
        busy.value=true
        scope.launch {
            val result=runCatching {
                val store=checkNotNull(storage)
                if(permanent) check(store.purge(card.id)) else publish(store.recover(card.id))
                discarded.value=store.trash()
            }
            main.launch {
                busy.value=false
                notify(if(result.isFailure) "处理失败，请重试" else if(permanent) "已永久删除" else "已恢复到作品库")
            }
        }
    }

    fun portable(
        card: WorkCard, room: RoomSource, context: android.content.Context, animated: Boolean,
        onExport: (String) -> Unit,
    ) {
        if(busy.value) return
        busy.value=true
        scope.launch {
            val result=runCatching {
                val s=checkNotNull(storage).load(card.id)
                if(animated) {
                    require(s.chunks.isEmpty() || room.key==s.roomKey)
                    ExhibitPhoto.timelapse(context,checkNotNull(artwork(s,room,local=false)),card.title)
                } else StudioFiles.write(context,"${card.title.take(32)}-${System.currentTimeMillis()}.bcp","application/octet-stream") {
                    ProjectBundle.write(s,BoardImages.folder(context),context.cacheDir,it)
                }
            }
            main.launch {
                busy.value=false
                result.onSuccess { path ->
                    onExport(path)
                    notify(if (animated) "已导出 GIF 动图" else "已导出可编辑工程")
                }.onFailure {
                    notify(if (animated) "需要同一房间的可见笔迹和足够空间" else "工程导出失败，请检查图片和存储空间")
                }
            }
        }
    }

    fun revise(card: WorkCard, name: String? = null, favorite: Boolean? = null, copy: Boolean = false) {
        read(card, forCanvas = false) { snap ->
            // The active autosave remains mutable. A renamed or starred draft must become a durable work.
            val preserve = copy || card.draft
            val text = name?.trim()?.take(36)?.takeIf { it.isNotEmpty() }
                ?: if (copy) snap.title.take(31)+" · 副本" else snap.title
            val edited = snap.copy(
                id = if (preserve) freshId() else snap.id,
                setup = if(preserve) snap.setup.copy(family="") else snap.setup,
                title = text,
                timestampMs = if (preserve) System.currentTimeMillis() else snap.timestampMs,
                favorite = favorite ?: (snap.favorite && !copy)
            )
            save(PendingWork(edited,edited.surfacePaint),current=false) {
                if (preserve) notify(if (card.draft) "已从草稿另存为作品" else "已保存副本")
            }
        }
    }

    private fun artwork(snap: PaintSnapshot, room: RoomSource, local:Boolean=true, playback:Boolean=false): Exhibit? {
        val resolved = room.resolve(snap)
        val boards=ArtBoard.decode(snap.setup.boards).filter { local || !it.reference }
        val fields=boards.map { b -> images?.let { BoardImages.backdrop(it,b,boards.size) } ?: BoardBackdrop(b) }
        return Exhibit.build(resolved ?: snap, if (resolved != null) room.chunks else emptyMap(),fields,playback)
    }

    suspend fun thumbnail(card: WorkCard, room: RoomSource): android.graphics.Bitmap? {
        // Use the same serial worker as deletion so a discarded work can't leave a stale preview.
        val task = scope.async {
            runCatching {
                val store = checkNotNull(storage)
                val path = store.preview(card.id)
                if (path.exists()) {
                    android.graphics.BitmapFactory.decodeFile(path.absolutePath)?.let { return@runCatching it }
                }
                ensureActive()
                val snap = store.load(card.id)
                if (snap.timestampMs!=card.timestampMs) return@runCatching null
                val flat=BoardBackdrop.single(snap)
                val dir=images
                if(dir!=null && flat!=null)
                    return@runCatching ExhibitPhoto.cache(BoardImages.render(dir,flat,snap.surfacePaint,336),path)
                val art = artwork(snap,room) ?: return@runCatching null
                ensureActive()
                if (snap.chunks.isNotEmpty() && !room.matches(snap))
                    ExhibitPhoto.render(art,336,224,false)
                else ExhibitPhoto.preview(art,path)
            }.getOrNull()
        }
        return try { task.await() } finally { task.cancel() }
    }

    fun present(card: WorkCard, room: RoomSource, context: android.content.Context, exportModel: Boolean?,
                show: (Exhibit) -> Unit) {
        if (busy.value) return
        busy.value = true
        val scene = sceneGeneration
        notify(if (exportModel==null) "正在准备立体作品…" else "正在导出…")
        scope.launch {
            var message = "无法读取作品"
            var view: Exhibit? = null
            runCatching {
                val snap = checkNotNull(storage).load(card.id)
                val missing = snap.chunks.isNotEmpty() && !room.matches(snap)
                if (missing && exportModel != null) {
                    message = "作品含有房间底色，请在原房间导出"
                    return@runCatching
                }
                val art = artwork(snap,room,local=exportModel==null,playback=exportModel==null)
                if (art == null) {
                    message = if (missing) "请回到原房间查看底色" else "没有可见笔迹"
                } else if (exportModel!=null) {
                    val board=if(!exportModel) BoardBackdrop.single(snap)?.takeUnless { it.reference } else null
                    val folder = ExhibitPhoto.export(context,art,card.title,exportModel,
                        board?.let { b -> { BoardImages.render(BoardImages.folder(context),b,snap.surfacePaint,3072) } })
                    message = "已导出到 $folder"
                } else {
                    view = art.scaled(131072)
                    message = when {
                        missing -> "不同房间，仅展示创作笔迹"
                        art.size>131072 -> "笔迹已简化预览 · 导出时保留全部笔迹"
                        else -> "拖动旋转 · 可播放笔迹或放大参观"
                    }
                }
            }.onFailure { if (exportModel!=null) message = "导出失败，请检查可用空间" }
            main.launch {
                busy.value = false
                if (exportModel != null || scene == sceneGeneration) {
                    notify(message)
                    view?.let(show)
                }
            }
        }
    }

    fun arrange(cards:List<WorkCard>,room: RoomSource,move:Boolean,done:(Exhibit)->Unit) {
        if(busy.value || cards.isEmpty() || cards.size>3) return
        busy.value=true
        val scene = sceneGeneration
        scope.launch {
            val result=runCatching {
                val works=cards.mapNotNull { card ->
                    val snap=checkNotNull(storage).load(card.id)
                    val art=if(move) Exhibit.build(snap.copy(chunks=emptyList())) else artwork(snap,room)
                    if(art!=null && !move && art.size>34000) art.scaled(34000) else art
                }
                require(works.size==cards.size)
                if(move) works.single() else StudioSalon.compose(works)
            }
            main.launch {
                busy.value=false
                if (scene == sceneGeneration) {
                    result.onSuccess(done).onFailure { notify("所选作品缺少可见笔迹或需要原房间") }
                }
            }
        }
    }
    /** A bundled example is copied to the library only on request. Never
     * activate it, touch the draft, or attach it to another work's history. */
    fun addSailboat(cache: java.io.File, open: () -> java.io.InputStream, onAdded: (String) -> Unit) {
        if (busy.value) return
        busy.value = true
        scope.launch {
            val result = runCatching {
                // This project's archive contains just work.bcs, with no reference images.
                val copy = open().use { ProjectBundle.read(it, cache, cache, freshId("sail")) }
                require(copy.chunks.isEmpty() && copy.surfacePaint.triangleCount > 0)
                accept(copy.copy(title = "星河帆船"))
                copy.id
            }
            main.launch {
                busy.value = false
                result.onSuccess { id ->
                    onAdded(id)
                    notify("已新建「星河帆船」，原画未更改")
                }.onFailure { notify("示例未能保存，请检查存储空间") }
            }
        }
    }

    fun accept(snapshot:PaintSnapshot) {
        publish(checkNotNull(storage).save(snapshot))
    }

    private fun publish(card: WorkCard) {
        cards.value = (listOf(card) + cards.value.filterNot { it.id == card.id }).sortedByDescending { it.timestampMs }
    }

    companion object {
        const val SAILBOAT = "examples/Seaside-Sailboat.bcp"
        const val SAILBOAT_IMAGE = "examples/Seaside-Sailboat.png"
        fun revision(family:String)=if(family.matches(Regex("[A-Za-z0-9_-]{1,96}"))) family+"__"+UUID.randomUUID() else freshId()
        fun freshId(prefix: String = "snap") = "${prefix}_${UUID.randomUUID()}"
    }
}
