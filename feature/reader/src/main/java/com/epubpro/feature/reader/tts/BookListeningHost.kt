package com.epubpro.feature.reader.tts

import com.epubpro.domain.model.ContentFilterPreferences
import com.epubpro.core.reader.tts.ReadingTrial
import com.epubpro.core.reader.tts.ReadingSample
import com.epubpro.domain.repository.BookRepository
import com.epubpro.core.storage.BookVoiceProfileStore
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import com.epubpro.domain.repository.OnlineReadingProgressRepository
import com.epubpro.domain.repository.LibrarySyncCoordinator
import com.epubpro.domain.repository.ListeningOffer
import com.epubpro.domain.repository.ListeningPlaceRepository
import com.epubpro.domain.model.OnlineBookId
import com.epubpro.domain.model.ListeningPlace
import com.epubpro.domain.model.BookPoint
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.padding
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.map
import com.epubpro.domain.model.ListeningMark
import com.epubpro.core.storage.ListeningHistoryStore
import androidx.lifecycle.viewModelScope
import com.epubpro.core.designsystem.R
import com.epubpro.core.reader.tts.ListeningBook
import com.epubpro.core.reader.tts.ListeningPanelState
import com.epubpro.core.reader.tts.ListeningStart
import com.epubpro.core.reader.tts.NowListeningMonitor
import com.epubpro.core.reader.tts.TtsService
import com.epubpro.core.reader.tts.TtsTimeline
import com.epubpro.core.storage.TtsPreferencesManager
import com.epubpro.domain.model.NowListening
import com.epubpro.domain.model.SleepTimerState
import com.epubpro.domain.model.TtsPlayerState
import com.epubpro.domain.model.TtsSettings
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

/**
 * Cấp cài đặt giọng đọc và phiên nghe hiện tại cho [BookListeningHost].
 *
 * @param ttsPreferencesManager Nơi đọc cài đặt giọng đọc chung.
 * @param voiceProfiles Giọng riêng của từng sách.
 * @param books Kho sách trên kệ.
 * @param nowListeningMonitor Nguồn theo dõi phiên nghe đang hoạt động.
 * @param listeningPlaces Kho chỗ nghe dở.
 * @param onlineProgress Kho chỗ đọc của truyện online.
 * @param librarySync Bộ đồng bộ chỗ nghe với các máy khác.
 * @param listeningHistory Nơi giữ các câu đã đánh dấu bằng tai nghe.
 */
