package com.atoz.reader.ui.reader

import android.graphics.Paint
import android.graphics.Typeface
import android.text.TextPaint
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.atoz.reader.core.AppDispatchers
import com.atoz.reader.data.db.entity.BookEntity
import com.atoz.reader.data.db.entity.BookmarkEntity
import com.atoz.reader.data.fs.EpubLoader
import com.atoz.reader.data.fs.FileAccess
import com.atoz.reader.data.fs.TextLoader
import com.atoz.reader.data.repo.BookRepository
import com.atoz.reader.data.repo.BookmarkRepository
import com.atoz.reader.data.repo.CachedPageOffsets
import com.atoz.reader.data.repo.PageCacheRepository
import com.atoz.reader.data.repo.SearchRepository
import com.atoz.reader.data.repo.SettingsRepository
import com.atoz.reader.data.repo.TocRepository
import com.atoz.reader.domain.model.ReaderThemes
import com.atoz.reader.domain.epub.EpubDocument
import com.atoz.reader.domain.epub.EpubImageRef
import com.atoz.reader.domain.model.Theme
import com.atoz.reader.domain.model.TocItem
import com.atoz.reader.domain.paginate.AnchorLocator
import com.atoz.reader.domain.paginate.LayoutKey
import com.atoz.reader.domain.paginate.PageIndex
import com.atoz.reader.domain.paginate.PaginateChunk
import com.atoz.reader.domain.paginate.Paginator
import com.atoz.reader.domain.paginate.fitImageBlock
import com.atoz.reader.domain.paginate.neighborAvailability
import com.atoz.reader.domain.replace.ReplaceEngine
import com.atoz.reader.domain.replace.TransactionManager
import com.atoz.reader.domain.search.SearchEngine
import com.atoz.reader.domain.search.SearchHit
import com.atoz.reader.domain.text.MemoryTextSource
import com.atoz.reader.domain.text.ParagraphLayout
import com.atoz.reader.domain.text.ParagraphSplitter
import com.atoz.reader.domain.text.TextSource
import com.atoz.reader.domain.toc.TocParser
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import java.io.File
import java.nio.charset.Charset
import java.util.zip.ZipFile
import kotlin.math.roundToInt

enum class PanelTab(val label: String) {
    TOC("目录"),
    BOOKMARK("书签"),
    SEARCH("搜索"),
}

data class ReplaceConfirm(
    val query: String,
    val replacement: String,
    val hitCount: Int,
    val hasPreviousRollback: Boolean,
)

sealed interface EncodingDialog {
    data object Picker : EncodingDialog
    data class Loading(val charsetName: String) : EncodingDialog
    data class Preview(val charsetName: String, val preview: String) : EncodingDialog
}

data class ReaderContent(
    val text: CharSequence,
    val paragraphs: List<IntRange>,
    val paragraphLayout: ParagraphLayout,
    val pageRange: IntRange,
)

data class ReaderUiState(
    val bookTitle: String = "",
    val encoding: String = "",
    /** 当前书是否为 EPUB（隐藏替换/回滚/编码入口，并启用图片块加载）。 */
    val isEpub: Boolean = false,
    val loading: Boolean = true,
    val content: ReaderContent? = null,
    /** 上一页 / 下一页内容，仅用于翻页滑动动画的相邻页并排渲染；越界或不可用时为 null。 */
    val prevContent: ReaderContent? = null,
    val nextContent: ReaderContent? = null,
    val currentPage: Int = 0,
    /** null 表示总页数还在后台计算（界面显示“计算中”）。 */
    val pageCount: Int? = null,
    /** true 表示当前页码不可信（临时索引或重排定位中），左下角整块显示“计算中”。 */
    val provisional: Boolean = false,
    val theme: Theme = ReaderThemes.default,
    val fontSizeSp: Int = SettingsRepository.DEFAULT_FONT_SIZE,
    val panelVisible: Boolean = false,
    val panelTab: PanelTab = PanelTab.TOC,
    val replaceExpanded: Boolean = false,
    val tocItems: List<TocItem> = emptyList(),
    val tocLoaded: Boolean = false,
    val bookmarks: List<BookmarkEntity> = emptyList(),
    val searchInput: String = "",
    val searchQuery: String = "",
    val searchTotal: Int = 0,
    val searchHits: List<SearchHit> = emptyList(),
    val searchHasResultState: Boolean = false,
    /** 非 null 表示搜索进行中，值为 0..1 的进度。搜索完成前保留上一次结果与查询词。 */
    val searchProgress: Float? = null,
    val highlightRange: IntRange? = null,
    val replaceInput: String = "",
    val canRollback: Boolean = false,
    val replaceConfirm: ReplaceConfirm? = null,
    val encodingDialog: EncodingDialog? = null,
    /** 非 null 表示正在执行会修改原文件的长操作，界面显示不可取消的等待提示。 */
    val busyMessage: String? = null,
)

