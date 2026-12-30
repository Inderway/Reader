package com.atoz.reader.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.atoz.reader.data.db.entity.TransactionEntity

@Dao
interface TransactionDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(transaction: TransactionEntity)

    @Update
    suspend fun update(transaction: TransactionEntity)

    @Query("SELECT * FROM transactions WHERE id = :id")
    suspend fun getById(id: String): TransactionEntity?

    @Query("SELECT * FROM transactions WHERE state = :state ORDER BY createdAt DESC LIMIT 1")
    suspend fun getLatestByState(state: String): TransactionEntity?

    @Query("SELECT * FROM transactions WHERE state = :state ORDER BY createdAt ASC")
    suspend fun getAllByState(state: String): List<TransactionEntity>

    @Query("SELECT * FROM transactions")
    suspend fun getAll(): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE bookId = :bookId ORDER BY createdAt DESC")
    suspend fun getByBook(bookId: Long): List<TransactionEntity>

    @Query("DELETE FROM transactions WHERE bookId = :bookId")
    suspend fun deleteByBook(bookId: Long)

    @Query("DELETE FROM transactions WHERE id = :id")
    suspend fun deleteById(id: String)
}
