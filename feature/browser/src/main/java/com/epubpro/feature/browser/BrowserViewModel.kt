package com.epubpro.feature.browser

import android.os.Bundle
import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.epubpro.core.designsystem.R
import com.epubpro.core.storage.EbookSiteStore
import com.epubpro.core.storage.SavedWebChapter
import com.epubpro.core.storage.WebNovelLibrary
import com.epubpro.core.storage.WebNovelPreferencesStore
import com.epubpro.core.storage.WebNovelSearchRepository
import com.epubpro.core.storage.VisibleWebChapterSaver
import com.epubpro.core.storage.VisibleChapterResult
import com.epubpro.core.storage.worker.EbookDownloadScheduler
import com.epubpro.core.storage.worker.EbookDownloadState
import com.epubpro.core.storage.worker.WebNovelDownloadScheduler
import com.epubpro.core.storage.worker.WebNovelDownloadState
import java.util.UUID
import com.epubpro.core.webnovel.ArticleExtractor
import com.epubpro.core.webnovel.EbookFileName
import com.epubpro.core.webnovel.EbookLinkDetector
import com.epubpro.core.webnovel.WebArticle
import com.epubpro.core.webnovel.WebNovelPage
import com.epubpro.core.webnovel.WebNovelPageDetector
import com.epubpro.core.webnovel.WebNovelUrls
import com.epubpro.core.webnovel.WebSearchForm
import com.epubpro.core.webnovel.NovelChapterLink
import com.epubpro.core.webnovel.NovelLandingDetector
import com.epubpro.domain.model.Book
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Trạng thái trình duyệt.
 *
 * @property addressText Nội dung ô địa chỉ đang sửa.
 * @property loadRequest URL cần WebView nạp; tăng [loadRequestId] để nạp lại cùng URL.
 * @property loadRequestId Bộ đếm yêu cầu nạp.
 * @property currentUrl URL trang đang hiển thị.
 * @property pageTitle Tiêu đề trang.
 * @property progress Tiến độ tải trang 0..100.
 * @property readerMode Đang bật chế độ đọc.
 * @property isExtracting Đang bóc tách nội dung.
 * @property article Nội dung đã bóc tách của trang hiện tại.
 * @property extractFailed Trang hiện tại không bóc tách được.
 * @property showSaveDialog Đang hiện hộp thoại lưu thành truyện.
 * @property readerPreparation Tiến độ chuẩn bị truyện để mở bằng Reader, null nếu không chuẩn bị.
 * @property showPreparationDialog Đang hiện hộp thoại tiến độ (ẩn khi người dùng chọn chạy nền).
 * @property webViewGeneration Tăng khi phải tạo lại WebView (tiến trình hiển thị trang bị dừng).
 * @property softNavigationId Tăng khi trang đổi URL bằng JavaScript mà không nạp lại.
 * @property suggestion Gợi ý đọc trang đang mở bằng Reader, null nếu không phải trang truyện.
 * @property ebookSuggestion Gợi ý tải ebook của trang đang mở, null nếu trang không có link ebook.
 * @property downloadRequest Lượt tải chờ xác nhận.
 * @property ebookDownload Ebook đang tải hoặc vừa tải xong.
 * @property returnToReader Đang mở trang giúp người đọc lấy chương kế; lưu xong sẽ quay lại Reader.
 * @property preparationFailure Kết quả tải bị gián đoạn và trang cần kiểm tra.
 */
data class BrowserUiState(
    val addressText: String = "",
    val loadRequest: String? = null,
    val loadRequestId: Int = 0,
    val currentUrl: String = "",
    val pageTitle: String = "",
    val progress: Int = 0,
    val readerMode: Boolean = false,
    val isExtracting: Boolean = false,
    val article: WebArticle? = null,
    val extractFailed: Boolean = false,
    val showSaveDialog: Boolean = false,
    val readerPreparation: WebNovelDownloadState.Running? = null,
    val showPreparationDialog: Boolean = false,
    val preparationFailure: BrowserPreparationFailure? = null,
    val savingVisibleChapter: Boolean = false,
    val visibleChapterChoices: List<Book>? = null,
    val chapterChoices: List<NovelChapterLink>? = null,
    val webViewGeneration: Int = 0,
    val softNavigationId: Int = 0,
    val suggestion: BrowserReadSuggestion? = null,
    val returnToReader: Boolean = false,
    val ebookSuggestion: BrowserEbookSuggestion? = null,
    val downloadRequest: BrowserDownloadRequest? = null,
    val ebookDownload: BrowserEbookDownload? = null
)

