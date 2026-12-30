package com.atoz.reader.domain.toc

import com.atoz.reader.domain.model.TocItem
import org.junit.Assert.assertEquals
import org.junit.Test

class TocIndexTest {

    private val items = listOf(
        TocItem(offset = 100, title = "第一章", ordinal = 0),
        TocItem(offset = 500, title = "第二章", ordinal = 1),
        TocItem(offset = 900, title = "第三章", ordinal = 2),
    )

    @Test
    fun pageBeforeFirstChapterReturnsMinusOne() {
        assertEquals(-1, currentTocIndex(items, 99))
        assertEquals(-1, currentTocIndex(items, 0))
        assertEquals(-1, currentTocIndex(items, -1))
    }

    @Test
    fun pageInsideChapterReturnsThatChapter() {
        assertEquals(0, currentTocIndex(items, 100))
        assertEquals(0, currentTocIndex(items, 499))
        assertEquals(1, currentTocIndex(items, 501))
        assertEquals(1, currentTocIndex(items, 899))
    }

    @Test
    fun offsetExactlyEqualToItemReturnsThatItem() {
        assertEquals(1, currentTocIndex(items, 500))
        assertEquals(2, currentTocIndex(items, 900))
    }

    @Test
    fun pageInLastChapterOrAfterReturnsLastIndex() {
        assertEquals(2, currentTocIndex(items, 901))
        assertEquals(2, currentTocIndex(items, 99999))
    }

    @Test
    fun emptyListReturnsMinusOne() {
        assertEquals(-1, currentTocIndex(emptyList(), 0))
        assertEquals(-1, currentTocIndex(emptyList(), 12345))
    }
}
