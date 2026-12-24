package com.epubpro.feature.browser

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Bundle
import android.view.ContextThemeWrapper
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.epubpro.core.designsystem.R
import com.epubpro.core.designsystem.components.epubProFilterChipColors
import com.epubpro.core.storage.worker.WebNovelDownloadState
import com.epubpro.core.webnovel.EbookFormat
import com.epubpro.core.webnovel.EbookLinkDetector
import com.epubpro.core.webnovel.WebArticle
import com.epubpro.core.webnovel.WebNovelPage
import kotlinx.coroutines.delay
import org.json.JSONArray

private const val READ_HTML_SCRIPT = "document.documentElement.outerHTML"

/** Thời gian chờ site vẽ xong chương mới sau khi đổi URL bằng JavaScript. */
private const val SOFT_NAVIGATION_RENDER_MS = 1_000L

/** Số lần và khoảng cách kiểm tra trang truyện, vì nhiều site vẽ danh sách chương sau khi trang báo nạp xong. */
private const val DETECT_ATTEMPTS = 3
private const val DETECT_INTERVAL_MS = 1_500L

/**
 * Trình duyệt tích hợp: duyệt trang truyện, bật chế độ đọc sạch quảng cáo và lưu nhiều chương thành EPUB.
 *
 * @param onNavigateBack Callback rời trình duyệt khi WebView không còn lịch sử để lùi.
 * @param onOpenBook Callback mở sách (ID) trong Reader EPUB sau khi chuẩn bị xong.
 * @param onOpenSavedBook Callback mở đúng chương vừa lưu trong Reader.
 * @param viewModel ViewModel trình duyệt.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(
    onNavigateBack: () -> Unit,
    onOpenBook: (String) -> Unit = {},
    onOpenSavedBook: (String, Int) -> Unit = { _, _ -> },
    onOpenComicChapter: (String) -> Unit = {},
    viewModel: BrowserViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var isEditingAddress by remember { mutableStateOf(false) }
    var finishedPageId by remember { mutableIntStateOf(0) }
    val currentReaderMode by rememberUpdatedState(uiState.readerMode)
    val hasSuggestion by rememberUpdatedState(uiState.suggestion != null || uiState.ebookSuggestion != null)

    // WebView đã mất tiến trình hiển thị không được gọi thêm ngoài destroy().
    val goneWebViews = remember { mutableSetOf<WebView>() }
    val webView = remember(uiState.webViewGeneration) {
        createSafeWebView(
            context = context,
            onPageStarted = { url ->
                viewModel.onPageStarted(url)
            },
            onPageFinished = { view, url ->
                canGoBack = view.canGoBack()
                canGoForward = view.canGoForward()
                finishedPageId++
                if (currentReaderMode) requestPageHtml(view, url, viewModel::onPageHtml)
            },
            onUrlChanged = { view, url ->
                canGoBack = view.canGoBack()
                canGoForward = view.canGoForward()
                viewModel.onUrlChanged(url)
            },
            onDownload = { view, url, agent, disposition, mime, length ->
                viewModel.onDownloadRequested(url, agent, disposition, mime, length, view.url)
            },
            onRendererGone = { view ->
                goneWebViews += view
                viewModel.onRendererGone()
            },
            onProgress = viewModel::onPageProgress
        )
    }
    DisposableEffect(webView) {
        onDispose {
            if (!goneWebViews.remove(webView)) {
                viewModel.saveWebViewState(Bundle().also { webView.saveState(it) })
                webView.stopLoading()
            }
            webView.destroy()
        }
    }

    LaunchedEffect(webView, uiState.loadRequestId) {
        val requested = viewModel.takeLoadRequest()
        when {
            requested != null -> webView.loadUrl(requested)
            // WebView vừa được tạo lại (quay về từ Reader hoặc trang bị sập): mở lại trang đang xem.
            webView.url == null -> {
                val restored = viewModel.takeWebViewState()?.let { webView.restoreState(it) }
                if (restored == null) viewModel.urlToRestore()?.let { webView.loadUrl(it) }
            }
        }
    }
    LaunchedEffect(webView, finishedPageId, uiState.softNavigationId) {
        if (finishedPageId == 0 && uiState.softNavigationId == 0) return@LaunchedEffect
        repeat(DETECT_ATTEMPTS) { attempt ->
            if (attempt > 0 || uiState.softNavigationId > 0) delay(DETECT_INTERVAL_MS)
            val url = webView.url.orEmpty()
            if (hasSuggestion || !viewModel.shouldDetect(url) || viewModel.suggestTextFile(url)) return@LaunchedEffect
            requestPageHtml(webView, url) { html, pageUrl ->
                viewModel.detectReadablePage(html, pageUrl, webView.settings.userAgentString)
            }
        }
    }
    LaunchedEffect(uiState.softNavigationId) {
        if (uiState.softNavigationId == 0 || !uiState.readerMode) return@LaunchedEffect
        delay(SOFT_NAVIGATION_RENDER_MS)
        requestPageHtml(webView, webView.url.orEmpty(), viewModel::onPageHtml)
    }
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { messageRes ->
            snackbarHostState.showSnackbar(context.getString(messageRes))
        }
    }
    val currentOnOpenBook by rememberUpdatedState(onOpenBook)
    val currentOnOpenSavedBook by rememberUpdatedState(onOpenSavedBook)
    val currentOnOpenComicChapter by rememberUpdatedState(onOpenComicChapter)
    val currentOnNavigateBack by rememberUpdatedState(onNavigateBack)
    LaunchedEffect(viewModel) {
        viewModel.returnToReaderEvents.collect { currentOnNavigateBack() }
    }
    LaunchedEffect(viewModel) {
        viewModel.openComicChapterEvents.collect { chapterUrl -> currentOnOpenComicChapter(chapterUrl) }
    }
    LaunchedEffect(viewModel) {
        viewModel.openBookEvents.collect { saved ->
            val chapterIndex = saved.chapterIndex
            if (chapterIndex == null) currentOnOpenBook(saved.bookId)
            else currentOnOpenSavedBook(saved.bookId, chapterIndex)
        }
    }
    LaunchedEffect(viewModel) {
        viewModel.savedChapterEvents.collect { saved ->
            val message = context.getString(if (saved.alreadyExists) R.string.browser_visible_exists else R.string.browser_visible_saved)
            if (snackbarHostState.showSnackbar(message, actionLabel = context.getString(R.string.browser_open_in_reader), duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) {
                currentOnOpenSavedBook(saved.bookId, saved.chapterIndex)
            }
        }
    }
    val openInReader = {
        val url = webView.url.orEmpty()
        requestPageHtml(webView, url) { html, pageUrl ->
            if (webView.url == pageUrl) viewModel.resolveChapterStart(html, pageUrl, webView.settings.userAgentString)
        }
    }

    BackHandler {
        when {
            uiState.readerMode -> viewModel.toggleReaderMode()
            webView.canGoBack() -> webView.goBack()
            else -> onNavigateBack()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            Column {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = onNavigateBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                        }
                    },
                    title = {
                        BrowserAddressField(
                            text = uiState.addressText,
                            currentUrl = uiState.currentUrl,
                            isEditing = isEditingAddress,
                            onEditingChange = { isEditing ->
                                // Bắt đầu sửa từ trang đang mở, không giữ chữ gõ dở của lần trước.
                                if (isEditing && !isEditingAddress && uiState.currentUrl.isNotEmpty()) {
                                    viewModel.onAddressChanged(uiState.currentUrl)
                                }
                                isEditingAddress = isEditing
                            },
                            onTextChange = viewModel::onAddressChanged,
                            onGo = {
                                focusManager.clearFocus()
                                viewModel.openAddress(uiState.addressText)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(end = 4.dp)
                        )
                    },
                    actions = {
                        // Nhường chỗ cho địa chỉ đầy đủ khi đang sửa.
                        if (!isEditingAddress) {
                            IconButton(
                                onClick = { webView.url?.let(viewModel::openComicReader) },
                                enabled = isAllowedBrowserUrl(uiState.currentUrl)
                            ) {
                                Icon(
                                    Icons.Default.CollectionsBookmark,
                                    contentDescription = stringResource(R.string.browser_open_comic_reader),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                            IconButton(
                                onClick = openInReader,
                                enabled = isAllowedBrowserUrl(uiState.currentUrl)
                            ) {
                                Icon(
                                    Icons.Default.AutoStories,
                                    contentDescription = stringResource(R.string.browser_open_in_reader),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                            IconButton(onClick = {
                                if (viewModel.toggleReaderMode()) {
                                    requestPageHtml(webView, webView.url.orEmpty(), viewModel::onPageHtml)
                                }
                            }) {
                                Icon(
                                    Icons.AutoMirrored.Filled.MenuBook,
                                    contentDescription = stringResource(R.string.browser_reader_mode),
                                    tint = if (uiState.readerMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Box {
                            IconButton(onClick = { showMenu = true }) {
                                Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.browser_more))
                            }
                            DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.browser_web_back)) },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null) },
                                    enabled = canGoBack,
                                    onClick = {
                                        showMenu = false
                                        webView.goBack()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.browser_web_forward)) },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null) },
                                    enabled = canGoForward,
                                    onClick = {
                                        showMenu = false
                                        webView.goForward()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.browser_reload)) },
                                    leadingIcon = { Icon(Icons.Default.Refresh, contentDescription = null) },
                                    onClick = {
                                        showMenu = false
                                        if (webView.url != null) webView.reload()
                                        else viewModel.openAddress(uiState.addressText)
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.browser_save_visible)) },
                                    enabled = isAllowedBrowserUrl(uiState.currentUrl) && !uiState.savingVisibleChapter,
                                    onClick = {
                                        showMenu = false
                                        if (webView.progress < 100) viewModel.reportVisibleNotReady()
                                        else {
                                            val url = webView.url.orEmpty()
                                            requestPageHtml(webView, url) { html, pageUrl ->
                                                if (webView.url == pageUrl) viewModel.saveVisibleHtml(html, pageUrl, webView.settings.userAgentString)
                                            }
                                        }
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.browser_save_novel)) },
                                    enabled = isAllowedBrowserUrl(uiState.currentUrl),
                                    onClick = {
                                        showMenu = false
                                        viewModel.setSaveDialogVisible(true)
                                    }
                                )
                            }
                        }
                    }
                )
                if (uiState.returnToReader) {
                    Text(
                        text = stringResource(R.string.browser_return_hint),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                }
                if (uiState.savingVisibleChapter) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                } else if (uiState.progress in 1..99) {
                    LinearProgressIndicator(
                        progress = { uiState.progress / 100f },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            key(webView) {
                AndroidView(factory = { webView }, modifier = Modifier.fillMaxSize())
            }
            if (uiState.readerMode) {
                ReaderModeContent(
                    uiState = uiState,
                    onOpenLink = { url -> webView.loadUrl(url) },
                    onOpenInReader = openInReader
                )
            }
            val suggestion = uiState.suggestion
            // Trang vừa đọc được bằng Reader vừa có link .txt thì ưu tiên gợi ý đọc.
            val ebookSuggestion = uiState.ebookSuggestion?.takeUnless { ebook ->
                suggestion != null && ebook.page.links.all { it.format == EbookFormat.TXT }
            }
            val ebookDownload = uiState.ebookDownload
            if (ebookDownload != null) {
                EbookDownloadBar(
                    download = ebookDownload,
                    onCancel = viewModel::cancelEbookDownload,
                    onRead = { bookId ->
                        viewModel.hideEbookDownload()
                        onOpenBook(bookId)
                    },
                    onClose = viewModel::hideEbookDownload,
                    modifier = Modifier.align(Alignment.BottomCenter)
                )
            } else if (ebookSuggestion != null && !uiState.readerMode) {
                EbookSuggestionBar(
                    suggestion = ebookSuggestion,
                    onOpen = { link ->
                        if (EbookLinkDetector.isTextFile(link.url)) {
                            viewModel.onDownloadRequested(
                                link.url, webView.settings.userAgentString, null, null, 0L, webView.url
                            )
                        } else {
                            webView.loadUrl(link.url)
                        }
                    },
                    onAddSite = viewModel::addEbookSite,
                    onDismiss = viewModel::dismissSuggestion,
                    modifier = Modifier.align(Alignment.BottomCenter)
                )
            } else if (suggestion != null && !uiState.readerMode) {
                ReadSuggestionBar(
                    suggestion = suggestion,
                    onRead = openInReader,
                    onAddSite = viewModel::addSuggestedSite,
                    onDismiss = viewModel::dismissSuggestion,
                    modifier = Modifier.align(Alignment.BottomCenter)
                )
            }
        }
    }

    uiState.downloadRequest?.let { request ->
        EbookDownloadDialog(request, onConfirm = viewModel::confirmDownload, onDismiss = viewModel::dismissDownload)
    }
    if (uiState.showSaveDialog) {
        SaveNovelDialog(
            // Tiêu đề trang thường chứa cả tên chương; để trống thì tên truyện được nhận diện từ chương đầu.
            initialTitle = uiState.suggestedNovelTitle().orEmpty(),
            onDismiss = { viewModel.setSaveDialogVisible(false) },
            onConfirm = { title, count ->
                viewModel.setSaveDialogVisible(false)
                val url = webView.url.orEmpty()
                requestPageHtml(webView, url) { html, pageUrl ->
                    if (webView.url == pageUrl) viewModel.resolveChapterStart(html, pageUrl, webView.settings.userAgentString, title, count)
                }
            }
        )
    }
    uiState.visibleChapterChoices?.let { books ->
        AlertDialog(
            onDismissRequest = viewModel::dismissVisibleChapterChoices,
            title = { Text(stringResource(R.string.browser_visible_choose_book)) },
            text = {
                LazyColumn {
                    items(books, key = { it.id }) { book ->
                        TextButton(onClick = { viewModel.chooseVisibleChapterBook(book.id) }, modifier = Modifier.fillMaxWidth()) {
                            Text(book.title)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { viewModel.chooseVisibleChapterBook(null) }) { Text(stringResource(R.string.browser_visible_create_book)) } },
            dismissButton = { TextButton(onClick = viewModel::dismissVisibleChapterChoices) { Text(stringResource(R.string.action_cancel)) } }
        )
    }
    uiState.chapterChoices?.let { chapters ->
        AlertDialog(
            onDismissRequest = viewModel::dismissChapterChoices,
            title = { Text(stringResource(R.string.browser_select_start_chapter)) },
            text = {
                if (chapters.isEmpty()) Text(stringResource(R.string.browser_no_start_chapter))
                else {
                    LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                        items(chapters, key = { it.url }) { chapter ->
                            TextButton(onClick = { viewModel.selectStartChapter(chapter.url) }, modifier = Modifier.fillMaxWidth()) {
                                Text(chapter.title)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = viewModel::dismissChapterChoices) { Text(stringResource(R.string.action_cancel)) } }
        )
    }

    val preparation = uiState.readerPreparation
    if (preparation != null && uiState.showPreparationDialog) {
        ReaderPreparationDialog(
            preparation = preparation,
            onBackground = viewModel::continuePreparationInBackground,
            onCancel = viewModel::cancelPreparation
        )
    }
    uiState.preparationFailure?.let { failure ->
        AlertDialog(
            onDismissRequest = viewModel::dismissPreparationFailure,
            text = {
                Text(
                    when {
                        failure.loginRequired -> stringResource(R.string.web_novel_login_required)
                        failure.bookId != null -> stringResource(R.string.reader_web_partial, failure.chapters)
                        else -> stringResource(R.string.web_novel_download_failed)
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.dismissPreparationFailure()
                    viewModel.openAddress(failure.url)
                }) { Text(stringResource(R.string.reader_web_open_source)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    viewModel.dismissPreparationFailure()
                    failure.bookId?.let(onOpenBook)
                }) { Text(stringResource(if (failure.bookId != null) R.string.browser_open_in_reader else R.string.action_cancel)) }
            }
        )
    }
}

/**
 * Thanh gợi ý đọc trang đang mở bằng Reader.
 *
 * @param suggestion Gợi ý.
 * @param onRead Callback đọc bằng Reader.
 * @param onAddSite Callback thêm trang vào danh sách tìm kiếm.
 * @param onDismiss Callback ẩn thanh.
 * @param modifier Modifier vị trí.
 */
