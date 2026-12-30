package com.atoz.reader.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.atoz.reader.domain.model.Theme
import com.atoz.reader.ui.theme.accentColor
import com.atoz.reader.ui.theme.panelColor
import com.atoz.reader.ui.theme.textColor

@Composable
fun ReplaceConfirmDialog(
    theme: Theme,
    confirm: ReplaceConfirm,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val message = buildString {
        append("将替换 ${confirm.hitCount} 处。原文件会被直接修改，文件将转为 UTF-8 编码。可回滚一次。")
        if (confirm.hasPreviousRollback) {
            append("上一次的回滚机会将失效。")
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = theme.panelColor,
        title = { Text("全部替换", color = theme.textColor, fontWeight = FontWeight.SemiBold) },
        text = { Text(message, color = theme.textColor, lineHeight = 21.sp) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text("替换", color = Color(0xFFE53935))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = theme.textColor)
            }
        },
    )
}

@Composable
fun EncodingDialogHost(
    theme: Theme,
    dialog: EncodingDialog?,
    currentEncoding: String,
    onDismiss: () -> Unit,
    onChoose: (String) -> Unit,
    onConfirm: () -> Unit,
) {
    when (dialog) {
        null, is EncodingDialog.Loading -> Unit

        EncodingDialog.Picker -> AlertDialog(
            onDismissRequest = onDismiss,
            containerColor = theme.panelColor,
            title = { Text("切换编码", color = theme.textColor, fontWeight = FontWeight.SemiBold) },
            text = {
                Column {
                    Text(
                        text = "选择用于重新解码当前文件的编码（不写盘）；确认显示正常后才会转码写回。",
                        color = theme.textColor.copy(alpha = 0.65f),
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    ReaderViewModel.ENCODING_OPTIONS.forEach { name ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onChoose(name) }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = name,
                                color = theme.textColor,
                                fontSize = 15.sp,
                                modifier = Modifier.weight(1f),
                            )
                            if (name == currentEncoding) {
                                Text(
                                    text = "当前",
                                    color = theme.textColor.copy(alpha = 0.5f),
                                    fontSize = 12.sp,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onDismiss) {
                    Text("取消", color = theme.textColor)
                }
            },
        )

        is EncodingDialog.Preview -> AlertDialog(
            onDismissRequest = onDismiss,
            containerColor = theme.panelColor,
            title = { Text("预览：${dialog.charsetName}", color = theme.textColor, fontWeight = FontWeight.SemiBold) },
            text = {
                Column {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 280.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        Text(
                            text = dialog.preview,
                            color = theme.textColor,
                            fontSize = 14.sp,
                            lineHeight = 22.sp,
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "若文字显示正常，将按此解码结果转码为 UTF-8 并写回原文件（可回滚一次）；点击“取消”不做任何修改。",
                        color = theme.textColor.copy(alpha = 0.6f),
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = onConfirm) {
                    Text("显示正常", color = theme.textColor)
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) {
                    Text("取消", color = theme.textColor)
                }
            },
        )
    }
}

@Composable
fun ReaderBusyOverlay(
    text: String,
    theme: Theme,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.4f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {},
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = theme.panelColor,
            shape = RoundedCornerShape(10.dp),
            shadowElevation = 8.dp,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 22.dp, vertical = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(22.dp),
                    color = theme.accentColor,
                    strokeWidth = 2.5.dp,
                )
                Spacer(modifier = Modifier.width(14.dp))
                Text(text = text, color = theme.textColor, fontSize = 14.sp)
            }
        }
    }
}
