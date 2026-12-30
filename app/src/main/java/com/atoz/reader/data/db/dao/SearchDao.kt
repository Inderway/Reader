package com.atoz.reader.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.atoz.reader.data.db.entity.SearchHitEntity
import com.atoz.reader.data.db.entity.SearchStateEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SearchDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertState(state: SearchStateEntity)

    @Query("SELECT * FROM search_state WHERE bookId = :bookId")
    suspend fun getState(bookId: Long): SearchStateEntity?

    @Query("SELECT * FROM search_state WHERE bookId = :bookId")
    fun observeState(bookId: Long): Flow<SearchStateEntity?>

    @Query("DELETE FROM search_state WHERE bookId = :bookId")
    suspend fun deleteState(bookId: Long)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertHits(hits: List<SearchHitEntity>): List<Long>

    @Query("SELECT * FROM search_hits WHERE bookId = :bookId ORDER BY ordinal ASC")
    suspend fun getHits(bookId: Long): List<SearchHitEntity>

    @Query("SELECT * FROM search_hits WHERE bookId = :bookId ORDER BY ordinal ASC")
    fun observeHits(bookId: Long): Flow<List<SearchHitEntity>>

    @Query("DELETE FROM search_hits WHERE bookId = :bookId")
    suspend fun deleteHits(bookId: Long)
}
