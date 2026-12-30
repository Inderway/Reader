package com.atoz.reader.domain.search

import kotlin.math.max
import kotlin.math.min

data class SearchHit(
    val offset: Int,
    val before: String,
    val match: String,
    val after: String,
    val ordinal: Int,
)

data class SearchOutcome(
    val total: Int,
    val hits: List<SearchHit>,
)

/**
 * 搜索与替换共用的命中扫描：大小写敏感、严格子串、不支持正则；
 * 命中区间含换行符（\n 或 \r）则丢弃并从下一位继续找。
 */
internal object HitScanner {
    class ScanResult(val offsets: IntArray, val total: Int)

    private const val PROGRESS_STEP = 64 * 1024

    fun scan(
        text: CharSequence,
        query: String,
        limit: Int,
        onProgress: (Float) -> Unit = {},
        shouldCancel: () -> Boolean = { false },
    ): ScanResult {
        if (query.isEmpty()) return ScanResult(IntArray(0), 0)
        val length = text.length
        val queryLength = query.length
        val safeLimit = limit.coerceAtLeast(0)
        var offsets = IntArray(min(safeLimit, 256))
        var stored = 0
        var total = 0
        var from = 0
        var nextProgressAt = PROGRESS_STEP

        while (from <= length - queryLength) {
            if (shouldCancel()) {
                return ScanResult(if (stored == 0) IntArray(0) else offsets.copyOf(stored), total)
            }
            val index = text.indexOf(query, from)
            if (index < 0) break
            if (index >= nextProgressAt) {
                onProgress((index.toFloat() / length).coerceIn(0f, 1f))
                nextProgressAt = index + PROGRESS_STEP
            }
            val hitEnd = index + queryLength
            if (containsLineBreak(text, index, hitEnd)) {
                from = index + 1
                continue
            }
            if (stored < safeLimit) {
                if (stored == offsets.size) {
                    val doubled = offsets.size.toLong() * 2
                    val newSize = if (doubled <= 0L) Int.MAX_VALUE else min(doubled, Int.MAX_VALUE.toLong()).toInt()
                    offsets = offsets.copyOf(newSize)
                }
                offsets[stored++] = index
            }
            total++
            from = hitEnd
        }
        onProgress(1f)
        return ScanResult(if (stored == 0) IntArray(0) else offsets.copyOf(stored), total)
    }

    private fun containsLineBreak(text: CharSequence, start: Int, endExclusive: Int): Boolean {
        for (index in start until endExclusive) {
            val c = text[index]
            if (c == '\n' || c == '\r') return true
        }
        return false
    }
}

object SearchEngine {
    const val DEFAULT_LIMIT = 5000
    private const val CONTEXT_BEFORE = 30
    private const val CONTEXT_AFTER = 30

    /**
     * 搜索并按命中生成上下文；total 统计全部有效命中，hits 只保留前 limit 条。
     * 进度按扫描位置每 64KB 回调一次。
     */
    fun search(
        text: CharSequence,
        query: String,
        limit: Int = DEFAULT_LIMIT,
        onProgress: (Float) -> Unit = {},
        shouldCancel: () -> Boolean = { false },
    ): SearchOutcome {
        if (query.isEmpty()) return SearchOutcome(0, emptyList())
        val scan = HitScanner.scan(text, query, limit, onProgress, shouldCancel)
        val length = text.length
        val queryLength = query.length
        val hits = ArrayList<SearchHit>(scan.offsets.size)
        scan.offsets.forEachIndexed { ordinal, index ->
            val hitEnd = index + queryLength
            val before = text.subSequence(max(0, index - CONTEXT_BEFORE), index)
                .toString()
                .replace('\n', ' ')
                .replace('\r', ' ')
            val after = text.subSequence(hitEnd, min(length, hitEnd + CONTEXT_AFTER))
                .toString()
                .replace('\n', ' ')
                .replace('\r', ' ')
            hits.add(
                SearchHit(
                    offset = index,
                    before = before,
                    match = text.subSequence(index, hitEnd).toString(),
                    after = after,
                    ordinal = ordinal,
                ),
            )
        }
        return SearchOutcome(scan.total, hits)
    }
}
