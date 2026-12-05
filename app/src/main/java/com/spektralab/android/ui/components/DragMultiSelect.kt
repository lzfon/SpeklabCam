package com.spektralab.android.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned

/**
 * 「按住拖动连续勾选」：长按落在某一张上不放，手指接着拖，拖过的每一张都自动进勾选集合。
 * 首页宫格、图库宫格、图库列表三处共用这一套。
 *
 *  - [dragSelectTarget]：每个条目把自己在窗口里的矩形登记进 [DragSelectState]；
 *  - [dragMultiSelect]：挂在列表/宫格的外层容器上。它在 Initial 通道里比子节点先看到事件，
 *    一旦判定「按下后原地按住超过系统长按时长」就进入扫选，此后每个事件都消费掉——
 *    子节点（滚动、单击、长按）拿到的全是已消费事件，所以拖动不会顺带把列表滚走；
 *  - 进入扫选当下那一帧不消费，条目自己的 onLongClick 照常生效：
 *    第一张由它选上，本 machinery 只负责后面拖过的每一张，两边语义都是「选中」，重复也不互相抵消。
 */
@Stable
class DragSelectState internal constructor() {
    private val bounds = HashMap<String, Rect>()
    private var origin = Offset.Zero
    /** 正在扫选中：外层可以据此显示提示、条目可以据此暂停按压反馈。 */
    var dragging by mutableStateOf(false)
        internal set

    fun reportOrigin(offset: Offset) { origin = offset }
    fun report(id: String, rect: Rect) { bounds[id] = rect }
    fun forget(id: String) { bounds.remove(id) }

    /** 容器内坐标 → 命中哪一格；命不中（比如正好在日期分隔条上）返回 null。 */
    fun hit(local: Offset): String? {
        val point = Offset(local.x + origin.x, local.y + origin.y)
        bounds.forEach { (id, rect) -> if (rect.contains(point)) return id }
        return null
    }

    fun hitAtOrigin(local: Offset): Boolean = hit(local) != null

    /** 取证用：登记了多少格、容器窗口原点在哪，一眼看出命中算得对不对。 */
    fun debugInfo(): String = "格数=${bounds.size} 容器原点=$origin"
}

@Composable
internal fun rememberDragSelectState(): DragSelectState = remember { DragSelectState() }

/** 外层容器：记录自身在窗口里的位置，用来把指针坐标换算成全局命中。 */
internal fun Modifier.dragSelectContainer(state: DragSelectState): Modifier =
    onGloballyPositioned { coordinates -> state.reportOrigin(coordinates.boundsInWindow().topLeft) }

/** 条目：登记自己的窗口矩形。 */
internal fun Modifier.dragSelectTarget(state: DragSelectState, id: String): Modifier = this
    .onGloballyPositioned { coordinates -> state.report(id, coordinates.boundsInWindow()) }

/**
 * 扫选手势本体。
 * @param enabled 关掉时完全不接管手势，单击/长按/滚动都跟以前一样。
 * @param onEnter 手指第一次进入某一格时回调一次（同一格里来回抖动不重复回调）。
 */
@Composable
internal fun Modifier.dragMultiSelect(
    state: DragSelectState,
    enabled: Boolean,
    onEnter: (String) -> Unit,
): Modifier = pointerInput(state, enabled) {
    if (!enabled) return@pointerInput
    val holdMillis = viewConfiguration.longPressTimeoutMillis
    val slop = viewConfiguration.touchSlop
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        // 按下的位置必须落在某一格上，否则（分隔条、空白）不抢手势。
        val hitDown = state.hitAtOrigin(down.position)
        android.util.Log.i("SpekDrag", "按下 local=${down.position} 命中=$hitDown ${state.debugInfo()}")
        if (!hitDown) return@awaitEachGesture
        var scanning = false
        var movedTooEarly = false
        var last: String? = null
        // 用单调钟点算“按住够久了没”：PointerInputChange 在这个版本不暴露 eventTime，
        // 而长按阈值只需要毫秒级误差。
        val downAt = System.currentTimeMillis()
        try {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (scanning) {
                    event.changes.forEach { if (!it.isConsumed) it.consume() }
                    val hit = state.hit(change.position)
                    if (hit != null && hit != last) { last = hit; onEnter(hit) }
                    if (!change.pressed) break
                } else {
                    if (!change.pressed) break
                    val held = System.currentTimeMillis() - downAt >= holdMillis
                    val moved = (change.position - down.position).getDistance() > slop
                    if (moved && !held) {
                        // 没按够时间就先溜达 = 这是滚动或普通点击，整轮交回子节点，不再抢手势。
                        movedTooEarly = true
                        android.util.Log.i("SpekDrag", "提前移动 ${(change.position - down.position).getDistance()}px → 交回子节点")
                        break
                    }
                    if (held && !movedTooEarly) {
                        // 按够时间之后才动 = 进入扫选。这里不要求「当前这一帧仍停在原点」：
                        // 真人手指会连发几像素的小 MOVE，而 adb 注入可能一步跳出去一百多像素，
                        // 按够时间就该进扫选，第一格由条目自己的长按负责选上。
                        scanning = true
                        last = state.hit(down.position)
                        state.dragging = true
                        android.util.Log.i("SpekDrag", "进入扫选 last=$last 当前位置=${change.position}")
                    }
                    // 未进入扫选的那些帧一律不消费：条目自己的长按要正常触发，把第一张选上。
                }
            }
        } finally {
            state.dragging = false
        }
    }
}
