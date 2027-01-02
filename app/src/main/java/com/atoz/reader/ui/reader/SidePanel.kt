package com.atoz.reader.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.atoz.reader.data.db.entity.BookmarkEntity
import com.atoz.reader.domain.epub.EPUB_IMAGE_LABEL
import com.atoz.reader.domain.epub.EPUB_IMAGE_PLACEHOLDER
import com.atoz.reader.domain.model.Theme
import com.atoz.reader.domain.model.TocItem
import com.atoz.reader.domain.search.SearchHit
import com.atoz.reader.domain.toc.currentTocIndex
import com.atoz.reader.ui.theme.accentColor
import com.atoz.reader.ui.theme.backgroundColor
import com.atoz.reader.ui.theme.matchBgColor
import com.atoz.reader.ui.theme.panelColor
import com.atoz.reader.ui.theme.textColor
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

private val BOOKMARK_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

@Composable
fun ReaderSidePanel(
    theme: Theme,
    state: ReaderUiState,
    settingsBarHeightPx: Int,
    onSearchInputChange: (String) -> Unit,
    onSearch: () -> Unit,
    onToggleReplace: () -> Unit,
    onReplaceInputChange: (String) -> Unit,
    onReplaceAll: () -> Unit,
    onRollback: () -> Unit,
    onSelectTab: (PanelTab) -> Unit,
    onTocClick: (TocItem) -> Unit,
    onBookmarkClick: (BookmarkEntity) -> Unit,
    onDeleteBookmark: (Long) -> Unit,
    onSearchHitClick: (SearchHit) -> Unit,
    onEncodingClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val bottomInset = with(density) { settingsBarHeightPx.toDp() }

    Column(
        modifier = modifier
            .fillMaxHeight()
            .fillMaxWidth(0.72f)
            .background(theme.panelColor)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {}
            .padding(start = 14.dp, end = 12.dp, top = 26.dp)
            .padding(bottom = bottomInset + 6.dp),
    ) {
        SearchRow(
            theme = theme,
            value = state.searchInput,
            replaceExpanded = state.replaceExpanded,
            allowReplace = !state.isEpub,
            onValueChange = onSearchInputChange,
            onSearch = onSearch,
            onToggleReplace = onToggleReplace,
        )
        if (state.replaceExpanded && !state.isEpub) {
            ReplacePanel(
                theme = theme,
                value = state.replaceInput,
                canRollback = state.canRollback,
                busy = state.busyMessage != null,
                onValueChange = onReplaceInputChange,
                onReplaceAll = onReplaceAll,
                onRollback = onRollback,
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        PanelTabRow(theme = theme, selected = state.panelTab, onSelectTab = onSelectTab)
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(top = 6.dp),
        ) {
            when (state.panelTab) {
                PanelTab.TOC -> TocTabContent(theme, state, onTocClick)
                PanelTab.BOOKMARK -> BookmarkTabContent(theme, state, onBookmarkClick, onDeleteBookmark)
                PanelTab.SEARCH -> SearchTabContent(theme, state, onSearchHitClick)
            }
        }
        if (!state.isEpub) {
            TextButton(
                onClick = onEncodingClick,
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
            ) {
                Text(
                    text = "${state.encoding.ifEmpty { "未知" }} ▾",
                    color = theme.textColor.copy(alpha = 0.75f),
                    fontSize = 13.sp,
                )
            }
        }
    }
}

@Composable
private fun SearchRow(
    theme: Theme,
    value: String,
    replaceExpanded: Boolean,
    allowReplace: Boolean,
    onValueChange: (String) -> Unit,
    onSearch: () -> Unit,
    onToggleReplace: () -> Unit,
) {
    val focusManager = LocalFocusManager.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier
                .weight(1f)
                .height(38.dp),
            singleLine = true,
            textStyle = TextStyle(color = theme.textColor, fontSize = 14.sp),
            cursorBrush = SolidColor(theme.accentColor),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(
                onSearch = {
                    focusManager.clearFocus()
                    onSearch()
                },
            ),
            decorationBox = { innerTextField ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(theme.backgroundColor.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                        .border(1.dp, theme.textColor.copy(alpha = 0.18f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (value.isEmpty()) {
                        Text(
                            text = "搜索内容",
                            color = theme.textColor.copy(alpha = 0.45f),
                            fontSize = 14.sp,
                        )
                    }
                    innerTextField()
                }
            },
        )
        TextButton(
            onClick = {
                focusManager.clearFocus()
                onSearch()
            },
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
        ) {
            Text("搜索", color = theme.textColor, fontSize = 14.sp)
        }
        if (allowReplace) {
            TextButton(
                onClick = onToggleReplace,
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
            ) {
                Text(
                    text = if (replaceExpanded) "▴" else "▾",
                    color = theme.textColor.copy(alpha = 0.75f),
                    fontSize = 16.sp,
                )
            }
        }
    }
}

@Composable
private fun ReplacePanel(
    theme: Theme,
    value: String,
    canRollback: Boolean,
    busy: Boolean,
    onValueChange: (String) -> Unit,
    onReplaceAll: () -> Unit,
    onRollback: () -> Unit,
) {
    val focusManager = LocalFocusManager.current
    Column(modifier = Modifier.padding(top = 8.dp)) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier
                .fillMaxWidth()
                .height(36.dp),
            enabled = !busy,
            singleLine = true,
            textStyle = TextStyle(color = theme.textColor, fontSize = 13.sp),
            cursorBrush = SolidColor(theme.accentColor),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
            decorationBox = { innerTextField ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(theme.backgroundColor.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                        .border(1.dp, theme.textColor.copy(alpha = 0.18f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (value.isEmpty()) {
                        Text(
                            text = "替换为（留空即删除）",
                            color = theme.textColor.copy(alpha = 0.45f),
                            fontSize = 13.sp,
                        )
                    }
                    innerTextField()
                }
            },
        )
        Row(modifier = Modifier.fillMaxWidth()) {
            val replaceEnabled = !busy
            TextButton(
                onClick = {
                    focusManager.clearFocus()
                    onReplaceAll()
                },
                enabled = replaceEnabled,
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
            ) {
                Text(
                    text = "全部替换",
                    color = if (replaceEnabled) theme.textColor else theme.textColor.copy(alpha = 0.3f),
                    fontSize = 13.sp,
                )
            }
            val rollbackEnabled = canRollback && !busy
            TextButton(
                onClick = onRollback,
                enabled = rollbackEnabled,
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
            ) {
                Text(
                    text = "回滚上一次",
                    color = if (rollbackEnabled) theme.textColor else theme.textColor.copy(alpha = 0.3f),
                    fontSize = 13.sp,
                )
            }
        }
    }
}

@Composable
private fun PanelTabRow(
    theme: Theme,
    selected: PanelTab,
    onSelectTab: (PanelTab) -> Unit,
) {
    Row(modifier = Modifier.fillMaxWidth()) {
        PanelTab.entries.forEach { tab ->
            val isSelected = tab == selected
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable { onSelectTab(tab) }
                    .padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = tab.label,
                    color = if (isSelected) theme.textColor else theme.textColor.copy(alpha = 0.55f),
                    fontSize = 14.sp,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.45f)
                        .height(2.dp)
                        .background(if (isSelected) theme.accentColor else theme.backgroundColor.copy(alpha = 0f)),
                )
            }
        }
    }
}

