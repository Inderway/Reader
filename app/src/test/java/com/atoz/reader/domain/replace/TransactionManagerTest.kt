package com.atoz.reader.domain.replace

import com.atoz.reader.core.AppDispatchers
import com.atoz.reader.data.db.Converters
import com.atoz.reader.data.db.entity.BookEntity
import com.atoz.reader.data.db.entity.BookmarkEntity
import com.atoz.reader.data.db.entity.TransactionEntity
import com.atoz.reader.data.repo.BackupStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.Charset
import java.nio.file.Files

private val testDispatchers = object : AppDispatchers {
    override val io = Dispatchers.Unconfined
    override val default = Dispatchers.Unconfined
    override val main = Dispatchers.Unconfined
}

private class FakePersistence : TransactionPersistence {
    val books = mutableMapOf<Long, BookEntity>()
    val bookmarks = mutableListOf<BookmarkEntity>()
    val transactions = LinkedHashMap<String, TransactionEntity>()
    var clearSearchCount = 0
    var clearPageCacheCount = 0
    var clearTocCount = 0
    private var transactCalls = 0
    var failOnTransactCall: Int? = null

    override suspend fun <T> transact(block: suspend () -> T): T {
        transactCalls++
        if (failOnTransactCall == transactCalls) {
            failOnTransactCall = null
            throw IllegalStateException("模拟数据库事务失败")
        }
        return block()
    }

    override suspend fun getBook(bookId: Long): BookEntity? = books[bookId]

    override suspend fun updateBook(book: BookEntity) {
        books[book.id] = book
    }

    override suspend fun insertTransaction(transaction: TransactionEntity) {
        transactions[transaction.id] = transaction
    }

    override suspend fun updateTransaction(transaction: TransactionEntity) {
        transactions[transaction.id] = transaction
    }

    override suspend fun getLatestTransactionByState(state: String): TransactionEntity? =
        transactions.values.lastOrNull { it.state == state }

    override suspend fun getTransactionsByState(state: String): List<TransactionEntity> =
        transactions.values.filter { it.state == state }

    override suspend fun getAllTransactions(): List<TransactionEntity> = transactions.values.toList()

    override suspend fun deleteTransaction(id: String) {
        transactions.remove(id)
    }

    override suspend fun getBookmarks(bookId: Long): List<BookmarkEntity> =
        bookmarks.filter { it.bookId == bookId }

    override suspend fun updateBookmark(bookmark: BookmarkEntity) {
        val index = bookmarks.indexOfFirst { it.id == bookmark.id }
        if (index >= 0) bookmarks[index] = bookmark
    }

    override suspend fun clearSearch(bookId: Long) {
        clearSearchCount++
    }

    override suspend fun clearPageCache(bookId: Long) {
        clearPageCacheCount++
    }

    override suspend fun clearToc(bookId: Long) {
        clearTocCount++
    }
}

/** 备份只写一半（返回成功但大小不符），用于验证备份不完整的失败路径。 */
private class PartialBackupStore(dir: File) : BackupStore(dir) {
    override fun copyWithSync(source: File, dest: File): Boolean {
        dest.absoluteFile.parentFile?.mkdirs()
        val bytes = source.readBytes()
        dest.writeBytes(bytes.copyOf(maxOf(0, bytes.size / 2)))
        return true
    }
}

/** 指定次数内原子改名失败。 */
private class FailingMoveStore(dir: File, var refuseMoves: Int) : BackupStore(dir) {
    override fun moveReplacing(tmp: File, target: File): Boolean {
        if (refuseMoves > 0) {
            refuseMoves--
            return false
        }
        return super.moveReplacing(tmp, target)
    }
}

class TransactionManagerTest {

    private class Env(storeFactory: (File) -> BackupStore = { BackupStore(it) }) {
        val root: File = Files.createTempDirectory("reader-tx-test").toFile()
        val bookDir: File = File(root, "books").apply { mkdirs() }
        val backupDir: File = File(root, "tx")
        val bookFile: File = File(bookDir, "book.txt")
        val tmpFile: File = File(bookDir, "book.txt.reader-tmp")
        val persistence = FakePersistence()
        val backupStore: BackupStore = storeFactory(backupDir)
        val manager = TransactionManager(persistence, backupStore, testDispatchers)

