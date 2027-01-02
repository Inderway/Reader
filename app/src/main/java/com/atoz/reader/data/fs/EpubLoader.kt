package com.atoz.reader.data.fs

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.atoz.reader.domain.epub.EpubDocument
import com.atoz.reader.domain.epub.EpubParser
import java.io.File
import java.util.zip.ZipFile

/**
 * Android 侧 EPUB 读取：整本解析、只读书名、只读封面字节，以及按需读取/解码 zip 内图片。
 * 所有方法都是阻塞 IO，调用方负责切到 IO 调度器。
 */
object EpubLoader {

    /** 打开 zip 并解析为 EpubDocument；失败抛 EpubFormatException。 */
    fun load(file: File): EpubDocument = EpubParser.parse(file)

    /** 只读 container.xml + OPF 的 dc:title（加书架时用，避免整本解压）；失败返回 null。 */
    fun readTitle(file: File): String? = runCatching {
        ZipFile(file).use { zip -> EpubParser.readTitle(zip) }
    }.getOrNull()

    /** 只读 container.xml + OPF 并取出封面条目（条目名与原始字节）；没有封面或失败返回 null。 */
    fun readCover(file: File): Pair<String, ByteArray>? = runCatching {
        ZipFile(file).use { zip ->
            val entryName = EpubParser.readCoverEntry(zip) ?: return@use null
            val entry = zip.getEntry(entryName) ?: return@use null
            val bytes = zip.getInputStream(entry).use { it.readBytes() }
            entryName to bytes
        }
    }.getOrNull()

    /** 用 inJustDecodeBounds 读出图片原始宽高；失败（含 SVG 等无法解码的格式）返回 null。 */
    fun imageSize(zip: ZipFile, entryName: String): Pair<Int, Int>? {
        return runCatching {
            val entry = zip.getEntry(entryName) ?: return null
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            zip.getInputStream(entry).use { input -> BitmapFactory.decodeStream(input, null, options) }
            if (options.outWidth > 0 && options.outHeight > 0) {
                options.outWidth to options.outHeight
            } else {
                null
            }
        }.getOrNull()
    }

    /** 按目标显示尺寸计算 inSampleSize 解码（不会放大）；失败返回 null。 */
    fun decodeImage(zip: ZipFile, entryName: String, targetWidthPx: Int, targetHeightPx: Int): Bitmap? {
        return runCatching {
            val entry = zip.getEntry(entryName) ?: return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            zip.getInputStream(entry).use { input -> BitmapFactory.decodeStream(input, null, bounds) }
            val sourceWidth = bounds.outWidth
            val sourceHeight = bounds.outHeight
            if (sourceWidth <= 0 || sourceHeight <= 0) return null

            var sampleSize = 1
            if (targetWidthPx > 0 && targetHeightPx > 0) {
                while (sourceWidth / (sampleSize * 2) >= targetWidthPx &&
                    sourceHeight / (sampleSize * 2) >= targetHeightPx
                ) {
                    sampleSize *= 2
                }
            }
            val options = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            zip.getInputStream(entry).use { input -> BitmapFactory.decodeStream(input, null, options) }
        }.getOrNull()
    }
}
