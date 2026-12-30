package com.atoz.reader.ui.reader

import android.graphics.Paint
import android.text.TextPaint
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.nativeCanvas
import com.atoz.reader.domain.text.ParagraphLayout
import com.atoz.reader.domain.text.ParagraphSplitter
import kotlin.math.max
import kotlin.math.min

/**
 * 正文绘制器。行与行之间的纵向推进全部走 [ParagraphLayout.lineAdvance]，
 * 与 [com.atoz.reader.domain.paginate.Paginator] 使用的是同一套规则和同一份 [ParagraphLayout]。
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
    ) {
        if (pageRange.isEmpty()) return
        drawScope.clipRect(0f, 0f, drawScope.size.width, drawScope.size.height) {
            val canvas = drawContext.canvas.nativeCanvas
            val baselineOffset = (layout.lineHeightPx - paint.descent() - paint.ascent()) / 2f
            var lineTop = 0f
            var previousParagraph = ParagraphLayout.NO_PARAGRAPH
            var paragraphIndex = ParagraphSplitter.firstIndexAtOrAfter(paragraphs, pageRange.first)

            while (paragraphIndex < paragraphs.size) {
                val range = paragraphs[paragraphIndex]
                if (range.first >= pageRange.last) break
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
                        lineTop + layout.lineAdvance(previousParagraph, paragraphIndex)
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
                }
                paragraphIndex++
            }
        }
    }
}
