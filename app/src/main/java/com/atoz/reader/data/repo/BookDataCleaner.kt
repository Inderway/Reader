package com.atoz.reader.data.repo

import com.atoz.reader.data.db.AppDatabase
import com.atoz.reader.data.fs.CoverStore
import java.io.File

/**
 * 外键级联只负责删行，这里显式把书的附属数据全部清掉，保证删除路径不依赖级联配置是否生效。
 */
internal suspend fun cleanBookRows(
    database: AppDatabase,
    bookId: Long,
    backupStore: BackupStore? = null,
    coverStore: CoverStore? = null,
) {
    if (backupStore != null) {
        // 先按事务记录清理应用私有目录里的回滚备份文件，再删数据库行。
        database.transactionDao().getByBook(bookId).forEach { tx ->
            backupStore.deleteBackupFile(tx.backupPath)
            backupStore.deleteBackup(tx.id)
        }
    }
    database.bookmarkDao().deleteByBook(bookId)
    database.tocDao().deleteByBook(bookId)
    database.searchDao().deleteHits(bookId)
    database.searchDao().deleteState(bookId)
    database.pageCacheDao().deleteByBook(bookId)
    database.transactionDao().deleteByBook(bookId)
    // 目录缓存的文件指纹存在 kv 里，不清理会在重导入同 id 时造成脏命中。
    database.kvDao().delete(TocRepository.metaKey(bookId))
    // 清理应用私有目录里的封面缓存文件，避免重导入同 id 时误用旧封面。
    coverStore?.delete(bookId)
}

/**
 * 仅在用户明确勾选“同时删除本地文件”后调用：逐个删除已从数据库移除的图书路径对应的本地文件。
 * 已不存在的文件直接跳过；删除失败不回滚数据库引用移除，返回失败的路径列表供界面提示。
 */
internal fun deleteLocalFiles(paths: Collection<String>): List<String> {
    val failed = ArrayList<String>()
    for (path in paths.distinct()) {
        val file = File(path)
        if (!file.exists()) continue
        val deleted = runCatching { file.delete() }.getOrDefault(false)
        if (!deleted) failed += path
    }
    return failed
}
