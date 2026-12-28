package com.epubpro.feature.library.online

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.epubpro.core.designsystem.R
import com.epubpro.domain.model.OnlineChapterSummary
import com.epubpro.domain.model.OnlineNovelDetail
import com.epubpro.domain.repository.OfflineChapters

/**
 * Màn chi tiết truyện online: thông tin, tải về, mở bản đã tải và danh sách chương.
 *
 * @param onNavigateBack Gọi khi quay lại.
 * @param onReadChapter Gọi khi đọc online một chương.
 * @param onOpenDownloadedBook Gọi khi mở bản đã tải trong Tủ Sách, kèm ID sách.
 * @param viewModel ViewModel của màn.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnlineNovelDetailScreen(
    onNavigateBack: () -> Unit,
    onReadChapter: (novelId: String, chapterIndex: Int) -> Unit,
    onOpenDownloadedBook: (bookId: String) -> Unit,
    viewModel: OnlineNovelDetailViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val offlineChapters by viewModel.offlineChapters.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    var pendingForceUpdate by remember { mutableStateOf(false) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        viewModel.downloadFullEpub(forceUpdate = pendingForceUpdate)
        pendingForceUpdate = false
    }

    val onDownloadClick: (Boolean) -> Unit = { forceUpdate ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingForceUpdate = forceUpdate
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.downloadFullEpub(forceUpdate = forceUpdate)
        }
    }

    LaunchedEffect(uiState.userMessage) {
        uiState.userMessage?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.clearMessages()
        }
    }

    // Chưa tải được truyện thì câu lỗi nằm giữa màn, không đưa lên snackbar rồi xóa mất lý do.
    val hasDetail = uiState.novelDetail != null
    LaunchedEffect(uiState.errorMessage, hasDetail) {
        uiState.errorMessage?.takeIf { hasDetail }?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.clearMessages()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(R.string.online_novel_detail_title),
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                actions = {
                    IconButton(onClick = { viewModel.loadDetail(forceSync = true) }) {
                        Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.online_library_retry))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { paddingValues ->
        when {
            uiState.isLoading && uiState.novelDetail == null -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
            }
            uiState.novelDetail != null -> {
                val detail = uiState.novelDetail!!
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                    contentPadding = PaddingValues(bottom = 32.dp)
                ) {
                    // Header Section
                    item {
                        NovelDetailHeader(
                            detail = detail,
                            isDownloaded = uiState.downloadedBookId != null,
                            downloadPercent = uiState.downloadPercent,
                            lastReadChapterNumber = uiState.lastReadChapterNumber,
                            onContinueReadingClick = { chapter ->
                                onReadChapter(detail.novelId, chapter)
                            },
                            onOpenDownloadedClick = { uiState.downloadedBookId?.let(onOpenDownloadedBook) },
                            onDownloadClick = { onDownloadClick(false) },
                            onUpdateClick = { onDownloadClick(true) },
                            offlineChapters = offlineChapters,
                            onChooseOfflineCount = viewModel::setOfflineChapterCount
                        )
                    }

                    // Chapters Section Header
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.AutoMirrored.Outlined.MenuBook,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.online_novel_chapters, detail.chapters.size),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    // Chapters List
                    items(detail.chapters, key = { it.chapterIndex }) { chapter ->
                        ChapterListItem(
                            chapter = chapter,
                            isTranslating = uiState.translatingChapterIndex == chapter.chapterIndex,
                            onReadClick = { onReadChapter(detail.novelId, chapter.chapterIndex) },
                            onTranslateClick = { viewModel.translateChapter(chapter.chapterIndex) }
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                        )
                    }
                }
            }
            else -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(uiState.errorMessage ?: stringResource(R.string.online_novel_detail_empty))
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(onClick = { viewModel.loadDetail() }) {
                            Text(stringResource(R.string.online_library_retry))
                        }
                    }
                }
            }
        }
    }
}

/**
 * Phần đầu hiển thị thông tin tổng quan của bộ truyện trong màn hình chi tiết.
 *
 * Bao gồm ảnh bìa truyện, tiêu đề, tên tác giả, tiến độ dịch, nút tải trọn bộ file EPUB
 * và mô tả giới thiệu truyện có thể mở rộng/thu gọn.
 *
 * @param detail Chi tiết thông tin bộ truyện online.
 * @param isDownloaded Cờ cho biết truyện này đã được tải về máy hay chưa.
 * @param downloadPercent Phần trăm tiến độ tải sách.
 * @param lastReadChapterNumber Chương đọc online gần nhất, `null` nếu chưa đọc.
 * @param onContinueReadingClick Callback khi đọc tiếp online từ chương gần nhất.
 * @param onOpenDownloadedClick Callback khi mở bản đã tải bằng Reader đầy đủ.
 * @param onDownloadClick Callback khi nhấn nút tải trọn bộ file EPUB.
 * @param onUpdateClick Callback khi người dùng nhấn nút cập nhật file EPUB.
 * @param offlineChapters Các chương đang giữ sẵn.
 * @param onChooseOfflineCount Callback khi chọn số chương giữ sẵn.
 */
