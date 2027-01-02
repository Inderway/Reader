package com.atoz.reader.ui.shelf

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.atoz.reader.data.db.entity.BookEntity
import com.atoz.reader.data.db.entity.FolderEntity
import com.atoz.reader.data.fs.FileAccess
import com.atoz.reader.data.repo.FolderRepository
import com.atoz.reader.ui.theme.BookCoverPaper
import com.atoz.reader.ui.theme.FolderCover
import com.atoz.reader.ui.theme.ShelfAccent
import com.atoz.reader.ui.theme.ShelfText
import com.atoz.reader.ui.theme.ShelfTextSecondary
import com.atoz.reader.ui.theme.ShelfWood
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlin.math.roundToInt

private const val NEW_FOLDER_HOLD_MS = 2000L
private const val POPUP_WIDTH_FRACTION = 0.86f
private const val POPUP_MAX_HEIGHT_FRACTION = 0.6f

private sealed interface RootItem {
    val key: String
    val sortOrder: Int

    data class Book(val book: BookEntity) : RootItem {
        override val key: String get() = "r-book-${book.id}"
        override val sortOrder: Int get() = book.sortOrder
    }

    data class Folder(val folder: FolderEntity) : RootItem {
        override val key: String get() = "r-folder-${folder.id}"
        override val sortOrder: Int get() = folder.sortOrder
    }
}

private class ShelfGestureCallbacks(
    val onTapBook: (BookEntity) -> Unit,
    val onTapFolder: (FolderEntity) -> Unit,
    val onLongPressBook: (BookEntity, Offset, Long?) -> Unit,
    val onLongPressFolder: (FolderEntity, Offset) -> Unit,
    val onDragMove: (Offset) -> Unit,
    val onDragEnd: (Offset, Boolean) -> Unit,
    val onDragCancel: () -> Unit,
)

private fun buildRootItems(state: ShelfUiState): List<RootItem> {
    val items = ArrayList<RootItem>(state.rootBooks.size + state.folders.size)
    state.rootBooks.forEach { items.add(RootItem.Book(it)) }
    state.folders.forEach { items.add(RootItem.Folder(it)) }
    items.sortWith(
        compareBy<RootItem>(
            { it.sortOrder },
            { if (it is RootItem.Book) 0 else 1 },
            { if (it is RootItem.Book) it.book.id else (it as RootItem.Folder).folder.id },
        ),
    )
    return items
}

