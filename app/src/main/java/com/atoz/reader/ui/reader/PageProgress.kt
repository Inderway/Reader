package com.atoz.reader.ui.reader

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.atoz.reader.domain.model.Theme
import com.atoz.reader.ui.theme.accentColor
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
 * 正文正下方的进度条按钮：胶囊底 + 细轨道 + 已读部分 + 圆点，点击展开/收起页码进度条。
 * 分页未完成（[enabled] 为 false）时整体变淡且不响应点击。
 */
@Composable
internal fun ProgressButton(
    fraction: Float,
    enabled: Boolean,
    active: Boolean,
    theme: Theme,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(percent = 50)
    val contentAlpha = if (enabled) 1f else 0.4f
    Box(
        modifier = modifier
            .width(BUTTON_WIDTH)
            .height(BUTTON_TOUCH_HEIGHT)
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(BUTTON_WIDTH)
                .height(BUTTON_HEIGHT)
                .clip(shape)
                .background(theme.panelColor.copy(alpha = when {
                    !enabled -> 0.45f
                    active -> 0.95f
                    else -> 0.7f
                }))
                .border(1.dp, theme.textColor.copy(alpha = if (active) 0.3f else 0.12f), shape),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(BUTTON_HEIGHT)
                    .padding(horizontal = 10.dp),
            ) {
                val centerY = size.height / 2f
                val end = size.width
                drawLine(
                    color = theme.textColor.copy(alpha = 0.22f * contentAlpha),
                    start = Offset(0f, centerY),
                    end = Offset(end, centerY),
                    strokeWidth = 2.dp.toPx(),
                    cap = StrokeCap.Round,
                )
                val progressEnd = end * fraction.coerceIn(0f, 1f)
                drawLine(
                    color = theme.accentColor.copy(alpha = contentAlpha),
                    start = Offset(0f, centerY),
                    end = Offset(progressEnd, centerY),
                    strokeWidth = 2.dp.toPx(),
                    cap = StrokeCap.Round,
                )
                drawCircle(
                    color = theme.accentColor.copy(alpha = contentAlpha),
                    radius = 3.5.dp.toPx(),
                    center = Offset(progressEnd, centerY),
                )
            }
        }
    }
}

/**
 * 页码进度条面板：主题面板色圆角底 + 可拖动的横线与圆点，位于进度条按钮上方、屏宽 72% 居中。
 * 整条 40dp 高的条带都是触摸区；按下/拖动实时回调目标页，松手回调最终页。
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
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier = modifier
            .fillMaxWidth(0.72f)
            .padding(bottom = PANEL_BOTTOM_OFFSET)
            .clip(shape)
            .background(theme.panelColor.copy(alpha = 0.94f))
            .border(1.dp, theme.textColor.copy(alpha = 0.1f), shape)
            .padding(horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // 固定高度的文字位：只在拖动时显示目标页，面板高度不跳动。
        Box(
            modifier = Modifier.height(26.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (targetPage != null) {
                Text(
                    text = "第 ${targetPage + 1} 页 / 共 $pageCount 页",
                    color = theme.textColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp)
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
                color = theme.accentColor,
                radius = thumbRadius,
                center = Offset(thumbX, centerY),
            )
        }
    }
}

private val BUTTON_WIDTH = 96.dp
private val BUTTON_HEIGHT = 20.dp
private val BUTTON_TOUCH_HEIGHT = 40.dp
private val PANEL_BOTTOM_OFFSET = 46.dp
