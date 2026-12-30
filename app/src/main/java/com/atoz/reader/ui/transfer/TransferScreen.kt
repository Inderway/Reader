package com.atoz.reader.ui.transfer

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.atoz.reader.ui.theme.BookCoverPaper
import com.atoz.reader.ui.theme.ShelfText
import com.atoz.reader.ui.theme.ShelfTextSecondary
import com.atoz.reader.ui.theme.ShelfWood

@Composable
fun TransferScreen(
    viewModel: TransferViewModel,
    onFinish: (message: String?) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val showLeaveConfirm by viewModel.showLeaveConfirm.collectAsStateWithLifecycle()
    val finished by viewModel.finished.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    LaunchedEffect(finished) {
        val result = finished ?: return@LaunchedEffect
        onFinish(result.message)
    }

    DisposableEffect(viewModel) {
        onDispose { viewModel.onScreenDisposed() }
    }

    BackHandler { viewModel.onCloseRequested() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ShelfWood)
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding(),
    ) {
        Text(
            text = "隔空传书",
            color = ShelfText,
            fontSize = 24.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 16.dp),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
        ) {
            Text(
                text = "请确保电脑与手机在同一 WiFi",
                color = ShelfTextSecondary,
                fontSize = 14.sp,
            )
            Spacer(modifier = Modifier.height(14.dp))
            val url = state.url
            if (state.running && url != null) {
                Surface(
                    color = BookCoverPaper,
                    shape = RoundedCornerShape(10.dp),
                    shadowElevation = 3.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "在电脑浏览器中打开以下地址：",
                            color = ShelfTextSecondary,
                            fontSize = 13.sp,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        SelectionContainer {
                            Text(
                                text = url,
                                color = ShelfText,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        Button(
                            onClick = {
                                clipboard.setText(AnnotatedString(url))
                                Toast.makeText(context, "已复制链接", Toast.LENGTH_SHORT).show()
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ShelfText,
                                contentColor = BookCoverPaper,
                            ),
                        ) {
                            Text("复制链接")
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "保存到：${state.targetDir.orEmpty()}",
                            color = ShelfTextSecondary,
                            fontSize = 12.sp,
                        )
                    }
                }
                Spacer(modifier = Modifier.height(18.dp))
                val remainingSeconds = ((state.remainingIdleMillis + 999) / 1000).toInt().coerceAtLeast(0)
                val statusText = if (state.activeUploads > 0) {
                    "正在接收 ${state.activeUploads} 个文件…"
                } else {
                    "等待上传 · $remainingSeconds 秒后自动关闭"
                }
                Text(
                    text = statusText,
                    color = ShelfText,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(modifier = Modifier.height(10.dp))
                if (state.uploadedFiles.isNotEmpty()) {
                    Text(
                        text = "已接收 ${state.uploadedFiles.size} 个文件：",
                        color = ShelfTextSecondary,
                        fontSize = 13.sp,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    state.uploadedFiles.take(MAX_VISIBLE_UPLOADED).forEach { file ->
                        Text(
                            text = "· ${file.name}（${formatSize(file.size)}）",
                            color = ShelfText,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(vertical = 2.dp),
                        )
                    }
                    if (state.uploadedFiles.size > MAX_VISIBLE_UPLOADED) {
                        Text(
                            text = "… 还有 ${state.uploadedFiles.size - MAX_VISIBLE_UPLOADED} 个文件未列出（全部已保存到目标目录）",
                            color = ShelfTextSecondary,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
                Spacer(modifier = Modifier.height(22.dp))
                OutlinedButton(
                    onClick = viewModel::onCloseRequested,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("关闭", color = ShelfText)
                }
            } else {
                Spacer(modifier = Modifier.height(24.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        color = ShelfText,
                        strokeWidth = 2.5.dp,
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = if (finished != null) "正在结束…" else "正在启动服务…",
                        color = ShelfText,
                        fontSize = 15.sp,
                    )
                }
            }
            Spacer(modifier = Modifier.height(28.dp))
        }
    }

    if (showLeaveConfirm) {
        AlertDialog(
            onDismissRequest = viewModel::dismissLeaveConfirm,
            containerColor = BookCoverPaper,
            title = { Text("离开隔空传书？", color = ShelfText) },
            text = { Text("上传进行中，离开将中断。", color = ShelfText) },
            confirmButton = {
                TextButton(onClick = viewModel::confirmLeave) {
                    Text("离开", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissLeaveConfirm) {
                    Text("留下", color = ShelfText)
                }
            },
        )
    }
}

private const val MAX_VISIBLE_UPLOADED = 50

private fun formatSize(size: Long): String = when {
    size < 1024 -> "$size B"
    size < 1024 * 1024 -> String.format("%.1f KB", size / 1024.0)
    else -> String.format("%.2f MB", size / (1024.0 * 1024.0))
}