@Composable
fun ShelfScreen(
    viewModel: ShelfViewModel,
    onOpenAddBrowser: () -> Unit,
    onOpenRelocate: (bookId: Long, bookTitle: String) -> Unit,
    onOpenBook: (bookId: Long) -> Unit,
    onOpenTransfer: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current

    // 首次进入书架以及从其他界面返回时都校验文件是否仍存在。
    LaunchedEffect(Unit) { viewModel.refreshMissing() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshMissing() }

    // 不能把 effect 的 key 设成 message：清空消息会取消正在显示的 Snackbar。
    LaunchedEffect(viewModel) {
        viewModel.message.collect { text ->
            if (text != null) {
                viewModel.clearMessage()
                snackbarHostState.showSnackbar(text)
            }
        }
    }

    LaunchedEffect(viewModel, onOpenBook) {
        viewModel.openBookRequests.collect { bookId -> onOpenBook(bookId) }
    }

    BackHandler(enabled = state.batchMode || state.openFolderId != null) {
        if (state.batchMode) viewModel.cancelBatch() else viewModel.closeFolder()
    }

    // 打开的文件夹被删除/不存在时自动关闭小框。
    LaunchedEffect(state.openFolderId, state.folders) {
        val id = state.openFolderId
        if (id != null && state.folders.none { it.id == id }) {
            viewModel.closeFolder()
        }
    }

    // ---- 拖拽/命中检测状态（坐标统一为外层 Box 坐标系）----
    val outerCoords = remember { mutableStateOf<LayoutCoordinates?>(null) }
    val itemRects = remember { mutableStateMapOf<String, Rect>() }
    val rootGridState = rememberLazyGridState()
    val popupGridState = rememberLazyGridState()
    var popupRect by remember { mutableStateOf<Rect?>(null) }
    val latestState by rememberUpdatedState(state)
    val rootItems = remember(state.books, state.folders) { buildRootItems(state) }
    val openFolder = state.openFolder
    val folderBooks = remember(state.books, state.openFolderId) {
        state.openFolderId?.let { state.booksInFolder(it) } ?: emptyList()
    }

    var dragActive by remember { mutableStateOf(false) }
    var dragMoved by remember { mutableStateOf(false) }
    var dragSelection by remember { mutableStateOf(ShelfDragSelection()) }
    var dragSourceFolderId by remember { mutableStateOf<Long?>(null) }
    var dragPointer by remember { mutableStateOf(Offset.Zero) }
    var dragTarget by remember { mutableStateOf<DragTarget>(DragTarget.None) }
    var hoverKey by remember { mutableStateOf<String?>(null) }
    var hoverStartAt by remember { mutableStateOf(0L) }
    var hoverNow by remember { mutableStateOf(0L) }

    fun hoverKeyOf(target: DragTarget): String = when (target) {
        is DragTarget.Book -> "book-${target.bookId}-${target.sourceFolderId}"
        is DragTarget.Folder -> "folder-${target.folderId}"
        is DragTarget.Blank -> "blank-${target.folderId}-${target.insertIndex}"
        DragTarget.OutsideFolder -> "outside"
        DragTarget.None -> "none"
    }

    fun resolveTarget(pointer: Offset, selection: ShelfDragSelection, sourceFolderId: Long?): DragTarget {
        val snapshot = latestState
        if (sourceFolderId != null) {
            val popup = popupRect
            if (popup == null || !popup.contains(pointer)) return DragTarget.OutsideFolder
            val books = snapshot.booksInFolder(sourceFolderId)
            val visibleKeys = popupGridState.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? String }.toSet()
            for (book in books) {
                val key = "f-book-${book.id}"
                if (key !in visibleKeys) continue
                val rect = itemRects[key] ?: continue
                if (rect.contains(pointer)) {
                    return if (book.id in selection.bookIds) DragTarget.None else DragTarget.Book(book.id, sourceFolderId)
                }
            }
            val infos = popupGridState.layoutInfo.visibleItemsInfo.sortedBy { it.index }
            val rects = infos.mapNotNull { info -> (info.key as? String)?.let { itemRects[it] } }
            val firstVisible = infos.firstOrNull()?.index ?: books.size
            return DragTarget.Blank(sourceFolderId, computeInsertIndex(rects, firstVisible, pointer))
        }
        val items = buildRootItems(snapshot)
        val visibleKeys = rootGridState.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? String }.toSet()
        for (item in items) {
            if (item.key !in visibleKeys) continue
            val rect = itemRects[item.key] ?: continue
            if (!rect.contains(pointer)) continue
            return when (item) {
                is RootItem.Folder -> DragTarget.Folder(item.folder.id)
                is RootItem.Book -> if (item.book.id in selection.bookIds) DragTarget.None else DragTarget.Book(item.book.id, null)
            }
        }
        val infos = rootGridState.layoutInfo.visibleItemsInfo.sortedBy { it.index }
        val rects = infos.mapNotNull { info -> (info.key as? String)?.let { itemRects[it] } }
        val firstVisible = infos.firstOrNull()?.index ?: items.size
        return DragTarget.Blank(null, computeInsertIndex(rects, firstVisible, pointer))
    }

    fun updateTarget(pointer: Offset) {
        val target = resolveTarget(pointer, dragSelection, dragSourceFolderId)
        val key = hoverKeyOf(target)
        if (key != hoverKey) {
            hoverKey = key
            val now = SystemClock.uptimeMillis()
            hoverStartAt = now
            hoverNow = now
        }
        dragTarget = target
    }

    fun startDrag(pointer: Offset, bookId: Long?, folderId: Long?, sourceFolderId: Long?) {
        val selection = viewModel.beginDrag(bookId = bookId, folderId = folderId)
        dragSelection = selection
        dragSourceFolderId = sourceFolderId
        dragActive = true
        dragMoved = false
        dragPointer = pointer
        dragTarget = DragTarget.None
        hoverKey = null
        hoverStartAt = 0L
        hoverNow = 0L
    }

    fun moveDrag(pointer: Offset) {
        if (!dragActive) return
        dragMoved = true
        dragPointer = pointer
        updateTarget(pointer)
    }

    fun clearDragUi() {
        dragActive = false
        dragMoved = false
        dragTarget = DragTarget.None
        dragSelection = ShelfDragSelection()
        dragSourceFolderId = null
        hoverKey = null
        hoverStartAt = 0L
        hoverNow = 0L
    }

    fun finishDrag(pointer: Offset, moved: Boolean) {
        if (!moved) {
            // 长按不动就松手：保持批量模式与选中状态。
            clearDragUi()
            return
        }
        val selection = dragSelection
        val sourceFolderId = dragSourceFolderId
        val target = resolveTarget(pointer, selection, sourceFolderId)
        val key = hoverKeyOf(target)
        val elapsed = if (key == hoverKey) SystemClock.uptimeMillis() - hoverStartAt else 0L
        clearDragUi()
        when (target) {
            is DragTarget.Folder -> {
                if (sourceFolderId == null) viewModel.dropIntoFolder(selection, target.folderId)
            }

            is DragTarget.Book -> {
                if (sourceFolderId == null) {
                    val canCreateFolder = selection.bookIds.isNotEmpty() &&
                        target.sourceFolderId == null &&
                        target.bookId !in selection.bookIds
                    if (canCreateFolder && elapsed >= NEW_FOLDER_HOLD_MS) {
                        viewModel.requestNewFolderDrop(selection, target.bookId)
                    } else {
                        viewModel.dropRootBeforeBook(selection, target.bookId)
                    }
                } else if (target.bookId !in selection.bookIds) {
                    viewModel.dropFolderBeforeBook(selection, sourceFolderId, target.bookId)
                }
            }

            is DragTarget.Blank -> {
                val folderId = target.folderId
                if (folderId == null) {
                    viewModel.dropRootAt(selection, target.insertIndex)
                } else {
                    viewModel.dropFolderAt(selection, folderId, target.insertIndex)
                }
            }

            DragTarget.OutsideFolder -> {
                if (sourceFolderId != null) viewModel.dropOutOfFolder(selection, sourceFolderId)
            }

            DragTarget.None -> Unit
        }
    }

    val createFolderCandidate = dragTarget as? DragTarget.Book
    val canCreateFolderTarget = dragActive && dragMoved &&
        dragSourceFolderId == null &&
        dragSelection.bookIds.isNotEmpty() &&
        createFolderCandidate != null &&
        createFolderCandidate.sourceFolderId == null &&
        createFolderCandidate.bookId !in dragSelection.bookIds
    val createFolderProgress = if (canCreateFolderTarget) {
        ((hoverNow - hoverStartAt).toFloat() / NEW_FOLDER_HOLD_MS).coerceIn(0f, 1f)
    } else {
        0f
    }

    LaunchedEffect(canCreateFolderTarget, hoverKey, hoverStartAt) {
        if (!canCreateFolderTarget) return@LaunchedEffect
        while (true) {
            val now = SystemClock.uptimeMillis()
            hoverNow = now
            if (now - hoverStartAt >= NEW_FOLDER_HOLD_MS) break
            delay(50)
        }
    }

    val gestures = ShelfGestureCallbacks(
        onTapBook = { book -> viewModel.onBookClick(book) },
        onTapFolder = { folder -> viewModel.onFolderClick(folder) },
        onLongPressBook = { book, pointer, sourceFolderId ->
            startDrag(pointer, bookId = book.id, folderId = null, sourceFolderId = sourceFolderId)
        },
        onLongPressFolder = { folder, pointer ->
            startDrag(pointer, bookId = null, folderId = folder.id, sourceFolderId = null)
        },
        onDragMove = { pointer -> moveDrag(pointer) },
        onDragEnd = { pointer, moved -> finishDrag(pointer, moved) },
        onDragCancel = { clearDragUi() },
    )

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(ShelfWood)
            .onGloballyPositioned { outerCoords.value = it },
    ) {
        val popupMaxHeight = maxHeight * POPUP_MAX_HEIGHT_FRACTION

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = ShelfWood,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                if (state.batchMode) {
                    BatchTopBar(
                        selectedCount = state.selectedCount,
                        onSelectAll = viewModel::selectAll,
                        onDelete = viewModel::requestDeleteSelected,
                        onCancel = viewModel::cancelBatch,
                    )
                } else {
                    NormalTopBar(
                        onOpenAddBrowser = onOpenAddBrowser,
                        onTransferClick = {
                            if (!FileAccess.hasAllFilesAccess()) {
                                viewModel.postMessage("需要“所有文件访问”权限才能使用隔空传书")
                                FileAccess.openAllFilesAccessSettings(context)
                            } else {
                                onOpenTransfer()
                            }
                        },
                    )
                }
            },
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                WoodGrainBackground(modifier = Modifier.matchParentSize())
                if (state.isEmpty) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "书架是空的，点右上角添加图书",
                            color = ShelfTextSecondary,
                            fontSize = 15.sp,
                        )
                    }
                } else {
                    ShelfRootGrid(
                        items = rootItems,
                        state = state,
                        viewModel = viewModel,
                        rootGridState = rootGridState,
                        itemRects = itemRects,
                        outerCoords = { outerCoords.value },
                        gestures = gestures,
                        dragMoved = dragMoved,
                        dragSelection = dragSelection,
                        dragTarget = dragTarget,
                        createFolderProgress = createFolderProgress,
                    )
                }

                if (openFolder != null) {
                    // 遮罩只覆盖顶部栏以下的内容区域，批量模式的顶部栏在打开文件夹时仍可见可用。
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .background(Color.Black.copy(alpha = 0.3f))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) { viewModel.closeFolder() },
                    )
                    FolderPopup(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .fillMaxWidth(POPUP_WIDTH_FRACTION)
                            .heightIn(max = popupMaxHeight)
                            .onGloballyPositioned { coords ->
                                outerCoords.value?.let { outer ->
                                    popupRect = outer.localBoundingBoxOf(coords, clipBounds = false)
                                }
                            },
                        folder = openFolder,
                        books = folderBooks,
                        state = state,
                        viewModel = viewModel,
                        popupGridState = popupGridState,
                        itemRects = itemRects,
                        outerCoords = { outerCoords.value },
                        gestures = gestures,
                        dragMoved = dragMoved,
                        dragSelection = dragSelection,
                        dragTarget = dragTarget,
                    )
                }
            }
        }

        if (dragActive && dragMoved) {
            DragGhost(
                pointer = dragPointer,
                selection = dragSelection,
                state = state,
                modifier = Modifier.fillMaxSize(),
            )
        }

        LaunchedEffect(openFolder?.id) {
            if (openFolder == null) popupRect = null else popupGridState.scrollToItem(0)
        }
    }

    ShelfDialogs(
        dialog = state.dialog,
        viewModel = viewModel,
        onOpenRelocate = onOpenRelocate,
    )
}

