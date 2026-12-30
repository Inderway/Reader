package com.atoz.reader.domain.toc

import com.atoz.reader.domain.model.TocItem

object TocParser {
    // 行首允许空白与常见装饰前缀（含全角空格），如 【第一卷】、◆第二章、（第三部）。
    private const val LEADING_DECOR = """[\s　【\[（(《「『〈<◆◇■□●○★☆※\-—–·•…]*"""

    // 规则集中定义，后续调目录识别只改这里（需求 §2.8）；"第"、数字、后缀之间允许 ASCII/全角空格。
    val CHAPTER_PATTERN = Regex("""^${LEADING_DECOR}第[\s　]*[零一二三四五六七八九十百千万两0-9]+[\s　]*[章节回卷集部篇][\s　:：、.．]*""")
    val SPECIAL_PATTERN = Regex("""^${LEADING_DECOR}(序章|序言|楔子|前言|引子|尾声|后记|番外|终章)[\s　]*""")
    val ENGLISH_PATTERN = Regex("""^${LEADING_DECOR}(Chapter|CHAPTER|chapter)[\s　]+[0-9IVXLC]+""")

    // 卷级新写法：数字在关键字后（卷一/卷1/集二/部三/篇四）、上下部/卷/篇/集、英文卷（Volume 1/VOL.2）。
    val VOLUME_PREFIX_PATTERN = Regex("""^${LEADING_DECOR}(卷|集|部|篇)[\s　]*[零一二三四五六七八九十百千万两0-9]+""")
    val UPPER_LOWER_PATTERN = Regex("""^${LEADING_DECOR}(上|下)(部|卷|篇|集)""")
    val ENGLISH_VOLUME_PATTERN = Regex("""^${LEADING_DECOR}(Volume|VOL|vol|Vol)\.?[\s　]*[0-9IVXLC]+""")

    // 卷级新写法只在整行 trim 后不超过 40 字时生效，避免正文误命中。
    private val SHORT_VOLUME_PATTERNS: List<Regex> = listOf(
        VOLUME_PREFIX_PATTERN,
        UPPER_LOWER_PATTERN,
        ENGLISH_VOLUME_PATTERN,
    )

    val PATTERNS: List<Regex> = SHORT_VOLUME_PATTERNS + listOf(
        CHAPTER_PATTERN,
        SPECIAL_PATTERN,
        ENGLISH_PATTERN,
    )

    // 只匹配“第 + 数字 + 章节后缀”，并捕获后缀字用于推导层级（卷/集/部/篇=0，章/回=1，节=2）。
    private val CHAPTER_SUFFIX_PATTERN = Regex("""^${LEADING_DECOR}第[\s　]*[零一二三四五六七八九十百千万两0-9]+[\s　]*([章节回卷集部篇])""")

    // 标题清洗：装饰前缀/收尾括号/空白统一视为分隔符，连续分隔符折叠为单个半角空格。
    private const val TITLE_DECOR_PATTERN = """[\s　【\[（(《「『〈<◆◇■□●○★☆※\-—–·•…】\]）) 》」』〉>]+"""
    private val TITLE_DECOR_REGEX = Regex(TITLE_DECOR_PATTERN)

    const val TITLE_MAX_LENGTH = 40
    const val MIN_ITEMS = 2

    /**
     * 目录显示标题清洗（仅用于显示，不参与匹配）：
     * 把装饰符号、括号（含收尾括号）与空白统一替换为空格并折叠为单个半角空格，再去掉首尾空白。
     * 例：★☆【第十三卷　比翼双飞】☆★ → 第十三卷 比翼双飞；第一章 道胎魔种 保持不变。
     */
    fun cleanTitle(raw: String): String = TITLE_DECOR_REGEX.replace(raw, " ").trim()

    /**
     * 按标题推导目录层级：第X卷/集/部/篇、卷X/集X/部X/篇X、上/下+部/卷/篇/集、英文 Volume = 0（最高级）；
     * 章/回 = 1，节 = 2；特殊标题、英文 Chapter 及无法识别的标题统一为 1。
     * 标题可带行首装饰前缀与全角空格。
     */
    fun levelOfTitle(title: String): Int {
        val trimmed = title.trim()
        if (SHORT_VOLUME_PATTERNS.any { it.containsMatchIn(trimmed) }) return 0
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
            val trimmedLine = line.trim()
            val shortEnough = trimmedLine.codePointCount(0, trimmedLine.length) <= TITLE_MAX_LENGTH
            val volumeHit = shortEnough && trimmedStart.isNotEmpty() &&
                SHORT_VOLUME_PATTERNS.any { it.containsMatchIn(trimmedStart) }
            val headingHit = trimmedStart.isNotEmpty() && (
                CHAPTER_PATTERN.containsMatchIn(trimmedStart) ||
                    SPECIAL_PATTERN.containsMatchIn(trimmedStart) ||
                    ENGLISH_PATTERN.containsMatchIn(trimmedStart)
                )
            if (trimmedStart.isNotEmpty() && (volumeHit || headingHit)) {
                // 先清洗显示标题，再按码点截断到 40 字；匹配与 offset 始终基于原始行。
                val title = truncateByCodePoints(cleanTitle(line), TITLE_MAX_LENGTH)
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
