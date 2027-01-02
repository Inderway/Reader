package com.atoz.reader.ui.browser

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.atoz.reader.core.AppDispatchers
import com.atoz.reader.data.fs.FileAccess
import com.atoz.reader.data.repo.BookRepository
import com.atoz.reader.data.repo.RelocateResult
import com.atoz.reader.data.repo.SettingsRepository
import com.atoz.reader.ui.nav.FileBrowserMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class BrowserEntry(val path: String, val name: String)

data class BrowserCrumb(val name: String, val path: String)

// 本地导入前的确认项；勾选状态每次打开都重置，不记忆上次选择。
data class ImportConfirm(val paths: List<String>, val withDirectoryInfo: Boolean = false)

data class FileBrowserUiState(
    val hasPermission: Boolean = false,
    val currentDir: String = "",
    val breadcrumbs: List<BrowserCrumb> = emptyList(),
    val directories: List<BrowserEntry> = emptyList(),
    val files: List<BrowserEntry> = emptyList(),
    val selectedPaths: Set<String> = emptySet(),
    val submitting: Boolean = false,
    val conflictTitle: String? = null,
    val importConfirm: ImportConfirm? = null,
) {
    val allCurrentSelected: Boolean
        get() = files.isNotEmpty() && files.all { it.path in selectedPaths }

    val canConfirm: Boolean
        get() = !submitting && selectedPaths.isNotEmpty()
}

