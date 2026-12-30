package com.atoz.reader.domain.replace

import com.atoz.reader.domain.search.SearchEngine
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplaceEngineTest {

    @Test
    fun findHitsIsCaseSensitiveAndStrictSubstring() {
        val text = "Apple apple APPLE a.c abc"
        assertEquals(1, ReplaceEngine.findHits(text, "apple").total)
        assertArrayEquals(intArrayOf(6), ReplaceEngine.findHits(text, "apple").hits)
        assertEquals(1, ReplaceEngine.findHits(text, "Apple").total)
        assertArrayEquals(intArrayOf(0), ReplaceEngine.findHits(text, "Apple").hits)
        val upper = ReplaceEngine.findHits(text, "APPLE")
        assertEquals(1, upper.total)
        assertArrayEquals(intArrayOf(12), upper.hits)
        // 正则元字符按字面匹配。
        assertArrayEquals(intArrayOf(18), ReplaceEngine.findHits(text, "a.c").hits)
        assertEquals(0, ReplaceEngine.findHits(text, "a.*c").total)
    }

    @Test
    fun findHitsEmptyQueryReturnsNothing() {
        val scan = ReplaceEngine.findHits("abc", "")
        assertEquals(0, scan.total)
        assertTrue(scan.hits.isEmpty())
    }

    @Test
    fun findHitsDropsHitsContainingNewline() {
        val text = "foo\nbar foo bar\r\nfoo\r\nbar"
        assertEquals(0, ReplaceEngine.findHits(text, "foo\nbar").total)
        assertEquals(0, ReplaceEngine.findHits(text, "oo\r\nb").total)
        assertEquals(3, ReplaceEngine.findHits(text, "foo").total)
        assertEquals(3, ReplaceEngine.findHits(text, "bar").total)
    }

    @Test
    fun findHitsReportsAllOffsetsInAscendingOrder() {
        val text = "aXbXcX"
        val scan = ReplaceEngine.findHits(text, "X")
        assertArrayEquals(intArrayOf(1, 3, 5), scan.hits)
        assertEquals(3, scan.total)
    }

    @Test
    fun findHitsTruncatesStoredOffsetsButKeepsTotal() {
        val text = "x".repeat(6000)
        val scan = ReplaceEngine.findHits(text, "x", limit = 10)
        assertEquals(6000, scan.total)
        assertEquals(10, scan.hits.size)
        assertArrayEquals(IntArray(10) { it * 1 }, scan.hits)

        val all = ReplaceEngine.findHits(text, "x", limit = Int.MAX_VALUE)
        assertEquals(6000, all.total)
        assertEquals(6000, all.hits.size)
        assertEquals(5999, all.hits.last())
    }

    @Test
    fun findHitsMatchesSearchEngineExactly() {
        val texts = listOf(
            "Apple apple APPLE apple\napple",
            "a\nb ab a\r\nb ab",
            "aaaa aaa aa",
            "Hello, world! Hello world hello",
            "第一段测试文本，测试测试。\n\n第二段 测试",
            "",
        )
        val queries = listOf("apple", "Apple", "ab", "aa", "测试", "a\nb", "", "zzz")
        for (text in texts) {
            for (query in queries) {
                val search = SearchEngine.search(text, query, limit = Int.MAX_VALUE)
                val scan = ReplaceEngine.findHits(text, query, limit = Int.MAX_VALUE)
                assertEquals("total mismatch for $query in $text", search.total, scan.total)
                assertArrayEquals(
                    "offsets mismatch for $query in $text",
                    search.hits.map { it.offset }.toIntArray(),
                    scan.hits,
                )
            }
        }
    }

    @Test
    fun buildReplacedTextReplacesAllHitsAndSupportsDeletion() {
        val text = "foo bar foo baz foo"
        val scan = ReplaceEngine.findHits(text, "foo")
        assertArrayEquals(intArrayOf(0, 8, 16), scan.hits)
        assertEquals("baz bar baz baz baz", ReplaceEngine.buildReplacedText(text, scan.hits, 3, "baz"))
        assertEquals(" bar  baz ", ReplaceEngine.buildReplacedText(text, scan.hits, 3, ""))
        assertEquals("foo bar foo baz foo", ReplaceEngine.buildReplacedText(text, IntArray(0), 3, "x"))
    }

    @Test
    fun buildReplacedTextUsesAllHitsBeyondStoredLimit() {
        val text = "a".repeat(20)
        val scan = ReplaceEngine.findHits(text, "a", limit = Int.MAX_VALUE)
        val replaced = ReplaceEngine.buildReplacedText(text, scan.hits, 1, "bc")
        assertEquals("bc".repeat(20), replaced)
    }

    @Test
    fun remapMapsOffsetsBeforeInsideAndAfterSingleHit() {
        // 原文本 01234AB6789 -> 替换 AB 为 WXYZ -> 01234WXYZ6789（长度 11 -> 13）
        val hits = intArrayOf(5)
        assertEquals(0, ReplaceEngine.remap(0, hits, 2, 4, 13))
        assertEquals(4, ReplaceEngine.remap(4, hits, 2, 4, 13))
        // 命中起点与命中内部都映射到替换段起点。
        assertEquals(5, ReplaceEngine.remap(5, hits, 2, 4, 13))
        assertEquals(5, ReplaceEngine.remap(6, hits, 2, 4, 13))
        // 命中终点及之后累加长度差 +2（原偏移 7 的 '6' 在新文本下标 9）。
        assertEquals(9, ReplaceEngine.remap(7, hits, 2, 4, 13))
        assertEquals(10, ReplaceEngine.remap(8, hits, 2, 4, 13))
        assertEquals(12, ReplaceEngine.remap(10, hits, 2, 4, 13))
        assertEquals(13, ReplaceEngine.remap(11, hits, 2, 4, 13))
        // 越界钳制。
        assertEquals(13, ReplaceEngine.remap(99, hits, 2, 4, 13))
        assertEquals(0, ReplaceEngine.remap(-5, hits, 2, 4, 13))
    }

    @Test
    fun remapHandlesMultipleHits() {
        // "ab--ab--ab" -> "x--x--x"（每处 -1）
        val text = "ab--ab--ab"
        val scan = ReplaceEngine.findHits(text, "ab")
        assertArrayEquals(intArrayOf(0, 4, 8), scan.hits)
        val replaced = ReplaceEngine.buildReplacedText(text, scan.hits, 2, "x")
        assertEquals("x--x--x", replaced)
        val newLen = replaced.length
        assertEquals(0, ReplaceEngine.remap(0, scan.hits, 2, 1, newLen))
        assertEquals(0, ReplaceEngine.remap(1, scan.hits, 2, 1, newLen))
        assertEquals(1, ReplaceEngine.remap(2, scan.hits, 2, 1, newLen))
        assertEquals(3, ReplaceEngine.remap(4, scan.hits, 2, 1, newLen))
        assertEquals(3, ReplaceEngine.remap(5, scan.hits, 2, 1, newLen))
        assertEquals(4, ReplaceEngine.remap(6, scan.hits, 2, 1, newLen))
        assertEquals(6, ReplaceEngine.remap(8, scan.hits, 2, 1, newLen))
        assertEquals(6, ReplaceEngine.remap(9, scan.hits, 2, 1, newLen))
        assertEquals(7, ReplaceEngine.remap(10, scan.hits, 2, 1, newLen))
    }

    @Test
    fun remapHandlesDeletion() {
        // "abcXXdefXXghi" 删除 XX -> "abcdefghi"（每处 -2）
        val text = "abcXXdefXXghi"
        val scan = ReplaceEngine.findHits(text, "XX")
        assertArrayEquals(intArrayOf(3, 8), scan.hits)
        val replaced = ReplaceEngine.buildReplacedText(text, scan.hits, 2, "")
        assertEquals("abcdefghi", replaced)
        assertEquals(0, ReplaceEngine.remap(0, scan.hits, 2, 0, replaced.length))
        assertEquals(3, ReplaceEngine.remap(3, scan.hits, 2, 0, replaced.length))
        assertEquals(3, ReplaceEngine.remap(4, scan.hits, 2, 0, replaced.length))
        assertEquals(3, ReplaceEngine.remap(5, scan.hits, 2, 0, replaced.length))
        assertEquals(6, ReplaceEngine.remap(8, scan.hits, 2, 0, replaced.length))
        assertEquals(6, ReplaceEngine.remap(9, scan.hits, 2, 0, replaced.length))
        assertEquals(6, ReplaceEngine.remap(10, scan.hits, 2, 0, replaced.length))
        assertEquals(9, ReplaceEngine.remap(13, scan.hits, 2, 0, replaced.length))
    }

    @Test
    fun remapWithoutHitsOnlyClamps() {
        assertEquals(5, ReplaceEngine.remap(5, IntArray(0), 2, 3, 10))
        assertEquals(10, ReplaceEngine.remap(20, IntArray(0), 2, 3, 10))
        assertEquals(0, ReplaceEngine.remap(-1, IntArray(0), 2, 3, 10))
    }

    @Test
    fun buildBookmarkExcerptTakesTwentyBeforeAndFortyAfter() {
        val text = "A".repeat(25) + "\n" + "B".repeat(40)
        val excerpt = ReplaceEngine.buildBookmarkExcerpt(text, 25)
        assertEquals("A".repeat(20) + " " + "B".repeat(39), excerpt)
        assertEquals(60, excerpt.length)
        assertTrue(!excerpt.contains('\n'))

        val atStart = ReplaceEngine.buildBookmarkExcerpt(text, 0)
        assertEquals(40, atStart.length)
        assertEquals("A".repeat(25) + " " + "B".repeat(14), atStart)

        assertEquals("", ReplaceEngine.buildBookmarkExcerpt("", 0))
    }

    @Test
    fun remapBookmarkRecomputesOffsetAndExcerptFromNewText() {
        // "01234AB6789" 替换 AB -> WXYZ 得 "01234WXYZ6789"
        val oldText = "01234AB6789"
        val scan = ReplaceEngine.findHits(oldText, "AB")
        val newText = ReplaceEngine.buildReplacedText(oldText, scan.hits, 2, "WXYZ")
        val before = ReplaceEngine.remapBookmark(1, scan.hits, 2, 4, newText)
        assertEquals(1, before.offset)
        assertEquals(newText, before.excerpt)

        // 落在命中内部的偏移取命中起点，并从替换后的内容开头重算上下文。
        val inside = ReplaceEngine.remapBookmark(6, scan.hits, 2, 4, newText)
        assertEquals(5, inside.offset)
        assertEquals("01234WXYZ6789", inside.excerpt)

        val after = ReplaceEngine.remapBookmark(10, scan.hits, 2, 4, newText)
        assertEquals(12, after.offset)
        // 偏移 12 在新文本中位于 "6789" 的 '9'，前面 20 字不足则从 0 开始。
        assertEquals(newText, after.excerpt)
    }

    @Test
    fun remapBookmarkExcerptSkipsNewlinesAndRespectsNewBounds() {
        val text = "line1\nline2\nTARGET rest of the text that is long enough to exceed forty chars"
        val scan = ReplaceEngine.findHits(text, "TARGET")
        val replaced = ReplaceEngine.buildReplacedText(text, scan.hits, 6, "X")
        val update = ReplaceEngine.remapBookmark(scan.hits[0], scan.hits, 6, 1, replaced)
        assertEquals(12, update.offset)
        assertTrue(update.excerpt.startsWith("line1 line2 ")) // 前 20 字不足，取全部前文并把换行替换为空格
        assertTrue(update.excerpt.contains("X rest of the text"))
        assertTrue(!update.excerpt.contains('\n'))
    }
}
