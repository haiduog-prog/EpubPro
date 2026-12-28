package com.epubpro.feature.reader

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.IBinder
import android.view.Window
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BrightnessHigh
import androidx.compose.material.icons.filled.BrightnessLow
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Nightlight
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.TextButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DividerDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import android.widget.Toast
import androidx.compose.material3.Slider
import com.epubpro.core.reader.filter.ReplaceTextBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.epubpro.core.designsystem.R
import com.epubpro.core.designsystem.components.epubProFilterChipColors
import com.epubpro.core.designsystem.components.epubProSliderColors
import com.epubpro.core.designsystem.theme.LocalEpubProAccentColors
import com.epubpro.core.reader.engine.EpubLinkTarget
import com.epubpro.core.reader.tts.TtsService
import com.epubpro.core.reader.tts.TtsTimeline
import com.epubpro.domain.model.EXTRA_DIM_THRESHOLD
import com.epubpro.domain.model.MAX_PAGE_TURN_SPEED_MS
import com.epubpro.domain.model.MIN_PAGE_TURN_SPEED_MS
import com.epubpro.domain.model.PAGE_TURN_SPEED_PRESETS_MS
import com.epubpro.domain.model.ReaderSettings
import com.epubpro.domain.model.ReaderThemeMode
import com.epubpro.domain.model.pageColors
import com.epubpro.domain.model.SleepTimerState
import com.epubpro.domain.model.TtsPlayerState
import com.epubpro.domain.model.calculateBrightnessOutput
import com.epubpro.feature.reader.brightness.BrightnessEdgeSensor
import com.epubpro.feature.reader.brightness.BrightnessHud
import com.epubpro.feature.reader.brightness.BrightnessWindowEffect
import com.epubpro.feature.reader.brightness.ExtraDimOverlay
import com.epubpro.feature.reader.brightness.findActivity
import com.epubpro.feature.reader.highlight.HighlightBottomSheet
import com.epubpro.feature.reader.recap.ComeBackCard
import com.epubpro.feature.reader.cast.CastSheetActions
import com.epubpro.feature.reader.cast.CastVoiceSheet
import com.epubpro.feature.reader.recap.StoryRecapSheet
import com.epubpro.feature.reader.ask.StoryAskActions
import com.epubpro.feature.reader.ask.StoryAskSheet
import com.epubpro.feature.reader.check.StoryCheckActions
import com.epubpro.feature.reader.check.StoryCheckSheet
import com.epubpro.feature.reader.suggest.SuggestionSheet
import com.epubpro.feature.reader.suggest.SuggestionSheetActions
import com.epubpro.feature.reader.who.CharacterIntroSheet
import com.epubpro.feature.reader.toc.TocBottomSheet
import com.epubpro.feature.reader.toc.displayChapterNumber
import com.epubpro.feature.reader.tts.ListeningHistorySheet
import com.epubpro.feature.reader.tts.ListeningPlaceCard
import com.epubpro.feature.reader.tts.ListeningPlayerDialog
import com.epubpro.feature.reader.tts.missedSentencesSuggestion
import com.epubpro.feature.reader.tts.playerSuggestions
import com.epubpro.feature.reader.tts.TtsAudioPlayerScreen
import com.epubpro.feature.reader.tts.TtsSetupBottomSheet
import com.epubpro.feature.reader.webview.EpubProWebView
import com.epubpro.domain.model.Bookmark
import com.epubpro.feature.reader.webview.ReaderOpeningPosition
import com.epubpro.feature.reader.webview.ReaderTextPosition
import com.epubpro.feature.reader.webview.rememberReaderChapterNavigator
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    onNavigateBack: () -> Unit,
    onOpenBookBible: (bookId: String, chapterNumber: Int) -> Unit = { _, _ -> },
    onOpenWebChapter: (url: String, bookId: String) -> Unit = { _, _ -> },
    onOpenSearch: (bookId: String, query: String?) -> Unit = { _, _ -> },
    textJump: ReaderTextJump? = null,
    onTextJumpHandled: () -> Unit = {},
    viewModel: ReaderViewModel = hiltViewModel()
) {
    // Vị trí trang và câu đang nghe đổi liên tục, nên cả màn chỉ vẽ lại khi phần còn lại của trạng thái đổi.
    // Thành phần nào cần hai thứ đó thì đọc liveState ngay trong nó, không đọc qua uiState.
    val liveState = viewModel.uiState.collectAsState()
    val uiState by remember { derivedStateOf(ReaderFramePolicy) { liveState.value } }
    val minutesLeft = viewModel.minutesLeftInChapter.collectAsState()
    val autoScroll = viewModel.autoScroll.collectAsState()
    val windowInfo = LocalWindowInfo.current
    // Mở thanh công cụ, menu, hộp thoại, bảng dưới hay thanh thông báo (cửa sổ mất focus) thì trang đứng yên.
    val isAutoScrolling = remember(windowInfo) {
        derivedStateOf {
            autoScroll.value.isOn && !autoScroll.value.isPaused &&
                !liveState.value.showControls && windowInfo.isWindowFocused
        }
    }
    val chapterNavigator = rememberReaderChapterNavigator()
    var showTocDrawer by remember { mutableStateOf(false) }
    val isBookReady = !uiState.isLoading && uiState.chapters.isNotEmpty()
    LaunchedEffect(textJump, isBookReady) {
        if (textJump != null && isBookReady) {
            viewModel.openTextMatch(textJump)
            onTextJumpHandled()
        }
    }
    val chapterNumber = remember(uiState.chapters, uiState.currentChapterIndex) {
        displayChapterNumber(uiState.chapters, uiState.currentChapterIndex)
    }
    var showSettingsSheet by remember { mutableStateOf(false) }

    val context = LocalContext.current
    val hostView = LocalView.current
    val lifecycleOwner = context as? LifecycleOwner
    var ttsService by remember { mutableStateOf<TtsService?>(null) }
    val window = (context as? android.app.Activity)?.window

    val currentBrightness = uiState.settings.brightness
    var draftBrightness by remember(currentBrightness) { mutableFloatStateOf(currentBrightness) }
    var showBrightnessHud by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()
    var hudHideJob by remember { mutableStateOf<Job?>(null) }

    val brightnessOutput = remember(draftBrightness) { calculateBrightnessOutput(draftBrightness) }
    KeepKeyboardOffPageEffect(window = context.findActivity()?.window)
    BrightnessWindowEffect(
        activity = context.findActivity(),
        hardwareBrightness = brightnessOutput.hardwareBrightness
    )

    DisposableEffect(lifecycleOwner) {
        if (lifecycleOwner == null) {
            onDispose { }
        } else {
            // Chỉ kiểm tra lại server khi thực sự quay lại từ nền, không phải ON_START đầu tiên lúc mở sách.
            var stoppedSinceStart = false
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_STOP -> {
                        stoppedSinceStart = true
                        viewModel.onReaderHidden()
                        viewModel.stopRecapSpeech(ttsService)
                        viewModel.stopCastPreview(ttsService)
                        viewModel.stopSuggestionPreview(ttsService)
                    }
                    Lifecycle.Event.ON_START -> if (stoppedSinceStart) {
                        stoppedSinceStart = false
                        viewModel.onReaderShownAgain()
                        viewModel.recheckRemoteProgressOnForeground()
                    }
                    else -> Unit
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                viewModel.pauseAutoScroll()
                viewModel.flushPendingProgress()
            }
        }
    }

    KeepScreenOnEffect(
        window = window,
        isAlwaysOn = uiState.settings.keepScreenOn,
        isAutoScrolling = isAutoScrolling
    )

    DisposableEffect(context) {
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                val binder = service as? TtsService.TtsBinder
                ttsService = binder?.getService()
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                ttsService = null
            }
        }
        val intent = Intent(context, TtsService::class.java)
        context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        onDispose {
            try {
                context.unbindService(connection)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    // Khai báo sau phần bind service để khi rời Reader thì dừng đọc trước lúc nhả service.
    DisposableEffect(ttsService) {
        val service = ttsService
        onDispose {
            viewModel.stopRecapSpeech(service)
            viewModel.stopCastPreview(service)
            viewModel.stopSuggestionPreview(service)
        }
    }

    val chapterBookmarks = remember(uiState.bookBookmarks, uiState.currentChapterIndex) {
        uiState.bookBookmarks.filter { it.chapterIndex == uiState.currentChapterIndex }
    }
    var bookmarksOnPage by remember { mutableStateOf(emptyList<Bookmark>()) }
    // Chỉ hỏi trang khi nút dấu trang đang hiện, và hỏi lại mỗi khi trang báo vị trí mới.
    LaunchedEffect(uiState.showControls, chapterBookmarks) {
        if (!uiState.showControls) return@LaunchedEffect
        val places = chapterBookmarks.map {
            ReaderTextPosition.fromLocator(it.cfi) ?: ReaderTextPosition(paragraphIndex = 0, fraction = 0f)
        }
        snapshotFlow {
            liveState.value.let { Triple(it.currentCfi, it.currentPageInChapter, it.totalPagesInChapter) }
        }.collectLatest {
            bookmarksOnPage = chapterNavigator.findPlacesOnPage(places).map(chapterBookmarks::get)
        }
    }

    val isChapterShown = !uiState.isLoading && uiState.displayedChapterHtml.isNotEmpty()
    LaunchedEffect(ttsService, isChapterShown) {
        val service = ttsService ?: return@LaunchedEffect
        if (isChapterShown) viewModel.startListeningIfRequested(service)
    }

    val readerBgColor = Color(uiState.settings.themeMode.pageColors().backgroundArgb)
    val (readerBarBgColor, readerContentColor) = when (uiState.settings.themeMode) {
        ReaderThemeMode.LIGHT -> Color(0xFFF1F5F9) to Color(0xFF0F172A)
        ReaderThemeMode.DARK -> Color(0xFF1E293B) to Color(0xFFF8FAFC)
        ReaderThemeMode.SEPIA -> Color(0xFFEFE0C2) to Color(0xFF3B2F23)
        ReaderThemeMode.PAPER -> Color(0xFFE5DDD0) to Color(0xFF2C2825)
        ReaderThemeMode.MIDNIGHT -> Color(0xFF18181B) to Color(0xFFE2E8F0)
    }
    val isDarkTheme =
        uiState.settings.themeMode in listOf(ReaderThemeMode.DARK, ReaderThemeMode.MIDNIGHT)

    // Màu nhấn lấy theo nền của trang đọc, không theo chế độ sáng/tối của app.
    val accentColors = LocalEpubProAccentColors.current
    val readerColorScheme =
        if (isDarkTheme) accentColors.darkColorScheme else accentColors.lightColorScheme
    val readerAccentColor = readerColorScheme.primary
    val appUsesLightBars = MaterialTheme.colorScheme.background.luminance() > 0.5f

    val currentStatusBarColor = if (uiState.showControls) readerBarBgColor else readerBgColor

    DisposableEffect(currentStatusBarColor, readerBgColor, isDarkTheme, appUsesLightBars) {
        val originalStatusBarColor = window?.statusBarColor
        val originalNavBarColor = window?.navigationBarColor
        val controller =
            window?.let { androidx.core.view.WindowCompat.getInsetsController(it, hostView) }

        if (window != null) {
            window.statusBarColor = currentStatusBarColor.toArgb()
            window.navigationBarColor = readerBgColor.toArgb()
            controller?.isAppearanceLightStatusBars = !isDarkTheme
            controller?.isAppearanceLightNavigationBars = !isDarkTheme
        }

        onDispose {
            if (window != null && originalStatusBarColor != null && originalNavBarColor != null) {
                window.statusBarColor = originalStatusBarColor
                window.navigationBarColor = originalNavBarColor
                // Trả icon thanh hệ thống theo theme app hiện tại, vì theme có thể đã đổi khi đang đọc.
                controller?.isAppearanceLightStatusBars = appUsesLightBars
                controller?.isAppearanceLightNavigationBars = appUsesLightBars
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(readerBgColor)
    ) {
        // Fullscreen Reader Content Layer (Never resizes when controls toggle)
        if (uiState.isLoading) {
            CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center),
                color = readerAccentColor
            )
        } else if (uiState.loadError != null) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = stringResource(R.string.reader_load_content_error),
                    style = MaterialTheme.typography.titleMedium,
                    color = readerContentColor
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = uiState.loadError.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = readerContentColor
                )
                Spacer(modifier = Modifier.height(16.dp))
                Button(
                    onClick = viewModel::retryLoad,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = readerColorScheme.primary,
                        contentColor = readerColorScheme.onPrimary
                    )
                ) {
                    Text(stringResource(R.string.reader_retry))
                }
            }
        } else if (uiState.chapters.isNotEmpty()) {
            if (uiState.displayedChapterHtml.isNotEmpty()) {
                val chapterHighlights = remember(uiState.bookHighlights, uiState.currentChapterIndex) {
                    uiState.bookHighlights.filter { it.chapterIndex == uiState.currentChapterIndex }
                }

                EpubProWebView(
                    htmlContent = uiState.displayedChapterHtml,
                    preSanitizedHtml = uiState.preSanitizedDisplayedHtml,
                    previousChapterHtml = uiState.previousChapterHtml,
                    nextChapterHtml = uiState.nextChapterHtml,
                    preSanitizedPreviousChapterHtml = uiState.sanitizedPreviousChapterHtml,
                    preSanitizedNextChapterHtml = uiState.sanitizedNextChapterHtml,
                    hasPreviousChapter = uiState.currentChapterIndex > 0,
                    hasNextChapter = uiState.currentChapterIndex < uiState.chapters.lastIndex || uiState.isWebNovel,
                    canOpenNextChapter = { viewModel.canGoToAdjacentChapter(forward = true) },
                    openingPosition = {
                        ReaderOpeningPosition(
                            page = liveState.value.initialPageRequest,
                            paragraphIndex = liveState.value.firstVisibleParagraphIndex,
                            paragraphFraction = liveState.value.firstVisibleParagraphFraction
                        )
                    },
                    chapterReloadToken = uiState.chapterReloadToken,
                    settings = uiState.settings,
                    pageBackgroundColor = readerBgColor.toArgb(),
                    accentColor = readerAccentColor.toArgb(),
                    filterPreferences = uiState.filterPreferences,
                    activeTtsChunk = { liveState.value.ttsPlayerState.activeChunk },
                    autoScrollSpeed = { if (isAutoScrolling.value) autoScroll.value.charactersPerMinute else 0 },
                    onAutoScrollFinished = viewModel::onAutoScrollFinished,
                    onPageTapped = viewModel::toggleControls,
                    onPageChanged = viewModel::updatePageMetrics,
                    onNextChapter = viewModel::nextChapter,
                    onPreviousChapter = viewModel::previousChapter,
                    onAdjacentChapterCommitted = viewModel::onAdjacentChapterCommitted,
                    chapterNavigator = chapterNavigator,
                    onNextChapterPrefetch = {
                        viewModel.prefetchChapter(uiState.currentChapterIndex + 1)
                    },
                    onPreviousChapterPrefetch = {
                        viewModel.prefetchChapter(uiState.currentChapterIndex - 1)
                    },
                    highlights = chapterHighlights,
                    onHighlightSelection = viewModel::highlightSelection,
                    onListenFromSelection = { selection -> viewModel.listenFrom(selection?.start, ttsService) },
                    onIdentifyCharacter = viewModel::openCharacterIntro,
                    onAskAboutSelection = viewModel::openStoryAskAbout,
                    onHighlightTapped = viewModel::openHighlight,
                    onLinkTapped = { href ->
                        when (val target = viewModel.openEpubLink(href)) {
                            is EpubLinkTarget.SameChapterFragment -> chapterNavigator.scrollToFragment(target.fragment)
                            is EpubLinkTarget.ExternalUrl -> {
                                runCatching {
                                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(target.url)).apply {
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                    context.startActivity(intent)
                                }
                            }
                            else -> Unit
                        }
                    },
                    onAddSelectionToFilter = viewModel::addSelectionToContentFilter,
                    onCfiChanged = viewModel::updateCfiPosition
                )
            }
        }

        // Lớp phủ siêu tối Extra Dim (Không chặn cảm ứng)
        ExtraDimOverlay(alpha = brightnessOutput.extraDimAlpha)

        // Cảm biến vuốt mép trái để tăng giảm độ sáng nhanh
        BrightnessEdgeSensor(
            onBrightnessDelta = { delta ->
                val next = (draftBrightness + delta).coerceIn(0.0f, 1.0f)
                draftBrightness = next
                showBrightnessHud = true
                hudHideJob?.cancel()
                hudHideJob = coroutineScope.launch {
                    delay(1200)
                    showBrightnessHud = false
                }
            },
            onDragEnd = {
                viewModel.updateSettings(uiState.settings.copy(brightness = draftBrightness))
            },
            modifier = Modifier
                .fillMaxHeight()
                .width(36.dp)
                .align(Alignment.CenterStart)
        )

        // HUD thông báo độ sáng nổi ở trung tâm màn hình
        BrightnessHud(
            visible = showBrightnessHud,
            brightness = draftBrightness,
            modifier = Modifier.align(Alignment.Center)
        )

        ChapterPullHint(
            navigator = chapterNavigator,
            hasPreviousChapter = uiState.currentChapterIndex > 0,
            hasNextChapter = uiState.currentChapterIndex < uiState.chapters.lastIndex || uiState.isWebNovel,
            containerColor = readerBarBgColor,
            contentColor = readerContentColor,
            accentColor = readerAccentColor
        )

        // Floating Top Header Bar Overlay
        AnimatedVisibility(
            visible = uiState.showControls,
            enter = fadeIn() + slideInVertically(initialOffsetY = { -it }),
            exit = fadeOut() + slideOutVertically(targetOffsetY = { -it }),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            ReaderTopBar(
                title = uiState.book?.title,
                isAiActive = uiState.contentVersion == ReaderContentVersion.AI || uiState.isAiProcessing,
                isListening = uiState.isTtsSpeaking,
                isBookmarked = bookmarksOnPage.isNotEmpty(),
                isWebNovel = uiState.isWebNovel,
                isLoadingMoreChapters = uiState.isAppendingChapters,
                isHorizontal = uiState.settings.isHorizontalPagination,
                isAutoScrollOn = autoScroll.value.isOn,
                containerColor = readerBarBgColor,
                contentColor = readerContentColor,
                accentColor = readerAccentColor,
                onNavigateBack = onNavigateBack,
                onAiClick = viewModel::openAiBottomSheet,
                onListenClick = viewModel::onTtsIconButtonClicked,
                onBookmarkClick = { viewModel.toggleBookmark(bookmarksOnPage) },
                onTocClick = { showTocDrawer = true },
                onSearchClick = { uiState.book?.let { onOpenSearch(it.id, null) } },
                onRecapClick = viewModel::openStoryRecap,
                issueCount = viewModel.storyIssueCount.collectAsState().value,
                onAskClick = viewModel::openStoryAsk,
                onCheckClick = viewModel::openStoryCheck,
                onSuggestionsClick = viewModel::openSuggestionSheet,
                onBookBibleClick = {
                    onOpenBookBible(uiState.book?.id.orEmpty(), uiState.currentChapterIndex + 1)
                },
                onLoadMoreChaptersClick = viewModel::loadMoreWebChapters,
                onConvertClick = viewModel::openConvertSheet,
                onAutoScrollClick = { viewModel.toggleAutoScroll(ttsService) },
                onDisplaySettingsClick = { showSettingsSheet = true }
            )
        }

        // Floating Bottom Navigation Bar Overlay
        var bottomBarHeightPx by remember { mutableIntStateOf(0) }
        AnimatedVisibility(
            visible = uiState.showControls,
            enter = fadeIn() + slideInVertically(initialOffsetY = { it }),
            exit = fadeOut() + slideOutVertically(targetOffsetY = { it }),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .onSizeChanged { if (it.height > 0) bottomBarHeightPx = it.height }
        ) {
            ReaderBottomBar(
                liveState = liveState,
                minutesLeft = minutesLeft,
                chapterNumber = chapterNumber,
                returnChapterNumber = uiState.activeReturnPoint?.let { point ->
                    remember(uiState.chapters, point) { displayChapterNumber(uiState.chapters, point.chapterIndex) }
                },
                showProgress = uiState.settings.showStatusBar,
                hasPreviousChapter = uiState.currentChapterIndex > 0,
                hasNextChapter = uiState.currentChapterIndex < uiState.chapters.size - 1 || uiState.isWebNovel,
                containerColor = readerBarBgColor,
                contentColor = readerContentColor,
                accentColor = readerAccentColor,
                onReturnClick = viewModel::returnToReadingPoint,
                // Đi qua màn che PixelCopy của WebView để không nháy trắng khi nạp chương mới.
                onPreviousChapter = {
                    if (viewModel.canGoToAdjacentChapter(forward = false) && !chapterNavigator.goToPreviousChapter()) {
                        viewModel.previousChapter()
                    }
                },
                onNextChapter = {
                    // Chương chưa có thì không tạo màn che chuyển chương, chỉ yêu cầu lấy từ trang nguồn.
                    if (!viewModel.canGoToAdjacentChapter(forward = true) || !chapterNavigator.goToNextChapter()) {
                        viewModel.nextChapter()
                    }
                },
                onJumpStarted = viewModel::onPageJumpStarted,
                onPageChange = chapterNavigator::goToPage,
                onJumpFinished = viewModel::onPageJumpFinished
            )
        }

        AnimatedVisibility(
            visible = !uiState.showControls && uiState.settings.showStatusBar,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomEnd)
        ) {
            ReaderProgressText(
                liveState = liveState,
                minutesLeft = minutesLeft,
                chapterNumber = chapterNumber,
                showChapterWithPage = false,
                color = readerContentColor.copy(alpha = 0.7f),
                textAlign = TextAlign.End,
                modifier = Modifier
                    .navigationBarsPadding()
                    .then(
                        // Cuộn dọc: chữ của trang chạy bên dưới dòng này nên cần nền che lại cho đọc được.
                        if (uiState.settings.isHorizontalPagination) {
                            Modifier
                        } else {
                            Modifier
                                .fillMaxWidth()
                                .background(readerBgColor)
                        }
                    )
                    .padding(end = 10.dp),
                style = MaterialTheme.typography.labelSmall
            )
        }

        if (showTocDrawer) {
            TocBottomSheet(
                chapters = uiState.chapters,
                currentChapterIndex = uiState.currentChapterIndex,
                onChapterClick = { index ->
                    viewModel.onTocChapterSelected(index)
                    showTocDrawer = false
                },
                onSearchContent = { query ->
                    showTocDrawer = false
                    uiState.book?.let { onOpenSearch(it.id, query) }
                },
                bookmarks = uiState.bookBookmarks,
                bookmarkExcerpts = uiState.bookmarkExcerpts,
                highlights = uiState.bookHighlights,
                onBookmarksShown = viewModel::loadBookmarkExcerpts,
                onPlaceClick = { chapterIndex, locator ->
                    viewModel.openSavedPlace(chapterIndex, locator)
                    showTocDrawer = false
                },
                onDismiss = { showTocDrawer = false }
            )
        }

        if (showSettingsSheet) {
            ModalBottomSheet(onDismissRequest = { showSettingsSheet = false }) {
                ReaderSettingsContent(
                    settings = uiState.settings,
                    onSettingsChanged = viewModel::updateSettings
                )
            }
        }

        if (uiState.showAiBottomSheet) {
            AiVietnameseBottomSheet(
                uiState = uiState,
                chapterTitle = uiState.chapters
                    .getOrNull(uiState.currentChapterIndex)
                    ?.title
                    ?: stringResource(R.string.reader_chapter_number_format, uiState.currentChapterIndex + 1),
                onDismiss = viewModel::dismissAiBottomSheet,
                onSaveConfiguration = viewModel::saveAiConfiguration,
                onTestConnection = viewModel::testAiConnection,
                onClearApiKey = viewModel::clearAiApiKey,
                onSelectVersion = viewModel::setContentVersion,
                onStartPolish = viewModel::startAiPolish,
                onCancelPolish = viewModel::cancelAiPolish,
                onDeleteChapter = viewModel::deleteCurrentAiChapter,
                onSaveRule = viewModel::saveAiRule,
                onDeleteRule = viewModel::deleteAiRule
            )
        }

        if (uiState.showConvertSheet) {
            ConvertBottomSheet(
                enabled = uiState.convertEnabled,
                hasDictionary = uiState.convertHasDictionary,
                names = uiState.convertNames,
                onDismiss = viewModel::dismissConvertSheet,
                onToggle = viewModel::setConvertEnabled,
                onSaveName = viewModel::saveConvertName,
                onDeleteName = viewModel::deleteConvertName
            )
        }

        val webNovelError = uiState.webNovelMessageRes == R.string.web_novel_download_failed ||
            uiState.webNovelMessageRes == R.string.reader_web_partial
        if (webNovelError) {
            AlertDialog(
                onDismissRequest = viewModel::consumeWebNovelMessage,
                text = { Text(stringResource(uiState.webNovelMessageRes!!, uiState.webNovelMessageArg)) },
                confirmButton = {
                    TextButton(onClick = {
                        viewModel.consumeWebNovelMessage()
                        viewModel.loadMoreWebChapters()
                    }) { Text(stringResource(R.string.reader_web_retry)) }
                },
                dismissButton = {
                    Row {
                        uiState.webNovelFailedUrl?.let { url ->
                            TextButton(onClick = { viewModel.consumeWebNovelMessage(); onOpenWebChapter(url, viewModel.bookId) }) {
                                Text(stringResource(R.string.reader_web_open_source))
                            }
                        }
                        TextButton(onClick = viewModel::consumeWebNovelMessage) { Text(stringResource(R.string.action_cancel)) }
                    }
                }
            )
        }
        if (uiState.isLoadingNextWebChapter) {
            AlertDialog(
                onDismissRequest = viewModel::cancelNextWebChapter,
                title = { Text(stringResource(R.string.reader_web_next_loading)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(stringResource(R.string.reader_web_next_loading_desc))
                    }
                },
                confirmButton = {
                    TextButton(onClick = viewModel::cancelNextWebChapter) { Text(stringResource(R.string.action_cancel)) }
                }
            )
        }
        uiState.webVerifyUrl?.let { url ->
            AlertDialog(
                onDismissRequest = viewModel::cancelNextWebChapter,
                title = { Text(stringResource(R.string.reader_web_verify_title)) },
                text = { Text(stringResource(R.string.reader_web_verify_message)) },
                confirmButton = {
                    TextButton(onClick = {
                        viewModel.onVerifyPageOpened()
                        onOpenWebChapter(url, viewModel.bookId)
                    }) { Text(stringResource(R.string.reader_web_verify_open)) }
                },
                dismissButton = {
                    TextButton(onClick = viewModel::cancelNextWebChapter) { Text(stringResource(R.string.action_cancel)) }
                }
            )
        }
        uiState.remoteSyncPrompt?.let { prompt ->
            AlertDialog(
                onDismissRequest = viewModel::dismissRemoteSyncPrompt,
                title = { Text(stringResource(R.string.reader_sync_prompt_title)) },
                text = {
                    Text(
                        stringResource(
                            R.string.reader_sync_prompt_message,
                            prompt.chapterNumber
                        )
                    )
                },
                confirmButton = {
                    TextButton(onClick = viewModel::acceptRemoteSyncPrompt) {
                        Text(stringResource(R.string.reader_sync_prompt_confirm))
                    }
                },
                dismissButton = {
                    TextButton(onClick = viewModel::dismissRemoteSyncPrompt) {
                        Text(stringResource(R.string.action_cancel))
                    }
                }
            )
        }
        LaunchedEffect(viewModel) { viewModel.onReaderShown() }
        LaunchedEffect(uiState.webNovelMessageRes) {
            uiState.webNovelMessageRes?.let { messageRes ->
                if (webNovelError) return@let
                Toast.makeText(
                    context,
                    context.getString(messageRes, uiState.webNovelMessageArg),
                    Toast.LENGTH_SHORT
                ).show()
                viewModel.consumeWebNovelMessage()
            }
        }

        LaunchedEffect(uiState.convertMessageRes) {
            uiState.convertMessageRes?.let { messageRes ->
                Toast.makeText(context, context.getString(messageRes), Toast.LENGTH_LONG).show()
                viewModel.consumeConvertMessage()
            }
        }

        LaunchedEffect(uiState.bookmarkMessageRes) {
            uiState.bookmarkMessageRes?.let { messageRes ->
                Toast.makeText(context, context.getString(messageRes), Toast.LENGTH_SHORT).show()
                viewModel.consumeBookmarkMessage()
            }
        }

        LaunchedEffect(viewModel) {
            snapshotFlow { autoScroll.value.messageRes }.filterNotNull().collect { messageRes ->
                Toast.makeText(context, context.getString(messageRes), Toast.LENGTH_LONG).show()
                viewModel.consumeAutoScrollMessage()
            }
        }

        LaunchedEffect(uiState.convertSuggested) {
            if (uiState.convertSuggested) {
                Toast.makeText(context, context.getString(R.string.convert_suggestion), Toast.LENGTH_LONG).show()
                // Sự kiện một lần: tiêu thụ ngay để quay lại Reader từ màn hình khác không hiện lại.
                viewModel.consumeConvertSuggestion()
            }
        }

        uiState.openedHighlight?.let { highlight ->
            HighlightBottomSheet(
                highlight = highlight,
                onDismiss = { note -> viewModel.closeHighlight(highlight, note) },
                onListen = { note ->
                    viewModel.closeHighlight(highlight, note)
                    viewModel.listenFrom(ReaderTextPosition.fromLocator(highlight.startCfi), ttsService)
                },
                onDelete = {
                    viewModel.deleteHighlight(highlight.id)
                }
            )
        }
        uiState.replaceTextPattern?.let { pattern ->
            ReplaceTextBottomSheet(
                initialPattern = pattern,
                onDismiss = {
                    ttsService?.endReadingTrial()
                    viewModel.dismissReplaceTextBottomSheet()
                },
                onListen = { reading -> viewModel.previewPronunciation(reading, ttsService) },
                findExisting = viewModel::existingReplaceRule,
                findSample = viewModel::findReadingSample,
                onListenSample = { sample, word, reading, isBookOnly ->
                    viewModel.previewReadingSample(sample, word, reading, isBookOnly, ttsService)
                },
                onSaveRule = { targetPattern, replacement, isRegex, isSpeechOnly, isBookOnly ->
                    viewModel.saveReplaceRule(targetPattern, replacement, isRegex, isSpeechOnly, isBookOnly)
                    Toast.makeText(
                        context,
                        context.getString(R.string.replace_text_saved_toast),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            )
        }
        // Thanh tự cuộn và thanh nghe nhỏ nổi ở đáy màn. Thanh dưới cao thấp tùy có dòng "Về chỗ vừa đọc" hay không,
        // nên đặt hai thanh này theo chiều cao thật.
        val hasListeningSession = liveState.select { it.ttsPlayerState !is TtsPlayerState.Idle }
        val bottomBarHeight = with(LocalDensity.current) { bottomBarHeightPx.toDp() }
        val otherDeviceOffer by viewModel.otherDeviceOffer.collectAsState()
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = if (uiState.showControls) bottomBarHeight else 12.dp)
        ) {
            AutoScrollBar(
                autoScroll = autoScroll,
                isRunning = isAutoScrolling,
                containerColor = readerBarBgColor,
                contentColor = readerContentColor,
                onChangeSpeed = viewModel::changeAutoScrollSpeed,
                onPause = viewModel::pauseAutoScroll,
                onResume = viewModel::resumeAutoScroll,
                onClose = viewModel::stopAutoScroll
            )
            otherDeviceOffer?.takeIf {
                !uiState.showControls && !uiState.showTtsPlayerScreen && !uiState.isLoading &&
                    uiState.loadError == null && !autoScroll.value.isOn && uiState.remoteSyncPrompt == null
            }?.let { offer ->
                ListeningPlaceCard(
                    chapterTitle = uiState.chapters.getOrNull(offer.place.point.chapterIndex)?.title.orEmpty(),
                    otherDeviceName = offer.deviceName,
                    containerColor = readerBarBgColor,
                    contentColor = readerContentColor,
                    accentColor = readerAccentColor,
                    onReadThere = viewModel::readAtOtherDevicePlace,
                    onContinueListening = { viewModel.listenAtOtherDevicePlace(ttsService) },
                    onListenFromTimerStart = null,
                    onDismiss = viewModel::dismissOtherDeviceOffer,
                    modifier = Modifier
                        .navigationBarsPadding()
                        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
                )
            }
            if (!uiState.showTtsPlayerScreen && hasListeningSession) {
                ReaderMiniPlayerBar(
                    liveState = liveState,
                    onExpand = viewModel::openTtsPlayerScreen,
                    onPlayPause = { viewModel.toggleTtsPlayback(ttsService) },
                    onClose = { viewModel.stopTtsPlayback(ttsService) }
                )
            }
        }

        // Thẻ nhắc khi vừa mở sách; nhường chỗ cho mọi thanh và hộp thoại đồng bộ.
        val daysSinceLastRead = uiState.daysSinceLastRead
        val listeningOffer = uiState.listeningOffer
        val canShowOpeningCard = !uiState.showControls && !uiState.isLoading &&
            uiState.loadError == null && !autoScroll.value.isOn && !hasListeningSession &&
            uiState.remoteSyncPrompt == null && otherDeviceOffer == null
        if (listeningOffer != null && canShowOpeningCard) {
            ListeningPlaceCard(
                chapterTitle = uiState.chapters.getOrNull(listeningOffer.point.chapterIndex)?.title.orEmpty(),
                containerColor = readerBarBgColor,
                contentColor = readerContentColor,
                accentColor = readerAccentColor,
                onReadThere = viewModel::readAtListeningPlace,
                onContinueListening = { viewModel.listenAt(listeningOffer.point, ttsService) },
                onListenFromTimerStart = listeningOffer.sleepTimerStart?.let { start ->
                    { viewModel.listenFromSleepTimerStart(start, ttsService) }
                },
                onDismiss = viewModel::dismissListeningOffer,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(start = 16.dp, end = 16.dp, bottom = 28.dp)
            )
        } else if (daysSinceLastRead != null && canShowOpeningCard) {
            ComeBackCard(
                days = daysSinceLastRead,
                containerColor = readerBarBgColor,
                contentColor = readerContentColor,
                accentColor = readerAccentColor,
                onReview = viewModel::openStoryRecap,
                onDismiss = viewModel::dismissComeBackCard,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    // Chừa dòng tiến độ ở đáy trang.
                    .padding(start = 16.dp, end = 16.dp, bottom = 28.dp)
            )
        }

        uiState.storyRecap?.let { recapState ->
            StoryRecapSheet(
                state = recapState,
                isSpeaking = uiState.isRecapSpeaking,
                onListenClick = ttsService?.let { service -> { viewModel.toggleRecapSpeech(service) } },
                onAiClick = { viewModel.summarizeWithAi(ttsService) },
                onDismiss = { viewModel.closeStoryRecap(ttsService) }
            )
        }

        uiState.suggestionSheet?.let { suggestionState ->
            val playerState = liveState.select { it.ttsPlayerState }
            val isBookPlaying = playerState is TtsPlayerState.Playing || playerState is TtsPlayerState.Preparing
            SuggestionSheet(
                state = suggestionState.copy(canResumeBook = suggestionState.canResumeBook && !isBookPlaying),
                actions = SuggestionSheetActions(
                    onToggle = viewModel::toggleSuggestion,
                    onApply = {
                        // Dòng đang nghe thử có thể biến mất cùng nút dừng của nó.
                        viewModel.stopSuggestionPreview(ttsService)
                        viewModel.applySuggestions()
                    },
                    onDismissSelected = {
                        viewModel.stopSuggestionPreview(ttsService)
                        viewModel.dismissSelectedSuggestions()
                    },
                    onApplyChoice = viewModel::confirmApplySuggestions,
                    onCancelChoice = viewModel::cancelApplySuggestions,
                    onRetry = viewModel::openSuggestionSheet,
                    onSelectTab = { viewModel.selectSuggestionTab(it, ttsService) },
                    onEditReading = viewModel::editReading,
                    onPreview = { viewModel.toggleSuggestionPreview(it, ttsService) },
                    onResumeBook = { viewModel.resumeBookAfterSuggestionPreview(ttsService) }
                ),
                onDismiss = { viewModel.closeSuggestionSheet(ttsService) }
            )
        }

        uiState.characterIntro?.let { introState ->
            CharacterIntroSheet(
                state = introState,
                onQuoteClick = viewModel::openCharacterQuote,
                onDismiss = viewModel::closeCharacterIntro
            )
        }

        viewModel.storyAsk.collectAsState().value?.let { askState ->
            StoryAskSheet(
                state = askState,
                actions = remember(viewModel) {
                    StoryAskActions(
                        onAsk = viewModel::askStory,
                        onAiAllowedChange = viewModel::allowAskAi,
                        onSharedChange = viewModel::shareReadHistory,
                        onMarkEarlierRead = viewModel::markEarlierRead,
                        onPassageClick = viewModel::openStoryPassage,
                        onShowQuestion = viewModel::showStoryQuestion,
                        onDeleteQuestion = viewModel::deleteStoryQuestion,
                        onClearHistory = viewModel::clearStoryQuestions
                    )
                },
                onDismiss = viewModel::closeStoryAsk
            )
        }

        viewModel.storyCheck.collectAsState().value?.let { checkState ->
            StoryCheckSheet(
                state = checkState,
                actions = remember(viewModel) {
                    StoryCheckActions(
                        onRescan = viewModel::rescanStory,
                        onOpen = viewModel::openStoryIssue,
                        onIgnoreChange = viewModel::setStoryIssueIgnored,
                        onReport = viewModel::previewStoryReport,
                        onSendReport = viewModel::sendStoryReport,
                        onCancelReport = viewModel::cancelStoryReport,
                        onReload = viewModel::reloadStoryChapter,
                        onAcceptReload = viewModel::acceptReloadedChapter,
                        onCancelReload = viewModel::cancelReloadedChapter
                    )
                },
                onDismiss = viewModel::closeStoryCheck
            )
        }

        // Tts Setup Bottom Sheet
        val voiceScope = if (uiState.showTtsSetupBottomSheet) viewModel.voiceScope.collectAsState().value else null
        if (voiceScope != null) {
            TtsSetupBottomSheet(
                currentSettings = uiState.ttsSettings,
                scope = voiceScope,
                onGetAvailableVoices = { isAiVoice, language ->
                    ttsService?.getAvailableVoices(isAiVoice, language) ?: emptyList()
                },
                onDismiss = viewModel::dismissTtsSetupBottomSheet,
                onPreviewVoice = { draftSettings ->
                    ttsService?.speakPreview(
                        sampleText = context.getString(
                            if (draftSettings.language == "en") {
                                R.string.tts_preview_sample_text_en
                            } else {
                                R.string.tts_preview_sample_text
                            }
                        ),
                        settings = draftSettings
                    )
                },
                onPreviewRhythm = { ttsService?.previewRhythm(it) },
                onPreviewLine = { line, lineSettings, onStarted, onFinished ->
                    ttsService?.speakPreview(listOf(line), lineSettings, onStarted, onFinished) ?: onFinished()
                },
                onStopPreview = { ttsService?.stopPreview() },
                onStartListening = { newSettings, isBookOnly ->
                    viewModel.onStartListeningFromSetup(newSettings, isBookOnly, ttsService)
                }
            )
        }

        // Fullscreen Tts Audio Player Dialog / Screen
        if (uiState.showTtsPlayerScreen && !uiState.showTtsSetupBottomSheet)
            ListeningPlayerDialog(onDismissRequest = viewModel::closeTtsPlayerScreen) {
                val listeningPlace by viewModel.listeningPlace.collectAsState()
                val shownParagraph = liveState.select { it.firstVisibleParagraphIndex }
                val sleepTimer by remember(ttsService) {
                    ttsService?.sleepTimerState ?: MutableStateFlow(SleepTimerState())
                }.collectAsState()
                val playerState = liveState.select { it.ttsPlayerState }
                val listeningChapterIndex = when (playerState) {
                    is TtsPlayerState.Preparing -> playerState.chapterIndex
                    is TtsPlayerState.Playing -> playerState.chapterIndex
                    is TtsPlayerState.Paused -> playerState.chapterIndex
                    else -> uiState.currentChapterIndex
                }
                // Đã nghe xong hoặc chưa nghe: service còn giữ số liệu của chương cũ, và chuyển chương là việc của màn đọc.
                val isListening = playerState !is TtsPlayerState.Idle
                val missedSuggestion = missedSentencesSuggestion(ttsService, uiState.book?.id)
                TtsAudioPlayerScreen(
                    bookTitle = uiState.book?.title ?: stringResource(R.string.tts_default_book_title),
                    author = uiState.book?.displayAuthor.orEmpty(),
                    coverPath = uiState.book?.coverPath,
                    chapterTitle = uiState.chapters.getOrNull(listeningChapterIndex)?.title.orEmpty(),
                    hasNextChapter = listeningChapterIndex < uiState.chapters.lastIndex,
                    playerState = playerState,
                    settings = uiState.ttsSettings,
                    sleepTimer = sleepTimer,
                    timeline = { ttsService?.takeIf { isListening }?.timeline() ?: TtsTimeline() },
                    onCollapse = viewModel::closeTtsPlayerScreen,
                    onPlayPause = { viewModel.toggleTtsPlayback(ttsService) },
                    onSkipNext = { viewModel.nextTtsChunk(ttsService) },
                    onSkipPrevious = { viewModel.prevTtsChunk(ttsService) },
                    onOpenSetup = { viewModel.openTtsSetupBottomSheet() },
                    onSelectSleepTimer = { option, chapters -> ttsService?.setSleepTimer(option, chapters) },
                    onSeek = { positionMs -> ttsService?.seekToPosition(positionMs) },
                    onPreviousChapter = {
                        if (isListening) {
                            ttsService?.previousChapter()
                        } else if (listeningChapterIndex > 0) {
                            viewModel.onChapterSelected(listeningChapterIndex - 1)
                        }
                    },
                    onNextChapter = {
                        if (isListening) {
                            ttsService?.nextChapter()
                        } else {
                            viewModel.onChapterSelected(listeningChapterIndex + 1)
                        }
                    },
                    onOpenHistory = viewModel::openListeningHistory,
                    onOpenCast = {
                        val settings = uiState.ttsSettings
                        viewModel.openCastSheet(settings.playableDialogueVoice(settings.voiceId) != null)
                    },
                    suggestions = listOfNotNull(missedSuggestion) + playerSuggestions(
                        place = listeningPlace,
                        totalChapters = uiState.chapters.size,
                        isIdle = playerState is TtsPlayerState.Idle,
                        isAtPlace = { !it.isAwayFrom(uiState.currentChapterIndex, shownParagraph) },
                        chapterTitleOf = { uiState.chapters.getOrNull(it)?.title.orEmpty() },
                        otherDevicePlace = otherDeviceOffer?.place,
                        onListenOtherDevice = { viewModel.listenAtOtherDevicePlace(ttsService) },
                        onListen = { viewModel.listenAt(it, ttsService) },
                        onListenFromTimerStart = { viewModel.listenFromSleepTimerStart(it, ttsService) }
                    )
                )
                uiState.castSheet?.let { castState ->
                    val settings = uiState.ttsSettings
                    val voices = remember(ttsService, settings.isAiVoice, settings.voiceId) {
                        ttsService?.getAvailableVoices(true, "vi")
                            ?.filter { settings.playableDialogueVoice(it.id) != null }
                            .orEmpty()
                    }
                    val isBookPlaying = playerState is TtsPlayerState.Playing ||
                        playerState is TtsPlayerState.Preparing
                    CastVoiceSheet(
                        state = castState.copy(canResumeBook = castState.canResumeBook && !isBookPlaying),
                        voices = voices,
                        actions = CastSheetActions(
                            onVoiceSelected = viewModel::assignCastVoice,
                            onPreview = { name, voiceId -> viewModel.toggleCastPreview(name, voiceId, ttsService) },
                            onStopPreview = { viewModel.stopCastPreview(ttsService) },
                            onMerge = { from, into ->
                                // Dòng đang nghe thử biến mất cùng nút dừng của nó.
                                viewModel.stopCastPreview(ttsService)
                                viewModel.mergeCastNames(from, into)
                            },
                            onSplit = viewModel::splitCastAlias,
                            onRemove = {
                                viewModel.stopCastPreview(ttsService)
                                viewModel.removeCastName(it)
                            },
                            onAdd = viewModel::addCastName,
                            onResumeBook = { viewModel.resumeBookAfterCastPreview(ttsService) },
                            onOpenSetup = {
                                viewModel.closeCastSheet(ttsService)
                                viewModel.openTtsSetupBottomSheet()
                            }
                        ),
                        onDismiss = { viewModel.closeCastSheet(ttsService) }
                    )
                }
                uiState.listeningHistory?.let { marks ->
                    ListeningHistorySheet(
                        marks = marks,
                        chapterTitleOf = { uiState.chapters.getOrNull(it)?.title.orEmpty() },
                        onSelect = { viewModel.listenAgainFrom(it, ttsService) },
                        onDismiss = viewModel::closeListeningHistory
                    )
                }
            }
    }
}

