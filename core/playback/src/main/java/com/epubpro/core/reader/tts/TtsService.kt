package com.epubpro.core.reader.tts

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.epubpro.core.designsystem.R
import com.epubpro.core.designsystem.R as ReaderR
import com.epubpro.core.reader.filter.ContentSanitizer
import com.epubpro.core.reader.filter.WholeParagraphFilter
import com.epubpro.core.reader.filter.SpokenTextCleaner
import com.epubpro.core.reader.tts.bubble.TtsBubbleCommand
import com.epubpro.core.reader.tts.bubble.TtsBubbleRuntime
import com.epubpro.core.reader.tts.bubble.TtsBubbleUiModel
import com.epubpro.core.reader.tts.notification.TtsPlaybackNotificationManager
import com.epubpro.core.reader.tts.notification.TtsPlaybackNotificationModel
import com.epubpro.core.reader.tts.scene.SceneMusicController
import com.epubpro.core.reader.tts.scene.SceneMusicPlayer
import com.epubpro.core.reader.tts.scene.paragraphMoods
import com.epubpro.core.reader.tts.scene.sceneVoiceOf
import com.epubpro.core.storage.SceneMusicStore
import com.epubpro.core.storage.ReaderPreferencesManager
import com.epubpro.core.storage.TtsBubblePreferencesManager
import com.epubpro.core.storage.TtsBubblePowerMode
import com.epubpro.core.storage.TtsPlaybackSnapshot
import com.epubpro.core.storage.ListeningHistoryStore
import com.epubpro.core.storage.MissedSentenceStore
import com.epubpro.core.storage.TtsPlaybackSnapshotStore
import com.epubpro.core.storage.TtsPreferencesManager
import com.epubpro.core.storage.TtsWidgetPlaybackStatus
import com.epubpro.core.storage.TtsWidgetState
import com.epubpro.core.storage.TtsWidgetStateStore
import com.epubpro.domain.model.BookPoint
import com.epubpro.domain.model.Book
import com.epubpro.domain.model.Bookmark
import com.epubpro.domain.model.ContentFilterPreferences
import com.epubpro.domain.model.MissedSentence
import com.epubpro.domain.model.OnlineBookId
import com.epubpro.domain.model.SleepTimerOption
import com.epubpro.domain.model.SleepTimerState
import com.epubpro.domain.model.ReadingRhythm
import com.epubpro.domain.model.SceneMood
import com.epubpro.domain.model.TtsChunk
import com.epubpro.domain.model.TtsPlayerState
import com.epubpro.domain.model.TtsSettings
import com.epubpro.domain.model.CharacterVoice
import com.epubpro.core.storage.BookVoiceCastStore
import com.epubpro.core.storage.BookVoiceProfileStore
import com.epubpro.domain.model.TtsSpeechPart
import com.epubpro.domain.model.normalizedForPlayback
import com.epubpro.domain.repository.BookmarkRepository
import dagger.hilt.android.AndroidEntryPoint
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@AndroidEntryPoint
class TtsService : Service() {

    @Inject
    lateinit var preferencesManager: TtsPreferencesManager

    @Inject
    lateinit var readerPreferencesManager: ReaderPreferencesManager

    @Inject
    lateinit var playbackInterruptions: PlaybackInterruptions

    @Inject
    lateinit var piperTtsEngineWrapper: PiperTtsEngineWrapper

    @Inject
    lateinit var vieNeuTtsEngineWrapper: VieNeuTtsEngineWrapper

    @Inject
    lateinit var vieNeuTurboTtsEngineWrapper: VieNeuTurboTtsEngineWrapper

    @Inject
    lateinit var chapterPlaybackCoordinator: TtsChapterPlaybackCoordinator

    @Inject
    lateinit var bubblePreferencesManager: TtsBubblePreferencesManager

    @Inject
    lateinit var playbackSnapshotStore: TtsPlaybackSnapshotStore

    @Inject
    lateinit var listeningHistoryStore: ListeningHistoryStore

    @Inject
    lateinit var missedSentences: MissedSentenceStore

    @Inject
    lateinit var bookmarkRepository: BookmarkRepository

    @Inject
    lateinit var bookVoiceCastStore: BookVoiceCastStore

    @Inject
    lateinit var voiceProfiles: BookVoiceProfileStore

    @Inject
    lateinit var heardRanges: HeardRangeRecorder

    @Inject
    lateinit var widgetStateStore: TtsWidgetStateStore

    @Inject
    lateinit var sceneMusicStore: SceneMusicStore

    private lateinit var sceneMusic: SceneMusicController

    /** Phiên đang đóng không phải do người nghe bấm dừng nên nhạc nền được nhỏ dần thay vì cắt. */
    private var sceneMusicFadesWhenIdle = false

    /** Loại cảnh theo đoạn của [chapterMoodsSource], `null` khi chưa chấm xong; chỉ dùng cho nhịp đọc. */
    private var chapterMoods: Map<Int, SceneMood>? = null
    private var chapterMoodsSource: List<TtsChunk>? = null
    private var chapterMoodsJob: Job? = null

    /** `true` khi câu sắp phát nối ngay sau câu vừa đọc xong, lúc đó mới có khoảng nghỉ theo ngữ cảnh. */
    private var followsSpokenSentence = false

