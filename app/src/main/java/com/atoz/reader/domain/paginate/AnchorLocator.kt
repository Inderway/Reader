package com.atoz.reader.domain.paginate

/** 锚点定位与钳制的纯函数，供阅读器与单测共用。 */
object AnchorLocator {
    fun clampAnchor(anchor: Long, textLength: Int): Int {
        val upper = textLength.coerceAtLeast(0).toLong()
        return anchor.coerceIn(0L, upper).toInt()
    }

    fun locatePage(index: PageIndex, anchor: Int): Int =
        if (index.pageCount == 0) 0 else index.pageIndexOf(anchor)
}
