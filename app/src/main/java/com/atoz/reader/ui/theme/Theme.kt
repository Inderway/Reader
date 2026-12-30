package com.atoz.reader.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

// 应用内主题由阅读设置统一控制，不跟随系统深色模式。
private val AppColorScheme = lightColorScheme(
    primary = ShelfText,
    onPrimary = BookCoverPaper,
    background = ShelfWood,
    onBackground = ShelfText,
    surface = BookCoverPaper,
    onSurface = ShelfText,
)

@Composable
fun ReaderTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = AppColorScheme,
        typography = Typography,
        content = content,
    )
}
