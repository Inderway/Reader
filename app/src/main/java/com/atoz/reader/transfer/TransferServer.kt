package com.atoz.reader.transfer

import fi.iki.elonen.NanoHTTPD
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

data class UploadedFileInfo(
    val path: String,
    val name: String,
    val size: Long,
)

/**
 * 清洗上传文件名（服务端强制）：
 * 只取路径最后一段（同时处理 / 与 \），拒绝空名、"."、".."、含 ".."、控制字符、非 .txt/.epub；
 * 主干按 200 字符以内且 UTF-8 字节数受控截断；扩展名统一转为小写（保留 .txt 或 .epub）。
 */
internal fun sanitizeUploadFileName(rawName: String, maxLength: Int = TransferServer.MAX_FILENAME_LENGTH): String? {
    if (rawName.isEmpty()) return null
    val base = rawName.substringAfterLast('/').substringAfterLast('\\').trim()
    if (base.isEmpty() || base == "." || base == "..") return null
    if (base.contains("..")) return null
    if (base.any { it < ' ' || it == '\u007f' }) return null
    val dot = base.lastIndexOf('.')
    if (dot <= 0) return null
    val extension = base.substring(dot + 1).lowercase()
    if (extension != "txt" && extension != "epub") return null
    val rawStem = base.substring(0, dot).trim()
    if (rawStem.isEmpty() || rawStem == "." || rawStem == ".." || rawStem.contains("..")) return null
    val suffix = ".$extension"
    val maxCodePoints = maxLength.coerceAtLeast(8) - suffix.length
    val stem = truncateStem(rawStem, maxCodePoints)
    if (stem.isEmpty()) return null
    return stem + suffix
}
private const val MAX_STEM_UTF8_BYTES = 200

private fun truncateStem(stem: String, maxCodePoints: Int): String {
    val builder = StringBuilder()
    var index = 0
    var codePoints = 0
    var utf8Bytes = 0
    while (index < stem.length && codePoints < maxCodePoints) {
        val codePoint = stem.codePointAt(index)
        val charCount = Character.charCount(codePoint)
        val byteCount = String(Character.toChars(codePoint)).toByteArray(Charsets.UTF_8).size
        if (utf8Bytes + byteCount > MAX_STEM_UTF8_BYTES) break
        builder.appendCodePoint(codePoint)
        index += charCount
        codePoints++
        utf8Bytes += byteCount
    }
    return builder.toString().trim().trimEnd('.')
}

