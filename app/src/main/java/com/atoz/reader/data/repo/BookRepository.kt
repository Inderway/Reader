package com.atoz.reader.data.repo

import androidx.room.withTransaction
import com.atoz.reader.core.AppDispatchers
import com.atoz.reader.data.db.AppDatabase
import com.atoz.reader.data.db.entity.BookEntity
import com.atoz.reader.data.fs.EncodingDetector
import com.atoz.reader.data.fs.FileAccess
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File

data class SkippedBook(val path: String, val title: String)

data class AddBooksResult(
    val added: List<BookEntity>,
    val skipped: List<SkippedBook>,
)

sealed interface RelocateResult {
    data class Success(val book: BookEntity) : RelocateResult
    data class Conflict(val existingTitle: String) : RelocateResult
    data class InvalidFile(val reason: String) : RelocateResult
    data class NotFound(val bookId: Long) : RelocateResult
}

class BookRepository(
    private val database: AppDatabase,
    private val dispatchers: AppDispatchers,
    private val backupStore: BackupStore,
) {
    private val bookDao = database.bookDao()
    private val folderDao = database.folderDao()
    private val pageCacheDao = database.pageCacheDao()

    fun observeAll(): Flow<List<BookEntity>> = bookDao.observeAll()

    suspend fun getAll(): List<BookEntity> = withContext(dispatchers.io) { bookDao.getAll() }

    suspend fun getById(id: Long): BookEntity? = withContext(dispatchers.io) { bookDao.getById(id) }

    fun observeById(id: Long): Flow<BookEntity?> = bookDao.observeById(id)

    suspend fun updateAnchor(bookId: Long, anchor: Long) {
        withContext(dispatchers.io) { bookDao.updateAnchor(bookId, anchor.coerceAtLeast(0L)) }
    }

    /** 文件被外部修改后同步元数据，布局键随之变化，旧分页缓存自然失效。 */
    suspend fun updateFileMeta(bookId: Long, fileSize: Long, lastModified: Long) {
        withContext(dispatchers.io) { bookDao.updateFileMeta(bookId, fileSize, lastModified) }
    }

    suspend fun addBooks(paths: List<String>): AddBooksResult = withContext(dispatchers.io) {
        val prepared = prepareBooks(paths)
        val added = mutableListOf<BookEntity>()
        val skipped = mutableListOf<SkippedBook>()
        val now = System.currentTimeMillis()
        database.withTransaction {
            var nextOrder = nextRootSortOrder()
            for (item in prepared) {
                // 路径唯一索引不允许重复，已存在的引用保持原数据不动。
                val existing = bookDao.getByPath(item.path)
                if (existing != null) {
                    skipped += SkippedBook(existing.path, existing.title)
                    continue
                }
                val entity = BookEntity(
                    path = item.path,
                    title = item.title,
                    folderId = null,
                    sortOrder = nextOrder++,
                    encoding = item.encoding,
                    fileSize = item.fileSize,
                    lastModified = item.lastModified,
                    anchor = 0,
                    missing = item.missing,
                    addedAt = now,
                )
                val id = bookDao.insert(entity)
                added += entity.copy(id = id)
            }
        }
        AddBooksResult(added, skipped)
    }

    /**
     * 删除图书引用及附属数据（含 filesDir/tx 备份清理）。
     * deleteFiles 默认为 false，保持只移除引用、不动本地文件；为 true 时在数据库事务提交后逐个删除本地文件，
     * 删除失败不回滚引用移除，返回失败的文件路径列表。
     */
    suspend fun deleteBooks(ids: Collection<Long>, deleteFiles: Boolean = false): List<String> {
        val distinct = ids.distinct()
        if (distinct.isEmpty()) return emptyList()
        return withContext(dispatchers.io) {
            val paths = ArrayList<String>()
            database.withTransaction {
                for (id in distinct) {
                    bookDao.getById(id)?.let { paths += it.path }
                    cleanBookRows(database, id, backupStore)
                    bookDao.deleteById(id)
                }
            }
            if (deleteFiles) deleteLocalFiles(paths) else emptyList()
        }
    }

    /** 返回实际发生变化的条数；文件在进程外被删除后靠它把书架标记刷新成“文件缺失”。 */
    suspend fun refreshMissing(): Int = withContext(dispatchers.io) {
        var changed = 0
        for (book in bookDao.getAll()) {
            val missing = !FileAccess.isReadableFile(File(book.path))
            if (missing != book.missing) {
                bookDao.updateMissing(book.id, missing)
                changed++
            }
        }
        changed
    }

    suspend fun relocate(bookId: Long, newPath: String): RelocateResult = withContext(dispatchers.io) {
        val normalized = FileAccess.normalizePath(newPath)
        val file = File(normalized)
        if (!FileAccess.isTxtFile(file) || !file.canRead()) {
            return@withContext RelocateResult.InvalidFile("所选文件不是可读的 txt")
        }
        val encoding = EncodingDetector.detect(file).name()
        val fileSize = file.length()
        val lastModified = file.lastModified()
        val title = FileAccess.titleFromFile(file)

        var result: RelocateResult = RelocateResult.NotFound(bookId)
        database.withTransaction {
            val book = bookDao.getById(bookId)
            if (book == null) {
                result = RelocateResult.NotFound(bookId)
                return@withTransaction
            }
            val occupant = bookDao.getByPath(normalized)
            if (occupant != null && occupant.id != bookId) {
                result = RelocateResult.Conflict(occupant.title)
                return@withTransaction
            }
            val updated = book.copy(
                path = normalized,
                title = title,
                encoding = encoding,
                fileSize = fileSize,
                lastModified = lastModified,
                missing = false,
            )
            bookDao.update(updated)
            // 换文件后旧分页与内容无关；进度、书签、搜索结果按需求 §1.8 保留，目录需按新文件重新解析。
            pageCacheDao.deleteByBook(bookId)
            database.tocDao().deleteByBook(bookId)
            database.kvDao().delete(TocRepository.metaKey(bookId))
            result = RelocateResult.Success(updated)
        }
        result
    }

    private suspend fun prepareBooks(paths: List<String>): List<PreparedBook> {
        val seen = HashSet<String>()
        val result = mutableListOf<PreparedBook>()
        for (raw in paths) {
            val normalized = FileAccess.normalizePath(raw)
            if (!seen.add(normalized)) continue
            val file = File(normalized)
            val readable = FileAccess.isReadableFile(file)
            val encoding = if (readable) {
                EncodingDetector.detect(file).name()
            } else {
                Charsets.UTF_8.name()
            }
            result += PreparedBook(
                path = normalized,
                title = FileAccess.titleFromFile(file),
                encoding = encoding,
                fileSize = if (readable) file.length() else 0,
                lastModified = if (readable) file.lastModified() else 0,
                missing = !readable,
            )
        }
        return result
    }

    private suspend fun nextRootSortOrder(): Int {
        val maxBook = bookDao.getByFolder(null).maxOfOrNull { it.sortOrder } ?: -1
        val maxFolder = folderDao.getAll().maxOfOrNull { it.sortOrder } ?: -1
        return maxOf(maxBook, maxFolder) + 1
    }

    private data class PreparedBook(
        val path: String,
        val title: String,
        val encoding: String,
        val fileSize: Long,
        val lastModified: Long,
        val missing: Boolean,
    )

    companion object {
        const val LARGE_FILE_WARN_BYTES = 48L * 1024 * 1024
    }
}