@Composable
private fun NormalTopBar(
    onOpenAddBrowser: () -> Unit,
    onTransferClick: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(ShelfWood)
            .statusBarsPadding()
            .padding(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "书架",
            color = ShelfText,
            fontSize = 24.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        Box {
            TextButton(onClick = { menuExpanded = true }) {
                Text(text = "添加", color = ShelfText, fontSize = 16.sp)
            }
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
            ) {
                DropdownMenuItem(
                    text = { Text("读取本地文件", color = ShelfText) },
                    onClick = {
                        menuExpanded = false
                        onOpenAddBrowser()
                    },
                )
                DropdownMenuItem(
                    text = { Text("隔空传书", color = ShelfText) },
                    onClick = {
                        menuExpanded = false
                        onTransferClick()
                    },
                )
            }
        }
    }
}

@Composable
private fun BatchTopBar(
    selectedCount: Int,
    onSelectAll: () -> Unit,
    onDelete: () -> Unit,
    onCancel: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(ShelfWood)
            .statusBarsPadding()
            .padding(start = 20.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "已选 $selectedCount 项",
            color = ShelfText,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onSelectAll) {
            Text("全选", color = ShelfText)
        }
        TextButton(onClick = onDelete, enabled = selectedCount > 0) {
            Text("删除", color = if (selectedCount > 0) ShelfText else ShelfTextSecondary.copy(alpha = 0.5f))
        }
        TextButton(onClick = onCancel) {
            Text("取消", color = ShelfText)
        }
    }
}

