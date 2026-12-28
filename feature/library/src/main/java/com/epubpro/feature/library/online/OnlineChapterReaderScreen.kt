package com.epubpro.feature.library.online

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.epubpro.core.designsystem.R
import com.epubpro.core.designsystem.components.epubProFilterChipColors
import com.epubpro.core.reader.filter.ReplaceTextBottomSheet
import com.epubpro.core.reader.tts.ListeningBook
import com.epubpro.core.reader.tts.ListeningPanelState
import com.epubpro.core.reader.tts.ListeningStart
import com.epubpro.core.reader.tts.TtsTextParser
import com.epubpro.domain.model.FontPreset
import com.epubpro.domain.model.OnlineBookId
import com.epubpro.domain.model.ParagraphBounds
import com.epubpro.domain.model.ReaderParagraphSegmenter
import com.epubpro.domain.model.ReaderSettings
import com.epubpro.domain.model.ReadingParagraphAnchor
import com.epubpro.domain.model.ReadingParagraphAnchorCalculator
import com.epubpro.domain.model.TextAlignment
import com.epubpro.domain.model.TtsPlayerState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

/**
 * Màn hình đọc chương truyện online, tự động khôi phục vị trí cuộn đã lưu và đẩy tiến độ đọc
 * khi người dùng cuộn hoặc rời khỏi màn hình.
 *
 * @param onNavigateBack Callback quay lại màn hình chi tiết truyện.
 * @param onOpenChapter Callback mở chương khác của cùng truyện, kèm cờ giữ màn nghe đang mở hay không.
 * @param onOpenBookBible Callback mở hồ sơ Book Bible tại chương hiện tại.
 * @param listeningPanel Cầu nối tới phần nghe (nút nghe và màn nghe toàn màn hình); `null` nếu không hỗ trợ nghe.
 * @param listeningMiniBar Thanh nghe thu nhỏ đặt ở đáy màn hình.
 * @param viewModel ViewModel quản lý nội dung và tiến độ đọc chương online.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnlineChapterReaderScreen(
    onNavigateBack: () -> Unit,
    onOpenChapter: (novelId: String, chapterNumber: Int, openTtsPlayer: Boolean) -> Unit,
    onOpenBookBible: (novelId: String, chapterNumber: Int) -> Unit = { _, _ -> },
    listeningPanel: ListeningPanelState? = null,
    listeningMiniBar: @Composable () -> Unit = {},
    viewModel: OnlineChapterReaderViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val settings by viewModel.readerSettings.collectAsStateWithLifecycle()
    val listeningSession by viewModel.listeningSession.collectAsStateWithLifecycle()
    val scrollState = rememberScrollState()
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()
    var showMenu by remember { mutableStateOf(false) }
    var wordToRead by rememberSaveable { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    var restoredInitialScroll by remember(uiState.novelId, uiState.chapterIndex) { mutableStateOf(false) }
    val density = LocalDensity.current
    val contentTopPaddingPx = with(density) { CONTENT_VERTICAL_PADDING.toPx() }
    val readingLineOffsetPx = with(density) { READING_LINE_OFFSET.toPx() }
    val autoScrollTopOffsetPx = with(density) { LISTENING_AUTO_SCROLL_TOP_OFFSET.toPx() }
    val blocks = remember(uiState.content) { ReaderParagraphSegmenter.splitBlocks(uiState.content) }
    val paragraphLayout = remember(blocks) {
        ParagraphLayoutTracker(paragraphCount = blocks.count { it.paragraphIndex != null })
    }

    val listeningBook = remember(
        uiState.novelId,
        uiState.novelTitle,
        uiState.novelAuthor,
        uiState.coverUrl,
        uiState.chapterTitles
    ) {
        ListeningBook(
            id = OnlineBookId.of(uiState.novelId),
            title = uiState.novelTitle,
            author = uiState.novelAuthor,
            coverPath = uiState.coverUrl,
            chapterTitles = uiState.chapterTitles
        )
    }
    val fallbackChapterTitle = stringResource(R.string.online_chapter_format, uiState.chapterIndex)
    val currentAnchor: () -> ReadingParagraphAnchor = {
        paragraphLayout.measuredBounds(contentTopPaddingPx)?.let { bounds ->
            ReadingParagraphAnchorCalculator.computeAnchor(
                readingLine = scrollState.value + readingLineOffsetPx,
                bounds = bounds
            )
        } ?: ReadingParagraphAnchor.START
    }
    val startListeningCurrentChapter: () -> Unit = {
        if (listeningPanel != null && !uiState.isLoading && uiState.content.isNotBlank() && uiState.supportsParagraphAnchor) {
            val anchor = currentAnchor()
            val contentSnapshot = uiState.content
            val chapterIdx = uiState.chapterIndex - 1
            val chapterTitle = uiState.chapterTitle?.takeIf { it.isNotBlank() } ?: fallbackChapterTitle
            coroutineScope.launch {
                val chunks = withContext(Dispatchers.Default) {
                    TtsTextParser.parsePlainTextToChunks(contentSnapshot)
                }
                listeningPanel.listenFrom(
                    ListeningStart(
                        chapterIndex = chapterIdx,
                        chapterTitle = chapterTitle,
                        chunks = chunks,
                        paragraphIndex = anchor.index,
                        paragraphFraction = anchor.offset
                    )
                )
            }
        }
    }
    val latestStartListening by rememberUpdatedState(startListeningCurrentChapter)
    SideEffect { listeningPanel?.updateBook(listeningBook) }
    DisposableEffect(listeningPanel) {
        if (listeningPanel != null) {
            listeningPanel.onRequestStartCurrentChapter = { latestStartListening() }
        }
        onDispose {
            listeningPanel?.onRequestStartCurrentChapter = null
        }
    }

    val activeChunk = remember(listeningSession, uiState.chapterIndex, uiState.version) {
        if (!uiState.supportsParagraphAnchor) return@remember null
        when (val state = listeningSession?.playerState) {
            is TtsPlayerState.Preparing -> state.takeIf { it.chapterIndex == uiState.chapterIndex - 1 }?.currentChunk
            is TtsPlayerState.Playing -> state.takeIf { it.chapterIndex == uiState.chapterIndex - 1 }?.currentChunk
            is TtsPlayerState.Paused -> state.takeIf { it.chapterIndex == uiState.chapterIndex - 1 }?.currentChunk
            else -> null
        }
    }
    val activeParagraphIndex = activeChunk?.paragraphIndex
    val currentListeningChapter = remember(listeningSession) {
        when (val state = listeningSession?.playerState) {
            is TtsPlayerState.Preparing -> state.chapterIndex
            is TtsPlayerState.Playing -> state.chapterIndex
            is TtsPlayerState.Paused -> state.chapterIndex
            else -> null
        }
    }

    // Chỉ tự chuyển màn theo giọng đọc khi chương đổi từ đúng chương đang xem hoặc màn nghe toàn màn hình đang mở.
    var lastObservedListeningChapter by remember(uiState.novelId, uiState.chapterIndex) {
        mutableStateOf<Int?>(null)
    }
    LaunchedEffect(currentListeningChapter, listeningPanel?.isPlayerOpen) {
        val target = currentListeningChapter ?: return@LaunchedEffect
        val previous = lastObservedListeningChapter
        lastObservedListeningChapter = target
        val targetNumber = target + 1
        if (targetNumber == uiState.chapterIndex) return@LaunchedEffect
        val wasListeningThisChapter = previous == uiState.chapterIndex - 1
        if (wasListeningThisChapter || listeningPanel?.isPlayerOpen == true) {
            viewModel.leaveForListeningChapter()
            onOpenChapter(uiState.novelId, targetNumber, listeningPanel?.isPlayerOpen == true)
        }
    }

    // Cờ tránh coi thao tác tự cuộn theo giọng đọc là người dùng tự cuộn (không ghi đè nguồn TTS_PLAYBACK).
    var isProgrammaticScroll by remember { mutableStateOf(false) }

    // Tự cuộn nhẹ tới đoạn đang đọc khi giọng đọc đang phát trên chương này.
    LaunchedEffect(activeParagraphIndex, listeningSession?.isSpeaking, scrollState.maxValue) {
        val paragraph = activeParagraphIndex ?: return@LaunchedEffect
        if (listeningSession?.isSpeaking != true || scrollState.maxValue <= 0) return@LaunchedEffect
        val bounds = paragraphLayout.measuredBounds(contentTopPaddingPx) ?: return@LaunchedEffect
        val target = bounds.getOrNull(paragraph) ?: return@LaunchedEffect
        restoredInitialScroll = true
        val desiredScroll = (target.top - autoScrollTopOffsetPx).toInt().coerceIn(0, scrollState.maxValue)
        if (abs(scrollState.value - desiredScroll) > AUTO_SCROLL_TOLERANCE_PX) {
            isProgrammaticScroll = true
            try {
                scrollState.animateScrollTo(desiredScroll)
            } finally {
                isProgrammaticScroll = false
            }
        }
    }

    val textStyle = readingTextStyle(settings)
    // Đoạn đang đọc lúc bấm đổi cỡ chữ, để chữ dài ra hay ngắn lại vẫn đứng đúng chỗ.
    var anchorBeforeResize by remember { mutableStateOf<ReadingParagraphAnchor?>(null) }
    LaunchedEffect(settings.fontSizeSp) {
        val anchor = anchorBeforeResize ?: return@LaunchedEffect
        // Chờ cỡ chữ mới được đo xong mới tính lại chỗ cuộn.
        repeat(2) { withFrameNanos { } }
        paragraphLayout.measuredBounds(contentTopPaddingPx)
            ?.let { ReadingParagraphAnchorCalculator.resolveScrollTarget(anchor, it, readingLineOffsetPx) }
            ?.let { scrollState.scrollTo(it.toInt().coerceIn(0, scrollState.maxValue)) }
        anchorBeforeResize = null
    }

    // Flush tiến độ ngay khi app vào nền hoặc người dùng thoát màn hình đọc
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) viewModel.onReaderShown()
            if (event == Lifecycle.Event.ON_STOP) {
                viewModel.flushProgress()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.flushProgress()
        }
    }

    // Khôi phục vị trí đọc đã lưu: ưu tiên mốc đoạn (đúng trên mọi thiết bị/cỡ chữ),
    // sau đó tới scrollTop pixel, cuối cùng ước lượng theo tỷ lệ %
    LaunchedEffect(
        uiState.isLoading,
        uiState.initialParagraphAnchor,
        uiState.initialScrollTop,
        uiState.initialScrollProgress,
        scrollState.maxValue
    ) {
        val anchor = uiState.initialParagraphAnchor?.takeIf { uiState.supportsParagraphAnchor }
        val hasTarget = anchor != null || uiState.initialScrollTop > 0 || uiState.initialScrollProgress > 0f
        if (!uiState.isLoading && !restoredInitialScroll && hasTarget && scrollState.maxValue > 0) {
            val anchorTarget = anchor?.let {
                paragraphLayout.measuredBounds(contentTopPaddingPx)?.let { bounds ->
                    ReadingParagraphAnchorCalculator.resolveScrollTarget(it, bounds, readingLineOffsetPx)
                }
            }
            val targetPx = when {
                anchorTarget != null -> anchorTarget.toInt()
                uiState.initialScrollTop > 0 -> uiState.initialScrollTop
                else -> (scrollState.maxValue * uiState.initialScrollProgress).toInt()
            }.coerceIn(0, scrollState.maxValue)
            scrollState.scrollTo(targetPx)
            restoredInitialScroll = true
        }
    }

    // Theo dõi cả vị trí pixel scrollTop lẫn tỷ lệ cuộn trong chương và chuyển về ViewModel lưu/đồng bộ
    LaunchedEffect(scrollState, uiState.isLoading) {
        if (uiState.isLoading) return@LaunchedEffect
        snapshotFlow {
            val max = scrollState.maxValue
            val current = scrollState.value
            val ratio = if (max <= 0) 0f else (current.toFloat() / max.toFloat()).coerceIn(0f, 1f)
            current to ratio
        }
            .filter { scrollState.maxValue > 0 && !isProgrammaticScroll }
            .distinctUntilChanged()
            .collect { (scrollTopPx, ratio) ->
                // Dòng đọc nằm ngay dưới thanh trên cùng + 8dp, giống web (56 + 8px)
                val anchor = paragraphLayout.measuredBounds(contentTopPaddingPx)?.let { bounds ->
                    ReadingParagraphAnchorCalculator.computeAnchor(
                        readingLine = scrollTopPx + readingLineOffsetPx,
                        bounds = bounds
                    )
                }
                viewModel.onScrollChanged(scrollTopPx, ratio, anchor)
            }
    }

    Scaffold(
        bottomBar = listeningMiniBar,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = uiState.chapterTitle
                            ?: stringResource(R.string.online_chapter_format, uiState.chapterIndex),
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleMedium
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back)
                        )
                    }
                },
                actions = {
                    if (listeningPanel != null) {
                        val isListeningThisChapter = listeningSession != null && (
                            currentListeningChapter == uiState.chapterIndex - 1 ||
                                listeningSession?.playerState is TtsPlayerState.Loading ||
                                listeningSession?.playerState is TtsPlayerState.Error
                            )
                        val canStartListening = !uiState.isLoading &&
                            uiState.content.isNotBlank() &&
                            uiState.supportsParagraphAnchor
                        IconButton(
                            enabled = isListeningThisChapter || canStartListening,
                            onClick = {
                                if (isListeningThisChapter) {
                                    listeningPanel.isPlayerOpen = true
                                } else {
                                    startListeningCurrentChapter()
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.Headphones,
                                contentDescription = stringResource(R.string.reader_tts),
                                tint = if (isListeningThisChapter) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    LocalContentColor.current
                                }
                            )
                        }
                    }

                    if (uiState.supportsOriginalVersion) {
                        FilterChip(
                            selected = uiState.version == "translated",
                            onClick = { viewModel.toggleVersion() },
                            leadingIcon = {
                                Icon(
                                    Icons.Default.Translate,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = {
                                Text(
                                    if (uiState.version == "translated") {
                                        stringResource(R.string.online_novel_version_vietnamese)
                                    } else {
                                        stringResource(R.string.online_novel_version_original_btn)
                                    },
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.padding(end = 4.dp),
                            colors = epubProFilterChipColors()
                        )
                    }

                    Box {
                        IconButton(onClick = { showMenu = true }) {
                            Icon(
                                Icons.Default.MoreVert,
                                contentDescription = stringResource(R.string.reader_more_options)
                            )
                        }
                        DropdownMenu(
                            expanded = showMenu,
                            onDismissRequest = { showMenu = false }
                        ) {
                            FontSizeMenuRow(
                                fontSizeSp = settings.fontSizeSp,
                                onChange = { delta ->
                                    anchorBeforeResize = anchorBeforeResize
                                        ?: paragraphLayout.measuredBounds(contentTopPaddingPx)?.let { bounds ->
                                            ReadingParagraphAnchorCalculator.computeAnchor(
                                                readingLine = scrollState.value + readingLineOffsetPx,
                                                bounds = bounds
                                            )
                                        }
                                    viewModel.changeFontSize(delta)
                                }
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.book_bible_menu_action)) },
                                leadingIcon = {
                                    Icon(
                                        Icons.Outlined.AutoStories,
                                        contentDescription = null
                                    )
                                },
                                onClick = {
                                    showMenu = false
                                    onOpenBookBible(uiState.novelId, uiState.chapterIndex)
                                }
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { paddingValues ->
        when {
            uiState.isLoading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
            }
            uiState.errorRes != null -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(24.dp)
                    ) {
                        Text(
                            text = stringResource(uiState.errorRes ?: R.string.online_chapter_load_error),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(onClick = { viewModel.loadContent(uiState.version) }) {
                            Text(stringResource(R.string.online_library_retry))
                        }
                    }
                }
            }
            else -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                        .verticalScroll(scrollState)
                        .padding(
                            start = settings.marginLeftDp.dp,
                            end = settings.marginRightDp.dp,
                            top = CONTENT_VERTICAL_PADDING,
                            bottom = CONTENT_VERTICAL_PADDING
                        )
                ) {
                    val paragraphHighlightColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
                    val sentenceHighlightColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
                    val activeSentenceText = activeChunk?.text
                    ReadingSelection(
                        isEnabled = uiState.supportsParagraphAnchor,
                        onEditReading = { wordToRead = it }
                    ) {
                        // Cột này phải là phần tử đầu tiên: vị trí từng đoạn được đo so với nó.
                        Column {
                            blocks.forEach { block ->
                                // Mỗi khối là một đoạn theo cách đếm của web; dòng đơn bên trong vẫn hiển thị tách dòng
                                val paragraphIndex = block.paragraphIndex
                                val isActiveParagraph = paragraphIndex != null && paragraphIndex == activeParagraphIndex
                                val blockModifier = if (paragraphIndex != null) {
                                    Modifier
                                        .onPlaced { coordinates ->
                                            paragraphLayout.record(
                                                index = paragraphIndex,
                                                top = coordinates.positionInParent().y,
                                                height = coordinates.size.height.toFloat()
                                            )
                                        }
                                        .then(
                                            if (isActiveParagraph) {
                                                Modifier.drawBehind {
                                                    val padX = HIGHLIGHT_HORIZONTAL_PADDING.toPx()
                                                    val padY = HIGHLIGHT_VERTICAL_PADDING.toPx()
                                                    val radius = HIGHLIGHT_CORNER_RADIUS.toPx()
                                                    drawRoundRect(
                                                        color = paragraphHighlightColor,
                                                        topLeft = Offset(-padX, -padY),
                                                        size = Size(size.width + padX * 2f, size.height + padY * 2f),
                                                        cornerRadius = CornerRadius(radius, radius)
                                                    )
                                                }
                                            } else {
                                                Modifier
                                            }
                                        )
                                } else {
                                    Modifier
                                }
                                Column(modifier = blockModifier) {
                                    val lines = block.text.split("\n").filter { it.isNotBlank() }
                                    lines.forEachIndexed { lineIndex, line ->
                                        if (lineIndex > 0) {
                                            Spacer(modifier = Modifier.height(settings.paragraphSpacingDp.dp))
                                        }
                                        val trimmedLine = line.trim()
                                        if (isActiveParagraph && !activeSentenceText.isNullOrBlank()) {
                                            val annotated = remember(trimmedLine, activeSentenceText, sentenceHighlightColor) {
                                                highlightSentenceInLine(
                                                    line = trimmedLine,
                                                    activeSentence = activeSentenceText,
                                                    highlightColor = sentenceHighlightColor
                                                )
                                            }
                                            Text(
                                                text = annotated,
                                                style = textStyle,
                                                color = MaterialTheme.colorScheme.onBackground,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        } else {
                                            Text(
                                                text = trimmedLine,
                                                style = textStyle,
                                                color = MaterialTheme.colorScheme.onBackground,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.height(settings.paragraphSpacingDp.dp))
                            }
                        }
                    }
                    ChapterEndNavigation(
                        hasPrevious = uiState.hasPreviousChapter,
                        hasNext = uiState.hasNextChapter,
                        onNavigate = { offset ->
                            viewModel.leaveForAdjacentChapter(offset)?.let {
                                onOpenChapter(uiState.novelId, it, false)
                            }
                        }
                    )
                }
            }
        }
    }

    wordToRead?.let { word ->
        ReplaceTextBottomSheet(
            initialPattern = word,
            isPronunciationOnly = true,
            onDismiss = {
                listeningPanel?.readingTrial?.end()
                wordToRead = null
            },
            onListen = { reading -> listeningPanel?.readingTrial?.listen(reading) },
            findSample = { pattern -> viewModel.findReadingSample(pattern, currentAnchor()) },
            onListenSample = { sample, pattern, reading, isBookOnly ->
                listeningPanel?.readingTrial?.listen(sample, viewModel.rulesWithReading(pattern, reading, isBookOnly))
            },
            findExisting = { pattern, _, _, isBookOnly -> viewModel.existingReading(pattern, isBookOnly) },
            onSaveRule = { pattern, reading, _, _, isBookOnly ->
                viewModel.saveReading(pattern, reading, isBookOnly)
                Toast.makeText(context, R.string.replace_text_saved_toast, Toast.LENGTH_SHORT).show()
            }
        )
    }
}

/** Khoảng đệm trên/dưới của cột nội dung chương. */
private val CONTENT_VERTICAL_PADDING = 16.dp

