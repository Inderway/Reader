package com.atoz.reader.domain.text

import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint

/**
 * 分页与正文绘制共用的唯一排版实现：StaticLayout 只负责给出每行的起止偏移，
 * 行高与段间距完全由这里的 lineHeightPx / paraGapPx 和 lineAdvance 决定，不读取字体度量来算纵向位置。
 */
class ParagraphLayout(
    private val text: CharSequence,
    val textPaint: TextPaint,
    val widthPx: Int,
    val lineHeightPx: Int,
    val paraGapPx: Int,
) {
    private val cacheLock = Any()

    // accessOrder = true 的 LinkedHashMap 作为简单的 LRU，后台分页与前台绘制都可能访问，需加锁。
    private val cache = object : LinkedHashMap<Long, StaticLayout>(CACHE_CAPACITY, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, StaticLayout>?): Boolean =
            size > CACHE_CAPACITY
    }

    val textLength: Int get() = text.length

    fun layout(range: IntRange): StaticLayout {
        val key = (range.first.toLong() shl 32) or (range.last.toLong() and 0xFFFF_FFFFL)
        synchronized(cacheLock) { cache[key] }?.let { return it }
        val built = buildLayout(range)
        synchronized(cacheLock) { cache[key] = built }
        return built
    }

    fun lineStart(range: IntRange, layout: StaticLayout, line: Int): Int =
        range.first + layout.getLineStart(line)

    fun lineEnd(range: IntRange, layout: StaticLayout, line: Int): Int =
        range.first + layout.getLineEnd(line)

    /**
     * 从上一行推进到当前行所需的纵向距离：字高 + 跨段时的段间距；页首行传 [NO_PARAGRAPH]，不加段间距。
     * 分页器用它判断是否换页，绘制器用它累加行顶坐标，两边共用这一条规则以避免页内多行/少行。
     */
    fun lineAdvance(previousParagraph: Int, paragraph: Int): Int {
        if (previousParagraph == NO_PARAGRAPH) return lineHeightPx
        return lineHeightPx + if (previousParagraph != paragraph) paraGapPx else 0
    }

    private fun buildLayout(range: IntRange): StaticLayout {
        val paragraph = text.subSequence(range.first, range.last + 1)
        return StaticLayout.Builder.obtain(paragraph, 0, paragraph.length, textPaint, widthPx)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(false)
            .setLineSpacing(0f, 1f)
            .build()
    }

    companion object {
        const val NO_PARAGRAPH = -1
        private const val CACHE_CAPACITY = 32
    }
}
