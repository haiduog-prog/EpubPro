package com.epubpro.app

import android.content.Context
import android.net.Uri
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.Data
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.epubpro.core.bookconverter.BookConversionException
import com.epubpro.core.designsystem.R
import com.epubpro.core.reader.tts.TtsOpenBookContract
import com.epubpro.core.reader.tts.TtsOpenBookRequest
import com.epubpro.core.storage.BookFileTooLargeException
import com.epubpro.core.storage.OnlineComicProgressStore
import com.epubpro.core.storage.worker.LocalBookImportScheduler
import com.epubpro.core.storage.worker.LocalBookImportWorker
import com.epubpro.core.storage.worker.LocalImportRequest
import com.epubpro.domain.model.BookSourceFormat
import com.epubpro.domain.repository.BookRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Thông báo ngắn (Toast) mà [MainActivity] cần hiển thị cho người dùng.
 *
 * @property resId ID chuỗi trong `strings.xml`.
 * @property args Tham số định dạng cho chuỗi.
 * @property isLong `true` để hiển thị lâu hơn (dùng cho lỗi).
 */
data class MainIntentNotice(
    @StringRes val resId: Int,
    val args: List<Any> = emptyList(),
    val isLong: Boolean = false
)

/**
 * ViewModel nhận yêu cầu điều hướng từ Intent (widget, notification, app khác) và chuyển cho Compose.
 *
 * Việc nạp sách từ app ngoài chạy trong [viewModelScope] để không bị hủy khi xoay màn hình hay đổi
 * cấu hình, nên kết quả (mở sách vừa nạp hoặc báo lỗi) vẫn tới được người dùng.
 */
