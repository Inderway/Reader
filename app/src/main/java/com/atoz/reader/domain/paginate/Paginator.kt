package com.atoz.reader.domain.paginate

import com.atoz.reader.domain.text.ParagraphLayout
import com.atoz.reader.domain.text.ParagraphSplitter

class PaginateChunk(
    val pageStarts: IntArray,
    /** 本次结束时下一页的起始偏移；complete 为 true 时等于文本长度。 */
    val boundary: Int,
    /** 是否已经排到文本末尾。 */
    val complete: Boolean,
)

/**
 * 渐进分页器。每次调用从任意页首偏移开始排，最多产出 maxPages 页，不保留跨调用状态，
 * 因此换字号、退出阅读时直接取消协程即可，已写入缓存的页可以按 boundary 续算。
 */
class Paginator(
    private val paragraphs: List<IntRange>,
    private val paragraphLayout: ParagraphLayout,
    private val pageHeightPx: Int,
) {
    private val lineHeightPx: Int get() = paragraphLayout.lineHeightPx

    fun paginateFrom(startOffset: Int, maxPages: Int): PaginateChunk {
        require(maxPages >= 1) { "maxPages must be positive" }
        val textLength = paragraphLayout.textLength
        if (paragraphs.isEmpty()) {
            val starts = if (startOffset <= 0) intArrayOf(0) else IntArray(0)
            return PaginateChunk(starts, boundary = textLength, complete = true)
        }

        val starts = ArrayList<Int>(minOf(maxPages, 64))
        var pageHasLine = false
        var remaining = pageHeightPx
        var previousParagraph = ParagraphLayout.NO_PARAGRAPH
        var nextOffset: Int? = null

        val firstParagraph = ParagraphSplitter.firstIndexAtOrAfter(paragraphs, startOffset)
        var paragraphIndex = firstParagraph
        paragraphs@ while (paragraphIndex < paragraphs.size) {
            val range = paragraphs[paragraphIndex]
            val blockHeight = paragraphLayout.imageBlockHeight(range)
            if (blockHeight > 0) {
                // 图片占位段落：整段当作一个高为块高的“行”，不可拆页；页首块不加段间距。
                val lineStart = range.first
                if (!pageHasLine) {
                    if (starts.size >= maxPages) {
                        nextOffset = lineStart
                        break@paragraphs
                    }
                    starts.add(lineStart)
                    pageHasLine = true
                    remaining = pageHeightPx - blockHeight
                    previousParagraph = paragraphIndex
                } else {
                    val need = blockHeight + if (previousParagraph != paragraphIndex) paragraphLayout.paraGapPx else 0
                    if (need <= remaining) {
                        remaining -= need
                        previousParagraph = paragraphIndex
                    } else {
                        if (starts.size >= maxPages) {
                            nextOffset = lineStart
                            break@paragraphs
                        }
                        starts.add(lineStart)
                        remaining = pageHeightPx - blockHeight
                        previousParagraph = paragraphIndex
                    }
                }
                paragraphIndex++
                continue
            }
            val layout = paragraphLayout.layout(range)
            val lineCount = layout.lineCount
            val firstLine = if (paragraphIndex == firstParagraph) {
                firstLineAtOrAfter(range, layout, lineCount, startOffset)
            } else {
                0
            }
            for (line in firstLine until lineCount) {
                val lineStart = paragraphLayout.lineStart(range, layout, line)
                if (!pageHasLine) {
                    if (starts.size >= maxPages) {
                        nextOffset = lineStart
                        break@paragraphs
                    }
                    starts.add(lineStart)
                    pageHasLine = true
                    remaining = pageHeightPx - paragraphLayout.lineAdvance(ParagraphLayout.NO_PARAGRAPH, paragraphIndex)
                    previousParagraph = paragraphIndex
                } else {
                    val need = paragraphLayout.lineAdvance(previousParagraph, paragraphIndex)
                    if (need <= remaining) {
                        remaining -= need
                        previousParagraph = paragraphIndex
                    } else {
                        // 本页已排不下：该行成为新页首行，并按页首行重新计算所需高度（跨页不补段间距）。
                        if (starts.size >= maxPages) {
                            nextOffset = lineStart
                            break@paragraphs
                        }
                        starts.add(lineStart)
                        remaining = pageHeightPx - paragraphLayout.lineAdvance(ParagraphLayout.NO_PARAGRAPH, paragraphIndex)
                        previousParagraph = paragraphIndex
                    }
                }
            }
            paragraphIndex++
        }

        val boundaryOffset = nextOffset
        return if (boundaryOffset != null) {
            PaginateChunk(starts.toIntArray(), boundary = boundaryOffset, complete = false)
        } else {
            PaginateChunk(starts.toIntArray(), boundary = textLength, complete = true)
        }
    }

    private fun firstLineAtOrAfter(
        range: IntRange,
        layout: android.text.StaticLayout,
        lineCount: Int,
        startOffset: Int,
    ): Int {
        if (startOffset <= range.first) return 0
        for (line in 0 until lineCount) {
            if (range.first + layout.getLineStart(line) >= startOffset) return line
        }
        return lineCount
    }
}
