package com.atoz.reader.data.repo

import androidx.room.withTransaction
import com.atoz.reader.data.db.AppDatabase
import com.atoz.reader.data.db.entity.BookEntity
import com.atoz.reader.data.db.entity.BookmarkEntity
import com.atoz.reader.data.db.entity.TransactionEntity
import com.atoz.reader.domain.replace.TransactionPersistence

class RoomTransactionPersistence(private val database: AppDatabase) : TransactionPersistence {
    private val bookDao = database.bookDao()
    private val bookmarkDao = database.bookmarkDao()
    private val transactionDao = database.transactionDao()
    private val searchDao = database.searchDao()
    private val pageCacheDao = database.pageCacheDao()
    private val tocDao = database.tocDao()
    private val kvDao = database.kvDao()

    override suspend fun <T> transact(block: suspend () -> T): T = database.withTransaction { block() }

    override suspend fun getBook(bookId: Long): BookEntity? = bookDao.getById(bookId)

    override suspend fun updateBook(book: BookEntity) = bookDao.update(book)

    override suspend fun insertTransaction(transaction: TransactionEntity) = transactionDao.insert(transaction)

    override suspend fun updateTransaction(transaction: TransactionEntity) = transactionDao.update(transaction)

    override suspend fun getLatestTransactionByState(state: String): TransactionEntity? =
        transactionDao.getLatestByState(state)

    override suspend fun getTransactionsByState(state: String): List<TransactionEntity> =
        transactionDao.getAllByState(state)

    override suspend fun getAllTransactions(): List<TransactionEntity> = transactionDao.getAll()

    override suspend fun deleteTransaction(id: String) = transactionDao.deleteById(id)

    override suspend fun getBookmarks(bookId: Long): List<BookmarkEntity> = bookmarkDao.getByBook(bookId)

    override suspend fun updateBookmark(bookmark: BookmarkEntity) = bookmarkDao.update(bookmark)

    override suspend fun clearSearch(bookId: Long) {
        searchDao.deleteHits(bookId)
        searchDao.deleteState(bookId)
    }

    override suspend fun clearPageCache(bookId: Long) = pageCacheDao.deleteByBook(bookId)

    override suspend fun clearToc(bookId: Long) {
        tocDao.deleteByBook(bookId)
        kvDao.delete(TocRepository.metaKey(bookId))
    }
}
