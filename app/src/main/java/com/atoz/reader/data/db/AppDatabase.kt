package com.atoz.reader.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import com.atoz.reader.data.db.dao.BookDao
import com.atoz.reader.data.db.dao.BookmarkDao
import com.atoz.reader.data.db.dao.FolderDao
import com.atoz.reader.data.db.dao.KvDao
import com.atoz.reader.data.db.dao.PageCacheDao
import com.atoz.reader.data.db.dao.SearchDao
import com.atoz.reader.data.db.dao.TocDao
import com.atoz.reader.data.db.dao.TransactionDao
import com.atoz.reader.data.db.entity.BookEntity
import com.atoz.reader.data.db.entity.BookmarkEntity
import com.atoz.reader.data.db.entity.FolderEntity
import com.atoz.reader.data.db.entity.KvEntity
import com.atoz.reader.data.db.entity.PageCacheEntity
import com.atoz.reader.data.db.entity.SearchHitEntity
import com.atoz.reader.data.db.entity.SearchStateEntity
import com.atoz.reader.data.db.entity.TocEntity
import com.atoz.reader.data.db.entity.TransactionEntity

@Database(
    entities = [
        BookEntity::class,
        FolderEntity::class,
        TocEntity::class,
        BookmarkEntity::class,
        SearchStateEntity::class,
        SearchHitEntity::class,
        PageCacheEntity::class,
        TransactionEntity::class,
        KvEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun bookDao(): BookDao
    abstract fun folderDao(): FolderDao
    abstract fun tocDao(): TocDao
    abstract fun bookmarkDao(): BookmarkDao
    abstract fun searchDao(): SearchDao
    abstract fun pageCacheDao(): PageCacheDao
    abstract fun transactionDao(): TransactionDao
    abstract fun kvDao(): KvDao

    companion object {
        private const val DB_NAME = "reader.db"

        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, DB_NAME)
                .build()
    }
}
