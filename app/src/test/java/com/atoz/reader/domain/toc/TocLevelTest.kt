package com.atoz.reader.domain.toc

import com.atoz.reader.domain.model.TocItem
import org.junit.Assert.assertEquals
import org.junit.Test

class TocLevelTest {

    @Test
    fun volumeSuffixesAreLevelZero() {
        assertEquals(0, TocParser.levelOfTitle("第一卷 起始"))
        assertEquals(0, TocParser.levelOfTitle("第2集 风起"))
        assertEquals(0, TocParser.levelOfTitle("第3部 长夜"))
        assertEquals(0, TocParser.levelOfTitle("第4篇 终局"))
        assertEquals(0, TocParser.levelOfTitle("第 9 卷 带空格"))
    }

    @Test
    fun newVolumeFormsAreLevelZero() {
        assertEquals(0, TocParser.levelOfTitle("卷一 序"))
        assertEquals(0, TocParser.levelOfTitle("卷1"))
        assertEquals(0, TocParser.levelOfTitle("集二"))
        assertEquals(0, TocParser.levelOfTitle("部三"))
        assertEquals(0, TocParser.levelOfTitle("篇四"))
        assertEquals(0, TocParser.levelOfTitle("第一部"))
        assertEquals(0, TocParser.levelOfTitle("【第一卷】 起始"))
        assertEquals(0, TocParser.levelOfTitle("上部"))
        assertEquals(0, TocParser.levelOfTitle("下部"))
        assertEquals(0, TocParser.levelOfTitle("上卷"))
        assertEquals(0, TocParser.levelOfTitle("下卷"))
        assertEquals(0, TocParser.levelOfTitle("Volume 1 Start"))
        assertEquals(0, TocParser.levelOfTitle("VOL.2 Next"))
        assertEquals(0, TocParser.levelOfTitle("vol 3 Last"))
    }

    @Test
    fun decorationAndFullWidthSpaceLevels() {
        assertEquals(1, TocParser.levelOfTitle("◆第一章 开始"))
        assertEquals(1, TocParser.levelOfTitle("【第二章】 继续"))
        assertEquals(0, TocParser.levelOfTitle("（第三部） 风暴"))
        assertEquals(1, TocParser.levelOfTitle("第1　章 甲"))
        assertEquals(0, TocParser.levelOfTitle("第1　卷 乙"))
        assertEquals(2, TocParser.levelOfTitle("第2　节 丙"))
    }

    @Test
    fun chapterAndHuiAreLevelOne() {
        assertEquals(1, TocParser.levelOfTitle("第一章 开始"))
        assertEquals(1, TocParser.levelOfTitle("第2章 继续"))
        assertEquals(1, TocParser.levelOfTitle("第3回 回合"))
        assertEquals(1, TocParser.levelOfTitle("第 10 章 带空格"))
        assertEquals(1, TocParser.levelOfTitle("第一百零二章：大结局"))
    }

    @Test
    fun sectionIsLevelTwo() {
        assertEquals(2, TocParser.levelOfTitle("第一节 小节"))
        assertEquals(2, TocParser.levelOfTitle("第 2 节 带空格"))
    }

    @Test
    fun specialTitlesAreLevelOne() {
        listOf("序章", "序言", "楔子", "前言", "引子", "尾声", "后记", "番外 一", "终章").forEach { title ->
            assertEquals(title, 1, TocParser.levelOfTitle(title))
        }
    }

    @Test
    fun englishChapterTitlesAreLevelOne() {
        assertEquals(1, TocParser.levelOfTitle("Chapter 1 Start"))
        assertEquals(1, TocParser.levelOfTitle("CHAPTER 3 Last"))
        assertEquals(1, TocParser.levelOfTitle("chapter IV Next"))
    }

    @Test
    fun unrecognizedTitleDefaultsToLevelOne() {
        assertEquals(1, TocParser.levelOfTitle("普通标题"))
        assertEquals(1, TocParser.levelOfTitle(""))
    }

    @Test
    fun parseFillsLevelFromTitle() {
        val text = listOf(
            "第一卷 起始",
            "第一章 开端",
            "第一节 小节",
            "第二章 发展",
            "第3回 转折",
            "序章",
            "Chapter 1 Start",
        ).joinToString("\n\n")
        val items = TocParser.parse(text)
        assertEquals(listOf(0, 1, 2, 1, 1, 1, 1), items.map { it.level })
    }

    @Test
    fun normalizeLevelsShiftsUniformLevelsToZero() {
        val uniform = listOf(
            TocItem(offset = 0, title = "第一章", ordinal = 0, level = 1),
            TocItem(offset = 10, title = "第二章", ordinal = 1, level = 1),
        )
        assertEquals(listOf(0, 0), TocParser.normalizeLevels(uniform).map { it.level })

        val sectionsOnly = listOf(
            TocItem(offset = 0, title = "第一节", ordinal = 0, level = 2),
            TocItem(offset = 10, title = "第二节", ordinal = 1, level = 2),
        )
        assertEquals(listOf(0, 0), TocParser.normalizeLevels(sectionsOnly).map { it.level })
    }

    @Test
    fun normalizeLevelsKeepsRelativeOrderAndMinimumZero() {
        val mixed = listOf(
            TocItem(offset = 0, title = "第一章", ordinal = 0, level = 1),
            TocItem(offset = 10, title = "第一节", ordinal = 1, level = 2),
            TocItem(offset = 20, title = "第二节", ordinal = 2, level = 2),
            TocItem(offset = 30, title = "第二章", ordinal = 3, level = 1),
        )
        val normalized = TocParser.normalizeLevels(mixed)
        assertEquals(listOf(0, 1, 1, 0), normalized.map { it.level })
        assertEquals(mixed.map { it.offset }, normalized.map { it.offset })
        assertEquals(mixed.map { it.title }, normalized.map { it.title })
        assertEquals(mixed.map { it.ordinal }, normalized.map { it.ordinal })

        val withVolume = listOf(
            TocItem(offset = 0, title = "第一卷", ordinal = 0, level = 0),
            TocItem(offset = 10, title = "第一章", ordinal = 1, level = 1),
            TocItem(offset = 20, title = "第一节", ordinal = 2, level = 2),
        )
        assertEquals(listOf(0, 1, 2), TocParser.normalizeLevels(withVolume).map { it.level })
    }

    @Test
    fun normalizeLevelsHandlesEmptyList() {
        assertEquals(emptyList<TocItem>(), TocParser.normalizeLevels(emptyList()))
    }
}
