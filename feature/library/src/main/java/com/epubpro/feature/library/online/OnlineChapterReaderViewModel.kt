package com.epubpro.feature.library.online

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.epubpro.core.storage.network.ReadingProgressSyncManager
import com.epubpro.domain.model.BookBibleSource
import com.epubpro.domain.model.BookBibleSourceType
import com.epubpro.domain.model.ChapterNumberNormalizer
import com.epubpro.domain.model.OnlineReadingProgress
import com.epubpro.domain.model.ReadingProgressSource
import com.epubpro.domain.model.ReadingProgressSyncPayload
import com.epubpro.domain.model.ReadingProgressSyncTrigger
import com.epubpro.domain.repository.BookBibleRepository
import com.epubpro.domain.repository.OnlineNovelRepository
import com.epubpro.domain.repository.OnlineReadingProgressRepository
import com.epubpro.domain.repository.ReadingProgressSyncCoordinator
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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
 * @property errorMessage Thông báo lỗi khi tải chương thất bại.
 * @property initialScrollTop Vị trí cuộn pixel (`>= 0`) cần khôi phục khi mở lại đúng chương đang đọc dở.
 * @property initialScrollProgress Tỷ lệ cuộn dự phòng (`0f..1f`) khi không có `initialScrollTop`.
 */