@Composable
private fun ReadSuggestionBar(
    suggestion: BrowserReadSuggestion,
    onRead: () -> Unit,
    onAddSite: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(12.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceVariant,
        shadowElevation = 6.dp
    ) {
        Column(modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = suggestion.page.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.browser_suggestion_dismiss))
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(onClick = onRead) {
                    Icon(Icons.Default.AutoStories, contentDescription = null)
                    Text(
                        text = stringResource(
                            if (suggestion.page is WebNovelPage.Landing) R.string.browser_read_now
                            else R.string.browser_read_chapter
                        ),
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }
                if (suggestion.searchTemplate != null) {
                    TextButton(onClick = onAddSite) { Text(stringResource(R.string.browser_add_site)) }
                }
            }
        }
    }
}

/**
 * Hộp thoại tiến độ tải nhanh các chương đầu trước khi mở bằng Reader.
 *
 * @param preparation Tiến độ hiện tại.
 * @param onBackground Callback ẩn hộp thoại, tiếp tục chạy nền.
 * @param onCancel Callback hủy tải.
 */
@Composable
private fun ReaderPreparationDialog(
    preparation: WebNovelDownloadState.Running,
    onBackground: () -> Unit,
    onCancel: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onBackground,
        title = { Text(stringResource(R.string.browser_reader_preparing_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    stringResource(
                        R.string.browser_reader_preparing_progress,
                        preparation.downloaded,
                        preparation.max.coerceAtLeast(1)
                    )
                )
                LinearProgressIndicator(
                    progress = { preparation.downloaded.toFloat() / preparation.max.coerceAtLeast(1) },
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    stringResource(R.string.browser_reader_preparing_note),
                    style = MaterialTheme.typography.bodySmall
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onBackground) { Text(stringResource(R.string.action_background)) }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}

/**
 * Lớp phủ chế độ đọc: hiển thị nội dung đã bóc tách và nút chuyển chương.
 *
 * @param uiState Trạng thái trình duyệt.
 * @param onOpenLink Callback nạp liên kết chương trong WebView (nội dung mới sẽ tự bóc tách).
 * @param onOpenInReader Callback mở truyện bằng Reader EPUB.
 */
@Composable
private fun ReaderModeContent(uiState: BrowserUiState, onOpenLink: (String) -> Unit, onOpenInReader: () -> Unit) {
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        val article = uiState.article
        when {
            uiState.isExtracting || (article == null && !uiState.extractFailed) -> Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                CircularProgressIndicator()
                Text(
                    text = stringResource(R.string.browser_extracting),
                    modifier = Modifier.padding(top = 12.dp),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            article == null -> Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(
                    text = stringResource(R.string.browser_extract_failed),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyLarge
                )
            }
            else -> ArticleContent(article = article, onOpenLink = onOpenLink, onOpenInReader = onOpenInReader)
        }
    }
}

/**
 * Danh sách đoạn văn của chương kèm thanh chuyển chương ở cuối.
 *
 * @param article Nội dung đã bóc tách.
 * @param onOpenLink Callback mở liên kết chương.
 * @param onOpenInReader Callback mở truyện bằng Reader EPUB.
 */
@Composable
private fun ArticleContent(article: WebArticle, onOpenLink: (String) -> Unit, onOpenInReader: () -> Unit) {
    val listState = rememberLazyListState()
    LaunchedEffect(article.url) { listState.scrollToItem(0) }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "open_in_reader", contentType = "action") {
            Button(onClick = onOpenInReader, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.AutoStories, contentDescription = null)
                Text(
                    text = stringResource(R.string.browser_open_in_reader),
                    modifier = Modifier.padding(start = 8.dp)
                )
            }
        }
        item(key = "title", contentType = "title") {
            Text(text = article.title, style = MaterialTheme.typography.headlineSmall)
        }
        itemsIndexed(article.paragraphs, key = { index, _ -> index }, contentType = { _, _ -> "paragraph" }) { _, text ->
            Text(text = text, style = MaterialTheme.typography.bodyLarge.copy(lineHeight = MaterialTheme.typography.bodyLarge.fontSize * 1.6))
        }
        item(key = "navigation", contentType = "navigation") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ChapterLinkButton(R.string.browser_chapter_previous, article.links.previous, onOpenLink, Modifier.weight(1f))
                ChapterLinkButton(R.string.browser_chapter_toc, article.links.tableOfContents, onOpenLink, Modifier.weight(1f))
                ChapterLinkButton(R.string.browser_chapter_next, article.links.next, onOpenLink, Modifier.weight(1f))
            }
        }
    }
}

