package com.atoz.reader.data.repo

import com.atoz.reader.core.AppDispatchers
import com.atoz.reader.data.db.dao.KvDao
import com.atoz.reader.data.db.entity.KvEntity
import com.atoz.reader.domain.model.ReaderThemes
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

object KvKeys {
    const val LAST_FOLDER = "lastFolder"
    const val IN_READER = "inReader"
    const val LAST_OPENED_BOOK_ID = "lastOpenedBookId"
    const val THEME_ID = "themeId"
    const val FONT_SIZE = "fontSize"
}

data class StartupState(
    val inReader: Boolean,
    val lastOpenedBookId: Long?,
    val themeId: String = ReaderThemes.default.id,
    val fontSize: Int = SettingsRepository.DEFAULT_FONT_SIZE,
)

data class DisplaySettings(
    val themeId: String,
    val fontSize: Int,
)

class SettingsRepository(
    private val kvDao: KvDao,
    private val dispatchers: AppDispatchers,
) {
    val lastFolder: Flow<String?> =
        kvDao.observe(KvKeys.LAST_FOLDER).map { it?.value?.takeIf(String::isNotBlank) }

    val inReader: Flow<Boolean> =
        kvDao.observe(KvKeys.IN_READER).map { it?.value.toBoolean() }

    val lastOpenedBookId: Flow<Long?> =
        kvDao.observe(KvKeys.LAST_OPENED_BOOK_ID).map { it?.value?.toLongOrNull() }

    val themeId: Flow<String> =
        kvDao.observe(KvKeys.THEME_ID).map { entry ->
            entry?.value?.takeIf(String::isNotBlank) ?: ReaderThemes.default.id
        }

    val fontSize: Flow<Int> =
        kvDao.observe(KvKeys.FONT_SIZE).map { entry ->
            entry?.value?.toIntOrNull()?.coerceIn(MIN_FONT_SIZE, MAX_FONT_SIZE) ?: DEFAULT_FONT_SIZE
        }

    suspend fun getLastFolder(): String? = read(KvKeys.LAST_FOLDER)?.takeIf(String::isNotBlank)

    suspend fun setLastFolder(path: String) = write(KvKeys.LAST_FOLDER, path)

    suspend fun setInReader(value: Boolean) = write(KvKeys.IN_READER, value.toString())

    suspend fun setLastOpenedBookId(bookId: Long?) {
        if (bookId == null) {
            withContext(dispatchers.io) { kvDao.delete(KvKeys.LAST_OPENED_BOOK_ID) }
        } else {
            write(KvKeys.LAST_OPENED_BOOK_ID, bookId.toString())
        }
    }

    suspend fun setThemeId(themeId: String) = write(KvKeys.THEME_ID, themeId)

    suspend fun setFontSize(sizeSp: Int) =
        write(KvKeys.FONT_SIZE, sizeSp.coerceIn(MIN_FONT_SIZE, MAX_FONT_SIZE).toString())

    suspend fun readStartupState(): StartupState = withContext(dispatchers.io) {
        StartupState(
            inReader = kvDao.get(KvKeys.IN_READER)?.value.toBoolean(),
            lastOpenedBookId = kvDao.get(KvKeys.LAST_OPENED_BOOK_ID)?.value?.toLongOrNull(),
            themeId = readThemeId(),
            fontSize = readFontSize(),
        )
    }

    /** 打开阅读页时一次读出版式相关设置，避免阅读页先用默认值排一次版再重排。 */
    suspend fun readDisplaySettings(): DisplaySettings = withContext(dispatchers.io) {
        DisplaySettings(themeId = readThemeId(), fontSize = readFontSize())
    }

    private suspend fun readThemeId(): String =
        kvDao.get(KvKeys.THEME_ID)?.value?.takeIf(String::isNotBlank) ?: ReaderThemes.default.id

    private suspend fun readFontSize(): Int =
        kvDao.get(KvKeys.FONT_SIZE)?.value?.toIntOrNull()
            ?.coerceIn(MIN_FONT_SIZE, MAX_FONT_SIZE)
            ?: DEFAULT_FONT_SIZE

    private suspend fun read(key: String): String? =
        withContext(dispatchers.io) { kvDao.get(key)?.value }

    private suspend fun write(key: String, value: String) {
        withContext(dispatchers.io) { kvDao.put(KvEntity(key, value)) }
    }

    companion object {
        const val MIN_FONT_SIZE = 12
        const val MAX_FONT_SIZE = 36
        const val DEFAULT_FONT_SIZE = 18
    }
}
