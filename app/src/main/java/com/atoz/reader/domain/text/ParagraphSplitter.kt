package com.atoz.reader.domain.text

/**
 * 段落切分：每个非空行自成一自然段，段落之间由排版统一加段间距。
 * 空行（只含空白字符的行）只作分隔，自身不属于任何段落。
 */
object ParagraphSplitter {

    /** 返回每个段落在全文中的字符区间（闭区间），不含行尾换行符。 */
    fun split(text: CharSequence): List<IntRange> {
        val length = text.length
        val ranges = ArrayList<IntRange>()
        var lineStart = 0

        while (true) {
            var lineEnd = lineStart
            while (lineEnd < length && text[lineEnd] != '\n' && text[lineEnd] != '\r') {
                lineEnd++
            }
            val hasTerminator = lineEnd < length
            val nextLineStart = when {
                !hasTerminator -> length
                text[lineEnd] == '\r' && lineEnd + 1 < length && text[lineEnd + 1] == '\n' -> lineEnd + 2
                else -> lineEnd + 1
            }

            if (!isBlankLine(text, lineStart, lineEnd)) {
                ranges.add(lineStart until lineEnd)
            }

            if (!hasTerminator) break
            lineStart = nextLineStart
        }
        return ranges
    }

    /** 二分查找第一个 last >= offset 的段落下标；用于从任意偏移开始分页或绘制。 */
    fun firstIndexAtOrAfter(paragraphs: List<IntRange>, offset: Int): Int {
        var low = 0
        var high = paragraphs.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (paragraphs[mid].last < offset) {
                low = mid + 1
            } else {
                high = mid
            }
        }
        return low
    }

    private fun isBlankLine(text: CharSequence, start: Int, end: Int): Boolean {
        for (index in start until end) {
            if (!text[index].isWhitespace()) return false
        }
        return true
    }
}
