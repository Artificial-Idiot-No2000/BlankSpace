package com.blankcanvas.spatial.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Each step is completed by a successful operation, never just by opening a tool. */
enum class Lesson(val title: String, val hint: String) {
    LOCK("认识你的空间","看上方提示。系统扫描见到网格后，点「快速进入」或「只画平面」"),
    DRAW("画出第一笔","食指瞄准，压下拇指画弧线再抬起。手柄可按扳机"),
    UNDO("撤销一步","点底栏的左弯箭头，或轻按 A / X"),
    REDO("把画找回来","点底栏的右弯箭头，找回刚刚的笔迹"),
    COLOR("换个颜色","打开底栏色盘，点一块不同的颜料"),
    WIDTH("调节粗细","从画笔页选择笔宽，也可上下推主手摇杆"),
    SHAPE("一笔成形","选一种图形，压下拇指或扳机拖动，松开完成"),
    FILL("给物件上色","打开整块填色，指向一件家具，看清高亮范围后点一下"),
    LAYER("分层创作","在画层页点另一层的名称，再回到房间"),
    SAVE("留住这一刻","打开历史页，点「保存作品」。完成写入后才会前进"),
    FINISH("准备好了","从「空间」的交互与画质页可以随时重学或查看进阶指南")
}

data class TourState(
    val opening: Boolean = false,
    val quick: Boolean = false,
    val lesson: Lesson? = null,
    val resume: Lesson? = null,
    val passed: Int = 0,
    val completed: Boolean = false,
) {
    val completedCount get() = Integer.bitCount(passed)
}

class StudioTour(private val save: (TourState) -> Unit = {}) {
    private val mutable = MutableStateFlow(TourState())
    val state = mutable.asStateFlow()
    val overlay get() = state.value.opening
    private var initialized = false

    fun launch(
        seen: Boolean, completed: Boolean, progress: String?, mask: Int, motion: Boolean,
        chooseRoom: Boolean = false,
    ) {
        if (initialized) return
        initialized = true
        val prior = Lesson.entries.firstOrNull { it.name == progress }
        // On a headset the welcome page is also the user's choice between the
        // physical room and the atelier. Disabling the animation must not choose for them.
        mutable.value = TourState(opening = chooseRoom || !seen || motion || prior != null,
            quick = !chooseRoom && seen && prior == null,
            resume = prior, passed = mask and 1023, completed = completed)
    }

    fun replay() {
        val current = state.value
        mutable.value = current.copy(opening = true,quick = false,lesson = null,resume = current.lesson ?: current.resume)
    }

    fun enter(guide: Boolean, locked: Boolean, restart: Boolean = false) {
        val current = state.value
        val target = when {
            !guide -> null
            !locked -> Lesson.LOCK
            !restart && current.resume != null && current.resume != Lesson.LOCK -> current.resume
            else -> Lesson.DRAW
        }
        val credit = if (restart || guide && current.resume == null) 0 else current.passed
        update(current.copy(opening=false, quick=false, lesson=target,
            resume=if (!restart && (!guide || !locked)) current.resume else null,
            passed=if(guide && locked) credit or 1 else credit))
    }

    fun event(action: Lesson) {
        if (state.value.lesson != action || action == Lesson.FINISH) return
        next(passed = true)
    }

    fun next(passed: Boolean = false) {
        val current=state.value
        val step=current.lesson ?: return
        if (step == Lesson.FINISH) {
            update(current.copy(lesson=null,resume=null,completed=current.completed || current.passed==1023))
            return
        }
        val next = current.resume?.takeIf { step == Lesson.LOCK && it != Lesson.LOCK }
            ?: Lesson.entries[step.ordinal+1]
        update(current.copy(lesson=next,resume=null,
            passed=if(passed) current.passed or (1 shl step.ordinal) else current.passed))
    }

    fun back(locked: Boolean) {
        val step=state.value.lesson ?: return
        val first = if (locked) 1 else 0
        if (step.ordinal > first) update(state.value.copy(lesson=Lesson.entries[step.ordinal-1]))
    }

    fun leave() {
        val current=state.value
        update(current.copy(opening=false,lesson=null,resume=current.resume ?: current.lesson))
    }

    private fun update(value: TourState) {
        mutable.value = value
        save(value)
    }
}
