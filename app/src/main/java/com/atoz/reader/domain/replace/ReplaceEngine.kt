package com.atoz.reader.domain.replace

import com.atoz.reader.domain.search.HitScanner
import kotlin.math.max
import kotlin.math.min

class HitScan(
    val hits: IntArray,
    val total: Int,
)

/**
 * 替换与锚点/书签重映射的纯计算部分。命中规则复用搜索的 HitScanner，保证搜索与替换看到的命中完全一致。
 */
object ReplaceEngine {
    const val HITS_BLOB_LIMIT = 5000
    private const val BOOKMARK_BEFORE_CHARS = 20
    private const val BOOKMARK_AFTER_CHARS = 40

    fun findHits(text: CharSequence, query: String, limit: Int = HITS_BLOB_LIMIT): HitScan {
        val scan = HitScanner.scan(text, query, limit)
        return HitScan(scan.offsets, scan.total)
    }

    /** 按升序命中偏移生成替换后的文本；替换目标为空串即删除命中内容。 */
    fun buildReplacedText(
        text: CharSequence,
        hits: IntArray,
        queryLen: Int,
        replacement: String,
    ): String {
        if (hits.isEmpty()) return text.toString()
        val builder = StringBuilder(max(16, text.length + hits.size * (replacement.length - queryLen)))
        var previous = 0
        for (hit in hits) {
            if (hit < previous) continue
            builder.append(text, previous, hit)
            builder.append(replacement)
            previous = hit + queryLen
        }
        if (previous < text.length) {
            builder.append(text, previous, text.length)
        }
        return builder.toString()
    }

    /**
     * 锚点与书签共用的重映射：命中结束位置在偏移之前的累加长度差；
     * 偏移落在命中内部（含命中起点）时取该命中起点加上之前的累计差；最后钳制到 [0, newLength]。
     */
    fun remap(
        oldOffset: Int,
        hits: IntArray,
        queryLen: Int,
        replacementLen: Int,
        newLength: Int,
    ): Int {
        var newOffset = oldOffset
        val delta = replacementLen - queryLen
        for (hit in hits) {
            val hitEnd = hit + queryLen
            if (hitEnd <= oldOffset) {
                newOffset += delta
            } else if (hit <= oldOffset) {
                // oldOffset 落在 [hit, hitEnd) 内：映射到替换段起点 + 之前的累计长度差。
                newOffset = hit + (newOffset - oldOffset)
                break
            } else {
                break
            }
        }
        return newOffset.coerceIn(0, newLength.coerceAtLeast(0))
    }

    /** 书签上下文：偏移前 20 字 + 偏移起 40 字，换行替换为空格。 */
    fun buildBookmarkExcerpt(text: CharSequence, offset: Int): String {
        if (text.isEmpty()) return ""
        val safeOffset = offset.coerceIn(0, text.length)
        val start = max(0, safeOffset - BOOKMARK_BEFORE_CHARS)
        val end = min(text.length, safeOffset + BOOKMARK_AFTER_CHARS)
        return text.subSequence(start, end).toString()
            .replace('\n', ' ')
            .replace('\r', ' ')
    }

    data class BookmarkUpdate(val offset: Int, val excerpt: String)

    fun remapBookmark(
        oldOffset: Int,
        hits: IntArray,
        queryLen: Int,
        replacementLen: Int,
        newText: CharSequence,
    ): BookmarkUpdate {
        val newOffset = remap(oldOffset, hits, queryLen, replacementLen, newText.length)
        return BookmarkUpdate(newOffset, buildBookmarkExcerpt(newText, newOffset))
    }
}
