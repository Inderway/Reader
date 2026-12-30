package com.atoz.reader.data.repo

import com.atoz.reader.core.AppDispatchers
import com.atoz.reader.data.db.Converters
import com.atoz.reader.data.db.dao.PageCacheDao
import com.atoz.reader.data.db.entity.PageCacheEntity
import kotlinx.coroutines.withContext

data class CachedPageOffsets(
    val offsets: IntArray,
    val complete: Boolean,
)

class PageCacheRepository(
    private val pageCacheDao: PageCacheDao,
    private val dispatchers: AppDispatchers,
) {
    // 偏移数组与 LongArray <-> ByteArray 的序列化统一复用 Room 的 Converters，不另写一套。
    private val converters = Converters()

    suspend fun load(bookId: Long, layoutKey: String): CachedPageOffsets? = withContext(dispatchers.io) {
        val entity = pageCacheDao.get(bookId, layoutKey) ?: return@withContext null
        val longs = converters.bytesToLongArray(entity.offsets) ?: return@withContext null
        if (longs.size != entity.pageCount + 1) return@withContext null
        val offsets = IntArray(longs.size)
        for (index in longs.indices) {
            val value = longs[index]
            if (value < 0 || value > Int.MAX_VALUE) return@withContext null
            offsets[index] = value.toInt()
        }
        CachedPageOffsets(offsets, entity.complete)
    }

    suspend fun save(bookId: Long, layoutKey: String, offsets: IntArray, complete: Boolean) {
        if (offsets.size < 2) return
        val longs = LongArray(offsets.size) { offsets[it].toLong() }
        val bytes = converters.longArrayToBytes(longs) ?: return
        withContext(dispatchers.io) {
            pageCacheDao.upsert(
                PageCacheEntity(
                    bookId = bookId,
                    layoutKey = layoutKey,
                    pageCount = offsets.size - 1,
                    complete = complete,
                    offsets = bytes,
                    updatedAt = System.currentTimeMillis(),
                ),
            )
        }
    }

    suspend fun delete(bookId: Long, layoutKey: String) {
        withContext(dispatchers.io) { pageCacheDao.delete(bookId, layoutKey) }
    }
}