class FileBrowserViewModel(
    private val mode: FileBrowserMode,
    private val bookRepository: BookRepository,
    private val settingsRepository: SettingsRepository,
    private val dispatchers: AppDispatchers,
) : ViewModel() {

    private val _uiState = MutableStateFlow(FileBrowserUiState())
    val uiState: StateFlow<FileBrowserUiState> = _uiState.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    // 非 null 表示本次浏览有了结果，由界面负责退回书架；空串表示只返回不提示。
    private val _finished = MutableStateFlow<String?>(null)
    val finished: StateFlow<String?> = _finished.asStateFlow()

    // PickFolder 模式选中的目录绝对路径；由界面转交给隔空传书。
    private val _pickedFolder = MutableStateFlow<String?>(null)
    val pickedFolder: StateFlow<String?> = _pickedFolder.asStateFlow()

    private var initialLoadStarted = false

    init {
        checkPermission()
    }

    /** 从系统授权页返回时由界面调用，重新检查权限并补做首次加载。 */
    fun onResume() {
        val granted = FileAccess.hasAllFilesAccess()
        if (!granted) {
            if (_uiState.value.hasPermission) {
                _uiState.update { it.copy(hasPermission = false) }
            }
            return
        }
        if (!_uiState.value.hasPermission) {
            _uiState.update { it.copy(hasPermission = true) }
        }
        if (!initialLoadStarted) {
            loadInitialDirectory()
        }
    }

    fun clearMessage() {
        _message.value = null
    }

    fun enterDirectory(path: String) {
        viewModelScope.launch {
            if (!openDirectory(path, recordAsLastFolder = true)) {
                _message.value = "无法读取该目录"
            }
        }
    }

    fun toggleFile(path: String) {
        if (mode is FileBrowserMode.PickFolder) return
        _uiState.update { state ->
            val selected = when {
                mode is FileBrowserMode.Relocate -> if (path in state.selectedPaths) emptySet() else setOf(path)
                path in state.selectedPaths -> state.selectedPaths - path
                else -> state.selectedPaths + path
            }
            state.copy(selectedPaths = selected)
        }
    }

    fun toggleSelectAllCurrent() {
        if (mode !is FileBrowserMode.AddBooks) return
        _uiState.update { state ->
            val current = state.files.map { it.path }.toSet()
            if (current.isEmpty()) return@update state
            val allSelected = current.all { it in state.selectedPaths }
            state.copy(
                selectedPaths = if (allSelected) state.selectedPaths - current else state.selectedPaths + current,
            )
        }
    }

    fun confirm() {
        val state = _uiState.value
        when (val currentMode = mode) {
            FileBrowserMode.AddBooks -> {
                if (!state.canConfirm) return
                // 先弹确认框询问是否导入目录信息，默认不勾选，用户确认后再真正加入书架。
                _uiState.update { it.copy(importConfirm = ImportConfirm(it.selectedPaths.toList())) }
            }

            is FileBrowserMode.Relocate -> {
                if (!state.canConfirm) return
                submitRelocate(currentMode, state.selectedPaths.first())
            }

            FileBrowserMode.PickFolder -> pickCurrentFolder()
        }
    }

    private fun pickCurrentFolder() {
        val dir = _uiState.value.currentDir
        if (dir.isEmpty()) return
        viewModelScope.launch {
            runCatching { settingsRepository.setLastFolder(dir) }
            _pickedFolder.value = dir
        }
    }

    fun acknowledgeConflict() {
        _uiState.update { it.copy(conflictTitle = null) }
        _finished.value = ""
    }

    /** 只更新导入确认框里的勾选状态。 */
    fun setImportDirectoryInfo(checked: Boolean) {
        _uiState.update { state ->
            val pending = state.importConfirm ?: return@update state
            state.copy(importConfirm = pending.copy(withDirectoryInfo = checked))
        }
    }

    /** 确认导入：取出待确认项并关闭弹窗，按勾选结果决定是否按父文件夹归类。 */
    fun confirmImport() {
        val pending = _uiState.value.importConfirm ?: return
        _uiState.update { it.copy(importConfirm = null) }
        submitAddBooks(pending.paths, groupByParentFolder = pending.withDirectoryInfo)
    }

    /** 取消导入：仅关闭确认框，不清空已勾选文件。 */
    fun dismissImport() {
        _uiState.update { it.copy(importConfirm = null) }
    }

    private fun checkPermission() {
        val granted = FileAccess.hasAllFilesAccess()
        _uiState.update { it.copy(hasPermission = granted) }
        if (granted) loadInitialDirectory()
    }

    private fun loadInitialDirectory() {
        if (initialLoadStarted) return
        initialLoadStarted = true
        viewModelScope.launch {
            val lastFolder = runCatching { settingsRepository.getLastFolder() }.getOrNull()
            val preferred = withContext(dispatchers.io) { FileAccess.resolveInitialDirectory(lastFolder) }
            if (openDirectory(preferred.absolutePath, recordAsLastFolder = false)) return@launch
            // 记录的上次目录可能已被删除或变得不可读，退回默认目录。
            val fallback = withContext(dispatchers.io) { FileAccess.resolveInitialDirectory(null) }
            if (!openDirectory(fallback.absolutePath, recordAsLastFolder = false)) {
                _message.value = "无法读取存储目录"
            }
        }
    }

    private suspend fun openDirectory(path: String, recordAsLastFolder: Boolean): Boolean {
        val normalized = withContext(dispatchers.io) { FileAccess.normalizePath(path) }
        val listing = withContext(dispatchers.io) { FileAccess.listDirectory(File(normalized)) } ?: return false
        if (recordAsLastFolder) {
            // 记录失败不影响继续浏览。
            runCatching { settingsRepository.setLastFolder(normalized) }
        }
        _uiState.update { state ->
            state.copy(
                hasPermission = true,
                currentDir = normalized,
                breadcrumbs = FileAccess.breadcrumbs(normalized).map { BrowserCrumb(it.name, it.path) },
                directories = listing.directories.map { BrowserEntry(it.absolutePath, it.name) },
                files = listing.bookFiles.map { BrowserEntry(it.absolutePath, it.name) },
            )
        }
        return true
    }

    private fun submitAddBooks(paths: List<String>, groupByParentFolder: Boolean) {
        if (_uiState.value.submitting) return
        _uiState.update { it.copy(submitting = true) }
        viewModelScope.launch {
            val result = runCatching {
                bookRepository.addBooks(paths, groupByParentFolder = groupByParentFolder)
            }.getOrNull()
            if (result == null) {
                _uiState.update { it.copy(submitting = false) }
                _message.value = "加入书架失败，请重试"
                return@launch
            }
            val parts = mutableListOf<String>()
            if (result.added.isNotEmpty()) {
                parts += "已加入 ${result.added.size} 本"
            }
            if (result.createdFolders.isNotEmpty()) {
                parts += "新建文件夹 ${result.createdFolders.size} 个"
            }
            if (result.skipped.isNotEmpty()) {
                parts += result.skipped.joinToString("、") { "《${it.title}》已在书架" }
            }
            _finished.value = parts.joinToString("；")
        }
    }

    private fun submitRelocate(relocateMode: FileBrowserMode.Relocate, path: String) {
        if (_uiState.value.submitting) return
        _uiState.update { it.copy(submitting = true) }
        viewModelScope.launch {
            val result = runCatching { bookRepository.relocate(relocateMode.bookId, path) }.getOrNull()
            when (result) {
                is RelocateResult.Success -> _finished.value = "已重新定位《${result.book.title}》"
                is RelocateResult.Conflict -> {
                    _uiState.update { it.copy(submitting = false, conflictTitle = result.existingTitle) }
                }
                is RelocateResult.InvalidFile -> {
                    _uiState.update { it.copy(submitting = false) }
                    _message.value = result.reason
                }
                is RelocateResult.NotFound -> _finished.value = "该书已不在书架中"
                null -> {
                    _uiState.update { it.copy(submitting = false) }
                    _message.value = "重新定位失败，请重试"
                }
            }
        }
    }
}
