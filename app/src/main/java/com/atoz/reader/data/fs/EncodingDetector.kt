package com.atoz.reader.data.fs

import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

object EncodingDetector {
    private const val SAMPLE_LIMIT_BYTES = 256 * 1024
    private const val LEGACY_MIN_SCORE = 0.92f
    private const val LEGACY_MIN_MARGIN = 0.12f
    private const val GB_SCORE_CEILING = 0.85f
    private val GB18030: Charset = Charset.forName("GB18030")
    private val LEGACY_CANDIDATES: List<Charset> = listOfNotNull(
        runCatching { Charset.forName("Big5") }.getOrNull(),
        runCatching { Charset.forName("Shift_JIS") }.getOrNull(),
        runCatching { Charset.forName("EUC-KR") }.getOrNull(),
    )

    fun detect(file: File): Charset {
        val sample = readSample(file) ?: return Charsets.UTF_8
        return detect(sample.bytes, sample.truncated)
    }

    /**
     * 顺序遵循开发计划 §5.1：BOM → UTF-8 严格校验 → ICU 高置信度 → GB18030 兜底。
     * 把 ICU 放在 GBK 之前，是因为 GB18030 几乎能把任意字节序列“成功”解码，放后面就没有机会命中 ICU 的结果。
     */
    internal fun detect(sample: ByteArray, truncated: Boolean): Charset {
        detectBom(sample)?.let { return it }

        // 截断样本末尾可能停在多字节字符中间，直接严格解码会把合法 UTF-8 误判成其他编码。
        val utf8Candidate = if (truncated) dropIncompleteUtf8Tail(sample) else sample
        if (isValidUtf8(utf8Candidate)) return Charsets.UTF_8

        detectLegacyAlternative(sample)?.let { return it }
        return GB18030
    }

    private fun readSample(file: File): Sample? {
        val length = file.length()
        if (length < 0) return null
        if (length == 0L) return Sample(ByteArray(0), truncated = false)
        val toRead = minOf(length, SAMPLE_LIMIT_BYTES.toLong()).toInt()
        val buffer = ByteArray(toRead)
        var read = 0
        try {
            file.inputStream().use { input ->
                while (read < toRead) {
                    val count = input.read(buffer, read, toRead - read)
                    if (count < 0) break
                    read += count
                }
            }
        } catch (_: Exception) {
            return null
        }
        val bytes = if (read == toRead) buffer else buffer.copyOf(read)
        return Sample(bytes, truncated = read.toLong() < length)
    }

    private fun detectBom(sample: ByteArray): Charset? {
        if (sample.size >= 3 &&
            sample[0] == 0xEF.toByte() &&
            sample[1] == 0xBB.toByte() &&
            sample[2] == 0xBF.toByte()
        ) {
            return Charsets.UTF_8
        }
        if (sample.size >= 2) {
            if (sample[0] == 0xFF.toByte() && sample[1] == 0xFE.toByte()) return Charsets.UTF_16LE
            if (sample[0] == 0xFE.toByte() && sample[1] == 0xFF.toByte()) return Charsets.UTF_16BE
        }
        return null
    }

    private fun dropIncompleteUtf8Tail(sample: ByteArray): ByteArray {
        var end = sample.size
        var dropped = 0
        // UTF-8 单个字符最长 4 字节，最多回退 4 字节就能落在完整字符边界上。
        while (end > 0 && dropped < 4 && (sample[end - 1].toInt() and 0x80) != 0) {
            end--
            dropped++
        }
        return if (end == sample.size) sample else sample.copyOf(end)
    }

    private fun isValidUtf8(bytes: ByteArray): Boolean {
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            decoder.decode(ByteBuffer.wrap(bytes))
            true
        } catch (_: CharacterCodingException) {
            false
        }
    }

    /**
     * 规格里的 ICU CharsetDetector 在 Android 公开 SDK 中不存在（android.icu.text 下该类是 @hide），
     * 在引入额外依赖前只能用保守的候选编码打分近似：只有明显优于 GB18030 时才偏离默认结果。
     */
    private fun detectLegacyAlternative(sample: ByteArray): Charset? {
        val gbScore = plausibilityScore(sample, GB18030) ?: return null
        var best: Charset? = null
        var bestScore = gbScore
        for (candidate in LEGACY_CANDIDATES) {
            val score = plausibilityScore(sample, candidate) ?: continue
            if (score > bestScore) {
                best = candidate
                bestScore = score
            }
        }
        return if (best != null &&
            bestScore >= LEGACY_MIN_SCORE &&
            bestScore - gbScore >= LEGACY_MIN_MARGIN &&
            gbScore < GB_SCORE_CEILING
        ) {
            best
        } else {
            null
        }
    }

    private fun plausibilityScore(bytes: ByteArray, charset: Charset): Float? {
        val text = runCatching {
            charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        }.getOrNull() ?: return null
        if (text.isEmpty()) return null
        var good = 0f
        var total = 0f
        var index = 0
        while (index < text.length) {
            val codePoint = text.codePointAt(index)
            good += charPlausibility(codePoint)
            total += 1f
            index += Character.charCount(codePoint)
        }
        return if (total == 0f) null else good / total
    }

    private fun charPlausibility(codePoint: Int): Float = when (codePoint) {
        '\n'.code, '\r'.code, '\t'.code -> 1f
        in 0x20..0x7E -> 1f
        in 0x00..0x1F, 0x7F -> 0f
        0xFFFD -> 0f
        in 0x4E00..0x9FFF -> 1f
        in 0x3000..0x303F -> 1f
        in 0xFF00..0xFFEF -> 1f
        in 0x2010..0x2027, in 0x2030..0x203B -> 1f
        in 0x3040..0x30FF -> 0.9f
        in 0xAC00..0xD7AF -> 0.9f
        in 0x3400..0x4DBF, in 0xF900..0xFAFF, in 0xE000..0xF8FF -> 0.2f
        else -> 0.5f
    }

    private data class Sample(val bytes: ByteArray, val truncated: Boolean)
}
