package com.atoz.reader.domain.paginate

data class PageNeighbors(
    val hasPrev: Boolean,
    val hasNext: Boolean,
)

/**
 * 判断相邻页是否可用：page 为 0 基页码，pageCount 为总页数。
 * 页码范围非法或总页数非正时两侧都不可用；首页无上一页，末页无下一页。
 */
fun neighborAvailability(page: Int, pageCount: Int): PageNeighbors {
    if (pageCount <= 0 || page < 0 || page >= pageCount) return PageNeighbors(hasPrev = false, hasNext = false)
    return PageNeighbors(
        hasPrev = page > 0,
        hasNext = page + 1 < pageCount,
    )
}
