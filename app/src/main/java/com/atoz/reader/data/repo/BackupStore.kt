package com.atoz.reader.data.repo

import java.io.BufferedWriter
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStreamWriter
import java.nio.charset.Charset
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 事务备份与文件落盘工具。文件操作留成 open 便于单测注入失败（备份不完整、改名失败）。
 */
open class BackupStore(private val backupDir: File) {

    open fun backupFile(txId: String): File = File(backupDir, "$txId.bak")

    open fun tmpFileFor(target: File): File = File(target.absoluteFile.parentFile, target.name + TEMP_SUFFIX)

    open fun copyWithSync(source: File, dest: File): Boolean {
        return try {
            dest.absoluteFile.parentFile?.mkdirs()
            FileInputStream(source).use { input ->
                FileOutputStream(dest).use { output ->
                    val buffer = ByteArray(BUFFER_BYTES)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                    }
                    output.flush()
                    output.fd.sync()
                }
            }
            true
        } catch (_: IOException) {
            false
        }
    }

    open fun writeTextWithSync(dest: File, text: CharSequence, charset: Charset): Boolean {
        return try {
            dest.absoluteFile.parentFile?.mkdirs()
            FileOutputStream(dest).use { output ->
                val writer = BufferedWriter(OutputStreamWriter(output, charset), BUFFER_BYTES)
                var index = 0
                while (index < text.length) {
                    val end = minOf(text.length, index + WRITE_CHUNK_CHARS)
                    writer.write(text.subSequence(index, end).toString())
                    index = end
                }
                writer.flush()
                output.fd.sync()
            }
            true
        } catch (_: IOException) {
            false
        }
    }

    /** 优先同目录原子改名；文件系统不支持 ATOMIC_MOVE 时退回 File.renameTo，再失败返回 false。 */
    open fun moveReplacing(tmp: File, target: File): Boolean {
        return try {
            Files.move(
                tmp.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
            true
        } catch (_: AtomicMoveNotSupportedException) {
            try {
                tmp.renameTo(target)
            } catch (_: Exception) {
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    open fun deleteBackup(txId: String): Boolean = backupFile(txId).delete()

    open fun deleteBackupFile(path: String?): Boolean =
        if (path.isNullOrEmpty()) false else File(path).delete()

    /** 只保留 keepTxIds 对应的 .bak，其余（被覆盖/已回滚的旧备份）全部清理。 */
    open fun retainOnly(keepTxIds: Set<String>) {
        val files = backupDir.listFiles() ?: return
        val keepNames = keepTxIds.map { "$it.bak" }.toSet()
        files.filter { it.isFile && it.name.endsWith(".bak") && it.name !in keepNames }.forEach { it.delete() }
    }

    companion object {
        private const val BUFFER_BYTES = 64 * 1024
        private const val WRITE_CHUNK_CHARS = 32 * 1024
        private const val TEMP_SUFFIX = ".reader-tmp"
    }
}
