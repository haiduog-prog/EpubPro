package com.epubpro.feature.library

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.epubpro.core.designsystem.R
import com.epubpro.core.bookconverter.BookConversionException
import com.epubpro.core.reader.engine.EpubEngine
import com.epubpro.core.reader.tts.TtsWidgetContract
import com.epubpro.core.storage.BookDetailsEditor
import com.epubpro.core.storage.BookFileTooLargeException
import com.epubpro.core.storage.ComicPreferencesStore
import com.epubpro.core.storage.ComicTranslationStore
import com.epubpro.core.storage.ConvertDictionaryStore
import com.epubpro.core.storage.DismissedSuggestionStore
import com.epubpro.core.storage.EditedBookStore
import com.epubpro.core.storage.EpubStorageManager
import com.epubpro.core.storage.LibraryPreferencesStore
import com.epubpro.core.storage.BookVoiceCastStore
import com.epubpro.core.storage.BookVoiceProfileStore
import com.epubpro.core.storage.ListeningHistoryStore
import com.epubpro.core.storage.MissedSentenceStore
import com.epubpro.core.storage.OfflineComicStore
import com.epubpro.core.storage.OnlineComicProgressStore
import com.epubpro.core.storage.WebNovelSourceStore
import com.epubpro.core.storage.ReaderPreferencesManager
import com.epubpro.core.storage.ReaderResumeSnapshotStore
import com.epubpro.core.storage.TtsPlaybackSnapshotStore
import com.epubpro.core.storage.TtsWidgetState
import com.epubpro.core.storage.TtsWidgetStateStore
import com.epubpro.core.storage.worker.EpubImportScheduler
import com.epubpro.core.storage.worker.EpubImportWorker
import com.epubpro.core.storage.worker.LocalBookImportScheduler
import com.epubpro.core.storage.worker.LocalBookImportWorker
import com.epubpro.core.storage.worker.LocalImportRequest
import com.epubpro.core.storage.worker.ScannedBookImportScheduler
import com.epubpro.core.storage.worker.ScannedBookImportWorker
import com.epubpro.core.storage.worker.ScannedBookTooManyPagesException
import com.epubpro.domain.model.Book
import com.epubpro.domain.model.BookPoint
import com.epubpro.domain.model.ChapterDescriptor
import com.epubpro.domain.model.ChapterNumberNormalizer
import com.epubpro.domain.model.ImportJobStatus
import com.epubpro.domain.model.LibrarySort
import com.epubpro.domain.model.ListeningPlace
import com.epubpro.domain.model.OnlineBookId
import com.epubpro.domain.model.ReadingProgress
import com.epubpro.domain.repository.BookBibleRepository
import com.epubpro.domain.repository.BookRepository
import com.epubpro.domain.repository.BookShortcutPublisher
import com.epubpro.domain.repository.ListeningPlaceRepository
import com.epubpro.domain.repository.PinShortcutResult
import com.epubpro.domain.repository.SearchRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.withContext

/**
 * Trạng thái giao diện biểu diễn một cuốn sách và tiến độ đọc tương ứng.
 *
 * @property book Đối tượng sách trong cơ sở dữ liệu.
 * @property currentChapter Vị trí chương hiện tại (1-indexed).
 * @property totalChapters Tổng số chương của cuốn sách.
 * @property progressPercentage Tỷ lệ hoàn thành đọc (0.0 -> 1.0).
 */
data class BookItemUiState(
    val book: Book,
    val currentChapter: Int = 0,
    val totalChapters: Int = 0,
    val progressPercentage: Float = 0f
)

/**
 * Bộ lọc danh mục sách trong thư viện theo tiến độ đọc.
 */
enum class LibraryFilter {
    ALL,
    READING,
    UNREAD,
    COMPLETED
}

/**
 * Nhóm tiến độ đọc của sách, dùng chung cho bộ lọc, số đếm và nhãn trên thẻ. Mỗi sách thuộc đúng một nhóm:
 * mở ở đầu chương 1 đã là đang đọc, còn vừa sang chương cuối thì chưa phải đọc xong.
 */
internal val BookItemUiState.readingStatus: LibraryFilter
    get() = when {
        progressPercentage >= 1f -> LibraryFilter.COMPLETED
        progressPercentage > 0f || currentChapter > 0 -> LibraryFilter.READING
        else -> LibraryFilter.UNREAD
    }

/**
 * Đổi chỗ nghe của sách đã tải sang phiên nghe online của cùng truyện.
 *
 * @param place Chỗ nghe theo chương của file EPUB.
 * @param novelId Mã truyện trên máy chủ.
 * @param chapters Các chương của file EPUB.
 * @return Chỗ nghe theo số chương trên máy chủ. Bản online chia đoạn khác nên chỉ giữ dấu vết câu.
 */
internal fun onlinePlaceOf(place: ListeningPlace, novelId: String, chapters: List<ChapterDescriptor>): ListeningPlace {
    val number = ChapterNumberNormalizer.toCanonicalChapterNumber(chapters, place.point.chapterIndex, novelId)
    return place.copy(
        bookId = OnlineBookId.of(novelId),
        point = BookPoint(number - 1, paragraphIndex = 0, sentenceKey = place.point.sentenceKey),
        sleepTimerStart = null
    )
}