@Composable
private fun TocTabContent(
    theme: Theme,
    state: ReaderUiState,
    onTocClick: (TocItem) -> Unit,
) {
    when {
        !state.tocLoaded -> PanelHint("正在解析目录…", theme)
        state.tocItems.isEmpty() -> PanelHint("未识别到目录", theme)
        else -> {
            val listState = rememberLazyListState()
            val pageStartOffset = state.content?.pageRange?.first ?: -1
            val currentIndex = currentTocIndex(state.tocItems, pageStartOffset)
            // 目录页变为可见（打开面板/切换到目录标签/目录解析完成）时瞬时滚动到当前章节。
            LaunchedEffect(state.tocItems, pageStartOffset) {
                listState.scrollToItem(currentIndex.coerceAtLeast(0))
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
            ) {
                itemsIndexed(items = state.tocItems, key = { _, item -> item.ordinal }) { index, item ->
                    val isCurrent = index == currentIndex
                    Text(
                        text = item.title,
                        color = if (isCurrent) theme.accentColor else theme.textColor,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        fontWeight = if (isCurrent || item.level == 0) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onTocClick(item) }
                            .padding(start = (8 + item.level * 16).dp, top = 10.dp, end = 4.dp, bottom = 10.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun BookmarkTabContent(
    theme: Theme,
    state: ReaderUiState,
    onBookmarkClick: (BookmarkEntity) -> Unit,
    onDeleteBookmark: (Long) -> Unit,
) {
    if (state.bookmarks.isEmpty()) {
        PanelHint("还没有书签，在阅读页下滑可添加", theme)
        return
    }
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        items(items = state.bookmarks, key = { it.id }) { bookmark ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onBookmarkClick(bookmark) }
                        .padding(vertical = 6.dp),
                ) {
                    Text(
                        text = bookmarkExcerpt(bookmark, theme),
                        color = theme.textColor,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = formatBookmarkTime(bookmark.createdAt),
                        color = theme.textColor.copy(alpha = 0.5f),
                        fontSize = 11.sp,
                    )
                }
                TextButton(
                    onClick = { onDeleteBookmark(bookmark.id) },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                ) {
                    Text("删除", color = theme.textColor.copy(alpha = 0.6f), fontSize = 12.sp)
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(0.5.dp)
                    .background(theme.textColor.copy(alpha = 0.1f)),
            )
        }
    }
}

@Composable
private fun SearchTabContent(
    theme: Theme,
    state: ReaderUiState,
    onSearchHitClick: (SearchHit) -> Unit,
) {
    val progress = state.searchProgress
    if (progress != null) {
        val clamped = progress.coerceIn(0f, 1f)
        Column(modifier = Modifier.fillMaxWidth().padding(top = 20.dp)) {
            Text(
                text = "正在搜索“${state.searchQuery}”… ${(clamped * 100).roundToInt()}%",
                color = theme.textColor,
                fontSize = 13.sp,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .background(theme.textColor.copy(alpha = 0.15f), RoundedCornerShape(2.dp)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(clamped)
                        .height(4.dp)
                        .background(theme.accentColor, RoundedCornerShape(2.dp)),
                )
            }
        }
        return
    }
    if (!state.searchHasResultState) {
        PanelHint("输入关键词后点击搜索", theme)
        return
    }
    if (state.searchTotal == 0) {
        PanelHint("未找到“${state.searchQuery}”", theme)
        return
    }

    val summary = buildString {
        append("上一次搜索：${state.searchQuery}，共 ${state.searchTotal} 处")
        if (state.searchTotal > state.searchHits.size) {
            append("，仅显示前 ${state.searchHits.size} 处")
        }
    }
    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            text = summary,
            color = theme.textColor.copy(alpha = 0.65f),
            fontSize = 12.sp,
            lineHeight = 17.sp,
            modifier = Modifier.padding(start = 2.dp, end = 2.dp, bottom = 6.dp),
        )
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(items = state.searchHits, key = { it.ordinal }) { hit ->
                val annotated = buildAnnotatedString {
                    append(displaySnippet(hit.before))
                    withStyle(
                        SpanStyle(
                            background = theme.matchBgColor,
                            fontWeight = FontWeight.Bold,
                        ),
                    ) {
                        append(displaySnippet(hit.match))
                    }
                    append(displaySnippet(hit.after))
                }
                Text(
                    text = annotated,
                    color = theme.textColor,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSearchHitClick(hit) }
                        .padding(horizontal = 2.dp, vertical = 8.dp),
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(0.5.dp)
                        .background(theme.textColor.copy(alpha = 0.08f)),
                )
            }
        }
    }
}

