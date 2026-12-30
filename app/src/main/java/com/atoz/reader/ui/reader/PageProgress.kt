package com.atoz.reader.ui.reader

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.atoz.reader.domain.model.Theme
import com.atoz.reader.ui.theme.panelColor
import com.atoz.reader.ui.theme.textColor
import kotlin.math.roundToInt

/** 当前页（0 基）在进度条上的位置比例；只有一页时为 0。 */
internal fun pageProgressFraction(page: Int, totalPages: Int): Float {
    if (totalPages <= 1) return 0f
    return (page.toFloat() / (totalPages - 1).toFloat()).coerceIn(0f, 1f)
}

/** 进度条位置比例对应的 0 基页码，四舍五入并夹在合法范围内。 */
internal fun pageForProgressFraction(fraction: Float, totalPages: Int): Int {
    if (totalPages <= 1) return 0
    return (fraction.coerceIn(0f, 1f) * (totalPages - 1)).roundToInt().coerceIn(0, totalPages - 1)
}

/**
 * 页码进度条：横线 + 圆点，位于页码上方、屏宽 72% 居中。
 * 整个 48dp 高的条带都是触摸区；按下/拖动实时回调目标页，松手回调最终页。
 */
@Composable
internal fun PageProgressBar(
    pageCount: Int,
    currentPage: Int,
    targetPage: Int?,
    theme: Theme,
    onDragStart: () -> Unit,
    onTargetPageChange: (Int?) -> Unit,
    onRelease: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val dragStart by rememberUpdatedState(onDragStart)
    val targetChange by rememberUpdatedState(onTargetPageChange)
    val release by rememberUpdatedState(onRelease)
    val displayPage = targetPage ?: currentPage
    Column(
        modifier = modifier
            .fillMaxWidth(0.72f)
            .padding(bottom = 38.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (targetPage != null) {
            Text(
                text = "第 ${targetPage + 1} 页 / 共 $pageCount 页",
                color = theme.textColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .background(theme.panelColor.copy(alpha = 0.92f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
            Spacer(modifier = Modifier.height(4.dp))
        }
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .pointerInput(pageCount) {
                    val thumbRadius = 9.dp.toPx()
                    fun pageAt(x: Float): Int {
                        val width = size.width.toFloat()
                        val startX = thumbRadius
                        val endX = (width - thumbRadius).coerceAtLeast(startX + 1f)
                        val fraction = ((x - startX) / (endX - startX)).coerceIn(0f, 1f)
                        return pageForProgressFraction(fraction, pageCount)
                    }
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        dragStart()
                        var target = pageAt(down.position.x)
                        targetChange(target)
                        var canceled = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                            if (change == null) {
                                canceled = true
                                break
                            }
                            if (!change.pressed) {
                                target = pageAt(change.position.x)
                                change.consume()
                                break
                            }
                            target = pageAt(change.position.x)
                            targetChange(target)
                            change.consume()
                        }
                        if (canceled) targetChange(null) else release(target)
                    }
                },
        ) {
            val thumbRadius = 9.dp.toPx()
            val startX = thumbRadius
            val endX = (size.width - thumbRadius).coerceAtLeast(startX + 1f)
            val centerY = size.height / 2f
            drawLine(
                color = theme.textColor.copy(alpha = 0.30f),
                start = Offset(startX, centerY),
                end = Offset(endX, centerY),
                strokeWidth = 3.dp.toPx(),
                cap = StrokeCap.Round,
            )
            val fraction = pageProgressFraction(displayPage, pageCount)
            val thumbX = startX + (endX - startX) * fraction
            drawCircle(
                color = Color(theme.accent),
                radius = thumbRadius,
                center = Offset(thumbX, centerY),
            )
        }
    }
}
