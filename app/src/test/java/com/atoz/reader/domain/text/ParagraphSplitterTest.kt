package com.atoz.reader.domain.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ParagraphSplitterTest {

    private fun splits(text: String): List<String> =
        ParagraphSplitter.split(text).map { text.substring(it.first, it.last + 1) }

    @Test
    fun emptyAndWhitespaceOnlyTextProduceNoParagraphs() {
        assertTrue(ParagraphSplitter.split("").isEmpty())
        assertTrue(ParagraphSplitter.split("   \n\t\n\u3000  ").isEmpty())
    }

    @Test
    fun singleLineIsOneParagraph() {
        val text = "只有一个段落"
        assertEquals(listOf(text), splits(text))
    }

    @Test
    fun singleNewlineSeparatesParagraphs() {
        val text = "第一行\n第二行"
        val ranges = ParagraphSplitter.split(text)
        assertEquals(2, ranges.size)
        assertEquals(0, ranges[0].first)
        assertEquals(2, ranges[0].last)
        assertEquals(4, ranges[1].first)
        assertEquals(text.length - 1, ranges[1].last)
        assertEquals(listOf("第一行", "第二行"), splits(text))
    }

    @Test
    fun blankLineSplitsParagraphs() {
        val text = "第一段\n\n第二段"
        val ranges = ParagraphSplitter.split(text)
        assertEquals(2, ranges.size)
        assertEquals("第一段", text.substring(ranges[0].first, ranges[0].last + 1))
        assertEquals("第二段", text.substring(ranges[1].first, ranges[1].last + 1))
        // 段落分隔本身不属于任何段落："第一段"(0..2) + "\n\n"(3..4) 后第二段从 5 开始。
        assertEquals(5, ranges[1].first)
    }

    @Test
    fun whitespaceOnlyLinesActAsSeparators() {
        val text = "甲\n \n\t\n\u3000\n乙"
        assertEquals(listOf("甲", "乙"), splits(text))
    }

    @Test
    fun whitespaceOnlyLineSplitsEvenWithSingleNewlinesAround() {
        assertEquals(listOf("a", "b"), splits("a\n   \nb"))
    }

    @Test
    fun consecutiveBlankLinesProduceNoEmptyParagraphs() {
        val text = "a\n\n\n\n\nb"
        assertEquals(listOf("a", "b"), splits(text))
        assertEquals(2, ParagraphSplitter.split(text).size)
    }

    @Test
    fun leadingAndTrailingBlankLinesAreIgnored() {
        val text = "\n\n  第一段  \n\n\n"
        val ranges = ParagraphSplitter.split(text)
        assertEquals(1, ranges.size)
        assertEquals("  第一段  ", text.substring(ranges[0].first, ranges[0].last + 1))
    }

    @Test
    fun crlfIsTreatedAsSingleNewline() {
        assertEquals(listOf("a", "b"), splits("a\r\nb"))

        val text = "a\r\nb\r\n\r\nc"
        val ranges = ParagraphSplitter.split(text)
        assertEquals(3, ranges.size)
        assertEquals("a", text.substring(ranges[0].first, ranges[0].last + 1))
        assertEquals("b", text.substring(ranges[1].first, ranges[1].last + 1))
        assertEquals("c", text.substring(ranges[2].first, ranges[2].last + 1))
    }

    @Test
    fun loneCrIsAlsoANewline() {
        val text = "a\r\rb"
        assertEquals(listOf("a", "b"), splits(text))
    }

    @Test
    fun lastLineWithoutTerminatorKeepsItsLastCharacter() {
        val text = "甲\n乙丙"
        val ranges = ParagraphSplitter.split(text)
        assertEquals(2, ranges.size)
        assertEquals(text.length - 1, ranges[1].last)
        assertEquals(listOf("甲", "乙丙"), splits(text))
    }

    @Test
    fun firstIndexAtOrAfterFindsIntersectingParagraph() {
        val paragraphs = ParagraphSplitter.split("aaa\n\nbbb\n\nccc")
        // aaa = 0..2, bbb = 5..7, ccc = 10..12
        assertEquals(0, ParagraphSplitter.firstIndexAtOrAfter(paragraphs, 0))
        assertEquals(0, ParagraphSplitter.firstIndexAtOrAfter(paragraphs, 2))
        assertEquals(1, ParagraphSplitter.firstIndexAtOrAfter(paragraphs, 3))
        assertEquals(1, ParagraphSplitter.firstIndexAtOrAfter(paragraphs, 5))
        assertEquals(2, ParagraphSplitter.firstIndexAtOrAfter(paragraphs, 8))
        assertEquals(2, ParagraphSplitter.firstIndexAtOrAfter(paragraphs, 12))
        assertEquals(3, ParagraphSplitter.firstIndexAtOrAfter(paragraphs, 13))
    }
}
