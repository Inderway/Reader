package com.atoz.reader.data.repo

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TocRepositoryCacheTest {

    private val size = 123456L
    private val mtime = 1_700_000_000_000L

    @Test
    fun legacyFingerprintWithoutVersionIsInvalid() {
        assertFalse(TocRepository.isCacheValid("123456:1700000000000", size, mtime))
    }

    @Test
    fun currentVersionFingerprintIsValid() {
        assertTrue(
            TocRepository.isCacheValid(
                "123456:1700000000000:${TocRepository.PARSER_VERSION}",
                size,
                mtime,
            ),
        )
        assertTrue(TocRepository.PARSER_VERSION == 2)
    }

    @Test
    fun differentVersionFingerprintIsInvalid() {
        assertFalse(TocRepository.isCacheValid("123456:1700000000000:1", size, mtime))
    }

    @Test
    fun nullFingerprintIsInvalid() {
        assertFalse(TocRepository.isCacheValid(null, size, mtime))
    }

    @Test
    fun mismatchedSizeOrMtimeIsInvalid() {
        val current = "123456:1700000000000:${TocRepository.PARSER_VERSION}"
        assertFalse(TocRepository.isCacheValid(current, size + 1, mtime))
        assertFalse(TocRepository.isCacheValid(current, size, mtime + 1))
    }
}