@Composable
private fun ShelfRootGrid(
    items: List<RootItem>,
    state: ShelfUiState,
    viewModel: ShelfViewModel,
    rootGridState: LazyGridState,
    itemRects: MutableMap<String, Rect>,
    outerCoords: () -> LayoutCoordinates?,
    gestures: ShelfGestureCallbacks,
    dragMoved: Boolean,
    dragSelection: ShelfDragSelection,
    dragTarget: DragTarget,
    createFolderProgress: Float,
) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(SHELF_COLUMNS),
        state = rootGridState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = SHELF_GRID_HORIZONTAL_PADDING, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(SHELF_GRID_SPACING),
        verticalArrangement = Arrangement.spacedBy(SHELF_GRID_SPACING),
    ) {
        itemsIndexed(items = items, key = { _, item -> item.key }) { index, item ->
            val isLastColumn = index % SHELF_COLUMNS == SHELF_COLUMNS - 1
            when (item) {
                is RootItem.Book -> {
                    val beingDragged = dragMoved && item.book.id in dragSelection.bookIds
                    val highlighted = dragMoved &&
                        dragTarget is DragTarget.Book &&
                        dragTarget.sourceFolderId == null &&
                        dragTarget.bookId == item.book.id
                    ShelfBookCard(
                        book = item.book,
                        viewModel = viewModel,
                        batchMode = state.batchMode,
                        selected = item.book.id in state.selectedBookIds,
                        highlighted = highlighted,
                        ringProgress = if (highlighted) createFolderProgress else 0f,
                        beingDragged = beingDragged,
                        isFirstColumn = index % SHELF_COLUMNS == 0,
                        isLastColumn = isLastColumn,
                        rectKey = item.key,
                        itemRects = itemRects,
                        outerCoords = outerCoords,
                        gestures = gestures,
                        sourceFolderId = null,
                    )
                }

                is RootItem.Folder -> {
                    val beingDragged = dragMoved && item.folder.id in dragSelection.folderIds
                    val highlighted = dragMoved &&
                        dragTarget is DragTarget.Folder &&
                        dragTarget.folderId == item.folder.id
                    ShelfFolderCard(
                        folder = item.folder,
                        batchMode = state.batchMode,
                        selected = item.folder.id in state.selectedFolderIds,
                        highlighted = highlighted,
                        beingDragged = beingDragged,
                        isFirstColumn = index % SHELF_COLUMNS == 0,
                        isLastColumn = isLastColumn,
                        rectKey = item.key,
                        itemRects = itemRects,
                        outerCoords = outerCoords,
                        gestures = gestures,
                    )
                }
            }
        }
    }
}

