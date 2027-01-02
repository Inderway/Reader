package com.atoz.reader.domain.paginate

object LayoutKey {
    const val LINE_HEIGHT_RATIO = 1.5f
    // 段间额外空隙 = 0.75 × 字号：段落间距（上一段末行到下一段首行）= 1.5 倍行距。
    const val PARA_GAP_RATIO = 0.75f
    const val DEFAULT_FONT_ID = "SourceHanSansCN-Medium"

    /** 分页算法变更时递增，使旧布局键的缓存失效。 */
    const val PAGINATOR_VERSION = 3

    /** 主题不进布局键：换主题只换颜色，不需要重新分页。 */
    fun of(
        fileSize: Long,
        lastModified: Long,
        contentWidthPx: Int,
        contentHeightPx: Int,
        fontSizePx: Int,
        lineHeightRatio: Float = LINE_HEIGHT_RATIO,
        paraGapRatio: Float = PARA_GAP_RATIO,
        fontId: String = DEFAULT_FONT_ID,
    ): String =
        "$fileSize:$lastModified:${contentWidthPx}x${contentHeightPx}:$fontSizePx:$lineHeightRatio:$paraGapRatio:$fontId:$PAGINATOR_VERSION"
}
