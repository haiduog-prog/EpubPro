package com.epubpro.feature.library.online

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.epubpro.core.designsystem.R
import com.epubpro.core.storage.AiPreferencesManager
import com.epubpro.core.storage.network.onlineNovelErrorRes
import com.epubpro.core.storage.worker.OnlineNovelDownloadScheduler
import com.epubpro.core.storage.worker.OnlineNovelDownloadWorker
import com.epubpro.domain.model.Book
import com.epubpro.domain.model.OnlineChapterSummary
import com.epubpro.domain.model.OnlineNovelDetail
import com.epubpro.domain.repository.BookRepository
import com.epubpro.domain.repository.OfflineAmount
import com.epubpro.domain.repository.OfflineChapterKeeper
import com.epubpro.domain.repository.OfflineChapters
import com.epubpro.domain.repository.OnlineNovelRepository
import com.epubpro.domain.repository.OnlineReadingProgressRepository
import com.epubpro.domain.repository.ReadingProgressSyncCoordinator
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import androidx.work.WorkInfo
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.UUID
import javax.inject.Inject

/**
 * Trạng thái giao diện của màn hình Chi Tiết Truyện Online.
 *
 * @property novelDetail Dữ liệu chi tiết truyện và danh sách các chương.
 * @property isLoading Cờ cho biết đang tải dữ liệu từ server.
 * @property downloadedBookId ID sách tương ứng trong Tủ Sách, `null` nếu chưa tải về máy.
 * @property downloadPercent Phần trăm tiến độ tải file EPUB (null nếu không trong tiến trình tải).
 * @property translatingChapterIndex Vị trí chương đang được AI dịch (null nếu không có chương nào đang dịch).
 * @property errorMessage Thông báo lỗi khi gọi API.
 * @property userMessage Thông báo thành công hiển thị cho người dùng.
 */
data class NovelDetailUiState(
    val novelDetail: OnlineNovelDetail? = null,
    val isLoading: Boolean = false,
    val downloadedBookId: String? = null,
    val downloadPercent: Int? = null,
    val translatingChapterIndex: Int? = null,
    val lastReadChapterNumber: Int? = null,
    val errorMessage: String? = null,
    val userMessage: String? = null
)

/**
 * Tìm bản đã tải của một truyện online trong Tủ Sách.
 *
 * Ưu tiên khớp `onlineNovelId`; sách cũ chưa có ID thì đối chiếu tên và tác giả. Có nhiều bản thì lấy bản đọc gần nhất.
 *
 * @param novelId ID truyện online.
 * @param detail Thông tin truyện, `null` khi chưa nạp xong.
 * @param localBooks Các sách trong Tủ Sách.
 * @return Sách tương ứng, hoặc `null` nếu chưa tải.
 */
internal fun findDownloadedBook(novelId: String, detail: OnlineNovelDetail?, localBooks: List<Book>): Book? =
    localBooks.filter { it.onlineNovelId == novelId }.maxByOrNull(Book::lastReadAt)
        ?: detail?.let {
            localBooks.filter { book ->
                book.onlineNovelId == null &&
                    book.title.trim().equals(detail.title.trim(), ignoreCase = true) &&
                    book.author.trim().equals(detail.author.trim(), ignoreCase = true)
            }.maxByOrNull(Book::lastReadAt)
        }

/**
 * Thay một chương bằng bản vừa dịch và cập nhật số chương đã dịch; dịch lại chương đã có bản dịch không cộng thêm.
 *
 * @param translated Chương server trả về sau khi dịch.
 * @return Chi tiết truyện với danh sách chương và số đếm mới.
 */
internal fun OnlineNovelDetail.withTranslatedChapter(translated: OnlineChapterSummary): OnlineNovelDetail {
    val wasTranslated = chapters.any { it.chapterIndex == translated.chapterIndex && it.isTranslated }
    val newlyTranslated = if (translated.isTranslated && !wasTranslated) 1 else 0
    return copy(
        chapters = chapters.map { if (it.chapterIndex == translated.chapterIndex) translated else it },
        translatedChapters = (translatedChapters + newlyTranslated).coerceAtMost(totalChapters)
    )
}

/**
 * ViewModel quản lý logic và trạng thái màn hình Chi Tiết Truyện Online.
 */
