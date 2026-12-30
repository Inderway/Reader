package com.atoz.reader.domain.toc

import org.junit.Assert.assertEquals
import org.junit.Test

class TocCleanTitleTest {

    @Test
    fun userBookVolumeAndChapterLines() {
        val text = "★☆【第十三卷　比翼双飞】☆★\n第一章 道胎魔种"
        val items = TocParser.parse(text)
        assertEquals(2, items.size)
        assertEquals("第十三卷 比翼双飞", items[0].title)
        assertEquals(0, items[0].level)
        assertEquals(0, items[0].offset)
        assertEquals("第一章 道胎魔种", items[1].title)
        assertEquals(1, items[1].level)
        assertEquals(text.indexOf("第一章"), items[1].offset)

        val normalized = TocParser.normalizeLevels(items)
        assertEquals(listOf(0, 1), normalized.map { it.level })
        assertEquals(listOf("第十三卷 比翼双飞", "第一章 道胎魔种"), normalized.map { it.title })
    }

    @Test
    fun cleanTitleCases() {
        assertEquals("第十三卷 比翼双飞", TocParser.cleanTitle("★☆【第十三卷　比翼双飞】☆★"))
        assertEquals("第一卷 标题", TocParser.cleanTitle("【第一卷】标题"))
        assertEquals("第二章 风起", TocParser.cleanTitle("◆第二章　风起"))
        assertEquals("第一章 道胎魔种", TocParser.cleanTitle("第一章 道胎魔种"))
    }

    @Test
    fun cleanTitleStripsClosingBracketsAndCollapsesWhitespace() {
        assertEquals("第三部 风暴", TocParser.cleanTitle("（第三部） 风暴"))
        assertEquals("第二章 继续", TocParser.cleanTitle("『第二章』\t继续"))
        assertEquals("Volume 1 Start", TocParser.cleanTitle("《Volume 1》 Start"))
        assertEquals("第一卷 标题", TocParser.cleanTitle("  【第一卷】  标题  "))
    }

    @Test
    fun cachedCleanedTitleStillResolvesLevel() {
        assertEquals(0, TocParser.levelOfTitle("第十三卷 比翼双飞"))
        assertEquals(1, TocParser.levelOfTitle("第一章 道胎魔种"))
    }
}