@Composable
private fun FolderPopup(
    folder: FolderEntity,
    books: List<BookEntity>,
    state: ShelfUiState,
    viewModel: ShelfViewModel,
    popupGridState: LazyGridState,
    itemRects: MutableMap<String, Rect>,
    outerCoords: () -> LayoutCoordinates?,
    gestures: ShelfGestureCallbacks,
    dragMoved: Boolean,
    dragSelection: ShelfDragSelection,
    dragTarget: DragTarget,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .background(BookCoverPaper, RoundedCornerShape(10.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {}
            .padding(top = 8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = folder.name,
                color = ShelfText,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { viewModel.requestRenameFolder(folder) }) {
                Text("重命名", color = ShelfText, fontSize = 13.sp)
            }
            TextButton(onClick = { viewModel.closeFolder() }) {
                Text("关闭", color = ShelfText, fontSize = 13.sp)
            }
        }
        if (books.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 36.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("文件夹是空的", color = ShelfTextSecondary, fontSize = 14.sp)
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(SHELF_COLUMNS),
                state = popupGridState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false),
                contentPadding = PaddingValues(
                    start = SHELF_GRID_HORIZONTAL_PADDING,
                    end = SHELF_GRID_HORIZONTAL_PADDING,
                    top = 4.dp,
                    bottom = 14.dp,
                ),
                horizontalArrangement = Arrangement.spacedBy(SHELF_GRID_SPACING),
                verticalArrangement = Arrangement.spacedBy(SHELF_GRID_SPACING),
            ) {
                itemsIndexed(items = books, key = { _, book -> "f-book-${book.id}" }) { index, book ->
                    val beingDragged = dragMoved && book.id in dragSelection.bookIds
                    val highlighted = dragMoved &&
                        dragTarget is DragTarget.Book &&
                        dragTarget.sourceFolderId == folder.id &&
                        dragTarget.bookId == book.id
                    ShelfBookCard(
                        book = book,
                        viewModel = viewModel,
                        batchMode = state.batchMode,
                        selected = book.id in state.selectedBookIds,
                        highlighted = highlighted,
                        ringProgress = 0f,
                        beingDragged = beingDragged,
                        isFirstColumn = index % SHELF_COLUMNS == 0,
                        isLastColumn = index % SHELF_COLUMNS == SHELF_COLUMNS - 1,
                        rectKey = "f-book-${book.id}",
                        itemRects = itemRects,
                        outerCoords = outerCoords,
                        gestures = gestures,
                        sourceFolderId = folder.id,
                    )
                }
            }
        }
    }
}

