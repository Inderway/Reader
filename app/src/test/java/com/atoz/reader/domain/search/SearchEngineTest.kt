package com.atoz.reader.domain.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchEngineTest {

    @Test
    fun emptyQueryReturnsEmptyOutcome() {
        val outcome = SearchEngine.search("一些文本", "")
        assertEquals(0, outcome.total)
        assertTrue(outcome.hits.isEmpty())
    }

    @Test
    fun searchIsCaseSensitive() {
        val text = "Apple apple APPLE"
        val lower = SearchEngine.search(text, "apple")
        assertEquals(1, lower.total)
        assertEquals(6, lower.hits[0].offset)
        assertEquals("apple", lower.hits[0].match)

        val upper = SearchEngine.search(text, "Apple")
        assertEquals(1, upper.total)
        assertEquals(0, upper.hits[0].offset)
    }

    @Test
    fun searchIsStrictSubstringNotRegex() {
        val text = "a.c abc a+c"
        val outcome = SearchEngine.search(text, "a.c")
        assertEquals(1, outcome.total)
        assertEquals(0, outcome.hits[0].offset)
        assertEquals("a.c", outcome.hits[0].match)

        assertEquals(0, SearchEngine.search(text, "a.*c").total)
    }

    @Test
    fun hitsContainingNewlineAreDropped() {
        val text = "foo\nbar foo bar"
        // "foo\nbar" 跨换行，必须丢弃。
        assertEquals(0, SearchEngine.search(text, "foo\nbar").total)
        assertEquals(0, SearchEngine.search(text, "o\nb").total)
        assertEquals(2, SearchEngine.search(text, "foo").total)
        val bar = SearchEngine.search(text, "bar")
        assertEquals(2, bar.total)
        assertTrue(bar.hits.all { it.before.indexOf('\n') < 0 && it.after.indexOf('\n') < 0 })
    }

    @Test
    fun crlfCrossingHitsAreDropped() {
        val text = "foo\r\nbar"
        assertEquals(0, SearchEngine.search(text, "foo\r\nbar").total)
        assertEquals(0, SearchEngine.search(text, "oo\r").total)
        assertEquals(1, SearchEngine.search(text, "bar").total)
    }

    @Test
    fun contextIsTruncatedToThirtyCharsEachSide() {
        val text = "A".repeat(40) + "TARGET" + "B".repeat(40)
        val outcome = SearchEngine.search(text, "TARGET")
        assertEquals(1, outcome.total)
        val hit = outcome.hits[0]
        assertEquals(40, hit.offset)
        assertEquals("A".repeat(30), hit.before)
        assertEquals("TARGET", hit.match)
        assertEquals("B".repeat(30), hit.after)
    }

    @Test
    fun contextNearTextEdgesIsShortened() {
        val hit = SearchEngine.search("abcQdef", "Q").hits[0]
        assertEquals("abc", hit.before)
        assertEquals("def", hit.after)
    }

    @Test
    fun newlinesInContextAreReplacedWithSpaces() {
        val text = "0123456789\nabcdefghijQklmnopqrst\n0123456789"
        val hit = SearchEngine.search(text, "Q").hits[0]
        assertEquals("0123456789 abcdefghij", hit.before)
        assertEquals("klmnopqrst 0123456789", hit.after)
        assertFalse(hit.before.contains('\n'))
        assertFalse(hit.after.contains('\n'))
    }

    @Test
    fun totalCountsBeyondStoredLimit() {
        val text = "x".repeat(6000)
        val outcome = SearchEngine.search(text, "x")
        assertEquals(6000, outcome.total)
        assertEquals(SearchEngine.DEFAULT_LIMIT, outcome.hits.size)
        assertEquals(0, outcome.hits.first().offset)
        assertEquals(4999, outcome.hits.last().offset)
        assertEquals(4999, outcome.hits.last().ordinal)

        val limited = SearchEngine.search(text, "x", limit = 10)
        assertEquals(6000, limited.total)
        assertEquals(10, limited.hits.size)
        assertEquals(9, limited.hits.last().offset)
    }

    @Test
    fun progressCallbackIsMonotonicAndEndsAtOne() {
        val text = ("a".repeat(100_000) + "Q").repeat(3)
        val progress = mutableListOf<Float>()
        val outcome = SearchEngine.search(text, "Q", onProgress = { progress.add(it) })
        assertEquals(3, outcome.total)
        assertTrue(progress.size >= 3)
        for (i in 1 until progress.size) {
            assertTrue(progress[i] >= progress[i - 1])
        }
        assertEquals(1f, progress.last(), 0f)
        assertTrue(progress.dropLast(1).all { it in 0f..1f })
    }

    @Test
    fun shouldCancelStopsScanning() {
        val text = "Q".repeat(1000)
        var calls = 0
        val outcome = SearchEngine.search(text, "Q", shouldCancel = { ++calls > 5 })
        assertTrue(outcome.total < 1000)
        assertTrue(outcome.hits.size <= outcome.total)
    }
}