class TransferServer(
    port: Int,
    private val targetDir: File,
    private val maxFileBytes: Long = MAX_FILE_BYTES,
    private val maxFilenameLength: Int = MAX_FILENAME_LENGTH,
    private val onActivity: () -> Unit = {},
    private val onUploadStarted: () -> Unit = {},
    private val onUploadFinished: (UploadedFileInfo?) -> Unit = {},
    private val onDone: () -> Unit = {},
) : NanoHTTPD(port) {

    private val reservationLock = Any()
    private val activeUploads = AtomicInteger(0)
    val activeUploadCount: Int get() = activeUploads.get()

    override fun serve(session: IHTTPSession): Response {
        runCatching { onActivity() }
        return try {
            when {
                session.method == Method.GET && (session.uri == "/" || session.uri == "/index.html") -> servePage()
                session.method == Method.POST && session.uri == "/upload" -> handleUpload(session)
                session.method == Method.POST && session.uri == "/done" -> handleDone()
                else -> json(Response.Status.NOT_FOUND, errorJson("not found"))
            }
        } catch (_: Exception) {
            // 异常时请求体可能未读完，关闭连接避免残留字节污染下一次请求。
            json(Response.Status.INTERNAL_ERROR, errorJson("服务器内部错误")).also { it.closeConnection(true) }
        }
    }

    private fun uploadError(status: Response.IStatus, message: String): Response =
        json(status, errorJson(message)).also { it.closeConnection(true) }

    private fun servePage(): Response =
        newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", UploadPage.HTML)

    private fun handleDone(): Response {
        runCatching { onDone() }
        return json(Response.Status.OK, "{\"ok\":true}")
    }

    private fun handleUpload(session: IHTTPSession): Response {
        val rawName = session.parameters["name"]?.firstOrNull()
            ?: return uploadError(Response.Status.BAD_REQUEST, "缺少文件名参数")
        val safeName = sanitizeUploadFileName(rawName, maxFilenameLength)
            ?: return uploadError(Response.Status.BAD_REQUEST, "文件名不合法或不是 .txt / .epub 文件")
        val lengthHeader = findHeader(session, "content-length")
        val contentLength = lengthHeader?.trim()?.toLongOrNull()
            ?: return uploadError(Response.Status.LENGTH_REQUIRED, "缺少 Content-Length")
        if (contentLength < 0) {
            return uploadError(Response.Status.LENGTH_REQUIRED, "Content-Length 不合法")
        }
        if (contentLength > maxFileBytes) {
            return uploadError(Response.Status.PAYLOAD_TOO_LARGE, "文件超过 1GB 上限")
        }
        if (!targetDir.isDirectory) {
            return uploadError(Response.Status.INTERNAL_ERROR, "目标目录不可用")
        }
        val canonicalDir = runCatching { targetDir.canonicalFile }.getOrNull()
            ?: return uploadError(Response.Status.INTERNAL_ERROR, "目标目录不可用")

        // 预留临时文件（先创建 .part）：同名多上传时在锁内依次占用 名称.txt/.epub、名称(1).txt/.epub… 的 .part。
        val reservation = reservePartFile(canonicalDir, safeName)
            ?: return uploadError(Response.Status.INTERNAL_ERROR, "无法创建目标文件")
        val partFile = reservation.partFile
        // 双重校验：临时文件路径的父目录必须就是目标目录本身。
        val partParent = runCatching { partFile.canonicalFile.parentFile }.getOrNull()
        if (partParent != canonicalDir) {
            runCatching { partFile.delete() }
            return uploadError(Response.Status.BAD_REQUEST, "文件名不合法")
        }

        activeUploads.incrementAndGet()
        runCatching { onUploadStarted() }
        var success = false
        var total = 0L
        var committedFile: File? = null
        try {
            val buffer = ByteArray(BUFFER_BYTES)
            FileOutputStream(partFile).use { output ->
                val input = session.inputStream
                var remaining = contentLength
                while (remaining > 0L) {
                    val want = minOf(buffer.size.toLong(), remaining).toInt()
                    val read = input.read(buffer, 0, want)
                    if (read < 0) throw IOException("请求体提前结束")
                    output.write(buffer, 0, read)
                    remaining -= read
                    total += read
                }
                output.flush()
                output.fd.sync()
            }
            // 落盘完成后原子改名到最终名（不覆盖已存在文件；若期间被外部占用则顺延下一个编号）。
            val finalFile = commitPartFile(canonicalDir, reservation)
                ?: throw IOException("重命名临时文件失败")
            committedFile = finalFile
            success = true
            return json(Response.Status.OK, successJson(finalFile.name, total))
        } catch (_: IOException) {
            return uploadError(Response.Status.INTERNAL_ERROR, "写入文件失败")
        } catch (_: Exception) {
            return uploadError(Response.Status.BAD_REQUEST, "上传中断")
        } finally {
            if (!success) {
                runCatching { partFile.delete() }
            }
            activeUploads.decrementAndGet()
            val done = committedFile
            val info = if (success && done != null) UploadedFileInfo(done.absolutePath, done.name, total) else null
            runCatching { onUploadFinished(info) }
        }
    }

    private class PartReservation(
        val index: Int,
        val stem: String,
        val extension: String,
        val partFile: File,
    )

    private fun reservePartFile(dir: File, safeName: String): PartReservation? {
        val dot = safeName.lastIndexOf('.')
        val stem = safeName.substring(0, dot)
        val extension = safeName.substring(dot)
        synchronized(reservationLock) {
            var index = 0
            while (index < MAX_DUPLICATE_INDEX) {
                val candidateName = if (index == 0) safeName else "$stem($index)$extension"
                val candidate = File(dir, candidateName)
                val part = File(dir, candidateName + ".part")
                if (candidate.exists() || part.exists()) {
                    index++
                    continue
                }
                try {
                    if (part.createNewFile()) return PartReservation(index, stem, extension, part)
                } catch (_: IOException) {
                    return null
                }
                index++
            }
            return null
        }
    }

    private fun commitPartFile(dir: File, reservation: PartReservation): File? {
        synchronized(reservationLock) {
            var index = reservation.index
            while (index < MAX_DUPLICATE_INDEX) {
                val candidateName = if (index == 0) {
                    "${reservation.stem}${reservation.extension}"
                } else {
                    "${reservation.stem}($index)${reservation.extension}"
                }
                val candidate = File(dir, candidateName)
                if (candidate.exists()) {
                    index++
                    continue
                }
                try {
                    Files.move(reservation.partFile.toPath(), candidate.toPath())
                    return candidate
                } catch (_: FileAlreadyExistsException) {
                    index++
                } catch (_: IOException) {
                    return null
                }
            }
            return null
        }
    }

    private fun findHeader(session: IHTTPSession, name: String): String? {
        session.headers[name]?.let { return it }
        return session.headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
    }

    private fun json(status: Response.IStatus, body: String): Response {
        val response = newFixedLengthResponse(status, "application/json; charset=utf-8", body)
        response.addHeader("Cache-Control", "no-store")
        return response
    }

    private fun errorJson(message: String): String = "{\"ok\":false,\"error\":\"${jsonEscape(message)}\"}"

    private fun successJson(name: String, size: Long): String = "{\"name\":\"${jsonEscape(name)}\",\"size\":$size}"

    private fun jsonEscape(value: String): String {
        val builder = StringBuilder(value.length + 8)
        for (ch in value) {
            when (ch) {
                '"' -> builder.append("\\\"")
                '\\' -> builder.append("\\\\")
                '\n' -> builder.append("\\n")
                '\r' -> builder.append("\\r")
                '\t' -> builder.append("\\t")
                else -> if (ch < ' ') builder.append("\\u%04x".format(ch.code)) else builder.append(ch)
            }
        }
        return builder.toString()
    }

    companion object {
        const val MAX_FILE_BYTES: Long = 1L shl 30
        const val MAX_FILENAME_LENGTH = 200
        private const val BUFFER_BYTES = 8 * 1024
        private const val MAX_DUPLICATE_INDEX = 100_000
    }
}