@Composable
private fun ShelfBookCard(
    book: BookEntity,
    viewModel: ShelfViewModel,
    batchMode: Boolean,
    selected: Boolean,
    highlighted: Boolean,
    ringProgress: Float,
    beingDragged: Boolean,
    isFirstColumn: Boolean,
    isLastColumn: Boolean,
    rectKey: String,
    itemRects: MutableMap<String, Rect>,
    outerCoords: () -> LayoutCoordinates?,
    gestures: ShelfGestureCallbacks,
    sourceFolderId: Long?,
) {
    val myCoords = remember { mutableStateOf<LayoutCoordinates?>(null) }
    // 仅 EPUB 有封面；按键（文件指纹）异步加载，换书/文件变化后重新取。
    val cover by produceState<ImageBitmap?>(
        initialValue = null,
        key1 = book.id,
        key2 = book.fileSize,
        key3 = book.lastModified,
    ) {
        value = viewModel.loadCover(book)
    }
    val gestureModifier = Modifier.shelfItemGestures(
        key = rectKey,
        itemCoords = { myCoords.value },
        outerCoords = outerCoords,
        onTap = { gestures.onTapBook(book) },
        onLongPress = { pointer -> gestures.onLongPressBook(book, pointer, sourceFolderId) },
        onDragMove = { pointer -> gestures.onDragMove(pointer) },
        onDragEnd = { pointer, moved -> gestures.onDragEnd(pointer, moved) },
        onDragCancel = { gestures.onDragCancel() },
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { coords ->
                myCoords.value = coords
                val outer = outerCoords()
                if (outer != null && coords.isAttached) {
                    itemRects[rectKey] = outer.localBoundingBoxOf(coords, clipBounds = false)
                }
            }
            .graphicsLayer {
                if (beingDragged) {
                    alpha = 0.45f
                    scaleX = 1.05f
                    scaleY = 1.05f
                }
            }
            .then(gestureModifier),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.75f),
        ) {
            BookCover(book = book, modifier = Modifier.fillMaxSize(), cover = cover)
            if (highlighted) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .border(2.5.dp, ShelfAccent, RoundedCornerShape(2.dp)),
                )
            }
            if (ringProgress > 0f) {
                Canvas(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(46.dp),
                ) {
                    val stroke = 4.dp.toPx()
                    val radius = size.minDimension / 2f - stroke
                    val center = Offset(size.width / 2f, size.height / 2f)
                    drawCircle(color = Color.White.copy(alpha = 0.75f), radius = radius + 5.dp.toPx(), center = center)
                    drawCircle(
                        color = Color.Black.copy(alpha = 0.2f),
                        radius = radius,
                        center = center,
                        style = Stroke(width = stroke),
                    )
                    drawArc(
                        color = ShelfAccent,
                        startAngle = -90f,
                        sweepAngle = 360f * ringProgress.coerceIn(0f, 1f),
                        useCenter = false,
                        topLeft = Offset(center.x - radius, center.y - radius),
                        size = Size(radius * 2f, radius * 2f),
                        style = Stroke(width = stroke, cap = StrokeCap.Round),
                    )
                }
            }
            if (batchMode) {
                SelectionBadge(
                    selected = selected,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(4.dp),
                )
            }
        }
        Text(
            text = book.title,
            color = ShelfText,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp, start = 2.dp, end = 2.dp),
        )
        ShelfPlank(isLastColumn = isLastColumn, isFirstColumn = isFirstColumn)
    }
}

