package com.atoz.reader.ui.reader

import org.junit.Assert.assertEquals
import org.junit.Test

class PageProgressTest {

    @Test
    fun fractionUsesZeroBasedPageOverLastPageIndex() {
        assertEquals(0f, pageProgressFraction(0, 10), 0.0001f)
        assertEquals(1f, pageProgressFraction(9, 10), 0.0001f)
        assertEquals(0.5f, pageProgressFraction(3, 7), 0.0001f)
    }

    @Test
    fun fractionClampsPageAndHandlesSinglePage() {
        assertEquals(0f, pageProgressFraction(0, 1), 0.0001f)
        assertEquals(0f, pageProgressFraction(5, 1), 0.0001f)
        assertEquals(1f, pageProgressFraction(99, 10), 0.0001f)
        assertEquals(0f, pageProgressFraction(-3, 10), 0.0001f)
    }

    @Test
    fun pageForFractionRoundsAndClamps() {
        assertEquals(0, pageForProgressFraction(0f, 10))
        assertEquals(9, pageForProgressFraction(1f, 10))
        assertEquals(5, pageForProgressFraction(0.5f, 10))
        assertEquals(0, pageForProgressFraction(-1f, 10))
        assertEquals(9, pageForProgressFraction(2f, 10))
    }

    @Test
    fun pageForFractionHandlesSinglePage() {
        assertEquals(0, pageForProgressFraction(0.8f, 1))
        assertEquals(0, pageForProgressFraction(0f, 0))
    }

    @Test
    fun pageForFractionInvertsFractionForAllPages() {
        val total = 37
        for (page in 0 until total) {
            val fraction = pageProgressFraction(page, total)
            assertEquals(page, pageForProgressFraction(fraction, total))
        }
    }
}