/** Khoảng cách từ mép dưới thanh trên cùng tới dòng đọc, giống web Reader (8px). */
private val READING_LINE_OFFSET = 8.dp

/** Khoảng cách từ đỉnh vùng cuộn tới đoạn đang đọc khi tự cuộn theo giọng đọc. */
private val LISTENING_AUTO_SCROLL_TOP_OFFSET = 96.dp

/** Ngưỡng lệch tối thiểu (px) để tự cuộn theo đoạn đang đọc, tránh giật nhẹ không cần thiết. */
private const val AUTO_SCROLL_TOLERANCE_PX = 24

private val HIGHLIGHT_HORIZONTAL_PADDING = 8.dp
private val HIGHLIGHT_VERTICAL_PADDING = 4.dp
private val HIGHLIGHT_CORNER_RADIUS = 10.dp

/**
 * Tô nền câu đang đọc bên trong một dòng của đoạn đang phát.
 *
 * @param line Một dòng văn bản đã cắt khoảng trắng hai đầu.
 * @param activeSentence Câu đang phát từ dịch vụ đọc.
 * @param highlightColor Màu nền tô câu.
 * @return Chuỗi có gắn màu nền ở đoạn khớp, hoặc giữ nguyên nếu câu không nằm trong dòng này.
 */
