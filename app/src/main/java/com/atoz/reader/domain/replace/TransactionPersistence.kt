package com.atoz.reader.domain.replace

import com.atoz.reader.data.db.entity.BookEntity
import com.atoz.reader.data.db.entity.BookmarkEntity
import com.atoz.reader.data.db.entity.TransactionEntity

/**
 * TransactionManager 所需的持久化操作抽象：生产环境由 Room 的事务与 DAO 实现，
 * 单元测试可用内存实现注入，从而在 JVM 上验证失败/恢复路径。
 */
interface TransactionPersistence {
    suspend fun <T> transact(block: suspend () -> T): T
    suspend fun getBook(bookId: Long): BookEntity?
    suspend fun updateBook(book: BookEntity)
    suspend fun insertTransaction(transaction: TransactionEntity)
    suspend fun updateTransaction(transaction: TransactionEntity)
    suspend fun getLatestTransactionByState(state: String): TransactionEntity?
    suspend fun getTransactionsByState(state: String): List<TransactionEntity>
    suspend fun getAllTransactions(): List<TransactionEntity>
    suspend fun deleteTransaction(id: String)
    suspend fun getBookmarks(bookId: Long): List<BookmarkEntity>
    suspend fun updateBookmark(bookmark: BookmarkEntity)
    suspend fun clearSearch(bookId: Long)
    suspend fun clearPageCache(bookId: Long)
    suspend fun clearToc(bookId: Long)
}
