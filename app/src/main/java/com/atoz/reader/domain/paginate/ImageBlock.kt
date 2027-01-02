package com.atoz.reader.domain.paginate

import androidx.compose.ui.unit.IntSize
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 图片块尺寸：等比缩放使宽不超过 maxWidthPx、高不超过 maxHeightPx，且不放大。
 * 尺寸未知（解码失败 / SVG）时用兜底比例（宽 = maxWidthPx，高 = 宽 × 2/3）。
 */
fun fitImageBlock(
    intrinsicW: Int,
    intrinsicH: Int,
    maxWidthPx: Int,
    maxHeightPx: Int,
): IntSize {
    val maxWidth = maxWidthPx.coerceAtLeast(0)
    val maxHeight = maxHeightPx.coerceAtLeast(0)
    if (maxWidth <= 0 || maxHeight <= 0) return IntSize(0, 0)
    if (intrinsicW <= 0 || intrinsicH <= 0) {
        val fallbackHeight = min(maxHeight, maxWidth * 2 / 3)
        return IntSize(maxWidth, fallbackHeight.coerceAtLeast(1))
    }
    val scale = min(
        min(maxWidth.toDouble() / intrinsicW.toDouble(), maxHeight.toDouble() / intrinsicH.toDouble()),
        1.0,
    )
    val width = (intrinsicW * scale).roundToInt().coerceIn(1, maxWidth)
    val height = (intrinsicH * scale).roundToInt().coerceIn(1, maxHeight)
    return IntSize(width, height)
}