class ReaderViewModel(
    private val bookId: Long,
    private val bookRepository: BookRepository,
    private val pageCacheRepository: PageCacheRepository,
    private val settingsRepository: SettingsRepository,
    private val tocRepository: TocRepository,
    private val bookmarkRepository: BookmarkRepository,
    private val searchRepository: SearchRepository,
    private val transactionManager: TransactionManager,
    private val typeface: Typeface,
    private val fontId: String,
    private val dispatchers: AppDispatchers,
    initialFontSizeSp: Int,
    initialThemeId: String,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        ReaderUiState(
            fontSizeSp = initialFontSizeSp,
            theme = ReaderThemes.byId(initialThemeId),
        ),
    )
    val uiState: StateFlow<ReaderUiState> = _uiState.asStateFlow()

    // 非 null 表示本次打开失败，界面需退回书架并提示该文案。
    private val _exitMessage = MutableStateFlow<String?>(null)
    val exitMessage: StateFlow<String?> = _exitMessage.asStateFlow()

    private val _hints = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val hints: SharedFlow<String> = _hints.asSharedFlow()

    private var book: BookEntity? = null
    private var textSource: TextSource? = null
    private var fullText: CharSequence? = null
    private var paragraphs: List<IntRange> = emptyList()
    private var textLoaded = false
    private var leftReader = false

    // EPUB 状态：全文偏移 → 图片引用、图片原始尺寸（null 表示无法解码，如 SVG）、自带目录、以及按当前布局算出的图片块尺寸。
    private var isEpub = false
    private var epubImages: Map<Int, EpubImageRef> = emptyMap()
    private var epubImageSizes: Map<Int, Pair<Int, Int>?> = emptyMap()
    private var epubToc: List<TocItem> = emptyList()
    private var imageBlocks: Map<Int, IntSize> = emptyMap()

    // 已解码图片的位图 LRU：按估算字节数（宽 × 高 × 4）限制在约 40MB；换布局时清空。
    private val imageCacheLock = Any()
    private val imageCache = LinkedHashMap<Int, ImageBitmap>(16, 0.75f, true)
    private var imageCacheBytes = 0L

    private var contentWidthPx = 0
    private var contentHeightPx = 0
    private var layoutFontSizePx = 0
    private var paragraphLayout: ParagraphLayout? = null
    private var paginator: Paginator? = null
    private var layoutGeneration = 0

    // 下列分页状态只在主线程读写：后台计算通过 withContext(default) 完成后回到主线程再落状态。
    private var fullIndex: PageIndex = PageIndex.empty()
    private var fullComplete = false
    private var probeIndex: PageIndex? = null
    private var probeComplete = false
    private var usingFull = true
    private var currentPage = 0

    /** 稳定锚点：只在显式导航（翻页/跳转）时更新，布局变化与定位路径都不得改写它。 */
    private var anchorOffset = 0
    private var pendingNextPage = false
    private var pendingJumpOffset: Int? = null
    private var sessionAnchor = 0
    private var sessionPublished = false

    private var paginationJob: Job? = null
    private var probeExtendJob: Job? = null
    private var bookmarkToggleJob: Job? = null
    private var searchJob: Job? = null
    private var searchGeneration = 0
    private var previewJob: Job? = null
    private var hitCountJob: Job? = null

    // 替换/转码/回滚一旦开始就不能被离开页面取消，必须跑完并在完成后自行刷新界面状态。
    private var textMutationJob: Job? = null

    // 所有锚点写库串行化；修改原文件期间禁止旧的异步锚点写入，避免把重映射前的旧值写回数据库。
    private val anchorWriteMutex = Mutex()
    private var mutationInProgress = false

    init {
        observeSettings()
        observeBookmarks()
        loadBook()
    }

    fun onLayoutParamsChanged(widthPx: Int, heightPx: Int, fontSizePx: Int) {
        if (widthPx <= 0 || heightPx <= 0 || fontSizePx <= 0) return
        val unchanged = widthPx == contentWidthPx &&
            heightPx == contentHeightPx &&
            fontSizePx == layoutFontSizePx &&
            paragraphLayout != null
        if (unchanged) return
        contentWidthPx = widthPx
        contentHeightPx = heightPx
        layoutFontSizePx = fontSizePx
        if (textLoaded) {
            // 布局变化只用稳定锚点重新定位，不把上一轮定位得到的新页首写回锚点。
            startLayoutSession(anchorOffset)
        }
    }

    fun togglePanel() {
        val state = _uiState.value
        if (state.panelVisible) {
            hidePanel(clearHighlight = true)
        } else {
            _uiState.update {
                it.copy(panelVisible = true, panelTab = PanelTab.TOC, replaceExpanded = false)
            }
            viewModelScope.launch { refreshRollbackState() }
        }
    }

    fun hidePanel(clearHighlight: Boolean = true) {
        _uiState.update {
            it.copy(
                panelVisible = false,
                replaceExpanded = false,
                highlightRange = if (clearHighlight) null else it.highlightRange,
            )
        }
    }

    private fun closePanelAfterJump() {
        _uiState.update { it.copy(panelVisible = false, replaceExpanded = false) }
    }

    fun selectTab(tab: PanelTab) {
        _uiState.update { it.copy(panelTab = tab) }
    }

    fun toggleReplacePanel() {
        if (rejectIfEpub()) return
        _uiState.update { it.copy(replaceExpanded = !it.replaceExpanded) }
    }

    /** EPUB 只读：替换/回滚/转码入口对 EPUB 全部禁用，即使被调用也直接返回并轻提示，绝不写文件。 */
    private fun rejectIfEpub(): Boolean {
        if (!isEpub) return false
        _hints.tryEmit("EPUB 不支持该操作")
        return true
    }

    fun setTheme(themeId: String) {
        val theme = ReaderThemes.byId(themeId)
        _uiState.update { it.copy(theme = theme) }
        viewModelScope.launch { runCatching { settingsRepository.setThemeId(theme.id) } }
    }

    fun setFontSize(sizeSp: Int) {
        val clamped = sizeSp.coerceIn(SettingsRepository.MIN_FONT_SIZE, SettingsRepository.MAX_FONT_SIZE)
        if (clamped == _uiState.value.fontSizeSp) return
        _uiState.update { it.copy(fontSizeSp = clamped) }
        viewModelScope.launch { runCatching { settingsRepository.setFontSize(clamped) } }
    }

    fun nextPage() = flipPage(1)

    fun prevPage() = flipPage(-1)

    /** 进度条松手后的显式页码跳转：仅在分页已完成时生效，会更新锚点并持久化。 */
    fun jumpToPage(page: Int) {
        val state = _uiState.value
        val total = state.pageCount ?: return
        if (state.provisional) return
        pendingJumpOffset = null
        goToPage(page.coerceIn(0, total - 1))
    }

    /** 显式导航：翻页与目录/书签/搜索跳转都走这里；临时索引期间先挂起目标偏移，等全量索引覆盖后再跳。 */
    fun jumpToOffset(offset: Int, highlight: IntRange? = null) {
        val length = textSource?.length ?: return
        val target = offset.coerceIn(0, length)
        _uiState.update { it.copy(highlightRange = highlight) }
        val index = activeIndex()
        if (usingFull && index != null && index.pageCount > 0 && (fullComplete || target < index.lastBoundary())) {
            val page = AnchorLocator.locatePage(index, target)
            currentPage = page
            anchorOffset = index.pageStart(page)
            pendingJumpOffset = null
            pendingNextPage = false
            publishContent(index, page, if (fullComplete) fullIndex.pageCount else null, provisional = false)
            persistAnchor()
        } else {
            pendingJumpOffset = target
            pendingNextPage = false
            _hints.tryEmit("正在定位…")
        }
    }

    fun onTocClick(item: TocItem) {
        jumpToOffset(item.offset)
        closePanelAfterJump()
    }

    fun onBookmarkClick(bookmark: BookmarkEntity) {
        jumpToOffset(bookmark.offset.toInt())
        closePanelAfterJump()
    }

    fun onSearchHitClick(hit: SearchHit) {
        val end = (hit.offset + hit.match.length).coerceAtLeast(hit.offset)
        jumpToOffset(hit.offset, highlight = hit.offset until end)
        closePanelAfterJump()
    }

    fun deleteBookmark(id: Long) {
        viewModelScope.launch { runCatching { bookmarkRepository.delete(id) } }
    }

    fun toggleBookmark() {
        val index = activeIndex() ?: return
        val text = fullText ?: return
        if (index.pageCount == 0) return
        val range = index.pageRange(currentPage)
        if (range.isEmpty()) return
        if (bookmarkToggleJob?.isActive == true) return
        val pageStart = index.pageStart(currentPage)
        val existing = _uiState.value.bookmarks.filter { it.offset in range.first.toLong()..range.last.toLong() }
        bookmarkToggleJob = viewModelScope.launch {
            runCatching {
                if (existing.isNotEmpty()) {
                    existing.forEach { bookmarkRepository.delete(it.id) }
                } else {
                    val excerpt = ReplaceEngine.buildBookmarkExcerpt(text, pageStart)
                    bookmarkRepository.insert(bookId = bookId, offset = pageStart, excerpt = excerpt)
                }
            }
        }
    }

    fun updateSearchInput(value: String) {
        _uiState.update { it.copy(searchInput = value) }
    }

    fun startSearch() {
        val query = _uiState.value.searchInput
        if (query.isEmpty()) {
            _hints.tryEmit("请输入搜索内容")
            return
        }
        val text = fullText ?: return
        searchGeneration++
        val generation = searchGeneration
        searchJob?.cancel()
        // 新搜索进行中保留上一次的查询词/结果/持久化记录，只有新搜索完成后才在事务内整体替换旧结果。
        _uiState.update {
            it.copy(
                searchProgress = 0f,
                searchQuery = query,
            )
        }
        searchJob = viewModelScope.launch {
            val outcome = withContext(dispatchers.default) {
                val coroutineContext = currentCoroutineContext()
                SearchEngine.search(
                    text = text,
                    query = query,
                    limit = SearchEngine.DEFAULT_LIMIT,
                    onProgress = { progress ->
                        if (generation == searchGeneration) {
                            _uiState.update { it.copy(searchProgress = progress) }
                        }
                    },
                    shouldCancel = { !coroutineContext.isActive || generation != searchGeneration },
                )
            }
            if (generation != searchGeneration) return@launch
            runCatching { searchRepository.save(bookId, query, outcome.total, outcome.hits) }
            if (generation != searchGeneration) return@launch
            _uiState.update {
                it.copy(
                    searchProgress = null,
                    searchQuery = query,
                    searchTotal = outcome.total,
                    searchHits = outcome.hits,
                    searchHasResultState = true,
                )
            }
        }
    }

    fun onEncodingClick() {
        if (rejectIfEpub()) return
        if (_uiState.value.busyMessage != null) return
        _uiState.update { it.copy(encodingDialog = EncodingDialog.Picker) }
    }

    fun dismissEncodingDialog() {
        previewJob?.cancel()
        _uiState.update { it.copy(encodingDialog = null) }
    }

    fun chooseEncodingForPreview(charsetName: String) {
        if (rejectIfEpub()) return
        if (_uiState.value.busyMessage != null) return
        previewJob?.cancel()
        _uiState.update { it.copy(encodingDialog = EncodingDialog.Loading(charsetName)) }
        previewJob = viewModelScope.launch {
            val file = book?.path?.let(::File) ?: return@launch
            val preview = withContext(dispatchers.io) {
                runCatching { TextLoader.load(file, Charset.forName(charsetName)) }
                    .getOrNull()
                    ?.take(ENCODING_PREVIEW_CHARS)
            }
            val dialog = _uiState.value.encodingDialog
            if (dialog !is EncodingDialog.Loading || dialog.charsetName != charsetName) return@launch
            if (preview == null) {
                _uiState.update { it.copy(encodingDialog = null) }
                _hints.tryEmit("按 $charsetName 解码预览失败")
            } else {
                _uiState.update { it.copy(encodingDialog = EncodingDialog.Preview(charsetName, preview)) }
            }
        }
    }

    fun confirmEncodingConvert() {
        if (rejectIfEpub()) return
        val preview = _uiState.value.encodingDialog as? EncodingDialog.Preview ?: return
        if (_uiState.value.busyMessage != null) return
        val charset = runCatching { Charset.forName(preview.charsetName) }.getOrNull()
        _uiState.update { it.copy(encodingDialog = null) }
        if (charset == null) {
            _hints.tryEmit("不支持的编码：${preview.charsetName}")
            return
        }
        prepareForTextMutation()
        _uiState.update { it.copy(busyMessage = "正在转码…") }
        textMutationJob = viewModelScope.launch {
            try {
                persistAnchorBeforeMutation()
                val result = transactionManager.convert(bookId, charset)
                refreshRollbackState()
                if (result.isSuccess) {
                    reloadAfterTextMutation()
                    _uiState.update { it.copy(busyMessage = null) }
                    _hints.tryEmit("已转码为 UTF-8")
                } else {
                    _uiState.update { it.copy(busyMessage = null) }
                    _hints.tryEmit("转码失败：${result.exceptionOrNull()?.message ?: "未知错误"}")
                    restartLayoutIfNeeded()
                }
            } finally {
                mutationInProgress = false
            }
        }
    }

    fun updateReplaceInput(value: String) {
        _uiState.update { it.copy(replaceInput = value) }
    }

    fun onReplaceAllClick() {
        if (rejectIfEpub()) return
        if (_uiState.value.busyMessage != null) return
        val state = _uiState.value
        val query = state.searchQuery
        if (query.isEmpty()) {
            _hints.tryEmit("请先搜索要替换的内容")
            return
        }
        val replacement = state.replaceInput
        val text = fullText ?: return
        hitCountJob?.cancel()
        hitCountJob = viewModelScope.launch {
            val scan = withContext(dispatchers.default) {
                ReplaceEngine.findHits(text, query, limit = 0)
            }
            if (scan.total == 0) {
                _hints.tryEmit("未找到可替换的内容")
                return@launch
            }
            val hasPrevious = runCatching { transactionManager.refreshRollbackAvailability(bookId) }
                .getOrDefault(state.canRollback)
            _uiState.update {
                it.copy(
                    canRollback = hasPrevious,
                    replaceConfirm = ReplaceConfirm(
                        query = query,
                        replacement = replacement,
                        hitCount = scan.total,
                        hasPreviousRollback = hasPrevious,
                    ),
                )
            }
        }
    }

    fun dismissReplaceConfirm() {
        _uiState.update { it.copy(replaceConfirm = null) }
    }

    fun confirmReplace() {
        if (rejectIfEpub()) return
        val confirm = _uiState.value.replaceConfirm ?: return
        _uiState.update { it.copy(replaceConfirm = null) }
        if (_uiState.value.busyMessage != null) return
        prepareForTextMutation()
        _uiState.update { it.copy(busyMessage = "正在替换…") }
        textMutationJob = viewModelScope.launch {
            try {
                persistAnchorBeforeMutation()
                val result = transactionManager.replace(bookId, confirm.query, confirm.replacement)
                refreshRollbackState()
                val count = result.getOrNull()
                if (result.isSuccess && count != null) {
                    if (count == 0) {
                        _uiState.update { it.copy(busyMessage = null) }
                        _hints.tryEmit("未找到可替换的内容")
                        restartLayoutIfNeeded()
                    } else {
                        reloadAfterTextMutation()
                        _uiState.update { it.copy(busyMessage = null) }
                        _hints.tryEmit("已替换 $count 处")
                    }
                } else {
                    _uiState.update { it.copy(busyMessage = null) }
                    _hints.tryEmit("替换失败：${result.exceptionOrNull()?.message ?: "未知错误"}")
                    restartLayoutIfNeeded()
                }
            } finally {
                mutationInProgress = false
            }
        }
    }

    fun rollbackLast() {
        if (rejectIfEpub()) return
        if (_uiState.value.busyMessage != null) return
        prepareForTextMutation()
        _uiState.update { it.copy(busyMessage = "正在回滚…") }
        textMutationJob = viewModelScope.launch {
            try {
                persistAnchorBeforeMutation()
                val result = transactionManager.rollbackLast()
                refreshRollbackState()
                if (result.isSuccess) {
                    reloadAfterTextMutation()
                    _uiState.update { it.copy(busyMessage = null) }
                    _hints.tryEmit("已回滚上一次操作")
                } else {
                    _uiState.update { it.copy(busyMessage = null) }
                    _hints.tryEmit("回滚失败：${result.exceptionOrNull()?.message ?: "未知错误"}")
                    restartLayoutIfNeeded()
                }
            } finally {
                mutationInProgress = false
            }
        }
    }

    /**
     * 开始修改原文件前：取消搜索（避免旧文本的搜索结果在事务清空后又写回数据库）并停掉旧布局的后台分页
     * （避免它在清空 page_cache 之后再写回旧布局的缓存）。
     */
    private fun prepareForTextMutation() {
        mutationInProgress = true
        searchGeneration++
        searchJob?.cancel()
        searchJob = null
        previewJob?.cancel()
        hitCountJob?.cancel()
        stopPagination()
    }

    /**
     * 修改原文件前把“当前页首行偏移”同步落库：事务内部以 DB 里的 books.anchor 做锚点重映射，
     * 若只依赖之前异步的 persistAnchor，翻页/改字号后立刻替换会用到滞后的旧锚点。
     */
    private suspend fun persistAnchorBeforeMutation() {
        anchorWriteMutex.withLock {
            val anchor = currentPageStartAnchor()
            runCatching { bookRepository.updateAnchor(bookId, anchor) }
        }
    }

    /** 修改失败时旧布局与文本未变，把刚停掉的分页会话恢复起来。 */
    private fun restartLayoutIfNeeded() {
        if (leftReader) return
        if (paragraphLayout != null && contentWidthPx > 0 && contentHeightPx > 0 && layoutFontSizePx > 0) {
            startLayoutSession(anchorOffset)
        }
    }

    private suspend fun refreshRollbackState() {
        if (isEpub) {
            _uiState.update { it.copy(canRollback = false) }
            return
        }
        val available = runCatching { transactionManager.refreshRollbackAvailability(bookId) }
            .getOrDefault(false)
        _uiState.update { it.copy(canRollback = available) }
    }

    /** 替换/转码/回滚成功后的阅读页收尾：重新载入文本、清空搜索状态、重解析目录、以新锚点重排。 */
    private suspend fun reloadAfterTextMutation() {
        val loaded = bookRepository.getById(bookId)
        if (loaded == null) {
            _uiState.update { it.copy(busyMessage = null) }
            failAndExit("图书已不在书架中")
            return
        }
        val file = File(loaded.path)
        val text = withContext(dispatchers.io) {
            if (!FileAccess.isReadableFile(file)) {
                null
            } else {
                runCatching { TextLoader.load(file, Charset.forName(loaded.encoding)) }.getOrNull()
            }
        }
        if (text == null) {
            _uiState.update { it.copy(busyMessage = null) }
            failAndExit("《${loaded.title}》的文件不可读或不存在")
            return
        }
        val split = withContext(dispatchers.default) { ParagraphSplitter.split(text) }
        book = loaded
        fullText = text
        textSource = MemoryTextSource(text)
        paragraphs = split
        // 事务管理器已把锚点重映射/保持为新文本中的偏移，作为新的稳定锚点参与重排。
        anchorOffset = AnchorLocator.clampAnchor(loaded.anchor, text.length)
        pendingJumpOffset = null
        pendingNextPage = false
        searchGeneration++
        searchJob?.cancel()
        _uiState.update {
            it.copy(
                encoding = loaded.encoding,
                content = null,
                prevContent = null,
                nextContent = null,
                panelVisible = false,
                replaceExpanded = false,
                tocItems = emptyList(),
                tocLoaded = false,
                searchInput = "",
                searchQuery = "",
                searchTotal = 0,
                searchHits = emptyList(),
                searchHasResultState = false,
                searchProgress = null,
                highlightRange = null,
            )
        }
        loadToc(loaded.fileSize, loaded.lastModified)
        if (!leftReader) {
            startLayoutSession(anchorOffset)
        }
    }

    fun saveAnchorNow() {
        persistAnchor()
    }

    /** 用户返回书架：保存当前页首行偏移并停掉后台任务；inReader 由导航层在切换前同步写库。 */
    fun leaveReader() {
        if (leftReader) return
        leftReader = true
        persistAnchor()
        stopPagination()
        searchJob?.cancel()
        bookmarkToggleJob?.cancel()
        previewJob?.cancel()
        hitCountJob?.cancel()
    }

    fun onDisposed() {
        stopPagination()
        searchJob?.cancel()
        bookmarkToggleJob?.cancel()
        previewJob?.cancel()
        hitCountJob?.cancel()
        if (!leftReader && _exitMessage.value == null) {
            persistAnchor()
        }
    }

    private fun observeSettings() {
        viewModelScope.launch {
            settingsRepository.fontSize.collect { size ->
                _uiState.update { it.copy(fontSizeSp = size) }
            }
        }
        viewModelScope.launch {
            settingsRepository.themeId.collect { id ->
                _uiState.update { it.copy(theme = ReaderThemes.byId(id)) }
            }
        }
    }

    private fun observeBookmarks() {
        viewModelScope.launch {
            bookmarkRepository.observeByBook(bookId).collect { list ->
                _uiState.update { it.copy(bookmarks = list) }
            }
        }
    }

    private fun loadBook() {
        viewModelScope.launch {
            val loaded = bookRepository.getById(bookId)
            if (loaded == null) {
                failAndExit("图书已不在书架中")
                return@launch
            }
            book = loaded
            _uiState.update { it.copy(bookTitle = loaded.title, encoding = loaded.encoding) }

            val file = File(loaded.path)
            val epub = FileAccess.isEpubFile(file)
            isEpub = epub
            val fileData = withContext(dispatchers.io) {
                if (!FileAccess.isReadableFile(file)) {
                    null
                } else if (epub) {
                    val document = runCatching { EpubLoader.load(file) }.getOrNull()
                    val sizes: Map<Int, Pair<Int, Int>?> = if (document == null) {
                        emptyMap()
                    } else {
                        runCatching {
                            ZipFile(file).use { zip ->
                                val entrySizes = HashMap<String, Pair<Int, Int>?>()
                                val result = HashMap<Int, Pair<Int, Int>?>()
                                for (image in document.images) {
                                    result[image.offset] = entrySizes.getOrPut(image.entryName) {
                                        EpubLoader.imageSize(zip, image.entryName)
                                    }
                                }
                                result
                            }
                        }.getOrNull() ?: emptyMap()
                    }
                    LoadedFile(
                        size = file.length(),
                        lastModified = file.lastModified(),
                        text = document?.text,
                        epub = document,
                        imageSizes = sizes,
                    )
                } else {
                    LoadedFile(
                        size = file.length(),
                        lastModified = file.lastModified(),
                        text = runCatching { TextLoader.load(file, Charset.forName(loaded.encoding)) }.getOrNull(),
                        epub = null,
                        imageSizes = emptyMap(),
                    )
                }
            }
            if (fileData == null) {
                bookRepository.refreshMissing()
                failAndExit("《${loaded.title}》的文件不可读或不存在")
                return@launch
            }
            if (fileData.text == null) {
                if (epub) {
                    failAndExit("《${loaded.title}》不是可读的 EPUB（文件损坏或受保护）")
                } else {
                    bookRepository.refreshMissing()
                    failAndExit("《${loaded.title}》的文件不可读或不存在")
                }
                return@launch
            }
            val effective = if (fileData.size != loaded.fileSize || fileData.lastModified != loaded.lastModified) {
                // 文件在应用外被改动：同步元数据让布局键与目录缓存指纹一起更新。
                runCatching { bookRepository.updateFileMeta(bookId, fileData.size, fileData.lastModified) }
                loaded.copy(fileSize = fileData.size, lastModified = fileData.lastModified)
            } else {
                loaded
            }
            book = effective

            val text = fileData.text
            val split = withContext(dispatchers.default) { ParagraphSplitter.split(text) }
            val document = fileData.epub
            fullText = text
            textSource = MemoryTextSource(text)
            paragraphs = split
            epubImages = document?.images?.associateBy { it.offset } ?: emptyMap()
            epubImageSizes = if (document != null) fileData.imageSizes else emptyMap()
            epubToc = document?.toc ?: emptyList()
            // 初始锚点取上次记住的阅读位置（当前页首行偏移）；之后只有显式翻页/跳转才改它。
            anchorOffset = AnchorLocator.clampAnchor(effective.anchor, text.length)
            textLoaded = true
            _uiState.update { it.copy(loading = false, isEpub = epub) }
            viewModelScope.launch { refreshRollbackState() }
            loadToc(effective.fileSize, effective.lastModified)
            loadPersistedSearch()
            launchLayoutIfReady()
        }
    }

    private fun failAndExit(message: String) {
        leftReader = true
        stopPagination()
        searchJob?.cancel()
        bookmarkToggleJob?.cancel()
        _uiState.update { it.copy(loading = false) }
        _exitMessage.value = message
    }

    private fun loadToc(fileSize: Long, lastModified: Long) {
        if (isEpub) {
            // EPUB 目录直接用自带的 nav/NCX（不读写 toc 缓存表）；不足 2 条时对提取文本跑正则识别兜底。
            viewModelScope.launch {
                val embedded = epubToc
                val items = withContext(dispatchers.default) {
                    if (embedded.size >= TocParser.MIN_ITEMS) {
                        TocParser.normalizeLevels(embedded)
                    } else {
                        TocParser.normalizeLevels(TocParser.parse(fullText ?: ""))
                    }
                }
                _uiState.update { it.copy(tocItems = items, tocLoaded = true) }
            }
            return
        }
        viewModelScope.launch {
            val cached = runCatching { tocRepository.getCached(bookId, fileSize, lastModified) }.getOrNull()
            val rawItems = if (cached != null) {
                cached.map {
                    TocItem(
                        offset = it.offset.toInt(),
                        title = it.title,
                        ordinal = it.ordinal,
                        level = TocParser.levelOfTitle(it.title),
                    )
                }
            } else {
                val parsed = withContext(dispatchers.default) { TocParser.parse(fullText ?: "") }
                runCatching { tocRepository.save(bookId, fileSize, lastModified, parsed) }
                parsed
            }
            val items = TocParser.normalizeLevels(rawItems)
            _uiState.update { it.copy(tocItems = items, tocLoaded = true) }
        }
    }

    private fun loadPersistedSearch() {
        viewModelScope.launch {
            val state = runCatching { searchRepository.getState(bookId) }.getOrNull() ?: return@launch
            val hits = runCatching { searchRepository.getHits(bookId) }.getOrDefault(emptyList())
            _uiState.update { current ->
                current.copy(
                    searchInput = current.searchInput.ifEmpty { state.query },
                    searchQuery = state.query,
                    searchTotal = state.totalCount,
                    searchHits = hits.map { hit ->
                        SearchHit(
                            offset = hit.offset.toInt(),
                            before = hit.before,
                            match = hit.match,
                            after = hit.after,
                            ordinal = hit.ordinal,
                        )
                    },
                    searchHasResultState = true,
                )
            }
        }
    }

    private fun launchLayoutIfReady() {
        if (!textLoaded) return
        if (contentWidthPx <= 0 || contentHeightPx <= 0 || layoutFontSizePx <= 0) return
        startLayoutSession(anchorOffset)
    }

    private fun activeIndex(): PageIndex? = if (usingFull) fullIndex else probeIndex

    private fun stopPagination() {
        paginationJob?.cancel()
        paginationJob = null
        probeExtendJob?.cancel()
        probeExtendJob = null
    }

    private fun startLayoutSession(anchor: Int) {
        val loadedBook = book ?: return
        val source = textSource ?: return
        val textLength = source.length

        stopPagination()
        clearImageCache()
        val generation = ++layoutGeneration
        val safeAnchor = anchor.coerceIn(0, textLength)
        sessionAnchor = safeAnchor
        sessionPublished = false
        fullIndex = PageIndex.empty()
        fullComplete = false
        probeIndex = null
        probeComplete = false
        usingFull = true
        currentPage = 0
        pendingNextPage = false

        val fontSizePx = layoutFontSizePx
        val lineHeightPx = (fontSizePx * LayoutKey.LINE_HEIGHT_RATIO).roundToInt().coerceAtLeast(1)
        val paraGapPx = (fontSizePx * LayoutKey.PARA_GAP_RATIO).roundToInt().coerceAtLeast(0)
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = this@ReaderViewModel.typeface
            textSize = fontSizePx.toFloat()
        }
        val fullCharSequence = source.subSequence(0, textLength)
        // 按当前可用尺寸为每个图片占位符算块尺寸（未知尺寸/SVG 走兜底比例）；没有图片的书保持空 map 不产生开销。
        val blocks: Map<Int, IntSize> = if (epubImages.isEmpty()) {
            emptyMap()
        } else {
            val computed = HashMap<Int, IntSize>(epubImages.size)
            for ((offset, _) in epubImages) {
                val dims = epubImageSizes[offset]
                computed[offset] = fitImageBlock(
                    intrinsicW = dims?.first ?: 0,
                    intrinsicH = dims?.second ?: 0,
                    maxWidthPx = contentWidthPx,
                    maxHeightPx = contentHeightPx,
                )
            }
            computed
        }
        imageBlocks = blocks
        val layout = ParagraphLayout(
            text = fullCharSequence,
            textPaint = paint,
            widthPx = contentWidthPx,
            lineHeightPx = lineHeightPx,
            paraGapPx = paraGapPx,
            imageBlocks = blocks,
        )
        paragraphLayout = layout
        val newPaginator = Paginator(paragraphs, layout, contentHeightPx)
        paginator = newPaginator

        val key = LayoutKey.of(
            fileSize = loadedBook.fileSize,
            lastModified = loadedBook.lastModified,
            contentWidthPx = contentWidthPx,
            contentHeightPx = contentHeightPx,
            fontSizePx = fontSizePx,
            fontId = fontId,
        )
        _uiState.update {
            it.copy(
                pageCount = null,
                provisional = true,
                highlightRange = null,
                prevContent = null,
                nextContent = null,
            )
        }

        paginationJob = viewModelScope.launch {
            val cached = runCatching { pageCacheRepository.load(bookId, key) }.getOrNull()
            if (generation != layoutGeneration) return@launch
            val usable = cached?.takeIf { isUsableCache(it, textLength) }
            if (usable != null) {
                fullIndex = PageIndex.fromOffsets(usable.offsets)
                fullComplete = usable.complete
            }

            val fullCoversAnchor = fullIndex.pageCount > 0 &&
                (fullComplete || safeAnchor < fullIndex.lastBoundary())
            if (fullCoversAnchor) {
                locateInFull(safeAnchor)
            } else {
                startProbe(safeAnchor, generation)
            }
            if (fullComplete) {
                executePendingJumpIfCovered()
                return@launch
            }
            runFullPagination(generation, key)
        }
    }

    private fun isUsableCache(cached: CachedPageOffsets, textLength: Int): Boolean {
        val offsets = cached.offsets
        if (offsets.size < 2) return false
        if (offsets[0] != 0) return false
        for (index in 1 until offsets.size) {
            if (offsets[index] < offsets[index - 1]) return false
        }
        val last = offsets.last()
        if (last > textLength) return false
        if (cached.complete) return last == textLength
        return last < textLength
    }

    /**
     * 缓存未覆盖锚点时，先从锚点所在段落起排前 20 页作为临时索引立即可读；
     * 后台的全量分页仍从 0 开始，覆盖当前锚点后再切回全量索引。临时索引不参与锚点计算。
     */
    private suspend fun startProbe(anchor: Int, generation: Int) {
        val currentPaginator = paginator ?: return
        val probeStart = probeStartOffset(anchor) ?: return
        if (probeStart == 0) return
        val chunk: PaginateChunk = withContext(dispatchers.default) {
            currentPaginator.paginateFrom(probeStart, INITIAL_PAGES)
        }
        if (generation != layoutGeneration) return
        val index = PageIndex.empty().append(chunk)
        if (index.pageCount == 0) return
        probeIndex = index
        probeComplete = chunk.complete
        usingFull = false
        currentPage = AnchorLocator.locatePage(index, anchor)
        publishContent(index, currentPage, pageCount = null, provisional = true)
    }

    private fun probeStartOffset(anchor: Int): Int? {
        if (anchor <= 0) return null
        val list = paragraphs
        if (list.isEmpty()) return null
        val paragraphIndex = ParagraphSplitter.firstIndexAtOrAfter(list, anchor)
        if (paragraphIndex >= list.size) return null
        return list[paragraphIndex].first
    }

    /** 在全量索引里定位到包含 anchor 的页；定位不是显式导航，不能改写稳定锚点。 */
    private fun locateInFull(anchor: Int) {
        val index = fullIndex
        if (index.pageCount == 0) return
        val page = AnchorLocator.locatePage(index, anchor)
        currentPage = page
        publishContent(index, page, if (fullComplete) index.pageCount else null, provisional = false)
    }

    /** 挂起跳转在全量索引覆盖目标偏移后执行；跳转属于显式导航，会更新锚点并清掉挂起状态。 */
    private fun executePendingJumpIfCovered(): Boolean {
        val target = pendingJumpOffset ?: return false
        if (fullIndex.pageCount == 0) return false
        if (!fullComplete && target >= fullIndex.lastBoundary()) return false
        val page = AnchorLocator.locatePage(fullIndex, target)
        currentPage = page
        anchorOffset = fullIndex.pageStart(page)
        pendingJumpOffset = null
        pendingNextPage = false
        usingFull = true
        probeIndex = null
        probeExtendJob?.cancel()
        publishContent(fullIndex, page, if (fullComplete) fullIndex.pageCount else null, provisional = false)
        persistAnchor()
        return true
    }

    private suspend fun runFullPagination(generation: Int, sessionKey: String) {
        val currentPaginator = paginator ?: return
        val self = currentCoroutineContext()
        var pagesSinceSave = 0
        var lastSaveAt = System.currentTimeMillis()

        while (self.isActive && generation == layoutGeneration && !fullComplete) {
            val textLength = textSource?.length ?: 0
            val start = if (fullIndex.pageCount == 0) 0 else fullIndex.lastBoundary()
            val chunk: PaginateChunk? = if (fullIndex.pageCount > 0 && start >= textLength) {
                null
            } else {
                withContext(dispatchers.default) {
                    currentPaginator.paginateFrom(start, BACKGROUND_PAGES)
                }
            }
            if (generation != layoutGeneration) return

            val pagesBefore = fullIndex.pageCount
            if (chunk != null) {
                fullIndex = fullIndex.append(chunk)
                fullComplete = chunk.complete
                pagesSinceSave += fullIndex.pageCount - pagesBefore
            } else {
                fullComplete = true
            }

            if (!usingFull) {
                val jump = pendingJumpOffset
                val jumpCovered = jump != null && (fullComplete || jump < fullIndex.lastBoundary())
                if (jumpCovered) {
                    usingFull = true
                    executePendingJumpIfCovered()
                } else if (anchorOffset < fullIndex.lastBoundary() || fullComplete) {
                    // 全量索引已覆盖稳定锚点：切回全量索引，锚点保持不变。
                    usingFull = true
                    probeIndex = null
                    probeExtendJob?.cancel()
                    locateInFull(anchorOffset)
                    persistAnchor()
                }
            } else {
                val jumped = executePendingJumpIfCovered()
                if (!jumped) {
                    if (!sessionPublished) {
                        // 没有临时索引可用时，等全量分页覆盖锚点后再首次上屏（超长首段深处或锚点在文末）。
                        if (fullComplete || sessionAnchor < fullIndex.lastBoundary()) {
                            locateInFull(sessionAnchor)
                        }
                    } else if (fullComplete) {
                        val page = currentPage.coerceIn(0, (fullIndex.pageCount - 1).coerceAtLeast(0))
                        currentPage = page
                        // 统一经 publishContent 发布，同步刷新当前页与相邻页内容。
                        publishContent(fullIndex, page, fullIndex.pageCount, provisional = false)
                    }
                }
            }

            if (pendingNextPage && pendingJumpOffset == null && usingFull && currentPage + 1 < fullIndex.pageCount) {
                pendingNextPage = false
                goToPage(currentPage + 1)
            }

            val now = System.currentTimeMillis()
            val shouldSave = fullComplete ||
                pagesSinceSave >= CACHE_SAVE_PAGE_INTERVAL ||
                now - lastSaveAt >= CACHE_SAVE_TIME_INTERVAL_MS
            if (shouldSave && fullIndex.pageCount > 0) {
                val snapshot = fullIndex.offsets()
                val completeSnapshot = fullComplete
                runCatching { pageCacheRepository.save(bookId, sessionKey, snapshot, completeSnapshot) }
                pagesSinceSave = 0
                lastSaveAt = now
            }
            yield()
        }
    }

    private fun flipPage(delta: Int) {
        // 挂起跳转期间用户手动翻页：取消该次挂起跳转。
        pendingJumpOffset = null
        val index = activeIndex() ?: return
        if (index.pageCount == 0) return
        val target = currentPage + delta
        if (target < 0) {
            _hints.tryEmit(if (usingFull) "已经是第一页" else "正在计算…")
            return
        }
        if (target >= index.pageCount) {
            if (usingFull) {
                if (fullComplete) {
                    _hints.tryEmit("已经是最后一页")
                } else {
                    pendingNextPage = true
                    _hints.tryEmit("正在计算下一页…")
                }
            } else if (probeComplete) {
                _hints.tryEmit("已经是最后一页")
            } else {
                extendProbeAndFlip()
            }
            return
        }
        goToPage(target)
    }

    /** 显式翻页：更新稳定锚点为新页首行偏移，清除搜索高亮并持久化。 */
    private fun goToPage(page: Int) {
        val index = activeIndex() ?: return
        if (index.pageCount == 0) return
        val safe = page.coerceIn(0, index.pageCount - 1)
        currentPage = safe
        anchorOffset = index.pageStart(safe)
        pendingNextPage = false
        if (_uiState.value.highlightRange != null) {
            _uiState.update { it.copy(highlightRange = null) }
        }
        publishContent(index, safe, if (usingFull && fullComplete) fullIndex.pageCount else null, provisional = !usingFull)
        persistAnchor()
    }

    private fun extendProbeAndFlip() {
        if (probeExtendJob?.isActive == true) return
        val generation = layoutGeneration
        val currentPaginator = paginator ?: return
        probeExtendJob = viewModelScope.launch {
            val index = probeIndex ?: return@launch
            val chunk = withContext(dispatchers.default) {
                currentPaginator.paginateFrom(index.lastBoundary(), PROBE_EXTEND_PAGES)
            }
            if (generation != layoutGeneration || usingFull) return@launch
            val updated = index.append(chunk)
            probeIndex = updated
            probeComplete = chunk.complete
            val target = currentPage + 1
            if (target < updated.pageCount) {
                // 临时索引内的向后翻也是显式导航，锚点更新为该临时页首。
                currentPage = target
                anchorOffset = updated.pageStart(target)
                if (_uiState.value.highlightRange != null) {
                    _uiState.update { it.copy(highlightRange = null) }
                }
                publishContent(updated, target, pageCount = null, provisional = true)
                persistAnchor()
            } else {
                _hints.tryEmit("已经是最后一页")
            }
        }
    }

    /**
     * 解码给定占位符偏移对应的图片（IO 调度器）；结果按偏移放进约 40MB 的字节 LRU。
     * 没有图片的书直接返回空 map，不产生额外开销；布局已切换时丢弃过期结果。
     */
    suspend fun loadPageImages(offsets: List<Int>): Map<Int, ImageBitmap> {
        if (offsets.isEmpty() || epubImages.isEmpty()) return emptyMap()
        val result = HashMap<Int, ImageBitmap>()
        val missing = ArrayList<Pair<Int, EpubImageRef>>()
        synchronized(imageCacheLock) {
            for (offset in offsets) {
                val ref = epubImages[offset] ?: continue
                val cached = imageCache[offset]
                if (cached != null) result[offset] = cached else missing.add(offset to ref)
            }
        }
        if (missing.isEmpty()) return result
        val file = book?.path?.let(::File) ?: return result
        val blocks = imageBlocks
        val generation = layoutGeneration
        val loaded = withContext(dispatchers.io) {
            val map = HashMap<Int, ImageBitmap>()
            runCatching {
                ZipFile(file).use { zip ->
                    for ((offset, ref) in missing) {
                        val block = blocks[offset] ?: continue
                        val bitmap = EpubLoader.decodeImage(zip, ref.entryName, block.width, block.height) ?: continue
                        map[offset] = bitmap.asImageBitmap()
                    }
                }
            }
            map
        }
        if (loaded.isEmpty() || generation != layoutGeneration) return result
        synchronized(imageCacheLock) {
            for ((offset, bitmap) in loaded) {
                putImageCacheLocked(offset, bitmap)
                result[offset] = bitmap
            }
        }
        return result
    }

    private fun clearImageCache() {
        synchronized(imageCacheLock) {
            imageCache.clear()
            imageCacheBytes = 0L
        }
    }

    private fun putImageCacheLocked(offset: Int, bitmap: ImageBitmap) {
        imageCache.remove(offset)?.let { imageCacheBytes -= imageBitmapBytes(it) }
        imageCache[offset] = bitmap
        imageCacheBytes += imageBitmapBytes(bitmap)
        val iterator = imageCache.entries.iterator()
        while (imageCacheBytes > IMAGE_CACHE_MAX_BYTES && imageCache.size > 1 && iterator.hasNext()) {
            val eldest = iterator.next()
            imageCacheBytes -= imageBitmapBytes(eldest.value)
            iterator.remove()
        }
        if (imageCacheBytes < 0L) imageCacheBytes = 0L
    }

    private fun imageBitmapBytes(bitmap: ImageBitmap): Long =
        bitmap.width.toLong() * bitmap.height.toLong() * 4L

    fun buildPageContent(page: Int): ReaderContent? = buildPageContent(activeIndex(), page)

    /** 用当前生效索引构建指定页（0 基）的渲染内容，不改变当前页；越界或索引/文本未就绪返回 null。 */
    private fun buildPageContent(index: PageIndex?, page: Int): ReaderContent? {
        if (index == null || index.pageCount == 0) return null
        if (page < 0 || page >= index.pageCount) return null
        val text = fullText ?: return null
        val layout = paragraphLayout ?: return null
        return ReaderContent(text, paragraphs, layout, index.pageRange(page))
    }

    private fun publishContent(index: PageIndex, page: Int, pageCount: Int?, provisional: Boolean) {
        if (index.pageCount == 0) return
        if (fullText == null || paragraphLayout == null) return
        val safe = page.coerceIn(0, index.pageCount - 1)
        currentPage = safe
        sessionPublished = true
        val current = buildPageContent(index, safe) ?: return
        val neighbors = neighborAvailability(safe, index.pageCount)
        val prev = if (neighbors.hasPrev) buildPageContent(index, safe - 1) else null
        val next = if (neighbors.hasNext) buildPageContent(index, safe + 1) else null
        _uiState.update { state ->
            state.copy(
                content = current,
                prevContent = prev,
                nextContent = next,
                currentPage = safe,
                pageCount = pageCount,
                provisional = provisional,
            )
        }
    }

    private fun currentPageStartAnchor(): Long {
        val index = activeIndex()
        val pageStart = if (index != null && index.pageCount > 0) index.pageStart(currentPage) else anchorOffset
        return pageStart.toLong().coerceAtLeast(0L)
    }

    /**
     * 异步持久化“当前页”首行偏移（不是稳定锚点）。所有写入经 anchorWriteMutex 串行；
     * 修改原文件期间直接跳过，且排队中的旧值在拿到锁后若已进入修改也会放弃，避免覆盖重映射后的新锚点。
     */
    private fun persistAnchor() {
        if (mutationInProgress) return
        val anchor = currentPageStartAnchor()
        viewModelScope.launch {
            anchorWriteMutex.withLock {
                if (mutationInProgress) return@withLock
                runCatching { bookRepository.updateAnchor(bookId, anchor) }
            }
        }
    }

    private class LoadedFile(
        val size: Long,
        val lastModified: Long,
        val text: String?,
        val epub: EpubDocument?,
        val imageSizes: Map<Int, Pair<Int, Int>?>,
    )

    companion object {
        const val INITIAL_PAGES = 20
        const val BACKGROUND_PAGES = 200
        const val PROBE_EXTEND_PAGES = 200
        const val CACHE_SAVE_PAGE_INTERVAL = 500
        const val CACHE_SAVE_TIME_INTERVAL_MS = 2_000L
        const val BOOKMARK_BEFORE_CHARS = 20
        const val BOOKMARK_AFTER_CHARS = 40
        const val ENCODING_PREVIEW_CHARS = 200
        const val IMAGE_CACHE_MAX_BYTES = 40L * 1024 * 1024
        val ENCODING_OPTIONS: List<String> = listOf("UTF-8", "GBK", "GB18030", "UTF-16LE", "UTF-16BE")
    }
}
