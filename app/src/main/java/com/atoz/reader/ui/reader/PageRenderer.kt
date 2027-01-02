package com.atoz.reader.ui.reader

import android.graphics.Paint
import android.graphics.RectF
import android.text.TextPaint
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.nativeCanvas
import com.atoz.reader.domain.epub.EPUB_IMAGE_LABEL
import com.atoz.reader.domain.text.ParagraphLayout
import com.atoz.reader.domain.text.ParagraphSplitter
import kotlin.math.max
import kotlin.math.min

/**
 * 正文绘制器。行与行之间的纵向推进全部走 [ParagraphLayout.lineAdvance]，
 * 与 [com.atoz.reader.domain.paginate.Paginator] 使用的是同一套规则和同一份 [ParagraphLayout]。
 * EPUB 图片占位段（单字符段）不画文字，改为在块内绘制已解码位图，未就绪/失败时画主题色占位框。
 */
object PageRenderer {

    fun drawPage(
        drawScope: DrawScope,
        text: CharSequence,
        paragraphs: List<IntRange>,
        layout: ParagraphLayout,
        pageRange: IntRange,
        paint: TextPaint,
        highlightRange: IntRange? = null,
        highlightPaint: Paint? = null,
        images: Map<Int, ImageBitmap> = emptyMap(),
        placeholderPanelColor: Int = 0,
        placeholderTextColor: Int = 0,
    ) {
        if (pageRange.isEmpty()) return
        drawScope.clipRect(0f, 0f, drawScope.size.width, drawScope.size.height) {
            val canvas = drawContext.canvas.nativeCanvas
            val baselineOffset = (layout.lineHeightPx - paint.descent() - paint.ascent()) / 2f
            var lineTop = 0f
            var previousParagraph = ParagraphLayout.NO_PARAGRAPH
            // 上一个绘制元素的高度：文字行是 lineHeightPx，图片块是块高；用于跨段推进时替换 lineAdvance 里的行高基准。
            var previousHeight = layout.lineHeightPx
            var paragraphIndex = ParagraphSplitter.firstIndexAtOrAfter(paragraphs, pageRange.first)

            while (paragraphIndex < paragraphs.size) {
                val range = paragraphs[paragraphIndex]
                if (range.first >= pageRange.last) break

                val blockHeight = layout.imageBlockHeight(range)
                if (blockHeight > 0) {
                    val blockWidth = layout.imageBlockSize(range.first)?.width ?: layout.widthPx
                    lineTop = if (previousParagraph == ParagraphLayout.NO_PARAGRAPH) {
                        0f
                    } else {
                        // 块与块/文字段落之间的段间距规则与文字行完全一致：上一元素实际高度 + 跨段段间距。
                        lineTop + layout.lineAdvance(previousParagraph, paragraphIndex) +
                            (previousHeight - layout.lineHeightPx)
                    }
                    drawImageBlock(
                        drawScope = drawScope,
                        blockWidth = blockWidth,
                        blockHeight = blockHeight,
                        top = lineTop,
                        contentWidth = layout.widthPx,
                        bitmap = images[range.first],
                        panelColor = placeholderPanelColor,
                        textColor = placeholderTextColor,
                    )
                    previousParagraph = paragraphIndex
                    previousHeight = blockHeight
                    paragraphIndex++
                    continue
                }

                val staticLayout = layout.layout(range)
                val lineCount = staticLayout.lineCount
                for (line in 0 until lineCount) {
                    val lineStart = layout.lineStart(range, staticLayout, line)
                    if (lineStart < pageRange.first) continue
                    if (lineStart >= pageRange.last) break
                    var lineEnd = layout.lineEnd(range, staticLayout, line)
                    // 行尾换行符不参与绘制，避免个别字体把控制字符渲染成占位方块。
                    while (lineEnd > lineStart && (text[lineEnd - 1] == '\n' || text[lineEnd - 1] == '\r')) {
                        lineEnd--
                    }

                    lineTop = if (previousParagraph == ParagraphLayout.NO_PARAGRAPH) {
                        0f
                    } else {
                        lineTop + layout.lineAdvance(previousParagraph, paragraphIndex) +
                            (previousHeight - layout.lineHeightPx)
                    }

                    if (highlightRange != null && highlightPaint != null && lineEnd > lineStart) {
                        val hlStart = max(lineStart, highlightRange.first)
                        val hlEnd = min(lineEnd, highlightRange.last + 1)
                        if (hlStart < hlEnd) {
                            val left = if (hlStart <= lineStart) 0f else paint.measureText(text, lineStart, hlStart)
                            val right = paint.measureText(text, lineStart, hlEnd)
                            // 先画高亮底色再画文字，保证文字压在高亮之上。
                            canvas.drawRect(left, lineTop, right, lineTop + layout.lineHeightPx, highlightPaint)
                        }
                    }
                    if (lineEnd > lineStart) {
                        canvas.drawText(text, lineStart, lineEnd, 0f, lineTop + baselineOffset, paint)
                    }
                    previousParagraph = paragraphIndex
                    previousHeight = layout.lineHeightPx
                }
                paragraphIndex++
            }
        }
    }

    private fun drawImageBlock(
        drawScope: DrawScope,
        blockWidth: Int,
        blockHeight: Int,
        top: Float,
        contentWidth: Int,
        bitmap: ImageBitmap?,
        panelColor: Int,
        textColor: Int,
    ) {
        val canvas = drawScope.drawContext.canvas.nativeCanvas
        val width = blockWidth.coerceAtMost(contentWidth.coerceAtLeast(0)).coerceAtLeast(1)
        val height = blockHeight.coerceAtLeast(1)
        val left = ((contentWidth - width) / 2).coerceAtLeast(0).toFloat()
        val topF = top
        if (bitmap != null) {
            val dst = RectF(left, topF, left + width, topF + height)
            canvas.drawBitmap(bitmap.asAndroidBitmap(), null, dst, null)
            return
        }
        val density = drawScope.density
        val radius = 6f * density
        val rect = RectF(left, topF, left + width, topF + height)
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = panelColor
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(rect, radius, radius, fillPaint)
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(textColor, 0.25f)
            style = Paint.Style.STROKE
            strokeWidth = 1f * density
        }
        canvas.drawRoundRect(rect, radius, radius, strokePaint)
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(textColor, 0.6f)
            textSize = 14f * density
            textAlign = Paint.Align.CENTER
        }
        val metrics = labelPaint.fontMetrics
        val baseline = topF + height / 2f - (metrics.ascent + metrics.descent) / 2f
        canvas.drawText(EPUB_IMAGE_LABEL, left + width / 2f, baseline, labelPaint)
    }

    private fun withAlpha(color: Int, factor: Float): Int {
        val alpha = (((color ushr 24) and 0xFF) * factor).toInt().coerceIn(0, 255)
        return (color and 0x00FF_FFFF) or (alpha shl 24)
    }
}
