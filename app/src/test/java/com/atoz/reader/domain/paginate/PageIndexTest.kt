package com.atoz.reader.domain.paginate

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PageIndexTest {

    private fun index(vararg offsets: Int): PageIndex = PageIndex.fromOffsets(offsets)

    @Test
    fun offsetsExposePagesAndSentinel() {
        val pageIndex = index(0, 10, 25, 40)
        assertEquals(3, pageIndex.pageCount)
        assertEquals(40, pageIndex.lastBoundary())
        assertEquals(0, pageIndex.pageStart(0))
        assertEquals(25, pageIndex.pageStart(2))
        assertEquals(0 until 10, pageIndex.pageRange(0))
        assertEquals(10 until 25, pageIndex.pageRange(1))
        assertEquals(25 until 40, pageIndex.pageRange(2))
        assertArrayEquals(intArrayOf(0, 10, 25, 40), pageIndex.offsets())
    }

    @Test
    fun pageIndexOfHitsBoundaries() {
        val pageIndex = index(0, 10, 25, 40)
        assertEquals(0, pageIndex.pageIndexOf(0))
        assertEquals(0, pageIndex.pageIndexOf(9))
        assertEquals(1, pageIndex.pageIndexOf(10))
        assertEquals(1, pageIndex.pageIndexOf(24))
        assertEquals(2, pageIndex.pageIndexOf(25))
        assertEquals(2, pageIndex.pageIndexOf(39))
    }

    @Test
    fun pageIndexOfClampsOutOfRangeOffsets() {
        val pageIndex = index(0, 10, 25, 40)
        assertEquals(0, pageIndex.pageIndexOf(-1))
        assertEquals(0, pageIndex.pageIndexOf(-100))
        assertEquals(2, pageIndex.pageIndexOf(40))
        assertEquals(2, pageIndex.pageIndexOf(1000))
    }

    @Test
    fun singlePageIndexAlwaysLocatesPageZero() {
        val pageIndex = index(0, 500)
        assertEquals(1, pageIndex.pageCount)
        assertEquals(0, pageIndex.pageIndexOf(0))
        assertEquals(0, pageIndex.pageIndexOf(250))
        assertEquals(0, pageIndex.pageIndexOf(500))
        assertEquals(0 until 500, pageIndex.pageRange(0))
    }

    @Test
    fun originNotAtZeroStillLocatesFirstPageForEarlierOffsets() {
        val pageIndex = index(100, 150, 200)
        assertEquals(2, pageIndex.pageCount)
        assertEquals(0, pageIndex.pageIndexOf(0))
        assertEquals(0, pageIndex.pageIndexOf(100))
        assertEquals(0, pageIndex.pageIndexOf(120))
        assertEquals(1, pageIndex.pageIndexOf(150))
        assertEquals(1, pageIndex.pageIndexOf(199))
        assertEquals(1, pageIndex.pageIndexOf(200))
        assertEquals(1, pageIndex.pageIndexOf(999))
    }

    @Test
    fun emptyIndexHasNoPages() {
        val empty = PageIndex.empty()
        assertEquals(0, empty.pageCount)
        assertEquals(0, empty.lastBoundary())
        assertTrue(empty.pageRange(0).isEmpty())
        assertEquals(0, empty.pageIndexOf(50))
        assertArrayEquals(intArrayOf(0), empty.offsets())
    }

    @Test
    fun appendResumesFromBoundaryWithoutDuplicatingIt() {
        val empty = PageIndex.empty()
        val first = empty.append(PaginateChunk(intArrayOf(0, 100), boundary = 200, complete = false))
        assertEquals(2, first.pageCount)
        assertEquals(200, first.lastBoundary())
        assertArrayEquals(intArrayOf(0, 100, 200), first.offsets())

        val second = first.append(PaginateChunk(intArrayOf(200, 300), boundary = 400, complete = true))
        assertEquals(4, second.pageCount)
        assertEquals(400, second.lastBoundary())
        assertArrayEquals(intArrayOf(0, 100, 200, 300, 400), second.offsets())
        assertEquals(300 until 400, second.pageRange(3))
        assertEquals(2, second.pageIndexOf(250))
    }

    @Test
    fun appendEmptyChunkOnlyMovesBoundary() {
        val partial = index(0, 100, 200)
        val finished = partial.append(PaginateChunk(IntArray(0), boundary = 260, complete = true))
        assertEquals(2, finished.pageCount)
        assertEquals(260, finished.lastBoundary())
        assertEquals(100 until 260, finished.pageRange(1))
    }

    @Test
    fun emptyTextStillProducesOneEmptyPage() {
        val pageIndex = PageIndex.empty().append(
            PaginateChunk(intArrayOf(0), boundary = 0, complete = true),
        )
        assertEquals(1, pageIndex.pageCount)
        assertEquals(0, pageIndex.lastBoundary())
        assertEquals(0 until 0, pageIndex.pageRange(0))
        assertArrayEquals(intArrayOf(0, 0), pageIndex.offsets())
    }

    @Test
    fun fromOffsetsRoundTrip() {
        val original = PageIndex.empty()
            .append(PaginateChunk(intArrayOf(0, 12, 30), boundary = 48, complete = false))
        val restored = PageIndex.fromOffsets(original.offsets())
        assertEquals(original.pageCount, restored.pageCount)
        assertEquals(original.lastBoundary(), restored.lastBoundary())
        assertArrayEquals(original.offsets(), restored.offsets())
    }
}
