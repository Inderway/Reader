package com.atoz.reader.ui.shelf

import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.atoz.reader.core.AppDispatchers
import com.atoz.reader.data.db.entity.BookEntity
import com.atoz.reader.data.db.entity.FolderEntity
import com.atoz.reader.data.fs.CoverStore
import com.atoz.reader.data.repo.BookRepository
import com.atoz.reader.data.repo.FolderRepository
import com.atoz.reader.domain.shelf.ShelfArrangement
import com.atoz.reader.domain.shelf.ShelfKind
import com.atoz.reader.domain.shelf.ShelfNode
import com.atoz.reader.domain.shelf.ShelfOrdering
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed interface ShelfDialog {
    data class Missing(val bookId: Long, val title: String) : ShelfDialog
    data class LargeFile(val bookId: Long, val title: String) : ShelfDialog
    data class ConfirmDelete(
        val selectedCount: Int,
        val folderCount: Int,
        val booksInSelectedFolders: Int,
    ) : ShelfDialog

    data class NewFolder(
        val targetBookId: Long,
        val draggedBookIds: List<Long>,
    ) : ShelfDialog

    data class RenameFolder(
        val folderId: Long,
        val currentName: String,
    ) : ShelfDialog
}

/** 删除操作的提示文案：未勾选时保持原提示；勾选后区分全部成功与存在失败。 */
internal fun deleteResultMessage(
    selectedCount: Int,
    deleteLocalFiles: Boolean,
    deletedLocalFiles: Int,
    failedLocalFiles: Int,
): String = when {
    !deleteLocalFiles -> "已移除 $selectedCount 项书架引用"
    failedLocalFiles > 0 -> "已移除引用，但 $failedLocalFiles 个本地文件删除失败"
    else -> "已移除 $selectedCount 项书架引用，并删除 $deletedLocalFiles 个本地文件"
}

/** 拖拽开始时捕获的“被拖动项”：从根层拖时 bookIds/folderIds 都是根层项；从文件夹小框内拖时 bookIds 为框内图书。 */
data class ShelfDragSelection(
    val bookIds: Set<Long> = emptySet(),
    val folderIds: Set<Long> = emptySet(),
)

data class ShelfUiState(
    val books: List<BookEntity> = emptyList(),
    val folders: List<FolderEntity> = emptyList(),
    val batchMode: Boolean = false,
    val selectedBookIds: Set<Long> = emptySet(),
    val selectedFolderIds: Set<Long> = emptySet(),
    val openFolderId: Long? = null,
    val dialog: ShelfDialog? = null,
) {
    val rootBooks: List<BookEntity> get() = books.filter { it.folderId == null }
    val openFolder: FolderEntity? get() = openFolderId?.let { id -> folders.firstOrNull { it.id == id } }
    val selectedCount: Int get() = selectedBookIds.size + selectedFolderIds.size
    val isEmpty: Boolean get() = books.isEmpty() && folders.isEmpty()

    fun booksInFolder(folderId: Long): List<BookEntity> =
        books.filter { it.folderId == folderId }.sortedWith(compareBy({ it.sortOrder }, { it.id }))
}

