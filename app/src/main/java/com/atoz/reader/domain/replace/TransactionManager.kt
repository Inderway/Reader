package com.atoz.reader.domain.replace

import com.atoz.reader.core.AppDispatchers
import com.atoz.reader.data.db.Converters
import com.atoz.reader.data.db.entity.TransactionEntity
import com.atoz.reader.data.fs.TextLoader
import com.atoz.reader.data.repo.BackupStore
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.charset.Charset
import java.util.UUID

object TransactionState {
    const val PREPARED = "PREPARED"
    const val COMMITTED = "COMMITTED"
    const val ROLLED_BACK = "ROLLED_BACK"
}

object TransactionType {
    const val REPLACE = "REPLACE"
    const val CONVERT = "CONVERT"
}

/**
 * 替换 / 转码 / 回滚 / 崩溃恢复。所有会改动原文件的步骤都在 NonCancellable + IO 上执行：
 * 一旦写下 PREPARED 记录就必须跑到提交或回滚，不能因为协程取消停在半途（真被杀由 recoverOnStart 兜底）。
 */
class TransactionManager(
    private val persistence: TransactionPersistence,
    private val backupStore: BackupStore,
    private val dispatchers: AppDispatchers,
) {
    private val converters = Converters()
    private val _canRollback = MutableStateFlow(false)
    private var rollbackBookId: Long? = null

    fun canRollback(): Flow<Boolean> = _canRollback.asStateFlow()

    /** 刷新“回滚上一次”是否可用；bookId 非空时只关心该书的最新可回滚事务。 */
    suspend fun refreshRollbackAvailability(bookId: Long? = null): Boolean {
        if (bookId != null) rollbackBookId = bookId
        val available = runCatching {
            val tx = persistence.getLatestTransactionByState(TransactionState.COMMITTED)
            if (tx == null || (rollbackBookId != null && tx.bookId != rollbackBookId)) {
                false
            } else {
                val backup = File(tx.backupPath)
                backup.isFile && backup.length() == tx.originalSize
            }
        }.getOrDefault(false)
        _canRollback.value = available
        return available
    }

    suspend fun replace(bookId: Long, query: String, replacement: String): Result<Int> =
        withContext(NonCancellable + dispatchers.io) {
            if (query.isEmpty()) return@withContext Result.failure(IllegalArgumentException("查询词不能为空"))
            var record: TransactionEntity? = null
            var targetFile: File? = null
            var backupFile: File? = null
            var tmpFile: File? = null
            var originalSize = 0L
            var fileReplaced = false
            try {
                val book = persistence.getBook(bookId)
                    ?: return@withContext Result.failure(IllegalStateException("图书已不在书架中"))
                val target = File(book.path)
                if (!target.isFile || !target.canRead()) {
                    return@withContext Result.failure(IllegalStateException("文件不可读或不存在"))
                }
                if (persistence.getLatestTransactionByState(TransactionState.PREPARED) != null) {
                    return@withContext Result.failure(IllegalStateException("有未完成的事务，暂不能执行替换"))
                }
                val originalText = TextLoader.load(target, Charset.forName(book.encoding))
                val scan = ReplaceEngine.findHits(originalText, query, limit = Int.MAX_VALUE)
                if (scan.total == 0) return@withContext Result.success(0)

                val storedHits = if (scan.hits.size > ReplaceEngine.HITS_BLOB_LIMIT) {
                    scan.hits.copyOf(ReplaceEngine.HITS_BLOB_LIMIT)
                } else {
                    scan.hits
                }
                val hitsBlob = converters.longArrayToBytes(LongArray(storedHits.size) { storedHits[it].toLong() })
                val txId = UUID.randomUUID().toString()
                val backup = backupStore.backupFile(txId)
                val tmp = backupStore.tmpFileFor(target)
                val now = System.currentTimeMillis()
                val tx = TransactionEntity(
                    id = txId,
                    bookId = bookId,
                    path = book.path,
                    type = TransactionType.REPLACE,
                    state = TransactionState.PREPARED,
                    backupPath = backup.absolutePath,
                    tmpPath = tmp.absolutePath,
                    originalSize = target.length(),
                    originalMtime = target.lastModified(),
                    originalEncoding = book.encoding,
                    newEncoding = "UTF-8",
                    query = query,
                    replacement = replacement,
                    hitCount = scan.total,
                    hitsBlob = hitsBlob,
                    createdAt = now,
                    updatedAt = now,
                )
                record = tx
                targetFile = target
                backupFile = backup
                tmpFile = tmp
                originalSize = tx.originalSize

                // 1. 先落 PREPARED 事务记录。
                persistence.transact { persistence.insertTransaction(tx) }

                // 2. 整份备份到应用私有目录，sync 并校验大小。
                val backupOk = backupStore.copyWithSync(target, backup) &&
                    backup.isFile && backup.length() == originalSize
                if (!backupOk) {
                    backup.delete()
                    markRolledBack(tx)
                    return@withContext Result.failure(IOException("备份失败"))
                }

                // 3. 生成新内容（一律 UTF-8）写入同目录临时文件，sync 落盘。
                val newText = ReplaceEngine.buildReplacedText(originalText, scan.hits, query.length, replacement)
                if (!backupStore.writeTextWithSync(tmp, newText, Charsets.UTF_8)) {
                    tmp.delete()
                    backup.delete()
                    markRolledBack(tx)
                    return@withContext Result.failure(IOException("写入临时文件失败"))
                }

                // 4. 原子改名覆盖原文件。
                if (!backupStore.moveReplacing(tmp, target)) {
                    tmp.delete()
                    restoreIfDamaged(target, backup, originalSize)
                    backup.delete()
                    markRolledBack(tx)
                    return@withContext Result.failure(IOException("替换原文件失败"))
                }
                fileReplaced = true

                // 5. 同一 DB 事务里更新书/重映射书签/清缓存/置 COMMITTED，并丢弃更早事务（全局只留一次回滚）。
                val newSize = target.length()
                val newMtime = target.lastModified()
                val oldAnchor = book.anchor.coerceIn(0L, originalText.length.toLong()).toInt()
                val newAnchor = ReplaceEngine.remap(oldAnchor, storedHits, query.length, replacement.length, newText.length)
                val bookmarks = persistence.getBookmarks(bookId)
                persistence.transact {
                    bookmarks.forEach { bookmark ->
                        val oldOffset = bookmark.offset.coerceIn(0L, originalText.length.toLong()).toInt()
                        val update = ReplaceEngine.remapBookmark(oldOffset, storedHits, query.length, replacement.length, newText)
                        persistence.updateBookmark(bookmark.copy(offset = update.offset.toLong(), excerpt = update.excerpt))
                    }
                    persistence.updateBook(
                        book.copy(
                            encoding = "UTF-8",
                            fileSize = newSize,
                            lastModified = newMtime,
                            anchor = newAnchor.toLong(),
                            missing = false,
                        ),
                    )
                    persistence.clearSearch(bookId)
                    persistence.clearPageCache(bookId)
                    persistence.clearToc(bookId)
                    persistence.updateTransaction(tx.copy(state = TransactionState.COMMITTED, updatedAt = System.currentTimeMillis()))
                    persistence.getAllTransactions().filter { it.id != txId }.forEach { persistence.deleteTransaction(it.id) }
                }
                runCatching { backupStore.retainOnly(setOf(txId)) }
                runCatching { refreshRollbackAvailability() }
                Result.success(scan.total)
            } catch (e: Exception) {
                handleFailure(record, targetFile, backupFile, tmpFile, originalSize, fileReplaced)
                Result.failure(e)
            }
        }

    suspend fun convert(bookId: Long, targetCharset: Charset): Result<Unit> =
        withContext(NonCancellable + dispatchers.io) {
            var record: TransactionEntity? = null
            var targetFile: File? = null
            var backupFile: File? = null
            var tmpFile: File? = null
            var originalSize = 0L
            var fileReplaced = false
            try {
                val book = persistence.getBook(bookId)
                    ?: return@withContext Result.failure(IllegalStateException("图书已不在书架中"))
                val target = File(book.path)
                if (!target.isFile || !target.canRead()) {
                    return@withContext Result.failure(IllegalStateException("文件不可读或不存在"))
                }
                if (persistence.getLatestTransactionByState(TransactionState.PREPARED) != null) {
                    return@withContext Result.failure(IllegalStateException("有未完成的事务，暂不能执行转码"))
                }
                // 新文本 = 按用户所选编码重新解码原文件（与预览一致），随后统一以 UTF-8 写回。
                val text = TextLoader.load(target, targetCharset)
                val txId = UUID.randomUUID().toString()
                val backup = backupStore.backupFile(txId)
                val tmp = backupStore.tmpFileFor(target)
                val now = System.currentTimeMillis()
                val tx = TransactionEntity(
                    id = txId,
                    bookId = bookId,
                    path = book.path,
                    type = TransactionType.CONVERT,
                    state = TransactionState.PREPARED,
                    backupPath = backup.absolutePath,
                    tmpPath = tmp.absolutePath,
                    originalSize = target.length(),
                    originalMtime = target.lastModified(),
                    originalEncoding = book.encoding,
                    newEncoding = "UTF-8",
                    query = null,
                    replacement = null,
                    hitCount = 0,
                    hitsBlob = null,
                    createdAt = now,
                    updatedAt = now,
                )
                record = tx
                targetFile = target
                backupFile = backup
                tmpFile = tmp
                originalSize = tx.originalSize

                persistence.transact { persistence.insertTransaction(tx) }

                val backupOk = backupStore.copyWithSync(target, backup) &&
                    backup.isFile && backup.length() == originalSize
                if (!backupOk) {
                    backup.delete()
                    markRolledBack(tx)
                    return@withContext Result.failure(IOException("备份失败"))
                }

                if (!backupStore.writeTextWithSync(tmp, text, Charsets.UTF_8)) {
                    tmp.delete()
                    backup.delete()
                    markRolledBack(tx)
                    return@withContext Result.failure(IOException("写入临时文件失败"))
                }

                if (!backupStore.moveReplacing(tmp, target)) {
                    tmp.delete()
                    restoreIfDamaged(target, backup, originalSize)
                    backup.delete()
                    markRolledBack(tx)
                    return@withContext Result.failure(IOException("转码写回失败"))
                }
                fileReplaced = true

                val newSize = target.length()
                val newMtime = target.lastModified()
                persistence.transact {
                    // 转码后字符偏移一致：锚点、书签偏移与上下文均保持不变（需求 §4.3 / §5.4）。
                    persistence.updateBook(
                        book.copy(
                            encoding = "UTF-8",
                            fileSize = newSize,
                            lastModified = newMtime,
                            missing = false,
                        ),
                    )
                    persistence.clearSearch(bookId)
                    persistence.clearPageCache(bookId)
                    persistence.clearToc(bookId)
                    persistence.updateTransaction(tx.copy(state = TransactionState.COMMITTED, updatedAt = System.currentTimeMillis()))
                    persistence.getAllTransactions().filter { it.id != txId }.forEach { persistence.deleteTransaction(it.id) }
                }
                runCatching { backupStore.retainOnly(setOf(txId)) }
                runCatching { refreshRollbackAvailability() }
                Result.success(Unit)
            } catch (e: Exception) {
                handleFailure(record, targetFile, backupFile, tmpFile, originalSize, fileReplaced)
                Result.failure(e)
            }
        }

    suspend fun rollbackLast(): Result<Unit> = withContext(NonCancellable + dispatchers.io) {
        try {
            val tx = persistence.getLatestTransactionByState(TransactionState.COMMITTED)
                ?: return@withContext Result.failure(IllegalStateException("没有可回滚的操作"))
            val backup = File(tx.backupPath)
            if (!backup.isFile || backup.length() != tx.originalSize) {
                return@withContext Result.failure(IllegalStateException("备份不可用，无法回滚"))
            }
            val target = File(tx.path)
            if (!restoreFromBackup(backup, target, tx.originalSize)) {
                return@withContext Result.failure(IOException("恢复原文件失败"))
            }

            val restoredText: CharSequence? = runCatching {
                TextLoader.load(target, Charset.forName(tx.originalEncoding))
            }.getOrNull()
            val hits = decodeHits(tx.hitsBlob)
            val newSize = target.length()
            val newMtime = target.lastModified()
            persistence.transact {
                val book = persistence.getBook(tx.bookId)
                if (book != null) {
                    val newAnchor: Long
                    if (tx.type == TransactionType.REPLACE && restoredText != null) {
                        val forwardQueryLen = tx.query?.length ?: 0
                        val forwardReplacementLen = tx.replacement?.length ?: 0
                        val oldAnchor = book.anchor.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
                        // 回滚是逆向替换：新文本里的命中长度是 replacement 的长度，还原成 query 的长度。
                        newAnchor = ReplaceEngine.remap(
                            oldOffset = oldAnchor,
                            hits = hits,
                            queryLen = forwardReplacementLen,
                            replacementLen = forwardQueryLen,
                            newLength = restoredText.length,
                        ).toLong()
                        persistence.getBookmarks(tx.bookId).forEach { bookmark ->
                            val oldOffset = bookmark.offset.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
                            val update = ReplaceEngine.remapBookmark(
                                oldOffset = oldOffset,
                                hits = hits,
                                queryLen = forwardReplacementLen,
                                replacementLen = forwardQueryLen,
                                newText = restoredText,
                            )
                            persistence.updateBookmark(bookmark.copy(offset = update.offset.toLong(), excerpt = update.excerpt))
                        }
                    } else {
                        newAnchor = book.anchor
                    }
                    persistence.updateBook(
                        book.copy(
                            encoding = tx.originalEncoding,
                            fileSize = newSize,
                            lastModified = newMtime,
                            anchor = newAnchor,
                            missing = false,
                        ),
                    )
                }
                persistence.clearSearch(tx.bookId)
                persistence.clearPageCache(tx.bookId)
                persistence.clearToc(tx.bookId)
                persistence.updateTransaction(tx.copy(state = TransactionState.ROLLED_BACK, updatedAt = System.currentTimeMillis()))
            }
            runCatching { backupStore.retainOnly(emptySet()) }
            runCatching { refreshRollbackAvailability() }
            Result.success(Unit)
        } catch (e: Exception) {
            runCatching { refreshRollbackAvailability() }
            Result.failure(e)
        }
    }

    /**
     * 启动时检查 PREPARED 事务：备份完整则用备份恢复原文件，否则只清临时文件（此时原文件尚未被改动）。
     * 返回需要提示用户的消息列表。
     */
    suspend fun recoverOnStart(): List<String> = withContext(NonCancellable + dispatchers.io) {
        val messages = ArrayList<String>()
        val prepared = runCatching {
            persistence.getTransactionsByState(TransactionState.PREPARED)
        }.getOrDefault(emptyList())
        for (tx in prepared) {
            val backup = File(tx.backupPath)
            val target = File(tx.path)
            val tmp = File(tx.tmpPath)
            val backupComplete = backup.isFile && backup.length() == tx.originalSize
            if (backupComplete) {
                val restored = runCatching { restoreFromBackup(backup, target, tx.originalSize) }.getOrDefault(false)
                if (restored) {
                    if (tmp.exists()) tmp.delete()
                    runCatching { backup.delete() }
                    markRolledBack(tx)
                    messages.add(RECOVERED_MESSAGE)
                } else {
                    // 恢复失败时保留备份与 PREPARED 记录，下次启动继续尝试。
                    messages.add("上次操作未能自动回滚")
                }
            } else {
                if (tmp.exists()) tmp.delete()
                runCatching { backup.delete() }
                markRolledBack(tx)
                messages.add(RECOVERED_MESSAGE)
            }
        }
        // 仍需保留备份的事务：尚未恢复的 PREPARED，以及最近一次仍可回滚的 COMMITTED。
        val keepIds = runCatching {
            (
                persistence.getTransactionsByState(TransactionState.PREPARED) +
                    persistence.getTransactionsByState(TransactionState.COMMITTED)
                ).map { it.id }.toSet()
        }.getOrDefault(emptySet())
        runCatching { backupStore.retainOnly(keepIds) }
        runCatching { refreshRollbackAvailability() }
        messages
    }

    private suspend fun handleFailure(
        record: TransactionEntity?,
        target: File?,
        backup: File?,
        tmp: File?,
        originalSize: Long,
        fileReplaced: Boolean,
    ) {
        if (record?.state == TransactionState.COMMITTED) return
        if (fileReplaced && target != null && backup != null) {
            val restored = runCatching { restoreFromBackup(backup, target, originalSize) }.getOrDefault(false)
            if (restored) {
                tmp?.delete()
                runCatching { backup.delete() }
                record?.let { markRolledBack(it) }
            }
        } else {
            tmp?.delete()
            runCatching { backup?.delete() }
            record?.let { markRolledBack(it) }
        }
        runCatching { refreshRollbackAvailability() }
    }

    private suspend fun markRolledBack(tx: TransactionEntity) {
        runCatching {
            persistence.transact {
                persistence.updateTransaction(
                    tx.copy(state = TransactionState.ROLLED_BACK, updatedAt = System.currentTimeMillis()),
                )
            }
        }
    }

    private fun restoreIfDamaged(target: File, backup: File, expectedSize: Long) {
        if (!target.isFile || target.length() != expectedSize) {
            runCatching { restoreFromBackup(backup, target, expectedSize) }
        }
    }

    /** 仅当备份存在且大小等于 originalSize 时才恢复；先写同目录临时文件再原子改名。 */
    private fun restoreFromBackup(backup: File, target: File, expectedSize: Long): Boolean {
        if (!backup.isFile || backup.length() != expectedSize) return false
        val tmp = backupStore.tmpFileFor(target)
        if (!backupStore.copyWithSync(backup, tmp) || !tmp.isFile || tmp.length() != expectedSize) {
            tmp.delete()
            return false
        }
        if (!backupStore.moveReplacing(tmp, target)) {
            tmp.delete()
            return false
        }
        return true
    }

    private fun decodeHits(blob: ByteArray?): IntArray {
        val longs = converters.bytesToLongArray(blob) ?: return IntArray(0)
        return IntArray(longs.size) { longs[it].toInt() }
    }

    companion object {
        const val RECOVERED_MESSAGE = "上次操作未完成，已自动回滚"
    }
}
