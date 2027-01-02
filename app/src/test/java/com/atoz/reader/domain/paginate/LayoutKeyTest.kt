package com.atoz.reader.domain.paginate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class LayoutKeyTest {

    private fun key(
        fileSize: Long = 1_000_000L,
        lastModified: Long = 1_700_000_000_000L,
        width: Int = 720,
        height: Int = 1280,
        fontSizePx: Int = 54,
        fontId: String = LayoutKey.DEFAULT_FONT_ID,
    ): String = LayoutKey.of(
        fileSize = fileSize,
        lastModified = lastModified,
        contentWidthPx = width,
        contentHeightPx = height,
        fontSizePx = fontSizePx,
        fontId = fontId,
    )

    @Test
    fun formatMatchesSpecification() {
        val expected = "1000000:1700000000000:720x1280:54:1.5:0.9:SourceHanSansCN-Medium:3"
        assertEquals(
            expected,
            LayoutKey.of(1_000_000L, 1_700_000_000_000L, 720, 1280, 54, 1.5f, 0.9f, "SourceHanSansCN-Medium"),
        )
    }

    @Test
    fun sameParametersProduceSameKey() {
        assertEquals(key(), key())
    }

    @Test
    fun fontSizeChangeProducesDifferentKey() {
        assertNotEquals(key(fontSizePx = 54), key(fontSizePx = 60))
    }

    @Test
    fun sizeChangeProducesDifferentKey() {
        assertNotEquals(key(width = 720), key(width = 721))
        assertNotEquals(key(height = 1280), key(height = 1279))
    }

    @Test
    fun fileSizeAndMtimeChangeProduceDifferentKey() {
        assertNotEquals(key(fileSize = 1_000_000L), key(fileSize = 1_000_001L))
        assertNotEquals(key(lastModified = 1_700_000_000_000L), key(lastModified = 1_700_000_000_001L))
    }

    @Test
    fun fontChangeProducesDifferentKey() {
        assertNotEquals(key(fontId = "SourceHanSansCN-Medium"), key(fontId = "serif"))
    }

    @Test
    fun ratioChangeProducesDifferentKey() {
        val base = LayoutKey.of(1L, 2L, 100, 200, 40, 1.5f, 0.9f, "f")
        val otherLineHeight = LayoutKey.of(1L, 2L, 100, 200, 40, 1.6f, 0.9f, "f")
        val otherGap = LayoutKey.of(1L, 2L, 100, 200, 40, 1.5f, 1.0f, "f")
        assertNotEquals(base, otherLineHeight)
        assertNotEquals(base, otherGap)
    }
}