        fun cleanup() {
            root.deleteRecursively()
        }

        fun createBook(
            text: String,
            encoding: String,
            anchor: Int = 0,
            bookmarks: List<Pair<Int, String>> = emptyList(),
        ): Long {
            val charset = Charset.forName(encoding)
            bookFile.writeBytes(text.toByteArray(charset))
            val bookId = 1L
            persistence.books[bookId] = BookEntity(
                id = bookId,
                path = bookFile.absolutePath,
                title = "book",
                encoding = encoding,
                fileSize = bookFile.length(),
                lastModified = bookFile.lastModified(),
                anchor = anchor.toLong(),
                addedAt = 1L,
            )
            bookmarks.forEachIndexed { index, (offset, excerpt) ->
                persistence.bookmarks += BookmarkEntity(
                    id = (index + 1).toLong(),
                    bookId = bookId,
                    offset = offset.toLong(),
                    excerpt = excerpt,
                    createdAt = (index + 1).toLong(),
                )
            }
            return bookId
        }
    }

    private fun backupFiles(env: Env): List<File> =
        env.backupDir.listFiles()?.filter { it.name.endsWith(".bak") } ?: emptyList()

    @Test
    fun replaceWritesUtf8UpdatesDbAndRemapsBookmarks() = runBlocking {
        val env = Env()
        try {
            val original = "你好 世界 你好\n第二行内容测试"
            val expected = "hi 世界 hi\n第二行内容测试"
            // 锚点 3（"世界"），书签 6（第二处命中起点）、3（"世界"）
            val bookId = env.createBook(original, "GB18030", anchor = 3, bookmarks = listOf(6 to "旧上下文A", 3 to "旧上下文B"))
            val originalBytes = env.bookFile.readBytes()
            val originalSize = env.bookFile.length()

            val result = env.manager.replace(bookId, "你好", "hi")
            assertEquals(2, result.getOrNull())

            // 原文件内容正确且为 UTF-8。
            val expectedBytes = expected.toByteArray(Charsets.UTF_8)
            assertArrayEquals(expectedBytes, env.bookFile.readBytes())
            assertEquals(expected, env.bookFile.readBytes().toString(Charsets.UTF_8))

            // 编码 / 文件元数据 / 锚点。
            val book = env.persistence.books[bookId]!!
            assertEquals("UTF-8", book.encoding)
            assertEquals(env.bookFile.length(), book.fileSize)
            assertEquals(env.bookFile.lastModified(), book.lastModified)
            assertEquals(3L, book.anchor)

            // 书签按同一规则重映射并重算上下文（新文本较短，前 20 + 后 40 取全文并替换换行）。
            val bm1 = env.persistence.bookmarks.first { it.id == 1L }
            val bm2 = env.persistence.bookmarks.first { it.id == 2L }
            assertEquals(6L, bm1.offset)
            assertEquals(3L, bm2.offset)
            assertEquals(expected.replace('\n', ' '), bm1.excerpt)
            assertEquals(expected.replace('\n', ' '), bm2.excerpt)

            // 缓存清空。
            assertEquals(1, env.persistence.clearSearchCount)
            assertEquals(1, env.persistence.clearPageCacheCount)
            assertEquals(1, env.persistence.clearTocCount)

            // 事务记录与备份。
            val tx = env.persistence.transactions.values.single()
            assertEquals(TransactionState.COMMITTED, tx.state)
            assertEquals(TransactionType.REPLACE, tx.type)
            assertEquals(2, tx.hitCount)
            assertEquals("你好", tx.query)
            assertEquals("hi", tx.replacement)
            assertEquals("GB18030", tx.originalEncoding)
            assertEquals("UTF-8", tx.newEncoding)
            assertEquals(originalSize, tx.originalSize)
            val hits = Converters().bytesToLongArray(tx.hitsBlob)!!.map { it.toInt() }.toIntArray()
            assertArrayEquals(intArrayOf(0, 6), hits)

            val backup = File(tx.backupPath)
            assertTrue(backup.isFile)
            assertEquals(originalSize, backup.length())
            assertArrayEquals(originalBytes, backup.readBytes())
            assertEquals(listOf(backup.name), backupFiles(env).map { it.name })
            assertFalse(env.tmpFile.exists())
            assertTrue(env.manager.refreshRollbackAvailability())
        } finally {
            env.cleanup()
        }
    }

