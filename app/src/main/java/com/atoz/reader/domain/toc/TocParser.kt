package com.atoz.reader.domain.toc

import com.atoz.reader.domain.model.TocItem

object TocParser {
    // 规则集中定义，后续调目录识别只改这里（需求 §2.8）；"第"、数字、"章"之间允许有空格。
    val CHAPTER_PATTERN = Regex("""^\s*第\s*[零一二三四五六七八九十百千万两0-9]+\s*[章节回卷集部篇][\s　:：、.．]*""")
    val SPECIAL_PATTERN = Regex("""^\s*(序章|序言|楔子|前言|引子|尾声|后记|番外|终章)\s*""")
    val ENGLISH_PATTERN = Regex("""^\s*(Chapter|CHAPTER|chapter)\s+[0-9IVXLC]+""")
    val PATTERNS: List<Regex> = listOf(CHAPTER_PATTERN, SPECIAL_PATTERN, ENGLISH_PATTERN)

    // 只匹配“第 + 数字 + 章节后缀”，并捕获后缀字用于推导层级（卷/集/部/篇=0，章/回=1，节=2）。
    private val CHAPTER_SUFFIX_PATTERN = Regex("""^\s*第\s*[零一二三四五六七八九十百千万两0-9]+\s*([章节回卷集部篇])""")

    const val TITLE_MAX_LENGTH = 40
    const val MIN_ITEMS = 2

    /**
     * 按标题推导目录层级：卷/集/部/篇 = 0（最高级），章/回 = 1，节 = 2；
     * 特殊标题、英文 Chapter 及无法识别的标题统一为 1。
     */
    fun levelOfTitle(title: String): Int {
        val trimmed = title.trim()
        val suffix = CHAPTER_SUFFIX_PATTERN.find(trimmed)?.groupValues?.getOrNull(1)
        return when (suffix) {
            "卷", "集", "部", "篇" -> 0
            "节" -> 2
            "章", "回" -> 1
            else -> when {
                SPECIAL_PATTERN.containsMatchIn(trimmed) -> 1
                ENGLISH_PATTERN.containsMatchIn(trimmed) -> 1
                else -> 1
            }
        }
    }

    /** 把全书最浅层级归一化为 0（如整本书只有“节”时全部归 0），其余保持相对层级差。 */
    fun normalizeLevels(items: List<TocItem>): List<TocItem> {
        if (items.isEmpty()) return items
        val minLevel = items.minOf { it.level }
        if (minLevel == 0) return items
        return items.map { it.copy(level = it.level - minLevel) }
    }

    /**
     * 按行扫描全文，标题必须出现在行首（忽略缩进），出现在行中间的不算。
     * 返回的 offset 是标题首字符的绝对偏移；按规则不足 2 条时返回空列表。
     */
    fun parse(text: CharSequence): List<TocItem> {
        val items = ArrayList<TocItem>()
        val length = text.length
        var lineStart = 0
        while (true) {
            var lineEnd = lineStart
            while (lineEnd < length && text[lineEnd] != '\n' && text[lineEnd] != '\r') {
                lineEnd++
            }
            val line = text.subSequence(lineStart, lineEnd).toString()
            val trimmedStart = line.trimStart()
            if (trimmedStart.isNotEmpty() && PATTERNS.any { it.containsMatchIn(trimmedStart) }) {
                val title = truncateByCodePoints(line.trim(), TITLE_MAX_LENGTH)
                if (title.isNotEmpty()) {
                    val leadingWhitespace = line.length - trimmedStart.length
                    items.add(
                        TocItem(
                            offset = lineStart + leadingWhitespace,
                            title = title,
                            ordinal = items.size,
                            level = levelOfTitle(title),
                        ),
                    )
                }
            }
            if (lineEnd >= length) break
            lineStart = if (text[lineEnd] == '\r' && lineEnd + 1 < length && text[lineEnd + 1] == '\n') {
                lineEnd + 2
            } else {
                lineEnd + 1
            }
        }
        return if (items.size < MIN_ITEMS) emptyList() else items
    }

    /** 按码点截断，避免把代理对（如表情符号、扩展区汉字）从中间切开。 */
    internal fun truncateByCodePoints(text: String, maxCodePoints: Int): String {
        if (text.isEmpty() || maxCodePoints <= 0) return ""
        if (text.codePointCount(0, text.length) <= maxCodePoints) return text
        val end = text.offsetByCodePoints(0, maxCodePoints)
        return text.substring(0, end)
    }
}