    /** Bảng giọng nhân vật của sách đang nghe, giữ trong bộ nhớ để chia câu ngay trên main thread. */
    private val voiceCast by lazy { TtsVoiceCast(serviceScope, bookVoiceCastStore::observe) }
    private val binder = TtsBinder()
    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.Main + serviceJob)

    private lateinit var nativeTtsEngine: AndroidNativeTtsEngine
    private lateinit var currentEngine: TtsEngine
    /** Engine đang đọc thử; `null` khi không đọc thử. */
    private var previewEngine: TtsEngine? = null
    private var previewGeneration = 0

    /** `true` khi sách đang nghe bị tạm dừng để thử cách đọc, nên thử xong phải nghe tiếp. */
    private var resumesAfterReadingTrial = false
    /**
     * Chữ hiển thị (đã lọc) của các đoạn trong chương đang nghe, chỉ đúng với [filteredParagraphsSource].
     */
    private val filteredParagraphs = HashMap<IntRange, List<String>>()
    private var filteredParagraphsSource: Any? = null

    /** Quy tắc cả đoạn của chương đang nghe, nhớ kết quả theo đoạn; tạo lại khi đổi chương hoặc đổi quy tắc. */
    private var wholeParagraphs: WholeParagraphs? = null
    private var previewOnFinished: ((PreviewEnd) -> Unit)? = null
    private lateinit var mediaSessionManager: TtsMediaSessionManager
    private lateinit var playbackNotificationManager: TtsPlaybackNotificationManager
    private lateinit var audioFocusController: TtsAudioFocusController
    private lateinit var playbackWakeLock: TtsPlaybackWakeLock

    private var chunks: List<TtsChunk> = emptyList()
    private var cachedTotalParagraphs: Int = 0
    private var cachedWidgetParagraphIndex: Int = -1
    private var cachedWidgetParagraphText: String = ""
    private val baseLaunchIntent: Intent? by lazy(LazyThreadSafetyMode.NONE) {
        packageManager.getLaunchIntentForPackage(packageName)
    }
    private var currentIndex: Int = 0
    private var currentChapterIndex: Int = 0
    private var currentChapterTitle: String = ""
    private var bookId: String = ""
        set(value) {
            field = value
            sessionBookId = value
        }
    private var bookTitle: String = ""
        set(value) {
            field = value
            _sessionTitle.value = value
        }
    private var bookCoverPath: String? = null
    private var author: String = ""
    private var preferAiContent: Boolean = false

    private var activeSettings: TtsSettings = TtsSettings()
    private val sleepTimer = TtsSleepTimer(
        scope = serviceScope,
        elapsedRealtimeMs = SystemClock::elapsedRealtime,
        isSpeaking = ::isPlaybackRunning,
        onTimeUp = { stopSession(endedBySleepTimer = true) }
    )

    private val historyRecorder = TtsListeningHistoryRecorder({ id, mark -> listeningHistoryStore.record(id, mark) })

    /** Hẹn giờ tắt đang chạy, giữ ở service để mở lại màn đọc vẫn thấy đúng thời gian còn lại. */
    val sleepTimerState: StateFlow<SleepTimerState> get() = sleepTimer.state

    /** Chỗ đang nghe lúc bật hẹn giờ, để lần sau mời nghe lại từ đó; `null` khi không hẹn hoặc chưa đọc câu nào. */
    private var sleepTimerStart: BookPoint? = null

    /** Chương đang mở đã đọc thành tiếng ít nhất một câu, nên khi hết chương mới tính vào số chương đã hẹn. */
    private var hasHeardChapter = false

    /** Nội dung đang nạp là trang đang đọc bằng mắt, chưa phải chỗ nghe. */
    private var isReadingPlaceLoaded = false
    private var idleTimeoutJob: Job? = null
    private var notificationProgressJob: Job? = null
    private var chapterPreparation: Deferred<Result<Unit>>? = null
    private var playbackGeneration: Long = 0
    private var pausedBySystem: Boolean = false
    private var chapterTransitionPlayWhenReady: Boolean = true
    private var hasPlaybackStartedInSession: Boolean = false
    private var startedSession: Boolean = false
    private var isRestoringSnapshot: Boolean = false
    private var pendingSnapshotMove: Int = 0
    private var snapshotRestoreJob: Job? = null
    private var readingWidgetMoveJob: Job? = null
    private val readingWidgetMoveQueue = TtsReadingWidgetMoveQueue(MAX_QUEUED_SNAPSHOT_MOVES)
    private var latestReadingWidgetStartId: Int = 0
    private var idleEpisodeId: Long = 0L
    private var isShuttingDownIdle: Boolean = false
    private var currentCoverBitmap: Bitmap? = null

    private lateinit var bubbleRuntime: TtsBubbleRuntime

    private var estimatedChunkDurationsMs: LongArray = LongArray(0)
    private var estimatedChunkStartPositionsMs: LongArray = LongArray(0)
    private var estimatedTotalDurationMs: Long = 0L
    private var estimatedTimelineSpeed: Float = Float.NaN
    private var currentChunkStartPositionMs: Long = 0L
    private var currentTimelinePositionMs: Long = 0L
    private var playbackStartedAtElapsedRealtimeMs: Long? = null

    /** Chỗ nghe coi như đã lưu; chưa nghe qua chỗ này thì không ghi lại. */
    private var lastSavedListeningPosition: TtsListeningPosition? = null
    private var lastListeningSaveAtElapsedMs: Long = 0L

    private val markTone = MarkTone()
    private val headsetBookmarker by lazy { HeadsetBookmarker(bookmarkRepository) }
    private val paceMeter = ReadingPaceMeter(SystemClock::elapsedRealtime)
    private val chunkFailurePolicy = TtsChunkFailurePolicy()
    private var chunkWatchdogJob: Job? = null
    private var previewWatchdogJob: Job? = null
    private var nativeFallbackForSession: Boolean = false
    private var nativeFallbackChunkKey: ChunkKey? = null

    /** Định danh một đoạn trong phiên phát, dùng cho chính sách chịu lỗi và fallback giọng hệ thống. */
    private data class ChunkKey(val chapterIndex: Int, val chunkIndex: Int)

    override fun onCreate() {
        super.onCreate()
        bookTitle = getString(R.string.tts_default_book_title)
        author = getString(R.string.tts_default_author)
        nativeTtsEngine = AndroidNativeTtsEngine(applicationContext)

        mediaSessionManager = TtsMediaSessionManager(
            context = applicationContext,
            onPlay = { resume() },
            onPause = { pause() },
            onSkipNext = { isFromKey ->
                if (!isFromKey || !markPlaceByHeadset()) skipByMediaButton(isForward = true)
            },
            onSkipPrevious = { skipByMediaButton(isForward = false) },
            onStop = { stopSession() }
        )
        playbackNotificationManager = TtsPlaybackNotificationManager(
            service = this,
            mediaSessionToken = mediaSessionManager.sessionToken
        )
        audioFocusController = TtsAudioFocusController(
            context = applicationContext,
            onFocusLost = { shouldAutoResume ->
                stopPreview()
                pauseFromSystem(autoResumeOnFocusGain = shouldAutoResume)
            },
            onFocusGained = {
                if (pausedBySystem) {
                    pausedBySystem = false
                    resume()
                }
            },
            onBecomingNoisy = {
                stopPreview()
                pauseFromSystem(autoResumeOnFocusGain = false)
                audioFocusController.abandonFocus()
            }
        )

        activeSettings = voiceProfiles.settingsFor(bookId).normalizedForPlayback()
        currentEngine = engineFor(activeSettings)
        applySettingsToEngines(activeSettings)
        nativeTtsEngine.initialize(
            onReady = {},
            onError = ::handleEngineInitializationError
        )


        sceneMusic = SceneMusicController(
            scope = serviceScope,
            output = SceneMusicPlayer(
                context = applicationContext,
                onReady = { sceneMusic.onReadable(it) },
                onFailed = { sceneMusic.onUnreadable(it) }
            ),
            nowMs = SystemClock::elapsedRealtime,
            markUnreadable = sceneMusicStore::markUnreadable
        )
        serviceScope.launch {
            sceneMusicStore.settings.collect(sceneMusic::onSettings)
        }

        bubbleRuntime = TtsBubbleRuntime(
            context = applicationContext,
            scope = serviceScope,
            preferencesManager = bubblePreferencesManager,
            readerSettings = readerPreferencesManager.settings,
            onCommand = ::handleBubbleCommand,
            onAvailabilityChanged = { syncBubbleLifecycle() },
            onOverlayUnavailable = ::handleOverlayUnavailable,
            onEnvironmentChanged = { if (::bubbleRuntime.isInitialized) syncPowerPolicy() },
            onInteraction = ::handleBubbleInteraction
        )
        publishBubbleModel()
        publishWidgetState()

        serviceScope.launch {
            combine(preferencesManager.settingsFlow, voiceProfiles.profiles) { _, _ -> }.collect { refreshSettings() }
        }
        // Giữ CPU thức trong lúc đọc khi tắt màn hình (tổng hợp đoạn kế tiếp, chuyển chương) và nhả khi dừng.
        playbackWakeLock = TtsPlaybackWakeLock(applicationContext)
        serviceScope.launch {
            _playerState.collect { state ->
                playbackWakeLock.update(state)
                playbackInterruptions.update(state)
                syncSceneMusic()
            }
        }
        serviceScope.launch {
            // Hết giờ thì hẹn giờ về OFF khi giọng đã dừng: không trả lại độ to lúc đó, kẻo nhạc đang tắt dần lại to lên.
            sleepTimer.state.collect { if (isPlaybackRunning()) applySleepFade() }
        }
        serviceScope.launch {
            bubblePreferencesManager.preferencesFlow.collect {
                bubbleRuntime.refreshEnvironment()
                syncBubbleLifecycle()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val startedAsForeground = intent?.getBooleanExtra(EXTRA_STARTED_AS_FOREGROUND, false) == true
        when (intent?.action) {
            null,
            ACTION_SYNC_BUBBLE -> syncBubbleLifecycle(
                startedAsForeground = startedAsForeground,
                startId = startId
            )
            ACTION_START_SESSION -> Unit
            TtsPlaybackNotificationManager.ACTION_PLAY -> resume()
            TtsPlaybackNotificationManager.ACTION_PAUSE -> pause()
            TtsPlaybackNotificationManager.ACTION_NEXT -> skipByMediaButton(isForward = true)
            TtsPlaybackNotificationManager.ACTION_PREV -> skipByMediaButton(isForward = false)
            TtsPlaybackNotificationManager.ACTION_STOP -> stopSession()
            ACTION_WIDGET_PLAY_PAUSE -> handleWidgetPlayPause(startId)
            ACTION_WIDGET_PREVIOUS -> handleWidgetPrevious(startId)
            ACTION_WIDGET_NEXT -> handleWidgetNext(startId)
            ACTION_WIDGET_READING_PREVIOUS -> handleReadingWidgetMove(startId, -1)
            ACTION_WIDGET_READING_NEXT -> handleReadingWidgetMove(startId, 1)
        }
        detachPausedNotificationIfNeeded()
        return if (
            bubbleRuntime.isBubbleAvailable() &&
            bubblePreferencesManager.getPreferences().powerMode == TtsBubblePowerMode.ALWAYS_ON
        ) START_STICKY else START_NOT_STICKY
    }

    private fun handleWidgetPlayPause(startId: Int) {
        if (playbackSnapshotStore.getSnapshot() == null &&
            _playerState.value is TtsPlayerState.Idle
        ) {
            stopSelfAfterForegroundStart(startId)
            return
        }
        ensureForegroundForWidgetStart()
        startedSession = true
        if (isPlaybackRunning()) pause() else resume()
    }

    private fun handleWidgetPrevious(startId: Int) {
        if (playbackSnapshotStore.getSnapshot() == null && chunks.isEmpty()) {
            stopSelfAfterForegroundStart(startId)
            return
        }
        ensureForegroundForWidgetStart()
        startedSession = true
        previousChunk()
    }

    private fun handleWidgetNext(startId: Int) {
        if (playbackSnapshotStore.getSnapshot() == null && chunks.isEmpty()) {
            stopSelfAfterForegroundStart(startId)
            return
        }
        ensureForegroundForWidgetStart()
        startedSession = true
        nextChunk()
    }

    private fun handleReadingWidgetMove(startId: Int, relativeMove: Int) {
        if (playbackSnapshotStore.getSnapshot() == null) {
            stopSelfAfterForegroundStart(startId)
            return
        }
        if (!playbackNotificationManager.isForeground) {
            showForegroundNotification(
                text = currentNotificationText(),
                isPlaying = false,
                requireFallbackServiceType = true
            )
        }
        latestReadingWidgetStartId = startId
        readingWidgetMoveQueue.enqueue(relativeMove)
        if (readingWidgetMoveJob?.isActive == true) return

        readingWidgetMoveJob = serviceScope.launch { processReadingWidgetMoves() }
    }

    private suspend fun processReadingWidgetMoves() {
        try {
            while (true) {
                val relativeMove = readingWidgetMoveQueue.drain()
                if (relativeMove == 0) break
                val snapshot = playbackSnapshotStore.getSnapshot() ?: break
                val expectedGeneration = playbackGeneration
                val projection = loadReadingWidgetProjection(
                    snapshot = snapshot,
                    relativeMove = relativeMove,
                    expectedGeneration = expectedGeneration
                )

                playbackSnapshotStore.saveSnapshot(
                    TtsPlaybackSnapshot(
                        bookId = projection.book.id,
                        chapterIndex = projection.chapter.content.chapterIndex,
                        paragraphIndex = projection.paragraphIndex,
                        sentenceIndex = 0,
                        preferAiContent = snapshot.preferAiContent,
                        timelinePositionMs = 0L
                    )
                )

                val changed = widgetStateStore.saveState(
                    TtsWidgetState(
                        bookTitle = projection.book.title,
                        chapterTitle = projection.chapter.content.chapterTitle,
                        playbackStatus = if (isPlaybackRunning()) {
                            TtsWidgetPlaybackStatus.PLAYING
                        } else {
                            TtsWidgetPlaybackStatus.IDLE
                        },
                        progress = if (projection.totalParagraphs > 0) {
                            ((projection.paragraphIndex + 1).toFloat() / projection.totalParagraphs.toFloat())
                                .coerceIn(0f, 1f)
                        } else {
                            0f
                        },
                        hasSnapshot = true,
                        coverPath = projection.book.coverPath,
                        paragraphIndex = projection.paragraphIndex,
                        totalParagraphs = projection.totalParagraphs,
                        paragraphText = buildReadingWidgetText(
                            chunks = projection.chapter.chunks,
                            paragraphIndex = projection.paragraphIndex,
                            maxChars = WIDGET_READING_TEXT_MAX_CHARS
                        )
                    )
                )
                if (changed) {
                    sendBroadcast(Intent(TtsWidgetContract.ACTION_STATE_CHANGED).setPackage(packageName))
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            readingWidgetMoveQueue.clear()
        } finally {
            readingWidgetMoveJob = null
            if (!isPlaybackSessionActive() && !bubbleRuntime.isBubbleAvailable()) {
                stopForegroundAndRemove()
                startedSession = false
                stopSelf(latestReadingWidgetStartId)
            }
        }
    }
    /**
     * Nạp nội dung chương cho phiên phát TTS; quá trình tách câu `BreakIterator` trên toàn chương
     * được chuyển sang [Dispatchers.Default] để không chặn Main Thread khi bấm Play.
     *
     * @param id Mã sách.
     * @param title Tên sách.
     * @param bookAuthor Tác giả sách.
     * @param parsedChunks Danh sách đoạn văn đã bóc tách từ HTML.
     * @param startIndex Chỉ số đoạn văn bắt đầu đọc.
     * @param startFraction Phần của đoạn đã trôi qua đầu trang, để không đọc lại từ đầu một đoạn dài.
     * @param chapterIndex Chỉ số chương.
     * @param chapterTitle Tiêu đề chương.
     * @param preferAiContent `true` nếu đang đọc bản AI thuần Việt.
     * @param isResuming `true` khi người nghe muốn nghe tiếp chứ không chọn đích danh một câu. Lúc đó, nếu chỗ bắt đầu
     *        đúng là câu nghe dở lần trước và đã nghỉ lâu thì lùi vài câu.
     */
    fun loadContent(
        id: String,
        title: String,
        bookAuthor: String,
        parsedChunks: List<TtsChunk>,
        startIndex: Int = 0,
        startFraction: Float = 0f,
        chapterIndex: Int = 0,
        chapterTitle: String = "",
        preferAiContent: Boolean = false,
        isResuming: Boolean = false
    ) {
        stopPreview()
        if (bookId != id) {
            // Chuyển sang nghe sách khác: giữ lại chỗ đang nghe của sách cũ trước khi thay nội dung.
            saveListeningPosition()
            bookCoverPath = null
            currentCoverBitmap = null
            sleepTimerStart = null
        }
        isReadingPlaceLoaded = false
        ensureStartedSession()
        bubblePreferencesManager.beginNewPlaybackSession()
        invalidatePlayback()
        currentEngine.stop()
        resetChunkFailureState()
        hasPlaybackStartedInSession = false

        bookId = id
        bookTitle = title
        author = bookAuthor
        currentChapterIndex = chapterIndex
        currentChapterTitle = chapterTitle
        this.preferAiContent = preferAiContent
        activeSettings = voiceProfiles.settingsFor(bookId).normalizedForPlayback()
        applySettingsToEngines(activeSettings)
        refreshBookVisuals(id)
        val castLoading = voiceCast.watch(id)

        chapterPreparation?.cancel()
        chapterPreparation = serviceScope.async {
            runCatching {
                chapterPlaybackCoordinator.prepare(bookId, preferAiContent)
                chapterPlaybackCoordinator.preloadChapter(chapterIndex + 1)
            }.onFailure { error ->
                if (error is CancellationException) throw error
            }
        }

        val lastHeard = playbackSnapshotStore.getSnapshot()
            ?.takeIf { isResuming && it.bookId == id && it.chapterIndex == chapterIndex }
        val loadGeneration = playbackGeneration
        val languageSnapshot = activeSettings.language
        updateActiveChunks(emptyList())
        currentIndex = 0
        enterChapterTransitionState()
        serviceScope.launch {
            val segmentedChunks = withContext(Dispatchers.Default) {
                TtsSentenceSegmenter.segment(parsedChunks, languageSnapshot)
            }
            if (loadGeneration != playbackGeneration) return@launch

            updateActiveChunks(segmentedChunks)
            val requestedIndex = TtsPlaybackCursorResolver.startIndexAt(chunks, startIndex, startFraction)
            val lastHeardIndex = lastHeard?.let {
                TtsPlaybackCursorResolver.resolveChunkIndex(chunks, it.paragraphIndex, it.sentenceIndex)
            }
            currentIndex =
                if (requestedIndex == lastHeardIndex) startIndexAfterBreak(chunks, requestedIndex) else requestedIndex
            markListeningPositionSaved()
            rebuildEstimatedTimeline(activeSettings.speed)
            saveCurrentSnapshot(currentChunkStartPositionMs)

            if (chunks.isEmpty()) {
                showPlaybackError(getString(R.string.tts_error_chapter_empty))
                return@launch
            }
            castLoading.join()
            if (loadGeneration != playbackGeneration) return@launch
            completeChapterTransition()
        }
    }

    /**
     * Chuẩn bị và phát đoạn văn bản hiện tại, đồng thời duy trì trạng thái MediaSession liên tục sau
     * khi đoạn đọc đầu tiên đã bắt đầu.
     */
    fun playCurrentChunk() {
        if (chunks.isEmpty() || currentIndex !in chunks.indices) return
        stopPreview()
        ensureStartedSession()
        val pausesFirst = followsSpokenSentence
        followsSpokenSentence = false

        val speech = nextSpeech(chunks, currentIndex)
        if (speech == null) {
            currentIndex = chunks.lastIndex
            finishChapter()
            return
        }
        currentIndex = speech.index
        val chunkToSpeak = speech.shown

        val originalChunk = chunks[currentIndex]
        isReadingPlaceLoaded = false
        if (sleepTimer.isActive && sleepTimerStart == null) rememberSleepTimerStart()
        preferencesManager.lastHeardAt = System.currentTimeMillis()
        rememberParagraphForReader(originalChunk.paragraphIndex)

        if (!audioFocusController.requestFocus()) {
            showPlaybackError(getString(R.string.tts_audio_focus_error))
            return
        }

        currentEngine = engineForCurrentChunk()
        applySettingsToEngines(activeSettings)
        val engineIsAi = currentEngine !== nativeTtsEngine
        ensureEstimatedTimeline(activeSettings.speed)
        currentChunkStartPositionMs =
            estimatedChunkStartPositionsMs.getOrElse(currentIndex) { 0L }
        currentTimelinePositionMs = currentChunkStartPositionMs
        playbackStartedAtElapsedRealtimeMs = null
        applySleepFade()
        notificationProgressJob?.cancel()
        saveCurrentSnapshot(currentChunkStartPositionMs)
        saveListeningPosition(isPeriodic = true)
        if (!isOnlineSession) historyRecorder.onSentenceStarted(bookId, currentChapterIndex, originalChunk)

        val expectedIndex = currentIndex
        val expectedChapterIndex = currentChapterIndex
        val playbackId = ++playbackGeneration

        _playerState.value = TtsPlayerState.Preparing(
            bookId = bookId,
            chapterIndex = currentChapterIndex,
            currentChunkIndex = currentIndex,
            totalChunks = chunks.size,
            currentChunk = chunkToSpeak
        )
        publishWidgetState()
        mediaSessionManager.updateMetadata(
            bookTitle = bookTitle,
            author = author,
            currentSnippet = chunkToSpeak.text,
            durationMs = estimatedTotalDurationMs
        )
        updateMediaSessionForPreparation(currentChunkStartPositionMs)
        publishBubbleModel()
        // Keep the technical Preparing state for transport controls, but do not
        // expose a loading message between every two consecutive chunks.
        showForegroundNotification(
            text = chunkToSpeak.text,
            isPlaying = true
        )

        startChunkWatchdog(
            playbackId = playbackId,
            expectedChapterIndex = expectedChapterIndex,
            expectedIndex = expectedIndex,
            engineIsAi = engineIsAi
        )
        currentEngine.speak(
            chunk = if (pausesFirst) speech.spoken else speech.spoken.copy(pauseBeforeMs = 0),
            onChunkStart = { startedChunkId ->
                serviceScope.launch {
                    if (!isCurrentPlayback(
                            playbackId,
                            expectedChapterIndex,
                            expectedIndex,
                            startedChunkId,
                            chunkToSpeak.id
                        )
                    ) {
                        return@launch
                    }

                    nextSpeech(chunks, expectedIndex + 1)?.let { currentEngine.prefetch(it.spoken) }
                    playbackStartedAtElapsedRealtimeMs = SystemClock.elapsedRealtime()
                    hasPlaybackStartedInSession = true
                    hasHeardChapter = true
                    _playerState.value = TtsPlayerState.Playing(
                        bookId = bookId,
                        chapterIndex = currentChapterIndex,
                        currentChunkIndex = currentIndex,
                        totalChunks = chunks.size,
                        currentChunk = chunkToSpeak,
                        progressMs = currentChunkStartPositionMs,
                        totalMs = estimatedTotalDurationMs
                    )
                    publishWidgetState()
                    saveCurrentSnapshot(currentChunkStartPositionMs)
                    publishBubbleModel()
                    mediaSessionManager.updatePlaybackState(
                        isPlaying = true,
                        positionMs = currentChunkStartPositionMs,
                        playbackSpeed = 1.0f
                    )
                    showForegroundNotification(
                        text = chunkToSpeak.text,
                        isPlaying = true
                    )
                    startNotificationProgressUpdates(
                        playbackId = playbackId,
                        expectedChapterIndex = expectedChapterIndex,
                        expectedIndex = expectedIndex
                    )
                }
            },
            onChunkDone = { completedChunkId ->
                serviceScope.launch {
                    if (!isCurrentPlayback(
                            playbackId,
                            expectedChapterIndex,
                            expectedIndex,
                            completedChunkId,
                            chunkToSpeak.id
                        )
                    ) {
                        return@launch
                    }
                    chunkWatchdogJob?.cancel()
                    chunkWatchdogJob = null
                    chunkFailurePolicy.onChunkSucceeded(engineIsAi)
                    measurePace(originalChunk)
                    heardRanges.onSentenceHeard(
                        bookId = bookId,
                        chapterIndex = currentChapterIndex,
                        chapterTitle = currentChapterTitle,
                        chunk = originalChunk,
                        isFirst = lastSpokenIndex(chunks, currentIndex - 1) == null,
                        isLast = nextSpeech(chunks, currentIndex + 1) == null,
                        continues = pausesFirst
                    )
                    missedSentences.remove(
                        bookId, currentChapterIndex, originalChunk.paragraphIndex, originalChunk.startFraction
                    )
                    followsSpokenSentence = currentIndex < chunks.lastIndex && !sleepTimer.stopsAfterSentence
                    currentTimelinePositionMs =
                        estimatedChunkStartPositionsMs.getOrElse(currentIndex) { 0L } +
                            estimatedChunkDurationsMs.getOrElse(currentIndex) { 0L }
                    advancePastCurrentSentence()
                }
            },
            onError = { message ->
                serviceScope.launch {
                    handleChunkFailure(
                        playbackId = playbackId,
                        expectedChapterIndex = expectedChapterIndex,
                        expectedIndex = expectedIndex,
                        engineIsAi = engineIsAi,
                        kind = TtsChunkFailureKind.ERROR,
                        message = message
                    )
                }
            }
        )
    }

    /** Đặt độ to của giọng đọc và nhạc nền theo hẹn giờ; bình thường là đủ độ to. */
    private fun applySleepFade() {
        val gain = if (preferencesManager.fadesBeforeSleep) {
            sleepFadeGain(sleepTimer.state.value, estimatedTotalDurationMs - currentChunkStartPositionMs)
        } else {
            1f
        }
        currentEngine.setGain(gain)
        sceneMusic.setSessionGain(gain)
    }

    /**
     * Chọn engine cho đoạn hiện tại: giọng hệ thống khi phiên đang fallback hoặc đoạn này cần đọc
     * thay, ngược lại dùng engine theo cấu hình người dùng.
     *
     * @return Engine sẽ phát đoạn tại [currentIndex].
     */
    private fun engineForCurrentChunk(): TtsEngine {
        val key = ChunkKey(currentChapterIndex, currentIndex)
        val nativeForThisChunk = nativeFallbackChunkKey == key
        if (!nativeForThisChunk) nativeFallbackChunkKey = null
        return if (nativeFallbackForSession || nativeForThisChunk) {
            nativeTtsEngine
        } else {
            engineFor(activeSettings)
        }
    }

    /**
     * Khởi động watchdog cho đoạn vừa gửi cho engine. Nếu đoạn không hoàn tất trong thời hạn thì
     * xử lý như một lỗi [TtsChunkFailureKind.TIMEOUT]. Watchdog bị huỷ trong [invalidatePlayback]
     * (Pause, Stop, Next, đổi cấu hình) và khi đoạn hoàn tất.
     *
     * @param playbackId Generation của lượt phát để bỏ qua watchdog đã cũ.
     * @param expectedChapterIndex Chương của đoạn đang phát.
     * @param expectedIndex Chỉ số đoạn đang phát.
     * @param engineIsAi `true` nếu đoạn phát bằng engine AI.
     */
    private fun startChunkWatchdog(
        playbackId: Long,
        expectedChapterIndex: Int,
        expectedIndex: Int,
        engineIsAi: Boolean
    ) {
        chunkWatchdogJob?.cancel()
        val timeoutMs = TtsChunkFailurePolicy.timeoutMs(
            estimatedChunkDurationMs = estimatedChunkDurationsMs.getOrElse(expectedIndex) {
                MIN_CHUNK_DURATION_MS
            },
            engineIsAi = engineIsAi
        )
        chunkWatchdogJob = serviceScope.launch {
            delay(timeoutMs)
            chunkWatchdogJob = null
            handleChunkFailure(
                playbackId = playbackId,
                expectedChapterIndex = expectedChapterIndex,
                expectedIndex = expectedIndex,
                engineIsAi = engineIsAi,
                kind = TtsChunkFailureKind.TIMEOUT,
                message = getString(R.string.tts_chunk_timeout_error)
            )
        }
    }

    /**
     * Xử lý một đoạn phát lỗi hoặc quá hạn theo [TtsChunkFailurePolicy]: thử lại, đọc thay bằng
     * giọng hệ thống, bỏ qua đoạn hoặc dừng phiên. Callback của lượt phát cũ bị bỏ qua.
     *
     * @param playbackId Generation của lượt phát phát sinh lỗi.
     * @param expectedChapterIndex Chương của đoạn lỗi.
     * @param expectedIndex Chỉ số đoạn lỗi.
     * @param engineIsAi `true` nếu đoạn lỗi được phát bằng engine AI.
     * @param kind Loại lỗi.
     * @param message Thông điệp lỗi, chỉ hiển thị khi phiên phải dừng.
     */
    private fun handleChunkFailure(
        playbackId: Long,
        expectedChapterIndex: Int,
        expectedIndex: Int,
        engineIsAi: Boolean,
        kind: TtsChunkFailureKind,
        message: String
    ) {
        if (playbackId != playbackGeneration ||
            currentChapterIndex != expectedChapterIndex ||
            currentIndex != expectedIndex
        ) {
            return
        }
        val key = ChunkKey(expectedChapterIndex, expectedIndex)
        val decision = chunkFailurePolicy.onChunkFailed(key, kind, engineIsAi)
        Log.w(
            TAG,
            "Chunk failure kind=$kind ai=$engineIsAi decision=$decision " +
                "chapter=$expectedChapterIndex index=$expectedIndex message=$message"
        )
        invalidatePlayback()
        currentEngine.stop()
        when (decision) {
            TtsChunkFailureDecision.RETRY_SAME_ENGINE -> playCurrentChunk()
            TtsChunkFailureDecision.NATIVE_FOR_THIS_CHUNK -> {
                nativeFallbackChunkKey = key
                playCurrentChunk()
            }
            TtsChunkFailureDecision.NATIVE_FOR_SESSION -> {
                nativeFallbackForSession = true
                nativeFallbackChunkKey = null
                Toast.makeText(
                    applicationContext,
                    R.string.tts_ai_fallback_to_native,
                    Toast.LENGTH_LONG
                ).show()
                playCurrentChunk()
            }
            TtsChunkFailureDecision.SKIP_CHUNK -> {
                rememberMissedSentence()
                advancePastCurrentSentence()
            }
            TtsChunkFailureDecision.STOP_WITH_ERROR -> {
                returnToFirstUnheardChunk()
                showPlaybackError(message)
            }
        }
    }

    /**
     * Đo tốc độ đọc thật để ước tính các chương giữ sẵn đủ nghe bao lâu. Câu do giọng hệ thống đọc thay thì không tính.
     *
     * @param sentence Câu vừa đọc xong.
     */
    private fun measurePace(sentence: TtsChunk) {
        if (currentEngine !== engineFor(activeSettings)) {
            paceMeter.reset()
            return
        }
        paceMeter.onSentenceDone(activeSettings, sentence.text.length, activeSettings.speed)
            ?.let { preferencesManager.recordPace(activeSettings, it) }
    }

    /** Nhớ câu máy đọc vừa chịu thua để người dùng nghe bù. Tua hay nhảy câu không đi qua đây nên không bị ghi. */
    private fun rememberMissedSentence() {
        val rules = readerPreferencesManager.getFilterPreferences()
        val (shown, _) = wholeParagraphsFor(chunks, rules.forDisplay(), rules.forSpeech(bookId)).textsAt(currentIndex)
        missedSentences.add(
            bookId,
            MissedSentence(
                recordedAt = System.currentTimeMillis(),
                chapterIndex = currentChapterIndex,
                chapterTitle = currentChapterTitle,
                paragraphIndex = shown.paragraphIndex,
                fraction = shown.startFraction,
                text = shown.text
            )
        )
    }

    /**
     * Đưa chỗ nghe về đoạn đầu tiên bị bỏ qua vì lỗi, để không lưu và không phát tiếp từ chỗ chưa hề nghe tới.
     * Đoạn đó ở chương trước thì về đầu chương hiện tại, vì nội dung chương trước không còn trong bộ nhớ.
     */
    private fun returnToFirstUnheardChunk() {
        val unheard = chunkFailurePolicy.firstUnheardChunkKey as? ChunkKey ?: return
        val failedIndex = currentIndex
        currentIndex = if (unheard.chapterIndex == currentChapterIndex) {
            unheard.chunkIndex.coerceIn(0, chunks.lastIndex.coerceAtLeast(0))
        } else {
            0
        }
        // Các câu này sẽ được đọc lại khi nghe tiếp nên không phải câu bị sót.
        for (index in currentIndex until failedIndex) {
            val chunk = chunks.getOrNull(index) ?: break
            missedSentences.remove(bookId, currentChapterIndex, chunk.paragraphIndex, chunk.startFraction)
        }
        rememberParagraphForReader(chunks.getOrNull(currentIndex)?.paragraphIndex ?: 0)
    }

    /** Xoá trạng thái chịu lỗi và fallback giọng hệ thống của phiên trước. */
    private fun resetChunkFailureState() {
        chunkWatchdogJob?.cancel()
        chunkWatchdogJob = null
        chunkFailurePolicy.reset()
        nativeFallbackForSession = false
        nativeFallbackChunkKey = null
    }

    fun pause() {
        resumesAfterReadingTrial = false
        stopPreview()
        if (isRestoringSnapshot) {
            cancelSnapshotRestoreToIdle()
            return
        }
        pauseInternal(autoResumeOnFocusGain = false, abandonAudioFocus = true)
    }

    private fun cancelSnapshotRestoreToIdle() {
        invalidatePlayback()
        cancelChapterPreparation()
        currentEngine.stop()
        audioFocusController.abandonFocus()
        chapterPlaybackCoordinator.clear()
        playbackStartedAtElapsedRealtimeMs = null
        pausedBySystem = false
        hasPlaybackStartedInSession = false
        _playerState.value = TtsPlayerState.Idle
        publishWidgetState()
        mediaSessionManager.updateStoppedState(currentTimelinePositionMs)
        publishBubbleModel()
        if (bubbleRuntime.isBubbleAvailable()) {
            showIdleBubbleNotification(forceForegroundEpisodeRestart = true)
        } else {
            stopForegroundAndRemove()
            startedSession = false
            stopSelf()
        }
    }

    private fun pauseFromSystem(autoResumeOnFocusGain: Boolean) {
        pauseInternal(
            autoResumeOnFocusGain = autoResumeOnFocusGain,
            abandonAudioFocus = false
        )
    }

    /**
     * Xử lý yêu cầu tạm dừng từ người dùng hoặc hệ thống, đồng thời lưu ý định phát mà không hủy
     * quá trình chuyển chương đang chạy.
     */
    private fun pauseInternal(
        autoResumeOnFocusGain: Boolean,
        abandonAudioFocus: Boolean
    ) {
        val state = _playerState.value
        if (state == TtsPlayerState.Loading) {
            pauseChapterTransition(autoResumeOnFocusGain, abandonAudioFocus)
            return
        }
        if (state !is TtsPlayerState.Playing && state !is TtsPlayerState.Preparing) return

        currentTimelinePositionMs = currentPlaybackPositionMs()
        saveCurrentSnapshot(currentTimelinePositionMs)
        saveListeningPosition()
        pausedBySystem = autoResumeOnFocusGain
        invalidatePlayback()
        currentEngine.pause()
        playbackStartedAtElapsedRealtimeMs = null
        if (abandonAudioFocus) audioFocusController.abandonFocus()

        val currentChunk = chunks.getOrNull(currentIndex) ?: return
        _playerState.value = TtsPlayerState.Paused(
            bookId = bookId,
            chapterIndex = currentChapterIndex,
            currentChunkIndex = currentIndex,
            totalChunks = chunks.size,
            currentChunk = currentChunk
        )
        publishWidgetState()
        mediaSessionManager.updatePlaybackState(
            isPlaying = false,
            positionMs = currentTimelinePositionMs
        )
        publishBubbleModel()
        showForegroundNotification(
            text = currentChunk.text,
            isPlaying = false
        )
    }

    /**
     * Đánh dấu quá trình tải chương hiện tại là tạm dừng nhưng vẫn cho coroutine hoàn tất, để chương
     * mới ổn định tại vị trí có thể tiếp tục phát.
     */
    private fun pauseChapterTransition(
        autoResumeOnFocusGain: Boolean,
        abandonAudioFocus: Boolean
    ) {
        if (!chapterTransitionPlayWhenReady) return
        chapterTransitionPlayWhenReady = false
        // Trạng thái vẫn là Loading nên phải báo cho nhạc nền ở đây.
        syncSceneMusic()
        pausedBySystem = autoResumeOnFocusGain
        if (abandonAudioFocus) audioFocusController.abandonFocus()
        publishWidgetState()
        mediaSessionManager.updatePlaybackState(
            isPlaying = false,
            positionMs = currentTimelinePositionMs
        )
        publishBubbleModel()
        showForegroundNotification(
            text = currentNotificationText(),
            isPlaying = false
        )
    }

    /** Tiếp tục phiên phát đang dừng, quá trình tải chương hoặc snapshot phát gần nhất đã lưu. */
    fun resume() = resume(rewindsAfterBreak = true)

    /**
     * Tiếp tục phiên phát đang dừng.
     *
     * @param rewindsAfterBreak `true` để lùi vài câu khi đã nghỉ lâu; `false` khi người nghe không hề nghỉ, chỉ vừa nghe
     *   bù hay nghe thử xong.
     */
    private fun resume(rewindsAfterBreak: Boolean) {
        pausedBySystem = false
        when (_playerState.value) {
            TtsPlayerState.Loading -> resumeChapterTransition()
            is TtsPlayerState.Paused,
            is TtsPlayerState.Error -> {
                if (chunks.isNotEmpty()) {
                    if (rewindsAfterBreak) currentIndex = startIndexAfterBreak(chunks, currentIndex)
                    playCurrentChunk()
                } else {
                    restoreSnapshotAndPlay(0)
                }
            }
            TtsPlayerState.Idle,
            is TtsPlayerState.Completed -> restoreSnapshotAndPlay(0)
            else -> Unit
        }
    }

    /**
     * Chọn câu để nghe tiếp: lùi vài câu nếu đã nghỉ lâu và người nghe không tắt lựa chọn này.
     *
     * @param chunks Các câu của chương sắp nghe.
     * @param index Câu đang nghe dở.
     * @return Vị trí câu bắt đầu.
     */
    private fun startIndexAfterBreak(chunks: List<TtsChunk>, index: Int): Int {
        val lastHeardAt = preferencesManager.lastHeardAt
        if (lastHeardAt == 0L || !preferencesManager.rewindsAfterBreak) return index
        return TtsResumeRewind.startIndex(chunks, index, System.currentTimeMillis() - lastHeardAt)
    }

    /**
     * Khôi phục ý định phát trong lúc tải chương và giữ progress trên notification đứng yên cho tới
     * khi giọng đọc thực sự bắt đầu.
     */
    private fun resumeChapterTransition() {
        if (chapterTransitionPlayWhenReady) return
        chapterTransitionPlayWhenReady = true
        syncSceneMusic()
        mediaSessionManager.updatePlaybackState(
            isPlaying = true,
            positionMs = currentTimelinePositionMs,
            playbackSpeed = 0f
        )
        publishWidgetState()
        publishBubbleModel()
        showForegroundNotification(
            text = currentNotificationText(),
            isPlaying = true
        )
    }

    fun stop() {
        stopSession()
    }

    /**
     * Đóng phiên nghe, lưu chỗ đang nghe.
     *
     * @param endedBySleepTimer `true` khi hết giờ hẹn chứ không phải người nghe bấm dừng: nhạc nền nhỏ dần và nhớ chỗ
     *   lúc bật hẹn giờ để lần sau nghe lại được.
     */
    private fun stopSession(endedBySleepTimer: Boolean = false) {
        sceneMusicFadesWhenIdle = endedBySleepTimer
        val timerStart = sleepTimerStart.takeIf { endedBySleepTimer }
        sleepTimerStart = null
        sceneMusic.onSessionEnded()
        stopPreview()
        sleepTimer.reset()
        if (_playerState.value is TtsPlayerState.Idle && !isRestoringSnapshot) {
            mediaSessionManager.updateStoppedState(currentTimelinePositionMs)
            publishBubbleModel()
            if (bubbleRuntime.isBubbleAvailable()) {
                showIdleBubbleNotification(forceForegroundEpisodeRestart = false)
            } else {
                stopForegroundAndRemove()
                startedSession = false
                stopSelf()
            }
            return
        }

        currentTimelinePositionMs = currentPlaybackPositionMs()
        saveCurrentSnapshot(currentTimelinePositionMs)
        // Phải lưu trước khi clear() phiên phát.
        saveListeningPosition(timerStart = timerStart)
        invalidatePlayback()
        cancelChapterPreparation()
        currentEngine.stop()
        audioFocusController.abandonFocus()
        chapterPlaybackCoordinator.clear()
        resetChunkFailureState()

        playbackStartedAtElapsedRealtimeMs = null
        pausedBySystem = false
        hasPlaybackStartedInSession = false
        isRestoringSnapshot = false

        _playerState.value = TtsPlayerState.Idle
        publishWidgetState()
        mediaSessionManager.updateStoppedState(currentTimelinePositionMs)
        publishBubbleModel()
        if (bubbleRuntime.isBubbleAvailable()) {
            showIdleBubbleNotification(forceForegroundEpisodeRestart = true)
        } else {
            stopForegroundAndRemove()
            startedSession = false
            stopSelf()
        }
    }

    private fun moveToChunk(index: Int) {
        if (_playerState.value == TtsPlayerState.Loading) return
        if (index !in chunks.indices) {
            if (index >= chunks.size) {
                val expectedGeneration = playbackGeneration
                serviceScope.launch { advanceToNextChapter(expectedGeneration) }
            } else if (index < 0 && currentChapterIndex > 0) {
                val expectedGeneration = playbackGeneration
                serviceScope.launch { advanceToPreviousChapter(expectedGeneration) }
            }
            return
        }
        invalidatePlayback()
        currentEngine.stop()
        currentIndex = index
        playCurrentChunk()
    }

    /**
     * Xử lý nút trước/sau bấm từ tai nghe, màn hình khóa hoặc thông báo, theo lựa chọn chuyển câu hay chuyển
     * chương của người dùng. Khi không còn phiên nghe thì mọi lựa chọn đều nghe tiếp từ chỗ đã lưu.
     *
     * @param isForward `true` cho nút sau, `false` cho nút trước.
     */
    private fun skipByMediaButton(isForward: Boolean) {
        when {
            !preferencesManager.mediaButtonsSkipChapter || !canSkipChapter() ->
                if (isForward) nextChunk() else previousChunk()
            isForward -> nextChapter()
            else -> previousChapter()
        }
    }

    /**
     * Lưu câu đang nghe khi bấm nút sau trên tai nghe hoặc trên xe, nếu người dùng đã chọn việc đó cho nút này. Sách trên
     * kệ được lưu thành dấu trang; truyện online không có dấu trang nên lưu vào danh sách chỗ đã đánh dấu ở màn nghe.
     *
     * @return `false` khi nút phải chuyển câu hoặc chương như thường.
     */
    private fun markPlaceByHeadset(): Boolean {
        if (!preferencesManager.headsetNextMarksPlace || !isPlaybackSessionActive()) return false
        val sentence = chunks.getOrNull(currentIndex)
        val point = TtsListeningPosition.of(bookId, currentChapterIndex, chunks, currentIndex)?.point
        if (sentence == null || point == null) {
            // Đang sang chương: chưa có câu nào để lưu, báo để người nghe bấm lại.
            markTone.play(isSaved = false)
            return true
        }
        if (isOnlineSession) {
            val chapterIndex = currentChapterIndex
            val novel = bookId
            serviceScope.launch { onPlaceMarked(historyRecorder.recordAndWait(novel, chapterIndex, sentence)) }
            return true
        }
        val bookmark = Bookmark(
            id = UUID.randomUUID().toString(),
            bookId = bookId,
            chapterIndex = currentChapterIndex,
            chapterTitle = currentChapterTitle,
            cfi = point.toLocator(),
            createdAt = System.currentTimeMillis()
        )
        serviceScope.launch { onPlaceMarked(headsetBookmarker.save(bookmark)) }
        return true
    }

    /**
     * Báo kết quả đánh dấu bằng tiếng ngắn, kèm thông báo chữ khi đang nhìn màn hình.
     *
     * @param isSaved `true` khi đã lưu.
     */
    private fun onPlaceMarked(isSaved: Boolean) {
        if (!isSaved) Log.e(TAG, "Không lưu được chỗ đánh dấu từ tai nghe")
        markTone.play(isSaved)
        Toast.makeText(
            applicationContext,
            if (isSaved) R.string.reader_bookmark_saved else R.string.reader_bookmark_save_error,
            Toast.LENGTH_SHORT
        ).show()
    }

    fun nextChunk() {
        if (_playerState.value == TtsPlayerState.Loading) return
        if (_playerState.value is TtsPlayerState.Idle ||
            _playerState.value is TtsPlayerState.Completed
        ) {
            restoreSnapshotAndPlay(1)
        } else {
            moveToChunk(currentIndex + 1)
        }
    }

    fun previousChunk() {
        if (_playerState.value == TtsPlayerState.Loading) return
        if (_playerState.value is TtsPlayerState.Idle ||
            _playerState.value is TtsPlayerState.Completed
        ) {
            restoreSnapshotAndPlay(-1)
        } else {
            // Bỏ qua câu đã bị lọc: đứng ở đó thì máy lại tìm tới và đọc lại đúng câu vừa rời đi.
            moveToChunk(lastSpokenIndex(chunks, currentIndex - 1) ?: -1)
        }
    }

    fun seekToChunk(index: Int) = moveToChunk(index)

    /**
     * Chỗ đang nghe và độ dài chương, để màn nghe vẽ thanh tiến độ.
     *
     * @return Dòng thời gian tại lúc gọi.
     */
    fun timeline(): TtsTimeline = TtsTimeline(currentPlaybackPositionMs(), estimatedTotalDurationMs)

    /**
     * Nhảy tới câu nằm ở một thời điểm của chương.
     *
     * @param positionMs Thời điểm trên dòng thời gian của [timeline].
     */
    fun seekToPosition(positionMs: Long) {
        val index = estimatedChunkStartPositionsMs.indexOfLast { it <= positionMs }
        if (index >= 0) moveToChunk(index)
    }

    /**
     * Ghi chỗ đang nghe vào lịch sử nghe, gọi trước khi người nghe nhảy đi chỗ khác. Bỏ qua khi mới nghe vài
     * giây đầu chương, để bấm lướt qua nhiều chương không lấp đầy lịch sử.
     */
    fun rememberListeningPlace() {
        if (isOnlineSession || currentPlaybackPositionMs() <= RESTART_CHAPTER_AFTER_MS) return
        val sentence = chunks.getOrNull(currentIndex) ?: return
        historyRecorder.recordNow(bookId, currentChapterIndex, sentence)
    }

    /** Sang đầu chương kế, bỏ phần còn lại của chương đang nghe. Chỉ có tác dụng khi phiên nghe đang mở. */
    fun nextChapter() {
        if (!canSkipChapter()) return
        rememberListeningPlace()
        val expectedGeneration = playbackGeneration
        serviceScope.launch { advanceToNextChapter(expectedGeneration) }
    }

    /**
     * Về đầu chương đang nghe; nếu mới nghe được vài giây thì về đầu chương trước. Chỉ có tác dụng khi phiên
     * nghe đang mở.
     */
    fun previousChapter() {
        if (!canSkipChapter()) return
        rememberListeningPlace()
        if (currentChapterIndex == 0 || currentPlaybackPositionMs() > RESTART_CHAPTER_AFTER_MS) {
            moveToChunk(0)
            return
        }
        val expectedGeneration = playbackGeneration
        serviceScope.launch { advanceToPreviousChapter(expectedGeneration, startAtBeginning = true) }
    }

    /**
     * Kiểm tra có chuyển chương được ngay không.
     *
     * @return `false` khi chưa có phiên nghe hoặc đang tải chương khác.
     */
    private fun canSkipChapter(): Boolean = chunks.isNotEmpty() && when (_playerState.value) {
        is TtsPlayerState.Preparing,
        is TtsPlayerState.Playing,
        is TtsPlayerState.Paused,
        is TtsPlayerState.Error -> true
        else -> false
    }

    private fun restoreSnapshotAndPlay(relativeMove: Int) {
        val targetMove = if (isRestoringSnapshot) {
            (pendingSnapshotMove + relativeMove).coerceIn(
                -MAX_QUEUED_SNAPSHOT_MOVES,
                MAX_QUEUED_SNAPSHOT_MOVES
            )
        } else {
            relativeMove
        }
        restoreSnapshot(relativeMove = targetMove, playWhenReady = true)
    }

    private fun hydrateSnapshotForIdleIfNeeded() {
        val snapshot = playbackSnapshotStore.getSnapshot() ?: run {
            publishBubbleModel()
            return
        }
        if (snapshotRestoreJob?.isActive == true) return
        if (bookId == snapshot.bookId && chunks.isNotEmpty()) {
            publishBubbleModel()
            return
        }
        restoreSnapshot(relativeMove = 0, playWhenReady = false)
    }

    /**
     * Dựng lại phiên nghe từ snapshot.
     *
     * @param relativeMove Số câu lùi (âm) hoặc tiến (dương) so với chỗ đã lưu.
     * @param playWhenReady `true` để phát ngay khi nạp xong.
     * @param startPoint Chỗ chọn sẵn để nghe; `null` thì dùng câu ghi trong snapshot.
     */
    private fun restoreSnapshot(relativeMove: Int, playWhenReady: Boolean, startPoint: BookPoint? = null) {
        val snapshot = playbackSnapshotStore.getSnapshot() ?: run {
            publishBubbleModel()
            return
        }
        if (playWhenReady) {
            ensureStartedSession()
            bubblePreferencesManager.beginNewPlaybackSession()
            invalidatePlayback()
            currentEngine.stop()
            audioFocusController.abandonFocus()
            hasPlaybackStartedInSession = false
            isRestoringSnapshot = true
            pendingSnapshotMove = relativeMove
            mediaSessionManager.updatePreparingState(snapshot.timelinePositionMs)
            publishBubbleModel()
            showForegroundNotification(
                // Do not surface a loading message while a next/previous request
                // restores the snapshot; the media state already reports buffering.
                text = bookTitle,
                isPlaying = true
            )
        }

        val expectedGeneration = playbackGeneration
        projectionRestoreInProgress = true
        snapshotRestoreJob = serviceScope.launch {
            try {
                // Snapshot do màn đọc ghi là trang đang đọc; bấm nghe thì phải về chỗ nghe dở của sách đó.
                val listeningPlace = if (playWhenReady && snapshot.isReadingPlace) {
                    chapterPlaybackCoordinator.resumePointOf(snapshot.bookId)
                } else {
                    null
                }
                val source = listeningPlace?.let {
                    snapshot.copy(
                        chapterIndex = it.chapterIndex,
                        paragraphIndex = it.paragraphIndex,
                        sentenceIndex = 0,
                        timelinePositionMs = 0L,
                        isReadingPlace = false
                    )
                } ?: snapshot
                val restored = loadRestoredPlayback(
                    snapshot = source,
                    relativeMove = relativeMove,
                    isResuming = playWhenReady && relativeMove == 0 && startPoint == null,
                    expectedGeneration = expectedGeneration,
                    startPoint = listeningPlace ?: startPoint
                )
                if (expectedGeneration != playbackGeneration) return@launch
                voiceCast.watch(restored.book.id).join()
                if (expectedGeneration != playbackGeneration) return@launch

                applyRestoredPlayback(restored, source, relativeMove)
                projectionRestoreInProgress = false
                isRestoringSnapshot = false
                pendingSnapshotMove = 0
                snapshotRestoreJob = null
                if (playWhenReady) {
                    saveCurrentSnapshot(currentChunkStartPositionMs)
                    playCurrentChunk()
                } else {
                    mediaSessionManager.updateMetadata(
                        bookTitle = bookTitle,
                        author = author,
                        currentSnippet = chunks.getOrNull(currentIndex)?.text.orEmpty(),
                        durationMs = estimatedTotalDurationMs
                    )
                    mediaSessionManager.updateStoppedState(currentTimelinePositionMs)
                    publishWidgetState()
                    publishBubbleModel()
                    if (bubbleRuntime.isBubbleAvailable()) {
                        showIdleBubbleNotification(forceForegroundEpisodeRestart = false)
                    }
                }
            } catch (cancelled: CancellationException) {
                if (expectedGeneration == playbackGeneration) {
                    projectionRestoreInProgress = false
                }
                throw cancelled
            } catch (error: Throwable) {
                if (expectedGeneration != playbackGeneration) return@launch
                projectionRestoreInProgress = false
                isRestoringSnapshot = false
                pendingSnapshotMove = 0
                snapshotRestoreJob = null
                // Truyện online mất mạng thì chỗ nghe vẫn đúng, giữ lại để thử tiếp khi có mạng.
                if ((error as? TtsPlaybackException)?.isRetryable != true) playbackSnapshotStore.clearSnapshot()
                clearRestoredPlaybackData()
                val message = playbackErrorMessage(error, R.string.tts_bubble_restore_error)
                if (playWhenReady) {
                    showPlaybackError(message)
                } else {
                    mediaSessionManager.updateStoppedState()
                    publishBubbleModel()
                    if (bubbleRuntime.isBubbleAvailable()) {
                        showIdleBubbleNotification(forceForegroundEpisodeRestart = false)
                    }
                }
            }
        }
    }

    private suspend fun loadRestoredPlayback(
        snapshot: TtsPlaybackSnapshot,
        relativeMove: Int,
        isResuming: Boolean,
        expectedGeneration: Long,
        startPoint: BookPoint?
    ): RestoredPlayback {
        val book = chapterPlaybackCoordinator.findBook(snapshot.bookId)
            ?: throw TtsPlaybackException(R.string.tts_error_book_missing)
        ensureRestoreCurrent(expectedGeneration)
        chapterPlaybackCoordinator.prepare(snapshot.bookId, snapshot.preferAiContent)
        ensureRestoreCurrent(expectedGeneration)

        val initialChapter = loadSegmentedChapter(snapshot.chapterIndex, expectedGeneration)
            ?: loadSegmentedChapter(0, expectedGeneration)
            ?: throw TtsPlaybackException(R.string.tts_error_book_no_readable_chapter)
        var chapter: RestoredChapter = if (initialChapter.chunks.isEmpty()) {
            findNonEmptyChapter(
                startChapterIndex = initialChapter.content.chapterIndex,
                expectedGeneration = expectedGeneration
            ) ?: throw TtsPlaybackException(R.string.tts_error_book_no_content)
        } else {
            initialChapter
        }

        var targetIndex = if (chapter.content.chapterIndex == snapshot.chapterIndex) {
            val savedIndex = if (startPoint != null) {
                TtsPlaybackCursorResolver.startIndexAt(chapter.chunks, startPoint)
            } else {
                TtsPlaybackCursorResolver.resolveChunkIndex(
                    chunks = chapter.chunks,
                    paragraphIndex = snapshot.paragraphIndex,
                    sentenceIndex = snapshot.sentenceIndex
                )
            }
            savedIndex?.let { if (isResuming) startIndexAfterBreak(chapter.chunks, it) else it } ?: 0
        } else {
            0
        }
        targetIndex += relativeMove

        while (relativeMove < 0) {
            val spokenIndex = lastSpokenIndex(chapter.chunks, targetIndex)
            if (spokenIndex != null) {
                targetIndex = spokenIndex
                break
            }
            val previous = findPreviousNonEmptyChapter(
                startChapterIndex = chapter.content.chapterIndex - 1,
                expectedGeneration = expectedGeneration
            )
            if (previous == null) {
                targetIndex = 0
                break
            }
            chapter = previous
            targetIndex = chapter.chunks.lastIndex
        }
        while (targetIndex > chapter.chunks.lastIndex) {
            targetIndex -= chapter.chunks.size
            val next = findNextNonEmptyChapter(
                startChapterIndex = chapter.content.chapterIndex + 1,
                expectedGeneration = expectedGeneration
            )
            if (next == null) {
                targetIndex = chapter.chunks.lastIndex
                break
            }
            chapter = next
        }

        val coverBitmap = loadCoverBitmap(book.coverPath)
        ensureRestoreCurrent(expectedGeneration)
        return RestoredPlayback(
            book = book,
            chapter = chapter,
            currentIndex = targetIndex.coerceIn(0, chapter.chunks.lastIndex),
            coverBitmap = coverBitmap
        )
    }

    private suspend fun loadSegmentedChapter(
        chapterIndex: Int,
        expectedGeneration: Long
    ): RestoredChapter? {
        if (chapterIndex < 0) return null
        val content = chapterPlaybackCoordinator.loadChapter(chapterIndex) ?: return null
        ensureRestoreCurrent(expectedGeneration)
        val segmentedChunks = withContext(Dispatchers.Default) {
            TtsSentenceSegmenter.segment(content.chunks, activeSettings.language)
        }
        return RestoredChapter(
            content = content,
            chunks = segmentedChunks
        )
    }

    private suspend fun findNonEmptyChapter(
        startChapterIndex: Int,
        expectedGeneration: Long
    ): RestoredChapter? = findNextNonEmptyChapter(
        startChapterIndex = startChapterIndex + 1,
        expectedGeneration = expectedGeneration
    ) ?: findPreviousNonEmptyChapter(
        startChapterIndex = startChapterIndex - 1,
        expectedGeneration = expectedGeneration
    )

    private suspend fun findNextNonEmptyChapter(
        startChapterIndex: Int,
        expectedGeneration: Long
    ): RestoredChapter? {
        var chapterIndex = startChapterIndex.coerceAtLeast(0)
        while (true) {
            val chapter = loadSegmentedChapter(chapterIndex, expectedGeneration) ?: return null
            if (chapter.chunks.isNotEmpty()) return chapter
            chapterIndex++
        }
    }

    private suspend fun findPreviousNonEmptyChapter(
        startChapterIndex: Int,
        expectedGeneration: Long
    ): RestoredChapter? {
        var chapterIndex = startChapterIndex
        while (chapterIndex >= 0) {
            val chapter = loadSegmentedChapter(chapterIndex, expectedGeneration)
            if (chapter != null && chapter.chunks.isNotEmpty()) return chapter
            chapterIndex--
        }
        return null
    }


    private suspend fun loadReadingWidgetProjection(
        snapshot: TtsPlaybackSnapshot,
        relativeMove: Int,
        expectedGeneration: Long
    ): ReadingWidgetProjection {
        val book = chapterPlaybackCoordinator.findBook(snapshot.bookId)
            ?: error("Widget book is no longer in the library")
        ensureRestoreCurrent(expectedGeneration)
        chapterPlaybackCoordinator.prepare(snapshot.bookId, snapshot.preferAiContent)
        ensureRestoreCurrent(expectedGeneration)

        val loadedChapters = mutableMapOf<Int, RestoredChapter>()
        val totalChapters = book.totalChapters.coerceAtLeast(1)

        suspend fun getOrLoadChapter(cIndex: Int): RestoredChapter? {
            if (cIndex < 0 || cIndex >= totalChapters) return null
            if (loadedChapters.containsKey(cIndex)) return loadedChapters[cIndex]
            val loaded = loadSegmentedChapter(cIndex, expectedGeneration)
            if (loaded != null) {
                loadedChapters[cIndex] = loaded
            }
            return loaded
        }

        val targetPos = TtsReadingWidgetParagraphNavigator.calculateTargetPosition(
            currentChapterIndex = snapshot.chapterIndex,
            currentParagraphIndex = snapshot.paragraphIndex,
            relativeMove = relativeMove,
            totalChapters = totalChapters,
            getParagraphCount = { cIndex ->
                val ch = getOrLoadChapter(cIndex)
                if (ch != null) totalParagraphCount(ch.chunks) else 0
            }
        )

        var chapter = getOrLoadChapter(targetPos.chapterIndex)
            ?: loadSegmentedChapter(0, expectedGeneration)
            ?: error("Book has no readable chapter")

        if (chapter.chunks.isEmpty()) {
            chapter = findNonEmptyChapter(chapter.content.chapterIndex, expectedGeneration)
                ?: error("Book has no readable content")
        }

        val targetParagraph = targetPos.paragraphIndex
        val currentIndex = chapter.chunks.indexOfFirst { it.paragraphIndex >= targetParagraph }
            .takeIf { it >= 0 }
            ?: chapter.chunks.lastIndex
        val paragraphIndex = chapter.chunks.getOrNull(currentIndex)?.paragraphIndex ?: 0
        return ReadingWidgetProjection(
            book = book,
            chapter = chapter,
            currentIndex = currentIndex.coerceAtLeast(0),
            paragraphIndex = paragraphIndex,
            totalParagraphs = totalParagraphCount(chapter.chunks)
        )
    }
    private fun ensureRestoreCurrent(expectedGeneration: Long) {
        if (expectedGeneration != playbackGeneration) {
            throw CancellationException("Playback restore was superseded")
        }
    }

    private fun applyRestoredPlayback(
        restored: RestoredPlayback,
        snapshot: TtsPlaybackSnapshot,
        relativeMove: Int
    ) {
        bookId = restored.book.id
        bookTitle = restored.book.title
        bookCoverPath = restored.book.coverPath
        author = restored.book.displayAuthor
        preferAiContent = snapshot.preferAiContent
        currentChapterIndex = restored.chapter.content.chapterIndex
        currentChapterTitle = restored.chapter.content.chapterTitle
        updateActiveChunks(restored.chapter.chunks)
        currentIndex = restored.currentIndex
        currentCoverBitmap = restored.coverBitmap
        isReadingPlaceLoaded = snapshot.isReadingPlace
        markListeningPositionSaved()
        activeSettings = voiceProfiles.settingsFor(bookId).normalizedForPlayback()
        applySettingsToEngines(activeSettings)
        rebuildEstimatedTimeline(activeSettings.speed)
        currentTimelinePositionMs = if (
            relativeMove == 0 && currentChapterIndex == snapshot.chapterIndex
        ) {
            snapshot.timelinePositionMs.coerceIn(0L, estimatedTotalDurationMs)
        } else {
            currentChunkStartPositionMs
        }
        playbackStartedAtElapsedRealtimeMs = null
    }

    private fun clearRestoredPlaybackData() {
        updateActiveChunks(emptyList())
        currentIndex = 0
        currentChapterIndex = 0
        bookId = ""
        bookTitle = getString(R.string.tts_default_book_title)
        author = getString(R.string.tts_default_author)
        currentChapterTitle = ""
        bookCoverPath = null
        preferAiContent = false
        voiceCast.clear()
        currentCoverBitmap = null
        currentTimelinePositionMs = 0L
        currentChunkStartPositionMs = 0L
        estimatedChunkDurationsMs = LongArray(0)
        estimatedChunkStartPositionsMs = LongArray(0)
        estimatedTotalDurationMs = 0L
        chapterPlaybackCoordinator.clear()
    }

    private data class RestoredChapter(
        val content: TtsChapterContent,
        val chunks: List<TtsChunk>
    )

    private data class ReadingWidgetProjection(
        val book: Book,
        val chapter: RestoredChapter,
        val currentIndex: Int,
        val paragraphIndex: Int,
        val totalParagraphs: Int
    )
    private data class RestoredPlayback(
        val book: Book,
        val chapter: RestoredChapter,
        val currentIndex: Int,
        val coverBitmap: Bitmap?
    )

    fun getAvailableVoices(
        isAiVoice: Boolean? = null,
        language: String = "vi"
    ): List<com.epubpro.domain.model.TtsVoice> = when (isAiVoice) {
        true -> vieNeuTurboTtsEngineWrapper.getAvailableVoices(language) +
            vieNeuTtsEngineWrapper.getAvailableVoices(language) +
            piperTtsEngineWrapper.getAvailableVoices(language)
        false -> nativeTtsEngine.getAvailableVoices(language)
        null -> currentEngine.getAvailableVoices(language)
    }

    /**
     * Đọc thử một đoạn chữ bằng cấu hình cho trước; đang nghe sách thì tạm dừng sách.
     *
     * @param sampleText Đoạn chữ cần đọc.
     * @param settings Cấu hình giọng dùng để đọc.
     */
    fun speakPreview(
        sampleText: String = getString(R.string.tts_preview_sample_text),
        settings: TtsSettings
    ) {
        speakPreview(listOf(sampleText), settings)
    }

    /**
     * Đọc thử lần lượt từng câu; lần đọc thử trước, nếu còn, bị dừng. Đang nghe sách thì tạm dừng sách.
     *
     * @param sentences Các câu cần đọc. Đưa từng câu để có tiếng sớm và dừng được ngay.
     * @param settings Cấu hình giọng dùng để đọc.
     * @param onStarted Gọi trên main thread khi câu đầu bắt đầu có tiếng.
     * @param onFinished Gọi trên main thread khi đọc xong, lỗi, hoặc bị dừng.
     */
    fun speakPreview(
        sentences: List<String>,
        settings: TtsSettings,
        onStarted: () -> Unit = {},
        onFinished: () -> Unit = {}
    ) {
        val spoken = sentences.map(SpokenTextCleaner::clean).filter { it.isNotEmpty() }
            .mapIndexed { index, text -> TtsChunk(PREVIEW_CHUNK_ID + index, paragraphIndex = index, text = text) }
        startPreview(spoken, settings, onStarted) { onFinished() }
    }

    /**
     * Đọc thử một cách phát âm đứng riêng. Gọi [endReadingTrial] khi thử xong.
     *
     * @param reading Cách đọc cần nghe.
     * @param settings Cài đặt giọng của sách.
     */
    fun tryReading(reading: String, settings: TtsSettings) {
        pauseForReadingTrial()
        speakPreview(listOf(reading), settings)
    }

    /**
     * Đọc thử cả câu trong truyện với bộ quy tắc cho trước, bằng đúng giọng người dẫn và nhân vật của sách. Gọi
     * [endReadingTrial] khi thử xong.
     *
     * @param sample Câu cần đọc.
     * @param preferences Quy tắc cần thử, không được lưu.
     * @param id ID sách.
     * @param settings Cài đặt giọng của sách.
     */
    fun tryReading(sample: ReadingSample, preferences: ContentFilterPreferences, id: String, settings: TtsSettings) {
        pauseForReadingTrial()
        stopPreview()
        val normalized = settings.normalizedForPlayback()
        val generation = ++previewGeneration
        serviceScope.launch {
            val cast = TtsVoiceCast.usableOf(bookVoiceCastStore.observe(id).first(), normalized)
            // Trong lúc đọc bảng giọng, người dùng có thể đã đóng bảng hoặc bấm nghe bản khác.
            if (generation != previewGeneration) return@launch
            val speech = sample.toSpeech(preferences, id, normalized, cast)
            startPreview(listOfNotNull(speech?.copy(id = PREVIEW_CHUNK_ID)), normalized)
        }
    }

    /** Tạm dừng sách trước khi thử cách đọc và nhớ để nghe tiếp sau đó. */
    private fun pauseForReadingTrial() {
        if (!isPlaybackRunning()) return
        pause()
        resumesAfterReadingTrial = true
    }

    /** Thôi thử cách đọc: dừng câu đang đọc thử và nghe tiếp sách từ đúng câu đang dở nếu lúc bắt đầu thử sách đang phát. */
    fun endReadingTrial() {
        stopPreview()
        val resumes = resumesAfterReadingTrial
        resumesAfterReadingTrial = false
        val state = _playerState.value
        if (resumes && (state is TtsPlayerState.Paused || state == TtsPlayerState.Loading)) {
            resume(rewindsAfterBreak = false)
        }
    }

    private val _missedSentencePlaying = MutableStateFlow<MissedSentence?>(null)

    /** Câu đang được nghe bù, `null` khi không nghe bù. */
    val missedSentencePlaying: StateFlow<MissedSentence?> = _missedSentencePlaying.asStateFlow()

    /**
     * Theo dõi các câu bị bỏ qua vì giọng đọc lỗi.
     *
     * @param id ID sách.
     * @return Các câu chưa nghe bù, theo thứ tự trong sách.
     */
    fun missedSentencesOf(id: String): Flow<List<MissedSentence>> = missedSentences.observe(id)

    /**
     * Nghe bù lần lượt các câu bị bỏ qua. Sách đang phát thì tạm dừng và chỗ nghe không đổi; gọi [endReadingTrial] khi
     * xong để nghe tiếp. Câu đọc được thì ra khỏi danh sách, câu vẫn lỗi thì ở lại.
     *
     * @param id ID sách.
     * @param sentences Các câu cần nghe, theo thứ tự.
     */
    fun listenToMissed(id: String, sentences: List<MissedSentence>) {
        pauseForReadingTrial()
        stopPreview()
        val settings = voiceProfiles.settingsFor(id).normalizedForPlayback()
        val generation = ++previewGeneration
        serviceScope.launch {
            val cast = TtsVoiceCast.usableOf(bookVoiceCastStore.observe(id).first(), settings)
            if (generation == previewGeneration) playMissed(id, sentences, settings, cast)
        }
    }

    /**
     * Đọc câu đầu của hàng đợi rồi sang câu sau. Giọng AI lỗi thì thử giọng hệ thống, như khi nghe sách.
     *
     * @param id ID sách.
     * @param queue Các câu còn phải đọc.
     * @param settings Cài đặt giọng để đọc câu đầu.
     * @param cast Các nhân vật có giọng dùng được.
     * @param next Cài đặt giọng cho các câu sau.
     */
    private fun playMissed(
        id: String,
        queue: List<MissedSentence>,
        settings: TtsSettings,
        cast: List<CharacterVoice>,
        next: TtsSettings = settings
    ) {
        val sentence = queue.firstOrNull()
        if (sentence == null) {
            _missedSentencePlaying.value = null
            return
        }
        val speech = missedSpeech(id, sentence, settings, cast)
        if (speech == null) {
            // Quy tắc lọc chữ hiện tại không còn gì để đọc ở câu này.
            forgetMissed(id, sentence)
            playMissed(id, queue.drop(1), next, cast)
            return
        }
        startPreview(listOf(speech), settings) { end ->
            _missedSentencePlaying.value = null
            when (end) {
                PreviewEnd.COMPLETED -> {
                    forgetMissed(id, sentence)
                    playMissed(id, queue.drop(1), next, cast)
                }
                PreviewEnd.FAILED -> if (settings.isAiVoice) {
                    playMissed(id, queue, settings.copy(isAiVoice = false, voiceId = ""), cast, next)
                } else {
                    playMissed(id, queue.drop(1), next, cast)
                }
                PreviewEnd.STOPPED -> Unit
            }
        }
        if (previewEngine != null) _missedSentencePlaying.value = sentence
    }

    /**
     * Bỏ một câu khỏi danh sách nghe bù.
     *
     * @param id ID sách.
     * @param sentence Câu đã nghe được.
     */
    private fun forgetMissed(id: String, sentence: MissedSentence) {
        missedSentences.remove(id, sentence.chapterIndex, sentence.paragraphIndex, sentence.fraction)
    }

    /**
     * Chuẩn bị một câu nghe bù theo từ điển phát âm và giọng lời thoại hiện tại.
     *
     * @param id ID sách.
     * @param sentence Câu cần đọc.
     * @param settings Cài đặt giọng.
     * @param cast Các nhân vật có giọng dùng được.
     * @return Câu để đọc, `null` khi không còn gì để đọc.
     */
    private fun missedSpeech(
        id: String,
        sentence: MissedSentence,
        settings: TtsSettings,
        cast: List<CharacterVoice>
    ): TtsChunk? {
        val rules = readerPreferencesManager.getFilterPreferences().forSpeech(id)
        val spoken = SpokenTextCleaner.clean(ContentSanitizer.sanitize(sentence.text, rules))
        if (spoken.isEmpty()) return null
        val parts = if (SpeechPlanner.isNeeded(settings, cast)) {
            SpeechPlanner.plan(
                sentences = listOf(sentence.text),
                index = 0,
                previousParagraph = emptyList(),
                settings = settings,
                cast = cast,
                speak = { ContentSanitizer.sanitize(it, rules) }
            )
        } else {
            emptyList()
        }
        return TtsChunk(PREVIEW_CHUNK_ID, sentence.paragraphIndex, spoken, parts = parts)
    }

    /**
     * Đọc thử một đoạn truyện mẫu theo nhịp đọc đang chọn, để so các mức với nhau.
     *
     * @param settings Cấu hình giọng và nhịp đọc cần thử.
     */
    fun previewRhythm(settings: TtsSettings) {
        val normalized = settings.normalizedForPlayback()
        startPreview(
            RhythmSample.chunks(getString(R.string.tts_rhythm_preview_sample), normalized, PREVIEW_CHUNK_ID),
            normalized
        )
    }

    /**
     * Bắt đầu một lần đọc thử; lần trước, nếu còn, bị dừng. Đang nghe sách thì tạm dừng sách.
     *
     * @param spoken Các câu đã sẵn sàng đưa cho máy đọc.
     * @param settings Cấu hình giọng dùng để đọc.
     * @param onStarted Gọi trên main thread khi câu đầu bắt đầu có tiếng.
     * @param onFinished Gọi trên main thread khi đọc xong, lỗi, hoặc bị dừng.
     */
    private fun startPreview(
        spoken: List<TtsChunk>,
        settings: TtsSettings,
        onStarted: () -> Unit = {},
        onFinished: (PreviewEnd) -> Unit = {}
    ) {
        stopPreview()
        if (isPlaybackRunning()) pause()
        // Người dùng đã chuyển sang nghe thử nên sách không tự phát lại khi có lại audio focus.
        pausedBySystem = false
        detachPausedNotificationIfNeeded()
        if (spoken.isEmpty()) {
            onFinished(PreviewEnd.STOPPED)
            return
        }
        if (!audioFocusController.requestFocus()) {
            Toast.makeText(applicationContext, R.string.tts_audio_focus_error, Toast.LENGTH_SHORT).show()
            onFinished(PreviewEnd.STOPPED)
            return
        }
        val normalized = settings.normalizedForPlayback()
        val testEngine = engineFor(normalized)
        testEngine.setLanguage(normalized.language)
        testEngine.setSpeed(normalized.speed)
        testEngine.setPitch(normalized.pitch)
        testEngine.setVoice(normalized.voiceId)
        if (testEngine is VieNeuTtsEngineWrapper) {
            testEngine.setSynthesisConfig(
                steps = normalized.vieNeuSteps,
                cfg = normalized.vieNeuCfg,
                sway = normalized.vieNeuSway,
                threads = normalized.vieNeuThreads
            )
        }
        previewEngine = testEngine
        previewOnFinished = onFinished
        syncSceneMusic()
        speakPreviewSentence(testEngine, spoken, index = 0, generation = ++previewGeneration, onStarted)
    }

    /**
     * Đọc một câu của lần đọc thử rồi chuyển sang câu kế tiếp.
     *
     * @param engine Engine đang đọc thử.
     * @param sentences Các câu của lần đọc thử.
     * @param index Câu cần đọc.
     * @param generation Số thứ tự của lần đọc thử; lời gọi lại của lần cũ bị bỏ qua.
     * @param onStarted Gọi khi câu này bắt đầu có tiếng.
     */
    private fun speakPreviewSentence(
        engine: TtsEngine,
        sentences: List<TtsChunk>,
        index: Int,
        generation: Int,
        onStarted: () -> Unit = {}
    ) {
        // Engine gọi lại từ luồng nền.
        val onMain = { action: () -> Unit ->
            serviceScope.launch { if (generation == previewGeneration) action() }
        }
        startPreviewWatchdog(engine, sentences[index].text, generation)
        engine.setGain(1f)
        engine.speak(
            chunk = sentences[index],
            onChunkStart = {
                onMain {
                    onStarted()
                    if (index < sentences.lastIndex) engine.prefetch(sentences[index + 1])
                }
            },
            onChunkDone = {
                onMain {
                    if (index < sentences.lastIndex) {
                        speakPreviewSentence(engine, sentences, index + 1, generation)
                    } else {
                        // VieNeu giữ track mở để chờ câu sau; không đóng thì hệ thống vẫn coi app đang phát.
                        if (engine is VieNeuTtsEngineWrapper || engine is VieNeuTurboTtsEngineWrapper) engine.stop()
                        finishPreview(PreviewEnd.COMPLETED)
                    }
                }
            },
            onError = { message ->
                onMain {
                    Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
                    stopPreview(PreviewEnd.FAILED)
                }
            }
        )
    }

    /**
     * Hẹn giờ cho câu đang đọc thử. Engine có thể im lặng mà không báo xong lẫn báo lỗi; khi đó phải dừng để
     * trả audio focus và không để nút kẹt ở trạng thái đang đọc.
     *
     * @param engine Engine đang đọc thử.
     * @param text Câu đang đọc.
     * @param generation Số thứ tự của lần đọc thử.
     */
    private fun startPreviewWatchdog(engine: TtsEngine, text: String, generation: Int) {
        previewWatchdogJob?.cancel()
        val timeoutMs = TtsChunkFailurePolicy.timeoutMs(
            estimatedChunkDurationMs = estimateChunkDurationMs(text, 1f),
            engineIsAi = engine !== nativeTtsEngine
        )
        previewWatchdogJob = serviceScope.launch {
            delay(timeoutMs)
            if (generation != previewGeneration) return@launch
            Toast.makeText(applicationContext, R.string.tts_chunk_timeout_error, Toast.LENGTH_SHORT).show()
            stopPreview(PreviewEnd.FAILED)
        }
    }

    /** Dừng đọc thử. Không làm gì nếu không còn đang đọc thử, nên không đụng tới phiên nghe sách. */
    fun stopPreview() = stopPreview(PreviewEnd.STOPPED)

    /**
     * Dừng đọc thử vì một lý do cho trước.
     *
     * @param end Lý do, báo lại cho bên đã yêu cầu.
     */
    private fun stopPreview(end: PreviewEnd) {
        // Kể cả khi chưa có tiếng: lần đọc thử còn đang chuẩn bị cũng phải bỏ.
        previewGeneration++
        val engine = previewEngine ?: return
        engine.stop()
        finishPreview(end)
    }

    /** Vì sao một lần đọc thử kết thúc. */
    private enum class PreviewEnd { COMPLETED, FAILED, STOPPED }

    /**
     * Kết thúc lần đọc thử: trả audio focus, đặt lại cấu hình nghe sách và báo cho bên đã yêu cầu.
     *
     * @param end Lý do kết thúc.
     */
    private fun finishPreview(end: PreviewEnd) {
        previewGeneration++
        previewWatchdogJob?.cancel()
        previewWatchdogJob = null
        previewEngine = null
        val onFinished = previewOnFinished
        previewOnFinished = null
        audioFocusController.abandonFocus()
        applySettingsToEngines(activeSettings)
        syncSceneMusic()
        onFinished?.invoke(end)
    }

    /** Áp dụng ngay cài đặt giọng đọc mới nhất cho sách đang nghe; không có gì đổi thì không làm gì. */
    fun refreshSettings() {
        val normalized = voiceProfiles.settingsFor(bookId).normalizedForPlayback()
        if (normalized == activeSettings) return

        val previousState = _playerState.value
        val shouldRestoreSnapshot = isRestoringSnapshot
        val shouldRestart =
            previousState is TtsPlayerState.Playing ||
                previousState is TtsPlayerState.Preparing

        invalidatePlayback()
        currentEngine.stop()
        // Người dùng vừa đổi cấu hình: bỏ fallback cũ để thử lại đúng engine đã chọn.
        resetChunkFailureState()
        activeSettings = normalized
        applySettingsToEngines(normalized)
        currentEngine = engineFor(normalized)
        rebuildEstimatedTimeline(normalized.speed)

        if (shouldRestoreSnapshot) {
            restoreSnapshotAndPlay(0)
        } else if (shouldRestart && chunks.isNotEmpty()) {
            playCurrentChunk()
        } else if (previousState is TtsPlayerState.Paused && chunks.isNotEmpty()) {
            currentChunkStartPositionMs =
                estimatedChunkStartPositionsMs.getOrElse(currentIndex) { 0L }
            currentTimelinePositionMs = currentChunkStartPositionMs
            val currentChunk = chunks[currentIndex]
            _playerState.value = previousState.copy(
                currentChunk = currentChunk,
                totalChunks = chunks.size
            )
            publishWidgetState()
            mediaSessionManager.updateMetadata(
                bookTitle = bookTitle,
                author = author,
                currentSnippet = currentChunk.text,
                durationMs = estimatedTotalDurationMs
            )
            mediaSessionManager.updatePlaybackState(
                isPlaying = false,
                positionMs = currentTimelinePositionMs
            )
            saveCurrentSnapshot(currentTimelinePositionMs)
            publishBubbleModel()
        }
    }

    /**
     * Đặt hoặc bỏ hẹn giờ tắt.
     *
     * @param option Lựa chọn của người dùng.
     * @param chapters Số chương được nghe tính cả chương hiện tại, chỉ dùng với [SleepTimerOption.END_OF_CHAPTER].
     */
    fun setSleepTimer(option: SleepTimerOption, chapters: Int = 1) {
        sleepTimer.set(option, chapters)
        when {
            !sleepTimer.isActive -> sleepTimerStart = null
            // Đổi hoặc gia hạn trong cùng một lần nghe thì vẫn tính từ lúc bật đầu tiên.
            sleepTimerStart == null && isPlaybackSessionActive() -> rememberSleepTimerStart()
        }
    }

    /** Nhớ chỗ đang nghe là chỗ bật hẹn giờ, ghi cả vào lịch sử nghe để app bị tắt giữa chừng vẫn tìm lại được. */
    private fun rememberSleepTimerStart() {
        val sentence = chunks.getOrNull(currentIndex) ?: return
        sleepTimerStart = TtsListeningPosition.of(bookId, currentChapterIndex, chunks, currentIndex)?.point
        if (!isOnlineSession) historyRecorder.recordNow(bookId, currentChapterIndex, sentence)
    }

    /**
     * Nghe một chỗ bất kỳ của sách mà không cần màn đọc nạp sẵn chương; chỗ đang nghe dở được lưu lại trước.
     *
     * @param id ID sách, hoặc ID của [OnlineBookId] với truyện online chưa tải về.
     * @param point Chỗ bắt đầu nghe.
     */
    fun listenFrom(id: String, point: BookPoint) {
        stopPreview()
        if (bookId != id) sleepTimerStart = null
        saveListeningPosition()
        rememberListeningPlace()
        playbackSnapshotStore.saveSnapshot(
            TtsPlaybackSnapshot(
                bookId = id,
                chapterIndex = point.chapterIndex,
                paragraphIndex = point.paragraphIndex,
                sentenceIndex = 0,
                preferAiContent = preferAiContent && bookId == id,
                timelinePositionMs = 0L
            )
        )
        restoreSnapshot(relativeMove = 0, playWhenReady = true, startPoint = point)
    }

    /**
     * Bỏ lời mời nghe lại từ lúc bật hẹn giờ.
     *
     * @param id ID sách.
     */
    fun forgetSleepTimerStart(id: String) = chapterPlaybackCoordinator.forgetSleepTimerStart(id)

    /**
     * Đoạn kế tiếp có thể đọc thành tiếng.
     *
     * @property index Vị trí trong danh sách đoạn của chương.
     * @property shown Đoạn đã áp bộ lọc của người dùng, để hiển thị.
     * @property spoken Đoạn đã đổi cách phát âm và bỏ ký hiệu trang trí, để đưa cho máy đọc.
     */
    private class Speech(val index: Int, val shown: TtsChunk, val spoken: TtsChunk)

    /**
     * Tìm ngược câu gần nhất còn chữ để đọc sau khi lọc, dùng khi lùi.
     *
     * @param chunks Các câu của chương.
     * @param fromIndex Vị trí bắt đầu tìm, gồm cả vị trí này; âm thì không có gì để tìm.
     * @return Vị trí câu, hoặc `null` khi từ đó về đầu chương không còn câu nào đọc được.
     */
    private fun lastSpokenIndex(chunks: List<TtsChunk>, fromIndex: Int): Int? {
        val filterPrefs = readerPreferencesManager.getFilterPreferences()
        val whole = wholeParagraphsFor(chunks, filterPrefs.forDisplay(), filterPrefs.forSpeech(bookId))
        return (fromIndex.coerceAtMost(chunks.lastIndex) downTo 0).firstOrNull { whole.textsAt(it).second.isNotEmpty() }
    }

    /**
     * Tìm đoạn đầu tiên còn chữ để đọc, bỏ qua đoạn bị lọc hết hoặc chỉ có ký hiệu như `***`.
     *
     * @param chunks Các đoạn của chương.
     * @param fromIndex Vị trí bắt đầu tìm.
     * @return Đoạn cần đọc, hoặc `null` nếu từ đó tới cuối chương không còn gì để đọc.
     */
    private fun nextSpeech(chunks: List<TtsChunk>, fromIndex: Int): Speech? {
        val filterPrefs = readerPreferencesManager.getFilterPreferences()
        val displayRules = filterPrefs.forDisplay()
        val speechRules = filterPrefs.forSpeech(bookId)
        val cast = voiceCast.usableFor(activeSettings)
        val whole = wholeParagraphsFor(chunks, displayRules, speechRules)
        for (index in fromIndex..chunks.lastIndex) {
            val (shown, spoken) = whole.textsAt(index)
            if (spoken.isNotEmpty()) {
                val parts = if (SpeechPlanner.isNeeded(activeSettings, cast)) {
                    speechParts(chunks, index, displayRules, speechRules, cast)
                } else {
                    emptyList()
                }
                val delivery = delivery(chunks, index, displayRules, whole)
                return Speech(
                    index,
                    shown,
                    shown.copy(
                        text = spoken,
                        parts = parts,
                        pauseBeforeMs = delivery.pauseBeforeMs,
                        speedFactor = delivery.speedFactor
                    )
                )
            }
        }
        return null
    }

    /**
     * Chọn nhịp đọc của một câu theo đoạn chứa nó, đoạn đọc trước đó và loại cảnh. Chương chưa chấm cảnh xong thì
     * coi như cảnh thường để không phải chờ.
     *
     * @param chunks Các câu của chương.
     * @param index Câu đang xét.
     * @param displayRules Quy tắc lọc chữ hiển thị.
     * @param whole Bộ lọc của chương.
     * @return Nhịp của câu, là nhịp thường khi đang tắt.
     */
    private fun delivery(
        chunks: List<TtsChunk>,
        index: Int,
        displayRules: ContentFilterPreferences,
        whole: WholeParagraphs
    ): SpeechDelivery {
        if (activeSettings.rhythm == ReadingRhythm.OFF) return SpeechDelivery()
        scoreChapterMoods(chunks, displayRules)
        val paragraph = chunks[index].paragraphIndex
        var start = index
        while (start > 0 && chunks[start - 1].paragraphIndex == paragraph) start--
        var end = index
        while (end < chunks.lastIndex && chunks[end + 1].paragraphIndex == paragraph) end++

        // Lùi qua những dòng không đọc để biết câu nào vừa được nghe.
        var last = start - 1
        var crossesSceneBreak = false
        while (last >= 0 && whole.textsAt(last).second.isEmpty()) {
            if (SpeechRhythm.isSceneBreak(chunks[last].text)) crossesSceneBreak = true
            last--
        }
        val previousParagraph = chunks.getOrNull(last)?.paragraphIndex
        var first = last
        while (first > 0 && chunks[first - 1].paragraphIndex == previousParagraph) first--

        val moods = chapterMoods.takeIf { chapterMoodsSource === chunks }.orEmpty()
        val mood = moods[paragraph] ?: SceneMood.CALM
        return SpeechRhythm.deliver(
            activeSettings.rhythm,
            SpeechRhythm.Moment(
                paragraph = (start..end).map { whole.textsAt(it).first.text },
                index = index - start,
                previousParagraph = if (last < 0) emptyList() else (first..last).map { whole.textsAt(it).first.text },
                crossesSceneBreak = crossesSceneBreak,
                mood = mood,
                previousMood = previousParagraph?.let { moods[it] } ?: mood
            )
        )
    }

    /**
     * Chấm loại cảnh của chương ở luồng nền, một lần cho mỗi chương.
     *
     * @param chunks Các câu của chương.
     * @param displayRules Quy tắc lọc chữ hiển thị.
     */
    private fun scoreChapterMoods(chunks: List<TtsChunk>, displayRules: ContentFilterPreferences) {
        if (chapterMoodsSource === chunks) return
        chapterMoodsSource = chunks
        chapterMoods = null
        chapterMoodsJob?.cancel()
        chapterMoodsJob = serviceScope.launch {
            chapterMoods = withContext(Dispatchers.Default) { paragraphMoods(chunks, displayRules) }
        }
    }

    /**
     * Chia câu đang xét thành các phần theo giọng lời thoại và cảm xúc; chỉ lọc chữ của đoạn chứa câu và đoạn liền
     * trước, không quét cả chương.
     *
     * @param chunks Các câu của chương.
     * @param index Câu đang xét.
     * @param displayRules Quy tắc lọc chữ hiển thị.
     * @param speechRules Quy tắc đổi cách phát âm.
     * @param cast Bảng giọng nhân vật dùng được với giọng đang chọn.
     * @return Các phần của câu, rỗng khi đọc như thường.
     */
    private fun speechParts(
        chunks: List<TtsChunk>,
        index: Int,
        displayRules: ContentFilterPreferences,
        speechRules: ContentFilterPreferences,
        cast: List<CharacterVoice>
    ): List<TtsSpeechPart> {
        val paragraph = chunks[index].paragraphIndex
        var start = index
        while (start > 0 && chunks[start - 1].paragraphIndex == paragraph) start--
        var end = index
        while (end < chunks.lastIndex && chunks[end + 1].paragraphIndex == paragraph) end++
        var previousStart = start
        while (previousStart > 0 && chunks[previousStart - 1].paragraphIndex == chunks[start - 1].paragraphIndex) {
            previousStart--
        }
        // Mỗi câu của đoạn đều cần chữ của cả đoạn nên nhớ lại, khỏi lọc lại từ đầu cho từng câu.
        val source = chunks to displayRules
        if (source != filteredParagraphsSource) {
            filteredParagraphsSource = source
            filteredParagraphs.clear()
        }
        val whole = wholeParagraphsFor(chunks, displayRules, speechRules)
        // Quy tắc phát âm đã đổi cả đoạn thì chữ thay không còn chia theo lời thoại của đoạn gốc được nữa.
        if (whole.speech.textFor(index) != null) return emptyList()
        val filtered = { from: Int, until: Int ->
            filteredParagraphs.getOrPut(from until until) {
                (from until until).map {
                    whole.display.textFor(it) ?: ContentSanitizer.sanitize(chunks[it].text, displayRules)
                }
            }
        }
        return SpeechPlanner.plan(
            sentences = filtered(start, end + 1),
            index = index - start,
            previousParagraph = filtered(previousStart, start),
            settings = activeSettings,
            cast = cast,
            speak = { ContentSanitizer.sanitize(it, speechRules) }
        )
    }

    /**
     * Bộ lọc cả đoạn đã nhớ kết quả của một chương.
     *
     * @property chunks Các câu của chương đã dùng để tạo.
     * @property displayRules Quy tắc hiển thị đã dùng để tạo.
     * @property speechRules Quy tắc phát âm đã dùng để tạo.
     * @property display Lọc theo quy tắc hiển thị.
     * @property speech Bỏ hoặc đổi cả đoạn khi đọc.
     */
    private class WholeParagraphs(
        val chunks: List<TtsChunk>,
        val displayRules: ContentFilterPreferences,
        val speechRules: ContentFilterPreferences
    ) {
        val display = WholeParagraphFilter(chunks, displayRules)
        val speech = WholeParagraphFilter(chunks, speechRules)

        /**
         * Lọc một câu như khi đọc.
         *
         * @param index Vị trí câu trong [chunks].
         * @return Câu với chữ hiển thị, và chữ sẽ đọc (rỗng khi không có gì để đọc).
         */
        fun textsAt(index: Int): Pair<TtsChunk, String> {
            val shown = chunks[index].run {
                copy(text = display.textFor(index) ?: ContentSanitizer.sanitize(text, displayRules))
            }
            return shown to SpokenTextCleaner.clean(
                speech.textFor(index) ?: ContentSanitizer.sanitize(shown.text, speechRules)
            )
        }
    }

    /**
     * Lấy bộ lọc cả đoạn đang nhớ, chỉ tạo mới khi đổi chương hoặc đổi quy tắc.
     *
     * @param chunks Các câu của chương.
     * @param displayRules Quy tắc lọc chữ hiển thị.
     * @param speechRules Quy tắc đổi cách phát âm.
     * @return Bộ lọc dùng cho chương đó.
     */
    private fun wholeParagraphsFor(
        chunks: List<TtsChunk>,
        displayRules: ContentFilterPreferences,
        speechRules: ContentFilterPreferences
    ): WholeParagraphs = wholeParagraphs?.takeIf {
        it.chunks === chunks && it.displayRules == displayRules && it.speechRules == speechRules
    } ?: WholeParagraphs(chunks, displayRules, speechRules).also { wholeParagraphs = it }

    private fun advancePastCurrentSentence() {
        if (sleepTimer.stopsAfterSentence) {
            stopAtNextSentence()
        } else if (currentIndex < chunks.lastIndex) {
            currentIndex++
            playCurrentChunk()
        } else {
            finishChapter()
        }
    }

    /** Hết giờ hẹn đúng lúc xong câu: dừng và để lần nghe sau bắt đầu từ câu chưa đọc. */
    private fun stopAtNextSentence() {
        if (currentIndex < chunks.lastIndex) {
            currentIndex++
            currentChunkStartPositionMs = estimatedChunkStartPositionsMs.getOrElse(currentIndex) { 0L }
            currentTimelinePositionMs = currentChunkStartPositionMs
        }
        playbackStartedAtElapsedRealtimeMs = null
        stopSession(endedBySleepTimer = true)
    }

    /** Chương đã đọc xong: tự sang chương kế, trừ khi đã nghe đủ số chương hẹn. */
    private fun finishChapter() {
        if (hasHeardChapter && sleepTimer.onChapterFinished(currentChapterIndex)) {
            saveListeningPosition(timerStart = sleepTimerStart)
            finishPlayback()
            return
        }
        val expectedGeneration = playbackGeneration
        serviceScope.launch { advanceToNextChapter(expectedGeneration) }
    }

    private suspend fun advanceToNextChapter(expectedGeneration: Long) {
        if (expectedGeneration != playbackGeneration) return

        invalidatePlayback()
        val navigationGeneration = playbackGeneration
        currentEngine.stop()
        playbackStartedAtElapsedRealtimeMs = null
        enterChapterTransitionState()

        val preparationResult = awaitChapterPreparation()
        if (navigationGeneration != playbackGeneration) return
        if (preparationResult.isFailure) {
            val error = preparationResult.exceptionOrNull()
            if (error is CancellationException) throw error
            showPlaybackError(playbackErrorMessage(error, R.string.tts_error_prepare_next_chapter))
            return
        }

        var nextChapterIndex = currentChapterIndex + 1
        while (true) {
            val nextChapterResult = runCatching {
                chapterPlaybackCoordinator.loadChapter(nextChapterIndex)
            }
            if (navigationGeneration != playbackGeneration) return
            val nextChapter = nextChapterResult.getOrElse { error ->
                if (error is CancellationException) throw error
                showPlaybackError(playbackErrorMessage(error, R.string.tts_error_load_next_chapter))
                return
            }

            if (nextChapter == null) {
                // Truyện web có thể còn chương trên trang nguồn: chờ lấy rồi đọc tiếp thay vì kết thúc.
                val extension = chapterPlaybackCoordinator.extendWebNovel()
                if (navigationGeneration != playbackGeneration) return
                if (extension == TtsWebNovelExtension.EXTENDED) continue
                if (extension == TtsWebNovelExtension.BLOCKED) {
                    showPlaybackError(getString(R.string.tts_error_web_next_blocked))
                    return
                }
                chapterPlaybackCoordinator.saveBookCompletedProgress(lastChapterIndex = nextChapterIndex - 1)
                if (navigationGeneration != playbackGeneration) return
                finishPlayback()
                return
            }

            val nextChunks = withContext(Dispatchers.Default) {
                TtsSentenceSegmenter.segment(
                    nextChapter.chunks,
                    activeSettings.language
                )
            }
            if (nextChunks.isNotEmpty()) {
                chapterPlaybackCoordinator.saveChapterProgress(nextChapter.chapterIndex)
                if (navigationGeneration != playbackGeneration) return
                currentChapterIndex = nextChapter.chapterIndex
                currentChapterTitle = nextChapter.chapterTitle
                updateActiveChunks(nextChunks)
                currentIndex = 0
                markListeningPositionSaved()
                rebuildEstimatedTimeline(activeSettings.speed)
                rememberParagraphForReader(0)
                completeChapterTransition()
                return
            }
            nextChapterIndex++
        }
    }

    /**
     * Nạp chương trước rồi đọc tiếp.
     *
     * @param expectedGeneration Lượt phát lúc ra lệnh; đã đổi thì bỏ qua.
     * @param startAtBeginning `true` để nghe từ đầu chương, `false` để nghe câu cuối (lùi từng câu qua ranh giới chương).
     */
    private suspend fun advanceToPreviousChapter(expectedGeneration: Long, startAtBeginning: Boolean = false) {
        if (expectedGeneration != playbackGeneration || currentChapterIndex <= 0) return

        val originalIndex = currentIndex
        invalidatePlayback()
        val navigationGeneration = playbackGeneration
        currentEngine.stop()
        playbackStartedAtElapsedRealtimeMs = null
        enterChapterTransitionState()

        val preparationResult = awaitChapterPreparation()
        if (navigationGeneration != playbackGeneration) return
        if (preparationResult.isFailure) {
            val error = preparationResult.exceptionOrNull()
            if (error is CancellationException) throw error
            showPlaybackError(playbackErrorMessage(error, R.string.tts_error_prepare_previous_chapter))
            return
        }

        var previousChapterIndex = currentChapterIndex - 1
        while (previousChapterIndex >= 0) {
            val previousChapterResult = runCatching {
                chapterPlaybackCoordinator.loadChapter(previousChapterIndex)
            }
            if (navigationGeneration != playbackGeneration) return
            val previousChapter = previousChapterResult.getOrElse { error ->
                if (error is CancellationException) throw error
                showPlaybackError(playbackErrorMessage(error, R.string.tts_error_load_previous_chapter))
                return
            }

            if (previousChapter == null) {
                previousChapterIndex--
                continue
            }

            val previousChunks = withContext(Dispatchers.Default) {
                TtsSentenceSegmenter.segment(
                    previousChapter.chunks,
                    activeSettings.language
                )
            }
            // Cuối chương hay có dòng rác đã lọc: lùi tới câu còn đọc được, không thì máy nhảy lại chương vừa rời.
            val landingIndex = if (startAtBeginning) {
                0.takeIf { previousChunks.isNotEmpty() }
            } else {
                lastSpokenIndex(previousChunks, previousChunks.lastIndex)
            }
            if (landingIndex != null) {
                chapterPlaybackCoordinator.saveChapterProgress(previousChapter.chapterIndex)
                if (navigationGeneration != playbackGeneration) return
                currentChapterIndex = previousChapter.chapterIndex
                currentChapterTitle = previousChapter.chapterTitle
                updateActiveChunks(previousChunks)
                currentIndex = landingIndex
                if (startAtBeginning) markListeningPositionSaved()
                rebuildEstimatedTimeline(activeSettings.speed)
                rememberParagraphForReader(chunks[currentIndex].paragraphIndex)
                completeChapterTransition()
                return
            }
            previousChapterIndex--
        }

        // No readable previous chapter: resume the current chunk instead of
        // leaving the service stuck in Loading.
        currentIndex = originalIndex
        completeChapterTransition()
    }

    /**
     * Chờ phiên chuẩn bị sách mà [loadContent] đã khởi chạy; nếu không có hoặc phiên đó đã bị huỷ
     * (Stop, hết sách, hết thời gian chờ) thì chuẩn bị lại cho sách hiện tại.
     *
     * Không được `await()` một [Deferred] đã huỷ: lời gọi sẽ ném [CancellationException] làm coroutine
     * chuyển chương kết thúc âm thầm và service kẹt mãi ở [TtsPlayerState.Loading].
     *
     * @return Kết quả chuẩn bị; lỗi huỷ của chính coroutine đang chạy vẫn được ném lại.
     */
    private suspend fun awaitChapterPreparation(): Result<Unit> {
        val pending = chapterPreparation
        if (pending != null && !pending.isCancelled) return pending.await()
        chapterPreparation = null
        return runCatching {
            chapterPlaybackCoordinator.prepare(bookId, preferAiContent)
        }
    }

    /** Huỷ và bỏ tham chiếu phiên chuẩn bị sách để lần chuyển chương sau không chờ một job đã chết. */
    private fun cancelChapterPreparation() {
        chapterPreparation?.cancel()
        chapterPreparation = null
    }

    /**
     * Chuyển sang trạng thái kỹ thuật đang tải chương nhưng giữ MediaSession ở trạng thái đang phát
     * với progress đứng yên, để SystemUI giữ nút pause thay vì hiển thị vòng xoay buffering.
     */
    private fun enterChapterTransitionState() {
        chapterTransitionPlayWhenReady = true
        _playerState.value = TtsPlayerState.Loading
        publishWidgetState()
        mediaSessionManager.updatePlaybackState(
            isPlaying = true,
            positionMs = currentTimelinePositionMs,
            playbackSpeed = 0f
        )
        publishBubbleModel()
        showForegroundNotification(
            text = currentNotificationText(),
            isPlaying = isPlaybackRunning()
        )
    }

    /** Hoàn tất tải chương theo ý định phát hoặc tạm dừng gần nhất của người dùng. */
    private fun completeChapterTransition() {
        if (chapterTransitionPlayWhenReady) {
            playCurrentChunk()
        } else {
            settlePausedChapterTransition()
        }
    }

    /**
     * Đưa chương vừa tải về trạng thái tạm dừng tại đoạn đã xác định, sau đó cập nhật đồng bộ
     * snapshot, metadata, progress và notification tương ứng.
     */
    private fun settlePausedChapterTransition() {
        val currentChunk = chunks.getOrNull(currentIndex) ?: run {
            showPlaybackError(getString(R.string.tts_error_chapter_empty))
            return
        }
        currentChunkStartPositionMs =
            estimatedChunkStartPositionsMs.getOrElse(currentIndex) { 0L }
        currentTimelinePositionMs = currentChunkStartPositionMs
        playbackStartedAtElapsedRealtimeMs = null
        _playerState.value = TtsPlayerState.Paused(
            bookId = bookId,
            chapterIndex = currentChapterIndex,
            currentChunkIndex = currentIndex,
            totalChunks = chunks.size,
            currentChunk = currentChunk
        )
        saveCurrentSnapshot(currentTimelinePositionMs)
        publishWidgetState()
        mediaSessionManager.updateMetadata(
            bookTitle = bookTitle,
            author = author,
            currentSnippet = currentChunk.text,
            durationMs = estimatedTotalDurationMs
        )
        mediaSessionManager.updatePlaybackState(
            isPlaying = false,
            positionMs = currentTimelinePositionMs
        )
        publishBubbleModel()
        showForegroundNotification(
            text = currentChunk.text,
            isPlaying = false
        )
    }

    private fun finishPlayback() {
        currentTimelinePositionMs = estimatedTotalDurationMs
        saveCurrentSnapshot(currentTimelinePositionMs)
        invalidatePlayback()
        sleepTimer.reset()
        sleepTimerStart = null
        cancelChapterPreparation()
        currentEngine.stop()
        audioFocusController.abandonFocus()
        chapterPlaybackCoordinator.clear()
        playbackStartedAtElapsedRealtimeMs = null
        hasPlaybackStartedInSession = false
        isRestoringSnapshot = false

        _playerState.value = TtsPlayerState.Completed(
            bookId = bookId,
            chapterIndex = currentChapterIndex
        )
        publishWidgetState()
        mediaSessionManager.updateStoppedState(estimatedTotalDurationMs)
        publishBubbleModel()
        if (bubbleRuntime.isBubbleAvailable()) {
            showIdleBubbleNotification(forceForegroundEpisodeRestart = true)
        } else {
            stopForegroundAndRemove()
            startedSession = false
            stopSelf()
        }
    }

    private fun showPlaybackError(message: String) {
        currentTimelinePositionMs = currentPlaybackPositionMs()
        saveCurrentSnapshot(currentTimelinePositionMs)
        saveListeningPosition()
        invalidatePlayback()
        currentEngine.stop()
        audioFocusController.abandonFocus()
        pausedBySystem = false
        playbackStartedAtElapsedRealtimeMs = null
        isRestoringSnapshot = false

        _playerState.value = TtsPlayerState.Error(message, bookId)
        publishWidgetState()
        mediaSessionManager.updateErrorState(
            positionMs = currentTimelinePositionMs,
            message = message
        )
        publishBubbleModel()
        if (startedSession) {
            showForegroundNotification(
                text = message,
                isPlaying = false
            )
        }
    }

    /**
     * Chọn thông báo lỗi hiển thị cho người dùng: dùng chuỗi của [TtsPlaybackException] nếu có, ngược
     * lại dùng [fallbackRes]. `message` thô của exception chỉ ghi vào log, không đưa lên UI.
     *
     * @param error Lỗi gốc, có thể `null` khi không rõ nguyên nhân.
     * @param fallbackRes Chuỗi mặc định theo ngữ cảnh lỗi.
     * @return Thông báo đã bản địa hoá.
     */
    private fun playbackErrorMessage(error: Throwable?, @StringRes fallbackRes: Int): String {
        if (error != null && error !is TtsPlaybackException) {
            Log.w(TAG, "Playback error: ${error.javaClass.simpleName}")
        }
        return getString((error as? TtsPlaybackException)?.messageRes ?: fallbackRes)
    }

    private fun handleEngineInitializationError(message: String) {
        serviceScope.launch {
            val state = _playerState.value
            if (state is TtsPlayerState.Preparing || state is TtsPlayerState.Playing) {
                showPlaybackError(message)
            }
        }
    }

    private fun applySettingsToEngines(settings: TtsSettings) {
        nativeTtsEngine.setLanguage(settings.language)
        nativeTtsEngine.setSpeed(settings.speed)
        nativeTtsEngine.setPitch(settings.pitch)
        nativeTtsEngine.setVoice(settings.voiceId.takeUnless { settings.isAiVoice })

        val isVieNeuVoice = settings.isAiVoice && TtsSettings.isVieNeuVoiceId(settings.voiceId)
        val isVieNeuTurboVoice = settings.isAiVoice && TtsSettings.isVieNeuTurboVoiceId(settings.voiceId)
        piperTtsEngineWrapper.setLanguage(settings.language)
        piperTtsEngineWrapper.setSpeed(settings.speed)
        piperTtsEngineWrapper.setPitch(1.0f)
        piperTtsEngineWrapper.setVoice(settings.voiceId.takeIf { settings.isAiVoice && !isVieNeuVoice && !isVieNeuTurboVoice })

        vieNeuTurboTtsEngineWrapper.setLanguage(settings.language)
        vieNeuTurboTtsEngineWrapper.setSpeed(settings.speed)
        vieNeuTurboTtsEngineWrapper.setVoice(settings.voiceId.takeIf { isVieNeuTurboVoice })
        vieNeuTurboTtsEngineWrapper.setThreads(settings.vieNeuThreads)
        // Turbo giữ ~190 MB native: giải phóng ngay khi người dùng chuyển sang engine khác.
        if (!isVieNeuTurboVoice) vieNeuTurboTtsEngineWrapper.releaseForEngineSwitch()

        vieNeuTtsEngineWrapper.setLanguage(settings.language)
        vieNeuTtsEngineWrapper.setSpeed(settings.speed)
        vieNeuTtsEngineWrapper.setPitch(1.0f)
        vieNeuTtsEngineWrapper.setVoice(settings.voiceId.takeIf { isVieNeuVoice })
        vieNeuTtsEngineWrapper.setSynthesisConfig(
            steps = settings.vieNeuSteps,
            cfg = settings.vieNeuCfg,
            sway = settings.vieNeuSway,
            threads = settings.vieNeuThreads
        )
    }

    private fun engineFor(settings: TtsSettings): TtsEngine = when {
        !settings.isAiVoice -> nativeTtsEngine
        TtsSettings.isVieNeuTurboVoiceId(settings.voiceId) -> vieNeuTurboTtsEngineWrapper
        TtsSettings.isVieNeuVoiceId(settings.voiceId) -> vieNeuTtsEngineWrapper
        else -> piperTtsEngineWrapper
    }

    private fun ensureStartedSession() {
        if (startedSession) return
        startedSession = true
        try {
            ContextCompat.startForegroundService(
                applicationContext,
                Intent(applicationContext, TtsService::class.java).apply {
                    action = ACTION_START_SESSION
                }
            )
        } catch (error: IllegalStateException) {
            startedSession = false
            Log.w(TAG, "Không thể gọi startForegroundService khi đang ở nền: ${error.message}")
        }
    }

    private fun handleBubbleInteraction() {
        if (!isIdleTimeoutEligibleState()) return
        idleTimeoutJob?.cancel()
        idleTimeoutJob = null
        idleEpisodeId++
        syncPowerPolicy()
    }

    private fun syncPowerPolicy() {
        if (!::bubbleRuntime.isInitialized || isShuttingDownIdle) return
        val preferences = bubblePreferencesManager.getPreferences()
        val shouldSchedule = TtsPowerPolicy.shouldScheduleIdleTimeout(
            TtsPowerPolicyInput(
                powerMode = preferences.powerMode,
                playbackState = currentPowerPlaybackState(),
                bubbleEnabled = preferences.enabled,
                bubbleAvailable = bubbleRuntime.isBubbleAvailable(),
                appVisible = bubbleRuntime.isAppVisible()
            )
        )
        if (!shouldSchedule) {
            if (idleTimeoutJob != null) idleEpisodeId++
            idleTimeoutJob?.cancel()
            idleTimeoutJob = null
            return
        }
        if (idleTimeoutJob?.isActive == true) return

        val episode = ++idleEpisodeId
        val generation = playbackGeneration
        idleTimeoutJob = serviceScope.launch {
            delay(IDLE_TIMEOUT_MS)
            if (episode != idleEpisodeId || generation != playbackGeneration) return@launch
            val latestPreferences = bubblePreferencesManager.getPreferences()
            val latestInput = TtsPowerPolicyInput(
                powerMode = latestPreferences.powerMode,
                playbackState = currentPowerPlaybackState(),
                bubbleEnabled = latestPreferences.enabled,
                bubbleAvailable = bubbleRuntime.isBubbleAvailable(),
                appVisible = bubbleRuntime.isAppVisible()
            )
            if (episode != idleEpisodeId ||
                !TtsPowerPolicy.shouldShutdownIdleRuntime(latestInput)
            ) {
                syncPowerPolicy()
                return@launch
            }
            shutdownIdleRuntime(episode, generation)
        }
    }

    private fun currentPowerPlaybackState(): TtsPowerPlaybackState = when (_playerState.value) {
        TtsPlayerState.Idle -> TtsPowerPlaybackState.IDLE
        is TtsPlayerState.Completed -> TtsPowerPlaybackState.COMPLETED
        is TtsPlayerState.Paused -> TtsPowerPlaybackState.PAUSED
        else -> TtsPowerPlaybackState.ACTIVE
    }

    private fun isIdleTimeoutEligibleState(): Boolean =
        _playerState.value == TtsPlayerState.Idle ||
            _playerState.value is TtsPlayerState.Completed

    private fun currentSnapshotOrNull(): TtsPlaybackSnapshot? {
        val currentChunk = chunks.getOrNull(currentIndex) ?: return null
        if (bookId.isBlank()) return null
        return TtsPlaybackSnapshot(
            bookId = bookId,
            chapterIndex = currentChapterIndex,
            paragraphIndex = currentChunk.paragraphIndex,
            sentenceIndex = TtsPlaybackCursorResolver.sentenceIndexInParagraph(
                chunks = chunks,
                currentIndex = currentIndex
            ),
            preferAiContent = preferAiContent,
            timelinePositionMs = currentPlaybackPositionMs().coerceAtLeast(0L),
            isReadingPlace = isReadingPlaceLoaded
        )
    }

    private suspend fun shutdownIdleRuntime(episode: Long, generation: Long) {
        val finalSnapshot = currentSnapshotOrNull()
        if (finalSnapshot != null) {
            withContext(Dispatchers.IO) {
                playbackSnapshotStore.saveSnapshot(finalSnapshot)
            }
        }
        val preferences = bubblePreferencesManager.getPreferences()
        val input = TtsPowerPolicyInput(
            powerMode = preferences.powerMode,
            playbackState = currentPowerPlaybackState(),
            bubbleEnabled = preferences.enabled,
            bubbleAvailable = bubbleRuntime.isBubbleAvailable(),
            appVisible = bubbleRuntime.isAppVisible()
        )
        if (episode != idleEpisodeId ||
            generation != playbackGeneration ||
            !TtsPowerPolicy.shouldShutdownIdleRuntime(input)
        ) {
            syncPowerPolicy()
            return
        }

        isShuttingDownIdle = true
        idleTimeoutJob = null
        idleEpisodeId++
        invalidatePlayback()
        cancelChapterPreparation()
        currentEngine.stop()
        audioFocusController.abandonFocus()
        chapterPlaybackCoordinator.clear()
        playbackStartedAtElapsedRealtimeMs = null
        pausedBySystem = false
        hasPlaybackStartedInSession = false
        isRestoringSnapshot = false
        _playerState.value = TtsPlayerState.Idle
        publishWidgetState()
        mediaSessionManager.updateStoppedState(currentTimelinePositionMs)
        publishBubbleModel()
        stopForegroundAndRemove()
        startedSession = false
        isShuttingDownIdle = false
        stopSelf()
    }

    /**
     * Đồng bộ vòng đời bubble nổi và notification foreground theo trạng thái hiện tại.
     *
     * @param startedAsForeground `true` nếu yêu cầu vừa đến từ `startForegroundService()`.
     * @param startId Mã `startId` của lần gọi `onStartCommand`, dùng khi dừng service an toàn.
     */
    private fun syncBubbleLifecycle(
        startedAsForeground: Boolean = false,
        startId: Int? = null
    ) {
        if (!::bubbleRuntime.isInitialized) return
        bubbleRuntime.refreshEnvironment()
        if (bubbleRuntime.isBubbleAvailable()) {
            startedSession = true
            publishBubbleModel()
            when (_playerState.value) {
                TtsPlayerState.Idle,
                is TtsPlayerState.Completed -> {
                    mediaSessionManager.updateStoppedState(currentTimelinePositionMs)
                    showIdleBubbleNotification(forceForegroundEpisodeRestart = false)
                    hydrateSnapshotForIdleIfNeeded()
                }
                else -> showForegroundNotification(
                    text = currentNotificationText(),
                    isPlaying = isPlaybackRunning()
                )
            }
        } else if (isPlaybackSessionActive()) {
            if (startedSession) {
                showForegroundNotification(
                    text = currentNotificationText(),
                    isPlaying = isPlaybackRunning()
                )
            }
        } else if (startedAsForeground) {
            stopSelfAfterForegroundStart(startId)
        } else {
            stopForegroundAndRemove()
            startedSession = false
            stopSelf()
        }
    }

    /**
     * Đảm bảo hoàn tất hợp đồng `startForeground()` trước khi `stopSelf()` cho các lệnh đến từ
     * `startForegroundService()` nhằm tránh crash `ForegroundServiceDidNotStartInTimeException`.
     *
     * @param startId Mã `startId` cần dừng, hoặc `null` để dừng toàn bộ service.
     */
    private fun stopSelfAfterForegroundStart(startId: Int? = null) {
        if (!playbackNotificationManager.isForeground) {
            playbackNotificationManager.showOrUpdate(
                model = TtsPlaybackNotificationModel(
                    bookTitle = bookTitle,
                    currentSnippet = currentNotificationText(),
                    isPlaying = false,
                    openIntent = createOpenBookPendingIntent(),
                    skipsChapter = preferencesManager.mediaButtonsSkipChapter
                ),
                serviceTypes = requiredForegroundServiceTypes(requireFallbackServiceType = true),
                forceRestart = false
            )
        }
        stopForegroundAndRemove()
        startedSession = false
        if (startId != null) {
            stopSelf(startId)
        } else {
            stopSelf()
        }
    }

    private fun showIdleBubbleNotification(forceForegroundEpisodeRestart: Boolean) {
        if (!bubbleRuntime.isBubbleAvailable()) return
        showForegroundNotification(
            text = getString(ReaderR.string.tts_bubble_notification_idle),
            isPlaying = false,
            forceForegroundEpisodeRestart = forceForegroundEpisodeRestart
        )
    }

    /**
     * Chuyển việc hiển thị notification cho [TtsPlaybackNotificationManager] và dùng luồng dừng an
     * toàn hiện có nếu Android từ chối đưa service lên foreground.
     *
     * @param text Đoạn nội dung ngắn hiển thị trên notification.
     * @param isPlaying `true` nếu phiên đọc đang phát.
     * @param forceForegroundEpisodeRestart `true` nếu cần khởi động lại phiên foreground notification.
     * @param requireFallbackServiceType `true` khi service bắt buộc phải promote foreground và cần
     * fallback sang `FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK` nếu chưa có loại phù hợp.
     */
    private fun showForegroundNotification(
        text: String,
        isPlaying: Boolean,
        forceForegroundEpisodeRestart: Boolean = false,
        requireFallbackServiceType: Boolean = false
    ) {
        val model = TtsPlaybackNotificationModel(
            bookTitle = bookTitle,
            currentSnippet = text,
            isPlaying = isPlaying,
            openIntent = createOpenBookPendingIntent(),
            skipsChapter = preferencesManager.mediaButtonsSkipChapter
        )
        if (!isPlaying && !requireFallbackServiceType && !forceForegroundEpisodeRestart &&
            shouldDetachPausedNotification()
        ) {
            if (playbackNotificationManager.showDetached(model)) startedSession = true
            return
        }
        val updated = playbackNotificationManager.showOrUpdate(
            model = model,
            serviceTypes = requiredForegroundServiceTypes(
                requireFallbackServiceType = requireFallbackServiceType
            ),
            forceRestart = forceForegroundEpisodeRestart
        )
        if (updated) {
            startedSession = true
        } else {
            handleForegroundPromotionFailure()
        }
    }

    /**
     * Phiên tạm dừng không có bubble thì không cần giữ foreground: notification vẫn còn để phát tiếp,
     * người dùng vuốt bỏ được và service không chạy foreground vô thời hạn sau khi đóng app.
     *
     * Không áp dụng khi hệ thống tạm dừng để tự phát lại (cuộc gọi, mất audio focus tạm thời): lúc đó
     * app thường ở nền, và nếu đã rời foreground thì `startForeground()` khi phát lại sẽ bị từ chối.
     *
     * @return `true` nếu trạng thái hiện tại nên hiển thị notification ở dạng đã rời foreground.
     */
    private fun shouldDetachPausedNotification(): Boolean =
        _playerState.value is TtsPlayerState.Paused &&
            !pausedBySystem &&
            !bubbleRuntime.isBubbleAvailable()

    /**
     * Rời foreground nếu phiên đang tạm dừng mà service vẫn còn foreground, ví dụ sau khi lệnh widget
     * buộc phải `startForeground()` nhưng kết quả cuối vẫn là Paused.
     */
    private fun detachPausedNotificationIfNeeded() {
        if (!playbackNotificationManager.isForeground || !shouldDetachPausedNotification()) return
        val state = _playerState.value as? TtsPlayerState.Paused ?: return
        playbackNotificationManager.showDetached(
            TtsPlaybackNotificationModel(
                bookTitle = bookTitle,
                currentSnippet = state.currentChunk.text,
                isPlaying = false,
                openIntent = createOpenBookPendingIntent(),
                skipsChapter = preferencesManager.mediaButtonsSkipChapter
            )
        )
    }

    /**
     * Lệnh widget đến qua `PendingIntent.getForegroundService()` nên service phải gọi `startForeground()`
     * kể cả khi phiên đang tạm dừng (đã rời foreground) và lệnh không làm đổi trạng thái phát, nếu không
     * hệ thống ném `ForegroundServiceDidNotStartInTimeException`.
     */
    private fun ensureForegroundForWidgetStart() {
        if (playbackNotificationManager.isForeground || !isPlaybackSessionActive()) return
        showForegroundNotification(
            text = currentNotificationText(),
            isPlaying = isPlaybackRunning(),
            requireFallbackServiceType = true
        )
    }

    private fun handleForegroundPromotionFailure() {
        currentTimelinePositionMs = currentPlaybackPositionMs()
        saveCurrentSnapshot(currentTimelinePositionMs)
        saveListeningPosition()
        invalidatePlayback()
        sleepTimer.reset()
        sleepTimerStart = null
        cancelChapterPreparation()
        snapshotRestoreJob?.cancel()
        snapshotRestoreJob = null
        currentEngine.stop()
        audioFocusController.abandonFocus()
        chapterPlaybackCoordinator.clear()

        playbackStartedAtElapsedRealtimeMs = null
        pausedBySystem = false
        hasPlaybackStartedInSession = false
        isRestoringSnapshot = false
        pendingSnapshotMove = 0
        sceneMusicFadesWhenIdle = true
        _playerState.value = TtsPlayerState.Idle
        publishWidgetState()
        mediaSessionManager.updateStoppedState(currentTimelinePositionMs)
        publishBubbleModel()

        stopForegroundAndRemove()
        startedSession = false
        stopSelf()
    }

    /**
     * Tính toán bitmask foreground service type phù hợp cho Android 10–14+.
     *
     * @param requireFallbackServiceType `true` nếu service đang cần promote foreground ngay cả khi
     * ở trạng thái `Idle` và không dùng bubble (ví dụ xử lý lệnh Reading Widget).
     * @return Tập cờ `ServiceInfo.FOREGROUND_SERVICE_TYPE_*`.
     */
    private fun requiredForegroundServiceTypes(requireFallbackServiceType: Boolean = false): Int {
        var serviceTypes = 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && requiresMediaPlaybackType()) {
            serviceTypes = serviceTypes or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            bubbleRuntime.isBubbleAvailable()
        ) {
            serviceTypes = serviceTypes or ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            serviceTypes == 0 &&
            requireFallbackServiceType
        ) {
            serviceTypes = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        }
        return serviceTypes
    }

    private fun requiresMediaPlaybackType(): Boolean {
        val state = _playerState.value
        return isRestoringSnapshot ||
            state == TtsPlayerState.Loading ||
            state is TtsPlayerState.Preparing ||
            state is TtsPlayerState.Playing ||
            state is TtsPlayerState.Paused ||
            (!bubbleRuntime.isBubbleAvailable() && state is TtsPlayerState.Error)
    }

    /** Trả về trạng thái giao diện dùng chung tương ứng với trạng thái phát kỹ thuật mới nhất. */
    private fun currentPlaybackPresentation(): TtsPlaybackPresentation =
        _playerState.value.toPlaybackPresentation(
            isRestoringSnapshot = isRestoringSnapshot,
            loadingPlayWhenReady = chapterTransitionPlayWhenReady
        )

    private fun isPlaybackRunning(): Boolean =
        currentPlaybackPresentation().isPlaybackRunning

    private fun isPlaybackSessionActive(): Boolean = when (_playerState.value) {
        TtsPlayerState.Idle,
        is TtsPlayerState.Completed -> isRestoringSnapshot
        else -> true
    }

    /** Gỡ trạng thái foreground và notification thông qua manager chuyên trách. */
    private fun stopForegroundAndRemove() {
        playbackNotificationManager.remove()
    }

    private fun handleBubbleCommand(command: TtsBubbleCommand) {
        when (command) {
            TtsBubbleCommand.Previous -> previousChunk()
            TtsBubbleCommand.TogglePlayPause -> {
                if (isPlaybackRunning()) pause() else resume()
            }
            TtsBubbleCommand.Next -> nextChunk()
            TtsBubbleCommand.Stop -> stopSession()
            TtsBubbleCommand.OpenBook -> openCurrentBook()
        }
    }

    private fun handleOverlayUnavailable(@Suppress("UNUSED_PARAMETER") error: Throwable) {
        if (isPlaybackSessionActive()) {
            showForegroundNotification(
                text = currentNotificationText(),
                isPlaying = isPlaybackRunning()
            )
        } else {
            stopForegroundAndRemove()
            startedSession = false
            stopSelf()
        }
    }

    /**
     * Cập nhật danh sách câu [newChunks] đang phát và làm mới bộ nhớ đệm số đoạn văn.
     *
     * @param newChunks Danh sách câu đã phân đoạn của chương hiện tại.
     */
    private fun updateActiveChunks(newChunks: List<TtsChunk>) {
        hasHeardChapter = false
        chunks = newChunks
        cachedTotalParagraphs = totalParagraphCount(newChunks)
        cachedWidgetParagraphIndex = -1
        cachedWidgetParagraphText = ""
        if (::sceneMusic.isInitialized) {
            sceneMusic.onChapter(newChunks) { readerPreferencesManager.getFilterPreferences() }
        }
    }

    /** Báo cho nhạc nền giọng đọc đang ở đâu; rẻ, gọi được sau mọi thay đổi trạng thái. */
    private fun syncSceneMusic() {
        sceneMusic.onVoice(
            sceneVoiceOf(
                state = _playerState.value,
                chapterPlayWhenReady = chapterTransitionPlayWhenReady,
                isPreviewing = previewEngine != null,
                fadesWhenIdle = sceneMusicFadesWhenIdle,
                // Thời lượng chỉ là ước lượng nên nới gấp đôi, tránh tắt nhạc giữa câu đọc chậm.
                overdueAtMs = (playbackStartedAtElapsedRealtimeMs ?: SystemClock.elapsedRealtime()) +
                    2 * estimatedChunkDurationsMs.getOrElse(currentIndex) { MIN_CHUNK_DURATION_MS }
            ),
            chunks.getOrNull(currentIndex)?.paragraphIndex ?: 0
        )
    }

    private fun publishWidgetState() {
        if (!::widgetStateStore.isInitialized) return
        val presentation = currentPlaybackPresentation()
        val positionMs = currentPlaybackPositionMs()
        val progress = if (estimatedTotalDurationMs > 0L) {
            (positionMs.coerceAtLeast(0L).toFloat() / estimatedTotalDurationMs.toFloat())
                .coerceIn(0f, 1f)
        } else if (chunks.isNotEmpty()) {
            ((currentIndex + 1).toFloat() / chunks.size.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
        val activeParagraphIndex = chunks.getOrNull(currentIndex)?.paragraphIndex ?: 0
        if (cachedWidgetParagraphIndex != activeParagraphIndex) {
            cachedWidgetParagraphIndex = activeParagraphIndex
            cachedWidgetParagraphText = buildReadingWidgetText(activeParagraphIndex)
        }
        val changed = widgetStateStore.saveState(
            TtsWidgetState(
                bookTitle = bookTitle,
                chapterTitle = currentChapterTitle,
                playbackStatus = presentation.widgetStatus,
                progress = progress,
                positionMs = positionMs.coerceAtLeast(0L),
                durationMs = estimatedTotalDurationMs.coerceAtLeast(0L),
                hasSnapshot = playbackSnapshotStore.getSnapshot() != null,
                coverPath = bookCoverPath,
                paragraphIndex = activeParagraphIndex,
                totalParagraphs = cachedTotalParagraphs,
                paragraphText = cachedWidgetParagraphText
            )
        )
        if (changed) {
            sendBroadcast(Intent(TtsWidgetContract.ACTION_STATE_CHANGED).setPackage(packageName))
        }
    }

    private fun buildReadingWidgetText(
        paragraphIndex: Int,
        maxChars: Int = WIDGET_READING_TEXT_MAX_CHARS
    ): String = buildReadingWidgetText(chunks, paragraphIndex, maxChars)

    private fun buildReadingWidgetText(
        chunks: List<TtsChunk>,
        paragraphIndex: Int,
        maxChars: Int = WIDGET_READING_TEXT_MAX_CHARS
    ): String {
        if (chunks.isEmpty()) return ""
        val text = chunks
            .filter { it.paragraphIndex == paragraphIndex }
            .joinToString(" ") { it.text.trim() }
            .trim()
        if (text.isNotBlank()) return text.take(maxChars)

        return chunks
            .dropWhile { it.paragraphIndex < paragraphIndex }
            .joinToString(" ") { it.text.trim() }
            .trim()
            .take(maxChars)
    }

    private fun totalParagraphCount(chunks: List<TtsChunk>): Int =
        chunks.maxOfOrNull { it.paragraphIndex + 1 }?.coerceAtLeast(1) ?: 0

    private fun lastParagraphIndex(chunks: List<TtsChunk>): Int =
        chunks.maxOfOrNull { it.paragraphIndex } ?: 0

    private fun publishBubbleModel() {
        if (!::bubbleRuntime.isInitialized) return
        val presentation = currentPlaybackPresentation()
        val state = _playerState.value
        val positionMs = currentPlaybackPositionMs()
        val progress = if (estimatedTotalDurationMs > 0L) {
            positionMs.toFloat() / estimatedTotalDurationMs.toFloat()
        } else {
            0f
        }
        bubbleRuntime.updateModel(
            TtsBubbleUiModel(
                playbackStatus = presentation.bubbleStatus,
                bookTitle = bookTitle,
                currentText = chunks.getOrNull(currentIndex)?.text.orEmpty(),
                progress = progress,
                coverBitmap = currentCoverBitmap,
                hasPlaybackSnapshot = playbackSnapshotStore.getSnapshot() != null,
                canOpenBook = true,
                errorMessage = (state as? TtsPlayerState.Error)?.message
            )
        )
    }

    private fun currentNotificationText(): String = when (val state = _playerState.value) {
        is TtsPlayerState.Preparing -> state.currentChunk.text
        is TtsPlayerState.Playing -> state.currentChunk.text
        is TtsPlayerState.Paused -> state.currentChunk.text
        is TtsPlayerState.Error -> state.message
        TtsPlayerState.Loading -> chunks.getOrNull(currentIndex)?.text.orEmpty()
        TtsPlayerState.Idle,
        is TtsPlayerState.Completed -> getString(ReaderR.string.tts_bubble_notification_idle)
    }

    private fun saveCurrentSnapshot(positionMs: Long = currentPlaybackPositionMs()) {
        val currentChunk = chunks.getOrNull(currentIndex) ?: return
        if (bookId.isBlank()) return
        playbackSnapshotStore.saveSnapshot(
            TtsPlaybackSnapshot(
                bookId = bookId,
                chapterIndex = currentChapterIndex,
                paragraphIndex = currentChunk.paragraphIndex,
                sentenceIndex = TtsPlaybackCursorResolver.sentenceIndexInParagraph(
                    chunks = chunks,
                    currentIndex = currentIndex
                ),
                preferAiContent = preferAiContent,
                timelinePositionMs = positionMs.coerceAtLeast(0L)
            )
        )
        publishBubbleModel()
    }

    /**
     * Ghi chỗ đang nghe của sách. Chỗ đọc không bị đụng tới.
     *
     * Không ghi khi chưa nghe qua chỗ đã lưu. Trạng thái Idle/Completed chỉ có snapshot nạp lại nên cũng không ghi.
     *
     * @param isPeriodic `true` khi lưu định kỳ lúc đang phát: giãn cách theo [LISTENING_SAVE_INTERVAL_MS].
     * @param timerStart Chỗ bật hẹn giờ, chỉ truyền khi phiên dừng vì hết giờ hẹn.
     */
    private fun saveListeningPosition(isPeriodic: Boolean = false, timerStart: BookPoint? = null) {
        if (!isPeriodic) heardRanges.flush()
        val state = _playerState.value
        if (state is TtsPlayerState.Idle || state is TtsPlayerState.Completed) return
        val now = SystemClock.elapsedRealtime()
        if (isPeriodic && now - lastListeningSaveAtElapsedMs < LISTENING_SAVE_INTERVAL_MS) return
        val position = TtsListeningPosition.of(bookId, currentChapterIndex, chunks, currentIndex) ?: return
        // Dừng ngay gần chỗ bật hẹn giờ thì không có gì để nghe lại.
        val farTimerStart = timerStart?.takeIf { it.isAwayFrom(position.chapterIndex, position.paragraphIndex) }
        if (position == lastSavedListeningPosition && farTimerStart == null) return

        if (chapterPlaybackCoordinator.saveListeningPosition(position, farTimerStart)) {
            lastSavedListeningPosition = position
            lastListeningSaveAtElapsedMs = now
        }
    }

    /**
     * Coi chỗ hiện tại là đã lưu, dùng khi vừa nạp nội dung hoặc vừa sang đầu chương mới (tiến độ đầu
     * chương đã được ghi riêng).
     */
    private fun markListeningPositionSaved() {
        lastSavedListeningPosition =
            TtsListeningPosition.of(bookId, currentChapterIndex, chunks, currentIndex)
        lastListeningSaveAtElapsedMs = SystemClock.elapsedRealtime()
    }

    /** `true` khi đang nghe truyện online chưa tải về: không có Reader EPUB hay lịch sử nghe để dùng lại chỗ đã nghe. */
    private val isOnlineSession: Boolean get() = OnlineBookId.novelIdOrNull(bookId) != null

    /**
     * Nhớ đoạn đang nghe của chương để Reader EPUB nghe tiếp từ đó.
     *
     * @param paragraphIndex Chỉ số đoạn trong chương đang nghe.
     */
    private fun rememberParagraphForReader(paragraphIndex: Int) {
        if (!isOnlineSession) preferencesManager.saveLastTtsChunkIndex(bookId, currentChapterIndex, paragraphIndex)
    }

    private fun refreshBookVisuals(expectedBookId: String) {
        serviceScope.launch {
            val book = runCatching { chapterPlaybackCoordinator.findBook(expectedBookId) }
                .getOrNull()
                ?: return@launch
            val cover = loadCoverBitmap(book.coverPath)
            if (bookId != expectedBookId) return@launch
            bookTitle = book.title
            bookCoverPath = book.coverPath
            author = book.displayAuthor
            currentCoverBitmap = cover
            publishBubbleModel()
            publishWidgetState()
        }
    }

    /**
     * Lấy ảnh bìa cỡ nhỏ cho thông báo và bong bóng.
     *
     * @param coverPath Đường dẫn ảnh trên máy, hoặc URL với truyện online.
     * @return Ảnh bìa, hoặc `null` khi không có hay không đọc được.
     */
    private suspend fun loadCoverBitmap(coverPath: String?): Bitmap? {
        if (coverPath?.startsWith("http") != true) {
            return withContext(Dispatchers.IO) { decodeCoverBitmap(coverPath) }
        }
        return try {
            val request = ImageRequest.Builder(this)
                .data(coverPath)
                .size(MAX_COVER_SIZE_PX)
                // Thông báo gửi ảnh sang tiến trình khác nên không dùng được ảnh nằm trong bộ nhớ đồ họa.
                .allowHardware(false)
                .build()
            val drawable = (imageLoader.execute(request) as? SuccessResult)?.drawable ?: return null
            if (drawable.intrinsicWidth <= 0 || drawable.intrinsicHeight <= 0) return null
            drawable.toBitmap()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            null
        }
    }

    private fun decodeCoverBitmap(coverPath: String?): Bitmap? = runCatching {
        val path = coverPath?.takeIf { it.isNotBlank() } ?: return@runCatching null
        val file = File(path)
        if (!file.isFile) return@runCatching null

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

        var sampleSize = 1
        while (bounds.outWidth / sampleSize > MAX_COVER_SIZE_PX ||
            bounds.outHeight / sampleSize > MAX_COVER_SIZE_PX
        ) {
            sampleSize *= 2
        }
        BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sampleSize }
        )
    }.getOrNull()

    private fun createOpenBookPendingIntent(): PendingIntent? {
        val intent = createOpenBookIntent() ?: return null
        return PendingIntent.getActivity(
            this,
            OPEN_BOOK_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun createOpenBookIntent(): Intent? {
        val template = baseLaunchIntent ?: return null
        val intent = Intent(template)
        // Action mở sách chỉ được MainActivity chấp nhận khi đi qua alias nội bộ không export.
        intent.component = TtsOpenBookContract.internalEntryComponent(this)
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val snapshot = playbackSnapshotStore.getSnapshot()
        val targetBookId = bookId.ifBlank { snapshot?.bookId.orEmpty() }
        val targetChapterIndex = if (bookId.isNotBlank()) {
            currentChapterIndex
        } else {
            snapshot?.chapterIndex ?: TtsOpenBookContract.NO_CHAPTER_OVERRIDE
        }
        if (targetBookId.isNotBlank() && targetChapterIndex >= 0) {
            TtsOpenBookContract.configureIntent(
                intent = intent,
                bookId = targetBookId,
                chapterIndex = targetChapterIndex
            )
        }
        return intent
    }

    private fun openCurrentBook() {
        createOpenBookIntent()
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ?.let { startActivity(it) }
    }

    private fun isCurrentPlayback(
        playbackId: Long,
        expectedChapterIndex: Int,
        expectedIndex: Int,
        callbackChunkId: Int,
        expectedChunkId: Int
    ): Boolean =
        playbackId == playbackGeneration &&
            currentChapterIndex == expectedChapterIndex &&
            currentIndex == expectedIndex &&
            callbackChunkId == expectedChunkId

    private fun invalidatePlayback() {
        stopPreview()
        paceMeter.reset()
        playbackGeneration++
        chunkWatchdogJob?.cancel()
        chunkWatchdogJob = null
        notificationProgressJob?.cancel()
        notificationProgressJob = null
        snapshotRestoreJob?.cancel()
        snapshotRestoreJob = null
        projectionRestoreInProgress = false
        isRestoringSnapshot = false
        pendingSnapshotMove = 0
    }

    private fun ensureEstimatedTimeline(speed: Float) {
        val normalizedSpeed = speed.coerceAtLeast(MIN_TIMELINE_SPEED)
        if (estimatedChunkDurationsMs.size != chunks.size ||
            estimatedTimelineSpeed != normalizedSpeed
        ) {
            rebuildEstimatedTimeline(normalizedSpeed)
        }
    }

    private fun rebuildEstimatedTimeline(speed: Float) {
        val normalizedSpeed = speed.coerceAtLeast(MIN_TIMELINE_SPEED)
        var accumulatedMs = 0L
        estimatedChunkStartPositionsMs = LongArray(chunks.size)
        estimatedChunkDurationsMs = LongArray(chunks.size) { index ->
            estimatedChunkStartPositionsMs[index] = accumulatedMs
            estimateChunkDurationMs(chunks[index].text, normalizedSpeed).also {
                accumulatedMs += it
            }
        }
        estimatedTotalDurationMs = accumulatedMs
        estimatedTimelineSpeed = normalizedSpeed
        currentChunkStartPositionMs =
            estimatedChunkStartPositionsMs.getOrElse(currentIndex) { 0L }
        currentTimelinePositionMs = currentChunkStartPositionMs
    }

    private fun estimateChunkDurationMs(text: String, speed: Float): Long =
        ((text.length / ESTIMATED_CHARACTERS_PER_SECOND / speed) * 1_000f)
            .toLong()
            .coerceAtLeast(MIN_CHUNK_DURATION_MS)

    private fun currentPlaybackPositionMs(): Long {
        val startedAt = playbackStartedAtElapsedRealtimeMs
            ?: return currentTimelinePositionMs.coerceIn(
                0L,
                estimatedTotalDurationMs.coerceAtLeast(0L)
            )
        val elapsedInChunkMs =
            (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L)
        val currentChunkDurationMs =
            estimatedChunkDurationsMs.getOrElse(currentIndex) { 0L }
        return (currentChunkStartPositionMs +
            elapsedInChunkMs.coerceAtMost(currentChunkDurationMs))
            .coerceIn(0L, estimatedTotalDurationMs.coerceAtLeast(0L))
    }

    /**
     * Hiển thị lần chuẩn bị đầu tiên là buffering; với phiên đã phát, giữ trạng thái đang phát và
     * đóng băng tại vị trí được cung cấp trong lúc chuẩn bị đoạn tiếp theo.
     */
    private fun updateMediaSessionForPreparation(positionMs: Long) {
        if (TtsMediaPlaybackContinuityPolicy.shouldShowBuffering(hasPlaybackStartedInSession)) {
            mediaSessionManager.updatePreparingState(positionMs)
        } else {
            mediaSessionManager.updatePlaybackState(
                isPlaying = true,
                positionMs = positionMs,
                playbackSpeed = 0f
            )
        }
    }

    private fun bubbleUpdateIntervalMs(): Long =
        if (bubbleRuntime.isExpanded()) {
            BUBBLE_EXPANDED_UPDATE_INTERVAL_MS
        } else {
            BUBBLE_COLLAPSED_UPDATE_INTERVAL_MS
        }

    /**
     * Cập nhật vị trí MediaSession mỗi giây, đồng thời giới hạn tần suất cập nhật widget và bubble
     * một cách độc lập; notification không được tạo lại theo từng nhịp progress.
     */
    private fun startNotificationProgressUpdates(
        playbackId: Long,
        expectedChapterIndex: Int,
        expectedIndex: Int
    ) {
        notificationProgressJob?.cancel()
        notificationProgressJob = serviceScope.launch {
            var lastWidgetSec = -1L
            var nextBubbleUpdateAtElapsedRealtimeMs = 0L
            while (playbackId == playbackGeneration &&
                currentChapterIndex == expectedChapterIndex &&
                currentIndex == expectedIndex &&
                _playerState.value is TtsPlayerState.Playing
            ) {
                delay(NOTIFICATION_PROGRESS_UPDATE_INTERVAL_MS)
                if (playbackId != playbackGeneration ||
                    currentChapterIndex != expectedChapterIndex ||
                    currentIndex != expectedIndex ||
                    _playerState.value !is TtsPlayerState.Playing
                ) {
                    break
                }

                currentTimelinePositionMs = currentPlaybackPositionMs()
                mediaSessionManager.updatePlaybackState(
                    isPlaying = true,
                    positionMs = currentTimelinePositionMs,
                    playbackSpeed = 1.0f
                )
                val playingState = _playerState.value as? TtsPlayerState.Playing
                if (playingState != null) {
                    _playerState.value = playingState.copy(
                        progressMs = currentTimelinePositionMs,
                        totalMs = estimatedTotalDurationMs
                    )
                    val now = SystemClock.elapsedRealtime()
                    if (!bubbleRuntime.isAppVisible() &&
                        now >= nextBubbleUpdateAtElapsedRealtimeMs
                    ) {
                        publishBubbleModel()
                        nextBubbleUpdateAtElapsedRealtimeMs = now + bubbleUpdateIntervalMs()
                    }
                }

                val currentSec = currentTimelinePositionMs / 5000L
                if (currentSec != lastWidgetSec) {
                    lastWidgetSec = currentSec
                    publishWidgetState()
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        stopPreview()
        saveListeningPosition()
        sleepTimer.reset()
        sleepTimerStart = null
        idleTimeoutJob?.cancel()
        chapterPreparation?.cancel()
        snapshotRestoreJob?.cancel()
        readingWidgetMoveJob?.cancel()
        readingWidgetMoveQueue.clear()
        audioFocusController.abandonFocus()
        nativeTtsEngine.shutdown()
        piperTtsEngineWrapper.shutdown()
        vieNeuTtsEngineWrapper.shutdown()
        vieNeuTurboTtsEngineWrapper.shutdown()
        if (::bubbleRuntime.isInitialized) bubbleRuntime.close()
        if (::playbackWakeLock.isInitialized) playbackWakeLock.release()
        playbackInterruptions.update(TtsPlayerState.Idle)
        // Hết sách hoặc lỗi thì để nhạc tắt nốt; còn lại cắt ngay.
        if (::sceneMusic.isInitialized) {
            syncSceneMusic()
            sceneMusic.release()
        }
        serviceJob.cancel()
        mediaSessionManager.release()
        currentCoverBitmap = null
        playbackNotificationManager.resetState()
        startedSession = false
        _playerState.value = TtsPlayerState.Idle
        super.onDestroy()
    }

    inner class TtsBinder : Binder() {
        fun getService(): TtsService = this@TtsService
    }

    companion object {
        private const val TAG = "TtsService"
        const val ACTION_WIDGET_PLAY_PAUSE = "com.epubpro.tts.ACTION_WIDGET_PLAY_PAUSE"
        const val ACTION_WIDGET_PREVIOUS = "com.epubpro.tts.ACTION_WIDGET_PREVIOUS"
        const val ACTION_WIDGET_NEXT = "com.epubpro.tts.ACTION_WIDGET_NEXT"
        const val ACTION_WIDGET_READING_PREVIOUS = "com.epubpro.tts.ACTION_WIDGET_READING_PREVIOUS"
        const val ACTION_WIDGET_READING_NEXT = "com.epubpro.tts.ACTION_WIDGET_READING_NEXT"
        private const val ACTION_START_SESSION = "com.epubpro.tts.ACTION_START_SESSION"
        private const val ACTION_SYNC_BUBBLE = "com.epubpro.tts.ACTION_SYNC_BUBBLE"
        private const val EXTRA_STARTED_AS_FOREGROUND = "com.epubpro.tts.EXTRA_STARTED_AS_FOREGROUND"
        private const val PREVIEW_CHUNK_ID = 9999
        private const val OPEN_BOOK_REQUEST_CODE = 2002
        private const val MAX_COVER_SIZE_PX = 128
        private const val MAX_QUEUED_SNAPSHOT_MOVES = 100
        private const val WIDGET_READING_TEXT_MAX_CHARS = 800
        private const val ESTIMATED_CHARACTERS_PER_SECOND = 15f
        private const val MIN_TIMELINE_SPEED = 0.5f
        private const val MIN_CHUNK_DURATION_MS = 2_000L
        private const val NOTIFICATION_PROGRESS_UPDATE_INTERVAL_MS = 1_000L
        /** Nghe quá mức này thì nút chương trước về đầu chương đang nghe thay vì lùi một chương. */
        private const val RESTART_CHAPTER_AFTER_MS = 5_000L
        private const val IDLE_TIMEOUT_MS = 5 * 60 * 1_000L
        /** Giãn cách lưu chỗ nghe khi đang phát, phòng khi tiến trình bị hệ thống tắt giữa chừng. */
        private const val LISTENING_SAVE_INTERVAL_MS = 60_000L
        private const val BUBBLE_EXPANDED_UPDATE_INTERVAL_MS = 1_000L
        private const val BUBBLE_COLLAPSED_UPDATE_INTERVAL_MS = 5_000L

        private val _playerState = MutableStateFlow<TtsPlayerState>(TtsPlayerState.Idle)
        val playerState: StateFlow<TtsPlayerState> = _playerState.asStateFlow()

        /** Sách đang nạp trong dịch vụ, rỗng khi chưa có; [playerState] không kèm ID lúc đang nạp chương. */
        @Volatile
        internal var sessionBookId: String = ""
            private set

        private val _sessionTitle = MutableStateFlow("")

        /** Tên sách của phiên nghe gần nhất, cho nơi không tra được trong thư viện vì truyện chưa tải về. */
        val sessionTitle: StateFlow<String> = _sessionTitle.asStateFlow()

        @Volatile
        private var projectionRestoreInProgress: Boolean = false

        fun isPlaybackProjectionOwned(): Boolean =
            projectionRestoreInProgress || _playerState.value !is TtsPlayerState.Idle

        /**
         * Phát hoặc tạm dừng phiên nghe từ màn hình không nối trực tiếp với service.
         *
         * @param context Context bất kỳ; app phải đang hiện trên màn hình.
         */
        fun requestPlayPause(context: Context) = sendCommand(context, ACTION_WIDGET_PLAY_PAUSE)

        /**
         * Kết thúc phiên nghe và lưu chỗ đang nghe, từ màn hình không nối trực tiếp với service.
         *
         * @param context Context bất kỳ; app phải đang hiện trên màn hình.
         */
        fun requestStop(context: Context) = sendCommand(context, TtsPlaybackNotificationManager.ACTION_STOP)

        /**
         * Gửi lệnh tới service. App đang hiện nên không cần khởi động service ở chế độ foreground.
         *
         * @param context Context bất kỳ.
         * @param action Lệnh mà [onStartCommand] hiểu.
         */
        private fun sendCommand(context: Context, action: String) {
            context.startService(Intent(context, TtsService::class.java).setAction(action))
        }

        /**
         * Kiểm tra máy có đang chặn thông báo phát hay không. Khi bị chặn thì màn hình khóa và khay thông báo
         * không có nút điều khiển nghe.
         *
         * @param context Context bất kỳ.
         * @return `true` khi thông báo phát không hiện được.
         */
        fun isPlaybackNotificationBlocked(context: Context): Boolean {
            val manager = NotificationManagerCompat.from(context)
            val channel = manager.getNotificationChannel(TtsPlaybackNotificationManager.CHANNEL_ID)
            if (channel?.importance == NotificationManagerCompat.IMPORTANCE_NONE) return true
            // Từ Android 13, thông báo của trình phát vẫn hiện dù app chưa được phép gửi thông báo.
            return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && !manager.areNotificationsEnabled()
        }

        fun syncBubbleState(context: Context, enabled: Boolean) {
            val appContext = context.applicationContext
            val intent = Intent(appContext, TtsService::class.java).apply {
                action = ACTION_SYNC_BUBBLE
                putExtra(EXTRA_STARTED_AS_FOREGROUND, enabled)
            }
            if (enabled) {
                try {
                    ContextCompat.startForegroundService(appContext, intent)
                } catch (error: IllegalStateException) {
                    Log.w(TAG, "Không thể bật bubble qua startForegroundService khi ở nền: ${error.message}")
                    intent.putExtra(EXTRA_STARTED_AS_FOREGROUND, false)
                    runCatching { appContext.startService(intent) }
                }
            } else {
                runCatching { appContext.startService(intent) }
            }
        }
    }
}
