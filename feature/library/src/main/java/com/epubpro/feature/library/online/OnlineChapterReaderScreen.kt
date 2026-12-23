package com.epubpro.feature.library.online

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.epubpro.core.designsystem.R
import com.epubpro.core.designsystem.components.epubProFilterChipColors
import com.epubpro.domain.model.ParagraphBounds
import com.epubpro.domain.model.ReaderParagraphSegmenter
import com.epubpro.domain.model.ReadingParagraphAnchorCalculator
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

/**
 * Màn hình đọc chương truyện online, tự động khôi phục vị trí cuộn đã lưu và đẩy tiến độ đọc
 * khi người dùng cuộn hoặc rời khỏi màn hình.
 *
 * @param onNavigateBack Callback quay lại màn hình chi tiết truyện.
 * @param onOpenBookBible Callback mở hồ sơ Book Bible tại chương hiện tại.
 * @param viewModel ViewModel quản lý nội dung và tiến độ đọc chương online.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnlineChapterReaderScreen(
    onNavigateBack: () -> Unit,
    onOpenBookBible: (novelId: String, chapterNumber: Int) -> Unit = { _, _ -> },
    viewModel: OnlineChapterReaderViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val scrollState = rememberScrollState()
    val lifecycleOwner = LocalLifecycleOwner.current
    var showMenu by remember { mutableStateOf(false) }
    var restoredInitialScroll by remember(uiState.novelId, uiState.chapterIndex) { mutableStateOf(false) }
    val density = LocalDensity.current
    val contentTopPaddingPx = with(density) { CONTENT_VERTICAL_PADDING.toPx() }
    val readingLineOffsetPx = with(density) { READING_LINE_OFFSET.toPx() }
    val blocks = remember(uiState.content) { ReaderParagraphSegmenter.splitBlocks(uiState.content) }
    val paragraphLayout = remember(blocks) {
        ParagraphLayoutTracker(paragraphCount = blocks.count { it.paragraphIndex != null })
    }

    // Flush tiến độ ngay khi app vào nền hoặc người dùng thoát màn hình đọc
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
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
            .filter { scrollState.maxValue > 0 }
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
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.online_chapter_format, uiState.chapterIndex),
                        fontWeight = FontWeight.Bold,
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
                                contentDescription = stringResource(R.string.book_bible_menu_action)
                            )
                        }
                        DropdownMenu(
                            expanded = showMenu,
                            onDismissRequest = { showMenu = false }
                        ) {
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
            uiState.errorMessage != null -> {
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
                            text = uiState.errorMessage ?: stringResource(R.string.online_chapter_load_error),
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
                        .padding(horizontal = 20.dp, vertical = CONTENT_VERTICAL_PADDING)
                ) {
                    blocks.forEach { block ->
                        // Mỗi khối là một đoạn theo cách đếm của web; dòng đơn bên trong vẫn hiển thị tách dòng
                        val paragraphIndex = block.paragraphIndex
                        val blockModifier = if (paragraphIndex != null) {
                            Modifier.onPlaced { coordinates ->
                                paragraphLayout.record(
                                    index = paragraphIndex,
                                    top = coordinates.positionInParent().y,
                                    height = coordinates.size.height.toFloat()
                                )
                            }
                        } else {
                            Modifier
                        }
                        Column(modifier = blockModifier) {
                            val lines = block.text.split("\n").filter { it.isNotBlank() }
                            lines.forEachIndexed { lineIndex, line ->
                                if (lineIndex > 0) {
                                    Spacer(modifier = Modifier.height(PARAGRAPH_SPACING))
                                }
                                Text(
                                    text = line.trim(),
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontSize = 17.sp,
                                    lineHeight = 28.sp,
                                    color = MaterialTheme.colorScheme.onBackground
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(PARAGRAPH_SPACING))
                    }
                }
            }
        }
    }
}

/** Khoảng đệm trên/dưới của cột nội dung chương. */
private val CONTENT_VERTICAL_PADDING = 16.dp

/** Khoảng cách giữa các dòng/đoạn văn. */
private val PARAGRAPH_SPACING = 14.dp

/** Khoảng cách từ mép dưới thanh trên cùng tới dòng đọc, giống web Reader (8px). */
private val READING_LINE_OFFSET = 8.dp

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