internal fun highlightSentenceInLine(
    line: String,
    activeSentence: String,
    highlightColor: Color
): AnnotatedString {
    val start = line.indexOf(activeSentence)
    if (start >= 0) {
        return buildAnnotatedString {
            append(line)
            addStyle(SpanStyle(background = highlightColor), start, start + activeSentence.length)
        }
    }
    if (line.isNotEmpty() && activeSentence.contains(line)) {
        return buildAnnotatedString {
            append(line)
            addStyle(SpanStyle(background = highlightColor), 0, line.length)
        }
    }
    return AnnotatedString(line)
}

/**
 * Kiểu chữ của nội dung chương theo cài đặt đọc chung với Reader EPUB.
 *
 * @param settings Cài đặt đọc hiện tại.
 * @return Kiểu chữ áp cho từng đoạn.
 */
@Composable
private fun readingTextStyle(settings: ReaderSettings): TextStyle = MaterialTheme.typography.bodyLarge.copy(
    fontFamily = when (settings.fontFamily) {
        FontPreset.SANS_SERIF.fontFamily -> FontFamily.SansSerif
        FontPreset.MONOSPACE.fontFamily -> FontFamily.Monospace
        else -> FontFamily.Serif
    },
    fontSize = settings.fontSizeSp.sp,
    lineHeight = (settings.fontSizeSp * settings.lineHeightRatio).sp,
    letterSpacing = 0.sp,
    textAlign = if (settings.textAlignment == TextAlignment.JUSTIFY) TextAlign.Justify else TextAlign.Start,
    textIndent = with(LocalDensity.current) { TextIndent(firstLine = settings.firstLineIndentDp.dp.toSp()) }
)

