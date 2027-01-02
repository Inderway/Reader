package com.atoz.reader.data.repo

import androidx.room.withTransaction
import com.atoz.reader.core.AppDispatchers
import com.atoz.reader.data.db.AppDatabase
import com.atoz.reader.data.db.entity.BookEntity
import com.atoz.reader.data.db.entity.FolderEntity
import com.atoz.reader.data.fs.CoverStore
import com.atoz.reader.data.fs.EncodingDetector
import com.atoz.reader.data.fs.EpubLoader
import com.atoz.reader.data.fs.FileAccess
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File

data class SkippedBook(val path: String, val title: String)

data class AddBooksResult(
    val added: List<BookEntity>,
    val skipped: List<SkippedBook>,
    /** 本次新建的文件夹名，按创建顺序且已去重。 */
    val createdFolders: List<String> = emptyList(),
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
    private val coverStore: CoverStore? = null,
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

    /**
     * 加入书架。groupByParentFolder 为 true 时按文件直接父目录名归类到书架文件夹（卷根目录下的文件仍放根层）；
     * 同名文件夹复用已有项，不存在时追加到根层末尾。默认为 false，保持隔空传书等调用方的原有行为。
     */
    suspend fun addBooks(paths: List<String>, groupByParentFolder: Boolean = false): AddBooksResult =
        withContext(dispatchers.io) {
            val prepared = prepareBooks(paths, groupByParentFolder)
            val added = mutableListOf<BookEntity>()
            val skipped = mutableListOf<SkippedBook>()
            val createdFolders = mutableListOf<String>()
            val now = System.currentTimeMillis()
            database.withTransaction {
                var nextOrder = nextRootSortOrder()
                // 文件所在父文件夹名 → 文件夹 id；先放入书架已有的同名文件夹（getAll 按 sortOrder、id 排序，取第一个）。
                val folderIds = HashMap<String, Long>()
                for (folder in folderDao.getAll()) {
                    if (folder.name !in folderIds) folderIds[folder.name] = folder.id
                }
                for (item in prepared) {
                    // 路径唯一索引不允许重复，已存在的引用保持原数据不动（不移动、不为其单独建文件夹）。
                    val existing = bookDao.getByPath(item.path)
                    if (existing != null) {
                        skipped += SkippedBook(existing.path, existing.title)
                        continue
                    }
                    val folderName = item.parentFolderName
                    var folderId: Long? = null
                    val sortOrder: Int
                    if (folderName != null) {
                        val resolvedId = folderIds[folderName] ?: run {
                            val newId = folderDao.insert(
                                FolderEntity(
                                    name = folderName,
                                    sortOrder = nextOrder++,
                                    createdAt = now,
                                ),
                            )
                            folderIds[folderName] = newId
                            createdFolders += folderName
                            newId
                        }
                        folderId = resolvedId
                        // 归入文件夹的图书追加到该文件夹内末尾。
                        sortOrder = (bookDao.getByFolder(resolvedId).maxOfOrNull { it.sortOrder } ?: -1) + 1
                    } else {
                        // 根层图书与文件夹共用排序号空间，追加到根层末尾。
                        sortOrder = nextOrder++
                    }
                    val entity = BookEntity(
                        path = item.path,
                        title = item.title,
                        folderId = folderId,
                        sortOrder = sortOrder,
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
            AddBooksResult(added, skipped, createdFolders)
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
                    cleanBookRows(database, id, backupStore, coverStore)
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
        if (!FileAccess.isBookFile(file) || !file.canRead()) {
            return@withContext RelocateResult.InvalidFile("所选文件不是可读的图书文件")
        }
        val isEpub = FileAccess.isEpubFile(file)
        // EPUB 不做编码检测；书名优先用 OPF 的 dc:title，读不到时退回文件名。
        val encoding = if (isEpub) Charsets.UTF_8.name() else EncodingDetector.detect(file).name()
        val fileSize = file.length()
        val lastModified = file.lastModified()
        val title = if (isEpub) {
            EpubLoader.readTitle(file)?.takeIf { it.isNotBlank() } ?: FileAccess.titleFromFile(file)
        } else {
            FileAccess.titleFromFile(file)
        }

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
        if (result is RelocateResult.Success) {
            // 封面按（bookId, 文件指纹）命名，换文件后清理旧封面，下次显示时按新文件重新提取。
            coverStore?.delete(bookId)
        }
        result
    }

    private suspend fun prepareBooks(paths: List<String>, groupByParentFolder: Boolean): List<PreparedBook> {
        val seen = HashSet<String>()
        val result = mutableListOf<PreparedBook>()
        for (raw in paths) {
            val normalized = FileAccess.normalizePath(raw)
            if (!seen.add(normalized)) continue
            val file = File(normalized)
            val readable = FileAccess.isReadableFile(file)
            val isEpub = FileAccess.isEpubFile(file)
            val encoding = when {
                !readable -> Charsets.UTF_8.name()
                isEpub -> Charsets.UTF_8.name()
                else -> EncodingDetector.detect(file).name()
            }
            val title = if (isEpub && readable) {
                EpubLoader.readTitle(file)?.takeIf { it.isNotBlank() } ?: FileAccess.titleFromFile(file)
            } else {
                FileAccess.titleFromFile(file)
            }
            val parentFolderName = if (groupByParentFolder) {
                FileAccess.shelfParentFolderName(normalized)
            } else {
                null
            }
            result += PreparedBook(
                path = normalized,
                title = title,
                encoding = encoding,
                fileSize = if (readable) file.length() else 0,
                lastModified = if (readable) file.lastModified() else 0,
                missing = !readable,
                parentFolderName = parentFolderName,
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
        val parentFolderName: String?,
    )

    companion object {
        const val LARGE_FILE_WARN_BYTES = 48L * 1024 * 1024
    }
}
