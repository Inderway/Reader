package com.atoz.reader.ui.reader

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Paint
import android.os.BatteryManager
import android.text.TextPaint
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.atoz.reader.data.repo.SettingsRepository
import com.atoz.reader.domain.model.ReaderThemes
import com.atoz.reader.domain.model.Theme
import com.atoz.reader.ui.theme.backgroundColor
import com.atoz.reader.ui.theme.panelColor
import com.atoz.reader.ui.theme.textColor
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

private val HORIZONTAL_MARGIN = 24.dp
private val VERTICAL_MARGIN = 44.dp
private const val EDGE_DRAG_FOLLOW = 0.3f
private val EDGE_DRAG_MAX = 32.dp
private const val PAGE_TURN_DURATION_MS = 220
private const val REBOUND_DURATION_MS = 160
private const val TAP_TIMEOUT_MS = 300L

@Composable
fun ReaderScreen(
    viewModel: ReaderViewModel,
    onFinish: (message: String?) -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val exitMessage by viewModel.exitMessage.collectAsStateWithLifecycle()
    val theme = state.theme
    val context = LocalContext.current
    val view = LocalView.current

    // 沉浸式 + 阅读期间常亮；离开阅读界面时还原，避免常亮影响书架。
    DisposableEffect(view, context) {
        val window = context.findActivity()?.window
        if (window != null) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            WindowCompat.getInsetsController(window, view).apply {
                hide(WindowInsetsCompat.Type.systemBars())
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
        onDispose {
            if (window != null) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                WindowCompat.getInsetsController(window, view).show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    DisposableEffect(viewModel) {
        onDispose { viewModel.onDisposed() }
    }

    LaunchedEffect(exitMessage) {
        val message = exitMessage ?: return@LaunchedEffect
        onFinish(message)
    }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.saveAnchorNow() }

    BackHandler {
        if (state.busyMessage != null) {
            // 正在改文件时不允许返回打断或离开页面。
            return@BackHandler
        }
        if (state.panelVisible) {
            viewModel.hidePanel()
        } else {
            viewModel.leaveReader()
            onFinish(null)
        }
    }

    // 右上角时间每分钟对齐刷新。
    var timeText by remember { mutableStateOf(currentTimeText()) }
    LaunchedEffect(Unit) {
        while (true) {
            val now = System.currentTimeMillis()
            timeText = currentTimeText()
            delay(60_000L - now % 60_000L)
        }
    }

    // 右下角电量跟随系统电池广播。
    var batteryPercent by remember { mutableIntStateOf(-1) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                if (intent?.action == Intent.ACTION_BATTERY_CHANGED) {
                    batteryPercent = readBatteryPercent(intent)
                }
            }
        }
        val sticky = runCatching {
            context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        sticky?.let { batteryPercent = readBatteryPercent(it) }
        onDispose {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    // 页内轻提示（到头反馈、计算中、跳转定位提示）。
    var hintText by remember { mutableStateOf<String?>(null) }
    var hintNonce by remember { mutableIntStateOf(0) }
    LaunchedEffect(viewModel) {
        viewModel.hints.collect { text ->
            hintText = text
            hintNonce++
        }
    }
    LaunchedEffect(hintNonce) {
        if (hintNonce > 0) {
            delay(1600)
            hintText = null
        }
    }

    // 跟手位移/书签下拉进度是普通状态；松手后的回弹/翻页动画放到普通协程里，pointerInput 的受限挂起作用域不能直接调用。
    val animateScope = rememberCoroutineScope()
    var dragOffsetX by remember { mutableFloatStateOf(0f) }
    var pageAnimating by remember { mutableStateOf(false) }
    var bookmarkPullProgress by remember { mutableFloatStateOf(0f) }
    var settleJob by remember { mutableStateOf<Job?>(null) }
    var pullSettleJob by remember { mutableStateOf<Job?>(null) }
    var settingsBarHeightPx by remember { mutableIntStateOf(0) }
    val latestState by rememberUpdatedState(state)
    // 页码进度条：点击左下页码显示；拖动圆点实时预览目标页，松手跳转后约 1.5 秒自动隐藏。
    var progressVisible by remember { mutableStateOf(false) }
    var progressTargetPage by remember { mutableStateOf<Int?>(null) }
    var progressAutoHideJob by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(state.panelVisible) {
        if (state.panelVisible) {
            progressAutoHideJob?.cancel()
            progressAutoHideJob = null
            progressTargetPage = null
            progressVisible = false
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(theme.backgroundColor),
    ) {
        val density = LocalDensity.current
        val contentWidthPx = with(density) { (maxWidth - HORIZONTAL_MARGIN * 2).roundToPx() }
        val contentHeightPx = with(density) { (maxHeight - VERTICAL_MARGIN * 2).roundToPx() }
        // 整页滑动宽度 = 屏幕宽度（不是正文区域宽度），相邻页按此宽度并排定位。
        val pageWidthPx = with(density) { maxWidth.roundToPx() }
        val latestPageWidthPx by rememberUpdatedState(pageWidthPx)
        val fontSizePx = with(density) { state.fontSizeSp.sp.roundToPx() }
        LaunchedEffect(contentWidthPx, contentHeightPx, fontSizePx) {
            viewModel.onLayoutParamsChanged(contentWidthPx, contentHeightPx, fontSizePx)
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(theme.backgroundColor)
                .pointerInput(viewModel) {
                    val minDrag = 8.dp.toPx()
                    val swipeDistance = 24.dp.toPx()
                    val flingVelocity = 200.dp.toPx()
                    val bookmarkThreshold = 80.dp.toPx()
                    val edgeMax = EDGE_DRAG_MAX.toPx()

                    fun settleHorizontalBack() {
                        if (dragOffsetX == 0f) {
                            pageAnimating = false
                            return
                        }
                        pageAnimating = true
                        settleJob?.cancel()
                        settleJob = animateScope.launch {
                            try {
                                animate(
                                    initialValue = dragOffsetX,
                                    targetValue = 0f,
                                    animationSpec = tween(REBOUND_DURATION_MS),
                                ) { value, _ -> dragOffsetX = value }
                                dragOffsetX = 0f
                            } finally {
                                pageAnimating = false
                            }
                        }
                    }

                    fun turnPageAnimated(direction: Int) {
                        // direction < 0：下一页，页面条左移；direction > 0：上一页，页面条右移。
                        val target = if (direction < 0) -latestPageWidthPx.toFloat() else latestPageWidthPx.toFloat()
                        pageAnimating = true
                        settleJob?.cancel()
                        settleJob = animateScope.launch {
                            try {
                                animate(
                                    initialValue = dragOffsetX,
                                    targetValue = target,
                                    animationSpec = tween(PAGE_TURN_DURATION_MS),
                                ) { value, _ -> dragOffsetX = value }
                                // 同一调用栈内先复位位移、再提交翻页：两处状态同帧生效，避免闪一下旧页。
                                dragOffsetX = 0f
                                if (direction < 0) viewModel.nextPage() else viewModel.prevPage()
                            } finally {
                                pageAnimating = false
                            }
                        }
                    }

                    fun settleBookmarkPull() {
                        pullSettleJob?.cancel()
                        if (bookmarkPullProgress == 0f) return
                        pullSettleJob = animateScope.launch {
                            animate(
                                initialValue = bookmarkPullProgress,
                                targetValue = 0f,
                                animationSpec = tween(180),
                            ) { value, _ -> bookmarkPullProgress = value }
                        }
                    }

                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val tracker = VelocityTracker()
                        tracker.addPosition(down.uptimeMillis, down.position)
                        var dx = 0f
                        var dy = 0f
                        var dragging = false
                        var horizontalDrag = false
                        var horizontalIgnored = false
                        var pointerLost = false
                        var upChange: PointerInputChange? = null

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                            if (change == null) {
                                pointerLost = true
                                break
                            }
                            tracker.addPosition(change.uptimeMillis, change.position)
                            dx = change.position.x - down.position.x
                            dy = change.position.y - down.position.y
                            if (!change.pressed) {
                                upChange = change
                                break
                            }
                            if (!dragging && dx * dx + dy * dy > minDrag * minDrag) {
                                dragging = true
                                horizontalDrag = abs(dx) > abs(dy)
                                if (horizontalDrag) {
                                    // 翻页动画进行中忽略新的横向翻页手势（单击/书签下拉仍按原逻辑处理）。
                                    horizontalIgnored = pageAnimating
                                } else {
                                    // 新手势开始时取消上一轮还没结束的书签回弹，避免和跟手值打架。
                                    pullSettleJob?.cancel()
                                }
                            }
                            if (dragging) {
                                if (horizontalDrag) {
                                    if (!horizontalIgnored && !pageAnimating) {
                                        val neighborAvailable = when {
                                            dx < 0f -> latestState.nextContent != null
                                            dx > 0f -> latestState.prevContent != null
                                            else -> false
                                        }
                                        dragOffsetX = if (neighborAvailable) {
                                            // 相邻页可用：当前页与相邻页并排整条 1:1 跟手（移门式滑动）。
                                            dx
                                        } else {
                                            // 首页/末页/相邻页暂不可用：仅轻微跟手并限制上限。
                                            (dx * EDGE_DRAG_FOLLOW).coerceIn(-edgeMax, edgeMax)
                                        }
                                    }
                                } else if (dy > 0f) {
                                    bookmarkPullProgress = (dy / bookmarkThreshold).coerceIn(0f, 1.2f)
                                }
                                change.consume()
                            }
                        }

                        if (pointerLost) {
                            if (!horizontalIgnored && !pageAnimating && dragOffsetX != 0f) settleHorizontalBack()
                            settleBookmarkPull()
                            return@awaitEachGesture
                        }
                        val up = upChange ?: return@awaitEachGesture
                        if (!dragging) {
                            val duration = up.uptimeMillis - down.uptimeMillis
                            val movedFar = dx * dx + dy * dy >= minDrag * minDrag
                            if (duration < TAP_TIMEOUT_MS && !movedFar) {
                                viewModel.togglePanel()
                            }
                            return@awaitEachGesture
                        }
                        if (horizontalDrag && abs(dx) > abs(dy)) {
                            if (!horizontalIgnored && !pageAnimating) {
                                val velocityX = tracker.calculateVelocity().x
                                val passed = abs(dx) >= swipeDistance || abs(velocityX) >= flingVelocity
                                val direction = if (dx < 0f) -1 else 1
                                val neighborAvailable = if (direction < 0) {
                                    latestState.nextContent != null
                                } else {
                                    latestState.prevContent != null
                                }
                                if (neighborAvailable) {
                                    if (passed) {
                                        // 达到阈值且相邻页存在：滑到整页宽度（220ms），动画结束后再提交翻页。
                                        turnPageAnimated(direction)
                                    } else {
                                        settleHorizontalBack()
                                    }
                                } else {
                                    // 首页/末页或相邻页暂不可用：不滑动，保留到头提示/挂起逻辑，轻微回弹。
                                    if (passed) {
                                        if (direction < 0) viewModel.nextPage() else viewModel.prevPage()
                                    }
                                    settleHorizontalBack()
                                }
                            }
                        } else if (abs(dy) > abs(dx) && dy >= bookmarkThreshold) {
                            viewModel.toggleBookmark()
                            if (!horizontalIgnored && !pageAnimating && dragOffsetX != 0f) settleHorizontalBack()
                        } else if (horizontalDrag && !horizontalIgnored && !pageAnimating && dragOffsetX != 0f) {
                            settleHorizontalBack()
                        }
                        settleBookmarkPull()
                    }
                },
        ) {
            val content = state.content
            val prevContent = state.prevContent
            val nextContent = state.nextContent
            // 只有页面条随手指/动画平移；四角信息留在手势 Box 内保持固定。
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { translationX = dragOffsetX },
            ) {
                if (prevContent != null) {
                    ReaderPageLayer(
                        content = prevContent,
                        theme = theme,
                        highlightRange = null,
                        loadImages = viewModel::loadPageImages,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { translationX = -pageWidthPx.toFloat() },
                    )
                }
                if (nextContent != null) {
                    ReaderPageLayer(
                        content = nextContent,
                        theme = theme,
                        highlightRange = null,
                        loadImages = viewModel::loadPageImages,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { translationX = pageWidthPx.toFloat() },
                    )
                }
                if (content != null) {
                    ReaderPageLayer(
                        content = content,
                        theme = theme,
                        highlightRange = state.highlightRange,
                        loadImages = viewModel::loadPageImages,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "正在加载…",
                            color = theme.textColor.copy(alpha = 0.6f),
                            fontSize = 15.sp,
                        )
                    }
                }
            }

            if (content != null) {
                val cornerColor = theme.textColor.copy(alpha = 0.6f)
                val hasBookmark = !content.pageRange.isEmpty() && state.bookmarks.any {
                    it.offset >= content.pageRange.first.toLong() && it.offset <= content.pageRange.last.toLong()
                }
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(end = HORIZONTAL_MARGIN, top = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BookmarkIndicator(
                        hasBookmark = hasBookmark,
                        pullProgress = bookmarkPullProgress,
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = timeText,
                        color = cornerColor,
                        fontSize = 11.sp,
                    )
                }
                Text(
                    text = if (batteryPercent >= 0) "$batteryPercent%" else "--%",
                    color = cornerColor,
                    fontSize = 11.sp,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = HORIZONTAL_MARGIN, bottom = 14.dp),
                )
            }
        }

        // 左下页码、进度条按钮与进度条面板放在手势 Box 之外的兄弟覆盖层，点击/拖动不会触发翻页、书签或单击手势。
        if (state.content != null) {
            val cornerPageCount = state.pageCount
            val progressReady = cornerPageCount != null && !state.provisional
            val cornerColor = theme.textColor.copy(alpha = 0.6f)
            val progressFraction = if (cornerPageCount != null && !state.provisional) {
                pageProgressFraction(state.currentPage, cornerPageCount)
            } else {
                0f
            }
            LaunchedEffect(progressReady) {
                if (!progressReady) {
                    progressAutoHideJob?.cancel()
                    progressAutoHideJob = null
                    progressTargetPage = null
                    progressVisible = false
                }
            }
            Text(
                text = if (!progressReady) {
                    // 分页未完成（含总页数未算完、临时索引阶段）：整块显示“计算中”，不显示临时页码。
                    "计算中"
                } else {
                    "${state.currentPage + 1} / $cornerPageCount"
                },
                color = cornerColor,
                fontSize = 11.sp,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = HORIZONTAL_MARGIN, bottom = 14.dp),
            )
            // 正文正下方的进度条按钮：点击展开/收起进度条面板。
            ProgressButton(
                fraction = progressFraction,
                enabled = progressReady,
                active = progressVisible,
                theme = theme,
                onClick = {
                    progressAutoHideJob?.cancel()
                    progressAutoHideJob = null
                    progressTargetPage = null
                    progressVisible = !progressVisible
                },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 4.dp),
            )
            AnimatedVisibility(
                visible = progressReady && progressVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                PageProgressBar(
                    pageCount = cornerPageCount ?: 1,
                    currentPage = state.currentPage,
                    targetPage = progressTargetPage,
                    theme = theme,
                    onDragStart = {
                        progressAutoHideJob?.cancel()
                        progressAutoHideJob = null
                    },
                    onTargetPageChange = { progressTargetPage = it },
                    onRelease = { page ->
                        progressTargetPage = null
                        viewModel.jumpToPage(page)
                        progressAutoHideJob?.cancel()
                        progressAutoHideJob = animateScope.launch {
                            delay(1500)
                            progressVisible = false
                            progressTargetPage = null
                        }
                    },
                )
            }
        }

        val panelVisible = state.panelVisible
        AnimatedVisibility(
            visible = panelVisible,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.35f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { viewModel.hidePanel(clearHighlight = true) },
            )
        }

        AnimatedVisibility(
            visible = panelVisible,
            enter = slideInHorizontally { -it },
            exit = slideOutHorizontally { -it },
        ) {
            ReaderSidePanel(
                theme = theme,
                state = state,
                settingsBarHeightPx = settingsBarHeightPx,
                onSearchInputChange = viewModel::updateSearchInput,
                onSearch = viewModel::startSearch,
                onToggleReplace = viewModel::toggleReplacePanel,
                onReplaceInputChange = viewModel::updateReplaceInput,
                onReplaceAll = viewModel::onReplaceAllClick,
                onRollback = viewModel::rollbackLast,
                onSelectTab = viewModel::selectTab,
                onTocClick = viewModel::onTocClick,
                onBookmarkClick = viewModel::onBookmarkClick,
                onDeleteBookmark = viewModel::deleteBookmark,
                onSearchHitClick = viewModel::onSearchHitClick,
                onEncodingClick = viewModel::onEncodingClick,
            )
        }

        AnimatedVisibility(
            visible = panelVisible,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically { it },
            exit = slideOutVertically { it },
        ) {
            SettingsBar(
                modifier = Modifier.onSizeChanged { settingsBarHeightPx = it.height },
                theme = theme,
                fontSizeSp = state.fontSizeSp,
                onSelectTheme = { viewModel.setTheme(it.id) },
                onDecreaseFont = { viewModel.setFontSize(state.fontSizeSp - 1) },
                onIncreaseFont = { viewModel.setFontSize(state.fontSizeSp + 1) },
            )
        }

        hintText?.let { text ->
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(16.dp))
                    .padding(horizontal = 16.dp, vertical = 7.dp),
            ) {
                Text(text = text, color = Color.White, fontSize = 13.sp)
            }
        }

        state.replaceConfirm?.let { confirm ->
            ReplaceConfirmDialog(
                theme = theme,
                confirm = confirm,
                onConfirm = viewModel::confirmReplace,
                onDismiss = viewModel::dismissReplaceConfirm,
            )
        }
        EncodingDialogHost(
            theme = theme,
            dialog = state.encodingDialog,
            currentEncoding = state.encoding,
            onDismiss = viewModel::dismissEncodingDialog,
            onChoose = viewModel::chooseEncodingForPreview,
            onConfirm = viewModel::confirmEncodingConvert,
        )
        val loadingCharset = (state.encodingDialog as? EncodingDialog.Loading)?.charsetName
        val busyText = state.busyMessage ?: loadingCharset?.let { "正在解码预览…" }
        if (busyText != null) {
            ReaderBusyOverlay(text = busyText, theme = theme)
        }
    }
}