    @Test
    fun replaceWithoutHitsDoesNotCreateTransaction() = runBlocking {
        val env = Env()
        try {
            val bookId = env.createBook("abc", "UTF-8")
            val originalBytes = env.bookFile.readBytes()
            val result = env.manager.replace(bookId, "zzz", "x")
            assertEquals(0, result.getOrNull())
            assertArrayEquals(originalBytes, env.bookFile.readBytes())
            assertTrue(env.persistence.transactions.isEmpty())
            assertTrue(backupFiles(env).isEmpty())
            assertFalse(env.tmpFile.exists())
            assertEquals(0, env.persistence.clearSearchCount)
        } finally {
            env.cleanup()
        }
    }

    @Test
    fun replaceFailsCleanlyWhenBackupIsIncomplete() = runBlocking {
        val env = Env { PartialBackupStore(it) }
        try {
            val originalBytes = "abcabc".toByteArray()
            val bookId = env.createBook("abcabc", "UTF-8")
            val result = env.manager.replace(bookId, "abc", "x")
            assertTrue(result.isFailure)

            // 原文件、书数据、缓存都未被改动。
            assertArrayEquals(originalBytes, env.bookFile.readBytes())
            val book = env.persistence.books[bookId]!!
            assertEquals("UTF-8", book.encoding)
            assertEquals(0, book.anchor.toInt())
            assertEquals(0, env.persistence.clearSearchCount)
            assertEquals(0, env.persistence.clearPageCacheCount)
            assertEquals(0, env.persistence.clearTocCount)

            // 事务被标记已回滚，半成品备份与临时文件被清理，无可回滚机会。
            assertEquals(TransactionState.ROLLED_BACK, env.persistence.transactions.values.single().state)
            assertTrue(backupFiles(env).isEmpty())
            assertFalse(env.tmpFile.exists())
            assertFalse(env.manager.refreshRollbackAvailability())
        } finally {
            env.cleanup()
        }
    }

    @Test
    fun replaceFailureOnAtomicMoveRollsBackAndCleansUp() = runBlocking {
        val env = Env { FailingMoveStore(it, refuseMoves = 1) }
        try {
            val originalBytes = "abcabc".toByteArray()
            val bookId = env.createBook("abcabc", "UTF-8")
            val result = env.manager.replace(bookId, "abc", "x")
            assertTrue(result.isFailure)

            assertArrayEquals(originalBytes, env.bookFile.readBytes())
            assertEquals(TransactionState.ROLLED_BACK, env.persistence.transactions.values.single().state)
            assertTrue(backupFiles(env).isEmpty())
            assertFalse(env.tmpFile.exists())
            // 目标目录只剩原文件，没有残留临时文件。
            assertEquals(listOf(env.bookFile.name), env.bookDir.listFiles()!!.map { it.name })
            assertEquals(0, env.persistence.clearSearchCount)
            assertEquals("UTF-8", env.persistence.books[bookId]!!.encoding)
            assertFalse(env.manager.refreshRollbackAvailability())
        } finally {
            env.cleanup()
        }
    }

    @Test
    fun replaceFailureDuringDbCommitRestoresOriginalFile() = runBlocking {
        val env = Env()
        try {
            val originalBytes = "abcabc".toByteArray()
            val bookId = env.createBook("abcabc", "UTF-8", bookmarks = listOf(0 to "旧上下文"))
            // 第 1 次 transact 是写 PREPARED；让第 2 次（提交）失败。
            env.persistence.failOnTransactCall = 2
            val result = env.manager.replace(bookId, "abc", "x")
            assertTrue(result.isFailure)

            // 文件已被改名覆盖，但提交失败后必须用备份自动恢复原文件，DB 保持原样。
            assertArrayEquals(originalBytes, env.bookFile.readBytes())
            assertEquals(TransactionState.ROLLED_BACK, env.persistence.transactions.values.single().state)
            assertEquals("UTF-8", env.persistence.books[bookId]!!.encoding)
            assertEquals(0, env.persistence.clearSearchCount)
            assertEquals(0L, env.persistence.bookmarks.single().offset)
            assertEquals("旧上下文", env.persistence.bookmarks.single().excerpt)
            assertTrue(backupFiles(env).isEmpty())
            assertFalse(env.tmpFile.exists())
            assertFalse(env.manager.refreshRollbackAvailability())
        } finally {
            env.cleanup()
        }
    }