class ShelfViewModel(
    private val bookRepository: BookRepository,
    private val folderRepository: FolderRepository,
    private val dispatchers: AppDispatchers,
    private val coverStore: CoverStore? = null,
) : ViewModel() {

    private data class Selection(
        val batchMode: Boolean = false,
        val bookIds: Set<Long> = emptySet(),
        val folderIds: Set<Long> = emptySet(),
        val openFolderId: Long? = null,
    )

    private val selection = MutableStateFlow(Selection())
    private val dialog = MutableStateFlow<ShelfDialog?>(null)

    // 用 StateFlow 而非 SharedFlow 保存提示：跨页面返回时首帧可能还没开始收集，不能丢消息。
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    // 点击一本书时的“进入阅读”请求在收集端存在的期间发出（点击必然发生在书架可见时）。
    private val _openBookRequests = MutableSharedFlow<Long>(extraBufferCapacity = 1)
    val openBookRequests: SharedFlow<Long> = _openBookRequests.asSharedFlow()

    val uiState: StateFlow<ShelfUiState> = combine(
        bookRepository.observeAll(),
        folderRepository.observeAll(),
        selection,
        dialog,
    ) { books, folders, sel, dlg ->
        val openFolderId = sel.openFolderId?.takeIf { id -> folders.any { it.id == id } }
        ShelfUiState(
            books = books,
            folders = folders,
            batchMode = sel.batchMode,
            selectedBookIds = sel.bookIds,
            selectedFolderIds = sel.folderIds,
            openFolderId = openFolderId,
            dialog = dlg,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ShelfUiState())

    fun refreshMissing() {
        viewModelScope.launch { bookRepository.refreshMissing() }
    }

    fun postMessage(text: String) {
        _message.value = text
    }

    fun clearMessage() {
        _message.value = null
    }

    /** 书架封面：仅 EPUB 有封面（CoverStore 内部带内存/磁盘缓存），txt 或失败返回 null。 */
    suspend fun loadCover(book: BookEntity): ImageBitmap? = coverStore?.cover(book)

    fun onBookClick(book: BookEntity) {
        if (selection.value.batchMode) {
            toggleBook(book.id)
            return
        }
        if (book.missing) {
            dialog.value = ShelfDialog.Missing(book.id, book.title)
            return
        }
        viewModelScope.launch {
            val size = withContext(dispatchers.io) {
                runCatching { File(book.path).length() }.getOrDefault(0L)
            }
            if (size > BookRepository.LARGE_FILE_WARN_BYTES) {
                dialog.value = ShelfDialog.LargeFile(book.id, book.title)
            } else {
                _openBookRequests.tryEmit(book.id)
            }
        }
    }

    fun confirmOpenLargeFile() {
        val current = dialog.value as? ShelfDialog.LargeFile ?: return
        dialog.value = null
        _openBookRequests.tryEmit(current.bookId)
    }

    fun onFolderClick(folder: FolderEntity) {
        if (selection.value.batchMode) {
            toggleFolder(folder.id)
            return
        }
        selection.update { it.copy(openFolderId = folder.id) }
    }

    fun closeFolder() {
        selection.value = Selection()
    }

    fun selectAll() {
        val state = uiState.value
        val openFolder = state.openFolder
        selection.value = if (openFolder != null) {
            Selection(
                batchMode = true,
                bookIds = state.booksInFolder(openFolder.id).map { it.id }.toSet(),
                folderIds = emptySet(),
                openFolderId = openFolder.id,
            )
        } else {
            Selection(
                batchMode = true,
                bookIds = state.rootBooks.map { it.id }.toSet(),
                folderIds = state.folders.map { it.id }.toSet(),
                openFolderId = null,
            )
        }
    }

    fun cancelBatch() {
        selection.update { it.copy(batchMode = false, bookIds = emptySet(), folderIds = emptySet()) }
    }

    fun requestDeleteSelected() {
        val sel = selection.value
        if (!sel.batchMode || (sel.bookIds.isEmpty() && sel.folderIds.isEmpty())) return
        // 只有根层批量才会选中文件夹；文件夹内的图书数量按所选文件夹统计。
        val booksInFolders = uiState.value.books.count { it.folderId != null && it.folderId in sel.folderIds }
        dialog.value = ShelfDialog.ConfirmDelete(
            selectedCount = sel.bookIds.size + sel.folderIds.size,
            folderCount = sel.folderIds.size,
            booksInSelectedFolders = booksInFolders,
        )
    }

    fun confirmDelete(deleteLocalFiles: Boolean = false) {
        val currentDialog = dialog.value as? ShelfDialog.ConfirmDelete ?: return
        val sel = selection.value
        val selectedCount = currentDialog.selectedCount
        dialog.value = null
        viewModelScope.launch {
            val failedFiles: List<String>
            val deletedFiles: Int
            if (deleteLocalFiles) {
                val state = uiState.value
                val existingCount = withContext(dispatchers.io) {
                    state.books.count { book ->
                        (book.id in sel.bookIds || (book.folderId != null && book.folderId in sel.folderIds)) &&
                            File(book.path).exists()
                    }
                }
                failedFiles = bookRepository.deleteBooks(sel.bookIds, deleteFiles = true) +
                    folderRepository.deleteFolders(sel.folderIds, deleteFiles = true)
                deletedFiles = (existingCount - failedFiles.size).coerceAtLeast(0)
            } else {
                bookRepository.deleteBooks(sel.bookIds)
                folderRepository.deleteFolders(sel.folderIds)
                failedFiles = emptyList()
                deletedFiles = 0
            }
            selection.update { it.copy(batchMode = false, bookIds = emptySet(), folderIds = emptySet()) }
            _message.value = deleteResultMessage(
                selectedCount = selectedCount,
                deleteLocalFiles = deleteLocalFiles,
                deletedLocalFiles = deletedFiles,
                failedLocalFiles = failedFiles.size,
            )
        }
    }

    fun removeMissingBook(bookId: Long) {
        dialog.value = null
        viewModelScope.launch {
            bookRepository.deleteBooks(listOf(bookId))
            _message.value = "已移除书架引用"
        }
    }

    fun dismissDialog() {
        dialog.value = null
    }

    fun requestRenameFolder(folder: FolderEntity) {
        dialog.value = ShelfDialog.RenameFolder(folder.id, folder.name)
    }

    fun confirmRenameFolder(newName: String) {
        val current = dialog.value as? ShelfDialog.RenameFolder ?: return
        dialog.value = null
        val name = newName.trim().ifEmpty { current.currentName }
        viewModelScope.launch {
            runCatching { folderRepository.rename(current.folderId, name) }
                .onFailure { _message.value = "重命名失败" }
        }
    }

    fun dismissRenameFolder() {
        dialog.value = null
    }

    fun dismissNewFolderDialog() {
        // 需求：新建文件夹命名框取消时使用默认名“新建文件夹”。
        confirmNewFolder(null)
    }

    fun confirmNewFolder(name: String?) {
        val current = dialog.value as? ShelfDialog.NewFolder ?: return
        dialog.value = null
        val state = uiState.value
        val newFolderId = (state.folders.maxOfOrNull { it.id } ?: 0L) + 1L
        val folderName = name?.trim()?.takeIf { it.isNotEmpty() } ?: FolderRepository.DEFAULT_FOLDER_NAME
        val (root, folders) = currentNodes(state)
        val arrangement = ShelfOrdering.applyNewFolder(
            root = root,
            folderBooks = folders,
            draggedRootBookIds = current.draggedBookIds.toSet(),
            targetBookId = current.targetBookId,
            newFolderId = newFolderId,
        )
        exitBatchAfterDrop()
        applyArrangement(arrangement, newFolderName = folderName)
    }

    /** 长按触发时调用：进入批量模式并选中被按项（若批量中按到未选项则先加入选择），返回本次拖动的全部已选项。 */
    fun beginDrag(bookId: Long? = null, folderId: Long? = null): ShelfDragSelection {
        val sel = selection.value
        val updated = when {
            !sel.batchMode -> when {
                bookId != null -> Selection(batchMode = true, bookIds = setOf(bookId), openFolderId = sel.openFolderId)
                folderId != null -> Selection(batchMode = true, folderIds = setOf(folderId), openFolderId = sel.openFolderId)
                else -> sel
            }
            bookId != null && bookId !in sel.bookIds -> sel.copy(bookIds = sel.bookIds + bookId)
            folderId != null && folderId !in sel.folderIds -> sel.copy(folderIds = sel.folderIds + folderId)
            else -> sel
        }
        selection.value = updated
        return ShelfDragSelection(updated.bookIds, updated.folderIds)
    }

    fun dropIntoFolder(drag: ShelfDragSelection, targetFolderId: Long) {
        val state = uiState.value
        if (drag.bookIds.isEmpty()) {
            _message.value = "文件夹不能放入文件夹"
            exitBatchAfterDrop()
            return
        }
        val (root, folders) = currentNodes(state)
        val arrangement = ShelfOrdering.applyFolderDrop(
            root = root,
            folderBooks = folders,
            draggedRootBookIds = drag.bookIds,
            draggedFolderIds = drag.folderIds,
            targetFolderId = targetFolderId,
        )
        exitBatchAfterDrop()
        applyArrangement(arrangement)
    }

    fun dropRootBeforeBook(drag: ShelfDragSelection, targetBookId: Long) {
        val (root, folders) = currentNodes(uiState.value)
        val arrangement = ShelfOrdering.applyRootBeforeBook(
            root = root,
            folderBooks = folders,
            draggedRootBookIds = drag.bookIds,
            draggedFolderIds = drag.folderIds,
            targetBookId = targetBookId,
        )
        exitBatchAfterDrop()
        applyArrangement(arrangement)
    }

    fun dropRootAt(drag: ShelfDragSelection, insertIndex: Int) {
        val (root, folders) = currentNodes(uiState.value)
        val arrangement = ShelfOrdering.applyRootPosition(
            root = root,
            folderBooks = folders,
            draggedRootBookIds = drag.bookIds,
            draggedFolderIds = drag.folderIds,
            insertIndex = insertIndex,
        )
        exitBatchAfterDrop()
        applyArrangement(arrangement)
    }

    fun requestNewFolderDrop(drag: ShelfDragSelection, targetBookId: Long) {
        if (drag.bookIds.isEmpty()) return
        dialog.value = ShelfDialog.NewFolder(
            targetBookId = targetBookId,
            draggedBookIds = drag.bookIds.toList(),
        )
    }

    fun dropFolderBeforeBook(drag: ShelfDragSelection, folderId: Long, targetBookId: Long) {
        val (root, folders) = currentNodes(uiState.value)
        val arrangement = ShelfOrdering.applyFolderBeforeBook(
            root = root,
            folderBooks = folders,
            folderId = folderId,
            draggedBookIds = drag.bookIds,
            targetBookId = targetBookId,
        )
        exitBatchAfterDrop()
        applyArrangement(arrangement)
    }

    fun dropFolderAt(drag: ShelfDragSelection, folderId: Long, insertIndex: Int) {
        val (root, folders) = currentNodes(uiState.value)
        val arrangement = ShelfOrdering.applyFolderPosition(
            root = root,
            folderBooks = folders,
            folderId = folderId,
            draggedBookIds = drag.bookIds,
            insertIndex = insertIndex,
        )
        exitBatchAfterDrop()
        applyArrangement(arrangement)
    }

    fun dropOutOfFolder(drag: ShelfDragSelection, folderId: Long) {
        val (root, folders) = currentNodes(uiState.value)
        val arrangement = ShelfOrdering.applyMoveOutOfFolder(
            root = root,
            folderBooks = folders,
            folderId = folderId,
            draggedBookIds = drag.bookIds,
        )
        exitBatchAfterDrop()
        applyArrangement(arrangement)
    }

    private fun exitBatchAfterDrop() {
        selection.update { it.copy(batchMode = false, bookIds = emptySet(), folderIds = emptySet()) }
    }

    private fun applyArrangement(arrangement: ShelfArrangement, newFolderName: String? = null) {
        viewModelScope.launch {
            runCatching { folderRepository.applyArrangement(arrangement, newFolderName) }
                .onFailure { _message.value = "保存书架顺序失败" }
        }
    }

    private fun currentNodes(state: ShelfUiState): Pair<List<ShelfNode>, Map<Long, List<ShelfNode>>> {
        val root = ArrayList<ShelfNode>(state.books.size + state.folders.size)
        for (book in state.books) {
            if (book.folderId == null) root.add(ShelfNode(book.id, ShelfKind.BOOK, null, book.sortOrder))
        }
        for (folder in state.folders) {
            root.add(ShelfNode(folder.id, ShelfKind.FOLDER, null, folder.sortOrder))
        }
        val folderBooks = HashMap<Long, List<ShelfNode>>()
        for (folder in state.folders) {
            folderBooks[folder.id] = state.booksInFolder(folder.id)
                .map { ShelfNode(it.id, ShelfKind.BOOK, folder.id, it.sortOrder) }
        }
        return root to folderBooks
    }

    private fun toggleBook(bookId: Long) {
        selection.update { sel ->
            sel.copy(bookIds = if (bookId in sel.bookIds) sel.bookIds - bookId else sel.bookIds + bookId)
        }
    }

    private fun toggleFolder(folderId: Long) {
        selection.update { sel ->
            sel.copy(folderIds = if (folderId in sel.folderIds) sel.folderIds - folderId else sel.folderIds + folderId)
        }
    }
}
