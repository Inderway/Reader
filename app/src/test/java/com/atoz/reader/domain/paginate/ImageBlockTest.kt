package com.atoz.reader.domain.paginate

import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Test

class ImageBlockTest {

    @Test
    fun scalesDownToFitWidth() {
        assertEquals(IntSize(600, 300), fitImageBlock(2000, 1000, 600, 800))
    }

    @Test
    fun scalesDownToFitHeight() {
        assertEquals(IntSize(400, 800), fitImageBlock(1000, 2000, 600, 800))
    }

    @Test
    fun doesNotUpscaleSmallImages() {
        assertEquals(IntSize(100, 50), fitImageBlock(100, 50, 600, 800))
    }

    @Test
    fun keepsAspectRatioWhenBothDimensionsLimited() {
        val size = fitImageBlock(3000, 1000, 600, 300)
        assertEquals(600, size.width)
        assertEquals(200, size.height)
    }

    @Test
    fun unknownSizeUsesFallbackRatio() {
        assertEquals(IntSize(600, 400), fitImageBlock(0, 0, 600, 800))
        assertEquals(IntSize(600, 300), fitImageBlock(-1, 0, 600, 300))
    }

    @Test
    fun invalidContainerProducesZeroSize() {
        assertEquals(IntSize(0, 0), fitImageBlock(100, 100, 0, 800))
        assertEquals(IntSize(0, 0), fitImageBlock(100, 100, 600, 0))
    }
}