/**
 * Gợi ý đọc trang đang mở bằng Reader.
 *
 * @property page Loại trang truyện.
 * @property url URL trang.
 * @property searchTemplate Mẫu tìm kiếm của trang nếu trang chưa có trong danh sách tìm kiếm, null nếu không thêm được.
 */
data class BrowserReadSuggestion(val page: WebNovelPage, val url: String, val searchTemplate: String?)

/**
 * Tên truyện gợi ý cho trang đang mở: tên bóc từ chương, hoặc tên trên trang giới thiệu.
 *
 * @receiver Trạng thái trình duyệt.
 * @return Tên truyện, hoặc null để tự nhận diện từ chương đầu.
 */
internal fun BrowserUiState.suggestedNovelTitle(): String? =
    article?.novelTitle ?: (suggestion?.page as? WebNovelPage.Landing)?.title?.takeIf { it.isNotBlank() }

/** Yêu cầu tải truyện đang chờ chọn chương bắt đầu. */
private data class PendingChapterRequest(val userAgent: String?, val title: String?, val count: Int?)

/**
 * Thông tin trang bị lỗi và sách đã lưu một phần, nếu có.
 *
 * @property url Trang nguồn cần kiểm tra.
 * @property bookId ID sách đã lưu hoặc null nếu không có chương nào.
 * @property chapters Số chương đã lưu.
 * @property loginRequired true nếu trang chỉ cho khách đọc phần đầu chương.
 */
data class BrowserPreparationFailure(val url: String, val bookId: String?, val chapters: Int, val loginRequired: Boolean = false)

/**
 * ViewModel trình duyệt tích hợp: điều khiển địa chỉ, chế độ đọc và lưu truyện thành EPUB.
 */
