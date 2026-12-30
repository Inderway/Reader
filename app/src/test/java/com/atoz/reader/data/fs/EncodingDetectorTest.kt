package com.atoz.reader.data.fs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.Charset
import java.nio.file.Files

class EncodingDetectorTest {

    @Test
    fun detectsUtf8Bom() {
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "中文".toByteArray(Charsets.UTF_8)
        assertEquals(Charsets.UTF_8, EncodingDetector.detect(bytes, truncated = false))
    }

    @Test
    fun detectsUtf16Boms() {
        val le = byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x2D, 0x4E)
        val be = byteArrayOf(0xFE.toByte(), 0xFF.toByte(), 0x4E, 0x2D)
        assertEquals(Charsets.UTF_16LE, EncodingDetector.detect(le, truncated = false))
        assertEquals(Charsets.UTF_16BE, EncodingDetector.detect(be, truncated = false))
        assertEquals("中", String(le, 2, 2, Charsets.UTF_16LE))
    }

    @Test
    fun detectsPlainUtf8AndAscii() {
        assertEquals(Charsets.UTF_8, EncodingDetector.detect("hello".toByteArray(), truncated = false))
        assertEquals(Charsets.UTF_8, EncodingDetector.detect("第一章 中文内容".toByteArray(Charsets.UTF_8), truncated = false))
        assertEquals(Charsets.UTF_8, EncodingDetector.detect(ByteArray(0), truncated = false))
    }

    @Test
    fun truncatedUtf8TailIsNotMisjudged() {
        val full = "你好世界".toByteArray(Charsets.UTF_8)
        val cut = full.copyOf(full.size - 2)
        assertEquals(Charsets.UTF_8, EncodingDetector.detect(cut, truncated = true))
    }

    @Test
    fun fallsBackToGb18030ForGbkText() {
        val charset = Charset.forName("GBK")
        val bytes = "第一章 中文测试内容".toByteArray(charset)
        val detected = EncodingDetector.detect(bytes, truncated = false)
        assertEquals(Charset.forName("GB18030"), detected)
        assertEquals("第一章 中文测试内容", String(bytes, detected))
    }

    @Test
    fun fileDetectionAndTextLoaderRoundTrip() {
        val dir = Files.createTempDirectory("reader-enc").toFile()
        try {
            val gbkFile = File(dir, "gbk.txt")
            val text = "第一章 测试\r\n\r\n正文内容，含标点。"
            gbkFile.writeBytes(text.toByteArray(Charset.forName("GBK")))
            val charset = EncodingDetector.detect(gbkFile)
            assertEquals("GB18030", charset.name())
            assertEquals(text, TextLoader.load(gbkFile, charset))

            val bomFile = File(dir, "bom.txt")
            bomFile.writeBytes(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
                "带 BOM 的 UTF-8 文本".toByteArray(Charsets.UTF_8))
            val bomCharset = EncodingDetector.detect(bomFile)
            assertEquals(Charsets.UTF_8, bomCharset)
            val loaded = TextLoader.load(bomFile, bomCharset)
            assertTrue(loaded.startsWith("带 BOM"))
            assertEquals("带 BOM 的 UTF-8 文本", loaded)
        } finally {
            dir.deleteRecursively()
        }
    }
}
