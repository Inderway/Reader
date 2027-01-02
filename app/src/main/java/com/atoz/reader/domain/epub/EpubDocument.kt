package com.atoz.reader.domain.epub

import com.atoz.reader.domain.model.TocItem

/** 正文中的图片占位符（单独占一行，绘制时由图片块替代）。 */
const val EPUB_IMAGE_PLACEHOLDER: Char = '\uFFFC'

/** 占位符在书签/搜索等展示文本中的替换文案。 */
const val EPUB_IMAGE_LABEL: String = "［图片］"

/** 提取出的每个文字段落自动加的前缀（两个全角空格，图片行不加）。 */
const val EPUB_PARAGRAPH_INDENT: String = "\u3000\u3000"

/** 正文图片引用：offset 为占位符在全文 text 中的偏移，entryName 为 zip 内条目名。 */
data class EpubImageRef(val offset: Int, val entryName: String)

/** 章节锚点（可选）：spineIndex 为章节在 spine 中的下标，id 为锚点 id，offset 为全文偏移。 */
data class EpubChapterAnchor(val spineIndex: Int, val id: String, val offset: Int)

data class EpubDocument(
    /** 全文纯文本，段落之间用 '\n' 分隔。 */
    val text: String,
    /** 已换算成全文偏移；level 从 0 开始（最浅层归一化为 0）。 */
    val toc: List<TocItem>,
    /** dc:title（去空白后为空时为 null）。 */
    val title: String?,
    /** 封面图片在 zip 内的条目名。 */
    val coverEntry: String?,
    val images: List<EpubImageRef>,
)

/** EPUB 解析失败（不是 zip、缺 container/OPF、损坏或受保护）。 */
class EpubFormatException(message: String) : Exception(message)