data class ChapterReaderUiState(
    val novelId: String = "",
    val chapterIndex: Int = 1,
    val version: String = "translated",
    val content: String = "",
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val initialScrollTop: Int = 0,
    val initialScrollProgress: Float = 0f
) {
    /** Kho Drive dùng tiền tố gdrive- của Web Reader và chỉ cung cấp văn bản trong EPUB. */
    val supportsOriginalVersion: Boolean get() = !novelId.startsWith("gdrive-")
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
    private val readingProgressSyncCoordinator: ReadingProgressSyncCoordinator
) : ViewModel() {

    val novelId: String = checkNotNull(savedStateHandle["novelId"])
    val chapterIndex: Int = ChapterNumberNormalizer.fromOnlineChapterIndex(
        savedStateHandle.get<String>("chapterIndex")?.toIntOrNull() ?: 1
    )

    private val _uiState = MutableStateFlow(
        ChapterReaderUiState(novelId = novelId, chapterIndex = chapterIndex, isLoading = true)
    )
    val uiState: StateFlow<ChapterReaderUiState> = _uiState.asStateFlow()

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
    private var lastSavedScrollTop: Int = -1
    @Volatile
    private var lastSavedScrollProgress: Float = -1f
    @Volatile
    private var userHasScrolled: Boolean = false
    @Volatile
    private var contentLoadedSuccessfully: Boolean = false
    private var scrollSaveJob: Job? = null

    init {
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
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, version = version, errorMessage = null) }
            onlineNovelRepository.getChapterContent(novelId, chapterIndex, version)
                .onSuccess { contentDto ->
                    contentLoadedSuccessfully = true
                    _uiState.update {
                        it.copy(
                            content = contentDto.content,
                            isLoading = false,
                            errorMessage = null
                        )
                    }
                    persistProgress(
                        scrollTop = latestScrollTop,
                        scrollProgress = latestScrollProgress,
                        trigger = ReadingProgressSyncTrigger.IMMEDIATE
                    )
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = err.message
                        )
                    }
                }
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
     * Ghi nhận vị trí cuộn mới trong chương (pixel `scrollTop` + tỷ lệ `progress`),
     * debounce 300ms cho lưu cục bộ và 6s cho đồng bộ `PUT /api/v1/reader/me/progress/{novel_id}`.
     *
     * @param scrollTopPx Vị trí cuộn hiện tại tính theo pixel (`>= 0`).
     * @param progress Tỷ lệ cuộn trong chương từ `0f` đến `1f`.
     */
    fun onScrollChanged(scrollTopPx: Int, progress: Float) {
        if (!contentLoadedSuccessfully) return
        val safeScrollTop = scrollTopPx.coerceAtLeast(0)
        val clamped = progress.coerceIn(0f, 1f)
        if (safeScrollTop > 0 || clamped > 0f) {
            userHasScrolled = true
        }
        latestScrollTop = safeScrollTop
        latestScrollProgress = clamped

        val significantDelta = abs(clamped - lastSavedScrollProgress) >= MIN_SCROLL_SAVE_DELTA ||
            abs(safeScrollTop - lastSavedScrollTop) >= MIN_SCROLL_TOP_DELTA_PX ||
            (clamped == 1f && lastSavedScrollProgress < 1f)
        if (!significantDelta) return

        scrollSaveJob?.cancel()
        scrollSaveJob = viewModelScope.launch {
            delay(LOCAL_SCROLL_DEBOUNCE_MS)
            persistProgress(
                scrollTop = latestScrollTop,
                scrollProgress = latestScrollProgress,
                trigger = ReadingProgressSyncTrigger.DEBOUNCED
            )
        }
    }

    /**
     * Lưu và đẩy đồng bộ ngay vị trí đọc cuối cùng trên scope toàn ứng dụng khi rời màn hình
     * hoặc ứng dụng đi vào nền (`ON_STOP` / `onDispose`).
     */
    fun flushProgress() {
        if (!contentLoadedSuccessfully) return
        scrollSaveJob?.cancel()
        persistProgress(
            scrollTop = latestScrollTop,
            scrollProgress = latestScrollProgress,
            trigger = ReadingProgressSyncTrigger.IMMEDIATE
        )
    }

    /**
     * Khôi phục vị trí cuộn đã lưu cục bộ và kiểm tra thêm tiến độ mới hơn từ backend
     * (`GET /api/v1/reader/me/state`) nếu trùng đúng chương hiện tại và người dùng chưa cuộn.
     */
    private fun restoreSavedScrollPosition() {
        viewModelScope.launch {
            val saved = onlineReadingProgressRepository.getProgress(novelId)
            var localUpdatedAt = 0L
            if (saved != null) {
                localUpdatedAt = saved.updatedAt
                if (saved.totalChapters > 0) {
                    totalChapters = saved.totalChapters
                }
                if (saved.chapterNumber == chapterIndex && (saved.scrollTop > 0 || saved.chapterProgress > 0f)) {
                    latestScrollTop = saved.scrollTop.coerceAtLeast(0)
                    latestScrollProgress = saved.chapterProgress.coerceIn(0f, 1f)
                    lastSavedScrollTop = latestScrollTop
                    lastSavedScrollProgress = latestScrollProgress
                    _uiState.update {
                        it.copy(
                            initialScrollTop = latestScrollTop,
                            initialScrollProgress = latestScrollProgress
                        )
                    }
                }
            }

            // Kiểm tra ngầm từ backend xem có vị trí cuộn mới hơn trên cùng chương không
            val remote = readingProgressSyncCoordinator.pullProgressForNovel(novelId)
            if (remote != null &&
                !userHasScrolled &&
                remote.chapterNumber == chapterIndex &&
                remote.updatedAt > localUpdatedAt &&
                remote.scrollTop > 0
            ) {
                latestScrollTop = remote.scrollTop
                lastSavedScrollTop = remote.scrollTop
                _uiState.update { it.copy(initialScrollTop = remote.scrollTop) }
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
        val anchorText = extractAnchorForScroll(_uiState.value.content, clamped)

        val onlineProgress = OnlineReadingProgress(
            novelId = novelId,
            chapterNumber = chapterIndex,
            scrollTop = safeScrollTop,
            chapterProgress = clamped,
            totalChapters = totalChapters,
            anchorText = anchorText,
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
            paragraphIndex = resolveParagraphIndex(_uiState.value.content, clamped),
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

    private fun extractAnchorForScroll(content: String, scrollProgress: Float): String? {
        val paragraphs = splitParagraphs(content)
        if (paragraphs.isEmpty()) return null
        val index = ((paragraphs.lastIndex) * scrollProgress).toInt().coerceIn(0, paragraphs.lastIndex)
        return ChapterNumberNormalizer.buildAnchorText(paragraphs[index])
    }

    private fun resolveParagraphIndex(content: String, scrollProgress: Float): Int? {
        val paragraphs = splitParagraphs(content)
        if (paragraphs.isEmpty()) return null
        return ((paragraphs.lastIndex) * scrollProgress).toInt().coerceIn(0, paragraphs.lastIndex)
    }

    private fun splitParagraphs(content: String): List<String> =
        content.split("\n\n", "\n").map { it.trim() }.filter { it.isNotEmpty() }

    private companion object {
        const val LOCAL_SCROLL_DEBOUNCE_MS = 300L
        const val MIN_SCROLL_SAVE_DELTA = 0.02f
        const val MIN_SCROLL_TOP_DELTA_PX = 80
    }
}