/**
 * Dòng chỉnh cỡ chữ trong menu, giữ menu mở để bấm nhiều lần.
 *
 * @param fontSizeSp Cỡ chữ hiện tại.
 * @param onChange Gọi với số sp cần cộng thêm.
 */
@Composable
private fun FontSizeMenuRow(fontSizeSp: Float, onChange: (deltaSp: Float) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(start = 12.dp, end = 4.dp)
    ) {
        Text(
            text = stringResource(R.string.reading_defaults_font_size),
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(end = 12.dp)
        )
        IconButton(
            onClick = { onChange(-FONT_SIZE_STEP_SP) },
            enabled = fontSizeSp > OnlineChapterReaderViewModel.MIN_FONT_SIZE_SP
        ) {
            Icon(Icons.Default.Remove, contentDescription = stringResource(R.string.reader_font_size_decrease))
        }
        Text(
            text = if (fontSizeSp % 1f == 0f) fontSizeSp.toInt().toString() else fontSizeSp.toString(),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(min = 36.dp)
        )
        IconButton(
            onClick = { onChange(FONT_SIZE_STEP_SP) },
            enabled = fontSizeSp < OnlineChapterReaderViewModel.MAX_FONT_SIZE_SP
        ) {
            Icon(Icons.Default.Add, contentDescription = stringResource(R.string.reader_font_size_increase))
        }
    }
}

