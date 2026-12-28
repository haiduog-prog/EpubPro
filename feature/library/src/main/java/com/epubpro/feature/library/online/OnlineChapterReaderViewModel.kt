package com.epubpro.feature.library.online

import kotlinx.coroutines.withContext
import com.epubpro.domain.model.ContentFilterPreferences
import com.epubpro.domain.model.ReadRange
import com.epubpro.core.reader.tts.TtsTextParser
import com.epubpro.core.reader.tts.ReadingSample
import android.os.SystemClock
import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.epubpro.core.designsystem.R
import com.epubpro.core.reader.tts.ListeningPageHold
import com.epubpro.core.reader.tts.NowListeningMonitor
import com.epubpro.core.storage.ReaderPreferencesManager
import com.epubpro.core.storage.network.ReadingProgressSyncManager
import com.epubpro.core.storage.network.onlineNovelErrorRes
import com.epubpro.domain.model.BookBibleSource
import com.epubpro.domain.model.BookBibleSourceType
import com.epubpro.domain.model.ChapterNumberNormalizer
import com.epubpro.domain.model.ContentFilterRule
import com.epubpro.domain.model.NowListening
import com.epubpro.domain.model.OnlineBookId
import com.epubpro.domain.model.OnlineReadingProgress
import com.epubpro.domain.model.ReaderParagraphSegmenter
import com.epubpro.domain.model.ReaderSettings
import com.epubpro.domain.model.ReadingParagraphAnchor
import com.epubpro.domain.model.ReadingProgressSource
import com.epubpro.domain.model.ReadingProgressSyncPayload
import com.epubpro.domain.model.ReadingProgressSyncTrigger
import com.epubpro.domain.model.TtsPlayerState
import com.epubpro.domain.model.findReplaceRule
import com.epubpro.domain.model.withEnabledReplaceRule
import com.epubpro.domain.repository.BookBibleRepository
import com.epubpro.domain.repository.OfflineChapterKeeper
import com.epubpro.domain.repository.OnlineNovelRepository
import com.epubpro.domain.repository.OnlineReadingProgressRepository
import com.epubpro.domain.repository.ReadingProgressSyncCoordinator
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import kotlin.math.abs

/**
 * Trạng thái giao diện đọc chương truyện online.
 *
 * @property novelId Mã định danh truyện trên backend.
 * @property chapterIndex Số chương 1-based chuẩn của chương đang đọc.
 * @property version Phiên bản hiển thị (`translated` hoặc `original`).
 * @property content Nội dung văn bản chương.
 * @property isLoading Cờ đang tải nội dung.
 * @property errorRes Câu báo khi không tải được chương, `null` khi không có lỗi.
 * @property initialScrollTop Vị trí cuộn pixel (`>= 0`) cần khôi phục khi mở lại đúng chương đang đọc dở.
 * @property initialScrollProgress Tỷ lệ cuộn dự phòng (`0f..1f`) khi không có `initialScrollTop`.
 * @property initialParagraphAnchor Mốc đoạn cần khôi phục (ưu tiên hơn `initialScrollTop`), `null` nếu chưa có.
 * @property chapterTitle Tên chương trên server, `null` khi chưa biết.
 * @property totalChapters Tổng số chương của truyện, `0` khi chưa biết.
 * @property novelTitle Tên truyện trên server, rỗng khi chưa tải xong.
 * @property novelAuthor Tác giả truyện, rỗng khi chưa tải xong.
 * @property coverUrl URL ảnh bìa truyện, `null` khi không có.
 * @property chapterTitles Danh sách tên chương đánh số từ 0, dùng cho màn nghe.
 */
