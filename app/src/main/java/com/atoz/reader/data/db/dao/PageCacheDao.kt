package com.atoz.reader.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.atoz.reader.data.db.entity.PageCacheEntity

@Dao
interface PageCacheDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(cache: PageCacheEntity): Long

    @Query("SELECT * FROM page_cache WHERE bookId = :bookId AND layoutKey = :layoutKey LIMIT 1")
    suspend fun get(bookId: Long, layoutKey: String): PageCacheEntity?

    @Query("DELETE FROM page_cache WHERE bookId = :bookId AND layoutKey = :layoutKey")
    suspend fun delete(bookId: Long, layoutKey: String)

    @Query("DELETE FROM page_cache WHERE bookId = :bookId")
    suspend fun deleteByBook(bookId: Long)
}