@Composable
private fun ShelfFolderCard(
    folder: FolderEntity,
    batchMode: Boolean,
    selected: Boolean,
    highlighted: Boolean,
    beingDragged: Boolean,
    isFirstColumn: Boolean,
    isLastColumn: Boolean,
    rectKey: String,
    itemRects: MutableMap<String, Rect>,
    outerCoords: () -> LayoutCoordinates?,
    gestures: ShelfGestureCallbacks,
) {
    val myCoords = remember { mutableStateOf<LayoutCoordinates?>(null) }
    val gestureModifier = Modifier.shelfItemGestures(
        key = rectKey,
        itemCoords = { myCoords.value },
        outerCoords = outerCoords,
        onTap = { gestures.onTapFolder(folder) },
        onLongPress = { pointer -> gestures.onLongPressFolder(folder, pointer) },
        onDragMove = { pointer -> gestures.onDragMove(pointer) },
        onDragEnd = { pointer, moved -> gestures.onDragEnd(pointer, moved) },
        onDragCancel = { gestures.onDragCancel() },
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { coords ->
                myCoords.value = coords
                val outer = outerCoords()
                if (outer != null && coords.isAttached) {
                    itemRects[rectKey] = outer.localBoundingBoxOf(coords, clipBounds = false)
                }
            }
            .graphicsLayer {
                if (beingDragged) {
                    alpha = 0.45f
                    scaleX = 1.05f
                    scaleY = 1.05f
                }
            }
            .then(gestureModifier),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.75f),
        ) {
            FolderCover(folder = folder, modifier = Modifier.fillMaxSize())
            if (highlighted) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(ShelfAccent.copy(alpha = 0.18f), RoundedCornerShape(2.dp))
                        .border(2.5.dp, ShelfAccent, RoundedCornerShape(2.dp)),
                )
            }
            if (batchMode) {
                SelectionBadge(
                    selected = selected,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(4.dp),
                )
            }
        }
        Text(
            text = folder.name,
            color = ShelfText,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp, start = 2.dp, end = 2.dp),
        )
        ShelfPlank(isLastColumn = isLastColumn, isFirstColumn = isFirstColumn)
    }
}

