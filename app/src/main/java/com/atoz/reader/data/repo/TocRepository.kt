package com.atoz.reader.data.repo

import androidx.room.withTransaction
import com.atoz.reader.core.AppDispatchers
import com.atoz.reader.data.db.AppDatabase
import com.atoz.reader.data.db.entity.KvEntity
import com.atoz.reader.data.db.entity.TocEntity
import com.atoz.reader.domain.model.TocItem
import kotlinx.coroutines.withContext

class TocRepository(
    private val database: AppDatabase,
    private val dispatchers: AppDispatchers,
) {
    private val tocDao = database.tocDao()
    private val kvDao = database.kvDao()

    /**
     * 返回 null 表示没有缓存或缓存对应的文件大小/修改时间已不匹配，需要重新解析；
     * 返回空列表表示已解析过且确认无目录（避免每次打开都重复扫描）。
     */
    suspend fun getCached(bookId: Long, fileSize: Long, lastModified: Long): List<TocEntity>? =
        withContext(dispatchers.io) {
            val meta = kvDao.get(metaKey(bookId))?.value
            if (!isCacheValid(meta, fileSize, lastModified)) return@withContext null
            tocDao.getByBook(bookId)
        }

    suspend fun save(bookId: Long, fileSize: Long, lastModified: Long, items: List<TocItem>) {
        withContext(dispatchers.io) {
            database.withTransaction {
                tocDao.deleteByBook(bookId)
                if (items.isNotEmpty()) {
                    tocDao.insertAll(
                        items.map { item ->
                            TocEntity(
                                bookId = bookId,
                                offset = item.offset.toLong(),
                                title = item.title,
                                ordinal = item.ordinal,
                            )
                        },
                    )
                }
                kvDao.put(KvEntity(metaKey(bookId), metaValue(fileSize, lastModified)))
            }
        }
    }

    suspend fun clear(bookId: Long) {
        withContext(dispatchers.io) {
            database.withTransaction {
                tocDao.deleteByBook(bookId)
                kvDao.delete(metaKey(bookId))
            }
        }
    }

    companion object {
        private const val META_KEY_PREFIX = "tocMeta:"

        /** 目录解析规则变更时递增，使所有旧缓存失效并重新解析。 */
        const val PARSER_VERSION = 2

        fun metaKey(bookId: Long): String = "$META_KEY_PREFIX$bookId"

        private fun metaValue(fileSize: Long, lastModified: Long): String =
            "$fileSize:$lastModified:$PARSER_VERSION"

        /** 目录缓存指纹校验：文件大小、修改时间与解析器版本三者均一致才有效。 */
        internal fun isCacheValid(meta: String?, fileSize: Long, lastModified: Long): Boolean =
            meta != null && meta == metaValue(fileSize, lastModified)
    }
}
