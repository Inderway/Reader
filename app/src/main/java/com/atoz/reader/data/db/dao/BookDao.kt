package com.atoz.reader.data.db.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.atoz.reader.data.db.entity.BookEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface BookDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(book: BookEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(books: List<BookEntity>): List<Long>

    @Update
    suspend fun update(book: BookEntity)

    @Delete
    suspend fun delete(book: BookEntity)

    @Query("DELETE FROM books WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("UPDATE books SET missing = :missing WHERE id = :id")
    suspend fun updateMissing(id: Long, missing: Boolean)

    @Query("UPDATE books SET anchor = :anchor WHERE id = :id")
    suspend fun updateAnchor(id: Long, anchor: Long)

    @Query("UPDATE books SET fileSize = :fileSize, lastModified = :lastModified WHERE id = :id")
    suspend fun updateFileMeta(id: Long, fileSize: Long, lastModified: Long)

    @Query("SELECT * FROM books WHERE id = :id")
    suspend fun getById(id: Long): BookEntity?

    @Query("SELECT * FROM books WHERE id = :id")
    fun observeById(id: Long): Flow<BookEntity?>

    @Query("SELECT * FROM books WHERE path = :path")
    suspend fun getByPath(path: String): BookEntity?

    @Query("SELECT * FROM books WHERE folderId IS :folderId ORDER BY sortOrder ASC, id ASC")
    suspend fun getByFolder(folderId: Long?): List<BookEntity>

    @Query("SELECT * FROM books ORDER BY folderId IS NOT NULL, folderId ASC, sortOrder ASC, id ASC")
    suspend fun getAll(): List<BookEntity>

    @Query("SELECT * FROM books ORDER BY folderId IS NOT NULL, folderId ASC, sortOrder ASC, id ASC")
    fun observeAll(): Flow<List<BookEntity>>
}