@HiltViewModel
class OnlineNovelDetailViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val savedStateHandle: SavedStateHandle,
    private val onlineNovelRepository: OnlineNovelRepository,
    private val bookRepository: BookRepository,
    private val aiPreferencesManager: AiPreferencesManager,
    private val onlineDownloadScheduler: OnlineNovelDownloadScheduler,
    private val onlineReadingProgressRepository: OnlineReadingProgressRepository,
    private val readingProgressSyncCoordinator: ReadingProgressSyncCoordinator,
    private val offlineChapterKeeper: OfflineChapterKeeper
) : ViewModel() {

    private val novelId: String = checkNotNull(savedStateHandle["novelId"])

    /** Các chương đang giữ sẵn của truyện này. */
    val offlineChapters: StateFlow<OfflineChapters> = offlineChapterKeeper.observe(novelId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), OfflineChapters())

    private val _uiState = MutableStateFlow(NovelDetailUiState(isLoading = true))
    val uiState: StateFlow<NovelDetailUiState> = _uiState.asStateFlow()

    private var checkDownloadedJob: Job? = null
    private var activeDownloadWorkId: UUID? = null
    private var pendingDownloadRequest = false

    init {
        loadDetail()
        checkIfDownloaded()
        observeDownloadWork()
        observeReadingProgress()
    }

    /**
     * Quan sát tiến độ đọc của bộ truyện này (được cập nhật cả từ đọc trên máy lẫn kéo từ backend).
     */
    private fun observeReadingProgress() {
        viewModelScope.launch {
            onlineReadingProgressRepository.observeProgress(novelId).collect { progress ->
                _uiState.update { it.copy(lastReadChapterNumber = progress?.chapterNumber) }
            }
        }
    }

    /**
     * Theo dõi Tủ Sách để biết truyện này đã được tải về máy chưa.
     */
    private fun checkIfDownloaded() {
        checkDownloadedJob?.cancel()
        checkDownloadedJob = viewModelScope.launch {
            bookRepository.getAllBooks().collect { localBooks ->
                _uiState.update {
                    it.copy(downloadedBookId = findDownloadedBook(novelId, it.novelDetail, localBooks)?.id)
                }
            }
        }
    }

    /**
     * Quan sát WorkManager để hiển thị progress và kết quả ngay cả khi màn hình được mở lại.
     */
    private fun observeDownloadWork() {
        viewModelScope.launch {
            onlineDownloadScheduler.observeNovel(novelId).collect { workInfos ->
                val activeWork = workInfos.firstOrNull { !it.state.isFinished }
                if (activeWork != null) {
                    activeDownloadWorkId = activeWork.id
                    pendingDownloadRequest = false
                    val progress = activeWork.progress.getInt(
                        OnlineNovelDownloadWorker.KEY_PROGRESS,
                        0
                    )
                    _uiState.update { it.copy(downloadPercent = progress) }
                    return@collect
                }

                val trackedWorkId = activeDownloadWorkId
                val finishedWork = trackedWorkId?.let { workId ->
                    workInfos.firstOrNull {
                        it.id == workId && it.state.isFinished
                    }
                }
                if (finishedWork == null) {
                    if (!pendingDownloadRequest) {
                        _uiState.update { it.copy(downloadPercent = null) }
                    }
                    return@collect
                }

                activeDownloadWorkId = null
                pendingDownloadRequest = false
                when (finishedWork.state) {
                    WorkInfo.State.SUCCEEDED -> _uiState.update {
                        it.copy(
                            downloadPercent = null,
                            userMessage = appContext.getString(R.string.online_download_full_success)
                        )
                    }

                    WorkInfo.State.FAILED -> {
                        val errorMsg = finishedWork.outputData.getString(
                            OnlineNovelDownloadWorker.KEY_ERROR_MESSAGE
                        )
                        _uiState.update {
                            it.copy(
                                downloadPercent = null,
                                errorMessage = errorMsg ?: appContext.getString(R.string.online_download_error)
                            )
                        }
                    }

                    WorkInfo.State.CANCELLED -> _uiState.update {
                        it.copy(downloadPercent = null)
                    }

                    else -> Unit
                }
            }
        }
    }

    /**
     * Tải thông tin chi tiết và mục lục chương của bộ truyện từ server backend,
     * đồng thời kéo tiến độ đọc mới nhất từ `/api/v1/reader/me/state`.
     *
     * @param forceSync `true` khi người dùng chủ động bấm nút làm mới để bỏ qua cooldown 30 giây.
     */
    fun loadDetail(forceSync: Boolean = false) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            launch {
                runCatching { readingProgressSyncCoordinator.pullProgressForNovel(novelId, force = forceSync) }
            }
            onlineNovelRepository.getNovelDetail(novelId)
                .onSuccess { detail ->
                    _uiState.update {
                        it.copy(novelDetail = detail, isLoading = false, errorMessage = null)
                    }
                    checkIfDownloaded()
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = appContext.getString(onlineNovelErrorRes(err, R.string.online_detail_load_error))
                        )
                    }
                }
        }
    }

    /**
     * Lập lịch tải toàn bộ EPUB trong Worker foreground và giữ checkpoint để retry.
     *
     * @param forceUpdate True nếu cần tải lại full.epub mới từ server và thay bản cũ.
     */
    fun downloadFullEpub(forceUpdate: Boolean = false) {
        val detail = _uiState.value.novelDetail ?: return
        if (_uiState.value.downloadPercent != null) return

        activeDownloadWorkId = null
        pendingDownloadRequest = true
        _uiState.update { it.copy(downloadPercent = 0, errorMessage = null) }
        viewModelScope.launch {
            runCatching {
                onlineDownloadScheduler.enqueue(
                    novelId = detail.novelId,
                    title = detail.title,
                    author = detail.author,
                    coverUrl = detail.coverUrl,
                    forceUpdate = forceUpdate
                )
            }.onSuccess { workId ->
                activeDownloadWorkId = workId
            }.onFailure { error ->
                pendingDownloadRequest = false
                _uiState.update {
                    it.copy(
                        downloadPercent = null,
                        errorMessage = appContext.getString(R.string.online_download_schedule_error)
                    )
                }
            }
        }
    }

    /**
     * Yêu cầu máy chủ backend gọi AI dịch một chương cụ thể. Mỗi lúc chỉ dịch một chương; bấm thêm khi đang
     * dịch bị bỏ qua để không tốn hai lượt gọi AI.
     *
     * @param chapterIndex Thứ tự của chương cần dịch (1-indexed).
     * @param provider Nhà cung cấp AI (mặc định: `gemini`).
     * @param model Tên model AI sử dụng (mặc định: `gemini-flash-latest`).
     */
    fun translateChapter(
        chapterIndex: Int,
        provider: String = "gemini",
        model: String = "gemini-flash-latest"
    ) {
        if (_uiState.value.translatingChapterIndex != null) return
        val apiKey = aiPreferencesManager.getApiKey() ?: ""
        if (apiKey.isBlank()) {
            _uiState.update {
                it.copy(errorMessage = appContext.getString(R.string.online_translate_need_api_key))
            }
            return
        }

        _uiState.update { it.copy(translatingChapterIndex = chapterIndex, errorMessage = null) }
        viewModelScope.launch {
            onlineNovelRepository.translateChapter(
                novelId = novelId,
                chapterIndex = chapterIndex,
                apiKey = apiKey,
                provider = provider,
                model = model
            ).onSuccess { translated ->
                _uiState.update { state ->
                    state.copy(
                        translatingChapterIndex = null,
                        novelDetail = state.novelDetail?.withTranslatedChapter(translated),
                        userMessage = appContext.getString(R.string.online_translate_success, chapterIndex)
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        translatingChapterIndex = null,
                        errorMessage = appContext.getString(
                            R.string.online_translate_failed,
                            appContext.getString(onlineNovelErrorRes(err, R.string.online_translate_request_failed))
                        )
                    )
                }
            }
        }
    }

    /**
     * Đổi mức giữ sẵn chương, tính từ chỗ đang đọc và đang nghe.
     *
     * @param amount Mức cần giữ, [OfflineAmount.Off] để tắt và xóa các chương đã giữ.
     */
    fun setOfflineAmount(amount: OfflineAmount) {
        val state = _uiState.value
        val detail = state.novelDetail ?: return
        viewModelScope.launch {
            try {
                offlineChapterKeeper.setAmount(detail, amount, state.lastReadChapterNumber ?: 1)
            } catch (_: IOException) {
                _uiState.update { it.copy(errorMessage = appContext.getString(R.string.offline_chapters_save_failed)) }
            }
        }
    }

    /**
     * Xóa các thông báo lỗi và thông báo trạng thái hiện tại.
     */
    fun clearMessages() {
        _uiState.update { it.copy(userMessage = null, errorMessage = null) }
    }
}