    @Test
    fun convertWritesUtf8KeepsAnchorAndBookmarksAndRollbackRestoresEncoding() = runBlocking {
        val env = Env()
        try {
            val text = "中文内容测试"
            val originalBytes = text.toByteArray(Charset.forName("GB18030"))
            val bookId = env.createBook(text, "GB18030", anchor = 2, bookmarks = listOf(2 to "原书签上下文"))
            val originalExcerpt = env.persistence.bookmarks.single().excerpt

            val result = env.manager.convert(bookId, Charset.forName("GB18030"))
            assertTrue(result.isSuccess)

            // 写回为 UTF-8，字符内容不变。
            assertEquals(text, env.bookFile.readBytes().toString(Charsets.UTF_8))
            assertArrayEquals(text.toByteArray(Charsets.UTF_8), env.bookFile.readBytes())
            val book = env.persistence.books[bookId]!!
            assertEquals("UTF-8", book.encoding)
            // 转码后字符偏移一致：锚点、书签偏移与上下文都不变。
            assertEquals(2L, book.anchor)
            assertEquals(2L, env.persistence.bookmarks.single().offset)
            assertEquals(originalExcerpt, env.persistence.bookmarks.single().excerpt)
            assertEquals(1, env.persistence.clearSearchCount)
            assertEquals(1, env.persistence.clearPageCacheCount)
            assertEquals(1, env.persistence.clearTocCount)

            val tx = env.persistence.transactions.values.single()
            assertEquals(TransactionState.COMMITTED, tx.state)
            assertEquals(TransactionType.CONVERT, tx.type)
            assertEquals("GB18030", tx.originalEncoding)
            assertEquals("UTF-8", tx.newEncoding)
            assertArrayEquals(originalBytes, File(tx.backupPath).readBytes())
            assertTrue(env.manager.refreshRollbackAvailability())

            // 回滚恢复原编码与原字节，书签/锚点仍不变。
            val rollback = env.manager.rollbackLast()
            assertTrue(rollback.isSuccess)
            assertArrayEquals(originalBytes, env.bookFile.readBytes())
            val restoredBook = env.persistence.books[bookId]!!
            assertEquals("GB18030", restoredBook.encoding)
            assertEquals(2L, restoredBook.anchor)
            assertEquals(2L, env.persistence.bookmarks.single().offset)
            assertEquals(originalExcerpt, env.persistence.bookmarks.single().excerpt)
            assertEquals(2, env.persistence.clearSearchCount)
            assertEquals(TransactionState.ROLLED_BACK, env.persistence.transactions.values.single().state)
            assertTrue(backupFiles(env).isEmpty())
            assertFalse(env.tmpFile.exists())
            assertFalse(env.manager.refreshRollbackAvailability())
        } finally {
            env.cleanup()
        }
    }

    @Test
    fun convertFailureOnAtomicMoveLeavesOriginalAndCleansUp() = runBlocking {
        val env = Env { FailingMoveStore(it, refuseMoves = 1) }
        try {
            val originalBytes = "中文".toByteArray(Charset.forName("GB18030"))
            val bookId = env.createBook("中文", "GB18030")
            val result = env.manager.convert(bookId, Charset.forName("GB18030"))
            assertTrue(result.isFailure)
            assertArrayEquals(originalBytes, env.bookFile.readBytes())
            assertEquals("GB18030", env.persistence.books[bookId]!!.encoding)
            assertEquals(TransactionState.ROLLED_BACK, env.persistence.transactions.values.single().state)
            assertTrue(backupFiles(env).isEmpty())
            assertFalse(env.tmpFile.exists())
            assertEquals(0, env.persistence.clearSearchCount)
        } finally {
            env.cleanup()
        }
    }

