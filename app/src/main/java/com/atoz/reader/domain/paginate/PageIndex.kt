package com.atoz.reader.domain.paginate

import kotlin.math.max

/**
 * 只保存每页起始偏移的分页索引。第 i 页的范围是 [pageStart(i), pageEnd(i))，
 * 末页终点为 [boundary]：计算完成时等于文本长度；计算中时是下一页的起始偏移（即可续算的位置）。
 */
class PageIndex private constructor(
    private val starts: IntArray,
    val boundary: Int,
) {
    val pageCount: Int get() = starts.size

    fun pageStart(index: Int): Int {
        if (starts.isEmpty()) return 0
        return starts[index.coerceIn(0, starts.size - 1)]
    }

    fun pageEnd(index: Int): Int {
        if (starts.isEmpty()) return 0
        val safe = index.coerceIn(0, starts.size - 1)
        return if (safe + 1 < starts.size) starts[safe + 1] else boundary
    }

    fun pageRange(index: Int): IntRange {
        if (starts.isEmpty()) return IntRange.EMPTY
        val safe = index.coerceIn(0, starts.size - 1)
        return starts[safe] until pageEnd(safe)
    }

    /** 二分找最后一个 pageStarts[i] <= offset；小于首页起点或越界时钳制到首/末页。 */
    fun pageIndexOf(offset: Int): Int {
        if (starts.isEmpty()) return 0
        if (offset <= starts[0]) return 0
        var low = 0
        var high = starts.size - 1
        while (low < high) {
            val mid = (low + high + 1) ushr 1
            if (starts[mid] <= offset) {
                low = mid
            } else {
                high = mid - 1
            }
        }
        return low
    }

    fun lastBoundary(): Int = boundary

    fun append(chunk: PaginateChunk): PageIndex {
        val merged = ArrayList<Int>(starts.size + chunk.pageStarts.size)
        starts.forEach { merged.add(it) }
        for (index in 0 until chunk.pageStarts.size) {
            val start = chunk.pageStarts[index]
            if (merged.isEmpty() || start > merged.last()) {
                merged.add(start)
            }
        }
        val lastStart = merged.lastOrNull()
        val newBoundary = if (lastStart == null) chunk.boundary else max(lastStart, chunk.boundary)
        return PageIndex(merged.toIntArray(), newBoundary)
    }

    /** 长度 = pageCount + 1，末位为末页终点（完整缓存时即文本长度哨兵）。 */
    fun offsets(): IntArray {
        val result = IntArray(starts.size + 1)
        starts.copyInto(result)
        result[starts.size] = boundary
        return result
    }

    companion object {
        fun empty(): PageIndex = PageIndex(IntArray(0), 0)

        fun fromOffsets(offsets: IntArray): PageIndex {
            require(offsets.isNotEmpty()) { "offsets must contain at least the boundary" }
            val starts = if (offsets.size == 1) IntArray(0) else offsets.copyOf(offsets.size - 1)
            return PageIndex(starts, offsets.last())
        }
    }
}
