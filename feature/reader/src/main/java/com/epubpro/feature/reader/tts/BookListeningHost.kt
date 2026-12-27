package com.epubpro.feature.reader.tts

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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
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
 * @param ttsPreferencesManager Nơi đọc và lưu cài đặt giọng đọc.
 * @param nowListeningMonitor Nguồn theo dõi phiên nghe đang hoạt động.
 */
@HiltViewModel
class BookListeningHostViewModel @Inject constructor(
    private val ttsPreferencesManager: TtsPreferencesManager,
    nowListeningMonitor: NowListeningMonitor
) : ViewModel() {

    /** Cài đặt giọng đọc hiện tại. */
    val ttsSettings: StateFlow<TtsSettings> = ttsPreferencesManager.settingsFlow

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
     * Lưu cấu hình giọng đọc mới.
     *
     * @param settings Cấu hình người dùng vừa chọn.
     */
    fun saveSettings(settings: TtsSettings) {
        ttsPreferencesManager.saveSettings(settings)
    }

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
    val ttsSettings by viewModel.ttsSettings.collectAsState()
    val nowListening by viewModel.nowListening.collectAsState()
    var ttsService by remember { mutableStateOf<TtsService?>(null) }
    var showSetupSheet by remember { mutableStateOf(false) }
    var pendingStartAfterSetup by remember { mutableStateOf<ListeningStart?>(null) }
    var lastStart by remember { mutableStateOf<ListeningStart?>(null) }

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

    val book = state.book
    val listeningForBook = remember(nowListening, book?.id) {
        book?.id?.let { id -> nowListening?.takeIf { it.bookId == id } }
    }
    val playerState: TtsPlayerState = listeningForBook?.playerState ?: TtsPlayerState.Idle
    val fallbackTitle = stringResource(R.string.tts_default_book_title)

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
    }

    if (showSetupSheet) {
        TtsSetupBottomSheet(
            currentSettings = ttsSettings,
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
            onStartListening = { newSettings ->
                viewModel.saveSettings(newSettings)
                ttsService?.updateSettings(newSettings)
                showSetupSheet = false
                val pending = pendingStartAfterSetup
                pendingStartAfterSetup = null
                val service = ttsService
                when {
                    // Đang chờ cấu hình giọng lần đầu cho yêu cầu nghe cụ thể.
                    pending != null && service != null && book != null -> {
                        startListeningPlayback(service, book, pending, fallbackTitle)
                    }
                    // Đang phát hoặc chuẩn bị phát: updateSettings đã tự áp dụng ngay tại câu hiện tại.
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
            val chapterTitles = book?.chapterTitles.orEmpty()
            val chapterTitle = chapterTitles.getOrNull(listeningChapterIndex)
                ?.takeIf { it.isNotBlank() }
                ?: stringResource(R.string.online_chapter_format, listeningChapterIndex + 1)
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
                onOpenHistory = null,
                onOpenSetup = { showSetupSheet = true },
                onSelectSleepTimer = { option -> ttsService?.setSleepTimer(option) },
                onSeek = { positionMs -> ttsService?.seekToPosition(positionMs) }
            )
        }
    }
}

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