/**
 * Nút chuyển chương, tự vô hiệu khi không có liên kết.
 *
 * @param labelRes Nhãn nút.
 * @param url Liên kết đích.
 * @param onOpenLink Callback mở liên kết.
 * @param modifier Modifier kích thước.
 */
@Composable
private fun ChapterLinkButton(labelRes: Int, url: String?, onOpenLink: (String) -> Unit, modifier: Modifier) {
    OutlinedButton(onClick = { url?.let(onOpenLink) }, enabled = url != null, modifier = modifier) {
        Text(stringResource(labelRes), maxLines = 1)
    }
}

/**
 * Hộp thoại nhập tên truyện và số chương cần tải.
 *
 * @param initialTitle Tên gợi ý.
 * @param onDismiss Callback đóng.
 * @param onConfirm Callback xác nhận (tên, số chương).
 */
@Composable
private fun SaveNovelDialog(initialTitle: String, onDismiss: () -> Unit, onConfirm: (String, Int) -> Unit) {
    var title by rememberSaveable { mutableStateOf(initialTitle) }
    var chapterCount by rememberSaveable { mutableIntStateOf(BrowserViewModel.CHAPTER_COUNT_OPTIONS[1]) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.browser_save_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.browser_save_name_label)) },
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = stringResource(R.string.browser_save_chapter_count, chapterCount),
                    style = MaterialTheme.typography.bodyMedium
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BrowserViewModel.CHAPTER_COUNT_OPTIONS.forEach { option ->
                        FilterChip(
                            selected = option == chapterCount,
                            onClick = { chapterCount = option },
                            label = { Text(option.toString()) },
                            colors = epubProFilterChipColors()
                        )
                    }
                }
                Text(text = stringResource(R.string.browser_save_note), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(title, chapterCount) }) { Text(stringResource(R.string.browser_save_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}

/**
 * Lấy HTML hiện tại của WebView và chuyển cho bộ bóc tách.
 *
 * @param webView WebView đang hiển thị trang.
 * @param url URL của trang.
 * @param onHtml Callback nhận (HTML, URL); HTML rỗng nếu trang không trả về nội dung.
 */
private fun requestPageHtml(webView: WebView, url: String, onHtml: (String, String) -> Unit) {
    if (!isAllowedBrowserUrl(url)) return
    webView.evaluateJavascript(READ_HTML_SCRIPT) { encoded ->
        // evaluateJavascript trả về chuỗi JSON; bọc trong mảng để JSONArray giải mã escape.
        val html = runCatching { JSONArray("[$encoded]").optString(0) }.getOrNull().orEmpty()
        onHtml(html, url)
    }
}

/**
 * Tạo WebView với cấu hình an toàn: không truy cập file/content, không có JavaScript bridge,
 * chỉ cho điều hướng http/https.
 *
 * @param context Context của màn hình.
 * @param onPageStarted Callback khi bắt đầu nạp trang.
 * @param onPageFinished Callback khi nạp xong trang.
 * @param onUrlChanged Callback khi lịch sử trang đổi URL, kể cả khi đổi bằng JavaScript.
 * @param onDownload Callback khi trang khởi tạo lượt tải file (URL, User-Agent, Content-Disposition, kiểu, dung lượng).
 * @param onRendererGone Callback khi tiến trình hiển thị trang bị dừng; WebView này không dùng được nữa.
 * @param onProgress Callback tiến độ và tiêu đề.
 * @return WebView đã cấu hình.
 */
@SuppressLint("SetJavaScriptEnabled")
private fun createSafeWebView(
    context: android.content.Context,
    onPageStarted: (String) -> Unit,
    onPageFinished: (WebView, String) -> Unit,
    onUrlChanged: (WebView, String) -> Unit,
    onDownload: (WebView, String, String?, String?, String?, Long) -> Unit,
    onRendererGone: (WebView) -> Unit,
    onProgress: (Int, String?) -> Unit
// Giữ theme sáng cho trang web như trước: nhiều trang chỉ đặt màu chữ, gặp nền chờ đen của chế độ Tối sẽ khó đọc.
): WebView = WebView(
    ContextThemeWrapper(context, android.R.style.Theme_Material_Light_NoActionBar)
).apply {
    settings.apply {
        // Site truyện hiện đại cần JavaScript để hiển thị nội dung; không có bridge native nào được gắn.
        javaScriptEnabled = true
        domStorageEnabled = true
        allowFileAccess = false
        allowContentAccess = false
        setSupportMultipleWindows(false)
        javaScriptCanOpenWindowsAutomatically = false
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        loadWithOverviewMode = true
        useWideViewPort = true
    }
    webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
            !isAllowedBrowserUrl(request.url?.toString())

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            onPageStarted(url)
        }

        override fun onPageFinished(view: WebView, url: String) {
            onPageFinished(view, url)
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            onUrlChanged(view, url)
        }

        /** Trả về true để hệ thống chỉ dừng tiến trình hiển thị trang, không dừng cả ứng dụng. */
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            onRendererGone(view)
            return true
        }
    }
    setDownloadListener { url, agent, disposition, mime, length -> onDownload(this, url, agent, disposition, mime, length) }
    webChromeClient = object : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) {
            onProgress(newProgress, view.title)
        }
    }
}
