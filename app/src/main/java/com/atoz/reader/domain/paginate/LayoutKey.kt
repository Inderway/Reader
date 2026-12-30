package com.atoz.reader.domain.paginate

object LayoutKey {
    const val LINE_HEIGHT_RATIO = 1.5f
    // 段间额外空隙 = 0.9 × 字号。
    const val PARA_GAP_RATIO = 0.9f
    const val DEFAULT_FONT_ID = "SourceHanSansCN-Medium"

    /** 分页算法变更时递增，使旧布局键的缓存失效。 */
    const val PAGINATOR_VERSION = 1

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
