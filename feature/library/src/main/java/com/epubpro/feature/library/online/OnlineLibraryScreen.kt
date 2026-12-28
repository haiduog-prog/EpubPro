package com.epubpro.feature.library.online

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import coil.compose.AsyncImage
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.epubpro.core.designsystem.R
import com.epubpro.core.storage.SavedWebChapter
import com.epubpro.domain.model.OnlineNovelKind
import com.epubpro.domain.model.OnlineNovelSummary
import com.epubpro.feature.library.components.GeneratedBookCover

/**
 * Đọc tên hiển thị của tệp được chọn từ ContentResolver.
 *
 * @param context Context dùng để truy cập ContentResolver.
 * @param uri URI của tệp do trình chọn tệp trả về.
 * @return Tên tệp do nhà cung cấp nội dung cung cấp hoặc null nếu không đọc được.
 */
private fun queryUploadDisplayName(context: Context, uri: Uri): String? {
    val projection = arrayOf(OpenableColumns.DISPLAY_NAME)
    return context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
        if (!cursor.moveToFirst()) return@use null
        val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (nameIndex < 0) null else cursor.getString(nameIndex)
    }
}

/**
 * Lấy MIME type do ContentResolver khai báo cho tệp upload.
 *
 * @param context Context dùng để truy cập ContentResolver.
 * @param uri URI của tệp do trình chọn tệp trả về.
 * @return MIME type của tệp hoặc null nếu nhà cung cấp không khai báo.
 */
private fun queryUploadMimeType(context: Context, uri: Uri): String? =
    context.contentResolver.getType(uri)

