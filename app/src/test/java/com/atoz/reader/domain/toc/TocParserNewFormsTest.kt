package com.atoz.reader.domain.toc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TocParserNewFormsTest {

    @Test
    fun newVolumeFormsAreRecognizedAtLevelZero() {
        val lines = listOf(
            "卷一 序",
            "卷1 起",
            "集二 承",
            "部三 转",
            "篇四 合",
            "第一部 风起",
            "【第一卷】 云涌",
            "上部 天",
            "下部 地",
            "上卷 人",
            "下卷 和",
            "Volume 1 Start",
            "VOL.2 Next",
            "vol 3 Last",
        )
        val text = lines.joinToString("\n\n")
        val items = TocParser.parse(text)
        val expectedTitles = lines.map { if (it == "【第一卷】 云涌") "第一卷 云涌" else it }
        assertEquals(expectedTitles, items.map { it.title })
        assertEquals(List(lines.size) { 0 }, items.map { it.level })
    }

    @Test
    fun decorationPrefixesAreRecognized() {
        val text = "◆第一章 开始\n\n正文\n\n【第二章】 继续\n\n正文\n\n（第三部） 风暴"
        val items = TocParser.parse(text)
        assertEquals(listOf("第一章 开始", "第二章 继续", "第三部 风暴"), items.map { it.title })
        assertEquals(listOf(1, 1, 0), items.map { it.level })
        assertEquals(0, items[0].offset)
        assertEquals(text.indexOf("【第二章】"), items[1].offset)
    }

    @Test
    fun fullWidthSpaceBetweenNumberAndSuffixIsAccepted() {
        val text = "第1　章 甲\n\n正文\n\n第1　卷 乙\n\n正文\n\n第2　节 丙"
        val items = TocParser.parse(text)
        assertEquals(listOf("第1 章 甲", "第1 卷 乙", "第2 节 丙"), items.map { it.title })
        assertEquals(listOf(1, 0, 2), items.map { it.level })
    }

    @Test
    fun longBodyLineStartingWithVolumeKeywordIsNotToc() {
        val longLine = "卷一 " + "长".repeat(45)
        assertTrue(longLine.length > TocParser.TITLE_MAX_LENGTH)
        val text = "$longLine\n\n第一章 真标题\n\n正文\n\n第二章 真标题二"
        val items = TocParser.parse(text)
        assertEquals(listOf("第一章 真标题", "第二章 真标题二"), items.map { it.title })
    }

    @Test
    fun titleExactlyFortyCodePointsCanStillMatchShortVolumeForm() {
        val title = "卷一 " + "长".repeat(36) + "尾"
        assertEquals(40, title.codePointCount(0, title.length))
        val text = "$title\n\n第一章 真标题"
        val items = TocParser.parse(text)
        assertEquals(listOf(title, "第一章 真标题"), items.map { it.title })
        assertEquals(0, items[0].level)
    }

    @Test
    fun existingFormsRemainRecognized() {
        val lines = listOf(
            "第一章 甲",
            "第1章 乙",
            "第1 章 丙",
            "第 1 章 丁",
            "第一卷 戊",
            "第三部 己",
            "序章",
            "楔子",
            "番外 一",
            "Chapter 3 Last",
        )
        val items = TocParser.parse(lines.joinToString("\n\n"))
        assertEquals(lines, items.map { it.title })
        assertEquals(listOf(1, 1, 1, 1, 0, 0, 1, 1, 1, 1), items.map { it.level })
    }
}
