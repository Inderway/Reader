package com.atoz.reader.ui.nav

sealed interface Screen {
    data object Shelf : Screen
    data class FileBrowser(val mode: FileBrowserMode, val sessionId: Long) : Screen
    data class Reader(val bookId: Long, val sessionId: Long) : Screen
    data class Transfer(val targetDir: String, val sessionId: Long) : Screen
}

sealed interface FileBrowserMode {
    data object AddBooks : FileBrowserMode
    data class Relocate(val bookId: Long, val bookTitle: String) : FileBrowserMode

    /** 仅选择目录（隔空传书无上次文件夹时使用），不列出 txt 文件。 */
    data object PickFolder : FileBrowserMode
}