/**
 * Màn hình Kho Truyện Online (Online Library Screen).
 *
 * Giữ vị trí kệ sách khi chuyển nguồn và cho phép tải truyện ngay từ danh sách.
 *
 * @param onNovelClick Callback khi người dùng nhấn vào một bộ truyện để xem thông tin chi tiết.
 * @param onNavigateToServerSettings Callback điều hướng đến màn hình cấu hình máy chủ backend.
 * @param onOpenWebNovel Callback mở truyện tìm được trên trang web bằng Reader.
 * @param onOpenBrowser Callback mở trang web trong trình duyệt tích hợp.
 * @param viewModel ViewModel quản lý trạng thái tải truyện, tìm kiếm, lọc và tiến trình tải sách.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnlineLibraryScreen(
    onNovelClick: (novelId: String) -> Unit,
    onNavigateToServerSettings: () -> Unit,
    onOpenWebNovel: (SavedWebChapter) -> Unit = {},
    onOpenBrowser: (String) -> Unit = {},
    viewModel: OnlineLibraryViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }
    var showWebSearch by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(viewModel, lifecycleOwner, snackbarHostState) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.events.collect { message ->
                snackbarHostState.showSnackbar(
                    context.getString(
                        message.textRes,
                        *message.formatArgs.toTypedArray()
                    )
                )
            }
        }
    }

    var pendingDownloadNovel by remember { mutableStateOf<OnlineNovelSummary?>(null) }
    var pendingDownloadIsUpdate by remember { mutableStateOf(false) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        pendingDownloadNovel?.let {
            viewModel.downloadNovel(it, forceUpdate = pendingDownloadIsUpdate)
        }
        pendingDownloadNovel = null
        pendingDownloadIsUpdate = false
    }

    val onStartDownload: (OnlineNovelSummary, Boolean) -> Unit = { novel, forceUpdate ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingDownloadNovel = novel
            pendingDownloadIsUpdate = forceUpdate
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.downloadNovel(novel, forceUpdate = forceUpdate)
        }
    }

    val uploadPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let {
            viewModel.uploadEpub(
                uri = it,
                originalName = queryUploadDisplayName(context, it),
                isTranslated = true,
                contentType = queryUploadMimeType(context, it)
            )
        }
    }

    val uploadNotificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        uploadPickerLauncher.launch("*/*")
    }

    val onStartUpload = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            uploadNotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            uploadPickerLauncher.launch("*/*")
        }
    }

    val shelfState = key(uiState.searchQuery, uiState.selectedGenre) {
        rememberLazyGridState()
    }

    // NavHost đã chừa khoảng trống cho các thanh hệ thống.
    Scaffold(
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0),
                title = {
                    Text(
                        stringResource(R.string.online_library_title),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.semantics { heading() }
                    )
                },
                actions = {
                    IconButton(
                        onClick = onStartUpload,
                        enabled = !uiState.isUploading
                    ) {
                        if (uiState.isUploading) {
                            val uploadingDescription = stringResource(R.string.online_library_uploading)
                            CircularProgressIndicator(
                                modifier = Modifier
                                    .size(24.dp)
                                    .semantics {
                                        contentDescription = uploadingDescription
                                    },
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                Icons.Outlined.CloudUpload,
                                contentDescription = stringResource(R.string.add_book_upload)
                            )
                        }
                    }
                    IconButton(
                        onClick = { viewModel.loadNovels(isRefresh = true) },
                        enabled = !uiState.isLoading && !uiState.isRefreshing
                    ) {
                        if (uiState.isRefreshing) {
                            val refreshingDescription = stringResource(R.string.online_library_refreshing)
                            CircularProgressIndicator(
                                modifier = Modifier
                                    .size(24.dp)
                                    .semantics {
                                        contentDescription = refreshingDescription
                                    },
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                Icons.Outlined.Refresh,
                                contentDescription = stringResource(R.string.online_library_retry)
                            )
                        }
                    }
                    IconButton(onClick = onNavigateToServerSettings) {
                        Icon(
                            Icons.Outlined.Settings,
                            contentDescription = stringResource(R.string.server_settings_title)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(horizontal = 16.dp)
        ) {
            TabRow(
                selectedTabIndex = if (showWebSearch) 1 else 0,
                containerColor = MaterialTheme.colorScheme.background,
                contentColor = MaterialTheme.colorScheme.onSurface
            ) {
                Tab(
                    selected = !showWebSearch,
                    unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    onClick = { showWebSearch = false },
                    text = { Text(stringResource(R.string.online_tab_server)) }
                )
                Tab(
                    selected = showWebSearch,
                    unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    onClick = { showWebSearch = true },
                    text = { Text(stringResource(R.string.online_tab_web)) }
                )
            }
            if (showWebSearch) {
                WebNovelSearchContent(
                    snackbarHostState = snackbarHostState,
                    onOpenBook = onOpenWebNovel,
                    onOpenBrowser = onOpenBrowser
                )
            } else {
                if (uiState.novels.isNotEmpty()) {
                    TextField(
                        value = uiState.searchQuery,
                        onValueChange = viewModel::onSearchQueryChanged,
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                        placeholder = {
                            Text(
                                stringResource(R.string.online_library_search_hint),
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        },
                        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                        trailingIcon = {
                            if (uiState.searchQuery.isNotEmpty()) {
                                IconButton(onClick = { viewModel.onSearchQueryChanged("") }) {
                                    Icon(Icons.Outlined.Close, stringResource(R.string.online_search_clear))
                                }
                            }
                        },
                        singleLine = true,
                        shape = MaterialTheme.shapes.large,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                            unfocusedContainerColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f),
                            focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                            unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent
                        )
                    )
                    if (uiState.availableGenres.isNotEmpty()) {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(vertical = 4.dp)
                        ) {
                            items(
                                count = uiState.availableGenres.size + 1,
                                key = { if (it == 0) 0 else uiState.availableGenres[it - 1] }
                            ) { index ->
                                val genre = uiState.availableGenres.getOrNull(index - 1)
                                val selected = uiState.selectedGenre == genre
                                FilterChip(
                                    selected = selected,
                                    onClick = { viewModel.onGenreSelected(genre) },
                                    shape = CircleShape,
                                    label = { Text(genre ?: stringResource(R.string.online_filter_all)) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                                        selectedLabelColor = MaterialTheme.colorScheme.onSurface
                                    ),
                                    border = FilterChipDefaults.filterChipBorder(
                                        enabled = true, selected = selected,
                                        borderColor = MaterialTheme.colorScheme.outlineVariant,
                                        selectedBorderColor = MaterialTheme.colorScheme.primary
                                    )
                                )
                            }
                        }
                    }
                    if (uiState.isOfflineShelf) {
                        Text(
                            text = stringResource(R.string.online_library_offline_shelf),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .padding(vertical = 8.dp)
                                .semantics { liveRegion = LiveRegionMode.Polite }
                        )
                    }
                    if (uiState.filteredNovels.isNotEmpty()) {
                        Text(
                            text = stringResource(
                                if (uiState.searchQuery.isBlank() && uiState.selectedGenre == null)
                                    R.string.online_novel_count_format else R.string.online_search_count_format,
                                uiState.filteredNovels.size
                            ),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }
                        )
                    }
                }

                val loadErrorRes = uiState.loadErrorRes
                when {
                    uiState.isLoading || (uiState.isRefreshing && uiState.novels.isEmpty()) -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            val label = stringResource(R.string.online_library_loading)
                            CircularProgressIndicator(Modifier.semantics { contentDescription = label })
                        }
                    }
                    uiState.filteredNovels.isEmpty() -> {
                        val login = loadErrorRes == R.string.online_library_login_required
                        val filtered = uiState.novels.isNotEmpty()
                        Column(
                            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp, vertical = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)
                        ) {
                            Icon(
                                when {
                                    login -> Icons.Outlined.AccountCircle
                                    loadErrorRes != null -> Icons.Outlined.CloudOff
                                    filtered -> Icons.Outlined.Search
                                    else -> Icons.AutoMirrored.Filled.MenuBook
                                },
                                contentDescription = null, tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(48.dp)
                            )
                            Text(
                                stringResource(when {
                                    login -> R.string.online_shelf_login
                                    loadErrorRes != null -> R.string.online_library_load_error_title
                                    filtered -> R.string.online_shelf_no_results
                                    else -> R.string.online_library_empty
                                }),
                                style = MaterialTheme.typography.titleMedium,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.semantics { heading() }
                            )
                            if (loadErrorRes != null) {
                                Text(stringResource(loadErrorRes), textAlign = TextAlign.Center,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (filtered) {
                                OutlinedButton(onClick = {
                                    viewModel.onSearchQueryChanged("")
                                    viewModel.onGenreSelected(null)
                                }) { Text(stringResource(R.string.online_shelf_reset)) }
                            } else {
                                if (login) {
                                    Button(onClick = onNavigateToServerSettings) {
                                        Text(stringResource(R.string.profile_title))
                                    }
                                }
                                OutlinedButton(onClick = { viewModel.loadNovels() }) {
                                    Text(stringResource(R.string.online_library_retry))
                                }
                                if (!login && loadErrorRes != null) {
                                    TextButton(onClick = onNavigateToServerSettings) {
                                        Text(stringResource(R.string.server_settings_title))
                                    }
                                }
                            }
                        }
                    }
                    else -> {
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(minSize = 136.dp),
                            state = shelfState,
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                            contentPadding = PaddingValues(top = 4.dp, bottom = 28.dp)
                        ) {
                            items(uiState.filteredNovels, key = { it.novelId }, contentType = { "novel" }) { novel ->
                                val downloadPercent = uiState.downloadingNovels[novel.novelId]
                                val isDownloaded = uiState.downloadedNovelIds.contains(novel.novelId)

                                OnlineNovelCard(
                                    novel = novel,
                                    isDownloaded = isDownloaded,
                                    downloadPercent = downloadPercent,
                                    onClick = { onNovelClick(novel.novelId) },
                                    onDownload = { onStartDownload(novel, false) },
                                    onUpdate = { onStartDownload(novel, true) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Bìa và thông tin mở chi tiết truyện. Nút tải có vùng chạm độc lập bên cạnh số chương.
 *
 * @param novel Thông tin tóm tắt của bộ truyện online.
 * @param isDownloaded Cờ cho biết truyện đã có trong Tủ Sách thiết bị hay chưa.
 * @param downloadPercent Phần trăm tiến độ tải sách (null nếu không trong tiến trình tải).
 * @param onClick Callback khi người dùng nhấn vào truyện.
 * @param onDownload Callback khi người dùng nhấn nút tải sách.
 * @param onUpdate Callback khi người dùng yêu cầu cập nhật EPUB.
 */
@Composable
fun OnlineNovelCard(
    novel: OnlineNovelSummary,
    isDownloaded: Boolean,
    downloadPercent: Int?,
    onClick: () -> Unit,
    onDownload: () -> Unit,
    onUpdate: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Column(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
            Box(
                Modifier.fillMaxWidth().aspectRatio(0.72f)
                    .clip(MaterialTheme.shapes.medium).background(colors.surfaceVariant)
            ) {
                GeneratedBookCover(novel.title, novel.author, Modifier.matchParentSize())
                if (!novel.coverUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = novel.coverUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.matchParentSize()
                    )
                }
                if (novel.isCompleted) {
                    Surface(
                        modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
                        shape = MaterialTheme.shapes.small,
                        color = colors.inverseSurface,
                        contentColor = colors.inverseOnSurface
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text(stringResource(R.string.online_status_completed), style = type.labelSmall)
                        }
                    }
                }
                novel.kind?.let { kind ->
                    val label = when (kind) {
                        OnlineNovelKind.TRANSLATED -> R.string.online_kind_translated
                        OnlineNovelKind.CONVERT -> R.string.online_kind_convert
                        OnlineNovelKind.AI_CONVERT -> R.string.online_kind_ai_convert
                    }
                    Surface(
                        modifier = Modifier.align(Alignment.BottomStart).padding(8.dp),
                        shape = MaterialTheme.shapes.small,
                        color = when (kind) {
                            OnlineNovelKind.TRANSLATED -> colors.surface
                            OnlineNovelKind.CONVERT -> colors.secondaryContainer
                            OnlineNovelKind.AI_CONVERT -> colors.tertiaryContainer
                        }
                    ) {
                        Text(
                            stringResource(label),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            style = type.labelSmall
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                novel.title, style = type.titleMedium, fontWeight = FontWeight.SemiBold,
                maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis
            )
            Text(
                novel.author.ifBlank { stringResource(R.string.online_shelf_unknown_author) },
                style = type.bodySmall, color = colors.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                novel.genres.firstOrNull()?.let { genre ->
                    Text(
                        genre, style = type.labelSmall, color = colors.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis
                    )
                }
                if (novel.totalChapters > 0) {
                    Text(
                        stringResource(R.string.online_shelf_chapters, novel.translatedChapters, novel.totalChapters),
                        style = type.labelSmall, color = colors.onSurfaceVariant
                    )
                }
                if (!novel.isCompleted) {
                    Text(stringResource(R.string.online_status_ongoing), style = type.labelSmall,
                        color = colors.onSurfaceVariant)
                }
            }
            if (downloadPercent != null) {
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(
                        progress = { downloadPercent / 100f },
                        modifier = Modifier.size(40.dp), strokeWidth = 2.dp
                    )
                    Text(stringResource(R.string.online_download_percent_format, downloadPercent),
                        style = type.labelSmall)
                }
            } else {
                FilledTonalIconButton(
                    onClick = if (isDownloaded) onUpdate else onDownload,
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = colors.primary.copy(alpha = 0.14f),
                        contentColor = colors.onSurface
                    )
                ) {
                    Icon(
                        if (isDownloaded) Icons.Outlined.Refresh else Icons.Outlined.CloudDownload,
                        contentDescription = stringResource(
                            if (isDownloaded) R.string.online_shelf_update else R.string.online_shelf_download,
                            novel.title
                        )
                    )
                }
            }
        }
    }
}
