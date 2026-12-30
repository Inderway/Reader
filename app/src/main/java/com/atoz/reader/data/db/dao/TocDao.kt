package com.atoz.reader.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.atoz.reader.data.db.entity.TocEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface TocDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(items: List<TocEntity>): List<Long>

    @Query("DELETE FROM toc WHERE bookId = :bookId")
    suspend fun deleteByBook(bookId: Long)

    @Query("SELECT * FROM toc WHERE bookId = :bookId ORDER BY ordinal ASC")
    suspend fun getByBook(bookId: Long): List<TocEntity>

    @Query("SELECT * FROM toc WHERE bookId = :bookId ORDER BY ordinal ASC")
    fun observeByBook(bookId: Long): Flow<List<TocEntity>>
}