@Composable
private fun NovelDetailHeader(
    detail: OnlineNovelDetail,
    isDownloaded: Boolean,
    downloadPercent: Int?,
    lastReadChapterNumber: Int?,
    onContinueReadingClick: (Int) -> Unit,
    onOpenDownloadedClick: () -> Unit,
    onDownloadClick: () -> Unit,
    onUpdateClick: () -> Unit,
    offlineChapters: OfflineChapters,
    onChooseOfflineCount: (Int) -> Unit
) {
    var isDescriptionExpanded by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)),
        shape = RoundedCornerShape(20.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(modifier = Modifier.fillMaxWidth()) {
                // Cover
                Box(
                    modifier = Modifier
                        .size(width = 110.dp, height = 150.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    if (!detail.coverUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = detail.coverUrl,
                            contentDescription = detail.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            Icons.Default.Book,
                            contentDescription = null,
                            modifier = Modifier.size(48.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(modifier = Modifier.width(16.dp))

                // Info
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = detail.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.online_novel_detail_author_format, detail.author),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(
                            R.string.online_novel_detail_translated_format,
                            detail.translatedChapters,
                            detail.totalChapters
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )

                    // Đã tải về thì đọc tiếp bằng Reader đầy đủ ở nút bên dưới, tránh hai nút cùng nghĩa.
                    if (!isDownloaded && lastReadChapterNumber != null && lastReadChapterNumber >= 1) {
                        Spacer(modifier = Modifier.height(10.dp))
                        FilledTonalButton(
                            onClick = { onContinueReadingClick(lastReadChapterNumber) },
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(
                                    R.string.online_novel_continue_reading_format,
                                    lastReadChapterNumber
                                ),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            if (isDownloaded) {
                Button(
                    onClick = onOpenDownloadedClick,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.AutoMirrored.Outlined.MenuBook, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.online_novel_open_downloaded),
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
            }

            // Download Full EPUB Button
            if (downloadPercent != null) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.online_library_downloading, downloadPercent),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text("$downloadPercent%", fontWeight = FontWeight.Bold)
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = { downloadPercent / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(CircleShape)
                    )
                }
            } else if (isDownloaded) {
                OutlinedButton(
                    onClick = onUpdateClick,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.online_action_update_short),
                        fontWeight = FontWeight.Bold
                    )
                }
            } else {
                Button(
                    onClick = onDownloadClick,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Outlined.CloudDownload, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.online_download_full_epub),
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            // Đã có cả truyện trong Tủ Sách thì không cần giữ sẵn từng chương nữa.
            if (!isDownloaded || offlineChapters.count > 0) {
                Spacer(modifier = Modifier.height(8.dp))
                OfflineChapterRow(
                    chapters = offlineChapters,
                    currentChapter = lastReadChapterNumber ?: 1,
                    onChooseCount = onChooseOfflineCount
                )
            }

            // Description
            val desc = detail.description
            if (!desc.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = desc,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = if (isDescriptionExpanded) Int.MAX_VALUE else 3,
                    overflow = TextOverflow.Ellipsis
                )
                if (desc.length > 120) {
                    Text(
                        text = if (isDescriptionExpanded) stringResource(R.string.action_collapse) else stringResource(R.string.action_see_more),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clickable { isDescriptionExpanded = !isDescriptionExpanded }
                            .padding(top = 4.dp)
                    )
                }
            }
        }
    }
}

/**
 * Mục hiển thị một chương trong danh sách các chương của truyện online.
 *
 * Hiển thị tên chương, nhãn trạng thái đã dịch / bản gốc, số lượng từ, nút bấm đọc chương
 * hoặc nút dịch AI nếu chương chưa được dịch.
 *
 * @param chapter Tóm tắt thông tin chương.
 * @param isTranslating Cờ cho biết chương này đang trong tiến trình dịch AI.
 * @param onReadClick Callback khi nhấn đọc nội dung chương.
 * @param onTranslateClick Callback khi nhấn yêu cầu AI dịch chương.
 */
@Composable
private fun ChapterListItem(
    chapter: OnlineChapterSummary,
    isTranslating: Boolean,
    onReadClick: () -> Unit,
    onTranslateClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onReadClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = chapter.chapterTitle,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (chapter.isTranslated) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.online_chapter_status_translated),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                } else {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.online_novel_version_original_btn),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Normal,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }

                if (chapter.wordCount > 0) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.online_word_count_format, chapter.wordCount),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        Spacer(modifier = Modifier.width(8.dp))

        // Action Buttons
        if (isTranslating) {
            CircularProgressIndicator(
                modifier = Modifier.size(24.dp),
                strokeWidth = 2.5.dp,
                color = MaterialTheme.colorScheme.primary
            )
        } else if (!chapter.isTranslated) {
            FilledTonalButton(
                onClick = onTranslateClick,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                shape = RoundedCornerShape(8.dp)
            ) {
                Icon(
                    Icons.Outlined.AutoAwesome,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.online_novel_translate_btn),
                    fontSize = 12.sp
                )
            }
        } else {
            IconButton(onClick = onReadClick) {
                Icon(
                    Icons.Default.ChevronRight,
                    contentDescription = stringResource(R.string.online_novel_read_online),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
