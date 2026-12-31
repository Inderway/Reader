package com.atoz.reader.domain.paginate

import org.junit.Assert.assertEquals
import org.junit.Test

class PageNeighborsTest {

    @Test
    fun firstPageHasOnlyNext() {
        assertEquals(PageNeighbors(hasPrev = false, hasNext = true), neighborAvailability(0, 3))
    }

    @Test
    fun middlePageHasBothNeighbors() {
        assertEquals(PageNeighbors(hasPrev = true, hasNext = true), neighborAvailability(1, 3))
    }

    @Test
    fun lastPageHasOnlyPrev() {
        assertEquals(PageNeighbors(hasPrev = true, hasNext = false), neighborAvailability(2, 3))
    }

    @Test
    fun singlePageHasNoNeighbors() {
        assertEquals(PageNeighbors(hasPrev = false, hasNext = false), neighborAvailability(0, 1))
    }

    @Test
    fun invalidPageOrEmptyBookHasNoNeighbors() {
        assertEquals(PageNeighbors(false, false), neighborAvailability(0, 0))
        assertEquals(PageNeighbors(false, false), neighborAvailability(-1, 3))
        assertEquals(PageNeighbors(false, false), neighborAvailability(3, 3))
        assertEquals(PageNeighbors(false, false), neighborAvailability(5, 3))
    }
}