@HiltViewModel
class BookListeningHostViewModel @Inject constructor(
    private val ttsPreferencesManager: TtsPreferencesManager,
    private val voiceProfiles: BookVoiceProfileStore,
    private val books: BookRepository,
    nowListeningMonitor: NowListeningMonitor,
    private val listeningPlaces: ListeningPlaceRepository,
    private val onlineProgress: OnlineReadingProgressRepository,
    private val librarySync: LibrarySyncCoordinator,
    private val listeningHistory: ListeningHistoryStore
) : ViewModel() {

    /**
     * Theo dõi cài đặt dùng để đọc một sách.
     *
     * @param bookId ID của phiên nghe.
     * @return Cài đặt chung đã ghép giọng riêng của sách.
     */
    fun settingsOf(bookId: String): Flow<TtsSettings> = voiceProfiles.observeSettings(bookId)

    /**
     * Theo dõi sách đang dùng giọng riêng hay cài đặt chung.
     *
     * @param bookId ID của phiên nghe.
     * @return Phạm vi giọng đọc cho bảng thiết lập.
     */
    fun voiceScopeOf(bookId: String): Flow<BookVoiceScope> =
        observeBookVoiceScope(bookId, ttsPreferencesManager, voiceProfiles, books)

    /** Phiên nghe đang mở trên toàn app, `null` khi không nghe gì. */
    val nowListening: StateFlow<NowListening?> = nowListeningMonitor.session
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    /**
     * Kiểm tra người dùng đã thiết lập giọng đọc lần đầu hay chưa.
     *
     * @return `true` nếu đã có cấu hình giọng đọc.
     */
    fun isVoiceConfigured(): Boolean = ttsPreferencesManager.getSettings().isConfigured

    /**
     * Lưu giọng đọc vừa chọn.
     *
     * @param bookId ID của phiên nghe.
     * @param settings Cài đặt người dùng vừa chọn.
     * @param isBookOnly `true` để chỉ áp dụng cho sách này.
     */
    fun saveSettings(bookId: String, settings: TtsSettings, isBookOnly: Boolean) =
        voiceProfiles.saveSettings(bookId, settings, isBookOnly)

    /**
     * Theo dõi chỗ nghe dở của một sách.
     *
     * @param bookId ID của phiên nghe.
     * @return Chỗ nghe dở, `null` khi chưa nghe lần nào.
     */
    fun listeningPlaceOf(bookId: String): Flow<ListeningPlace?> = listeningPlaces.observe(bookId)

    /**
     * Tìm chỗ nghe dở để mời chuyển tới khi vừa mở truyện online. Chỉ mời khi đang ở đúng chương đọc dở, để chuyển
     * từng chương không bị mời lại.
     *
     * @param bookId ID của phiên nghe.
     * @param openedChapterIndex Chương vừa mở, đếm từ 0.
     * @return Chỗ nghe dở mới hơn chỗ đọc, hoặc `null` khi không có gì để mời.
     */
    suspend fun findListeningOffer(bookId: String, openedChapterIndex: Int): ListeningPlace? {
        val novelId = OnlineBookId.novelIdOrNull(bookId) ?: return null
        val reading = onlineProgress.getProgress(novelId) ?: return null
        if (reading.chapterNumber != openedChapterIndex + 1) return null
        val place = listeningPlaces.get(bookId)?.takeIf { it.updatedAt > reading.updatedAt && !it.isFinished }
        return place?.takeIf { it.sleepTimerStart != null || it.point.chapterIndex != openedChapterIndex }
    }

    /**
     * Theo dõi các câu đã đánh dấu bằng tai nghe khi nghe truyện online.
     *
     * @param bookId ID của phiên nghe.
     * @return Các câu, mới nhất trước.
     */
    fun markedPlacesOf(bookId: String): Flow<List<ListeningMark>> =
        listeningHistory.changes.map { listeningHistory.read(bookId).asReversed() }

    /** Lấy dữ liệu mới của các máy khác khi vừa mở một truyện. */
    fun requestSync() = librarySync.requestSync()

    /**
     * Theo dõi lúc chỗ nghe của máy khác về tới.
     *
     * @param bookId ID của phiên nghe.
     * @return Phát mỗi khi sách này nhận chỗ nghe mới.
     */
    fun arrivedPlacesOf(bookId: String): Flow<String> = librarySync.arrivedPlaces.filter { it == bookId }

    /**
     * Theo dõi chỗ nghe trên máy khác đang chờ chọn.
     *
     * @param bookId ID của phiên nghe.
     * @return Chỗ nghe đang chờ, `null` khi không có.
     */
    fun otherDeviceOfferOf(bookId: String): Flow<ListeningOffer?> = librarySync.observeOffer(bookId)

    /**
     * Đóng thẻ chỗ nghe của máy khác.
     *
     * @param bookId ID của phiên nghe.
     */
    fun dismissOtherDeviceOffer(bookId: String) = librarySync.dismissOffer(bookId)

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}

/**
 * Gắn phần nghe (thanh nghe thu nhỏ, màn nghe toàn màn hình, bảng chọn giọng) quanh một màn đọc ở module khác.
 *
 * @param state Cầu nối trạng thái giữa màn đọc và phần nghe.
 * @param currentChapterIndex Chỉ số chương đang hiển thị trên màn đọc (đếm từ 0), dùng khi chưa phát.
 * @param onOpenChapter Gọi khi người nghe chuyển chương lúc dịch vụ đang dừng (chỉ số chương đếm từ 0).
 * @param viewModel ViewModel giữ cài đặt giọng đọc và trạng thái phiên nghe.
 * @param content Màn đọc nhận slot thanh nghe thu nhỏ để đặt đúng vị trí.
 */
