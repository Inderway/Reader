package com.atoz.reader.core

import android.content.Context
import com.atoz.reader.data.db.AppDatabase
import com.atoz.reader.data.fs.CoverStore
import com.atoz.reader.data.repo.BackupStore
import com.atoz.reader.data.repo.BookRepository
import com.atoz.reader.data.repo.BookmarkRepository
import com.atoz.reader.data.repo.FolderRepository
import com.atoz.reader.data.repo.PageCacheRepository
import com.atoz.reader.data.repo.RoomTransactionPersistence
import com.atoz.reader.data.repo.SearchRepository
import com.atoz.reader.data.repo.SettingsRepository
import com.atoz.reader.data.repo.TocRepository
import com.atoz.reader.domain.replace.TransactionManager
import com.atoz.reader.transfer.TransferController
import java.io.File

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val dispatchers: AppDispatchers = DefaultAppDispatchers
    val database: AppDatabase by lazy { AppDatabase.build(appContext) }
    val fontProvider: FontProvider by lazy { FontProvider(appContext) }
    val backupStore: BackupStore by lazy { BackupStore(File(appContext.filesDir, "tx")) }
    val transactionManager: TransactionManager by lazy {
        TransactionManager(RoomTransactionPersistence(database), backupStore, dispatchers)
    }
    val settingsRepository: SettingsRepository by lazy {
        SettingsRepository(database.kvDao(), dispatchers)
    }
    val coverStore: CoverStore by lazy { CoverStore(File(appContext.filesDir, "covers"), dispatchers) }
    val bookRepository: BookRepository by lazy { BookRepository(database, dispatchers, backupStore, coverStore) }
    val folderRepository: FolderRepository by lazy { FolderRepository(database, dispatchers, backupStore, coverStore) }
    val pageCacheRepository: PageCacheRepository by lazy {
        PageCacheRepository(database.pageCacheDao(), dispatchers)
    }
    val tocRepository: TocRepository by lazy { TocRepository(database, dispatchers) }
    val bookmarkRepository: BookmarkRepository by lazy { BookmarkRepository(database, dispatchers) }
    val searchRepository: SearchRepository by lazy { SearchRepository(database, dispatchers) }
    val transferController: TransferController by lazy { TransferController(dispatchers) }
}
