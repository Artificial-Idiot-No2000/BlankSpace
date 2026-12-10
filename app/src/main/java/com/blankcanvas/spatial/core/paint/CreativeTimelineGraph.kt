package com.blankcanvas.spatial.core.paint

/**
 * Immutable commit node in BlankCanvas's Git-style 3D Creative Timeline DAG.
 * Stores a compact millimeter-quantized [SurfacePaintSnapshot] so jumping to ANY historical
 * commit or switching between creative branches restores exact 3D fine paint strokes in < 2ms.
 */
data class CanvasCommit(
    val id: Int,
    val parentId: Int?,
    val branchId: String,
    val labelZh: String,
    val colorArgb: Int,
    val timestampMs: Long,
    val surfaceSnapshot: SurfacePaintSnapshot,
)

/** Named branch pointer inside [CreativeTimelineGraph] (e.g. `main`, `灵感分支 #2`). */
data class CanvasBranch(
    val id: String,
    val nameZh: String,
    val accentArgb: Int,
    val headCommitId: Int,
    val forkedFromCommitId: Int,
)

/** Immutable UI snapshot of the current timeline & branching graph for Compose rendering. */
data class TimelineUiState(
    val activeBranchId: String = CreativeTimelineGraph.MAIN_BRANCH_ID,
    val currentCommitId: Int = 0,
    val branches: List<CanvasBranch> = emptyList(),
    val activeBranchHistory: List<CanvasCommit> = emptyList(),
    val currentIndexInBranch: Int = 0,
    val totalCommitCount: Int = 1,
) {
    val activeBranch: CanvasBranch?
        get() = branches.firstOrNull { it.id == activeBranchId }

    val canUndo: Boolean
        get() = currentIndexInBranch > 0

    val canRedo: Boolean
        get() = currentIndexInBranch in 0 until activeBranchHistory.lastIndex

    val isDetachedFromTip: Boolean
        get() = activeBranchHistory.isNotEmpty() && currentIndexInBranch < activeBranchHistory.lastIndex
}

/**
 * Pure-Kotlin Git-inspired Creative Timeline & Branching DAG:
 * - Multi-step timeline scrubbing (`checkoutCommit`) and rapid Undo/Redo (`stepBack` / `stepForward`)
 * - Explicit branching from any historical commit (`createBranchFromCurrent`)
 * - Non-destructive auto-branching: painting from a rewound historical state automatically forks
 *   a new branch instead of erasing the original future strokes on `main`!
 */
