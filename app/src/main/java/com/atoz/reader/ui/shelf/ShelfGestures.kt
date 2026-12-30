package com.atoz.reader.ui.shelf

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import kotlinx.coroutines.withTimeout
import kotlin.math.abs

/** 拖拽落点判定结果（坐标均为外层 Box 坐标系）。 */
internal sealed interface DragTarget {
    data class Folder(val folderId: Long) : DragTarget
    data class Book(val bookId: Long, val sourceFolderId: Long?) : DragTarget
    data class Blank(val folderId: Long?, val insertIndex: Int) : DragTarget
    data object OutsideFolder : DragTarget
    data object None : DragTarget
}

/**
 * 计算拖到空白处时的插入下标：只统计当前可见项（首项下标为 [firstVisibleIndex]），
 * 行优先：明显在下方行的项都算在前；同一行内按中心 x 比较。
 */
internal fun computeInsertIndex(orderedRects: List<Rect>, firstVisibleIndex: Int, point: Offset): Int {
    var count = 0
    for (rect in orderedRects) {
        if (precedesPoint(rect, point)) count++
    }
    return firstVisibleIndex + count
}

private fun precedesPoint(rect: Rect, point: Offset): Boolean {
    val sameRow = abs(point.y - rect.center.y) <= rect.height * 0.5f
    return if (sameRow) rect.center.x < point.x else rect.center.y < point.y
}

/**
 * 书架单元的统一手势（单击 + 长按 + 拖动）：
 * 按下后在长按超时内抬起且位移未超阈值 → 单击；超时成立 → 立即回调 onLongPress（进入批量并选中），
 * 之后移动超过阈值才算开始拖动（onDragMove），未移动就松手以 moved=false 回调 onDragEnd（保持批量模式）。
 */
@Composable
internal fun Modifier.shelfItemGestures(
    key: Any?,
    itemCoords: () -> LayoutCoordinates?,
    outerCoords: () -> LayoutCoordinates?,
    onTap: () -> Unit,
    onLongPress: (Offset) -> Unit,
    onDragMove: (Offset) -> Unit,
    onDragEnd: (Offset, Boolean) -> Unit,
    onDragCancel: () -> Unit,
): Modifier {
    val tap by rememberUpdatedState(onTap)
    val longPress by rememberUpdatedState(onLongPress)
    val dragMove by rememberUpdatedState(onDragMove)
    val dragEnd by rememberUpdatedState(onDragEnd)
    val dragCancel by rememberUpdatedState(onDragCancel)

    return this.pointerInput(key) {
        val toRoot: (Offset) -> Offset = { local ->
            val item = itemCoords()
            val outer = outerCoords()
            if (item != null && outer != null && item.isAttached && outer.isAttached) {
                runCatching { outer.localPositionOf(item, local) }.getOrDefault(local)
            } else {
                local
            }
        }
        val longPressTimeout = viewConfiguration.longPressTimeoutMillis
        val touchSlop = viewConfiguration.touchSlop

        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            var upChange: PointerInputChange? = null
            var canceled = false
            var longPressed = false
            try {
                withTimeout(longPressTimeout) {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id }
                        if (change == null) {
                            canceled = true
                            break
                        }
                        if (!change.pressed) {
                            upChange = change
                            break
                        }
                        val dx = change.position.x - down.position.x
                        val dy = change.position.y - down.position.y
                        if (dx * dx + dy * dy > touchSlop * touchSlop) {
                            // 长按前就明显移动：按普通滑动处理（交给网格滚动），不消费事件。
                            canceled = true
                            break
                        }
                    }
                }
            } catch (_: PointerEventTimeoutCancellationException) {
                longPressed = true
            }

            if (!longPressed) {
                val up = upChange
                if (!canceled && up != null) {
                    tap()
                }
                return@awaitEachGesture
            }

            // 长按成立：进入批量并选中被按项；之后只有位移超过阈值才算开始拖动。
            longPress(toRoot(down.position))
            var moved = false
            var lastRoot = toRoot(down.position)
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id }
                if (change == null) {
                    canceled = true
                    break
                }
                if (!change.pressed) {
                    upChange = change
                    break
                }
                // 长按后消费移动事件，避免与网格滚动/其他手势冲突。
                change.consume()
                val dx = change.position.x - down.position.x
                val dy = change.position.y - down.position.y
                if (!moved && dx * dx + dy * dy > touchSlop * touchSlop) {
                    moved = true
                }
                if (moved) {
                    lastRoot = toRoot(change.position)
                    dragMove(lastRoot)
                }
            }

            if (canceled) {
                dragCancel()
            } else {
                val up = upChange
                val endRoot = if (moved && up != null) toRoot(up.position) else lastRoot
                dragEnd(endRoot, moved)
            }
        }
    }
}
