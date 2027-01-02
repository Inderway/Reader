package com.atoz.reader.domain.text

import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.ui.unit.IntSize

/**
 * 分页与正文绘制共用的唯一排版实现：StaticLayout 只负责给出每行的起止偏移，
 * 行高与段间距完全由这里的 lineHeightPx / paraGapPx 和 lineAdvance 决定，不读取字体度量来算纵向位置。
 * EPUB 图片占位段落（单字符段）由 [imageBlocks] 给出块尺寸，分页与绘制都按“块高”当作一行处理。
 */
class ParagraphLayout(
    private val text: CharSequence,
    val textPaint: TextPaint,
    val widthPx: Int,
    val lineHeightPx: Int,
    val paraGapPx: Int,
    private val imageBlocks: Map<Int, IntSize> = emptyMap(),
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

    /**
     * 图片块段落的高度：当且仅当 range 是单个字符段且该偏移登记在 imageBlocks 中时返回块高，否则 0。
     */
    fun imageBlockHeight(range: IntRange): Int {
        if (range.isEmpty() || range.first != range.last) return 0
        return imageBlocks[range.first]?.height ?: 0
    }

    fun imageBlockSize(offset: Int): IntSize? = imageBlocks[offset]

    /** 本页范围内登记为图片块的占位符偏移（升序）；没有图片时为空列表，不产生额外开销。 */
    fun imageOffsetsIn(range: IntRange): List<Int> {
        if (imageBlocks.isEmpty()) return emptyList()
        return imageBlocks.keys.filter { it in range }.sorted()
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