/**
 * Giữ màn hình sáng khi người đọc đặt luôn sáng, hoặc trong lúc trang tự cuộn vì lúc đó không ai chạm vào màn hình.
 *
 * @param window Cửa sổ của Activity, `null` khi không có.
 * @param isAlwaysOn Cài đặt luôn giữ sáng khi đọc.
 * @param isAutoScrolling `true` khi trang đang tự cuộn.
 */
@Composable
private fun KeepScreenOnEffect(window: Window?, isAlwaysOn: Boolean, isAutoScrolling: State<Boolean>) {
    val isKeptOn = isAlwaysOn || isAutoScrolling.value
    DisposableEffect(window, isKeptOn) {
        if (isKeptOn) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
}

@Composable
fun ReaderSettingsContent(
    settings: ReaderSettings,
    onSettingsChanged: (ReaderSettings) -> Unit
) {
    var draftBrightness by remember(settings.brightness) { mutableFloatStateOf(settings.brightness) }
    var draftPageTurnSpeedMs by remember(settings.pageTurnSpeedMs) { mutableIntStateOf(settings.pageTurnSpeedMs) }
    var draftFontSizeSp by remember(settings.fontSizeSp) { mutableFloatStateOf(settings.fontSizeSp) }
    var draftMarginTopDp by remember(settings.marginTopDp) { mutableIntStateOf(settings.marginTopDp) }
    var draftMarginBottomDp by remember(settings.marginBottomDp) { mutableIntStateOf(settings.marginBottomDp) }
    var draftMarginLeftDp by remember(settings.marginLeftDp) { mutableIntStateOf(settings.marginLeftDp) }
    var draftMarginRightDp by remember(settings.marginRightDp) { mutableIntStateOf(settings.marginRightDp) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 16.dp)
    ) {
        Text(
            stringResource(R.string.reader_settings_title),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold
        )

        Spacer(modifier = Modifier.height(20.dp))

        // --- SECTION 1: Chế độ đọc ---
        SettingSectionHeader(
            title = stringResource(R.string.reading_defaults_section_mode),
            icon = Icons.Default.MenuBook
        )
        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.reader_horizontal_scroll),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    stringResource(R.string.reader_horizontal_scroll_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = settings.isHorizontalPagination,
                onCheckedChange = { isHorizontal ->
                    onSettingsChanged(
                        settings.copy(
                            isHorizontalPagination = isHorizontal,
                            readingMode = if (isHorizontal) {
                                com.epubpro.domain.model.ReadingMode.FLIP
                            } else {
                                com.epubpro.domain.model.ReadingMode.SCROLL
                            }
                        )
                    )
                }
            )
        }

        if (settings.isHorizontalPagination) {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = stringResource(R.string.page_turn_speed_format, draftPageTurnSpeedMs),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Slider(
                value = draftPageTurnSpeedMs.toFloat(),
                onValueChange = { draftPageTurnSpeedMs = it.toInt() },
                onValueChangeFinished = {
                    onSettingsChanged(settings.copy(pageTurnSpeedMs = draftPageTurnSpeedMs))
                },
                valueRange = MIN_PAGE_TURN_SPEED_MS.toFloat()..MAX_PAGE_TURN_SPEED_MS.toFloat(),
                colors = epubProSliderColors()
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val speedLabels = listOf(
                    R.string.page_turn_speed_fast,
                    R.string.page_turn_speed_medium,
                    R.string.page_turn_speed_slow
                )
                PAGE_TURN_SPEED_PRESETS_MS.zip(speedLabels)
                    .forEach { (speed, nameRes) ->
                        FilterChip(
                            selected = draftPageTurnSpeedMs == speed,
                            onClick = {
                                draftPageTurnSpeedMs = speed
                                onSettingsChanged(settings.copy(pageTurnSpeedMs = speed))
                            },
                            label = {
                                Text(
                                    stringResource(
                                        R.string.page_turn_speed_option_format,
                                        stringResource(nameRes),
                                        speed
                                    ),
                                    fontSize = 11.sp
                                )
                            },
                            modifier = Modifier.weight(1f),
                            colors = epubProFilterChipColors()
                        )
                    }
            }
        }

        HorizontalDivider(
            modifier = Modifier.padding(vertical = 16.dp),
            thickness = DividerDefaults.Thickness,
            color = MaterialTheme.colorScheme.outlineVariant
        )

        // --- SECTION 2: Phông chữ & Kiểu chữ ---
        SettingSectionHeader(
            title = stringResource(R.string.reader_font_family),
            icon = Icons.Default.TextFields
        )
        Spacer(modifier = Modifier.height(10.dp))

        Text(
            stringResource(R.string.reader_font_family),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val fonts = listOf(
                "serif" to R.string.reading_defaults_font_serif,
                "sans-serif" to R.string.reading_defaults_font_sans,
                "monospace" to R.string.reading_defaults_font_mono
            )
            fonts.forEach { (fontFamily, labelRes) ->
                FontFamilyChip(
                    label = stringResource(labelRes),
                    isSelected = settings.fontFamily.equals(fontFamily, ignoreCase = true),
                    onClick = { onSettingsChanged(settings.copy(fontFamily = fontFamily)) }
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        val formattedFontSize = if (draftFontSizeSp % 1f == 0f) {
            "${draftFontSizeSp.toInt()}"
        } else {
            "%.1f".format(java.util.Locale.US, draftFontSizeSp)
        }
        Text(
            stringResource(R.string.reader_font_size_format, formattedFontSize),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )
        Slider(
            value = draftFontSizeSp,
            onValueChange = { draftFontSizeSp = kotlin.math.round(it * 2f) / 2f },
            onValueChangeFinished = { onSettingsChanged(settings.copy(fontSizeSp = draftFontSizeSp)) },
            valueRange = 12f..32f,
            steps = 39,
            colors = epubProSliderColors()
        )

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            stringResource(R.string.reader_line_spacing),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                1.2f to "1.2x",
                1.5f to "1.5x",
                1.8f to "1.8x",
                2.0f to "2.0x"
            ).forEach { (ratio, label) ->
                FilterChip(
                    selected = settings.lineHeightRatio == ratio,
                    onClick = { onSettingsChanged(settings.copy(lineHeightRatio = ratio)) },
                    label = { Text(label) },
                    modifier = Modifier.weight(1f),
                    colors = epubProFilterChipColors()
                )
            }
        }

        HorizontalDivider(
            modifier = Modifier.padding(vertical = 16.dp),
            thickness = DividerDefaults.Thickness,
            color = MaterialTheme.colorScheme.outlineVariant
        )

        // --- SECTION 3: Phông nền & Màu sắc ---
        SettingSectionHeader(
            title = stringResource(R.string.profile_appearance_title),
            icon = Icons.Default.Palette
        )
        Spacer(modifier = Modifier.height(10.dp))

        // Độ sáng màn hình đọc sách
        val brightnessPercent = (draftBrightness * 100).toInt()
        val brightnessLabel = if (draftBrightness < EXTRA_DIM_THRESHOLD) {
            stringResource(R.string.reader_brightness_extra_dim_format, brightnessPercent)
        } else {
            stringResource(R.string.reader_brightness_percent_format, brightnessPercent)
        }
        Text(
            text = brightnessLabel,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(
                imageVector = if (draftBrightness < EXTRA_DIM_THRESHOLD) Icons.Default.Nightlight else Icons.Default.BrightnessLow,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Slider(
                value = draftBrightness,
                onValueChange = { draftBrightness = it },
                onValueChangeFinished = {
                    onSettingsChanged(settings.copy(brightness = draftBrightness))
                },
                valueRange = 0.0f..1.0f,
                modifier = Modifier.weight(1f),
                colors = epubProSliderColors()
            )
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                imageVector = Icons.Default.BrightnessHigh,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ThemeChip(
                stringResource(R.string.reading_defaults_theme_light),
                Color(ReaderThemeMode.LIGHT.pageColors().backgroundArgb),
                Color(ReaderThemeMode.LIGHT.pageColors().textArgb),
                settings.themeMode == ReaderThemeMode.LIGHT
            ) {
                onSettingsChanged(settings.copy(themeMode = ReaderThemeMode.LIGHT))
            }
            ThemeChip(
                stringResource(R.string.reading_defaults_theme_dark),
                Color(ReaderThemeMode.DARK.pageColors().backgroundArgb),
                Color(ReaderThemeMode.DARK.pageColors().textArgb),
                settings.themeMode == ReaderThemeMode.DARK
            ) {
                onSettingsChanged(settings.copy(themeMode = ReaderThemeMode.DARK))
            }
            ThemeChip(
                stringResource(R.string.reading_defaults_theme_warm),
                Color(ReaderThemeMode.SEPIA.pageColors().backgroundArgb),
                Color(ReaderThemeMode.SEPIA.pageColors().textArgb),
                settings.themeMode == ReaderThemeMode.SEPIA
            ) {
                onSettingsChanged(settings.copy(themeMode = ReaderThemeMode.SEPIA))
            }
            ThemeChip(
                stringResource(R.string.reading_defaults_theme_paper),
                Color(ReaderThemeMode.PAPER.pageColors().backgroundArgb),
                Color(ReaderThemeMode.PAPER.pageColors().textArgb),
                settings.themeMode == ReaderThemeMode.PAPER
            ) {
                onSettingsChanged(settings.copy(themeMode = ReaderThemeMode.PAPER))
            }
            ThemeChip(
                stringResource(R.string.reading_defaults_theme_night),
                Color(ReaderThemeMode.MIDNIGHT.pageColors().backgroundArgb),
                Color(ReaderThemeMode.MIDNIGHT.pageColors().textArgb),
                settings.themeMode == ReaderThemeMode.MIDNIGHT
            ) {
                onSettingsChanged(settings.copy(themeMode = ReaderThemeMode.MIDNIGHT))
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        Text(
            stringResource(R.string.reader_page_margin),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.reader_margin_top_format, draftMarginTopDp),
                    style = MaterialTheme.typography.bodySmall
                )
                Slider(
                    value = draftMarginTopDp.toFloat(),
                    onValueChange = { draftMarginTopDp = it.toInt() },
                    onValueChangeFinished = { onSettingsChanged(settings.copy(marginTopDp = draftMarginTopDp)) },
                    valueRange = 0f..64f,
                    colors = epubProSliderColors()
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.reader_margin_bottom_format, draftMarginBottomDp),
                    style = MaterialTheme.typography.bodySmall
                )
                Slider(
                    value = draftMarginBottomDp.toFloat(),
                    onValueChange = { draftMarginBottomDp = it.toInt() },
                    onValueChangeFinished = { onSettingsChanged(settings.copy(marginBottomDp = draftMarginBottomDp)) },
                    valueRange = 0f..64f,
                    colors = epubProSliderColors()
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.reader_margin_left_format, draftMarginLeftDp),
                    style = MaterialTheme.typography.bodySmall
                )
                Slider(
                    value = draftMarginLeftDp.toFloat(),
                    onValueChange = { draftMarginLeftDp = it.toInt() },
                    onValueChangeFinished = { onSettingsChanged(settings.copy(marginLeftDp = draftMarginLeftDp)) },
                    valueRange = 0f..64f,
                    colors = epubProSliderColors()
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.reader_margin_right_format, draftMarginRightDp),
                    style = MaterialTheme.typography.bodySmall
                )
                Slider(
                    value = draftMarginRightDp.toFloat(),
                    onValueChange = { draftMarginRightDp = it.toInt() },
                    onValueChangeFinished = { onSettingsChanged(settings.copy(marginRightDp = draftMarginRightDp)) },
                    valueRange = 0f..64f,
                    colors = epubProSliderColors()
                )
            }
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
fun SettingSectionHeader(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
fun RowScope.FontFamilyChip(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    FilterChip(
        selected = isSelected,
        onClick = onClick,
        label = { Text(label, fontSize = 11.sp) },
        modifier = Modifier.weight(1f),
        colors = epubProFilterChipColors()
    )
}

@Composable
fun RowScope.ThemeChip(
    label: String,
    bg: Color,
    fg: Color,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .weight(1f)
            .height(48.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = bg,
        border = BorderStroke(
            width = if (isSelected) 2.dp else 1.dp,
            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                color = fg,
                fontSize = 12.sp,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
            )
        }
    }
}