@Composable
fun BookListeningHost(
    state: ListeningPanelState,
    currentChapterIndex: Int,
    onOpenChapter: (chapterIndex: Int) -> Unit,
    viewModel: BookListeningHostViewModel = hiltViewModel(),
    content: @Composable (miniPlayerBar: @Composable () -> Unit) -> Unit
) {
    val context = LocalContext.current
    val bookId = state.book?.id.orEmpty()
    val ttsSettings by remember(bookId) { viewModel.settingsOf(bookId) }.collectAsState(initial = TtsSettings())
    val nowListening by viewModel.nowListening.collectAsState()
    var ttsService by remember { mutableStateOf<TtsService?>(null) }
    var showSetupSheet by remember { mutableStateOf(false) }
    var pendingStartAfterSetup by remember { mutableStateOf<ListeningStart?>(null) }
    var lastStart by remember { mutableStateOf<ListeningStart?>(null) }
    var listeningOffer by remember { mutableStateOf<ListeningPlace?>(null) }
    var isOfferChecked by rememberSaveable { mutableStateOf(false) }

    DisposableEffect(context) {
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                ttsService = (service as? TtsService.TtsBinder)?.getService()
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                ttsService = null
            }
        }
        val intent = Intent(context, TtsService::class.java)
        context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        onDispose {
            runCatching { context.unbindService(connection) }
        }
    }

    val latestService by rememberUpdatedState(ttsService)
    val latestSettings by rememberUpdatedState(ttsSettings)
    DisposableEffect(state) {
        state.readingTrial = object : ReadingTrial {
            override fun listen(reading: String) {
                latestService?.tryReading(reading.trim(), latestSettings)
            }

            override fun listen(sample: ReadingSample, preferences: ContentFilterPreferences) {
                latestService?.tryReading(sample, preferences, state.book?.id.orEmpty(), latestSettings)
            }

            override fun end() {
                latestService?.endReadingTrial()
            }
        }
        onDispose { state.readingTrial = null }
    }

    val book = state.book
    val listeningForBook = remember(nowListening, book?.id) {
        book?.id?.let { id -> nowListening?.takeIf { it.bookId == id } }
    }
    val playerState: TtsPlayerState = listeningForBook?.playerState ?: TtsPlayerState.Idle
    val fallbackTitle = stringResource(R.string.tts_default_book_title)

    LaunchedEffect(book?.id) {
        val id = book?.id ?: return@LaunchedEffect
        if (isOfferChecked) return@LaunchedEffect
        listeningOffer = viewModel.findListeningOffer(id, currentChapterIndex)
        isOfferChecked = true
    }
    val shownChapterIndex by rememberUpdatedState(currentChapterIndex)
    LaunchedEffect(book?.id) {
        val id = book?.id ?: return@LaunchedEffect
        viewModel.requestSync()
        viewModel.arrivedPlacesOf(id).collect {
            listeningOffer = viewModel.findListeningOffer(id, shownChapterIndex)
        }
    }
    val otherDeviceOffer by remember(book?.id) {
        book?.id?.let(viewModel::otherDeviceOfferOf) ?: flowOf(null)
    }.collectAsState(initial = null)

    val chapterTitles = book?.chapterTitles.orEmpty()
    val listenAt: (BookPoint) -> Unit = { point ->
        listeningOffer = null
        book?.id?.let { ttsService?.listenFrom(it, point) }
    }
    val dismissOtherDevice: () -> Unit = { book?.id?.let(viewModel::dismissOtherDeviceOffer) }
    val listenFromTimerStart: (BookPoint) -> Unit = { start ->
        listenAt(start)
        book?.id?.let { ttsService?.forgetSleepTimerStart(it) }
    }

    LaunchedEffect(state.pendingStart, ttsService, book) {
        val start = state.pendingStart ?: return@LaunchedEffect
        val service = ttsService ?: return@LaunchedEffect
        val activeBook = book ?: return@LaunchedEffect
        lastStart = start
        state.onStartTaken()
        if (!viewModel.isVoiceConfigured()) {
            pendingStartAfterSetup = start
            showSetupSheet = true
        } else {
            startListeningPlayback(service, activeBook, start, fallbackTitle)
        }
    }

    val onPlayPause: () -> Unit = {
        val service = ttsService
        when (playerState) {
            is TtsPlayerState.Preparing,
            is TtsPlayerState.Playing,
            TtsPlayerState.Loading -> service?.pause()

            is TtsPlayerState.Paused,
            is TtsPlayerState.Error -> service?.resume()

            TtsPlayerState.Idle,
            is TtsPlayerState.Completed -> {
                val start = lastStart
                if (service != null && book != null && start != null) {
                    startListeningPlayback(service, book, start, fallbackTitle)
                } else {
                    val requestStart = state.onRequestStartCurrentChapter
                    if (requestStart != null) requestStart() else service?.resume()
                }
            }
        }
    }

    val onStop: () -> Unit = {
        ttsService?.stop()
        state.isPlayerOpen = false
    }

    content {
        val remote = otherDeviceOffer
        if (remote != null && !state.isPlayerOpen) {
            Box(
                modifier = Modifier
                    .background(MaterialTheme.colorScheme.background)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                ListeningPlaceCard(
                    chapterTitle = chapterTitleOf(chapterTitles, remote.place.point.chapterIndex),
                    otherDeviceName = remote.deviceName,
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    accentColor = MaterialTheme.colorScheme.primary,
                    onReadThere = {
                        dismissOtherDevice()
                        onOpenChapter(remote.place.point.chapterIndex)
                    },
                    onContinueListening = {
                        dismissOtherDevice()
                        listenAt(remote.place.point)
                    },
                    onListenFromTimerStart = null,
                    onDismiss = dismissOtherDevice
                )
            }
        }
        if (playerState !is TtsPlayerState.Idle && !state.isPlayerOpen) {
            Box(
                modifier = Modifier
                    .background(MaterialTheme.colorScheme.background)
                    .navigationBarsPadding()
            ) {
                TtsMiniPlayerBar(
                    playerState = playerState,
                    onExpand = { state.isPlayerOpen = true },
                    onPlayPause = onPlayPause,
                    onClose = onStop
                )
            }
        }
        val offer = listeningOffer
        if (offer != null && remote == null && playerState is TtsPlayerState.Idle && !state.isPlayerOpen) {
            Box(
                modifier = Modifier
                    .background(MaterialTheme.colorScheme.background)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                ListeningPlaceCard(
                    chapterTitle = chapterTitleOf(chapterTitles, offer.point.chapterIndex),
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    accentColor = MaterialTheme.colorScheme.primary,
                    onReadThere = {
                        listeningOffer = null
                        onOpenChapter(offer.point.chapterIndex)
                    },
                    onContinueListening = { listenAt(offer.point) },
                    onListenFromTimerStart = offer.sleepTimerStart?.let { start -> { listenFromTimerStart(start) } },
                    onDismiss = { listeningOffer = null }
                )
            }
        }
    }

    val voiceScope = if (showSetupSheet) {
        remember(bookId) { viewModel.voiceScopeOf(bookId) }.collectAsState(initial = null).value
    } else {
        null
    }
    if (voiceScope != null) {
        TtsSetupBottomSheet(
            currentSettings = ttsSettings,
            scope = voiceScope,
            onGetAvailableVoices = { isAiVoice, language ->
                ttsService?.getAvailableVoices(isAiVoice, language) ?: emptyList()
            },
            onDismiss = {
                pendingStartAfterSetup = null
                showSetupSheet = false
            },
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
                viewModel.saveSettings(bookId, newSettings, isBookOnly)
                ttsService?.refreshSettings()
                showSetupSheet = false
                val pending = pendingStartAfterSetup
                pendingStartAfterSetup = null
                val service = ttsService
                when {
                    // Đang chờ cấu hình giọng lần đầu cho yêu cầu nghe cụ thể.
                    pending != null && service != null && book != null -> {
                        startListeningPlayback(service, book, pending, fallbackTitle)
                    }
                    // Đang phát hoặc chuẩn bị phát: refreshSettings đã tự áp dụng ngay tại câu hiện tại.
                    playerState is TtsPlayerState.Playing ||
                        playerState is TtsPlayerState.Preparing ||
                        playerState is TtsPlayerState.Loading -> Unit
                    // Đang tạm dừng hoặc lỗi: tiếp tục từ đúng vị trí đang giữ.
                    playerState is TtsPlayerState.Paused || playerState is TtsPlayerState.Error -> {
                        service?.resume()
                    }
                    // Đã dừng hẳn: phát lại từ mốc gần nhất hoặc yêu cầu màn đọc bắt đầu chương hiện tại.
                    else -> {
                        val fallback = lastStart
                        if (service != null && book != null && fallback != null) {
                            startListeningPlayback(service, book, fallback, fallbackTitle)
                        } else {
                            state.onRequestStartCurrentChapter?.invoke()
                        }
                    }
                }
            }
        )
    }

    if (state.isPlayerOpen && !showSetupSheet) {
        ListeningPlayerDialog(onDismissRequest = { state.isPlayerOpen = false }) {
            val sleepTimer by remember(ttsService) {
                ttsService?.sleepTimerState ?: MutableStateFlow(SleepTimerState())
            }.collectAsState()
            val listeningChapterIndex = when (playerState) {
                is TtsPlayerState.Preparing -> playerState.chapterIndex
                is TtsPlayerState.Playing -> playerState.chapterIndex
                is TtsPlayerState.Paused -> playerState.chapterIndex
                else -> listeningForBook?.chapterIndex ?: currentChapterIndex
            }
            val isListening = playerState !is TtsPlayerState.Idle
            val chapterTitle = chapterTitleOf(chapterTitles, listeningChapterIndex)
            val listeningPlace by remember(book?.id) {
                book?.id?.let(viewModel::listeningPlaceOf) ?: flowOf(null)
            }.collectAsState(initial = null)
            val missedSuggestion = missedSentencesSuggestion(ttsService, book?.id)
            val marks by remember(book?.id) {
                book?.id?.let(viewModel::markedPlacesOf) ?: flowOf(emptyList())
            }.collectAsState(initial = emptyList())
            var showMarks by remember { mutableStateOf(false) }
            if (showMarks) {
                ListeningHistorySheet(
                    marks = marks,
                    chapterTitleOf = {
                        chapterTitles.getOrNull(it)?.takeIf(String::isNotBlank)
                            ?: context.getString(R.string.online_chapter_format, it + 1)
                    },
                    onSelect = {
                        showMarks = false
                        listenAt(BookPoint(it.chapterIndex, it.paragraphIndex, it.fraction))
                    },
                    onDismiss = { showMarks = false },
                    titleRes = R.string.listening_marks_title
                )
            }
            val hasNextChapter = chapterTitles.isEmpty() || listeningChapterIndex < chapterTitles.lastIndex

            TtsAudioPlayerScreen(
                bookTitle = book?.title?.takeIf { it.isNotBlank() } ?: fallbackTitle,
                author = book?.author.orEmpty(),
                coverPath = book?.coverPath,
                chapterTitle = chapterTitle,
                hasNextChapter = hasNextChapter,
                playerState = playerState,
                settings = ttsSettings,
                sleepTimer = sleepTimer,
                timeline = { ttsService?.takeIf { isListening }?.timeline() ?: TtsTimeline() },
                onCollapse = { state.isPlayerOpen = false },
                onPlayPause = onPlayPause,
                onSkipNext = { ttsService?.nextChunk() },
                onSkipPrevious = { ttsService?.previousChunk() },
                onPreviousChapter = {
                    if (isListening) {
                        ttsService?.previousChapter()
                    } else if (listeningChapterIndex > 0) {
                        onOpenChapter(listeningChapterIndex - 1)
                    }
                },
                onNextChapter = {
                    if (isListening) {
                        ttsService?.nextChapter()
                    } else if (hasNextChapter) {
                        onOpenChapter(listeningChapterIndex + 1)
                    }
                },
                onOpenHistory = if (marks.isEmpty()) null else ({ showMarks = true }),
                onOpenSetup = { showSetupSheet = true },
                onSelectSleepTimer = { option, chapters -> ttsService?.setSleepTimer(option, chapters) },
                onSeek = { positionMs -> ttsService?.seekToPosition(positionMs) },
                suggestions = listOfNotNull(missedSuggestion) + playerSuggestions(
                    place = listeningPlace,
                    totalChapters = chapterTitles.size,
                    isIdle = !isListening,
                    // Màn đọc online chỉ cho biết chương đang mở.
                    isAtPlace = { it.chapterIndex == currentChapterIndex },
                    chapterTitleOf = { chapterTitles.getOrNull(it)?.takeIf(String::isNotBlank) ?: context.getString(R.string.online_chapter_format, it + 1) },
                    otherDevicePlace = otherDeviceOffer?.place,
                    onListenOtherDevice = {
                        otherDeviceOffer?.let { listenAt(it.place.point) }
                        dismissOtherDevice()
                    },
                    onListen = listenAt,
                    onListenFromTimerStart = listenFromTimerStart
                )
            )
        }
    }
}

