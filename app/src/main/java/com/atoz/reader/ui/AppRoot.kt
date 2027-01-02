package com.atoz.reader.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.atoz.reader.core.AppContainer
import com.atoz.reader.data.repo.DisplaySettings
import com.atoz.reader.data.repo.StartupState
import com.atoz.reader.ui.browser.FileBrowserScreen
import com.atoz.reader.ui.browser.FileBrowserViewModel
import com.atoz.reader.ui.common.rememberViewModel
import com.atoz.reader.ui.nav.FileBrowserMode
import com.atoz.reader.ui.nav.Screen
import com.atoz.reader.ui.reader.ReaderScreen
import com.atoz.reader.ui.reader.ReaderViewModel
import com.atoz.reader.ui.shelf.ShelfScreen
import com.atoz.reader.ui.shelf.ShelfViewModel
import com.atoz.reader.ui.transfer.TransferScreen
import com.atoz.reader.ui.transfer.TransferViewModel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File

@Composable
fun ReaderAppRoot(
    container: AppContainer,
    startupState: StartupState,
    startupMessages: List<String> = emptyList(),
) {
    val shelfViewModel = rememberViewModel(ShelfViewModel::class.java) {
        ShelfViewModel(container.bookRepository, container.folderRepository, container.dispatchers, container.coverStore)
    }
    val appScope = rememberCoroutineScope()
    var nextSessionId by remember { mutableLongStateOf(0L) }
    var displaySettings by remember {
        mutableStateOf(DisplaySettings(startupState.themeId, startupState.fontSize))
    }
    var screen by remember {
        mutableStateOf<Screen>(
            when {
                // 启动时有崩溃恢复提示：先回书架把提示展示出来，避免提示被阅读页挡住。
                startupMessages.isNotEmpty() -> Screen.Shelf
                startupState.inReader && startupState.lastOpenedBookId != null ->
                    Screen.Reader(startupState.lastOpenedBookId, 0L)
                else -> Screen.Shelf
            },
        )
    }

    LaunchedEffect(Unit) {
        // inReader 为真却缺书记录属于脏状态，清掉标记回书架。
        if (startupState.inReader && startupState.lastOpenedBookId == null) {
            container.settingsRepository.setInReader(false)
        }
        if (startupMessages.isNotEmpty()) {
            // 因崩溃恢复被强制回到书架：清掉 inReader，避免下次启动又直接进入阅读页。
            container.settingsRepository.setInReader(false)
            shelfViewModel.postMessage(startupMessages.joinToString("；"))
        }
    }

    when (val current = screen) {
        Screen.Shelf -> ShelfScreen(
            viewModel = shelfViewModel,
            onOpenAddBrowser = {
                nextSessionId += 1
                screen = Screen.FileBrowser(FileBrowserMode.AddBooks, nextSessionId)
            },
            onOpenRelocate = { bookId, bookTitle ->
                nextSessionId += 1
                screen = Screen.FileBrowser(FileBrowserMode.Relocate(bookId, bookTitle), nextSessionId)
            },
            onOpenBook = { bookId ->
                // 导航切换前同步写库：先记书 id 再置 inReader，两步之间被杀也不会恢复成旧书；
                // 同时读出最新主题/字号，避免阅读页首帧按默认 18sp 排一次再重排。
                val settings = runBlocking(container.dispatchers.io) {
                    container.settingsRepository.setLastOpenedBookId(bookId)
                    container.settingsRepository.setInReader(true)
                    container.settingsRepository.readDisplaySettings()
                }
                displaySettings = settings
                nextSessionId += 1
                screen = Screen.Reader(bookId, nextSessionId)
            },
            onOpenTransfer = {
                // 目标目录 = 上次读取本地文件的文件夹；没有可用记录时先进入“仅选目录”的目录浏览器。
                appScope.launch {
                    val lastFolder = runCatching { container.settingsRepository.getLastFolder() }.getOrNull()
                    val dir = lastFolder?.let { File(it) }
                    if (dir != null && dir.isDirectory && dir.canWrite()) {
                        nextSessionId += 1
                        screen = Screen.Transfer(dir.absolutePath, nextSessionId)
                    } else {
                        nextSessionId += 1
                        screen = Screen.FileBrowser(FileBrowserMode.PickFolder, nextSessionId)
                    }
                }
            },
        )

        is Screen.FileBrowser -> {
            // 每次进入浏览器用新 key，避免复用上一次会话残留的勾选状态。
            val browserViewModel = rememberViewModel(
                clazz = FileBrowserViewModel::class.java,
                key = "browser-${current.sessionId}",
            ) {
                FileBrowserViewModel(
                    mode = current.mode,
                    bookRepository = container.bookRepository,
                    settingsRepository = container.settingsRepository,
                    dispatchers = container.dispatchers,
                )
            }
            FileBrowserScreen(
                viewModel = browserViewModel,
                mode = current.mode,
                onFinish = { message ->
                    if (screen == current) screen = Screen.Shelf
                    if (!message.isNullOrEmpty()) shelfViewModel.postMessage(message)
                },
                onFolderPicked = { path ->
                    if (screen == current) {
                        nextSessionId += 1
                        screen = Screen.Transfer(path, nextSessionId)
                    }
                },
            )
        }

        is Screen.Reader -> {
            val settings = displaySettings
            val readerViewModel = rememberViewModel(
                clazz = ReaderViewModel::class.java,
                key = "reader-${current.sessionId}",
            ) {
                ReaderViewModel(
                    bookId = current.bookId,
                    bookRepository = container.bookRepository,
                    pageCacheRepository = container.pageCacheRepository,
                    settingsRepository = container.settingsRepository,
                    tocRepository = container.tocRepository,
                    bookmarkRepository = container.bookmarkRepository,
                    searchRepository = container.searchRepository,
                    transactionManager = container.transactionManager,
                    typeface = container.fontProvider.readingTypeface,
                    fontId = container.fontProvider.readingFontId,
                    dispatchers = container.dispatchers,
                    initialFontSizeSp = settings.fontSize,
                    initialThemeId = settings.themeId,
                )
            }
            ReaderScreen(
                viewModel = readerViewModel,
                onFinish = { message ->
                    if (screen == current) {
                        // 退出阅读页：先同步清 inReader 再切回书架，避免刚返回就杀进程被误判为仍在阅读。
                        runBlocking(container.dispatchers.io) {
                            container.settingsRepository.setInReader(false)
                        }
                        screen = Screen.Shelf
                    }
                    if (!message.isNullOrEmpty()) shelfViewModel.postMessage(message)
                },
            )
        }

        is Screen.Transfer -> {
            val transferViewModel = rememberViewModel(
                clazz = TransferViewModel::class.java,
                key = "transfer-${current.sessionId}",
            ) {
                TransferViewModel(
                    targetDir = current.targetDir,
                    transferController = container.transferController,
                    bookRepository = container.bookRepository,
                )
            }
            TransferScreen(
                viewModel = transferViewModel,
                onFinish = { message ->
                    if (screen == current) {
                        screen = Screen.Shelf
                    }
                    if (!message.isNullOrEmpty()) shelfViewModel.postMessage(message)
                },
            )
        }
    }
}
