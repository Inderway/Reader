package com.atoz.reader.domain.paginate

import org.junit.Assert.assertEquals
import org.junit.Test

class AnchorLocatorTest {

    @Test
    fun clampAnchorKeepsInRangeValues() {
        assertEquals(0, AnchorLocator.clampAnchor(0L, 100))
        assertEquals(50, AnchorLocator.clampAnchor(50L, 100))
        assertEquals(100, AnchorLocator.clampAnchor(100L, 100))
    }

    @Test
    fun clampAnchorBoundsOutOfRangeValues() {
        assertEquals(0, AnchorLocator.clampAnchor(-5L, 100))
        assertEquals(0, AnchorLocator.clampAnchor(Long.MIN_VALUE, 100))
        assertEquals(100, AnchorLocator.clampAnchor(101L, 100))
        assertEquals(100, AnchorLocator.clampAnchor(Long.MAX_VALUE, 100))
    }

    @Test
    fun clampAnchorHandlesEmptyText() {
        assertEquals(0, AnchorLocator.clampAnchor(10L, 0))
        assertEquals(0, AnchorLocator.clampAnchor(0L, -1))
    }

    @Test
    fun locatePageFindsContainingPage() {
        val index = PageIndex.fromOffsets(intArrayOf(0, 10, 20, 30))
        assertEquals(0, AnchorLocator.locatePage(index, 0))
        assertEquals(0, AnchorLocator.locatePage(index, 9))
        assertEquals(1, AnchorLocator.locatePage(index, 10))
        assertEquals(1, AnchorLocator.locatePage(index, 15))
        assertEquals(2, AnchorLocator.locatePage(index, 25))
    }

    @Test
    fun locatePageClampsAnchorBeyondTextToLastPage() {
        val index = PageIndex.fromOffsets(intArrayOf(0, 10, 20, 30))
        assertEquals(2, AnchorLocator.locatePage(index, 30))
        assertEquals(2, AnchorLocator.locatePage(index, 999))
    }

    @Test
    fun locatePageOnEmptyIndexReturnsZero() {
        assertEquals(0, AnchorLocator.locatePage(PageIndex.empty(), 50))
    }
}