@Composable
private fun DragGhost(
    pointer: Offset,
    selection: ShelfDragSelection,
    state: ShelfUiState,
    modifier: Modifier = Modifier,
) {
    val count = selection.bookIds.size + selection.folderIds.size
    if (count == 0) return
    val density = LocalDensity.current
    val widthDp = 92.dp
    val widthPx = with(density) { widthDp.toPx() }
    val heightPx = with(density) { (92f * 4f / 3f).dp.toPx() }
    val singleBook = if (count == 1 && selection.folderIds.isEmpty()) {
        state.books.firstOrNull { it.id == selection.bookIds.firstOrNull() }
    } else {
        null
    }
    val singleFolder = if (count == 1 && selection.bookIds.isEmpty()) {
        state.folders.firstOrNull { it.id == selection.folderIds.firstOrNull() }
    } else {
        null
    }
    val background = if (singleFolder != null) FolderCover else BookCoverPaper
    val label = when {
        count > 1 -> if (selection.folderIds.isEmpty()) "$count 本" else "$count 项"
        singleBook != null -> singleBook.title
        singleFolder != null -> singleFolder.name
        else -> ""
    }
    Box(modifier = modifier) {
        Box(
            modifier = Modifier
                .offset {
                    IntOffset(
                        (pointer.x - widthPx / 2f).roundToInt(),
                        (pointer.y - heightPx / 2f).roundToInt(),
                    )
                }
                .size(width = widthDp, height = (92f * 4f / 3f).dp)
                .graphicsLayer {
                    alpha = 0.8f
                    scaleX = 1.08f
                    scaleY = 1.08f
                }
                .shadow(6.dp, RoundedCornerShape(4.dp))
                .background(background, RoundedCornerShape(4.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                color = ShelfText,
                fontSize = if (count > 1) 20.sp else 13.sp,
                fontWeight = if (count > 1) FontWeight.Bold else FontWeight.Medium,
                textAlign = TextAlign.Center,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(8.dp),
            )
        }
    }
}

@Composable
private fun ShelfDialogs(
    dialog: ShelfDialog?,
    viewModel: ShelfViewModel,
    onOpenRelocate: (bookId: Long, bookTitle: String) -> Unit,
) {
    when (dialog) {
        is ShelfDialog.ConfirmDelete -> {
            // 每次打开确认框都默认不勾选，勾选状态不记忆。
            var deleteLocalFiles by remember(dialog) { mutableStateOf(false) }
            val message = buildString {
                append("将移除 ${dialog.selectedCount} 项书架引用，不会删除本地文件。")
                if (dialog.folderCount > 0) {
                    append("所选 ${dialog.folderCount} 个文件夹内的 ${dialog.booksInSelectedFolders} 本图书也会被移除引用。")
                }
            }
            AlertDialog(
                onDismissRequest = viewModel::dismissDialog,
                containerColor = BookCoverPaper,
                title = { Text("移除引用", color = ShelfText) },
                text = {
                    Column {
                        Text(message, color = ShelfText)
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { deleteLocalFiles = !deleteLocalFiles },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = deleteLocalFiles,
                                onCheckedChange = { deleteLocalFiles = it },
                            )
                            Text(text = "同时删除本地文件", color = ShelfText, fontSize = 14.sp)
                        }
                        if (deleteLocalFiles) {
                            Text(
                                text = "本地文件将被永久删除，无法恢复",
                                color = MaterialTheme.colorScheme.error,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { viewModel.confirmDelete(deleteLocalFiles) }) {
                        Text(
                            text = if (deleteLocalFiles) "删除引用及本地文件" else "移除",
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                },
                dismissButton = {
                    TextButton(onClick = viewModel::dismissDialog) {
                        Text("取消", color = ShelfText)
                    }
                },
            )
        }

        is ShelfDialog.LargeFile -> {
            AlertDialog(
                onDismissRequest = viewModel::dismissDialog,
                containerColor = BookCoverPaper,
                title = { Text("文件较大", color = ShelfText) },
                text = {
                    Text(
                        text = "《${dialog.title}》文件较大，打开可能较慢。",
                        color = ShelfText,
                    )
                },
                confirmButton = {
                    TextButton(onClick = viewModel::confirmOpenLargeFile) {
                        Text("继续阅读", color = ShelfText)
                    }
                },
                dismissButton = {
                    TextButton(onClick = viewModel::dismissDialog) {
                        Text("取消", color = ShelfText)
                    }
                },
            )
        }

        is ShelfDialog.Missing -> {
            AlertDialog(
                onDismissRequest = viewModel::dismissDialog,
                containerColor = BookCoverPaper,
                title = { Text("文件缺失", color = ShelfText) },
                text = {
                    Text(
                        text = "《${dialog.title}》的文件不存在或不可读。重新定位可改选另一个图书文件；移除引用不会删除本地文件。",
                        color = ShelfText,
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            viewModel.dismissDialog()
                            onOpenRelocate(dialog.bookId, dialog.title)
                        },
                    ) {
                        Text("重新定位", color = ShelfText)
                    }
                },
                dismissButton = {
                    Row {
                        TextButton(onClick = { viewModel.removeMissingBook(dialog.bookId) }) {
                            Text("移除引用", color = MaterialTheme.colorScheme.error)
                        }
                        TextButton(onClick = viewModel::dismissDialog) {
                            Text("取消", color = ShelfText)
                        }
                    }
                },
            )
        }

        is ShelfDialog.NewFolder -> {
            var name by remember(dialog) { mutableStateOf(FolderRepository.DEFAULT_FOLDER_NAME) }
            AlertDialog(
                onDismissRequest = viewModel::dismissNewFolderDialog,
                containerColor = BookCoverPaper,
                title = { Text("新建文件夹", color = ShelfText) },
                text = {
                    Column {
                        Text(
                            text = "将把被拖动的图书与目标图书放入新文件夹。",
                            color = ShelfTextSecondary,
                            fontSize = 13.sp,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = it },
                            singleLine = true,
                            label = { Text("文件夹名称") },
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = { viewModel.confirmNewFolder(name) }) {
                        Text("确定", color = ShelfText)
                    }
                },
                dismissButton = {
                    TextButton(onClick = viewModel::dismissNewFolderDialog) {
                        Text("取消", color = ShelfText)
                    }
                },
            )
        }

        is ShelfDialog.RenameFolder -> {
            var name by remember(dialog) { mutableStateOf(dialog.currentName) }
            AlertDialog(
                onDismissRequest = viewModel::dismissRenameFolder,
                containerColor = BookCoverPaper,
                title = { Text("重命名文件夹", color = ShelfText) },
                text = {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        singleLine = true,
                        label = { Text("文件夹名称") },
                    )
                },
                confirmButton = {
                    TextButton(onClick = { viewModel.confirmRenameFolder(name) }) {
                        Text("确定", color = ShelfText)
                    }
                },
                dismissButton = {
                    TextButton(onClick = viewModel::dismissRenameFolder) {
                        Text("取消", color = ShelfText)
                    }
                },
            )
        }

        null -> Unit
    }
}
