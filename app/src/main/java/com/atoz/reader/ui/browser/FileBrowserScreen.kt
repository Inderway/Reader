package com.atoz.reader.ui.browser

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.atoz.reader.data.fs.FileAccess
import com.atoz.reader.ui.nav.FileBrowserMode
import com.atoz.reader.ui.theme.BookCoverPaper
import com.atoz.reader.ui.theme.FolderCover
import com.atoz.reader.ui.theme.ShelfAccent
import com.atoz.reader.ui.theme.ShelfText
import com.atoz.reader.ui.theme.ShelfTextSecondary
import kotlinx.coroutines.flow.collect

@Composable
fun FileBrowserScreen(
    viewModel: FileBrowserViewModel,
    mode: FileBrowserMode,
    onFinish: (message: String?) -> Unit,
    onFolderPicked: (String) -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val finished by viewModel.finished.collectAsStateWithLifecycle()
    val pickedFolder by viewModel.pickedFolder.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current

    LaunchedEffect(pickedFolder) {
        pickedFolder?.let { onFolderPicked(it) }
    }

    LaunchedEffect(Unit) { viewModel.onResume() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onResume() }

    LaunchedEffect(viewModel) {
        viewModel.message.collect { text ->
            if (text != null) {
                viewModel.clearMessage()
                snackbarHostState.showSnackbar(text)
            }
        }
    }
    LaunchedEffect(finished) {
        val result = finished ?: return@LaunchedEffect
        onFinish(result.ifEmpty { null })
    }

    BackHandler { onFinish(null) }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = BookCoverPaper,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            BrowserTopBar(
                mode = mode,
                state = state,
                onBack = { onFinish(null) },
                onCrumbClick = viewModel::enterDirectory,
            )
        },
        bottomBar = {
            if (state.hasPermission) {
                BrowserBottomBar(
                    mode = mode,
                    state = state,
                    onToggleSelectAll = viewModel::toggleSelectAllCurrent,
                    onConfirm = viewModel::confirm,
                )
            }
        },
    ) { innerPadding ->
        if (!state.hasPermission) {
            PermissionGuide(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                onRequestPermission = { FileAccess.openAllFilesAccessSettings(context) },
            )
        } else {
            BrowserContent(
                mode = mode,
                state = state,
                innerPadding = innerPadding,
                onEnterDirectory = viewModel::enterDirectory,
                onToggleFile = viewModel::toggleFile,
            )
        }
    }

    val conflictTitle = state.conflictTitle
    if (conflictTitle != null) {
        AlertDialog(
            onDismissRequest = viewModel::acknowledgeConflict,
            containerColor = BookCoverPaper,
            title = { Text("路径冲突", color = ShelfText) },
            text = {
                Text(
                    text = "所选文件已在书架中：《$conflictTitle》，已取消重新定位。",
                    color = ShelfText,
                )
            },
            confirmButton = {
                TextButton(onClick = viewModel::acknowledgeConflict) {
                    Text("确定", color = ShelfText)
                }
            },
        )
    }

    val importConfirm = state.importConfirm
    if (importConfirm != null) {
        AlertDialog(
            onDismissRequest = viewModel::dismissImport,
            containerColor = BookCoverPaper,
            title = { Text("导入图书", color = ShelfText) },
            text = {
                Column {
                    Text(
                        text = "已选择 ${importConfirm.paths.size} 本图书。是否导入目录信息？勾选后按图书所在文件夹在书架上新建或复用同名文件夹；不勾选则直接导入到书架。",
                        color = ShelfText,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = importConfirm.withDirectoryInfo,
                            onCheckedChange = viewModel::setImportDirectoryInfo,
                            colors = CheckboxDefaults.colors(
                                checkedColor = ShelfAccent,
                                uncheckedColor = ShelfTextSecondary,
                                checkmarkColor = BookCoverPaper,
                            ),
                        )
                        Text("导入目录信息", color = ShelfText)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = viewModel::confirmImport) {
                    Text("导入", color = ShelfText)
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissImport) {
                    Text("取消", color = ShelfText)
                }
            },
        )
    }
}