data class ChapterReaderUiState(
    val novelId: String = "",
    val chapterIndex: Int = 1,
    val version: String = "translated",
    val content: String = "",
    val isLoading: Boolean = false,
    @StringRes val errorRes: Int? = null,
    val initialScrollTop: Int = 0,
    val initialScrollProgress: Float = 0f,
    val initialParagraphAnchor: ReadingParagraphAnchor? = null,
    val chapterTitle: String? = null,
    val totalChapters: Int = 0,
    val novelTitle: String = "",
    val novelAuthor: String = "",
    val coverUrl: String? = null,
    val chapterTitles: List<String> = emptyList()
) {
    /** Có chương trước để chuyển tới. */
    val hasPreviousChapter: Boolean get() = chapterIndex > 1

    /** Có chương sau; chưa biết tổng số chương thì vẫn cho thử. */
    val hasNextChapter: Boolean get() = totalChapters <= 0 || chapterIndex < totalChapters

    /** Kho Drive dùng tiền tố gdrive- của Web Reader và chỉ cung cấp văn bản trong EPUB. */
    val supportsOriginalVersion: Boolean get() = !novelId.startsWith("gdrive-")

    /**
     * Mốc đoạn chỉ có nghĩa trên bản dịch, là bản web Reader hiển thị; bản gốc có số đoạn khác
     * nên không tính/khôi phục mốc đoạn khi đang xem bản gốc.
     */
    val supportsParagraphAnchor: Boolean get() = version == TRANSLATED_VERSION

    private companion object {
        const val TRANSLATED_VERSION = "translated"
    }
}

/**
 * ViewModel quản lý đọc chương truyện online, lưu và khôi phục tiến độ đọc (`chapter_index`, `scroll_top`)
 * đồng bộ 2 chiều với backend `/api/v1/reader/me/...`, đồng thời tải ngầm bản gốc cho Book Bible.
 */
