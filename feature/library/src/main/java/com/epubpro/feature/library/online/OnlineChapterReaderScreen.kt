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

    // Khôi phục vị trí cuộn đã lưu (ưu tiên scrollTop chính xác từ backend/local, fallback theo tỷ lệ %)
    LaunchedEffect(uiState.isLoading, uiState.initialScrollTop, uiState.initialScrollProgress, scrollState.maxValue) {
        val hasTarget = uiState.initialScrollTop > 0 || uiState.initialScrollProgress > 0f
        if (!uiState.isLoading && !restoredInitialScroll && hasTarget && scrollState.maxValue > 0) {
            val targetPx = if (uiState.initialScrollTop > 0) {
                uiState.initialScrollTop.coerceIn(0, scrollState.maxValue)
            } else {
                (scrollState.maxValue * uiState.initialScrollProgress).toInt()
                    .coerceIn(0, scrollState.maxValue)
            }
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
                viewModel.onScrollChanged(scrollTopPx, ratio)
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
                            modifier = Modifier.padding(end = 4.dp)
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
                val paragraphs = remember(uiState.content) {
                    uiState.content.split("\n\n", "\n").filter { it.isNotBlank() }
                }
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                        .verticalScroll(scrollState)
                        .padding(horizontal = 20.dp, vertical = 16.dp)
                ) {
                    paragraphs.forEach { paragraph ->
                        Text(
                            text = paragraph.trim(),
                            style = MaterialTheme.typography.bodyLarge,
                            fontSize = 17.sp,
                            lineHeight = 28.sp,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                    }
                }
            }
        }
    }
}