@Composable
private fun ReaderPageLayer(
    content: ReaderContent,
    theme: Theme,
    highlightRange: IntRange?,
    loadImages: suspend (List<Int>) -> Map<Int, ImageBitmap>,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.padding(horizontal = HORIZONTAL_MARGIN, vertical = VERTICAL_MARGIN),
    ) {
        ReaderCanvas(
            content = content,
            theme = theme,
            highlightRange = highlightRange,
            loadImages = loadImages,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun ReaderCanvas(
    content: ReaderContent,
    theme: Theme,
    highlightRange: IntRange?,
    loadImages: suspend (List<Int>) -> Map<Int, ImageBitmap>,
    modifier: Modifier = Modifier,
) {
    val paint = remember(content.paragraphLayout, theme.text) {
        TextPaint(content.paragraphLayout.textPaint).apply {
            color = theme.text.toInt()
            isAntiAlias = true
        }
    }
    val highlightPaint = remember(theme.matchBg) {
        Paint().apply {
            color = theme.matchBg.toInt()
            style = Paint.Style.FILL
        }
    }
    // 当前页与相邻页各自预取本页范围内的图片；没有图片的书 offsets 为空，不触发任何解码。
    val imageOffsets = remember(content.pageRange, content.paragraphLayout) {
        content.paragraphLayout.imageOffsetsIn(content.pageRange)
    }
    val pageImages by produceState<Map<Int, ImageBitmap>>(
        initialValue = emptyMap(),
        key1 = content.pageRange,
        key2 = content.paragraphLayout,
    ) {
        value = if (imageOffsets.isEmpty()) emptyMap() else loadImages(imageOffsets)
    }
    Canvas(modifier = modifier) {
        PageRenderer.drawPage(
            drawScope = this,
            text = content.text,
            paragraphs = content.paragraphs,
            layout = content.paragraphLayout,
            pageRange = content.pageRange,
            paint = paint,
            highlightRange = highlightRange,
            highlightPaint = highlightPaint,
            images = pageImages,
            placeholderPanelColor = theme.panel.toInt(),
            placeholderTextColor = theme.text.toInt(),
        )
    }
}

@Composable
private fun SettingsBar(
    modifier: Modifier = Modifier,
    theme: Theme,
    fontSizeSp: Int,
    onSelectTheme: (Theme) -> Unit,
    onDecreaseFont: () -> Unit,
    onIncreaseFont: () -> Unit,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {},
        color = theme.panelColor,
        shadowElevation = 8.dp,
    ) {
        Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "主题",
                    color = theme.textColor,
                    fontSize = 14.sp,
                    modifier = Modifier.width(44.dp),
                )
                Row {
                    ReaderThemes.all.forEach { item ->
                        val selected = item.id == theme.id
                        Box(
                            modifier = Modifier
                                .padding(end = 10.dp)
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(Color(item.background))
                                .border(
                                    width = if (selected) 2.5.dp else 1.dp,
                                    color = if (selected) Color(item.accent) else Color(item.text).copy(alpha = 0.35f),
                                    shape = CircleShape,
                                )
                                .clickable { onSelectTheme(item) },
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "字号",
                    color = theme.textColor,
                    fontSize = 14.sp,
                    modifier = Modifier.width(44.dp),
                )
                val canDecrease = fontSizeSp > SettingsRepository.MIN_FONT_SIZE
                val canIncrease = fontSizeSp < SettingsRepository.MAX_FONT_SIZE
                TextButton(onClick = onDecreaseFont, enabled = canDecrease) {
                    Text(
                        text = "−",
                        fontSize = 20.sp,
                        color = if (canDecrease) theme.textColor else theme.textColor.copy(alpha = 0.3f),
                    )
                }
                Text(
                    text = fontSizeSp.toString(),
                    color = theme.textColor,
                    fontSize = 16.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.widthIn(min = 32.dp),
                )
                TextButton(onClick = onIncreaseFont, enabled = canIncrease) {
                    Text(
                        text = "+",
                        fontSize = 20.sp,
                        color = if (canIncrease) theme.textColor else theme.textColor.copy(alpha = 0.3f),
                    )
                }
            }
        }
    }
}

private val TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())

private fun currentTimeText(): String = LocalTime.now().format(TIME_FORMATTER)

private fun readBatteryPercent(intent: Intent): Int {
    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
    return if (level >= 0 && scale > 0) (level * 100 / scale).coerceIn(0, 100) else -1
}

private fun Context.findActivity(): Activity? {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}