@HiltViewModel
class BrowserViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val downloadScheduler: WebNovelDownloadScheduler,
    private val library: WebNovelLibrary,
    private val preferencesStore: WebNovelPreferencesStore,
    private val searchRepository: WebNovelSearchRepository,
    private val visibleSaver: VisibleWebChapterSaver,
    private val ebookScheduler: EbookDownloadScheduler,
    private val ebookSiteStore: EbookSiteStore
) : ViewModel() {

    private val _uiState = MutableStateFlow(BrowserUiState())
    val uiState: StateFlow<BrowserUiState> = _uiState.asStateFlow()

    private val _messages = Channel<Int>(Channel.BUFFERED)

    /** Thông báo một lần (string resource) cho Snackbar. */
    val messages: Flow<Int> = _messages.receiveAsFlow()

    private val _openBookEvents = Channel<SavedWebChapter>(Channel.BUFFERED)

    /** Yêu cầu mở sách (kèm chương nếu biết) trong Reader EPUB sau khi chuẩn bị xong. */
    val openBookEvents: Flow<SavedWebChapter> = _openBookEvents.receiveAsFlow()

    private val _savedChapterEvents = Channel<VisibleChapterResult.Saved>(Channel.BUFFERED)
    private val _openComicChapterEvents = Channel<String>(Channel.BUFFERED)
    /** Yêu cầu mở chương truyện tranh online (URL chương). */
    val openComicChapterEvents: Flow<String> = _openComicChapterEvents.receiveAsFlow()
    /** Thông báo chương đã lưu để người dùng chọn mở trong Reader. */
    val savedChapterEvents: Flow<VisibleChapterResult.Saved> = _savedChapterEvents.receiveAsFlow()
    private val _returnToReaderEvents = Channel<Unit>(Channel.BUFFERED)

    /** Chương kế đã được lưu cho Reader đang chờ: quay lại Reader. */
    val returnToReaderEvents: Flow<Unit> = _returnToReaderEvents.receiveAsFlow()

    /** Sách đang chờ chương kế trong Reader, null nếu người dùng tự mở trình duyệt. */
    private val returnBookId: String? = savedStateHandle.get<String>(ARG_RETURN_BOOK_ID)?.takeIf { it.isNotBlank() }
    private var pendingArticle: WebArticle? = null
    private var pendingUserAgent: String? = null
    private var pendingChapterRequest: PendingChapterRequest? = null

    private var extractJob: Job? = null
    private var detectJob: Job? = null
    private var ebookJob: Job? = null
    private var ebookWorkId: UUID? = null

    /** Trang người dùng đã ẩn gợi ý, để lần kiểm tra sau không hiện lại. */
    private var dismissedSuggestionUrl: String? = null
    private var preparationJob: Job? = null
    private var preparationWorkId: UUID? = null

    /** Yêu cầu nạp chưa được WebView nhận; tách khỏi state để quay lại màn hình không nạp lại địa chỉ cũ. */
    private var pendingLoadUrl: String? = null

    /** Lịch sử duyệt của WebView khi màn hình tạm rời khỏi cây giao diện (ví dụ đang mở Reader). */
    private var webViewState: Bundle? = null
    private var lastRendererCrashAt = 0L
    private var restoreBlocked = false

    init {
        _uiState.update { it.copy(returnToReader = returnBookId != null) }
        // Sau khi tiến trình bị hệ thống dừng, mở lại đúng trang đang xem thay vì địa chỉ ban đầu.
        (savedStateHandle.get<String>(KEY_CURRENT_URL) ?: savedStateHandle.get<String>(ARG_URL))
            ?.takeIf { it.isNotBlank() }
            ?.let { openAddress(it) }
    }

    /**
     * Lấy yêu cầu nạp đang chờ; mỗi yêu cầu chỉ được trả về một lần.
     *
     * @return URL cần nạp, hoặc null nếu không có yêu cầu mới.
     */
    fun takeLoadRequest(): String? = pendingLoadUrl.also { pendingLoadUrl = null }

    /**
     * Giữ lịch sử duyệt trước khi WebView bị hủy.
     *
     * @param state Trạng thái từ `WebView.saveState`.
     */
    fun saveWebViewState(state: Bundle) {
        webViewState = state.takeIf { !it.isEmpty }
    }

    /**
     * Lấy lịch sử duyệt đã giữ cho WebView mới; chỉ trả về một lần.
     *
     * @return Trạng thái, hoặc null nếu không có.
     */
    fun takeWebViewState(): Bundle? = webViewState.also { webViewState = null }

    /**
     * URL để WebView mới nạp lại khi không khôi phục được lịch sử.
     *
     * @return URL trang đang xem, hoặc null nếu chưa mở trang hoặc trang vừa làm sập WebView liên tiếp.
     */
    fun urlToRestore(): String? = _uiState.value.currentUrl.takeIf { !restoreBlocked && isAllowedBrowserUrl(it) }

    /**
     * Xử lý tiến trình hiển thị trang bị dừng: tạo WebView mới và nạp lại trang. Nếu trang lại làm sập trong
     * thời gian ngắn thì không tự nạp nữa để tránh vòng lặp.
     *
     * @param now Thời điểm hiện tại (mili giây).
     */
    fun onRendererGone(now: Long = System.currentTimeMillis()) {
        restoreBlocked = now - lastRendererCrashAt < RENDERER_CRASH_WINDOW_MS
        lastRendererCrashAt = now
        webViewState = null
        extractJob?.cancel()
        _uiState.update {
            it.copy(webViewGeneration = it.webViewGeneration + 1, progress = 0, isExtracting = false, article = null)
        }
        sendMessage(R.string.browser_page_crashed)
    }

    /**
     * Ghi nhận URL đổi mà không nạp trang mới (site chuyển chương bằng JavaScript). Với điều hướng thường, URL đã
     * được [onPageStarted] ghi nhận nên không làm gì.
     *
     * @param url URL mới của trang.
     */
    fun onUrlChanged(url: String) {
        val current = _uiState.value.currentUrl
        if (url == current || !isAllowedBrowserUrl(url)) return
        savedStateHandle[KEY_CURRENT_URL] = url
        if (isSamePage(url, current)) {
            _uiState.update { it.copy(currentUrl = url, addressText = url) }
            return
        }
        extractJob?.cancel()
        pendingArticle = null
        pendingChapterRequest = null
        _uiState.update {
            it.copy(
                currentUrl = url,
                addressText = url,
                article = null,
                extractFailed = false,
                isExtracting = it.readerMode,
                visibleChapterChoices = null,
                chapterChoices = null,
                suggestion = null,
                ebookSuggestion = null,
                softNavigationId = it.softNavigationId + 1
            )
        }
    }

    /**
     * So sánh hai URL cùng trỏ tới một trang, bỏ qua fragment.
     *
     * @param first URL thứ nhất.
     * @param second URL thứ hai.
     * @return true nếu cùng trang.
     */
    private fun isSamePage(first: String, second: String): Boolean =
        WebNovelUrls.withoutFragment(first) == WebNovelUrls.withoutFragment(second)

    /**
     * Cập nhật ô địa chỉ khi người dùng gõ.
     *
     * @param text Nội dung mới.
     */
    fun onAddressChanged(text: String) {
        _uiState.update { it.copy(addressText = text) }
    }

    /**
     * Mở địa chỉ hoặc tìm kiếm từ khóa.
     *
     * @param input Nội dung ô địa chỉ.
     */
    fun openAddress(input: String) {
        val url = resolveBrowserAddress(input) ?: return
        pendingLoadUrl = url
        restoreBlocked = false
        _uiState.update {
            it.copy(addressText = url, loadRequest = url, loadRequestId = it.loadRequestId + 1)
        }
    }

    /**
     * Yêu cầu mở chương truyện tranh đang duyệt trong màn hình đọc online.
     *
     * @param url URL của trang chương hiện tại.
     */
    fun openComicReader(url: String) {
        if (isAllowedBrowserUrl(url)) {
            _openComicChapterEvents.trySend(url)
        }
    }

    /**
     * Ghi nhận WebView bắt đầu nạp trang mới; xóa nội dung bóc tách cũ.
     *
     * @param url URL đang nạp.
     */
    fun onPageStarted(url: String) {
        extractJob?.cancel()
        pendingArticle = null
        pendingChapterRequest = null
        if (isAllowedBrowserUrl(url)) savedStateHandle[KEY_CURRENT_URL] = url
        _uiState.update {
            it.copy(
                currentUrl = url,
                addressText = url,
                progress = 0,
                article = null,
                extractFailed = false,
                isExtracting = it.readerMode,
                visibleChapterChoices = null,
                chapterChoices = null,
                suggestion = null,
                ebookSuggestion = null
            )
        }
    }

    /**
     * Kiểm tra nhanh có nên lấy nội dung trang để gợi ý đọc không; trang tìm kiếm và mạng xã hội bị bỏ qua.
     *
     * @param url URL trang.
     * @return true nếu nên gọi [detectReadablePage].
     */
    fun shouldDetect(url: String): Boolean = isAllowedBrowserUrl(url) && WebNovelPageDetector.isCandidate(url)

    /**
     * Nhận diện trang truyện trên luồng nền và hiện gợi ý đọc bằng Reader.
     *
     * @param html HTML đang hiển thị.
     * @param url URL trang.
     * @param userAgent User-Agent của WebView, dùng khi lưu chương cho Reader đang chờ.
     */
    fun detectReadablePage(html: String, url: String, userAgent: String? = null) {
        if (html.isBlank() || dismissedSuggestionUrl?.let { isSamePage(it, url) } == true) return
        detectJob?.cancel()
        detectJob = viewModelScope.launch {
            val ebook = try {
                withContext(Dispatchers.Default) { EbookLinkDetector.detect(html, url) }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
            if (ebook != null && isSamePage(_uiState.value.currentUrl, url)) {
                _uiState.update {
                    it.copy(ebookSuggestion = BrowserEbookSuggestion(ebook, url, canAddSite = !ebookSiteStore.contains(url)))
                }
            }
            val suggestion = try {
                withContext(Dispatchers.Default) {
                    WebNovelPageDetector.detect(html, url)?.let { page ->
                        val template = WebSearchForm.detect(html, url)?.takeUnless { searchRepository.isSearchable(url) }
                        BrowserReadSuggestion(page, url, template)
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
            if (suggestion != null && isSamePage(_uiState.value.currentUrl, url)) {
                if (suggestion.page is WebNovelPage.Chapter && saveForReader(html, url, userAgent)) return@launch
                _uiState.update { it.copy(suggestion = suggestion) }
            }
        }
    }

    /**
     * Lưu chương đang hiện vào sách mà Reader đang chờ rồi yêu cầu quay lại Reader.
     *
     * @param html HTML đang hiển thị.
     * @param url URL trang.
     * @param userAgent User-Agent của WebView.
     * @return true nếu đã lưu chương hoặc đang chuyển tới chương kế.
     */
    private suspend fun saveForReader(html: String, url: String, userAgent: String?): Boolean {
        val bookId = returnBookId ?: return false
        if (_uiState.value.savingVisibleChapter) return false
        _uiState.update { it.copy(savingVisibleChapter = true) }
        return try {
            val article = withContext(Dispatchers.Default) { ArticleExtractor.extract(html, url) } ?: return false
            if (article.truncated) {
                sendMessage(R.string.browser_chapter_truncated)
                return false
            }
            val result = visibleSaver.save(article, userAgent, bookId)
            if (result !is VisibleChapterResult.Saved) return false
            val nextUrl = article.links.next
            // Trang xác minh là chương đã có: đi tiếp tới chương kế mà Reader đang chờ.
            if (result.alreadyExists && nextUrl != null) openAddress(nextUrl) else _returnToReaderEvents.send(Unit)
            true
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            false
        } finally {
            _uiState.update { it.copy(savingVisibleChapter = false) }
        }
    }

    /**
     * Gợi ý thêm vào thư viện khi trang đang mở chính là một file chữ.
     *
     * @param url URL đang mở.
     * @return true nếu là file chữ, không cần quét nội dung trang nữa.
     */
    fun suggestTextFile(url: String): Boolean {
        val page = EbookLinkDetector.textFilePage(url) ?: return false
        if (dismissedSuggestionUrl?.let { isSamePage(it, url) } != true) {
            _uiState.update {
                it.copy(ebookSuggestion = BrowserEbookSuggestion(page, url, canAddSite = !ebookSiteStore.contains(url)))
            }
        }
        return true
    }

    /** Ẩn gợi ý đọc cho trang đang mở. */
    fun dismissSuggestion() {
        dismissedSuggestionUrl = _uiState.value.suggestion?.url ?: _uiState.value.ebookSuggestion?.url
        _uiState.update { it.copy(suggestion = null, ebookSuggestion = null) }
    }

    /** Thêm trang đang mở vào kho ebook. */
    fun addEbookSite() {
        val suggestion = _uiState.value.ebookSuggestion ?: return
        if (!ebookSiteStore.add(suggestion.url)) return
        _uiState.update { it.copy(ebookSuggestion = suggestion.copy(canAddSite = false)) }
        sendMessage(R.string.ebook_site_added)
    }

    /**
     * Nhận lượt tải do trang web khởi tạo. Chỉ ebook ứng dụng đọc được mới được hỏi thêm vào thư viện; không tự tải.
     *
     * @param url URL tải.
     * @param userAgent User-Agent của WebView.
     * @param contentDisposition Header `Content-Disposition`.
     * @param mimeType Kiểu nội dung.
     * @param contentLength Dung lượng, số âm hoặc 0 nếu không rõ.
     * @param pageUrl Trang đang hiển thị, dùng làm `Referer`.
     */
    fun onDownloadRequested(
        url: String, userAgent: String?, contentDisposition: String?, mimeType: String?, contentLength: Long, pageUrl: String?
    ) {
        // Lượt tải không thay trang đang hiển thị; đồng bộ lại địa chỉ đã bị onPageStarted đổi.
        pageUrl?.let(::onUrlChanged)
        val fileName = if (isAllowedBrowserUrl(url)) EbookFileName.resolve(url, contentDisposition, mimeType) else null
        if (fileName == null) {
            sendMessage(R.string.ebook_unsupported_file)
            return
        }
        _uiState.update {
            it.copy(
                downloadRequest = BrowserDownloadRequest(
                    url, fileName, contentLength.coerceAtLeast(0L), WebNovelUrls.siteOf(url).orEmpty(), userAgent, pageUrl
                )
            )
        }
    }

    /** Từ chối lượt tải đang chờ. */
    fun dismissDownload() = _uiState.update { it.copy(downloadRequest = null) }

    /** Tải ebook đã xác nhận và theo dõi tới khi vào thư viện. */
    fun confirmDownload() {
        val request = _uiState.value.downloadRequest ?: return
        _uiState.update {
            it.copy(
                downloadRequest = null,
                ebookDownload = BrowserEbookDownload(request.fileName, EbookDownloadState.Downloading(0L, request.sizeBytes))
            )
        }
        ebookJob?.cancel()
        ebookJob = viewModelScope.launch {
            try {
                val workId = withContext(Dispatchers.IO) {
                    ebookScheduler.enqueue(request.url, request.fileName, request.userAgent, request.referer)
                }
                ebookWorkId = workId
                ebookScheduler.observe(workId).collect { state ->
                    _uiState.update { it.copy(ebookDownload = it.ebookDownload?.copy(state = state)) }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                _uiState.update { it.copy(ebookDownload = null) }
                sendMessage(R.string.ebook_download_error_network)
            }
        }
    }

    /** Hủy lượt tải ebook đang chạy. */
    fun cancelEbookDownload() {
        ebookWorkId?.let(ebookScheduler::cancel)
    }

    /** Ẩn thanh tải ebook; lượt tải tiếp tục ở nền. */
    fun hideEbookDownload() {
        ebookJob?.cancel()
        _uiState.update { it.copy(ebookDownload = null) }
    }

    /** Thêm trang đang mở vào danh sách tìm kiếm truyện. */
    fun addSuggestedSite() {
        val suggestion = _uiState.value.suggestion ?: return
        val template = suggestion.searchTemplate ?: return
        viewModelScope.launch {
            val added = try {
                searchRepository.addDetectedSite(suggestion.url, template)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                false
            }
            if (added) _uiState.update { it.copy(suggestion = it.suggestion?.copy(searchTemplate = null)) }
            sendMessage(if (added) R.string.browser_site_added else R.string.web_search_site_invalid)
        }
    }

    /**
     * Cập nhật tiến độ và tiêu đề trang.
     *
     * @param progress Tiến độ 0..100.
     * @param title Tiêu đề trang, null nếu không đổi.
     */
    fun onPageProgress(progress: Int, title: String?) {
        _uiState.update { it.copy(progress = progress, pageTitle = title ?: it.pageTitle) }
    }

    /**
     * Bật/tắt chế độ đọc. Khi bật, màn hình phải gửi HTML hiện tại qua [onPageHtml].
     *
     * @return true nếu chế độ đọc vừa được bật và cần lấy HTML trang.
     */
    fun toggleReaderMode(): Boolean {
        val enable = !_uiState.value.readerMode
        _uiState.update { it.copy(readerMode = enable, isExtracting = enable && it.article == null) }
        return enable && _uiState.value.article == null
    }

    /**
     * Bóc tách nội dung từ HTML trang hiện tại trên luồng nền.
     *
     * @param html HTML lấy từ WebView.
     * @param url URL của HTML.
     */
    fun onPageHtml(html: String, url: String) {
        extractJob?.cancel()
        _uiState.update { it.copy(isExtracting = true, extractFailed = false) }
        extractJob = viewModelScope.launch {
            val article = try {
                withContext(Dispatchers.Default) { ArticleExtractor.extract(html, url) }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
            val current = _uiState.value.currentUrl
            if (current.isNotEmpty() && !isSamePage(current, url)) {
                // HTML thuộc trang đã rời đi; trang hiện tại sẽ tự gửi HTML khi nạp xong.
                _uiState.update { it.copy(isExtracting = false, extractFailed = it.article == null) }
                return@launch
            }
            _uiState.update { it.copy(isExtracting = false, article = article, extractFailed = article == null) }
        }
    }

    /**
     * Lưu nội dung DOM hiện tại sau khi người dùng chủ động kiểm tra trang.
     *
     * @param html HTML lấy từ WebView.
     * @param url URL của trang tương ứng.
     * @param userAgent User-Agent của WebView.
     */
    fun saveVisibleHtml(html: String, url: String, userAgent: String?) {
        if (_uiState.value.savingVisibleChapter) return
        if (!isSamePage(_uiState.value.currentUrl, url)) {
            reportVisibleNotReady()
            return
        }
        _uiState.update { it.copy(savingVisibleChapter = true) }
        viewModelScope.launch {
            try {
                val article = withContext(Dispatchers.Default) { ArticleExtractor.extract(html, url) }
                if (!isSamePage(_uiState.value.currentUrl, url)) return@launch
                if (article == null) { sendMessage(R.string.browser_visible_not_ready); return@launch }
                if (article.truncated) { sendMessage(R.string.browser_chapter_truncated); return@launch }
                pendingArticle = article
                pendingUserAgent = userAgent
                handleVisibleResult(visibleSaver.save(article, userAgent))
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                sendMessage(R.string.web_novel_download_failed)
            } finally { _uiState.update { it.copy(savingVisibleChapter = false) } }
        }
    }

    /** Thông báo khi người dùng yêu cầu lưu trước khi trang nạp xong. */
    fun reportVisibleNotReady() { sendMessage(R.string.browser_visible_not_ready) }

    /**
     * Lưu chương đang chờ vào sách đã chọn hoặc tạo sách riêng.
     *
     * @param bookId ID sách đích, null để tạo sách mới.
     */
    fun chooseVisibleChapterBook(bookId: String?) {
        val article = pendingArticle ?: return
        if (_uiState.value.savingVisibleChapter || !isSamePage(article.url, _uiState.value.currentUrl)) return
        _uiState.update { it.copy(savingVisibleChapter = true, visibleChapterChoices = null) }
        viewModelScope.launch {
            try {
                handleVisibleResult(visibleSaver.save(article, pendingUserAgent, bookId, createNew = bookId == null))
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { sendMessage(R.string.web_novel_download_failed) }
            finally { _uiState.update { it.copy(savingVisibleChapter = false) } }
        }
    }

    /** Đóng danh sách chọn sách cho chương hiện tại. */
    fun dismissVisibleChapterChoices() { _uiState.update { it.copy(visibleChapterChoices = null) } }

    /**
     * Xác định trang chương bắt đầu từ DOM trước khi thực hiện yêu cầu tải.
     *
     * @param html HTML của trang đang mở.
     * @param url URL trang hiện tại.
     * @param userAgent User-Agent của WebView.
     * @param title Tên sách người dùng nhập khi lưu, null khi mở Reader.
     * @param count Số chương cần tải, null khi mở Reader.
     */
    fun resolveChapterStart(html: String, url: String, userAgent: String?, title: String? = null, count: Int? = null) {
        if (html.isBlank() || !isSamePage(_uiState.value.currentUrl, url)) {
            reportVisibleNotReady()
            return
        }
        viewModelScope.launch {
            val landing = withContext(Dispatchers.Default) { NovelLandingDetector.detect(html, url) }
            if (!isSamePage(_uiState.value.currentUrl, url)) return@launch
            val request = PendingChapterRequest(userAgent, title, count)
            val first = landing?.firstChapter
            if (landing == null) executeChapterRequest(request, url)
            else if (first != null) executeChapterRequest(request, first.url)
            else {
                pendingChapterRequest = request
                _uiState.update { it.copy(chapterChoices = landing.chapters) }
            }
        }
    }

    /**
     * Tiếp tục tải từ chương do người dùng chọn trong danh sách.
     *
     * @param url URL chương được chọn.
     */
    fun selectStartChapter(url: String) {
        val request = pendingChapterRequest ?: return
        pendingChapterRequest = null
        _uiState.update { it.copy(chapterChoices = null) }
        executeChapterRequest(request, url)
    }

    /** Đóng danh sách chọn chương bắt đầu. */
    fun dismissChapterChoices() {
        pendingChapterRequest = null
        _uiState.update { it.copy(chapterChoices = null) }
    }

    /**
     * Thực thi yêu cầu lưu hoặc mở Reader sau khi xác định URL chương.
     *
     * @param request Thông số thao tác đã chọn.
     * @param url URL chương bắt đầu.
     */
    private fun executeChapterRequest(request: PendingChapterRequest, url: String) {
        if (request.count == null) openInReader(request.userAgent, url)
        else saveAsNovel(request.title.orEmpty(), request.count, request.userAgent, url)
    }

    /**
     * Chuyển kết quả lưu thành trạng thái hoặc thông báo giao diện.
     *
     * @param result Kết quả lưu chương.
     */
    private suspend fun handleVisibleResult(result: VisibleChapterResult) {
        when (result) {
            is VisibleChapterResult.Saved -> _savedChapterEvents.send(result)
            is VisibleChapterResult.ChooseBook -> _uiState.update { it.copy(visibleChapterChoices = result.books) }
            VisibleChapterResult.NotAdjacent -> sendMessage(R.string.browser_visible_not_adjacent)
            VisibleChapterResult.NotReady -> sendMessage(R.string.browser_visible_not_ready)
        }
    }

    /**
     * Mở trang hiện tại bằng Reader EPUB: nếu đã lưu truyện từ trang này thì mở luôn, nếu chưa thì tải
     * nhanh một số chương đầu thành EPUB rồi tự mở khi xong.
     *
     * @param userAgent User-Agent của WebView, gửi kèm cookie để vượt lớp chống bot như trình duyệt.
     * @param startUrl URL chương bắt đầu đã xác định.
     */
    fun openInReader(userAgent: String?, startUrl: String = _uiState.value.currentUrl) {
        val url = startUrl
        if (!isAllowedBrowserUrl(url)) {
            sendMessage(R.string.browser_save_invalid_url)
            return
        }
        if (preparationJob?.isActive == true) {
            _uiState.update { it.copy(showPreparationDialog = true) }
            return
        }
        preparationJob = viewModelScope.launch {
            val saved = findSavedChapter(url)
            if (saved != null) {
                _openBookEvents.send(saved)
                return@launch
            }
            val prefetchChapters = preferencesStore.preferences.value.batchSize
            val title = _uiState.value.suggestedNovelTitle()
            val workId = try {
                withContext(Dispatchers.IO) {
                    downloadScheduler.enqueue(url, prefetchChapters, title, userAgent)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                sendMessage(R.string.web_novel_download_failed)
                return@launch
            }
            preparationWorkId = workId
            _uiState.update {
                it.copy(
                    readerPreparation = WebNovelDownloadState.Running(0, prefetchChapters),
                    showPreparationDialog = true
                )
            }
            downloadScheduler.observe(workId).collect { state ->
                when (state) {
                    is WebNovelDownloadState.Running -> {
                        val readableBookId = state.readableBookId
                        if (readableBookId == null) {
                            _uiState.update { it.copy(readerPreparation = state) }
                        } else {
                            // Đã đủ vài chương đầu: mở đọc ngay, phần còn lại tiếp tục tải nền.
                            finishPreparation()
                            _openBookEvents.send(SavedWebChapter(readableBookId, null))
                            cancel()
                        }
                    }
                    is WebNovelDownloadState.Succeeded -> {
                        finishPreparation()
                        val failedUrl = state.failedUrl
                        if (state.interrupted && failedUrl != null) {
                            _uiState.update { it.copy(preparationFailure = BrowserPreparationFailure(failedUrl, state.bookId, state.newChapters, state.loginRequired)) }
                        } else _openBookEvents.send(SavedWebChapter(state.bookId, null))
                        cancel()
                    }
                    is WebNovelDownloadState.FailedAt -> {
                        finishPreparation()
                        _uiState.update { it.copy(preparationFailure = BrowserPreparationFailure(state.url, null, 0, state.loginRequired)) }
                        cancel()
                    }
                    WebNovelDownloadState.Failed -> {
                        finishPreparation()
                        sendMessage(R.string.web_novel_download_failed)
                        cancel()
                    }
                }
            }
        }
    }

    /**
     * Tìm chương đã lưu trong thư viện; lỗi đọc file được coi như chưa lưu.
     *
     * @param url URL chương.
     * @return Vị trí chương, hoặc null.
     */
    private suspend fun findSavedChapter(url: String): SavedWebChapter? = try {
        library.findSavedChapter(url)
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        null
    }

    /** Đóng thông báo trang lỗi sau khi người dùng chọn thao tác. */
    fun dismissPreparationFailure() {
        _uiState.update { it.copy(preparationFailure = null) }
    }

    /** Ẩn hộp thoại tiến độ, tác vụ tiếp tục chạy nền và vẫn tự mở Reader khi xong nếu còn ở trình duyệt. */
    fun continuePreparationInBackground() {
        _uiState.update { it.copy(showPreparationDialog = false) }
    }

    /** Hủy việc chuẩn bị truyện để mở bằng Reader. */
    fun cancelPreparation() {
        preparationWorkId?.let(downloadScheduler::cancel)
        preparationJob?.cancel()
        finishPreparation()
    }

    /** Xóa trạng thái chuẩn bị. */
    private fun finishPreparation() {
        preparationWorkId = null
        _uiState.update { it.copy(readerPreparation = null, showPreparationDialog = false) }
    }

    /**
     * Mở/đóng hộp thoại lưu thành truyện.
     *
     * @param visible true để mở.
     */
    fun setSaveDialogVisible(visible: Boolean) {
        _uiState.update { it.copy(showSaveDialog = visible) }
    }

    /**
     * Đưa tác vụ tải truyện vào hàng đợi, bắt đầu từ trang hiện tại. Nếu chương đã có trong một sách thì tải
     * tiếp cho sách đó thay vì tạo sách trùng.
     *
     * @param title Tên truyện người dùng nhập (có thể rỗng để tự đoán).
     * @param maxChapters Số chương tối đa.
     * @param userAgent User-Agent của WebView.
     * @param startUrl URL chương bắt đầu đã xác định.
     */
    fun saveAsNovel(title: String, maxChapters: Int, userAgent: String?, startUrl: String = _uiState.value.currentUrl) {
        val url = startUrl
        _uiState.update { it.copy(showSaveDialog = false) }
        if (!isAllowedBrowserUrl(url)) {
            sendMessage(R.string.browser_save_invalid_url)
            return
        }
        viewModelScope.launch {
            try {
                val saved = findSavedChapter(url)
                withContext(Dispatchers.IO) {
                    if (saved != null) downloadScheduler.enqueueAppend(saved.bookId, maxChapters)
                    else downloadScheduler.enqueue(url, maxChapters, title.trim().ifEmpty { null }, userAgent)
                }
                sendMessage(if (saved != null) R.string.browser_save_existing else R.string.browser_save_started)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                sendMessage(R.string.web_novel_download_failed)
            }
        }
    }

    /**
     * Gửi thông báo một lần.
     *
     * @param messageRes String resource.
     */
    private fun sendMessage(@StringRes messageRes: Int) {
        _messages.trySend(messageRes)
    }

    companion object {
        const val ARG_URL = "url"
        const val ARG_RETURN_BOOK_ID = "returnBookId"
        val CHAPTER_COUNT_OPTIONS = listOf(10, 50, 200, 1000)
        private const val KEY_CURRENT_URL = "browser_current_url"
        private const val RENDERER_CRASH_WINDOW_MS = 15_000L
    }
}