@HiltViewModel
class MainIntentViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val localBookImportScheduler: LocalBookImportScheduler,
    private val bookRepository: BookRepository
) : ViewModel() {
    private val requestChannel = Channel<TtsOpenBookRequest>(Channel.BUFFERED)
    private val libraryChannel = Channel<Unit>(Channel.BUFFERED)
    private val comicChannel = Channel<String>(Channel.BUFFERED)
    private val browserChannel = Channel<String>(Channel.BUFFERED)
    private val noticeChannel = Channel<MainIntentNotice>(Channel.BUFFERED)
    val openBookRequests: Flow<TtsOpenBookRequest> = requestChannel.receiveAsFlow()
    val openLibraryRequests: Flow<Unit> = libraryChannel.receiveAsFlow()
    val openComicRequests: Flow<String> = comicChannel.receiveAsFlow()
    val openBrowserRequests: Flow<String> = browserChannel.receiveAsFlow()

    /** Luồng thông báo một lần; Activity chỉ thu khi đang hiển thị nên thông báo không bị mất khi ở nền. */
    val notices: Flow<MainIntentNotice> = noticeChannel.receiveAsFlow()

    /**
     * Yêu cầu mở Reader cho một cuốn sách.
     *
     * @param request Thông tin sách, chương và cờ mở trình phát TTS.
     */
    fun dispatch(request: TtsOpenBookRequest) {
        requestChannel.trySend(request)
    }

    /** Yêu cầu quay về màn hình Kệ sách. */
    fun dispatchOpenLibrary() {
        libraryChannel.trySend(Unit)
    }

    /**
     * Yêu cầu mở Reader truyện tranh cho một cuốn CBZ (sau import từ app ngoài hoặc tự mở sách gần nhất).
     *
     * @param bookId ID sách trong thư viện.
     */
    fun dispatchOpenComic(bookId: String) {
        comicChannel.trySend(bookId)
    }

    /**
     * Mở một cuốn sách theo `bookId` (từ lối tắt màn hình chính), tiếp tục từ tiến độ đã lưu.
     *
     * Reader EPUB nhận [TtsOpenBookContract.NO_CHAPTER_OVERRIDE] nên tự khôi phục chương và trang;
     * truyện tranh (CBZ hoặc truyện online) đi qua kênh mở truyện tranh để chọn đúng Reader.
     * Sách đã bị xoá khỏi thư viện chỉ phát thông báo.
     *
     * @param bookId ID sách lấy từ Intent của lối tắt.
     */
    fun openBookEntry(bookId: String) {
        viewModelScope.launch {
            val book = try {
                bookRepository.getBookById(bookId)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
            when {
                book == null ->
                    noticeChannel.trySend(MainIntentNotice(R.string.book_entry_missing, isLong = true))
                book.sourceFormat == BookSourceFormat.CBZ ||
                    book.id.startsWith(OnlineComicProgressStore.COMIC_BOOK_ID_PREFIX) ->
                    dispatchOpenComic(book.id)
                else -> dispatch(
                    TtsOpenBookRequest(
                        bookId = book.id,
                        chapterIndex = TtsOpenBookContract.NO_CHAPTER_OVERRIDE,
                        openTtsPlayer = false
                    )
                )
            }
        }
    }

    /**
     * Yêu cầu mở trình duyệt tích hợp tại một URL được chia sẻ từ ứng dụng khác.
     *
     * @param url URL http(s) đã kiểm tra.
     */
    fun dispatchOpenBrowser(url: String) {
        browserChannel.trySend(url)
    }

    /**
     * Về Kệ sách, báo đã bắt đầu nạp, rồi lập lịch nạp file và chờ kết quả trong [viewModelScope].
     *
     * Khi nạp xong sẽ tự mở sách (hoặc truyện tranh CBZ); khi lỗi sẽ phát thông báo phù hợp.
     * URI chỉ được đọc trong `enqueue` (sao chép sang bộ nhớ app) trước khi quyền tạm thời hết hạn.
     *
     * @param uri URI file sách đã được [com.epubpro.app.intent.ExternalBookImportHandler] thẩm định.
     * @param displayName Tên hiển thị của file, hoặc null nếu không xác định được.
     */
    fun importExternalBook(uri: Uri, displayName: String?) {
        dispatchOpenLibrary()
        val bookTitle = displayName ?: appContext.getString(R.string.nav_library)
        noticeChannel.trySend(MainIntentNotice(R.string.import_external_started, listOf(bookTitle)))

        viewModelScope.launch {
            try {
                val workId = when (
                    val request = localBookImportScheduler.enqueue(uri, displayName, isReportedByCaller = true)
                ) {
                    is LocalImportRequest.Scheduled -> request.workId
                    is LocalImportRequest.AlreadyInLibrary -> {
                        noticeChannel.trySend(
                            MainIntentNotice(R.string.library_import_already_exists, listOf(request.book.title))
                        )
                        openBookEntry(request.book.id)
                        return@launch
                    }
                    LocalImportRequest.NeedsChoice -> return@launch
                }
                val workInfo = WorkManager.getInstance(appContext)
                    .getWorkInfoByIdFlow(workId)
                    .first { info ->
                        info?.state?.isFinished == true || info?.state == WorkInfo.State.RUNNING &&
                            info.progress.getString(LocalBookImportWorker.KEY_BOOK_ID) != null
                    }
                when (workInfo?.state) {
                    WorkInfo.State.SUCCEEDED -> openImportedBook(workInfo.outputData)
                    WorkInfo.State.RUNNING -> openImportedBook(workInfo.progress)
                    WorkInfo.State.FAILED -> {
                        val failure = workInfo.outputData
                            .getString(LocalBookImportWorker.KEY_ERROR_MESSAGE)
                            ?.takeIf { it.isNotBlank() }
                        noticeChannel.trySend(
                            if (failure != null) {
                                MainIntentNotice(
                                    R.string.library_import_book_failed_reason, listOf(bookTitle, failure), isLong = true
                                )
                            } else {
                                MainIntentNotice(R.string.library_import_failed, isLong = true)
                            }
                        )
                    }
                    else -> Unit
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                noticeChannel.trySend(importErrorNotice(error))
            }
        }
    }

    /**
     * Mở sách vừa nạp, ngay cả khi Worker còn đang lập chỉ mục tìm kiếm.
     *
     * @param data Dữ liệu đầu ra hoặc tiến độ của Worker, có ID và định dạng sách.
     */
    private fun openImportedBook(data: Data) {
        val bookId = data
            .getString(LocalBookImportWorker.KEY_BOOK_ID)
            ?.takeIf { it.isNotBlank() }
            ?: return
        val importedFormat = data.getString(LocalBookImportWorker.KEY_SOURCE_FORMAT)
        if (importedFormat == BookSourceFormat.CBZ.name) {
            dispatchOpenComic(bookId)
            return
        }
        dispatch(TtsOpenBookRequest(bookId = bookId, chapterIndex = 0, openTtsPlayer = false))
    }

    /**
     * Chuyển lỗi lập lịch nạp sách thành thông báo cho người dùng.
     *
     * @param error Lỗi ném ra khi sao chép hoặc lập lịch nạp file.
     * @return Thông báo tương ứng với loại lỗi.
     */
    private fun importErrorNotice(error: Exception): MainIntentNotice = when (error) {
        is BookFileTooLargeException ->
            MainIntentNotice(R.string.book_import_error_too_large, listOf(error.limitMiB), isLong = true)
        is BookConversionException ->
            MainIntentNotice(R.string.library_import_book_failed, isLong = true)
        else -> MainIntentNotice(R.string.library_import_failed, isLong = true)
    }
}