@Composable
private fun PanelHint(text: String, theme: Theme) {
    Box(
        modifier = Modifier.fillMaxWidth().padding(top = 28.dp, start = 8.dp, end = 8.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        Text(
            text = text,
            color = theme.textColor.copy(alpha = 0.55f),
            fontSize = 13.sp,
            lineHeight = 19.sp,
        )
    }
}

private fun bookmarkExcerpt(bookmark: BookmarkEntity, theme: Theme): AnnotatedString {
    val excerpt = bookmark.excerpt
    // excerpt 由“前 20 字 + 位置起 40 字”拼成，位置处的字符下标等于前半段长度，即 min(20, offset)。
    val beforeLength = minOf(ReaderViewModel.BOOKMARK_BEFORE_CHARS.toLong(), bookmark.offset.coerceAtLeast(0L)).toInt()
    val highlightStart = beforeLength.coerceIn(0, excerpt.length)
    val highlightEnd = (highlightStart + 1).coerceAtMost(excerpt.length)
    // 展示时把 EPUB 图片占位符 U+FFFC 替换成“［图片］”，再按替换前后的长度差换算高亮下标。
    val display = displaySnippet(excerpt)
    val displayStart = displaySnippet(excerpt.substring(0, highlightStart)).length.coerceIn(0, display.length)
    val highlightWasPlaceholder = highlightStart < excerpt.length && excerpt[highlightStart] == EPUB_IMAGE_PLACEHOLDER
    val displayEnd = if (highlightWasPlaceholder) {
        (displayStart + EPUB_IMAGE_LABEL.length).coerceAtMost(display.length)
    } else {
        (displayStart + 1).coerceAtMost(display.length)
    }
    return buildAnnotatedString {
        append(display)
        if (highlightStart < highlightEnd && displayStart < displayEnd) {
            addStyle(
                SpanStyle(background = theme.matchBgColor, fontWeight = FontWeight.Bold),
                displayStart,
                displayEnd,
            )
        }
    }
}

/** 书签摘要、搜索结果等展示用文本：把正文里的图片占位符替换成可读文字。 */
private fun displaySnippet(text: String): String =
    text.replace(EPUB_IMAGE_PLACEHOLDER.toString(), EPUB_IMAGE_LABEL)

private fun formatBookmarkTime(millis: Long): String =
    Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(BOOKMARK_TIME_FORMATTER)
