package com.atoz.reader.data.fs

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.atoz.reader.core.AppDispatchers
import com.atoz.reader.data.db.entity.BookEntity
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.max

/**
 * EPUB 封面缓存：
 * - 磁盘缓存文件：filesDir/covers/<bookId>_<fileSize>_<lastModified>.<ext>，文件指纹变化即自然失效；
 * - 磁盘文件缺失时从 EPUB zip 重新提取并写回；
 * - 内存里保留一个小 LRU（约 40 张）以及“无封面”负缓存，避免反复开 zip。
 */
class CoverStore(
    private val coversDir: File,
    private val dispatchers: AppDispatchers,
) {
    private val lock = Any()
    private val cache = object : LinkedHashMap<String, ImageBitmap>(CACHE_CAPACITY, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?): Boolean =
            size > CACHE_CAPACITY
    }
    private val noCover = object : LinkedHashMap<String, Boolean>(NO_COVER_CAPACITY, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean =
            size > NO_COVER_CAPACITY
    }

    /** 返回图书封面；非 EPUB、文件缺失、没有封面或封面无法解码（如 SVG）时返回 null。 */
    suspend fun cover(book: BookEntity): ImageBitmap? {
        val source = File(book.path)
        if (!FileAccess.isEpubFile(source) || !source.canRead()) return null
        val key = cacheKey(book)
        synchronized(lock) {
            cache[key]?.let { return it }
            if (key in noCover) return null
        }
        return withContext(dispatchers.io) {
            synchronized(lock) {
                cache[key]?.let { return@withContext it }
                if (key in noCover) return@withContext null
            }
            val bytes = readOrExtractCover(book, key)
            if (bytes == null) {
                synchronized(lock) { rememberMissLocked(key) }
                return@withContext null
            }
            val bitmap = decodeCover(bytes)
            if (bitmap == null) {
                synchronized(lock) { rememberMissLocked(key) }
                return@withContext null
            }
            val image = bitmap.asImageBitmap()
            synchronized(lock) {
                // 只保留最近 40 张；accessOrder 自动淘汰最久未用的封面。
                cache[key] = image
            }
            image
        }
    }

    /** 删除某本书的全部封面缓存文件与内存缓存（删除图书、重新定位时调用）。 */
    fun delete(bookId: Long) {
        val prefix = "${bookId}_"
        synchronized(lock) {
            val cacheIterator = cache.entries.iterator()
            while (cacheIterator.hasNext()) {
                if (cacheIterator.next().key.startsWith(prefix)) cacheIterator.remove()
            }
            val missIterator = noCover.keys.iterator()
            while (missIterator.hasNext()) {
                if (missIterator.next().startsWith(prefix)) missIterator.remove()
            }
        }
        runCatching {
            coversDir.listFiles()
                ?.filter { it.isFile && it.name.startsWith(prefix) }
                ?.forEach { it.delete() }
        }
    }

    private fun readOrExtractCover(book: BookEntity, key: String): ByteArray? {
        val existing = runCatching {
            coversDir.listFiles()?.firstOrNull { it.isFile && it.name.startsWith("$key.") }
        }.getOrNull()
        if (existing != null) {
            val cached = runCatching { existing.readBytes() }.getOrNull()
            if (cached != null && cached.isNotEmpty()) return cached
        }
        val extracted = runCatching { EpubLoader.readCover(File(book.path)) }.getOrNull() ?: return null
        val (entryName, data) = extracted
        if (data.isEmpty()) return null
        val extension = coverExtension(entryName)
        runCatching {
            coversDir.mkdirs()
            // 同一本书的旧指纹文件一并清理，避免 covers 目录堆积。
            coversDir.listFiles()
                ?.filter { it.isFile && it.name.startsWith("${book.id}_") && it.name != "$key.$extension" }
                ?.forEach { it.delete() }
            File(coversDir, "$key.$extension").writeBytes(data)
        }
        return data
    }

    private fun coverExtension(entryName: String): String {
        val ext = entryName.substringAfterLast('.', "").lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }
        return if (ext.isNotEmpty() && ext.length <= 5) ext else "img"
    }

    private fun decodeCover(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds) }
        val width = bounds.outWidth
        val height = bounds.outHeight
        if (width <= 0 || height <= 0) return null
        var sampleSize = 1
        while (width / (sampleSize * 2) >= COVER_TARGET_PX || height / (sampleSize * 2) >= COVER_TARGET_PX) {
            sampleSize *= 2
        }
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) }.getOrNull()
            ?.takeIf { max(it.width, it.height) > 0 }
    }

    private fun rememberMissLocked(key: String) {
        noCover[key] = true
    }

    private fun cacheKey(book: BookEntity): String = "${book.id}_${book.fileSize}_${book.lastModified}"

    companion object {
        private const val CACHE_CAPACITY = 40
        private const val NO_COVER_CAPACITY = 256
        private const val COVER_TARGET_PX = 480
    }
}