    @Test
    fun rollbackReversesReplaceForAnchorBookmarksAndEncoding() = runBlocking {
        val env = Env()
        try {
            val original = "甲乙 丙 甲乙"
            val originalBytes = original.toByteArray(Charset.forName("GB18030"))
            val bookId = env.createBook(original, "GB18030", anchor = 3, bookmarks = listOf(0 to "旧1", 3 to "旧2"))
            // 正向替换：甲乙 -> XYZ（变长）。锚点 3 与书签 3 都在命中之后，正向 +1。
            assertTrue(env.manager.replace(bookId, "甲乙", "XYZ").isSuccess)
            assertEquals("XYZ 丙 XYZ", env.bookFile.readBytes().toString(Charsets.UTF_8))
            assertEquals(4L, env.persistence.books[bookId]!!.anchor)
            assertEquals(listOf(0L, 4L), env.persistence.bookmarks.map { it.offset })

            val rollback = env.manager.rollbackLast()
            assertTrue(rollback.isSuccess)
            assertArrayEquals(originalBytes, env.bookFile.readBytes())
            val book = env.persistence.books[bookId]!!
            assertEquals("GB18030", book.encoding)
            assertEquals(3L, book.anchor)
            assertEquals(listOf(0L, 3L), env.persistence.bookmarks.map { it.offset })
            assertEquals(original.replace(' ', ' '), env.persistence.bookmarks.first { it.id == 1L }.excerpt)
            assertEquals(original, env.persistence.bookmarks.first { it.id == 2L }.excerpt)
            assertEquals(2, env.persistence.clearSearchCount)
            assertEquals(2, env.persistence.clearPageCacheCount)
            assertEquals(2, env.persistence.clearTocCount)
            assertEquals(TransactionState.ROLLED_BACK, env.persistence.transactions.values.single().state)
            assertTrue(backupFiles(env).isEmpty())
            assertFalse(env.tmpFile.exists())
            assertFalse(env.manager.refreshRollbackAvailability())
        } finally {
            env.cleanup()
        }
    }

    @Test
    fun newTransactionDiscardsPreviousRollbackAndBackup() = runBlocking {
        val env = Env()
        try {
            val bookId = env.createBook("aa aa", "UTF-8")
            assertTrue(env.manager.replace(bookId, "aa", "b").isSuccess)
            val firstTxId = env.persistence.transactions.values.single().id
            assertEquals("b b", env.bookFile.readText(Charsets.UTF_8))

            assertTrue(env.manager.replace(bookId, "b", "cc").isSuccess)
            assertEquals("cc cc", env.bookFile.readText(Charsets.UTF_8))

            // 旧事务记录与旧备份被清理，只保留最近一次。
            val txs = env.persistence.transactions.values.toList()
            assertEquals(1, txs.size)
            assertEquals(TransactionState.COMMITTED, txs.single().state)
            assertTrue(txs.single().id != firstTxId)
            assertEquals(listOf("${txs.single().id}.bak"), backupFiles(env).map { it.name })

            // 回滚只能回到第一次替换后的内容（第二次的备份），不能回到最初。
            assertTrue(env.manager.rollbackLast().isSuccess)
            assertEquals("b b", env.bookFile.readText(Charsets.UTF_8))
            assertFalse(env.manager.refreshRollbackAvailability())
            assertTrue(env.manager.rollbackLast().isFailure)
        } finally {
            env.cleanup()
        }
    }

    @Test
    fun rollbackWithoutTransactionFails() = runBlocking {
        val env = Env()
        try {
            assertTrue(env.manager.rollbackLast().isFailure)
        } finally {
            env.cleanup()
        }
    }

    private fun createPreparedEnv(env: Env, backupContent: ByteArray?, targetContent: ByteArray, originalSize: Long): String {
        val txId = "tx-prepared"
        val target = env.bookFile
        target.writeBytes(targetContent)
        env.tmpFile.writeBytes(targetContent)
        val backup = env.backupStore.backupFile(txId)
        if (backupContent != null) {
            backup.absoluteFile.parentFile?.mkdirs()
            backup.writeBytes(backupContent)
        }
        env.persistence.books[1L] = BookEntity(
            id = 1L,
            path = target.absolutePath,
            title = "book",
            encoding = "UTF-8",
            fileSize = originalSize,
            lastModified = 1L,
            anchor = 0L,
            addedAt = 1L,
        )
        env.persistence.transactions[txId] = TransactionEntity(
            id = txId,
            bookId = 1L,
            path = target.absolutePath,
            type = TransactionType.REPLACE,
            state = TransactionState.PREPARED,
            backupPath = backup.absolutePath,
            tmpPath = env.tmpFile.absolutePath,
            originalSize = originalSize,
            originalMtime = 1L,
            originalEncoding = "UTF-8",
            newEncoding = "UTF-8",
            query = "old",
            replacement = "new",
            hitCount = 1,
            hitsBlob = null,
            createdAt = 1L,
            updatedAt = 1L,
        )
        return txId
    }