/**
 * Nút chuyển chương ở cuối nội dung, để đọc liền mạch mà không phải quay về danh sách.
 *
 * @param hasPrevious Có chương trước.
 * @param hasNext Có chương sau; không có thì báo đã đọc tới chương mới nhất.
 * @param onNavigate Gọi với `1` để sang chương sau, `-1` để về chương trước.
 */
@Composable
private fun ChapterEndNavigation(hasPrevious: Boolean, hasNext: Boolean, onNavigate: (offset: Int) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 16.dp, bottom = 24.dp)
    ) {
        if (!hasNext) {
            Text(
                text = stringResource(R.string.online_chapter_is_latest),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (hasPrevious) {
                OutlinedButton(
                    onClick = { onNavigate(-1) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                ) {
                    Text(stringResource(R.string.reader_prev_chapter))
                }
            }
            if (hasNext) {
                Button(
                    onClick = { onNavigate(1) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                ) {
                    Text(stringResource(R.string.reader_next_chapter))
                }
            }
        }
    }
}

/** Mỗi lần bấm tăng hoặc giảm chừng này sp. */
private const val FONT_SIZE_STEP_SP = 1f

/**
 * Lưu vị trí đo được của từng đoạn trong cột nội dung để tính/khôi phục mốc đoạn.
 *
 * Không phải snapshot state: chỉ được đọc lúc tính mốc (sau khi layout xong), không gây recomposition.
 *
 * @param paragraphCount Số đoạn được tính mốc trong chương.
 */
private class ParagraphLayoutTracker(paragraphCount: Int) {
    private val tops = FloatArray(paragraphCount) { Float.NaN }
    private val heights = FloatArray(paragraphCount) { Float.NaN }

    /**
     * Ghi nhận vị trí một đoạn sau khi layout.
     *
     * @param index Chỉ số đoạn.
     * @param top Cạnh trên của đoạn so với cột nội dung (đã trừ padding).
     * @param height Chiều cao đoạn.
     */
    fun record(index: Int, top: Float, height: Float) {
        if (index !in tops.indices) return
        tops[index] = top
        heights[index] = height
    }

    /**
     * Trả về vị trí các đoạn trong hệ toạ độ cuộn.
     *
     * @param contentTopPaddingPx Padding trên của cột nội dung, cộng vào cạnh trên mỗi đoạn.
     * @return Danh sách vị trí đoạn, hoặc `null` nếu chương không có đoạn hay còn đoạn chưa đo được.
     */
    fun measuredBounds(contentTopPaddingPx: Float): List<ParagraphBounds>? {
        if (tops.isEmpty() || tops.any { it.isNaN() }) return null
        return tops.indices.map { i -> ParagraphBounds(top = tops[i] + contentTopPaddingPx, height = heights[i]) }
    }
}
