package com.atoz.reader.ui.reader

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp

private val BOOKMARK_RED = Color(0xFFE53935)
private val BOOKMARK_GREY = Color(0xFF9E9E9E)

/**
 * 右上角书签标记（位于时间左侧）。平时按当前页是否有书签显示红色；
 * 下拉过程中随 [pullProgress] 从灰到红出现（当前页已有书签时反向变灰淡出）；状态变化时渐显/渐隐。
 */
@Composable
fun BookmarkIndicator(
    hasBookmark: Boolean,
    pullProgress: Float,
    modifier: Modifier = Modifier,
) {
    val present by animateFloatAsState(
        targetValue = if (hasBookmark) 1f else 0f,
        animationSpec = tween(260),
        label = "bookmarkPresence",
    )
    val pull = pullProgress.coerceIn(0f, 1f)

    val alpha: Float
    val color: Color
    val scale: Float
    if (hasBookmark) {
        alpha = present * (1f - 0.5f * pull)
        color = lerp(BOOKMARK_RED, BOOKMARK_GREY, pull)
        scale = 0.7f + 0.3f * present - 0.1f * pull
    } else {
        alpha = pull
        color = lerp(BOOKMARK_GREY, BOOKMARK_RED, pull)
        scale = 0.8f + 0.2f * pull
    }

    Box(modifier = modifier.size(width = 16.dp, height = 20.dp), contentAlignment = Alignment.Center) {
        if (alpha > 0.01f) {
            BookmarkIcon(
                color = color,
                modifier = Modifier.graphicsLayer {
                    this.alpha = alpha
                    scaleX = scale
                    scaleY = scale
                },
            )
        }
    }
}

@Composable
private fun BookmarkIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(width = 12.dp, height = 17.dp)) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(0f, 0f)
            lineTo(w, 0f)
            lineTo(w, h)
            lineTo(w / 2f, h * 0.74f)
            lineTo(0f, h)
            close()
        }
        drawPath(path, color)
    }
}
