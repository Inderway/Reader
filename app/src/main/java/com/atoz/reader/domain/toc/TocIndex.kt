package com.atoz.reader.domain.toc

import com.atoz.reader.domain.model.TocItem

/**
 * 返回偏移不超过当前页页首偏移 [pageStartOffset] 的最后一个目录项下标；
 * 当前页在第一个目录项之前或列表为空时返回 -1。
 */
fun currentTocIndex(items: List<TocItem>, pageStartOffset: Int): Int {
    var result = -1
    for (index in items.indices) {
        if (items[index].offset <= pageStartOffset) result = index
    }
    return result
}