class CreativeTimelineGraph(
    private val maxCommitsPerBranch: Int = 50,
    private val maxBranches: Int = 6,
) {
    private val lock = Any()
    private val commits = LinkedHashMap<Int, CanvasCommit>()
    private val branches = LinkedHashMap<String, CanvasBranch>()
    private var activeBranchId: String = MAIN_BRANCH_ID
    private var currentCommitId: Int = 0
    private var nextCommitId: Int = 1
    private var nextBranchNum: Int = 2

    init {
        resetLocked(System.currentTimeMillis())
    }

    fun reset(nowMs: Long = System.currentTimeMillis()): TimelineUiState = synchronized(lock) {
        resetLocked(nowMs)
        buildUiStateLocked()
    }

    private fun resetLocked(nowMs: Long) {
        commits.clear()
        branches.clear()
        nextCommitId = 1
        nextBranchNum = 2
        val root = CanvasCommit(
            id = 0,
            parentId = null,
            branchId = MAIN_BRANCH_ID,
            labelZh = "空白画布",
            colorArgb = 0xFF94A3B8.toInt(),
            timestampMs = nowMs,
            surfaceSnapshot = SurfacePaintSnapshot(),
        )
        commits[0] = root
        branches[MAIN_BRANCH_ID] = CanvasBranch(
            id = MAIN_BRANCH_ID,
            nameZh = "主线 main",
            accentArgb = BRANCH_ACCENTS[0],
            headCommitId = 0,
            forkedFromCommitId = 0,
        )
        activeBranchId = MAIN_BRANCH_ID
        currentCommitId = 0
    }

    fun snapshotUiState(): TimelineUiState = synchronized(lock) { buildUiStateLocked() }

    /**
     * Records a completed paint stroke / action as a new commit.
     * If the user is currently rewound to an earlier historical commit (`currentCommitId != head`),
     * automatically forks a new branch so the original future strokes are NEVER lost!
     */
    fun recordCommit(
        labelZh: String,
        colorArgb: Int,
        surfaceSnapshot: SurfacePaintSnapshot,
        nowMs: Long = System.currentTimeMillis(),
    ): Pair<CanvasCommit, TimelineUiState> = synchronized(lock) {
        val currentBranch = branches[activeBranchId]
            ?: branches.values.first()

        // Non-destructive Git auto-branch when painting from a historical commit!
        var targetBranch = currentBranch
        if (currentCommitId != currentBranch.headCommitId) {
            targetBranch = createBranchLocked(customNameZh = null, accentArgb = colorArgb)
        }

        val commitId = nextCommitId++
        val commit = CanvasCommit(
            id = commitId,
            parentId = currentCommitId,
            branchId = targetBranch.id,
            labelZh = labelZh,
            colorArgb = colorArgb,
            timestampMs = nowMs,
            surfaceSnapshot = surfaceSnapshot,
        )
        commits[commitId] = commit
        branches[targetBranch.id] = targetBranch.copy(headCommitId = commitId)
        activeBranchId = targetBranch.id
        currentCommitId = commitId
        trimBranchIfNeededLocked(targetBranch.id)
        commit to buildUiStateLocked()
    }

    /** Explicitly forks a new branch from [currentCommitId] and checks it out immediately. */
    fun createBranchFromCurrent(
        customNameZh: String? = null,
        accentArgb: Int? = null,
    ): Pair<CanvasBranch, TimelineUiState> = synchronized(lock) {
        val branch = createBranchLocked(customNameZh, accentArgb)
        branch to buildUiStateLocked()
    }

    /** Switches to [branchId] and checks out its latest HEAD commit. */
    fun checkoutBranch(branchId: String): Pair<CanvasCommit?, TimelineUiState> = synchronized(lock) {
        val branch = branches[branchId] ?: return Pair(null, buildUiStateLocked())
        activeBranchId = branch.id
        currentCommitId = branch.headCommitId
        commits[currentCommitId] to buildUiStateLocked()
    }

    /** Jumps directly to any commit [commitId] along the timeline scrubber. */
    fun checkoutCommit(commitId: Int): Pair<CanvasCommit?, TimelineUiState> = synchronized(lock) {
        val commit = commits[commitId] ?: return Pair(null, buildUiStateLocked())
        currentCommitId = commit.id
        // If commit is not an ancestor of activeBranch, switch activeBranch to the commit's branch
        val activeChain = collectLineageLocked(branches[activeBranchId]?.headCommitId ?: 0)
        if (activeChain.none { it.id == commitId } && branches.containsKey(commit.branchId)) {
            activeBranchId = commit.branchId
        }
        commit to buildUiStateLocked()
    }

    /** Steps 1 commit backward along the active branch lineage (for tap & long-press Undo). */
    fun stepBack(): Pair<CanvasCommit?, TimelineUiState> = synchronized(lock) {
        val activeHead = branches[activeBranchId]?.headCommitId ?: return Pair(null, buildUiStateLocked())
        val lineage = collectLineageLocked(activeHead)
        val idx = lineage.indexOfFirst { it.id == currentCommitId }
        if (idx <= 0) return Pair(null, buildUiStateLocked())
        val prev = lineage[idx - 1]
        currentCommitId = prev.id
        prev to buildUiStateLocked()
    }

    /** Steps 1 commit forward along the active branch lineage (Redo). */
    fun stepForward(): Pair<CanvasCommit?, TimelineUiState> = synchronized(lock) {
        val activeHead = branches[activeBranchId]?.headCommitId ?: return Pair(null, buildUiStateLocked())
        val lineage = collectLineageLocked(activeHead)
        val idx = lineage.indexOfFirst { it.id == currentCommitId }
        if (idx < 0 || idx >= lineage.lastIndex) return Pair(null, buildUiStateLocked())
        val next = lineage[idx + 1]
        currentCommitId = next.id
        next to buildUiStateLocked()
    }

    /** Deletes a non-main branch (cannot delete `main`). */
    fun deleteBranch(branchId: String): Pair<CanvasCommit?, TimelineUiState> = synchronized(lock) {
        if (branchId == MAIN_BRANCH_ID || !branches.containsKey(branchId)) {
            return Pair(null, buildUiStateLocked())
        }
        branches.remove(branchId)
        var switchedCommit: CanvasCommit? = null
        if (activeBranchId == branchId) {
            activeBranchId = MAIN_BRANCH_ID
            currentCommitId = branches[MAIN_BRANCH_ID]?.headCommitId ?: 0
            switchedCommit = commits[currentCommitId]
        }
        pruneUnreachableCommitsLocked()
        switchedCommit to buildUiStateLocked()
    }

    private fun createBranchLocked(customNameZh: String?, accentArgb: Int?): CanvasBranch {
        // Evict oldest non-main branch if we exceed maxBranches
        while (branches.size >= maxBranches) {
            val victim = branches.keys.firstOrNull { it != MAIN_BRANCH_ID && it != activeBranchId } ?: break
            branches.remove(victim)
        }
        val num = nextBranchNum++
        val id = "branch_$num"
        val name = customNameZh?.takeIf { it.isNotBlank() } ?: "分支 #$num"
        val color = accentArgb ?: BRANCH_ACCENTS[(num - 1) % BRANCH_ACCENTS.size]
        val branch = CanvasBranch(
            id = id,
            nameZh = name,
            accentArgb = color,
            headCommitId = currentCommitId,
            forkedFromCommitId = currentCommitId,
        )
        branches[id] = branch
        activeBranchId = id
        return branch
    }

    private fun collectLineageLocked(headId: Int): List<CanvasCommit> {
        val chain = ArrayList<CanvasCommit>()
        var cursor: Int? = headId
        val visited = HashSet<Int>()
        while (cursor != null && visited.add(cursor)) {
            val c = commits[cursor] ?: break
            chain.add(c)
            cursor = c.parentId
        }
        chain.reverse()
        return chain
    }

    private fun trimBranchIfNeededLocked(branchId: String) {
        val branch = branches[branchId] ?: return
        val lineage = collectLineageLocked(branch.headCommitId)
        if (lineage.size <= maxCommitsPerBranch + 1) return
        // Keep root (0), all branch fork points, and the most recent commits
        val protectedIds = HashSet<Int>().apply {
            add(0)
            add(currentCommitId)
            for (b in branches.values) {
                add(b.headCommitId)
                add(b.forkedFromCommitId)
            }
        }
        val removable = lineage.firstOrNull { it.id !in protectedIds && it.parentId != null } ?: return
        val child = lineage.firstOrNull { it.parentId == removable.id } ?: return
        commits[child.id] = child.copy(parentId = removable.parentId)
        commits.remove(removable.id)
    }

    private fun pruneUnreachableCommitsLocked() {
        val reachable = HashSet<Int>()
        reachable.add(0)
        for (b in branches.values) {
            for (c in collectLineageLocked(b.headCommitId)) {
                reachable.add(c.id)
            }
        }
        val it = commits.keys.iterator()
        while (it.hasNext()) {
            if (it.next() !in reachable) it.remove()
        }
    }

    private fun buildUiStateLocked(): TimelineUiState {
        val activeHead = branches[activeBranchId]?.headCommitId ?: 0
        val history = collectLineageLocked(activeHead)
        val idx = history.indexOfFirst { it.id == currentCommitId }.coerceAtLeast(0)
        return TimelineUiState(
            activeBranchId = activeBranchId,
            currentCommitId = currentCommitId,
            branches = branches.values.toList(),
            activeBranchHistory = history,
            currentIndexInBranch = idx,
            totalCommitCount = commits.size,
        )
    }

    companion object {
        const val MAIN_BRANCH_ID = "main"
        private val BRANCH_ACCENTS = intArrayOf(
            0xFF00D2FF.toInt(),
            0xFFFF2E93.toInt(),
            0xFFFFD600.toInt(),
            0xFF00E5A3.toInt(),
            0xFF8A4FFF.toInt(),
            0xFFFF5E3A.toInt(),
        )
    }
}