/**
 * Ghép sách với tiến độ mới nhất của nó, dù là đọc hay nghe.
 *
 * @param book Sách trên kệ.
 * @param reading Chỗ đọc dở, `null` khi chưa đọc.
 * @param listening Chỗ nghe dở, `null` khi chưa nghe.
 * @return Mục hiển thị trên kệ.
 */
internal fun bookItemOf(book: Book, reading: ReadingProgress?, listening: ListeningPlace?): BookItemUiState {
    val latest = listening?.takeIf { it.updatedAt > (reading?.updatedAt ?: 0L) }
    val chapterIndex = latest?.point?.chapterIndex ?: reading?.chapterIndex
    val knownTotal = if (latest != null) latest.totalChapters else reading?.totalChapters ?: 0
    return BookItemUiState(
        book = book,
        currentChapter = chapterIndex?.plus(1) ?: 0,
        totalChapters = knownTotal.takeIf { it > 0 } ?: book.totalChapters,
        progressPercentage = latest?.bookProgress ?: reading?.progressPercentage ?: 0f
    )
}

/**
 * Trạng thái toàn diện của màn hình Thư Viện.
 *
 * @property books Danh sách sách sau khi lọc tìm kiếm và bộ lọc tiến độ.
 * @property totalBookCount Tổng số sách trong thư viện trước khi lọc.
 * @property readingBookCount Số lượng sách đang đọc dở.
 * @property unreadBookCount Số lượng sách chưa bắt đầu đọc.
 * @property completedBookCount Số lượng sách đã hoàn thành.
 * @property selectedFilter Bộ lọc đang được kích hoạt.
 * @property sort Thứ tự xếp sách.
 * @property isLoading Trạng thái tải dữ liệu ban đầu.
 * @property searchQuery Từ khóa tìm kiếm hiện tại.
 * @property uploadJobStatus Trạng thái tiến trình tải sách lên server chạy ngầm.
 * @property localImportJobStatus Trạng thái tiến trình nạp sách cục bộ chạy ngầm.
 */
data class LibraryUiState(
    val books: List<BookItemUiState> = emptyList(),
    val totalBookCount: Int = 0,
    val readingBookCount: Int = 0,
    val unreadBookCount: Int = 0,
    val completedBookCount: Int = 0,
    val selectedFilter: LibraryFilter = LibraryFilter.ALL,
    val sort: LibrarySort = LibrarySort.RECENTLY_READ,
    val isLoading: Boolean = false,
    val searchQuery: String = "",
    val uploadJobStatus: ImportJobStatus? = null,
    val localImportJobStatus: ImportJobStatus? = null
)

/**
 * Mô tả broadcast thay đổi trạng thái widget trước khi chuyển thành Android Intent.
 *
 * @property action Action nội bộ của broadcast.
 * @property packageName Package đích nhận broadcast.
 */
internal data class TtsWidgetStateChangedRequest(
    val action: String,
    val packageName: String
)

/**
 * Tạo contract broadcast cập nhật widget theo package của ứng dụng.
 *
 * @param packageName Package ứng dụng nhận broadcast.
 * @return Contract gồm action và package đích.
 */
internal fun createTtsWidgetStateChangedRequest(
    packageName: String
): TtsWidgetStateChangedRequest = TtsWidgetStateChangedRequest(
    action = TtsWidgetContract.ACTION_STATE_CHANGED,
    packageName = packageName
)

/**
 * Phát tín hiệu nội bộ để các widget TTS đọc lại trạng thái đã được lưu.
 *
 * @param context Context ứng dụng dùng để gửi broadcast giới hạn trong chính package.
 */
internal fun broadcastTtsWidgetStateChanged(context: Context) {
    val request = createTtsWidgetStateChangedRequest(context.packageName)
    context.sendBroadcast(
        Intent(request.action).setPackage(request.packageName)
    )
}

/**
 * ViewModel quản lý danh sách sách trong thư viện, tìm kiếm, nhập file EPUB nội bộ
 * và điều phối tác vụ tải sách lên server chạy ngầm qua [WorkManager].
 */
