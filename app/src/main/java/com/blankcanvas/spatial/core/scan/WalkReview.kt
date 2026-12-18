package com.blankcanvas.spatial.core.scan

/** Per-lock counters only. No images, points, poses, device or session identifiers. */
internal class WalkReview {
    enum class Reason(val code: Int, val hint: String) {
        UNAVAILABLE(1, "本次未检查桌面 · 可在「局部精扫」选「桌上物件」"),
        LIMIT(2, "画布较复杂 · 先在现有表面试画"),
        LOOK_DOWN(3, "桌面取景少 · 低头让物件和周围桌面一起入镜"),
        ALIGN(4, "桌面定位不稳 · 同时看清桌沿和周围环境"),
        PLANE(5, "桌面不够清晰 · 从斜上方看，让物件四周露出桌面"),
        TRACK(6, "未分出独立物件 · 保持物件静止，从两侧停稳观察"),
        BASELINE(7, "桌面侧视角少 · 有空位时向侧面移一步再看物件"),
        SHAPE(8, "轮廓未稳定 · 可在「桌上物件」对准中央再扫"),
        COVERED(9, "物件与画布重叠或受遮挡 · 先试画已有表面"),
        TIME(10, "桌面分析超时 · 房间仍可用，可单独补扫物件"),
        STOPPED(11, "已停止桌面分析 · 已有房间仍可绘画"),
        READY(12, "回到「空间」预览桌面物件，确认后再加入"),
    }

    var reason = Reason.UNAVAILABLE
    var down = 0
    var planes = 0
    var tracks = 0
    var attempts = 0
    var found = 0
    var blocked = 0
    var overLimit = 0
    var ready = 0

    fun finish(value: Reason): WalkObjects.Batch? {
        reason = value
        return null
    }

    /** Describe the furthest check reached, never infer that a missing object was absent. */
    fun noMatch() = when {
        down < 4 -> Reason.LOOK_DOWN
        planes < 4 -> Reason.PLANE
        tracks == 0 -> Reason.TRACK
        attempts == 0 -> Reason.BASELINE
        found == 0 -> Reason.SHAPE
        blocked > 0 -> Reason.COVERED
        overLimit > 0 -> Reason.LIMIT
        else -> Reason.UNAVAILABLE
    }

    fun snapshot() = Report(reason, down, planes, tracks, attempts, found, blocked, overLimit, ready)

    class Report(
        val reason: Reason, down: Int, planes: Int, tracks: Int, attempts: Int,
        found: Int, blocked: Int, overLimit: Int, ready: Int,
    ) {
        val counts = "wo=${reason.code} down=$down planesOk=$planes tracks=$tracks tries=$attempts " +
            "shapes=$found obscured=$blocked tooLarge=$overLimit proposals=$ready"
    }
}