@HiltViewModel
class OnlineChapterReaderViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val onlineNovelRepository: OnlineNovelRepository,
    private val bookBibleRepository: BookBibleRepository,
    private val onlineReadingProgressRepository: OnlineReadingProgressRepository,
    private val readingProgressSyncCoordinator: ReadingProgressSyncCoordinator,
    private val readerPreferencesManager: ReaderPreferencesManager,
    private val offlineChapterKeeper: OfflineChapterKeeper,
    nowListeningMonitor: NowListeningMonitor
) : ViewModel() {

    val novelId: String = checkNotNull(savedStateHandle["novelId"])
    val chapterIndex: Int = ChapterNumberNormalizer.fromOnlineChapterIndex(
        savedStateHandle.get<String>("chapterIndex")?.toIntOrNull() ?: 1
    )
    private val onlineBookId: String = OnlineBookId.of(novelId)

    private val _uiState = MutableStateFlow(
        ChapterReaderUiState(novelId = novelId, chapterIndex = chapterIndex, isLoading = true)
    )
    val uiState: StateFlow<ChapterReaderUiState> = _uiState.asStateFlow()

    /** Cài đặt chữ dùng chung với Reader EPUB, để hai màn đọc trông giống nhau. */
    val readerSettings: StateFlow<ReaderSettings> = readerPreferencesManager.settings

    /** Phiên nghe đang mở của đúng truyện này, `null` khi không nghe hoặc đang nghe sách khác. */
    val listeningSession: StateFlow<NowListening?> = nowListeningMonitor.session
        .map { session -> session?.takeIf { it.bookId == onlineBookId } }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(LISTENING_STOP_TIMEOUT_MS), null)

    /** Đã chuyển sang chương khác: màn này còn hiện vài trăm ms lúc chuyển cảnh, không được ghi tiến độ nữa. */
    private var hasLeftChapter = false

    @Volatile
    private var totalChapters: Int = 0
    @Volatile
    private var bookTitle: String? = null
    @Volatile
    private var bookAuthor: String? = null
    @Volatile
    private var latestScrollTop: Int = 0
    @Volatile
    private var latestScrollProgress: Float = 0f
    @Volatile
    private var latestAnchor: ReadingParagraphAnchor? = null
    @Volatile
    private var lastSavedScrollTop: Int = -1
    @Volatile
    private var lastSavedScrollProgress: Float = -1f
    @Volatile
    private var userHasScrolled: Boolean = false
    @Volatile
    private var contentLoadedSuccessfully: Boolean = false
    private var scrollSaveJob: Job? = null
    private var loadJob: Job? = null
    private var restoreJob: Job? = null
    private var openingHandled: Boolean = false

    // Vị trí mới nhất đã biết (trên máy hoặc server) đang ở đúng chương này.
    @Volatile
    private var chapterAlreadyRecorded: Boolean = false

    /** Không cho chương do giọng đọc mở và trang do giọng đọc cuộn ghi đè chỗ đang đọc. */
    private val listeningPageHold = ListeningPageHold<Pair<Int, Float>>(SystemClock::elapsedRealtime)

    init {
        viewModelScope.launch {
            nowListeningMonitor.session.collect { session ->
                val playerState = session?.takeIf { it.bookId == onlineBookId }?.playerState
                listeningPageHold.onSpeakingChanged(
                    playerState is TtsPlayerState.Playing || playerState is TtsPlayerState.Preparing ||
                        playerState is TtsPlayerState.Loading
                )
            }
        }
        restoreSavedScrollPosition()
        loadContent("translated")
        enqueueOriginalForBookBible()
    }

    /**
     * Nạp nội dung chương truyện theo phiên bản yêu cầu (bản dịch hoặc bản gốc) và ghi nhận tiến độ mở chương.
     *
     * @param version Phiên bản cần hiển thị (`translated` hoặc `original`).
     */
    fun loadContent(version: String) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, version = version, errorRes = null) }
            onlineNovelRepository.getChapterContent(novelId, chapterIndex, version)
                .onSuccess { contentDto ->
                    contentLoadedSuccessfully = true
                    _uiState.update {
                        it.copy(
                            content = contentDto.content,
                            isLoading = false,
                            errorRes = null
                        )
                    }
                    recordChapterOpened()
                    offlineChapterKeeper.onChapterOpened(novelId, chapterIndex, isListening = false)
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorRes = onlineNovelErrorRes(err, R.string.online_chapter_load_error)
                        )
                    }
                }
        }
    }

    /**
     * Ghi nhận chương vừa mở là chương đang đọc, đúng một lần cho mỗi màn đọc.
     *
     * Chờ kéo vị trí từ server (tối đa [OPEN_SYNC_WAIT_MS]) rồi mới ghi. Nếu vị trí mới nhất đã ở chương này thì
     * không ghi lại, vì sẽ đóng dấu thời gian mới cho vị trí cũ và đè vị trí mới hơn đọc ở thiết bị khác.
     */
    private fun recordChapterOpened() {
        if (openingHandled) return
        openingHandled = true
        viewModelScope.launch {
            withTimeoutOrNull(OPEN_SYNC_WAIT_MS) { restoreJob?.join() }
            if (chapterAlreadyRecorded || userHasScrolled || isPageHeldByListening()) return@launch
            persistProgress(
                scrollTop = latestScrollTop,
                scrollProgress = latestScrollProgress,
                trigger = ReadingProgressSyncTrigger.IMMEDIATE
            )
        }
    }

    /**
     * Chuyển đổi qua lại giữa bản dịch tiếng Việt và bản gốc.
     */
    fun toggleVersion() {
        if (!_uiState.value.supportsOriginalVersion) return
        val nextVersion = if (_uiState.value.version == "translated") "original" else "translated"
        loadContent(nextVersion)
    }

    /**
     * Ghi nhận vị trí cuộn mới trong chương (pixel `scrollTop` + tỷ lệ `progress` + mốc đoạn),
     * debounce 300ms cho lưu cục bộ và 6s cho đồng bộ `PUT /api/v1/reader/me/progress/{novel_id}`.
     *
     * @param scrollTopPx Vị trí cuộn hiện tại tính theo pixel (`>= 0`).
     * @param progress Tỷ lệ cuộn trong chương từ `0f` đến `1f`.
     * @param anchor Mốc đoạn tại dòng đọc do màn hình đo được; `null` nếu chưa đo được hoặc đang xem
     *        bản gốc (khi đó không gửi mốc đoạn và server sẽ xóa mốc cũ).
     */
    fun onScrollChanged(scrollTopPx: Int, progress: Float, anchor: ReadingParagraphAnchor? = null) {
        if (!contentLoadedSuccessfully || hasLeftChapter) return
        val safeScrollTop = scrollTopPx.coerceAtLeast(0)
        val clamped = progress.coerceIn(0f, 1f)
        if (safeScrollTop > 0 || clamped > 0f) {
            userHasScrolled = true
        }
        latestScrollTop = safeScrollTop
        latestScrollProgress = clamped
        latestAnchor = anchor?.takeIf { _uiState.value.supportsParagraphAnchor }
        if (isPageHeldByListening()) return

        val significantDelta = abs(clamped - lastSavedScrollProgress) >= MIN_SCROLL_SAVE_DELTA ||
            abs(safeScrollTop - lastSavedScrollTop) >= MIN_SCROLL_TOP_DELTA_PX ||
            (clamped == 1f && lastSavedScrollProgress < 1f)
        if (!significantDelta) return

        scrollSaveJob?.cancel()
        scrollSaveJob = viewModelScope.launch {
            delay(LOCAL_SCROLL_DEBOUNCE_MS)
            if (isPageHeldByListening()) return@launch
            persistProgress(
                scrollTop = latestScrollTop,
                scrollProgress = latestScrollProgress,
                trigger = ReadingProgressSyncTrigger.DEBOUNCED
            )
        }
    }

    /**
     * Cho biết trang đang hiện có phải do giọng đọc đưa tới không; nếu phải thì không ghi làm chỗ đọc.
     *
     * @return `true` khi không được lưu.
     */
    private fun isPageHeldByListening(): Boolean =
        listeningPageHold.isHeld(latestScrollTop to latestScrollProgress)

    /** Màn đọc hiện ra hoặc hiện lại sau khi ở nền: chỗ giọng đọc cuộn tới lúc này mới báo về, chưa được ghi ngay. */
    fun onReaderShown() = listeningPageHold.onScreenShown()

    /**
     * Lưu và đẩy đồng bộ ngay vị trí đọc cuối cùng trên scope toàn ứng dụng khi rời màn hình
     * hoặc ứng dụng đi vào nền (`ON_STOP` / `onDispose`).
     */
    fun flushProgress() {
        if (!contentLoadedSuccessfully || hasLeftChapter || isPageHeldByListening()) return
        scrollSaveJob?.cancel()
        // Chưa cuộn kể từ lần lưu trước: lưu lại sẽ đóng dấu thời gian mới cho vị trí cũ và đè tiến độ
        // mới hơn đọc ở thiết bị khác.
        if (chapterAlreadyRecorded && !userHasScrolled) return
        if (latestScrollTop == lastSavedScrollTop && latestScrollProgress == lastSavedScrollProgress) return
        persistProgress(
            scrollTop = latestScrollTop,
            scrollProgress = latestScrollProgress,
            trigger = ReadingProgressSyncTrigger.IMMEDIATE
        )
    }

    /**
     * Lưu vị trí cuối rồi khóa màn này lại trước khi mở chương khác, để lần lưu lúc đóng màn không ghi đè chương mới.
     *
     * @param offset `1` để sang chương sau, `-1` để về chương trước.
     * @return Số chương cần mở, hoặc `null` nếu không có chương đó hoặc đang chuyển chương rồi.
     */
    fun leaveForAdjacentChapter(offset: Int): Int? {
        val state = _uiState.value
        val hasTarget = if (offset > 0) state.hasNextChapter else state.hasPreviousChapter
        if (hasLeftChapter || !hasTarget) return null
        flushProgress()
        hasLeftChapter = true
        return chapterIndex + offset
    }

    /**
     * Khóa màn này trước khi chuyển sang chương giọng đọc vừa tới, không ghi lại tiến độ chương cũ
     * vì dịch vụ đọc đã lưu chương mới rồi.
     */
    fun leaveForListeningChapter() {
        scrollSaveJob?.cancel()
        hasLeftChapter = true
    }

    /**
     * Lưu cách phát âm một từ và bật từ điển phát âm.
     *
     * @param word Từ gốc.
     * @param reading Cách đọc; rỗng thì giọng đọc bỏ qua từ này.
     * @param isBookOnly `true` để chỉ dùng cho truyện này.
     */
    fun saveReading(word: String, reading: String, isBookOnly: Boolean) {
        readerPreferencesManager.updateFilterPreferences {
            it.withEnabledReplaceRule(
                pattern = word,
                replacement = reading,
                isSpeechOnly = true,
                bookId = onlineBookId.takeIf { isBookOnly }
            )
        }
    }

    /**
     * Tìm câu trong chương đang mở có chứa một từ, gần chỗ đang đọc nhất.
     *
     * @param word Từ gốc.
     * @param anchor Chỗ đang đọc.
     * @return Câu tìm được, hoặc `null`.
     */
    suspend fun findReadingSample(word: String, anchor: ReadingParagraphAnchor): ReadingSample? {
        val content = _uiState.value.content
        return withContext(Dispatchers.Default) {
            ReadingSample.find(
                chunks = TtsTextParser.parsePlainTextToChunks(content),
                word = word,
                preferences = readerPreferencesManager.getFilterPreferences(),
                from = ReadRange.position(anchor.index, anchor.offset)
            )
        }
    }

    /**
     * Lấy bộ quy tắc để nghe thử, không lưu gì.
     *
     * @param word Từ gốc.
     * @param reading Cách đọc cần thử, `null` để giữ như hiện tại.
     * @param isBookOnly `true` nếu cách đọc chỉ dùng cho truyện này.
     * @return Bộ quy tắc.
     */
    fun rulesWithReading(word: String, reading: String?, isBookOnly: Boolean): ContentFilterPreferences {
        val current = readerPreferencesManager.getFilterPreferences()
        reading ?: return current
        return current.withEnabledReplaceRule(
            word, reading, isSpeechOnly = true, bookId = onlineBookId.takeIf { isBookOnly }
        )
    }

    /**
     * Tìm cách phát âm đã có của một từ.
     *
     * @param word Từ gốc.
     * @param isBookOnly `true` để tìm trong cách đọc riêng của truyện này, `false` để tìm trong cách đọc chung.
     * @return Quy tắc đang có, hoặc `null`.
     */
    fun existingReading(word: String, isBookOnly: Boolean): ContentFilterRule? =
        readerPreferencesManager.getFilterPreferences()
            .findReplaceRule(word, isRegex = false, isSpeechOnly = true, bookId = onlineBookId.takeIf { isBookOnly })

    /**
     * Tăng hoặc giảm cỡ chữ; đổi luôn cho Reader EPUB vì dùng chung cài đặt.
     *
     * @param deltaSp Số sp cộng thêm, âm để giảm.
     */
    fun changeFontSize(deltaSp: Float) {
        readerPreferencesManager.updateSettings {
            it.copy(fontSizeSp = (it.fontSizeSp + deltaSp).coerceIn(MIN_FONT_SIZE_SP, MAX_FONT_SIZE_SP))
        }
    }

    /**
     * Khôi phục vị trí cuộn đã lưu cục bộ và kiểm tra thêm tiến độ mới hơn từ backend
     * (`GET /api/v1/reader/me/state`) nếu trùng đúng chương hiện tại và người dùng chưa cuộn.
     */
    private fun restoreSavedScrollPosition() {
        restoreJob = viewModelScope.launch {
            val saved = onlineReadingProgressRepository.getProgress(novelId)
            var localUpdatedAt = 0L
            if (saved != null) {
                localUpdatedAt = saved.updatedAt
                chapterAlreadyRecorded = saved.chapterNumber == chapterIndex
                if (saved.totalChapters > 0) {
                    totalChapters = saved.totalChapters
                }
                val savedAnchor = ReadingParagraphAnchor.fromNullable(saved.paragraphIndex, saved.paragraphOffset)
                if (saved.chapterNumber == chapterIndex &&
                    (saved.scrollTop > 0 || saved.chapterProgress > 0f || savedAnchor != null)
                ) {
                    latestScrollTop = saved.scrollTop.coerceAtLeast(0)
                    latestScrollProgress = saved.chapterProgress.coerceIn(0f, 1f)
                    latestAnchor = savedAnchor
                    lastSavedScrollTop = latestScrollTop
                    lastSavedScrollProgress = latestScrollProgress
                    _uiState.update {
                        it.copy(
                            initialScrollTop = latestScrollTop,
                            initialScrollProgress = latestScrollProgress,
                            initialParagraphAnchor = savedAnchor
                        )
                    }
                }
            }

            // Kiểm tra ngầm từ backend xem có vị trí cuộn mới hơn trên cùng chương không
            val remote = readingProgressSyncCoordinator.pullProgressForNovel(novelId)
            if (remote != null && remote.updatedAt > localUpdatedAt) {
                chapterAlreadyRecorded = remote.chapterNumber == chapterIndex
            }
            val remoteAnchor = remote?.let {
                ReadingParagraphAnchor.fromNullable(it.paragraphIndex, it.paragraphOffset)
            }
            if (remote != null &&
                !userHasScrolled &&
                remote.chapterNumber == chapterIndex &&
                remote.updatedAt > localUpdatedAt &&
                (remote.scrollTop > 0 || remoteAnchor != null)
            ) {
                latestScrollTop = remote.scrollTop
                lastSavedScrollTop = remote.scrollTop
                latestAnchor = remoteAnchor
                _uiState.update {
                    it.copy(initialScrollTop = remote.scrollTop, initialParagraphAnchor = remoteAnchor)
                }
            }
        }
    }

    /**
     * Ghi tiến độ đọc trực tuyến xuống kho cục bộ và xếp lịch đồng bộ lên backend thông qua
     * [ReadingProgressSyncCoordinator] (chạy trên scope toàn ứng dụng, không bị hủy khi đóng màn hình).
     */
    private fun persistProgress(
        scrollTop: Int,
        scrollProgress: Float,
        trigger: ReadingProgressSyncTrigger
    ) {
        val safeScrollTop = scrollTop.coerceAtLeast(0)
        val clamped = scrollProgress.coerceIn(0f, 1f)
        lastSavedScrollTop = safeScrollTop
        lastSavedScrollProgress = clamped
        val now = System.currentTimeMillis()
        val effectiveTotal = totalChapters.coerceAtLeast(chapterIndex)
        val overallProgress = if (effectiveTotal > 0) {
            (((chapterIndex - 1).coerceAtLeast(0) + clamped) / effectiveTotal.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
        val content = _uiState.value.content
        val anchor = latestAnchor?.takeIf { _uiState.value.supportsParagraphAnchor }
        val anchorText = extractAnchorText(content, anchor, clamped)

        val onlineProgress = OnlineReadingProgress(
            novelId = novelId,
            chapterNumber = chapterIndex,
            scrollTop = safeScrollTop,
            chapterProgress = clamped,
            totalChapters = totalChapters,
            anchorText = anchorText,
            paragraphIndex = anchor?.index,
            paragraphOffset = anchor?.offset,
            updatedAt = now
        )
        val syncPayload = ReadingProgressSyncPayload(
            syncKey = ReadingProgressSyncManager.buildSyncKey(localBookId = null, onlineNovelId = novelId),
            localBookId = null,
            onlineNovelId = novelId,
            bookTitle = bookTitle,
            bookAuthor = bookAuthor,
            chapterNumber = chapterIndex,
            scrollTop = safeScrollTop,
            chapterProgress = clamped,
            overallProgress = overallProgress,
            totalChapters = totalChapters,
            paragraphIndex = anchor?.index ?: resolveParagraphIndex(content, clamped),
            paragraphOffset = anchor?.offset,
            anchorText = anchorText,
            updatedAt = now,
            source = ReadingProgressSource.ONLINE_CHAPTER_READER
        )
        readingProgressSyncCoordinator.persistOnlineAndScheduleSync(
            onlineProgress = onlineProgress,
            syncPayload = syncPayload,
            trigger = trigger
        )
    }

    /**
     * Tải riêng bản gốc (original) trong luồng nền để gửi phân tích Book Bible và bổ sung metadata tổng số chương.
     */
    private fun enqueueOriginalForBookBible() {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val detailRes = onlineNovelRepository.getNovelDetail(novelId).getOrNull()
                if (detailRes != null) {
                    bookTitle = detailRes.title
                    bookAuthor = detailRes.author
                    totalChapters = detailRes.totalChapters.takeIf { it > 0 }
                        ?: detailRes.chapters.size.takeIf { it > 0 }
                        ?: chapterIndex
                    val titleByNumber = detailRes.chapters.associate { it.chapterIndex to it.chapterTitle }
                    val chapterTitles = List(totalChapters) { zeroBased -> titleByNumber[zeroBased + 1].orEmpty() }
                    _uiState.update { state ->
                        state.copy(
                            chapterTitle = titleByNumber[chapterIndex]?.takeIf(String::isNotBlank),
                            totalChapters = totalChapters,
                            novelTitle = detailRes.title,
                            novelAuthor = detailRes.author,
                            coverUrl = detailRes.coverUrl,
                            chapterTitles = chapterTitles
                        )
                    }
                }
                if (!_uiState.value.supportsOriginalVersion) return@launch
                val originalRes = onlineNovelRepository.getChapterContent(novelId, chapterIndex, "original").getOrNull()

                if (detailRes != null && originalRes != null && originalRes.content.isNotBlank()) {
                    val effectiveTotal = totalChapters.coerceAtLeast(chapterIndex)
                    bookBibleRepository.enqueueChapterSubmission(
                        source = BookBibleSource(BookBibleSourceType.ONLINE_NOVEL, novelId),
                        chapterNumber = chapterIndex,
                        chapterTitle = "Chương $chapterIndex",
                        totalChapters = effectiveTotal,
                        sourceContent = originalRes.content,
                        bookTitle = detailRes.title,
                        author = detailRes.author
                    )
                }
            }
        }
    }

    /**
     * Lấy trích đoạn ngắn của đoạn đang đọc: theo mốc đoạn nếu có, nếu không thì ước lượng theo tỷ lệ cuộn.
     *
     * @param content Nội dung chương.
     * @param anchor Mốc đoạn hiện tại, có thể `null`.
     * @param scrollProgress Tỷ lệ cuộn dự phòng (`0f..1f`).
     * @return Trích đoạn văn bản, hoặc `null` nếu chương không có đoạn nào.
     */
    private fun extractAnchorText(
        content: String,
        anchor: ReadingParagraphAnchor?,
        scrollProgress: Float
    ): String? {
        val paragraphs = ReaderParagraphSegmenter.splitParagraphs(content)
        if (paragraphs.isEmpty()) return null
        val index = anchor?.index?.coerceIn(0, paragraphs.lastIndex)
            ?: estimateParagraphIndex(paragraphs.size, scrollProgress)
        return ChapterNumberNormalizer.buildAnchorText(paragraphs[index])
    }

    private fun resolveParagraphIndex(content: String, scrollProgress: Float): Int? {
        val count = ReaderParagraphSegmenter.splitParagraphs(content).size
        if (count == 0) return null
        return estimateParagraphIndex(count, scrollProgress)
    }

    /**
     * Ước lượng đoạn đang đọc theo tỷ lệ cuộn khi chưa đo được mốc đoạn.
     *
     * @param count Số đoạn trong chương (> 0).
     * @param scrollProgress Tỷ lệ cuộn trong chương (`0f..1f`).
     * @return Chỉ số đoạn 0-based trong `0 until count`.
     */
    private fun estimateParagraphIndex(count: Int, scrollProgress: Float): Int =
        ((count - 1) * scrollProgress).toInt().coerceIn(0, count - 1)

    companion object {
        /** Cỡ chữ nhỏ nhất và lớn nhất, giống bảng cài đặt của Reader EPUB. */
        const val MIN_FONT_SIZE_SP = 12f
        const val MAX_FONT_SIZE_SP = 32f

        private const val LOCAL_SCROLL_DEBOUNCE_MS = 300L
        private const val OPEN_SYNC_WAIT_MS = 5_000L
        private const val LISTENING_STOP_TIMEOUT_MS = 5_000L
        private const val MIN_SCROLL_SAVE_DELTA = 0.02f
        private const val MIN_SCROLL_TOP_DELTA_PX = 80
    }
}