@HiltViewModel
class LibraryViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val bookRepository: BookRepository,
    private val searchRepository: SearchRepository,
    private val storageManager: EpubStorageManager,
    private val epubEngine: EpubEngine,
    private val epubImportScheduler: EpubImportScheduler,
    private val localBookImportScheduler: LocalBookImportScheduler,
    private val scannedBookImportScheduler: ScannedBookImportScheduler,
    private val snapshotStore: ReaderResumeSnapshotStore,
    private val ttsPlaybackSnapshotStore: TtsPlaybackSnapshotStore,
    private val ttsWidgetStateStore: TtsWidgetStateStore,
    private val bookBibleRepository: BookBibleRepository,
    private val comicPreferencesStore: ComicPreferencesStore,
    private val convertDictionaryStore: ConvertDictionaryStore,
    private val listeningHistoryStore: ListeningHistoryStore,
    private val missedSentenceStore: MissedSentenceStore,
    private val listeningPlaces: ListeningPlaceRepository,
    private val bookVoiceCastStore: BookVoiceCastStore,
    private val bookVoiceProfileStore: BookVoiceProfileStore,
    private val readerPreferences: ReaderPreferencesManager,
    private val dismissedSuggestionStore: DismissedSuggestionStore,
    private val comicTranslationStore: ComicTranslationStore,
    private val webNovelSourceStore: WebNovelSourceStore,
    private val onlineComicProgressStore: OnlineComicProgressStore,
    private val offlineComicStore: OfflineComicStore,
    private val bookShortcutPublisher: BookShortcutPublisher,
    private val libraryPreferences: LibraryPreferencesStore,
    private val bookDetailsEditor: BookDetailsEditor,
    private val editedBookStore: EditedBookStore
) : ViewModel() {

    val pendingLocalImports = localBookImportScheduler.pendingImports

    /**
     * Áp dụng lựa chọn cho yêu cầu import đang chờ.
     *
     * @param sourcePath Khóa yêu cầu import.
     * @param replacementBookId ID truyện cần cập nhật hoặc null để tạo bản mới.
     */
    fun resolveLocalImport(sourcePath: String, replacementBookId: String?) {
        viewModelScope.launch {
            try {
                localBookImportScheduler.resolve(sourcePath, replacementBookId)
                    ?.let { applyLocalImportUpdate(localImportTracker.track(it)) }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                _events.send(UserMessage(R.string.library_import_failed))
            }
        }
    }

    /**
     * Hủy lựa chọn trùng ID và dọn file chưa nhập vào thư viện.
     *
     * @param sourcePath Khóa yêu cầu cần hủy.
     */
    fun dismissPendingLocalImport(sourcePath: String) {
        viewModelScope.launch { localBookImportScheduler.dismiss(sourcePath) }
    }

    private val _searchQuery = MutableStateFlow("")
    private val _selectedFilter = MutableStateFlow(LibraryFilter.ALL)

    /** Sách đang xóa dở. Truyện dài mất khoảng một giây mỗi cuốn nên giấu khỏi kệ ngay khi người dùng đồng ý. */
    private val deletingBookIds = MutableStateFlow(emptySet<String>())
    private val _events = Channel<UserMessage>(capacity = Channel.BUFFERED)
    val events = _events.receiveAsFlow()
    private val _uploadJobState = MutableStateFlow<ImportJobStatus?>(null)
    private val _pendingScanPages = MutableStateFlow<List<Uri>>(emptyList())

    /** Ảnh trang sách vừa quét/chọn, đang chờ người dùng nhập tên sách; rỗng khi không có. */
    val pendingScanPages: StateFlow<List<Uri>> = _pendingScanPages.asStateFlow()
    private val _localImportJobState = MutableStateFlow<ImportJobStatus?>(null)
    private var isDialogDismissedByUser = false
    private var hasActiveUploadSession = false
    private var isLocalDialogDismissedByUser = false
    private val localImportTracker = LocalImportTracker()

    init {
        observeImportWorkerProgress()
        observeLocalImportWorkerProgress()
        ensureMissingCoversExtracted()
    }

    /**
     * Cập nhật bộ lọc tiến độ đọc hiện tại của thư viện.
     *
     * @param filter Bộ lọc mới được chọn.
     */
    fun onFilterSelected(filter: LibraryFilter) {
        _selectedFilter.value = filter
    }

    /**
     * Đổi thứ tự xếp sách trên kệ và nhớ cho lần sau.
     *
     * @param sort Thứ tự mới.
     */
    fun onSortSelected(sort: LibrarySort) = libraryPreferences.setSort(sort)

    /**
     * Tự động quét và trích xuất ảnh bìa chạy nền cho những cuốn sách cũ trong thư viện chưa có coverPath.
     */
    private fun ensureMissingCoversExtracted() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                bookRepository.getAllBooks().first().forEach { book ->
                    // Bìa truyện tranh được tạo lúc import; EpubEngine không đọc được archive CBZ.
                    if (book.coverPath.isNullOrBlank() && book.filePath.isNotBlank() && !book.sourceFormat.isComic) {
                        val file = java.io.File(book.filePath)
                        if (file.isFile) {
                            val extractedCover = epubEngine.extractCoverImage(file)
                            if (!extractedCover.isNullOrBlank()) {
                                bookRepository.updateCoverPathIfMissing(
                                    id = book.id,
                                    filePath = book.filePath,
                                    coverPath = extractedCover
                                )
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Background scan không làm gián đoạn luồng chính
            }
        }
    }

    /** Sách đã xếp, đi kèm đúng thứ tự đã dùng để màn hình biết khi nào danh sách vừa được xếp lại. */
    private val sortedShelf = combine(
        bookRepository.getAllBooks(),
        bookRepository.getAllReadingProgress(),
        listeningPlaces.observeAll(),
        libraryPreferences.sort,
        deletingBookIds
    ) { books, progressList, listeningList, sort, deletingIds ->
        val progressMap = progressList.associateBy { it.bookId }
        val listeningMap = listeningList.associateBy { it.bookId }
        sort to books.filterNot { it.id in deletingIds }
            .map { bookItemOf(it, progressMap[it.id], listeningMap[it.id]) }
            .sortedForShelf(sort)
    }

    val uiState: StateFlow<LibraryUiState> = combine(
        sortedShelf,
        _searchQuery,
        _selectedFilter,
        _uploadJobState,
        _localImportJobState
    ) { (sort, items), query, filter, uploadStatus, localImportStatus ->
        val totalCount = items.size
        val statusCounts = items.groupingBy { it.readingStatus }.eachCount()

        val queryFiltered = items.matching(query)

        val finalFiltered = if (filter == LibraryFilter.ALL) queryFiltered else {
            queryFiltered.filter { it.readingStatus == filter }
        }

        LibraryUiState(
            books = finalFiltered,
            totalBookCount = totalCount,
            readingBookCount = statusCounts[LibraryFilter.READING] ?: 0,
            unreadBookCount = statusCounts[LibraryFilter.UNREAD] ?: 0,
            completedBookCount = statusCounts[LibraryFilter.COMPLETED] ?: 0,
            selectedFilter = filter,
            sort = sort,
            isLoading = false,
            searchQuery = query,
            uploadJobStatus = uploadStatus,
            localImportJobStatus = localImportStatus
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), LibraryUiState(isLoading = true, sort = libraryPreferences.sort.value))

    /**
     * Lắng nghe trạng thái và tiến độ từ [EpubImportWorker] để đồng bộ lên UI khi màn hình đang mở.
     */
    private fun observeImportWorkerProgress() {
        viewModelScope.launch {
            WorkManager.getInstance(context)
                .getWorkInfosForUniqueWorkFlow(EpubImportWorker.UNIQUE_WORK_NAME)
                .collect { workInfos ->
                    val activeWork = workInfos.firstOrNull { !it.state.isFinished }
                        ?: workInfos.firstOrNull()
                    if (activeWork != null) {
                        if (!activeWork.state.isFinished) {
                            hasActiveUploadSession = true
                        }
                        when (activeWork.state) {
                            WorkInfo.State.RUNNING -> {
                                val progress = activeWork.progress.getInt(EpubImportWorker.KEY_PROGRESS, 0)
                                val currentStep = activeWork.progress.getString(EpubImportWorker.KEY_CURRENT_STEP)
                                val title = activeWork.progress.getString(EpubImportWorker.KEY_TITLE)
                                val novelId = activeWork.progress.getString(EpubImportWorker.KEY_NOVEL_ID)
                                val status = activeWork.progress.getString(EpubImportWorker.KEY_STATUS) ?: "processing"
                                val error = activeWork.progress.getString(EpubImportWorker.KEY_ERROR_MESSAGE)

                                if (!isDialogDismissedByUser) {
                                    _uploadJobState.value = ImportJobStatus(
                                        jobId = "",
                                        novelId = novelId,
                                        title = title,
                                        status = status,
                                        currentStep = currentStep,
                                        currentChapter = 0,
                                        totalChapters = 0,
                                        progressPercentage = progress,
                                        errorMessage = error,
                                        createdAt = null,
                                        completedAt = null
                                    )
                                }
                            }
                            WorkInfo.State.SUCCEEDED -> {
                                val shouldNotify = hasActiveUploadSession
                                hasActiveUploadSession = false
                                isDialogDismissedByUser = false
                                val title = activeWork.outputData.getString(EpubImportWorker.KEY_TITLE) ?: ""
                                if (shouldNotify && title.isNotBlank()) {
                                    _events.send(
                                        UserMessage(
                                            textRes = R.string.epub_import_notification_success,
                                            formatArgs = listOf(title)
                                        )
                                    )
                                }
                                _uploadJobState.value = null
                            }
                            WorkInfo.State.FAILED -> {
                                val shouldNotify = hasActiveUploadSession
                                hasActiveUploadSession = false
                                isDialogDismissedByUser = false
                                val error = activeWork.outputData.getString(EpubImportWorker.KEY_ERROR_MESSAGE)
                                if (shouldNotify && !error.isNullOrBlank()) {
                                    _events.send(
                                        UserMessage(
                                            textRes = R.string.epub_import_notification_failed,
                                            formatArgs = listOf(error)
                                        )
                                    )
                                }
                                _uploadJobState.value = null
                            }
                            WorkInfo.State.CANCELLED -> {
                                hasActiveUploadSession = false
                                isDialogDismissedByUser = false
                                _uploadJobState.value = null
                            }
                            else -> {
                                // ENQUEUED / BLOCKED: Giữ trạng thái hiện tại hoặc đợi RUNNING
                            }
                        }
                    }
                }
        }
    }

    /** Lắng nghe tiến độ chuyển đổi file local từ [LocalBookImportWorker]. */
    private fun observeLocalImportWorkerProgress() {
        viewModelScope.launch {
            WorkManager.getInstance(context)
                .getWorkInfosByTagFlow(LocalBookImportWorker.TAG)
                .collect { workInfos -> applyLocalImportUpdate(localImportTracker.onWorkInfos(workInfos)) }
        }
    }

    /**
     * Cập nhật dialog và thông báo theo thay đổi của các tác vụ nhập sách.
     *
     * @param update Tác vụ đang chạy và các tác vụ vừa kết thúc.
     */
    private suspend fun applyLocalImportUpdate(update: LocalImportUpdate) {
        val active = update.active
        if (active != null) {
            if (!isLocalDialogDismissedByUser) {
                _localImportJobState.value = ImportJobStatus(
                    jobId = active.id.toString(),
                    novelId = null,
                    title = active.progress.getString(LocalBookImportWorker.KEY_TITLE),
                    status = "processing",
                    currentStep = active.progress.getString(LocalBookImportWorker.KEY_CURRENT_STEP),
                    currentChapter = 0,
                    totalChapters = 0,
                    progressPercentage = active.progress.getInt(LocalBookImportWorker.KEY_PROGRESS, 0),
                    errorMessage = null,
                    createdAt = null,
                    completedAt = null
                )
            }
        } else if (update.finished.isNotEmpty()) {
            isLocalDialogDismissedByUser = false
            _localImportJobState.value = null
        }
        update.finished.filterNot { LocalBookImportWorker.TAG_REPORTED_BY_CALLER in it.tags }.forEach { work ->
            when (work.state) {
                WorkInfo.State.SUCCEEDED -> {
                    val title = work.outputData.getString(LocalBookImportWorker.KEY_TITLE).orEmpty()
                    if (title.isNotBlank()) _events.send(UserMessage(R.string.library_import_success, listOf(title)))
                }
                WorkInfo.State.FAILED -> {
                    val reason = work.outputData.getString(LocalBookImportWorker.KEY_ERROR_MESSAGE)
                    val name = work.outputData.getString(LocalBookImportWorker.KEY_ORIGINAL_NAME)
                    _events.send(
                        when {
                            // Sách quét báo lý do cụ thể (không có chữ, model OCR chưa sẵn sàng...).
                            reason != null && ScannedBookImportWorker::class.java.name in work.tags ->
                                UserMessage(R.string.scan_book_failed, listOf(reason))
                            reason != null && name != null ->
                                UserMessage(R.string.library_import_book_failed_reason, listOf(name, reason))
                            else -> UserMessage(R.string.library_import_book_failed)
                        }
                    )
                }
                else -> Unit
            }
        }
    }

    /**
     * Cập nhật từ khóa tìm kiếm sách trong thư viện.
     *
     * @param query Từ khóa người dùng nhập vào ô tìm kiếm.
     */
    fun onSearchQueryChanged(query: String) {
        _searchQuery.value = query
    }

    /**
     * Nạp file sách từ thiết bị hoặc cloud provider vào thư viện sách cục bộ.
     *
     * @param uri URI nguồn của file sách được chọn từ Storage Access Framework.
     * @param originalName Tên gốc của file; null để đọc metadata trên dispatcher I/O.
     */
    fun importBook(uri: Uri, originalName: String?) {
        viewModelScope.launch {
            try {
                isLocalDialogDismissedByUser = false
                _localImportJobState.value = ImportJobStatus(
                    jobId = "",
                    novelId = null,
                    title = originalName,
                    status = "pending",
                    currentStep = context.getString(R.string.book_conversion_notification_starting),
                    currentChapter = 0,
                    totalChapters = 0,
                    progressPercentage = 0,
                    errorMessage = null,
                    createdAt = null,
                    completedAt = null
                )
                val displayName = originalName ?: withContext(Dispatchers.IO) {
                    context.contentResolver.query(
                        uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
                    )?.use { cursor ->
                        val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (cursor.moveToFirst() && nameIndex >= 0) cursor.getString(nameIndex) else null
                    }
                }
                when (val request = localBookImportScheduler.enqueue(uri, displayName)) {
                    is LocalImportRequest.Scheduled ->
                        applyLocalImportUpdate(localImportTracker.track(request.workId))
                    is LocalImportRequest.AlreadyInLibrary -> {
                        _localImportJobState.value = null
                        _events.send(UserMessage(R.string.library_import_already_exists, listOf(request.book.title)))
                    }
                    LocalImportRequest.NeedsChoice -> _localImportJobState.value = null
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: BookFileTooLargeException) {
                _localImportJobState.value = null
                _events.send(UserMessage(R.string.book_import_error_too_large, listOf(error.limitMiB)))
            } catch (_: BookConversionException) {
                _localImportJobState.value = null
                _events.send(UserMessage(R.string.library_import_book_failed))
            } catch (_: Exception) {
                _localImportJobState.value = null
                _events.send(UserMessage(R.string.library_import_failed))
            }
        }
    }

    /**
     * Ghi nhận ảnh các trang sách giấy vừa quét hoặc chọn để hỏi tên sách trước khi OCR.
     *
     * @param pageUris URI ảnh trang theo thứ tự; danh sách rỗng (người dùng hủy) bị bỏ qua.
     */
    fun onScannedPagesSelected(pageUris: List<Uri>) {
        if (pageUris.isNotEmpty()) _pendingScanPages.value = pageUris
    }

    /** Bỏ các trang đang chờ khi người dùng hủy hộp thoại thông tin sách. */
    fun dismissScannedPages() {
        _pendingScanPages.value = emptyList()
    }

    /**
     * Lập lịch OCR các trang đang chờ thành EPUB; tiến độ hiển thị qua widget import local.
     *
     * @param title Tên sách.
     * @param author Tác giả, có thể rỗng.
     */
    fun importScannedBook(title: String, author: String) {
        val pages = _pendingScanPages.value
        if (pages.isEmpty() || title.isBlank()) return
        _pendingScanPages.value = emptyList()
        viewModelScope.launch {
            try {
                isLocalDialogDismissedByUser = false
                _localImportJobState.value = ImportJobStatus(
                    jobId = "",
                    novelId = null,
                    title = title.trim(),
                    status = "pending",
                    currentStep = context.getString(R.string.book_conversion_notification_starting),
                    currentChapter = 0,
                    totalChapters = 0,
                    progressPercentage = 0,
                    errorMessage = null,
                    createdAt = null,
                    completedAt = null
                )
                val workId = scannedBookImportScheduler.enqueue(pages, title, author)
                applyLocalImportUpdate(localImportTracker.track(workId))
            } catch (error: CancellationException) {
                throw error
            } catch (error: ScannedBookTooManyPagesException) {
                _localImportJobState.value = null
                _events.send(UserMessage(R.string.scan_book_error_too_many_pages, listOf(error.maxPages)))
            } catch (_: Exception) {
                _localImportJobState.value = null
                _events.send(UserMessage(R.string.library_import_failed))
            }
        }
    }

    /** Báo lỗi khi máy không mở được trình quét tài liệu của Google Play services. */
    fun reportScannerUnavailable() {
        viewModelScope.launch { _events.send(UserMessage(R.string.scan_book_scanner_unavailable)) }
    }

    /**
     * Tương thích với caller cũ trước khi luồng local hỗ trợ nhiều định dạng.
     *
     * @param uri URI file được chọn.
     * @param originalName Tên file gốc.
     */
    fun importEpub(uri: Uri, originalName: String?) = importBook(uri, originalName)

    /**
     * Lập lịch tải file sách lên máy chủ backend thông qua [WorkManager] và [EpubImportWorker].
     * Tác vụ sẽ tự động hiển thị Notification cập nhật tiến trình và tiếp tục chạy ngay cả khi tắt ứng dụng.
     *
     * @param uri URI của file sách trên thiết bị.
     * @param originalName Tên hiển thị ban đầu của file.
     */
    fun uploadEpubToServer(uri: Uri, originalName: String?, contentType: String? = null) {
        viewModelScope.launch {
            try {
                isDialogDismissedByUser = false
                // Hiển thị trạng thái khởi tạo ảo trên UI
                _uploadJobState.value = ImportJobStatus(
                    jobId = "",
                    novelId = null,
                    title = originalName,
                    status = "pending",
                    currentStep = context.getString(R.string.epub_import_notification_starting),
                    currentChapter = 0,
                    totalChapters = 0,
                    progressPercentage = 0,
                    errorMessage = null,
                    createdAt = null,
                    completedAt = null
                )

                val enqueued = epubImportScheduler.enqueue(
                    uri = uri,
                    originalName = originalName,
                    isTranslated = true,
                    autoScanCharacters = true,
                    contentType = contentType
                )
                if (enqueued) {
                    hasActiveUploadSession = true
                    _events.send(UserMessage(R.string.upload_started_background))
                } else {
                    hasActiveUploadSession = false
                    _events.send(UserMessage(R.string.upload_already_running))
                    _uploadJobState.value = null
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: BookFileTooLargeException) {
                hasActiveUploadSession = false
                _events.send(UserMessage(R.string.book_import_error_too_large, listOf(error.limitMiB)))
                _uploadJobState.value = null
            } catch (_: Exception) {
                hasActiveUploadSession = false
                _events.send(UserMessage(R.string.upload_prepare_failed))
                _uploadJobState.value = null
            }
        }
    }

    /**
     * Tải trực tiếp một cuốn sách EPUB đã có sẵn trong thư viện cục bộ lên máy chủ VPS.
     *
     * Sau khi server xử lý xong, [EpubImportWorker] sẽ tự gắn `onlineNovelId` ngược vào bản ghi sách
     * trong Room và đẩy tiến độ đọc hiện tại lên backend.
     *
     * @param bookId Mã định danh cuốn sách trong thư viện cục bộ.
     * @param isTranslated `true` nếu sách đã dịch tiếng Việt, `false` nếu là bản gốc chưa dịch.
     */
    fun uploadLibraryBookToServer(bookId: String, isTranslated: Boolean = true) {
        viewModelScope.launch {
            try {
                val book = bookRepository.getBookById(bookId)
                if (book == null) {
                    _events.send(UserMessage(R.string.upload_prepare_failed))
                    return@launch
                }
                if (book.sourceFormat.isComic) {
                    _events.send(UserMessage(R.string.library_upload_comic_unsupported))
                    return@launch
                }
                val sourceFile = storageManager.getBookFile(book.filePath)
                if (!sourceFile.isFile) {
                    _events.send(UserMessage(R.string.upload_prepare_failed))
                    return@launch
                }

                isDialogDismissedByUser = false
                val displayFileName = "${book.title.trim().ifEmpty { "book" }}.epub"
                _uploadJobState.value = ImportJobStatus(
                    jobId = "",
                    novelId = book.onlineNovelId,
                    title = book.title,
                    status = "pending",
                    currentStep = context.getString(R.string.epub_import_notification_starting),
                    currentChapter = 0,
                    totalChapters = book.totalChapters,
                    progressPercentage = 0,
                    errorMessage = null,
                    createdAt = null,
                    completedAt = null
                )

                val enqueued = epubImportScheduler.enqueueLocalBook(
                    sourceFile = sourceFile,
                    localBookId = book.id,
                    originalName = displayFileName,
                    isTranslated = isTranslated,
                    autoScanCharacters = true,
                    novelId = book.onlineNovelId
                )
                if (enqueued) {
                    hasActiveUploadSession = true
                    _events.send(UserMessage(R.string.upload_started_background))
                } else {
                    hasActiveUploadSession = false
                    _events.send(UserMessage(R.string.upload_already_running))
                    _uploadJobState.value = null
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: BookFileTooLargeException) {
                hasActiveUploadSession = false
                _events.send(UserMessage(R.string.book_import_error_too_large, listOf(error.limitMiB)))
                _uploadJobState.value = null
            } catch (_: Exception) {
                hasActiveUploadSession = false
                _events.send(UserMessage(R.string.upload_prepare_failed))
                _uploadJobState.value = null
            }
        }
    }

    /**
     * Ẩn hộp thoại tiến trình trên giao diện mà không làm hủy tác vụ Worker đang chạy ngầm.
     */
    fun dismissUploadDialog() {
        isDialogDismissedByUser = true
        _uploadJobState.value = null
    }

    /** Ẩn dialog chuyển đổi local nhưng giữ Worker tiếp tục chạy nền. */
    fun dismissLocalImportDialog() {
        isLocalDialogDismissedByUser = true
        _localImportJobState.value = null
    }

    /** Hủy các tác vụ chuyển đổi local đang chờ hoặc đang chạy. */
    fun cancelLocalImportWork() {
        localImportTracker.clear()
        isLocalDialogDismissedByUser = false
        WorkManager.getInstance(context).cancelAllWorkByTag(LocalBookImportWorker.TAG)
        _localImportJobState.value = null
    }

    /**
     * Hủy bỏ hoàn toàn tác vụ nạp truyện đang chạy ngầm trong [WorkManager].
     */
    fun cancelUploadWork() {
        hasActiveUploadSession = false
        isDialogDismissedByUser = false
        WorkManager.getInstance(context).cancelUniqueWork(EpubImportWorker.UNIQUE_WORK_NAME)
        _uploadJobState.value = null
    }

    /**
     * Xóa lần lượt các sách khỏi thư viện. Sách biến khỏi kệ ngay; cuốn nào lỗi thì hiện lại kèm thông báo và
     * các cuốn còn lại vẫn được xóa tiếp.
     *
     * @param items Trạng thái UI của các sách cần xóa.
     */
    fun deleteBooks(items: List<BookItemUiState>) {
        deletingBookIds.update { ids -> ids + items.map { it.book.id } }
        viewModelScope.launch {
            items.forEach { item ->
                try {
                    withContext(Dispatchers.IO) { deleteBookData(item.book) }
                    // Chờ database phát danh sách mới, nếu không cuốn vừa xóa nháy lại trên kệ. Phải thôi giấu vì
                    // truyện online tải lại sau khi xóa vẫn dùng mã cũ.
                    bookRepository.getAllBooks().first()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    _events.send(UserMessage(R.string.library_delete_failed, listOf(item.book.title)))
                } finally {
                    deletingBookIds.update { it - item.book.id }
                }
            }
        }
    }

    /**
     * Xóa một cuốn sách và dọn toàn bộ dữ liệu phụ thuộc của sách.
     *
     * Luồng này xóa cache EPUB, resume snapshot, TTS snapshot/widget state, AI cache,
     * Book Bible data và bản ghi sách trong database. Nếu sách đang là snapshot TTS hiện tại,
     * broadcast nội bộ sẽ được gửi để các widget cập nhật ngay lập tức.
     *
     * @param book Sách cần xóa.
     */
    private suspend fun deleteBookData(book: Book) {
        if (ttsPlaybackSnapshotStore.getSnapshot()?.bookId == book.id) {
            ttsPlaybackSnapshotStore.clearSnapshot()
            ttsWidgetStateStore.saveState(TtsWidgetState())
            broadcastTtsWidgetStateChanged(context)
        }
        keepListeningForOnline(book)
        epubEngine.deleteBookCache(book.filePath)
        snapshotStore.deleteSnapshot(book.id)
        storageManager.deleteBookFile(book.filePath)
        storageManager.deleteCoverFile(book.coverPath)
        storageManager.deleteAiBookCache(book.id)
        bookBibleRepository.deleteDataForBook(book.id)
        comicPreferencesStore.clear(book.id)
        listeningHistoryStore.clear(book.id)
        missedSentenceStore.clear(book.id)
        listeningPlaces.delete(book.id)
        dismissedSuggestionStore.clear(book.id)
        comicTranslationStore.clearBook(book.id)
        // Các bản EPUB cũ còn sót từ những lần nối chương truyện web hoặc nhập đè.
        webNovelSourceStore.purgeRetiredFiles(book.id, null) { path ->
            epubEngine.deleteBookCache(path)
            storageManager.deleteBookFile(path)
            !File(path).exists()
        }
        webNovelSourceStore.clear(book.id)
        editedBookStore.clear(book.id)
        offlineComicStore.clear(book.id)
        if (book.id.startsWith(OnlineComicProgressStore.COMIC_BOOK_ID_PREFIX)) {
            val comicKey = book.id.removePrefix(OnlineComicProgressStore.COMIC_BOOK_ID_PREFIX)
            onlineComicProgressStore.clearComicKey(comicKey)
        }
        bookRepository.deleteBook(book.id)
        // Xóa sau khi sách đã rời kệ, kẻo đồng bộ chen giữa hiểu là người dùng bỏ dữ liệu này và xóa cả ở máy khác.
        convertDictionaryStore.clearBook(book.id)
        readerPreferences.updateFilterPreferences { it.withoutBook(book.id) }
        bookVoiceCastStore.clear(book.id)
        bookVoiceProfileStore.remove(book.id)
    }

    /**
     * Chép chỗ nghe, giọng riêng và nhân vật của sách sang phiên nghe online của cùng truyện, để xóa bản tải về không
     * làm mất khi nghe online, và đồng bộ không gửi chỗ nghe online cũ hơn đè lên máy khác.
     *
     * @param book Sách sắp xóa, file còn trên máy.
     */
    private suspend fun keepListeningForOnline(book: Book) {
        val novelId = book.onlineNovelId?.takeIf { it.isNotBlank() } ?: return
        val onlineId = OnlineBookId.of(novelId)
        val place = listeningPlaces.get(book.id)
        if (place != null && place.updatedAt > (listeningPlaces.get(onlineId)?.updatedAt ?: 0L)) {
            try {
                val chapters = epubEngine.extractChapterHeaders(storageManager.getBookFile(book.filePath))
                    .map { ChapterDescriptor(it.index, it.title, it.entryName, it.countsAsServerChapter) }
                if (chapters.isNotEmpty()) listeningPlaces.save(onlinePlaceOf(place, novelId, chapters))
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // File hỏng thì bỏ chỗ nghe online cũ; lần đồng bộ sau lấy lại từ máy chủ.
                listeningPlaces.delete(onlineId)
            }
        }
        val profile = bookVoiceProfileStore.profiles.value[book.id]
        if (profile != null) bookVoiceProfileStore.put(onlineId, profile) else bookVoiceProfileStore.remove(onlineId)
        val cast = bookVoiceCastStore.read(book.id)
        try {
            if (cast.isNotEmpty()) bookVoiceCastStore.write(onlineId, cast)
        } catch (_: IOException) {
            // Hết dung lượng thì vẫn phải xóa được sách.
        }
    }

    /**
     * Lưu tên sách, tác giả và ảnh bìa người dùng vừa sửa.
     *
     * @param bookId Mã sách.
     * @param title Tên sách mới, không rỗng.
     * @param author Tác giả mới, rỗng nếu không rõ.
     * @param coverUri Ảnh bìa mới, `null` để giữ bìa đang có.
     */
    fun updateBookDetails(bookId: String, title: String, author: String, coverUri: Uri?) {
        viewModelScope.launch {
            try {
                val book = bookDetailsEditor.update(bookId, title, author, coverUri) ?: return@launch
                if (ttsPlaybackSnapshotStore.getSnapshot()?.bookId == bookId) {
                    ttsWidgetStateStore.saveState(
                        ttsWidgetStateStore.getState().copy(bookTitle = book.title, coverPath = book.coverPath)
                    )
                    broadcastTtsWidgetStateChanged(context)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                _events.send(UserMessage(R.string.library_edit_details_failed))
            }
        }
    }

    /**
     * Sao chép file sách từ bộ nhớ riêng của app ra vị trí người dùng chọn qua trình chọn nơi lưu
     * của hệ thống (Download, Google Drive...). Nếu ghi lỗi giữa chừng thì xóa file dở dang.
     *
     * @param bookId ID sách cần xuất.
     * @param uri Document URI do trình chọn nơi lưu trả về.
     */
    fun exportBook(bookId: String, uri: Uri) {
        viewModelScope.launch {
            val book = bookRepository.getBookById(bookId) ?: return@launch
            try {
                withContext(Dispatchers.IO) {
                    val source = storageManager.getBookFile(book.filePath)
                    check(bookExportFormat(book.filePath) != null && source.isFile)
                    try {
                        val output = checkNotNull(context.contentResolver.openOutputStream(uri))
                        output.use { target -> source.inputStream().use { it.copyTo(target) } }
                    } catch (error: Exception) {
                        runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
                        throw error
                    }
                }
                _events.send(UserMessage(R.string.library_export_success, listOf(book.title)))
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                _events.send(UserMessage(R.string.library_export_failed, listOf(book.title)))
            }
        }
    }

    /**
     * Báo lỗi khi máy không có ứng dụng nào nhận yêu cầu chọn nơi lưu file.
     *
     * @param title Tên sách đang xuất.
     */
    fun reportExportUnavailable(title: String) {
        viewModelScope.launch { _events.send(UserMessage(R.string.library_export_failed, listOf(title))) }
    }

    /**
     * Yêu cầu launcher ghim lối tắt mở thẳng cuốn sách ra màn hình chính.
     *
     * Khi thành công, launcher tự hiện hộp thoại xác nhận nên không cần thông báo thêm;
     * chỉ báo khi launcher không hỗ trợ hoặc hệ thống từ chối.
     *
     * @param book Cuốn sách cần tạo lối tắt.
     */
    fun addHomeScreenShortcut(book: Book) {
        viewModelScope.launch {
            when (bookShortcutPublisher.requestPin(book)) {
                PinShortcutResult.REQUESTED -> Unit
                PinShortcutResult.UNSUPPORTED ->
                    _events.send(UserMessage(R.string.book_shortcut_unsupported))
                PinShortcutResult.FAILED ->
                    _events.send(UserMessage(R.string.book_shortcut_failed, listOf(book.title)))
            }
        }
    }
}