    @Test
    fun recoverOnStartRestoresOriginalWhenBackupIsComplete() = runBlocking {
        val env = Env()
        try {
            val original = "ORIGINAL CONTENT".toByteArray()
            val newContent = "NEW CONTENT".toByteArray()
            val txId = createPreparedEnv(env, backupContent = original, targetContent = newContent, originalSize = original.size.toLong())

            val messages = env.manager.recoverOnStart()
            assertEquals(listOf(TransactionManager.RECOVERED_MESSAGE), messages)
            assertArrayEquals(original, env.bookFile.readBytes())
            assertFalse(env.tmpFile.exists())
            assertEquals(TransactionState.ROLLED_BACK, env.persistence.transactions[txId]!!.state)
            assertTrue(backupFiles(env).isEmpty())
            assertFalse(env.manager.refreshRollbackAvailability())
        } finally {
            env.cleanup()
        }
    }

    @Test
    fun recoverOnStartOnlyCleansTempWhenBackupIsIncomplete() = runBlocking {
        val env = Env()
        try {
            val newContent = "NEW CONTENT".toByteArray()
            val partialBackup = "ORIG".toByteArray()
            val txId = createPreparedEnv(
                env,
                backupContent = partialBackup,
                targetContent = newContent,
                originalSize = 100L,
            )

            val messages = env.manager.recoverOnStart()
            assertEquals(listOf(TransactionManager.RECOVERED_MESSAGE), messages)
            // 备份不完整时原文件保持不动（此时原文件实际上还没被改写），临时文件与半成品备份被删。
            assertArrayEquals(newContent, env.bookFile.readBytes())
            assertFalse(env.tmpFile.exists())
            assertEquals(TransactionState.ROLLED_BACK, env.persistence.transactions[txId]!!.state)
            assertTrue(backupFiles(env).isEmpty())
        } finally {
            env.cleanup()
        }
    }

    @Test
    fun recoverOnStartWithMissingBackupOnlyCleansTemp() = runBlocking {
        val env = Env()
        try {
            val newContent = "NEW CONTENT".toByteArray()
            val txId = createPreparedEnv(env, backupContent = null, targetContent = newContent, originalSize = 16L)
            val messages = env.manager.recoverOnStart()
            assertEquals(listOf(TransactionManager.RECOVERED_MESSAGE), messages)
            assertArrayEquals(newContent, env.bookFile.readBytes())
            assertFalse(env.tmpFile.exists())
            assertEquals(TransactionState.ROLLED_BACK, env.persistence.transactions[txId]!!.state)
        } finally {
            env.cleanup()
        }
    }

    @Test
    fun recoverOnStartKeepsRollbackBackupOfCommittedTransaction() = runBlocking {
        val env = Env()
        try {
            val bookId = env.createBook("abc abc", "UTF-8")
            assertTrue(env.manager.replace(bookId, "abc", "x").isSuccess)
            val tx = env.persistence.transactions.values.single()
            assertTrue(File(tx.backupPath).isFile)

            // 模拟正常重启（没有任何 PREPARED 事务）：已提交事务的备份必须保留，回滚机会不能丢。
            val messages = env.manager.recoverOnStart()
            assertTrue(messages.isEmpty())
            assertTrue(File(tx.backupPath).isFile)
            assertTrue(env.manager.refreshRollbackAvailability())
            assertTrue(env.manager.rollbackLast().isSuccess)
            assertEquals("abc abc", env.bookFile.readText(Charsets.UTF_8))
        } finally {
            env.cleanup()
        }
    }

    @Test
    fun recoverOnStartDoesNothingWithoutPreparedTransactions() = runBlocking {
        val env = Env()
        try {
            env.createBook("hello", "UTF-8")
            val messages = env.manager.recoverOnStart()
            assertTrue(messages.isEmpty())
            assertNotNull(env.persistence.books[1L])
        } finally {
            env.cleanup()
        }
    }
}
