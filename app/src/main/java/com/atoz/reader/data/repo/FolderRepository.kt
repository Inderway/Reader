package com.atoz.reader.data.repo

import androidx.room.withTransaction
import com.atoz.reader.core.AppDispatchers
import com.atoz.reader.data.db.AppDatabase
import com.atoz.reader.data.db.entity.FolderEntity
import com.atoz.reader.data.fs.CoverStore
import com.atoz.reader.domain.shelf.ShelfArrangement
import com.atoz.reader.domain.shelf.ShelfKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

class FolderRepository(
    private val database: AppDatabase,
    private val dispatchers: AppDispatchers,
    private val backupStore: BackupStore,
    private val coverStore: CoverStore? = null,
) {
    private val folderDao = database.folderDao()
    private val bookDao = database.bookDao()

    fun observeAll(): Flow<List<FolderEntity>> = folderDao.observeAll()

    suspend fun getAll(): List<FolderEntity> = withContext(dispatchers.io) { folderDao.getAll() }

    suspend fun getById(id: Long): FolderEntity? = withContext(dispatchers.io) { folderDao.getById(id) }

    suspend fun create(name: String): Long = withContext(dispatchers.io) {
        // 书架根层图书与文件夹共用排序号空间，新文件夹排到最末。
        val maxFolder = folderDao.getAll().maxOfOrNull { it.sortOrder } ?: -1
        val maxBook = bookDao.getByFolder(null).maxOfOrNull { it.sortOrder } ?: -1
        folderDao.insert(
            FolderEntity(
                name = name,
                sortOrder = maxOf(maxFolder, maxBook) + 1,
                createdAt = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun rename(id: Long, name: String) {
        withContext(dispatchers.io) {
            val folder = folderDao.getById(id) ?: return@withContext
            folderDao.update(folder.copy(name = name))
        }
    }

    /**
     * 把一次拖拽整理结果整体写回数据库：缺失的文件夹（新建）插入，已有图书/文件夹的 folderId 与 sortOrder 按结果更新。
     * 结果里每层 sortOrder 已由 ShelfOrdering 重排为 0..n-1，重启后按 sortOrder 排序即为拖拽后的顺序。
     */
    suspend fun applyArrangement(arrangement: ShelfArrangement, newFolderName: String? = null) {
        withContext(dispatchers.io) {
            database.withTransaction {
                val now = System.currentTimeMillis()
                val existingFolders = folderDao.getAll().associateBy { it.id }
                for (node in arrangement.root) {
                    when (node.kind) {
                        ShelfKind.FOLDER -> {
                            val existing = existingFolders[node.id]
                            if (existing == null) {
                                folderDao.insert(
                                    FolderEntity(
                                        id = node.id,
                                        name = newFolderName?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_FOLDER_NAME,
                                        sortOrder = node.sortOrder,
                                        createdAt = now,
                                    ),
                                )
                            } else if (existing.sortOrder != node.sortOrder) {
                                folderDao.update(existing.copy(sortOrder = node.sortOrder))
                            }
                        }

                        ShelfKind.BOOK -> {
                            val book = bookDao.getById(node.id) ?: continue
                            if (book.folderId != null || book.sortOrder != node.sortOrder) {
                                bookDao.update(book.copy(folderId = null, sortOrder = node.sortOrder))
                            }
                        }
                    }
                }
                for ((folderId, books) in arrangement.folderBooks) {
                    for (node in books) {
                        val book = bookDao.getById(node.id) ?: continue
                        if (book.folderId != folderId || book.sortOrder != node.sortOrder) {
                            bookDao.update(book.copy(folderId = folderId, sortOrder = node.sortOrder))
                        }
                    }
                }
            }
        }
    }

    /**
     * 删除文件夹时一并移除其中图书的引用及附属数据。
     * deleteFiles 默认为 false，本地文件不动；为 true 时在数据库事务提交后删除被移除图书的本地文件并返回失败路径列表。
     */
    suspend fun deleteFolders(ids: Collection<Long>, deleteFiles: Boolean = false): List<String> {
        val distinct = ids.distinct()
        if (distinct.isEmpty()) return emptyList()
        return withContext(dispatchers.io) {
            val paths = ArrayList<String>()
            database.withTransaction {
                for (folderId in distinct) {
                    for (book in bookDao.getByFolder(folderId)) {
                        paths += book.path
                        cleanBookRows(database, book.id, backupStore, coverStore)
                        bookDao.deleteById(book.id)
                    }
                    folderDao.deleteById(folderId)
                }
            }
            if (deleteFiles) deleteLocalFiles(paths) else emptyList()
        }
    }

    companion object {
        const val DEFAULT_FOLDER_NAME = "新建文件夹"
    }
}
