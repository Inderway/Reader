package com.atoz.reader.domain.paginate

import com.atoz.reader.data.db.Converters
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class PageOffsetsSerializationTest {

    private val converters = Converters()

    @Test
    fun longArrayRoundTripsThroughConverters() {
        val values = longArrayOf(0L, 12L, 4_294_967_296L, Long.MAX_VALUE, -1L)
        val bytes = converters.longArrayToBytes(values)!!
        assertEquals(values.size * Long.SIZE_BYTES, bytes.size)
        assertArrayEquals(values, converters.bytesToLongArray(bytes))
    }

    @Test
    fun serializationIsLittleEndian() {
        val bytes = converters.longArrayToBytes(longArrayOf(1L))!!
        assertArrayEquals(byteArrayOf(1, 0, 0, 0, 0, 0, 0, 0), bytes)
    }

    @Test
    fun pageIndexOffsetsRoundTripAsCachePayload() {
        val index = PageIndex.empty()
            .append(PaginateChunk(intArrayOf(0, 320, 701), boundary = 998, complete = false))
        val longs = LongArray(index.offsets().size) { index.offsets()[it].toLong() }
        val bytes = converters.longArrayToBytes(longs)!!
        val back = converters.bytesToLongArray(bytes)!!.map { it.toInt() }.toIntArray()
        assertArrayEquals(index.offsets(), back)
        val restored = PageIndex.fromOffsets(back)
        assertEquals(index.pageCount, restored.pageCount)
        assertEquals(index.lastBoundary(), restored.lastBoundary())
    }

    @Test
    fun nullHandling() {
        assertEquals(null, converters.longArrayToBytes(null))
        assertEquals(null, converters.bytesToLongArray(null))
    }
}