/**
 * Lấy tên chương để hiển thị.
 *
 * @param titles Tên các chương, có thể rỗng khi server chưa cho biết.
 * @param chapterIndex Chỉ số chương, đếm từ 0.
 * @return Tên chương, hoặc "Chương N" khi chưa có tên.
 */
@Composable
private fun chapterTitleOf(titles: List<String>, chapterIndex: Int): String =
    titles.getOrNull(chapterIndex)?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.online_chapter_format, chapterIndex + 1)

/**
 * Gửi nội dung chương hiện tại tới [TtsService] để bắt đầu phát.
 *
 * @param service Dịch vụ đọc đã kết nối.
 * @param book Thông tin sách đang mở.
 * @param start Chỗ bắt đầu trong chương.
 * @param fallbackTitle Tên mặc định khi chưa tải xong tên sách.
 */
private fun startListeningPlayback(
    service: TtsService,
    book: ListeningBook,
    start: ListeningStart,
    fallbackTitle: String
) {
    service.loadContent(
        id = book.id,
        title = book.title.takeIf { it.isNotBlank() } ?: fallbackTitle,
        bookAuthor = book.author,
        parsedChunks = start.chunks,
        startIndex = start.paragraphIndex,
        startFraction = start.paragraphFraction,
        chapterIndex = start.chapterIndex,
        chapterTitle = start.chapterTitle,
        preferAiContent = false,
        isResuming = false
    )
}
