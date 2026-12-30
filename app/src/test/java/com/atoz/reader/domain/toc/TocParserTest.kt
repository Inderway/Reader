package com.atoz.reader.domain.toc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TocParserTest {

    @Test
    fun chineseChapterPatternMatchesAllVolumeSuffixes() {
        val lines = listOf(
            "第一章 开始",
            "第2章 继续",
            "第3节 小节",
            "第4回 回合",
            "第5卷 卷名",
            "第6集 集名",
            "第7部 部名",
            "第8篇 篇名",
            "第一百零二章：大结局",
            "第9 章 数字与章之间有空格",
            "第 10 章 数字两侧都有空格",
        )
        val text = lines.joinToString("\n\n")
        val items = TocParser.parse(text)
        assertEquals(lines.size, items.size)
        assertEquals("第一章 开始", items[0].title)
        assertEquals("第一百零二章：大结局", items[8].title)
        assertEquals("第9 章 数字与章之间有空格", items[9].title)
        assertEquals("第 10 章 数字两侧都有空格", items[10].title)
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10), items.map { it.ordinal })
    }

    @Test
    fun chineseChapterPatternRequiresNumeralAndSuffix() {
        assertFalse(TocParser.CHAPTER_PATTERN.containsMatchIn("第章 缺少数字"))
        assertFalse(TocParser.CHAPTER_PATTERN.containsMatchIn("第9页 不是章节"))
        assertFalse(TocParser.CHAPTER_PATTERN.containsMatchIn("第 9 页 后缀不是章节字"))
    }

    @Test
    fun spacedChapterFormsAreRecognized() {
        val text = "第1 章 甲\n\n正文\n\n第 2 章 乙\n\n正文\n\n第 12 章 丙\n\n正文"
        val items = TocParser.parse(text)
        assertEquals(listOf("第1 章 甲", "第 2 章 乙", "第 12 章 丙"), items.map { it.title })
        assertEquals(text.indexOf("第1 章"), items[0].offset)
        assertEquals(text.indexOf("第 2 章"), items[1].offset)
        assertEquals(text.indexOf("第 12 章"), items[2].offset)
    }

    @Test
    fun specialPatternMatches() {
        val text = "序章\n\n正文一\n\n番外 一\n\n正文二\n\n终章"
        val items = TocParser.parse(text)
        assertEquals(listOf("序章", "番外 一", "终章"), items.map { it.title })
        assertEquals(text.indexOf("序章"), items[0].offset)
        assertEquals(text.indexOf("番外 一"), items[1].offset)
        assertEquals(text.indexOf("终章"), items[2].offset)
    }

    @Test
    fun englishPatternMatches() {
        val text = "Chapter 1 Start\n\nbody\n\nchapter IV Next\n\nbody\n\nCHAPTER 3 Last"
        val items = TocParser.parse(text)
        assertEquals(listOf("Chapter 1 Start", "chapter IV Next", "CHAPTER 3 Last"), items.map { it.title })
    }

    @Test
    fun englishPatternRequiresSpaceAndKnownSuffix() {
        assertTrue(TocParser.ENGLISH_PATTERN.containsMatchIn("Chapter 12"))
        assertFalse(TocParser.ENGLISH_PATTERN.containsMatchIn("Chapter Twelve"))
        assertFalse(TocParser.ENGLISH_PATTERN.containsMatchIn("Chapter1"))
        assertFalse(TocParser.ENGLISH_PATTERN.containsMatchIn("chapter one"))
    }

    @Test
    fun titleIsTrimmedAndTruncatedToFortyChars() {
        val longTitle = "第一章 " + "长".repeat(60)
        val text = "  $longTitle  \n\n正文\n\n第2章 短标题"
        val items = TocParser.parse(text)
        assertEquals(2, items.size)
        assertEquals(40, items[0].title.length)
        assertEquals(longTitle.take(40), items[0].title)
        assertEquals("第2章 短标题", items[1].title)
        assertEquals(text.indexOf("第一章"), items[0].offset)
    }

    @Test
    fun titleTruncatesByCodePointsWithoutSplittingSurrogatePairs() {
        val emojiTitle = "Chapter 1 " + "😀".repeat(50)
        val text = "$emojiTitle\n\n正文\n\n第2章 短标题"
        val items = TocParser.parse(text)
        assertEquals(2, items.size)
        val title = items[0].title
        assertEquals(40, title.codePointCount(0, title.length))
        assertEquals(emojiTitle.codePointCount(0, emojiTitle.length).coerceAtMost(40), title.codePointCount(0, title.length))
        // 末尾不得是孤立的高位代理项（截断不得切开代理对）。
        assertFalse(Character.isHighSurrogate(title.last()))
        assertTrue(title.startsWith("Chapter 1 "))
        // 逐码点比较，确认没有截断在代理对中间。
        assertEquals(
            emojiTitle.codePoints().limit(40).toArray().toList(),
            title.codePoints().toArray().toList(),
        )
        assertEquals("第2章 短标题", items[1].title)
    }

    @Test
    fun fewerThanTwoMatchesReturnEmpty() {
        assertTrue(TocParser.parse("普通正文\n没有标题").isEmpty())
        assertTrue(TocParser.parse("第一章 只有一条\n\n正文").isEmpty())
        // 两条都不够时也返回空。
        assertTrue(TocParser.parse("").isEmpty())
    }

    @Test
    fun crlfLineEndingsAreHandled() {
        val text = "第一章 甲\r\n正文内容\r\n第2章 乙\r\n正文"
        val items = TocParser.parse(text)
        assertEquals(2, items.size)
        assertEquals("第一章 甲", items[0].title)
        assertEquals("第2章 乙", items[1].title)
        assertEquals(0, items[0].offset)
        assertEquals(text.indexOf("第2章"), items[1].offset)
        assertFalse(items.any { it.title.contains('\r') })
    }

    @Test
    fun indentedHeadingsAreRecognizedWithOffsetAtFirstVisibleChar() {
        val text = "　　Chapter 1 Start\n\n正文\n\n　第2章 继续"
        val items = TocParser.parse(text)
        assertEquals(2, items.size)
        assertEquals("Chapter 1 Start", items[0].title)
        assertEquals(text.indexOf("Chapter"), items[0].offset)
        assertEquals("第2章 继续", items[1].title)
        assertEquals(text.indexOf("第2章"), items[1].offset)
    }

    @Test
    fun headingInMiddleOfLineIsNotRecognized() {
        val text = "他说：“第一章 不是目录”\n\n第一章 真标题\n\n这行提到第2章 但不在行首\n\n第2章 真标题"
        val items = TocParser.parse(text)
        assertEquals(listOf("第一章 真标题", "第2章 真标题"), items.map { it.title })
        assertEquals(text.indexOf("第一章 真标题"), items[0].offset)
        assertEquals(text.indexOf("第2章 真标题"), items[1].offset)
    }

    @Test
    fun headingOnLaterLineWithoutBlankLineIsStillLineAnchored() {
        // 规则按“行首”识别，不要求标题前必须是空行；正文中的行首章节行照样命中。
        val text = "这是正文\n第2章 行首标题\n还有正文\n这是正文第3章 非行首\n第3章 行首标题"
        val items = TocParser.parse(text)
        assertEquals(listOf("第2章 行首标题", "第3章 行首标题"), items.map { it.title })
        assertEquals(text.indexOf("第2章 行首标题"), items[0].offset)
        assertEquals(text.indexOf("第3章 行首标题"), items[1].offset)
    }

    @Test
    fun loneCarriageReturnIsTreatedAsLineBreak() {
        val text = "第一章 甲\r正文\r第2章 乙"
        val items = TocParser.parse(text)
        assertEquals(listOf("第一章 甲", "第2章 乙"), items.map { it.title })
        assertEquals(text.indexOf("第2章"), items[1].offset)
    }
}
