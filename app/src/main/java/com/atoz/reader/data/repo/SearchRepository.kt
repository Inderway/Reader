package com.atoz.reader.data.repo

import androidx.room.withTransaction
import com.atoz.reader.core.AppDispatchers
import com.atoz.reader.data.db.AppDatabase
import com.atoz.reader.data.db.entity.SearchHitEntity
import com.atoz.reader.data.db.entity.SearchStateEntity
import com.atoz.reader.domain.search.SearchHit
import kotlinx.coroutines.withContext

class SearchRepository(
    private val database: AppDatabase,
    private val dispatchers: AppDispatchers,
) {
    private val searchDao = database.searchDao()

    suspend fun getState(bookId: Long): SearchStateEntity? =
        withContext(dispatchers.io) { searchDao.getState(bookId) }

    suspend fun getHits(bookId: Long): List<SearchHitEntity> =
        withContext(dispatchers.io) { searchDao.getHits(bookId) }

    suspend fun clear(bookId: Long) {
        withContext(dispatchers.io) {
            database.withTransaction {
                searchDao.deleteHits(bookId)
                searchDao.deleteState(bookId)
            }
        }
    }

    suspend fun save(bookId: Long, query: String, total: Int, hits: List<SearchHit>, finished: Boolean = true) {
        withContext(dispatchers.io) {
            database.withTransaction {
                searchDao.deleteHits(bookId)
                searchDao.deleteState(bookId)
                searchDao.upsertState(
                    SearchStateEntity(
                        bookId = bookId,
                        query = query,
                        totalCount = total,
                        storedCount = hits.size,
                        finished = finished,
                        updatedAt = System.currentTimeMillis(),
                    ),
                )
                if (hits.isNotEmpty()) {
                    searchDao.insertHits(
                        hits.map { hit ->
                            SearchHitEntity(
                                bookId = bookId,
                                offset = hit.offset.toLong(),
                                before = hit.before,
                                match = hit.match,
                                after = hit.after,
                                ordinal = hit.ordinal,
                            )
                        },
                    )
                }
            }
        }
    }
}