@Composable
private fun BrowserTopBar(
    mode: FileBrowserMode,
    state: FileBrowserUiState,
    onBack: () -> Unit,
    onCrumbClick: (String) -> Unit,
) {
    val title = when (mode) {
        FileBrowserMode.AddBooks -> "读取本地文件"
        is FileBrowserMode.Relocate -> "重新定位：《${mode.bookTitle}》"
        FileBrowserMode.PickFolder -> "选择文件夹"
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(BookCoverPaper)
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack) {
                Text("返回", color = ShelfText, fontSize = 15.sp)
            }
            Text(
                text = title,
                color = ShelfText,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        if (state.hasPermission && state.breadcrumbs.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                state.breadcrumbs.forEachIndexed { index, crumb ->
                    if (index > 0) {
                        Text(
                            text = "›",
                            color = ShelfTextSecondary,
                            fontSize = 14.sp,
                        )
                    }
                    val isCurrent = index == state.breadcrumbs.lastIndex
                    TextButton(
                        onClick = { if (!isCurrent) onCrumbClick(crumb.path) },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = crumb.name,
                            color = if (isCurrent) ShelfText else ShelfTextSecondary,
                            fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                            fontSize = 14.sp,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BrowserContent(
    mode: FileBrowserMode,
    state: FileBrowserUiState,
    innerPadding: PaddingValues,
    onEnterDirectory: (String) -> Unit,
    onToggleFile: (String) -> Unit,
) {
    val visibleFiles = if (mode is FileBrowserMode.PickFolder) emptyList() else state.files
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding),
        contentPadding = PaddingValues(vertical = 6.dp),
    ) {
        items(items = state.directories, key = { "dir-${it.path}" }) { entry ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onEnterDirectory(entry.path) }
                    .padding(horizontal = 16.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(18.dp)
                        .background(FolderCover, RoundedCornerShape(2.dp)),
                )
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = entry.name,
                    color = ShelfText,
                    fontSize = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        items(items = visibleFiles, key = { "file-${it.path}" }) { entry ->
            val selected = entry.path in state.selectedPaths
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggleFile(entry.path) }
                    .padding(start = 4.dp, end = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(
                    checked = selected,
                    onCheckedChange = { onToggleFile(entry.path) },
                    colors = CheckboxDefaults.colors(
                        checkedColor = ShelfAccent,
                        uncheckedColor = ShelfTextSecondary,
                        checkmarkColor = BookCoverPaper,
                    ),
                )
                Text(
                    text = entry.name,
                    color = ShelfText,
                    fontSize = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        if (state.directories.isEmpty() && visibleFiles.isEmpty()) {
            item(key = "empty") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 40.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (mode is FileBrowserMode.PickFolder) {
                            "此文件夹下没有子目录，可直接选择当前文件夹"
                        } else {
                            "此文件夹下没有子目录或图书文件"
                        },
                        color = ShelfTextSecondary,
                        fontSize = 14.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun BrowserBottomBar(
    mode: FileBrowserMode,
    state: FileBrowserUiState,
    onToggleSelectAll: () -> Unit,
    onConfirm: () -> Unit,
) {
    Surface(color = BookCoverPaper, shadowElevation = 8.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (mode is FileBrowserMode.PickFolder) {
                Spacer(modifier = Modifier.weight(1f))
                Button(
                    onClick = onConfirm,
                    enabled = state.hasPermission && state.currentDir.isNotEmpty(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ShelfText,
                        contentColor = BookCoverPaper,
                    ),
                ) {
                    Text("选择当前文件夹")
                }
                return@Row
            }
            if (mode is FileBrowserMode.AddBooks) {
                TextButton(
                    onClick = onToggleSelectAll,
                    enabled = state.files.isNotEmpty(),
                ) {
                    Text(
                        text = if (state.allCurrentSelected) "取消全选" else "全选",
                        color = if (state.files.isNotEmpty()) ShelfText else ShelfTextSecondary.copy(alpha = 0.35f),
                    )
                }
            }
            Spacer(modifier = Modifier.weight(1f))
            Button(
                onClick = onConfirm,
                enabled = state.canConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = ShelfText,
                    contentColor = BookCoverPaper,
                ),
            ) {
                Text(
                    text = when (mode) {
                        FileBrowserMode.AddBooks -> "加入书架（${state.selectedPaths.size}）"
                        is FileBrowserMode.Relocate -> "重新定位到此文件"
                        FileBrowserMode.PickFolder -> "选择当前文件夹"
                    },
                )
            }
        }
    }
}

@Composable
private fun PermissionGuide(
    modifier: Modifier = Modifier,
    onRequestPermission: () -> Unit,
) {
    Box(
        modifier = modifier.padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "需要“所有文件访问”权限",
                color = ShelfText,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "Reader 只保存图书路径并直接读取本地图书文件，需要该权限才能浏览目录和添加图书。授权后返回本页即可继续。",
                color = ShelfTextSecondary,
                fontSize = 14.sp,
                textAlign = TextAlign.Center,
                lineHeight = 21.sp,
            )
            Spacer(modifier = Modifier.height(20.dp))
            Button(
                onClick = onRequestPermission,
                colors = ButtonDefaults.buttonColors(
                    containerColor = ShelfText,
                    contentColor = BookCoverPaper,
                ),
            ) {
                Text("去授权")
            }
        }
    }
}
