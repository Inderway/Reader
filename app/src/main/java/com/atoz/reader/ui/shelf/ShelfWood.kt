package com.atoz.reader.ui.shelf

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.atoz.reader.ui.theme.ShelfWood
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/** 书架网格列数（根层与文件夹小框共用）。 */
internal const val SHELF_COLUMNS = 4

/** 书架网格横纵间距。 */
internal val SHELF_GRID_SPACING = 8.dp

/** 书架网格左右留白（最后一列的木板条会向右延伸填满它）。 */
internal val SHELF_GRID_HORIZONTAL_PADDING = 12.dp

private val SHELF_PLANK_HEIGHT = 12.dp
private val SHELF_PLANK_COLOR = Color(0xFFC9A873)
private val SHELF_PLANK_GRAIN = Color(0xFF8A6238)

// 固定伪随机种子：木纹形状每次重组/滚动都保持一致，不会跳动。
private const val WOOD_GRAIN_SEED = 20240607L

private const val WOOD_LINE_DARK = 0xFF7A4E24
private const val WOOD_LINE_LIGHT = 0xFFFFE7BD
private const val WOOD_KNOT_DARK = 0xFF6B4523
private const val WOOD_KNOT_RING = 0xFFFFE9C4
private const val TWO_PI = 6.2831855f

/**
 * 书架整屏木纹背景：底色仍为 #D9BC8F，叠加固定种子的横向细木纹、木节与轻微暗角。
 * 所有随机量都来自固定种子，且每次绘制重新创建同一个 Random，因此纹理会稳定复现。
 */
@Composable
internal fun WoodGrainBackground(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val width = size.width
        val height = size.height
        if (width <= 0f || height <= 0f) return@Canvas
        drawRect(color = ShelfWood)

        val rng = Random(WOOD_GRAIN_SEED)
        val stepX = 24.dp.toPx()
        val minStroke = 1.dp.toPx()

        // 横向细木纹：间距不规则，深浅交替，alpha 0.05–0.10，带轻微正弦起伏。
        var y = rng.nextFloat() * 16.dp.toPx()
        while (y < height) {
            val dark = rng.nextBoolean()
            val alpha = 0.05f + rng.nextFloat() * 0.05f
            val color = if (dark) {
                Color(WOOD_LINE_DARK).copy(alpha = alpha)
            } else {
                Color(WOOD_LINE_LIGHT).copy(alpha = alpha)
            }
            val strokeWidth = minStroke * (1f + rng.nextFloat())
            val amplitude = (0.8f + rng.nextFloat() * 1.8f) * 1.dp.toPx()
            val wavelength = (90f + rng.nextFloat() * 120f).dp.toPx()
            val phase = rng.nextFloat() * TWO_PI
            val path = Path()
            var x = 0f
            var first = true
            while (x <= width) {
                val lineY = y + sin(phase + x / wavelength * TWO_PI) * amplitude
                if (first) {
                    path.moveTo(x, lineY)
                    first = false
                } else {
                    path.lineTo(x, lineY)
                }
                x += stepX
            }
            if (!first) {
                drawPath(path = path, color = color, style = Stroke(width = strokeWidth))
            }
            y += (14f + rng.nextFloat() * 34f).dp.toPx()
        }

        // 1–3 个木节：深色椭圆 + 一圈浅色环。
        val knotCount = 1 + rng.nextInt(3)
        repeat(knotCount) {
            val cx = width * (0.12f + rng.nextFloat() * 0.76f)
            val cy = height * (0.10f + rng.nextFloat() * 0.80f)
            val rx = (14f + rng.nextFloat() * 10f).dp.toPx()
            val ry = rx * (0.55f + rng.nextFloat() * 0.2f)
            val darkAlpha = 0.10f + rng.nextFloat() * 0.04f
            drawOval(
                color = Color(WOOD_KNOT_DARK).copy(alpha = darkAlpha),
                topLeft = Offset(cx - rx, cy - ry),
                size = Size(rx * 2f, ry * 2f),
            )
            val ringRx = rx * 1.35f
            val ringRy = ry * 1.35f
            drawOval(
                color = Color(WOOD_KNOT_RING).copy(alpha = 0.14f),
                topLeft = Offset(cx - ringRx, cy - ringRy),
                size = Size(ringRx * 2f, ringRy * 2f),
                style = Stroke(width = 1.5.dp.toPx()),
            )
        }

        // 轻微暗角：中心透明，向四角渐暗到黑色 alpha 约 0.08。
        val radius = hypot(width / 2f, height / 2f)
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color.Transparent,
                    Color.Transparent,
                    Color.Black.copy(alpha = 0.08f),
                ),
                center = Offset(width / 2f, height / 2f),
                radius = radius,
            ),
        )
    }
}

/**
 * 木板条：位于网格项内容下方。第一列向左延伸 12dp 左侧留白，其余列从自身左边开始；
 * 每列向右补足 8dp 横向间距，最后一列再延伸 12dp 右侧留白，
 * 从而同一行四条木板首尾相接、左右沿屏幕（或小框内容区）全宽连续。
 */
@Composable
internal fun ShelfPlank(
    isLastColumn: Boolean,
    isFirstColumn: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(SHELF_PLANK_HEIGHT),
    ) {
        val startX = if (isFirstColumn) -SHELF_GRID_HORIZONTAL_PADDING.toPx() else 0f
        val endX = size.width + SHELF_GRID_SPACING.toPx() +
            if (isLastColumn) SHELF_GRID_HORIZONTAL_PADDING.toPx() else 0f
        val plankWidth = endX - startX
        val totalHeight = size.height
        val highlightHeight = 1.5.dp.toPx()
        val shadowHeight = 2.dp.toPx()
        val bodyTop = highlightHeight
        val bodyBottom = (totalHeight - shadowHeight).coerceAtLeast(bodyTop)
        val bodyHeight = bodyBottom - bodyTop

        // 主体略深于底色。
        if (bodyHeight > 0f) {
            drawRect(
                color = SHELF_PLANK_COLOR,
                topLeft = Offset(startX, bodyTop),
                size = Size(plankWidth, bodyHeight),
            )
            // 主体内 3 条细木纹（同一行内各列的 y 位置一致，跨列保持连续）。
            val grainHeight = 0.75.dp.toPx()
            val grainLines = floatArrayOf(0.30f, 0.55f, 0.78f)
            grainLines.forEachIndexed { i, fraction ->
                drawRect(
                    color = SHELF_PLANK_GRAIN.copy(alpha = if (i == 1) 0.14f else 0.10f),
                    topLeft = Offset(startX, bodyTop + bodyHeight * fraction),
                    size = Size(plankWidth, grainHeight),
                )
            }
        }
        // 顶部 1.5dp 高光线。
        drawRect(
            color = Color.White.copy(alpha = 0.25f),
            topLeft = Offset(startX, 0f),
            size = Size(plankWidth, highlightHeight),
        )
        // 底部 2dp 阴影。
        drawRect(
            color = Color.Black.copy(alpha = 0.22f),
            topLeft = Offset(startX, bodyBottom),
            size = Size(plankWidth, shadowHeight),
        )
    }
}
