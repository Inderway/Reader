package com.atoz.reader.data.repo

import com.atoz.reader.core.AppDispatchers
import com.atoz.reader.data.db.AppDatabase
import com.atoz.reader.data.db.entity.BookmarkEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

class BookmarkRepository(
    database: AppDatabase,
    private val dispatchers: AppDispatchers,
) {
    private val bookmarkDao = database.bookmarkDao()

    fun observeByBook(bookId: Long): Flow<List<BookmarkEntity>> = bookmarkDao.observeByBook(bookId)

    suspend fun insert(bookId: Long, offset: Int, excerpt: String, createdAt: Long = System.currentTimeMillis()) {
        withContext(dispatchers.io) {
            bookmarkDao.insert(
                BookmarkEntity(
                    bookId = bookId,
                    offset = offset.toLong(),
                    excerpt = excerpt,
                    createdAt = createdAt,
                ),
            )
        }
    }

    suspend fun delete(id: Long) {
        withContext(dispatchers.io) { bookmarkDao.deleteById(id) }
    }
}
